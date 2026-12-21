package `in`.lumevo.erp

import android.app.*
import android.content.*
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.*
import android.text.InputType
import android.view.*
import android.widget.*
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.core.view.*
import androidx.core.widget.doAfterTextChanged
import org.json.*
import java.util.concurrent.Executors

class MainActivity:Activity() {
    val account by lazy { Account(applicationContext) }
    var demo=false
    val site get()=if(demo)"https://sample.invalid" else account.site
    val writable get()=!demo && account.writable
    var boot=JSONObject()
    private val dark by lazy { resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES }
    fun color(light:String,night:String)=Color.parseColor(if(dark)night else light)
    val ink by lazy { color("#132922","#F5FAF8") }
    val muted by lazy { color("#51655E","#A2B9B2") }
    val accent by lazy { color("#006353","#71DFC4") }
    val surface by lazy { color("#FFFFFF","#1D2927") }
    val paper by lazy { color("#F2F5F3","#101817") }
    fun dp(n:Int)=(resources.displayMetrics.density*n+0.5f).toInt()
    lateinit var body:LinearLayout
    lateinit var scroll:ScrollView
    private lateinit var swipe:SwipeRefreshLayout
    private lateinit var nav:LinearLayout
    private lateinit var progress:ProgressBar
    private val history=mutableListOf<Pair<String,()->Unit>>()
    private var epoch=0
    private var active=0
    private var selected=0
    private var alerts=0
    private var pendingLink:Uri?=null
    private var suspended:List<Pair<String,()->Unit>>?=null
    private var live=0
    val media by lazy { Media(this) }
    companion object {
        val io=Executors.newSingleThreadExecutor()
        val socket=Executors.newSingleThreadExecutor()
    }
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window,false)
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setBackgroundColor(paper) }
        ViewCompat.setOnApplyWindowInsetsListener(root){ v, ins->
            val pad=ins.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(pad.left,pad.top,pad.right,pad.bottom);ins
        }
        progress=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply { isIndeterminate=true;visibility=View.INVISIBLE }
        root.addView(progress,-1,dp(3))
        body=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(10),dp(20),dp(40))}
        scroll=ScrollView(this).apply{addView(body);isFillViewport=true}
        swipe=SwipeRefreshLayout(this).apply {addView(scroll);setOnRefreshListener {isRefreshing=false;refresh()} }
        root.addView(swipe,LinearLayout.LayoutParams(-1,0,1f))
        nav=LinearLayout(this).apply {setBackgroundColor(surface);gravity=Gravity.CENTER}
        root.addView(nav,-1,-2)
        setContentView(root)
        if(Build.VERSION.SDK_INT>=33)onBackInvokedDispatcher.registerOnBackInvokedCallback(0){back()}
        val saved=account.read("boot")
        if(saved!=null && saved.optString("user")==account.user && account.prefs.contains("session")){
            boot=saved
            tab(0)
            reloadBoot()
        } else signIn()
        handle(intent)
        checkUpdates()
    }
    override fun onNewIntent(i:Intent){super.onNewIntent(i);handle(i)}
    private fun handle(i:Intent){
        if(i.getBooleanExtra("alerts",false)&&signed())tab(2)
        val u=i.data?:return
        i.data=null
        when {
            u.scheme=="in.lumevo.erp" && u.host=="oauth" && u.path=="/callback" -> {
                val p=account.read("pending")?:return
                account.prefs.edit().remove("pending").apply()
                if(System.currentTimeMillis()-p.optLong("time")>600000){toast("Sign-in timed out. Try again.");return}
                call("oauth_finish",obj("site" to p.optString("site"),"pending" to p.opt("pending"),"callback" to u.toString())){entered(it)}
            }
            u.scheme=="in.lumevo.erp" && u.host=="setup" && !signed() -> signIn(u.getQueryParameter("site").orEmpty(),u.getQueryParameter("client_id").orEmpty())
            u.scheme=="https" -> if(signed())openLink(u) else pendingLink=u
        }
    }
    override fun onResume(){super.onResume();if(signed())watch()}
    override fun onPause(){live++;super.onPause()}
    private fun watch(){
        if(demo)return
        val token=++live
        val identity=account.identity
        fun next(){
            if(token!=live||identity!=account.identity||!signed()||isDestroyed)return
            socket.execute {
                val response=Native.invoke("realtime",obj("site" to site,"session" to account.read("session")))
                runOnUiThread {
                    if(token==live){
                        if(response.optBoolean("data")){countUnread();if(selected==2&&history.size==1)refresh()}
                        body.postDelayed({next()},if(response.has("error"))60000L else 500L)
                    }
                }
            }
        }
        countUnread()
        next()
    }
    fun countUnread(){
        val id=account.identity
        io.execute{
            val n=account.unread()?.length()?:return@execute
            runOnUiThread{if(id==account.identity&&signed()){alerts=n;navigation()}}
        }
    }
    private fun signed()=boot.has("user")
    private fun navigation(){
        nav.removeAllViews()
        nav.visibility=if(signed())View.VISIBLE else View.GONE
        if(!signed())return
        listOf("Home","Search","Alerts"+if(alerts>0)" ($alerts)" else "","Profile").forEachIndexed { idx,name->
            val item=TextView(this).apply{
                text=name;gravity=Gravity.CENTER;minHeight=dp(60);textSize=14f
                setTextColor(if(idx==selected)accent else muted)
                if(idx==selected){typeface=Typeface.DEFAULT_BOLD;background=rounded(color("#DBF1E9","#183D35"),14)}
                isSelected=idx==selected;isFocusable=true
                setOnClickListener{tab(idx)}
            }
            nav.addView(item,LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(2),dp(5),dp(2),dp(5))})
        }
    }
    fun tab(index:Int){
        history.clear();selected=index
        when(index){0->home();1->search();2->notifications();else->profile()}
    }
    fun screen(title:String,content:()->Unit){history.add(title to content);refresh()}
    fun refresh(){
        val (title,content)=history.lastOrNull()?:return
        epoch++
        scroll.setOnScrollChangeListener(null as View.OnScrollChangeListener?)
        body.removeAllViews();scroll.scrollTo(0,0)
        swipe.isEnabled=signed() && title!="Edit" && title!="New"
        navigation()
        if(history.size>1)label("‹  Back",16,true).apply{minHeight=dp(48);gravity=Gravity.CENTER_VERTICAL;setTextColor(accent);setOnClickListener{back()}}
        if(title.isNotBlank())label(title,28,true)
        content()
    }
    fun back(){
        when{
            history.size>1->{history.removeAt(history.lastIndex);refresh()}
            signed()&&selected!=0->tab(0)
            else->finish()
        }
    }
    @Deprecated("For Android 12 and earlier") override fun onBackPressed()=back()
    fun rounded(color:Int,r:Int=14)=GradientDrawable().apply{setColor(color);cornerRadius=dp(r).toFloat()}
    fun gap(){body.addView(Space(this),-1,dp(14))}
    fun label(text:String,size:Int=16,bold:Boolean=false)=TextView(this).also{
        it.text=text;it.textSize=size.toFloat();it.setTextColor(if(bold)ink else muted)
        if(bold)it.typeface=Typeface.DEFAULT_BOLD
        it.setPadding(0,dp(6),0,dp(6));body.addView(it,-1,-2)
    }
    fun add(v:View){body.addView(v,LinearLayout.LayoutParams(-1,-2).apply{setMargins(0,dp(4),0,dp(4))})}
    fun button(text:String,action:()->Unit)=Button(this).also{
        it.text=text;it.isAllCaps=false;it.textSize=16f;it.minHeight=dp(52);it.setTextColor(paper)
        it.background=rounded(accent);it.setOnClickListener{action()};add(it)
    }
    fun field(hint:String,value:String="")=EditText(this).also {
        it.hint=hint;it.contentDescription=hint;it.setText(value);it.setTextColor(ink);it.setHintTextColor(muted)
        it.isSingleLine=true;it.minHeight=dp(56);it.background=rounded(surface).apply{setStroke(dp(1),color("#CEDAD5","#3F5049"))}
        it.setPadding(dp(15),dp(12),dp(15),dp(12));it.textSize=16f;it.isSaveEnabled=false;add(it)
    }
    fun row(title:String,subtitle:String="",action:()->Unit):View{
        val line=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
            background=rounded(surface);setPadding(dp(16),dp(13),dp(15),dp(13));minimumHeight=dp(56);isFocusable=true;setOnClickListener{action()}}
        val stack=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        stack.addView(TextView(this).apply{text=title;textSize=16f;setTextColor(ink);typeface=Typeface.DEFAULT_BOLD})
        if(subtitle.isNotEmpty())stack.addView(TextView(this).apply{text=subtitle;textSize=14f;setPadding(0,dp(4),dp(6),0);setTextColor(muted)})
        line.addView(stack,LinearLayout.LayoutParams(0,-2,1f))
        line.addView(TextView(this).apply{text="›";textSize=24f;setTextColor(accent);importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO})
        add(line);return line
    }
    fun confirm(title:String,message:String,action:()->Unit){AlertDialog.Builder(this).setTitle(title).setMessage(message).setNegativeButton("Back",null).setPositiveButton("Continue"){_,_->action()}.show()}
    fun toast(message:String){Toast.makeText(this,message,Toast.LENGTH_LONG).show()}
    fun local(op:String,args:JSONObject)=Native.invoke(op,args).optJSONObject("data")?:JSONObject()
    fun api(path:String,params:JSONObject=JSONObject(),method:String="GET",fail:((String)->Unit)?=null,done:(JSONObject)->Unit){
        call("request",obj("method" to method,"path" to path,"params" to params),fail){done(it as? JSONObject?:JSONObject())}
    }
    fun call(op:String,args:JSONObject=JSONObject(),fail:((String)->Unit)?=null,done:(Any)->Unit){
        val generation=epoch
        val id=account.identity
        val copy=JSONObject(args.toString())
        val sample=demo
        active++;progress.visibility=View.VISIBLE
        io.execute {
            val result=if(sample)runCatching{Sample.reply(applicationContext,op,copy)}.getOrElse{obj("error" to obj("message" to "Sample unavailable."))} else account.invoke(op,copy,id)
            runOnUiThread{
                active--;if(active==0)progress.visibility=View.INVISIBLE
                if(isDestroyed||generation!=epoch)return@runOnUiThread
                val err=result.optJSONObject("error")
                if(err!=null){
                    val msg=err.optString("message","Please try again.")
                    if(err.optString("kind")=="auth_expired"&&signed()){
                        fail?.invoke(msg)
                        priorIdentity=id;suspended=history.toList();boot=JSONObject();live++
                        account.prefs.edit().remove("session").remove("boot").apply()
                        signIn(site);toast(msg)
                    }else if(fail!=null)fail(msg)
                    else AlertDialog.Builder(this).setMessage(msg).setPositiveButton("OK",null).show()
                }else{
                    if(result.optBoolean("cached"))toast("Offline • Showing saved data")
                    done(result.opt("data")?:JSONObject.NULL)
                }
            }
        }
    }

    private fun signIn(address:String=site.ifBlank{"https://erp.lumevo.in"},client:String=""){
        history.clear()
        screen(""){
            gap()
            val badge=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
            badge.addView(ImageView(this).apply{setImageResource(R.drawable.mark)},dp(42),dp(42))
            badge.addView(TextView(this).apply{text="  Lumevo ERP";textSize=19f;typeface=Typeface.DEFAULT_BOLD;setTextColor(ink)})
            add(badge);gap();gap()
            label("Connect to ERPNext",29,true)
            label("Use the address you open in your browser. You can connect to any HTTPS site running ERPNext.")
            gap();label("Site address",14,true)
            val host=field("https://erp.example.com",address).apply{inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI}
            fun origin():String?{
                val url=local("normalize",obj("value" to host.text.toString())).optString("site")
                if(url.isBlank()){host.error="Enter a valid HTTPS address";return null}
                return url
            }
            val clientId=field("Public OAuth client ID",client)
            fun toggle(){
                clientId.visibility=if(origin()=="https://erp.lumevo.in" && client.isBlank())View.GONE else View.VISIBLE
            }
            toggle()
            host.doAfterTextChanged { clientId.visibility=if(it.toString().trimEnd('/') in listOf("https://erp.lumevo.in","erp.lumevo.in")&&client.isBlank())View.GONE else View.VISIBLE }
            gap()
            button("Continue with browser"){
                val url=origin()?:return@button
                val code=if(url=="https://erp.lumevo.in")"tkhc28a9bi" else clientId.text.toString().trim()
                if(code.isBlank()){clientId.error="Ask your administrator for a public client ID or use a password";return@button}
                call("oauth_start",obj("site" to url,"client_id" to code)){v->
                    val response=v as JSONObject
                    runCatching{account.seal("pending",obj("site" to url,"pending" to response.get("pending"),"time" to System.currentTimeMillis()))}
                        .onSuccess{external(response.getString("url"))}.onFailure{toast("Secure storage unavailable")}
                }
            }
            row("Use a password","Supports two-step verification"){origin()?.let{password(it)}}
            row("Scan a setup code"){scan{raw->
                val u=Uri.parse(raw)
                if(u.scheme=="in.lumevo.erp"&&u.host=="setup")handle(Intent(Intent.ACTION_VIEW,u)) else toast("Use a Lumevo ERP setup code.")
            }}
            gap();label("Your account stays on this device. Sign-in goes directly to the site above.",14)
            if(BuildConfig.DEBUG && account.user.isBlank())row("Explore sample data","Read-only preview • Works offline"){demo=true;boot=Sample.boot();tab(0)}
        }
    }
    private fun password(url:String){
        screen("Sign in"){
            label(url);gap()
            val name=field("Email or username")
            val pwd=field("Password").apply{inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD}
            button("Sign in"){
                if(pwd.text.isEmpty()||name.text.isBlank()){toast("Enter both fields");return@button}
                call("password",obj("site" to url,"usr" to name.text.toString().trim(),"pwd" to pwd.text.toString())){data->
                    pwd.text.clear()
                    val d=data as JSONObject
                    if(!d.optBoolean("otp"))entered(data)
                    else screen("Verify sign-in"){
                        label(d.optString("message"));val code=field("One-time code")
                        button("Verify"){call("otp",obj("site" to url,"tmp_id" to d.getString("tmp_id"),"otp" to code.text.toString().trim())){entered(it)}}
                    }
                }
            }
        }
    }
    private fun entered(data:Any){
        boot=data as JSONObject
        val resume=suspended;suspended=null
        if(resume!=null && priorIdentity==account.identity){history.clear();history.addAll(resume);refresh()}else tab(0)
        SyncWorker.schedule(this);watch()
        pendingLink?.let{pendingLink=null;openLink(it)}
    }
    private var priorIdentity=""
    fun reloadBoot(){
        if(demo)return
        val id=account.identity
        io.execute {
            val result=account.invoke("boot",expected=id)
            runOnUiThread{
                if(isDestroyed||id!=account.identity||!signed())return@runOnUiThread
                result.optJSONObject("data")?.let{boot=it;if(selected==0&&history.size==1)refresh()}
                if(result.optJSONObject("error")?.optString("kind")=="auth_expired"){
                    priorIdentity=id;suspended=history.toList();boot=JSONObject();live++;account.prefs.edit().remove("session").remove("boot").apply();signIn(site)
                }
            }
        }
    }
    fun logout(){
        if(demo){demo=false;boot=JSONObject();signIn();return}
        live++;boot=JSONObject();suspended=null;alerts=0;history.clear();navigation();body.removeAllViews()
        io.execute{account.forget();runOnUiThread{signIn()}}}
    fun openDoc(dt:String,name:String){remember(dt,name);formScreen(dt,name,null)}
    fun editDoc(dt:String,doc:JSONObject){formScreen(dt,"",doc)}
    fun desk(path:String){
        val url=if(path.startsWith("/"))site+path else path
        if(url.startsWith(site+"/"))external(url)else toast("This link is outside your site.")
    }
    fun external(uri:String){
        if(demo)return toast("Links are disabled in the sample.")
        val u=Uri.parse(uri)
        if(u.scheme !in setOf("https","tel","mailto","smsto","whatsapp"))return toast("Unsupported link")
        runCatching{startActivity(Intent(if(u.scheme=="tel")Intent.ACTION_DIAL else Intent.ACTION_VIEW,u))}.onFailure{toast("No app available for this link")}
    }
    fun scan(done:(String)->Unit)=media.scan(done)
    fun locate(done:(Double,Double)->Unit)=media.locate(done)
    fun attach(dt:String,name:String,done:(String)->Unit)=media.attach(dt,name,done)
    fun pdf(dt:String,name:String,format:String="")=download("/api/method/frappe.utils.print_format.download_pdf",obj("doctype" to dt,"name" to name,"format" to format.ifBlank{"Standard"}),"$name.pdf")
    fun download(path:String,params:JSONObject,filename:String)=media.download(path,params,filename)
    override fun onActivityResult(request:Int,result:Int,data:Intent?){super.onActivityResult(request,result,data);media.result(request,result,data)}
    override fun onRequestPermissionsResult(request:Int,permissions:Array<out String>,results:IntArray){super.onRequestPermissionsResult(request,permissions,results);media.permission(request,results)}
}
