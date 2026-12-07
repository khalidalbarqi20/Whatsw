package com.example.wawidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService

class UnreadWidget : AppWidgetProvider() {

    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) {
        // شاومي أحياناً تفصل خدمة الإشعارات، نطلب إعادة الربط مع كل تحديث دوري
        try {
            android.service.notification.NotificationListenerService.requestRebind(ComponentName(c, NotifService::class.java))
        } catch (e: Exception) {
        }
        for (id in ids) {
            try { m.updateAppWidget(id, safeBuild(c)) } catch (e: Throwable) {}
        }
        try { notifyLists(c, m, ids) } catch (e: Throwable) {}
    }

    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            ACT_MODE -> {
                Player.stop()
                Cfg.setMode(c, (Cfg.mode(c) + 1) % 3); Cfg.setPage(c, 0); Cfg.clearDetail(c)
                Cfg.setViewMedia(c, -1L); refresh(c)
            }
            ACT_SETMODE -> {
                Player.stop()
                Cfg.setMode(c, i.getIntExtra("mode", 0).coerceIn(0, 2)); Cfg.setPage(c, 0)
                Cfg.clearDetail(c); Cfg.setViewMedia(c, -1L); refresh(c)
            }
            ACT_CLRREAD -> Store.clearRead(c)
            ACT_CLRALL -> {
                val now = System.currentTimeMillis()
                if (now - Cfg.clrPending(c) < 6000L) {
                    Cfg.setClrPending(c, 0L)
                    Store.clearAll(c)
                } else {
                    Cfg.setClrPending(c, now)
                    refresh(c)
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ refresh(c) }, 6200L)
                }
            }
            ACT_PREV -> { Cfg.setPage(c, (Cfg.page(c) - 1).coerceAtLeast(0)); refresh(c) }
            ACT_NEXT -> { Cfg.setPage(c, Cfg.page(c) + 1); refresh(c) }
            ACT_OPEN -> {
                val chat = i.getStringExtra("chat")
                if (chat != null) { Cfg.setDetail(c, chat, i.getLongExtra("t", 0L)); refresh(c) }
            }
            ACT_BACK -> { Cfg.clearDetail(c); refresh(c) }
            ACT_VBACK -> { Player.stop(); Cfg.setViewMedia(c, -1L); refresh(c) }
            ACT_VPREV -> stepMedia(c, -1)
            ACT_VNEXT -> stepMedia(c, 1)
            ACT_PLAY -> {
                Media.find(c, i.getLongExtra("mid", -1L))?.let { Player.toggle(c, it) }
                refresh(c)
            }
            else -> super.onReceive(c, i)
        }
    }

    companion object {
        const val ACT_MODE = "com.example.wawidget.MODE"
        const val ACT_SETMODE = "com.example.wawidget.SETMODE"
        const val ACT_CLRREAD = "com.example.wawidget.CLRREAD"
        const val ACT_CLRALL = "com.example.wawidget.CLRALL"
        const val ACT_PREV = "com.example.wawidget.PREV"
        const val ACT_NEXT = "com.example.wawidget.NEXT"
        const val ACT_OPEN = "com.example.wawidget.OPEN"
        const val ACT_BACK = "com.example.wawidget.BACK"
        const val ACT_VBACK = "com.example.wawidget.VBACK"
        const val ACT_VPREV = "com.example.wawidget.VPREV"
        const val ACT_VNEXT = "com.example.wawidget.VNEXT"
        const val ACT_PLAY = "com.example.wawidget.PLAY"

        private fun rid(c: Context, name: String) = c.resources.getIdentifier(name, "id", c.packageName)

        private fun colIds(c: Context, suffix: String) =
            IntArray(Cfg.MAX_COLS) { rid(c, "c${it + 1}_$suffix") }

        private fun lists(c: Context) =
            intArrayOf(R.id.list, R.id.detail_list, R.id.media_grid) + colIds(c, "list")

        private fun notifyLists(c: Context, m: AppWidgetManager, ids: IntArray) {
            for (l in lists(c)) m.notifyAppWidgetViewDataChanged(ids, l)
        }

        /** لو صار خطأ في بناء الويدجت نرجع للعرض العادي بدل ما تتجمد */
        private fun safeBuild(c: Context): RemoteViews =
            try {
                build(c)
            } catch (e: Throwable) {
                Cfg.setDiag(c, "خطأ بالودجت: " + (e.message ?: e.javaClass.simpleName))
                Cfg.clearDetail(c)
                Cfg.setViewMedia(c, -1L)
                try { build(c) } catch (e2: Throwable) { RemoteViews(c.packageName, R.layout.widget) }
            }

        private fun stepMedia(c: Context, d: Int) {
            val l = Media.all(c)
            val cur = l.indexOfFirst { it.id == Cfg.viewMedia(c) }
            if (cur >= 0 && l.isNotEmpty()) {
                Player.stop()
                Cfg.setViewMedia(c, l[(cur + d).coerceIn(0, l.size - 1)].id)
            }
            refresh(c)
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

        /** ضغطة تفتح شاشة OpenActivity الشفافة مع بيانات (act, mid, url ...) */
        private fun actAct(c: Context, code: Int, vararg kv: Pair<String, Any>): PendingIntent {
            val i = Intent(c, OpenActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            for ((k, v) in kv) {
                when (v) {
                    is String -> i.putExtra(k, v)
                    is Long -> i.putExtra(k, v)
                }
            }
            return PendingIntent.getActivity(c, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        /** قالب ضغط عناصر القوائم؛ كل عنصر يضيف act وبياناته */
        private fun openTemplate(c: Context): PendingIntent =
            PendingIntent.getActivity(
                c, 100, Intent(c, OpenActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

        private fun viewer(c: Context, rv: RemoteViews, th: Preset, vm: MediaItem): RemoteViews {
            rv.setViewVisibility(R.id.panel_viewer, View.VISIBLE)
            rv.setViewVisibility(R.id.head, View.GONE)
            rv.setTextViewText(R.id.v_title, vm.chat ?: "وسائط")
            rv.setTextColor(R.id.v_title, th.fg)
            rv.setTextViewText(R.id.v_time, Store.fmtFull(vm.time))
            rv.setTextColor(R.id.v_time, th.accent)
            val label = when (vm.kind) {
                0 -> "📷 صورة"
                1 -> "🎥 فيديو  " + Media.fmtDur(vm.dur)
                else -> "🎵 صوت  " + Media.fmtDur(vm.dur)
            }
            val red = Color.parseColor("#E53935")
            val meta = try { Media.meta(c, vm).compact } catch (e: Throwable) { "" }
            rv.setTextViewText(R.id.v_info, (if (vm.del) "🚫 محذوفة من الطرف الآخر\n" else "") + label + (if (meta.isNotEmpty()) "\n" + meta else ""))
            rv.setTextViewTextSize(R.id.v_info, TypedValue.COMPLEX_UNIT_SP, 11f)
            rv.setTextColor(R.id.v_info, if (vm.del) red else th.fg)
            val fp = (3 * c.resources.displayMetrics.density).toInt()
            if (vm.del) {
                rv.setInt(R.id.v_frame, "setBackgroundColor", red)
                rv.setViewPadding(R.id.v_frame, fp, fp, fp, fp)
                rv.setInt(R.id.v_img, "setBackgroundColor", th.bg)
            }

            val bmp = try { Media.thumb(c, vm, 640) } catch (e: Throwable) { null }
            if (bmp != null) {
                rv.setImageViewBitmap(R.id.v_img, bmp)
                rv.setViewVisibility(R.id.v_img, View.VISIBLE)
            } else {
                rv.setViewVisibility(R.id.v_img, View.GONE)
                if (vm.kind != 2) rv.setTextViewText(R.id.v_info, (if (vm.del) "🚫 محذوفة\n" else "") + label + "\n(تعذّر عرض المعاينة، اضغط «فتح»)")
            }

            for (b in intArrayOf(R.id.btn_vback, R.id.btn_vprev, R.id.btn_vnext, R.id.btn_play, R.id.btn_open, R.id.btn_dl)) {
                rv.setTextColor(b, th.accent)
            }
            rv.setOnClickPendingIntent(R.id.btn_vback, act(c, ACT_VBACK, 6))
            rv.setOnClickPendingIntent(R.id.btn_vprev, act(c, ACT_VPREV, 7))
            rv.setOnClickPendingIntent(R.id.btn_vnext, act(c, ACT_VNEXT, 8))

            if (vm.kind == 0) {
                rv.setViewVisibility(R.id.btn_play, View.GONE)
            } else if (vm.kind == 1) {
                rv.setTextViewText(R.id.btn_play, "▶ تشغيل")
                rv.setOnClickPendingIntent(R.id.btn_play, actAct(c, 9, "act" to "open", "mid" to vm.id))
            } else {
                rv.setTextViewText(R.id.btn_play, if (Player.isPlaying(vm.id)) "⏸ إيقاف" else "▶ تشغيل")
                rv.setOnClickPendingIntent(
                    R.id.btn_play,
                    PendingIntent.getBroadcast(
                        c, 12, Intent(c, UnreadWidget::class.java).setAction(ACT_PLAY).putExtra("mid", vm.id),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                )
            }
            rv.setOnClickPendingIntent(R.id.btn_open, actAct(c, 10, "act" to "open", "mid" to vm.id))
            rv.setOnClickPendingIntent(R.id.btn_dl, actAct(c, 11, "act" to "dl", "mid" to vm.id))
            return rv
        }

        fun build(c: Context): RemoteViews {
            val rv = RemoteViews(c.packageName, R.layout.widget)
            val th = Cfg.theme(c)
            val allMsgs = Store.load(c)
            val n = allMsgs.size
            val unread = allMsgs.count { !it.read }
            val d = Cfg.detail(c)
            val dm = d?.let { Store.find(c, it.first, it.second) }
            if (d != null && dm == null) Cfg.clearDetail(c)
            val vid = Cfg.viewMedia(c)
            val vm = if (vid >= 0) Media.find(c, vid) else null
            if (vid >= 0 && vm == null) Cfg.setViewMedia(c, -1L)
            val mode = Cfg.mode(c)

            rv.setInt(R.id.bgimg, "setColorFilter", th.bg)
            rv.setInt(R.id.bgimg, "setImageAlpha", Cfg.alpha255(c))

            rv.setTextViewText(R.id.title, "غير المقروءة ($unread)")
            rv.setTextColor(R.id.title, th.accent)
            rv.setOnClickPendingIntent(
                R.id.title,
                PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            )

            // نخفي كل شي ثم نظهر المطلوب
            for (v in intArrayOf(R.id.list, R.id.panel_cols, R.id.panel_detail, R.id.panel_media, R.id.panel_viewer,
                R.id.empty, R.id.btn_prev, R.id.page_lbl, R.id.btn_next, R.id.bar, R.id.bar2)) {
                rv.setViewVisibility(v, View.GONE)
            }

            if (vm != null) {
                // ---- عرض وسيط (صورة / فيديو / صوت) ----
                return viewer(c, rv, th, vm)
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
                rv.setPendingIntentTemplate(R.id.detail_list, openTemplate(c))
                return rv
            }

            // زر تبديل الوضع: قائمة ← أعمدة ← وسائط
            rv.setViewVisibility(R.id.bar, View.VISIBLE)
            rv.setViewVisibility(R.id.bar2, View.VISIBLE)
            val modeBtns = intArrayOf(R.id.btn_m0, R.id.btn_m1, R.id.btn_m2)
            val modeNames = arrayOf("قائمة", "أعمدة", "وسائط")
            val dimC = (th.sub and 0x00FFFFFF) or 0x99000000.toInt()
            for (mi in 0..2) {
                rv.setTextViewText(modeBtns[mi], (if (mode == mi) "● " else "") + modeNames[mi])
                rv.setTextColor(modeBtns[mi], if (mode == mi) th.accent else dimC)
                rv.setOnClickPendingIntent(
                    modeBtns[mi],
                    PendingIntent.getBroadcast(
                        c, 20 + mi, Intent(c, UnreadWidget::class.java).setAction(ACT_SETMODE).putExtra("mode", mi),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                )
            }
            rv.setTextViewText(R.id.btn_clr, "🧹 مسح المقروء")
            rv.setTextColor(R.id.btn_clr, th.accent)
            rv.setOnClickPendingIntent(R.id.btn_clr, act(c, ACT_CLRREAD, 24))
            val pending = System.currentTimeMillis() - Cfg.clrPending(c) < 6000L
            rv.setTextViewText(R.id.btn_clrall, if (pending) "⚠️ اضغط للتأكيد" else "🗑 حذف كل الإشعارات")
            rv.setTextColor(R.id.btn_clrall, if (pending) Color.parseColor("#E53935") else th.accent)
            rv.setOnClickPendingIntent(R.id.btn_clrall, act(c, ACT_CLRALL, 25))

            if (mode == 2) {
                // ---- معرض الوسائط المحفوظة ----
                val cnt = Media.all(c).size
                rv.setTextViewText(R.id.title, "الوسائط ($cnt)")
                if (cnt == 0) {
                    rv.setViewVisibility(R.id.empty, View.VISIBLE)
                    rv.setTextViewText(R.id.empty, "لا توجد وسائط محفوظة\nافتح التطبيق ← «استيراد آخر الوسائط»")
                    rv.setTextColor(R.id.empty, th.sub)
                    return rv
                }
                rv.setViewVisibility(R.id.panel_media, View.VISIBLE)
                rv.setRemoteAdapter(R.id.media_grid, adapter(c, "media", 0))
                rv.setPendingIntentTemplate(R.id.media_grid, openTemplate(c))
                return rv
            }

            if (n == 0) {
                rv.setViewVisibility(R.id.empty, View.VISIBLE)
                rv.setTextViewText(R.id.empty, "لا توجد رسائل غير مقروءة")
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
            val divs = IntArray(Cfg.MAX_COLS) { if (it == 0) 0 else rid(c, "d${it + 1}") }
            val divPx = (Cfg.divW(c) * c.resources.displayMetrics.density).toInt()
            val divColor = Cfg.divColor(c)
            val gapPx = (Cfg.colGap(c) * c.resources.displayMetrics.density).toInt()
            val names = colIds(c, "name")
            val lists = colIds(c, "list")
            val sp = Cfg.fontSp(c).toFloat()
            val nameChars = when { cols >= 16 -> 3; cols >= 8 -> 7; else -> 14 }
            for (k in 0 until Cfg.MAX_COLS) {
                val pi = page * cols + k
                if (k >= 1) {
                    val dv = divs[k]
                    if (divPx > 0 && k < cols) {
                        rv.setViewPadding(dv, divPx, 0, 0, 0)
                        rv.setInt(dv, "setBackgroundColor", divColor)
                        rv.setViewVisibility(dv, if (pi < persons.size) View.VISIBLE else View.INVISIBLE)
                    } else {
                        rv.setViewVisibility(dv, View.GONE)
                    }
                }
                when {
                    k >= cols -> rv.setViewVisibility(boxes[k], View.GONE)
                    pi >= persons.size -> rv.setViewVisibility(boxes[k], View.INVISIBLE)
                    else -> {
                        val p = persons[pi]
                        rv.setViewVisibility(boxes[k], View.VISIBLE)
                        rv.setViewPadding(boxes[k], gapPx, 0, gapPx, 0)
                        val nm = if (cols >= 8) "${p.chat.take(nameChars)} ${p.count}" else "${p.chat.take(nameChars)} (${p.count})"
                        rv.setTextViewText(names[k], nm)
                        rv.setTextViewTextSize(names[k], TypedValue.COMPLEX_UNIT_SP, sp)
                        rv.setTextColor(names[k], th.fg)
                        rv.setRemoteAdapter(lists[k], adapter(c, "col", k))
                        rv.setScrollPosition(lists[k], (p.msgs.size - 1).coerceAtLeast(0))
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
            for (id in ids) {
                try { m.updateAppWidget(id, safeBuild(c)) } catch (e: Throwable) {}
            }
            try { notifyLists(c, m, ids) } catch (e: Throwable) {}
        }
    }
}

class WidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        val seg = intent.data?.pathSegments ?: emptyList()
        return Factory(applicationContext, seg.getOrNull(0) ?: "list", seg.getOrNull(1)?.toIntOrNull() ?: 0)
    }
}

/** type: 0 رسالة/مقطع نص، 1 رابط، 2 وسيط */
class Row(
    val chat: String, val time: Long, val text: String, val deleted: Boolean,
    val type: Int = 0, val m: MediaItem? = null, val url: String = "", val hm: Boolean = false,
    val read: Boolean = false
)

class Factory(private val c: Context, private val kind: String, private val idx: Int) :
    RemoteViewsService.RemoteViewsFactory {

    private var rows = listOf<Row>()

    private var mediaList = listOf<MediaItem>()

    private fun msgRow(it: Msg): Row {
        val mi = Media.forMessage(mediaList, it).firstOrNull()
        val disp = when {
            it.mine -> "أنا: " + it.text
            kind == "col" && !it.grp && !it.deleted ->
                (if (Cfg.cols(c) >= 8) it.chat.take(8) else it.chat) + ": " + it.text
            else -> it.text
        }
        return Row(it.chat, it.time, disp, it.deleted, 0, mi, Links.first(it.text) ?: "", mi != null, it.read)
    }

    private fun load(): List<Row> = when (kind) {
        "list" -> Store.messages(c).map { msgRow(it) }
        "col" -> {
            val persons = Store.summaries(c)
            val cols = Cfg.cols(c)
            val pages = maxOf(1, (persons.size + cols - 1) / cols)
            val page = Cfg.page(c).coerceIn(0, pages - 1)
            val p = persons.getOrNull(page * cols + idx)
            p?.msgs?.map { msgRow(it) } ?: emptyList()
        }
        "detail" -> {
            val d = Cfg.detail(c)
            val msg = d?.let { Store.find(c, it.first, it.second) }
            if (msg == null) emptyList() else {
                val out = ArrayList<Row>()
                for (ch in Store.chunks(msg.text)) out.add(Row(msg.chat, msg.time, ch, msg.deleted))
                val ml = Media.forMessage(c, msg)
                for (mi in ml) out.add(Row(msg.chat, msg.time, mi.name, msg.deleted, 2, mi))
                if (ml.isEmpty() && Media.kindOf(msg.text) >= 0) {
                    out.add(Row(msg.chat, msg.time, "⚠️ الملف لم يصل بعد. فعّل التنزيل التلقائي في واتساب وبينحفظ فوراً", msg.deleted))
                }
                for (u in Links.all(msg.text)) out.add(Row(msg.chat, msg.time, u, msg.deleted, 1, null, u))
                out
            }
        }
        "media" -> Media.all(c).take(120).map { Row(it.chat ?: "", it.time, it.name, false, 2, it) }
        else -> emptyList()
    }

    private fun reload() {
        mediaList = if (kind == "list" || kind == "col") Media.all(c) else emptyList()
        rows = load()
    }

    override fun onCreate() { reload() }
    override fun onDataSetChanged() { reload() }
    override fun onDestroy() {}
    override fun getCount() = rows.size


    override fun getViewAt(p: Int): RemoteViews {
        val th = Cfg.theme(c)
        val r = rows.getOrNull(p)

        if (kind == "media") {
            val rv = RemoteViews(c.packageName, R.layout.widget_media_item)
            val m = r?.m ?: return rv
            val bmp = Media.thumb(c, m, 200)
            if (bmp != null) {
                rv.setImageViewBitmap(R.id.m_img, bmp)
                rv.setViewVisibility(R.id.m_img, View.VISIBLE)
            } else {
                rv.setViewVisibility(R.id.m_img, View.GONE)
            }
            rv.setTextViewText(R.id.m_badge, when (m.kind) { 1 -> "▶"; 2 -> "🎵"; else -> "" })
            rv.setTextViewText(R.id.m_cap, (m.chat ?: "").take(10) + (if (m.kind > 0) " " + Media.fmtDur(m.dur) else ""))
            if (m.del) {
                val red = Color.parseColor("#E53935")
                val gp = (2 * c.resources.displayMetrics.density).toInt()
                rv.setInt(R.id.g_root, "setBackgroundColor", red)
                rv.setViewPadding(R.id.g_root, gp, gp, gp, gp)
                rv.setTextViewText(R.id.m_cap, "🚫 محذوفة")
                rv.setInt(R.id.m_cap, "setBackgroundColor", Color.parseColor("#E6E53935"))
            }
            rv.setOnClickFillInIntent(R.id.g_root, Intent().putExtra("act", "view").putExtra("mid", m.id))
            return rv
        }

        if (kind == "detail") {
            val dsz = maxOf(Cfg.fontSp(c), 12).toFloat()
            if (r != null && r.type == 1) {
                val rv = RemoteViews(c.packageName, R.layout.widget_link)
                rv.setTextViewText(R.id.link_txt, "🔗 " + (if (r.url.length > 90) r.url.take(90) + "…" else r.url))
                rv.setTextViewTextSize(R.id.link_txt, TypedValue.COMPLEX_UNIT_SP, dsz)
                rv.setTextColor(R.id.link_txt, th.accent)
                rv.setOnClickFillInIntent(R.id.link_txt, Intent().putExtra("act", "link").putExtra("url", r.url))
                return rv
            }
            if (r != null && r.type == 2 && r.m != null) {
                val m = r.m
                val rv = RemoteViews(c.packageName, R.layout.widget_media_row)
                val bmp = Media.thumb(c, m, 200)
                if (bmp != null) {
                    rv.setImageViewBitmap(R.id.m_thumb, bmp)
                    rv.setViewVisibility(R.id.m_thumb, View.VISIBLE)
                } else {
                    rv.setViewVisibility(R.id.m_thumb, View.GONE)
                }
                val lbl = when (m.kind) {
                    0 -> "📷 صورة — اضغط للعرض"
                    1 -> "🎥 فيديو  " + Media.fmtDur(m.dur) + " — اضغط للعرض"
                    else -> "🎵 صوت  " + Media.fmtDur(m.dur) + " — اضغط للتشغيل"
                }
                rv.setTextViewText(R.id.m_lbl, (if (m.del) "🚫 محذوفة — " else "") + lbl)
                rv.setTextViewTextSize(R.id.m_lbl, TypedValue.COMPLEX_UNIT_SP, dsz)
                rv.setTextColor(R.id.m_lbl, th.fg)
                rv.setOnClickFillInIntent(R.id.mrow_root, Intent().putExtra("act", "view").putExtra("mid", m.id))
                return rv
            }
            val rv = RemoteViews(c.packageName, R.layout.widget_chunk)
            if (r != null) {
                rv.setTextViewText(R.id.chunk, r.text)
                rv.setTextViewTextSize(R.id.chunk, TypedValue.COMPLEX_UNIT_SP, dsz + 2f)
                rv.setTextColor(R.id.chunk, th.fg)
            }
            return rv
        }

        val rv = RemoteViews(c.packageName, R.layout.widget_item)
        if (r == null) return rv
        val col = kind == "col"
        val limit = if (col) (if (Cfg.cols(c) >= 13) 60 else 140) else 240
        val shown = if (r.text.length > limit) r.text.take(limit).trimEnd() + "…" else r.text

        val size = Cfg.fontSp(c).toFloat()
        rv.setTextViewTextSize(R.id.chat, TypedValue.COMPLEX_UNIT_SP, size)
        rv.setTextViewTextSize(R.id.last, TypedValue.COMPLEX_UNIT_SP, size)
        rv.setTextViewTextSize(R.id.time, TypedValue.COMPLEX_UNIT_SP, maxOf(size - 2f, 3f))
        rv.setTextViewTextSize(R.id.flag, TypedValue.COMPLEX_UNIT_SP, maxOf(size - 2f, 3f))
        rv.setTextViewText(R.id.flag, if (col) "🚫" else "🚫 محذوفة")
        rv.setTextViewText(R.id.chat, r.chat)
        rv.setViewVisibility(R.id.chat, if (col) View.GONE else View.VISIBLE)
        rv.setTextViewText(R.id.time, (if (r.hm) "📎 " else "") + (if (col) Store.fmt(r.time) else Store.fmtFull(r.time)))
        rv.setTextViewText(R.id.last, shown)
        val dim = (th.sub and 0x00FFFFFF) or 0x80000000.toInt()
        rv.setTextColor(R.id.chat, if (r.read) dim else th.fg)
        rv.setTextColor(R.id.time, if (r.read) dim else th.accent)
        rv.setTextColor(R.id.last, if (r.read) dim else th.sub)
        rv.setViewVisibility(R.id.flag, if (r.deleted) View.VISIBLE else View.GONE)

        // رابط داخل الرسالة: سطر قابل للنقر يفتح الرابط مباشرة
        if (r.url.isNotEmpty()) {
            val host = (try { Uri.parse(Links.fix(r.url)).host } catch (e: Exception) { null }) ?: r.url
            rv.setViewVisibility(R.id.lnk, View.VISIBLE)
            rv.setTextViewText(R.id.lnk, if (col && Cfg.cols(c) >= 8) "🔗" else "🔗 $host")
            rv.setTextViewTextSize(R.id.lnk, TypedValue.COMPLEX_UNIT_SP, maxOf(size - 1f, 3f))
            rv.setTextColor(R.id.lnk, th.accent)
            rv.setOnClickFillInIntent(R.id.lnk, Intent().putExtra("act", "link").putExtra("url", r.url))
        } else {
            rv.setViewVisibility(R.id.lnk, View.GONE)
        }

        // معاينة الصورة/الفيديو مباشرة تحت الرسالة (وضع القائمة)، والضغط عليها يفتح العرض الكبير
        val tm = r.m
        if (tm != null && !col) {
            val tb = try { Media.thumb(c, tm, 240) } catch (e: Throwable) { null }
            if (tb != null) {
                rv.setImageViewBitmap(R.id.thumb, tb)
                rv.setViewVisibility(R.id.thumb, View.VISIBLE)
                rv.setOnClickFillInIntent(R.id.thumb, Intent().putExtra("act", "view").putExtra("mid", tm.id))
            } else {
                rv.setViewVisibility(R.id.thumb, View.GONE)
            }
        } else {
            rv.setViewVisibility(R.id.thumb, View.GONE)
        }

        val pad = (Cfg.spacing(c) * c.resources.displayMetrics.density).toInt()
        rv.setViewPadding(R.id.item_root, 0, pad, 0, pad)
        rv.setOnClickFillInIntent(
            R.id.item_root,
            Intent().putExtra("act", "detail").putExtra("chat", r.chat).putExtra("t", r.time)
        )
        return rv
    }

    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount() = 4
    override fun getItemId(p: Int) = p.toLong()
    override fun hasStableIds() = false
}
