package com.rashaforward.capture

import android.app.Notification
import android.content.Context
import android.os.PowerManager
import java.util.concurrent.ConcurrentHashMap

/**
 * After a price card is sent, asks "هل أطلبها لك؟" in a second message:
 * - when the customer does not answer within [WAIT_MS], or
 * - when she answers with a short acknowledgement (تمام / 👍 ...).
 * Any other reply is left to Rasha. Reply texts are only tested against the acknowledgement list and never stored.
 */
object FollowUp {
    const val QUESTION = "هل أطلبها لك؟"
    private const val WAIT_MS = 10 * 60_000L
    private const val WINDOW_MS = 2 * 3600_000L

    val lastAction = ConcurrentHashMap<String, Notification.Action>()
    private val awaiting = ConcurrentHashMap<String, Long>()
    private val asked = ConcurrentHashMap<String, Long>()   // customers to whom we already sent the question
    private val token = ConcurrentHashMap<String, Long>()

    private val okWords = setOf("تمام", "اوكي", "أوكي", "اوكى", "ok", "okay", "اوك", "طيب", "حسنا", "حسناً", "زين",
        "تم", "موافق", "ماشي", "شكرا", "شكراً", "جدا", "جداً", "يعطيك", "العافية", "الله", "ممتاز", "حلو", "جميل", "لك")
    private val okEmoji = setOf(0x1F44D, 0x1F44C, 0x2705, 0x1F64F, 0x2764, 0x1F60A)

    fun isAwaiting(name: String): Boolean {
        val t = awaiting[name] ?: return false
        return System.currentTimeMillis() - t < WINDOW_MS
    }

    fun cancel(name: String) { token.remove(name); awaiting.remove(name) }

    private fun lock(c: Context, ms: Long): PowerManager.WakeLock? = try {
        (c.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "rasha:follow").also { it.acquire(ms) }
    } catch (e: Exception) { null }

    private fun release(wl: PowerManager.WakeLock?) { try { if (wl != null && wl.isHeld) wl.release() } catch (e: Exception) {} }

    /** Called right after a price card was sent to [name]. */
    fun start(c: Context, name: String) {
        val t = System.nanoTime()
        token[name] = t
        awaiting[name] = System.currentTimeMillis()
        val wl = lock(c, WAIT_MS + 120_000)
        Thread {
            try { Thread.sleep(WAIT_MS) } catch (e: InterruptedException) {}
            if (token[name] == t) { token.remove(name); awaiting.remove(name); ask(c, name, lastAction[name]) }
            release(wl)
        }.start()
    }

    private fun ask(c: Context, name: String, action: Notification.Action?) {
        val err = Notifier.reply(c, action, QUESTION)
        if (err == null) { asked[name] = System.currentTimeMillis(); ChatLog.mark(c, name, "بانتظار قرارها") }
        else Notifier.post(c, "اسألها: $name", "تعذر إرسال «$QUESTION» تلقائيا. أرسلها يدويا.")
    }

    /** A new non-link message arrived from a customer who was priced earlier. */
    fun onReply(c: Context, name: String, text: String, action: Notification.Action?, image: Boolean) {
        if (Bookings.offerOf(c, name) == null) return            // not priced (or too long ago): nothing to do
        if (!image && isYes(text)) { cancel(name); Bookings.book(c, name, action ?: lastAction[name]); return }
        // A like (emoji only) right after our question "هل أطلبها لك؟" counts as yes.
        val askedAt = asked[name]
        if (!image && askedAt != null && System.currentTimeMillis() - askedAt < 6 * 3600_000L && isLike(text)) {
            asked.remove(name); cancel(name); Bookings.book(c, name, action ?: lastAction[name]); return
        }
        if (!isAwaiting(name)) { ChatLog.mark(c, name, "بلا رد"); return }   // she wrote after our question: Rasha's turn
        cancel(name)
        if (image || !isAck(text)) { ChatLog.mark(c, name, "بلا رد"); return }
        val wait = (15_000..40_000).random().toLong()
        val wl = lock(c, wait + 60_000)
        Thread {
            try { Thread.sleep(wait) } catch (e: InterruptedException) {}
            ask(c, name, action ?: lastAction[name])
            release(wl)
        }.start()
    }

    private val yesWords = setOf("نعم", "ايوه", "أيوه", "ايوا", "أيوا", "اي", "ايه", "أكيد", "اكيد", "اطلبي", "اطلب", "اطلبيها",
        "اطلبه", "اطلبهم", "yes", "اها", "أها", "طبعا", "طبعاً", "بلى")
    private val politeWords = setOf("إذا", "اذا", "سمحتي", "سمحت", "لو", "من", "فضلك", "فضلكِ", "ممكن", "رجاء", "ارجوك",
        "شكرا", "شكراً", "جدا", "جداً", "يعطيك", "العافية", "الله", "لي", "لها", "هذه", "السلة", "السله", "الان", "الآن", "بسرعة", "وشكرا")

    /** A clear yes, possibly with polite words only. Anything else (questions, changes, "no") is left to Rasha. */
    fun isYes(text: String): Boolean {
        val s = text.trim().lowercase()
        if (s.isEmpty() || s.length > 40 || s.contains("؟") || s.contains("?")) return false
        val tokens = s.split(Regex("[\\s.,،!]+")).filter { it.isNotEmpty() }
        return tokens.isNotEmpty() && tokens.any { it in yesWords } && tokens.all { it in yesWords || it in politeWords }
    }

    /** Emoji-only reply such as 👍 (no words). */
    fun isLike(text: String): Boolean {
        val s = text.trim()
        if (s.isEmpty() || s.length > 12) return false
        var any = false; var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i); i += Character.charCount(cp)
            if (cp in 0x1F3FB..0x1F3FF || cp == 0xFE0F || cp == 0x200D || Character.isWhitespace(cp)) continue
            if (cp in okEmoji) any = true else return false
        }
        return any
    }

    fun isAck(text: String): Boolean {
        val s = text.trim().lowercase()
        if (s.isEmpty() || s.length > 30 || s.contains("؟") || s.contains("?")) return false
        val sb = StringBuilder()
        var hasEmoji = false
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            if (cp in 0x1F3FB..0x1F3FF || cp == 0xFE0F) continue      // skin tone / variation selector
            if (cp in okEmoji) { hasEmoji = true; continue }
            sb.appendCodePoint(cp)
        }
        val tokens = sb.toString().split(Regex("[\\s.,،!]+")).filter { it.isNotEmpty() }
        return if (tokens.isEmpty()) hasEmoji else tokens.all { it in okWords }
    }
}
