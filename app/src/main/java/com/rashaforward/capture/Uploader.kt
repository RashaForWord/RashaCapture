package com.rashaforward.capture

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL

object Uploader {
    fun prefs(c: Context) = c.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    // Supabase Storage: bucket "captures" must exist; key = anon key (or a service key kept only on this phone)
    @Volatile var lastError: String = ""

    fun put(c: Context, path: String, data: ByteArray, type: String = "image/png"): Boolean {
        val p = prefs(c)
        val base = p.getString("url", "")?.trimEnd('/') ?: return false
        val key = p.getString("key", "") ?: return false
        if (base.isEmpty() || key.isEmpty()) return false
        val con = URL("$base/storage/v1/object/captures/$path").openConnection() as HttpURLConnection
        return try {
            con.requestMethod = "POST"; con.doOutput = true
            con.setRequestProperty("apikey", key)
            if (key.startsWith("eyJ")) con.setRequestProperty("Authorization", "Bearer $key")
            con.setRequestProperty("Content-Type", type)
            con.setRequestProperty("x-upsert", "true")
            con.outputStream.use { it.write(data) }
            val code = con.responseCode
            if (code in 200..299) true else {
                val body = try { (con.errorStream ?: con.inputStream).bufferedReader().readText().take(150) } catch (e: Exception) { "" }
                lastError = "HTTP $code $body"; false
            }
        } catch (e: Exception) { lastError = e.toString().take(120); false } finally { con.disconnect() }
    }
}
