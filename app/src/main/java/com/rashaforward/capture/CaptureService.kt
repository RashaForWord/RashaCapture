package com.rashaforward.capture

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.os.PowerManager
import android.provider.MediaStore
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class CaptureService : AccessibilityService() {
    companion object {
        val dump = StringBuilder()
        @Volatile var instance: CaptureService? = null
        val log = ArrayDeque<String>()
        @Volatile var status: String = "idle"
            set(v) {
                field = v
                synchronized(log) {
                    log.addLast(java.text.SimpleDateFormat("HH:mm:ss").format(java.util.Date()) + " " + v)
                    while (log.size > 8) log.removeFirst()
                }
            }
    }

    private val DEFAULT_MSG = "سعر سلتك {price} فرنك جيبوتي. السعر لقطعة واحدة من كل صنف، وإن أردتِ أكثر من قطعة فأخبريني بالكمية. هل أطلبها لك؟"
    private val DEFAULT_MSG_UPDATE = "تم تحديث سلتك، والسعر الجديد {price} فرنك جيبوتي. السعر لقطعة واحدة من كل صنف. هل أطلبها لك؟"
    private val MSG_SAME = "سلتك كما هي، وسعرها {price} فرنك جيبوتي. هل أطلبها لك؟"
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Executors.newSingleThreadExecutor()

    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() { instance = null; super.onDestroy() }

    // Jobs are serialized by the single-thread executor, so several WhatsApp links queue up safely.
    fun startJob(link: String, customer: String = "manual", reply: android.app.Notification.Action? = null) {
        worker.execute {
            runCatching { run(link, customer, reply) }.onFailure { status = "error: ${it.message}" }
            if (status.startsWith("error")) { ChatLog.mark(this, customer, "لم يُقرأ"); Apology.send(this, customer, reply, "تعذرت قراءة الرابط") }
            if (status.startsWith("error"))
                Notifier.post(this, "تعذرت قراءة رابط: $customer", "لم يُقرأ الرابط تلقائيا (ربما صنف واحد أو رابط غير سلة). يحتاج معالجة يدوية.\n$status")
        }
    }

    // ---- SKU probe: with a Shein product page open, find the "تفصيل أكثر" sheet and read the SKU from the screen's text nodes ----
    private val skuRe = Regex("[A-Za-z]{1,3}\\d{12,}")

    @Volatile private var nodeCount = 0

    private fun allTexts(): List<String> {
        val out = ArrayList<String>()
        val r = rootInActiveWindow ?: return out
        fun walk(n: AccessibilityNodeInfo?, d: Int) {
            if (n == null || d > 40) return
            n.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
            n.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add("cd:$it") }
            for (i in 0 until n.childCount) walk(n.getChild(i), d + 1)
        }
        try { walk(r, 0) } finally { r.recycle() }
        return out
    }

    fun probeSku() {
        worker.execute {
            runCatching {
                Thread.sleep(8000)   // time to switch to the Shein product page
                status = "probe: front=${frontPkg()}"
                var found = false
                for (i in 0 until 8) {
                    val t = allTexts()
                    if (t.any { skuRe.containsMatchIn(it) }) { found = true; break }
                    if (!clickText(listOf("تفصيل أكثر", "تفاصيل أكثر", "المزيد من التفاصيل"))) swipe()
                    Thread.sleep(1500)
                }
                val t = allTexts()
                val sku = t.firstNotNullOfOrNull { skuRe.find(it)?.value }
                status = "probe: SKU=$sku found=$found texts=${t.size}"
                Notifier.post(this, "اختبار SKU", "SKU=$sku\n" + t.take(45).joinToString(" | ").take(900))
                performGlobalAction(GLOBAL_ACTION_BACK)
            }.onFailure { status = "probe error: ${it.message}" }
        }
    }

    @Suppress("DEPRECATION")
    private fun wake(): PowerManager.WakeLock? = try {
        (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "rasha:capture"
        ).also { it.acquire(240_000) }
    } catch (e: Exception) { null }

    private fun run(link: String, customer: String, reply: android.app.Notification.Action?) {
        val job = System.currentTimeMillis().toString()
        val wl = wake()
        keepScreenOn(true)
        try { capture(job, link, customer, reply) } finally {
            keepScreenOn(false)
            try { if (wl?.isHeld == true) wl.release() } catch (e: Exception) {}
            performGlobalAction(GLOBAL_ACTION_HOME)
        }
    }

    private fun capture(job: String, link: String, customer: String, reply: android.app.Notification.Action?) {
        status = "opening"
        failed = false
        // Explicit component: skips the chooser between the original Shein and the Xiaomi dual-app clone.
        val open = Intent(Intent.ACTION_VIEW, Uri.parse(link)).apply {
            setPackage("com.zzkko"); addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        packageManager.queryIntentActivities(open, 0).firstOrNull()?.let {
            open.setClassName(it.activityInfo.packageName, it.activityInfo.name)
        }
        startActivity(open)
        // first frame: wait until the cart is on screen (not white) and has stopped changing
        var prev: Bitmap? = null
        val t0 = System.currentTimeMillis()
        var lastPkg = ""
        while (System.currentTimeMillis() - t0 < 60000 && prev == null) {
            Thread.sleep(1000)
            val pkg = frontPkg()
            if ((pkg ?: "null") != lastPkg) { lastPkg = pkg ?: "null"; status = "front=$lastPkg" }
            val elapsed = System.currentTimeMillis() - t0
            if (pkg != null && pkg != "com.zzkko" && !pkg.contains("whatsapp") && pkg != packageName) {
                // Probably the "open with" chooser (original Shein vs dual-app copy): pick the first Shein entry.
                if (clickText(listOf("مرة واحدة", "Just once"))) { status = "chooser: just once"; continue }
                if (clickText(listOf("SHEIN"))) { status = "chooser: picked first SHEIN"; continue }
            }
            if (pkg == "com.zzkko" || (pkg == null && elapsed > 20000)) {
                val b = settle(6000)
                if (b != null && looksLikeCart(b)) prev = b
            }
        }
        if (prev == null) { status = "error: cart did not load"; return }
        // A coupon pop-up can dim the page when the link opens: close it by tapping blank space, then re-read the page.
        var first: Bitmap = prev!!
        for (i in 0 until 2) {
            if (!dimmed(first)) break
            status = "popup: dismissing"
            tapBlank(); Thread.sleep(1200)
            settle(3000)?.let { first = it }
        }
        prev = first
        var atEnd = false   // never trust end markers on the first frame; a no-change swipe ends tiny carts
        var n = 1
        upload(job, n, prev)
        if (failed) return
        var reason = "limit"
        while (!atEnd && n < 40) {
            swipe()
            val cur = settle(3500) ?: break
            if (sig(cur) == sig(prev!!)) { reason = "nochange"; break }   // screen did not move: list ended
            atEnd = cartEnds(cur)
            n++; upload(job, n, cur); prev = cur
            if (failed) return
            status = "captured $n"
        }
        if (atEnd) reason = "end-detected"
        val meta = JSONObject().put("job", job).put("customer", customer).put("link", link)
            .put("shots", n).put("end", reason).put("at", System.currentTimeMillis())
        Uploader.put(this, "$job/meta.json", meta.toString().toByteArray(), "application/json")
        status = "done job=$job shots=$n end=$reason"
        nodeCount = try {
            // only the buttons above the "you may also like" header belong to the cart; the grid below has its own
            var n = 0
            for (t in allTexts()) {
                if (t.contains("ربما يعجبك هذا أيضا") || t.contains("You may also like", true)) break
                if (t == "cd:أضف إلى السلة" || t == "cd:ADD TO CART") n++
            }
            n
        } catch (e: Exception) { 0 }
        // diagnostics: does the bottom bar (payment button and total) exist as readable nodes?
        try {
            val bar = allTexts().filter { it.contains("الدفع") || it.contains("Checkout", true) || Regex("""^\$?\s?\d+([.,]\d{2})?\$?$""").matches(it) || it.startsWith("\$") }.take(8)
            status = "bar-nodes: " + bar.joinToString(" | ").take(200)
        } catch (e: Exception) { status = "bar-nodes error" }
        performGlobalAction(GLOBAL_ACTION_HOME)   // leave Shein now; pricing takes up to a minute
        val out = Uploader.price(this, job, nodeCount)
        status = out.line
        deliver(customer, reply, out, link)
    }

    // Sends the price to the customer (clean carts) or raises a notification (carts to review / failed sends).
    private fun deliver(customer: String, reply: android.app.Notification.Action?, out: PriceOut, link: String) {
        val price = java.text.NumberFormat.getInstance(java.util.Locale.US).format(out.djf)
        if (!out.ok) {
            Notifier.post(this, "سلة تحتاج مراجعة: $customer", "لم يُرسل رد. السعر المحسوب: $price فرنك\nالسبب: ${out.reasons.ifEmpty { out.line }}")
            status = "review: $customer"
            if (out.djf == 0 && out.reasons.isEmpty()) {   // technical failure: no price at all
                ChatLog.mark(this, customer, "لم يُقرأ"); Apology.send(this, customer, reply, "خطأ تقني")
            } else {
                ChatLog.mark(this, customer, "مراجعة"); if (out.djf > 0) ChatLog.price(this, customer, out.djf, out.count)
                ChatLog.note(this, customer, "تحتاج مراجعتك: ${Apology.reasonsAr(out.reasons)}. لم يُرسل لها رد")
            }
            return
        }
        if (reply == null) {
            Notifier.post(this, "سعر جاهز: $customer", "$price فرنك. لا يوجد إشعار رد، أرسل يدويا.")
            return
        }
        val pr = Uploader.prefs(this)
        val lastKey = "last_${ChatLog.today()}_$customer"
        val prevDjf = if (pr.contains(lastKey)) pr.getInt(lastKey, -1) else -1   // earlier price today, if any
        pr.edit().putInt(lastKey, out.djf).apply()
        fun usd(x: Double) = String.format(java.util.Locale.US, "%.2f", x)
        val card = buildString {
            append("RashaForward\n")
            append("عدد القطع: ${out.count}\n")
            if (out.offersUsd > 0.004) {
                append("الإجمالي: $${usd(out.retailUsd)}\n")
                append("العروض: $${usd(out.offersUsd)}\n")
            }
            append("المجموع: $${usd(out.totalUsd)}\n")
            append("──────────\n")
            append("× 178\n")
            append("*السعر النهائي: $price فرنك*")
        }
        val tpl = when {
            prevDjf < 0 -> card
            prevDjf == out.djf -> "سلتك كما هي.\n$card"
            else -> "تم تحديث سلتك.\n$card"
        }
        val wait = (20_000..60_000).random().toLong()   // human-like pause before every reply
        status = "price ready for $customer, sending in ${wait / 1000}s"
        val ctx = this
        // keep the CPU awake during the pause: without this the phone sleeps and the reply waits until someone wakes it
        val wl = try {
            (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "rasha:send")
                .also { it.acquire(wait + 60_000) }
        } catch (e: Exception) { null }
        Thread {
            try { Thread.sleep(wait) } catch (e: InterruptedException) {}
            val err = Notifier.reply(ctx, reply, tpl)
            if (err == null) { status = "SENT $price to $customer"; ChatLog.mark(ctx, customer, "سعر أُرسل"); ChatLog.price(ctx, customer, out.djf, out.count); Bookings.offer(ctx, customer, link, out.djf, out.count, out.job); FollowUp.start(ctx, customer) }
            else {
                status = "send failed: $err"; ChatLog.mark(ctx, customer, "فشل الإرسال")
                Notifier.post(ctx, "لم يصل الرد: $customer", "السعر $price فرنك. أرسله يدويا.")
            }
            try { if (wl?.isHeld == true) wl.release() } catch (e: Exception) {}
        }.start()
    }

    // Takes shots until two consecutive ones are identical (scrolling and image loading finished).
    private fun settle(maxMs: Long): Bitmap? {
        val t0 = System.currentTimeMillis()
        var prev: Bitmap? = null
        while (System.currentTimeMillis() - t0 < maxMs) {
            val cur = shot()
            if (cur != null && !mostlyWhite(cur)) {
                if (prev != null && sig(cur) == sig(prev)) return cur
                prev = cur
            }
            Thread.sleep(300)
        }
        return prev
    }

    // The shared cart lists items with a photo column at the right edge; splash and loading screens do not.
    private fun looksLikeCart(b: Bitmap): Boolean {
        var non = 0; var total = 0
        var y = (b.height * 0.18).toInt()
        while (y < b.height * 0.82) {
            var x = (b.width * 0.80).toInt()
            while (x < b.width * 0.95) {
                val c = b.getPixel(x, y); total++
                if (!((c shr 16 and 255) > 235 && (c shr 8 and 255) > 235 && (c and 255) > 235)) non++
                x += 8
            }
            y += 8
        }
        return total > 0 && non > total * 0.30
    }

    private var overlay: android.view.View? = null
    // A 1px accessibility overlay with KEEP_SCREEN_ON stops the screen from timing out mid-job.
    private fun keepScreenOn(on: Boolean) {
        val latch = CountDownLatch(1)
        android.os.Handler(mainLooper).post {
            try {
                val wm = getSystemService(WINDOW_SERVICE) as android.view.WindowManager
                if (on && overlay == null) {
                    val lp = android.view.WindowManager.LayoutParams(1, 1,
                        android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                            android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                        android.graphics.PixelFormat.TRANSLUCENT)
                    val v = android.view.View(this)
                    wm.addView(v, lp); overlay = v
                } else if (!on) {
                    overlay?.let { wm.removeView(it) }; overlay = null
                }
            } catch (e: Exception) {}
            latch.countDown()
        }
        latch.await(2, TimeUnit.SECONDS)
    }

    private fun frontPkg(): String? {
        val r = rootInActiveWindow ?: return null
        return try { r.packageName?.toString() } finally { r.recycle() }
    }

    private fun clickText(texts: List<String>): Boolean {
        val r = rootInActiveWindow ?: return false
        try {
            for (t in texts) for (n in r.findAccessibilityNodeInfosByText(t).orEmpty()) {
                var c: AccessibilityNodeInfo? = n
                while (c != null && !c.isClickable) c = c.parent
                if (c != null && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            }
        } finally { r.recycle() }
        return false
    }

    private fun cartEnds(b: Bitmap): Boolean = endMarker() || gridAtBottom(b) || greenEnd(b)

    private fun isGreen(c: Int): Boolean {
        val r = c shr 16 and 255; val g = c shr 8 and 255; val bl = c and 255
        return g > 95 && g > r + 40 && g > bl + 20
    }

    // The "Security & Privacy" card has a green title and a green lock icon on the same row.
    // Product photos sit at x > 77%, so the title zone (55%-78%) holds only text on a cart row.
    private fun greenEnd(b: Bitmap): Boolean {
        val w = b.width; val h = b.height
        var title = 0
        var y = (h * 0.20).toInt()
        while (y < h * 0.88) {
            var x = (w * 0.55).toInt()
            while (x < w * 0.78) { if (isGreen(b.getPixel(x, y))) title++; x += 3 }
            y += 3
        }
        if (title >= 80) return true
        // fallback: a small compact green blob at the right edge = the lock icon
        var cnt = 0; var minX = w; var maxX = 0; var minY = h; var maxY = 0
        y = (h * 0.20).toInt()
        while (y < h * 0.88) {
            var x = (w * 0.90).toInt()
            while (x < w * 0.98) {
                if (isGreen(b.getPixel(x, y))) { cnt++; if (x < minX) minX = x; if (x > maxX) maxX = x; if (y < minY) minY = y; if (y > maxY) maxY = y }
                x += 2
            }
            y += 2
        }
        return cnt >= 150 && (maxX - minX) >= w * 0.03 && (maxX - minX) <= w * 0.06 && (maxY - minY) <= h * 0.04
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
    private fun gridAtBottom(b: Bitmap): Boolean = gridBand(b, 0.45, 0.85) || gridBand(b, 0.68, 0.85)

    private fun gridBand(b: Bitmap, from: Double, to: Double): Boolean {
        fun nonWhite(x: Int, y: Int): Boolean {
            val c = b.getPixel(x, y)
            return !((c shr 16 and 255) > 235 && (c shr 8 and 255) > 235 && (c and 255) > 235)
        }
        var left = 0; var right = 0; var total = 0
        for (i in 0 until 60) {
            val y = (b.height * (from + (to - from) * i / 60)).toInt()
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

    // A modal pop-up turns the white page grey: average brightness of the left margin drops far below white.
    private fun dimmed(b: Bitmap): Boolean {
        var sum = 0L; var n = 0
        var y = (b.height * 0.20).toInt()
        while (y < b.height * 0.80) {
            var x = (b.width * 0.01).toInt()
            while (x < b.width * 0.04) {
                val c = b.getPixel(x, y)
                sum += ((c shr 16 and 255) + (c shr 8 and 255) + (c and 255)) / 3; n++
                x += 3
            }
            y += 12
        }
        return n > 0 && sum / n < 160
    }

    // Tap on plain space under the black "add all" button: dismisses a pop-up, does nothing on the bare page.
    private fun tapBlank() {
        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        val p = Path().apply { moveTo(w * 0.5f, h * 0.925f) }
        val latch = CountDownLatch(1)
        dispatchGesture(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 60)).build(),
            object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { latch.countDown() }
                override fun onCancelled(g: GestureDescription?) { latch.countDown() }
            }, null)
        latch.await(3, TimeUnit.SECONDS)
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
        try {
            if (n == 1) dump.setLength(0)
            dump.append("--- shot $n\n")
            allTexts().forEach { dump.append(it.replace("\n", " ").take(160)).append('\n') }
        } catch (e: Exception) {}
        val bos = ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.PNG, 100, bos)
        val png = bos.toByteArray()
        saveToGallery(job, n, png)
        val ok = Uploader.put(this, "$job/${n.toString().padStart(2, '0')}.png", png)
        if (!ok) { failed = true; status = "upload failed at $n: ${Uploader.lastError}" }
    }
}
