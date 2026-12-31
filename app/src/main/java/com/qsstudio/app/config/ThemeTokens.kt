package com.qsstudio.app.config

import android.graphics.Color

/**
 * Pluggable rendering/motion tokens so the same grid + widget engine can drive
 * completely different OS visual languages (Classic/OxygenOS vs iOS 26 Liquid Glass).
 */
data class ThemeTokens(
    val cornerSmoothing: Float,
    val rimTopAlpha: Int,
    val rimMidAlpha: Int,
    val rimBottomAlpha: Int,
    val rimStrokeDp: Float,
    val pressScaleDirection: Int,   // +1 = scale up on press, -1 = shrink
    val pressScale: Float,
    val pressStiffness: Float,
    val pressDamping: Float,
    val releaseStiffness: Float,
    val releaseDamping: Float,
    val morphScale: Float,
    val activeColorStrategy: Int,   // 0 = global accent, 1 = semantic per-control glass colors
    val backdropBlurRadiusDp: Int,
    val dimAlphaClear: Int,
    val dimAlphaTinted: Int,
    val saturationBoost: Float,
    val revealStartScale: Float,
    val staggerMsPerCell: Int,
    val pageSnapStiffness: Float,
    val pageSnapDamping: Float
)

object ThemePresets {
    val Classic = ThemeTokens(
        cornerSmoothing = 0f,
        rimTopAlpha = 0,
        rimMidAlpha = 0,
        rimBottomAlpha = 0,
        rimStrokeDp = 0f,
        pressScaleDirection = -1,
        pressScale = 0.92f,
        pressStiffness = 500f,
        pressDamping = 0.8f,
        releaseStiffness = 380f,
        releaseDamping = 0.72f,
        morphScale = 1.0f,
        activeColorStrategy = 0,
        backdropBlurRadiusDp = 0,
        dimAlphaClear = 0,
        dimAlphaTinted = 0,
        saturationBoost = 1f,
        revealStartScale = 1f,
        staggerMsPerCell = 0,
        pageSnapStiffness = 350f,
        pageSnapDamping = 0.85f
    )

    val Ios26 = ThemeTokens(
        cornerSmoothing = 0.6f,
        rimTopAlpha = 97,     // #FFFFFF 38%
        rimMidAlpha = 15,     // 6%
        rimBottomAlpha = 46,  // 18%
        rimStrokeDp = 1f,
        pressScaleDirection = 1,
        pressScale = 1.05f,
        pressStiffness = 500f,
        pressDamping = 0.8f,
        releaseStiffness = 380f,
        releaseDamping = 0.72f,
        morphScale = 1.08f,
        activeColorStrategy = 1,
        backdropBlurRadiusDp = 72,
        dimAlphaClear = 64,   // #000 25%
        dimAlphaTinted = 115, // #000 45%
        saturationBoost = 1.5f,
        revealStartScale = 0.85f,
        staggerMsPerCell = 8,
        pageSnapStiffness = 350f,
        pageSnapDamping = 0.85f
    )

    fun of(style: Int): ThemeTokens = if (style == 1) Ios26 else Classic
}

/**
 * iOS 18–26 Control Center semantic active colors.
 * Strategy switchable via ThemeTokens.activeColorStrategy.
 */
object IosSemanticColors {
    data class Active(val fill: Int, val icon: Int)

    private val WHITE92 = Color.argb(235, 255, 255, 255)
    private val IOS_BLUE = Color.parseColor("#007AFF")
    private val IOS_GREEN = Color.parseColor("#34C759")
    private val IOS_ORANGE = Color.parseColor("#FF9500")
    private val IOS_RED = Color.parseColor("#FF3B30")
    private val IOS_INDIGO = Color.parseColor("#5E5CE6")
    private val IOS_YELLOW = Color.parseColor("#FFCC00")
    private val IOS_BLACK = Color.parseColor("#1C1C1E")

    fun activeFor(spec: String): Active {
        val s = spec.lowercase()
        return when {
            s.contains("wifi") || s.contains("internet") -> Active(IOS_BLUE, Color.WHITE)
            s.contains("bt") || s.contains("bluetooth") -> Active(IOS_BLUE, Color.WHITE)
            s.contains("cast") || s.contains("airdrop") -> Active(IOS_BLUE, Color.WHITE)
            s.contains("cell") || s.contains("mobile") -> Active(IOS_GREEN, Color.WHITE)
            s.contains("hotspot") || s.contains("tether") || s.contains("connectivity") -> Active(IOS_GREEN, Color.WHITE)
            s.contains("airplane") || s.contains("aeroplane") -> Active(IOS_ORANGE, Color.WHITE)
            s.contains("flashlight") || s.contains("torch") -> Active(WHITE92, IOS_BLUE)
            s.contains("saver") || s.contains("battery") -> Active(WHITE92, IOS_YELLOW)
            s.contains("dnd") || s.contains("mode") || s.contains("zen") || s.contains("focus") -> Active(WHITE92, IOS_INDIGO)
            s.contains("rotation") || s.contains("silent") -> Active(WHITE92, IOS_RED)
            s.contains("alarm") || s.contains("timer") -> Active(WHITE92, IOS_ORANGE)
            s.contains("dark") || s.contains("night") -> Active(WHITE92, if (s.contains("night")) IOS_ORANGE else IOS_BLACK)
            s.contains("screenrecord") || s.contains("screen_record") -> Active(WHITE92, IOS_RED)
            s.contains("location") || s.contains("camera") || s.contains("mic") || s.contains("sync") || s.contains("wallet") ->
                Active(WHITE92, IOS_BLACK)
            else -> Active(WHITE92, IOS_BLACK)
        }
    }

    fun inactiveTileFill(isDark: Boolean, tinted: Boolean): Int =
        if (tinted) {
            if (isDark) Color.argb(148, 44, 44, 46)   // #2C2C2E 58%
            else Color.argb(173, 242, 242, 247)       // #F2F2F7 68%
        } else {
            if (isDark) Color.argb(56, 28, 28, 30)    // #1C1C1E 22%
            else Color.argb(36, 255, 255, 255)        // #FFFFFF 14% (dark-tinted wallpaper fallback)
        }

    fun inactiveIcon(isDark: Boolean): Int =
        if (isDark) Color.argb(230, 255, 255, 255) else Color.argb(230, 28, 28, 30)

    fun inactiveBadge(isDark: Boolean, tinted: Boolean): Int =
        if (isDark) Color.argb(46, 255, 255, 255) else Color.argb(30, 28, 28, 30)

    fun secondaryTextAlpha(): Int = 166 // 65%
}
