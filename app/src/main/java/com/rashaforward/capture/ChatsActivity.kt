package com.rashaforward.capture

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.*
import java.text.SimpleDateFormat
import java.util.*

class ChatsActivity : Activity() {
    private var offset = 0
    private lateinit var list: LinearLayout
    private lateinit var head: TextView

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 50, 24, 24); layoutDirection = View.LAYOUT_DIRECTION_RTL }
        head = TextView(this).apply { textSize = 17f }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val nav = LinearLayout(this)
        nav.addView(Button(this).apply { text = "اليوم السابق"; setOnClickListener { offset++; show() } })
        nav.addView(Button(this).apply { text = "اليوم التالي"; setOnClickListener { if (offset > 0) offset--; show() } })
        col.addView(head); col.addView(nav); col.addView(ScrollView(this).apply { addView(list) })
        setContentView(col); show()
    }

    override fun onResume() { super.onResume(); if (::list.isInitialized) show() }

    private fun show() {
        val d = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(System.currentTimeMillis() - offset * 86400000L)
        val rows = ChatLog.entries(this, d)
        head.text = "محادثات $d  (07:00 - 23:30)  العدد: ${rows.size}"
        list.removeAllViews()
        val f = SimpleDateFormat("HH:mm", Locale.US)
        for (o in rows) {
            val st = o.optString("s"); val name = o.optString("n")
            val bg = when (st) {
                "تم الرد", "دخل الطلب", "لا يلزم", "سعر أُرسل" -> "#EEF7EE"      // finished: green
                "بانتظار قرارها", "بانتظار الدفعة" -> "#FFF6D6"                  // waiting for the customer: yellow
                "محجوز" -> "#DDEBFF"                                              // booked: blue
                else -> "#FDECEC"                                                 // needs Rasha: red
            }
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(8, 14, 8, 14)
                setBackgroundColor(Color.parseColor(bg)) }
            val djf = o.optInt("p")
            val priceLine = if (djf > 0) "\nالسعر: ${java.text.NumberFormat.getInstance(Locale.US).format(djf)} فرنك  |  ${o.optInt("c")} قطعة" else ""
            box.addView(TextView(this).apply { textSize = 16f
                text = "${f.format(o.optLong("t"))}  $name\n${o.optString("k")}  |  $st$priceLine" })
            val note = o.optString("m")
            if (note.isNotEmpty()) box.addView(TextView(this).apply { textSize = 14f; setTextColor(Color.parseColor("#B00020")); text = "ملاحظة: $note" })
            val b = LinearLayout(this)
            for (x in listOf("تم الرد", "دخل الطلب", "لا يلزم"))
                b.addView(Button(this).apply { text = x; textSize = 12f
                    setOnClickListener {
                        val ok = ChatLog.set(this@ChatsActivity, d, name, x)
                        Toast.makeText(this@ChatsActivity, if (ok) "$x: $name" else "تعذر التحديث", Toast.LENGTH_SHORT).show(); show() } })
            val g = Bookings.isGuaranteed(this, name)
            b.addView(Button(this).apply { text = if (g) "✓ مضمونة" else "مضمونة"; textSize = 12f
                setOnClickListener { Bookings.setGuaranteed(this@ChatsActivity, name, !g); show() } })
            box.addView(b)
            list.addView(box, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, 10) })
        }
        if (rows.isEmpty()) list.addView(TextView(this).apply { text = "لا توجد محادثات مسجلة" })
    }
}
