package com.rashaforward.capture

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.*

class MainActivity : Activity() {
    private lateinit var info: TextView

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val p = Uploader.prefs(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 60, 40, 40) }
        fun field(hint: String, k: String) = EditText(this).apply {
            this.hint = hint; setText(p.getString(k, "").orEmpty().ifEmpty {
                when (k) { "url" -> "https://rgtxpujeeurmkvldnrdn.supabase.co"; "key" -> BuildConfig.SUPABASE_KEY; else -> "" } }); setSingleLine()
            col.addView(this)
        }
        val url = field("Supabase URL", "url")
        val key = field("Supabase key", "key")
        val link = field("Shein cart link", "link")
        fun save() = p.edit().putString("url", url.text.toString().trim())
            .putString("key", key.text.toString().trim()).apply()
        col.addView(Button(this).apply { text = "1) Enable accessibility service"; setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } })
        col.addView(Button(this).apply { text = "2) Save & capture cart"; setOnClickListener {
            save(); start(link.text.toString().trim()) } })
        info = TextView(this); col.addView(info)
        setContentView(ScrollView(this).apply { addView(col) })
        handleShare(intent, link)
    }

    private fun handleShare(i: Intent?, link: EditText) {
        if (i?.action == Intent.ACTION_SEND) {
            val m = Regex("https?://\\S+").find(i.getStringExtra(Intent.EXTRA_TEXT) ?: "")
            if (m != null) link.setText(m.value)
        }
    }

    private fun start(l: String) {
        val svc = CaptureService.instance
        info.text = if (svc == null) "Accessibility service is not enabled" else {
            if (l.isEmpty()) "Enter a link" else { svc.startJob(l); "Started - watch status below" }
        }
        info.postDelayed(object : Runnable { override fun run() {
            info.text = "status: ${CaptureService.status}"
            if (!CaptureService.status.startsWith("done") && !CaptureService.status.startsWith("error")) info.postDelayed(this, 1500)
        } }, 1500)
    }
}
