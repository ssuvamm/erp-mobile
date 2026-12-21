package `in`.lumevo.erp

import org.json.JSONArray
import org.json.JSONObject

private const val STOCK = "/api/method/erpnext.stock."
private val transactions = listOf("Stock Entry", "Material Request", "Purchase Receipt", "Delivery Note")

internal fun MainActivity.stockFlows() = screen("Scan & stock") {
    scanInput { hit -> itemResult(hit) }
    row("Warehouse balance", "Check an item or a specific batch") { stockBalance() }
    flowList("Batch", "Expiry dates and batch details")
    flowList("Serial No", "Location and serial history")
    gap()
    label("Add to a draft", 18, true)
    for (dt in transactions) flowList(dt, "Choose an existing draft", flowFilters("docstatus" to 0))
}

internal fun MainActivity.stockItemFlows(item: JSONObject) {
    val code = item.flowText("item_code").ifBlank { item.flowText("name") }
    row("Warehouse balance", code) { stockBalance(code) }
    if (item.optInt("has_batch_no") == 1) flowList("Batch", code, flowFilters("item" to code))
    if (item.optInt("has_serial_no") == 1) flowList("Serial No", code, flowFilters("item_code" to code))
}

internal fun MainActivity.stockBalance(code: String = "", location: String = "", batch: String = "") {
    screen("Warehouse balance") {
        val product = field("Item code", code)
        val warehouse = field("Warehouse", location.ifBlank { boot.optJSONObject("defaults")?.flowText("warehouse").orEmpty() })
        val lot = field("Batch number (optional)", batch)
        button("Scan item or warehouse") {
            scan { raw ->
                resolveBarcode(raw) { hit ->
                    if (hit.flowText("warehouse").isNotEmpty()) warehouse.setText(hit.flowText("warehouse"))
                    else {
                        product.setText(hit.flowText("item_code"))
                        lot.setText(hit.flowText("batch_no"))
                    }
                }
            }
        }
        button("Check balance") {
            val item = product.text.toString().trim()
            val store = warehouse.text.toString().trim()
            val batchNo = lot.text.toString().trim()
            if (item.isBlank() || store.isBlank()) return@button toast("Enter both item and warehouse.")
            screen(item) {
                label(store, 18, true)
                val amount = label("Checking stock…")
                val params = obj("item_code" to item, "warehouse" to store)
                api(STOCK + "utils.get_stock_balance", params, fail = { amount.text = it }) { result ->
                    val qty = result.flowText("message")
                    amount.text = if (qty.isEmpty()) "Stock balance unavailable" else "On hand · $qty stock units"
                }
                if (batchNo.isNotEmpty()) {
                    val available = label("Checking $batchNo…")
                    val args = obj("batch_no" to batchNo, "warehouse" to store, "item_code" to item)
                    api(STOCK + "doctype.batch.batch.get_batch_qty", args, fail = { available.text = it }) { result ->
                        available.text = "Available in $batchNo · " + result.flowText("message").ifBlank { "Unknown" }
                    }
                    row(batchNo, "Batch details") { openDoc("Batch", batchNo) }
                } else {
                    row("Available batches", store) {
                        screen("Batches · $item") {
                            val status = label(store, 16, true)
                            api(STOCK + "doctype.batch.batch.get_batch_qty", params, fail = { status.text = it }) { response ->
                                val lots = response.flowRows("message")
                                if (lots.isEmpty()) label("No available batches in $store.")
                                for (entry in lots) {
                                    val id = entry.flowText("batch_no")
                                    row(id, "${entry.flowText("qty")} available") { openDoc("Batch", id) }
                                }
                            }
                        }
                    }
                }
                val filters = flowFilters("item_code" to item, "warehouse" to store)
                if (batchNo.isNotBlank()) filters.put(JSONArray().put("batch_no").put("=").put(batchNo))
                flowList("Serial No", "Serial numbers in $store", filters)
                row(item, "Item details and stock unit") { openDoc("Item", item) }
            }
        }
    }
}

private fun MainActivity.scanInput(done: (JSONObject) -> Unit) {
    val input = field("Barcode, batch, serial number or item code")
    button("Scan barcode") {
        scan { raw ->
            input.setText(raw)
            resolveBarcode(raw, done)
        }
    }
    button("Look up code") { resolveBarcode(input.text.toString(), done) }
}

private fun MainActivity.resolveBarcode(raw: String, done: (JSONObject) -> Unit) {
    val code = raw.trim()
    if (code.isEmpty()) return toast("Scan or enter a code.")
    api(STOCK + "utils.scan_barcode", obj("search_value" to code)) { result ->
        val hit = result.optJSONObject("message") ?: obj()
        when {
            hit.flowText("warehouse").isNotEmpty() -> done(hit)
            hit.flowText("item_code").isNotEmpty() -> done(hit)
            else -> {
                // The v16 scanner resolves labels, serials, batches and warehouses, not bare item codes.
                api("/api/method/frappe.client.get_value", obj("doctype" to "Item", "fieldname" to "item_code",
                    "filters" to obj("item_code" to code).toString())) { response ->
                    val item = response.optJSONObject("message")
                    if (item == null || item.flowText("item_code").isBlank()) toast("No item found for $code.")
                    else done(item)
                }
            }
        }
    }
}

