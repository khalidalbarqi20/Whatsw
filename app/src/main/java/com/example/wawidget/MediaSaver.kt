package com.example.wawidget

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File

/** ينسخ صور وفيديوهات وصوتيات واتساب الجديدة أول ما تنزل، ويحفظها داخل التطبيق عشان تظهر في الويدجت حتى لو انحذفت */
object MediaSaver {
    private var observer: ContentObserver? = null
    private var appCtx: Context? = null
    private val h = Handler(Looper.getMainLooper())

    private class Src(val uri: Uri, val kind: Int, val key: String)
    private class FRow(val id: Long, val name: String, val mime: String, val added: Long, val dur: Long)
    private class FFile(val f: File, val kind: Int)

    private val sources = listOf(
        Src(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, 0, "media_img"),
        Src(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, 1, "media_vid"),
        Src(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, 2, "media_aud")
    )

    // مجلدات واتساب الفعلية (نقرأها مباشرة لو صلاحية «كل الملفات» مفعّلة، حتى لو الوسائط مخفية من المعرض)
    private val waRoots = listOf(
        "Android/media/com.whatsapp/WhatsApp/Media",
        "Android/media/com.whatsapp.w4b/WhatsApp Business/Media",
        "WhatsApp/Media",
        "WhatsApp Business/Media"
    )

    fun hasPermission(c: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 33)
            c.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED &&
                c.checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        else
            c.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** صلاحية «الوصول لكل الملفات» (أندرويد ١١+) */
    fun hasAllFiles(c: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else hasPermission(c)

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

    // ---------------- قراءة مباشرة من مجلدات واتساب ----------------
    private fun kindOfFile(f: File): Int {
        val n = f.name.lowercase()
        return when {
            n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp") -> 0
            n.endsWith(".mp4") || n.endsWith(".3gp") || n.endsWith(".mkv") -> 1
            n.endsWith(".opus") || n.endsWith(".ogg") || n.endsWith(".m4a") || n.endsWith(".mp3") ||
                n.endsWith(".aac") || n.endsWith(".amr") -> 2
            else -> -1
        }
    }

    private fun walk(d: File, minMs: Long, out: MutableList<FFile>, depth: Int) {
        if (depth > 4) return
        val list: Array<File>? = try { d.listFiles() } catch (e: Throwable) { null }
        if (list == null) return
        for (f in list) {
            val n = f.name
            if (n.startsWith(".")) continue
            if (f.isDirectory) {
                if (n.equals("Sent", true) || n.equals("Private", true) ||
                    n.contains("Stickers", true) || n.contains("Profile", true) || n.contains("Statuses", true)
                ) continue
                walk(f, minMs, out, depth + 1)
            } else {
                if (f.lastModified() < minMs) continue
                val k = kindOfFile(f)
                if (k < 0 || f.length() == 0L) continue
                out.add(FFile(f, k))
            }
        }
    }

    private fun scanFiles(minMs: Long, maxN: Int): List<FFile> {
        val out = ArrayList<FFile>()
        val base = Environment.getExternalStorageDirectory()
        for (r in waRoots) walk(File(base, r), minMs, out, 0)
        return out.sortedByDescending { it.f.lastModified() }.take(maxN)
    }

    private fun fileKey(ff: FFile): Long =
        ff.kind * 1_000_000_000L + 500_000_000L + (ff.f.path.hashCode().toLong() and 0x0FFFFFFFL)

    private fun durOf(path: String): Long =
        try {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(path)
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            } finally {
                r.release()
            }
        } catch (e: Throwable) {
            0L
        }

    private fun storeFile(c: Context, ff: FFile, pub: Boolean, link: Msg?): Boolean {
        val f = ff.f
        val key = fileKey(ff)
        val safe = f.name.replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(60)
        val dst = File(Media.dir(c), "${key}_$safe")
        try {
            f.inputStream().use { i -> dst.outputStream().use { o -> i.copyTo(o) } }
            if (dst.length() == 0L) { dst.delete(); return false }
        } catch (e: Throwable) {
            dst.delete()
            return false
        }
        val t = f.lastModified().let { if (it > 0) it else System.currentTimeMillis() }
        val dflt = when (ff.kind) { 0 -> "image/jpeg"; 1 -> "video/mp4"; else -> "audio/ogg" }
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: dflt
        val dur = if (ff.kind == 0) 0L else durOf(dst.path)
        val msg = link ?: Media.guess(c, ff.kind, t)
        val item = MediaItem(key, ff.kind, dst.path, f.name, mime, t, dur, msg?.chat, msg?.time ?: -1L, false, msg?.deleted == true)
        Media.add(c, item)
        if (msg != null) Media.dropCaptures(c, msg.chat, msg.time)
        if (pub) Media.pubCopy(c, item)
        return true
    }

