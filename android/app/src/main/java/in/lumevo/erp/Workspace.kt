package `in`.lumevo.erp

import android.app.AlertDialog
import android.net.Uri
import android.os.Build
import android.widget.*
import org.json.*

fun MainActivity.home(){
    screen(""){
        label(Uri.parse(site).authority.orEmpty(),14,true).setTextColor(accent)
        label(boot.optString("full_name").substringBefore(' ').let{"Hello, $it"},28,true)
        if(!writable)label(if(demo)"Sample workspace  ·  Offline" else "Read-only access",14)
        gap()
        button("Quick actions"){screen("Quick actions"){quickFlows()}}
        val recent=recent()
        if(recent.isNotEmpty()){gap();label("Recently opened",19,true)
            recent.take(3).forEach{row(it.optString("name"),it.optString("dt")){openDoc(it.getString("dt"),it.getString("name"))}}}
        gap();label("Workspaces",19,true)
        val spaces=boot.objects("spaces")
        spaces.forEach{space->
            val name=space.optString("label").ifBlank{space.optString("name")}
            val items=space.objects("items")
            row(name,items.filter{it.has("target")}.take(3).joinToString("  ·  "){it.optString("label")}){
                if(items.size==1)target(items.first().optJSONObject("target"))
                else if(items.isEmpty())workspace(space.optString("name"))
                else screen(name){
                    items.forEach{item->
                        val t=item.optJSONObject("target")
                        if(t==null)label(item.optString("label"),18,true)
                        else row(item.optString("label")){target(t)}
                    }
                }
            }
        }
        if(spaces.isEmpty())label("No sidebars supplied by this site. Use Search to find your documents.")
        if(boot.optJSONObject("versions")?.has("insights")==true)row("Insights","Open in browser"){desk("/insights")}
        row("All document types"){tab(1)}
    }
}
fun MainActivity.openLink(uri:Uri){
    val route=local("route",obj("url" to uri.toString(),"site" to site,"boot" to boot)).optJSONObject("route")
    if(route==null)toast("This link does not match your account or access.")else target(obj("Screen" to route))
}
private fun MainActivity.target(t:JSONObject?){
    if(t==null)return
    if(t.has("Web"))return desk(t.optString("Web"))
    val r=t.optJSONObject("Screen")?:return
    when{
        r.has("List")->{
            val list=r.getJSONObject("List")
            val filters=JSONArray()
            list.objects("filters").forEach{filters.put(JSONArray().put(it.opt("field")).put(it.opt("op")).put(it.opt("value")))}
            listDocs(list.optString("doctype"),filters)
        }
        r.has("Form")->r.getJSONObject("Form").let{openDoc(it.optString("doctype"),it.optString("name"))}
        r.has("New")->editDoc(r.optString("New"),JSONObject())
        r.has("Report")->report(r.optString("Report"))
        r.has("Dashboard")->dashboard(r.optString("Dashboard"))
        r.has("Workspace")->workspace(r.optString("Workspace"))
    }
}
private fun MainActivity.workspace(name:String){
    screen(name){
        api("/api/method/frappe.desk.desktop.get_desktop_page",obj("page" to obj("name" to name,"title" to name))){
            val m=it.optJSONObject("message")?:return@api
            fun items(key:String)=m.optJSONObject(key)?.objects("items").orEmpty()
            fun link(o:JSONObject){
                val dest=o.formText("link_to").ifBlank{o.formText("url")}
                val kind=o.formText("link_type").ifBlank{o.formText("type")}
                if(dest.isBlank())return
                row(o.formText("label").ifBlank{dest},kind){
                    when(kind){
                        "DocType"->listDocs(dest,runCatching{JSONArray(o.optString("stats_filter"))}.getOrDefault(JSONArray()))
                        "Report"->report(dest)
                        "Dashboard"->dashboard(dest)
                        "Workspace"->workspace(dest)
                        "URL"->desk(dest)
                        else->desk("/desk/"+enc(dest))
                    }
                }
            }
            for(kind in listOf("number_cards","charts")){
                val chart=kind=="charts"
                for(item in items(kind)){
                    val id=item.formText(if(chart)"chart_name" else "number_card_name")
                    if(id.isBlank())continue
                    label(item.formText("label").ifBlank{id},16,true)
                    val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
                    add(box)
                    api("/api/resource/"+enc(if(chart)"Dashboard Chart" else "Number Card")+"/"+enc(id),fail={}){raw->
                        raw.optJSONObject("data")?.let{doc->dashboardMetric(box,doc,chart)}
                    }
                }
            }
            items("shortcuts").forEach(::link)
            items("cards").forEach{card->
                label(card.formText("label"),18,true)
                card.objects("links").forEach(::link)
            }
            row("Open workspace in browser"){desk("/desk/"+enc(name.lowercase().replace(' ','-')))}
        }
    }
}
private fun MainActivity.recent()=if(demo) emptyList() else account.read("recent")?.objects("docs").orEmpty()
fun MainActivity.remember(dt:String,name:String){
    if(demo)return
    val items=recent().filter{it.optString("name")!=name||it.optString("dt")!=dt}.take(19)
    val list=JSONArray().put(obj("dt" to dt,"name" to name))
    items.forEach{list.put(it)}
    runCatching{account.seal("recent",obj("docs" to list))}
}

