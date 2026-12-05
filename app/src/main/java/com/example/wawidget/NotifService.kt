package com.example.wawidget

import android.app.Notification
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class NotifService : NotificationListenerService() {
    private val pkgs = setOf("com.whatsapp", "com.whatsapp.w4b")

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName !in pkgs) return
        Store.markSeen(this)
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return
        val e = n.extras
        val chat = e.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        if (chat == "WhatsApp" || chat == "WhatsApp Business") return
        val isGroup = e.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)

        val list = mutableListOf<Msg>()
        @Suppress("DEPRECATION")
        val arr = e.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (arr != null) {
            for (p in arr) {
                val b = p as? Bundle ?: continue
                val t = b.getCharSequence("text")?.toString() ?: continue
                val sender = b.getCharSequence("sender")?.toString()
                val body = if (isGroup && !sender.isNullOrBlank()) "$sender: $t" else t
                list.add(Msg(chat, body, b.getLong("time", sbn.postTime)))
            }
        }
        if (list.isEmpty()) {
            val t = (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))?.toString() ?: return
            list.add(Msg(chat, t, sbn.postTime))
        }
        Store.add(this, list)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rm: RankingMap, reason: Int) {
        if (sbn.packageName !in pkgs) return
        // تُعتبر المحادثة مقروءة إذا فتحها المستخدم أو ألغاها واتساب (قُرئت من جهاز ثاني)
        if (reason == REASON_CLICK || reason == REASON_APP_CANCEL) {
            val chat = sbn.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
            Store.clearChat(this, chat)
        }
    }
}
