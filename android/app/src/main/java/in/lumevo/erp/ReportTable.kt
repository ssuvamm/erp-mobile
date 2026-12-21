package `in`.lumevo.erp

import android.app.AlertDialog
import android.graphics.Typeface
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

private const val PAGE_SIZE = 30

internal fun MainActivity.builderReport(
    name: String, dt: String, settings: JSONObject, filters: JSONArray, offset: Int,
    update: (JSONArray, Int) -> Unit
) {
    val columns = settings.optJSONArray("fields")?.takeIf { it.length() > 0 } ?: settings.optJSONArray("columns")
    val fields = JSONArray()
    fun qualify(key: String, table: String) = "`tab$table`.`$key`"
    if (columns != null) for (i in 0 until columns.length()) {
        val col = columns.optJSONArray(i)
        val key = col?.optString(0) ?: columns.optString(i)
        if (key.isNotBlank() && key != "_aggregate_column")
            fields.put(if (col != null) qualify(key, col.optString(1, dt)) else key)
    }
    val params = obj("doctype" to dt, "filters" to filters.toString(), "save_user_settings" to "false")
    val sort = listOf("", "_next").mapNotNull { suffix ->
        val field = settings.strReport("sort_by$suffix")
        if (field.isBlank()) null else {
            val direction = if (settings.strReport("sort_order$suffix").equals("asc", true)) "asc" else "desc"
            qualify(field.substringAfterLast('.'), field.substringBeforeLast('.', dt)) + " $direction"
        }
    }.joinToString(", ")
    params.put("order_by", sort.ifBlank { settings.strReport("order_by").ifBlank { qualify("creation", dt) + " desc" } })
    settings.optJSONObject("group_by")?.let { group ->
        val target = group.strReport("aggregate_on").replace("`", "").ifBlank { "name" }
        params.put("group_by", group.strReport("group_by"))
            .put("aggregate_function", group.strReport("aggregate_function").ifBlank { "count" })
            .put("aggregate_on_doctype", target.substringBeforeLast('.', "tab$dt").removePrefix("tab"))
            .put("aggregate_on_field", target.substringAfterLast('.')).put("order_by", "_aggregate_column desc")
    }
    val summary = (0 until filters.length()).mapNotNull { filters.optJSONArray(it) }.joinToString(" · ") {
        val start = if (it.length() >= 4) 1 else 0
        "${it.optString(start)} ${it.optString(start + 1)} ${it.optString(start + 2)}"
    }
    row("Filters · ${filters.length()}", summary.take(200).ifBlank { "Filter by field" }) {
        builderFilters(dt, filters) { update(it, 0) }
    }
    val status = label("Loading rows…")
    fun load() {
        params.put("fields", fields.toString())
        val totals = settings.reportFlag("add_totals_row") || settings.reportFlag("add_total_row")
        val query = JSONObject(params.toString()).put("start", offset).put("page_length", PAGE_SIZE + 1)
        api("$BUILDER.get", query, fail = { status.text = it }) { raw ->
            val message = raw.optJSONObject("message")
            val keys = message?.optJSONArray("keys") ?: JSONArray()
            val rows = message?.optJSONArray("values") ?: JSONArray()
            val labels = JSONArray()
            for (i in 0 until keys.length()) {
                val key = keys.optString(i)
                val field = obj("fieldname" to key, "label" to key.trimStart('_').replace('_', ' ').replaceFirstChar { it.uppercase() })
                if (key == "name") field.put("fieldtype", "Link").put("options", dt)
                labels.put(field)
            }
            status.text = if (rows.length() == 0) "No rows found" else "Rows ${offset + 1}–${offset + minOf(rows.length(), PAGE_SIZE)}"
            if (totals) params.put("add_totals_row", "1")
            reportExport(name, BUILDER, params.put("title", name))
            if (offset > 0) button("Previous page") { update(filters, maxOf(0, offset - PAGE_SIZE)) }
            val more = rows.length() > PAGE_SIZE
            if (more) rows.remove(PAGE_SIZE)
            if (rows.length() > 0) reportTable(local("report", obj("response" to obj("columns" to labels, "result" to rows))))
            if (more) button("Next page") { update(filters, offset + PAGE_SIZE) }
        }
    }
    if (fields.length() > 0) load() else {
        fields.put("name")
        api("/api/method/frappe.desk.form.load.getdoctype", obj("doctype" to dt), fail = { load() }) { raw ->
            val meta = local("meta", obj("response" to raw, "doctype" to dt)).optJSONObject("meta")
            meta?.reportList("fields")?.filter { it.reportFlag("in_list_view") && !it.reportFlag("hidden") &&
                !it.reportFlag("is_virtual") && it.strReport("fieldtype") !in listOf("Table", "Password") }
                ?.forEach { fields.put(it.strReport("fieldname")) }
            load()
        }
    }
}

