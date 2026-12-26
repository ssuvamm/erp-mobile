package `in`.lumevo.erp

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.json.JSONObject

private const val LINKS = "Linked"
private const val ACTIVITY = "Activity"

class Ask(val title: String, val text: String, val action: String, val danger: Boolean = false, val run: () -> Unit)

@Composable
fun AskDialog(ask: Ask, onClose: () -> Unit) = AlertDialog(
    onClose, containerColor = erp.card, titleContentColor = erp.ink, textContentColor = erp.soft,
    title = { Txt(ask.title, Type.title) }, text = { Txt(ask.text, Type.body, erp.soft) },
    confirmButton = { TextButton({ onClose(); ask.run() }) { Txt(ask.action, Type.strong, if (ask.danger) erp.danger else erp.ink) } },
    dismissButton = { TextButton(onClose) { Txt(tr("Not now"), Type.strong, erp.soft) } }
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormScreen(app: App, entry: Entry, dt: String, name: String, initial: JSONObject?) {
    val m = entry.model("form") { FormModel(app, entry.scope, dt, name, initial, entry.unsaved).also { entry.unsaved = null } }
    var ask by remember { mutableStateOf<Ask?>(null) }
    var sheet by remember { mutableStateOf("") }
    var colleague by remember { mutableStateOf("") }
    fun leave() {
        val blank = m.fresh && !m.dirty
        when {
            m.editing && m.dirty -> ask = Ask(tr("Discard changes?"), tr("What you typed here has not been saved."), tr("Discard"), true) { if (m.fresh) app.back() else m.discard() }
            m.editing && !m.fresh && !blank -> m.editing = false
            else -> app.back()
        }
    }
    BackHandler(m.editing) { leave() }

    val ready = m.bundle != null && m.doc.length() > 0
    m.version // Read here so the bar and actions follow every change.
    val list = rememberLazyListState()
    // Once the heading has scrolled away, the bar says which document this is.
    val away by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    val gone = away && !m.editing && ready
    Page(app, if (m.fresh) tr("New {0}", tr(dt)) else if (gone) m.title else tr(dt), if (m.editing && !m.fresh) tr("Editing {0}", m.name) else if (gone && m.title != m.name) m.name else "", actions = {
        if (ready && !m.editing) {
            if (m.rights.flag("print") && !m.single) IconBtn("printer", tr("Print or share")) { sheet = "print" }
            IconBtn("ellipsis-vertical", tr("More actions")) { sheet = "more" }
        }
    }, onBack = ::leave, bottom = { if (ready) { if (m.tab == ACTIVITY && !m.editing && app.writable) ActionBar { CommentBox(app, m) } else FormActions(app, m, { ask = it }) { sheet = it } } }) { pad ->
        when {
            ready && m.editing -> EditForm(app, m, pad)
            ready -> PullToRefreshBox(m.busy, { m.load() }, Modifier.fillMaxSize().padding(pad)) { ViewForm(app, entry, m, list) }
            m.error != null -> Box(Modifier.padding(pad)) { Failure(m.error) { m.load() } }
            else -> Skeleton(8, Modifier.padding(pad).padding(gutter, 4.dp))
        }
    }

    ask?.let { AskDialog(it) { ask = null } }
    m.row?.let { RowSheet(app, m, it) }
    when (sheet) {
        "print" -> PrintSheet(app, m) { sheet = "" }
        "more" -> MoreSheet(app, m, { ask = it }, { sheet = it }) { if (sheet == "more") sheet = "" }
        "assign" -> LinkSheet(app, "User", tr("Assign to"), onClose = { sheet = "" }) { user, _ -> m.assign(user) }
        "share" -> LinkSheet(app, "User", tr("Share with"), onClose = { if (sheet == "share") sheet = "" }) { user, _ -> colleague = user; sheet = "rights" }
        "rights" -> OptionSheet(tr("Share with {0}", colleague), listOf(Option(tr("Can read"), "eye") { m.share(colleague, false) }, Option(tr("Can read and change"), "pencil") { m.share(colleague, true) })) { sheet = "" }
        "next" -> OptionSheet(tr("Create from {0}", m.name), nextDocuments(app, dt, m.doc).map { (label, method) -> Option(tr(label), "file-plus") { m.make(method, label) } }) { sheet = "" }
        "workflow" -> OptionSheet(tr("Move {0}", m.name), m.transitions.map { t ->
            Option(tr(t.str("action")), "arrow-right", tr("Becomes {0}", tr(t.str("next_state")))) { m.move(t.str("action")) }
        }) { sheet = "" }
        "comment" -> CommentSheet(m) { sheet = "" }
        "email" -> EmailSheet(m) { sheet = "" }
        "rename" -> RenameSheet(m) { sheet = "" }
        "tags" -> TagSheet(m) { sheet = "" }
        "items" -> ItemsSheet(app, m) { sheet = "" }
        "remove" -> OptionSheet(tr("People and files"), removals(m)) { sheet = "" }
    }
}

/** Only what moves this document forward. Everything else is in the menu. */
@Composable
private fun FormActions(app: App, m: FormModel, ask: (Ask) -> Unit, open: (String) -> Unit) {
    if (!app.writable) return
    if (m.editing) return ActionBar {
        val gaps = m.gaps
        // Tapping what is missing leads to it.
        val say = if (gaps > 0) (if (gaps == 1) tr("1 required field left  ›") else tr("{0} required fields left  ›", gaps)) else if (m.fresh) tr("Ready to save") else if (m.dirty) tr("Not saved yet") else tr("No changes")
        Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).clickable(gaps > 0, tr("Show the first one")) { m.tried++ }, Alignment.CenterStart) { Txt(say, if (gaps > 0) Type.smallStrong else Type.small, if (gaps > 0) erp.accent else erp.faint) }
        Btn(if (m.stage == 1) tr("Update") else tr("Save"), busy = m.busy, enabled = m.dirty || m.fresh, icon = "check") { m.save(if (m.stage == 1) "Update" else "Save") }
    }
    // On the shop floor the next step of the work comes first. Editing moves to the menu.
    if (flowActs(app, m)) return ActionBar { FlowActions(app, m) }
    val submit = m.workflow == null && m.submittable && m.stage == 0 && m.rights.flag("submit")
    val next = (m.stage == 1 || !m.submittable) && nextDocuments(app, m.dt, m.doc).isNotEmpty()
    val move = m.transitions.isNotEmpty()
    val amend = m.stage == 2 && m.rights.flag("amend") && app.can("create", m.dt)
    if (!m.canEdit && !submit && !next && !move && !amend) return
    ActionBar {
        val side = Modifier.weight(1f)
        if (m.canEdit) Btn(if (m.stage == 1) tr("Update") else tr("Edit"), side, if (submit || next || move) Look.Plain else Look.Main, "pencil", !m.busy) { m.editing = true }
        if (submit) Btn(tr("Submit"), side, icon = "check", busy = m.busy) {
            ask(Ask(tr("Submit {0}?", m.name), tr("Most fields lock after this, and stock or accounts may be posted."), tr("Submit")) { m.save("Submit") })
        }
        if (move) Btn(if (m.transitions.size == 1) tr(m.transitions[0].str("action")) else tr("Next step"), side, icon = "arrow-right", busy = m.busy) { open("workflow") }
        else if (next) nextDocuments(app, m.dt, m.doc).let { ways ->
            if (ways.size == 1) Btn(tr(ways[0].first), side, icon = "file-plus", busy = m.busy) { m.make(ways[0].second, ways[0].first) }
            else Btn(tr("Create"), Modifier.weight(1.5f), icon = "file-plus", busy = m.busy, menu = true) { open("next") }
        }
        if (amend) Btn(tr("Amend"), side, icon = "copy", busy = m.busy) { m.copy(true) }
    }
}

