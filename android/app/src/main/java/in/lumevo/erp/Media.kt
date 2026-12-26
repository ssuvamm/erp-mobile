package `in`.lumevo.erp

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.MimeTypeMap
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.location.LocationManagerCompat
import com.google.zxing.integration.android.IntentIntegrator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

/** Camera, scanner, location, file picking and sharing. */
class Media(private val app: App) {
    private val activity get() = app.activity
    private var scanned: ((String) -> Unit)? = null
    private var located: ((Double, Double) -> Unit)? = null
    private var picked: ((Uri) -> Unit)? = null
    private var photo: Uri? = null
    private var choices by mutableStateOf<Pair<String, List<Option>>?>(null)

    /** A question of this class is on screen. */
    val waiting get() = choices != null

    /** Sheets this class opens itself. Drawn once, above every screen. */
    @Composable
    fun Dialogs() { choices?.let { (title, list) -> OptionSheet(title, list) { choices = null } } }

    private fun file(name: String): File {
        val dir = activity.cacheDir.resolve("shared").apply { mkdirs() }
        return dir.resolve(System.nanoTime().toString() + "-" + name.replace(Regex("[^\\p{L}\\p{N}._-]"), "_").takeLast(120))
    }

    private fun shared(f: File): Uri = FileProvider.getUriForFile(activity, activity.packageName + ".files", f)
    private fun granted(p: String) = activity.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    fun scan(done: (String) -> Unit) {
        scanned = done
        IntentIntegrator(activity).setOrientationLocked(false).setBeepEnabled(false).setPrompt(tr("Point at a barcode or QR code")).initiateScan()
    }

    fun locate(done: (Double, Double) -> Unit) {
        located = done
        if (!granted(Manifest.permission.ACCESS_COARSE_LOCATION)) return activity.requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), LOCATION)
        val manager = activity.getSystemService(LocationManager::class.java)
        val fine = granted(Manifest.permission.ACCESS_FINE_LOCATION)
        val source = listOfNotNull(LocationManager.GPS_PROVIDER.takeIf { fine }, LocationManager.NETWORK_PROVIDER).firstOrNull { manager.isProviderEnabled(it) } ?: return app.say(tr("Turn on location, then try again."))
        try {
            LocationManagerCompat.getCurrentLocation(manager, source, null as android.os.CancellationSignal?, ContextCompat.getMainExecutor(activity)) {
                if (it != null) done(it.latitude, it.longitude) else app.say(tr("Could not find your location. Try again near a window."))
            }
        } catch (_: SecurityException) { app.say(tr("Location is not allowed for this app.")) }
    }

    fun permission(code: Int, results: IntArray) {
        val ok = results.any { it == PackageManager.PERMISSION_GRANTED }
        if (code == LOCATION) if (ok) located?.let { locate(it) } else app.say(tr("Location is needed for this. You can allow it in Android settings."))
        if (code == CAMERA) if (ok) camera() else app.say(tr("The camera is not allowed for this app."))
    }

    private fun camera() {
        if (!granted(Manifest.permission.CAMERA)) return activity.requestPermissions(arrayOf(Manifest.permission.CAMERA), CAMERA)
        photo = shared(file("photo.jpg"))
        launch(Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, photo).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION), PHOTO)
    }

    @Suppress("DEPRECATION")
    private fun launch(intent: Intent, code: Int) { runCatching { activity.startActivityForResult(intent, code) }.onFailure { app.say(tr("No app on this phone can do that.")) } }

    /** Choose a file, upload it privately to the document, and hand back its address. */
    fun attach(dt: String, name: String, done: (String) -> Unit) {
        if (!app.writable) return app.say(tr("This account is read only in the app."))
        picked = { uri -> upload(uri, dt, name, done) }
        fun open(type: String) = launch(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type), FILE)
        choices = tr("Add a file") to listOf(Option(tr("Take a photo"), "camera") { camera() }, Option(tr("Choose a photo"), "image") { open("image/*") }, Option(tr("Choose a file"), "file") { open("*/*") })
    }

    private fun upload(uri: Uri, dt: String, name: String, done: (String) -> Unit) = app.run(app.scope) {
        app.say(tr("Uploading…"))
        val (filename, bytes) = withContext(Dispatchers.IO) { read(uri) }
        val params = obj("is_private" to 1)
        if (name.isNotBlank()) params.put("doctype", dt).put("docname", name)
        val result = app.call("upload", obj("params" to params, "filename" to filename, "content" to Base64.encodeToString(bytes, Base64.NO_WRAP))) as? JSONObject
        val url = result?.optJSONObject("message")?.str("file_url").orEmpty()
        if (url.isBlank()) throw ErpError("server", tr("The server did not keep the file. Try again."))
        app.say(tr("Added {0}", filename))
        done(url)
    }

    private fun read(uri: Uri): Pair<String, ByteArray> {
        val resolver = activity.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "photo.jpg"
        val out = ByteArrayOutputStream()
        val stream = runCatching { resolver.openInputStream(uri) }.getOrNull() ?: throw ErpError("storage", tr("That file could not be read."))
        stream.use { s ->
            val buffer = ByteArray(16384)
            while (true) {
                val n = s.read(buffer)
                if (n < 0) break
                if (out.size() + n > LIMIT) throw ErpError("validation", tr("That file is over 10 MB. Choose a smaller one."))
                out.write(buffer, 0, n)
            }
        }
        return name to out.toByteArray()
    }

    fun result(code: Int, status: Int, data: Intent?) {
        IntentIntegrator.parseActivityResult(code, status, data)?.let { r ->
            val done = scanned
            scanned = null
            r.contents?.let { done?.invoke(it) }
            return
        }
        if (code != PHOTO && code != FILE) return
        val uri = if (code == PHOTO) photo else data?.data
        val done = picked
        picked = null
        photo = null
        if (status == Activity.RESULT_OK && uri != null) done?.invoke(uri)
    }

    /** Open an attachment by its address on the site. */
    fun open(url: String, name: String = "") {
        val file = name.ifBlank { Uri.decode(url.substringAfterLast('/')) }
        when {
            url.startsWith("/files/") || url.startsWith("/private/files/") -> download(url, JSONObject(), file)
            url.startsWith("https://") -> app.external(url)
            else -> app.say(tr("This file is not available."))
        }
    }

    fun download(path: String, params: JSONObject, filename: String) = app.run(app.scope) {
        app.say(tr("Getting {0}…", filename))
        offer(filename, fetch(path, params))
    }

    suspend fun fetch(path: String, params: JSONObject): ByteArray = app.call("download", obj("path" to path, "params" to params)).toString().let { withContext(Dispatchers.IO) { Base64.decode(it, Base64.DEFAULT) } }

    /** Open or share a file that is ready. */
    suspend fun offer(filename: String, bytes: ByteArray) {
        val f = withContext(Dispatchers.IO) { file(filename).apply { writeBytes(bytes) } }
        app.snack.currentSnackbarData?.dismiss()
        val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "application/octet-stream"
        val uri = shared(f)
        fun start(intent: Intent) = runCatching { activity.startActivity(intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }.onFailure { app.say(tr("No app on this phone can open that file.")) }
        choices = filename to listOf(
            Option(tr("Open"), "eye") { start(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)) },
            Option(tr("Share"), "share-2") { start(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).apply { clipData = android.content.ClipData.newRawUri(null, uri) }, filename)) }
        )
    }

    fun shareText(text: String) { activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)) }

    private companion object { const val FILE = 81; const val PHOTO = 82; const val LOCATION = 83; const val CAMERA = 84; const val LIMIT = 10 * 1024 * 1024 }
}
