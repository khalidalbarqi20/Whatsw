package com.example.wawidget

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.text.util.Linkify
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
    private lateinit var mediaStatus: TextView
    private lateinit var mediaBtn: Button
    private lateinit var list: TextView

    private fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()

    private fun label(t: String) = TextView(this).apply {
        text = t; textSize = 16f; setPadding(0, dp(16), 0, dp(4))
    }

    private fun btn(t: String, onClick: () -> Unit) = Button(this).apply {
        text = t; setOnClickListener { onClick() }
    }

    private fun weightBtn(t: String, onClick: () -> Unit) = btn(t, onClick).apply {
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }

    private fun slider(lbl: TextView, fmt: (Int) -> String, max: Int, init: Int, done: (Int) -> Unit) =
        SeekBar(this).apply {
            this.max = max
            progress = init
            lbl.text = fmt(init)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) { lbl.text = fmt(p) }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) { done(sb.progress) }
            })
        }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val ctx = this
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        status = TextView(this).apply { textSize = 16f }

        root.addView(status)
        root.addView(btn("فتح إعدادات الوصول للإشعارات") {
            startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
        })
        root.addView(btn("إضافة الويدجت للشاشة الرئيسية") {
            val m = AppWidgetManager.getInstance(ctx)
            if (m.isRequestPinAppWidgetSupported) {
                m.requestPinAppWidget(ComponentName(ctx, UnreadWidget::class.java), null, null)
            } else {
                Toast.makeText(ctx, "اللانشر ما يدعم التثبيت المباشر، أضفها من قائمة الويدجت", Toast.LENGTH_LONG).show()
            }
        })

        // ---- صلاحيات تخلّي كل شي تلقائي ----
        root.addView(label("للتحديث والحفظ التلقائي (مرة وحدة)"))
        root.addView(btn("1) استثناء من توفير البطارية") {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            } catch (e: Exception) {
                try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (x: Exception) {}
            }
        })
        root.addView(btn("2) السماح بالوصول لكل الملفات (لحفظ وسائط واتساب تلقائياً)") {
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
                } catch (e: Exception) {
                    try { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) } catch (x: Exception) {}
                }
            } else {
                Toast.makeText(ctx, "ما تحتاج هذي الخطوة على نسختك", Toast.LENGTH_SHORT).show()
            }
        })

        // ---- طريقة العرض ----
        root.addView(label("طريقة العرض"))
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(weightBtn("قائمة") {
                Player.stop(); Cfg.setMode(ctx, 0); Cfg.setPage(ctx, 0); Cfg.clearDetail(ctx); Cfg.setViewMedia(ctx, -1L); UnreadWidget.refresh(ctx)
            })
            addView(weightBtn("أعمدة") {
                Player.stop(); Cfg.setMode(ctx, 1); Cfg.setPage(ctx, 0); Cfg.clearDetail(ctx); Cfg.setViewMedia(ctx, -1L); UnreadWidget.refresh(ctx)
            })
            addView(weightBtn("وسائط") {
                Player.stop(); Cfg.setMode(ctx, 2); Cfg.setPage(ctx, 0); Cfg.clearDetail(ctx); Cfg.setViewMedia(ctx, -1L); UnreadWidget.refresh(ctx)
            })
        })
        root.addView(label("حجم الخط (تصغيره يزيد الأعمدة، تكبيره يقللها)"))
        val fontLbl = TextView(this).apply { textSize = 14f }
        val lastLevel = Cfg.FONT_SP.size - 1
        fun fontText(l: Int) = "الخط: ${Cfg.FONT_SP[l]}   |   الأعمدة: ${Cfg.FONT_COLS[l]}"
        val fontBar = slider(fontLbl, ::fontText, lastLevel, lastLevel - Cfg.fontLevel(this)) {
            Cfg.setFontLevel(ctx, lastLevel - it); Cfg.setPage(ctx, 0); UnreadWidget.refresh(ctx)
        }
        fun step(d: Int) {
            val np = (fontBar.progress + d).coerceIn(0, lastLevel)
            fontBar.progress = np
            Cfg.setFontLevel(ctx, lastLevel - np); Cfg.setPage(ctx, 0); UnreadWidget.refresh(ctx)
        }
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(weightBtn("تكبير الخط  A+") { step(-1) })
            addView(weightBtn("تصغير الخط  A-") { step(1) })
        })
        root.addView(fontLbl)
        root.addView(fontBar)

        // ---- المظهر ----
        root.addView(label("لون الويدجت"))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        Cfg.presets.forEachIndexed { i, p ->
            row.addView(View(this).apply {
                background = GradientDrawable().apply {
                    setColor(p.bg); cornerRadius = dp(10).toFloat(); setStroke(dp(1), Color.GRAY)
                }
                layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                    setMargins(dp(3), dp(3), dp(3), dp(3))
                }
                setOnClickListener {
                    Cfg.setPreset(ctx, i); UnreadWidget.refresh(ctx)
                    Toast.makeText(ctx, p.name, Toast.LENGTH_SHORT).show()
                }
            })
        }
        root.addView(row)

        val transpLbl = TextView(this).apply { textSize = 14f; setPadding(0, dp(12), 0, 0) }
        root.addView(transpLbl)
        root.addView(slider(transpLbl, { "الشفافية: $it%" }, 100, Cfg.transparency(this)) {
            Cfg.setTransparency(ctx, it); UnreadWidget.refresh(ctx)
        })

        val spLbl = TextView(this).apply { textSize = 14f; setPadding(0, dp(12), 0, 0) }
        root.addView(spLbl)
        root.addView(slider(spLbl, { "المسافة بين الرسائل: $it" }, 32, Cfg.spacing(this)) {
            Cfg.setSpacing(ctx, it); UnreadWidget.refresh(ctx)
        })

        // ---- فاصل الأعمدة ----
        root.addView(label("فاصل الأعمدة"))
        val dwLbl = TextView(this).apply { textSize = 14f }
        root.addView(dwLbl)
        root.addView(slider(dwLbl, { if (it == 0) "سماكة الفاصل: بدون فاصل" else "سماكة الفاصل: $it" }, 8, Cfg.divW(this)) {
            Cfg.setDivW(ctx, it); UnreadWidget.refresh(ctx)
        })
        val cgLbl = TextView(this).apply { textSize = 14f; setPadding(0, dp(12), 0, 0) }
        root.addView(cgLbl)
        root.addView(slider(cgLbl, { "المسافة بين الأعمدة: $it" }, 16, Cfg.colGap(this)) {
            Cfg.setColGap(ctx, it); UnreadWidget.refresh(ctx)
        })
        val dcBtn = Button(this)
        fun dcText() = "لون الفاصل: " + Cfg.DIV_NAMES[Cfg.divColorIdx(ctx)] + "  (اضغط للتغيير)"
        dcBtn.text = dcText()
        dcBtn.setOnClickListener {
            Cfg.setDivColor(ctx, (Cfg.divColorIdx(ctx) + 1) % Cfg.DIV_NAMES.size)
            dcBtn.text = dcText(); UnreadWidget.refresh(ctx)
        }
        root.addView(dcBtn)

        // ---- مدة الاحتفاظ بالرسائل ----
        root.addView(label("مدة احتفاظ الودجت بالرسائل"))
        val keepBtn = Button(this)
        fun keepText() = "الاحتفاظ: " + Cfg.KEEP_NAMES[Cfg.keepLevel(ctx)] + "  (اضغط للتغيير)"
        keepBtn.text = keepText()
        keepBtn.setOnClickListener {
            Cfg.setKeepLevel(ctx, (Cfg.keepLevel(ctx) + 1) % Cfg.KEEP_NAMES.size)
            keepBtn.text = keepText(); UnreadWidget.refresh(ctx)
        }
        root.addView(keepBtn)
        val crBtn = Button(this)
        fun crText() = if (Cfg.clearOnRead(ctx)) "عند قراءة المحادثة: تُحذف رسائلها من الودجت" else "عند قراءة المحادثة: تبقى (وتظهر باهتة)"
        crBtn.text = crText()
        crBtn.setOnClickListener {
            Cfg.setClearOnRead(ctx, !Cfg.clearOnRead(ctx))
            crBtn.text = crText(); UnreadWidget.refresh(ctx)
        }
        root.addView(crBtn)

        // ---- حفظ الصور والفيديو ----
        root.addView(label("حفظ الصور والفيديو والصوتيات وعرضها في الويدجت (حتى لو انحذفت)"))
        mediaBtn = btn("") { toggleMedia() }
        mediaStatus = TextView(this).apply { textSize = 14f }
        root.addView(mediaBtn)
        root.addView(mediaStatus)

        // ---- أدوات ----
        root.addView(label("أدوات"))
        root.addView(btn("استيراد الوسائط من واتساب (الكل / محادثة / عدة محادثات)") { importDialog() })
        root.addView(btn("عرض الوسائط المحفوظة (صور / فيديو / صوت)") {
            startActivity(Intent(ctx, MediaActivity::class.java))
        })
        root.addView(btn("مزامنة إشعارات واتساب الظاهرة الآن") {
            val s = NotifService.inst
            val r = if (s == null) "الخدمة غير متصلة" else s.syncActive()
            Toast.makeText(ctx, r, Toast.LENGTH_LONG).show()
            render()
        })
        root.addView(btn("تحديث القائمة") { render() })
        root.addView(btn("مسح الرسائل المحذوفة") {
            Store.clearDeleted(ctx); render()
        })
        root.addView(btn("مسح الوسائط المحفوظة في الويدجت") {
            Player.stop(); Cfg.setViewMedia(ctx, -1L); Media.clear(ctx); render()
            Toast.makeText(ctx, "تم مسح الوسائط من الويدجت (نسخ المعرض ما انمسحت)", Toast.LENGTH_LONG).show()
        })
        root.addView(btn("تحديث التطبيق") { updateApp() })
        updateStatus = TextView(this).apply { textSize = 14f }
        root.addView(updateStatus)

        list = TextView(this).apply { textSize = 14f; setPadding(0, dp(16), 0, 0) }
        root.addView(list)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 8)
        }

        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        WatchdogReceiver.schedule(this, 5)
        Thread { try { Store.repairSelfChats(applicationContext) } catch (e: Throwable) {} }.start()
        super.onResume()
        KeepAliveService.start(this)
        try {
            NotificationListenerService.requestRebind(ComponentName(this, NotifService::class.java))
        } catch (e: Exception) {}
        render()
    }

    // ---- الاستيراد: الكل، أو محادثة، أو أكثر من محادثة ----
    private fun importDialog() {
        val chats = Store.knownChats(this)
        if (chats.isEmpty()) { runImport(null); return }
        val checked = BooleanArray(chats.size)
        AlertDialog.Builder(this)
            .setTitle("استيراد الوسائط من…")
            .setMultiChoiceItems(chats.toTypedArray(), checked) { _, i, b -> checked[i] = b }
            .setPositiveButton("المحادثات المحددة") { _, _ ->
                val sel = chats.filterIndexed { i, _ -> checked[i] }.toSet()
                if (sel.isEmpty()) Toast.makeText(this, "اختر محادثة واحدة على الأقل", Toast.LENGTH_SHORT).show()
                else runImport(sel)
            }
            .setNeutralButton("الكل") { _, _ -> runImport(null) }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun runImport(chats: Set<String>?) {
        Toast.makeText(this, "جاري الاستيراد...", Toast.LENGTH_SHORT).show()
        Thread {
            val r = try { MediaSaver.importRecent(this, chats) } catch (e: Throwable) { "فشل الاستيراد: ${e.message}" }
            runOnUiThread {
                Toast.makeText(this, r, Toast.LENGTH_LONG).show()
                render()
            }
        }.start()
    }

    // ---- الوسائط ----
    private fun toggleMedia() {
        if (Cfg.mediaEnabled(this)) {
            Cfg.setMediaEnabled(this, false); render(); return
        }
        if (Build.VERSION.SDK_INT < 29) {
            Toast.makeText(this, "الميزة تحتاج أندرويد ١٠ أو أحدث", Toast.LENGTH_LONG).show(); return
        }
        if (MediaSaver.hasPermission(this)) enableMedia()
        else {
            val perms = if (Build.VERSION.SDK_INT >= 33)
                arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
            else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            requestPermissions(perms, 7)
        }
    }

    private fun enableMedia() {
        Thread {
            MediaSaver.baseline(this)
            Cfg.setMediaEnabled(this, true)
            runOnUiThread { render() }
        }.start()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (code == 7) {
            if (MediaSaver.hasPermission(this)) enableMedia()
            else Toast.makeText(this, "لازم تسمح بالوصول لكل الصور والفيديو", Toast.LENGTH_LONG).show()
        }
    }

    // ---- التحديث ----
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
            "\nآخر إشعار واتساب وصل: " + (if (seen == 0L) "ولا واحد بعد" else Store.fmtFull(seen)) +
            "\nآخر معالجة: " + Cfg.ndiag(this).ifEmpty { "-" } +
            "\nآخر انهيار للتطبيق: " + Cfg.crash(this).ifEmpty { "لا يوجد" } +
            "\nآخر فحص ذاتي (الحارس): " + Cfg.watch(this).ifEmpty { "-" } +
            "\nالخدمة: " + (if (NotifService.connected()) "متصلة ✅" else "غير متصلة ❌ (أوقف الوصول للإشعارات وشغّله من جديد)") +
            "\nإشعارات واتساب اللي وصلت للخدمة: ${Cfg.posted(this)}" +
            "\nآخر إشعار خام: " + Cfg.raw(this).ifEmpty { "-" }

        val on = Cfg.mediaEnabled(this)
        mediaBtn.text = if (on) "إيقاف حفظ الصور والفيديو" else "تفعيل حفظ الصور والفيديو"
        mediaStatus.text = (if (on) "الحفظ: مفعّل ✅" else "الحفظ: مغلق") +
            " — تم حفظ ${Cfg.saved(this)} ملف (في الويدجت، ونسخة في «WhatsApp Saved» بالمعرض). الوسائط المحفوظة: ${Media.all(this).size}" +
            "\nكل الملفات: " + (if (MediaSaver.hasAllFiles(this)) "مفعّل ✅" else "غير مفعّل ❌ (يلزم لحفظ الوسائط تلقائياً)") +
            "\nالبطارية: " + (if (getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) "بدون قيود ✅" else "مقيّدة ❌") +
            "\n" + (Cfg.diag(this).ifEmpty { "ما صار فحص بعد" }) +
            "\nملاحظة: التطبيق ما يقدر يحمّل من سيرفر واتساب، فعّل «التنزيل التلقائي» للصور في واتساب (واي فاي + بيانات) عشان تنحفظ فوراً."

        val items = Store.messages(this)
        list.text = if (items.isEmpty()) "لا توجد رسائل"
        else items.joinToString("\n\n") {
            (if (it.deleted) "🚫 [محذوفة] " else "") + "${it.chat} — ${Store.fmtFull(it.time)}\n${it.text}"
        }
        Linkify.addLinks(list, Linkify.WEB_URLS)
        UnreadWidget.refresh(this)
    }
}
