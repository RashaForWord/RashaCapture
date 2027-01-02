package com.rashaforward.capture

import android.app.Notification
import android.content.Context
import android.os.PowerManager
import org.json.JSONArray
import org.json.JSONObject

/** Offers (priced carts waiting for a yes), bookings (after a yes) and the list of guaranteed customers. */
object Bookings {
    private const val OFFERS = "offers"
    private const val LIST = "bookings"
    private const val GUAR = "guaranteed"
    private const val OFFER_TTL = 24 * 3600_000L

    @Synchronized fun offer(c: Context, name: String, link: String, djf: Int, count: Int, job: String = "") {
        val p = Uploader.prefs(c)
        val o = JSONObject(p.getString(OFFERS, "{}") ?: "{}")
        o.put(name, JSONObject().put("link", link).put("djf", djf).put("cnt", count).put("job", job).put("t", System.currentTimeMillis()))
        p.edit().putString(OFFERS, o.toString()).apply()
    }

    @Synchronized fun offerOf(c: Context, name: String): JSONObject? {
        val o = JSONObject(Uploader.prefs(c).getString(OFFERS, "{}") ?: "{}")
        val x: JSONObject = o.optJSONObject(name) ?: return null
        return if (System.currentTimeMillis() - x.optLong("t") < OFFER_TTL) x else null
    }

    @Synchronized private fun dropOffer(c: Context, name: String) {
        val p = Uploader.prefs(c)
        val o = JSONObject(p.getString(OFFERS, "{}") ?: "{}")
        o.remove(name)
        p.edit().putString(OFFERS, o.toString()).apply()
    }

    fun isGuaranteed(c: Context, name: String): Boolean =
        Uploader.prefs(c).getStringSet(GUAR, emptySet())?.contains(name) == true

    @Synchronized fun setGuaranteed(c: Context, name: String, on: Boolean) {
        val p = Uploader.prefs(c)
        val s = HashSet<String>(p.getStringSet(GUAR, emptySet()) ?: emptySet())   // copy: never edit the returned set
        if (on) s.add(name) else s.remove(name)
        p.edit().putStringSet(GUAR, s).apply()
    }

    @Synchronized fun list(c: Context): List<JSONObject> {
        val a = JSONArray(Uploader.prefs(c).getString(LIST, "[]") ?: "[]")
        val out = mutableListOf<JSONObject>()
        for (i in 0 until a.length()) out.add(a.getJSONObject(i))
        return out
    }

    private fun save(c: Context, l: List<JSONObject>) {
        val a = JSONArray(); l.forEach { a.put(it) }
        Uploader.prefs(c).edit().putString(LIST, a.toString()).apply()
    }

    @Synchronized fun setState(c: Context, t: Long, state: String) {
        val l = list(c)
        l.firstOrNull { it.optLong("t") == t }?.put("s", state)
        save(c, l)
    }

    /** The customer said yes: record the booking and answer her (guaranteed: confirmation; others: half-amount request). */
    fun book(c: Context, name: String, action: Notification.Action?) {
        val of = offerOf(c, name) ?: return
        dropOffer(c, name)
        val g = isGuaranteed(c, name)
        val djf = of.optInt("djf")
        val item = JSONObject().put("n", name).put("link", of.optString("link")).put("djf", djf)
            .put("cnt", of.optInt("cnt")).put("t", System.currentTimeMillis())
            .put("s", if (g) "محجوز" else "بانتظار الدفعة")
        synchronized(this) { val l = list(c).toMutableList(); l.add(item); save(c, l) }
        val job = of.optString("job")
        if (job.isNotEmpty()) Thread { try { Uploader.book(c, job, name) } catch (e: Exception) {} }.start()

        val nf = java.text.NumberFormat.getInstance(java.util.Locale.US)
        val text = if (g) "تم حجز طلبك. شكرا لك." else {
            val half = (Math.ceil(djf / 2.0 / 100.0) * 100).toInt()
            val pay = Uploader.prefs(c).getString("pay", "").orEmpty().trim()
            "تم تسجيل طلبك.\nالمطلوب نصف المبلغ قبل الحجز: ${nf.format(half)} فرنك.\n" +
                "الدفع عبر الوافي أو سبأ أو كاك على رقم هذا الواتساب، وهو رقم هذه المحادثة نفسها، ثم أرسلي إيصال التحويل." +
                (if (pay.isNotEmpty()) "\n$pay" else "")
        }
        ChatLog.mark(c, name, if (g) "محجوز" else "بانتظار الدفعة")
        Notifier.post(c, if (g) "حجز جديد: $name" else "حجز بانتظار الدفعة: $name",
            "السعر ${nf.format(djf)} فرنك. افتح قائمة الحجوزات.")

        val wait = (15_000..40_000).random().toLong()
        val wl = try {
            (c.getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "rasha:book").also { it.acquire(wait + 60_000) }
        } catch (e: Exception) { null }
        Thread {
            try { Thread.sleep(wait) } catch (e: InterruptedException) {}
            val err = Notifier.reply(c, action ?: FollowUp.lastAction[name], text)
            if (err != null) Notifier.post(c, "لم يصل رد الحجز: $name", "أرسل لها يدويا:\n$text")
            try { if (wl != null && wl.isHeld) wl.release() } catch (e: Exception) {}
        }.start()
    }
}
