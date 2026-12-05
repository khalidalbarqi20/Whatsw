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

    private class Src(val uri: Uri, val kind: Int, val key: String)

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

    private fun baselineOne(c: Context, s: Src) {
        var max = 0L
        try {
            c.contentResolver.query(s.uri, arrayOf(MediaStore.MediaColumns._ID), null, null, "_id DESC")
                ?.use { if (it.moveToFirst()) max = it.getLong(0) }
        } catch (e: Exception) {}
        Cfg.setLastId(c, s.key, max)
    }

    /** نسجّل آخر رقم موجود، عشان نحفظ الجديد فقط وما ننسخ القديم */
    fun baseline(c: Context) {
        for (s in sources) if (canRead(c, s)) baselineOne(c, s)
    }

    fun register(c: Context) {
        if (observer != null) return
        val obs = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                Thread { saveNew(c) }.start()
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

    @Synchronized
    fun saveNew(c: Context) {
        if (Build.VERSION.SDK_INT < 29) { Cfg.setDiag(c, "الميزة تحتاج أندرويد ١٠ أو أحدث"); return }
        if (!Cfg.mediaEnabled(c)) { Cfg.setDiag(c, "الحفظ مغلق، فعّله من الزر فوق"); return }
        if (!hasPermission(c)) { Cfg.setDiag(c, "صلاحية الصور/الفيديو غير ممنوحة (اختر «السماح بالكل»)"); return }
        var seen = 0
        var wa = 0
        var saved = 0
        var failed = 0
        var err = ""
        for (s in sources) {
            if (!canRead(c, s)) continue
            val last = Cfg.lastId(c, s.key)
            if (last < 0) { baselineOne(c, s); continue }
            var max = last
            try {
                c.contentResolver.query(s.uri, columns(s), "_id > ?", arrayOf(last.toString()), "_id ASC")?.use { cur ->
                    while (cur.moveToNext()) {
                        val id = cur.getLong(0)
                        if (id > max) max = id
                        seen++
                        val name = cur.getString(1) ?: "wa_$id"
                        val mime = cur.getString(2) ?: when (s.kind) { 0 -> "image/jpeg"; 1 -> "video/mp4"; else -> "audio/ogg" }
                        val rel = cur.getString(3) ?: ""
                        val added = cur.getLong(4) * 1000L
                        val dur = if (s.kind == 0) 0L else cur.getLong(5)
                        if (!rel.contains("WhatsApp", true)) continue
                        if (rel.contains("Saved", true) || rel.contains("Sent", true)) continue
                        wa++
                        if (store(c, s, id, name, mime, added, dur, true)) { saved++; Cfg.addSaved(c, 1) } else failed++
                    }
                }
            } catch (e: Exception) {
                err = " | خطأ: " + (e.message ?: e.javaClass.simpleName)
            }
            Cfg.setLastId(c, s.key, max)
        }
        Cfg.setDiag(c, "آخر فحص ${now()}: جديد $seen، من واتساب $wa، انحفظ $saved، فشل $failed$err")
    }

    /** يستورد آخر وسائط واتساب الموجودة أصلاً (للتجربة أو للوسائط اللي نزلت قبل التفعيل) */
    @Synchronized
    fun importRecent(c: Context, perKind: Int = 25): String {
        if (Build.VERSION.SDK_INT < 29) return "الميزة تحتاج أندرويد ١٠ أو أحدث"
        if (!hasPermission(c)) return "امنح صلاحية الصور والفيديو أولاً (زر التفعيل)"
        var seen = 0
        var wa = 0
        var saved = 0
        var err = ""
        for (s in sources) {
            if (!canRead(c, s)) continue
            var n = 0
            try {
                c.contentResolver.query(s.uri, columns(s), null, null, "_id DESC")?.use { cur ->
                    while (cur.moveToNext() && n < perKind) {
                        seen++
                        val id = cur.getLong(0)
                        val name = cur.getString(1) ?: "wa_$id"
                        val mime = cur.getString(2) ?: when (s.kind) { 0 -> "image/jpeg"; 1 -> "video/mp4"; else -> "audio/ogg" }
                        val rel = cur.getString(3) ?: ""
                        val added = cur.getLong(4) * 1000L
                        val dur = if (s.kind == 0) 0L else cur.getLong(5)
                        if (!rel.contains("WhatsApp", true)) continue
                        if (rel.contains("Saved", true) || rel.contains("Sent", true)) continue
                        wa++
                        n++
                        if (Media.find(c, s.kind * 1_000_000_000L + id) != null) continue
                        if (store(c, s, id, name, mime, added, dur, false)) saved++
                    }
                }
            } catch (e: Exception) {
                err = " | خطأ: " + (e.message ?: e.javaClass.simpleName)
            }
        }
        val msg = "فحصت $seen ملف، منها $wa من واتساب، واستوردت $saved جديد$err"
        Cfg.setDiag(c, "استيراد ${now()}: $msg")
        return msg
    }

    private fun store(c: Context, s: Src, id: Long, name: String, mime: String, added: Long, dur: Long, pub: Boolean): Boolean {
        val key = s.kind * 1_000_000_000L + id
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(60)
        val dst = File(Media.dir(c), "${key}_$safe")
        try {
            val ins = c.contentResolver.openInputStream(ContentUris.withAppendedId(s.uri, id)) ?: return false
            ins.use { i -> dst.outputStream().use { o -> i.copyTo(o) } }
        } catch (e: Exception) {
            dst.delete()
            return false
        }
        val t = if (added > 0) added else System.currentTimeMillis()
        val msg = Media.guess(c, s.kind, t)
        val item = MediaItem(key, s.kind, dst.path, name, mime, t, dur, msg?.chat, msg?.time ?: -1L, false)
        Media.add(c, item)
        if (pub) Media.pubCopy(c, item)
        return true
    }
}
