package `in`.lumevo.erp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * A made-up workshop that lives in memory, so people can try the app without a server. It answers
 * the same calls the app makes to a site, including changes, and forgets everything on exit.
 */
object Sample {
    private const val COMPANY = "Example Motor Works"
    private const val ME = "sam@example.com"
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val metas = LinkedHashMap<String, JSONObject>()
    private val docs = LinkedHashMap<String, LinkedHashMap<String, JSONObject>>()
    private val comments = HashMap<String, MutableList<JSONObject>>()
    private var serial = 100

    private fun ago(minutes: Long) = LocalDateTime.now().minusMinutes(minutes).format(stamp)
    private fun day(offset: Long) = LocalDate.now().plusDays(offset).toString()

    /** One field per line: name | label | type | options | flags (l list, f filter, r required, o locked, s after submit). */
    private fun meta(dt: String, fields: String, title: String = "", submit: Boolean = false, table: Boolean = false, links: Pair<String, String> = "" to "") {
        val list = JSONArray()
        fields.trim().lines().map { line -> line.split('|').map { it.trim() } }.forEach { p ->
            val flags = p.getOrElse(4) { "" }
            list.put(obj("fieldname" to p[0], "label" to p[1], "fieldtype" to p[2], "options" to p.getOrElse(3) { "" }.replace(';', '\n'),
                "in_list_view" to ('l' in flags), "in_standard_filter" to ('f' in flags), "reqd" to ('r' in flags), "read_only" to ('o' in flags), "allow_on_submit" to ('s' in flags), "default" to if (p[0] in listOf("transaction_date", "posting_date")) "Today" else ""))
        }
        val groups = JSONArray()
        links.second.split(';').filter { it.isNotBlank() }.forEach { g -> groups.put(obj("label" to g.substringBefore(':'), "items" to JSONArray(g.substringAfter(':').split(',')))) }
        metas[dt] = obj("name" to dt, "doctype" to "DocType", "fields" to list, "title_field" to title, "is_submittable" to submit, "istable" to table, "sort_field" to "modified", "sort_order" to "DESC",
            "search_fields" to title, "__dashboard" to obj("fieldname" to links.first, "transactions" to groups), "__print_formats" to JSONArray().put(obj("name" to "Workshop copy")))
    }

    private fun add(dt: String, name: String, age: Long, vararg values: Pair<String, Any?>) {
        val doc = obj("doctype" to dt, "name" to name, "owner" to ME, "creation" to ago(age + 900), "modified" to ago(age), "modified_by" to ME, "docstatus" to 0, *values)
        metas[dt]?.rows("fields")?.filter { it.str("fieldtype") == "Table" }?.forEach { t ->
            doc.rows(t.str("fieldname")).forEachIndexed { i, r -> r.put("doctype", t.str("options")).put("name", "$name-${t.str("fieldname")}-$i").put("idx", i + 1).put("parent", name).put("parenttype", dt).put("parentfield", t.str("fieldname")) }
        }
        docs.getOrPut(dt) { LinkedHashMap() }[name] = doc
    }

    private fun lines(vararg rows: JSONObject) = JSONArray(rows.toList())
    private fun sold(code: String, name: String, qty: Int, rate: Int) = obj("item_code" to code, "item_name" to name, "qty" to qty, "uom" to "Nos", "rate" to rate, "amount" to qty * rate)

    fun reset() {
        metas.clear(); docs.clear(); comments.clear(); serial = 100
        define()
        fill()
    }

