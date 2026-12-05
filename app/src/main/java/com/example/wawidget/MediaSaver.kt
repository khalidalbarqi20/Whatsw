package com.example.wawidget

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import java.io.File

/** ينسخ صور وفيديوهات وصوتيات واتساب الجديدة أول ما تنزل، ويحفظها داخل التطبيق عشان تظهر في الويدجت حتى لو انحذفت */
object MediaSaver {
    private var observer: ContentObserver? = null
    private var appCtx: Context? = null
    private val h = Handler(Looper.getMainLooper())

    private class Src(val uri: Uri, val kind: Int, val key: String)
    private class FRow(val id: Long, val name: String, val mime: String, val added: Long, val dur: Long)

    private val sources = listOf(
        Src(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, 0, "media_img"),
        Src(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, 1, "media_vid"),
        Src(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, 2, "media_aud")
    )

    fun hasPermission(c: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 33)
            c.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED &&
                c.checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        else
            c.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun canRead(c: Context, s: Src): Boolean =
        if (Build.VERSION.SDK_INT >= 33) {
            val p = when (s.kind) {
                0 -> Manifest.permission.READ_MEDIA_IMAGES
                1 -> Manifest.permission.READ_MEDIA_VIDEO
                else -> Manifest.permission.READ_MEDIA_AUDIO
            }
            c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        } else hasPermission(c)

    /** نسجّل وقت التفعيل، عشان نحفظ الجديد فقط وما ننسخ القديم */
    fun baseline(c: Context) {
        Cfg.setMediaSince(c, System.currentTimeMillis())
    }

    private val scanRun = Runnable {
        val cx = appCtx
        if (cx != null) Thread { try { saveNew(cx) } catch (e: Throwable) {} }.start()
    }

    fun register(c: Context) {
        if (observer != null) return
        appCtx = c.applicationContext
        val obs = object : ContentObserver(h) {
            override fun onChange(selfChange: Boolean) {
                // نجمّع التغييرات المتتابعة في فحص واحد
                h.removeCallbacks(scanRun)
                h.postDelayed(scanRun, 1500)
            }
        }
        observer = obs
        for (s in sources) c.contentResolver.registerContentObserver(s.uri, true, obs)
    }

    fun unregister(c: Context) {
        observer?.let { c.contentResolver.unregisterContentObserver(it) }
        observer = null
    }

