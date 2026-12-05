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

    fun presetIndex(c: Context) = prefs(c).getInt("preset", 0).coerceIn(0, presets.size - 1)
    fun theme(c: Context) = presets[presetIndex(c)]
    fun setPreset(c: Context, i: Int) = prefs(c).edit().putInt("preset", i).apply()

    /** نسبة الشفافية 0 (معتم) .. 100 (شفاف تماماً) */
    fun transparency(c: Context) = prefs(c).getInt("transp", 10).coerceIn(0, 100)
    fun setTransparency(c: Context, p: Int) = prefs(c).edit().putInt("transp", p).apply()
    fun alpha255(c: Context) = ((100 - transparency(c)) * 255 / 100)
}