    private fun define() {
        val stages = "Draft;To Deliver and Bill;To Bill;To Deliver;Completed;Cancelled"
        meta("Item", """
            item_code|Item Code|Data||r
            item_name|Item Name|Data||r
            item_group|Item Group|Link|Item Group|lfr
            stock_uom|Unit|Link|UOM|lr
            standard_rate|Selling Rate|Currency|currency|l
            image|Image|Attach Image
            s1|Stock|Section Break
            is_stock_item|Keep Stock|Check
            has_batch_no|Has Batch Number|Check
            safety_stock|Safety Stock|Float
            lead_time_days|Lead Time in Days|Int
            s2|Description|Section Break
            description|Description|Text Editor
            t1|Purchasing|Tab Break
            default_supplier|Default Supplier|Link|Supplier
            last_purchase_rate|Last Purchase Rate|Currency|currency|o""", "item_name", links = "item_code" to "Production:BOM,Work Order;Stock:Stock Entry")
        meta("Sales Order Item", "item_code|Item Code|Link|Item|lr\nitem_name|Item Name|Data\nqty|Quantity|Float||lr\nuom|Unit|Link|UOM\nrate|Rate|Currency|currency|l\namount|Amount|Currency|currency|lo\ndelivery_date|Delivery Date|Date\nwarehouse|Warehouse|Link|Warehouse", table = true)
        val order = """
            customer|Customer|Link|Customer|fr
            customer_name|Customer Name|Data||o
            transaction_date|Date|Date||lfr
            delivery_date|Delivery Date|Date||lr
            po_no|Customer's Purchase Order|Data||s
            company|Company|Link|Company|r
            s1|Items|Section Break
            items|Items|Table|Sales Order Item|r
            s2|Totals|Section Break
            total_qty|Total Quantity|Float||o
            grand_total|Grand Total|Currency|currency|lo
            t1|Address & Contact|Tab Break
            contact_person|Contact|Data
            contact_mobile|Mobile|Data|Phone
            contact_email|Email|Data|Email
            shipping_address|Shipping Address|Small Text
            t2|More Info|Tab Break
            sales_partner|Sales Partner|Data
            remarks|Remarks|Small Text||s"""
        meta("Sales Order", "$order\nstatus|Status|Select|$stages|fo", "customer_name", true, links = "sales_order" to "Fulfilment:Delivery Note,Sales Invoice;Manufacturing:Work Order")
        meta("Sales Invoice", "$order\nsales_order|Sales Order|Link|Sales Order\noutstanding_amount|Outstanding|Currency|currency|lo\nstatus|Status|Select|Draft;Unpaid;Paid;Overdue;Cancelled|fo", "customer_name", true)
        meta("Delivery Note", "$order\nsales_order|Sales Order|Link|Sales Order\nstatus|Status|Select|Draft;To Bill;Completed;Cancelled|fo", "customer_name", true)
        meta("Purchase Order", "supplier|Supplier|Link|Supplier|fr\nsupplier_name|Supplier Name|Data||o\ntransaction_date|Date|Date||lfr\nschedule_date|Required By|Date||lr\ncompany|Company|Link|Company|r\nitems|Items|Table|Sales Order Item|r\ngrand_total|Grand Total|Currency|currency|lo\nstatus|Status|Select|Draft;To Receive and Bill;To Bill;Completed|fo", "supplier_name", true)
        meta("Customer", "customer_name|Customer Name|Data||r\ncustomer_group|Customer Group|Link|Customer Group|lf\nterritory|Territory|Link|Territory|lf\nmobile_no|Mobile|Data|Phone\nemail_id|Email|Data|Email\ncredit_limit|Credit Limit|Currency|currency", "customer_name", links = "customer" to "Selling:Sales Order,Sales Invoice")
        meta("Supplier", "supplier_name|Supplier Name|Data||r\nsupplier_group|Supplier Group|Data||l\ncountry|Country|Data||l\nmobile_no|Mobile|Data|Phone", "supplier_name", links = "supplier" to "Buying:Purchase Order")
        meta("Work Order Item", "item_code|Item Code|Link|Item|lr\nitem_name|Item Name|Data\nrequired_qty|Required|Float||l\ntransferred_qty|Moved|Float||l\nsource_warehouse|From|Link|Warehouse|l\nstock_uom|Unit|Link|UOM", table = true)
        meta("Work Order", """
            production_item|Item To Manufacture|Link|Item|lfr
            item_name|Item Name|Data||o
            bom_no|BOM|Link|BOM|r
            qty|Quantity|Float||lr
            produced_qty|Made|Float||lo
            company|Company|Link|Company|r
            sales_order|Sales Order|Link|Sales Order
            s1|Warehouses|Section Break
            wip_warehouse|Work in Progress|Link|Warehouse
            fg_warehouse|Finished Goods|Link|Warehouse|r
            s2|Time|Section Break
            planned_start_date|Planned Start|Datetime||l
            expected_delivery_date|Expected Delivery|Date
            t1|Materials|Tab Break
            required_items|Required Items|Table|Work Order Item
            stock_uom|Stock Unit|Link|UOM|o
            status|Status|Select|Draft;Not Started;In Process;Completed;Stopped|fo""", "item_name", true, links = "work_order" to "Shop floor:Job Card;Stock:Stock Entry")
        meta("Job Card Time Log", "employee|Employee|Link|Employee|l\nfrom_time|From|Datetime||l\nto_time|To|Datetime||l\ntime_in_mins|Minutes|Float||l\ncompleted_qty|Completed|Float||l", table = true)
        meta("Job Card", """
            work_order|Work Order|Link|Work Order|lfr
            operation|Operation|Link|Operation|lr
            workstation|Workstation|Link|Workstation|l
            production_item|Item|Link|Item|o
            item_name|Item Name|Data||o
            for_quantity|Quantity To Make|Float||r
            total_completed_qty|Completed|Float||lo
            total_time_in_mins|Total Minutes|Float||o
            t1|Time Logs|Tab Break
            time_logs|Time Logs|Table|Job Card Time Log
            is_paused|Paused|Check||o
            status|Status|Select|Open;Work In Progress;Material Transferred;Completed|fo""", "operation", true)
        meta("BOM Item", "item_code|Item Code|Link|Item|lr\nitem_name|Item Name|Data\nqty|Quantity|Float||l\nuom|Unit|Link|UOM\nrate|Rate|Currency|currency|l\namount|Amount|Currency|currency|l", table = true)
        meta("BOM", "item|Item|Link|Item|lfr\nitem_name|Item Name|Data||o\nquantity|Quantity|Float||lr\nis_active|Active|Check\nis_default|Default|Check\ns1|Materials|Section Break\nitems|Items|Table|BOM Item|r\ntotal_cost|Total Cost|Currency|currency|lo", "item_name", true, links = "bom_no" to "Production:Work Order")
        meta("Stock Entry Detail", "item_code|Item Code|Link|Item|lr\nitem_name|Item Name|Data\nqty|Quantity|Float||lr\nuom|Unit|Link|UOM\ns_warehouse|From Warehouse|Link|Warehouse|l\nt_warehouse|To Warehouse|Link|Warehouse|l\nbasic_rate|Rate|Currency|currency", table = true)
        meta("Stock Entry", "stock_entry_type|Type|Select|Material Transfer;Material Receipt;Material Issue;Manufacture;Material Transfer for Manufacture|lfr\npurpose|Purpose|Data||o\nposting_date|Date|Date||lr\nwork_order|Work Order|Link|Work Order\nfrom_warehouse|Default From|Link|Warehouse\nto_warehouse|Default To|Link|Warehouse\nitems|Items|Table|Stock Entry Detail|r\nremarks|Remarks|Small Text", "stock_entry_type", true)
        meta("Quality Inspection", "item_code|Item|Link|Item|lr\ninspection_type|Type|Select|Incoming;Outgoing;In Process|lfr\nreport_date|Date|Date||lr\nsample_size|Sample Size|Float||r\ninspected_by|Inspected By|Link|User\nremarks|Remarks|Small Text\nstatus|Status|Select|Accepted;Rejected|lfr", "", true)
        meta("ToDo", "description|Description|Text Editor||lr\npriority|Priority|Select|High;Medium;Low|lf\ndate|Due Date|Date||l\nallocated_to|Assigned To|Link|User\nreference_type|Reference Type|Link|DocType\nreference_name|Reference Name|Dynamic Link|reference_type\nstatus|Status|Select|Open;Closed;Cancelled|f")
        meta("Employee", "employee_name|Name|Data||r\ndesignation|Designation|Data||l\ndepartment|Department|Data||lf\nuser_id|User|Link|User", "employee_name")
        meta("Employee Checkin", "employee|Employee|Link|Employee|lr\ntime|Time|Datetime||lr\nlog_type|Type|Select|IN;OUT|lf\nlatitude|Latitude|Float\nlongitude|Longitude|Float")
        meta("Leave Application", "employee|Employee|Link|Employee|lr\nleave_type|Leave Type|Select|Casual Leave;Sick Leave;Earned Leave|lr\nfrom_date|From|Date||lr\nto_date|To|Date||lr\ndescription|Reason|Small Text\nstatus|Status|Select|Open;Approved;Rejected|f", "", true)
        meta("Lead", "lead_name|Name|Data||r\ncompany_name|Organisation|Data||l\nsource|Source|Data||lf\nmobile_no|Mobile|Data|Phone\nemail_id|Email|Data|Email\nstatus|Status|Select|Lead;Open;Replied;Quotation;Converted|f", "lead_name")
        meta("Bin", "item_code|Item|Link|Item|lf\nwarehouse|Warehouse|Link|Warehouse|lf\nactual_qty|On Hand|Float||l\nreserved_qty|Reserved|Float||l\nordered_qty|Ordered|Float\nprojected_qty|Projected|Float\nstock_uom|Unit|Link|UOM")
        for (dt in listOf("Warehouse", "UOM", "Item Group", "Customer Group", "Territory", "Company", "Operation", "Workstation", "User")) meta(dt, "title|Name|Data||r")
    }

