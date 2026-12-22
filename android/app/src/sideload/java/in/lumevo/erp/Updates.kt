package `in`.lumevo.erp

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import java.util.WeakHashMap
import javax.net.ssl.HttpsURLConnection
import kotlin.concurrent.thread

private const val DAY = 86_400_000L
private val checking = WeakHashMap<MainActivity, Unit>() // Main thread only.

fun MainActivity.checkUpdates(manual: Boolean = false) {
    if (BuildConfig.UPDATE_KEY.isBlank() || BuildConfig.UPDATE_URL.isBlank()) {
        if (manual) toast("This build has no update channel.")
        return
    }
    if (checking.put(this, Unit) != null) {
        if (manual) toast("An update check is already open.")
        return
    }
    UpdateCheck(this).start(manual)
}

private class UpdateCheck(private val app: MainActivity) {
    private val prefs = app.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private var dialog: AlertDialog? = null
    private var apk: File? = null

    private fun verified(body: String, signature: String): JSONObject {
        val data = app.local("verify", obj(
            "body" to body, "signature" to signature, "key" to BuildConfig.UPDATE_KEY
        ))
        require(data.getLong("version_code") in 1L..2_100_000_000L)
        require(data.getLong("size") > 0 && data.getString("sha256").matches(Regex("[0-9a-f]{64}")))
        return data
    }

    /** After an update, once: what changed. The notes were kept when the update was offered. */
    private fun welcome() {
        val notes = prefs.getString("notes", null) ?: return
        if (prefs.getLong("notesFor", 0) > BuildConfig.VERSION_CODE) return
        prefs.edit().remove("notes").remove("notesFor").apply()
        AlertDialog.Builder(app).setTitle("ERP Mobile is now ${BuildConfig.VERSION_NAME}").setMessage("What’s new\n$notes").setPositiveButton("OK", null).show()
    }

    fun start(manual: Boolean) {
        welcome()
        // Enforce a previously verified minimum immediately, including on offline restarts.
        val saved = prefs.getString("body", null)?.let {
            runCatching { verified(it, prefs.getString("signature", null).orEmpty()) }.getOrNull()
        }
        if (saved != null && required(saved)) {
            show(saved)
            return
        }
        if (!manual && System.currentTimeMillis() - prefs.getLong("last", 0) in 0L until DAY) {
            checking.remove(app)
            return
        }
        if (manual) app.toast("Checking for updates…")
        fetch(manual)
    }

    private fun required(data: JSONObject) = BuildConfig.VERSION_CODE.toLong() <
        minOf(data.getLong("version_code"), data.getLong("min_version_code"))

    private fun fetch(manual: Boolean) {
        val current = dialog
        current?.busy("Checking for updates…")
        thread(name = "update-check") {
            val result = runCatching {
                val url = BuildConfig.UPDATE_URL
                val body = readText(url, 65536)
                val signature = readText("$url.sig", 256)
                val data = verified(body, signature)
                // An older, still signed release cannot lift an existing minimum.
                require(data.getLong("version_code") >= prefs.getLong("requiredRelease", 0))
                val edit = prefs.edit().putLong("last", System.currentTimeMillis())
                if (required(data)) {
                    edit.putString("body", body).putString("signature", signature)
                        .putLong("requiredRelease", data.getLong("version_code"))
                } else {
                    edit.remove("body").remove("signature").remove("requiredRelease")
                }
                edit.commit()
                data
            }
            app.runOnUiThread {
                if (app.isFinishing || app.isDestroyed || current?.isShowing == false) return@runOnUiThread
                val data = result.getOrNull()
                if (data == null) {
                    if (manual) app.toast("Could not retrieve and verify the update. Try again later.")
                    if (current == null) checking.remove(app) else current.ready()
                } else if (data.getLong("version_code") <= BuildConfig.VERSION_CODE) {
                    current?.dismiss()
                    checking.remove(app)
                    if (manual) app.toast("ERP Mobile is up to date.")
                } else {
                    show(data)
                }
            }
        }
    }

