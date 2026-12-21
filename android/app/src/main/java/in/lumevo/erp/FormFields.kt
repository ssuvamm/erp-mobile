package `in`.lumevo.erp

import android.app.AlertDialog
import android.graphics.Typeface
import android.text.Editable
import android.text.Html
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject

internal fun formPlain(value: String): String = Html.fromHtml(value, Html.FROM_HTML_MODE_COMPACT).toString().trim()

internal fun EditText.formEdited(change: (String) -> Unit) {
    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) = change(s.toString())
    })
}

internal class FormFields(
    val session: FormSession,
    val meta: JSONObject,
    val values: JSONObject,
    private val root: JSONObject = values,
    private val table: String = "",
    private val index: Int = -1,
    private val locked: Boolean = false
) {
    val a = session.activity
    val view = stack()
    val fields = meta.objects("fields")
    private val tabs = LinearLayout(a)
    private var selected = 0
    private val checks = mutableListOf<() -> Unit>()
    private val pages = mutableListOf<Triple<JSONObject?, LinearLayout, Button>>()
    private val sections = mutableListOf<Triple<JSONObject?, LinearLayout, LinearLayout>>()
    private var states = JSONObject()
    private val reevaluate = Runnable { if (view.isAttachedToWindow) update() }
    private val refreshKeys = mutableSetOf<String>()

    fun stack() = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    fun LinearLayout.caption(title: String, size: Int = 14, strong: Boolean = false) = TextView(a).also {
        it.text = title
        it.textSize = size.toFloat()
        it.setTextColor(if (strong) a.ink else a.muted)
        if (strong) it.setTypeface(null, Typeface.BOLD)
        it.setPadding(0, a.dp(7), 0, a.dp(4))
        addView(it)
    }

    fun LinearLayout.action(title: String, run: () -> Unit) = Button(a).also {
        it.text = title
        it.isAllCaps = false
        it.setTextColor(a.accent)
        it.setOnClickListener { run() }
        addView(it)
    }

    init {
        view.addView(HorizontalScrollView(a).apply { addView(tabs); isHorizontalScrollBarEnabled = false })
        var tab: JSONObject? = null
        var section: JSONObject? = null
        var page: LinearLayout? = null
        var inner: LinearLayout? = null
        for (df in fields) {
            when (df.formText("fieldtype")) {
                "Tab Break" -> { tab = df; page = null; inner = null; section = null }
                "Section Break" -> { section = df; inner = null }
                "Column Break", "Fold" -> Unit
                else -> {
                    if (page == null) {
                        page = stack()
                        val id = pages.size
                        val button = tabs.action(tab?.formText("label").orEmpty().ifBlank { "Details" }) {
                            selected = id
                            switchPage()
                        }
                        pages.add(Triple(tab, page, button))
                        view.addView(page)
                    }
                    if (inner == null) {
                        val group = stack()
                        page.addView(group)
                        val content = stack()
                        val title = section?.formText("label").orEmpty()
                        if (title.isNotBlank()) {
                            if (section?.flag("collapsible") == true) {
                                val toggle = group.action("▾  $title") {}
                                toggle.setOnClickListener {
                                    val opening = content.visibility == View.GONE
                                    content.visibility = if (opening) View.VISIBLE else View.GONE
                                    toggle.text = if (opening) "▾  $title" else "▸  $title"
                                }
                            } else group.caption(title, 18, true)
                        }
                        sections.add(Triple(section, group, content))
                        group.addView(content)
                        inner = content
                    }
                    register(inner, df)
                }
            }
        }
    }

    private fun register(parent: LinearLayout, df: JSONObject) {
        val key = df.formText("fieldname")
        val slot = stack()
        parent.addView(slot)
        var previous: Pair<Boolean, Boolean>? = null
        checks.add {
            val state = states.optJSONObject(key)
            slot.visibility = if (visible(df)) View.VISIBLE else View.GONE
            val mode = (locked || !session.editable || state?.flag("read_only") != false) to (state?.flag("required") == true)
            if (slot.visibility == View.VISIBLE && (mode != previous || key in refreshKeys)) {
                previous = mode
                slot.removeAllViews()
                slot.renderField(df, mode.first, mode.second)
            }
        }
    }

    private fun visible(df: JSONObject?): Boolean {
        if (df == null) return true
        return states.optJSONObject(df.formText("fieldname"))?.flag("visible")
            ?: (!df.flag("hidden") && df.optInt("permlevel") == 0)
    }
    private fun hasVisible(group: ViewGroup) = (0 until group.childCount).any { group.getChildAt(it).visibility == View.VISIBLE }

    fun update() {
        view.removeCallbacks(reevaluate)
        val result = session.evaluate(data = root)
        states = if (index < 0) result.optJSONObject("states") ?: JSONObject()
            else result.optJSONObject("children")?.optJSONArray(table)?.optJSONObject(index) ?: JSONObject()
        checks.forEach { it() }
        refreshKeys.clear()
        for ((head, group, inner) in sections) group.visibility = if (visible(head) && hasVisible(inner)) View.VISIBLE else View.GONE
        for ((head, page, tab) in pages) tab.visibility = if (visible(head) && hasVisible(page)) View.VISIBLE else View.GONE
        if (pages.getOrNull(selected)?.third?.visibility != View.VISIBLE) selected = pages.indexOfFirst { it.third.visibility == View.VISIBLE }
        switchPage()
    }

    private fun switchPage() {
        tabs.visibility = if (pages.count { it.third.visibility == View.VISIBLE } > 1) View.VISIBLE else View.GONE
        pages.forEachIndexed { i, (_, page, button) ->
            page.visibility = if (i == selected) View.VISIBLE else View.GONE
            button.setTextColor(if (i == selected) a.accent else a.muted)
            button.setTypeface(null, if (i == selected) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    fun put(key: String, value: Any, rebuild: Boolean = true) {
        values.put(key, value)
        if (index < 0) session.changed()
        if (rebuild) refreshKeys.add(key)
        view.removeCallbacks(reevaluate)
        view.postDelayed(reevaluate, if (rebuild) 0L else 180L)
    }

    private fun LinearLayout.renderField(df: JSONObject, readOnly: Boolean, required: Boolean) {
        val kind = df.formText("fieldtype")
        val key = df.formText("fieldname")
        val title = df.fieldTitle() + if (required) " *" else ""
        val value = values.formText(key)
        val options = df.formText("options")
        val linkType = if (kind == "Dynamic Link") values.formText(options) else options
        when (kind) {
            "Heading" -> { caption(title, 18, true); return }
            "HTML" -> { if (options.isNotBlank()) caption(formPlain(options)); return }
            "Button", "Vue Component" -> {
                if (!session.fresh && (kind != "Button" || !readOnly)) action("$title · Open in Desk") { a.desk(session.deskPath) }
                return
            }
            "Image" -> {
                val image = values.formText(options)
                if (image.isNotBlank()) action("View $title") { session.openAttachment(image) }
                return
            }
            "Table", "Table MultiSelect" -> { renderTable(df, title, readOnly); return }
        }
        if (kind == "Check") {
            addView(CheckBox(a).apply {
                text = title
                setTextColor(a.ink)
                isChecked = values.flag(key)
                isEnabled = !readOnly
                setOnCheckedChangeListener { _, on -> put(key, if (on) 1 else 0, false) }
            })
            return
        }
        caption(title, 14, true)
        if (kind in listOf("Link", "Dynamic Link") && value.isNotEmpty() && linkType.isNotBlank()) {
            action("Open $value") { a.openDoc(linkType, value) }
        }
        if (kind in listOf("Attach", "Attach Image") && value.isNotEmpty()) {
            action(value.substringAfterLast('/')) { session.openAttachment(value) }
        }
        if (kind == "Signature" && value.startsWith("data:image/")) signaturePreview(value)
        if (readOnly) {
            when (kind) {
                "Password", "Signature" -> caption(if (value.isEmpty()) "—" else "••••••")
                "Text Editor", "HTML Editor" -> caption(formPlain(value).ifBlank { "—" }, 16)
                "Link", "Dynamic Link", "Attach", "Attach Image" -> if (value.isBlank() || linkType.isBlank() && kind.endsWith("Link")) caption(value.ifBlank { "—" })
                "Attachment Gallery" -> caption("See attachments below")
                else -> caption(value.ifBlank { "—" }, 16).setTextIsSelectable(true)
            }
            return
        }
        val picks = options.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val clearable = when (kind) {
            "Select" -> {
                if (picks.isEmpty()) input(df, value) else action(value.ifBlank { "Choose…" }) {
                    AlertDialog.Builder(a).setTitle(title).setItems(picks.toTypedArray()) { _, i -> put(key, picks[i]) }.show()
                }
                true
            }
            "Link", "Dynamic Link" -> {
                action(if (linkType.isBlank()) "Choose ${options.replace('_', ' ')} first" else "Find $linkType") {
                    if (linkType.isNotBlank()) searchLink(df, linkType)
                }
                true
            }
            "Date", "Time", "Datetime" -> { action(value.ifBlank { "Choose $kind" }) { pickDate(kind, value) { put(key, it) } }; true }
            "Rating" -> {
                addView(RatingBar(a).apply {
                    numStars = options.toIntOrNull()?.coerceIn(1, 10) ?: 5
                    stepSize = 0.5f
                    rating = values.optDouble(key, 0.0).toFloat() * numStars
                    setOnRatingBarChangeListener { bar, stars, user -> if (user) put(key, stars / bar.numStars, false) }
                }, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                false
            }
            "Signature" -> { action("Sign") { captureSignature { put(key, it) } }; true }
            "Attach", "Attach Image", "Attachment Gallery" -> {
                action("Attach file or photo") { a.attach(session.dt, valuesForParent().formText("name")) { put(key, it) } }
                if (kind != "Attachment Gallery") input(df, value)
                false
            }
            else -> {
                input(df, value)
                when (kind) {
                    "Barcode" -> action("Scan barcode") { a.scan { put(key, it) } }
                    "Geolocation" -> action("Use current location") {
                        a.locate { lat, lon ->
                            val point = obj("type" to "Point", "coordinates" to JSONArray().put(lon).put(lat))
                            val feature = obj("type" to "Feature", "geometry" to point, "properties" to JSONObject())
                            put(key, obj("type" to "FeatureCollection", "features" to JSONArray().put(feature)).toString())
                        }
                    }
                    "Color" -> action("Choose color") { chooseColor(value) { put(key, it) } }
                }
                false
            }
        }
        if (clearable && value.isNotEmpty() && !required) action("Clear $title") {
            if (kind == "Link" || kind == "Dynamic Link") setLink(df, linkType, "") else put(key, "")
        }
        val description = df.formText("description")
        if (description.isNotBlank()) caption(formPlain(description), 13)
    }

    fun valuesForParent() = root

    private fun LinearLayout.input(df: JSONObject, value: String) {
        val key = df.formText("fieldname")
        val kind = df.formText("fieldtype")
        val number = kind in listOf("Int", "Long Int", "Currency", "Float", "Percent", "Duration")
        val multiline = kind in listOf("JSON", "Geolocation", "Code", "Text", "Long Text", "Small Text", "Text Editor", "HTML Editor", "Markdown Editor")
        val edit = if (kind == "Autocomplete") AutoCompleteTextView(a).apply {
            setAdapter(ArrayAdapter(a, android.R.layout.simple_dropdown_item_1line, df.formText("options").lines()))
            threshold = 1
        } else EditText(a)
        edit.apply {
            setTextColor(a.ink)
            setHintTextColor(a.muted)
            hint = when (kind) {
                "Duration" -> "Seconds"
                "Color" -> "#RRGGBB"
                "Password" -> if (value.isNotBlank()) "••••••" else "Password"
                else -> df.fieldTitle()
            }
            inputType = when {
                number -> InputType.TYPE_CLASS_NUMBER or
                    (if (kind.endsWith("Int")) 0 else InputType.TYPE_NUMBER_FLAG_DECIMAL) or
                    (if (df.flag("non_negative")) 0 else InputType.TYPE_NUMBER_FLAG_SIGNED)
                kind == "Password" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                kind == "Phone" || df.formText("options") == "Phone" -> InputType.TYPE_CLASS_PHONE
                df.formText("options") == "Email" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                df.formText("options") == "URL" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                multiline -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                else -> InputType.TYPE_CLASS_TEXT
            }
            if (multiline) minLines = 2
            if (kind == "Code" || kind == "JSON") typeface = Typeface.MONOSPACE
            if (kind != "Password") setText(value)
            val max = df.optInt("length")
            if (max > 0 && !number) filters = arrayOf(InputFilter.LengthFilter(max))
            formEdited { text ->
                val raw = if (number) text.replace(',', '.') else text
                val parsed: Any = if (number) raw.toLongOrNull() ?: raw.toDoubleOrNull()?.takeIf { it.isFinite() } ?: raw else raw
                put(key, parsed, false)
            }
        }
        addView(edit)
    }

    private fun LinearLayout.renderTable(df: JSONObject, title: String, readOnly: Boolean) {
        val key = df.formText("fieldname")
        val child = session.bundle.objects("children").firstOrNull { it.formText("name") == df.formText("options") }
        val rows = values.objects(key)
        caption("$title · ${rows.size}", 17, true)
        if (child == null || index >= 0) {
            caption("Open this table in Desk")
            if (!session.fresh) action("Open Desk") { a.desk(session.deskPath) }
            return
        }
        val candidates = child.objects("fields").filter { !it.flag("hidden") && it.optInt("permlevel") == 0 && it.formText("fieldtype") !in listOf("Password", "Signature", "HTML", "Button") }
        val columns = candidates.sortedByDescending { it.flag("in_list_view") }
        rows.forEachIndexed { i, item ->
            val description = columns.mapNotNull { col ->
                val v = item.formText(col.formText("fieldname"))
                if (v.isBlank()) null else col.fieldTitle() + "  " + formPlain(v.take(90))
            }.take(4).joinToString("\n")
            action("${i + 1}    " + description.ifBlank { "View row" }) { rowDialog(key, child, i, readOnly) }
        }
        if (!readOnly) action("+ Add " + child.formText("name")) { rowDialog(key, child, rows.size, false) }
    }

    private fun rowDialog(key: String, child: JSONObject, i: Int, readOnly: Boolean) {
        // Edit a snapshot so Back and Cancel never leak a partial row into the document.
        val copy = JSONObject(values.toString())
        val rows = copy.optJSONArray(key) ?: JSONArray().also { copy.put(key, it) }
        val adding = i == rows.length()
        val item = if (adding) {
            val bundle = obj("meta" to child, "children" to JSONArray())
            val row = session.evaluate("new", JSONObject(), bundle).optJSONObject("doc") ?: return a.toast("Cannot prepare this row.")
            row.remove("name")
            row.put("doctype", child.formText("name")).put("idx", i + 1).put("__islocal", 1)
                .put("parent", values.formText("name")).put("parenttype", session.dt).put("parentfield", key)
            rows.put(row)
            row
        } else rows.getJSONObject(i)
        val editor = FormFields(session, child, item, copy, key, i, readOnly)
        editor.view.setPadding(a.dp(20), 0, a.dp(20), a.dp(16))
        val builder = AlertDialog.Builder(a).setTitle(child.formText("name") + " · " + (i + 1))
            .setView(ScrollView(a).apply { addView(editor.view) }).setNegativeButton(if (readOnly) "Close" else "Cancel", null)
        if (!readOnly) builder.setPositiveButton("Done") { _, _ -> put(key, rows) }
        if (!adding && !readOnly) builder.setNeutralButton("Delete", null)
        val dialog = builder.show()
        editor.update()
        if (!adding && !readOnly) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            a.confirm("Delete row ${i + 1}?", "This change takes effect when you save the document.") {
                rows.remove(i)
                for (n in 0 until rows.length()) rows.optJSONObject(n)?.put("idx", n + 1)
                put(key, rows)
                dialog.dismiss()
            }
        }
    }
}
