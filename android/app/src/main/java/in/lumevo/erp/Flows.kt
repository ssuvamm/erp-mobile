package `in`.lumevo.erp

import android.net.Uri
import android.text.InputType
import android.widget.EditText
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun JSONObject.flowText(key: String): String =
    if (isNull(key)) "" else optString(key).trim()

internal fun JSONObject.flowRows(key: String): List<JSONObject> {
    val data = optJSONArray(key) ?: return emptyList()
    return (0 until data.length()).mapNotNull { data.optJSONObject(it) }
}

internal fun MainActivity.flowTime(): String {
    val zone = runCatching { ZoneId.of(boot.flowText("time_zone")) }.getOrDefault(ZoneId.systemDefault())
    return ZonedDateTime.now(zone).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT))
}

internal fun MainActivity.flowNumber(hint: String, value: String = ""): EditText =
    field(hint, value).apply {
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
    }

internal fun EditText.flowAmount(): Double? =
    text.toString().trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }

internal fun flowFilters(vararg conditions: Pair<String, Any>): JSONArray = JSONArray().apply {
    conditions.forEach { (field, value) -> put(JSONArray().put(field).put("=").put(value)) }
}

internal fun MainActivity.flowConfirm(title: String, detail: String, action: () -> Unit) {
    if (!writable) return toast("This site is read-only.")
    confirm(title, detail) {
        if (writable) action() else toast("This site is read-only.")
    }
}

private fun MainActivity.flowAccess(right: String, dt: String): Boolean {
    if (boot.flowText("user") == "Administrator" && right != "can_read") return true
    val permitted = boot.optJSONArray(right) ?: return true
    return (0 until permitted.length()).any { permitted.optString(it) == dt }
}

internal fun MainActivity.flowCreate(dt: String) = writable && flowAccess("can_create", dt)
internal fun MainActivity.flowWrite(dt: String) = writable && flowAccess("can_write", dt)

internal fun MainActivity.flowList(dt: String, subtitle: String = "", filters: JSONArray = JSONArray()) {
    if (flowAccess("can_read", dt)) row(dt, subtitle) { listDocs(dt, filters) }
}

fun MainActivity.quickFlows() {
    if (listOf("Work Order", "Job Card", "BOM", "Quality Inspection").any { flowAccess("can_read", it) }) {
        row("Shop floor", "Work orders, job timers, bills of materials and inspections") {
            screen("Shop floor") {
                flowList("Work Order", "Materials, production and linked job cards")
                flowList("Job Card", "Start, stop or finish a time log")
                flowList("BOM", "Exploded quantities for a production run")
                flowList("Quality Inspection", "Inspection reports and readings")
            }
        }
    }
    if (flowAccess("can_read", "Item")) {
        row("Scan & stock", "Find an item, check balances or add a line") { stockFlows() }
    }
    if (flowAccess("can_read", "Sales Order") || flowAccess("can_read", "Purchase Order")) {
        row("Order approvals", "Review sales and purchase orders") { orderApprovals() }
    }
    if (listOf("Employee Checkin", "Leave Application", "Expense Claim").any { flowAccess("can_read", it) }) {
        row("Attendance & expenses", "Check in or out, request leave and file claims") { employeeFlows() }
    }
    val crmTypes = listOf("Lead", "Opportunity", "CRM Lead", "CRM Deal").filter { flowAccess("can_read", it) }
    if (crmTypes.isNotEmpty()) {
        row("Leads & deals", "Contacts and opportunities") {
            screen("Leads & deals") {
                for (dt in crmTypes) {
                    flowList(dt, if (dt.endsWith("Lead")) "Call, email or open WhatsApp" else "Track deals and contact the buyer")
                    if (flowCreate(dt)) button("New $dt") { editDoc(dt, obj()) }
                }
            }
        }
    }
}

fun MainActivity.flowActions(dt: String, doc: JSONObject) {
    val name = doc.flowText("name")
    if (name.isEmpty() || doc.optInt("__islocal") == 1) return
    val status = doc.optInt("docstatus")
    when (dt) {
        "Work Order" -> workOrderFlows(doc)
        "Job Card" -> jobCardFlows(doc)
        "BOM" -> bomFlow(name, doc.flowText("company"), doc.flowText("quantity"))
        "Item" -> stockItemFlows(doc)
        "Stock Entry", "Purchase Receipt", "Delivery Note", "Material Request" -> {
            if (status == 0 && flowWrite(dt)) row("Add scanned item", "Save any edits first. Scans use the saved draft.") {
                scanForDraft(dt, name)
            }
            if (status != 2 && (dt == "Purchase Receipt" ||
                    dt == "Stock Entry" && doc.flowText("purpose") == "Manufacture")) {
                inspectionRows(dt, doc)
            }
        }
        "Expense Claim" -> if (status == 0 && flowWrite(dt)) {
            button("Attach receipt") {
                flowConfirm("Attach receipt", "Choose a photo or file to upload to $name.") {
                    attach(dt, name) { toast("Receipt attached"); refresh() }
                }
            }
        }
        "Lead", "Opportunity", "CRM Lead", "CRM Deal" -> contactFlows(doc)
    }
}

