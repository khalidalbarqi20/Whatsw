package com.example.wawidget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var updateStatus: TextView
    private lateinit var list: TextView

    private fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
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

        // ---- مظهر الويدجت ----
        val themeTitle = TextView(this).apply {
            text = "لون الويدجت"; textSize = 16f; setPadding(0, dp(16), 0, dp(4))
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        Cfg.presets.forEachIndexed { i, p ->
            val v = View(this).apply {
                background = GradientDrawable().apply {
                    setColor(p.bg); cornerRadius = dp(10).toFloat(); setStroke(dp(1), Color.GRAY)
                }
                layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                    setMargins(dp(3), dp(3), dp(3), dp(3))
                }
                setOnClickListener {
                    Cfg.setPreset(this@MainActivity, i)
                    UnreadWidget.refresh(this@MainActivity)
                    Toast.makeText(this@MainActivity, p.name, Toast.LENGTH_SHORT).show()
                }
            }
            row.addView(v)
        }
        val transpLabel = TextView(this).apply {
            textSize = 14f; setPadding(0, dp(12), 0, 0)
            text = "الشفافية: ${Cfg.transparency(this@MainActivity)}%"
        }
        val seek = SeekBar(this).apply {
            max = 100
            progress = Cfg.transparency(this@MainActivity)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    transpLabel.text = "الشفافية: $p%"
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {
                    Cfg.setTransparency(this@MainActivity, sb.progress)
                    UnreadWidget.refresh(this@MainActivity)
                }
            })
        }

        list = TextView(this).apply { textSize = 14f; setPadding(0, dp(16), 0, 0) }

        root.addView(status); root.addView(b1); root.addView(b3)
        root.addView(themeTitle); root.addView(row); root.addView(transpLabel); root.addView(seek)
        root.addView(b2); root.addView(b4); root.addView(updateStatus); root.addView(list)
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        try {
            NotificationListenerService.requestRebind(ComponentName(this, NotifService::class.java))
        } catch (e: Exception) {}
        render()
    }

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
        val seen = Store.lastSeen(this)
        status.text = (if (enabled) "الوصول للإشعارات: مفعّل ✅" else "الوصول للإشعارات: غير مفعّل ❌") +
            "\nالنسخة: build ${currentBuild()}" +
            "\nآخر إشعار واتساب وصل: " + (if (seen == 0L) "ولا واحد بعد" else Store.fmtFull(seen))
        val items = Store.messages(this)
        list.text = if (items.isEmpty()) "لا توجد رسائل (آخر ١٢ ساعة)"
        else items.joinToString("\n\n") { "${it.chat} — ${Store.fmtFull(it.time)}\n${it.text}" }
        UnreadWidget.refresh(this)
    }
}
