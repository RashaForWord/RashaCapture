package com.rashaforward.capture

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

/** Daily table of private chats: name, last message time, kind and status. No message text is ever stored. */
object ChatLog {
    private const val K = "chatlog"
    private fun day(t: Long) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(t)

    @Synchronized fun touch(c: Context, name: String, kind: String, time: Long) {
        val p = Uploader.prefs(c)
        val arr = load(p.getString(K, "[]"))
        var o = arr.firstOrNull { it.optString("d") == day(time) && it.optString("n") == name }
        if (o == null) { o = JSONObject().put("d", day(time)).put("n", name).put("s", "بلا رد"); arr.add(o) }
        o.put("t", time)
        val prevKind = o.optString("k")
        if (prevKind.isEmpty() || kind != "رسالة") o.put("k", kind)
        if (o.optString("s") == "فُتحت المحادثة") o.put("s", "بلا رد")   // a newer message arrived
        save(p, arr)
    }

    @Synchronized fun mark(c: Context, name: String, status: String) {
        val p = Uploader.prefs(c)
        val arr = load(p.getString(K, "[]"))
        val o = arr.lastOrNull { it.optString("n") == name } ?: return
        o.put("s", status); save(p, arr)
    }

    /** Called when WhatsApp removes a notification: the chat was opened or replied to on the phone. */
    @Synchronized fun opened(c: Context, name: String) {
        val p = Uploader.prefs(c)
        val arr = load(p.getString(K, "[]"))
        val o = arr.lastOrNull { it.optString("n") == name } ?: return
        if (o.optString("s") == "بلا رد") { o.put("s", "فُتحت المحادثة"); save(p, arr) }
    }

    /** Lines for one day, unanswered first. */
    @Synchronized fun table(c: Context, d: String): String {
        val all = load(Uploader.prefs(c).getString(K, "[]")).filter { it.optString("d") == d }
        fun mins(o: JSONObject): Int { val cal = Calendar.getInstance().apply { timeInMillis = o.optLong("t") }; return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE) }
        val arr = all.filter { mins(it) in 420..1410 }   // 07:00 to 23:30
        val night = all.size - arr.size
        fun rank(s: String) = when (s) { "بلا رد" -> 0; "مراجعة", "لم يُقرأ", "فشل الإرسال" -> 1; "فُتحت المحادثة" -> 2; else -> 3 }
        val f = SimpleDateFormat("HH:mm", Locale.US)
        return arr.sortedWith(compareBy({ rank(it.optString("s")) }, { -it.optLong("t") }))
            .joinToString("\n") { "${f.format(it.optLong("t"))}  ${it.optString("n")}  |  ${it.optString("k")}  |  ${it.optString("s")}" }
            .ifEmpty { "لا توجد محادثات مسجلة" } +
            (if (night > 0) "\n\n($night محادثة خارج الفترة 7:00 - 23:30 لم تُعرض)" else "")
    }

    fun today() = day(System.currentTimeMillis())

    private fun load(s: String?): MutableList<JSONObject> {
        val a = JSONArray(s ?: "[]"); val out = mutableListOf<JSONObject>()
        for (i in 0 until a.length()) out.add(a.getJSONObject(i)); return out
    }
    private fun save(p: android.content.SharedPreferences, l: List<JSONObject>) {
        val cut = day(System.currentTimeMillis() - 14L * 86400000)   // keep two weeks
        val a = JSONArray(); l.filter { it.optString("d") >= cut }.forEach { a.put(it) }
        p.edit().putString(K, a.toString()).apply()
    }
}
