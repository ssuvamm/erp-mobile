package `in`.lumevo.erp

import android.app.AlertDialog
import android.widget.EditText
import android.widget.ScrollView
import org.json.JSONArray
import org.json.JSONObject

internal fun FormFields.searchLink(df: JSONObject, target: String) {
    val layout = stack().apply { setPadding(a.dp(20), a.dp(4), a.dp(20), 0) }
    val query = EditText(a).apply { hint = "Search $target"; setSingleLine() }
    layout.addView(query)
    val results = stack()
    val list = ScrollView(a).apply { addView(results) }
    val dialog = AlertDialog.Builder(a).setTitle(df.fieldTitle()).setView(layout).setNegativeButton("Cancel", null).create()
    var generation = 0
    fun search(offset: Int) {
        val request = ++generation
        val args = obj("doctype" to target, "txt" to query.text.toString().trim(), "page_length" to 20, "start" to offset,
            "reference_doctype" to meta.formText("name"), "link_fieldname" to df.formText("fieldname"))
        val filters = df.formText("link_filters")
        if (filters.isNotEmpty()) {
            val parsed = runCatching { JSONArray(filters) }.getOrNull()
            if (parsed != null) {
                for (n in 0 until parsed.length()) {
                    val rule = parsed.optJSONArray(n) ?: continue
                    val at = if (rule.length() >= 4) 3 else 2
                    val expr = rule.optString(at)
                    if (expr.startsWith("eval:doc.")) rule.put(at, values.formText(expr.removePrefix("eval:doc.")))
                    if (expr.startsWith("eval:parent.")) rule.put(at, valuesForParent().formText(expr.removePrefix("eval:parent.")))
                }
                args.put("filters", parsed.toString())
            } else if (filters.startsWith("{")) args.put("filters", filters)
        }
        results.removeAllViews()
        results.caption("Searching…")
        a.api(FRAPPE_METHOD + "frappe.desk.search.search_link", args, fail = { reason ->
            if (request == generation && dialog.isShowing) {
                results.removeAllViews()
                results.caption(reason)
            }
        }) { raw ->
            if (request != generation || !dialog.isShowing) return@api
            results.removeAllViews()
            list.scrollTo(0, 0)
            val rows = raw.objects("message")
            if (offset > 0) results.action("Previous") { search(offset - 20) }
            if (rows.isEmpty()) results.caption("No matches")
            rows.forEach { row ->
                val value = row.formText("value")
                val title = listOf(row.formText("label"), value, formPlain(row.formText("description")))
                    .filter { it.isNotBlank() }.distinct().joinToString("\n")
                results.action(title) {
                    dialog.dismiss()
                    setLink(df, target, value)
                }
            }
            if (rows.size == 20) results.action("Next") { search(offset + 20) }
        }
    }
    layout.action("Search") { search(0) }
    layout.addView(list)
    query.setOnEditorActionListener { _, _, _ -> search(0); true }
    dialog.show()
    search(0)
}

internal fun FormFields.setLink(df: JSONObject, target: String, value: String) {
    val key = df.formText("fieldname")
    val fetch = fields.filter { it.formText("fetch_from").startsWith("$key.") &&
        (!it.flag("fetch_if_empty") || values.formText(it.formText("fieldname")).isBlank()) }
    fun applyLink(data: JSONObject) {
        if (values.formText(key) != value) {
            fields.filter { it.formText("fieldtype") == "Dynamic Link" && it.formText("options") == key }
                .forEach { put(it.formText("fieldname"), "") }
        }
        put(key, value)
        for (field in fetch) {
            val source = field.formText("fetch_from").substringAfter('.')
            if (value.isBlank() || data.has(source)) put(field.formText("fieldname"), data.opt(source) ?: JSONObject.NULL)
        }
    }
    if (fetch.isEmpty() || value.isBlank()) return applyLink(JSONObject())
    val names = fetch.map { it.formText("fetch_from").substringAfter('.') }.distinct()
    val progress = AlertDialog.Builder(a).setMessage("Loading $value…").setNegativeButton("Cancel", null).show()
    a.api(FRAPPE_METHOD + "frappe.client.get_value", obj("doctype" to target,
        "filters" to obj("name" to value).toString(), "fieldname" to JSONArray(names).toString()),
        fail = { error ->
            if (progress.isShowing) {
                progress.dismiss()
                a.confirm("Could not fetch linked fields", "$error\nUse $value anyway?") { applyLink(JSONObject()) }
            }
        }) { raw ->
        if (progress.isShowing) {
            progress.dismiss()
            applyLink(raw.optJSONObject("message") ?: JSONObject())
        }
    }
}

private val mappings = mapOf(
    "Lead" to ("crm" to listOf("Customer", "Opportunity", "Quotation")),
    "Opportunity" to ("crm" to listOf("Quotation", "Customer", "Request for Quotation", "Supplier Quotation")),
    "Quotation" to ("selling" to listOf("Sales Order", "Sales Invoice")),
    "Sales Order" to ("selling" to listOf("Delivery Note", "Sales Invoice", "Material Request", "Project", "Production Plan")),
    "Sales Invoice" to ("accounts" to listOf("Delivery Note", "Sales Return")),
    "Delivery Note" to ("stock" to listOf("Sales Invoice", "Sales Return", "Packing Slip", "Shipment")),
    "Material Request" to ("stock" to listOf("Purchase Order", "Supplier Quotation", "Request for Quotation", "Stock Entry")),
    "Supplier Quotation" to ("buying" to listOf("Purchase Order", "Purchase Invoice", "Quotation")),
    "Purchase Order" to ("buying" to listOf("Purchase Receipt", "Purchase Invoice")),
    "Purchase Receipt" to ("stock" to listOf("Purchase Invoice", "Purchase Return")),
    "Purchase Invoice" to ("accounts" to listOf("Purchase Receipt", "Debit Note"))
)

fun MainActivity.documentActions(dt: String, doc: JSONObject, rights: JSONObject) {
    documentActions(dt, doc, rights) { it() }
}

internal fun MainActivity.documentActions(dt: String, doc: JSONObject, rights: JSONObject, guard: (() -> Unit) -> Unit) {
    if (!writable || doc.flag("__islocal") || doc.optInt("docstatus") == 2 || rights.has("read") && !rights.flag("read")) return
    val (module, options) = mappings[dt] ?: return
    val targets = options.filter { action ->
        val type = if (action.endsWith(" Return") || action == "Debit Note") dt else action
        (boot.includes("can_create", type) || boot.formText("user") == "Administrator") &&
            !(doc.flag("is_return") && type == dt)
    }
    if (targets.isEmpty()) return
    button("Create from $dt") {
        guard {
            AlertDialog.Builder(this).setTitle("Create from " + doc.formText("name")).setItems(targets.toTypedArray()) { _, i ->
                val source = dt.lowercase().replace(' ', '_')
                val action = targets[i].lowercase().replace(' ', '_')
                val method = "erpnext.$module.doctype.$source.$source.make_$action"
                api(FRAPPE_METHOD + "frappe.model.mapper.make_mapped_doc",
                    obj("method" to method, "source_name" to doc.formText("name")), "POST") { raw ->
                    val draft = raw.optJSONObject("message")
                    if (draft == null || draft.formText("doctype").isBlank()) toast("No draft returned.")
                    else {
                        draft.remove("name")
                        editDoc(draft.formText("doctype"), draft)
                    }
                }
            }.show()
        }
    }
}
