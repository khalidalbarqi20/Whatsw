package com.example.wawidget

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException

/** kind: 0 صورة، 1 فيديو، 2 صوت */
class MediaItem(
    val id: Long, val kind: Int, val file: String, val name: String, val mime: String,
    val time: Long, val dur: Long, val chat: String?, val msgTime: Long, val pub: Boolean,
    val del: Boolean = false
)

object Links {
    private val re = Regex("""(https?://|www\.)[^\s<>"']+""", RegexOption.IGNORE_CASE)
    fun all(t: String): List<String> =
        re.findAll(t).map { it.value.trimEnd('.', ',', ')', '!', '?', '،', ':', ';') }.distinct().toList()
    fun first(t: String): String? = all(t).firstOrNull()
    fun fix(u: String) = if (u.startsWith("www.", true)) "https://$u" else u
}

object Media {
    const val AUTH = "com.example.wawidget.media"
    private const val CAP = 400
    const val CAPTURE_BASE = 5_000_000_000L
    private val lock = Any()

    private fun prefs(c: Context) = c.getSharedPreferences("mediaidx", Context.MODE_PRIVATE)
    fun dir(c: Context): File = File(c.filesDir, "media").apply { mkdirs() }
    private fun tdir(c: Context): File = File(c.cacheDir, "thumbs").apply { mkdirs() }

    fun all(c: Context): List<MediaItem> = synchronized(lock) { allLocked(c) }

