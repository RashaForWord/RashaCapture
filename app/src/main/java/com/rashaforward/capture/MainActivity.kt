package com.rashaforward.capture

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.*

class MainActivity : Activity() {
    private lateinit var info: TextView

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        KeepAlive.start(this)
        if (android.os.Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        val p = Uploader.prefs(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 60, 40, 40) }
        fun field(hint: String, k: String) = EditText(this).apply {
            this.hint = hint; setText(p.getString(k, "").orEmpty().ifEmpty {
                when (k) { "url" -> Uploader.DEFAULT_URL; "key" -> BuildConfig.SUPABASE_KEY; else -> "" } }); setSingleLine()
            col.addView(this)
        }
        val url = field("Supabase URL", "url")
        val key = field("Supabase key", "key")
        val link = field("Shein cart link", "link")
        EditText(this).apply {
            hint = "نص الدفع الإضافي (أرقام الحسابات) يُلحق برسالة نصف المبلغ"
            setText(p.getString("pay", "").orEmpty())
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) { p.edit().putString("pay", s.toString()).apply() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
            col.addView(this)
        }
        EditText(this).apply {
            hint = "رمز البحث في الأصناف (PIN)"
            setText(p.getString("pin", "").orEmpty()); setSingleLine()
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) { p.edit().putString("pin", s.toString().trim()).apply() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
            col.addView(this)
        }
        fun save() = p.edit().putString("url", url.text.toString().trim())
            .putString("key", key.text.toString().trim()).apply()
        fun btn(t: String, f: () -> Unit) = col.addView(Button(this).apply { text = t; setOnClickListener { f() } })
        btn("اختبار قراءة SKU (افتح صفحة منتج في Shein خلال 8 ثوان)") {
            val svc = CaptureService.instance
            if (svc == null) Toast.makeText(this, "خدمة إمكانية الوصول متوقفة", Toast.LENGTH_LONG).show()
            else { svc.probeSku(); Toast.makeText(this, "افتح صفحة المنتج في Shein الآن", Toast.LENGTH_LONG).show() }
        }
        btn("نسخ تفريغ نصوص آخر سلة (للتشخيص)") {
            val t = CaptureService.dump.toString()
            val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("dump", t))
            Toast.makeText(this, "نُسخ ${t.length} حرفا. الصقه في المحادثة", Toast.LENGTH_LONG).show()
        }
        btn("بحث في أصناف العميلات") { startActivity(Intent(this, SearchActivity::class.java)) }
        btn("الحجوزات") { startActivity(Intent(this, BookingsActivity::class.java)) }
        btn("جدول محادثات اليوم") { startActivity(Intent(this, ChatsActivity::class.java)) }
        btn("1) Enable accessibility service") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        btn("2) Enable notification access (WhatsApp)") { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        btn("3) Allow display over other apps") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        col.addView(CheckBox(this).apply {
            text = "Auto-capture Shein links from WhatsApp Business"
            isChecked = p.getBoolean("auto", true)
            setOnCheckedChangeListener { _, v -> p.edit().putBoolean("auto", v).apply() }
        })
        btn("Save & capture this cart now") { save(); start(link.text.toString().trim()) }
        info = TextView(this); col.addView(info)
        setContentView(ScrollView(this).apply { addView(col) })
        handleShare(intent, link)
        refresh()
    }

    private fun refresh() {
        info.text = "build: ${BuildConfig.COMMIT}\naccessibility: ${if (CaptureService.instance != null) "ON" else "OFF"}\n" +
            "notification access: ${if (WaListener.connected) "ON" else "OFF"}\n" +
            "display over apps: ${if (Settings.canDrawOverlays(this)) "ON" else "OFF"}\n" +
            "last WhatsApp link: ${WaListener.last}\n" +
            "log:\n" + synchronized(CaptureService.log) { CaptureService.log.joinToString("\n") }
        info.postDelayed({ refresh() }, 1500)
    }

    private fun handleShare(i: Intent?, link: EditText) {
        if (i?.action == Intent.ACTION_SEND) {
            val m = Regex("https?://\\S+").find(i.getStringExtra(Intent.EXTRA_TEXT) ?: "")
            if (m != null) link.setText(m.value)
        }
    }

    private fun start(l: String) {
        val svc = CaptureService.instance
        if (svc == null) { CaptureService.status = "error: accessibility service is not enabled"; return }
        if (l.isEmpty()) { CaptureService.status = "error: enter a link"; return }
        svc.startJob(l)
    }
}
