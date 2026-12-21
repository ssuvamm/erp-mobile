package `in`.lumevo.erp

import android.app.AlertDialog
import android.text.TextUtils
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

private const val LOG = "/api/method/frappe.desk.doctype.notification_log.notification_log"
private const val FORM = "/api/method/frappe.desk.form"

fun MainActivity.notifications() {
    var unreadOnly = false
    var limit = 30
    screen("Notifications") {
        button(if (unreadOnly) "Show all notifications" else "Show unread only") {
            unreadOnly = !unreadOnly
            limit = 30
            refresh()
        }
        val args = obj("limit" to limit)
        if (unreadOnly) args.put("read", 0)
        val status = label("Loading notifications…")
        api("$LOG.get_notification_logs", args, fail = { status.text = it }) { raw ->
            val logs = raw.optJSONObject("message")?.reportList("notification_logs").orEmpty()
            val unread = logs.count { !it.reportFlag("read") }
            status.text = if (logs.isEmpty()) "No notifications" else "$unread unread of ${logs.size} shown"
            if (writable && unread > 0) button("Mark all as read") {
                confirm("Mark all as read", "Include older notifications outside this list?") {
                    if (writable) api("$LOG.mark_all_as_read", method = "POST") { refresh() }
                }
            }
            logs.forEach { log ->
                val title = log.strReport("subject").reportPlain().ifBlank { log.strReport("type") }
                val summary = listOf(log.strReport("from_user"), log.strReport("creation").take(16))
                    .filter(String::isNotBlank).joinToString("  ·  ")
                val isUnread = !log.reportFlag("read")
                row(if (isUnread) "●  $title" else title, summary) {
                    fun open() {
                        val dt = log.strReport("document_type")
                        val name = log.strReport("document_name")
                        val link = log.strReport("link")
                        when {
                            dt.isNotBlank() && name.isNotBlank() -> openDoc(dt, name)
                            link.startsWith("/desk/") || link.startsWith("/app/") -> desk(link)
                            else -> screen("Notification") {
                                label(title, 18, true)
                                label(summary, 14)
                                label(log.strReport("email_content").ifBlank { log.strReport("description") }.reportPlain())
                            }
                        }
                    }
                    if (isUnread && writable) api("$LOG.mark_as_read", obj("docname" to log.strReport("name")), "POST",
                        fail = { toast(it); open() }) { open() }
                    else open()
                }
            }
            if (logs.size == limit) button("Show older notifications") { limit += 30; refresh() }
        }
    }
}

fun MainActivity.related(dt: String, doc: JSONObject) {
    val name = doc.strReport("name")
    if (name.isBlank()) return
    row("Activity and files", "Timeline, comments, assignments and sharing") {
        screen("Activity · $name") {
            val status = label("Loading activity…")
            api("$FORM.load.get_docinfo", obj("doctype" to dt, "name" to name), fail = { status.text = it }) { raw ->
                val info = raw.optJSONObject("docinfo")
                if (info == null) {
                    status.text = "Activity unavailable"
                    return@api
                }
                status.visibility = View.GONE
                documentPanel(dt, name, info)
            }
        }
    }
}

