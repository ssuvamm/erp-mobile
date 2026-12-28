package `in`.lumevo.erp

import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.VerticalDivider
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.border
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.graphics.Bitmap
import android.graphics.Paint
import android.util.Base64
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.LocalTime

@Composable
fun EditForm(app: App, m: FormModel, pad: PaddingValues) {
    var tab by rememberSaveable { mutableStateOf("") }
    var every by rememberSaveable { mutableStateOf(false) }
    val version = m.version
    // New documents start with what must be filled in and what lists show. The rest is a tap away.
    val useful = remember(version, every) {
        fun wanted(f: JSONObject): Boolean = m.visible(f) && f.str("fieldtype") !in setOf("HTML", "Button", "Image", "Vue Component") && (every || !m.locked(f) || f.str("fieldtype") in FormModel.tables)
        m.tabs.filter { m.visible(it.head) }.map { t -> t to t.sections.filter { m.visible(it.head) }.map { s -> s to s.fields.filter(::wanted) }.filter { it.second.isNotEmpty() } }.filter { it.second.isNotEmpty() }
    }
    val names = useful.map { it.first.title }
    val current = tab.takeIf { it in names } ?: names.firstOrNull().orEmpty()
    val list = rememberLazyListState()
    // A save that is missing something leads to the first gap.
    val under = with(androidx.compose.ui.platform.LocalDensity.current) { 56.dp.roundToPx() }
    LaunchedEffect(m.tried) {
        if (m.tried == 0) return@LaunchedEffect
        for ((t, sections) in useful) {
            val i = sections.indexOfFirst { (_, f) -> f.any(m::empty) }
            if (i < 0) continue
            tab = t.title
            delay(60)
            list.animateScrollToItem(i + if (names.size > 1) 1 else 0, if (names.size > 1) -under else 0)
            break
        }
    }
    LazyColumn(Modifier.fillMaxSize().padding(pad), list, PaddingValues(bottom = 28.dp)) {
        if (names.size > 1) stickyHeader("tabs") {
            TextTabs(names, current, marked = useful.associate { (t, s) -> t.title to s.sumOf { (_, f) -> f.count(m::empty) } }.filterValues { it > 0 }, alarm = m.tried > 0) { tab = it }
        }
        if (m.fresh && m.meta.str("autoname").equals("prompt", true)) item("name") {
            Column(Modifier.padding(gutter, 10.dp)) { Field("Name *", m.doc.str("__newname")) { m.set("__newname", it) } }
        }
        useful.filter { it.first.title == current }.flatMap { it.second }.forEachIndexed { i, (section, fields) ->
            item("$current/$i") {
                var open by rememberSaveable { mutableStateOf(section.head?.flag("collapsible") != true || fields.any { m.required(it) }) }
                Column(Modifier.padding(horizontal = gutter)) {
                    if (i > 0) Divider(0.dp)
                    Column(Modifier.fillMaxWidth()) {
                        val title = section.head?.str("label").orEmpty()
                        if (title.isNotBlank()) Row(Modifier.fillMaxWidth().then(if (section.head?.flag("collapsible") == true) Modifier.clickable { open = !open } else Modifier).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                            val need = fields.any { it.str("fieldtype") in FormModel.tables && it.label() == title && m.required(it) }
                            Row(Modifier.weight(1f)) { Txt(title, Type.heading); if (need) Txt(" *", Type.heading, erp.danger, Modifier.semantics { contentDescription = "required" }) }
                            if (section.head?.flag("collapsible") == true) ErpIcon(if (open) "chevron-up" else "chevron-down", erp.faint, 18.dp, if (open) "Close" else "Open")
                        }
                        if (open) Column(Modifier.padding(bottom = 18.dp, top = if (title.isBlank()) 14.dp else 0.dp), Arrangement.spacedBy(16.dp)) {
                            for (line in lines(fields, roomy)) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { for (f in line) key(f.str("fieldname")) { Box(Modifier.weight(1f)) {
                                if (f.str("fieldtype") in FormModel.tables) EditTable(app, m, f, f.label() != title)
                                else EditField(app, m, f, m.doc, m.text, m.required(f), m.locked(f), m.meta.rows("fields"), { k, v -> m.set(k, v) }) { target, v, label -> m.link(f, target, v, label) }
                            } } }
                        }
                    }
                }
            }
        }
        item("every") { Box(Modifier.fillMaxWidth(), Alignment.Center) { Btn(if (every) "Only fields I can change" else "Show locked fields", look = Look.Quiet, icon = if (every) "eye-off" else "eye") { every = !every } } }
    }
}

