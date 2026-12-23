package `in`.lumevo.erp

import androidx.compose.material3.IconButton
import androidx.compose.foundation.background
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class ListRow(val name: String, val title: String, val detail: String, val figure: String, val status: String, val tone: String, val time: String, val stage: Int = 0)

class ListModel(val app: App, val scope: CoroutineScope, val dt: String, initial: JSONArray) {
    var meta by mutableStateOf<JSONObject?>(null)
    var standard by mutableStateOf(emptyList<JSONObject>())
    var filters by mutableStateOf((0 until initial.length()).mapNotNull { initial.optJSONArray(it) }.map(::trimmed))
    var query by mutableStateOf("")
    var sort by mutableStateOf("")
    var dir by mutableStateOf("desc")
    val rows = mutableStateListOf<ListRow>()
    var total by mutableStateOf("")
    var busy by mutableStateOf(false)
    var error by mutableStateOf<ErpError?>(null)
    /** Names picked to do something with all of them. */
    var picked by mutableStateOf(emptySet<String>())
    /** How many of the picked ones are done, while that is going on. */
    var progress by mutableStateOf<Pair<Int, Int>?>(null)
    private var more = true
    private var fetched = 0
    private var job: Job? = null

    init { reload() }

    /** Stored filters may start with the DocType and end with a hidden flag. */
    private fun trimmed(f: JSONArray): JSONArray =
        if (f.length() >= 4) JSONArray().put(f.opt(1)).put(f.opt(2)).put(f.opt(3)) else f

    private suspend fun spec(m: JSONObject, start: Int): JSONObject = app.rust("list", obj(
        "meta" to m, "filters" to JSONArray(filters), "query" to query.trim(), "sort" to sort, "dir" to dir, "start" to start))

    fun reload(wait: Long = 0) {
        job?.cancel()
        error = null
        busy = true
        more = true
        job = scope.launch {
            delay(wait)
            try {
                // The saved page is worth showing only for the list as it opens.
                if (rows.isEmpty() && query.isBlank()) try { show(true) } catch (_: ErpError) { /* First visit. */ }
                show(false)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.readable() }
            busy = false
        }
    }

    private suspend fun show(saved: Boolean) {
        val m = app.meta(dt, saved).getJSONObject("meta")
        meta = m
        val spec = spec(m, 0)
        standard = spec.rows("standard")
        if (sort.isBlank()) spec.optJSONArray("sort")?.let { sort = it.optString(0); dir = it.optString(1) }
        val page = page(m, spec, saved)
        rows.clear()
        rows.addAll(page)
        if (saved) return
        // Only what is on screen can stay picked.
        if (progress == null && picked.isNotEmpty()) picked = picked intersect page.mapTo(HashSet()) { it.name }
        scope.launch {
            total = try {
                val n = app.get("frappe.desk.reportview.get_count", spec.getJSONObject("count")).opt("message")
                if (n is Number) if (n.toInt() > 1000) "1,000+" else n.toString() else ""
            } catch (_: ErpError) { "" }
        }
    }

    private suspend fun page(m: JSONObject, spec: JSONObject, saved: Boolean): List<ListRow> {
        val docs = app.get("frappe.desk.reportview.get_list", spec.getJSONObject("params"), saved).rows("message")
        fetched = docs.size + if (spec.optJSONObject("params")?.str("start") == "0") 0 else fetched
        more = docs.size == PAGE
        val text = app.rustRows(obj("meta" to m, "docs" to JSONArray(docs), "boot" to app.lite))
        val columns = spec.rows("columns")
        return docs.mapIndexed { i, d -> app.listRow(m, columns, d, text.getOrNull(i) ?: JSONObject()) }
    }

    fun next() {
        if (busy || !more || error != null) return
        busy = true
        job = scope.launch {
            try {
                val m = meta ?: return@launch
                val seen = rows.mapTo(HashSet()) { it.name }
                rows.addAll(page(m, spec(m, fetched), false).filter { it.name !in seen })
            } catch (e: ErpError) { app.say(e.message.orEmpty()); more = false } finally { busy = false }
        }
    }

