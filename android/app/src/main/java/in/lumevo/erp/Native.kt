package `in`.lumevo.erp

import android.app.*
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.security.keystore.*
import android.util.Base64
import androidx.work.*
import org.json.*
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.Lock
import java.util.concurrent.locks.ReentrantReadWriteLock
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec

fun obj(vararg pairs:Pair<String,Any?>)=JSONObject().apply { pairs.forEach { put(it.first,it.second) } }
fun enc(s:String):String=Uri.encode(s)
fun JSONArray?.objects()= (0 until (this?.length()?:0)).mapNotNull { this?.optJSONObject(it) }
fun JSONArray?.strings()= (0 until (this?.length()?:0)).mapNotNull { this?.optString(it) }
fun JSONObject.str(key:String)=if(isNull(key))"" else optString(key).trim()
fun JSONObject.num(key:String)=optDouble(key,0.0).takeIf{it.isFinite()}?:0.0
fun JSONObject.flag(key:String)=optBoolean(key)||num(key)==1.0
fun JSONObject.rows(key:String)=optJSONArray(key).objects()
fun JSONObject.list(key:String)=optJSONArray(key).strings()
fun JSONObject.copy()=JSONObject(toString())
/** Filters as Frappe takes them: `[[field, "=", value], …]`. */
fun where(vararg c:Pair<String,Any>)=JSONArray().apply{c.forEach{put(JSONArray().put(it.first).put("=").put(it.second))}}

object Native {
    init { System.loadLibrary("erp_app") }
    external fun dispatch(input:String):String
    fun invoke(op:String,args:JSONObject):JSONObject = try {
        JSONObject(dispatch(args.put("op",op).toString()))
    } catch (_:Exception) { obj("error" to obj("message" to tr("Could not read this response."))) }
}