@Composable
private fun EditTable(app: App, m: FormModel, table: JSONObject, labelled: Boolean) {
    m.version
    Column {
        if (labelled) FieldLabel(table.label() + if (m.required(table)) " *" else "")
        val key = table.str("fieldname")
        val rows = m.doc.rows(key)
        val child = m.child(table)
        val texts = m.childText.rows(key)
        val wrong = m.tried > 0 && m.empty(table)
        Column(if (wrong) Modifier.clip(RoundedCornerShape(12.dp)).border(2.dp, erp.danger, RoundedCornerShape(12.dp)) else Modifier) {
            rows.forEachIndexed { i, _ ->
                if (i > 0) Divider(0.dp)
                val face = if (child == null) RowFace("Row ${i + 1}", "", "") else rowFace(child, texts.getOrNull(i) ?: JSONObject())
                Row(Modifier.fillMaxWidth().clickable { m.openRow(table, i) }.heightIn(min = 54.dp).padding(vertical = 9.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Txt(face.title.ifBlank { "Row ${i + 1}" }, Type.body, lines = 1); if (face.detail.isNotBlank()) Txt(face.detail, Type.small, erp.faint, lines = 1) }
                    Txt(round(face.figure), Type.money, lines = 1)
                    if (!m.locked(table)) ErpIcon("chevron-right", erp.faint, 17.dp)
                }
            }
            if (!m.locked(table)) {
                Row(Modifier.padding(top = if (rows.isEmpty()) 0.dp else 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(erp.field), verticalAlignment = Alignment.CenterVertically) {
                    Btn("Add ${singular(table.label())}", Modifier.weight(1f), Look.Quiet, "plus") { m.addRow(table) }
                    if (child?.rows("fields")?.any { it.str("fieldname") == "item_code" } == true) VerticalDivider(Modifier.height(26.dp), 1.dp, erp.track)
                    if (child?.rows("fields")?.any { it.str("fieldname") == "item_code" } == true) IconBtn("scan-barcode", "Scan an item to add", erp.accent) {
                        app.media.scan { raw -> app.run(m.scope) { app.lookUp(raw)?.let { hit -> if (hit.str("item_code").isBlank()) app.say("Scan an item, not a warehouse.") else m.addRow(table, app.scannedRow(m.dt, hit)) } } }
                    }
                }
            }
        }
    }
}

private fun singular(label: String): String = label.lowercase().let { if (it.endsWith("ies")) it.dropLast(3) + "y" else if (it.endsWith("s") && !it.endsWith("ss")) it.dropLast(1) else it }

private val brief = setOf("Date", "Time", "Int", "Float", "Percent", "Currency")

/** Two short fields next to each other share a line, as on the desk. A quantity needs its own for the buttons. */
private fun lines(fields: List<JSONObject>, alone: Boolean): List<List<JSONObject>> {
    fun short(f: JSONObject) = f.str("fieldtype") in brief && f.str("fieldname") != "qty" && f.label().length <= 20 && f.str("description").isBlank()
    val out = mutableListOf<List<JSONObject>>()
    var i = 0
    while (i < fields.size) {
        val pair = !alone && short(fields[i]) && fields.getOrNull(i + 1)?.let(::short) == true
        out += if (pair) listOf(fields[i], fields[i + 1]) else listOf(fields[i])
        i += if (pair) 2 else 1
    }
    return out
}

/** View or edit one table row. Nothing reaches the document until Done. */
@Composable
fun RowSheet(app: App, m: FormModel, edit: RowEdit) {
    var version by remember(edit) { mutableIntStateOf(0) }
    var states by remember(edit) { mutableStateOf<JSONObject?>(null) }
    var text by remember(edit) { mutableStateOf(JSONObject()) }
    var every by remember(edit) { mutableStateOf(false) }
    val editing = m.editing && !m.locked(edit.table)
    LaunchedEffect(edit, version) {
        if (version > 0) delay(120)
        try { m.rowState(edit).let { states = it.first; text = it.second } } catch (e: ErpError) { app.say(e.message.orEmpty()) }
    }
    val fields = edit.child.rows("fields")
    fun visible(f: JSONObject) = states?.optJSONObject(f.str("fieldname"))?.flag("visible") ?: !f.flag("hidden")
    val face = rowFace(edit.child, text)
    Sheet(if (edit.isNew) "Add ${singular(edit.table.label())}" else face.title.ifBlank { "Row ${edit.index + 1}" }, { m.row = null }, footer = {
        if (editing) Row(Modifier.padding(gutter, 10.dp), Arrangement.spacedBy(10.dp)) {
            if (!edit.isNew) Btn("Remove", Modifier.weight(1f), Look.Danger, "trash") { m.dropRow(edit) }
            val sum = text.str("amount").ifBlank { text.str("basic_amount") }.takeIf { edit.row.num("amount") != 0.0 || edit.row.num("basic_amount") != 0.0 }
            Btn((if (edit.isNew) "Add" else "Done") + if (sum == null) "" else "  ·  ${round(sum)}", Modifier.weight(1.4f), icon = "check") { m.keepRow(edit) }
        }
    }) {
        version
        if (states == null) return@Sheet Skeleton(5)
        val inputs = fields.filter { it.str("fieldtype") !in setOf("Section Break", "Column Break", "Tab Break", "Fold", "HTML", "Button", "Image", "Table", "Table MultiSelect") && visible(it) }
        if (!editing) {
            val told = inputs.mapNotNull { nameField(fields, it, edit.child.str("name"))?.str("fieldname") }
            val filled = inputs.filter { f -> f.str("fieldname") !in told && text.str(f.str("fieldname")).let { v -> v.isNotBlank() && !(f.str("fieldtype") == "Check" && v == "No") && !(f.str("fieldtype") in setOf("Currency", "Float", "Int", "Percent") && edit.row.num(f.str("fieldname")) == 0.0) } }
            Rows {
                filled.forEachIndexed { i, f ->
                    if (i > 0) Divider()
                    val target = if (f.str("fieldtype") == "Link") f.str("options") else ""
                    val go = target.isNotBlank() && app.can("read", target)
                    val value = text.str(f.str("fieldname"))
                    val named = nameField(fields, f, edit.child.str("name"))?.let { text.str(it.str("fieldname")) }.orEmpty().ifBlank { value }
                    Row(Modifier.fillMaxWidth().clickable(go) { m.row = null; app.openDoc(target, edit.row.str(f.str("fieldname"))) }.heightIn(min = 46.dp).padding(gutter, 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                        Txt(f.label(), Type.small, erp.faint, Modifier.weight(0.42f))
                        Column(Modifier.weight(0.58f), horizontalAlignment = Alignment.End) {
                            Txt(named, Type.body, erp.ink, lines = 6, align = androidx.compose.ui.text.style.TextAlign.End)
                            if (named != value) Txt(value, Type.small, erp.faint)
                        }
                        if (go) ErpIcon("arrow-up-right", erp.faint, 17.dp)
                    }
                }
            }
            return@Sheet
        }
        fun need(f: JSONObject) = states?.optJSONObject(f.str("fieldname"))?.flag("required") == true
        fun fixed(f: JSONObject) = states?.optJSONObject(f.str("fieldname"))?.flag("read_only") == true
        val main = inputs.filter { !fixed(it) && (need(it) || it.flag("in_list_view") || it.str("fieldname") in listOf("s_warehouse", "t_warehouse", "batch_no", "serial_no")) }
        Column(Modifier.padding(top = 4.dp, bottom = 8.dp)) { Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            for (f in if (every || main.isEmpty()) inputs else main) key(f.str("fieldname")) {
                EditField(app, m, f, edit.row, text, need(f), fixed(f), fields, { k, v -> edit.row.put(k, v ?: JSONObject.NULL); if (k in listOf("qty", "rate", "basic_rate", "conversion_factor")) reckon(edit.row, fields.mapTo(HashSet()) { it.str("fieldname") }); version++ }) { target, v, label -> m.link(f, target, v, label, edit.row, fields) { version++ } }
            }
            if (!every && inputs.size > main.size) Btn("All ${inputs.size} fields", Modifier.fillMaxWidth(), Look.Quiet, "chevron-down") { every = true }
        } }
    }
}

private val numeric = setOf("Int", "Long Int", "Float", "Currency", "Percent", "Duration")

@Composable
fun EditField(app: App, m: FormModel, f: JSONObject, doc: JSONObject, text: JSONObject, required: Boolean, locked: Boolean, siblings: List<JSONObject>, set: (String, Any?) -> Unit, link: (String, String, String) -> Unit) {
    val key = f.str("fieldname")
    val kind = f.str("fieldtype")
    val label = f.label() + if (required) " *" else ""
    val value = doc.str(key)
    var sheet by remember { mutableStateOf(false) }
    val wrong = m.tried > 0 && doc === m.doc && required && value.isBlank()
    Column {
        if (kind == "Heading") return@Column Txt(f.label(), Type.heading)
        if (locked && kind != "Check") return@Column Field(label, text.str(key).ifBlank { value }, enabled = false) {}
        when (kind) {
            "Check" -> Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).toggleable(doc.flag(key), !locked, Role.Switch) { set(key, if (it) 1 else 0) }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(f.label(), Type.body, if (locked) erp.faint else erp.ink, Modifier.weight(1f))
                Switch(doc.flag(key), null, enabled = !locked, colors = SwitchDefaults.colors(checkedTrackColor = erp.action, checkedThumbColor = erp.onAction, uncheckedTrackColor = erp.field, uncheckedThumbColor = erp.faint, uncheckedBorderColor = erp.line))
            }
            "Select", "Autocomplete" -> {
                val options = f.str("options").lines().map { it.trim() }.filter { it.isNotBlank() }.distinct()
                // Some lists are filled by a script on the web. Those are typed here.
                if (kind == "Autocomplete" && options.isEmpty()) TextInput(app, f, label, value, wrong, doc, set)
                else if (options.size in 2..3 && options.sumOf { it.length } < 30) Column {
                    FieldLabel(label)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (o in options) Choice(o, o == value) { set(key, if (o == value && !required) "" else o) } }
                } else {
                    PickField(label, value, "Choose", wrong = wrong, onClear = if (required) null else ({ set(key, "") })) { sheet = true }
                    if (sheet) OptionSheet(f.label(), options.map { o -> Option(o, selected = o == value) { set(key, o) } }) { sheet = false }
                }
            }
            "Link", "Dynamic Link" -> {
                val target = if (kind == "Link") f.str("options") else doc.str(f.str("options"))
                val named = nameField(siblings, f, doc.str("doctype"))?.let { doc.str(it.str("fieldname")) }.orEmpty().takeIf { it.isNotBlank() && it != value && value.isNotBlank() }
                PickField(label, named ?: value, if (target.isBlank()) "Choose ${f.str("options").replace('_', ' ')} first" else "Find ${target.lowercase()}", "search", target.isNotBlank(), if (required) null else ({ link(target, "", "") }), note = if (named != null) value else "", wrong = wrong) { sheet = true }
                if (sheet) LinkSheet(app, target, f.label(), linkFilters(f, doc, m.doc), if (kind == "Link") narrow(m.dt, f, doc, m.doc) else null, m.dt, key, { sheet = false }, value) { v, l -> link(target, v, l) }
            }
            "Date" -> PickField(label, text.str(key).ifBlank { value }, "Pick a date", "calendar", wrong = wrong, onClear = if (required) null else ({ set(key, "") })) { app.pickDate(value) { set(key, it) } }
            "Time" -> PickField(label, value.take(5), "Pick a time", "clock", onClear = if (required) null else ({ set(key, "") })) { app.pickTime(value) { set(key, it) } }
            "Datetime" -> PickField(label, text.str(key).ifBlank { value }, "Pick date and time", "calendar-clock", onClear = if (required) null else ({ set(key, "") })) {
                app.pickDate(value) { d -> app.pickTime(value.substringAfter(' ', "")) { t -> set(key, "$d $t") } }
            }
            "Rating" -> {
                val stars = f.str("options").toIntOrNull()?.coerceIn(3, 10) ?: 5
                FieldLabel(label)
                Row { repeat(stars) { i -> val on = doc.num(key) * stars > i + 0.01; IconBtn("star", "${i + 1} of $stars", if (on) erp.tone("orange").fg else erp.faint) { set(key, (i + 1).toDouble() / stars) } } }
            }
            "Attach", "Attach Image" -> PickField(label, value.substringAfterLast('/'), "Add a photo or file", "paperclip", onClear = { set(key, "") }) { app.media.attach(m.dt, m.doc.str("name")) { set(key, it) } }
            "Signature" -> {
                PickField(label, if (value.isBlank()) "" else "Signed", "Sign here", "signature", onClear = { set(key, "") }) { sheet = true }
                if (sheet) SignSheet({ sheet = false }) { set(key, it) }
            }
            "Geolocation" -> PickField(label, if (value.isBlank()) "" else "Location saved", "Use current location", "map-pin", onClear = { set(key, "") }) {
                app.media.locate { lat, lon ->
                    val point = obj("type" to "Feature", "properties" to JSONObject(), "geometry" to obj("type" to "Point", "coordinates" to JSONArray().put(lon).put(lat)))
                    set(key, obj("type" to "FeatureCollection", "features" to JSONArray().put(point)).toString())
                }
            }
            else -> TextInput(app, f, label, value, wrong, doc, set)
        }
        val help = plain(f.str("description"))
        if (help.isNotBlank() && !locked) Txt(help, Type.small, erp.faint, Modifier.padding(start = 2.dp, top = 5.dp), 3)
    }
}