    fun set(field: String, op: String, value: Any?) {
        filters = filters.filterNot { it.optString(0) == field } + if (value == null) emptyList() else listOf(JSONArray().put(field).put(op).put(value))
        reload()
    }
    fun keepFilters(name: String, done: (Boolean) -> Unit) = app.run(scope, done) {
        val list = JSONArray(filters.map { JSONArray().put(dt).put(it.opt(0)).put(it.opt(1)).put(it.opt(2)).put(false) })
        app.post("frappe.client.insert", obj("doc" to obj("doctype" to "List Filter", "reference_doctype" to dt, "filter_name" to name, "for_user" to app.user, "filters" to list.toString()).toString()))
        app.say("Filters saved as $name")
    }

    fun pick(name: String) { if (progress == null) picked = if (name in picked) picked - name else picked + name }

    fun value(field: String) = filters.firstOrNull { it.optString(0) == field }
    fun order(field: String, direction: String) { sort = field; dir = direction; reload() }

    companion object { private const val PAGE = 40 }
}

/** What a list says about one document: its name, a few facts, an amount and a status. */
fun App.listRow(m: JSONObject, columns: List<JSONObject>, d: JSONObject, t: JSONObject): ListRow {
    val name = d.str("name")
    val status = t.str("_status")
    val title = t.str(m.str("title_field")).ifBlank { name }
    val money = columns.lastOrNull { it.str("fieldtype") == "Currency" && t.str(it.str("fieldname")).isNotBlank() }
    val rest = columns.filter { it !== money && it.str("fieldtype") != "Check" && it.str("options") != "UOM" }.map { c ->
        val v = if (c.str("fieldtype") == "Date") day(d.str(c.str("fieldname"))) else t.str(c.str("fieldname"))
        // A bare number means nothing without its label.
        if (v.isNotBlank() && c.str("fieldtype") in listOf("Int", "Float", "Percent", "Currency")) "${c.str("label")} $v" else v
    }
    val detail = (listOf(name) + rest).filter { it.isNotBlank() && it != title && it != status }.distinct().take(if (money != null || status.length > 9) 2 else 3).joinToString("  ·  ")
    return ListRow(name, title, detail, money?.let { t.str(it.str("fieldname")) }.orEmpty(), status, t.str("_tone"), agoWords(d.str("modified")), d.optInt("docstatus"))
}

