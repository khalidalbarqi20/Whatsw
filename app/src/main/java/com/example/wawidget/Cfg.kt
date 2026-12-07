package com.example.wawidget

import android.content.Context
import android.graphics.Color

data class Preset(val name: String, val bg: Int, val fg: Int, val sub: Int, val accent: Int)

object Cfg {
    val presets = listOf(
        Preset("داكن", Color.parseColor("#1F2C34"), Color.WHITE, Color.parseColor("#DDFFFFFF"), Color.parseColor("#25D366")),
        Preset("أسود", Color.BLACK, Color.WHITE, Color.parseColor("#DDFFFFFF"), Color.parseColor("#25D366")),
        Preset("أزرق", Color.parseColor("#0D47A1"), Color.WHITE, Color.parseColor("#DDFFFFFF"), Color.parseColor("#80D8FF")),
        Preset("أخضر", Color.parseColor("#075E54"), Color.WHITE, Color.parseColor("#DDFFFFFF"), Color.parseColor("#7CFC9A")),
        Preset("بنفسجي", Color.parseColor("#4A148C"), Color.WHITE, Color.parseColor("#DDFFFFFF"), Color.parseColor("#E1BEE7")),
        Preset("أبيض", Color.WHITE, Color.parseColor("#111111"), Color.parseColor("#CC000000"), Color.parseColor("#128C7E"))
    )

    private fun prefs(c: Context) = c.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    // المظهر
    fun presetIndex(c: Context) = prefs(c).getInt("preset", 0).coerceIn(0, presets.size - 1)
    fun theme(c: Context) = presets[presetIndex(c)]
    fun setPreset(c: Context, i: Int) = prefs(c).edit().putInt("preset", i).apply()

    /** نسبة الشفافية 0 (معتم) .. 100 (شفاف تماماً) */
    fun transparency(c: Context) = prefs(c).getInt("transp", 10).coerceIn(0, 100)
    fun setTransparency(c: Context, p: Int) = prefs(c).edit().putInt("transp", p).apply()
    fun alpha255(c: Context) = ((100 - transparency(c)) * 255 / 100)

    // المسافة بين الرسائل (dp)
    fun spacing(c: Context) = prefs(c).getInt("spacing", 8).coerceIn(0, 32)
    fun setSpacing(c: Context, v: Int) = prefs(c).edit().putInt("spacing", v).apply()

    // وضع العرض: 0 قائمة، 1 أعمدة
    fun mode(c: Context) = prefs(c).getInt("mode", 0)
    fun setMode(c: Context, m: Int) = prefs(c).edit().putInt("mode", m).apply()
    // حجم الخط (مستوى 0 = أكبر خط، آخر مستوى = أصغر خط) وعدد الأعمدة يتبعه تلقائياً
    val FONT_SP = intArrayOf(18, 16, 14, 12, 10, 9, 8, 7, 6, 5, 4)
    val FONT_COLS = intArrayOf(2, 3, 4, 6, 8, 10, 13, 16, 19, 22, 25)
    const val MAX_COLS = 25

    fun fontLevel(c: Context) = prefs(c).getInt("flevel", 2).coerceIn(0, FONT_SP.size - 1)
    fun setFontLevel(c: Context, l: Int) = prefs(c).edit().putInt("flevel", l).apply()
    fun fontSp(c: Context) = FONT_SP[fontLevel(c)]
    fun cols(c: Context) = FONT_COLS[fontLevel(c)].coerceIn(1, MAX_COLS)
    fun page(c: Context) = prefs(c).getInt("page", 0)
    fun setPage(c: Context, p: Int) = prefs(c).edit().putInt("page", p).apply()

    // الرسالة المفتوحة للقراءة الكاملة
    fun detail(c: Context): Pair<String, Long>? {
        val ch = prefs(c).getString("d_chat", null) ?: return null
        return Pair(ch, prefs(c).getLong("d_time", 0L))
    }
    fun setDetail(c: Context, chat: String, t: Long) =
        prefs(c).edit().putString("d_chat", chat).putLong("d_time", t).apply()
    fun clearDetail(c: Context) = prefs(c).edit().remove("d_chat").remove("d_time").apply()

    // الوسيط المفتوح للعرض داخل الويدجت (-1 = لا شي)
    fun viewMedia(c: Context) = prefs(c).getLong("v_media", -1L)
    fun setViewMedia(c: Context, id: Long) = prefs(c).edit().putLong("v_media", id).apply()

    // تشخيص آخر فحص للوسائط
    fun diag(c: Context): String = prefs(c).getString("mdiag", "") ?: ""
    fun setDiag(c: Context, t: String) = prefs(c).edit().putString("mdiag", t).apply()

    // مدة احتفاظ الودجت بالرسائل: آخر خيار = بدون حد (حتى تمسحها بنفسك)
    val KEEP_NAMES = arrayOf("١٢ ساعة", "يوم", "٣ أيام", "أسبوع", "بدون حد (حتى الإيقاف)")
    val KEEP_MS = longArrayOf(12 * 3600_000L, 24 * 3600_000L, 72 * 3600_000L, 7 * 24 * 3600_000L, Long.MAX_VALUE)
    fun keepLevel(c: Context) = prefs(c).getInt("keep", 4).coerceIn(0, KEEP_MS.size - 1)
    fun setKeepLevel(c: Context, l: Int) = prefs(c).edit().putInt("keep", l).apply()
    fun keepMs(c: Context) = KEEP_MS[keepLevel(c)]

