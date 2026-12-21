package `in`.lumevo.erp

import android.app.AlertDialog
import android.view.View
import android.widget.*
import org.json.*

fun MainActivity.listDocs(dt:String,filters:JSONArray=JSONArray()){
    if(boot.includes("singles",dt))return openDoc(dt,dt)
    var query=""
    var conditions=JSONArray(filters.toString())
    var sort=""
    var dir="desc"
    screen(dt){
        val input=field("Search $dt",query)
        input.setOnEditorActionListener{_,_,_->query=input.text.toString();refresh();true}
        button("Search"){query=input.text.toString();refresh()}
        if(writable && (boot.includes("can_create",dt)||boot.optString("user")=="Administrator"))row("New $dt"){editDoc(dt,JSONObject())}
        val count=label("Loading…",14)
        val failed:(String)->Unit={count.text=it;button("Retry"){refresh()}}
        api("/api/method/frappe.desk.form.load.getdoctype",obj("doctype" to dt),fail=failed){raw->
            val meta=local("meta",obj("response" to raw,"doctype" to dt)).optJSONObject("meta")
                ?:return@api failed("This site did not return a form definition.")
            fun spec(start:Int)=local("list",obj("meta" to meta,"filters" to conditions,"query" to query,"sort" to sort,"dir" to dir,"start" to start))
            val info=spec(0)
            val columns=info.objects("columns")
            val fields=(info.objects("standard")+columns+meta.objects("fields").filter{!it.flag("hidden")&&it.optInt("permlevel")==0&&it.optString("fieldtype") in listOf("Link","Select","Date","Data","Check","Int","Float","Currency")}).distinctBy{it.formText("fieldname")}
            row("Filters and sort","${conditions.length()} filters  ·  "+sort.ifBlank{"Default order"}){
                screen("$dt filters"){
                    row("Clear filters and sort"){conditions=JSONArray();sort="";back()}
                    row("Assigned to me"){conditions.put(JSONArray().put("_assign").put("like").put("%\""+boot.optString("user")+"\"%"));back()}
                    row("Created by me"){conditions.put(JSONArray().put("owner").put("=").put(boot.optString("user")));back()}
                    row("Saved filters"){
                        api("/api/resource/List%20Filter",obj("fields" to JSONArray(listOf("filter_name","filters","sort_field","sort_order")),"filters" to obj("reference_doctype" to dt))){resp->
                            val saved=resp.objects("data")
                            if(saved.isEmpty())toast("No saved filters")
                            else AlertDialog.Builder(this).setItems(saved.map{it.optString("filter_name")}.toTypedArray()){_,index->
                                val chosen=saved[index]
                                conditions=runCatching{JSONArray(chosen.optString("filters"))}.getOrDefault(JSONArray())
                                sort=chosen.formText("sort_field");dir=chosen.formText("sort_order").lowercase();back()
                            }.show()
                        }
                    }
                    val keys=listOf("name","creation","modified")+fields.map{it.optString("fieldname")}
                    val titles=listOf("ID","Created","Last updated")+fields.map{it.fieldTitle()}
                    row("Sort by"){AlertDialog.Builder(this).setItems(titles.toTypedArray()){_,n->
                        AlertDialog.Builder(this).setItems(arrayOf("Ascending","Descending")){_,direction->
                            sort=keys[n];dir=if(direction==0)"asc" else "desc";back()
                        }.show()
                    }.show()}
                    label("Add condition",18,true)
                    fun spinner(options:List<String>)=Spinner(this).also{it.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,options);it.minimumHeight=dp(48);add(it)}
                    val col=spinner(titles)
                    val op=spinner(listOf("=","!=","like",">","<",">=","<=","in"))
                    val value=field("Value")
                    button("Apply"){
                        val operator=op.selectedItem.toString()
                        val v=value.text.toString().trim()
                        if(v.isBlank())return@button toast("Enter a value.")
                        conditions.put(JSONArray().put(keys[col.selectedItemPosition]).put(operator).put(when(operator){
                            "like"->"%$v%"
                            "in"->JSONArray(v.split(',').map{it.trim()})
                            else->v
                        }));back()
                    }
                }
            }
            if(conditions.length()>0)label(conditions.toString(),13)
            var offset=0
            var busy=false
            var more=true
            var total=""
            fun load(){
                if(busy||!more)return
                busy=true
                val args=if(offset==0)info else spec(offset)
                api("/api/method/frappe.desk.reportview.get_list",args.optJSONObject("params")?:return,fail={more=false;failed(it)}){r->
                    val docs=r.objects("message")
                    offset+=docs.size
                    for(doc in docs){
                        val name=doc.optString("name")
                        val title=doc.formText(meta.formText("title_field")).ifBlank{name}
                        val state=doc.formText("status").ifBlank{when{
                            doc.flag("disabled")->"Disabled"
                            meta.flag("is_submittable")->listOf("Draft","Submitted","Cancelled").getOrNull(doc.optInt("docstatus")).orEmpty()
                            else->""
                        }}
                        val details=(listOf(name,state)+columns.map{doc.formText(it.optString("fieldname"))}).distinct().filter{it.isNotBlank()&&it!=title}
                        val line=row(title,details.joinToString("  ·  ")){
                            when(dt){"Report"->report(name);"Dashboard"->dashboard(name);else->openDoc(dt,name)}
                        }
                        if(state.isNotBlank()){
                            val tone=when(state.lowercase()){
                                "cancelled","overdue","disabled","failed"->color("#BE4232","#FF998D")
                                "completed","paid","submitted","active"->accent
                                else->muted
                            }
                            (line.background as android.graphics.drawable.GradientDrawable).setStroke(dp(1),tone)
                        }
                    }
                    more=docs.size==40;busy=false
                    count.text="$offset loaded$total"
                }
            }
            load()
            api("/api/method/frappe.desk.reportview.get_count",info.optJSONObject("count")?:JSONObject(),fail={}){
                if(!it.isNull("message")){
                    total=" of "+if(it.optInt("message")>=1001)"1,000+" else it.optString("message")
                    count.text="$offset loaded$total"
                }
            }
            scroll.setOnScrollChangeListener(View.OnScrollChangeListener{_,_,y,_,_->if(y+scroll.height+dp(550)>body.height)load()})
        }
    }
}
