package com.srj.ltdz.core

import android.graphics.Color

enum class ThemeId(val id: String, val labelKey: String) {
    DARK("dark", "Dark"),
    LIGHT("light", "Light"),
    PHOSPHOR("phosphor", "Phosphor");

    fun theme(): Theme = when (this) {
        DARK -> Theme(
            id = this,
            background = Color.rgb(17, 17, 17),
            panel = Color.rgb(27, 27, 27),
            text = Color.rgb(207, 207, 207),
            textDim = Color.rgb(154, 154, 154),
            grid = Color.rgb(47, 47, 47),
            axis = Color.rgb(85, 85, 85),
            trace = Color.rgb(255, 210, 74),
            traceSecondary = Color.rgb(120, 170, 255),
            accent = Color.rgb(74, 163, 255),
            marker = Color.rgb(255, 120, 90),
        )
        PHOSPHOR -> Theme(
            id = this,
            background = Color.rgb(5, 8, 5),
            panel = Color.rgb(12, 18, 12),
            text = Color.rgb(143, 227, 155),
            textDim = Color.rgb(76, 154, 92),
            grid = Color.rgb(31, 58, 36),
            axis = Color.rgb(47, 107, 58),
            trace = Color.rgb(57, 255, 106),
            traceSecondary = Color.rgb(120, 200, 140),
            accent = Color.rgb(57, 255, 106),
            marker = Color.rgb(255, 138, 106),
        )
        LIGHT -> Theme(
            id = this,
            background = Color.rgb(255, 255, 255),
            panel = Color.rgb(240, 242, 246),
            text = Color.rgb(29, 35, 48),
            textDim = Color.rgb(93, 102, 121),
            grid = Color.rgb(225, 229, 236),
            axis = Color.rgb(150, 158, 174),
            trace = Color.rgb(31, 95, 214),
            traceSecondary = Color.rgb(200, 90, 30),
            accent = Color.rgb(31, 95, 214),
            marker = Color.rgb(200, 50, 40),
        )
    }

    companion object {
        fun fromId(id: String?): ThemeId = entries.firstOrNull { it.id == id } ?: DARK
    }
}

data class Theme(
    val id: ThemeId,
    val background: Int,
    val panel: Int,
    val text: Int,
    val textDim: Int,
    val grid: Int,
    val axis: Int,
    val trace: Int,
    val traceSecondary: Int,
    val accent: Int,
    val marker: Int,
) {
    /** Fill of an unlit front-panel key: a step lighter (dark) or darker (light) than panel. */
    fun keyFill(): Int {
        val light = id == ThemeId.LIGHT
        val shift: (Int) -> Int = { v ->
            if (light) (v - 22).coerceAtLeast(0) else (v + 26).coerceAtMost(255)
        }
        return Color.rgb(shift(Color.red(panel)), shift(Color.green(panel)), shift(Color.blue(panel)))
    }

    fun keyPressedFill(): Int {
        val light = id == ThemeId.LIGHT
        val shift: (Int) -> Int = { v ->
            if (light) (v - 42).coerceAtLeast(0) else (v + 48).coerceAtMost(255)
        }
        return Color.rgb(shift(Color.red(panel)), shift(Color.green(panel)), shift(Color.blue(panel)))
    }

    fun separator(): Int {
        val light = id == ThemeId.LIGHT
        val shift: (Int) -> Int = { v ->
            if (light) (v - 34).coerceAtLeast(0) else (v + 22).coerceAtMost(255)
        }
        return Color.rgb(shift(Color.red(panel)), shift(Color.green(panel)), shift(Color.blue(panel)))
    }

    companion object {
        fun withAlpha(color: Int, alpha: Int): Int =
            Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

        fun contrastText(fill: Int): Int {
            val l = 0.299f * Color.red(fill) + 0.587f * Color.green(fill) + 0.114f * Color.blue(fill)
            return if (l > 140f) Color.BLACK else Color.WHITE
        }

        val SWEEP_GREEN = Color.rgb(40, 140, 70)
        val STOP_RED = Color.rgb(190, 60, 50)
    }
}
