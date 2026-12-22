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
            // This debug copy may only ever write to a server at the phone's own address.
            assertEquals(Account.throwaway(a.site),a.mayWrite)
            for(real in listOf("https://erp.example.com","https://127.0.0.1","http://127.0.0.1.example.com","http://localhost.example.com","http://192.168.0.2:8099",""))assertFalse(real,Account.throwaway(real))
            assertTrue(Account.throwaway("http://127.0.0.1:8099"))
            for(op in listOf("upload","save","sync","request")){
                val result=Native.invoke(op,obj("method" to "POST","writable" to false))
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
            val request=obj("site" to site,"user" to "example","session" to login.getJSONObject("session"),"db" to db.path,"method" to "GET","path" to "/api/v2/document/Item/SAMPLE-1")
            val live=Native.invoke("request",request)
            assertEquals("Lamp",live.getJSONObject("data").getJSONObject("data").getString("item_name"))
            responder.join(2000)
            val cached=Native.invoke("request",request)
            assertTrue(cached.getBoolean("cached"))
            assertEquals(live.getJSONObject("data").toString(),cached.getJSONObject("data").toString())
        }finally{server.close();db.delete()}
    }

    private fun sample(method:String,path:String,params:JSONObject=obj())=
        Sample.reply(context,"request",obj("method" to method,"path" to path,"params" to params)).getJSONObject("data")

    @Test fun everySampleListAndDocumentReads() {
        Sample.reset()
        val boot=Sample.boot()
        for(dt in boot.list("can_read")){
            val bundle=Native.invoke("meta",obj("doctype" to dt,"response" to sample("GET","/api/method/frappe.desk.form.load.getdoctype",obj("doctype" to dt)))).getJSONObject("data")
            val spec=Native.invoke("list",obj("meta" to bundle.getJSONObject("meta"),"filters" to JSONArray())).getJSONObject("data")
            val rows=sample("GET","/api/method/frappe.desk.reportview.get_list",spec.getJSONObject("params")).rows("message")
            val text=Native.invoke("rows",obj("meta" to bundle.getJSONObject("meta"),"docs" to JSONArray(rows),"boot" to boot)).getJSONArray("data")
            assertEquals(dt,rows.size,text.length())
            for(record in rows.take(3)){
                val name=record.str("name")
                val doc=sample("GET","/api/v2/document/"+enc(dt)+"/"+enc(name)).getJSONObject("data")
                val form=Native.invoke("form",obj("meta" to bundle,"doc" to doc,"boot" to boot,"rights" to obj("write" to true)))
                assertFalse("$dt "+form.opt("error"),form.has("error"))
                assertEquals(name,form.getJSONObject("data").getJSONObject("doc").getString("name"))
            }
        }
    }

    @Test fun sampleTakesAnOrderFromDraftToSubmitted() {
        Sample.reset()
        val line=obj("item_code" to "AUX-12","qty" to 3,"rate" to 2400)
        val draft=obj("doctype" to "Sales Order","name" to "new-sales-order-1","__islocal" to 1,"customer" to "CUST-001","items" to JSONArray().put(line))
        fun save(doc:JSONObject,action:String)=Sample.reply(context,"save",obj("doc" to doc,"action" to action)).getJSONObject("data")
        val saved=save(draft,"Save")
        assertEquals(7200.0,saved.num("grand_total"),0.001)
        assertEquals("Ridgeline Motorcycles",saved.str("customer_name"))
        val submitted=save(saved,"Submit")
        assertEquals(1,submitted.optInt("docstatus"))
        assertEquals("To Deliver and Bill",submitted.str("status"))
    }

    @Test fun iconsDrawAndUnknownOnesFallBack() {
        Icons.load(context)
        for(name in listOf("house","handshake","badge-check","scan-barcode"))assertTrue(name,Icons.has(name))
        assertEquals("factory",moduleIcon("factory-duotone","Manufacturing"))
        assertEquals("layout-grid",moduleIcon("no-such-icon","Something"))
        assertNotNull(Icons.get("no-such-icon"))
    }

    @Test fun linksShowTheNameKeptNextToThem() {
        fun link(key:String,to:String)=obj("fieldname" to key,"fieldtype" to "Link","options" to to)
        fun data(key:String)=obj("fieldname" to key,"fieldtype" to "Data")
        val customer=link("customer","Customer")
        assertEquals("customer_name",nameField(listOf(customer,data("customer_name")),customer,"Sales Order")?.str("fieldname"))
        val made=link("production_item","Item")
        assertEquals("item_name",nameField(listOf(made,data("item_name")),made,"Work Order")?.str("fieldname"))
        // In the Item itself that field is its own name, and two links to Items make it a guess.
        val parent=link("variant_of","Item")
        assertNull(nameField(listOf(parent,data("item_name")),parent,"Item"))
        assertNull(nameField(listOf(made,link("scrap_item","Item"),data("item_name")),made,"Work Order"))
    }

    @Test fun rowTotalsFollowQuantityAndRate() {
        val row=obj("qty" to 3,"rate" to 0.4746,"conversion_factor" to 12)
        reckon(row,setOf("qty","rate","amount","stock_qty","conversion_factor"))
        assertEquals(1.42,row.num("amount"),0.0001)
        assertEquals(36.0,row.num("stock_qty"),0.0001)
        assertFalse(row.has("transfer_qty"))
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
