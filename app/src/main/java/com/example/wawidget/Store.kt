package com.example.wawidget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Msg(val chat: String, val text: String, val time: Long, val deleted: Boolean = false, val read: Boolean = false,
    val mine: Boolean = false, val grp: Boolean = false
)
data class ChatSummary(val chat: String, val count: Int, val msgs: List<Msg>, val time: Long)

object Store {
    private const val DELETED_WINDOW_MS = 3 * 24 * 60 * 60 * 1000L
    private const val MLOG_MS = 30L * 24 * 60 * 60 * 1000L
    private const val MLOG_CAP = 600
    private const val CHATS_CAP = 300
    private const val MSG_CAP = 3000

    // مهم: ما نستدعي الويدجت (refresh) أبداً وإحنا ماسكين قفل، عشان ما يصير deadlock مع قفل Media
    private val lock = Any()
    private val mlock = Any()

    private fun prefs(c: Context) = c.getSharedPreferences("wa", Context.MODE_PRIVATE)
    private fun mprefs(c: Context) = c.getSharedPreferences("wa_mlog", Context.MODE_PRIVATE)

    private fun loadLocked(c: Context): MutableList<Msg> {
        val out = mutableListOf<Msg>()
        val arr = try { JSONArray(prefs(c).getString("items", "[]")) } catch (e: Exception) { JSONArray() }
        val now = System.currentTimeMillis()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val t = o.optLong("t", 0L)
            val d = o.optBoolean("d", false)
            val keep = Cfg.keepMs(c)
            val win = if (d) maxOf(keep, DELETED_WINDOW_MS) else keep
            val cutoff = if (win == Long.MAX_VALUE) Long.MIN_VALUE else now - win
            if (t >= cutoff) out.add(Msg(o.optString("c"), o.optString("m"), t, d, o.optBoolean("r", false), o.optBoolean("mn", false), o.optBoolean("g", false)))
        }
        return out
    }

    private fun saveLocked(c: Context, list: List<Msg>) {
        val arr = JSONArray()
        for (m in list.sortedByDescending { it.time }.take(MSG_CAP)) arr.put(
            JSONObject().put("c", m.chat).put("m", m.text).put("t", m.time).put("d", m.deleted).put("r", m.read).put("mn", m.mine).put("g", m.grp)
        )
        prefs(c).edit().putString("items", arr.toString()).apply()
    }

    fun load(c: Context): MutableList<Msg> = synchronized(lock) { loadLocked(c) }

    fun add(c: Context, msgs: List<Msg>) {
        if (msgs.isEmpty()) return
        val changed = synchronized(lock) {
            val list = loadLocked(c)
            var ch = false
            for (m in msgs) {
                if (list.none { it.chat == m.chat && it.time == m.time && it.text == m.text }) {
                    list.add(m)
                    ch = true
                }
            }
            if (ch) saveLocked(c, list)
            ch
        }
        logMedia(c, msgs)
        if (changed) UnreadWidget.refresh(c)
    }

    /** تعليم رسالة موجودة (نفس المحادثة ونفس وقتها) كمحذوفة مع بقاء نصها الأصلي */
    fun markDeleted(c: Context, chat: String, time: Long): Boolean {
        var found = false
        var changed = false
        synchronized(lock) {
            val list = loadLocked(c)
            val i = list.indexOfFirst { it.chat == chat && it.time == time }
            if (i >= 0) {
                found = true
                if (!list[i].deleted) {
                    list[i] = list[i].copy(deleted = true)
                    saveLocked(c, list)
                    changed = true
                }
            }
        }
        if (changed) UnreadWidget.refresh(c)
        if (found) Media.markDeleted(c, chat, time)
        return found
    }

    /** لو وصل إشعار حذف بدون ما نعرف الرسالة الأصلية */
    fun addPlaceholder(c: Context, chat: String, time: Long) {
        var changed = false
        synchronized(lock) {
            val list = loadLocked(c)
            if (list.none { it.chat == chat && it.time == time }) {
                list.add(Msg(chat, "رسالة محذوفة (ما انحفظ نصها)", time, true))
                saveLocked(c, list)
                changed = true
            }
        }
        if (changed) UnreadWidget.refresh(c)
        Media.markDeleted(c, chat, time)
    }

    /** المحادثة انقرأت: نعلّم رسائلها كمقروءة (تبقى في الودجت باهتة) */
    fun markRead(c: Context, chat: String, upTo: Long = Long.MAX_VALUE) {
        var changed = false
        synchronized(lock) {
            val list = loadLocked(c)
            for (i in list.indices) {
                val m = list[i]
                if (m.chat == chat && !m.read && m.time <= upTo) { list[i] = m.copy(read = true); changed = true }
            }
            if (changed) saveLocked(c, list)
        }
        if (changed) UnreadWidget.refresh(c)
    }

    /** المحادثة انقرأت: نحذف رسائلها (اللي وقتها قبل upTo) من الويدجت لكن نبقي المحذوفة */
    fun clearChat(c: Context, chat: String, upTo: Long = Long.MAX_VALUE) {
        synchronized(lock) {
            saveLocked(c, loadLocked(c).filter { it.chat != chat || it.deleted || it.time > upTo })
        }
        UnreadWidget.refresh(c)
    }

    /** يمسح الرسائل المقروءة من الودجت (المحذوفة تبقى، ولها زر مسح خاص) */
    fun clearRead(c: Context) {
        synchronized(lock) { saveLocked(c, loadLocked(c).filter { !it.read || it.deleted }) }
        UnreadWidget.refresh(c)
    }

    /** رسائل انحفظت تحت اسم «أنت»: نشيل المكرر، ونرجّع الباقي لمحادثتها الصحيحة (الأقرب بالوقت) */
    fun repairSelfChats(c: Context) {
        var changed = false
        synchronized(lock) {
            val list = loadLocked(c)
            val selfSet = setOf("أنت", "You", "Me", "أنا") + setOfNotNull(Cfg.selfName(c))
            val self = list.filter { it.chat in selfSet }
            if (self.isEmpty()) return
            val real = list.filter { it.chat !in selfSet }
            val sig = real.map { "${it.time}|${it.text}" }.toHashSet()
            val have = real.map { "${it.chat}|${it.time}|${it.text}" }.toHashSet()
            val out = ArrayList<Msg>(real)
            for (m in self) {
                if ("${m.time}|${m.text}" in sig) { changed = true; continue }
                val target = real.filter { Math.abs(it.time - m.time) <= 900_000L }
                    .minByOrNull { Math.abs(it.time - m.time) }?.chat
                if (target == null) { out.add(m); continue }
                val k = "$target|${m.time}|${m.text}"
                changed = true
                if (k in have) continue
                have.add(k)
                out.add(m.copy(chat = target))
            }
            if (changed) saveLocked(c, out)
        }
        if (changed) UnreadWidget.refresh(c)
    }

    /** يشيل نسخ رسائل انحفظت تحت اسم خاطئ (مثل «أنت») بعد ما عرفنا اسم المحادثة الصحيح */
    fun dropCopies(c: Context, chat: String, ms: List<Msg>) {
        val keys = ms.map { "${it.time}|${it.text}" }.toSet()
        var changed = false
        synchronized(lock) {
            val list = loadLocked(c)
            val keep = list.filter { !(it.chat == chat && "${it.time}|${it.text}" in keys) }
            if (keep.size != list.size) { saveLocked(c, keep); changed = true }
        }
        if (changed) UnreadWidget.refresh(c)
    }

    /** يمسح كل رسائل الودجت (حتى المحذوفة) */
    fun clearAll(c: Context) {
        synchronized(lock) { saveLocked(c, emptyList()) }
        UnreadWidget.refresh(c)
    }

    fun clearDeleted(c: Context) {
        synchronized(lock) { saveLocked(c, loadLocked(c).filter { !it.deleted }) }
        UnreadWidget.refresh(c)
    }

    fun summaries(c: Context): List<ChatSummary> =
        load(c).groupBy { it.chat }.map { (chat, msgs) ->
            val sorted = msgs.sortedBy { it.time }
            ChatSummary(chat, sorted.count { !it.read }, sorted, sorted.last().time)
        }.sortedByDescending { it.time }

    /** كل الرسائل، الأحدث أولاً */
    fun messages(c: Context): List<Msg> = load(c).sortedByDescending { it.time }

    fun find(c: Context, chat: String, t: Long): Msg? =
        load(c).firstOrNull { it.chat == chat && it.time == t }

    // ---- سجل رسائل الوسائط (30 يوم) وأسماء المحادثات المعروفة، للاستيراد حسب المحادثة ----
    private fun readLog(c: Context): MutableList<Msg> {
        val out = ArrayList<Msg>()
        val arr = try { JSONArray(mprefs(c).getString("items", "[]")) } catch (e: Exception) { JSONArray() }
        val cutoff = System.currentTimeMillis() - MLOG_MS
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val t = o.optLong("t", 0L)
            if (t >= cutoff) out.add(Msg(o.optString("c"), o.optString("m"), t))
        }
        return out
    }

    private fun logMedia(c: Context, msgs: List<Msg>) {
        val add = msgs.filter { Media.kindOf(it.text) >= 0 }
        if (add.isEmpty()) return
        try {
            synchronized(mlock) {
                val list = readLog(c)
                for (m in add) {
                    if (list.none { it.chat == m.chat && it.time == m.time }) list.add(m)
                }
                val keep = list.sortedByDescending { it.time }.take(MLOG_CAP)
                val arr = JSONArray()
                for (m in keep) arr.put(JSONObject().put("c", m.chat).put("m", m.text).put("t", m.time))
                mprefs(c).edit().putString("items", arr.toString()).apply()
            }
        } catch (e: Exception) {
        }
    }

    fun mediaLog(c: Context): List<Msg> =
        try { synchronized(mlock) { readLog(c) } } catch (e: Exception) { emptyList() }

    fun noteChat(c: Context, chat: String, time: Long) {
        try {
            synchronized(mlock) {
                val o = try { JSONObject(mprefs(c).getString("chats", "{}")) } catch (e: Exception) { JSONObject() }
                if (time > o.optLong(chat, 0L)) o.put(chat, time)
                if (o.length() > CHATS_CAP) {
                    val names = o.keys().asSequence().toList().sortedBy { o.optLong(it, 0L) }
                    for (n in names.take(o.length() - CHATS_CAP)) o.remove(n)
                }
                mprefs(c).edit().putString("chats", o.toString()).apply()
            }
        } catch (e: Exception) {
        }
    }

    /** كل المحادثات اللي عرفناها، الأحدث أولاً */
    fun knownChats(c: Context): List<String> {
        val times = HashMap<String, Long>()
        try {
            synchronized(mlock) {
                val o = JSONObject(mprefs(c).getString("chats", "{}"))
                for (k in o.keys()) times[k] = o.optLong(k, 0L)
            }
        } catch (e: Exception) {
        }
        for (m in load(c)) if (m.time > (times[m.chat] ?: 0L)) times[m.chat] = m.time
        for (m in mediaLog(c)) if (m.time > (times[m.chat] ?: 0L)) times[m.chat] = m.time
        for (m in Media.all(c)) {
            val ch = m.chat ?: continue
            if (m.time > (times[ch] ?: 0L)) times[ch] = m.time
        }
        return times.entries.sortedByDescending { it.value }.map { it.key }
    }

    /** تقسيم الرسالة الطويلة لقطع عشان تنعرض وتتمرر كاملة */
    fun chunks(text: String, size: Int = 250): List<String> {
        val out = mutableListOf<String>()
        var rest = text
        while (rest.length > size) {
            var cut = rest.lastIndexOf('\n', size)
            if (cut < size / 2) cut = rest.lastIndexOf(' ', size)
            if (cut < size / 2) cut = size
            out.add(rest.substring(0, cut).trimEnd())
            rest = rest.substring(cut).trimStart()
        }
        if (rest.isNotEmpty()) out.add(rest)
        return out
    }

    fun markSeen(c: Context) = prefs(c).edit().putLong("last_seen", System.currentTimeMillis()).apply()
    fun lastSeen(c: Context): Long = prefs(c).getLong("last_seen", 0L)

    fun fmt(t: Long): String =
        SimpleDateFormat("h:mm a", Locale("ar")).format(Date(t))

    /** تاريخ ووقت بالساعة والدقيقة */
    fun fmtFull(t: Long): String =
        SimpleDateFormat("d MMM  h:mm a", Locale("ar")).format(Date(t))
}
