package `in`.lumevo.erp

import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneOffset

private const val DASH = "/api/method/frappe.desk.doctype.dashboard.dashboard"
private const val CHART = "/api/method/frappe.desk.doctype.dashboard_chart.dashboard_chart.get"
private const val CARD = "/api/method/frappe.desk.doctype.number_card.number_card.get_result"

fun MainActivity.dashboard(name: String) {
    screen(name) {
        fun section(kind: String, title: String, dt: String, render: (LinearLayout, JSONObject) -> Unit) {
            val heading = label(title, 18, true)
            val group = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            body.addView(group)
            api("$DASH.get_permitted_${kind}s", obj("dashboard_name" to name), fail = { heading.text = it }) { raw ->
                val items = raw.reportList("message")
                if (items.isEmpty()) heading.text = "No available ${kind}s"
                for (item in items) {
                    val id = item.strReport(kind)
                    val box = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setBackgroundColor(surface)
                        setPadding(dp(14), dp(10), dp(14), dp(10))
                    }
                    group.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
                    val caption = metricText(box, id, 16)
                    api("/api/resource/${enc(dt)}/${enc(id)}", fail = { metricText(box, it) }) loadWidget@{ result ->
                        val doc = result.optJSONObject("data") ?: return@loadWidget
                        caption.text = doc.strReport("label").ifBlank { doc.strReport("chart_name") }.ifBlank { id }
                        render(box, doc)
                    }
                }
            }
        }
        section("card", "Number cards", "Number Card") { box, doc -> dashboardMetric(box, doc, false) }
        section("chart", "Charts", "Dashboard Chart") { box, doc -> dashboardMetric(box, doc, true) }
    }
}

private fun MainActivity.metricText(box: LinearLayout, caption: String, size: Int = 14): TextView =
    TextView(this).apply {
        text = caption
        textSize = size.toFloat()
        setTextColor(if (size >= 16) ink else muted)
        setPadding(0, dp(4), 0, dp(4))
        box.addView(this)
    }

// Resolve only literal defaults understood by the same Rust parser as query reports.
private fun MainActivity.dashboardFilters(doc: JSONObject, asObject: Boolean): Any {
    fun resolve(expression: String): String {
        if (expression == "frappe.session.user") return boot.strReport("user")
        return reportFilters("{fieldname:'value',fieldtype:'Data',default:$expression}")
            .firstOrNull()?.strReport("default").orEmpty()
    }
    val saved = doc.strReport("filters_json")
    val dynamic = doc.strReport("dynamic_filters_json")
    if (asObject) {
        val result = runCatching { JSONObject(saved) }.getOrNull() ?: JSONObject()
        val expressions = runCatching { JSONObject(dynamic) }.getOrNull() ?: JSONObject()
        expressions.keys().forEach { key ->
            resolve(expressions.strReport(key)).takeIf(String::isNotBlank)?.let { result.put(key, it) }
        }
        return result
    }
    val result = runCatching { JSONArray(saved) }.getOrNull() ?: JSONArray()
    val expressions = runCatching { JSONArray(dynamic) }.getOrNull() ?: JSONArray()
    for (i in 0 until expressions.length()) {
        val condition = expressions.optJSONArray(i) ?: continue
        val value = resolve(condition.optString(3))
        if (value.isNotBlank()) result.put(condition.put(3, value))
    }
    return result
}