@Composable
private fun TextInput(app: App, f: JSONObject, label: String, value: String, wrong: Boolean, doc: JSONObject, set: (String, Any?) -> Unit) {
    val key = f.str("fieldname")
    val kind = f.str("fieldtype")
    val rich = kind in setOf("Text Editor", "HTML Editor")
    // Rich text is edited as plain paragraphs. Text nobody touches keeps its formatting.
    val shown = if (rich) plain(value) else if (kind in numeric && value.endsWith(".0")) value.dropLast(2) else value
    var typed by remember { mutableStateOf(shown) }
    var sent by remember { mutableStateOf(shown) }
    if (shown != sent) { typed = shown; sent = shown }
    val long = rich || kind in setOf("Small Text", "Text", "Long Text", "Code", "JSON", "Markdown Editor")
    val keyboard = when {
        kind in numeric -> if (kind.endsWith("Int")) KeyboardType.Number else KeyboardType.Decimal
        kind == "Phone" || f.str("options") == "Phone" -> KeyboardType.Phone
        f.str("options") == "Email" -> KeyboardType.Email
        kind == "Password" -> KeyboardType.Password
        else -> KeyboardType.Text
    }
    // A number without its unit or currency is easy to get wrong.
    val unit = if (key in listOf("qty", "stock_qty", "transfer_qty", "required_qty", "completed_qty")) doc.str(if (key == "qty") "uom" else "stock_uom").ifBlank { doc.str("stock_uom") } else ""
    val symbol = if (kind == "Currency") app.symbol(doc.str("currency")) else ""
    val hint = when (kind) { "Currency", "Float", "Percent", "Int" -> "0"; "Duration" -> "Seconds"; else -> "" }
    val counted = key == "qty" && kind == "Float"
    @Composable fun box(modifier: Modifier) = Field(if (counted) "" else label, typed, modifier, hint = hint, prefix = symbol, keyboard = keyboard, lines = if (long) 3 else 1, error = if (wrong) "Needed" else "", secret = kind == "Password", name = label,
        trailing = { if (kind == "Barcode" || key == "barcode") IconBtn("scan-barcode", "Scan") { app.media.scan { set(key, it) } } else if (kind == "Percent") Txt("%", Type.body, erp.faint, Modifier.padding(end = 10.dp)) else if (unit.isNotBlank()) Txt(unit, Type.body, erp.faint, Modifier.padding(end = 10.dp)) }) { t ->
        typed = t
        val out: Any = when {
            rich -> t.split("\n").joinToString("") { "<p>" + android.text.TextUtils.htmlEncode(it) + "</p>" }
            kind in numeric -> t.trim().replace(',', '.').let { n -> n.toLongOrNull() ?: n.toDoubleOrNull()?.takeIf { it.isFinite() } ?: if (n.isBlank() || n == "-") 0 else return@Field }
            else -> t
        }
        sent = if (rich) plain(out.toString()) else if (kind in numeric) out.toString().removeSuffix(".0") else t
        set(key, out)
    }
    if (!counted) return box(Modifier)
    fun step(by: Int) { val n = ((typed.replace(',', '.').toDoubleOrNull() ?: 0.0) + by).coerceAtLeast(0.0); typed = neat(n); sent = typed; set(key, if (n % 1.0 == 0.0) n.toLong() else n) }
    FieldLabel(label)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StepBtn("minus", "One less", (typed.replace(',', '.').toDoubleOrNull() ?: 0.0) > 0) { step(-1) }
        box(Modifier.weight(1f))
        StepBtn("plus", "One more") { step(1) }
    }
}

