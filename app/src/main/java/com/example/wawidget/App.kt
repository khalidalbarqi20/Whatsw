package com.example.wawidget

import android.app.Application

/** يسجّل آخر انهيار للتطبيق عشان نعرف سبب التوقف (يظهر في الشاشة الرئيسية) */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val where = e.stackTrace.take(4).joinToString(" ← ") { "${it.fileName}:${it.lineNumber}" }
                val stamp = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())
                Cfg.setCrash(this, "$stamp ${e.javaClass.simpleName}: ${e.message ?: ""} @ $where")
            } catch (x: Throwable) {
            }
            prev?.uncaughtException(t, e)
        }
    }
}