private fun MainActivity.itemResult(hit: JSONObject) {
    val warehouse = hit.flowText("warehouse")
    if (warehouse.isNotEmpty()) return stockBalance(location = warehouse)
    val code = hit.flowText("item_code")
    val batch = hit.flowText("batch_no")
    val serial = hit.flowText("serial_no")
    screen(code) {
        row(code, "Item details") { openDoc("Item", code) }
        if (batch.isNotBlank()) row(batch, "Batch") { openDoc("Batch", batch) }
        if (serial.isNotBlank()) row(serial, "Serial number") { openDoc("Serial No", serial) }
        row("Warehouse balance", "Stock, available batches and serial numbers") { stockBalance(code, batch = batch) }
        for (dt in transactions) {
            if (flowCreate(dt)) row("New $dt", "Start with $code") { prepareLine(dt, null, hit) }
        }
    }
}

internal fun MainActivity.scanForDraft(dt: String, name: String) = screen("Add to $name") {
    // Back from a successful append must use the latest rows and modified timestamp.
    val status = label("Checking the draft…", 14)
    api("/api/method/frappe.desk.form.load.getdoc", obj("doctype" to dt, "name" to name),
        fail = { status.text = it }) { raw ->
        val draft = raw.flowRows("docs").firstOrNull { it.flowText("doctype") == dt && it.flowText("name") == name }
        val rights = raw.optJSONObject("docinfo")?.optJSONObject("permissions")
        if (!writable || draft == null || draft.optInt("docstatus", -1) != 0 ||
            !(rights?.optBoolean("write") == true || rights?.optInt("write") == 1)) {
            status.text = "This document is no longer an editable draft."
            return@api
        }
        status.text = "${draft.optJSONArray("items")?.length() ?: 0} lines · Scan an item and review the quantity before saving."
        scanInput { hit ->
            if (hit.flowText("item_code").isBlank()) toast("Scan an item instead of a warehouse.")
            else prepareLine(dt, draft, hit)
        }
    }
}

private fun MainActivity.prepareLine(dt: String, draft: JSONObject?, hit: JSONObject) {
    val code = hit.flowText("item_code")
    api("/api/resource/Item/${enc(code)}") { response ->
        val item = response.optJSONObject("data") ?: return@api toast("Cannot read item $code.")
        if (item.optInt("disabled") == 1 || item.optInt("has_variants") == 1) {
            return@api toast("Select an active item or a specific variant.")
        }
        val unit = item.flowText("stock_uom")
        if (unit.isEmpty()) return@api toast("This item has no stock unit.")
        val uom = hit.flowText("uom").ifBlank { unit }
        if (uom == unit) lineEditor(dt, draft, item, hit, uom, 1.0)
        else {
            val args = obj("item_code" to code, "uom" to uom, "throw_if_missing" to 1)
            api(STOCK + "get_item_details.get_conversion_factor", args) { raw ->
                val factor = raw.optJSONObject("message")?.optDouble("conversion_factor", 0.0) ?: 0.0
                if (!factor.isFinite() || factor <= 0) toast("Missing conversion from $uom to $unit.")
                else lineEditor(dt, draft, item, hit, uom, factor)
            }
        }
    }
}

