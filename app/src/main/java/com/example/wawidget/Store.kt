package com.example.wawidget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Msg(val chat: String, val text: String, val time: Long)
data class ChatSummary(val chat: String, val count: Int, val msgs: List<Msg>, val time: Long)

object Store {
    private const val WINDOW_MS = 12 * 60 * 60 * 1000L

    private fun prefs(c: Context) = c.getSharedPreferences("wa", Context.MODE_PRIVATE)

    @Synchronized
    fun load(c: Context): MutableList<Msg> {
        val out = mutableListOf<Msg>()
        val arr = try { JSONArray(prefs(c).getString("items", "[]")) } catch (e: Exception) { JSONArray() }
        val cutoff = System.currentTimeMillis() - WINDOW_MS
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val t = o.getLong("t")
            if (t >= cutoff) out.add(Msg(o.getString("c"), o.getString("m"), t))
        }
        return out
    }

    @Synchronized
    private fun save(c: Context, list: List<Msg>) {
        val arr = JSONArray()
        for (m in list) arr.put(JSONObject().put("c", m.chat).put("m", m.text).put("t", m.time))
        prefs(c).edit().putString("items", arr.toString()).apply()
    }

    @Synchronized
    fun add(c: Context, msgs: List<Msg>) {
        val list = load(c)
        for (m in msgs) if (!list.contains(m)) list.add(m)
        save(c, list)
        UnreadWidget.refresh(c)
    }

    @Synchronized
    fun clearChat(c: Context, chat: String) {
        save(c, load(c).filter { it.chat != chat })
        UnreadWidget.refresh(c)
    }

    fun summaries(c: Context): List<ChatSummary> =
        load(c).groupBy { it.chat }.map { (chat, msgs) ->
            val sorted = msgs.sortedBy { it.time }
            ChatSummary(chat, sorted.size, sorted, sorted.last().time)
        }.sortedByDescending { it.time }

    /** كل الرسائل، الأحدث أولاً */
    fun messages(c: Context): List<Msg> = load(c).sortedByDescending { it.time }

    fun markSeen(c: Context) = prefs(c).edit().putLong("last_seen", System.currentTimeMillis()).apply()
    fun lastSeen(c: Context): Long = prefs(c).getLong("last_seen", 0L)

    fun fmt(t: Long): String =
        SimpleDateFormat("h:mm a", Locale("ar")).format(Date(t))

    /** تاريخ ووقت بالساعة والدقيقة */
    fun fmtFull(t: Long): String =
        SimpleDateFormat("d MMM  h:mm a", Locale("ar")).format(Date(t))
}