internal fun MainActivity.dashboardMetric(box: LinearLayout, doc: JSONObject, chart: Boolean) {
    val kind = doc.strReport(if (chart) "chart_type" else "type")
    val filters = dashboardFilters(doc, kind == "Report" || kind == "Custom")
    val fail: (String) -> Unit = { metricText(box, it) }
    fun value(raw: Any?) {
        val formatted = (raw as? Number)?.let { NumberFormat.getNumberInstance().format(it) } ?: raw?.toString().orEmpty()
        metricText(box, (doc.strReport("currency") + " " + formatted).trim(), 26).setTextColor(accent)
    }
    if (kind == "Report") {
        val name = doc.strReport("report_name")
        box.addView(Button(this).apply {
            text = "Open $name"
            isAllCaps = false
            setOnClickListener { report(name, filters as JSONObject) }
        })
        api("$QUERY.run", obj("report_name" to name, "filters" to filters.toString(), "are_default_filters" to 0), fail = fail) { raw ->
            val result = raw.optJSONObject("message") ?: return@api fail("Report unavailable")
            val table = local("report", obj("response" to result))
            val rows = table.reportList("rows").dropLast(if (table.reportFlag("has_total_row")) 1 else 0)
            if (chart) {
                val x = doc.strReport("x_field")
                val ys = doc.reportList("y_axis").map { it.strReport("y_field") }
                val config = if (doc.reportFlag("use_report_chart") || x.isBlank() || ys.isEmpty()) table.optJSONObject("chart")
                else obj("labels" to JSONArray(rows.map { it.strReport(x) }),
                    "datasets" to JSONArray(ys.map { y ->
                        obj("name" to y.replace('_', ' '), "values" to JSONArray(rows.map { it.opt(y) ?: JSONObject.NULL }))
                    }))
                reportChart(box, config ?: JSONObject())
            } else {
                val numbers = rows.mapNotNull { it.strReport(doc.strReport("report_field")).toDoubleOrNull() }
                val aggregate = doc.strReport("report_function").ifBlank { doc.strReport("function") }
                if (numbers.isEmpty()) fail("No values") else value(when (aggregate) {
                    "Count" -> numbers.size
                    "Maximum" -> numbers.maxOrNull()
                    "Minimum" -> numbers.minOrNull()
                    "Average" -> numbers.average()
                    else -> numbers.sum()
                })
            }
        }
    } else if (chart) {
        val endpoint = if (kind != "Custom") CHART else when (doc.strReport("source")) {
            "Account Balance Timeline" -> "/api/method/erpnext.accounts.dashboard_chart_source.account_balance_timeline.account_balance_timeline.get"
            "Stock Value by Item Group" -> "/api/method/erpnext.stock.dashboard_chart_source.stock_value_by_item_group.stock_value_by_item_group.get"
            "Warehouse wise Stock Value" -> "/api/method/erpnext.stock.dashboard_chart_source.warehouse_wise_stock_value.warehouse_wise_stock_value.get"
            else -> return fail("This custom chart source is unavailable on mobile.")
        }
        api(endpoint, obj("chart_name" to doc.strReport("name"), "filters" to filters.toString()), fail = fail) {
            reportChart(box, it.optJSONObject("message") ?: JSONObject())
        }
    } else if (kind == "Custom") {
        fail("This card uses a custom server method.")
    } else {
        val dt = doc.strReport("document_type")
        api(CARD, obj("doc" to obj("function" to doc.strReport("function"), "document_type" to dt,
            "aggregate_function_based_on" to doc.strReport("aggregate_function_based_on"),
            "parent_document_type" to doc.strReport("parent_document_type")).toString(),
            "filters" to filters.toString()), fail = fail) {
            if (it.isNull("message")) fail("No value returned") else value(it.opt("message"))
        }
        if (dt.isNotBlank() && doc.strReport("parent_document_type").isBlank()) {
            box.addView(Button(this).apply {
                text = "View $dt"
                isAllCaps = false
                setOnClickListener { listDocs(dt, filters as JSONArray) }
            })
        }
    }
}

// A common zero axis preserves the sign and relative size across series, including on small screens.
internal fun MainActivity.reportChart(parent: LinearLayout, chart: JSONObject) {
    val data = chart.optJSONObject("data") ?: chart
    val points = data.optJSONObject("dataPoints")
    val series = data.reportList("datasets").toMutableList()
    val labels = data.optJSONArray("labels") ?: JSONArray()
    if (points != null && labels.length() == 0) {
        val values = JSONArray()
        points.keys().asSequence().sorted().forEach { key ->
            labels.put(runCatching { Instant.ofEpochSecond(key.toLong()).atZone(ZoneOffset.UTC).toLocalDate().toString() }.getOrDefault(key))
            values.put(points.opt(key))
        }
        series.add(obj("values" to values))
    }
    if (labels.length() == 0 || series.isEmpty()) {
        metricText(parent, "No chart data")
        return
    }
    var low = 0.0
    var high = 0.0
    val sets = series.map { it.optJSONArray("values") ?: JSONArray() }
    for (values in sets) for (i in 0 until values.length()) {
        val n = values.optDouble(i)
        if (n.isFinite()) {
            low = minOf(low, n)
            high = maxOf(high, n)
        }
    }
    val span = (high - low).takeIf { it > 0.0 } ?: 1.0
    val colors = intArrayOf(accent, 0xffbd7226.toInt(), 0xff408976.toInt(), 0xff9860b0.toInt())
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    parent.addView(box)
    val format = NumberFormat.getNumberInstance()
    fun drawPage(start: Int) {
        box.removeAllViews()
        val end = minOf(labels.length(), start + maxOf(1, 12 / sets.size))
        for (i in start until end) {
            metricText(box, labels.optString(i).reportPlain(), 16)
            sets.forEachIndexed { index, values ->
                val n = values.optDouble(i)
                if (!n.isFinite()) return@forEachIndexed
                val title = series[index].strReport("name").reportPlain()
                metricText(box, listOf(title, format.format(n)).filter(String::isNotBlank).joinToString("  ·  "))
                val paint = Paint().apply { color = colors[index % colors.size] }
                box.addView(object : View(this@reportChart) {
                    override fun onDraw(canvas: Canvas) {
                        val zero = (-low / span * width).toFloat()
                        val x = ((n - low) / span * width).toFloat()
                        canvas.drawRect(minOf(x, zero), 0f, maxOf(x, zero), height.toFloat(), paint)
                    }
                }, -1, dp(8))
            }
        }
        if (start > 0 || end < labels.length()) box.addView(Button(this).apply {
            text = if (end == labels.length()) "Back to first values" else "More values · $end of ${labels.length()}"
            isAllCaps = false
            setOnClickListener { drawPage(if (end == labels.length()) 0 else end) }
        })
    }
    drawPage(0)
}