fun MainActivity.search(){
    screen("Search"){
        val input=field("Document, report or DocType")
        val types=boot.optJSONArray("can_read").strings().distinct().sorted()
        fun find(){
            val q=input.text.toString().trim()
            screen(q.ifBlank{"All document types"}){
                val matches=types.filter{it.contains(q,true)}
                if(q.isNotEmpty()){
                    label("Documents",18,true)
                    val group=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL};add(group)
                    api("/api/method/frappe.utils.global_search.search",obj("text" to q),fail={toast(it)}){result->
                        result.objects("message").forEach{hit->
                            val dt=hit.optString("doctype")
                            val name=hit.optString("name")
                            val line=row(name,dt){openDoc(dt,name)}
                            body.removeView(line);group.addView(line)
                        }
                    }
                    api("/api/resource/Report",obj("filters" to JSONArray().put(JSONArray().put("name").put("like").put("%$q%"))),fail={}){
                        label("Reports",18,true)
                        it.objects("data").forEach{r->row(r.optString("name")){report(r.optString("name"))}}
                    }
                }
                label("Document types · ${matches.size}",18,true)
                matches.forEach{row(it){listDocs(it)}}
            }
        }
        input.setOnEditorActionListener{_,_,_->find();true}
        button("Search"){find()}
        gap();label("Recent",18,true)
        recent().forEach{row(it.optString("name"),it.optString("dt")){openDoc(it.optString("dt"),it.optString("name"))}}
        label("Browse",18,true)
        row("All document types","${types.size} available"){input.text.clear();find()}
        row("Reports"){listDocs("Report")}
        row("Dashboards"){listDocs("Dashboard")}
    }
}
fun MainActivity.profile(){
    screen("Profile"){
        label(boot.optString("full_name"),20,true)
        label(boot.optString("user")+"\n"+site)
        gap()
        if(demo){row("Exit sample"){logout()};return@screen}
        if(!BuildConfig.DEBUG)row("Document changes",if(writable)"Enabled" else "Read only"){
            confirm("Change access?",if(writable)"Disable document changes and sync?" else "Enable changes to $site using your account permissions?"){
                account.prefs.edit().putBoolean("writes",!writable).apply();refresh()
            }
        }else label("Preview build • Document changes are disabled.")
        row("Offline drafts"){queueScreen()}
        if(Build.VERSION.SDK_INT>=33)row("Allow notifications"){requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),85)}
        row("Check for updates","Version "+BuildConfig.VERSION_NAME){checkUpdates(true)}
        row("Reload workspaces"){reloadBoot();tab(0)}
        row("Sign out","Clear this account and offline data"){confirm("Sign out?","This removes local data, including unsynced drafts."){logout()}}
    }
}
private fun MainActivity.queueScreen(){
    screen("Offline drafts"){
        if(writable)button("Sync now"){
            call("sync"){v->
                val data=v as JSONObject
                AlertDialog.Builder(this).setTitle("${data.optInt("synced")} synced").setMessage(data.optJSONArray("issues").strings().joinToString("\n")).setPositiveButton("OK"){_,_->refresh()}.show()
            }
        }
        call("queue"){
            val drafts=(it as JSONObject).objects("items")
            if(drafts.isEmpty())label("No pending drafts.")
            drafts.forEach{draft->
                row(draft.optString("doctype")+" · "+draft.optString("name"),draft.optString("status")+" "+draft.formText("error")){
                    confirm("Discard local draft?","The server copy will be kept."){call("discard",obj("id" to draft.opt("id"))){refresh()}}
                }
            }
        }
    }
}
