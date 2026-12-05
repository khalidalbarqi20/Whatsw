package com.example.wawidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService

class UnreadWidget : AppWidgetProvider() {

    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) {
        for (id in ids) m.updateAppWidget(id, build(c))
        notifyLists(c, m, ids)
    }

    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            ACT_MODE -> {
                Cfg.setMode(c, 1 - Cfg.mode(c)); Cfg.setPage(c, 0); Cfg.clearDetail(c); refresh(c)
            }
            ACT_PREV -> { Cfg.setPage(c, (Cfg.page(c) - 1).coerceAtLeast(0)); refresh(c) }
            ACT_NEXT -> { Cfg.setPage(c, Cfg.page(c) + 1); refresh(c) }
            ACT_OPEN -> {
                val chat = i.getStringExtra("chat")
                if (chat != null) { Cfg.setDetail(c, chat, i.getLongExtra("t", 0L)); refresh(c) }
            }
            ACT_BACK -> { Cfg.clearDetail(c); refresh(c) }
            else -> super.onReceive(c, i)
        }
    }

    companion object {
        const val ACT_MODE = "com.example.wawidget.MODE"
        const val ACT_PREV = "com.example.wawidget.PREV"
        const val ACT_NEXT = "com.example.wawidget.NEXT"
        const val ACT_OPEN = "com.example.wawidget.OPEN"
        const val ACT_BACK = "com.example.wawidget.BACK"

        private fun rid(c: Context, name: String) = c.resources.getIdentifier(name, "id", c.packageName)

        private fun colIds(c: Context, suffix: String) =
            IntArray(Cfg.MAX_COLS) { rid(c, "c${it + 1}_$suffix") }

        private fun lists(c: Context) = intArrayOf(R.id.list, R.id.detail_list) + colIds(c, "list")

        private fun notifyLists(c: Context, m: AppWidgetManager, ids: IntArray) {
            for (l in lists(c)) m.notifyAppWidgetViewDataChanged(ids, l)
        }

        private fun adapter(c: Context, kind: String, idx: Int): Intent =
            Intent(c, WidgetService::class.java).apply {
                // رابط فريد في كل تحديث يجبر اللانشر على إعادة بناء القائمة
                data = Uri.parse("wa://w/$kind/$idx/" + System.currentTimeMillis())
            }

        private fun act(c: Context, action: String, code: Int): PendingIntent =
            PendingIntent.getBroadcast(
                c, code, Intent(c, UnreadWidget::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

        private fun openTemplate(c: Context): PendingIntent =
            PendingIntent.getBroadcast(
                c, 100, Intent(c, UnreadWidget::class.java).setAction(ACT_OPEN),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

        fun build(c: Context): RemoteViews {
            val rv = RemoteViews(c.packageName, R.layout.widget)
            val th = Cfg.theme(c)
            val n = Store.load(c).size
            val d = Cfg.detail(c)
            val dm = d?.let { Store.find(c, it.first, it.second) }
            if (d != null && dm == null) Cfg.clearDetail(c)
            val mode = Cfg.mode(c)

            rv.setInt(R.id.bgimg, "setColorFilter", th.bg)
            rv.setInt(R.id.bgimg, "setImageAlpha", Cfg.alpha255(c))

            rv.setTextViewText(R.id.title, "غير المقروءة ($n)")
            rv.setTextColor(R.id.title, th.accent)
            rv.setOnClickPendingIntent(
                R.id.title,
                PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            )

            // نخفي كل شي ثم نظهر المطلوب
            for (v in intArrayOf(R.id.list, R.id.panel_cols, R.id.panel_detail, R.id.empty,
                R.id.btn_prev, R.id.page_lbl, R.id.btn_next, R.id.btn_mode)) {
                rv.setViewVisibility(v, View.GONE)
            }

            if (dm != null) {
                // ---- قراءة رسالة كاملة ----
                rv.setViewVisibility(R.id.panel_detail, View.VISIBLE)
                rv.setTextViewText(R.id.detail_title, dm.chat)
                rv.setTextViewTextSize(R.id.detail_title, TypedValue.COMPLEX_UNIT_SP, maxOf(Cfg.fontSp(c), 12).toFloat())
                rv.setTextColor(R.id.detail_title, th.fg)
                rv.setTextViewText(R.id.detail_time, (if (dm.deleted) "🚫 محذوفة  " else "") + Store.fmtFull(dm.time))
                rv.setTextColor(R.id.detail_time, th.accent)
                rv.setTextColor(R.id.btn_back, th.accent)
                rv.setOnClickPendingIntent(R.id.btn_back, act(c, ACT_BACK, 5))
                rv.setRemoteAdapter(R.id.detail_list, adapter(c, "detail", 0))
                return rv
            }

            // زر تبديل الوضع
            rv.setViewVisibility(R.id.btn_mode, View.VISIBLE)
            rv.setTextViewText(R.id.btn_mode, if (mode == 0) "أعمدة" else "قائمة")
            rv.setTextColor(R.id.btn_mode, th.accent)
            rv.setOnClickPendingIntent(R.id.btn_mode, act(c, ACT_MODE, 1))

            if (n == 0) {
                rv.setViewVisibility(R.id.empty, View.VISIBLE)
                rv.setTextColor(R.id.empty, th.sub)
                return rv
            }

            if (mode == 0) {
                rv.setViewVisibility(R.id.list, View.VISIBLE)
                rv.setRemoteAdapter(R.id.list, adapter(c, "list", 0))
                rv.setPendingIntentTemplate(R.id.list, openTemplate(c))
                return rv
            }

            // ---- وضع الأعمدة: كل عمود شخص ----
            val persons = Store.summaries(c)
            val cols = Cfg.cols(c)
            val pages = maxOf(1, (persons.size + cols - 1) / cols)
            val page = Cfg.page(c).coerceIn(0, pages - 1)
            Cfg.setPage(c, page)

            rv.setViewVisibility(R.id.panel_cols, View.VISIBLE)
            rv.setViewVisibility(R.id.btn_prev, View.VISIBLE)
            rv.setViewVisibility(R.id.page_lbl, View.VISIBLE)
            rv.setViewVisibility(R.id.btn_next, View.VISIBLE)
            rv.setTextViewText(R.id.page_lbl, "${page + 1}/$pages")
            rv.setTextColor(R.id.page_lbl, th.accent)
            rv.setTextColor(R.id.btn_prev, th.accent)
            rv.setTextColor(R.id.btn_next, th.accent)
            rv.setOnClickPendingIntent(R.id.btn_prev, act(c, ACT_PREV, 2))
            rv.setOnClickPendingIntent(R.id.btn_next, act(c, ACT_NEXT, 3))

            val boxes = colIds(c, "box")
            val names = colIds(c, "name")
            val lists = colIds(c, "list")
            val sp = Cfg.fontSp(c).toFloat()
            val nameChars = when { cols >= 16 -> 3; cols >= 8 -> 7; else -> 14 }
            for (k in 0 until Cfg.MAX_COLS) {
                val pi = page * cols + k
                when {
                    k >= cols -> rv.setViewVisibility(boxes[k], View.GONE)
                    pi >= persons.size -> rv.setViewVisibility(boxes[k], View.INVISIBLE)
                    else -> {
                        val p = persons[pi]
                        rv.setViewVisibility(boxes[k], View.VISIBLE)
                        val nm = if (cols >= 8) "${p.chat.take(nameChars)} ${p.count}" else "${p.chat.take(nameChars)} (${p.count})"
                        rv.setTextViewText(names[k], nm)
                        rv.setTextViewTextSize(names[k], TypedValue.COMPLEX_UNIT_SP, sp)
                        rv.setTextColor(names[k], th.fg)
                        rv.setRemoteAdapter(lists[k], adapter(c, "col", k))
                        rv.setPendingIntentTemplate(lists[k], openTemplate(c))
                    }
                }
            }
            return rv
        }

        fun refresh(c: Context) {
            val m = AppWidgetManager.getInstance(c)
            val ids = m.getAppWidgetIds(ComponentName(c, UnreadWidget::class.java))
            if (ids.isEmpty()) return
            for (id in ids) m.updateAppWidget(id, build(c))
            notifyLists(c, m, ids)
        }
    }
}

class WidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        val seg = intent.data?.pathSegments ?: emptyList()
        return Factory(applicationContext, seg.getOrNull(0) ?: "list", seg.getOrNull(1)?.toIntOrNull() ?: 0)
    }
}

