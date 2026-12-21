package `in`.lumevo.erp

import android.app.AlertDialog
import android.widget.Button
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

internal const val FRAPPE_METHOD = "/api/method/"
internal fun JSONObject.formText(key: String) = if (isNull(key)) "" else optString(key)
internal fun JSONObject.flag(key: String) = optBoolean(key) || optInt(key) == 1
internal fun JSONObject.objects(key: String): List<JSONObject> {
    val items = optJSONArray(key) ?: return emptyList()
    return (0 until items.length()).mapNotNull { items.optJSONObject(it) }
}
internal fun JSONObject.fieldTitle() = formText("label").ifBlank { formText("fieldname").replace('_', ' ') }
internal fun JSONObject.includes(key: String, value: String): Boolean {
    val values = optJSONArray(key) ?: return false
    return (0 until values.length()).any { values.optString(it) == value }
}

fun MainActivity.formScreen(dt: String, name: String, initial: JSONObject?) {
    val persistedName = if (initial?.flag("__islocal") == true || initial != null && initial.isNull("name")) "" else name
    val session = FormSession(this, dt, persistedName, initial)
    screen(persistedName.ifBlank { "New $dt" }) { session.show() }
}

internal class FormSession(
    val activity: MainActivity,
    val dt: String,
    var name: String,
    private val initial: JSONObject?
) {
    lateinit var bundle: JSONObject
    lateinit var doc: JSONObject
    private var info = JSONObject()
    private var rights = JSONObject()
    private var dirty = false
    private var busy = false
    private var pendingDialog: AlertDialog? = null
    private lateinit var status: TextView
    private val controls = mutableListOf<Button>()
    val meta get() = bundle.getJSONObject("meta")
    val fresh get() = name.isBlank()
    private val workflow get() = meta.objects("__workflow_docs").firstOrNull { it.formText("doctype") == "Workflow" }
    val editable get() = activity.writable && rights.flag(if (fresh) "create" else "write") && doc.optInt("docstatus") < 2
    val deskPath get() = "/desk/" + enc(dt.lowercase().replace(' ', '-')) + "/" + if (fresh) "new" else enc(name)

    fun show() = with(activity) {
        busy = false
        if (::doc.isInitialized && (dirty || fresh)) {
            render()
            return@with
        }
        val loading = label("Loading $dt…")
        val failed: (String) -> Unit = { reason ->
            loading.text = reason
            button("Retry") { refresh() }
        }
        api(FRAPPE_METHOD + "frappe.desk.form.load.getdoctype", obj("doctype" to dt), fail = failed) { raw ->
            bundle = local("meta", obj("response" to raw, "doctype" to dt))
            if (bundle.optJSONObject("meta") == null) {
                failed("No form definition for $dt.")
                return@api
            }
            if (fresh) {
                rights = obj("create" to (boot.includes("can_create", dt) || boot.formText("user") == "Administrator"))
                val defaults = evaluate("new", initial ?: JSONObject()).optJSONObject("doc")
                if (defaults == null) {
                    failed("Could not prepare $dt.")
                    return@api
                }
                // Frappe relinks pre-save uploads only for names beginning with new-<doctype>.
                val temporaryName = "new-" + dt.lowercase().replace(' ', '-') + "-" + UUID.randomUUID()
                defaults.put("doctype", dt).put("__islocal", 1).put("docstatus", 0)
                defaults.put("name", temporaryName)
                for (df in meta.objects("fields")) {
                    if (df.formText("fieldtype") !in listOf("Table", "Table MultiSelect")) continue
                    val key = df.formText("fieldname")
                    defaults.objects(key).forEachIndexed { i, child ->
                        child.remove("name")
                        child.put("doctype", df.formText("options")).put("idx", i + 1).put("__islocal", 1)
                            .put("parent", temporaryName).put("parenttype", dt).put("parentfield", key)
                    }
                }
                doc = defaults
                render()
            } else {
                if (!writable) {
                    fun showRecord(response: JSONObject) {
                        val record = response.optJSONObject("data")
                        if (record == null || record.formText("doctype") != dt) {
                            failed("No matching document was returned.")
                            return
                        }
                        doc = record
                        rights = obj("print" to true)
                        info = JSONObject()
                        render()
                    }
                    val route = enc(dt) + "/" + enc(name)
                    api("/api/v2/document/$route/", fail = {
                        api("/api/resource/$route", fail = failed, done = ::showRecord)
                    }, done = ::showRecord)
                    return@api
                }
                api(FRAPPE_METHOD + "frappe.desk.form.load.getdoc", obj("doctype" to dt, "name" to name), fail = failed) { rawDoc ->
                    val saved = rawDoc.objects("docs").firstOrNull { it.formText("doctype") == dt }
                    if (saved == null) {
                        failed("$dt $name was not found.")
                    } else {
                        info = rawDoc.optJSONObject("docinfo") ?: JSONObject()
                        rights = info.optJSONObject("permissions") ?: JSONObject()
                        doc = saved
                        render()
                    }
                }
            }
        }
    }

    fun evaluate(mode: String = "state", data: JSONObject = doc, definition: JSONObject = bundle): JSONObject {
        val zone = runCatching { ZoneId.of(activity.boot.formText("time_zone")) }.getOrDefault(ZoneId.systemDefault())
        val now = LocalDateTime.now(zone).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT))
        return activity.local("form", obj("meta" to definition, "doc" to data, "boot" to activity.boot,
            "rights" to rights, "mode" to mode, "now" to now))
    }

    fun changed() {
        dirty = true
        status.text = "Unsaved changes"
        status.setTextColor(activity.accent)
    }

    private fun render() = with(activity) {
        body.removeAllViews()
        label("‹  Back", 16, true).apply { minHeight = dp(48); setTextColor(accent); setOnClickListener { back() } }
        controls.clear()
        val stage = doc.optInt("docstatus")
        val state = when {
            fresh -> "New"
            stage == 2 -> "Cancelled"
            stage == 1 -> "Submitted"
            meta.flag("is_submittable") -> "Draft"
            else -> ""
        }
        label(doc.formText(meta.formText("title_field")).ifBlank { dt }, 21, true)
        val workflowState = workflow?.let { doc.formText(it.formText("workflow_state_field")) }.orEmpty()
        status = label(listOf(name, state, workflowState, doc.formText("status"), if (!editable) "Read only" else "")
            .filter { it.isNotBlank() }.distinct().joinToString("  ·  "), 14)
        if (dirty) changed()
        if (editable) {
            val action = if (stage == 1) "Update" else "Save"
            controls.add(button(action) { save(action) })
        }
        if (fresh && meta.formText("autoname").equals("prompt", true) && editable) {
            field("Name *", doc.formText("__newname")).formEdited { doc.put("__newname", it); changed() }
        }
        val fields = FormFields(this@FormSession, meta, doc)
        body.addView(fields.view)
        fields.update()
        if (fresh) return@with
        gap()
        label("Document", 18, true)
        if (writable) {
            if (workflow != null && stage != 2) workflowActions()
            if (workflow == null && meta.flag("is_submittable")) {
                if (stage == 0 && rights.flag("submit")) controls.add(button("Submit") {
                    confirm("Submit $name?", "Submitting locks most fields and may post ledger entries.") { save("Submit") }
                })
                if (stage == 1 && rights.flag("cancel")) controls.add(button("Cancel document") {
                    clean { confirm("Cancel $name?", "This will cancel the submitted document.") { save("Cancel") } }
                })
            }
            if (!meta.flag("issingle")) {
                if (stage == 2 && rights.flag("amend") && rights.flag("create")) controls.add(button("Amend") { copy(true) })
                if (rights.flag("create")) controls.add(button("Duplicate") { copy(false) })
                if (stage != 1 && rights.flag("delete")) controls.add(button("Delete") {
                    confirm("Delete $name?", "This removes the document and any unsaved changes.") {
                        transact { fail ->
                            api(FRAPPE_METHOD + "frappe.client.delete", obj("doctype" to dt, "name" to name), "POST", fail) {
                                pendingDialog?.dismiss()
                                toast("Deleted $name")
                                back()
                            }
                        }
                    }
                })
            }
            if (stage != 2 && (!meta.flag("is_submittable") || stage == 1)) {
                documentActions(dt, doc, rights) { run -> clean(run) }
            }
        }
        if (rights.flag("print")) button("Print PDF") {
            val formats = listOf("Standard") + meta.objects("__print_formats").filterNot { it.flag("disabled") }
                .map { it.formText("name") }.filter { it.isNotBlank() && it != "Standard" }
            clean {
                AlertDialog.Builder(activity).setTitle("Print format").setItems(formats.toTypedArray()) { _, i ->
                    pdf(dt, name, if (i == 0) "" else formats[i])
                }.show()
            }
        }
        attachmentList()
        info.objects("comments").takeIf { it.isNotEmpty() }?.let { comments ->
            label("Comments", 18, true)
            for (comment in comments) {
                label(comment.formText("owner") + "  ·  " + comment.formText("creation").take(16), 13, true)
                label(formPlain(comment.formText("content")))
            }
        }
        val snapshot = JSONObject(doc.toString())
        flowActions(dt, snapshot)
        related(dt, snapshot)
    }

    private fun clean(block: () -> Unit) {
        if (dirty) activity.toast("Save your changes first.") else if (!busy) block()
    }

    private fun transact(run: ((String) -> Unit) -> Unit) {
        if (busy || !activity.writable) return
        busy = true
        pendingDialog = AlertDialog.Builder(activity).setMessage("Working…").setCancelable(false).show()
        controls.forEach { it.isEnabled = false }
        run { message ->
            pendingDialog?.dismiss()
            busy = false
            controls.forEach { it.isEnabled = true }
            activity.toast(message)
        }
    }

    private fun save(action: String) = with(activity) {
        val result = evaluate("save")
        val prepared = result.optJSONObject("doc") ?: return@with toast("Unable to validate this document.")
        val missing = result.optJSONArray("missing") ?: JSONArray()
        if (fresh && meta.formText("autoname").equals("prompt", true) && prepared.formText("__newname").isBlank()) missing.put("Name")
        if (missing.length() > 0 && action != "Cancel") {
            AlertDialog.Builder(activity).setTitle("Required fields")
                .setMessage((0 until missing.length()).joinToString("\n") { missing.optString(it) })
                .setPositiveButton("OK", null).show()
            return@with
        }
        transact { fail ->
            call("save", obj("doc" to prepared, "action" to action), fail) { response ->
                pendingDialog?.dismiss()
                val saved = response as? JSONObject
                if (saved?.flag("queued") == true) {
                    toast("Queued for sync")
                    back()
                } else if (saved == null || saved.formText("name").isBlank()) {
                    fail("No saved document returned. Check the list before retrying.")
                } else {
                    name = saved.formText("name")
                    dirty = false
                    toast("Saved $name")
                    refresh()
                }
            }
        }
    }

    private fun copy(amend: Boolean) {
        val result = evaluate(if (amend) "amend" else "duplicate").optJSONObject("doc")
            ?: return activity.toast("Could not copy this document.")
        activity.editDoc(dt, result)
    }

    private fun workflowActions() = with(activity) {
        val request = obj("doc" to obj("doctype" to dt, "name" to name).toString())
        val placeholder = label("Checking workflow…", 14)
        api(FRAPPE_METHOD + "frappe.model.workflow.get_transitions", request, fail = { placeholder.text = it }) { raw ->
            val choices = raw.objects("message").filter {
                it.flag("allow_self_approval") || boot.formText("user") != doc.formText("owner") || boot.formText("user") == "Administrator"
            }.distinctBy { it.formText("action") }
            placeholder.text = if (choices.isEmpty()) "No available workflow actions" else "Workflow"
            choices.forEachIndexed { index, transition ->
                val action = transition.formText("action")
                val next = transition.formText("next_state")
                val control = button("$action  →  $next") {
                    clean {
                        confirm("$action $name?", "Move this document to $next.") {
                            transact { fail ->
                                api(FRAPPE_METHOD + "frappe.model.workflow.apply_workflow",
                                    obj("doc" to request.getString("doc"), "action" to action), "POST", fail) {
                                    pendingDialog?.dismiss()
                                    refresh()
                                }
                            }
                        }
                    }
                }
                controls.add(control)
                body.removeView(control)
                body.addView(control, body.indexOfChild(placeholder) + index + 1)
            }
        }
    }

    private fun attachmentList() = with(activity) {
        val list = info.objects("attachments")
        if (list.isEmpty() && !editable) return@with
        label("Attachments · ${list.size}", 18, true)
        for (file in list) {
            val url = file.formText("file_url")
            val filename = file.formText("file_name").ifBlank { url.substringAfterLast('/') }
            row(filename, if (file.flag("is_private")) "Private" else "Open file") { openAttachment(url, filename) }
        }
        if (editable) button("Attach file or photo") {
            clean { attach(dt, name) { refresh() } }
        }
    }

    fun openAttachment(url: String, filename: String = url.substringAfterLast('/')) {
        when {
            url.startsWith("/files/") || url.startsWith("/private/files/") ->
                activity.download(url, JSONObject(), filename.replace(Regex("[^a-zA-Z0-9._ -]"), "_"))
            url.startsWith("https://") || url.startsWith("http://") -> activity.external(url)
            else -> activity.toast("This file is unavailable.")
        }
    }
}
