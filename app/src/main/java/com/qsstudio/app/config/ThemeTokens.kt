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

    val Realme7 = ThemeTokens(
        cornerSmoothing = 0.6f,       // G2 Continuity Superellipse (k = 0.60)
        rimTopAlpha = 115,            // Ice Cube inner glow #FFFFFF @ 45%
        rimMidAlpha = 31,             // #FFFFFF @ 12%
        rimBottomAlpha = 56,          // #FFFFFF @ 22%
        rimStrokeDp = 1.25f,          // 1.0–1.5dp specular rim stroke
        pressScaleDirection = -1,     // tactile inward press on touch down
        pressScale = 0.94f,
        pressStiffness = 380f,        // Flux Engine k = 380 N/m
        pressDamping = 0.82f,         // ζ = 0.82
        releaseStiffness = 380f,
        releaseDamping = 0.82f,
        morphScale = 1.04f,
        activeColorStrategy = 2,      // Realme Blue (#1A90FF) / Misty Glass
        backdropBlurRadiusDp = 24,    // RenderEffect Gaussian blur 24dp (σ = 12.0)
        dimAlphaClear = 82,           // Dark Misty Glass 32% scrim
        dimAlphaTinted = 102,         // Slightly denser scrim for low-contrast wallpapers
        saturationBoost = 1.08f,      // Dark mode +8% blur saturation (light uses +18%)
        revealStartScale = 0.90f,
        staggerMsPerCell = 6,
        pageSnapStiffness = 380f,
        pageSnapDamping = 0.82f
    )

    val OneUi85 = ThemeTokens(
        cornerSmoothing = 0.6f,         // Soft continuous squircle curves
        rimTopAlpha = 0,                // Real One UI 7/8.5 stock cards are borderless!
        rimMidAlpha = 0,
        rimBottomAlpha = 0,
        rimStrokeDp = 0f,
        pressScaleDirection = -1,
        pressScale = 0.94f,
        pressStiffness = 340f,
        pressDamping = 0.76f,
        releaseStiffness = 340f,
        releaseDamping = 0.76f,
        morphScale = 1.04f,
        activeColorStrategy = 3,
        backdropBlurRadiusDp = 76,      // Deep frosted Gaussian blur
        dimAlphaClear = 86,
        dimAlphaTinted = 124,
        saturationBoost = 1.35f,
        revealStartScale = 0.94f,
        staggerMsPerCell = 6,
        pageSnapStiffness = 340f,
        pageSnapDamping = 0.76f
    )

    fun of(style: Int): ThemeTokens = when (style) {
        1 -> Ios26
        2 -> Realme7
        3 -> OneUi85
        else -> Classic
    }
}

/**
 * iOS 18–26 Control Center semantic active colors.
 * Strategy switchable via ThemeTokens.activeColorStrategy.
 */
object IosSemanticColors {
    data class Active(val fill: Int, val icon: Int)