private fun MainActivity.documentPanel(dt: String, name: String, info: JSONObject) {
    var posting = false
    fun reference() = obj("doctype" to dt, "name" to name)
    fun post(path: String, args: JSONObject) {
        if (!writable || posting) return
        posting = true
        api(path, args, "POST", fail = { posting = false; toast(it) }) { refresh() }
    }
    if (writable) {
        val following = info.strReport("is_document_followed") !in listOf("", "false", "0")
        button(if (following) "Unfollow" else "Follow") {
            val method = if (following) "unfollow_document" else "follow_document"
            post("$FORM.document_follow.$method", obj("doctype" to dt, "doc_name" to name))
        }
        val comment = field("Add a comment").apply { setSingleLine(false); minLines = 2 }
        button("Post comment") {
            val content = comment.text.toString().trim()
            if (content.isBlank()) comment.error = "Enter a comment" else {
                post("$FORM.utils.add_comment", obj("reference_doctype" to dt, "reference_name" to name,
                    "comment_email" to boot.strReport("user"), "comment_by" to boot.strReport("full_name"),
                    "content" to TextUtils.htmlEncode(content).replace("\n", "<br>")))
            }
        }
    }
    label("Files", 18, true)
    val files = info.reportList("attachments")
    if (files.isEmpty()) label("No files", 14)
    files.forEach { file ->
        val url = file.strReport("file_url")
        val filename = file.strReport("file_name").ifBlank { url.substringAfterLast('/') }
        val privacy = if (file.reportFlag("is_private")) "Private" else "Public"
        row(filename, "$privacy  ·  ${file.optLong("file_size")} bytes") {
            when {
                url.startsWith("/files/") || url.startsWith("/private/files/") ->
                    download("/api/method/frappe.handler.download_file", obj("file_url" to url),
                        filename.substringAfterLast('/').substringAfterLast('\\'))
                url.startsWith("https://") || url.startsWith("http://") -> external(url)
                else -> openDoc("File", file.strReport("name"))
            }
        }
    }
    if (writable) button("Attach file") { if (writable) attach(dt, name) { refresh() } }

    label("Assigned to", 18, true)
    val assignments = info.reportList("assignments")
    if (assignments.isEmpty()) label("Unassigned", 14)
    assignments.forEach { assignment ->
        val user = assignment.strReport("owner")
        row(user, assignment.strReport("description").reportPlain()) {
            if (!writable) openDoc("ToDo", assignment.strReport("name")) else {
                AlertDialog.Builder(this).setTitle(user).setItems(arrayOf("View task", "Complete", "Remove assignment")) { _, i ->
                    if (i == 0) openDoc("ToDo", assignment.strReport("name")) else {
                        val method = if (i == 1) "close" else "remove"
                        confirm("Update assignment", "Apply this change to $user on $name?") {
                            post("$FORM.assign_to.$method", reference().put("assign_to", user))
                        }
                    }
                }.show()
            }
        }
    }
    if (writable) button("Assign to user") {
        collaborationDialog(false) { user, description, _ ->
            post("$FORM.assign_to.add", reference().put("assign_to", JSONArray().put(user).toString())
                .put("description", TextUtils.htmlEncode(description)))
        }
    }
    label("Shared with", 18, true)
    val shares = info.reportList("shared")
    if (shares.isEmpty()) label("No explicit shares", 14)
    shares.forEach { share ->
        val user = if (share.reportFlag("everyone")) "Everyone" else share.strReport("user")
        val rights = listOf("read", "write", "submit", "share").filter { share.reportFlag(it) }
        label("$user  ·  ${rights.joinToString()}", 14)
    }
    if (writable && info.optJSONObject("permissions")?.reportFlag("share") == true) button("Share with user") {
        collaborationDialog(true) { user, _, write ->
            post("/api/method/frappe.share.add", reference().put("user", user).put("read", 1).put("write", if (write) 1 else 0))
        }
    }
    gap()
    label("Timeline", 18, true)
    val entries = listOf("comments", "communications", "automated_messages", "versions", "assignment_logs",
        "share_logs", "attachment_logs", "info_logs", "like_logs", "workflow_logs", "milestones")
        .flatMap { kind -> info.reportList(kind).map { kind to it } }.sortedByDescending { it.second.strReport("creation") }
    if (entries.isEmpty()) label("No activity", 14)
    entries.forEach { (kind, event) ->
        val author = event.strReport("owner").ifBlank { event.strReport("sender") }
        val caption = event.strReport("comment_type").ifBlank { event.strReport("subject") }
            .ifBlank { kind.replace('_', ' ').replaceFirstChar { it.uppercase() } }
        val content = if (kind == "versions") {
            val changes = runCatching { JSONObject(event.strReport("data")).optJSONArray("changed") }.getOrNull()
            (0 until (changes?.length() ?: 0)).mapNotNull { changes?.optJSONArray(it)?.optString(0) }
                .joinToString(", ").replace('_', ' ').ifBlank { "Document updated" }
        } else event.strReport("content").reportPlain()
        val subtitle = listOf(author, event.strReport("creation").take(16), content.take(180))
            .filter(String::isNotBlank).joinToString("  ·  ")
        row(caption.reportPlain(), subtitle) {
            AlertDialog.Builder(this).setTitle(caption.reportPlain()).setMessage("$author\n${event.strReport("creation")}\n\n$content")
                .setPositiveButton("Close", null).show()
        }
    }
}

private fun MainActivity.collaborationDialog(sharing: Boolean, submit: (String, String, Boolean) -> Unit) {
    val form = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(8), dp(18), dp(8))
    }
    val user = EditText(this).apply { hint = "User email or ID"; setSingleLine() }
    val description = EditText(this).apply { hint = "Assignment description" }
    val write = CheckBox(this).apply { text = "Allow editing" }
    form.addView(user)
    if (sharing) form.addView(write) else form.addView(description)
    val title = if (sharing) "Share" else "Assign"
    val dialog = AlertDialog.Builder(this).setTitle(title).setView(form)
        .setNegativeButton("Cancel", null).setPositiveButton(title, null).show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val target = user.text.toString().trim()
        if (target.isBlank()) user.error = "Enter a user" else if (writable) {
            dialog.dismiss()
            submit(target, description.text.toString().trim(), write.isChecked)
        }
    }
}