private fun MainActivity.lineEditor(
    dt: String, draft: JSONObject?, item: JSONObject, hit: JSONObject, uom: String, factor: Double
) {
    val doc = draft ?: obj()
    val code = hit.flowText("item_code")
    val isEntry = dt == "Stock Entry"
    val isRequest = dt == "Material Request"
    val isReceipt = dt == "Purchase Receipt"
    val serial = hit.flowText("serial_no")
    val batch = hit.flowText("batch_no")
    val stockUnit = item.flowText("stock_uom")
    val company = doc.flowText("company").ifEmpty { boot.optJSONObject("defaults")?.flowText("company").orEmpty() }
    val itemDefault = item.flowRows("item_defaults").firstOrNull { it.flowText("company") == company }
    val defaultWarehouse = doc.flowText("set_warehouse").ifEmpty { itemDefault?.flowText("default_warehouse").orEmpty() }
    val existing = doc.flowRows("items")
    if (serial.isNotBlank() && !isRequest && existing.any { row ->
            row.flowText("serial_no").split('\n', ',').any { it.trim() == serial }
        }) return toast("Serial number $serial is already on this draft.")
    screen("Add item · $dt") {
        label(code, 18, true)
        label(item.flowText("item_name"))
        if (factor != 1.0) label("1 $uom = $factor $stockUnit", 14)
        if (serial.isNotBlank()) label("Serial · $serial", 14)
        if (batch.isNotBlank()) label("Batch · $batch", 14)
        if (isRequest && (batch.isNotBlank() || serial.isNotBlank())) {
            label("Material requests use the item only. Batch and serial numbers stay off the request.", 14)
        }
        label("Quantity · $uom", 14)
        val qty = flowNumber("Quantity", "1")
        if (serial.isNotBlank() && !isRequest) qty.isEnabled = false
        val source = if (isEntry || isRequest && doc.flowText("material_request_type") == "Material Transfer") {
            label("Source warehouse", 14)
            field("Source warehouse", doc.flowText(if (isEntry) "from_warehouse" else "set_from_warehouse"))
        } else null
        label(if (isEntry) "Target warehouse" else "Warehouse", 14)
        val target = field("Warehouse", if (isEntry) doc.flowText("to_warehouse") else defaultWarehouse)
        val rate = if (isReceipt || dt == "Delivery Note") {
            label("Unit rate · ${doc.flowText("currency").ifEmpty { "document currency" }}", 14)
            flowNumber("Unit rate")
        } else null
        val schedule = if (isRequest) field("Required by · YYYY-MM-DD",
            doc.flowText("schedule_date").ifEmpty { flowTime().take(10) }) else null
        val title = if (draft == null) "Review new $dt" else "Add line and save draft"
        var saving = false
        button(title) {
            if (saving || !writable) return@button
            val amount = qty.flowAmount() ?: return@button toast("Enter a positive quantity.")
            val stockQty = amount * factor
            if (!stockQty.isFinite()) return@button toast("Quantity is too large.")
            val from = source?.text?.toString()?.trim().orEmpty()
            val to = target.text.toString().trim()
            if (isEntry && from.isEmpty() && to.isEmpty()) return@button toast("Enter a source or target warehouse.")
            if (from.isNotEmpty() && from == to) return@button toast("Choose different warehouses.")
            val line = obj("doctype" to if (isEntry) "Stock Entry Detail" else "$dt Item",
                "parenttype" to dt, "parentfield" to "items", "parent" to doc.flowText("name").ifBlank { "new-mobile" },
                "__islocal" to 1, "idx" to existing.size + 1, "docstatus" to 0,
                "item_code" to code, "item_name" to item.flowText("item_name"), "description" to item.flowText("description"),
                "item_group" to item.flowText("item_group"), "uom" to uom, "stock_uom" to stockUnit,
                "qty" to amount, "conversion_factor" to factor)
            if (isEntry) {
                line.put("transfer_qty", stockQty)
                if (from.isNotEmpty()) line.put("s_warehouse", from)
                if (to.isNotEmpty()) line.put("t_warehouse", to)
            } else {
                line.put("stock_qty", stockQty)
                if (to.isNotEmpty()) line.put("warehouse", to)
                if (from.isNotEmpty()) line.put("from_warehouse", from)
            }
            if (isReceipt) line.put("received_qty", amount).put("received_stock_qty", stockQty)
            if (rate != null) {
                val price = rate.flowAmount() ?: return@button toast("Enter a positive unit rate.")
                val base = price * doc.optDouble("conversion_rate", 1.0)
                if (!(base * amount).isFinite()) return@button toast("Rate is too large.")
                line.put("rate", price).put("base_rate", base).put("amount", amount * price).put("base_amount", amount * base)
            }
            if (schedule != null) {
                val date = schedule.text.toString().trim()
                if (runCatching { java.time.LocalDate.parse(date) }.isFailure) return@button toast("Use YYYY-MM-DD for the required date.")
                line.put("schedule_date", date)
            }
            if (!isRequest) {
                for (key in listOf("barcode", "batch_no", "serial_no")) {
                    if (hit.flowText(key).isNotBlank()) line.put(key, hit.flowText(key))
                }
                if (serial.isNotEmpty() || batch.isNotEmpty()) line.put("use_serial_batch_fields", 1)
            }
            if (draft == null) {
                val initial = obj("items" to JSONArray().put(line))
                if (isEntry) {
                    val purpose = when {
                        from.isBlank() -> "Material Receipt"
                        to.isBlank() -> "Material Issue"
                        else -> "Material Transfer"
                    }
                    initial.put("purpose", purpose).put("stock_entry_type", purpose)
                }
                editDoc(dt, initial)
            } else {
                val name = draft.flowText("name")
                val detail = "$name · $amount $uom of $code\nSave this line without submitting the document?"
                flowConfirm(title, detail) {
                    if (!saving) {
                        saving = true
                        val copy = JSONObject(draft.toString())
                        val items = copy.optJSONArray("items") ?: JSONArray().also { copy.put("items", it) }
                        line.put("name", "new-${line.flowText("doctype").lowercase().replace(' ', '-')}-${items.length() + 1}")
                        items.put(line)
                        call("save", obj("doc" to copy, "action" to "Save"), fail = { saving = false; toast(it) }) { response ->
                            val result = response as? JSONObject
                            if (result?.optBoolean("queued") == true) toast("Draft queued for sync.")
                            else if (result?.flowText("name") == name) toast("Saved $name")
                            else toast("Check the draft before retrying.")
                            back()
                        }
                    }
                }
            }
        }
    }
}