class Account(val context:Context) {
    val prefs=context.getSharedPreferences("account", Context.MODE_PRIVATE)
    val site get()=prefs.getString("site","").orEmpty()
    val user get()=prefs.getString("user","").orEmpty()
    /** Preview builds never change a real site. The one exception is a server at the phone's own address,
        which only a throwaway test site connected with `adb reverse` can have. */
    val mayWrite get()=!BuildConfig.DEBUG || throwaway(site)
    val writable get()=mayWrite && prefs.getBoolean("writes",false)
    private fun key():SecretKey {
        val alias="erp.session.1"
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (store.getKey(alias,null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance("AES","AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    fun seal(name:String,value:JSONObject) {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        cipher.updateAAD(name.toByteArray())
        val bytes=cipher.iv+cipher.doFinal(value.toString().toByteArray())
        check(prefs.edit().putString(name,Base64.encodeToString(bytes,Base64.NO_WRAP)).commit())
    }
    fun read(name:String):JSONObject?=runCatching {
        val bytes=Base64.decode(prefs.getString(name,null)?:return null,Base64.DEFAULT)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes,0,12))
        cipher.updateAAD(name.toByteArray())
        JSONObject(String(cipher.doFinal(bytes,12,bytes.size-12)))
    }.getOrNull()

    // Reads run side by side. Only signing in, clearing and renewing a token that is about to expire
    // take the account alone: a refresh token works once, so two renewals at a time would sign out.
    @Volatile private var held:Pair<String,JSONObject>?=null
    private fun session():JSONObject? {
        val stored=prefs.getString("session",null)?:return null
        held?.let{if(it.first==stored)return it.second}
        return read("session")?.also{held=stored to it}
    }
    fun invoke(op:String,args:JSONObject=JSONObject(),expected:String=identity):JSONObject {
        val login=op in listOf("oauth_start","oauth_finish","password","otp")
        val expiring=session()?.let{it.has("expires_at")&&it.optLong("expires_at")<=System.currentTimeMillis()/1000+90}?:false
        val guard:Lock=if(login||expiring||op in listOf("clear","sync"))lock.writeLock() else lock.readLock()
        guard.lock()
        try {
            if(expected!=identity) return obj("error" to obj("message" to tr("Account changed.")))
            val target=if(login) args.getString("site") else site
            args.put("site",target).put("user",user).put("db",context.noBackupFilesDir.resolve("erp.sqlite").path)
                .put("writable",writable).put("session",if(login)null else session())
            val result=Native.invoke(op,args)
            val renewed=result.optJSONObject("session")
            if(renewed!=null) synchronized(prefs) {
                val data=result.optJSONObject("data")
                if(login && data!=null && data.has("user")) {
                    if(site!=target || user!=data.getString("user")) prefs.edit().remove("recent").remove("writes").remove("lastAlert").remove("boot").commit()
                    prefs.edit().putString("site",target).putString("user",data.getString("user")).commit()
                    seal("boot",data)
                }
                seal("session",renewed)
            }
            if(op=="boot"&&!args.has("cache"))result.optJSONObject("data")?.let{seal("boot",it)}
            result.remove("session")
            return result
        } catch(_:Exception) { return obj("error" to obj("message" to tr("Secure storage is unavailable. Unlock your phone and sign in again."))) }
        finally { guard.unlock() }
    }
    /** Public client IDs by site, so signing in again takes one tap. */
    fun client(origin:String)=clients().str(origin)
    val lastSite get()=clients().keys().asSequence().lastOrNull().orEmpty()
    private fun clients()=runCatching{JSONObject(prefs.getString("clients","{}")!!)}.getOrDefault(JSONObject())
    fun rememberClient() {
        val id=session()?.str("client_id").orEmpty()
        if(site.isNotBlank())prefs.edit().putString("clients",clients().apply{remove(site);put(site,id.ifBlank{str(site)})}.toString()).apply()
    }
    val identity get()=site+"|"+user
    fun words():JSONObject = Native.invoke("messages",obj("site" to site,"user" to user,"db" to context.noBackupFilesDir.resolve("erp.sqlite").path)).optJSONObject("data")?:JSONObject()
    fun forget() {
        if(user.isNotEmpty())invoke("clear")
        // The address and its public client ID are no secret, and typing them again is a chore.
        val known=prefs.getString("clients",null)
        prefs.edit().clear().putString("clients",known).commit()
        context.cacheDir.resolve("shared").listFiles()?.forEach{it.delete()}
        WorkManager.getInstance(context).cancelUniqueWork("erp")
    }
    fun unread():JSONArray? {
        val params=obj("filters" to obj("read" to 0,"for_user" to user),"fields" to JSONArray().put("name"),"limit_page_length" to 100,"order_by" to "creation desc")
        return invoke("request",obj("method" to "GET","path" to "/api/resource/Notification%20Log","params" to params)).optJSONObject("data")?.optJSONArray("data")
    }
    companion object {
        private val lock=ReentrantReadWriteLock()
        fun throwaway(site:String)=Regex("http://(127\\.0\\.0\\.1|localhost)(:\\d+)?").matches(site)
    }
}

class SyncWorker(context:Context,params:WorkerParameters):Worker(context,params) {
    override fun doWork():Result {
        val c=applicationContext
        val a=Account(c)
        if(a.user.isEmpty()) return Result.success()
        val id=a.identity
        val issues=if(a.writable)a.invoke("sync",expected=id).optJSONObject("data")?.optJSONArray("issues")?.length()?:0 else 0
        val rows=a.unread()?:return Result.retry()
        if(id!=a.identity) return Result.success()
        val latest=rows.optJSONObject(0)?.optString("name").orEmpty()
        if(issues==0 && (latest.isEmpty() || latest==a.prefs.getString("lastAlert",null)))return Result.success()
        val manager=c.getSystemService(NotificationManager::class.java)
        if(!manager.areNotificationsEnabled())return Result.success()
        manager.createNotificationChannel(NotificationChannel("erp",tr("ERP updates"),NotificationManager.IMPORTANCE_DEFAULT))
        val intent=PendingIntent.getActivity(c,0,Intent(c,MainActivity::class.java).putExtra("alerts",true),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val text=if(issues>0)tr("Review offline changes in Profile") else tr("You have unread ERP notifications")
        manager.notify(1,Notification.Builder(c,"erp").setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("ERP Mobile").setContentText(text).setContentIntent(intent).setAutoCancel(true).build())
        a.prefs.edit().putString("lastAlert",latest).apply()
        return Result.success()
    }
    companion object {
        fun schedule(c:Context) {
            val work=PeriodicWorkRequest.Builder(SyncWorker::class.java,15,TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(c).enqueueUniquePeriodicWork("erp",ExistingPeriodicWorkPolicy.KEEP,work)
        }
    }
}
