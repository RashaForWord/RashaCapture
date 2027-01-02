package com.rashaforward.capture

import android.app.Notification
import android.content.Context
import android.os.PowerManager

/** When a cart cannot be priced because of a technical problem: tell the customer politely (once per 3 h) and leave a note for Rasha. */
object Apology {
    private const val GAP_MS = 3 * 3600_000L

    fun text(): String {
        val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val whenTxt = if (h < 16) "مساء اليوم" else "في أقرب وقت"
        return "نعتذرُ منكِ 🌸 حصلتْ عندنا ظروفٌ طارئة، ولم نتمكنْ من تسعيرِ سلتكِ الآن. سنتواصلُ معكِ $whenTxt بإذنِ الله. شكرًا لتفهمِكِ."
    }

    fun send(c: Context, customer: String, action: Notification.Action?, why: String) {
        val p = Uploader.prefs(c)
        val key = "apo_$customer"
        val recent = System.currentTimeMillis() - p.getLong(key, 0L) < GAP_MS
        val base = "تعذر تسعير سلتها ($why). المطلوب: سعّريها يدويا"
        if (action == null || recent) {
            ChatLog.note(c, customer, if (recent) "$base. (أُرسل لها اعتذار قبل قليل)" else "$base. لم يُرسل اعتذار: لا يوجد رد تلقائي")
            return
        }
        ChatLog.note(c, customer, "$base. جارٍ إرسال اعتذار لها")
        val wait = (15_000..40_000).random().toLong()
        val wl = try {
            (c.getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "rasha:apology").also { it.acquire(wait + 60_000) }
        } catch (e: Exception) { null }
        Thread {
            try { Thread.sleep(wait) } catch (e: InterruptedException) {}
            val err = Notifier.reply(c, action, text())
            if (err == null) { p.edit().putLong(key, System.currentTimeMillis()).apply(); ChatLog.note(c, customer, "$base. أُرسل لها اعتذار وأنك ستتواصلين معها مساء") }
            else { ChatLog.note(c, customer, "$base. تعذر إرسال الاعتذار: راسليها أنت"); Notifier.post(c, "لم يصل الاعتذار: $customer", "راسليها يدويا.") }
            try { if (wl != null && wl.isHeld) wl.release() } catch (e: Exception) {}
        }.start()
    }

    /** Readable Arabic for the review reasons coming from the server. */
    fun reasonsAr(r: String): String {
        val out = ArrayList<String>()
        if (r.contains("offers")) out.add("العروض أكثر من 25%")
        if (r.contains("coupon")) out.add("كلمة كوبون بجانب سعر")
        if (r.contains("unreadable")) out.add("سعر غير مقروء")
        if (r.contains("incomplete")) out.add("لم تكتمل قراءة السلة")
        if (r.contains("ship-to")) out.add("الشحن ليس إلى جيبوتي")
        if (r.contains("no items")) out.add("لم تُقرأ أصناف")
        Regex("count mismatch (\\d+) of (\\d+)").find(r)?.let { out.add("قُرئت ${it.groupValues[1]} من ${it.groupValues[2]} صنفا") }
        if (r.contains("bar not read")) out.add("لم يُقرأ شريط الدفع للتحقق من المجموع")
        if (r.contains("differs")) out.add("مجموع الأصناف يختلف عن شريط Shein")
        return if (out.isEmpty()) r else out.joinToString("، ")
    }
}