    // لما تنقرأ المحادثة: false = الرسائل تبقى (وتظهر باهتة)، true = تنحذف من الودجت
    fun clearOnRead(c: Context) = prefs(c).getBoolean("clear_read", false)
    fun setClearOnRead(c: Context, v: Boolean) = prefs(c).edit().putBoolean("clear_read", v).apply()

    // فاصل الأعمدة: السماكة (dp) واللون
    val DIV_NAMES = arrayOf("رمادي", "أخضر", "أبيض", "أصفر", "أحمر", "أزرق")
    val DIV_COLORS = intArrayOf(
        Color.parseColor("#99888888"), Color.parseColor("#FF25D366"), Color.parseColor("#FFFFFFFF"),
        Color.parseColor("#FFFFC107"), Color.parseColor("#FFE53935"), Color.parseColor("#FF2196F3")
    )
    // تأكيد زر «مسح الكل» بضغطتين (وقت أول ضغطة)
    fun clrPending(c: Context) = prefs(c).getLong("clr_pending", 0L)
    fun setClrPending(c: Context, t: Long) = prefs(c).edit().putLong("clr_pending", t).apply()

    // ربط الإشعار (مفتاحه) باسم المحادثة الحقيقي، عشان لو واتساب غيّر العنوان إلى «أنت» بعد ردّك
    fun keyChat(c: Context, key: String): String? = prefs(c).getString("ck_$key", null)
    fun setKeyChat(c: Context, key: String, chat: String) = prefs(c).edit().putString("ck_$key", chat).apply()

    // اسمي كما يظهر في الإشعارات (أنت / You ...)
    fun selfName(c: Context): String? = prefs(c).getString("self_name", null)
    fun setSelfName(c: Context, n: String) = prefs(c).edit().putString("self_name", n).apply()

    // آخر انهيار + آخر فحص للحارس
    fun crash(c: Context): String = prefs(c).getString("crash", "") ?: ""
    fun setCrash(c: Context, t: String) { prefs(c).edit().putString("crash", t).commit() }
    fun watch(c: Context): String = prefs(c).getString("watch", "") ?: ""
    fun setWatch(c: Context, t: String) = prefs(c).edit().putString("watch", t).apply()

    // المسافة بين الأعمدة (dp) عشان ما تتداخل النصوص
    fun colGap(c: Context) = prefs(c).getInt("col_gap", 3).coerceIn(0, 16)
    fun setColGap(c: Context, v: Int) = prefs(c).edit().putInt("col_gap", v).apply()
    fun divW(c: Context) = prefs(c).getInt("div_w", 1).coerceIn(0, 8)
    fun setDivW(c: Context, v: Int) = prefs(c).edit().putInt("div_w", v).apply()
    fun divColorIdx(c: Context) = prefs(c).getInt("div_c", 0).coerceIn(0, DIV_COLORS.size - 1)
    fun setDivColor(c: Context, i: Int) = prefs(c).edit().putInt("div_c", i).apply()
    fun divColor(c: Context) = DIV_COLORS[divColorIdx(c)]

    // حفظ الوسائط
    fun mediaEnabled(c: Context) = prefs(c).getBoolean("media", false)
    fun setMediaEnabled(c: Context, v: Boolean) = prefs(c).edit().putBoolean("media", v).apply()
    fun saved(c: Context) = prefs(c).getInt("saved", 0)
    fun addSaved(c: Context, n: Int) = prefs(c).edit().putInt("saved", saved(c) + n).apply()
    fun lastId(c: Context, key: String) = prefs(c).getLong(key, -1L)
    fun setLastId(c: Context, key: String, v: Long) = prefs(c).edit().putLong(key, v).apply()

    // وقت تفعيل الحفظ (نحفظ فقط الملفات الأحدث منه)
    fun mediaSince(c: Context) = prefs(c).getLong("m_since", 0L)
    fun setMediaSince(c: Context, v: Long) = prefs(c).edit().putLong("m_since", v).apply()

    // تشخيص آخر إشعار واتساب تمت معالجته
    fun ndiag(c: Context): String = prefs(c).getString("ndiag", "") ?: ""
    fun setNDiag(c: Context, t: String) = prefs(c).edit().putString("ndiag", t).apply()

    // عدّاد إشعارات واتساب اللي وصلت للخدمة + آخر إشعار خام (للتشخيص)
    fun posted(c: Context) = prefs(c).getInt("posted", 0)
    fun bumpPosted(c: Context) = prefs(c).edit().putInt("posted", posted(c) + 1).apply()
    fun raw(c: Context): String = prefs(c).getString("raw", "") ?: ""
    fun setRaw(c: Context, t: String) = prefs(c).edit().putString("raw", t).apply()
}