// Reading -------------------------------------------------------------------------------------------

@Composable
private fun ViewForm(app: App, entry: Entry, m: FormModel, list: LazyListState) {
    var empty by rememberSaveable { mutableStateOf(false) }
    val shownTabs = remember(m.version, empty) { m.tabs.filter { t -> m.visible(t.head) && t.sections.any { shown(m, it, empty).isNotEmpty() } } }
    // The document's own tabs stay together and in the order the desk has them.
    val own = shownTabs.map { it.title }.distinct()
    val names = own + if (m.single) emptyList() else listOf(LINKS, ACTIVITY)
    val current = m.tab.takeIf { it in names } ?: names.firstOrNull().orEmpty()
    // Beyond the first tab only the name and status stay, so there is room for what was asked for.
    val full = current == names.firstOrNull()
    LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(bottom = 28.dp)) {
        item("head") {
            Column {
                Summary(app, m, full)
                AnimatedVisibility(full) { FlowPanel(app, m, Modifier.padding(horizontal = gutter)) }
            }
        }
        stickyHeader("tabs") {
            TextTabs(names, current) { m.tab = it }
        }
        when (current) {
            LINKS -> item("links") { LinkedDocuments(app, entry, m) }
            ACTIVITY -> activity(app, m)
            else -> {
                shownTabs.filter { it.title == current }.flatMap { it.sections }.forEachIndexed { i, s ->
                    val fields = shown(m, s, empty)
                    if (fields.isNotEmpty() && m.visible(s.head)) item("section$current$i") { ViewSection(app, m, s.head?.str("label").orEmpty(), fields, i == 0) }
                }
                item("empty") {
                    Box(Modifier.fillMaxWidth().padding(top = 6.dp), Alignment.Center) {
                        Row(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable { empty = !empty }.padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            ErpIcon(if (empty) "eye-off" else "eye", erp.faint, 17.dp)
                            Txt(if (empty) tr("Hide empty fields") else tr("Show empty fields"), Type.smallStrong, erp.faint)
                        }
                    }
                }
            }
        }
    }
}