    private fun columns(s: Src): Array<String> {
        val base = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.DATE_ADDED
        )
        return if (s.kind == 0) base else base + MediaStore.MediaColumns.DURATION
    }

    private fun now(): String =
        java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())

    /** ملفات واتساب الأحدث أولاً (بدون المرسلة والملصقات وصور البروفايل) */
    private fun recent(c: Context, s: Src, minAddedMs: Long, maxWa: Int, maxRows: Int): List<FRow> {
        val out = ArrayList<FRow>()
        var rows = 0
        c.contentResolver.query(
            s.uri, columns(s),
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("%WhatsApp%"), "_id DESC"
        )?.use { cur ->
            while (cur.moveToNext() && rows < maxRows && out.size < maxWa) {
                rows++
                val id = cur.getLong(0)
                val rel = cur.getString(3) ?: ""
                if (rel.contains("Saved", true) || rel.contains("Sent", true) ||
                    rel.contains("Stickers", true) || rel.contains("Profile", true)
                ) continue
                val added = cur.getLong(4) * 1000L
                if (added > 0 && added < minAddedMs) continue
                val name = cur.getString(1) ?: "wa_$id"
                val mime = cur.getString(2) ?: when (s.kind) { 0 -> "image/jpeg"; 1 -> "video/mp4"; else -> "audio/ogg" }
                val dur = if (s.kind == 0) 0L else cur.getLong(5)
                out.add(FRow(id, name, mime, added, dur))
            }
        }
        return out
    }

    /**
     * يفحص آخر ملفات واتساب ويحفظ اللي ما انحفظ. ما نعتمد على «آخر رقم» لأن الملف ممكن يظهر
     * في المعرض متأخر (pending) بعد ملفات أحدث منه، فنفحص نافذة الأحدث كل مرة.
     */
    @Synchronized
    fun saveNew(c: Context) {
        if (Build.VERSION.SDK_INT < 29) { Cfg.setDiag(c, "الميزة تحتاج أندرويد ١٠ أو أحدث"); return }
        if (!Cfg.mediaEnabled(c)) { Cfg.setDiag(c, "الحفظ مغلق، فعّله من الزر فوق"); return }
        if (!hasPermission(c)) { Cfg.setDiag(c, "صلاحية الصور/الفيديو غير ممنوحة (اختر «السماح بالكل»)"); return }
        var since = Cfg.mediaSince(c)
        if (since <= 0L) {
            since = System.currentTimeMillis() - 10 * 60_000L
            Cfg.setMediaSince(c, since)
        }
        val existing = Media.all(c).map { it.id }.toHashSet()
        var fresh = 0
        var saved = 0
        var failed = 0
        var err = ""
        for (s in sources) {
            if (!canRead(c, s)) continue
            try {
                for (r in recent(c, s, since - 2 * 60_000L, 60, 400)) {
                    val key = s.kind * 1_000_000_000L + r.id
                    if (key in existing) continue
                    fresh++
                    if (store(c, s, r, true, null)) {
                        saved++
                        existing.add(key)
                        Cfg.addSaved(c, 1)
                    } else failed++
                }
            } catch (e: Throwable) {
                err = " | خطأ: " + (e.message ?: e.javaClass.simpleName)
            }
        }
        Cfg.setDiag(c, "آخر فحص ${now()}: ملفات واتساب جديدة $fresh، انحفظ $saved، فشل $failed$err")
    }

    /**
     * يستورد وسائط واتساب الموجودة أصلاً.
     * chats = null: الكل. غير كذا: فقط الوسائط اللي تنطبق على رسائل وسائط من هذي المحادثات (بالوقت).
     */
    @Synchronized
    fun importRecent(c: Context, chats: Set<String>? = null): String {
        if (Build.VERSION.SDK_INT < 29) return "الميزة تحتاج أندرويد ١٠ أو أحدث"
        if (!hasPermission(c)) return "امنح صلاحية الصور والفيديو أولاً (زر التفعيل)"
        val existing = Media.all(c).map { it.id }.toHashSet()
        val pool: List<Msg> =
            if (chats != null) (Store.mediaLog(c) + Store.load(c)).filter { Media.kindOf(it.text) >= 0 }
            else emptyList()
        if (chats != null && pool.none { it.chat in chats }) {
            return "ما عندي رسائل صور/فيديو/صوت معروفة لهذي المحادثات. الاستيراد حسب المحادثة يعتمد على إشعارات وصلت بعد هذا التحديث، جرّب «الكل»"
        }
        val minAdded = if (chats != null) System.currentTimeMillis() - 30L * 24 * 3600 * 1000 else 0L
        var seen = 0
        var saved = 0
        var skipped = 0
        var err = ""
        for (s in sources) {
            if (!canRead(c, s)) continue
            try {
                val rows = recent(c, s, minAdded, if (chats != null) 1000 else 130, 5000)
                for (r in rows) {
                    seen++
                    val key = s.kind * 1_000_000_000L + r.id
                    if (key in existing) continue
                    var link: Msg? = null
                    if (chats != null) {
                        link = pool.filter { Media.kindOf(it.text) == s.kind && Math.abs(it.time - r.added) <= 600_000L }
                            .minByOrNull { Math.abs(it.time - r.added) }
                        if (link == null || link.chat !in chats) { skipped++; continue }
                    }
                    if (store(c, s, r, false, link)) {
                        saved++
                        existing.add(key)
                    }
                }
            } catch (e: Throwable) {
                err = " | خطأ: " + (e.message ?: e.javaClass.simpleName)
            }
        }
        val scope = if (chats == null) "الكل" else "${chats.size} محادثة"
        val msg = "($scope) فحصت $seen ملف، استوردت $saved جديد" +
            (if (chats != null) "، وتجاهلت $skipped ما يخص المحادثات المحددة" else "") + err
        Cfg.setDiag(c, "استيراد ${now()}: $msg")
        return msg
    }

    private fun store(c: Context, s: Src, r: FRow, pub: Boolean, link: Msg?): Boolean {
        val key = s.kind * 1_000_000_000L + r.id
        val safe = r.name.replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(60)
        val dst = File(Media.dir(c), "${key}_$safe")
        try {
            val ins = c.contentResolver.openInputStream(ContentUris.withAppendedId(s.uri, r.id)) ?: return false
            ins.use { i -> dst.outputStream().use { o -> i.copyTo(o) } }
            if (dst.length() == 0L) { dst.delete(); return false }
        } catch (e: Exception) {
            dst.delete()
            return false
        }
        val t = if (r.added > 0) r.added else System.currentTimeMillis()
        val msg = link ?: Media.guess(c, s.kind, t)
        val item = MediaItem(key, s.kind, dst.path, r.name, r.mime, t, r.dur, msg?.chat, msg?.time ?: -1L, false)
        Media.add(c, item)
        // النسخة الأصلية وصلت: نشيل نسخة الإشعار المصغّرة لنفس الرسالة
        if (msg != null) Media.dropCaptures(c, msg.chat, msg.time)
        if (pub) Media.pubCopy(c, item)
        return true
    }
}
