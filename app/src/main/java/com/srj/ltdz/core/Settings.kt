package com.srj.ltdz.core

import android.content.Context

enum class ViewStyle(val id: String, val labelKey: String) {
    BENCH("bench", "Bench"),
    CLASSIC("classic", "Classic"),
    INSTRUMENT("instrument", "Instrument"),
    MODERN("modern", "Modern");

    companion object {
        fun fromId(id: String?): ViewStyle = when (id) {
            "bench" -> BENCH
            "classic" -> CLASSIC
            "instrument" -> INSTRUMENT
            "modern", "flat" -> MODERN
            else -> CLASSIC
        }
    }
}

data class Preset(val labelKey: String, val style: ViewStyle, val theme: ThemeId)

object Presets {
    val ALL: List<Preset> = listOf(
        Preset("Light bench", ViewStyle.BENCH, ThemeId.LIGHT),
        Preset("Dark", ViewStyle.CLASSIC, ThemeId.DARK),
        Preset("Phosphor", ViewStyle.INSTRUMENT, ThemeId.PHOSPHOR),
        Preset("Modern", ViewStyle.MODERN, ThemeId.DARK),
    )
}

data class Settings(
    var style: ViewStyle = ViewStyle.CLASSIC,
    var theme: ThemeId = ThemeId.DARK,
    var language: Language? = null,
    var port: String? = null,
    var startHz: Long = 35_000_000L,
    var stopHz: Long = 4_400_000_000L,
    var points: Int = 438,
    var averaging: Int = 4,
    var showMaxHold: Boolean = false,
    var showMinHold: Boolean = false,
    var scaleAuto: Boolean = true,
    var scaleTop: Float = 0.0f,
    var scaleDiv: Float = 10.0f,
    var compactControls: Boolean = false,
    var controlsCollapsed: Boolean = false,
    var tabsCollapsed: Boolean = false,
    var actionDotX: Float = -1f,
    var actionDotY: Float = -1f,
    var tabsDotX: Float = -1f,
    var tabsDotY: Float = -1f,
) {
    fun effectiveLanguage(): Language = language ?: Language.fromEnvironment()

    fun save(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString("style", style.id)
            .putString("theme", theme.id)
            .putString("language", language?.code)
            .putString("port", port)
            .putLong("start_hz", startHz)
            .putLong("stop_hz", stopHz)
            .putInt("points", points)
            .putInt("averaging", averaging)
            .putBoolean("show_max_hold", showMaxHold)
            .putBoolean("show_min_hold", showMinHold)
            .putBoolean("scale_auto", scaleAuto)
            .putFloat("scale_top", scaleTop)
            .putFloat("scale_div", scaleDiv)
            .putBoolean("compact_controls", compactControls)
            .putBoolean("controls_collapsed", controlsCollapsed)
            .putBoolean("tabs_collapsed", tabsCollapsed)
            .putFloat("action_dot_x", actionDotX)
            .putFloat("action_dot_y", actionDotY)
            .putFloat("tabs_dot_x", tabsDotX)
            .putFloat("tabs_dot_y", tabsDotY)
            .apply()
    }

    companion object {
        const val SIMULATOR_ID = "simulator"
        private const val PREFS_NAME = "ltdz_settings"

        fun load(context: Context): Settings {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return Settings(
                style = ViewStyle.fromId(prefs.getString("style", null)),
                theme = ThemeId.fromId(prefs.getString("theme", null)),
                language = Language.fromCode(prefs.getString("language", null)),
                port = prefs.getString("port", null),
                startHz = prefs.getLong("start_hz", 35_000_000L)
                    .coerceIn(Protocol.MIN_FREQ_HZ, Protocol.MAX_FREQ_HZ - 100_000L),
                stopHz = prefs.getLong("stop_hz", 4_400_000_000L)
                    .coerceIn(Protocol.MIN_FREQ_HZ + 100_000L, Protocol.MAX_FREQ_HZ),
                points = prefs.getInt("points", 438).coerceIn(2, 9999),
                averaging = prefs.getInt("averaging", 4).let { if (it in setOf(1, 4, 16)) it else 4 },
                showMaxHold = prefs.getBoolean("show_max_hold", false),
                showMinHold = prefs.getBoolean("show_min_hold", false),
                scaleAuto = prefs.getBoolean("scale_auto", true),
                scaleTop = prefs.getFloat("scale_top", 0.0f),
                scaleDiv = prefs.getFloat("scale_div", 10.0f).coerceAtLeast(0.1f),
                compactControls = prefs.getBoolean("compact_controls", false),
                controlsCollapsed = prefs.getBoolean("controls_collapsed", false),
                tabsCollapsed = prefs.getBoolean("tabs_collapsed", false),
                actionDotX = prefs.getFloat("action_dot_x", -1f),
                actionDotY = prefs.getFloat("action_dot_y", -1f),
                tabsDotX = prefs.getFloat("tabs_dot_x", -1f),
                tabsDotY = prefs.getFloat("tabs_dot_y", -1f),
            )
        }
    }
}