private val noise = setOf("naming_series", "amended_from", "title")

/** Fields worth reading. Empty ones and housekeeping stay out unless asked for. */
private fun shown(m: FormModel, s: FormSection, empty: Boolean): List<JSONObject> = s.fields.filter { f ->
    val key = f.str("fieldname")
    val kind = f.str("fieldtype")
    m.visible(f) && kind !in setOf("Button", "HTML", "Image", "Heading", "Vue Component") && when {
        kind in FormModel.tables -> empty || m.doc.rows(key).isNotEmpty()
        empty -> true
        key in m.told -> false
        kind == "Check" -> m.doc.flag(key)
        f.str("fieldtype") in listOf("Currency", "Float", "Int", "Percent") -> m.doc.num(key) != 0.0
        // The heading already says what this is called.
        else -> m.text.str(key).let { v -> v.isNotBlank() && v != m.title && (v != m.name || kind == "Link") } && key !in noise
    }
}

@Composable
private fun Summary(app: App, m: FormModel, full: Boolean) {
    val status = m.text.str("_status")
    val totals = m.meta.rows("fields").filter { f -> f.str("fieldtype") == "Currency" && f.flag("in_list_view") && !f.flag("hidden") && m.doc.num(f.str("fieldname")) != 0.0 }
        .ifEmpty { m.meta.rows("fields").filter { it.str("fieldname") in listOf("grand_total", "total_amount", "paid_amount") && m.doc.num(it.str("fieldname")) != 0.0 } }.take(2)
    Column(Modifier.fillMaxWidth().padding(horizontal = gutter).padding(bottom = 10.dp)) {
        SelectionContainer { Txt(m.title, Type.document, lines = if (full) 3 else 1) }
        FlowRow(Modifier.padding(top = 5.dp), Arrangement.spacedBy(14.dp), Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            if (status.isNotBlank()) Pill(status, m.text.str("_tone"), Type.smallStrong)
            Txt(listOf(m.name.takeIf { it != m.title }.orEmpty(), app.agoWords(m.doc.str("modified")))
                .filter { it.isNotBlank() }.joinToString("  ·  "), Type.small, erp.faint, lines = 1)
        }
        if (!full) return@Column
        val people = m.info.rows("assignments").map { it.str("owner") }.filter { it.isNotBlank() }
        if (totals.isEmpty() && people.isEmpty()) return@Column
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(24.dp), Alignment.Bottom) {
            for (f in totals) Column(if (roomy && totals.size > 1) Modifier.weight(1f) else Modifier) { Txt(round(m.text.str(f.str("fieldname"))), Type.amount, lines = 1, fit = true); Txt(f.label(), Type.small, erp.faint, lines = 1) }
            if (people.isNotEmpty()) Row(Modifier.weight(1f), if (totals.isEmpty()) Arrangement.Start else Arrangement.End, Alignment.CenterVertically) {
                fun called(id: String) = m.info.optJSONObject("user_info")?.optJSONObject(id)?.str("fullname").orEmpty().ifBlank { id.substringBefore('@') }
                people.take(3).forEach { Avatar(called(it), 24.dp); Spacer(Modifier.width(4.dp)) }
                Txt(if (people.size == 1 && people[0] == app.user) tr("Assigned to you") else people.joinToString { if (it == app.user) tr("You") else called(it) }, Type.small, erp.soft, Modifier.padding(start = 4.dp), 1)
            }
        }
    }
}

