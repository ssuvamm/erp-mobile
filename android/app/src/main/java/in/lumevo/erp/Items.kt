package `in`.lumevo.erp

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

/*
 * The desk's "Update Items": quantities, prices, dates and rows of an order that is already submitted.
 */

/** Offered in the same states as on the desk. Subcontracted orders pair services with products, which only the desk shows. */
fun mayChangeItems(m: FormModel): Boolean {
    val d = m.doc
    val status = d.str("status")
    if (m.stage != 1 || !m.canWrite || d.flag("is_subcontracted")) return false
    return when (m.dt) {
        "Sales Order" -> status != "Closed" && d.num("per_delivered") < 100 && d.num("per_billed") < 100
        "Purchase Order" -> status !in listOf("Closed", "Delivered", "On Hold") && d.num("per_received") < 100 && d.num("per_billed") < 100
        "Quotation" -> status !in listOf("Lost", "Ordered", "Expired") && d.str("valid_till").let { it.isBlank() || it >= m.app.today }
        "Supplier Quotation" -> status !in listOf("Stopped", "Ordered", "Expired")
        else -> false
    }
}

private val kept = listOf("item_code", "item_name", "delivery_date", "schedule_date", "conversion_factor", "qty", "rate", "uom", "warehouse", "fg_item", "fg_item_qty", "description")

/** The rows of a submitted order while they are being changed. [m] stays as it is until the server has agreed. */
class ItemsModel(val m: FormModel) {
    val table = m.meta.rows("fields").first { it.str("fieldname") == "items" }
    val fields = m.child(table)?.rows("fields").orEmpty()
    val rows = mutableStateListOf<JSONObject>()
    var version by mutableIntStateOf(0)
    var reserved = false
        private set
    private var seen = ""
    private var before = ""

    /** The newest rows, because what is sent replaces all of them. */
    suspend fun load() {
        val doc = m.current()
        val more = doc.optJSONObject("__onload") ?: JSONObject()
        if (more.has("can_update_items") && !more.flag("can_update_items")) throw ErpError("validation", tr("The items of this order can no longer be changed."))
        // The server lets go of reserved stock when the rows change.
        reserved = more.flag("has_reserved_stock") && doc.num("per_picked") == 0.0
        seen = doc.str("modified")
        rows.clear()
        rows.addAll(doc.rows("items"))
        before = sent().toString()
        version++
    }

    val changed: Boolean get() { version; return sent().toString() != before }
    val total: Double get() { version; return rows.sumOf { it.num("qty") * it.num("rate") } }

    fun sent() = JSONArray(rows.mapIndexed { i, r ->
        val out = JSONObject()
        for (k in kept) if (r.has(k)) out.put(k, r.opt(k))
        if (r.flag("__islocal")) out.put("price_list_rate", r.opt("price_list_rate")) else out.put("docname", r.str("name")).put("name", r.str("name"))
        out.put("idx", i + 1)
    })

    suspend fun add(code: String): JSONObject {
        val row = obj("doctype" to table.str("options"), "item_code" to code, "qty" to 1, "__islocal" to 1)
        if (fields.any { it.str("fieldname") == "delivery_date" }) row.put("delivery_date", m.doc.str("delivery_date").ifBlank { m.app.today })
        m.fillItem(row, fields)
        rows.add(row)
        version++
        return row
    }

    fun set(row: JSONObject, key: String, value: Any?) {
        row.put(key, value ?: JSONObject.NULL)
        version++
    }

    suspend fun unit(row: JSONObject, uom: String) {
        set(row, "uom", uom)
        val factor = m.app.get("erpnext.stock.get_item_details.get_conversion_factor", obj("item_code" to row.str("item_code"), "uom" to uom)).optJSONObject("message")?.num("conversion_factor") ?: 0.0
        if (row.str("uom") == uom && factor > 0) set(row, "conversion_factor", factor)
    }

    fun send(done: () -> Unit) {
        val empty = rows.firstOrNull { it.num("qty") <= 0 }
        if (empty != null) return m.app.say(tr("{0} needs a quantity. Remove the row if it is not wanted.", empty.str("item_name").ifBlank { empty.str("item_code") }))
        m.changeItems(seen, sent(), done)
    }
}

