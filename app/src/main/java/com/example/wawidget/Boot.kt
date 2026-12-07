package com.example.wawidget

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.notification.NotificationListenerService

/** بعد إعادة التشغيل أو تحديث التطبيق: نعيد ربط خدمة الإشعارات (شاومي كثير تفصلها) */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        try {
            NotificationListenerService.requestRebind(ComponentName(c, NotifService::class.java))
        } catch (e: Exception) {
        }
        try { KeepAliveService.start(c) } catch (e: Throwable) {}
        WatchdogReceiver.schedule(c, 5)
        try { UnreadWidget.refresh(c) } catch (e: Throwable) {}
    }
}
