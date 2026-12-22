package `in`.lumevo.erp

import androidx.compose.material3.VerticalDivider
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** A sidebar entry with what the UI needs to draw it. */
class Item(val label: String, val icon: String, val kind: String, val target: JSONObject?, val dt: String)

fun JSONObject.items(): List<Item> = rows("items").map { row ->
    val target = row.optJSONObject("target")
    val screen = target?.optJSONObject("Screen")
    val kind = if (target?.has("Web") == true) "Web" else screen?.keys()?.asSequence()?.firstOrNull().orEmpty()
    Item(row.str("label"), entryIcon(row.str("icon"), kind), kind, target, screen?.optJSONObject("List")?.str("doctype").orEmpty())
}

fun JSONObject.title() = str("label").ifBlank { str("name") }

/** Modules by app, as the desk shows them. Those no app puts on its rail go last, under "More". */
private fun groups(boot: JSONObject): List<Pair<String, List<JSONObject>>> {
    val spaces = boot.rows("spaces")
    // Setup comes first on the desk. On a phone it is the module people need least.
    val docked = spaces.filter { it.flag("docked") }.ifEmpty { spaces }.sortedBy { it.str("name") in listOf("Setup", "HR Setup") }
    val titles = boot.rows("apps").associate { it.str("name") to it.str("title") }
    val order = titles.keys.toList()
    val byApp = docked.groupBy { it.str("app") }.toList().sortedBy { (app, _) -> order.indexOf(app).let { if (it < 0) 99 else it } }
    // An app with a single module does not deserve a tab of its own.
    val (large, small) = byApp.partition { it.second.size > 2 }
    val rest = small.flatMap { it.second } + (spaces - docked.toSet())
    return large.map { (app, list) -> titles[app].orEmpty().ifBlank { app.replaceFirstChar { it.uppercase() } } to list } +
        if (rest.isEmpty()) emptyList() else listOf((if (large.isEmpty()) "Modules" else "More") to rest)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(app: App, entry: Entry) {
    val boot = app.boot ?: return
    val groups = remember(boot) { groups(boot) }
    var chosen by rememberSaveable { mutableStateOf(app.account.prefs.getString("homeApp", "").orEmpty()) }
    val current = groups.firstOrNull { it.first == chosen } ?: groups.firstOrNull()
    val todos = entry.model("todos") {
        Load(entry.scope) { saved ->
            app.rows("ToDo", listOf("name", "description", "reference_type", "reference_name", "date", "priority"),
                where("allocated_to" to app.user, "status" to "Open"), "date asc", 6, saved)
        }
    }
    var refreshing by remember { mutableStateOf(false) }

    PullToRefreshBox(refreshing, {
        refreshing = true
        entry.scope.launch { app.refreshBoot(); todos.reload(); refreshing = false }
    }, Modifier.fillMaxSize()) {
        LazyColumn(contentPadding = WindowInsets.statusBars.asPaddingValues()) {
            item("top") { HomeHeader(app, boot) }
            item("tools") { Shortcuts(app) }
            item("modules") {
                Column(Modifier.padding(top = 14.dp)) {
                    if (groups.size > 1) TextTabs(groups.map { it.first }, current?.first.orEmpty()) { name ->
                        chosen = name
                        app.account.prefs.edit().putString("homeApp", name).apply()
                    } else Heading(current?.first ?: "Modules", Modifier.padding(horizontal = gutter))
                    ModuleGrid(app, current?.second.orEmpty())
                }
            }
            if (app.recents.isNotEmpty()) item("recent") {
                Column(Modifier.padding(top = 18.dp)) {
                    Heading("Recent", Modifier.padding(horizontal = gutter))
                    LazyRow(contentPadding = PaddingValues(horizontal = gutter), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(app.recents.take(8), key = { it.str("dt") + "/" + it.str("name") }) { RecentCard(app, it) }
                    }
                }
            }
            val open = todos.data.orEmpty()
            if (open.isNotEmpty()) item("todo") {
                Column(Modifier.padding(horizontal = gutter).padding(top = 22.dp)) {
                    Heading("Assigned to you", action = "See all") { app.openList("ToDo", where("allocated_to" to app.user, "status" to "Open")) }
                    Card { open.take(3).forEachIndexed { i, t -> if (i > 0) Divider(48.dp); TodoRow(app, t) } }
                }
            }
            item("end") { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun HomeHeader(app: App, boot: JSONObject) {
    Column(Modifier.padding(horizontal = gutter)) {
        Row(Modifier.padding(top = 10.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                Txt(app.defaults.str("company").ifBlank { app.host }, Type.display, lines = 1, modifier = Modifier.semantics { heading() }, fit = true)
                Txt(if (app.demo) "Sample data. Nothing here is real." else app.host, Type.small, erp.faint, lines = 1)
            }
            Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClickLabel = "Open profile", role = Role.Button) { app.select(Screen.Profile) }, Alignment.Center) {
                Avatar(boot.str("full_name"), 38.dp)
            }
        }
        Row(Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(15.dp)).background(erp.card), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Button) { app.select(Screen.Search) }.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                ErpIcon("search", erp.faint, 20.dp)
                Txt("Search your ERP", Type.body, erp.faint, Modifier.padding(start = 10.dp), 1)
            }
            if (app.can("read", "Item")) IconBtn("scan-barcode", "Scan a code") { app.go(Screen.Tool("scan")) }
        }
        if (app.offline) Box(Modifier.padding(top = 10.dp).clip(RoundedCornerShape(12.dp))) { Banner("cloud-off", "Offline. Showing what is saved on this phone.") }
    }
}