class Row(val chat: String, val time: Long, val text: String, val deleted: Boolean)

class Factory(private val c: Context, private val kind: String, private val idx: Int) :
    RemoteViewsService.RemoteViewsFactory {

    private var rows = listOf<Row>()

    private fun load(): List<Row> = when (kind) {
        "list" -> Store.messages(c).map { Row(it.chat, it.time, it.text, it.deleted) }
        "col" -> {
            val persons = Store.summaries(c)
            val cols = Cfg.cols(c)
            val pages = maxOf(1, (persons.size + cols - 1) / cols)
            val page = Cfg.page(c).coerceIn(0, pages - 1)
            val p = persons.getOrNull(page * cols + idx)
            p?.msgs?.reversed()?.map { Row(it.chat, it.time, it.text, it.deleted) } ?: emptyList()
        }
        "detail" -> {
            val d = Cfg.detail(c)
            val m = d?.let { Store.find(c, it.first, it.second) }
            m?.let { msg -> Store.chunks(msg.text).map { Row(msg.chat, msg.time, it, msg.deleted) } } ?: emptyList()
        }
        else -> emptyList()
    }

    override fun onCreate() { rows = load() }
    override fun onDataSetChanged() { rows = load() }
    override fun onDestroy() {}
    override fun getCount() = rows.size

    override fun getViewAt(p: Int): RemoteViews {
        val th = Cfg.theme(c)
        val r = rows.getOrNull(p)

        if (kind == "detail") {
            val rv = RemoteViews(c.packageName, R.layout.widget_chunk)
            if (r != null) {
                rv.setTextViewText(R.id.chunk, r.text)
                rv.setTextViewTextSize(R.id.chunk, TypedValue.COMPLEX_UNIT_SP, maxOf(Cfg.fontSp(c), 12) + 2f)
                rv.setTextColor(R.id.chunk, th.fg)
            }
            return rv
        }

        val rv = RemoteViews(c.packageName, R.layout.widget_item)
        if (r == null) return rv
        val col = kind == "col"
        val limit = if (col) (if (Cfg.cols(c) >= 13) 60 else 140) else 240
        val shown = if (r.text.length > limit) r.text.take(limit).trimEnd() + "…" else r.text

        val sp = Cfg.fontSp(c).toFloat()
        rv.setTextViewTextSize(R.id.chat, TypedValue.COMPLEX_UNIT_SP, sp)
        rv.setTextViewTextSize(R.id.last, TypedValue.COMPLEX_UNIT_SP, sp)
        rv.setTextViewTextSize(R.id.time, TypedValue.COMPLEX_UNIT_SP, maxOf(sp - 2f, 3f))
        rv.setTextViewTextSize(R.id.flag, TypedValue.COMPLEX_UNIT_SP, maxOf(sp - 2f, 3f))
        rv.setTextViewText(R.id.flag, if (col) "🚫" else "🚫 محذوفة")
        rv.setTextViewText(R.id.chat, r.chat)
        rv.setViewVisibility(R.id.chat, if (col) View.GONE else View.VISIBLE)
        rv.setTextViewText(R.id.time, if (col) Store.fmt(r.time) else Store.fmtFull(r.time))
        rv.setTextViewText(R.id.last, shown)
        rv.setTextColor(R.id.chat, th.fg)
        rv.setTextColor(R.id.time, th.accent)
        rv.setTextColor(R.id.last, th.sub)
        rv.setViewVisibility(R.id.flag, if (r.deleted) View.VISIBLE else View.GONE)

        val pad = (Cfg.spacing(c) * c.resources.displayMetrics.density).toInt()
        rv.setViewPadding(R.id.item_root, 0, pad, 0, pad)
        rv.setOnClickFillInIntent(
            R.id.item_root,
            Intent().putExtra("chat", r.chat).putExtra("t", r.time)
        )
        return rv
    }

    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount() = 2
    override fun getItemId(p: Int) = p.toLong()
    override fun hasStableIds() = false
}
