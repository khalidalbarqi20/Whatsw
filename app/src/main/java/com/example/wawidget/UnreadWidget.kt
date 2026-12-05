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
            val n = Store.summaries(c).size

            // رابط فريد في كل تحديث يجبر اللانشر على إنشاء قائمة جديدة (شاومي يتجاهل notify أحياناً)
            val svc = Intent(c, WidgetService::class.java)
            svc.data = Uri.parse("wa://widget/" + System.currentTimeMillis())
            rv.setRemoteAdapter(R.id.list, svc)

            rv.setViewVisibility(R.id.list, if (n > 0) View.VISIBLE else View.GONE)
            rv.setViewVisibility(R.id.empty, if (n > 0) View.GONE else View.VISIBLE)
            rv.setTextViewText(R.id.title, "غير المقروءة ($n)")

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
    private var items = listOf<ChatSummary>()
    override fun onCreate() { items = Store.summaries(c) }
    override fun onDataSetChanged() { items = Store.summaries(c) }
    override fun onDestroy() {}
    override fun getCount() = items.size
    override fun getViewAt(p: Int): RemoteViews {
        val rv = RemoteViews(c.packageName, R.layout.widget_item)
        val s = items.getOrNull(p) ?: return rv
        rv.setTextViewText(R.id.chat, if (s.count > 1) "${s.chat} (${s.count})" else s.chat)
        rv.setTextViewText(R.id.last, s.msgs.joinToString("\n") { "• " + it.text })
        rv.setTextViewText(R.id.time, Store.fmt(s.time))
        return rv
    }
    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount() = 1
    override fun getItemId(p: Int) = p.toLong()
    override fun hasStableIds() = false
}
