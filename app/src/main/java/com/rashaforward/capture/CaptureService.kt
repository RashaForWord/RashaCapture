package com.rashaforward.capture

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class CaptureService : AccessibilityService() {
    companion object {
        @Volatile var instance: CaptureService? = null
        @Volatile var status: String = "idle"
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Executors.newSingleThreadExecutor()

    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() { instance = null; super.onDestroy() }

    fun startJob(link: String) {
        worker.execute { runCatching { run(link) }.onFailure { status = "error: ${it.message}" } }
    }

    private fun run(link: String) {
        val job = System.currentTimeMillis().toString()
        status = "opening"
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).apply {
            setPackage("com.zzkko"); addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
        // smart wait: until screen is not blank/white (max 45s)
        var first: Bitmap? = null
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < 45000) {
            Thread.sleep(2000)
            val b = shot() ?: continue
            if (!mostlyWhite(b)) { first = b; break }
        }
        if (first == null) { status = "error: cart did not load"; return }
        Thread.sleep(1500)
        var prev: Bitmap = first
        for (i in 0 until 6) {
            val b = shot() ?: continue
            if (!mostlyWhite(b)) { prev = b; break }
            Thread.sleep(1500)
        }
        var atEnd = endMarker() || gridAtBottom(prev)
        var n = 1
        failed = false
        upload(job, n, prev)
        if (failed) return
        while (!atEnd && n < 40) {
            swipe(); Thread.sleep(2000)
            val cur = shot() ?: break
            atEnd = endMarker() || gridAtBottom(cur)
            if (sig(cur) == sig(prev)) break   // screen did not change
            n++; upload(job, n, cur); prev = cur
            if (failed) return
            status = "captured $n"
        }
        status = "done job=$job shots=$n end=${if (atEnd) "marker" else "nochange/limit"}"
    }

    // true when the screen shows the end of the cart list: "Security & Privacy" or "You may also like"
    private fun endMarker(): Boolean {
        val root = rootInActiveWindow ?: return false
        val keys = listOf("ربما يعجبك", "الأمان والخصوصية", "You may also like", "Security & Privacy")
        return try {
            keys.any { k -> root.findAccessibilityNodeInfosByText(k).orEmpty().any { it.isVisibleToUser } }
        } finally { root.recycle() }
    }

    // "You may also like" = a grid of two big photos side by side. In the cart list the left side is plain white.
    private fun gridAtBottom(b: Bitmap): Boolean {
        fun nonWhite(x: Int, y: Int): Boolean {
            val c = b.getPixel(x, y)
            return !((c shr 16 and 255) > 235 && (c shr 8 and 255) > 235 && (c and 255) > 235)
        }
        var left = 0; var right = 0; var total = 0
        for (i in 0 until 60) {
            val y = (b.height * (0.45 + 0.40 * i / 60)).toInt()
            total++
            if (nonWhite((b.width * 0.25).toInt(), y)) left++
            if (nonWhite((b.width * 0.75).toInt(), y)) right++
        }
        return left > total * 0.5 && right > total * 0.5
    }

    private fun shot(): Bitmap? {
        var out: Bitmap? = null
        val latch = CountDownLatch(1)
        takeScreenshot(Display.DEFAULT_DISPLAY, main, object : TakeScreenshotCallback {
            override fun onSuccess(r: ScreenshotResult) {
                val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                out = hw?.copy(Bitmap.Config.ARGB_8888, false)
                r.hardwareBuffer.close(); latch.countDown()
            }
            override fun onFailure(code: Int) { latch.countDown() }
        })
        latch.await(10, TimeUnit.SECONDS)
        return out
    }

    private fun swipe() {
        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        val p = Path().apply { moveTo(w / 2f, h * 0.82f); lineTo(w / 2f, h * 0.15f) }
        val latch = CountDownLatch(1)
        dispatchGesture(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 900)).build(),
            object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { latch.countDown() }
                override fun onCancelled(g: GestureDescription?) { latch.countDown() }
            }, null)
        latch.await(5, TimeUnit.SECONDS)
    }

    private fun mostlyWhite(b: Bitmap): Boolean {
        var white = 0; var total = 0
        for (y in 0 until 40) for (x in 0 until 20) {
            val c = b.getPixel(x * b.width / 20, (b.height * 0.15 + y * b.height * 0.7 / 40).toInt())
            total++
            if ((c shr 16 and 255) > 235 && (c shr 8 and 255) > 235 && (c and 255) > 235) white++
        }
        return white > total * 0.97
    }

    // signature of the content area (ignores the status bar / notification banner)
    private fun sig(b: Bitmap): Long {
        var h = 1125899906842597L
        for (y in 0 until 48) for (x in 0 until 24) {
            val c = b.getPixel(x * b.width / 24, (b.height * 0.2 + y * b.height * 0.7 / 48).toInt())
            h = 31 * h + ((c shr 20) and 15) * 16 + ((c shr 12) and 15)
        }
        return h
    }

    private fun saveToGallery(job: String, n: Int, png: ByteArray) {
        try {
            val v = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "${job}_${n.toString().padStart(2, '0')}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/RashaCapture")
            }
            val u = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: return
            contentResolver.openOutputStream(u)?.use { it.write(png) }
        } catch (e: Exception) {}
    }

    private var failed = false
    private fun upload(job: String, n: Int, b: Bitmap) {
        val bos = ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.PNG, 100, bos)
        val png = bos.toByteArray()
        saveToGallery(job, n, png)
        val ok = Uploader.put(this, "$job/${n.toString().padStart(2, '0')}.png", png)
        if (!ok) { failed = true; status = "upload failed at $n: ${Uploader.lastError}" }
    }
}