/** The same rows for documents found elsewhere, by name. */
suspend fun App.listRows(dt: String, names: List<String>): Map<String, ListRow> {
    val m = meta(dt, true).getJSONObject("meta")
    val spec = rust("list", obj("meta" to m, "filters" to JSONArray().put(JSONArray().put("name").put("in").put(JSONArray(names))), "boot" to lite, "start" to 0, "page_length" to names.size))
    val docs = get("frappe.desk.reportview.get_list", spec.getJSONObject("params")).rows("message")
    val text = rustRows(obj("meta" to m, "docs" to JSONArray(docs), "boot" to lite))
    return docs.mapIndexed { i, d -> listRow(m, spec.rows("columns"), d, text.getOrNull(i) ?: JSONObject()) }.associateBy { it.name }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ListScreen(app: App, entry: Entry, dt: String, initial: JSONArray) {
    val model = entry.model("list") { ListModel(app, entry.scope, dt, initial) }
    var sheet by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(model.query.isNotBlank()) }
    val state = rememberLazyListState()
    val near by remember { derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) > state.layoutInfo.totalItemsCount - 12 } }
    LaunchedEffect(near, model.rows.size) { if (near && model.rows.isNotEmpty()) model.next() }
    val picking = model.picked.isNotEmpty() || model.progress != null
    BackHandler(picking) { if (model.progress == null) model.picked = emptySet() else app.back() }

    Page(app, if (picking) "${model.picked.size} selected" else plural(dt), onTitle = if (picking) null else ({ sheet = "module" }), onBack = if (picking && model.progress == null) ({ model.picked = emptySet() }) else null, bottom = { if (picking) PickBar(model) { sheet = "bulk" } }, actions = {
        if (picking) return@Page
        IconBtn(if (searching) "x" else "search", if (searching) "Close search" else "Search $dt") {
            searching = !searching
            if (!searching && model.query.isNotBlank()) { model.query = ""; model.reload() }
        }
        if (app.writable && app.can("create", dt)) IconButton({ app.create(dt) }, Modifier.padding(end = 6.dp).size(48.dp)) {
            Box(Modifier.size(36.dp).background(erp.accent, RoundedCornerShape(12.dp)), Alignment.Center) { ErpIcon("plus", erp.onAccent, 22.dp, "New $dt") }
        }
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (searching) SearchBox(model.query, "Search $dt", Modifier.padding(horizontal = gutter)) { model.query = it; model.reload(350) }
            QuickFilters(model) { sheet = it }
            PullToRefreshBox(model.busy && model.rows.isNotEmpty(), { model.reload() }, Modifier.weight(1f)) {
                when {
                    model.rows.isNotEmpty() -> LazyColumn(Modifier.fillMaxSize(), state, PaddingValues(start = gutter, end = gutter, top = 4.dp, bottom = 24.dp)) {
                        itemsIndexed(model.rows, key = { _, r -> r.name }) { i, r ->
                            val top = if (i == 0) 16.dp else 0.dp
                            val bottom = if (i == model.rows.lastIndex) 16.dp else 0.dp
                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom)).background(erp.card)
                                .combinedClickable(onLongClickLabel = "Select", onLongClick = if (app.writable || app.can("print", dt) || app.can("export", dt)) ({ model.pick(r.name) }) else null) { if (picking) model.pick(r.name) else app.openDoc(dt, r.name) }) {
                                if (picking) Row(Modifier.semantics { selected = r.name in model.picked }.padding(start = gutter), verticalAlignment = Alignment.CenterVertically) {
                                    val on = r.name in model.picked
                                    ErpIcon(if (on) "circle-check" else "circle", if (on) erp.accent else erp.faint, 22.dp)
                                    RecordRow(r, 12.dp)
                                } else RecordRow(r)
                                if (i < model.rows.lastIndex) Divider()
                            }
                        }
                        if (model.busy) item("more") { Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp), erp.faint, 2.dp) } }
                    }
                    model.error != null -> Failure(model.error) { model.reload() }
                    model.busy -> Skeleton(9, Modifier.padding(gutter, 4.dp))
                    model.filters.isNotEmpty() || model.query.isNotBlank() -> Empty("search-x", "Nothing matches", "Try fewer filters or another word.", "Clear all") { model.query = ""; model.filters = emptyList(); model.reload() }
                    else -> Empty("inbox", "No ${plural(dt).lowercase()} yet", if (app.writable && app.can("create", dt)) "Tap + above to add the first one." else "")
                }
            }
        }
    }
    when (sheet) {
        "module" -> ModuleSwitcher(app, dt) { sheet = "" }
        "filters" -> FilterSheet(app, entry, model) { sheet = "" }
        "sort" -> SortSheet(model) { sheet = "" }
    }
    BulkSheets(model, sheet) { sheet = it }
}

@Composable
fun RecordRow(r: ListRow, start: Dp = gutter) {
    // With large text the name gets the full width, and status and amount a line of their own.
    if (roomy) return Column(Modifier.fillMaxWidth().padding(start = start, end = gutter, top = 12.dp, bottom = 12.dp), Arrangement.spacedBy(4.dp)) {
        Txt(r.title, Type.strong, lines = 2)
        if (r.detail.isNotBlank()) Txt(r.detail, Type.small, erp.faint, lines = 2)
        if (r.status.isNotBlank() || r.figure.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
            if (r.status.isNotBlank()) Pill(r.status, r.tone)
            Txt(round(r.figure), Type.strong, modifier = Modifier.weight(1f), lines = 1, align = TextAlign.End)
        }
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = start, end = gutter, top = 11.dp, bottom = 11.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            // Document numbers differ at the end, so that is the part to keep.
            if (r.title == r.name && ' ' !in r.name) Txt(r.title, Type.strong, lines = 1, overflow = TextOverflow.MiddleEllipsis) else Txt(r.title, Type.strong, lines = 2)
            if (r.detail.isNotBlank()) Txt(r.detail, Type.small, erp.faint, Modifier.padding(top = 2.dp), 1)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (r.figure.isNotBlank()) Txt(round(r.figure), Type.strong, lines = 1, align = TextAlign.End)
            if (r.status.isNotBlank()) Pill(r.status, r.tone) else Txt(r.time, Type.tiny, erp.faint)
        }
    }
}