@Composable
private fun ViewSection(app: App, m: FormModel, title: String, fields: List<JSONObject>, first: Boolean) {
    Column(Modifier.padding(horizontal = gutter)) {
        if (!first) Box(Modifier.padding(top = 10.dp)) { Divider(0.dp) }
        val (plainFields, big) = fields.partition { it.str("fieldtype") !in FormModel.tables }
        if (title.isNotBlank()) Heading(title, Modifier.padding(top = 10.dp)) else Spacer(Modifier.height(6.dp))
        if (plainFields.isNotEmpty()) Rows { Cells(app, m, plainFields) }
        big.forEachIndexed { i, t -> ViewTable(app, m, t, Modifier.padding(top = if (i > 0 || plainFields.isNotEmpty()) 8.dp else 0.dp), heading = title.isBlank() || big.size > 1 || plainFields.isNotEmpty()) }
    }
}

/** What a field says, and what a tap on it does. */
private class Said(val label: String, val value: String, val code: String, val blank: Boolean, val long: Boolean, val open: (() -> Unit)?) {
    /** Short enough to share its line, as fields do on the desk. */
    val short get() = !long && code.isBlank() && label.length <= 22 && value.length <= 18
}

private fun said(app: App, m: FormModel, f: JSONObject): Said {
    val key = f.str("fieldname")
    val kind = f.str("fieldtype")
    val raw = m.doc.str(key)
    val value = m.text.str(key)
    val target = when (kind) { "Link" -> f.str("options"); "Dynamic Link" -> m.doc.str(f.str("options")); else -> "" }
    val open: (() -> Unit)? = when {
        raw.isBlank() -> null
        target.isNotBlank() && app.can("read", target) -> ({ app.openDoc(target, raw) })
        kind in listOf("Attach", "Attach Image") -> ({ app.media.open(raw) })
        kind == "Phone" || f.str("options") == "Phone" -> ({ app.external("tel:" + raw.filter { it.isDigit() || it == '+' }) })
        f.str("options") == "Email" -> ({ app.external("mailto:$raw") })
        else -> null
    }
    // "CUST-002" means little to a person, so a link leads with the name kept next to it.
    val named = nameField(m.meta.rows("fields"), f, m.dt)?.let { m.text.str(it.str("fieldname")) }.orEmpty()
    val shown = when { named.isNotBlank() -> named; kind == "Check" && value.isBlank() -> tr("No"); kind in listOf("Attach", "Attach Image") -> raw.substringAfterLast('/'); else -> (if (kind == "Select") tr(value) else value).ifBlank { tr("Not set") } }
    return Said(f.label(), shown, value.takeIf { named.isNotBlank() && it != named }.orEmpty(), value.isBlank() && kind != "Check", kind in longKinds && value.length > 40, open)
}

