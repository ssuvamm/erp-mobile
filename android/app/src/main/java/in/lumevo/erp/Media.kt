package `in`.lumevo.erp

import android.Manifest
import android.app.*
import android.content.*
import android.location.*
import android.net.Uri
import android.os.*
import android.provider.*
import android.util.Base64
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.core.location.LocationManagerCompat
import com.google.zxing.integration.android.IntentIntegrator
import org.json.*
import java.io.*

class Media(private val a:MainActivity) {
    private var scanned:((String)->Unit)?=null
    private var position:((Double,Double)->Unit)?=null
    private var picked:((Uri)->Unit)?=null
    private var photo:Uri?=null
    private fun file(name:String):File{
        val dir=a.cacheDir.resolve("shared").apply{mkdirs()}
        val safe=name.replace(Regex("[^a-zA-Z0-9._-]"),"_").takeLast(120)
        return dir.resolve(System.nanoTime().toString()+"-"+safe)
    }
    private fun uri(f:File)=FileProvider.getUriForFile(a,a.packageName+".files",f)
    fun scan(done:(String)->Unit){
        scanned=done
        IntentIntegrator(a).setOrientationLocked(false).setBeepEnabled(false).setPrompt("Scan a barcode or QR code").initiateScan()
    }
    fun locate(done:(Double,Double)->Unit) {
        position=done
        if(a.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=0){
            a.requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION),83);return
        }
        val manager=a.getSystemService(LocationManager::class.java)
        val provider=listOf(LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER).firstOrNull{manager.isProviderEnabled(it)}
            ?:return a.toast("Turn on location to continue.")
        runCatching {
            LocationManagerCompat.getCurrentLocation(manager,provider,null as android.os.CancellationSignal?,androidx.core.content.ContextCompat.getMainExecutor(a)){
                if(it!=null)done(it.latitude,it.longitude) else a.toast("No location fix. Try again.")
            }
        }.onFailure{a.toast("Location unavailable.")}
    }
    fun permission(code:Int,results:IntArray){
        if(code==83)if(results.any{it==0})position?.let{locate(it)} else a.toast("Location permission denied.")
        if(code==84&&results.firstOrNull()==0)camera()
    }
    private fun camera(){
        if(a.checkSelfPermission(Manifest.permission.CAMERA)!=0){a.requestPermissions(arrayOf(Manifest.permission.CAMERA),84);return}
        photo=uri(file("receipt.jpg"))
        runCatching{a.startActivityForResult(Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT,photo)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION),82)}.onFailure{a.toast("No camera available.")}
    }
    fun attach(dt:String,name:String,done:(String)->Unit){
        if(!a.writable)return a.toast("This site is read-only.")
        val id=a.account.identity
        picked={source->
            MainActivity.io.execute {
                val read=runCatching{
                    val resolver=a.contentResolver
                    val filename=resolver.query(source,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())it.getString(0) else null}?:"photo.jpg"
                    val out=ByteArrayOutputStream()
                    requireNotNull(resolver.openInputStream(source)).use{stream->
                        val buffer=ByteArray(16384)
                        while(true){val n=stream.read(buffer);if(n<0)break
                            if(out.size()+n>10*1024*1024)error("File over 10 MB")
                            out.write(buffer,0,n)}
                    }
                    filename to Base64.encodeToString(out.toByteArray(),Base64.NO_WRAP)
                }
                a.runOnUiThread{
                    if(a.isDestroyed||a.account.identity!=id)return@runOnUiThread
                    read.onSuccess{(filename,bytes)->
                        val p=obj("is_private" to 1)
                        if(name.isNotBlank())p.put("doctype",dt).put("docname",name)
                        a.confirm("Upload file?","Send $filename to ${a.site} as a private file."){
                            a.call("upload",obj("params" to p,"filename" to filename,"content" to bytes)){result->
                                val url=(result as? JSONObject)?.optJSONObject("message")?.optString("file_url").orEmpty()
                                if(url.isNotBlank())done(url) else a.toast("The server returned no file.")
                            }
                        }
                    }.onFailure{a.toast("Choose a readable file up to 10 MB.")}
                }
            }
        }
        AlertDialog.Builder(a).setTitle("Add attachment").setItems(arrayOf("Camera","Photos","Files")){_,index->
            if(index==0)camera() else runCatching{a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(if(index==1)"image/*" else "*/*"),81)}.onFailure{a.toast("No file picker available.")}
        }.show()
    }
    fun result(code:Int,status:Int,data:Intent?){
        IntentIntegrator.parseActivityResult(code,status,data)?.let{it.contents?.let{value->scanned?.invoke(value)};scanned=null;return}
        if(status==Activity.RESULT_OK && code in 81..82)(if(code==82)photo else data?.data)?.let{picked?.invoke(it)}
        picked=null;photo=null
    }
    fun download(path:String,params:JSONObject,filename:String){
        a.call("download",obj("path" to path,"params" to params)){data->
            MainActivity.io.execute{
                val saved=runCatching{file(filename).apply{writeBytes(Base64.decode(data.toString(),Base64.DEFAULT))}}
                a.runOnUiThread{
                    saved.onFailure{a.toast("Cannot open file.")}.onSuccess{f->
                        val mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase())?:"application/octet-stream"
                        val u=uri(f)
                        AlertDialog.Builder(a).setTitle(filename).setItems(arrayOf("Open","Share")){_,i->
                            val intent=if(i==0)Intent(Intent.ACTION_VIEW).setDataAndType(u,mime) else Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM,u)
                            runCatching{a.startActivity(Intent.createChooser(intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),filename))}.onFailure{a.toast("No app for this file.")}
                        }.show()
                    }
                }
            }
        }
    }
}
