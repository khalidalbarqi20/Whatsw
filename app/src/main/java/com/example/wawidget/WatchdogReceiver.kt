package com.example.wawidget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.notification.NotificationListenerService

/**
 * حارس: منبّه يصحّي التطبيق كل ~٥ دقايق حتى لو النظام قتل العملية،
 * يعيد ربط خدمة الإشعارات ويشغّل الخدمة الأمامية ويقرأ الإشعارات الظاهرة.
 */
class WatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        schedule(c, 5)
        try {
            Cfg.setWatch(c, java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date()) +
                (if (NotifService.connected()) " (الخدمة شغّالة)" else " (الخدمة كانت واقفة، أعدت ربطها)"))
        } catch (e: Throwable) {
        }
        if (!NotifService.connected()) {
            try {
                NotificationListenerService.requestRebind(ComponentName(c, NotifService::class.java))
            } catch (e: Throwable) {
            }
        }
        try { KeepAliveService.start(c) } catch (e: Throwable) {}
        val s = NotifService.inst
        if (s != null) Thread { try { s.syncActive() } catch (e: Throwable) {} }.start()
        try { UnreadWidget.refresh(c) } catch (e: Throwable) {}
    }

    companion object {
        fun schedule(c: Context, minutes: Long) {
            try {
                val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val pi = PendingIntent.getBroadcast(
                    c, 77, Intent(c, WatchdogReceiver::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + minutes * 60_000L, pi)
            } catch (e: Throwable) {
            }
        }
    }
}
