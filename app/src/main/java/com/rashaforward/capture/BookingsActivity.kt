package com.rashaforward.capture

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.*
import org.json.JSONObject
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*

class BookingsActivity : Activity() {
    private lateinit var list: LinearLayout

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 50, 24, 24); layoutDirection = View.LAYOUT_DIRECTION_RTL }
        col.addView(TextView(this).apply { textSize = 18f; text = "الحجوزات" })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(ScrollView(this).apply { addView(list) })
        setContentView(col); show()
    }

    override fun onResume() { super.onResume(); if (::list.isInitialized) show() }

    private fun show() {
        list.removeAllViews()
        val rows = Bookings.list(this).filter { it.optString("s") != "أُدخل" }.sortedByDescending { it.optLong("t") }
        val f = SimpleDateFormat("HH:mm", Locale.US)
        val nf = NumberFormat.getInstance(Locale.US)
        for (o in rows) {
            val name = o.optString("n"); val st = o.optString("s"); val t = o.optLong("t")
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(8, 14, 8, 14)
                setBackgroundColor(if (st == "محجوز") Color.parseColor("#EEF7EE") else Color.parseColor("#FFF6E0")) }
            box.addView(TextView(this).apply { textSize = 16f
                text = "${f.format(t)}  $name\nالسعر: ${nf.format(o.optInt("djf"))} فرنك  |  ${o.optInt("cnt")} قطعة\n$st" })
            val b = LinearLayout(this)
            b.addView(Button(this).apply { text = "للجروب"; textSize = 12f; setOnClickListener { share(o) } })
            if (st == "بانتظار الدفعة")
                b.addView(Button(this).apply { text = "وصلت الدفعة"; textSize = 12f
                    setOnClickListener { Bookings.setState(this@BookingsActivity, t, "محجوز"); ChatLog.mark(this@BookingsActivity, name, "محجوز"); show() } })
            b.addView(Button(this).apply { text = "أُدخل الطلب"; textSize = 12f
                setOnClickListener { Bookings.setState(this@BookingsActivity, t, "أُدخل"); ChatLog.mark(this@BookingsActivity, name, "دخل الطلب"); show() } })
            box.addView(b)
            list.addView(box, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, 10) })
        }
        if (rows.isEmpty()) list.addView(TextView(this).apply { text = "لا توجد حجوزات" })
    }

    private fun share(o: JSONObject) {
        val nf = NumberFormat.getInstance(Locale.US)
        val text = "حجز: ${o.optString("n")}\nالمبلغ: ${nf.format(o.optInt("djf"))} فرنك\nعدد القطع: ${o.optInt("cnt")}\n${o.optString("link")}"
        val i = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text); setPackage("com.whatsapp.w4b") }
        try { startActivity(i) } catch (e: Exception) {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }, ""))
        }
    }
}
