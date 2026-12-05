package com.example.wawidget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var updateStatus: TextView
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
        val b2 = Button(this).apply { text = "تحديث القائمة"; setOnClickListener { render() } }
        val b4 = Button(this).apply { text = "تحديث التطبيق"; setOnClickListener { updateApp() } }
        updateStatus = TextView(this).apply { textSize = 14f }
        list = TextView(this).apply { textSize = 14f }
        val sv = ScrollView(this).apply { addView(list) }
        root.addView(status); root.addView(b1); root.addView(b3); root.addView(b2)
        root.addView(b4); root.addView(updateStatus); root.addView(sv)
        setContentView(root)
    }

    override fun onResume() { super.onResume(); render() }

    @Suppress("DEPRECATION")
    private fun currentBuild(): Int = packageManager.getPackageInfo(packageName, 0).versionCode

    private fun ui(msg: String) = runOnUiThread { updateStatus.text = msg }

    private fun updateApp() {
        if (!packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, "فعّل «السماح بالتثبيت» لهذا التطبيق ثم ارجع واضغط مرة ثانية", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        ui("جاري الفحص...")
        Thread {
            try {
                val cur = currentBuild()
                val r = Updater.latest()
                if (r == null || r.first <= cur) {
                    ui("أنت على آخر نسخة (build $cur)")
                    return@Thread
                }
                ui("جاري تنزيل build ${r.first}...")
                Updater.install(this, r.second)
                ui("تم التنزيل، أكّد التثبيت من النافذة اللي بتظهر")
            } catch (e: Exception) {
                ui("فشل التحديث: ${e.message}")
            }
        }.start()
    }

    private fun render() {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?.contains(packageName) == true
        status.text = (if (enabled) "الوصول للإشعارات: مفعّل ✅" else "الوصول للإشعارات: غير مفعّل ❌") +
            "\nالنسخة: build ${currentBuild()}"
        val items = Store.summaries(this)
        list.text = if (items.isEmpty()) "لا توجد رسائل (آخر ١٢ ساعة)"
        else items.joinToString("\n\n") {
            "${it.chat} (${it.count}) — ${Store.fmt(it.time)}\n" + it.msgs.joinToString("\n") { m -> "• " + m.text }
        }
        UnreadWidget.refresh(this)
    }
}