/** Labels over values, two to a line where both are short. */
@Composable
private fun Cells(app: App, m: FormModel, fields: List<JSONObject>) {
    val all = fields.map { said(app, m, it) }
    val alone = roomy
    var i = 0
    Column(Modifier.padding(bottom = 4.dp)) {
        while (i < all.size) {
            val a = all[i]
            val b = all.getOrNull(i + 1)?.takeIf { !alone && a.short && it.short }
            Row(Modifier.fillMaxWidth()) {
                Cell(a, Modifier.weight(1f))
                if (b != null) Cell(b, Modifier.weight(1f), 6.dp)
            }
            i += if (b != null) 2 else 1
        }
    }
}

@Composable
private fun Cell(s: Said, modifier: Modifier, start: Dp = gutter) {
    val tap = if (s.open == null) Modifier else Modifier.clickable(onClickLabel = tr("Open"), onClick = s.open)
    Row(modifier.then(tap).heightIn(min = 48.dp).padding(start = start, end = gutter, top = 7.dp, bottom = 7.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Txt(s.label, Type.small, erp.faint, lines = if (s.long) 1 else 2)
            val text = @Composable { Txt(s.value, Type.body, if (s.blank) erp.faint else erp.ink, Modifier.padding(top = 1.dp), if (s.long) 40 else 4) }
            if (s.open == null) SelectionContainer { text() } else text()
            if (s.code.isNotBlank()) Txt(s.code, Type.small, erp.faint, lines = 1)
        }
        if (s.open != null) ErpIcon("arrow-up-right", erp.faint, 17.dp)
    }
}

private val longKinds = setOf("Text Editor", "Small Text", "Text", "Long Text", "HTML Editor", "Markdown Editor", "Code", "JSON")

/** What a table row says at a glance: what it is, how many, and what it comes to. */
class RowFace(val title: String, val detail: String, val figure: String)

fun rowFace(child: JSONObject, text: JSONObject): RowFace {
    val fields = child.rows("fields").filter { !it.flag("hidden") && it.str("fieldtype") !in setOf("Section Break", "Column Break", "Tab Break", "HTML", "Button", "Image", "Check") && text.str(it.str("fieldname")).isNotBlank() }
    val listed = fields.filter { it.flag("in_list_view") }.ifEmpty { fields.take(4) }
    val lead = listed.firstOrNull { it.str("fieldtype") in setOf("Link", "Data", "Dynamic Link", "Small Text", "Select") } ?: listed.firstOrNull() ?: return RowFace(tr("Row"), "", "")
    val figure = listed.lastOrNull { it.str("fieldtype") == "Currency" } ?: listed.lastOrNull { it.str("fieldtype") in setOf("Float", "Int", "Percent") }
    val nameKey = lead.str("fieldname").replace("_code", "_name")
    val better = text.str(nameKey).takeIf { it.isNotBlank() && nameKey != lead.str("fieldname") }
    val code = text.str(lead.str("fieldname"))
    val detail = listOfNotNull(code.takeIf { better != null && better != code }) + listed.filter { it !== lead && it !== figure }.map { f ->
        val v = text.str(f.str("fieldname"))
        when {
            f.str("fieldname") == "qty" && text.str("rate").isNotBlank() -> (v + " " + text.str("uom")).trim() + " × " + text.str("rate").removeSuffix(".00")
            f.str("fieldname") == "rate" && text.has("qty") -> ""
            f.str("fieldname") == "qty" -> (v + " " + text.str("uom").ifBlank { text.str("stock_uom") }).trim()
            f.str("fieldname") == "uom" && text.has("qty") -> ""
            f.str("fieldtype") in setOf("Float", "Int", "Percent", "Currency") -> "${f.label()} $v"
            else -> v
        }
    }
    val unit = if (figure?.str("fieldname") == "qty") " " + text.str("uom").ifBlank { text.str("stock_uom") } else ""
    return RowFace(plain(better ?: code), detail.filter { it.isNotBlank() && it != (better ?: code) }.distinct().take(4).joinToString("  ·  "), figure?.let { text.str(it.str("fieldname")) + unit }.orEmpty().trim())
}

