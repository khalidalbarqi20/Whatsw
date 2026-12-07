package com.example.wawidget

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * خدمة أمامية خفيفة: تمنع النظام (شاومي خصوصاً) من تجميد التطبيق في الخلفية،
 * عشان الإشعارات تدخل الودجت فوراً بدون ما تضغط عليه. وتفحص وسائط واتساب كل ٢٠ ثانية.
 */
class KeepAliveService : Service() {
    private val exec: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()

    companion object {
        fun start(c: Context) {
            try {
                val i = Intent(c, KeepAliveService::class.java)
                if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i)
            } catch (e: Throwable) {
            }
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startFg()
        WatchdogReceiver.schedule(this, 5)
        try {
            exec.scheduleWithFixedDelay(Runnable {
                try {
                    if (Cfg.mediaEnabled(applicationContext)) MediaSaver.saveNew(applicationContext)
                } catch (e: Throwable) {
                }
            }, 15, 20, TimeUnit.SECONDS)
        } catch (e: Throwable) {
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // لو انسحب التطبيق من الأخيرة: نصحّيه بعد دقيقة
        WatchdogReceiver.schedule(this, 1)
        super.onTaskRemoved(rootIntent)
    }

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        startFg()
        return START_STICKY
    }

    private fun startFg() {
        try {
            val nm = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(NotificationChannel("keep", "تشغيل الودجت", NotificationManager.IMPORTANCE_MIN))
            }
            val n = Notification.Builder(this, "keep")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("ودجت واتساب شغّال")
                .setOngoing(true)
                .build()
            startForeground(1, n)
        } catch (e: Throwable) {
            Cfg.setNDiag(this, "تعذّر تشغيل الخدمة الأمامية: ${e.javaClass.simpleName} ${e.message ?: ""}")
            stopSelf()
        }
    }

    override fun onDestroy() {
        try { exec.shutdownNow() } catch (e: Exception) {}
        super.onDestroy()
    }
}