@Composable
fun SearchBox(value: String, hint: String, modifier: Modifier = Modifier, focus: Boolean = true, onChange: (String) -> Unit) {
    val requester = remember { FocusRequester() }
    Row(modifier.background(erp.card, RoundedCornerShape(14.dp)).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        ErpIcon("search", erp.faint, 20.dp)
        PlainInput(value, hint, Modifier.weight(1f).focusRequester(requester), onChange)
        if (value.isNotEmpty()) IconBtn("x", "Clear", erp.faint) { onChange("") } else Spacer(Modifier.size(48.dp))
    }
    LaunchedEffect(Unit) { if (focus && value.isEmpty()) requester.requestFocus() }
}

@Composable
private fun PlainInput(value: String, hint: String, modifier: Modifier, onChange: (String) -> Unit) =
    androidx.compose.foundation.text.BasicTextField(value, onChange, modifier.padding(horizontal = 10.dp), textStyle = Type.body.copy(color = erp.ink), singleLine = true,
        cursorBrush = androidx.compose.ui.graphics.SolidColor(erp.ink), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = ImeAction.Search),
        decorationBox = { inner -> Box { if (value.isEmpty()) Txt(hint, Type.body, erp.faint, lines = 1); inner() } })

/** The one filter people change most, its status, sits right above the list. */
@Composable
private fun QuickFilters(model: ListModel, open: (String) -> Unit) {
    val meta = model.meta ?: return Spacer(Modifier.height(48.dp))
    val status = meta.rows("fields").firstOrNull { it.str("fieldname") == "status" && it.str("fieldtype") == "Select" }
    val submittable = meta.flag("is_submittable")
    val options = status?.str("options")?.lines()?.map { it.trim() }?.filter { it.isNotBlank() }.orEmpty().distinct()
    val chosen = model.value("status")?.takeIf { it.optString(1) == "=" }?.optString(2)
    val stage = model.value("docstatus")?.optInt(2)
    val strip = rememberLazyListState()
    Column {
        LazyRow(Modifier.fillMaxWidth().fadeEnds(erp.canvas, { if (strip.canScrollBackward) 1000f else 0f }) { if (strip.canScrollForward) 1000f else 0f }, strip, PaddingValues(horizontal = gutter), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (options.isNotEmpty()) {
                item("all") { Choice("All", model.value("status") == null) { model.set("status", "=", null) } }
                items(options) { o -> Choice(o, chosen == o) { model.set("status", "=", if (chosen == o) null else o) } }
            } else if (submittable) {
                item("all") { Choice("All", stage == null) { model.set("docstatus", "=", null) } }
                itemsIndexed(listOf("Draft", "Submitted", "Cancelled")) { i, o -> Choice(o, stage == i) { model.set("docstatus", "=", if (stage == i) null else i) } }
            }
        }
        // How many there are and in what order, with the two ways to change that.
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val total = model.total
            Txt(if (total.isBlank()) " " else total + if (total == "1") " record" else " records", Type.small, erp.faint, Modifier.weight(1f), 1)
            TextAction(sortTitle(meta, model.sort).let { if (roomy) it.removePrefix("Recently ").replaceFirstChar { c -> c.uppercase() } else it }, if (model.dir == "asc") "arrow-up" else "arrow-down", "Change the order") { open("sort") }
            val used = model.filters.count { it.optString(0) !in listOf("status", "docstatus") }
            TextAction(if (used > 0) "Filter ($used)" else "Filter", "list-filter", "Filters") { open("filters") }
        }
    }
}

