package `in`.lumevo.erp

import android.content.Context
import android.os.Build
import java.io.File

/** Notes where the app crashed, on this phone only. Nothing is sent unless its owner shares it. */
object Crash {
    private fun file(c: Context) = File(c.noBackupFilesDir, "crash.txt")
    private var watching = false

    /** Whether the last run ended in a crash that has not been reported here yet. */
    fun watch(c: Context): Boolean {
        val app = c.applicationContext
        val fresh = !watching && file(app).exists() && System.currentTimeMillis() - file(app).lastModified() < 60_000
        if (!watching) {
            watching = true
            val next = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, e ->
                runCatching { file(app).writeText(describe(e)) }
                next?.uncaughtException(thread, e)
            }
        }
        return fresh
    }

    /** Kinds and places only. Messages can quote business data. */
    private fun describe(e: Throwable): String {
        val chain = generateSequence(e) { it.cause }.take(5)
        return "ERP Mobile ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}\n" +
            chain.joinToString("\n") { t -> t.javaClass.name + "\n" + t.stackTrace.take(30).joinToString("\n") { "  at $it" } }
    }

    fun read(c: Context): String = runCatching { file(c.applicationContext).readText() }.getOrDefault("")
    fun forget(c: Context) { file(c.applicationContext).delete() }
}
