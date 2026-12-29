package com.axionqs.bento.config

import android.graphics.Color
import org.json.JSONObject

data class QsConfig(
    // Master / Safety
    val enabled: Boolean = true,
    val crashGuardEnabled: Boolean = true,
    val forceBypass: Boolean = false,
    val tileOrder: String = "wifi,bt,cell,flashlight,airplane,rotation,dark,dnd,hotspot,location,battery,screenrecord,night,reduce_brightness,cast,alarm,auto_brightness,cameratoggle,mictoggle",

    // Grid & Panel
    val columns: Int = 4,
    val outerPaddingH: Int = 16,      // dp
    val outerPaddingTop: Int = 46,    // dp (clears status bar)
    val outerPaddingBottom: Int = 24, // dp
    val gapH: Int = 12,               // dp
    val gapV: Int = 12,               // dp
    val panelTintAlpha: Int = 205,    // 0..255 (lets native shade blur shine through)
    val panelTintColor: String = "#0E1B20",

    // Header
    val showHeader: Boolean = true,
    val headerBottomGap: Int = 18,    // dp
    val headerDateSize: Int = 17,     // sp
    val headerBtnSize: Int = 40,      // dp
    val headerBtnRadius: Int = 999,   // dp (999 = circle)

    // 2x2 Media Card
    val showMediaCard: Boolean = true,
    val mediaHeight: Int = 176,       // dp
    val mediaRadius: Int = 28,        // dp
    val mediaPadding: Int = 16,       // dp
    val mediaBgAlpha: Int = 215,      // 0..255

    // 2x1 Connectivity Pills (top-right stack next to media)
    val pillHeight: Int = 82,         // dp
    val pillRadius: Int = 999,        // dp (999 = full pill)
    val pillBadgeSize: Int = 48,      // dp
    val pillIconSize: Int = 22,       // dp
    val pillTitleSize: Int = 14,      // sp
    val pillSubtitleSize: Int = 12,   // sp
    val pillShowSubtitle: Boolean = true,

    // 1x2 Vertical Capsule Sliders (Volume & Brightness)
    val showVerticalSliders: Boolean = true,
    val sliderWidthPercent: Int = 100,// 60..100% of a grid column
    val sliderHeight: Int = 188,      // dp (length)
    val sliderRadius: Int = 999,      // dp (999 = capsule)
    val sliderIconSize: Int = 22,     // dp
    val sliderHaptics: Boolean = true,
    val sliderTrackAlpha: Int = 215,  // 0..255

    // 1x1 Icon Tiles
    val tileHeight: Int = 88,         // dp
    val tileWidthPercent: Int = 100,  // 70..100% of a grid column
    val tileRadius: Int = 999,        // dp (0=square, 20=squircle, 999=circle)
    val tileIconSize: Int = 23,       // dp
    val tileShowLabel: Boolean = false,
    val tileBgAlpha: Int = 215,       // 0..255

    // Colors
    val useMonetAccent: Boolean = false,
    val accentColor: String = "#B7DEFA",
    val activeIconColor: String = "#0E1A22",
    val inactiveSurfaceColor: String = "#1B2429",
    val sliderTrackColor: String = "#151D22",
    val primaryTextColor: String = "#F2F7FA",
    val secondaryTextColor: String = "#A9BBC4",

    // Extra rows
    val maxIconTileRows: Int = 4
) {
    fun toJson(): String = JSONObject().apply {
        put("enabled", enabled)
        put("crashGuardEnabled", crashGuardEnabled)
        put("forceBypass", forceBypass)
        put("tileOrder", tileOrder)

        put("columns", columns)
        put("outerPaddingH", outerPaddingH)
        put("outerPaddingTop", outerPaddingTop)
        put("outerPaddingBottom", outerPaddingBottom)
        put("gapH", gapH)
        put("gapV", gapV)
        put("panelTintAlpha", panelTintAlpha)
        put("panelTintColor", panelTintColor)

        put("showHeader", showHeader)
        put("headerBottomGap", headerBottomGap)
        put("headerDateSize", headerDateSize)
        put("headerBtnSize", headerBtnSize)
        put("headerBtnRadius", headerBtnRadius)

        put("showMediaCard", showMediaCard)
        put("mediaHeight", mediaHeight)
        put("mediaRadius", mediaRadius)
        put("mediaPadding", mediaPadding)
        put("mediaBgAlpha", mediaBgAlpha)

        put("pillHeight", pillHeight)
        put("pillRadius", pillRadius)
        put("pillBadgeSize", pillBadgeSize)
        put("pillIconSize", pillIconSize)
        put("pillTitleSize", pillTitleSize)
        put("pillSubtitleSize", pillSubtitleSize)
        put("pillShowSubtitle", pillShowSubtitle)

        put("showVerticalSliders", showVerticalSliders)
        put("sliderWidthPercent", sliderWidthPercent)
        put("sliderHeight", sliderHeight)
        put("sliderRadius", sliderRadius)
        put("sliderIconSize", sliderIconSize)
        put("sliderHaptics", sliderHaptics)
        put("sliderTrackAlpha", sliderTrackAlpha)

        put("tileHeight", tileHeight)
        put("tileWidthPercent", tileWidthPercent)
        put("tileRadius", tileRadius)
        put("tileIconSize", tileIconSize)
        put("tileShowLabel", tileShowLabel)
        put("tileBgAlpha", tileBgAlpha)

        put("useMonetAccent", useMonetAccent)
        put("accentColor", accentColor)
        put("activeIconColor", activeIconColor)
        put("inactiveSurfaceColor", inactiveSurfaceColor)
        put("sliderTrackColor", sliderTrackColor)
        put("primaryTextColor", primaryTextColor)
        put("secondaryTextColor", secondaryTextColor)

        put("maxIconTileRows", maxIconTileRows)
    }.toString()

    companion object {
        const val PREFS_NAME = "axion_qs_bento_prefs"
        const val KEY_CONFIG_JSON = "config_json"
        const val ACTION_CONFIG_UPDATED = "com.axionqs.bento.ACTION_CONFIG_UPDATED"
        const val ACTION_RESET_SAFE_MODE = "com.axionqs.bento.ACTION_RESET_SAFE_MODE"
        const val PROVIDER_AUTHORITY = "com.axionqs.bento.config"

        fun fromJson(raw: String?): QsConfig {
            if (raw.isNullOrBlank()) return QsConfig()
            return runCatching {
                val j = JSONObject(raw)
                val d = QsConfig()
                QsConfig(
                    enabled = j.optBoolean("enabled", d.enabled),
                    crashGuardEnabled = j.optBoolean("crashGuardEnabled", d.crashGuardEnabled),
                    forceBypass = j.optBoolean("forceBypass", d.forceBypass),
                    tileOrder = j.optString("tileOrder", d.tileOrder),

                    columns = j.optInt("columns", d.columns).coerceIn(3, 5),
                    outerPaddingH = j.optInt("outerPaddingH", d.outerPaddingH).coerceIn(4, 36),
                    outerPaddingTop = j.optInt("outerPaddingTop", d.outerPaddingTop).coerceIn(0, 120),
                    outerPaddingBottom = j.optInt("outerPaddingBottom", d.outerPaddingBottom).coerceIn(0, 80),
                    gapH = j.optInt("gapH", d.gapH).coerceIn(4, 28),
                    gapV = j.optInt("gapV", d.gapV).coerceIn(4, 28),
                    panelTintAlpha = j.optInt("panelTintAlpha", d.panelTintAlpha).coerceIn(0, 255),
                    panelTintColor = validHex(j.optString("panelTintColor", d.panelTintColor), d.panelTintColor),

                    showHeader = j.optBoolean("showHeader", d.showHeader),
                    headerBottomGap = j.optInt("headerBottomGap", d.headerBottomGap).coerceIn(4, 40),
                    headerDateSize = j.optInt("headerDateSize", d.headerDateSize).coerceIn(12, 26),
                    headerBtnSize = j.optInt("headerBtnSize", d.headerBtnSize).coerceIn(28, 56),
                    headerBtnRadius = j.optInt("headerBtnRadius", d.headerBtnRadius).coerceIn(0, 999),

                    showMediaCard = j.optBoolean("showMediaCard", d.showMediaCard),
                    mediaHeight = j.optInt("mediaHeight", d.mediaHeight).coerceIn(120, 260),
                    mediaRadius = j.optInt("mediaRadius", d.mediaRadius).coerceIn(0, 80),
                    mediaPadding = j.optInt("mediaPadding", d.mediaPadding).coerceIn(8, 30),
                    mediaBgAlpha = j.optInt("mediaBgAlpha", d.mediaBgAlpha).coerceIn(40, 255),

                    pillHeight = j.optInt("pillHeight", d.pillHeight).coerceIn(52, 120),
                    pillRadius = j.optInt("pillRadius", d.pillRadius).coerceIn(0, 999),
                    pillBadgeSize = j.optInt("pillBadgeSize", d.pillBadgeSize).coerceIn(30, 68),
                    pillIconSize = j.optInt("pillIconSize", d.pillIconSize).coerceIn(14, 34),
                    pillTitleSize = j.optInt("pillTitleSize", d.pillTitleSize).coerceIn(11, 20),
                    pillSubtitleSize = j.optInt("pillSubtitleSize", d.pillSubtitleSize).coerceIn(9, 16),
                    pillShowSubtitle = j.optBoolean("pillShowSubtitle", d.pillShowSubtitle),

                    showVerticalSliders = j.optBoolean("showVerticalSliders", d.showVerticalSliders),
                    sliderWidthPercent = j.optInt("sliderWidthPercent", d.sliderWidthPercent).coerceIn(55, 100),
                    sliderHeight = j.optInt("sliderHeight", d.sliderHeight).coerceIn(120, 280),
                    sliderRadius = j.optInt("sliderRadius", d.sliderRadius).coerceIn(0, 999),
                    sliderIconSize = j.optInt("sliderIconSize", d.sliderIconSize).coerceIn(14, 34),
                    sliderHaptics = j.optBoolean("sliderHaptics", d.sliderHaptics),
                    sliderTrackAlpha = j.optInt("sliderTrackAlpha", d.sliderTrackAlpha).coerceIn(40, 255),

                    tileHeight = j.optInt("tileHeight", d.tileHeight).coerceIn(52, 120),
                    tileWidthPercent = j.optInt("tileWidthPercent", d.tileWidthPercent).coerceIn(65, 100),
                    tileRadius = j.optInt("tileRadius", d.tileRadius).coerceIn(0, 999),
                    tileIconSize = j.optInt("tileIconSize", d.tileIconSize).coerceIn(14, 34),
                    tileShowLabel = j.optBoolean("tileShowLabel", d.tileShowLabel),
                    tileBgAlpha = j.optInt("tileBgAlpha", d.tileBgAlpha).coerceIn(40, 255),

                    useMonetAccent = j.optBoolean("useMonetAccent", d.useMonetAccent),
                    accentColor = validHex(j.optString("accentColor", d.accentColor), d.accentColor),
                    activeIconColor = validHex(j.optString("activeIconColor", d.activeIconColor), d.activeIconColor),
                    inactiveSurfaceColor = validHex(j.optString("inactiveSurfaceColor", d.inactiveSurfaceColor), d.inactiveSurfaceColor),
                    sliderTrackColor = validHex(j.optString("sliderTrackColor", d.sliderTrackColor), d.sliderTrackColor),
                    primaryTextColor = validHex(j.optString("primaryTextColor", d.primaryTextColor), d.primaryTextColor),
                    secondaryTextColor = validHex(j.optString("secondaryTextColor", d.secondaryTextColor), d.secondaryTextColor),

                    maxIconTileRows = j.optInt("maxIconTileRows", d.maxIconTileRows).coerceIn(1, 6)
                )
            }.getOrDefault(QsConfig())
        }

        private fun validHex(value: String?, fallback: String): String {
            if (value.isNullOrBlank()) return fallback
            return if (runCatching { Color.parseColor(value) }.isSuccess) value else fallback
        }

        fun parseColorSafe(hex: String, fallback: Int): Int =
            runCatching { Color.parseColor(hex) }.getOrDefault(fallback)

        fun applyAlpha(color: Int, alpha: Int): Int =
            Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

        /** Built-in presets inspired by AxionOS 2.8 and popular QS styles. */
        val presets: List<Pair<String, QsConfig>> = listOf(
            "AxionOS 2.8" to QsConfig(),
            "Compact" to QsConfig(
                outerPaddingH = 14, gapH = 9, gapV = 9,
                mediaHeight = 148, mediaRadius = 22,
                pillHeight = 69, pillBadgeSize = 40,
                sliderHeight = 156, tileHeight = 74, tileIconSize = 20
            ),
            "Squircle" to QsConfig(
                mediaRadius = 24, pillRadius = 24, sliderRadius = 24,
                tileRadius = 24, headerBtnRadius = 14,
                mediaHeight = 176, pillHeight = 82, sliderHeight = 186, tileHeight = 86
            ),
            "Slim Sliders" to QsConfig(
                sliderWidthPercent = 78, sliderHeight = 200,
                tileWidthPercent = 94, tileHeight = 88, mediaHeight = 182, pillHeight = 85
            ),
            "Monet Rounded" to QsConfig(
                useMonetAccent = true, mediaRadius = 30, pillRadius = 28,
                sliderRadius = 28, tileRadius = 32, headerBtnRadius = 999
            )
        )
    }
}