@Composable
fun TextAction(text: String, icon: String, label: String, onClick: () -> Unit) {
    Row(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = label, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).padding(horizontal = 10.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        ErpIcon(icon, erp.accent, 17.dp)
        Txt(text, Type.smallStrong, erp.accent, lines = 1)
    }
}

private val times = listOf("modified" to "Recently updated", "creation" to "Recently created", "name" to "ID")
private fun sortTitle(meta: JSONObject, field: String) =
    times.firstOrNull { it.first == field }?.second ?: meta.rows("fields").firstOrNull { it.str("fieldname") == field }?.str("label") ?: "Sort"

@Composable
private fun SortSheet(model: ListModel, onClose: () -> Unit) {
    val meta = model.meta ?: return
    val fields = times + meta.rows("fields").filter { it.flag("in_list_view") && it.str("fieldtype") in listOf("Date", "Datetime", "Currency", "Float", "Int", "Percent", "Data", "Link") }
        .map { it.str("fieldname") to it.str("label") }
    Sheet("Sort by", onClose) {
        Row(Modifier.padding(bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
            Choice("Newest or highest first", model.dir == "desc", "arrow-down") { model.order(model.sort, "desc") }
            Choice("Lowest first", model.dir == "asc", "arrow-up") { model.order(model.sort, "asc") }
        }
        Card {
            fields.distinctBy { it.first }.forEachIndexed { i, (key, label) ->
                if (i > 0) Divider()
                NavRow(label, trailing = { if (model.sort == key) ErpIcon("check", erp.ink, 18.dp, "Selected") }) { onClose(); model.order(key, model.dir) }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun FilterSheet(app: App, entry: Entry, model: ListModel, onClose: () -> Unit) {
    val meta = model.meta ?: return
    var picking by remember { mutableStateOf<JSONObject?>(null) }
    var showAll by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    val saved = entry.model("savedFilters") {
        Load(entry.scope) { s -> app.rows("List Filter", listOf("filter_name", "filters"), where("reference_doctype" to model.dt), limit = 50, saved = s) }
    }
    val fields = remember(meta, showAll) {
        val simple = meta.rows("fields").filter { !it.flag("hidden") && it.optInt("permlevel") == 0 && it.str("fieldtype") in listOf("Link", "Select", "Date", "Datetime", "Check", "Data") }
        val main = (model.standard + simple.filter { it.flag("in_list_view") }).distinctBy { it.str("fieldname") }
        (if (showAll || main.isEmpty()) (main + simple).distinctBy { it.str("fieldname") } else main).filterNot { it.str("fieldname") == "status" }
    }
    val me = app.user
    Sheet("Filters", onClose, footer = {
        Row(Modifier.padding(gutter, 10.dp), Arrangement.spacedBy(10.dp)) {
            if (model.filters.isNotEmpty()) Btn("Clear", Modifier.weight(1f), Look.Plain) { model.filters = emptyList(); model.reload() }
            Btn(if (model.total.isBlank()) "Show" else "Show ${model.total} " + if (model.total == "1") "record" else "records", Modifier.weight(1f), onClick = onClose)
        }
    }) {
        FlowRow(Modifier.padding(bottom = 10.dp), Arrangement.spacedBy(8.dp)) {
            val mine = model.value("owner") != null
            val assigned = model.value("_assign") != null
            Choice("Assigned to me", assigned, "user-check") { model.set("_assign", "like", if (assigned) null else "%$me%") }
            Choice("Created by me", mine, "pencil") { model.set("owner", "=", if (mine) null else me) }
        }
        val stored = saved.data.orEmpty()
        if (stored.isNotEmpty()) {
            FieldLabel("Saved filters")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(stored) { s -> Choice(s.str("filter_name"), false, "bookmark") {
                    val list = runCatching { JSONArray(s.str("filters")) }.getOrDefault(JSONArray())
                    model.filters = (0 until list.length()).mapNotNull { list.optJSONArray(it) }.map { if (it.length() >= 4) JSONArray().put(it.opt(1)).put(it.opt(2)).put(it.opt(3)) else it }
                    model.reload(); onClose()
                } }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (f in fields) FilterField(app, model, f) { picking = f }
            if (!showAll) Btn("More fields", Modifier.fillMaxWidth(), Look.Quiet, "plus") { showAll = true }
            if (model.filters.isNotEmpty() && app.writable) Btn("Save these filters", Modifier.fillMaxWidth(), Look.Quiet, "bookmark-plus") { naming = true }
        }
    }
    if (naming) SaveFilterSheet(model, { naming = false }) { saved.reload() }
    picking?.let { f -> LinkSheet(app, f.str("options"), f.label(), onClose = { picking = null }) { value, _ -> model.set(f.str("fieldname"), "=", value) } }
}

fun plural(name: String): String = when {
    name.endsWith("s") || name.endsWith("ing") || name.endsWith("Stock") -> name
    name.endsWith("y") && name.dropLast(1).lastOrNull()?.lowercaseChar() !in setOf('a', 'e', 'o', 'u') -> name.dropLast(1) + "ies"
    name.endsWith("x") || name.endsWith("ch") || name.endsWith("sh") -> name + "es"
    else -> name + "s"
}

fun JSONObject.label() = str("label").ifBlank { str("fieldname").replace('_', ' ').replaceFirstChar { it.uppercase() } }

@Composable
private fun FilterField(app: App, model: ListModel, f: JSONObject, onPick: () -> Unit) {
    val key = f.str("fieldname")
    val current = model.value(key)
    val value = current?.opt(2)?.toString().orEmpty()
    when (f.str("fieldtype")) {
        "Link" -> PickField(f.label(), value.trim('%'), "Any", "search", onClear = { model.set(key, "=", null) }, onClick = onPick)
        "Select" -> {
            var open by remember { mutableStateOf(false) }
            PickField(f.label(), value, "Any", onClear = { model.set(key, "=", null) }) { open = true }
            if (open) OptionSheet(f.label(), f.str("options").lines().map { it.trim() }.filter { it.isNotBlank() }.map { o -> Option(o, selected = o == value) { model.set(key, "=", o) } }) { open = false }
        }
        "Check" -> Column {
            FieldLabel(f.label())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((label, v) in listOf("Any" to null, "Yes" to 1, "No" to 0)) Choice(label, if (v == null) current == null else value == "$v") { model.set(key, "=", v) }
            }
        }
        "Date", "Datetime" -> Column {
            FieldLabel(f.label())
            val today = java.time.LocalDate.parse(app.today)
            val ranges = listOf(
                "Any" to null, "Today" to (today to today), "Last 7 days" to (today.minusDays(6) to today),
                "This month" to (today.withDayOfMonth(1) to today.withDayOfMonth(today.lengthOfMonth())),
                "Last month" to today.minusMonths(1).let { it.withDayOfMonth(1) to it.withDayOfMonth(it.lengthOfMonth()) }
            )
            var open by remember { mutableStateOf(false) }
            val now = ranges.firstOrNull { (_, r) -> r != null && value == JSONArray().put(r.first.toString()).put(r.second.toString()).toString() }?.first
            val own = (current?.opt(2) as? JSONArray)?.let { app.day(it.optString(0)) + " to " + app.day(it.optString(1)) }
            PickField("", now ?: own.orEmpty(), "Any", "calendar", onClear = { model.set(key, "=", null) }) { open = true }
            if (open) OptionSheet(f.label(), ranges.map { (label, r) ->
                Option(label, selected = if (r == null) current == null else label == now) { model.set(key, "Between", r?.let { JSONArray().put(it.first.toString()).put(it.second.toString()) }) }
            } + Option("Choose dates", "calendar-range", selected = now == null && current != null) {
                app.pickDate(app.today) { a -> app.pickDate(a) { b -> model.set(key, "Between", JSONArray().put(minOf(a, b)).put(maxOf(a, b))) } }
            }) { open = false }
        }
        else -> {
            var text by remember { mutableStateOf(value.trim('%')) }
            Field(f.label(), text, hint = "Contains", ime = ImeAction.Search, onIme = { model.set(key, "like", if (text.isBlank()) null else "%${text.trim()}%") }) { text = it }
        }
    }
}