/** `link_filters` may point at other fields of the document. */
private fun linkFilters(f: JSONObject, doc: JSONObject, parent: JSONObject): String {
    val list = runCatching { JSONArray(f.str("link_filters")) }.getOrNull() ?: return ""
    for (i in 0 until list.length()) {
        val rule = list.optJSONArray(i) ?: continue
        val at = if (rule.length() >= 4) 3 else 2
        val v = rule.optString(at)
        if (v.startsWith("eval:doc.")) rule.put(at, doc.str(v.removePrefix("eval:doc.")))
        if (v.startsWith("eval:parent.")) rule.put(at, parent.str(v.removePrefix("eval:parent.")))
    }
    return list.toString()
}

/** Search as you type for a document of one kind. */
@Composable
fun LinkSheet(app: App, dt: String, title: String, filters: String = "", narrow: Narrow? = null, from: String = "", field: String = "", onClose: () -> Unit, current: String = "", onPick: (String, String) -> Unit) {
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<JSONObject>?>(null) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(query) {
        if (query.isNotEmpty()) delay(220)
        error = ""
        try {
            val args = obj("doctype" to dt, "txt" to query.trim(), "page_length" to 25)
            // The site's own filters for this field win over the usual ones.
            if (filters.isNotBlank()) args.put("filters", filters) else if (narrow != null) { if (narrow.query.isNotBlank()) args.put("query", narrow.query); if (narrow.filters.isNotBlank()) args.put("filters", narrow.filters) }
            if (from.isNotBlank()) args.put("reference_doctype", from)
            if (field.isNotBlank()) args.put("link_fieldname", field)
            hits = try { app.get("frappe.desk.search.search_link", args).rows("message") } catch (e: ErpError) {
                // A site without that query, or one that changed it, still gets a plain search.
                if (!args.has("query") || e.kind in listOf("offline", "timeout", "auth_expired")) throw e
                args.remove("query"); args.remove("filters")
                app.get("frappe.desk.search.search_link", args).rows("message")
            }
        } catch (e: ErpError) { error = e.message.orEmpty(); hits = emptyList() }
    }
    Sheet(title, onClose, scroll = false) {
        SearchBox(query, "Search ${dt.lowercase()}", Modifier.padding(bottom = 10.dp)) { query = it }
        val list = hits
        LazyColumn(Modifier.bleed().fillMaxWidth().heightIn(min = 320.dp)) {
            if (list == null) item { Skeleton(5) }
            else if (list.isEmpty()) item { Empty(if (error.isBlank()) "search-x" else "circle-alert", error.ifBlank { "No match" }, if (error.isBlank()) "Try another word or part of the name." else "") }
            else itemsIndexed(list) { i, h ->
                if (i > 0) Divider()
                val value = h.str("value")
                val name = plain(h.str("label")).ifBlank { value }
                NavRow(name, listOf(value.takeIf { it != name }.orEmpty(), plain(h.str("description"))).filter { it.isNotBlank() && it != name }.distinct().joinToString("  ·  "), trailing = { if (value == current) ErpIcon("check", erp.accent, 20.dp, "Chosen now") }) { onClose(); onPick(value, name) }
            }
            if (list != null && app.writable && app.can("create", dt)) item("new") {
                if (list.isNotEmpty()) Divider(0.dp)
                Btn("New ${dt.lowercase()}", Modifier.fillMaxWidth(), Look.Quiet, "plus") { onClose(); app.create(dt) }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** Android's own pickers, in the appearance chosen for the app. */
private fun App.pickerContext(): android.content.Context {
    val dark = Shade.chosen.dark ?: return activity
    return android.view.ContextThemeWrapper(activity, activity.applicationInfo.theme).apply {
        applyOverrideConfiguration(android.content.res.Configuration().apply { uiMode = if (dark) android.content.res.Configuration.UI_MODE_NIGHT_YES else android.content.res.Configuration.UI_MODE_NIGHT_NO })
    }
}

fun App.pickDate(value: String, done: (String) -> Unit) {
    val d = runCatching { LocalDate.parse(value.take(10)) }.getOrDefault(LocalDate.parse(today))
    DatePickerDialog(pickerContext(), { _, y, m, day -> done(LocalDate.of(y, m + 1, day).toString()) }, d.year, d.monthValue - 1, d.dayOfMonth).show()
}

fun App.pickTime(value: String, done: (String) -> Unit) {
    val t = runCatching { LocalTime.parse(value.take(8)) }.getOrDefault(LocalTime.parse(now.substring(11)))
    TimePickerDialog(pickerContext(), { _, h, m -> done("%02d:%02d:00".format(java.util.Locale.ROOT, h, m)) }, t.hour, t.minute, true).show()
}

@Composable
private fun SignSheet(onClose: () -> Unit, done: (String) -> Unit) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    Sheet("Sign", onClose, scroll = false, footer = {
        Row(Modifier.padding(gutter, 10.dp), Arrangement.spacedBy(10.dp)) {
            Btn("Clear", Modifier.weight(1f), Look.Plain) { strokes.clear() }
            Btn("Done", Modifier.weight(1f), enabled = strokes.isNotEmpty()) { done(signatureImage(strokes, size)); onClose() }
        }
    }) {
        Canvas(Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(16.dp)).background(Color.White).onSizeChanged { size = it }.pointerInput(Unit) {
            detectDragGestures(onDragStart = { strokes.add(listOf(it)) }) { change, _ -> change.consume(); strokes[strokes.lastIndex] = strokes.last() + change.position }
        }) {
            for (s in strokes) {
                val path = Path().apply { s.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }
                drawPath(path, Color.Black, style = Stroke(5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

private fun signatureImage(strokes: List<List<Offset>>, size: IntSize): String {
    val bitmap = Bitmap.createBitmap(size.width.coerceAtLeast(1), size.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 5f; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    for (s in strokes) canvas.drawPath(android.graphics.Path().apply { s.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }, paint)
    val out = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
    return "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
}
