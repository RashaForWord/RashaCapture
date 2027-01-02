package com.rashaforward.capture

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.LruCache
import android.view.View
import android.widget.*
import org.json.JSONObject
import java.net.URL
import java.util.concurrent.Executors

/** Search the items of booked carts by customer name and/or word / SKU. Shows the cart row cropped from the stored screenshot. */
class SearchActivity : Activity() {
    private lateinit var list: LinearLayout
    private lateinit var info: TextView
    private val pool = Executors.newFixedThreadPool(3)
    companion object { val shots = LruCache<String, Bitmap>(5) }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 50, 24, 24); layoutDirection = View.LAYOUT_DIRECTION_RTL }
        val who = EditText(this).apply { hint = "اسم العميلة (اختياري)"; setSingleLine() }
        val what = EditText(this).apply { hint = "كلمات: قطعة / لون / عمر 13 / SKU (اختياري)"; setSingleLine() }
        var from = ""; var to = ""
        val fromB = Button(this).apply { text = "من تاريخ" }
        val toB = Button(this).apply { text = "إلى تاريخ" }
        fun pick(b: Button, label: String, set: (String) -> Unit) = b.setOnClickListener {
            val c = java.util.Calendar.getInstance()
            android.app.DatePickerDialog(this, { _, y, m, d ->
                val v = "%04d-%02d-%02d".format(y, m + 1, d); set(v); b.text = "$label: $v" },
                c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH), c.get(java.util.Calendar.DAY_OF_MONTH)).show()
        }
        pick(fromB, "من") { from = it }; pick(toB, "إلى") { to = it }
        val clr = Button(this).apply { text = "مسح التاريخ"; setOnClickListener { from = ""; to = ""; fromB.text = "من تاريخ"; toB.text = "إلى تاريخ" } }
        val dates = LinearLayout(this).apply { addView(fromB); addView(toB); addView(clr) }
        val pmin = EditText(this).apply { hint = "سعر من $"; inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        val pmax = EditText(this).apply { hint = "إلى $"; inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        val prices = LinearLayout(this).apply { addView(pmin); addView(pmax) }
        info = TextView(this).apply { textSize = 15f }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val go = Button(this).apply { text = "بحث" }
        go.setOnClickListener {
            info.text = "جارٍ البحث..."; list.removeAllViews()
            val q = what.text.toString().trim(); val cu = who.text.toString().trim()
            pool.execute {
                val rows = Uploader.search(this, q, cu, from, to, pmin.text.toString(), pmax.text.toString())
                runOnUiThread { if (rows == null) info.text = "تعذر البحث: ${Uploader.lastError}" else render(rows) }
            }
        }
        col.addView(who); col.addView(what); col.addView(dates); col.addView(prices); col.addView(go); col.addView(info)
        col.addView(ScrollView(this).apply { addView(list) })
        setContentView(col)
    }

    private fun day(ts: String): String = try {
        java.time.OffsetDateTime.parse(ts).atZoneSameInstant(java.time.ZoneId.of("Africa/Djibouti")).toLocalDate().toString()
    } catch (e: Exception) { ts.take(10) }

    private fun str(o: JSONObject, k: String) = if (o.isNull(k)) "" else o.optString(k)

    private fun render(rows: org.json.JSONArray) {
        list.removeAllViews()
        var sum = 0.0
        for (i in 0 until rows.length()) { val o = rows.getJSONObject(i); sum += o.optDouble("price_usd", 0.0) * o.optInt("qty", 1) }
        info.text = if (rows.length() == 0) "لا توجد نتائج" else "النتائج: ${rows.length()}  |  المجموع: ${"%.2f".format(sum)}$"
        for (i in 0 until rows.length()) {
            val o = rows.getJSONObject(i)
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(8, 14, 8, 14)
                setBackgroundColor(android.graphics.Color.parseColor(if (i % 2 == 0) "#F4F4F8" else "#FFFFFF")) }
            val img = ImageView(this).apply { adjustViewBounds = true; visibility = View.GONE }
            val sku = str(o, "sku")
            val v = str(o, "variant")
            box.addView(TextView(this).apply { textSize = 16f
                text = "${str(o, "customer")}  |  ${day(str(o, "created_at"))}\n${str(o, "name")}" + (if (v.isNotEmpty()) "\n$v" else "") +
                    "\n${"%.2f".format(o.optDouble("price_usd", 0.0))}$  ×${o.optInt("qty", 1)}" + (if (sku.isNotEmpty()) "  |  SKU: $sku" else "") })
            box.addView(img)
            list.addView(box, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, 10) })
            val shot = str(o, "shot"); val job = str(o, "job")
            val y0 = o.optDouble("y0", -1.0); val y1 = o.optDouble("y1", -1.0)
            if (shot.isNotEmpty() && job.isNotEmpty() && y0 >= 0 && y1 > y0) pool.execute {
                val url = "${Uploader.base(this)}/storage/v1/object/public/captures/$job/$shot"
                val bmp = try {
                    var b = shots.get(url)
                    if (b == null) {
                        val opt = BitmapFactory.Options().apply { inSampleSize = 2 }
                        b = URL(url).openStream().use { BitmapFactory.decodeStream(it, null, opt) }
                        if (b != null) shots.put(url, b)
                    }
                    if (b == null) null else {
                        val t = ((y0 - 0.01).coerceAtLeast(0.0) * b.height).toInt()
                        val h = (((y1 + 0.01).coerceAtMost(1.0) * b.height).toInt() - t).coerceAtLeast(10).coerceAtMost(b.height - t)
                        Bitmap.createBitmap(b, 0, t, b.width, h)
                    }
                } catch (e: Exception) { null }
                if (bmp != null) runOnUiThread { img.setImageBitmap(bmp); img.visibility = View.VISIBLE }
            }
        }
    }
}