@Composable
fun ViewTable(app: App, m: FormModel, table: JSONObject, modifier: Modifier = Modifier, heading: Boolean = true, editable: Boolean = false) {
    m.version
    val key = table.str("fieldname")
    val rows = m.doc.rows(key)
    val texts = m.childText.rows(key)
    val child = m.child(table)
    var all by rememberSaveable(key) { mutableStateOf(false) }
    Column(modifier) {
        if (heading) Heading(table.label() + if (rows.size > 1) "  ${rows.size}" else "")
        Rows {
            if (rows.isEmpty()) Txt(if (editable) tr("Nothing added yet") else tr("Empty"), Type.body, erp.faint, Modifier.padding(gutter, 14.dp))
            rows.take(if (all) rows.size else 8).forEachIndexed { i, _ ->
                if (i > 0) Divider()
                val face = if (child == null) RowFace(tr("Row {0}", i + 1), "", "") else rowFace(child, texts.getOrNull(i) ?: JSONObject())
                Row(Modifier.fillMaxWidth().clickable { m.openRow(table, i) }.heightIn(min = 56.dp).padding(horizontal = gutter, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Txt(face.title.ifBlank { tr("Row {0}", i + 1) }, Type.body, lines = 1)
                        if (face.detail.isNotBlank()) Txt(face.detail, Type.small, erp.faint, lines = 2)
                    }
                    if (face.figure.isNotBlank()) Txt(round(face.figure), Type.money, lines = 1)
                }
            }
            if (rows.size > 8 && !all) { Divider(0.dp); Btn(tr("Show all {0}", rows.size), Modifier.fillMaxWidth(), Look.Quiet) { all = true } }
        }
    }
}

// Linked documents ----------------------------------------------------------------------------------

@Composable
private fun LinkedDocuments(app: App, entry: Entry, m: FormModel) {
    val board = m.meta.optJSONObject("__dashboard") ?: JSONObject()
    val groups = board.rows("transactions").map { it.str("label") to it.list("items").filter { dt -> app.can("read", dt) } }.filter { it.second.isNotEmpty() }
    if (groups.isEmpty()) return Empty("link", tr("No linked documents"), tr("This kind of document has no related lists."))
    val load = entry.model("links") {
        Load(entry.scope) { saved -> app.get("frappe.desk.notifications.get_open_count", obj("doctype" to m.dt, "name" to m.name), saved).optJSONObject("message")?.optJSONObject("count") ?: JSONObject() }
    }
    val inside = load.data?.rows("internal_links_found").orEmpty().associateBy { it.str("doctype") }
    val outside = load.data?.rows("external_links_found").orEmpty().groupBy { it.str("doctype") }.mapValues { (_, v) -> v.maxOf { it.optInt("count") } }
    val fields = board.optJSONObject("non_standard_fieldnames") ?: JSONObject()
    fun count(dt: String) = inside[dt]?.optInt("count") ?: outside[dt] ?: 0
    fun open(dt: String) {
        val names = inside[dt]?.optJSONArray("names")
        val filter = if (names != null) org.json.JSONArray().put(org.json.JSONArray().put("name").put("in").put(names))
            else where(fields.str(dt).ifBlank { board.str("fieldname") } to m.name)
        app.openList(dt, filter)
    }
    val busy = load.data == null && load.busy
    Column(Modifier.padding(horizontal = gutter)) {
        val found = groups.flatMap { it.second }.distinct().filter { count(it) > 0 }
        if (busy) Skeleton(4)
        else if (found.isEmpty()) Empty("link", tr("Nothing linked yet"), tr("Documents made from this one will show here."))
        else for ((label, items) in groups) {
            val here = items.filter { count(it) > 0 }
            if (here.isEmpty()) continue
            Heading(label.ifBlank { tr("Related") }, Modifier.padding(top = 10.dp))
            Rows { here.forEachIndexed { i, dt -> if (i > 0) Divider(48.dp); NavRow(tr(dt), icon = app.look(dt).first, trailing = { Txt(count(dt).toString(), Type.strong, erp.soft); ErpIcon("chevron-right", erp.faint, 18.dp) }) { open(dt) } } }
        }
    }
}

// Activity ------------------------------------------------------------------------------------------

private class Moment(val who: String, val time: String, val text: String, val icon: String, val said: Boolean)

