package com.example.wawidget

import android.app.Notification
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class NotifService : NotificationListenerService() {
    private val pkgs = setOf("com.whatsapp", "com.whatsapp.w4b")
    private val handler = Handler(Looper.getMainLooper())

    private val delPatterns = listOf(
        "this message was deleted",
        "message was deleted",
        "تم حذف هذه الرسالة",
        "حذف هذه الرسالة"
    )

    private fun isDeletedText(t: String) = delPatterns.any { t.contains(it, ignoreCase = true) }

    override fun onListenerConnected() {
        MediaSaver.register(applicationContext)
    }

    override fun onListenerDisconnected() {
        MediaSaver.unregister(applicationContext)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName !in pkgs) return
        Store.markSeen(this)
        // الوسائط ممكن تنزل بعد الإشعار بثواني
        Thread { try { Thread.sleep(4000) } catch (e: Exception) {}; MediaSaver.saveNew(applicationContext) }.start()

        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return
        val e = n.extras
        val chat = e.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        if (chat == "WhatsApp" || chat == "WhatsApp Business") return
        val isGroup = e.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)

        val normal = mutableListOf<Msg>()
        val deletedTimes = mutableListOf<Long>()

        @Suppress("DEPRECATION")
        val arr = e.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (arr != null) {
            for (p in arr) {
                val b = p as? Bundle ?: continue
                val t = b.getCharSequence("text")?.toString() ?: continue
                val time = b.getLong("time", sbn.postTime)
                if (isDeletedText(t)) {
                    deletedTimes.add(time)
                } else {
                    val sender = b.getCharSequence("sender")?.toString()
                    val body = if (isGroup && !sender.isNullOrBlank()) "$sender: $t" else t
                    normal.add(Msg(chat, body, time))
                }
            }
        }
        if (arr == null || (normal.isEmpty() && deletedTimes.isEmpty())) {
            val t = (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))
                ?.toString() ?: return
            if (isDeletedText(t)) deletedTimes.add(sbn.postTime) else normal.add(Msg(chat, t, sbn.postTime))
        }

        Store.add(this, normal)
        for (dt in deletedTimes) {
            if (!Store.markDeleted(this, chat, dt)) Store.addPlaceholder(this, chat, dt)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rm: RankingMap, reason: Int) {
        if (sbn.packageName !in pkgs) return
        // المحادثة مقروءة إذا فتحها المستخدم أو ألغاها واتساب. ننتظر ثانيتين ونص عشان
        // إشعار الحذف (لو وصل) ياخذ وقته ويتعلّم قبل التنظيف، والمحذوفة ما تنمسح أبداً
        if (reason == REASON_CLICK || reason == REASON_APP_CANCEL) {
            val chat = sbn.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
            handler.postDelayed({ Store.clearChat(applicationContext, chat) }, 2500)
        }
    }
}
