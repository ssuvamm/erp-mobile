package `in`.lumevo.erp

import org.json.JSONArray
import org.json.JSONObject

private const val MFG = "/api/method/erpnext.manufacturing.doctype."
private const val TRANSFER = "Material Transfer for Manufacture"

internal fun MainActivity.workOrderFlows(doc: JSONObject) {
    val name = doc.flowText("name")
    val bom = doc.flowText("bom_no")
    val item = doc.flowText("production_item")
    val linked = flowFilters("work_order" to name)
    val produced = doc.optDouble("produced_qty", 0.0)
    val target = doc.optDouble("qty", 0.0)
    val transferred = doc.optDouble("material_transferred_for_manufacturing", 0.0)
    gap()
    label("Production", 18, true)
    label("$produced of $target ${doc.flowText("stock_uom")} made · $transferred transferred", 14)
    if (item.isNotBlank()) row(item, "Finished item") { openDoc("Item", item) }
    flowList("Job Card", "Operations for $name", linked)
    flowList("Stock Entry", "Transfers and output for $name", linked)
    if (bom.isNotBlank()) {
        row(bom, "Bill of materials") { openDoc("BOM", bom) }
        bomFlow(bom, doc.flowText("company"), doc.flowText("qty"))
    }
    val materials = doc.flowRows("required_items")
    if (materials.isNotEmpty()) row("Required materials", "${materials.size} lines") {
        screen("Materials · $name") {
            materials.forEach { line ->
                val code = line.flowText("item_code")
                val warehouse = line.flowText("source_warehouse")
                row(code, "${line.flowText("required_qty")} ${line.flowText("stock_uom")} · $warehouse\n" +
                    "${line.optDouble("transferred_qty", 0.0)} transferred · ${line.optDouble("consumed_qty", 0.0)} consumed") {
                    stockBalance(code, warehouse)
                }
            }
        }
    }
    if (doc.optInt("docstatus") != 1) return
    if (flowCreate("Quality Inspection")) row("Quality inspection", "Choose a job card or manufacture entry") {
        inspectionSources(name)
    }
    if (!flowCreate("Stock Entry") || doc.flowText("status") in setOf("Closed", "Stopped", "Completed")) return
    if (doc.optInt("track_semi_finished_goods") == 1) {
        label("This order tracks semi-finished goods. Record production on its job cards.", 14)
        return
    }
    val skip = doc.optInt("skip_transfer") == 1
    if (!skip && doc.flowText("transfer_material_against") != "Job Card" && target > transferred) {
        row("Transfer materials", "Prepare a stock entry for ${doc.flowText("wip_warehouse")}") {
            productionEntry(doc, TRANSFER, target - transferred)
        }
    }
    val remaining = target - produced - doc.optDouble("process_loss_qty", 0.0)
    if (remaining > 0) row("Finish production", "Review a manufacture entry for ${doc.flowText("fg_warehouse")}") {
        val available = if (skip || transferred == 0.0) remaining else minOf(remaining, transferred - produced)
        productionEntry(doc, "Manufacture", available)
    }
}

private fun MainActivity.productionEntry(order: JSONObject, purpose: String, suggested: Double) = screen(purpose) {
    val name = order.flowText("name")
    label(name, 18, true)
    label("${order.flowText("production_item")} · ${order.flowText("stock_uom")}")
    label("Quantity of finished goods", 14)
    val quantity = flowNumber("Quantity", if (suggested > 0) suggested.toString() else "")
    button("Prepare stock entry") {
        val qty = quantity.flowAmount() ?: return@button toast("Enter a positive quantity.")
        flowConfirm(purpose, "$name · $qty ${order.flowText("stock_uom")}\nReview the generated rows before saving.") {
            api(MFG + "work_order.work_order.make_stock_entry",
                obj("work_order_id" to name, "purpose" to purpose, "qty" to qty), "POST") { response ->
                val draft = response.optJSONObject("message")
                if (draft == null || draft.flowText("work_order") != name || draft.flowText("purpose") != purpose) {
                    toast("No matching stock entry returned.")
                } else if (writable) {
                    draft.remove("name")
                    editDoc("Stock Entry", draft)
                }
            }
        }
    }
}