    private val WHITE92 = Color.argb(242, 255, 255, 255) // iOS 26 #F2FFFFFF frosted active tile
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
            s.contains("airdrop") || s.contains("quickshare") || s.contains("sharing") -> Active(IOS_BLUE, Color.WHITE)
            s.contains("cast") -> Active(WHITE92, IOS_BLUE)
            s.contains("cell") || s.contains("mobile") -> Active(IOS_GREEN, Color.WHITE)
            s.contains("hotspot") || s.contains("tether") || s.contains("connectivity") -> Active(IOS_GREEN, Color.WHITE)
            s.contains("airplane") || s.contains("aeroplane") -> Active(IOS_ORANGE, Color.WHITE)
            s.contains("flashlight") || s.contains("torch") -> Active(WHITE92, IOS_BLUE)
            s.contains("saver") || s.contains("battery") -> Active(WHITE92, IOS_YELLOW)
            s.contains("dnd") || s.contains("mode") || s.contains("zen") || s.contains("focus") -> Active(WHITE92, IOS_INDIGO)
            s.contains("rotation") || s.contains("silent") || s.contains("sound") || s.contains("ringer") -> Active(WHITE92, IOS_RED)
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
            if (isDark) Color.argb(162, 38, 38, 42)    // Deep frosted charcoal 64%
            else Color.argb(222, 250, 251, 254)        // Crisp frosted white 87%
        } else {
            if (isDark) Color.argb(46, 255, 255, 255)  // Clear dark glass 18%
            else Color.argb(182, 255, 255, 255)        // Luminous frosted white glass 71%
        }

    fun sliderTrackFill(isDark: Boolean, tinted: Boolean): Int =
        if (tinted) {
            if (isDark) Color.argb(156, 34, 34, 38)
            else Color.argb(192, 214, 219, 228)        // Cool frosted gray track for tinted Light
        } else {
            if (isDark) Color.argb(48, 255, 255, 255)
            else Color.argb(156, 224, 228, 236)        // Soft frosted silver-gray track so white fill pops
        }

    fun sliderActiveFill(isDark: Boolean): Int =
        if (isDark) Color.argb(244, 255, 255, 255) else Color.argb(252, 255, 255, 255)

    fun panelScrimColor(isDark: Boolean): Int =
        if (isDark) Color.BLACK else Color.parseColor("#E6ECF2") // Airy frosted light veil (no muddy gray)

    fun panelScrimAlpha(isDark: Boolean, tinted: Boolean, brightWallpaper: Boolean = false): Int =
        if (isDark) {
            if (tinted) 142 else if (brightWallpaper) 128 else 102
        } else {
            if (tinted) 82 else 46
        }

    fun expandedCardFill(isDark: Boolean): Int =
        if (isDark) Color.argb(168, 36, 36, 40) else Color.argb(232, 246, 248, 252)

    fun hairlineDivider(): Int = Color.argb(30, 255, 255, 255)

    fun activePillWhite(): Int = WHITE92

    fun darkInk(): Int = IOS_BLACK

    fun inactiveIcon(isDark: Boolean): Int =
        if (isDark) Color.argb(244, 255, 255, 255) else Color.argb(236, 28, 28, 30)

    fun inactiveBadge(isDark: Boolean, tinted: Boolean): Int =
        if (isDark) {
            if (tinted) Color.argb(56, 255, 255, 255) else Color.argb(48, 255, 255, 255)
        } else {
            if (tinted) Color.argb(44, 28, 30, 36) else Color.argb(36, 28, 30, 36)
        }

    fun secondaryTextAlpha(): Int = 166 // 65%
}

/**
 * Realme UI 7.0 (Android 16 / ColorOS 16 foundation) Misty Glass & Flux Themes 2.0 colors.
 *  - Dark mode: Misty Glass 32% opacity (#404B57 base), +8% blur saturation, WCAG AA >= 4.62:1
 *  - Light mode: Misty Glass 75% opacity (#FFFFFF base), +18% blur saturation, WCAG AAA >= 4.81:1
 *  - Active brand color: #1A90FF (Realme Blue) with #00D4FF cyan accent highlight
 */
object RealmeSemanticColors {
    val REALME_BLUE = Color.parseColor("#1A90FF")
    val REALME_CYAN = Color.parseColor("#00D4FF")

    fun inactiveTileFill(isDark: Boolean): Int =
        if (isDark) Color.argb(82, 64, 75, 87)     // #404B57 @ 32% (Misty Glass Dark)
        else Color.argb(191, 255, 255, 255)        // #FFFFFF @ 75% (Misty Glass Light)

    fun mediaSurface(isDark: Boolean): Int =
        if (isDark) Color.argb(92, 46, 54, 64)     // slightly denser frosted card for album legibility
        else Color.argb(204, 255, 255, 255)        // #FFFFFF @ 80%

    fun sliderTrack(isDark: Boolean): Int =
        if (isDark) Color.argb(82, 64, 75, 87)     // #404B57 @ 32%
        else Color.argb(179, 232, 238, 245)        // frosted light pill track