@Composable
fun ItemsSheet(app: App, m: FormModel, onClose: () -> Unit) {
    val model = remember { ItemsModel(m) }
    var error by remember { mutableStateOf<ErpError?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf<JSONObject?>(null) }
    var adding by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<Ask?>(null) }
    var shown by remember { mutableIntStateOf(0) }
    LaunchedEffect(tries) { error = null; try { model.load() } catch (e: ErpError) { error = e } }
    // By now the sheet has slid away. With changes in it, it comes straight back, under the question.
    fun close() { if (model.changed) { shown++; ask = Ask(tr("Discard changes?"), tr("The changed items have not been saved."), tr("Discard"), true, onClose) } else onClose() }
    val money = app.symbol(m.doc.str("currency"))
    key(shown) { Sheet(tr("Change items"), ::close, footer = {
        if (model.version > 0) Row(Modifier.padding(gutter, 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Txt(tr("Items"), Type.small, erp.faint); Txt("$money ${neat(model.total)}", Type.strong, lines = 1) }
            Btn(tr("Update"), Modifier.weight(1f), icon = "check", enabled = model.changed && model.rows.isNotEmpty(), busy = m.busy) {
                if (model.reserved) ask = Ask(tr("Update the items?"), tr("The stock reserved for this order will be released."), tr("Update")) { model.send(onClose) } else model.send(onClose)
            }
        }
    }) {
        if (error != null) return@Sheet Failure(error) { tries++ }
        if (model.version == 0) return@Sheet Skeleton(4)
        Rows {
            model.rows.forEachIndexed { i, r ->
                key(r) {
                    if (i > 0) Divider()
                    ItemLine(app, model, r, open === r, money, { open = if (open === r) null else r }) { model.rows.remove(r); model.version++ }
                }
            }
            if (model.rows.isNotEmpty()) Divider()
            Btn(tr("Add item"), Modifier.fillMaxWidth(), Look.Quiet, "plus") { adding = true }
        }
        Spacer(Modifier.height(8.dp))
    } }
    ask?.let { AskDialog(it) { ask = null } }
    val code = model.fields.firstOrNull { it.str("fieldname") == "item_code" }
    if (adding && code != null) LinkSheet(app, "Item", tr("Add item"), "", narrow(m.dt, code, JSONObject(), m.doc), m.dt, "item_code", { adding = false }) { item, _ -> app.run(m.scope) { open = model.add(item) } }
}

@Composable
private fun ItemLine(app: App, model: ItemsModel, row: JSONObject, open: Boolean, money: String, toggle: () -> Unit, remove: () -> Unit) {
    model.version
    val name = row.str("item_name").ifBlank { row.str("item_code") }
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) tr("Close") else tr("Change"), onClick = toggle).heightIn(min = 56.dp).padding(gutter, 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Txt(name, Type.body, lines = 2)
            Txt("${neat(row.num("qty"))} ${row.str("uom")} × $money ${neat(row.num("rate"))}", Type.small, erp.faint, lines = 1)
        }
        Txt(neat(row.num("qty") * row.num("rate")), Type.money, lines = 1)
        ErpIcon(if (open) "chevron-up" else "chevron-down", erp.faint, 18.dp)
    }
    if (!open) return
    // An existing row keeps its warehouse: stock is already promised from there.
    val keys = listOfNotNull("qty", "rate", "uom", "delivery_date", "schedule_date", "warehouse".takeIf { row.flag("__islocal") })
    val dates = obj("delivery_date" to app.day(row.str("delivery_date")), "schedule_date" to app.day(row.str("schedule_date")))
    Column(Modifier.padding(start = gutter, end = gutter, bottom = 14.dp), Arrangement.spacedBy(14.dp)) {
        for (k in keys) key(k) {
            val f = model.fields.firstOrNull { it.str("fieldname") == k }
            if (f != null) EditField(app, model.m, f, row, dates, k != "warehouse", false, model.fields, { key, v -> model.set(row, key, v) }) { _, v, _ ->
                if (k == "uom") app.run(model.m.scope) { model.unit(row, v) } else model.set(row, k, v)
            }
        }
        Btn(tr("Remove item"), Modifier.fillMaxWidth(), Look.Danger, "trash", onClick = remove)
    }
}
