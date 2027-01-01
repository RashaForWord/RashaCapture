package com.rashaforward.capture

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL

data class PriceOut(val line: String, val ok: Boolean = false, val djf: Int = 0, val reasons: String = "", val offersUsd: Double = 0.0, val retailUsd: Double = 0.0, val totalUsd: Double = 0.0, val count: Int = 0)

object Uploader {
    fun prefs(c: Context) = c.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    // Supabase Storage: bucket "captures" must exist; key = anon key (or a service key kept only on this phone)
    @Volatile var lastError: String = ""

    const val DEFAULT_URL = "https://rgtxpujeeurmkvldnrdn.supabase.co"

    fun put(c: Context, path: String, data: ByteArray, type: String = "image/png"): Boolean {
        val p = prefs(c)
        // Defaults apply when the fields were never saved by hand (auto mode from WhatsApp).
        val base = p.getString("url", "").orEmpty().ifEmpty { DEFAULT_URL }.trimEnd('/')
        val key = p.getString("key", "").orEmpty().ifEmpty { BuildConfig.SUPABASE_KEY }
        if (key.isEmpty()) { lastError = "no Supabase key (not saved and not built in)"; return false }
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

    // Calls the price-cart edge function; returns a one-line summary for the log.
    fun price(c: Context, job: String): PriceOut {
        val p = prefs(c)
        val base = p.getString("url", "").orEmpty().ifEmpty { DEFAULT_URL }.trimEnd('/')
        val key = p.getString("key", "").orEmpty().ifEmpty { BuildConfig.SUPABASE_KEY }
        val con = URL("$base/functions/v1/swift-endpoint").openConnection() as HttpURLConnection
        return try {
            con.requestMethod = "POST"; con.doOutput = true
            con.connectTimeout = 15000; con.readTimeout = 150000
            con.setRequestProperty("apikey", key)
            if (key.startsWith("eyJ")) con.setRequestProperty("Authorization", "Bearer $key")
            con.setRequestProperty("Content-Type", "application/json")
            con.outputStream.use { it.write("{\"job\":\"$job\"}".toByteArray()) }
            val code = con.responseCode
            val body = (if (code in 200..299) con.inputStream else con.errorStream).bufferedReader().readText()
            if (code !in 200..299) return PriceOut("price HTTP $code ${body.take(260)}")
            val j = org.json.JSONObject(body)
            val reasons = j.optJSONArray("reasons")?.join(",")?.replace("\"", "") ?: ""
            val rev = j.optBoolean("review")
            PriceOut("PRICE ${j.optInt("djf")} DJF items=${j.optInt("count")} usd=${j.optDouble("total_usd")} offers=${j.optDouble("offers_pct")}% " +
                (if (rev) "REVIEW[$reasons]" else "ok"), !rev, j.optInt("djf"), reasons, j.optDouble("offers_usd", 0.0), j.optDouble("retail_usd", 0.0), j.optDouble("total_usd", 0.0), j.optInt("count"))
        } catch (e: Exception) { PriceOut("price error ${e.toString().take(80)}") } finally { con.disconnect() }
    }
}
