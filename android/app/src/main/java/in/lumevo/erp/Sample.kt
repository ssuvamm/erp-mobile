package `in`.lumevo.erp

import android.content.Context
import android.net.Uri
import org.json.*
import java.util.Locale

/** Debug-only fixture responses. No site, token, WorkManager job or network access. */
object Sample {
    private val records by lazy {
        listOf(
            obj("doctype" to "Item","name" to "AUX-12","item_code" to "AUX-12","item_name" to "12 W driving light","item_group" to "Lighting","stock_uom" to "Nos","is_stock_item" to 1),
            obj("doctype" to "Item","name" to "BRKT-02","item_code" to "BRKT-02","item_name" to "Mounting bracket","item_group" to "Components","stock_uom" to "Nos","is_stock_item" to 1),
            obj("doctype" to "Work Order","name" to "WO-0042","status" to "In Process","production_item" to "AUX-12","item_name" to "12 W driving light","qty" to 40,"produced_qty" to 16,"bom_no" to "BOM-AUX-12","company" to "Example Works","docstatus" to 1),
            obj("doctype" to "Job Card","name" to "JOB-0091","work_order" to "WO-0042","operation" to "Assembly","for_quantity" to 40,"status" to "Open"),
            obj("doctype" to "BOM","name" to "BOM-AUX-12","item" to "AUX-12","quantity" to 1,"items" to JSONArray().put(obj("doctype" to "BOM Item","item_code" to "BRKT-02","qty" to 2,"uom" to "Nos"))),
            obj("doctype" to "Stock Entry","name" to "STE-0018","stock_entry_type" to "Material Transfer","purpose" to "Material Transfer","items" to JSONArray().put(obj("doctype" to "Stock Entry Detail","item_code" to "BRKT-02","qty" to 80,"uom" to "Nos","s_warehouse" to "Stores","t_warehouse" to "Assembly"))),
            obj("doctype" to "Sales Invoice","name" to "INV-0108","customer" to "Example Motors","posting_date" to "2026-12-21","grand_total" to 2400,"currency" to "INR","status" to "Draft","items" to JSONArray().put(obj("doctype" to "Sales Invoice Item","item_code" to "AUX-12","qty" to 2,"rate" to 1200,"amount" to 2400)))
        )
    }
    fun boot():JSONObject{
        val types=records.map{it.getString("doctype")}.distinct()
        val spaces=JSONArray()
        for((name,group) in mapOf("Manufacturing" to listOf("Work Order","Job Card","BOM"),"Stock" to listOf("Item","Stock Entry"),"Selling" to listOf("Sales Invoice"))){
            val items=JSONArray()
            group.forEach{items.put(obj("label" to it,"target" to obj("Screen" to obj("List" to obj("doctype" to it,"filters" to JSONArray())))))}
            spaces.put(obj("name" to name,"label" to name,"items" to items))
        }
        return obj("user" to "demo","full_name" to "Sam Patel","can_read" to JSONArray(types),"spaces" to spaces,"time_zone" to "Asia/Kolkata")
    }
    fun reply(c:Context,op:String,args:JSONObject):JSONObject {
        val p=args.optJSONObject("params")?:JSONObject()
        val dt=p.optString("doctype")
        val path=args.optString("path")
        val data=when{
            op=="queue"->obj("items" to JSONArray())
            op!="request"||args.optString("method")!="GET"->null
            path.endsWith(".getdoctype")&&records.any{it.optString("doctype")==dt}->{
                val file=dt.lowercase(Locale.ROOT).replace(' ','_')+".json"
                obj("docs" to JSONArray(c.assets.open(file).bufferedReader().use{it.readText()}))
            }
            path.startsWith("/api/v2/document/")->records.find{it.optString("name")==Uri.parse(path).lastPathSegment}
                ?.let{obj("data" to it)}
            path.endsWith("get_list")||path.endsWith("get_count")->{
                val or=runCatching{JSONArray(p.optString("or_filters")).getJSONArray(0).getString(3).trim('%')}.getOrDefault("")
                val filters=runCatching{JSONArray(p.optString("filters"))}.getOrDefault(JSONArray())
                val rows=records.filter{record->
                    record.optString("doctype")==dt && record.toString().contains(or,true) && (0 until filters.length()).all{n->
                        val f=filters.getJSONArray(n)
                        val value=record.optString(f.optString(1))
                        val expected=f.optString(3)
                        when(f.optString(2)){"="->value==expected;"!="->value!=expected;"like"->value.contains(expected.trim('%'),true);else->true}
                    }
                }
                obj("message" to if(path.endsWith("get_count"))rows.size else JSONArray(rows))
            }
            path.endsWith("global_search.search")->obj("message" to JSONArray(records.filter{it.toString().contains(p.optString("text"),true)}))
            path.endsWith("get_notification_logs")->obj("message" to obj("notification_logs" to JSONArray().put(obj("subject" to "Work order in progress","document_type" to "Work Order","document_name" to "WO-0042","read" to 0))))
            path=="/api/resource/Report"->obj("data" to JSONArray())
            else->null
        }
        return if(data!=null)obj("data" to data) else obj("error" to obj("message" to "Connect to your ERPNext site for this action."))
    }
}