    private fun allLocked(c: Context): List<MediaItem> {
        val out = ArrayList<MediaItem>()
        val arr = try { JSONArray(prefs(c).getString("items", "[]")) } catch (e: Exception) { JSONArray() }
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val f = o.getString("f")
            if (!File(f).exists()) continue
            out.add(
                MediaItem(
                    o.getLong("id"), o.getInt("k"), f, o.getString("n"),
                    o.optString("mt", "application/octet-stream"), o.getLong("t"), o.optLong("d", 0L),
                    if (o.has("c")) o.getString("c") else null, o.optLong("mtm", -1L), o.optBoolean("p", false),
                    o.optBoolean("x", false)
                )
            )
        }
        return out.sortedByDescending { it.time }
    }

    private fun save(c: Context, list: List<MediaItem>) {
        val arr = JSONArray()
        for (m in list) {
            val o = JSONObject().put("id", m.id).put("k", m.kind).put("f", m.file).put("n", m.name)
                .put("mt", m.mime).put("t", m.time).put("d", m.dur).put("mtm", m.msgTime).put("p", m.pub).put("x", m.del)
            if (m.chat != null) o.put("c", m.chat)
            arr.put(o)
        }
        prefs(c).edit().putString("items", arr.toString()).apply()
    }

    // مهم: refresh للويدجت دايماً خارج القفل (كان سبب deadlock مع Store)
    fun add(c: Context, m: MediaItem) {
        val added = synchronized(lock) {
            val list = allLocked(c).toMutableList()
            if (list.any { it.id == m.id }) false else {
                list.add(m)
                val sorted = list.sortedByDescending { it.time }
                for (old in sorted.drop(CAP)) File(old.file).delete()
                save(c, sorted.take(CAP))
                true
            }
        }
        if (added) UnreadWidget.refresh(c)
    }

    private fun setPub(c: Context, id: Long) {
        synchronized(lock) {
            save(c, allLocked(c).map {
                if (it.id == id) MediaItem(it.id, it.kind, it.file, it.name, it.mime, it.time, it.dur, it.chat, it.msgTime, true, it.del) else it
            })
        }
    }

    /** الرسالة انحذفت عند الطرف الثاني: نعلّم وسائطها كمحذوفة (تبقى محفوظة عندنا) */
    fun markDeleted(c: Context, chat: String, time: Long) {
        var changed = false
        synchronized(lock) {
            val list = allLocked(c)
            if (list.any { it.chat == chat && it.msgTime == time && !it.del }) {
                save(c, list.map {
                    if (it.chat == chat && it.msgTime == time)
                        MediaItem(it.id, it.kind, it.file, it.name, it.mime, it.time, it.dur, it.chat, it.msgTime, it.pub, true)
                    else it
                })
                changed = true
            }
        }
        if (changed) UnreadWidget.refresh(c)
    }

    /** نشيل نسخ الإشعار المصغّرة لرسالة وصلت لها النسخة الأصلية */
    fun dropCaptures(c: Context, chat: String, msgTime: Long) {
        var changed = false
        synchronized(lock) {
            val list = allLocked(c)
            val keep = list.filter { !(it.id >= CAPTURE_BASE && it.chat == chat && it.msgTime == msgTime) }
            if (keep.size != list.size) {
                for (m in list) if (m !in keep) File(m.file).delete()
                save(c, keep)
                changed = true
            }
        }
        if (changed) UnreadWidget.refresh(c)
    }

    /** صورة التقطناها من الإشعار نفسه، تنربط بالرسالة مباشرة. يرجع رقمها أو -1 */
    fun saveCapture(c: Context, bmp: Bitmap?, uri: Uri?, chat: String, msgTime: Long): Long {
        val id = CAPTURE_BASE + ((msgTime xor chat.hashCode().toLong()) and 0x3FFFFFFFL)
        if (find(c, id) != null) return -1L
        val dst = File(dir(c), "${id}_notif.jpg")
        try {
            var b: Bitmap? = bmp
            if (b == null && uri != null) {
                c.contentResolver.openInputStream(uri)?.use { b = BitmapFactory.decodeStream(it) }
            }
            val bb = b ?: return -1L
            dst.outputStream().use { bb.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        } catch (e: Throwable) {
            dst.delete()
            return -1L
        }
        add(c, MediaItem(id, 0, dst.path, "wa_$msgTime.jpg", "image/jpeg", msgTime, 0L, chat, msgTime, false))
        return id
    }

    fun find(c: Context, id: Long): MediaItem? = all(c).firstOrNull { it.id == id }

    /** وسائط الرسالة: المربوطة بها مباشرة، وإلا غير المربوطة القريبة منها بالوقت ونوعها يطابق نص الرسالة */
    fun forMessage(c: Context, msg: Msg): List<MediaItem> = forMessage(all(c), msg)

    fun forMessage(l: List<MediaItem>, msg: Msg): List<MediaItem> {
        val exact = l.filter { it.chat == msg.chat && it.msgTime == msg.time }
        if (exact.isNotEmpty()) return exact.sortedBy { it.time }
        return l.filter {
            it.chat == null && looksLike(it.kind, msg.text) && Math.abs(it.time - msg.time) <= 600_000L
        }.sortedBy { it.time }
    }

    fun clear(c: Context) {
        synchronized(lock) {
            for (m in allLocked(c)) File(m.file).delete()
            prefs(c).edit().remove("items").apply()
            tdir(c).listFiles()?.forEach { it.delete() }
        }
        UnreadWidget.refresh(c)
    }

    // ---- ربط الوسيط برسالته ----
    private fun looksLike(kind: Int, t: String): Boolean {
        val s = t.lowercase()
        val keys = when (kind) {
            0 -> listOf("📷", "photo", "image", "صورة")
            1 -> listOf("🎥", "📹", "video", "فيديو")
            else -> listOf("🎤", "🎵", "🎧", "voice", "audio", "صوت")
        }
        return keys.any { s.contains(it) }
    }

    /** نوع الوسيط حسب نص إشعار الرسالة: 0 صورة، 1 فيديو، 2 صوت، -1 ما هي وسيط */
    fun kindOf(t: String): Int = when {
        looksLike(0, t) -> 0
        looksLike(1, t) -> 1
        looksLike(2, t) -> 2
        else -> -1
    }

    fun guess(c: Context, kind: Int, time: Long): Msg? {
        val msgs = Store.load(c) + Store.mediaLog(c)
        val best = msgs.filter { looksLike(kind, it.text) && Math.abs(it.time - time) <= 600_000L }
            .minByOrNull { Math.abs(it.time - time) }
        return best ?: msgs.filter { Math.abs(it.time - time) <= 20_000L }
            .minByOrNull { Math.abs(it.time - time) }
    }

    fun fmtDur(ms: Long): String {
        if (ms <= 0) return ""
        val s = ms / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }

    fun fileUri(c: Context, m: MediaItem): Uri =
        Uri.parse("content://$AUTH/" + Uri.encode(File(m.file).name))

    // ---- المصغرات ----
    private fun scaleDown(b: Bitmap, px: Int): Bitmap {
        val mx = maxOf(b.width, b.height)
        if (mx <= px) return b
        val f = px.toFloat() / mx
        return Bitmap.createScaledBitmap(
            b, (b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1), true
        )
    }

    fun thumb(c: Context, m: MediaItem, px: Int): Bitmap? {
        if (m.kind == 2) return null
        val cf = File(tdir(c), "${m.id}_$px.jpg")
        if (cf.exists()) BitmapFactory.decodeFile(cf.path)?.let { return it }
        val bmp: Bitmap? = try {
            if (m.kind == 0) {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(m.file, o)
                var s = 1
                while (o.outWidth / (s * 2) >= px && o.outHeight / (s * 2) >= px) s *= 2
                val o2 = BitmapFactory.Options().apply { inSampleSize = s }
                BitmapFactory.decodeFile(m.file, o2)?.let { scaleDown(it, px) }
            } else {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(m.file)
                    r.getFrameAtTime(0)?.let { scaleDown(it, px) }
                } finally {
                    r.release()
                }
            }
        } catch (e: Throwable) {
            null
        }
        if (bmp != null) {
            try { cf.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) } } catch (e: Exception) {}
        }
        return bmp
    }

    // ---- بيانات الوسيط: الاسم، الحجم، تاريخ ومكان الالتقاط ----
    class Meta(val full: String, val compact: String, val lat: Double?, val lon: Double?)

    private fun fmtSize(b: Long): String = when {
        b >= 1024L * 1024 -> "%.1f MB".format(b / 1048576.0)
        b >= 1024 -> "%.0f KB".format(b / 1024.0)
        else -> "$b B"
    }

    fun meta(c: Context, m: MediaItem): Meta {
        val size = fmtSize(File(m.file).length())
        var taken: String? = null
        var lat: Double? = null
        var lon: Double? = null
        var dims = ""
        try {
            if (m.kind == 0) {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(m.file, o)
                if (o.outWidth > 0) dims = "${o.outWidth}×${o.outHeight}"
                val ex = android.media.ExifInterface(m.file)
                taken = ex.getAttribute(android.media.ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?: ex.getAttribute(android.media.ExifInterface.TAG_DATETIME)
                val ll = FloatArray(2)
                if (ex.getLatLong(ll)) { lat = ll[0].toDouble(); lon = ll[1].toDouble() }
            } else {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(m.file)
                    taken = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)
                    val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    if (w != null && h != null) dims = "${w}×${h}"
                    val loc = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION)
                    val mt = if (loc != null) Regex("([+-]\\d+(?:\\.\\d+)?)([+-]\\d+(?:\\.\\d+)?)").find(loc) else null
                    if (mt != null) { lat = mt.groupValues[1].toDouble(); lon = mt.groupValues[2].toDouble() }
                } finally {
                    r.release()
                }
            }
        } catch (e: Throwable) {
        }
        val takenTxt = taken?.let { if (m.kind == 0) it.replaceFirst(':', '-').replaceFirst(':', '-') else it }
            ?: "غير متوفر (واتساب يحذفه غالباً)"
        val locTxt = if (lat != null && lon != null) "%.5f, %.5f".format(lat, lon) else "غير متوفر (واتساب يحذف الموقع)"
        val full = buildString {
            append("الاسم: ").append(m.name).append('\n')
            append("الحجم: ").append(size)
            if (dims.isNotEmpty()) append("   الأبعاد: ").append(dims)
            if (m.dur > 0) append("   المدة: ").append(fmtDur(m.dur))
            append('\n').append("تاريخ الالتقاط: ").append(takenTxt)
            append('\n').append("وصل: ").append(Store.fmtFull(m.time))
            append('\n').append("الموقع: ").append(locTxt)
        }
        val compact = m.name + " • " + size + (if (dims.isNotEmpty()) " • $dims" else "") +
            "\nالتقاط: " + (taken?.let { if (m.kind == 0) it.replaceFirst(':', '-').replaceFirst(':', '-') else it } ?: "—") +
            "  الموقع: " + (if (lat != null && lon != null) "%.4f, %.4f".format(lat, lon) else "—")
        return Meta(full, compact, lat, lon)
    }

    // ---- نسخة في المعرض ----
    fun pubCopy(c: Context, m: MediaItem): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        return try {
            val coll: Uri
            val base: String
            when (m.kind) {
                0 -> { coll = MediaStore.Images.Media.EXTERNAL_CONTENT_URI; base = "Pictures" }
                1 -> { coll = MediaStore.Video.Media.EXTERNAL_CONTENT_URI; base = "Movies" }
                else -> { coll = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI; base = "Music" }
            }
            val v = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, m.name)
                put(MediaStore.MediaColumns.MIME_TYPE, m.mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$base/WhatsApp Saved")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val dst = c.contentResolver.insert(coll, v) ?: return false
            File(m.file).inputStream().use { ins ->
                c.contentResolver.openOutputStream(dst)?.use { out -> ins.copyTo(out) }
            }
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            c.contentResolver.update(dst, done, null, null)
            setPub(c, m.id)
            true
        } catch (e: Exception) {
            false
        }
    }
}

