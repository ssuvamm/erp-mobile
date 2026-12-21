package `in`.lumevo.erp

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.text.Html
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

internal const val QUERY = "/api/method/frappe.desk.query_report"
internal const val BUILDER = "/api/method/frappe.desk.reportview"

internal fun JSONObject.strReport(key: String) = if (isNull(key)) "" else optString(key)
internal fun JSONObject.reportFlag(key: String) = strReport(key) in setOf("true", "1")
internal fun JSONObject.reportList(key: String): List<JSONObject> {
    val array = optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
}
internal fun String.reportPlain(): String =
    if ('<' in this || '&' in this) Html.fromHtml(this, Html.FROM_HTML_MODE_COMPACT).toString().trim() else this

internal fun MainActivity.reportFilters(script: String): List<JSONObject> {
    val today = runCatching { LocalDate.now(ZoneId.of(boot.strReport("time_zone"))) }.getOrDefault(LocalDate.now())
    return local("filters", obj("script" to script, "today" to today.toString(),
        "defaults" to (boot.optJSONObject("defaults") ?: JSONObject()))).reportList("fields")
}

internal fun MainActivity.reportExport(name: String, path: String, args: JSONObject) {
    val file = name.replace(Regex("[^\\p{L}\\p{N} _.-]"), "_").take(70)
    val bar = LinearLayout(this)
    for ((extension, format) in listOf("csv" to "CSV", "xlsx" to "Excel")) {
        bar.addView(Button(this).apply {
            text = "Export ${extension.uppercase()}"
            isAllCaps = false
            setOnClickListener {
                download("$path.export_query", JSONObject(args.toString()).put("file_format_type", format), "$file.$extension")
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }
    body.addView(bar)
}

fun MainActivity.report(name: String, filters: JSONObject = JSONObject()) {
    val selected = JSONObject(filters.toString())
    var builderFilters: JSONArray? = null
    var offset = 0
    var initialized = false
    screen(name) {
        val loading = label("Loading report…")
        fun failed(message: String) {
            loading.text = message
            button("Retry") { refresh() }
        }
        fun query(saved: JSONObject?) {
            api("$QUERY.get_script", obj("report_name" to name), fail = ::failed) { raw ->
                val source = raw.optJSONObject("message") ?: return@api failed("Report definition unavailable")
                val fields = (source.reportList("filters") + reportFilters(source.strReport("script")))
                    .filter { it.strReport("fieldname").isNotBlank() && it.strReport("fieldtype") !in
                        setOf("Section Break", "Column Break", "Tab Break", "Fold", "Button", "HTML", "Heading") }
                    .distinctBy { it.strReport("fieldname") }
                if (!initialized) {
                    saved?.keys()?.forEach { if (selected.isNull(it)) selected.put(it, saved.opt(it)) }
                    fields.forEach { df ->
                        val key = df.strReport("fieldname")
                        if (selected.isNull(key)) filterValue(df, df.strReport("default"))?.let { selected.put(key, it) }
                    }
                    initialized = true
                }
                loading.visibility = View.GONE
                val visible = fields.filterNot { it.reportFlag("hidden") }
                val missing = visible.filter { (it.reportFlag("reqd") || it.reportFlag("mandatory")) &&
                    selected.strReport(it.strReport("fieldname")) in listOf("", "[]") }
                val summary = selected.keys().asSequence().map { "${it.replace('_', ' ')} = ${selected.strReport(it)}" }.toList()
                row("Filters", summary.joinToString(" · ").take(220).ifBlank { "Set report filters" }) {
                    editReportFilters(visible, selected)
                }
                if (missing.isNotEmpty()) {
                    label("Required fields · " + missing.joinToString { it.filterTitle() })
                    return@api
                }
                val args = obj("report_name" to name, "filters" to selected.toString(), "are_default_filters" to 0)
                val links = fields.filter { it.strReport("fieldtype") == "Link" && it.strReport("options").isNotBlank() }
                if (links.isNotEmpty()) args.put("js_filters", JSONArray(links.map {
                    obj("fieldname" to it.strReport("fieldname"), "fieldtype" to "Link", "options" to it.strReport("options"))
                }).toString())
                val status = label("Running report…")
                api("$QUERY.run", args, fail = { status.text = it }) runQuery@{ result ->
                    val data = result.optJSONObject("message") ?: run {
                        status.text = "No report data"
                        return@runQuery
                    }
                    if (data.reportFlag("prepared_report") && data.isNull("result")) {
                        status.text = data.strReport("error").ifBlank { "No prepared result for these filters yet." }
                        if (writable) button("Prepare report") {
                            if (writable) api("/api/method/frappe.core.doctype.prepared_report.prepared_report.make_prepared_report",
                                obj("report_name" to name, "filters" to selected.toString()), "POST") {
                                status.text = "Report queued. Check again when processing finishes."
                            }
                        }
                        button("Check again") { refresh() }
                        return@runQuery
                    }
                    status.visibility = View.GONE
                    val table = local("report", obj("response" to data))
                    if (table.strReport("message").isNotBlank()) label(table.strReport("message"))
                    data.reportList("report_summary").forEach {
                        val caption = it.strReport("label").reportPlain()
                        label(listOf(caption, it.strReport("currency"), it.strReport("value").reportPlain())
                            .filter(String::isNotBlank).joinToString("  "), 16, true)
                    }
                    table.optJSONObject("chart")?.let { reportChart(body, it) }
                    if ((table.optJSONArray("rows")?.length() ?: 0) > 0) {
                        reportExport(name, QUERY, obj("report_name" to name, "filters" to selected.toString()))
                    }
                    reportTable(table)
                }
            }
        }
        api("/api/resource/Report/${enc(name)}", fail = { query(null) }) { raw ->
            val doc = raw.optJSONObject("data") ?: JSONObject()
            val settings = runCatching { JSONObject(doc.strReport("json")) }.getOrNull() ?: JSONObject()
            when {
                doc.reportFlag("disabled") -> failed("This report is disabled.")
                doc.strReport("report_type") == "Report Builder" -> {
                    loading.visibility = View.GONE
                    val dt = doc.strReport("ref_doctype")
                    val active = builderFilters ?: (settings.optJSONArray("filters") ?: JSONArray()).apply {
                        selected.keys().forEach { key ->
                            val value = selected.optJSONArray(key)
                            put(JSONArray().put(dt).put(key).put(value?.optString(0) ?: "=")
                                .put(value?.opt(1) ?: selected.opt(key)))
                        }
                    }
                    builderFilters = active
                    builderReport(name, dt, settings, active, offset) { updated, start ->
                        builderFilters = updated
                        offset = start
                        refresh()
                    }
                }
                else -> query(settings.optJSONObject("filters"))
            }
        }
    }
}

private fun JSONObject.filterTitle() = strReport("label").ifBlank { strReport("fieldname").replace('_', ' ') }
private fun filterValue(df: JSONObject, input: String): Any? {
    val value = input.trim()
    return when {
        df.strReport("fieldtype") == "Check" -> if (value in listOf("true", "1")) 1 else 0
        value.isBlank() -> null
        df.strReport("fieldtype") in listOf("MultiSelectList", "DateRange", "MultiSelect") ->
            runCatching { JSONArray(value) }.getOrElse { JSONArray(value.split(',').map(String::trim).filter(String::isNotBlank)) }
        else -> value
    }
}

private fun MainActivity.editReportFilters(fields: List<JSONObject>, selected: JSONObject) {
    val form = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(8), dp(20), dp(8))
    }
    val readers = linkedMapOf<String, () -> Any?>()
    val extra = JSONObject(selected.toString())
    fields.forEach { df ->
        val key = df.strReport("fieldname")
        val type = df.strReport("fieldtype")
        val title = df.filterTitle() + if (df.reportFlag("mandatory") || df.reportFlag("reqd")) " *" else ""
        val value = selected.optJSONArray(key)?.let { values ->
            (0 until values.length()).joinToString(", ") { values.optString(it) }
        } ?: selected.strReport(key)
        extra.remove(key)
        if (type != "Check") form.addView(android.widget.TextView(this).apply { text = title })
        when {
            type == "Check" -> {
                val check = CheckBox(this).apply { text = title; isChecked = selected.reportFlag(key) }
                form.addView(check)
                readers[key] = { if (check.isChecked) 1 else 0 }
            }
            type == "Select" && df.strReport("options").isNotBlank() -> {
                val choices = (listOf("") + df.strReport("options").lines() + value).distinct()
                val spinner = Spinner(this).apply {
                    adapter = ArrayAdapter(this@editReportFilters, android.R.layout.simple_spinner_dropdown_item, choices)
                    setSelection(choices.indexOf(value))
                    minimumHeight = dp(48)
                }
                form.addView(spinner)
                readers[key] = { filterValue(df, spinner.selectedItem.toString()) }
            }
            else -> {
                val input = EditText(this).apply {
                    setText(value)
                    hint = when (type) {
                        "Date" -> "YYYY-MM-DD"
                        "DateRange" -> "YYYY-MM-DD, YYYY-MM-DD"
                        "MultiSelectList", "MultiSelect" -> "Separate values with commas"
                        "Link" -> df.strReport("options")
                        else -> title
                    }
                    if (type == "Date") {
                        setCompoundDrawablesWithIntrinsicBounds(0, 0, android.R.drawable.ic_menu_my_calendar, 0)
                        setOnClickListener {
                            val date = runCatching { LocalDate.parse(text) }.getOrDefault(LocalDate.now())
                            DatePickerDialog(this@editReportFilters, { _, y, m, d -> setText(LocalDate.of(y, m + 1, d).toString()) },
                                date.year, date.monthValue - 1, date.dayOfMonth).show()
                        }
                    }
                }
                form.addView(input)
                readers[key] = {
                    if (input.text.toString() == value && !selected.isNull(key)) selected.opt(key)
                    else filterValue(df, input.text.toString())
                }
            }
        }
    }
    form.addView(android.widget.TextView(this).apply { text = "Additional filters (JSON)" })
    val other = EditText(this).apply { setText(extra.toString()); minLines = 2 }
    form.addView(other)
    val dialog = AlertDialog.Builder(this).setTitle("Report filters")
        .setView(ScrollView(this).apply { addView(form) })
        .setNegativeButton("Cancel", null).setPositiveButton("Run", null).show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val values = runCatching { JSONObject(other.text.toString().ifBlank { "{}" }) }.getOrNull()
        if (values == null) other.error = "Enter a JSON object" else {
            readers.forEach { (key, read) -> values.put(key, read()) }
            selected.keys().asSequence().toList().forEach { selected.remove(it) }
            values.keys().forEach { selected.put(it, values.opt(it)) }
            dialog.dismiss()
            refresh()
        }
    }
}
