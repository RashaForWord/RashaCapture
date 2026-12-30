package com.rashaforward.capture

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL

object Uploader {
    fun prefs(c: Context) = c.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    // Supabase Storage: bucket "captures" must exist; key = anon key (or a service key kept only on this phone)
    fun put(c: Context, path: String, data: ByteArray): Boolean {
        val p = prefs(c)
        val base = p.getString("url", "")?.trimEnd('/') ?: return false
        val key = p.getString("key", "") ?: return false
        if (base.isEmpty() || key.isEmpty()) return false
        val con = URL("$base/storage/v1/object/captures/$path").openConnection() as HttpURLConnection
        return try {
            con.requestMethod = "POST"; con.doOutput = true
            con.setRequestProperty("apikey", key)
            con.setRequestProperty("Authorization", "Bearer $key")
            con.setRequestProperty("Content-Type", "image/png")
            con.setRequestProperty("x-upsert", "true")
            con.outputStream.use { it.write(data) }
            con.responseCode in 200..299
        } catch (e: Exception) { false } finally { con.disconnect() }
    }
}