    fun inactiveBadge(isDark: Boolean): Int =
        if (isDark) Color.argb(46, 255, 255, 255)  // #FFFFFF @ 18% (Misty Glass active base)
        else Color.argb(31, 20, 30, 42)            // subtle dark tint circle on light glass

    fun primaryText(isDark: Boolean): Int =
        if (isDark) Color.WHITE else Color.parseColor("#141E2A")

    fun secondaryText(isDark: Boolean): Int =
        if (isDark) Color.argb(179, 235, 242, 250) // ~70% light slate for WCAG AA
        else Color.argb(168, 20, 30, 42)           // ~66% dark slate for WCAG AAA

    fun panelScrimColor(isDark: Boolean): Int =
        if (isDark) Color.parseColor("#0A0F14") else Color.parseColor("#EDF2F7")

    fun panelScrimAlpha(isDark: Boolean): Int =
        if (isDark) 82 else 64 // Dark 32% scrim overlay, Light 25% airy frosted scrim

    fun glassRimStroke(isDark: Boolean): Int =
        if (isDark) Color.argb(82, 255, 255, 255)  // ~32% inner specular glow
        else Color.argb(166, 255, 255, 255)        // ~65% bright light-mode ice edge
}

/**
 * Samsung One UI 8.5 / 9.0 Quick Panel colors & anti-bleed glass recipes:
 * - Active ON: One UI Blue (#0381FE) with #FFFFFF foreground (or Monet palette when enabled)
 * - Inactive OFF: Slate (#2A2A2A @ 60% dark / #F4F6F9 @ 82% light) + 1px anti-bleed stroke
 * - Disabled / Unavailable: 0% transparent fill + 1px semi-transparent outline + low-contrast gray
 */
object OneUiSemanticColors {
    val ONE_UI_BLUE = Color.parseColor("#2B7FFF")
    val AMBER_AIRPLANE = Color.parseColor("#FF9500")
    val GREEN_POWER = Color.parseColor("#2AC769")
    val WARM_EYE_COMFORT = Color.parseColor("#FF9500")
    val REMOVE_RED = Color.parseColor("#FF3B30")
    val ADD_GREEN = Color.parseColor("#34C759")
    val DISABLED_FG_DARK = Color.parseColor("#8A92A0")
    val DISABLED_FG_LIGHT = Color.parseColor("#7A828F")

    data class ActiveVisual(val fill: Int, val icon: Int, val stroke: Int)

    fun cardFill(isDark: Boolean, surfaceMode: Int = 0): Int = when (surfaceMode) {
        1 -> if (isDark) Color.argb(176, 34, 40, 50) else Color.argb(230, 252, 253, 255)  // Frosted (One UI 8.5)
        2 -> if (isDark) Color.argb(244, 26, 30, 38) else Color.argb(250, 248, 250, 253)   // Solid Matte
        else -> if (isDark) Color.argb(114, 24, 30, 42) else Color.argb(192, 250, 252, 255) // Airy Glass (One UI 9)
    }

    fun cardGlassTint(isDark: Boolean, surfaceMode: Int = 0): Int = cardFill(isDark, surfaceMode)

    fun standaloneCircleFill(isDark: Boolean, surfaceMode: Int = 0): Int = when (surfaceMode) {
        1 -> if (isDark) Color.argb(166, 34, 40, 50) else Color.argb(222, 252, 253, 255)
        2 -> if (isDark) Color.argb(236, 28, 32, 40) else Color.argb(246, 248, 250, 253)
        else -> if (isDark) Color.argb(108, 26, 32, 44) else Color.argb(188, 250, 252, 255)
    }

    fun cardStroke(isDark: Boolean, surfaceMode: Int = 0): Int =
        if (isDark) {
            when (surfaceMode) {
                1 -> Color.argb(30, 255, 255, 255)
                2 -> Color.argb(18, 255, 255, 255)
                else -> Color.argb(46, 255, 255, 255)
            }
        } else {
            when (surfaceMode) {
                1 -> Color.argb(30, 20, 28, 40)
                2 -> Color.argb(24, 20, 28, 40)
                else -> Color.argb(42, 20, 28, 40)
            }
        }

