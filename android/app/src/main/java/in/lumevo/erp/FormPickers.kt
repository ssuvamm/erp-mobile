package `in`.lumevo.erp

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.Base64
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun FormFields.pickDate(kind: String, value: String, done: (String) -> Unit) {
    val date = runCatching { LocalDate.parse(value.take(10)) }.getOrDefault(LocalDate.now())
    val time = runCatching { LocalTime.parse(value.substringAfter(' ').take(8)) }.getOrDefault(LocalTime.now())
    fun chooseTime(prefix: String) {
        TimePickerDialog(a, { _, hour, minute ->
            val result = LocalTime.of(hour, minute).format(DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT))
            done(prefix + result)
        }, time.hour, time.minute, true).show()
    }
    if (kind == "Time") chooseTime("") else DatePickerDialog(a, { _, y, m, d ->
        val chosen = LocalDate.of(y, m + 1, d).toString()
        if (kind == "Datetime") chooseTime("$chosen ") else done(chosen)
    }, date.year, date.monthValue - 1, date.dayOfMonth).show()
}

internal fun FormFields.chooseColor(value: String, done: (String) -> Unit) {
    val panel = stack().apply { setPadding(a.dp(20), a.dp(10), a.dp(20), 0) }
    val color = runCatching { Color.parseColor(value) }.getOrDefault(a.accent)
    val channels = intArrayOf(Color.red(color), Color.green(color), Color.blue(color))
    fun current() = Color.rgb(channels[0], channels[1], channels[2])
    val preview = View(a).apply { setBackgroundColor(color) }
    panel.addView(preview, -1, a.dp(52))
    listOf("Red", "Green", "Blue").forEachIndexed { i, title ->
        panel.caption(title)
        panel.addView(SeekBar(a).apply {
            max = 255
            progress = channels[i]
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, user: Boolean) {
                    channels[i] = progress
                    preview.setBackgroundColor(current())
                }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
        })
    }
    AlertDialog.Builder(a).setTitle("Choose color").setView(panel).setNegativeButton("Cancel", null)
        .setPositiveButton("Apply") { _, _ -> done(String.format(Locale.ROOT, "#%06X", current() and 0xffffff)) }.show()
}

internal fun LinearLayout.signaturePreview(value: String) {
    if (value.length > 2_000_000) return
    val bytes = runCatching { Base64.decode(value.substringAfter(','), Base64.DEFAULT) }.getOrNull() ?: return
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
    if (size.outWidth !in 1..4096 || size.outHeight !in 1..4096) return
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return
    addView(ImageView(context).apply {
        contentDescription = "Signature"
        setImageBitmap(bitmap)
        setBackgroundColor(Color.WHITE)
    }, -1, (130 * resources.displayMetrics.density).toInt())
}

internal fun FormFields.captureSignature(done: (String) -> Unit) {
    val path = Path()
    val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = a.dp(2).toFloat()
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.BLACK
    }
    val pad = object : View(a) {
        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(Color.WHITE)
            canvas.drawPath(path, pen)
        }
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> path.moveTo(event.x, event.y)
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> path.lineTo(event.x, event.y)
            }
            invalidate()
            return true
        }
    }
    val panel = stack()
    panel.addView(pad, -1, a.dp(220))
    panel.action("Start over") { path.reset(); pad.invalidate() }
    AlertDialog.Builder(a).setTitle("Draw signature").setView(panel).setNegativeButton("Cancel", null)
        .setPositiveButton("Use signature") { _, _ ->
            if (!path.isEmpty && pad.width > 0 && pad.height > 0) {
                val bitmap = Bitmap.createBitmap(pad.width, pad.height, Bitmap.Config.ARGB_8888)
                pad.draw(Canvas(bitmap))
                val stream = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
                done("data:image/png;base64," + Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP))
            }
        }.show()
}
