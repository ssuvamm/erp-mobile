package `in`.lumevo.erp

import androidx.test.platform.app.InstrumentationRegistry
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import java.net.*
import java.util.UUID
import kotlin.concurrent.thread

class BridgeTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun offlineAndKeystore() {
        val a=Account(context)
        val key="instrumented-"+UUID.randomUUID()
        try {
            val sample=obj("value" to "synthetic session")
            a.seal(key,sample)
            assertFalse(a.prefs.getString(key,"")!!.contains("synthetic"))
            assertEquals("synthetic session",a.read(key)?.getString("value"))
            assertFalse(a.writable)
            for(op in listOf("upload","save","sync","request")){
                val result=Native.invoke(op,obj("method" to "POST","writable" to a.writable))
                assertEquals("read_only",result.getJSONObject("error").getString("kind"))
            }
        } finally {a.prefs.edit().remove(key).commit()}
    }

    @Test fun loginAndCachedDocument() {
        val db=context.cacheDir.resolve("test-"+UUID.randomUUID()+".sqlite")
        val server=ServerSocket(0,3,InetAddress.getByName("127.0.0.1"))
        val site="http://127.0.0.1:"+server.localPort
        val responder=thread(isDaemon=true){
            server.use{
                for(body in listOf(
                    """{"message":"Logged In"}""",
                    """frappe.boot = {"user":{"name":"example","can_read":["Item"]},"module_sidebars":{"Stock":{"items":[{"label":"Products","link_type":"DocType","link_to":"Item"}]}}}; frappe.csrf_token = "test";""",
                    """{"data":{"doctype":"Item","name":"SAMPLE-1","item_name":"Lamp"}}"""
                )) {
                    server.accept().use{conn->
                        val source=conn.getInputStream().bufferedReader()
                        var size=0
                        while(true){
                            val header=source.readLine()?:break
                            if(header.isEmpty())break
                            if(header.startsWith("content-length:",true))size=header.substringAfter(':').trim().toInt()
                        }
                        repeat(size){source.read()}
                        conn.getOutputStream().write(("HTTP/1.1 200 OK\r\nSet-Cookie: sid=demo; HttpOnly\r\nContent-Length: "+body.toByteArray().size+"\r\nConnection: close\r\n\r\n"+body).toByteArray())
                    }
                }
            }
        }
        try {
            val login=Native.invoke("password",obj("site" to site,"usr" to "example","pwd" to "demo","db" to db.path))
            assertEquals("Stock",login.getJSONObject("data").getJSONArray("spaces").getJSONObject(0).getString("name"))
            val request=obj("site" to site,"user" to "example","session" to login.getJSONObject("session"),"db" to db.path,"method" to "GET","path" to "/api/v2/document/Item/SAMPLE-1/")
            val live=Native.invoke("request",request)
            assertEquals("Lamp",live.getJSONObject("data").getJSONObject("data").getString("item_name"))
            responder.join(2000)
            val cached=Native.invoke("request",request)
            assertTrue(cached.getBoolean("cached"))
            assertEquals(live.getJSONObject("data").toString(),cached.getJSONObject("data").toString())
        }finally{server.close();db.delete()}
    }

    @Test fun browseSampleData() {
        val boot=Sample.boot()
        for(dt in boot.optJSONArray("can_read").strings()){
            fun get(path:String,params:JSONObject=obj())=Sample.reply(context,"request",obj("method" to "GET","path" to path,"params" to params)).getJSONObject("data")
            val defs=get("/api/method/frappe.desk.form.load.getdoctype",obj("doctype" to dt))
            val bundle=Native.invoke("meta",obj("doctype" to dt,"response" to defs)).getJSONObject("data")
            val params=Native.invoke("list",obj("meta" to bundle.getJSONObject("meta"))).getJSONObject("data").getJSONObject("params")
            val page=get("/api/method/frappe.desk.reportview.get_list",params)
            for(record in page.objects("message")){
                val name=record.getString("name")
                val doc=get("/api/v2/document/"+enc(dt)+"/"+enc(name)+"/").getJSONObject("data")
                val response=Native.invoke("form",obj("meta" to bundle,"doc" to doc,"boot" to boot,"rights" to obj("write" to false)))
                assertFalse("$dt "+response.opt("error"),response.has("error"))
                val model=response.getJSONObject("data")
                assertEquals(name,model.getJSONObject("doc").getString("name"))
                assertTrue(model.getJSONObject("states").length()>5)
            }
            assertTrue(page.getJSONArray("message").length()>0)
        }
    }

    @Test fun metadataAndRoutes(){
        val meta=JSONObject("""{"name":"Item","fields":[{"fieldname":"item_name","fieldtype":"Data","reqd":1,"in_list_view":1,"label":"Item name"}]}""")
        val bundle=Native.invoke("meta",obj("doctype" to "Item","response" to obj("docs" to JSONArray().put(meta)))).getJSONObject("data")
        val form=Native.invoke("form",obj("meta" to bundle,"mode" to "new","boot" to obj(),"rights" to obj("create" to true))).getJSONObject("data")
        assertEquals("Item name",form.getJSONArray("missing").getString(0))
        val site="https://example.org"
        val route=Native.invoke("route",obj("site" to site,"url" to "$site/desk/item/ABC%201","boot" to obj("can_read" to JSONArray().put("Item"))))
        assertEquals("ABC 1",route.getJSONObject("data").getJSONObject("route").getJSONObject("Form").getString("name"))
    }
}