    private fun fill() {
        val items = listOf(Triple("AUX-12", "12 W driving light", 2400), Triple("AUX-40", "40 W fog light, pair", 6800), Triple("BRKT-02", "Crash guard bracket", 320), Triple("HRN-01", "Wiring harness with relay", 950), Triple("LENS-A", "Amber lens cover", 180), Triple("PCB-12", "LED driver board", 410), Triple("SCR-M6", "M6 screw set", 24))
        items.forEachIndexed { i, (code, name, rate) ->
            add("Item", code, 60L * i * 7, "item_code" to code, "item_name" to name, "item_group" to if (i < 2) "Finished goods" else "Components", "stock_uom" to "Nos", "standard_rate" to rate, "is_stock_item" to 1, "has_batch_no" to if (i == 5) 1 else 0,
                "safety_stock" to 20, "lead_time_days" to 7, "description" to "<p>$name for motorcycles. Sealed to IP67.</p>", "default_supplier" to "Bright Components", "last_purchase_rate" to rate * 6 / 10)
            add("Bin", "BIN-$i-A", 100, "item_code" to code, "warehouse" to "Stores", "actual_qty" to 34 + i * 17, "reserved_qty" to if (i < 2) 12 else 0, "ordered_qty" to if (i > 3) 100 else 0, "projected_qty" to 22 + i * 17, "stock_uom" to "Nos")
            if (i > 1) add("Bin", "BIN-$i-B", 100, "item_code" to code, "warehouse" to "Assembly", "actual_qty" to 8 + i * 5, "projected_qty" to 8 + i * 5, "stock_uom" to "Nos")
        }
        val customers = listOf("Ridgeline Motorcycles", "Coastal Riders Club", "Northway Auto Spares", "Peak Touring Gear", "Harbour Bikes", "Twin Valley Motors")
        customers.forEachIndexed { i, c -> add("Customer", "CUST-%03d".format(i + 1), 300L * i, "customer_name" to c, "customer_group" to if (i % 2 == 0) "Dealer" else "Retail", "territory" to listOf("West", "South", "North")[i % 3], "mobile_no" to "+91 98000 0000$i", "email_id" to "orders$i@example.com", "credit_limit" to 200000) }
        listOf("Bright Components", "Sound Castings", "Orbit Fasteners").forEachIndexed { i, s -> add("Supplier", s, 500L * i, "supplier_name" to s, "supplier_group" to "Local", "country" to "India", "mobile_no" to "+91 97000 0000$i") }
        val stages = listOf("Draft", "To Deliver and Bill", "To Bill", "Completed", "To Deliver", "To Deliver and Bill", "Completed", "Draft", "To Bill", "Completed", "Completed", "To Deliver and Bill")
        stages.forEachIndexed { i, s ->
            val a = 4 + i * 3
            val b = 2 + i
            val rows = lines(sold("AUX-12", "12 W driving light", a, 2400), sold("HRN-01", "Wiring harness with relay", a, 950), sold("LENS-A", "Amber lens cover", b, 180))
            add("Sales Order", "SO-26-%04d".format(148 - i), 25L + i * i * 95, "customer" to "CUST-%03d".format(i % 6 + 1), "customer_name" to customers[i % 6], "transaction_date" to day(-i * 2L), "delivery_date" to day(6L - i), "company" to COMPANY, "po_no" to "PO/${8800 + i * 7}", "items" to rows,
                "total_qty" to a * 2 + b, "grand_total" to a * 3350 + b * 180, "currency" to "INR", "contact_person" to "Asha Nair", "contact_mobile" to "+91 98000 0000${i % 6}", "contact_email" to "orders${i % 6}@example.com", "shipping_address" to "14 Mill Road\nPune 411001", "status" to s, "docstatus" to if (s == "Draft") 0 else 1)
            if (i in 1..7) add("Sales Invoice", "INV-26-%04d".format(310 - i), 80L + i * 700, "customer" to "CUST-%03d".format(i % 6 + 1), "customer_name" to customers[i % 6], "transaction_date" to day(-i * 3L), "delivery_date" to day(10L - i), "company" to COMPANY, "sales_order" to "SO-26-%04d".format(148 - i), "items" to JSONArray(rows.toString()),
                "grand_total" to a * 3350 + b * 180, "outstanding_amount" to if (i % 3 == 0) 0 else a * 3350, "currency" to "INR", "status" to if (i % 3 == 0) "Paid" else if (i % 3 == 1) "Unpaid" else "Overdue", "docstatus" to 1)
        }
        listOf("Bright Components" to 48200, "Sound Castings" to 126500, "Orbit Fasteners" to 9400).forEachIndexed { i, (s, total) ->
            add("Purchase Order", "PO-26-%04d".format(77 - i), 140L * (i + 1), "supplier" to s, "supplier_name" to s, "transaction_date" to day(-i.toLong()), "schedule_date" to day(9), "company" to COMPANY, "items" to lines(sold("PCB-12", "LED driver board", 100, 410)), "grand_total" to total, "currency" to "INR", "status" to if (i == 2) "To Receive and Bill" else "Draft", "docstatus" to if (i == 2) 1 else 0)
        }
        fun materials(q: Int, moved: Int) = lines(*items.drop(2).map { (code, name, _) -> obj("item_code" to code, "item_name" to name, "required_qty" to q, "transferred_qty" to moved, "source_warehouse" to "Stores", "stock_uom" to "Nos") }.toTypedArray())
        listOf(listOf(40, 16, 24, "In Process"), listOf(60, 0, 60, "In Process"), listOf(25, 0, 0, "Not Started"), listOf(30, 30, 30, "Completed"), listOf(12, 0, 0, "Not Started")).forEachIndexed { i, (q, made, moved, status) ->
            val item = items[i % 2]
            add("Work Order", "WO-26-%04d".format(42 - i), 40L + i * 400, "production_item" to item.first, "item_name" to item.second, "bom_no" to "BOM-${item.first}-001", "qty" to q, "produced_qty" to made, "material_transferred_for_manufacturing" to moved, "company" to COMPANY,
                "sales_order" to "SO-26-%04d".format(147 - i), "wip_warehouse" to "Assembly", "fg_warehouse" to "Finished goods", "planned_start_date" to ago(3000), "expected_delivery_date" to day(3L + i), "required_items" to materials(q as Int, moved as Int), "stock_uom" to "Nos", "status" to status, "docstatus" to 1)
        }
        listOf(Triple("Assembly", "Bench 2", "Work In Progress"), Triple("Soldering", "Solder line", "Open"), Triple("Leak test", "Test rig", "Open"), Triple("Assembly", "Bench 1", "Work In Progress"), Triple("Packing", "Packing table", "Completed")).forEachIndexed { i, (op, place, status) ->
            val logs = if (i == 0) lines(obj("employee" to "EMP-004", "from_time" to ago(170), "to_time" to ago(95), "time_in_mins" to 75, "completed_qty" to 16), obj("employee" to "EMP-004", "from_time" to ago(47))) else if (i == 3) lines(obj("employee" to "EMP-007", "from_time" to ago(200), "to_time" to ago(130), "time_in_mins" to 70, "completed_qty" to 9)) else JSONArray()
            add("Job Card", "JC-26-%04d".format(91 - i), 12L + i * 190, "modified_by" to if (i == 0) ME else "ravi.kumar@example.com", "work_order" to "WO-26-00${42 - i % 2}", "operation" to op, "workstation" to place, "production_item" to items[i % 2].first, "item_name" to items[i % 2].second, "for_quantity" to 40, "total_completed_qty" to listOf(16, 0, 0, 9, 40)[i], "total_time_in_mins" to listOf(75, 0, 0, 70, 120)[i],
                "time_logs" to logs, "employee" to lines(obj("employee" to if (i == 3) "EMP-007" else "EMP-004")), "status" to status, "is_paused" to if (i == 3) 1 else 0, "docstatus" to if (status == "Completed") 1 else 0)
        }
        items.take(2).forEachIndexed { i, (code, name, _) -> add("BOM", "BOM-$code-001", 4000L + i, "item" to code, "item_name" to name, "quantity" to 1, "is_active" to 1, "is_default" to 1, "items" to lines(*items.drop(2).map { (c, n, r) -> obj("item_code" to c, "item_name" to n, "qty" to 1, "uom" to "Nos", "rate" to r, "amount" to r) }.toTypedArray()), "total_cost" to 1884, "currency" to "INR", "docstatus" to 1) }
        listOf("Material Transfer", "Manufacture", "Material Receipt").forEachIndexed { i, t -> add("Stock Entry", "STE-26-%04d".format(218 - i), 60L + i * 500, "stock_entry_type" to t, "purpose" to t, "posting_date" to day(-i.toLong()), "work_order" to if (i < 2) "WO-26-0042" else "", "items" to lines(obj("item_code" to "BRKT-02", "item_name" to "Crash guard bracket", "qty" to 80, "uom" to "Nos", "s_warehouse" to "Stores", "t_warehouse" to "Assembly")), "docstatus" to if (i == 0) 0 else 1) }
        add("Quality Inspection", "QI-26-0012", 800, "item_code" to "AUX-12", "inspection_type" to "In Process", "report_date" to day(-1), "sample_size" to 5, "inspected_by" to ME, "status" to "Accepted", "docstatus" to 1)
        add("ToDo", "TD-1", 90, "description" to "Confirm delivery date with Ridgeline", "priority" to "High", "date" to day(0), "allocated_to" to ME, "reference_type" to "Sales Order", "reference_name" to "SO-26-0148", "status" to "Open")
        add("ToDo", "TD-2", 300, "description" to "Check lens cover stock before the next run", "priority" to "Medium", "date" to day(2), "allocated_to" to ME, "reference_type" to "Item", "reference_name" to "LENS-A", "status" to "Open")
        listOf("Sam Patel" to "Production lead", "Asha Nair" to "Sales", "Ravi Kumar" to "Assembler", "Meera Shah" to "Assembler").forEachIndexed { i, (n, d) -> add("Employee", listOf("EMP-001", "EMP-002", "EMP-004", "EMP-007")[i], 9000L + i, "employee_name" to n, "designation" to d, "department" to if (i == 1) "Sales" else "Production", "user_id" to if (i == 0) ME else "", "status" to "Active", "company" to COMPANY) }
        add("Employee Checkin", "CHK-1", 210, "employee" to "EMP-001", "time" to ago(210), "log_type" to "IN")
        listOf("Priya Rao" to "Trailblazer Rentals", "Dev Menon" to "Highland Tours", "Kiran Shetty" to "Shetty Garage").forEachIndexed { i, (n, c) -> add("Lead", "LEAD-00${i + 1}", 200L * (i + 1), "lead_name" to n, "company_name" to c, "source" to "Website", "mobile_no" to "+91 96000 0000$i", "email_id" to "lead$i@example.com", "status" to listOf("Open", "Lead", "Replied")[i]) }
        for ((dt, names) in mapOf("Warehouse" to listOf("Stores", "Assembly", "Finished goods"), "UOM" to listOf("Nos", "Box", "Metre"), "Item Group" to listOf("Finished goods", "Components"), "Customer Group" to listOf("Dealer", "Retail"), "Territory" to listOf("North", "South", "West"), "Company" to listOf(COMPANY), "Operation" to listOf("Assembly", "Soldering", "Leak test", "Packing"), "Workstation" to listOf("Bench 1", "Bench 2", "Solder line", "Test rig"), "User" to listOf(ME, "asha@example.com")))
            names.forEach { add(dt, it, 20000, "title" to it) }
        comments["Sales Order/SO-26-0147"] = mutableListOf(obj("comment_by" to "Asha Nair", "owner" to "asha@example.com", "creation" to ago(50), "content" to "Customer asked if we can ship half this week."))
    }