private fun MainActivity.builderFilters(dt: String, filters: JSONArray, applyFilters: (JSONArray) -> Unit) {
    val form = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(8), dp(18), dp(8))
    }
    val conditions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    form.addView(conditions)
    val readers = linkedMapOf<LinearLayout, () -> JSONArray?>()
    fun addCondition(condition: JSONArray) {
        val start = if (condition.length() >= 4) 1 else 0
        val table = if (start == 1) condition.optString(0) else dt
        val group = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        conditions.addView(group)
        group.addView(TextView(this).apply { text = table })
        val key = EditText(this).apply { hint = "Field name"; setText(condition.optString(start)) }
        val op = condition.optString(start + 1, "=")
        val choices = listOf("=", "!=", ">", ">=", "<", "<=", "like", "not like", "in", "not in",
            "between", "is", "Timespan", op).distinct()
        val operator = Spinner(this).apply {
            adapter = ArrayAdapter(this@builderFilters, android.R.layout.simple_spinner_dropdown_item, choices)
            setSelection(choices.indexOf(op))
            minimumHeight = dp(48)
        }
        val original = condition.opt(start + 2)
        val value = EditText(this).apply {
            hint = "Value or comma-separated list"
            setText(condition.optString(start + 2))
        }
        group.addView(key)
        group.addView(operator)
        group.addView(value)
        group.addView(Button(this).apply {
            text = "Remove filter"
            isAllCaps = false
            setOnClickListener { conditions.removeView(group); readers.remove(group) }
        })
        readers[group] = {
            val field = key.text.toString().trim()
            val selected = operator.selectedItem.toString()
            val input = value.text.toString().trim()
            val parsed = when {
                input == original?.toString() && selected == op -> original
                selected.lowercase() in listOf("in", "not in", "between") ->
                    runCatching { JSONArray(input) }.getOrElse { JSONArray(input.split(',').map(String::trim)) }
                else -> input
            }
            if (field.isBlank()) null else JSONArray().put(table).put(field).put(selected).put(parsed)
        }
    }
    for (i in 0 until filters.length()) filters.optJSONArray(i)?.let { addCondition(it) }
    if (readers.isEmpty()) addCondition(JSONArray())
    form.addView(Button(this).apply {
        text = "Add filter"
        isAllCaps = false
        setOnClickListener { addCondition(JSONArray()) }
    })
    AlertDialog.Builder(this).setTitle("Report Builder filters")
        .setView(ScrollView(this).apply { addView(form) }).setNegativeButton("Cancel", null)
        .setPositiveButton("Run") { _, _ -> applyFilters(JSONArray(readers.values.mapNotNull { it() })) }.show()
}

internal fun MainActivity.reportTable(table: JSONObject) {
    val cols = table.reportList("columns")
    val rows = table.optJSONArray("rows") ?: JSONArray()
    if (rows.length() == 0 || cols.isEmpty()) {
        label("No rows found")
        return
    }
    val holder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    body.addView(holder)
    val size = minOf(PAGE_SIZE, maxOf(1, 600 / cols.size))
    fun showPage(start: Int) {
        holder.removeAllViews()
        val end = minOf(start + size, rows.length())
        if (rows.length() > size) {
            val nav = LinearLayout(this).apply { gravity = Gravity.CENTER }
            fun pageButton(title: String, target: Int) {
                nav.addView(Button(this).apply {
                    text = title
                    isAllCaps = false
                    isEnabled = target in 0 until rows.length()
                    setOnClickListener { showPage(target) }
                })
            }
            pageButton("Previous", start - size)
            nav.addView(TextView(this).apply {
                text = "${start + 1}–$end of ${rows.length()}"
                setTextColor(ink)
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(0, -2, 1f))
            pageButton("Next", end)
            holder.addView(nav)
        }
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        holder.addView(HorizontalScrollView(this).apply { addView(grid) })
        fun line(data: JSONObject?, total: Boolean, index: Int) {
            val strip = LinearLayout(this)
            if (index % 2 == 0) strip.setBackgroundColor(surface)
            cols.forEachIndexed { i, col ->
                val key = col.strReport("fieldname")
                val title = col.strReport("label").ifBlank { key }
                val raw = data?.strReport(key) ?: title
                val type = col.strReport("fieldtype")
                val number = type in listOf("Int", "Long Int", "Float", "Currency", "Percent", "Duration")
                val value = raw.reportPlain()
                val target = when (type) {
                    "Dynamic Link" -> data?.strReport(col.strReport("options"))
                    "Link" -> col.strReport("options")
                    else -> null
                }
                val link = data != null && !total && !target.isNullOrBlank() && value.isNotBlank()
                strip.addView(TextView(this).apply {
                    text = value
                    textSize = 14f
                    setTextColor(if (link) accent else ink)
                    if (data == null || total || data.reportFlag("bold")) setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.CENTER_VERTICAL or (if (number) Gravity.END else Gravity.START)
                    val indent = if (i == 0) data?.optInt("indent", 0)?.coerceIn(0, 6) ?: 0 else 0
                    setPadding(dp(8 + indent * 10), dp(6), dp(8), dp(6))
                    minHeight = dp(48)
                    maxLines = 3
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    if (link) setOnClickListener { openDoc(target.orEmpty(), value) }
                    if (value.isNotBlank()) setOnLongClickListener {
                        AlertDialog.Builder(this@reportTable).setTitle(title).setMessage(value)
                            .setPositiveButton("Close", null).show()
                        true
                    }
                }, dp(if (number) 126 else 170), -2)
            }
            grid.addView(strip)
        }
        line(null, false, 0)
        for (index in start until end) line(rows.optJSONObject(index), index == rows.length() - 1 && table.reportFlag("has_total_row"), index + 1)
    }
    showPage(0)
}