    // ---------------- قراءة من المعرض (MediaStore) ----------------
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
     * يفحص آخر ملفات واتساب (مباشرة من المجلدات لو «كل الملفات» مفعّلة، ومن المعرض) ويحفظ اللي ما انحفظ.
     */
    @Synchronized
    fun saveNew(c: Context) {
        if (Build.VERSION.SDK_INT < 29) { Cfg.setDiag(c, "الميزة تحتاج أندرويد ١٠ أو أحدث"); return }
        if (!Cfg.mediaEnabled(c)) { Cfg.setDiag(c, "الحفظ مغلق، فعّله من الزر فوق"); return }
        val allFiles = hasAllFiles(c)
        if (!hasPermission(c) && !allFiles) { Cfg.setDiag(c, "صلاحية الصور/الفيديو غير ممنوحة (اختر «السماح بالكل»)"); return }
        var since = Cfg.mediaSince(c)
        if (since <= 0L) {
            since = System.currentTimeMillis() - 10 * 60_000L
            Cfg.setMediaSince(c, since)
        }
        val items = Media.all(c)
        val existing = items.map { it.id }.toHashSet()
        val names = items.map { "${it.kind}|${it.name}" }.toHashSet()
        var fresh = 0
        var saved = 0
        var failed = 0
        var err = ""

        if (allFiles) {
            try {
                for (ff in scanFiles(since - 2 * 60_000L, 60)) {
                    val key = fileKey(ff)
                    val nk = "${ff.kind}|${ff.f.name}"
                    if (key in existing || nk in names) continue
                    // الملف لسا يُكتب؟ ننتظر الفحص الجاي
                    if (System.currentTimeMillis() - ff.f.lastModified() < 1500) continue
                    fresh++
                    if (storeFile(c, ff, true, null)) {
                        saved++
                        existing.add(key)
                        names.add(nk)
                        Cfg.addSaved(c, 1)
                    } else failed++
                }
            } catch (e: Throwable) {
                err = " | خطأ ملفات: " + (e.message ?: e.javaClass.simpleName)
            }
        }

        for (s in sources) {
            if (!canRead(c, s)) continue
            try {
                for (r in recent(c, s, since - 2 * 60_000L, 60, 400)) {
                    val key = s.kind * 1_000_000_000L + r.id
                    val nk = "${s.kind}|${r.name}"
                    if (key in existing || nk in names) continue
                    fresh++
                    if (store(c, s, r, true, null)) {
                        saved++
                        existing.add(key)
                        names.add(nk)
                        Cfg.addSaved(c, 1)
                    } else failed++
                }
            } catch (e: Throwable) {
                err += " | خطأ: " + (e.message ?: e.javaClass.simpleName)
            }
        }
        Cfg.setDiag(c, "آخر فحص ${now()}: ملفات جديدة $fresh، انحفظ $saved، فشل $failed$err")
    }

    /**
     * يستورد وسائط واتساب الموجودة أصلاً.
     * chats = null: الكل. غير كذا: فقط الوسائط اللي تنطبق على رسائل وسائط من هذي المحادثات (بالوقت).
     */
    @Synchronized
    fun importRecent(c: Context, chats: Set<String>? = null): String {
        if (Build.VERSION.SDK_INT < 29) return "الميزة تحتاج أندرويد ١٠ أو أحدث"
        val allFiles = hasAllFiles(c)
        if (!hasPermission(c) && !allFiles) return "امنح صلاحية الصور والفيديو أولاً (زر التفعيل)"
        val items = Media.all(c)
        val existing = items.map { it.id }.toHashSet()
        val names = items.map { "${it.kind}|${it.name}" }.toHashSet()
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

        if (allFiles) {
            try {
                for (ff in scanFiles(minAdded, if (chats != null) 1000 else 200)) {
                    seen++
                    val key = fileKey(ff)
                    val nk = "${ff.kind}|${ff.f.name}"
                    if (key in existing || nk in names) continue
                    var link: Msg? = null
                    if (chats != null) {
                        val t = ff.f.lastModified()
                        link = pool.filter { Media.kindOf(it.text) == ff.kind && Math.abs(it.time - t) <= 600_000L }
                            .minByOrNull { Math.abs(it.time - t) }
                        if (link == null || link.chat !in chats) { skipped++; continue }
                    }
                    if (storeFile(c, ff, false, link)) {
                        saved++
                        existing.add(key)
                        names.add(nk)
                    }
                }
            } catch (e: Throwable) {
                err = " | خطأ ملفات: " + (e.message ?: e.javaClass.simpleName)
            }
        }

        for (s in sources) {
            if (!canRead(c, s)) continue
            try {
                val rows = recent(c, s, minAdded, if (chats != null) 1000 else 130, 5000)
                for (r in rows) {
                    seen++
                    val key = s.kind * 1_000_000_000L + r.id
                    val nk = "${s.kind}|${r.name}"
                    if (key in existing || nk in names) continue
                    var link: Msg? = null
                    if (chats != null) {
                        link = pool.filter { Media.kindOf(it.text) == s.kind && Math.abs(it.time - r.added) <= 600_000L }
                            .minByOrNull { Math.abs(it.time - r.added) }
                        if (link == null || link.chat !in chats) { skipped++; continue }
                    }
                    if (store(c, s, r, false, link)) {
                        saved++
                        existing.add(key)
                        names.add(nk)
                    }
                }
            } catch (e: Throwable) {
                err += " | خطأ: " + (e.message ?: e.javaClass.simpleName)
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
        val item = MediaItem(key, s.kind, dst.path, r.name, r.mime, t, r.dur, msg?.chat, msg?.time ?: -1L, false, msg?.deleted == true)
        Media.add(c, item)
        if (msg != null) Media.dropCaptures(c, msg.chat, msg.time)
        if (pub) Media.pubCopy(c, item)
        return true
    }
}