    fun recents() = listOf("Sales Order" to "SO-26-0147", "Work Order" to "WO-26-0042", "Customer" to "CUST-001", "Purchase Order" to "PO-26-0077")
        .mapNotNull { (dt, name) -> docs[dt]?.get(name)?.let { obj("dt" to dt, "name" to name, "title" to it.str(metas[dt]?.str("title_field").orEmpty()).ifBlank { name }) } }

    fun boot(): JSONObject {
        if (metas.isEmpty()) reset()
        fun list(label: String, icon: String, dt: String = label) = obj("label" to label, "icon" to icon, "target" to obj("Screen" to obj("List" to obj("doctype" to dt, "filters" to JSONArray()))))
        fun head(label: String) = obj("label" to label, "target" to JSONObject.NULL)
        fun report(label: String) = obj("label" to label, "icon" to "", "target" to obj("Screen" to obj("Report" to label)))
        fun space(app: String, name: String, icon: String, vararg items: JSONObject) = obj("name" to name, "label" to name, "icon" to icon, "app" to app, "docked" to true,
            "items" to JSONArray(listOf(obj("label" to "Home", "icon" to "house", "target" to obj("Screen" to obj("Workspace" to name)))) + items))
        val orders = arrayOf(report("Sales Analytics"), report("Stock Balance"))
        val spaces = listOf(
            space("erpnext", "Accounts", "calculator-duotone", list("Sales Invoice", "receipt"), head("Reports"), *orders),
            space("erpnext", "Selling", "storefront-duotone", list("Customer", "users"), list("Sales Order", "shopping-bag"), list("Delivery Note", "truck"), list("Sales Invoice", "receipt"), list("Lead", "handshake"), head("Reports"), *orders),
            space("erpnext", "Buying", "shopping-cart-duotone", list("Supplier", "building"), list("Purchase Order", "shopping-cart"), head("Reports"), *orders),
            space("erpnext", "Stock", "shelf-rack-duotone", list("Item", "package"), list("Stock Entry", "arrow-left-right"), list("Warehouse", "warehouse"), head("Reports"), *orders, head("Setup"), list("Item Group", "folder-tree"), list("Unit", "ruler", "UOM")),
            space("erpnext", "Manufacturing", "factory-duotone", list("BOM", "list-tree"), list("Work Order", "factory"), list("Job Card", "timer"), list("Stock Entry", "arrow-left-right"), head("Reports"), *orders),
            space("erpnext", "Quality", "quality-seal-duotone", list("Quality Inspection", "badge-check")),
            space("erpnext", "CRM", "handshake", list("Lead", "handshake"), list("Customer", "users")),
            space("erpnext", "Setup", "sliders-duotone", list("Company", "building"), list("Warehouse", "warehouse")),
            space("hrms", "HR Setup", "briefcase-duotone", list("Employee", "users")),
            space("hrms", "Shift & Attendance", "time-clock-duotone", list("Employee Checkin", "clock")),
            space("hrms", "Leaves", "tree-palm-duotone", list("Leave Application", "tree-palm")))
        val types = JSONArray(metas.filter { !it.value.flag("istable") }.keys.toList())
        return obj("user" to ME, "full_name" to "Sam Patel", "roles" to JSONArray(listOf("System Manager")), "can_read" to types, "can_create" to types, "can_write" to types, "singles" to JSONArray(), "spaces" to JSONArray(spaces),
            "apps" to JSONArray(listOf(obj("name" to "erpnext", "title" to "ERPNext"), obj("name" to "hrms", "title" to "HR"))), "defaults" to obj("company" to COMPANY, "currency" to "INR", "country" to "India"), "time_zone" to java.time.ZoneId.systemDefault().id,
            "formats" to obj("number" to "#,##,###.##", "date" to "dd-mm-yyyy", "float_precision" to 3, "currency_precision" to 2, "currency" to "INR", "symbols" to obj("INR" to "₹")), "versions" to JSONObject())
    }