/** تشغيل الصوتيات داخل الويدجت */
object Player {
    private var mp: MediaPlayer? = null
    private var playing = -1L

    fun isPlaying(id: Long) = playing == id && (try { mp?.isPlaying == true } catch (e: Exception) { false })

    fun stop() {
        try { mp?.release() } catch (e: Exception) {}
        mp = null
        playing = -1L
    }

    fun toggle(c: Context, m: MediaItem) {
        val cur = mp
        if (cur != null && playing == m.id) {
            try { if (cur.isPlaying) cur.pause() else cur.start() } catch (e: Exception) { stop() }
            return
        }
        stop()
        val p = MediaPlayer()
        try {
            p.setDataSource(m.file)
            p.setOnCompletionListener { stop(); UnreadWidget.refresh(c.applicationContext) }
            p.prepare()
            p.start()
            mp = p
            playing = m.id
        } catch (e: Exception) {
            try { p.release() } catch (x: Exception) {}
            mp = null
            playing = -1L
        }
    }
}

/** يسمح لتطبيقات العرض الخارجية بقراءة ملفات الوسائط المحفوظة */
class MediaProvider : ContentProvider() {
    override fun onCreate() = true

    private fun fileOf(uri: Uri): File? {
        val ctx = context ?: return null
        val n = uri.lastPathSegment ?: return null
        val f = File(Media.dir(ctx), n)
        return if (f.exists() && f.parentFile == Media.dir(ctx)) f else null
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val f = fileOf(uri) ?: throw FileNotFoundException()
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? {
        val f = fileOf(uri) ?: return null
        val cur = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
        cur.addRow(arrayOf<Any>(f.name, f.length()))
        return cur
    }

    override fun getType(uri: Uri): String? {
        val ext = (uri.lastPathSegment ?: "").substringAfterLast('.', "").lowercase()
        return when (ext) {
            "opus", "ogg" -> "audio/ogg"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        }
    }

    override fun insert(uri: Uri, v: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}
