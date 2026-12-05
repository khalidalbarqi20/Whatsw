package com.example.wawidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService

class UnreadWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) {
        for (id in ids) m.updateAppWidget(id, build(c))
        m.notifyAppWidgetViewDataChanged(ids, R.id.list)
    }

    companion object {
        fun build(c: Context): RemoteViews {
            val rv = RemoteViews(c.packageName, R.layout.widget)
            val n = Store.load(c).size
            val th = Cfg.theme(c)

            // رابط فريد في كل تحديث يجبر اللانشر على إنشاء قائمة جديدة
            val svc = Intent(c, WidgetService::class.java)
            svc.data = Uri.parse("wa://widget/" + System.currentTimeMillis())
            rv.setRemoteAdapter(R.id.list, svc)

            rv.setViewVisibility(R.id.list, if (n > 0) View.VISIBLE else View.GONE)
            rv.setViewVisibility(R.id.empty, if (n > 0) View.GONE else View.VISIBLE)
            rv.setTextViewText(R.id.title, "غير المقروءة ($n)")
            rv.setTextColor(R.id.title, th.accent)
            rv.setTextColor(R.id.empty, th.sub)

            // لون الخلفية والشفافية
            rv.setInt(R.id.bgimg, "setColorFilter", th.bg)
            rv.setInt(R.id.bgimg, "setImageAlpha", Cfg.alpha255(c))

            val pi = PendingIntent.getActivity(
                c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
            )
            rv.setOnClickPendingIntent(R.id.title, pi)
            return rv
        }

        fun refresh(c: Context) {
            val m = AppWidgetManager.getInstance(c)
            val ids = m.getAppWidgetIds(ComponentName(c, UnreadWidget::class.java))
            if (ids.isEmpty()) return
            for (id in ids) m.updateAppWidget(id, build(c))
            m.notifyAppWidgetViewDataChanged(ids, R.id.list)
        }
    }
}

class WidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Factory(applicationContext)
}

class Factory(private val c: Context) : RemoteViewsService.RemoteViewsFactory {
    private var items = listOf<Msg>()
    override fun onCreate() { items = Store.messages(c) }
    override fun onDataSetChanged() { items = Store.messages(c) }
    override fun onDestroy() {}
    override fun getCount() = items.size
    override fun getViewAt(p: Int): RemoteViews {
        val rv = RemoteViews(c.packageName, R.layout.widget_item)
        val m = items.getOrNull(p) ?: return rv
        val th = Cfg.theme(c)
        rv.setTextViewText(R.id.chat, m.chat)
        rv.setTextViewText(R.id.time, Store.fmtFull(m.time))
        rv.setTextViewText(R.id.last, m.text)
        rv.setTextColor(R.id.chat, th.fg)
        rv.setTextColor(R.id.time, th.accent)
        rv.setTextColor(R.id.last, th.sub)
        return rv
    }
    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount() = 1
    override fun getItemId(p: Int) = p.toLong()
    override fun hasStableIds() = false
}
