package `in`.lumevo.erp

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/*
 * What the desk offers in a document's menu besides saving it: hold or close, email, rename, tags, and undoing
 * an assignment, a share or an attachment.
 */

/** Hold, close and reopen, under the same conditions as the desk. */
fun statusChanges(m: FormModel, ask: (Ask) -> Unit): List<Option> {
    if (m.stage != 1 || m.workflow != null) return emptyList()
    val d = m.doc
    val status = d.str("status")
    val open = d.num("per_billed") < 100 || d.num(if (m.dt == "Purchase Order") "per_received" else "per_delivered") < 100
    val base = mapOf("Sales Order" to "selling", "Purchase Order" to "buying", "Material Request" to "stock", "Work Order" to "manufacturing", "Delivery Note" to "stock", "Purchase Receipt" to "stock")[m.dt] ?: return emptyList()
    val file = m.dt.lowercase().replace(' ', '_')
    val module = "erpnext.$base.doctype.$file.$file."

    fun change(label: String, icon: String, to: String, method: String, key: String, warn: String = "") = Option(label, icon) {
        val go = { m.serverMethod("$label: done", module + method, obj(key to m.name, "status" to to)) }
        if (warn.isBlank()) go() else ask(Ask("$label ${m.name}?", warn, label) { go() })
    }
    val closing = "No more can be delivered, received or made against it until it is reopened."
    return when (m.dt) {
        "Sales Order", "Purchase Order" -> if (!m.rights.flag("submit")) emptyList() else when (status) {
            "Closed" -> listOf(change("Reopen", "lock-open", if (m.dt == "Sales Order") "Draft" else "Submitted", "update_status", "name"))
            "On Hold" -> listOfNotNull(change("Resume", "play", "Draft", "update_status", "name"), change("Close", "lock", "Closed", "update_status", "name", closing).takeIf { open })
            else -> if (open) listOf(change("Hold", "pause", "On Hold", "update_status", "name"), change("Close", "lock", "Closed", "update_status", "name", closing)) else emptyList()
        }
        "Material Request" -> if (!m.rights.flag("write")) emptyList() else if (status == "Stopped") listOf(change("Reopen", "lock-open", "Submitted", "update_status", "name"))
            else if (d.num("per_ordered") < 100) listOf(change("Stop", "circle-stop", "Stopped", "update_status", "name", closing)) else emptyList()
        "Work Order" -> if (!m.rights.flag("write") || status in listOf("Closed", "Completed")) emptyList() else listOfNotNull(
            if (status == "Stopped") change("Resume", "play", "Resumed", "stop_unstop", "work_order") else change("Stop", "circle-stop", "Stopped", "stop_unstop", "work_order", closing),
            change("Close", "lock", "Closed", "close_work_order", "work_order", "Nothing more can be made on this order. It cannot be reopened."))
        else -> {
            val method = if (m.dt == "Delivery Note") "update_delivery_note_status" else "update_purchase_receipt_status"
            if (!m.rights.flag("submit") || d.flag("is_return")) emptyList()
            else if (status == "Closed") listOf(change("Reopen", "lock-open", "Submitted", method, "docname"))
            else if (d.num("per_billed") < 100) listOf(change("Close", "lock", "Closed", method, "docname", "It will no longer wait for an invoice.")) else emptyList()
        }
    }
}

/** People and files that can be taken off a document again. */
fun removals(m: FormModel): List<Option> {
    val app = m.app
    val out = mutableListOf<Option>()
    fun called(id: String) = m.info.optJSONObject("user_info")?.optJSONObject(id)?.str("fullname").orEmpty().ifBlank { id }
    for (a in m.info.rows("assignments")) {
        val user = a.str("owner")
        if (user == app.user) out += Option("Mark my part as done", "circle-check") { m.serverMethod("Done", ASSIGN + "close", obj("doctype" to m.dt, "name" to m.name, "assign_to" to user)) }
        out += Option("Take ${called(user)} off this", "user-minus") { m.serverMethod("Assignment removed", ASSIGN + "remove", obj("doctype" to m.dt, "name" to m.name, "assign_to" to user)) }
    }
    if (m.rights.flag("share")) for (s in m.info.rows("shared").filter { it.str("user").isNotBlank() }) out += Option("Stop sharing with ${called(s.str("user"))}", "user-x") {
        m.serverMethod("No longer shared", "frappe.share.set_permission", obj("doctype" to m.dt, "name" to m.name, "user" to s.str("user"), "permission_to" to "read", "value" to 0))
    }
    if (m.canWrite) for (f in m.info.rows("attachments")) out += Option("Delete ${f.str("file_name")}", "file-x", danger = true) {
        m.serverMethod("File deleted", "frappe.desk.form.utils.remove_attach", obj("fid" to f.str("name"), "dt" to m.dt, "dn" to m.name))
    }
    return out
}

