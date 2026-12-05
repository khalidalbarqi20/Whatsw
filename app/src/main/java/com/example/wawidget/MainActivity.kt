package com.example.wawidget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.widget.Toast
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var list: TextView

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        status = TextView(this).apply { textSize = 16f }
        val b1 = Button(this).apply {
            text = "فتح إعدادات الوصول للإشعارات"
            setOnClickListener {
                startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
            }
        }
        val b2 = Button(this).apply { text = "تحديث"; setOnClickListener { render() } }
        val b3 = Button(this).apply {
            text = "إضافة الويدجت للشاشة الرئيسية"
            setOnClickListener {
                val m = AppWidgetManager.getInstance(this@MainActivity)
                if (m.isRequestPinAppWidgetSupported) {
                    m.requestPinAppWidget(ComponentName(this@MainActivity, UnreadWidget::class.java), null, null)
                } else {
                    Toast.makeText(this@MainActivity, "اللانشر ما يدعم التثبيت المباشر، أضفها من قائمة الويدجت", Toast.LENGTH_LONG).show()
                }
            }
        }
        list = TextView(this).apply { textSize = 14f }
        val sv = ScrollView(this).apply { addView(list) }
        root.addView(status); root.addView(b1); root.addView(b3); root.addView(b2); root.addView(sv)
        setContentView(root)
    }

    override fun onResume() { super.onResume(); render() }

    private fun render() {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?.contains(packageName) == true
        status.text = if (enabled) "الوصول للإشعارات: مفعّل ✅" else "الوصول للإشعارات: غير مفعّل ❌"
        val items = Store.summaries(this)
        list.text = if (items.isEmpty()) "لا توجد رسائل (آخر ١٢ ساعة)"
        else items.joinToString("\n\n") { "${it.chat} (${it.count}) — ${Store.fmt(it.time)}\n" + it.msgs.joinToString("\n") { m -> "• " + m.text } }
        UnreadWidget.refresh(this)
    }
}
