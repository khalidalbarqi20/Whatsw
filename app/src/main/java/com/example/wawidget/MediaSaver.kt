package com.example.wawidget

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore

/** ينسخ صور وفيديوهات واتساب الجديدة أول ما تنزل، قبل لا تنحذف */
object MediaSaver {
    private var observer: ContentObserver? = null

    private val sources = listOf(
        Triple(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false, "media_img"),
        Triple(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, "media_vid")
    )

    fun hasPermission(c: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 33)
            c.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED &&
                c.checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        else
            c.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** نسجّل آخر رقم موجود، عشان نحفظ الجديد فقط وما ننسخ القديم */
    fun baseline(c: Context) {
        for ((uri, _, key) in sources) {
            var max = 0L
            try {
                c.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, "_id DESC")
                    ?.use { if (it.moveToFirst()) max = it.getLong(0) }
            } catch (e: Exception) {}
            Cfg.setLastId(c, key, max)
        }
    }

    fun register(c: Context) {
        if (observer != null) return
        val obs = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                Thread { saveNew(c) }.start()
            }
        }
        observer = obs
        for ((uri, _, _) in sources) c.contentResolver.registerContentObserver(uri, true, obs)
    }

    fun unregister(c: Context) {
        observer?.let { c.contentResolver.unregisterContentObserver(it) }
        observer = null
    }

    @Synchronized
    fun saveNew(c: Context) {
        if (Build.VERSION.SDK_INT < 29 || !Cfg.mediaEnabled(c) || !hasPermission(c)) return
        for ((uri, isVideo, key) in sources) {
            val last = Cfg.lastId(c, key)
            if (last < 0) continue
            var max = last
            val cols = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.MIME_TYPE,
                MediaStore.MediaColumns.RELATIVE_PATH
            )
            try {
                c.contentResolver.query(uri, cols, "_id > ?", arrayOf(last.toString()), "_id ASC")?.use { cur ->
                    while (cur.moveToNext()) {
                        val id = cur.getLong(0)
                        if (id > max) max = id
                        val name = cur.getString(1) ?: "wa_$id"
                        val mime = cur.getString(2) ?: (if (isVideo) "video/mp4" else "image/jpeg")
                        val rel = cur.getString(3) ?: ""
                        if (!rel.contains("WhatsApp", true)) continue
                        if (rel.contains("Saved", true) || rel.contains("Sent", true)) continue
                        if (copy(c, ContentUris.withAppendedId(uri, id), name, mime, isVideo)) Cfg.addSaved(c, 1)
                    }
                }
            } catch (e: Exception) {}
            Cfg.setLastId(c, key, max)
        }
    }

    private fun copy(c: Context, src: Uri, name: String, mime: String, isVideo: Boolean): Boolean {
        return try {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, (if (isVideo) "Movies" else "Pictures") + "/WhatsApp Saved")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val coll = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val dst = c.contentResolver.insert(coll, values) ?: return false
            c.contentResolver.openInputStream(src)?.use { ins ->
                c.contentResolver.openOutputStream(dst)?.use { out -> ins.copyTo(out) }
            }
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            c.contentResolver.update(dst, done, null, null)
            true
        } catch (e: Exception) {
            false
        }
    }
}