    // Server --------------------------------------------------------------------------------------

    fun reply(c: Context, op: String, args: JSONObject): JSONObject = synchronized(this) {
        val p = args.optJSONObject("params") ?: JSONObject()
        val path = args.str("path").removePrefix("/api/method/")
        val data = when {
            op == "queue" -> obj("items" to JSONArray())
            op == "save" -> save(args.getJSONObject("doc"), args.str("action"))
            op == "download" -> android.util.Base64.encodeToString(c.getString(R.string.sample_file).toByteArray(), android.util.Base64.DEFAULT)
            op != "request" -> null
            args.str("method") == "GET" -> read(path, p)
            else -> change(path, p)
        }
        if (data == null) obj("error" to obj("kind" to "validation", "message" to "This needs a real ERPNext site. The sample does not cover it."))
        else obj("data" to copyOf(data))
    }

    /** Answers are copies, as they would be from a server. */
    private fun copyOf(v: Any): Any = when (v) { is JSONObject -> JSONObject(v.toString()); is JSONArray -> JSONArray(v.toString()); else -> v }

    private fun message(v: Any?) = obj("message" to (v ?: JSONObject.NULL))
    private fun all(dt: String) = docs[dt]?.values.orEmpty().sortedByDescending { it.str("modified") }

    private fun matches(d: JSONObject, filters: Any?): Boolean = when (filters) {
        is JSONObject -> filters.keys().asSequence().all { d.str(it) == filters.str(it) }
        is JSONArray -> (0 until filters.length()).all { i ->
            val f = filters.optJSONArray(i) ?: return@all true
            val o = if (f.length() >= 4) 1 else 0
            val have = d.str(f.optString(o))
            val want = f.opt(o + 2)
            when (f.optString(o + 1).lowercase()) {
                "=" -> have.ifBlank { "0" } == want.toString().ifBlank { "0" }
                "!=" -> have != want.toString()
                "like" -> have.contains(want.toString().trim('%'), true)
                "in" -> have in (want as? JSONArray).strings()
                "between" -> have.take(10) >= (want as JSONArray).optString(0) && have.take(10) <= want.optString(1)
                "<" -> (have.toDoubleOrNull() ?: 0.0) < (want.toString().toDoubleOrNull() ?: 0.0)
                ">" -> (have.toDoubleOrNull() ?: 0.0) > (want.toString().toDoubleOrNull() ?: 0.0)
                else -> true
            }
        }
        else -> true
    }

