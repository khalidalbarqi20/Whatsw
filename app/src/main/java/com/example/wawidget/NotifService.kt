package com.example.wawidget

import android.app.Notification
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

class NotifService : NotificationListenerService() {
    private val pkgs = setOf("com.whatsapp", "com.whatsapp.w4b")
    private val handler = Handler(Looper.getMainLooper())
    private val exec: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var syncFuture: ScheduledFuture<*>? = null

    companion object {
        @Volatile var inst: NotifService? = null
        fun connected(): Boolean = inst != null
    }

    private val delPatterns = listOf(
        "this message was deleted",
        "message was deleted",
        "تم حذف هذه الرسالة",
        "حذف هذه الرسالة"
    )

    private fun isDeletedText(t: String) = delPatterns.any { t.contains(it, ignoreCase = true) }

    private fun hhmm(): String =
        java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())

    private fun later(sec: Long, job: () -> Unit) {
        try {
            exec.schedule(Runnable { try { job() } catch (e: Throwable) {} }, sec, TimeUnit.SECONDS)
        } catch (e: Exception) {
        }
    }

    override fun onListenerConnected() {
        inst = this
        try { KeepAliveService.start(this) } catch (e: Throwable) {}
        try { MediaSaver.register(applicationContext) } catch (e: Throwable) {}
        Cfg.setNDiag(this, "الخدمة اتصلت ${hhmm()}")
        // نلتقط الإشعارات الظاهرة حالياً (اللي وصلت وإحنا غير متصلين)
        later(2) { syncActive() }
        later(4) { Store.repairSelfChats(applicationContext) }
        // ونعيد القراءة كل دقيقة، عشان أي محادثة غير مقروءة تظهر حتى لو فاتنا إشعارها
        try {
            syncFuture?.cancel(false)
            syncFuture = exec.scheduleWithFixedDelay(Runnable { try { syncActive() } catch (e: Throwable) {} }, 60, 60, TimeUnit.SECONDS)
        } catch (e: Exception) {
        }
        WatchdogReceiver.schedule(this, 5)
    }

    /** يقرأ إشعارات واتساب الظاهرة الآن في الشاشة ويضيفها */
    fun syncActive(): String {
        val arr = try { activeNotifications } catch (e: Throwable) {
            return "تعذّر قراءة الإشعارات: ${e.message}"
        }
        if (arr == null) return "ما قدرت أقرأ الإشعارات"
        var n = 0
        for (sbn in arr) {
            if (sbn.packageName in pkgs) {
                n++
                try { handle(sbn) } catch (e: Throwable) {}
            }
        }
        return "قرأت ${arr.size} إشعار، منها $n من واتساب"
    }

    override fun onListenerDisconnected() {
        if (inst === this) inst = null
        try { MediaSaver.unregister(applicationContext) } catch (e: Throwable) {}
        try {
            NotificationListenerService.requestRebind(ComponentName(this, NotifService::class.java))
        } catch (e: Exception) {
        }
    }

    override fun onDestroy() {
        if (inst === this) inst = null
        try { exec.shutdownNow() } catch (e: Exception) {}
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName !in pkgs) return
        try { Store.markSeen(this) } catch (e: Throwable) {}
        try { Cfg.bumpPosted(this); Cfg.setRaw(this, rawDump(sbn)) } catch (e: Throwable) {}
        try {
            handle(sbn)
        } catch (e: Throwable) {
            // أي خطأ هنا ما لازم يوقف استقبال الرسائل
            Cfg.setNDiag(this, "خطأ ${hhmm()}: ${e.javaClass.simpleName} ${e.message ?: ""}")
        }
        // الوسائط ممكن تنزل بعد الإشعار بثواني، نفحص أكثر من مرة
        for (d in longArrayOf(3, 10, 30, 90)) later(d) { MediaSaver.saveNew(applicationContext) }
    }

    @Suppress("DEPRECATION")
    private fun rawDump(sbn: StatusBarNotification): String {
        val n = sbn.notification
        val e = n.extras
        val cnt = e.getParcelableArray(Notification.EXTRA_MESSAGES)?.size ?: -1
        val txt = (e.getCharSequence(Notification.EXTRA_TEXT) ?: "").toString().take(25)
        return "${hhmm()} ${sbn.packageName} flags=0x${Integer.toHexString(n.flags)} " +
            "title=«${e.getCharSequence(Notification.EXTRA_TITLE)}» msgs=$cnt text=«$txt» " +
            "keys=" + e.keySet().joinToString(",") { it.removePrefix("android.") }
    }

    @Suppress("DEPRECATION")
    private fun handle(sbn: StatusBarNotification) {
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return
        val e = n.extras
        val title = e.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        if (title == "WhatsApp" || title == "WhatsApp Business") return
        val isGroup = e.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        val selfName = e.getCharSequence(Notification.EXTRA_SELF_DISPLAY_NAME)?.toString()
        val selfNames = setOfNotNull(selfName, "You", "أنت", "Me", "أنا")
        if (!selfName.isNullOrBlank() && selfName != Cfg.selfName(this)) Cfg.setSelfName(this, selfName)
        val key = n.shortcutId ?: "${sbn.tag}|${sbn.id}"
        val arr = e.getParcelableArray(Notification.EXTRA_MESSAGES)

        // هل رسائل الآخرين تحمل اسم مرسل؟ ومن هو الطرف الثاني؟
        var anySender = false
        var otherSender: String? = null
        if (arr != null) {
            for (p in arr) {
                val b = p as? Bundle ?: continue
                val s0 = b.getCharSequence("sender")?.toString()
                val n0 = (b.get("sender_person") as? Bundle)?.getCharSequence("name")?.toString()
                val w = if (!s0.isNullOrBlank()) s0 else n0
                if (!w.isNullOrBlank()) {
                    anySender = true
                    if (otherSender == null && w !in selfNames) otherSender = w
                }
            }
        }

        // بعد ما ترد من الإشعار واتساب يخلي العنوان «أنت»: نرجّع اسم المحادثة الحقيقي
        val titleIsSelf = title in selfNames
        val conv = e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
        val chat = if (titleIsSelf) {
            conv?.takeIf { it.isNotBlank() && it !in selfNames }
                ?: Cfg.keyChat(this, key)
                ?: (if (!isGroup) otherSender else null)
                ?: title
        } else title
        if (!titleIsSelf) Cfg.setKeyChat(this, key, chat)

        val normal = mutableListOf<Msg>()
        val deletedTimes = mutableListOf<Long>()
        var imgUri: Uri? = null
        var imgTime = 0L

        var lastMine = 0L
        if (arr != null) {
            for (p in arr) {
                val b = p as? Bundle ?: continue
                val t = b.getCharSequence("text")?.toString() ?: continue
                val time = b.getLong("time", sbn.postTime)
                if (isDeletedText(t)) {
                    deletedTimes.add(time)
                } else {
                    val sender = b.getCharSequence("sender")?.toString()
                    val pName = (b.get("sender_person") as? Bundle)?.getCharSequence("name")?.toString()
                    val who = if (!sender.isNullOrBlank()) sender else pName
                    val mine = (who != null && who in selfNames) || (who.isNullOrBlank() && anySender)
                    val body = if (isGroup && !mine && !sender.isNullOrBlank()) "$sender: $t" else t
                    if (mine && time > lastMine) lastMine = time
                    normal.add(Msg(chat, body, time, false, mine, mine, isGroup))
                    // بعض الإشعارات تحمل رابط الصورة نفسها
                    val type = b.getString("type")
                    val u = b.get("uri") as? Uri
                    if (type != null && type.startsWith("image") && u != null && time >= imgTime) {
                        imgUri = u
                        imgTime = time
                    }
                }
            }
        }
        if (arr == null || (normal.isEmpty() && deletedTimes.isEmpty())) {
            val t = (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))
                ?.toString() ?: return
            if (isDeletedText(t)) deletedTimes.add(sbn.postTime) else normal.add(Msg(chat, t, sbn.postTime))
        }

        Store.noteChat(this, chat, normal.maxOfOrNull { it.time } ?: sbn.postTime)
        Store.add(this, normal)
        // نظّف النسخ اللي انحفظت قبل تحت عمود «أنت»
        if (titleIsSelf && chat != title) Store.dropCopies(this, title, normal)
        Store.repairSelfChats(this)
        // رديت على المحادثة = قريتها: كل اللي قبل ردي يصير مقروء
        if (lastMine > 0) Store.markRead(this, chat, lastMine)
        if (normal.isNotEmpty()) {
            // تحديث ثاني بعد لحظة، ضمان إن الويدجت يلحق التغيير
            handler.postDelayed({ try { UnreadWidget.refresh(applicationContext) } catch (e: Throwable) {} }, 1200)
        }
        for (dt in deletedTimes) {
            if (!Store.markDeleted(this, chat, dt)) Store.addPlaceholder(this, chat, dt)
        }
        Cfg.setNDiag(this, "${hhmm()}: «$chat» رسائل ${normal.size}، محذوفة ${deletedTimes.size}")

        try { captureImage(e, chat, normal, imgUri, imgTime) } catch (x: Throwable) {}
    }

    private fun drawableToBitmap(d: Drawable): Bitmap? {
        if (d is BitmapDrawable && d.bitmap != null) return d.bitmap
        val w = d.intrinsicWidth
        val h = d.intrinsicHeight
        if (w <= 0 || h <= 0) return null
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        d.setBounds(0, 0, w, h)
        d.draw(cv)
        return b
    }

    /** يلتقط الصورة الموجودة في الإشعار نفسه (لو واتساب حاطها) ويحفظها فوراً بدون ما تفتح واتساب */
    @Suppress("DEPRECATION")
    private fun captureImage(e: Bundle, chat: String, normal: List<Msg>, uri: Uri?, uriTime: Long) {
        if (!Cfg.mediaEnabled(this)) return
        var bmp: Bitmap? = null
        try {
            val p = e.get(Notification.EXTRA_PICTURE)
            if (p is Bitmap) bmp = p
            if (bmp == null && Build.VERSION.SDK_INT >= 31) {
                val ic = e.getParcelable<Icon>(Notification.EXTRA_PICTURE_ICON)
                val d = ic?.loadDrawable(this)
                if (d != null) bmp = drawableToBitmap(d)
            }
        } catch (x: Throwable) {
        }
        if (bmp == null && uri == null) return
        val msgTime = if (uriTime > 0) uriTime else (normal.maxOfOrNull { it.time } ?: return)
        val id = Media.saveCapture(applicationContext, bmp, uri, chat, msgTime)
        if (id > 0) {
            // لو ما وصلت النسخة الأصلية خلال 45 ثانية، ننسخ نسخة الإشعار للمعرض
            later(45) {
                val cx = applicationContext
                val m = Media.find(cx, id)
                if (m != null && !m.pub) Media.pubCopy(cx, m)
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rm: RankingMap, reason: Int) {
        if (sbn.packageName !in pkgs) return
        // المحادثة مقروءة إذا فتحها المستخدم أو ألغاها واتساب. ننتظر ثانيتين ونص عشان
        // إشعار الحذف (لو وصل) ياخذ وقته ويتعلّم قبل التنظيف، والمحذوفة ما تنمسح أبداً
        if (reason == REASON_CLICK || reason == REASON_APP_CANCEL) {
            val chat = sbn.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
            val removedAt = System.currentTimeMillis()
            handler.postDelayed({ clearIfRead(chat, removedAt) }, 2500)
        }
    }

    private fun clearIfRead(chat: String, removedAt: Long) {
        // واتساب أحياناً يلغي الإشعار ويعيد نشره برسالة جديدة: لو نفس المحادثة لسا ظاهرة ما نمسح شي
        val stillActive = try {
            activeNotifications?.any {
                it.packageName in pkgs &&
                    it.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() == chat &&
                    ((it.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0)
            } == true
        } catch (e: Exception) {
            false
        }
        if (stillActive) return
        if (Cfg.clearOnRead(applicationContext)) Store.clearChat(applicationContext, chat, removedAt)
        else Store.markRead(applicationContext, chat, removedAt)
    }
}