private fun MainActivity.orderApprovals() = screen("Order approvals") {
    val orders = listOf("Sales Order", "Purchase Order").filter { flowAccess("can_read", it) }
    label("Draft orders", 18, true)
    for (dt in orders) flowList(dt, "Review drafts and available actions", flowFilters("docstatus" to 0))
    gap()
    label("Open workflow actions", 18, true)
    label("Open an order to review it and choose a permitted action.", 14)
    val filters = flowFilters("status" to "Open")
        .put(JSONArray().put("reference_doctype").put("in").put(JSONArray(orders)))
    val params = obj("doctype" to "Workflow Action", "filters" to filters.toString(),
        "fields" to JSONArray(listOf("reference_doctype", "reference_name", "workflow_state")).toString(),
        "limit_page_length" to 50)
    fun page(start: Int) {
        api("/api/method/frappe.client.get_list", params.put("limit_start", start),
            fail = { label(it, 14) }) { response ->
            val actions = response.flowRows("message")
            if (start == 0 && actions.isEmpty()) label("No open order approvals.", 14)
            for (action in actions) {
                val dt = action.flowText("reference_doctype")
                val name = action.flowText("reference_name")
                if (dt in orders && name.isNotEmpty()) row(name, "$dt · ${action.flowText("workflow_state")}") {
                    openDoc(dt, name)
                }
            }
            if (actions.size == 50) {
                val more = button("More approvals") { }
                more.setOnClickListener { body.removeView(more); page(start + actions.size) }
            }
        }
    }
    page(0)
}

private fun MainActivity.employeeFlows() = screen("Attendance & expenses") {
    val defaults = boot.optJSONObject("defaults") ?: obj()
    val employee = field("Employee ID", defaults.flowText("employee"))
    val company = field("Company", defaults.flowText("company"))
    val user = boot.flowText("user")
    if (user.isNotEmpty() && employee.text.isBlank()) {
        api("/api/method/frappe.client.get_value", obj("doctype" to "Employee",
            "filters" to obj("user_id" to user, "status" to "Active").toString(),
            "fieldname" to JSONArray(listOf("name", "company")).toString()), fail = { }) { response ->
            val match = response.optJSONObject("message") ?: return@api
            if (employee.text.isBlank() && !employee.hasFocus()) {
                employee.setText(match.flowText("name"))
                if (!company.hasFocus() && match.flowText("company").isNotEmpty()) company.setText(match.flowText("company"))
            }
        }
    }
    if (flowCreate("Employee Checkin")) {
        label("Check-ins include your current location and site time.", 14)
        for (type in listOf("IN", "OUT")) button("Check ${type.lowercase()}") {
            val id = employee.text.toString().trim()
            if (id.isBlank()) return@button toast("Enter your employee ID.")
            locate { lat, lon ->
                val time = flowTime()
                flowConfirm("Check ${type.lowercase()}", "$id · $time\nLocation $lat, $lon") {
                    val doc = obj("doctype" to "Employee Checkin", "__islocal" to 1,
                        "name" to "new-employee-checkin-${java.util.UUID.randomUUID()}", "employee" to id,
                        "time" to time, "log_type" to type, "latitude" to lat, "longitude" to lon)
                    call("save", obj("doc" to doc, "action" to "Save")) { result ->
                        val saved = result as? JSONObject
                        val name = saved?.flowText("name").orEmpty()
                        if (saved?.optBoolean("queued") == true) toast("Attendance queued for sync.")
                        else if (name.isNotEmpty()) openDoc("Employee Checkin", name)
                        else toast("Check your attendance history before retrying.")
                    }
                }
            }
        }
    }
    gap()
    for (dt in listOf("Leave Application", "Expense Claim")) {
        if (!flowCreate(dt)) continue
        button(if (dt == "Leave Application") "Request leave" else "New expense claim") {
            val draft = obj("employee" to employee.text.toString().trim())
            if (company.text.isNotBlank()) draft.put("company", company.text.toString().trim())
            val today = flowTime().take(10)
            if (dt == "Leave Application") draft.put("from_date", today).put("to_date", today)
            else draft.put("posting_date", today)
            editDoc(dt, draft)
        }
    }
    if (flowCreate("Expense Claim")) label("Save your claim as a draft, then attach a receipt on the claim.", 14)
    for (dt in listOf("Employee Checkin", "Leave Application", "Expense Claim")) {
        if (flowAccess("can_read", dt)) row(dt, "History for the employee above") {
            val id = employee.text.toString().trim()
            if (id.isBlank()) toast("Enter your employee ID.") else listDocs(dt, flowFilters("employee" to id))
        }
    }
}

private fun MainActivity.contactFlows(doc: JSONObject) {
    if (doc.flowText("status") == "Do Not Contact") {
        label("This contact has asked not to be contacted.", 14)
        return
    }
    fun first(vararg keys: String) = keys.map { doc.flowText(it) }.firstOrNull { it.isNotBlank() }.orEmpty()
    val mobile = first("mobile_no", "contact_mobile", "phone")
    val number = mobile.filter { it in '0'..'9' }
    val whatsapp = first("whatsapp_no", "whatsapp", "mobile_no", "contact_mobile", "phone")
        .filter { it in '0'..'9' }
    val email = first("email_id", "contact_email", "email")
    if (number.isNotEmpty()) row("Call", mobile) {
        external("tel:" + (if (mobile.startsWith("+")) "+" else "") + number)
    }
    if (email.isNotEmpty() && !email.contains('\n') && !email.contains('\r')) {
        row("Email", email) { external("mailto:" + Uri.encode(email, "@")) }
    }
    if (whatsapp.isNotEmpty()) row("WhatsApp", whatsapp) { external("https://wa.me/$whatsapp") }
}
