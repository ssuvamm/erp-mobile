package `in`.lumevo.erp

import android.content.Intent
import android.graphics.Bitmap
import android.view.PixelCopy
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Pictures of the app's own window, taken from inside it, with sample data. Nothing else on the phone is in them. */
class LookTest {
    @Test fun pictures() {
        val tools = InstrumentationRegistry.getInstrumentation()
        val mode = InstrumentationRegistry.getArguments().getString("look")
        assumeTrue(mode != null)
        val a = tools.startActivitySync(Intent(tools.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        fun ui(b: () -> Unit) = tools.runOnMainSync(b)
        ui { a.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); a.app.openSample(); a.app.chooseShade(if (mode == "dark") Shade.Dark else Shade.Light); a.app.chooseText(if (mode == "large") TextSize.Largest else TextSize.Normal) }
        val dir = tools.targetContext.cacheDir.resolve("look").apply { mkdirs() }
        fun snap(name: String) {
            Thread.sleep(2500)
            val v = a.window.decorView
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            val gate = java.util.concurrent.CountDownLatch(1)
            check(v.isAttachedToWindow && v.width > 0) { "No window" }; PixelCopy.request(a.window, b, { gate.countDown() }, android.os.Handler(android.os.Looper.getMainLooper()))
            gate.await(5, java.util.concurrent.TimeUnit.SECONDS)
            dir.resolve("$name-$mode.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        fun at(name: String, s: Screen, then: () -> Unit = {}) { ui { a.app.go(s) }; Thread.sleep(1500); ui(then); snap(name); ui { a.app.back() } }
        snap("home")
        at("module", Screen.Module("Selling"))
        at("list", Screen.Listing("Sales Order"))
        at("report", Screen.Report("Sales Analytics"))
        at("edit", Screen.Doc("Sales Order", "SO-26-0148")) { a.app.stack.last().form?.editing = true }
        at("document", Screen.Doc("Sales Order", "SO-26-0147"))
        at("job", Screen.Doc("Job Card", "JC-26-0091"))
        ui { a.app.stockItem = "LENS-A" }; at("stock", Screen.Tool("stock"))
        ui { a.app.chooseShade(Shade.Phone); a.app.chooseText(TextSize.Normal); a.finish() }
    }
}