private const val ASSIGN = "frappe.desk.form.assign_to."

@Composable
fun RenameSheet(m: FormModel, onClose: () -> Unit) {
    var name by remember { mutableStateOf(m.name) }
    val ready = name.isNotBlank() && name.trim() != m.name
    Sheet("Rename", onClose, footer = { Row(Modifier.padding(gutter, 10.dp)) { Btn("Rename", Modifier.fillMaxWidth(), enabled = ready, busy = m.busy) { m.rename(name.trim(), onClose) } } }) {
        Field("New name", name) { name = it }
        Txt("Every document that points here changes with it.", Type.small, erp.faint, Modifier.padding(vertical = 10.dp))
    }
}

@Composable
fun TagSheet(m: FormModel, onClose: () -> Unit) {
    m.version
    var text by remember { mutableStateOf("") }
    val tags = m.tags
    fun add() { val t = text.trim(); if (t.isNotBlank() && t !in tags) { text = ""; m.serverMethod("Tag added", TAG + "add_tag", obj("tag" to t, "dt" to m.dt, "dn" to m.name)) } }
    Sheet("Tags", onClose) {
        if (tags.isNotEmpty()) Rows(Modifier.padding(bottom = 12.dp)) {
            tags.forEachIndexed { i, t ->
                if (i > 0) Divider(48.dp)
                NavRow(t, icon = "tag", trailing = { ErpIcon("x", erp.faint, 18.dp, "Remove $t") }) { m.serverMethod("Tag removed", TAG + "remove_tag", obj("tag" to t, "dt" to m.dt, "dn" to m.name)) }
            }
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("New tag", text, Modifier.weight(1f)) { text = it }
            Btn("Add", enabled = text.isNotBlank(), busy = m.busy, onClick = ::add)
        }
        Spacer(Modifier.height(12.dp))
    }
}

private const val TAG = "frappe.desk.doctype.tag.tag."

@Composable
fun EmailSheet(m: FormModel, onClose: () -> Unit) {
    val d = m.doc
    var to by remember { mutableStateOf(listOf("contact_email", "email_id", "email").map { d.str(it) }.firstOrNull { '@' in it }.orEmpty()) }
    var subject by remember { mutableStateOf("${m.dt} ${m.name}") }
    var text by remember { mutableStateOf("") }
    val formats = remember { m.printFormats }
    var format by remember { mutableStateOf(if (m.rights.flag("print")) formats[0] else "") }
    var choosing by remember { mutableStateOf(false) }
    val ready = to.split(',', ';').map { it.trim() }.filter { it.isNotBlank() }.let { list -> list.isNotEmpty() && list.all { Regex("[^@\\s]+@[^@\\s]+\\.[^@\\s]+").matches(it) } }
    Sheet("Email ${m.name}", onClose, footer = { Row(Modifier.padding(gutter, 10.dp)) { Btn("Send", Modifier.fillMaxWidth(), icon = "send", enabled = ready && subject.isNotBlank(), busy = m.busy) { m.email(to, subject.trim(), text.trim(), format, onClose) } } }) {
        Column(Modifier.padding(bottom = 10.dp), Arrangement.spacedBy(12.dp)) {
            Field("To", to, hint = "Separate several with commas", keyboard = KeyboardType.Email) { to = it }
            Field("Subject", subject) { subject = it }
            Field("Message", text, lines = 5) { text = it }
            if (m.rights.flag("print")) PickField("Attached PDF", format, "None", "file-text", onClear = { format = "" }) { choosing = true }
        }
    }
    if (choosing) OptionSheet("Attach as PDF", formats.map { f -> Option(f, "file-text", selected = f == format) { format = f } }) { choosing = false }
}

/** Keep the filters of a list under a name, for this user, as the desk does. */
@Composable
fun SaveFilterSheet(model: ListModel, onClose: () -> Unit, onSaved: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Sheet("Save these filters", onClose, footer = { Row(Modifier.padding(gutter, 10.dp)) { Btn("Save", Modifier.fillMaxWidth(), enabled = name.isNotBlank(), busy = busy) {
        busy = true
        model.keepFilters(name.trim()) { ok -> busy = false; if (ok) { onSaved(); onClose() } }
    } } }) { Field("Name", name, Modifier.padding(bottom = 12.dp), "For example: Open this month") { name = it } }
}