internal fun MainActivity.bomFlow(name: String, company: String, suggested: String) {
    row("Exploded materials", "Calculate components for $name") {
        screen("Exploded materials") {
            label(name, 18, true)
            val organization = field("Company", company.ifBlank { boot.optJSONObject("defaults")?.flowText("company").orEmpty() })
            label("Production quantity", 14)
            val quantity = flowNumber("Quantity", suggested.ifBlank { "1" })
            button("Calculate components") {
                val qty = quantity.flowAmount() ?: return@button toast("Enter a positive quantity.")
                val firm = organization.text.toString().trim()
                if (firm.isBlank()) return@button toast("Enter the company.")
                screen("$name · $qty") {
                    val summary = label("Loading materials…")
                    api(MFG + "bom.bom.get_bom_items",
                        obj("bom" to name, "company" to firm, "qty" to qty, "fetch_exploded" to 1),
                        fail = { summary.text = it }) { response ->
                        val items = response.flowRows("message")
                        summary.text = "${items.size} components · $firm"
                        items.forEach { line ->
                            val code = line.flowText("item_code")
                            val warehouse = line.flowText("source_warehouse").ifBlank { line.flowText("default_warehouse") }
                            row("$code · ${line.flowText("qty")} ${line.flowText("stock_uom")}",
                                listOf(line.flowText("item_name"), warehouse).filter { it.isNotBlank() }.joinToString(" · ")) {
                                openDoc("Item", code)
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun MainActivity.jobCardFlows(doc: JSONObject) {
    val order = doc.flowText("work_order")
    if (order.isNotEmpty()) row(order, "Work order") { openDoc("Work Order", order) }
    val logs = doc.flowRows("time_logs")
    val open = logs.filter { it.flowText("from_time").isNotEmpty() && it.flowText("to_time").isEmpty() }
    val operators = open.joinToString(", ") { it.flowText("employee").ifBlank { "Unassigned" } }
    if (logs.isNotEmpty()) row("Time logs · ${logs.size}", "${doc.flowText("total_time_in_mins")} min · ${open.size} running") {
        screen("Time logs") {
            logs.asReversed().forEach {
                label(it.flowText("employee").ifBlank { "Unassigned" }, 16, true)
                label("${it.flowText("from_time")} – ${it.flowText("to_time").ifBlank { "Running" }}", 14)
                label("${it.flowText("operation")}  ${it.optDouble("completed_qty", 0.0)} completed", 14)
                gap()
            }
        }
    }
    if (doc.optInt("docstatus") != 2) inspectionRows("Job Card", doc)
    if (!flowWrite("Job Card") || doc.optInt("docstatus") != 0) return
    if (doc.optInt("is_paused") == 1) {
        button("Resume time log") {
            val name = doc.flowText("name")
            flowConfirm("Resume time log", "Restart $name for its assigned operators?") {
                api("/api/method/run_doc_method", obj("dt" to "Job Card", "dn" to name,
                    "method" to "resume_job", "args" to "{}"), "POST") { refresh() }
            }
        }
        return
    }
    val assigned = doc.flowRows("employee").map { it.flowText("employee") }.filter { it.isNotBlank() }
    val operations = doc.flowRows("sub_operations")
    val target = doc.optDouble("for_quantity", 0.0)
    val next = operations.firstOrNull {
        it.optDouble("completed_qty", 0.0) + it.optDouble("process_loss_qty", 0.0) < target
    }
    val current = open.firstOrNull()?.flowText("operation").orEmpty()
    val operation = current.ifBlank { next?.flowText("sub_operation").orEmpty() }
    val completed = operations.firstOrNull { it.flowText("sub_operation") == operation }
        ?.optDouble("completed_qty", 0.0) ?: doc.optDouble("total_completed_qty", 0.0)
    val remaining = target - completed - (next ?: doc).optDouble("process_loss_qty", 0.0)
    if (open.isEmpty() && remaining <= 0 && target > 0) return
    label("Job timer", 18, true)
    if (operation.isNotBlank()) label("Sub-operation · $operation", 14)
    if (open.isEmpty()) {
        val employee = field("Employee IDs, comma separated", assigned.joinToString(", "))
        button("Start time log") {
            val ids = employee.text.toString().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val employees = JSONArray()
            ids.forEach { employees.put(obj("employee" to it)) }
            recordJobTime(doc, operation, "Start time log", ids.joinToString().ifBlank { "Unassigned" },
                obj("employees" to employees))
        }
    } else {
        label("Running since ${open.first().flowText("from_time")} · $operators", 14)
        if (open.map { it.flowText("operation") }.distinct().size > 1) {
            label("Different sub-operations are running. Close their time logs individually in the form.", 14)
            return
        }
        button("Stop time log") {
            recordJobTime(doc, operation, "Stop time log", "Close all running logs for $operators with zero output.",
                obj("completed_qty" to 0))
        }
        label("Completed quantity for this run", 14)
        val qty = flowNumber("Quantity", if (remaining > 0) remaining.toString() else "")
        button("Finish run") {
            val amount = qty.flowAmount() ?: return@button toast("Enter a positive completed quantity.")
            recordJobTime(doc, operation, "Finish run",
                "Close all running logs for $operators and record $amount ${doc.flowText("stock_uom")} in total. Submit the card separately.",
                obj("completed_qty" to amount))
        }
    }
}

private fun MainActivity.recordJobTime(doc: JSONObject, operation: String, action: String, detail: String, args: JSONObject) {
    val name = doc.flowText("name")
    flowConfirm(action, "$name\n$detail") {
        // make_time_log closes every running log. Detect other operators' changes before sending.
        api("/api/method/frappe.client.get_value", obj("doctype" to "Job Card",
            "filters" to obj("name" to name).toString(), "fieldname" to "modified")) { response ->
            val modified = response.optJSONObject("message")?.flowText("modified")
            if (modified.isNullOrEmpty() || modified != doc.flowText("modified")) {
                toast("Job card changed. Refresh it before logging time.")
                return@api
            }
            args.put("job_card_id", name)
                .put(if (args.has("employees")) "start_time" else "complete_time", flowTime())
            if (operation.isNotEmpty()) args.put("sub_operation", operation)
            if (writable) api(MFG + "job_card.job_card.make_time_log", obj("kwargs" to args.toString()), "POST") {
                toast("Time log saved")
                refresh()
            }
        }
    }
}

// Work Order is not a valid v16 Quality Inspection reference. Use its actual production documents.
private fun MainActivity.inspectionSources(order: String) = screen("Inspect · $order") {
    for (dt in listOf("Job Card", "Stock Entry")) {
        val filters = flowFilters("work_order" to order).put(JSONArray().put("docstatus").put("<").put(2))
        if (dt == "Stock Entry") filters.put(JSONArray().put("purpose").put("=").put("Manufacture"))
        flowList(dt, "Open a linked document and choose Quality inspection", filters)
    }
}

internal fun MainActivity.inspectionRows(dt: String, doc: JSONObject) {
    val name = doc.flowText("name")
    val lines = if (dt == "Job Card") listOf(doc) else doc.flowRows("items").filter {
        dt != "Stock Entry" || it.optInt("is_finished_item") == 1
    }
    if (lines.isEmpty() || (!flowCreate("Quality Inspection") && lines.none { it.flowText("quality_inspection").isNotEmpty() })) return
    row("Quality inspection", "Select an item on $name") {
        screen("Quality inspection") {
            for ((i, line) in lines.withIndex()) {
                val item = line.flowText(if (dt == "Job Card") "production_item" else "item_code")
                val existing = line.flowText("quality_inspection")
                val batch = line.flowText("batch_no")
                val title = "#${line.optInt("idx", i + 1)} · $item"
                if (existing.isNotBlank()) {
                    row(title, existing) { openDoc("Quality Inspection", existing) }
                } else if (flowCreate("Quality Inspection") && item.isNotBlank()) {
                    row(title, listOf("New inspection", batch, line.flowText("warehouse")).filter { it.isNotEmpty() }.joinToString(" · ")) {
                        val draft = obj("reference_type" to dt, "reference_name" to name, "item_code" to item,
                            "company" to doc.flowText("company"), "inspected_by" to boot.flowText("user"),
                            "report_date" to flowTime().take(10),
                            "inspection_type" to if (dt == "Purchase Receipt") "Incoming" else "In Process")
                        if (dt != "Job Card") draft.put("child_row_reference", line.flowText("name"))
                        if (batch.isNotEmpty()) draft.put("batch_no", batch)
                        for (key in listOf("item_name", "description", "quality_inspection_template", "bom_no")) {
                            if (line.flowText(key).isNotEmpty()) draft.put(key, line.flowText(key))
                        }
                        editDoc("Quality Inspection", draft)
                    }
                }
            }
        }
    }
}