    private fun show(data: JSONObject) {
        val mandatory = required(data)
        val version = data.getString("version_name")
        val notes = data.getString("notes").ifBlank { "No release notes provided." }
        prefs.edit().putString("notes", notes).putLong("notesFor", data.getLong("version_code")).apply()
        val introduction = if (mandatory) "Update to continue using ERP Mobile." else "An update is available."
        val message = "$introduction\n\nWhat’s new\n$notes"
        val builder = AlertDialog.Builder(app)
            .setTitle("ERP Mobile $version")
            .setMessage(message)
            .setCancelable(!mandatory)
            .setPositiveButton("Download", null)
            .setNegativeButton(if (mandatory) "Exit" else "Later") { _, _ ->
                if (mandatory) app.finish()
            }
        if (mandatory) builder.setNeutralButton("Check again", null)
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        apk = null
        val prompt = builder.show()
        dialog = prompt
        prompt.setOnDismissListener { checking.remove(app) }
        if (mandatory) prompt.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { fetch(true) }
        prompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val file = apk
            when {
                file == null || !file.exists() -> {
                    prompt.busy("Verifying…")
                    prompt.setMessage("Downloading and verifying the update…\n\n$message")
                    thread(name = "update-download") {
                        val downloaded = runCatching { app.downloadUpdate(data) }.getOrNull()
                        app.runOnUiThread {
                            if (!prompt.isShowing || app.isDestroyed || app.isFinishing) return@runOnUiThread
                            apk = downloaded
                            prompt.setMessage(if (downloaded == null)
                                "Download or verification failed. Check your connection and storage, then retry.\n\n$message"
                            else "Verified. Choose Install to open the Android installer.\n\n$message")
                            prompt.ready()
                        }
                    }
                }
                !app.packageManager.canRequestPackageInstalls() -> {
                    prompt.setMessage("Allow installs from ERP Mobile, then return and tap Install again.")
                    launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")))
                }
                else -> {
                    val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
                    launch(Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    })
                }
            }
        }
    }

    private fun launch(intent: Intent) {
        try {
            app.startActivity(intent)
        } catch (_: RuntimeException) {
            app.toast("This device cannot open the installer or its settings.")
        }
    }

    private fun AlertDialog.busy(status: String) {
        getButton(AlertDialog.BUTTON_POSITIVE).apply { text = status; isEnabled = false }
        getButton(AlertDialog.BUTTON_NEUTRAL)?.isEnabled = false
    }

    private fun AlertDialog.ready() {
        getButton(AlertDialog.BUTTON_POSITIVE).apply {
            text = if (apk == null) "Download" else "Install"
            isEnabled = true
        }
        getButton(AlertDialog.BUTTON_NEUTRAL)?.isEnabled = true
    }
}

private fun <T> https(address: String, read: (InputStream) -> T): T {
    var url = URL(address)
    repeat(6) {
        require(url.protocol == "https" && url.host.isNotBlank() && url.userInfo == null)
        val connection = url.openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15000
            connection.readTimeout = 30000
            connection.useCaches = false
            connection.setRequestProperty("Accept-Encoding", "identity")
            when (connection.responseCode) {
                200 -> return connection.inputStream.use(read)
                301, 302, 303, 307, 308 -> url = URL(url, requireNotNull(connection.getHeaderField("Location")))
                else -> error("Update unavailable")
            }
        } finally {
            connection.disconnect()
        }
    }
    error("Too many redirects")
}

private fun readText(url: String, limit: Int): String = https(url) { input ->
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(4096)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        require(output.size() + count <= limit)
        output.write(buffer, 0, count)
    }
    output.toByteArray().decodeToString(throwOnInvalidSequence = true)
}

@Suppress("DEPRECATION")
private fun MainActivity.downloadUpdate(data: JSONObject): File {
    val folder = File(cacheDir, "shared/updates").apply { mkdirs() }
    folder.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > DAY }?.forEach { it.delete() }
    val file = File.createTempFile("update-", ".apk", folder)
    try {
        val size = data.getLong("size")
        val digest = MessageDigest.getInstance("SHA-256")
        https(data.getString("apk_url")) { input ->
            file.outputStream().use { output ->
                val buffer = ByteArray(65536)
                var received = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    received += count
                    require(received <= size)
                    digest.update(buffer, 0, count)
                    output.write(buffer, 0, count)
                }
                require(received == size)
            }
        }
        require(digest.digest().joinToString("") { "%02x".format(it) } == data.getString("sha256"))
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
                    else PackageManager.GET_SIGNATURES
        val archive = requireNotNull(packageManager.getPackageArchiveInfo(file.path, flags))
        require(archive.packageName == packageName)
        val code = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
        require(code == data.getLong("version_code") && code > BuildConfig.VERSION_CODE)
        require(archive.versionName == data.getString("version_name"))
        val installed = packageManager.getPackageInfo(packageName, flags)
        fun PackageInfo.signers() = if (Build.VERSION.SDK_INT >= 28)
            signingInfo?.apkContentsSigners?.toSet() else signatures?.toSet()
        val expected = installed.signers()
        require(!expected.isNullOrEmpty() && archive.signers() == expected)
        return file
    } catch (error: Exception) {
        file.delete()
        throw error
    }
}
