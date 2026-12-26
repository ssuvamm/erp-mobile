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
        val go = { m.serverMethod(tr("{0}: done", label), module + method, obj(key to m.name, "status" to to)) }
        if (warn.isBlank()) go() else ask(Ask("$label ${m.name}?", warn, label) { go() })
    }
    val closing = tr("No more can be delivered, received or made against it until it is reopened.")
    return when (m.dt) {
        "Sales Order", "Purchase Order" -> if (!m.rights.flag("submit")) emptyList() else when (status) {
            "Closed" -> listOf(change(tr("Reopen"), "lock-open", if (m.dt == "Sales Order") "Draft" else "Submitted", "update_status", "name"))
            "On Hold" -> listOfNotNull(change(tr("Resume"), "play", "Draft", "update_status", "name"), change(tr("Close"), "lock", "Closed", "update_status", "name", closing).takeIf { open })
            else -> if (open) listOf(change(tr("Hold"), "pause", "On Hold", "update_status", "name"), change(tr("Close"), "lock", "Closed", "update_status", "name", closing)) else emptyList()
        }
        "Material Request" -> if (!m.rights.flag("write")) emptyList() else if (status == "Stopped") listOf(change(tr("Reopen"), "lock-open", "Submitted", "update_status", "name"))
            else if (d.num("per_ordered") < 100) listOf(change(tr("Stop"), "circle-stop", "Stopped", "update_status", "name", closing)) else emptyList()
        "Work Order" -> if (!m.rights.flag("write") || status in listOf("Closed", "Completed")) emptyList() else listOfNotNull(
            if (status == "Stopped") change(tr("Resume"), "play", "Resumed", "stop_unstop", "work_order") else change(tr("Stop"), "circle-stop", "Stopped", "stop_unstop", "work_order", closing),
            change(tr("Close"), "lock", "Closed", "close_work_order", "work_order", tr("Nothing more can be made on this order. It cannot be reopened.")))
        else -> {
            val method = if (m.dt == "Delivery Note") "update_delivery_note_status" else "update_purchase_receipt_status"
            if (!m.rights.flag("submit") || d.flag("is_return")) emptyList()
            else if (status == "Closed") listOf(change(tr("Reopen"), "lock-open", "Submitted", method, "docname"))
            else if (d.num("per_billed") < 100) listOf(change(tr("Close"), "lock", "Closed", method, "docname", tr("It will no longer wait for an invoice."))) else emptyList()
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
        if (user == app.user) out += Option(tr("Mark my part as done"), "circle-check") { m.serverMethod(tr("Done"), ASSIGN + "close", obj("doctype" to m.dt, "name" to m.name, "assign_to" to user)) }
        out += Option(tr("Take {0} off this", called(user)), "user-minus") { m.serverMethod(tr("Assignment removed"), ASSIGN + "remove", obj("doctype" to m.dt, "name" to m.name, "assign_to" to user)) }
    }
    if (m.rights.flag("share")) for (s in m.info.rows("shared").filter { it.str("user").isNotBlank() }) out += Option(tr("Stop sharing with {0}", called(s.str("user"))), "user-x") {
        m.serverMethod(tr("No longer shared"), "frappe.share.set_permission", obj("doctype" to m.dt, "name" to m.name, "user" to s.str("user"), "permission_to" to "read", "value" to 0))
    }
    if (m.canWrite) for (f in m.info.rows("attachments")) out += Option(tr("Delete {0}", f.str("file_name")), "file-x", danger = true) {
        m.serverMethod(tr("File deleted"), "frappe.desk.form.utils.remove_attach", obj("fid" to f.str("name"), "dt" to m.dt, "dn" to m.name))
    }
    return out
}

private const val ASSIGN = "frappe.desk.form.assign_to."

@Composable
fun RenameSheet(m: FormModel, onClose: () -> Unit) {
    var name by remember { mutableStateOf(m.name) }
    val ready = name.isNotBlank() && name.trim() != m.name
    Sheet(tr("Rename"), onClose, footer = { Row(Modifier.padding(gutter, 10.dp)) { Btn(tr("Rename"), Modifier.fillMaxWidth(), enabled = ready, busy = m.busy) { m.rename(name.trim(), onClose) } } }) {
        Field(tr("New name"), name) { name = it }
        Txt(tr("Every document that points here changes with it."), Type.small, erp.faint, Modifier.padding(vertical = 10.dp))
    }
}

@Composable
fun TagSheet(m: FormModel, onClose: () -> Unit) {
    m.version
    var text by remember { mutableStateOf("") }
    val tags = m.tags
    fun add() { val t = text.trim(); if (t.isNotBlank() && t !in tags) { text = ""; m.serverMethod(tr("Tag added"), TAG + "add_tag", obj("tag" to t, "dt" to m.dt, "dn" to m.name)) } }
    Sheet(tr("Tags"), onClose) {
        if (tags.isNotEmpty()) Rows(Modifier.padding(bottom = 12.dp)) {
            tags.forEachIndexed { i, t ->
                if (i > 0) Divider(48.dp)
                NavRow(t, icon = "tag", trailing = { ErpIcon("x", erp.faint, 18.dp, tr("Remove {0}", t)) }) { m.serverMethod(tr("Tag removed"), TAG + "remove_tag", obj("tag" to t, "dt" to m.dt, "dn" to m.name)) }
            }
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(tr("New tag"), text, Modifier.weight(1f)) { text = it }
            Btn(tr("Add"), enabled = text.isNotBlank(), busy = m.busy, onClick = ::add)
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
    Sheet(tr("Email {0}", m.name), onClose, footer = { Row(Modifier.padding(gutter, 10.dp)) { Btn(tr("Send"), Modifier.fillMaxWidth(), icon = "send", enabled = ready && subject.isNotBlank(), busy = m.busy) { m.email(to, subject.trim(), text.trim(), format, onClose) } } }) {
        Column(Modifier.padding(bottom = 10.dp), Arrangement.spacedBy(12.dp)) {
            Field(tr("To"), to, hint = tr("Separate several with commas"), keyboard = KeyboardType.Email) { to = it }
            Field(tr("Subject"), subject) { subject = it }
            Field(tr("Message"), text, lines = 5) { text = it }
            if (m.rights.flag("print")) PickField(tr("Attached PDF"), format, tr("None"), "file-text", onClear = { format = "" }) { choosing = true }
        }
    }
    if (choosing) OptionSheet(tr("Attach as PDF"), formats.map { f -> Option(f, "file-text", selected = f == format) { format = f } }) { choosing = false }
}

/** Keep the filters of a list under a name, for this user, as the desk does. */
@Composable
fun SaveFilterSheet(model: ListModel, onClose: () -> Unit, onSaved: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Sheet(tr("Save these filters"), onClose, footer = { Row(Modifier.padding(gutter, 10.dp)) { Btn(tr("Save"), Modifier.fillMaxWidth(), enabled = name.isNotBlank(), busy = busy) {
        busy = true
        model.keepFilters(name.trim()) { ok -> busy = false; if (ok) { onSaved(); onClose() } }
    } } }) { Field(tr("Name"), name, Modifier.padding(bottom = 12.dp), tr("For example: Open this month")) { name = it } }
}
