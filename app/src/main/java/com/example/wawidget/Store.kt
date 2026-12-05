package com.example.wawidget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Msg(val chat: String, val text: String, val time: Long, val deleted: Boolean = false)
data class ChatSummary(val chat: String, val count: Int, val msgs: List<Msg>, val time: Long)

object Store {
    private const val WINDOW_MS = 12 * 60 * 60 * 1000L
    private const val DELETED_WINDOW_MS = 3 * 24 * 60 * 60 * 1000L

    private fun prefs(c: Context) = c.getSharedPreferences("wa", Context.MODE_PRIVATE)

    @Synchronized
    fun load(c: Context): MutableList<Msg> {
        val out = mutableListOf<Msg>()
        val arr = try { JSONArray(prefs(c).getString("items", "[]")) } catch (e: Exception) { JSONArray() }
        val now = System.currentTimeMillis()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val t = o.getLong("t")
            val d = o.optBoolean("d", false)
            val cutoff = now - (if (d) DELETED_WINDOW_MS else WINDOW_MS)
            if (t >= cutoff) out.add(Msg(o.getString("c"), o.getString("m"), t, d))
        }
        return out
    }

    @Synchronized
    private fun save(c: Context, list: List<Msg>) {
        val arr = JSONArray()
        for (m in list) arr.put(
            JSONObject().put("c", m.chat).put("m", m.text).put("t", m.time).put("d", m.deleted)
        )
        prefs(c).edit().putString("items", arr.toString()).apply()
    }

    @Synchronized
    fun add(c: Context, msgs: List<Msg>) {
        if (msgs.isEmpty()) return
        val list = load(c)
        for (m in msgs) {
            if (list.none { it.chat == m.chat && it.time == m.time && it.text == m.text }) list.add(m)
        }
        save(c, list)
        UnreadWidget.refresh(c)
    }

    /** تعليم رسالة موجودة (نفس المحادثة ونفس وقتها) كمحذوفة مع بقاء نصها الأصلي */
    @Synchronized
    fun markDeleted(c: Context, chat: String, time: Long): Boolean {
        val list = load(c)
        val i = list.indexOfFirst { it.chat == chat && it.time == time }
        if (i < 0) return false
        if (!list[i].deleted) {
            list[i] = list[i].copy(deleted = true)
            save(c, list)
            UnreadWidget.refresh(c)
        }
        return true
    }

    /** لو وصل إشعار حذف بدون ما نعرف الرسالة الأصلية */
    @Synchronized
    fun addPlaceholder(c: Context, chat: String, time: Long) {
        val list = load(c)
        if (list.any { it.chat == chat && it.time == time }) return
        list.add(Msg(chat, "رسالة محذوفة (ما انحفظ نصها)", time, true))
        save(c, list)
        UnreadWidget.refresh(c)
    }

    /** المحادثة انقرأت: نحذف رسائلها من الويدجت لكن نبقي المحذوفة */
    @Synchronized
    fun clearChat(c: Context, chat: String) {
        save(c, load(c).filter { it.chat != chat || it.deleted })
        UnreadWidget.refresh(c)
    }

    @Synchronized
    fun clearDeleted(c: Context) {
        save(c, load(c).filter { !it.deleted })
        UnreadWidget.refresh(c)
    }

    fun summaries(c: Context): List<ChatSummary> =
        load(c).groupBy { it.chat }.map { (chat, msgs) ->
            val sorted = msgs.sortedBy { it.time }
            ChatSummary(chat, sorted.size, sorted, sorted.last().time)
        }.sortedByDescending { it.time }

    /** كل الرسائل، الأحدث أولاً */
    fun messages(c: Context): List<Msg> = load(c).sortedByDescending { it.time }

    fun find(c: Context, chat: String, t: Long): Msg? =
        load(c).firstOrNull { it.chat == chat && it.time == t }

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
