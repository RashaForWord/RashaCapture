package com.rashaforward.capture

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.*
import java.text.SimpleDateFormat
import java.util.*

class ChatsActivity : Activity() {
    private var offset = 0
    private lateinit var tv: TextView
    private lateinit var head: TextView

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(30, 50, 30, 30); layoutDirection = View.LAYOUT_DIRECTION_RTL }
        head = TextView(this).apply { textSize = 18f }
        tv = TextView(this).apply { textSize = 15f; setTextIsSelectable(true) }
        val row = LinearLayout(this)
        row.addView(Button(this).apply { text = "اليوم السابق"; setOnClickListener { offset++; show() } })
        row.addView(Button(this).apply { text = "اليوم التالي"; setOnClickListener { if (offset > 0) offset--; show() } })
        col.addView(head); col.addView(row)
        col.addView(ScrollView(this).apply { addView(tv) })
        setContentView(col); show()
    }

    private fun show() {
        val d = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(System.currentTimeMillis() - offset * 86400000L)
        head.text = "محادثات $d\nالوقت | الاسم | النوع | الحالة"
        tv.text = ChatLog.table(this, d)
    }
}
