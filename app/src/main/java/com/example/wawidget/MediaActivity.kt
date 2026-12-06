package com.example.wawidget

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView

/** معرض الوسائط داخل التطبيق: صور، فيديو، صوت (كلها محلية، ما تفتح واتساب ولا تظهر للطرف الثاني) */
class MediaActivity : Activity() {
    private lateinit var frame: FrameLayout
    private var items = listOf<MediaItem>()
    private var mp: MediaPlayer? = null
    private var vv: VideoView? = null
    private var inViewer = false
    private var directOpen = false
    private val handler = Handler(Looper.getMainLooper())

    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    private fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        frame = FrameLayout(this)
        setContentView(frame)
        items = Media.all(this)
        val mid = intent.getLongExtra("mid", -1L)
        if (mid >= 0 && items.any { it.id == mid }) showViewer(mid, true) else showGrid()
    }

    override fun onPause() {
        super.onPause()
        try { mp?.pause() } catch (e: Exception) {}
        try { vv?.pause() } catch (e: Exception) {}
    }

    override fun onDestroy() {
        super.onDestroy()
        stopAudio()
        try { vv?.stopPlayback() } catch (e: Exception) {}
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (inViewer && !directOpen) showGrid() else super.onBackPressed()
    }

    private fun stopAudio() {
        try { mp?.release() } catch (e: Exception) {}
        mp = null
    }

    // ---------------- الشبكة ----------------
    private fun showGrid() {
        stopAudio()
        try { vv?.stopPlayback() } catch (e: Exception) {}
        vv = null
        inViewer = false
        items = Media.all(this)
        frame.removeAllViews()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        root.addView(TextView(this).apply {
            text = "الوسائط المحفوظة (${items.size})"
            textSize = 18f
            setPadding(0, 0, 0, dp(8))
        })

        if (items.isEmpty()) {
            root.addView(TextView(this).apply {
                text = "ما فيه وسائط محفوظة بعد.\nفعّل «حفظ الصور والفيديو والصوتيات» من الشاشة الرئيسية."
                textSize = 15f
            })
        } else {
            val grid = GridView(this).apply {
                numColumns = 3
                horizontalSpacing = dp(4)
                verticalSpacing = dp(4)
                stretchMode = GridView.STRETCH_COLUMN_WIDTH
                adapter = gridAdapter()
                setOnItemClickListener { _, _, pos, _ -> showViewer(items[pos].id, false) }
            }
            root.addView(grid, LinearLayout.LayoutParams(MATCH, 0, 1f))
        }
        frame.addView(root, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    private fun gridAdapter() = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(p: Int): Any = items[p]
        override fun getItemId(p: Int) = items[p].id

        override fun getView(p: Int, v: View?, parent: ViewGroup?): View {
            val m = items[p]
            val cell = (v as? FrameLayout) ?: FrameLayout(this@MediaActivity).apply {
                layoutParams = AbsListView.LayoutParams(AbsListView.LayoutParams.MATCH_PARENT, dp(110))
                setBackgroundColor(Color.parseColor("#33808080"))
                addView(ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP },
                    FrameLayout.LayoutParams(MATCH, MATCH))
                addView(TextView(context).apply { textSize = 28f; gravity = Gravity.CENTER; setTextColor(Color.WHITE) },
                    FrameLayout.LayoutParams(MATCH, MATCH))
                addView(TextView(context).apply {
                    textSize = 10f
                    setTextColor(Color.WHITE)
                    setBackgroundColor(Color.parseColor("#99000000"))
                    setSingleLine()
                }, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
            }
            val img = cell.getChildAt(0) as ImageView
            val badge = cell.getChildAt(1) as TextView
            val cap = cell.getChildAt(2) as TextView
            img.setImageBitmap(null)
            img.tag = m.id
            if (m.del) { cell.setBackgroundColor(Color.parseColor("#E53935")); cell.setPadding(dp(2), dp(2), dp(2), dp(2)) }
            else { cell.setBackgroundColor(Color.parseColor("#33808080")); cell.setPadding(0, 0, 0, 0) }
            badge.text = when (m.kind) { 1 -> "▶"; 2 -> "🎵"; else -> "" }
            cap.text = if (m.del) "🚫 محذوفة" else (m.chat ?: "").take(14) + (if (m.kind > 0) " " + Media.fmtDur(m.dur) else "")
            if (m.kind != 2) {
                Thread {
                    val b = Media.thumb(this@MediaActivity, m, 200)
                    if (b != null) handler.post { if (img.tag == m.id) img.setImageBitmap(b) }
                }.start()
            }
            return cell
        }
    }

    // ---------------- العارض ----------------
    private fun showViewer(id: Long, direct: Boolean) {
        stopAudio()
        try { vv?.stopPlayback() } catch (e: Exception) {}
        vv = null
        inViewer = true
        directOpen = direct
        if (items.isEmpty()) items = Media.all(this)
        val idx = items.indexOfFirst { it.id == id }
        if (idx < 0) { showGrid(); return }
        val m = items[idx]

        frame.removeAllViews()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#111111"))
        }
        root.addView(TextView(this).apply {
            text = (m.chat ?: "وسائط") + "  —  " + Store.fmtFull(m.time)
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(12), dp(12), dp(8))
        })

        val meta = try { Media.meta(this, m) } catch (e: Throwable) { null }
        val red = Color.parseColor("#E53935")
        if (meta != null || m.del) {
            root.addView(TextView(this).apply {
                text = (if (m.del) "🚫 محذوفة من الطرف الآخر\n" else "") + (meta?.full ?: "")
                textSize = 12f
                setTextColor(if (m.del) red else Color.LTGRAY)
                setPadding(dp(12), 0, dp(12), dp(8))
            })
        }

        val body = FrameLayout(this)
        if (m.del) { body.setBackgroundColor(red); body.setPadding(dp(3), dp(3), dp(3), dp(3)) }
        root.addView(body, LinearLayout.LayoutParams(MATCH, 0, 1f))

        when (m.kind) {
            0 -> {
                val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(Color.parseColor("#111111")) }
                body.addView(iv, FrameLayout.LayoutParams(MATCH, MATCH))
                Thread {
                    val b = Media.thumb(this, m, 1600)
                    handler.post {
                        if (b != null) iv.setImageBitmap(b)
                        else Toast.makeText(this, "تعذّر عرض الصورة", Toast.LENGTH_SHORT).show()
                    }
                }.start()
            }
            1 -> {
                val v = VideoView(this)
                vv = v
                val mc = MediaController(this)
                mc.setAnchorView(body)
                v.setMediaController(mc)
                body.addView(v, FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER))
                v.setVideoPath(m.file)
                v.setOnPreparedListener { it.start() }
                v.setOnErrorListener { _, _, _ ->
                    Toast.makeText(this, "تعذّر تشغيل الفيديو", Toast.LENGTH_SHORT).show()
                    true
                }
            }
            else -> {
                val col = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setBackgroundColor(Color.parseColor("#111111"))
                }
                col.addView(TextView(this).apply { text = "🎵"; textSize = 72f; gravity = Gravity.CENTER })
                col.addView(TextView(this).apply {
                    text = "رسالة صوتية  " + Media.fmtDur(m.dur)
                    textSize = 18f
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    setPadding(0, 0, 0, dp(16))
                })
                val play = Button(this)
                play.text = "▶ تشغيل"
                play.setOnClickListener { toggleAudio(m, play) }
                col.addView(play)
                body.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
            }
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        fun w(t: String, f: () -> Unit) = Button(this).apply {
            text = t
            setOnClickListener { f() }
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        }
        bar.addView(w("‹") { if (idx > 0) showViewer(items[idx - 1].id, direct) })
        if (meta?.lat != null && meta.lon != null) {
            bar.addView(w("الموقع") {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${meta.lat},${meta.lon}?q=${meta.lat},${meta.lon}")))
                } catch (e: Exception) {
                    Toast.makeText(this, "ما فيه تطبيق خرائط", Toast.LENGTH_SHORT).show()
                }
            })
        }
        bar.addView(w("حفظ بالمعرض") {
            if (m.pub) Toast.makeText(this, "محفوظة مسبقاً في «WhatsApp Saved»", Toast.LENGTH_SHORT).show()
            else Thread {
                val ok = Media.pubCopy(this, m)
                handler.post {
                    Toast.makeText(this, if (ok) "تم الحفظ في «WhatsApp Saved»" else "تعذّر الحفظ", Toast.LENGTH_SHORT).show()
                }
            }.start()
        })
        bar.addView(w(if (direct) "إغلاق" else "الشبكة") { if (direct) finish() else showGrid() })
        bar.addView(w("›") { if (idx < items.size - 1) showViewer(items[idx + 1].id, direct) })
        root.addView(bar)

        frame.addView(root, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    private fun toggleAudio(m: MediaItem, btn: Button) {
        val cur = mp
        if (cur != null) {
            try {
                if (cur.isPlaying) { cur.pause(); btn.text = "▶ تشغيل" } else { cur.start(); btn.text = "⏸ إيقاف" }
            } catch (e: Exception) { stopAudio(); btn.text = "▶ تشغيل" }
            return
        }
        val p = MediaPlayer()
        try {
            p.setDataSource(m.file)
            p.prepare()
            p.setOnCompletionListener { btn.text = "▶ تشغيل"; stopAudio() }
            p.start()
            mp = p
            btn.text = "⏸ إيقاف"
        } catch (e: Exception) {
            try { p.release() } catch (x: Exception) {}
            Toast.makeText(this, "تعذّر تشغيل الصوت", Toast.LENGTH_SHORT).show()
        }
    }
}