class Tool(val name: String, val label: String, val icon: String, val detail: String, val needs: List<String>)

val tools = listOf(
    Tool("jobs", "Job cards", "timer", "Start, stop and finish work", listOf("Job Card")),
    Tool("orders", "Production", "hammer", "Work orders in progress", listOf("Work Order")),
    Tool("stock", "Stock check", "package-search", "Balance of an item by warehouse", listOf("Bin", "Item")),
    Tool("approvals", "Approvals", "circle-check", "Orders waiting for you", listOf("Sales Order", "Purchase Order")),
    Tool("people", "Attendance", "fingerprint-pattern", "Check in, leave and expenses", listOf("Employee Checkin", "Leave Application", "Expense Claim")),
    Tool("leads", "Leads", "handshake", "Call, email or message", listOf("Lead", "CRM Lead", "Opportunity", "CRM Deal"))
)

@Composable
private fun Shortcuts(app: App) {
    val mine = tools.filter { t -> t.needs.any { app.can("read", it) } }
    if (mine.isEmpty()) return
    var more by remember { mutableStateOf(false) }
    // Four always fit. With more than that, the last place opens the rest.
    val places = (if (mine.size > 4) mine.take(3) else mine).map { t -> Triple(t.icon, t.label) { app.go(Screen.Tool(t.name)) } } +
        if (mine.size > 4) listOf(Triple("ellipsis", "More") { more = true }) else emptyList()
    Column(Modifier.padding(horizontal = gutter).padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
        for (row in places.chunked(if (roomy) 2 else 4)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (icon, label, go) -> Shortcut(icon, label, Modifier.weight(1f), go) }
        }
    }
    if (more) OptionSheet("Shortcuts", mine.drop(3).map { t -> Option(t.label, t.icon, t.detail) { app.go(Screen.Tool(t.name)) } }) { more = false }
}

@Composable
private fun Shortcut(icon: String, label: String, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.height(72.dp).clip(RoundedCornerShape(15.dp)).background(erp.card).clickable(role = Role.Button, onClick = onClick), Arrangement.Center, Alignment.CenterHorizontally) {
        ErpIcon(icon, erp.ink, 21.dp)
        Txt(label, Type.tile, modifier = Modifier.padding(top = 7.dp, start = 4.dp, end = 4.dp), lines = 1, fit = true)
    }
}

@Composable
private fun RecentCard(app: App, r: JSONObject) {
    val title = r.str("title").ifBlank { r.str("name") }
    Column(Modifier.width(164.dp).clip(RoundedCornerShape(14.dp)).background(erp.card).clickable { app.openDoc(r.str("dt"), r.str("name")) }.padding(12.dp)) {
        Txt(r.str("dt"), Type.tiny, erp.faint, lines = 1)
        Txt(title, Type.smallStrong, modifier = Modifier.padding(top = 3.dp), lines = 1)
        Txt(if (title == r.str("name")) " " else r.str("name"), Type.tiny, erp.faint, lines = 1)
    }
}

@Composable
private fun TodoRow(app: App, t: JSONObject) {
    val ref = t.str("reference_name")
    val (due, urgent) = app.due(t.str("date"))
    NavRow(
        plain(t.str("description")).ifBlank { ref }.take(140), listOf(t.str("reference_type"), ref).filter { it.isNotBlank() }.joinToString(" "), "circle",
        trailing = { if (due.isNotBlank()) Pill(due, if (urgent) "orange" else "gray") }
    ) { if (ref.isNotBlank()) app.openDoc(t.str("reference_type"), ref) else app.openDoc("ToDo", t.str("name")) }
}