    fun inactiveTileFill(isDark: Boolean): Int =
        if (isDark) Color.argb(44, 255, 255, 255)
        else Color.argb(24, 20, 28, 40)

    fun disabledTileFill(isDark: Boolean): Int =
        if (isDark) Color.argb(20, 255, 255, 255)
        else Color.argb(14, 20, 28, 40)

    fun activeCircleColor(spec: String, accent: Int): Int {
        val s = spec.lowercase()
        return when {
            s == "airplane" || s == "aeroplane" -> AMBER_AIRPLANE
            s == "battery" || s.contains("power") -> GREEN_POWER
            s == "night" || s.contains("eye") -> WARM_EYE_COMFORT
            else -> accent
        }
    }

    /**
     * Resolves One UI 9 / QuickStar active button visual:
     * 0 = White Glass (crisp pure white fill + dark icon, authentic One UI 9)
     * 1 = Color Fill (Samsung Blue / Monet / semantic fill, One UI 7/8.5)
     * 2 = Glowing Border (translucent fill + crisp bright ring, Good Lock QuickStar)
     */
    fun resolveActiveVisual(spec: String, accent: Int, activeStyle: Int, isDark: Boolean): ActiveVisual =
        when (activeStyle) {
            0 -> ActiveVisual(
                fill = if (isDark) Color.argb(248, 255, 255, 255) else Color.argb(252, 255, 255, 255),
                icon = Color.parseColor("#141820"),
                stroke = if (isDark) Color.TRANSPARENT else Color.argb(38, 20, 28, 40)
            )
            2 -> {
                val col = activeCircleColor(spec, accent)
                ActiveVisual(
                    fill = Color.argb(if (isDark) 58 else 36, Color.red(col), Color.green(col), Color.blue(col)),
                    icon = if (isDark) Color.WHITE else Color.parseColor("#141820"),
                    stroke = if (isDark) Color.argb(232, 255, 255, 255) else col
                )
            }
            else -> {
                val col = activeCircleColor(spec, accent)
                val ink = if (QsConfig.isLightColor(col)) Color.parseColor("#11161C") else Color.WHITE
                ActiveVisual(fill = col, icon = ink, stroke = Color.TRANSPARENT)
            }
        }

    fun mediaSurface(isDark: Boolean, surfaceMode: Int = 0): Int = cardFill(isDark, surfaceMode)

    fun sliderTrack(isDark: Boolean): Int =
        if (isDark) Color.argb(50, 255, 255, 255)
        else Color.argb(42, 20, 28, 40)

    fun sliderFill(isDark: Boolean, accent: Int, useAccent: Boolean = false): Int =
        if (useAccent) accent
        else if (isDark) Color.argb(248, 250, 252, 255)
        else Color.argb(252, 255, 255, 255)

    fun inactiveBadge(isDark: Boolean): Int =
        if (isDark) Color.argb(42, 255, 255, 255)
        else Color.argb(26, 20, 28, 40)

    fun antiBleedStroke(isDark: Boolean): Int =
        if (isDark) Color.argb(24, 255, 255, 255)
        else Color.argb(26, 18, 24, 32)

    fun primaryText(isDark: Boolean): Int =
        if (isDark) Color.WHITE else Color.parseColor("#181C22")

    fun secondaryText(isDark: Boolean): Int =
        if (isDark) Color.argb(182, 232, 238, 246)
        else Color.argb(166, 24, 28, 36)

    fun panelScrimColor(isDark: Boolean): Int =
        if (isDark) Color.parseColor("#0A0E16") else Color.parseColor("#DCE4EE")

    fun panelScrimAlpha(isDark: Boolean, surfaceMode: Int = 0): Int =
        if (isDark) {
            when (surfaceMode) {
                1 -> 108
                2 -> 214
                else -> 68
            }
        } else {
            when (surfaceMode) {
                1 -> 92
                2 -> 218
                else -> 54
            }
        }
}