private fun moments(m: FormModel): List<Moment> {
    val out = mutableListOf<Moment>()
    for (c in m.info.rows("comments")) out += Moment(c.str("comment_by").ifBlank { c.str("owner") }, c.str("creation"), plain(c.str("content")), "message-square", true)
    for (c in m.info.rows("communications")) out += Moment(c.str("sender_full_name").ifBlank { c.str("sender") }, c.str("communication_date").ifBlank { c.str("creation") }, listOf(c.str("subject"), plain(c.str("content")).take(400)).filter { it.isNotBlank() }.joinToString("\n"), "mail", true)
    for (v in m.info.rows("versions")) {
        val data = runCatching { JSONObject(v.str("data")) }.getOrNull() ?: continue
        val changed = data.optJSONArray("changed")
        val lines = (0 until (changed?.length() ?: 0)).mapNotNull { changed?.optJSONArray(it) }.map { c ->
            val label = m.meta.rows("fields").firstOrNull { it.str("fieldname") == c.optString(0) }?.label() ?: c.optString(0).replace('_', ' ')
            "$label: ${plain(c.optString(1)).ifBlank { "empty" }.take(60)} → ${plain(c.optString(2)).ifBlank { "empty" }.take(60)}"
        }
        val rows = (data.optJSONArray("added")?.length() ?: 0) + (data.optJSONArray("removed")?.length() ?: 0) + (data.optJSONArray("row_changed")?.length() ?: 0)
        val text = (lines.take(4) + listOfNotNull(tr("and {0} more", lines.size - 4).takeIf { lines.size > 4 }, tr("{0} table rows changed", rows).takeIf { rows > 0 })).joinToString("\n")
        if (text.isNotBlank()) out += Moment(v.str("owner"), v.str("creation"), text, "pencil", false)
    }
    out += Moment(m.doc.str("owner"), m.doc.str("creation"), tr("Created this"), "plus", false)
    return out.sortedByDescending { it.time }
}

private fun LazyListScope.activity(app: App, m: FormModel) {
    item("files") { Files(app, m) }
    itemsIndexed(moments(m)) { i, e ->
        val name = m.info.optJSONObject("user_info")?.optJSONObject(e.who)?.str("fullname").orEmpty().ifBlank { e.who.substringBefore('@') }
        Row(Modifier.padding(horizontal = gutter).padding(top = if (i == 0) 18.dp else 16.dp), Arrangement.spacedBy(12.dp)) {
            Avatar(name, 32.dp)
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Txt(name, Type.smallStrong, lines = 1); Txt(app.ago(e.time), Type.small, erp.faint) }
                Txt(e.text, if (e.said) Type.body else Type.small, if (e.said) erp.ink else erp.soft, Modifier.padding(top = 2.dp), 12)
            }
        }
    }
}

@Composable
private fun Files(app: App, m: FormModel) {
    val files = m.info.rows("attachments")
    if (files.isEmpty()) return
    Column(Modifier.padding(horizontal = gutter).padding(top = 10.dp)) {
        Heading(tr("Files"), action = if (m.canWrite) tr("Add") else "") { app.media.attach(m.dt, m.name) { m.load() } }
        if (files.isNotEmpty()) Rows {
            files.forEachIndexed { i, f ->
                if (i > 0) Divider(48.dp)
                val url = f.str("file_url")
                val image = url.substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "png", "webp", "gif")
                NavRow(f.str("file_name").ifBlank { url.substringAfterLast('/') }, icon = if (image) "image" else "paperclip") { app.media.open(url, f.str("file_name")) }
            }
        }
    }
}

@Composable
private fun RowScope.CommentBox(app: App, m: FormModel) {
    var text by rememberSaveable { mutableStateOf("") }
    if (m.canWrite) IconBtn("paperclip", tr("Attach a file or photo"), erp.soft) { app.media.attach(m.dt, m.name) { m.load() } }
    Field("", text, Modifier.weight(1f), tr("Write a comment"), lines = if (text.length > 40) 2 else 1, trailing = {
        IconBtn("send", tr("Post comment"), enabled = text.isNotBlank() && !m.busy) { m.comment(text.trim()) { text = "" } }
    }) { text = it }
}