    private fun parse(s: String): Any? = runCatching { if (s.trimStart().startsWith("[")) JSONArray(s) else JSONObject(s) }.getOrNull()

    private fun page(p: JSONObject): List<JSONObject> {
        val dt = p.str("doctype")
        val or = parse(p.str("or_filters")) as? JSONArray
        val rows = all(dt).filter { matches(it, parse(p.str("filters"))) && (or == null || (0 until or.length()).any { n -> matches(it, JSONArray().put(or.get(n))) }) }
        val order = Regex("`?(\\w+)`? (asc|desc)").find(p.str("order_by"))
        val key = order?.groupValues?.get(1) ?: "modified"
        val sorted = rows.sortedWith(compareBy<JSONObject> { it.str(key).toDoubleOrNull() ?: Double.MAX_VALUE }.thenBy { it.str(key) }).let { if (order?.groupValues?.get(2) == "asc") it else it.reversed() }
        val size = p.optInt("page_length", p.optInt("limit_page_length", 20))
        return sorted.drop(p.optInt("start")).take(size)
    }

    private fun read(path: String, p: JSONObject): Any? {
        val dt = p.str("doctype")
        val name = p.str("name")
        fun last(s: String) = s.trimEnd('/').split('/').takeLast(2).map { android.net.Uri.decode(it) }
        return when {
            path.endsWith("getdoctype") -> metas[dt]?.let { m -> obj("docs" to JSONArray(listOf(m) + m.rows("fields").filter { it.str("fieldtype") == "Table" }.mapNotNull { metas[it.str("options")] })) }
            path.startsWith("/api/v2/document/") || path.startsWith("/api/resource/") -> last(path).let { (type, id) -> (docs[type]?.get(id) ?: widget(type, id))?.let { obj("data" to it) } }
            path.endsWith("load.getdoc") -> docs[dt]?.get(name)?.let { obj("docs" to JSONArray().put(it)) }
            path.endsWith("reportview.get_list") || path.endsWith("client.get_list") -> message(JSONArray(page(p)))
            path.endsWith("get_count") -> message(all(dt).count { matches(it, parse(p.str("filters"))) })
            path.endsWith("client.get_value") -> message(all(dt).firstOrNull { matches(it, parse(p.str("filters"))) } ?: JSONObject())
            path.endsWith("get_item_details.get_item_details") -> JSONObject(p.str("ctx")).let { c -> docs["Item"]?.get(c.str("item_code"))?.let { i -> message(obj("item_code" to i.str("name"), "item_name" to i.str("item_name"), "uom" to "Nos", "stock_uom" to "Nos", "price_list_rate" to i.num("standard_rate"), "warehouse" to "Stores", "conversion_factor" to 1)) } }
            path.endsWith("get_party_details") || path.endsWith("work_order.get_item_details") -> message(JSONObject())
            path.endsWith("search_link") -> message(JSONArray(all(dt).filter { it.toString().contains(p.str("txt"), true) }.take(25).map { obj("value" to it.str("name"), "label" to it.str(metas[dt]?.str("title_field").orEmpty()).ifBlank { it.str("name") }) }))
            path.endsWith("global_search.search") -> message(JSONArray(listOf("Sales Order", "Customer", "Item", "Work Order", "Sales Invoice", "Purchase Order").flatMap { all(it) }.filter { it.toString().contains(p.str("text"), true) }.take(12)
                .map { obj("doctype" to it.str("doctype"), "name" to it.str("name"), "content" to "Title : " + it.str(metas[it.str("doctype")]?.str("title_field").orEmpty())) }))
            path.endsWith("get_docinfo") -> obj("docinfo" to obj("permissions" to obj("read" to 1, "write" to 1, "create" to 1, "submit" to 1, "cancel" to 1, "delete" to 1, "amend" to 1, "print" to 1), "comments" to JSONArray(comments["$dt/$name"].orEmpty()),
                "versions" to JSONArray(), "attachments" to JSONArray(), "assignments" to if (name == "SO-26-0147") JSONArray().put(obj("owner" to ME)) else JSONArray(), "user_info" to obj(ME to obj("fullname" to "Sam Patel"))))
            path.endsWith("get_open_count") -> message(obj("count" to obj("internal_links_found" to JSONArray(), "external_links_found" to JSONArray(linked(dt, name)))))
            path.endsWith("get_notification_logs") -> message(obj("notification_logs" to JSONArray(listOf(
                obj("name" to "N1", "subject" to "Asha Nair mentioned you on SO-26-0147", "from_user" to "asha.nair@example.com", "document_type" to "Sales Order", "document_name" to "SO-26-0147", "creation" to ago(50), "read" to 0),
                obj("name" to "N2", "subject" to "PO-26-0077 is waiting for approval", "from_user" to "ravi.kumar@example.com", "document_type" to "Purchase Order", "document_name" to "PO-26-0077", "creation" to ago(140), "read" to 0),
                obj("name" to "N3", "subject" to "Work order WO-26-0039 was completed", "from_user" to "meera.shah@example.com", "document_type" to "Work Order", "document_name" to "WO-26-0039", "creation" to ago(1700), "read" to 1)))))
            path.endsWith("get_desktop_page") -> {
                val space = runCatching { JSONObject(p.str("page")).str("name") }.getOrDefault("")
                val cards = when (space) { "Manufacturing" -> listOf("Open work orders", "Jobs running"); "Stock" -> listOf("Items in stock", "Draft stock entries"); "Selling", "Accounts" -> listOf("Orders to deliver", "Unpaid invoices"); "Buying" -> listOf("Orders to approve"); else -> emptyList() }
                message(obj("number_cards" to obj("items" to JSONArray(cards.map { obj("number_card_name" to it) })), "charts" to obj("items" to JSONArray(if (space in listOf("Selling", "Accounts", "Manufacturing")) listOf(obj("chart_name" to if (space == "Manufacturing") "Units made" else "Sales by month")) else emptyList<JSONObject>()))))
            }
            path.endsWith("number_card.get_result") -> message(when (JSONObject(p.str("doc")).str("document_type")) {
                "Sales Invoice" -> all("Sales Invoice").sumOf { it.num("outstanding_amount") }
                else -> all(JSONObject(p.str("doc")).str("document_type")).count { matches(it, parse(p.str("filters"))) }
            })
            path.endsWith("dashboard_chart.get") -> message(obj("labels" to JSONArray(listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")), "datasets" to JSONArray().put(obj("name" to "Total", "values" to
                JSONArray(if (p.str("chart_name") == "Units made") listOf(22, 31, 28, 40, 38, 52, 47, 55, 61, 58, 72, 66) else listOf(182000, 214000, 198000, 260000, 243000, 301000, 288000, 334000, 392000, 371000, 455000, 418000))))))
            path.endsWith("scan_barcode") -> message(JSONObject())
            path.endsWith("get_transitions") -> message(JSONArray())
            path.endsWith("get_script") -> message(obj("script" to if (p.str("report_name") == "Stock Balance") "frappe.query_reports['x']={filters:[{fieldname:'warehouse',label:'Warehouse',fieldtype:'Link',options:'Warehouse'},{fieldname:'item_code',label:'Item',fieldtype:'Link',options:'Item'}]}" else "frappe.query_reports['x']={filters:[{fieldname:'from_date',label:'From',fieldtype:'Date',default:'${day(-90)}'},{fieldname:'to_date',label:'To',fieldtype:'Date',default:'${day(0)}'}]}"))
            path.endsWith("query_report.run") -> message(report(p))
            else -> null
        }
    }

    private fun widget(type: String, id: String): JSONObject? = when {
        type == "Report" -> obj("name" to id, "report_type" to "Script Report")
        type == "Dashboard Chart" -> obj("name" to id, "chart_name" to id, "chart_type" to "Sum", "value_based_on" to if (id == "Units made") "qty" else "grand_total", "type" to if (id == "Units made") "Line" else "Bar", "filters_json" to "[]")
        type == "Number Card" -> when (id) {
            "Open work orders" -> Triple("Work Order", "Count", """[["Work Order","status","in",["Not Started","In Process"]]]""")
            "Jobs running" -> Triple("Job Card", "Count", """[["Job Card","status","=","Work In Progress"]]""")
            "Items in stock" -> Triple("Item", "Count", "[]")
            "Draft stock entries" -> Triple("Stock Entry", "Count", """[["Stock Entry","docstatus","=","0"]]""")
            "Orders to deliver" -> Triple("Sales Order", "Count", """[["Sales Order","status","in",["To Deliver","To Deliver and Bill"]]]""")
            "Orders to approve" -> Triple("Purchase Order", "Count", """[["Purchase Order","docstatus","=","0"]]""")
            else -> Triple("Sales Invoice", "Sum", """[["Sales Invoice","status","in",["Unpaid","Overdue"]]]""")
        }.let { (dt, f, filters) -> obj("name" to id, "label" to id, "type" to "Document Type", "document_type" to dt, "function" to f, "aggregate_function_based_on" to if (f == "Sum") "outstanding_amount" else "", "filters_json" to filters) }
        else -> null
    }

    private fun linked(dt: String, name: String): List<JSONObject> {
        val board = metas[dt]?.optJSONObject("__dashboard") ?: return emptyList()
        return board.rows("transactions").flatMap { it.list("items") }.map { target -> obj("doctype" to target, "count" to all(target).count { it.str(board.str("fieldname")) == name }) }
    }

    private fun report(p: JSONObject): JSONObject {
        fun col(name: String, label: String, type: String, options: String = "") = obj("fieldname" to name, "label" to label, "fieldtype" to type, "options" to options)
        if (p.str("report_name") != "Stock Balance") {
            val span = JSONObject(p.str("filters").ifBlank { "{}" })
            val rows = all("Sales Order").filter { it.optInt("docstatus") == 1 && it.str("transaction_date") >= span.str("from_date") && (span.str("to_date").isBlank() || it.str("transaction_date") <= span.str("to_date")) }.groupBy { it.str("customer_name") }.map { (c, o) -> obj("customer" to c, "orders" to o.size, "total" to o.sumOf { it.num("grand_total") }) }.sortedByDescending { it.num("total") }
            return obj("columns" to JSONArray(listOf(col("customer", "Customer", "Data"), col("orders", "Orders", "Int"), col("total", "Total", "Currency"))), "result" to JSONArray(rows + JSONArray(listOf("Total", rows.sumOf { it.optInt("orders") }, rows.sumOf { it.num("total") }))), "add_total_row" to 1,
                "chart" to obj("type" to "bar", "data" to obj("labels" to JSONArray(rows.map { it.str("customer") }), "datasets" to JSONArray().put(obj("name" to "Total", "values" to JSONArray(rows.map { it.num("total") }))))))
        }
        val filters = parse(p.str("filters"))
        val rows = all("Bin").filter { matches(it, filters) }.map { b -> val item = docs["Item"]?.get(b.str("item_code")); obj("item_code" to b.str("item_code"), "item_name" to item?.str("item_name"), "warehouse" to b.str("warehouse"), "qty" to b.num("actual_qty"), "reserved" to b.num("reserved_qty"), "value" to b.num("actual_qty") * (item?.num("last_purchase_rate") ?: 0.0)) }
        return obj("columns" to JSONArray(listOf(col("item_code", "Item", "Link", "Item"), col("item_name", "Item Name", "Data"), col("warehouse", "Warehouse", "Link", "Warehouse"), col("qty", "Balance", "Float"), col("reserved", "Reserved", "Float"), col("value", "Value", "Currency"))), "result" to JSONArray(rows),
            "report_summary" to JSONArray(listOf(obj("label" to "Stock value", "value" to rows.sumOf { it.num("value") }, "datatype" to "Currency"), obj("label" to "Lines", "value" to rows.size, "datatype" to "Int"))))
    }

    private fun save(doc: JSONObject, action: String): JSONObject {
        val dt = doc.str("doctype")
        if (doc.flag("__islocal")) { doc.remove("__islocal"); doc.put("name", doc.str("__newname").ifBlank { dt.split(' ').joinToString("") { it.take(1) } + "-NEW-" + ++serial }).put("creation", ago(0)).put("owner", ME) }
        doc.put("modified", ago(0)).put("docstatus", when (action) { "Submit", "Update" -> 1; "Cancel" -> 2; else -> 0 })
        val lines = doc.rows("items")
        if (lines.any { it.has("rate") }) { lines.forEach { it.put("amount", it.num("qty") * it.num("rate")) }; doc.put("grand_total", lines.sumOf { it.num("amount") }).put("total_qty", lines.sumOf { it.num("qty") }) }
        for ((link, title) in listOf("customer" to "customer_name", "supplier" to "supplier_name")) metas[link.replaceFirstChar { it.uppercase() }]?.let { m -> docs[m.str("name")]?.get(doc.str(link))?.let { doc.put(title, it.str(title)) } }
        val states = metas[dt]?.rows("fields")?.firstOrNull { it.str("fieldname") == "status" }?.str("options")?.lines().orEmpty()
        if (action == "Submit" && states.size > 1 && dt != "Job Card") doc.put("status", states[1])
        if (dt == "Stock Entry" && action == "Submit") docs["Work Order"]?.get(doc.str("work_order"))?.let { wo ->
            val n = doc.num("fg_completed_qty")
            if (doc.str("purpose") == "Manufacture") wo.put("produced_qty", wo.num("produced_qty") + n) else wo.put("material_transferred_for_manufacturing", wo.num("material_transferred_for_manufacturing") + n)
            wo.put("status", if (wo.num("produced_qty") >= wo.num("qty")) "Completed" else "In Process")
        }
        doc.rows("items").forEachIndexed { i, r -> r.put("name", doc.str("name") + "-items-" + i); r.remove("__islocal") }
        docs.getOrPut(dt) { LinkedHashMap() }[doc.str("name")] = doc
        return doc
    }

    private fun change(path: String, p: JSONObject): Any? {
        when {
            path.endsWith("client.delete") -> docs[p.str("doctype")]?.remove(p.str("name"))
            path.endsWith("add_comment") -> comments.getOrPut(p.str("reference_doctype") + "/" + p.str("reference_name")) { mutableListOf() }.add(obj("comment_by" to "Sam Patel", "owner" to ME, "creation" to ago(0), "content" to p.str("content")))
            path.endsWith("submit_cancel_or_update_docs") -> {
                val dt = p.str("doctype")
                val data = p.optJSONObject("data") ?: JSONObject()
                val failed = p.list("docnames").filterNot { n ->
                    val d = docs[dt]?.get(n) ?: return@filterNot false
                    val stage = d.optInt("docstatus")
                    when (p.str("action")) {
                        "submit" -> (stage == 0).also { if (it) save(d, "Submit") }
                        "cancel" -> (stage == 1).also { if (it) save(d, "Cancel").put("status", "Cancelled") }
                        else -> (stage < 2).also { ok -> if (ok) { data.keys().forEach { k -> if (k != "child_table_updates") d.put(k, data.opt(k)) }; d.put("modified", ago(0)) } }
                    }
                }
                return message(JSONArray(failed))
            }
            path.endsWith("delete_items") -> p.list("items").forEach { n -> if (docs[p.str("doctype")]?.get(n)?.optInt("docstatus") != 1) docs[p.str("doctype")]?.remove(n) }
            path.endsWith("update_child_qty_rate") -> docs[p.str("parent_doctype")]?.get(p.str("parent_doctype_name"))?.let { d ->
                val rows = (parse(p.str("trans_items")) as? JSONArray).objects()
                rows.forEach { it.put("amount", it.num("qty") * it.num("rate")) }
                d.put("items", JSONArray(rows)).put("grand_total", rows.sumOf { it.num("amount") }).put("total_qty", rows.sumOf { it.num("qty") }).put("modified", ago(0))
            }
            path.endsWith("make_time_log") -> {
                val a = JSONObject(p.str("kwargs"))
                val job = docs["Job Card"]?.get(a.str("job_card_id")) ?: return null
                val logs = job.optJSONArray("time_logs") ?: JSONArray().also { job.put("time_logs", it) }
                if (a.has("start_time")) { (a.rows("employees").ifEmpty { listOf(JSONObject()) }).forEach { logs.put(obj("employee" to it.str("employee"), "from_time" to a.str("start_time"), "idx" to logs.length() + 1)) }; job.put("status", "Work In Progress") }
                else logs.objects().filter { it.str("to_time").isBlank() }.forEach { l ->
                    l.put("to_time", a.str("complete_time")).put("time_in_mins", java.time.Duration.between(LocalDateTime.parse(l.str("from_time"), stamp), LocalDateTime.now()).toMinutes().coerceAtLeast(1)).put("completed_qty", a.num("completed_qty"))
                    job.put("total_completed_qty", job.num("total_completed_qty") + a.num("completed_qty"))
                }
                job.put("modified", ago(0))
            }
            path.endsWith("run_doc_method") -> docs["Job Card"]?.get(p.str("dn"))?.let { it.put("is_paused", 0).put("modified", ago(0)); it.getJSONArray("time_logs").put(obj("employee" to "EMP-007", "from_time" to ago(0))) }
            path.endsWith("make_stock_entry") -> {
                val wo = docs["Work Order"]?.get(p.str("work_order_id")) ?: return null
                val made = p.str("purpose") == "Manufacture"
                val rows = if (made) listOf(obj("item_code" to wo.str("production_item"), "item_name" to wo.str("item_name"), "qty" to p.num("qty"), "uom" to "Nos", "t_warehouse" to wo.str("fg_warehouse")))
                    else wo.rows("required_items").map { obj("item_code" to it.str("item_code"), "item_name" to it.str("item_name"), "qty" to p.num("qty"), "uom" to "Nos", "s_warehouse" to "Stores", "t_warehouse" to "Assembly") }
                return message(obj("doctype" to "Stock Entry", "stock_entry_type" to p.str("purpose"), "purpose" to p.str("purpose"), "work_order" to wo.str("name"), "fg_completed_qty" to p.num("qty"), "posting_date" to day(0), "items" to JSONArray(rows)))
            }
            path.endsWith("make_mapped_doc") -> {
                val target = p.str("method").substringAfterLast("make_").split('_').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
                val source = docs.values.firstNotNullOfOrNull { it[p.str("source_name")] } ?: return null
                if (target !in metas) return null
                return message(source.copy().apply { remove("name"); remove("status"); put("doctype", target); put("docstatus", 0); put("sales_order", source.str("name")); put("transaction_date", day(0)) })
            }
        }
        return JSONObject()
    }
}