@Composable
private fun ModuleGrid(app: App, modules: List<JSONObject>) {
    Column(Modifier.padding(horizontal = 8.dp).padding(top = 8.dp)) {
        val across = if (roomy) 3 else 4
        modules.chunked(across).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { m ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button) { app.go(Screen.Module(m.str("name"))) }.padding(vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        IconTile(moduleIcon(m.str("icon"), m.str("name")), erp.tone(moduleTone(m.str("name"))), 54.dp)
                        Txt(m.title(), Type.tile, erp.ink, Modifier.padding(top = 7.dp), if (' ' in m.title()) 2 else 1, TextAlign.Center, fit = ' ' !in m.title())
                    }
                }
                repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

// Module --------------------------------------------------------------------------------------------

private class Block(val title: String, val items: List<Item>)

private fun blocks(items: List<Item>): List<Block> {
    val out = mutableListOf<Block>()
    var title = ""
    var rows = mutableListOf<Item>()
    for (i in items) {
        if (i.target != null) { rows.add(i); continue }
        if (rows.isNotEmpty()) out.add(Block(title, rows))
        title = i.label
        rows = mutableListOf()
    }
    if (rows.isNotEmpty()) out.add(Block(title, rows))
    return out
}

@Composable
fun ModuleScreen(app: App, entry: Entry, name: String) {
    val module = remember(app.boot) { app.boot?.rows("spaces")?.firstOrNull { it.str("name") == name } } ?: return
    val items = remember(module) { module.items() }
    val workspace = remember(items) { items.firstOrNull { it.kind == "Workspace" }?.target?.optJSONObject("Screen")?.str("Workspace").orEmpty() }
    // The overview above already shows the module's own workspace.
    val blocks = remember(items) { blocks(items.filterNot { it.kind == "Workspace" && it.label == "Home" }) }
    val open = remember { mutableStateMapOf<String, Boolean>() }
    val tone = erp.tone(moduleTone(name))
    Page(app, module.title(), actions = {
        if (workspace.isNotBlank()) TextAction("Web", "external-link", "Open in browser") { app.desk(app.deskPath(workspace, "")) }
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = pad) {
            if (workspace.isNotBlank()) item("figures") { Figures(app, entry, workspace) }
            blocks.forEachIndexed { i, b ->
                val main = b.title.isBlank() || blocks.size == 1
                item("block$i") {
                    // Reports and set-up lists are long and rarely the reason to come here, so they start closed.
                    val shown = main || open[b.title] ?: (b.items.size <= 4 && b.title !in listOf("Setup", "Settings"))
                    Column(Modifier.padding(horizontal = gutter).padding(top = if (i == 0) 4.dp else 12.dp)) {
                        Card {
                            if (!main) Row(
                                Modifier.fillMaxWidth().clickable(onClickLabel = if (shown) "Close" else "Open") { open[b.title] = !shown }.heightIn(min = 52.dp).padding(horizontal = gutter),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Txt(b.title, Type.heading, modifier = Modifier.weight(1f).semantics { heading() })
                                Txt(b.items.size.toString(), Type.small, erp.faint, Modifier.padding(end = 8.dp))
                                ErpIcon(if (shown) "chevron-up" else "chevron-down", erp.faint, 18.dp)
                            }
                            if (shown) b.items.forEachIndexed { n, it ->
                                if (n > 0 || !main) Divider(if (main) 64.dp else 48.dp)
                                val canAdd = main && app.writable && it.kind == "List" && it.dt.isNotBlank() && app.can("create", it.dt) && !app.isSingle(it.dt)
                                NavRow(it.label, icon = it.icon, tone = if (main) tone else null, trailing = {
                                    when {
                                        canAdd -> Row(verticalAlignment = Alignment.CenterVertically) {
                                            VerticalDivider(Modifier.height(28.dp), 1.dp, erp.line)
                                            IconBtn("plus", "New ${it.dt}", erp.accent) { app.create(it.dt) }
                                        }
                                        it.kind == "Web" -> ErpIcon("arrow-up-right", erp.faint, 18.dp, "Opens in browser")
                                        else -> ErpIcon("chevron-right", erp.faint, 18.dp)
                                    }
                                }) { app.open(it.target) }
                            }
                        }
                    }
                }
            }
            if (workspace.isNotBlank()) item("chart") { FirstChart(app, entry, workspace) }
            item("end") { Spacer(Modifier.height(24.dp)) }
        }
    }
}

/** The rest of a module, one tap from its title, as the desk's sidebar offers it. */
@Composable
fun ModuleSwitcher(app: App, dt: String, onClose: () -> Unit) {
    val module = remember(app.boot, dt) {
        val recent = app.stack.mapNotNull { (it.screen as? Screen.Module)?.name }.lastOrNull()
        val spaces = app.boot?.rows("spaces").orEmpty()
        spaces.firstOrNull { it.str("name") == recent && it.items().any { i -> i.dt == dt } } ?: spaces.firstOrNull { it.items().any { i -> i.dt == dt } }
    }
    val items = module?.items().orEmpty().filter { it.kind == "List" }
    OptionSheet(module?.title() ?: dt, items.map { i -> Option(i.label, i.icon, selected = i.dt == dt) { if (i.dt != dt) app.open(i.target) } }, onClose)
}

// Workspace -----------------------------------------------------------------------------------------

private fun workspaceLoad(app: App, entry: Entry, name: String) = entry.model("workspace/$name") {
    Load(entry.scope) { saved ->
        app.get("frappe.desk.desktop.get_desktop_page", obj("page" to obj("name" to name, "title" to name).toString()), saved).optJSONObject("message") ?: JSONObject()
    }
}

private fun JSONObject.widgets(kind: String) = optJSONObject(kind)?.rows("items").orEmpty()

/** The module's own numbers in one row, so its lists stay within reach. */
@Composable
private fun Figures(app: App, entry: Entry, workspace: String) {
    val names = workspaceLoad(app, entry, workspace).data?.widgets("number_cards").orEmpty().map { it.str("number_card_name") }.filter { it.isNotBlank() }
    if (names.isEmpty()) return
    LazyRow(Modifier.padding(bottom = 12.dp), contentPadding = PaddingValues(horizontal = gutter), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(names) { NumberCard(app, entry, it, Modifier.width(if (names.size == 2) 159.dp else 146.dp).height(88.dp)) }
    }
}

@Composable
private fun FirstChart(app: App, entry: Entry, workspace: String) {
    val name = workspaceLoad(app, entry, workspace).data?.widgets("charts").orEmpty().map { it.str("chart_name") }.firstOrNull { it.isNotBlank() } ?: return
    Box(Modifier.padding(horizontal = gutter).padding(top = 12.dp)) { ChartCard(app, entry, name) }
}

@Composable
fun WorkspaceScreen(app: App, entry: Entry, name: String) {
    val load = workspaceLoad(app, entry, name)
    Page(app, name, actions = { TextAction("Web", "external-link", "Open in browser") { app.desk(app.deskPath(name, "")) } }) { pad ->
        val page = load.data
        when {
            page != null -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = gutter), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item("cards") { Cards(app, entry, page.widgets("number_cards").map { it.str("number_card_name") }.filter { it.isNotBlank() }) }
                items(page.widgets("charts").map { it.str("chart_name") }.filter { it.isNotBlank() }) { ChartCard(app, entry, it) }
                val shortcuts = page.widgets("shortcuts")
                if (shortcuts.isNotEmpty()) item("shortcuts") { LinkCard(app, "Shortcuts", shortcuts) }
                items(page.widgets("cards")) { LinkCard(app, it.str("label"), it.rows("links")) }
                item("end") { Spacer(Modifier.height(16.dp)) }
            }
            load.error != null -> Box(Modifier.padding(pad)) { Failure(load.error) { load.reload() } }
            else -> Skeleton(6, Modifier.padding(pad).padding(gutter))
        }
    }
}

@Composable
private fun LinkCard(app: App, title: String, links: List<JSONObject>) {
    val usable = links.filter { it.str("link_to").ifBlank { it.str("url") }.isNotBlank() }
    if (usable.isEmpty()) return
    Column {
        Heading(title.ifBlank { "Links" })
        Card {
            usable.forEachIndexed { i, l ->
                val to = l.str("link_to").ifBlank { l.str("url") }
                val kind = l.str("link_type").takeIf { it in listOf("DocType", "Report", "Dashboard", "Page") } ?: l.str("type")
                if (i > 0) Divider(48.dp)
                NavRow(l.str("label").ifBlank { to }, icon = entryIcon(l.str("icon"), kind)) {
                    when (kind) {
                        "DocType" -> app.openList(to, runCatching { JSONArray(l.str("stats_filter")) }.getOrDefault(JSONArray()))
                        "Report" -> app.go(Screen.Report(to))
                        "Dashboard" -> app.go(Screen.Dashboard(to))
                        "Workspace" -> app.go(Screen.Workspace(to))
                        "URL" -> app.desk(to)
                        else -> app.desk("/desk/" + enc(to))
                    }
                }
            }
        }
    }
}
