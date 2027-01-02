package com.rashaforward.capture

import android.app.Notification
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Watches WhatsApp Business notifications and starts a capture job for every Shein cart link.
 * Nothing else from the notification is stored or uploaded: only the customer's display name
 * and the link travel with the job, and only when a link is found.
 */
class WaListener : NotificationListenerService() {
    companion object {
        @Volatile var connected = false
        @Volatile var last = "no WhatsApp link seen yet"
        private val seen = LinkedHashMap<String, Long>()   // link -> time, to ignore repeated notifications
        private const val DEDUPE_MS = 2 * 60 * 1000L   // only guards against re-posted notifications; a customer may resend a link after editing her cart
        private val linkRe = Regex("https?://[^\\s]*shein[^\\s]*", RegexOption.IGNORE_CASE)
        private val packages = setOf("com.whatsapp.w4b")   // Business only: personal WhatsApp is never touched
    }

    private fun replyAction(n: Notification): Notification.Action? =
        n.actions?.firstOrNull { it.remoteInputs?.isNotEmpty() == true }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName !in packages) return
        if (sbn.notification?.flags?.and(Notification.FLAG_GROUP_SUMMARY) != 0) return
        val t = sbn.notification?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        ChatLog.opened(this, t)
    }

    private val h = android.os.Handler(android.os.Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            if (CaptureService.instance == null)
                Notifier.post(this@WaListener, "الأتمتة متوقفة", "خدمة إمكانية الوصول مطفأة، ولن تُعالج الروابط. افتح التطبيق وفعّلها.", 8)
            val n = ChatLog.overdue(this@WaListener, 2 * 3600_000L)
            if (n > 0) Notifier.post(this@WaListener, "$n محادثات بلا حالة", "مضى عليها أكثر من ساعتين. افتح جدول المحادثات.", 7)
            h.postDelayed(this, 30 * 60_000L)
        }
    }
    override fun onListenerConnected() { connected = true; KeepAlive.start(this); h.removeCallbacks(tick); h.postDelayed(tick, 30 * 60_000L) }
    override fun onListenerDisconnected() {
        connected = false; h.removeCallbacks(tick)
        // ask the system to bind us again right away instead of waiting for the app to be opened
        try { requestRebind(android.content.ComponentName(this, WaListener::class.java)) } catch (e: Exception) {}
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName !in packages) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val ex = n.extras
        if (ex.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)) return   // private chats only
        // Only real chat messages: skips WhatsApp system notices such as "backup in progress" or "checking messages".
        @Suppress("DEPRECATION")
        val isChat = n.category == Notification.CATEGORY_MESSAGE || ex.getParcelableArray(Notification.EXTRA_MESSAGES) != null
        if (!isChat) return
        if (!Uploader.prefs(this).getBoolean("auto", true)) return

        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val texts = mutableListOf<String>()
        ex.getCharSequence(Notification.EXTRA_TEXT)?.let { texts += it.toString() }
        ex.getCharSequence(Notification.EXTRA_BIG_TEXT)?.let { texts += it.toString() }
        @Suppress("DEPRECATION")
        (ex.getParcelableArray(Notification.EXTRA_MESSAGES)?.lastOrNull() as? Bundle)
            ?.getCharSequence("text")?.let { t -> texts += t.toString() }   // newest message only

        // Photos: the image itself is not readable from a notification, so hand it to Rasha instead of dropping it.
        var hasImage = false
        @Suppress("DEPRECATION")
        ex.getParcelableArray(Notification.EXTRA_MESSAGES)?.forEach {
            val t = (it as? Bundle)?.getString("type").orEmpty()
            if (t.startsWith("image/")) hasImage = true
        }
        if (!hasImage) hasImage = texts.any { it.contains("📷") || it.contains("صورة") || it.equals("Photo", true) }

        val links = texts.flatMap { linkRe.findAll(it).map { m -> m.value.trimEnd('.', ',', ')', '،') }.toList() }.distinct()
        if (title == "أنت" || title.equals("You", true)) return   // our own outgoing message
        replyAction(n)?.let { FollowUp.lastAction[title] = it }
        val newest = texts.firstOrNull().orEmpty()
        if (newest.startsWith("أنت:") || newest.startsWith("You:")) return   // echo of a message we or Rasha sent
        val now = System.currentTimeMillis()
        ChatLog.touch(this, title, if (links.isNotEmpty()) "رابط" else if (hasImage) "صورة" else "رسالة", sbn.postTime)
        if (links.isEmpty()) {
            FollowUp.onReply(this, title, newest, replyAction(n), hasImage)
            if (hasImage) synchronized(seen) {
                seen.entries.removeAll { now - it.value > DEDUPE_MS }
                val k = "img:$title"
                if (!seen.containsKey(k)) {
                    seen[k] = now
                    Notifier.post(this, "صورة من $title", "أرسلت العميلة صورة. تحتاج قراءة يدوية من رشا.")
                }
            }
            return
        }
        FollowUp.cancel(title)   // a new link restarts the flow
        synchronized(seen) {
            seen.entries.removeAll { now - it.value > DEDUPE_MS }
            for (l in links) {
                if (seen.containsKey(l)) continue
                seen[l] = now
                val svc = CaptureService.instance
                if (svc == null) {
                    last = "link from $title but accessibility service is off"
                    ChatLog.mark(this, title, "لم يُقرأ")
                    Apology.send(this, title, replyAction(n), "خدمة التسعير متوقفة")
                    Notifier.post(this, "الأتمتة متوقفة", "وصل رابط من $title ولم يُعالج لأن خدمة إمكانية الوصول مطفأة. افتح التطبيق وفعّلها.", 8)
                    continue
                }
                last = "link from $title at ${java.text.SimpleDateFormat("HH:mm:ss").format(now)}"
                svc.startJob(l, title, replyAction(n))
            }
        }
    }
}