@Composable
private fun CommentSheet(m: FormModel, onClose: () -> Unit) {
    var text by remember { mutableStateOf("") }
    Sheet(tr("Comment on {0}", m.name), onClose, footer = { Row(Modifier.padding(gutter, 10.dp)) { Btn(tr("Post"), Modifier.fillMaxWidth(), enabled = text.isNotBlank(), busy = m.busy) { m.comment(text.trim(), onClose) } } }) {
        Field("", text, hint = tr("Write a comment"), lines = 4) { text = it }
    }
}

// Sheets --------------------------------------------------------------------------------------------

@Composable
private fun PrintSheet(app: App, m: FormModel, onClose: () -> Unit) {
    OptionSheet(tr("Print as PDF"), m.printFormats.map { f ->
        Option(f, "file-text") { app.media.download("/api/method/frappe.utils.print_format.download_pdf", obj("doctype" to m.dt, "name" to m.name, "format" to f), "${m.name}.pdf") }
    }, onClose)
}

@Composable
private fun MoreSheet(app: App, m: FormModel, ask: (Ask) -> Unit, open: (String) -> Unit, onClose: () -> Unit) {
    val list = mutableListOf<Option>()
    if (flowActs(app, m)) {
        if (m.canEdit) list += Option(tr("Edit"), "pencil") { m.editing = true }
        if (m.submittable && m.stage == 0 && m.workflow == null && m.rights.flag("submit")) list += Option(tr("Submit"), "check") {
            ask(Ask(tr("Submit {0}?", m.name), tr("Most fields lock after this, and stock or accounts may be posted."), tr("Submit")) { m.save("Submit") })
        }
    }
    if (mayChangeItems(m)) list += Option(tr("Change items"), "list-plus") { open("items") }
    if (app.writable && !m.single) {
        list += Option(tr("Comment"), "message-square") { open("comment") }
        list += Option(tr("Assign to someone"), "user-plus") { open("assign") }
        if (m.rights.flag("share")) list += Option(tr("Share with a colleague"), "users") { open("share") }
        if (m.canWrite) list += Option(tr("Attach a file or photo"), "paperclip") { app.media.attach(m.dt, m.name) { m.load() } }
        if (m.rights.flag("email")) list += Option(tr("Send by email"), "mail") { open("email") }
        list += Option(tr("Tags"), "tag", m.tags.joinToString()) { open("tags") }
        if (removals(m).isNotEmpty()) list += Option(tr("Remove people or files"), "user-minus") { open("remove") }
        val following = m.info.flag("is_document_followed")
        list += Option(if (following) tr("Stop following") else tr("Follow"), if (following) "bell-off" else "bell") { m.follow(!following) }
        if (app.can("create", m.dt)) list += Option(tr("Duplicate"), "copy") { m.copy(false) }
        if (m.meta.flag("allow_rename") && m.canWrite) list += Option(tr("Rename"), "text-cursor-input") { open("rename") }
        list += statusChanges(m, ask)
    }
    if (!m.single) list += Option(tr("Share link"), "share-2") { app.media.shareText(app.site + app.deskPath(m.dt, m.name)) }
    list += Option(tr("Open in browser"), "external-link") { app.desk(app.deskPath(m.dt, m.name)) }
    if (app.writable && !m.single) {
        if (m.submittable && m.stage == 1 && m.workflow == null && m.rights.flag("cancel")) list += Option(tr("Cancel document"), "ban", danger = true) {
            ask(Ask(tr("Cancel {0}?", m.name), tr("This reverses what the document posted. It cannot be submitted again, only amended."), tr("Cancel it"), true) { m.save("Cancel") })
        }
        if (m.stage != 1 && m.rights.flag("delete")) list += Option(tr("Delete"), "trash", danger = true) {
            ask(Ask(tr("Delete {0}?", m.name), tr("This cannot be undone."), tr("Delete"), true) { m.delete() })
        }
    }
    OptionSheet(m.name, list, onClose)
}
