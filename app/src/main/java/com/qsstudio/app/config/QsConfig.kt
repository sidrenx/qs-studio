package com.qsstudio.app.config

import android.graphics.Color
import org.json.JSONObject

data class QsConfig(
    // Master / Safety
    val enabled: Boolean = true,
    val crashGuardEnabled: Boolean = true,
    val microLogEnabled: Boolean = true,
    val forceBypass: Boolean = false,
    val tileOrder: String = "wifi,bt,cell,hotspot,battery,airplane,cast,dnd,rotation,flashlight,alarm,screenrecord,night,reduce_brightness,dark,cameratoggle,location,mictoggle",

    // Single-swipe QQS (notification shade top tiles)
    val showBentoQqs: Boolean = true,
    val qqsTileHeight: Int = 68,      // dp
    val qqsTopPadding: Int = 46,      // dp (fallback clearance below status bar)
    val qqsBottomGap: Int = 14,       // dp gap between QQS bar and first notification
    val qqsShowIconRow: Boolean = false, // optional extra 4-icon row below Media+WiFi/BT
    val qqsCollapseEmptySpace: Boolean = true, // pull notifications up to remove dead stock media gap
    val qqsRowCount: Int = 2,         // reserved for legacy configs

    // Grid & Panel
    val columns: Int = 4,
    val qsRowsPerPage: Int = 7,       // 3..7 rows per portrait page (max 7x5, min <7x4)
    val qsHorizontalPaging: Boolean = true, // true = paged horizontal swipe in portrait Full QS (no vertical scroll)
    val accidentalTouchGuard: Boolean = true, // axis-lock sliders, block accidental tap-to-jump & post-swipe taps
    val landscapeSplitShade: Boolean = true, // true = native split shade (left QS, right notifications in landscape)
    val landscapeColumns: Int = 0,    // 0 = Auto responsive (2x portrait, clamped 6..8), or 6..8 (when split-shade OFF)
    val outerPaddingH: Int = 22,      // dp (matches AxionOS 2.8 breathing room)
    val outerPaddingTop: Int = 108,   // dp (fallback clearance below ShadeHeader on double swipe)
    val autoClearHeader: Boolean = true,
    val extraTopOffset: Int = 6,      // dp added below detected header bottom
    val outerPaddingBottom: Int = 28, // dp
    val gapH: Int = 16,               // dp
    val gapV: Int = 15,               // dp
    val themeMode: Int = 0,           // 0 = Auto (Follow System), 1 = Dark, 2 = Light
    val themeStyle: Int = 0,          // 0 = Classic / Material, 1 = iOS 18–26 Liquid Glass, 2 = Realme UI 7.0 Misty Glass
    val glassTintMode: Int = 0,       // 0 = Clear glass, 1 = Tinted glass
    val panelTranslucentMode: Boolean = true, // let PixelOS 17 live blur show through
    val transparencyIntensity: Int = 55, // 0..100% (0 = Solid, 55 = Frosted Glass, 100 = Ultra Clear)
    val panelTintAlpha: Int = 48,     // 0..255 base scrim tint ceiling
    val panelTintColor: String = "#0C181D",

    // Header
    val showHeader: Boolean = true,
    val showHeaderDate: Boolean = false, // hidden by default since PixelOS ShadeHeader already shows date
    val headerBottomGap: Int = 14,    // dp
    val headerDateSize: Int = 16,     // sp
    val headerBtnSize: Int = 38,      // dp
    val headerBtnRadius: Int = 999,   // dp (999 = circle)

    // 2x2 Media Card
    val showMediaCard: Boolean = true,
    val mediaStyle: Int = 0,          // 0=Pixel Squiggly, 1=Showcase, 2=Split Banner, 3=Minimal Glass, 4=Vinyl Disc, 5=Ambient Glow
    val mediaArtDim: Int = 42,        // 0..90% backdrop dim/scrim strength
    val mediaShowSeekBar: Boolean = true,
    val mediaTrimLetterbox: Boolean = true, // auto-crop baked-in black bars on YT/YT Music thumbs
    val mediaPopupOnLongPress: Boolean = true, // true=long-press opens expanded popup, false=single-tap opens popup (Axion 2.9)
    val mediaHeight: Int = 167,       // dp (= pillHeight * 2 + gapV)
    val mediaRadius: Int = 28,        // dp
    val mediaPadding: Int = 16,       // dp
    val mediaBgAlpha: Int = 220,      // 0..255

    // Media Play/Pause Button customization (sleeker smaller defaults)
    val mediaPlayBtnIconSize: Int = 16,       // dp (10..28)
    val mediaPlayBtnWidth: Int = 34,          // dp (24..64)
    val mediaPlayBtnHeight: Int = 28,         // dp (22..56)
    val mediaPlayBtnRadius: Int = 9,          // dp (0..32, >=28 full pill/circle)
    val mediaPlayBtnBorderWidth: Int = 0,     // dp (0..4)
    val mediaPlayBtnBorderAlpha: Int = 160,   // 0..255
    val mediaPlayBtnBorderColor: String = "#FFFFFF",
    val mediaPlayBtnPos: Int = 0,             // 0=Right, 1=Center, 2=Left, 3=Bot-R, 4=Bot-C, 5=Top-R
    val mediaPlayBtnOffsetX: Int = 0,         // dp (-60..60)
    val mediaPlayBtnOffsetY: Int = 4,         // dp (-60..60)

    // 2x1 Connectivity Pills (top-right stack next to media)
    val pillHeight: Int = 76,         // dp
    val pillRadius: Int = 999,        // dp (999 = full pill)
    val pillBadgeSize: Int = 44,      // dp
    val pillIconSize: Int = 20,       // dp
    val pillTitleSize: Int = 13,      // sp
    val pillSubtitleSize: Int = 11,   // sp
    val pillShowSubtitle: Boolean = true,

    // 1x2 Vertical Capsule Sliders (Volume & Brightness)
    val showVerticalSliders: Boolean = true,
    val sliderStyle: Int = 0,         // 0=Capsule (Platform), 1=M3 Expressive (Axion 2.8 segmented track + thumb)
    val sliderWidthPercent: Int = 78, // sleek AxionOS 2.8 capsule width
    val sliderHeight: Int = 175,      // dp (aligns with 2x2 circle grid)
    val sliderRadius: Int = 999,      // dp (999 = capsule)
    val sliderIconSize: Int = 21,     // dp
    val sliderHaptics: Boolean = true,
    val areaPressScale: Boolean = true, // Axion 2.8 area-interpolated press scale (0.92..0.98)
    val sliderTrackAlpha: Int = 225,  // 0..255

    // 1x1 Icon Tiles
    val tileSquareLock: Boolean = true, // true = perfect 1:1 circles matching column width
    val tileHeight: Int = 80,           // dp (used when tileSquareLock = false)
    val tileWidthPercent: Int = 94,     // crisp breathing room between circles
    val tileRadius: Int = 999,          // dp (0=square, 22=squircle, 999=circle)
    val tileIconSize: Int = 22,         // dp
    val tileShowLabel: Boolean = false,
    val tileBgAlpha: Int = 215,         // 0..255

    // Torch Intensity Dialog (SystemUI-matched)
    val customTorchDialog: Boolean = true,  // true = use our PixelOS-matched Torch intensity dialog (fallback always enabled)
    val torchIntensityPercent: Int = 65,    // 10..100% preferred brightness when turning Torch ON

    // Colors
    val useMonetAccent: Boolean = false,
    val useAxionGlassTint: Boolean = false, // Axion 2.8 lStar 6/98 @ 52% glass tint (accent2 fallback when blur off)
    val accentColor: String = "#B7DEFA",
    val activeIconColor: String = "#0E1A22",
    val inactiveSurfaceColor: String = "#1A2328",
    val sliderTrackColor: String = "#10171B",
    val primaryTextColor: String = "#F2F7FA",
    val secondaryTextColor: String = "#A9BBC4",

    // Extra rows
    val maxIconTileRows: Int = 4,

    // Custom 2D Bento layouts (serialized List<BentoItem> JSON; blank = default AxionOS 2.8)
    val qsLayoutJson: String = "",
    val qqsLayoutJson: String = ""
) {
    fun toJson(): String = JSONObject().apply {
        put("enabled", enabled)
        put("crashGuardEnabled", crashGuardEnabled)
        put("microLogEnabled", microLogEnabled)
        put("forceBypass", forceBypass)
        put("tileOrder", tileOrder)

        put("showBentoQqs", showBentoQqs)
        put("qqsTileHeight", qqsTileHeight)
        put("qqsTopPadding", qqsTopPadding)
        put("qqsBottomGap", qqsBottomGap)
        put("qqsShowIconRow", qqsShowIconRow)
        put("qqsCollapseEmptySpace", qqsCollapseEmptySpace)
        put("qqsRowCount", qqsRowCount)

        put("columns", columns)
        put("qsRowsPerPage", qsRowsPerPage)
        put("qsHorizontalPaging", qsHorizontalPaging)
        put("accidentalTouchGuard", accidentalTouchGuard)
        put("landscapeSplitShade", landscapeSplitShade)
        put("landscapeColumns", landscapeColumns)
        put("outerPaddingH", outerPaddingH)
        put("outerPaddingTop", outerPaddingTop)
        put("autoClearHeader", autoClearHeader)
        put("extraTopOffset", extraTopOffset)
        put("outerPaddingBottom", outerPaddingBottom)
        put("gapH", gapH)
        put("gapV", gapV)
        put("themeMode", themeMode)
        put("themeStyle", themeStyle)
        put("glassTintMode", glassTintMode)
        put("panelTranslucentMode", panelTranslucentMode)
        put("transparencyIntensity", transparencyIntensity)
        put("panelTintAlpha", panelTintAlpha)
        put("panelTintColor", panelTintColor)

        put("showHeader", showHeader)
        put("showHeaderDate", showHeaderDate)
        put("headerBottomGap", headerBottomGap)
        put("headerDateSize", headerDateSize)
        put("headerBtnSize", headerBtnSize)
        put("headerBtnRadius", headerBtnRadius)

        put("showMediaCard", showMediaCard)
        put("mediaStyle", mediaStyle)
        put("mediaArtDim", mediaArtDim)
        put("mediaShowSeekBar", mediaShowSeekBar)
        put("mediaTrimLetterbox", mediaTrimLetterbox)
        put("mediaPopupOnLongPress", mediaPopupOnLongPress)
        put("mediaHeight", mediaHeight)
        put("mediaRadius", mediaRadius)
        put("mediaPadding", mediaPadding)
        put("mediaBgAlpha", mediaBgAlpha)

        put("mediaPlayBtnIconSize", mediaPlayBtnIconSize)
        put("mediaPlayBtnWidth", mediaPlayBtnWidth)
        put("mediaPlayBtnHeight", mediaPlayBtnHeight)
        put("mediaPlayBtnRadius", mediaPlayBtnRadius)
        put("mediaPlayBtnBorderWidth", mediaPlayBtnBorderWidth)
        put("mediaPlayBtnBorderAlpha", mediaPlayBtnBorderAlpha)
        put("mediaPlayBtnBorderColor", mediaPlayBtnBorderColor)
        put("mediaPlayBtnPos", mediaPlayBtnPos)
        put("mediaPlayBtnOffsetX", mediaPlayBtnOffsetX)
        put("mediaPlayBtnOffsetY", mediaPlayBtnOffsetY)

        put("pillHeight", pillHeight)
        put("pillRadius", pillRadius)
        put("pillBadgeSize", pillBadgeSize)
        put("pillIconSize", pillIconSize)
        put("pillTitleSize", pillTitleSize)
        put("pillSubtitleSize", pillSubtitleSize)
        put("pillShowSubtitle", pillShowSubtitle)

        put("showVerticalSliders", showVerticalSliders)
        put("sliderStyle", sliderStyle)
        put("sliderWidthPercent", sliderWidthPercent)
        put("sliderHeight", sliderHeight)
        put("sliderRadius", sliderRadius)
        put("sliderIconSize", sliderIconSize)
        put("sliderHaptics", sliderHaptics)
        put("areaPressScale", areaPressScale)
        put("sliderTrackAlpha", sliderTrackAlpha)

        put("tileSquareLock", tileSquareLock)
        put("tileHeight", tileHeight)
        put("tileWidthPercent", tileWidthPercent)
        put("tileRadius", tileRadius)
        put("tileIconSize", tileIconSize)
        put("tileShowLabel", tileShowLabel)
        put("tileBgAlpha", tileBgAlpha)

        put("customTorchDialog", customTorchDialog)
        put("torchIntensityPercent", torchIntensityPercent)

        put("useMonetAccent", useMonetAccent)
        put("useAxionGlassTint", useAxionGlassTint)
        put("accentColor", accentColor)
        put("activeIconColor", activeIconColor)
        put("inactiveSurfaceColor", inactiveSurfaceColor)
        put("sliderTrackColor", sliderTrackColor)
        put("primaryTextColor", primaryTextColor)
        put("secondaryTextColor", secondaryTextColor)

        put("maxIconTileRows", maxIconTileRows)
        put("qsLayoutJson", qsLayoutJson)
        put("qqsLayoutJson", qqsLayoutJson)
    }.toString()

    fun resolvedFullLayout(availableSpecs: List<String> = emptyList()): List<BentoItem> {
        val decoded = BentoItem.decodeList(qsLayoutJson)
        return if (decoded.isNotEmpty()) decoded else BentoItem.defaultFullLayout(availableSpecs)
    }

    fun resolvedQqsLayout(): List<BentoItem> {
        val decoded = BentoItem.decodeList(qqsLayoutJson)
        return if (decoded.isNotEmpty()) decoded else BentoItem.defaultQqsLayout()
    }

    val isIosStyle: Boolean get() = themeStyle == 1
    val isRealmeStyle: Boolean get() = themeStyle == 2
    val isOneUiStyle: Boolean get() = themeStyle == 3
    fun tokens(): ThemeTokens = ThemePresets.of(themeStyle)
    /** True when iOS glass tint should use the stronger tinted fill/blur recipe. */
    val isGlassTinted: Boolean get() = glassTintMode == 1

    /** Responsive column count: portrait & split-shade landscape use columns (3..5); full-width landscape uses 6..8. */
    fun effectiveColumns(isLandscape: Boolean): Int {
        val base = columns.coerceIn(3, 5)
        if (!isLandscape || landscapeSplitShade) return base
        return if (landscapeColumns in 6..8) landscapeColumns else (base * 2).coerceIn(6, 8)
    }

    /** Resolves dark/light mode honoring user themeMode (0=Auto System, 1=Dark, 2=Light). */
    fun isDarkResolved(context: android.content.Context): Boolean = when (themeMode) {
        1 -> true
        2 -> false
        else -> isDarkUi(context)
    }

    /** 0..100% transparency intensity -> panel scrim alpha. Honors both panelTintAlpha and intensity cap. */
    fun effectivePanelAlpha(): Int {
        if (!panelTranslucentMode) return panelTintAlpha.coerceIn(0, 255)
        val t = transparencyIntensity.coerceIn(0, 100) / 100f
        if (t >= 0.90f || panelTintAlpha <= 0) return 0
        val cap = ((1f - t) * 210f).toInt().coerceIn(0, 96)
        return minOf(panelTintAlpha.coerceIn(0, 255), cap)
    }

    /** Scales a surface's opacity cleanly from transparencyIntensity (0%=solid 255, 55%=~145, 100%=~58). */
    fun effectiveSurfaceAlpha(baseAlpha: Int): Int {
        if (!panelTranslucentMode) return baseAlpha.coerceIn(40, 255)
        val t = transparencyIntensity.coerceIn(0, 100) / 100f
        return (250f - t * 192f).toInt().coerceIn(54, 255)
    }

    fun resolvePalette(context: android.content.Context): QsPalette =
        QsPalette.resolve(context, this)

    companion object {
        const val PREFS_NAME = "axion_qs_bento_prefs"
        const val KEY_CONFIG_JSON = "config_json"
        const val ACTION_CONFIG_UPDATED = "com.qsstudio.app.ACTION_CONFIG_UPDATED"
        const val ACTION_RESET_SAFE_MODE = "com.qsstudio.app.ACTION_RESET_SAFE_MODE"
        const val PROVIDER_AUTHORITY = "com.qsstudio.app.config"

        fun fromJson(raw: String?): QsConfig = fromJsonOrNull(raw) ?: QsConfig()

        fun fromJsonOrNull(raw: String?): QsConfig? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val j = JSONObject(raw)
                val d = QsConfig()
                QsConfig(
                    enabled = j.optBoolean("enabled", d.enabled),
                    crashGuardEnabled = j.optBoolean("crashGuardEnabled", d.crashGuardEnabled),
                    microLogEnabled = j.optBoolean("microLogEnabled", d.microLogEnabled),
                    forceBypass = j.optBoolean("forceBypass", d.forceBypass),
                    tileOrder = j.optString("tileOrder", d.tileOrder),

                    showBentoQqs = j.optBoolean("showBentoQqs", d.showBentoQqs),
                    qqsTileHeight = j.optInt("qqsTileHeight", d.qqsTileHeight).coerceIn(48, 86),
                    qqsTopPadding = j.optInt("qqsTopPadding", d.qqsTopPadding).coerceIn(24, 96),
                    qqsBottomGap = j.optInt("qqsBottomGap", d.qqsBottomGap).coerceIn(0, 60),
                    qqsShowIconRow = j.optBoolean("qqsShowIconRow", d.qqsShowIconRow),
                    qqsCollapseEmptySpace = j.optBoolean("qqsCollapseEmptySpace", d.qqsCollapseEmptySpace),
                    qqsRowCount = j.optInt("qqsRowCount", d.qqsRowCount).coerceIn(1, 2),

                    columns = j.optInt("columns", d.columns).coerceIn(3, 5),
                    qsRowsPerPage = j.optInt("qsRowsPerPage", d.qsRowsPerPage).coerceIn(3, 8),
                    qsHorizontalPaging = j.optBoolean("qsHorizontalPaging", d.qsHorizontalPaging),
                    accidentalTouchGuard = j.optBoolean("accidentalTouchGuard", d.accidentalTouchGuard),
                    landscapeSplitShade = j.optBoolean("landscapeSplitShade", d.landscapeSplitShade),
                    landscapeColumns = j.optInt("landscapeColumns", d.landscapeColumns).let { if (it == 0) 0 else it.coerceIn(6, 8) },
                    outerPaddingH = j.optInt("outerPaddingH", d.outerPaddingH).coerceIn(4, 36),
                    outerPaddingTop = j.optInt("outerPaddingTop", d.outerPaddingTop).coerceIn(0, 180),
                    autoClearHeader = j.optBoolean("autoClearHeader", d.autoClearHeader),
                    extraTopOffset = j.optInt("extraTopOffset", d.extraTopOffset).coerceIn(0, 60),
                    outerPaddingBottom = j.optInt("outerPaddingBottom", d.outerPaddingBottom).coerceIn(0, 80),
                    gapH = j.optInt("gapH", d.gapH).coerceIn(4, 28),
                    gapV = j.optInt("gapV", d.gapV).coerceIn(4, 28),
                    themeMode = j.optInt("themeMode", d.themeMode).coerceIn(0, 2),
                    themeStyle = j.optInt("themeStyle", d.themeStyle).coerceIn(0, 3),
                    glassTintMode = j.optInt("glassTintMode", d.glassTintMode).coerceIn(0, 1),
                    panelTranslucentMode = j.optBoolean("panelTranslucentMode", d.panelTranslucentMode),
                    transparencyIntensity = j.optInt("transparencyIntensity", d.transparencyIntensity).coerceIn(0, 100),
                    panelTintAlpha = j.optInt("panelTintAlpha", d.panelTintAlpha).coerceIn(0, 255),
                    panelTintColor = validHex(j.optString("panelTintColor", d.panelTintColor), d.panelTintColor),

                    showHeader = j.optBoolean("showHeader", d.showHeader),
                    showHeaderDate = j.optBoolean("showHeaderDate", d.showHeaderDate),
                    headerBottomGap = j.optInt("headerBottomGap", d.headerBottomGap).coerceIn(4, 40),
                    headerDateSize = j.optInt("headerDateSize", d.headerDateSize).coerceIn(12, 26),
                    headerBtnSize = j.optInt("headerBtnSize", d.headerBtnSize).coerceIn(28, 56),
                    headerBtnRadius = j.optInt("headerBtnRadius", d.headerBtnRadius).coerceIn(0, 999),

                    showMediaCard = j.optBoolean("showMediaCard", d.showMediaCard),
                    mediaStyle = j.optInt("mediaStyle", d.mediaStyle).coerceIn(0, 6),
                    mediaArtDim = j.optInt("mediaArtDim", d.mediaArtDim).coerceIn(0, 90),
                    mediaShowSeekBar = j.optBoolean("mediaShowSeekBar", d.mediaShowSeekBar),
                    mediaTrimLetterbox = j.optBoolean("mediaTrimLetterbox", d.mediaTrimLetterbox),
                    mediaPopupOnLongPress = j.optBoolean("mediaPopupOnLongPress", d.mediaPopupOnLongPress),
                    mediaHeight = j.optInt("mediaHeight", d.mediaHeight).coerceIn(120, 260),
                    mediaRadius = j.optInt("mediaRadius", d.mediaRadius).coerceIn(0, 80),
                    mediaPadding = j.optInt("mediaPadding", d.mediaPadding).coerceIn(8, 30),
                    mediaBgAlpha = j.optInt("mediaBgAlpha", d.mediaBgAlpha).coerceIn(40, 255),

                    mediaPlayBtnIconSize = j.optInt("mediaPlayBtnIconSize", d.mediaPlayBtnIconSize).coerceIn(10, 28),
                    mediaPlayBtnWidth = j.optInt("mediaPlayBtnWidth", d.mediaPlayBtnWidth).coerceIn(24, 64),
                    mediaPlayBtnHeight = j.optInt("mediaPlayBtnHeight", d.mediaPlayBtnHeight).coerceIn(22, 56),
                    mediaPlayBtnRadius = j.optInt("mediaPlayBtnRadius", d.mediaPlayBtnRadius).coerceIn(0, 999),
                    mediaPlayBtnBorderWidth = j.optInt("mediaPlayBtnBorderWidth", d.mediaPlayBtnBorderWidth).coerceIn(0, 4),
                    mediaPlayBtnBorderAlpha = j.optInt("mediaPlayBtnBorderAlpha", d.mediaPlayBtnBorderAlpha).coerceIn(0, 255),
                    mediaPlayBtnBorderColor = validHex(j.optString("mediaPlayBtnBorderColor", d.mediaPlayBtnBorderColor), d.mediaPlayBtnBorderColor),
                    mediaPlayBtnPos = j.optInt("mediaPlayBtnPos", d.mediaPlayBtnPos).coerceIn(0, 5),
                    mediaPlayBtnOffsetX = j.optInt("mediaPlayBtnOffsetX", d.mediaPlayBtnOffsetX).coerceIn(-60, 60),
                    mediaPlayBtnOffsetY = j.optInt("mediaPlayBtnOffsetY", d.mediaPlayBtnOffsetY).coerceIn(-60, 60),

                    pillHeight = j.optInt("pillHeight", d.pillHeight).coerceIn(52, 120),
                    pillRadius = j.optInt("pillRadius", d.pillRadius).coerceIn(0, 999),
                    pillBadgeSize = j.optInt("pillBadgeSize", d.pillBadgeSize).coerceIn(30, 68),
                    pillIconSize = j.optInt("pillIconSize", d.pillIconSize).coerceIn(14, 34),
                    pillTitleSize = j.optInt("pillTitleSize", d.pillTitleSize).coerceIn(11, 20),
                    pillSubtitleSize = j.optInt("pillSubtitleSize", d.pillSubtitleSize).coerceIn(9, 16),
                    pillShowSubtitle = j.optBoolean("pillShowSubtitle", d.pillShowSubtitle),

                    showVerticalSliders = j.optBoolean("showVerticalSliders", d.showVerticalSliders),
                    sliderStyle = j.optInt("sliderStyle", d.sliderStyle).coerceIn(0, 1),
                    sliderWidthPercent = j.optInt("sliderWidthPercent", d.sliderWidthPercent).coerceIn(55, 100),
                    sliderHeight = j.optInt("sliderHeight", d.sliderHeight).coerceIn(120, 280),
                    sliderRadius = j.optInt("sliderRadius", d.sliderRadius).coerceIn(0, 999),
                    sliderIconSize = j.optInt("sliderIconSize", d.sliderIconSize).coerceIn(14, 34),
                    sliderHaptics = j.optBoolean("sliderHaptics", d.sliderHaptics),
                    areaPressScale = j.optBoolean("areaPressScale", d.areaPressScale),
                    sliderTrackAlpha = j.optInt("sliderTrackAlpha", d.sliderTrackAlpha).coerceIn(40, 255),

                    tileSquareLock = j.optBoolean("tileSquareLock", d.tileSquareLock),
                    tileHeight = j.optInt("tileHeight", d.tileHeight).coerceIn(52, 120),
                    tileWidthPercent = j.optInt("tileWidthPercent", d.tileWidthPercent).coerceIn(65, 100),
                    tileRadius = j.optInt("tileRadius", d.tileRadius).coerceIn(0, 999),
                    tileIconSize = j.optInt("tileIconSize", d.tileIconSize).coerceIn(14, 34),
                    tileShowLabel = j.optBoolean("tileShowLabel", d.tileShowLabel),
                    tileBgAlpha = j.optInt("tileBgAlpha", d.tileBgAlpha).coerceIn(40, 255),

                    customTorchDialog = j.optBoolean("customTorchDialog", d.customTorchDialog),
                    torchIntensityPercent = j.optInt("torchIntensityPercent", d.torchIntensityPercent).coerceIn(10, 100),

                    useMonetAccent = j.optBoolean("useMonetAccent", d.useMonetAccent),
                    useAxionGlassTint = j.optBoolean("useAxionGlassTint", d.useAxionGlassTint),
                    accentColor = validHex(j.optString("accentColor", d.accentColor), d.accentColor),
                    activeIconColor = validHex(j.optString("activeIconColor", d.activeIconColor), d.activeIconColor),
                    inactiveSurfaceColor = validHex(j.optString("inactiveSurfaceColor", d.inactiveSurfaceColor), d.inactiveSurfaceColor),
                    sliderTrackColor = validHex(j.optString("sliderTrackColor", d.sliderTrackColor), d.sliderTrackColor),
                    primaryTextColor = validHex(j.optString("primaryTextColor", d.primaryTextColor), d.primaryTextColor),
                    secondaryTextColor = validHex(j.optString("secondaryTextColor", d.secondaryTextColor), d.secondaryTextColor),

                    maxIconTileRows = j.optInt("maxIconTileRows", d.maxIconTileRows).coerceIn(1, 6),
                    qsLayoutJson = j.optString("qsLayoutJson", d.qsLayoutJson),
                    qqsLayoutJson = j.optString("qqsLayoutJson", d.qqsLayoutJson)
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

        fun isWindowBlurEnabled(context: android.content.Context): Boolean {
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return false
            return runCatching {
                context.getSystemService(android.view.WindowManager::class.java)?.isCrossWindowBlurEnabled == true
            }.getOrDefault(false)
        }

        fun isDarkUi(context: android.content.Context): Boolean {
            val mode = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
            return mode != android.content.res.Configuration.UI_MODE_NIGHT_NO
        }

        fun isLightColor(color: Int): Boolean {
            val r = Color.red(color) / 255.0
            val g = Color.green(color) / 255.0
            val b = Color.blue(color) / 255.0
            val lum = 0.2126 * r + 0.7152 * g + 0.0722 * b
            return lum > 0.56
        }

        /**
         * Resolves AxionOS 2.8 surfaceEffect1 (lStar 6/98 @ transparencyIntensity when blur ON)
         * or system_accent2_800/50 fallback when blur is OFF.
         */
        fun resolveGlassSurface(
            context: android.content.Context,
            fallbackHex: String,
            fallbackAlpha: Int,
            useAxionGlass: Boolean,
            darkOverride: Boolean? = null
        ): Int {
            val dark = darkOverride ?: isDarkUi(context)
            if (!useAxionGlass) {
                val base = if (dark) parseColorSafe(fallbackHex, Color.parseColor("#1A2328")) else Color.parseColor("#FFFFFF")
                return applyAlpha(base, fallbackAlpha)
            }
            val blurOn = isWindowBlurEnabled(context)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                val color = runCatching {
                    if (blurOn) {
                        context.getColor(if (dark) android.R.color.system_neutral1_900 else android.R.color.system_neutral1_50)
                    } else {
                        context.getColor(if (dark) android.R.color.system_accent2_800 else android.R.color.system_accent2_50)
                    }
                }.getOrNull()
                if (color != null) {
                    return applyAlpha(color, if (blurOn) fallbackAlpha.coerceIn(54, 210) else fallbackAlpha.coerceAtLeast(200))
                }
            }
            return if (blurOn) {
                applyAlpha(Color.parseColor(if (dark) "#0E1113" else "#F7F9FA"), fallbackAlpha.coerceIn(54, 210))
            } else {
                applyAlpha(Color.parseColor(if (dark) "#23323B" else "#E6EEF2"), fallbackAlpha.coerceAtLeast(200))
            }
        }

        val themeModeNames: List<String> = listOf("Auto", "Dark", "Light")

        val mediaStyleNames: List<String> = listOf(
            "Pixel Squiggly",
            "Showcase",
            "Split Banner",
            "Minimal Glass",
            "Vinyl Disc",
            "Ambient Glow",
            "Liquid Glass"
        )

        val sliderStyleNames: List<String> = listOf(
            "Capsule",
            "M3 Expressive"
        )

        val mediaPlayBtnPosNames: List<String> = listOf(
            "Right",
            "Center",
            "Left",
            "Bot-Right",
            "Bot-Center",
            "Top-Right"
        )

        private fun layoutJson(vararg items: BentoItem): String = BentoItem.encodeList(items.toList())

        val presets: List<Pair<String, QsConfig>> = listOf(
            "Pixel OS" to QsConfig(
                columns = 4, qsRowsPerPage = 6,
                panelTranslucentMode = true, transparencyIntensity = 68, panelTintAlpha = 24,
                outerPaddingH = 18, gapH = 14, gapV = 14,
                headerBtnSize = 36, headerBtnRadius = 999,
                mediaStyle = 0, mediaHeight = 166, mediaRadius = 28, mediaPadding = 16, mediaBgAlpha = 140, mediaPlayBtnPos = 0,
                pillHeight = 72, pillRadius = 999, pillBadgeSize = 46, pillIconSize = 22, pillShowSubtitle = true,
                sliderStyle = 1, sliderWidthPercent = 82, sliderHeight = 166, sliderRadius = 24, sliderTrackAlpha = 135,
                tileSquareLock = true, tileHeight = 72, tileWidthPercent = 96, tileRadius = 999, tileIconSize = 23, tileBgAlpha = 135, tileShowLabel = false,
                useMonetAccent = true, useAxionGlassTint = true, areaPressScale = true,
                qqsTileHeight = 64,
                qsLayoutJson = layoutJson(
                    BentoItem(BentoItem.ID_MEDIA, 4, 2),
                    BentoItem("wifi", 2, 1), BentoItem("bt", 2, 1),
                    BentoItem("flashlight", 1, 1), BentoItem("dnd", 1, 1), BentoItem("rotation", 1, 1), BentoItem("airplane", 1, 1),
                    BentoItem(BentoItem.ID_BRIGHTNESS, 4, 1),
                    BentoItem(BentoItem.ID_VOLUME, 4, 1),
                    BentoItem("hotspot", 2, 1), BentoItem("dark", 2, 1),
                    BentoItem("battery", 1, 1), BentoItem("location", 1, 1), BentoItem("saver", 1, 1), BentoItem("screenrecord", 1, 1)
                ),
                qqsLayoutJson = layoutJson(
                    BentoItem("wifi", 2, 1), BentoItem("bt", 2, 1),
                    BentoItem(BentoItem.ID_BRIGHTNESS, 4, 1)
                )
            ),
            "One UI" to QsConfig(
                themeStyle = 3, glassTintMode = 0,
                columns = 4, qsRowsPerPage = 8,
                panelTranslucentMode = true, transparencyIntensity = 72, panelTintAlpha = 86,
                panelTintColor = "#0B0E14",
                outerPaddingH = 16, gapH = 12, gapV = 12,
                outerPaddingBottom = 28,
                showHeader = true, showHeaderDate = false, headerBottomGap = 10,
                headerBtnSize = 34, headerBtnRadius = 999,
                mediaStyle = 3, mediaHeight = 88, mediaRadius = 30, mediaPadding = 14, mediaArtDim = 36, mediaBgAlpha = 148, mediaPlayBtnPos = 0,
                pillHeight = 68, pillRadius = 999, pillBadgeSize = 46, pillIconSize = 22, pillTitleSize = 13, pillSubtitleSize = 11, pillShowSubtitle = true,
                sliderStyle = 0, sliderWidthPercent = 100, sliderHeight = 46, sliderRadius = 999, sliderIconSize = 21, sliderTrackAlpha = 42, sliderHaptics = true,
                tileSquareLock = true, tileHeight = 68, tileWidthPercent = 100, tileRadius = 999, tileIconSize = 23, tileBgAlpha = 38, tileShowLabel = true,
                accentColor = "#1B76FF",
                useMonetAccent = false, useAxionGlassTint = false, areaPressScale = false,
                qqsTileHeight = 52,
                qsLayoutJson = layoutJson(
                    BentoItem("oneui:connectivity", 4, 1),
                    BentoItem("oneui:toggles", 4, 3),
                    BentoItem("oneui:media", 4, 1),
                    BentoItem("oneui:sliders", 4, 2),
                    BentoItem("oneui:utility", 4, 1),
                    BentoItem("sound", 1, 1), BentoItem("rotation", 1, 1), BentoItem("flashlight", 1, 1), BentoItem("location", 1, 1),
                    BentoItem("cell", 1, 1), BentoItem("airplane", 1, 1), BentoItem("battery", 1, 1), BentoItem("night", 1, 1),
                    BentoItem("dark", 1, 1), BentoItem("sync", 1, 1), BentoItem("nfc", 1, 1), BentoItem("screenrecord", 1, 1)
                ),
                qqsLayoutJson = layoutJson(
                    BentoItem("wifi", 2, 1), BentoItem("bt", 2, 1),
                    BentoItem("sound", 1, 1), BentoItem("cell", 1, 1), BentoItem("flashlight", 1, 1), BentoItem("location", 1, 1),
                    BentoItem(BentoItem.ID_BRIGHTNESS, 4, 1)
                )
            ),
            "OriginOS" to QsConfig(
                columns = 4, qsRowsPerPage = 6,
                panelTranslucentMode = true, transparencyIntensity = 72, panelTintAlpha = 28,
                outerPaddingH = 20, gapH = 16, gapV = 16,
                headerBtnSize = 38, headerBtnRadius = 16,
                mediaStyle = 5, mediaHeight = 176, mediaRadius = 30, mediaPadding = 18, mediaBgAlpha = 125, mediaPlayBtnPos = 1,
                pillHeight = 76, pillRadius = 28, pillBadgeSize = 46, pillIconSize = 22, pillShowSubtitle = true,
                sliderStyle = 1, sliderWidthPercent = 80, sliderHeight = 184, sliderRadius = 28, sliderTrackAlpha = 120,
                tileSquareLock = true, tileHeight = 74, tileWidthPercent = 94, tileRadius = 26, tileIconSize = 23, tileBgAlpha = 128, tileShowLabel = false,
                useMonetAccent = true, useAxionGlassTint = true, areaPressScale = true,
                qqsTileHeight = 66,
                qsLayoutJson = layoutJson(
                    BentoItem("wifi", 2, 1), BentoItem("bt", 2, 1),
                    BentoItem(BentoItem.ID_MEDIA, 2, 2), BentoItem(BentoItem.ID_BRIGHTNESS, 1, 2), BentoItem(BentoItem.ID_VOLUME, 1, 2),
                    BentoItem(BentoItem.ID_RINGER, 2, 1), BentoItem("flashlight", 1, 1), BentoItem("rotation", 1, 1),
                    BentoItem("dnd", 1, 1), BentoItem("dark", 1, 1), BentoItem("airplane", 1, 1), BentoItem("hotspot", 1, 1),
                    BentoItem("location", 1, 1), BentoItem("battery", 1, 1), BentoItem("saver", 1, 1), BentoItem("screenrecord", 1, 1)
                ),
                qqsLayoutJson = layoutJson(
                    BentoItem(BentoItem.ID_MEDIA, 2, 2), BentoItem("wifi", 2, 1), BentoItem("bt", 2, 1)
                )
            ),
            "MyUX" to QsConfig(
                columns = 4, qsRowsPerPage = 6,
                panelTranslucentMode = true, transparencyIntensity = 34, panelTintAlpha = 88,
                outerPaddingH = 16, gapH = 14, gapV = 14,
                headerBtnSize = 36, headerBtnRadius = 999,
                mediaStyle = 1, mediaHeight = 164, mediaRadius = 22, mediaPadding = 14, mediaBgAlpha = 190, mediaPlayBtnPos = 0,
                pillHeight = 72, pillRadius = 999, pillBadgeSize = 44, pillIconSize = 22, pillShowSubtitle = true,
                sliderStyle = 0, sliderWidthPercent = 84, sliderHeight = 166, sliderRadius = 999, sliderTrackAlpha = 185,
                tileSquareLock = true, tileHeight = 70, tileWidthPercent = 92, tileRadius = 999, tileIconSize = 22, tileBgAlpha = 190, tileShowLabel = true,
                useMonetAccent = true, useAxionGlassTint = false, areaPressScale = true,
                qqsTileHeight = 62,
                qsLayoutJson = layoutJson(
                    BentoItem(BentoItem.ID_BRIGHTNESS, 4, 1),
                    BentoItem("wifi", 2, 1), BentoItem("bt", 2, 1),
                    BentoItem("flashlight", 2, 1), BentoItem("hotspot", 2, 1),
                    BentoItem(BentoItem.ID_RINGER, 4, 1),
                    BentoItem("airplane", 1, 1), BentoItem("rotation", 1, 1), BentoItem("dnd", 1, 1), BentoItem("dark", 1, 1),
                    BentoItem(BentoItem.ID_MEDIA, 4, 2)
                ),
                qqsLayoutJson = layoutJson(
                    BentoItem(BentoItem.ID_BRIGHTNESS, 4, 1),
                    BentoItem("wifi", 2, 1), BentoItem("bt", 2, 1)
                )
            ),
            "HyperOS" to QsConfig(
                columns = 4, qsRowsPerPage = 6,
                panelTranslucentMode = true, transparencyIntensity = 62, panelTintAlpha = 36,
                outerPaddingH = 18, gapH = 14, gapV = 14,
                headerBtnSize = 36, headerBtnRadius = 14,
                mediaStyle = 3, mediaHeight = 178, mediaRadius = 24, mediaPadding = 16, mediaBgAlpha = 136, mediaPlayBtnPos = 3,
                pillHeight = 76, pillRadius = 22, pillBadgeSize = 46, pillIconSize = 23, pillShowSubtitle = true,
                sliderStyle = 0, sliderWidthPercent = 88, sliderHeight = 186, sliderRadius = 22, sliderTrackAlpha = 132,
                tileSquareLock = true, tileHeight = 74, tileWidthPercent = 96, tileRadius = 22, tileIconSize = 24, tileBgAlpha = 138, tileShowLabel = false,
                useMonetAccent = false, useAxionGlassTint = true, areaPressScale = true,
                qqsTileHeight = 64,
                qsLayoutJson = layoutJson(
                    BentoItem("wifi", 2, 1), BentoItem("bt", 2, 1),
                    BentoItem(BentoItem.ID_MEDIA, 2, 2), BentoItem(BentoItem.ID_BRIGHTNESS, 1, 2), BentoItem(BentoItem.ID_VOLUME, 1, 2),
                    BentoItem("flashlight", 1, 1), BentoItem("airplane", 1, 1), BentoItem("rotation", 1, 1), BentoItem("dnd", 1, 1),
                    BentoItem("hotspot", 1, 1), BentoItem("dark", 1, 1), BentoItem("location", 1, 1), BentoItem("battery", 1, 1),
                    BentoItem("saver", 1, 1), BentoItem("cast", 1, 1), BentoItem("sync", 1, 1), BentoItem("screenrecord", 1, 1)
                ),
                qqsLayoutJson = layoutJson(
                    BentoItem("wifi", 2, 1), BentoItem("bt", 2, 1),
                    BentoItem(BentoItem.ID_BRIGHTNESS, 4, 1)
                )
            ),
            "OxygenOS" to QsConfig(
                columns = 4, qsRowsPerPage = 7,
                panelTranslucentMode = true, transparencyIntensity = 65, panelTintAlpha = 89,
                outerPaddingH = 18, gapH = 12, gapV = 12,
                headerBtnSize = 36, headerBtnRadius = 999,
                mediaStyle = 3, mediaHeight = 156, mediaRadius = 28, mediaPadding = 16, mediaArtDim = 45, mediaBgAlpha = 148, mediaPlayBtnPos = 0,
                pillHeight = 72, pillRadius = 999, pillBadgeSize = 48, pillIconSize = 24, pillShowSubtitle = true,
                sliderStyle = 0, sliderWidthPercent = 96, sliderHeight = 156, sliderRadius = 28, sliderTrackAlpha = 128,
                tileSquareLock = true, tileHeight = 72, tileWidthPercent = 96, tileRadius = 999, tileIconSize = 24, tileBgAlpha = 140, tileShowLabel = true,
                useMonetAccent = true, useAxionGlassTint = true, areaPressScale = true, sliderHaptics = true,
                qqsTileHeight = 64,
                qsLayoutJson = layoutJson(
                    BentoItem("wifi", 2, 1), BentoItem("bt", 2, 1),
                    BentoItem("cell", 2, 1), BentoItem("flashlight", 2, 1),
                    BentoItem(BentoItem.ID_MEDIA, 2, 2), BentoItem(BentoItem.ID_BRIGHTNESS, 1, 2), BentoItem(BentoItem.ID_VOLUME, 1, 2),
                    BentoItem("controls", 4, 1),
                    BentoItem("dnd", 1, 1), BentoItem("airplane", 1, 1), BentoItem("location", 1, 1), BentoItem("rotation", 1, 1),
                    BentoItem("saver", 1, 1), BentoItem("night", 1, 1), BentoItem("dark", 1, 1), BentoItem("nfc", 1, 1),
                    BentoItem("screenrecord", 1, 1), BentoItem("hotspot", 1, 1)
                ),
                qqsLayoutJson = layoutJson(
                    BentoItem("wifi", 2, 1), BentoItem("bt", 2, 1),
                    BentoItem("cell", 2, 1), BentoItem("flashlight", 2, 1),
                    BentoItem(BentoItem.ID_BRIGHTNESS, 3, 1), BentoItem(BentoItem.ID_AUTO_BRIGHTNESS, 1, 1),
                    BentoItem(BentoItem.ID_MEDIA, 4, 1)
                )
            ),
            "iOS Control" to QsConfig(
                themeStyle = 1, glassTintMode = 0,
                columns = 4, qsRowsPerPage = 8,
                panelTranslucentMode = true, transparencyIntensity = 76, panelTintAlpha = 25,
                outerPaddingH = 27, gapH = 16, gapV = 16,
                outerPaddingBottom = 34,
                showHeader = true, headerBottomGap = 14,
                headerBtnSize = 36, headerBtnRadius = 999,
                mediaStyle = 6, mediaHeight = 160, mediaRadius = 36, mediaPadding = 16, mediaBgAlpha = 36, mediaPlayBtnPos = 1,
                pillHeight = 72, pillRadius = 36, pillBadgeSize = 44, pillIconSize = 22, pillTitleSize = 13, pillSubtitleSize = 12, pillShowSubtitle = true,
                sliderStyle = 0, sliderWidthPercent = 100, sliderHeight = 160, sliderRadius = 999, sliderTrackAlpha = 41, sliderIconSize = 24,
                tileSquareLock = true, tileHeight = 72, tileWidthPercent = 100, tileRadius = 999, tileIconSize = 26, tileBgAlpha = 36, tileShowLabel = false,
                useMonetAccent = false, useAxionGlassTint = false, areaPressScale = false,
                qqsTileHeight = 64,
                qsLayoutJson = layoutJson(
                    BentoItem(BentoItem.ID_CONNECTIVITY, 2, 2),
                    BentoItem(BentoItem.ID_MEDIA, 2, 2),
                    BentoItem("dnd", 2, 1),
                    BentoItem("cast", 1, 1),
                    BentoItem("rotation", 1, 1),
                    BentoItem(BentoItem.ID_BRIGHTNESS, 1, 2),
                    BentoItem(BentoItem.ID_VOLUME, 1, 2),
                    BentoItem("flashlight", 1, 1), BentoItem("dark", 1, 1),
                    BentoItem("battery", 1, 1), BentoItem("night", 1, 1),
                    BentoItem("alarm", 1, 1), BentoItem("screenrecord", 1, 1),
                    BentoItem("cameratoggle", 1, 1), BentoItem("controls", 1, 1)
                ),
                qqsLayoutJson = layoutJson(
                    BentoItem(BentoItem.ID_CONNECTIVITY, 2, 2),
                    BentoItem(BentoItem.ID_MEDIA, 2, 2)
                )
            ),
            "Realme UI" to QsConfig(
                themeStyle = 2, glassTintMode = 0,
                columns = 4, qsRowsPerPage = 7,
                panelTranslucentMode = true, transparencyIntensity = 68, panelTintAlpha = 82,
                panelTintColor = "#0A0F14",
                outerPaddingH = 18, gapH = 12, gapV = 12,
                outerPaddingBottom = 20,
                showHeader = true, headerBottomGap = 12,
                headerBtnSize = 36, headerBtnRadius = 999,
                mediaStyle = 3, mediaHeight = 160, mediaRadius = 24, mediaPadding = 16, mediaArtDim = 42, mediaBgAlpha = 92, mediaPlayBtnPos = 0,
                pillHeight = 72, pillRadius = 24, pillBadgeSize = 36, pillIconSize = 22, pillTitleSize = 14, pillSubtitleSize = 12, pillShowSubtitle = true,
                sliderStyle = 0, sliderWidthPercent = 86, sliderHeight = 160, sliderRadius = 999, sliderIconSize = 22, sliderTrackAlpha = 82, sliderHaptics = true,
                tileSquareLock = true, tileHeight = 72, tileWidthPercent = 100, tileRadius = 20, tileIconSize = 24, tileBgAlpha = 82, tileShowLabel = true,
                accentColor = "#1A90FF",
                useMonetAccent = false, useAxionGlassTint = false, areaPressScale = true,
                qqsTileHeight = 64,
                qsLayoutJson = layoutJson(
                    BentoItem("wifi", 2, 1), BentoItem("bt", 2, 1),
                    BentoItem("cell", 1, 1), BentoItem("airplane", 1, 1),
                    BentoItem("hotspot", 1, 1), BentoItem("dark", 1, 1),
                    BentoItem(BentoItem.ID_MEDIA, 2, 2),
                    BentoItem(BentoItem.ID_BRIGHTNESS, 1, 2),
                    BentoItem(BentoItem.ID_VOLUME, 1, 2),
                    BentoItem("flashlight", 1, 1), BentoItem("rotation", 1, 1),
                    BentoItem("dnd", 1, 1), BentoItem("location", 1, 1),
                    BentoItem("screenrecord", 1, 1), BentoItem("nfc", 1, 1),
                    BentoItem("night", 1, 1), BentoItem("saver", 1, 1)
                ),
                qqsLayoutJson = layoutJson(
                    BentoItem("wifi", 2, 1), BentoItem("bt", 2, 1),
                    BentoItem("cell", 2, 1), BentoItem("flashlight", 2, 1),
                    BentoItem(BentoItem.ID_BRIGHTNESS, 3, 1), BentoItem(BentoItem.ID_AUTO_BRIGHTNESS, 1, 1),
                    BentoItem(BentoItem.ID_MEDIA, 4, 1)
                )
            ),
            "Bento Classic" to QsConfig(),
            "Frosted Light" to QsConfig(
                themeMode = 2,
                panelTranslucentMode = true, transparencyIntensity = 48, panelTintAlpha = 52,
                sliderStyle = 1, useMonetAccent = true, useAxionGlassTint = true, areaPressScale = true,
                outerPaddingH = 18, gapH = 14, gapV = 14,
                pillHeight = 72, tileSquareLock = true, tileRadius = 999
            ),
            "Solid Dark" to QsConfig(
                themeMode = 1,
                panelTranslucentMode = false, transparencyIntensity = 0, panelTintAlpha = 225,
                useAxionGlassTint = false, tileBgAlpha = 215, mediaBgAlpha = 220, sliderTrackAlpha = 225
            )
        )

        fun isReservedPresetName(name: String): Boolean {
            val clean = name.trim().lowercase(java.util.Locale.US)
            if (clean.isEmpty()) return false
            return clean == "custom" || presets.any { it.first.lowercase(java.util.Locale.US) == clean }
        }
    }
}

/**
 * Single source of truth for adaptive Dark/Light/Monet/Transparency colors across SystemUI and Companion App.
 */
data class QsPalette(
    val isDark: Boolean,
    val panelBase: Int,
    val panelAlpha: Int,
    val accent: Int,
    val activeIcon: Int,
    val inactiveSurface: Int,
    val mediaSurface: Int,
    val sliderTrack: Int,
    val primaryText: Int,
    val secondaryText: Int,
    val inactiveBadge: Int,
    val ripple: Int,
    val cutoutInactive: Int,
    val glassStroke: Int,
    val dialogBg: Int,
    val dialogStroke: Int,
    val dialogChipBg: Int
) {
    companion object {
        fun resolve(context: android.content.Context, config: QsConfig): QsPalette {
            val dark = config.isDarkResolved(context)
            val blurOn = QsConfig.isWindowBlurEnabled(context)

            if (config.isIosStyle) {
                val tokens = config.tokens()
                val tinted = config.isGlassTinted
                val primary = if (dark) Color.WHITE else Color.parseColor("#1C1C1E")
                val secondary = if (dark) Color.argb(166, 255, 255, 255) else Color.argb(166, 28, 28, 30)
                val tileFill = IosSemanticColors.inactiveTileFill(dark, tinted)
                val panelAlphaV = if (tinted) tokens.dimAlphaTinted else tokens.dimAlphaClear
                val dialogBg = if (dark) Color.argb(225, 28, 28, 30) else Color.argb(235, 242, 242, 247)
                return QsPalette(
                    isDark = dark,
                    panelBase = Color.BLACK,
                    panelAlpha = panelAlphaV,
                    accent = Color.parseColor("#007AFF"),
                    activeIcon = Color.WHITE,
                    inactiveSurface = tileFill,
                    mediaSurface = tileFill,
                    sliderTrack = Color.argb(41, 255, 255, 255),
                    primaryText = primary,
                    secondaryText = secondary,
                    inactiveBadge = IosSemanticColors.inactiveBadge(dark, tinted),
                    ripple = Color.argb(64, 255, 255, 255),
                    cutoutInactive = if (dark) Color.argb(56, 255, 255, 255) else Color.argb(36, 28, 28, 30),
                    glassStroke = Color.argb(60, 255, 255, 255),
                    dialogBg = dialogBg,
                    dialogStroke = Color.argb(60, 255, 255, 255),
                    dialogChipBg = Color.argb(46, 255, 255, 255)
                )
            }

            if (config.isRealmeStyle) {
                val panelBase = RealmeSemanticColors.panelScrimColor(dark)
                val panelAlpha = RealmeSemanticColors.panelScrimAlpha(dark)
                val tileFill = RealmeSemanticColors.inactiveTileFill(dark)
                val mediaFill = RealmeSemanticColors.mediaSurface(dark)
                val sliderFill = RealmeSemanticColors.sliderTrack(dark)
                val primary = RealmeSemanticColors.primaryText(dark)
                val secondary = RealmeSemanticColors.secondaryText(dark)
                val rimStroke = RealmeSemanticColors.glassRimStroke(dark)
                val dialogBg = if (dark) Color.argb(232, 20, 26, 33) else Color.argb(240, 245, 248, 252)
                return QsPalette(
                    isDark = dark,
                    panelBase = panelBase,
                    panelAlpha = panelAlpha,
                    accent = RealmeSemanticColors.REALME_BLUE,
                    activeIcon = Color.WHITE,
                    inactiveSurface = tileFill,
                    mediaSurface = mediaFill,
                    sliderTrack = sliderFill,
                    primaryText = primary,
                    secondaryText = secondary,
                    inactiveBadge = RealmeSemanticColors.inactiveBadge(dark),
                    ripple = if (dark) Color.argb(56, 255, 255, 255) else Color.argb(38, 26, 144, 255),
                    cutoutInactive = if (dark) Color.argb(46, 255, 255, 255) else Color.argb(31, 20, 30, 42),
                    glassStroke = rimStroke,
                    dialogBg = dialogBg,
                    dialogStroke = rimStroke,
                    dialogChipBg = if (dark) Color.argb(46, 255, 255, 255) else Color.argb(26, 20, 30, 42)
                )
            }

            if (config.isOneUiStyle) {
                val monetAccent = if (config.useMonetAccent && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                    runCatching {
                        context.getColor(if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_600)
                    }.getOrDefault(OneUiSemanticColors.ONE_UI_BLUE)
                } else {
                    OneUiSemanticColors.ONE_UI_BLUE
                }
                val activeInk = if (QsConfig.isLightColor(monetAccent)) Color.parseColor("#11161C") else Color.WHITE
                val stroke = OneUiSemanticColors.antiBleedStroke(dark)
                val dialogBg = if (dark) Color.argb(232, 24, 27, 32) else Color.argb(242, 246, 248, 251)
                return QsPalette(
                    isDark = dark,
                    panelBase = OneUiSemanticColors.panelScrimColor(dark),
                    panelAlpha = OneUiSemanticColors.panelScrimAlpha(dark),
                    accent = monetAccent,
                    activeIcon = activeInk,
                    inactiveSurface = OneUiSemanticColors.inactiveTileFill(dark),
                    mediaSurface = OneUiSemanticColors.mediaSurface(dark),
                    sliderTrack = OneUiSemanticColors.sliderTrack(dark),
                    primaryText = OneUiSemanticColors.primaryText(dark),
                    secondaryText = OneUiSemanticColors.secondaryText(dark),
                    inactiveBadge = OneUiSemanticColors.inactiveBadge(dark),
                    ripple = if (dark) Color.argb(56, 255, 255, 255) else Color.argb(36, 3, 129, 254),
                    cutoutInactive = if (dark) Color.argb(60, 42, 42, 42) else Color.argb(40, 200, 208, 218),
                    glassStroke = stroke,
                    dialogBg = dialogBg,
                    dialogStroke = stroke,
                    dialogChipBg = if (dark) Color.argb(56, 255, 255, 255) else Color.argb(26, 24, 28, 32)
                )
            }

            val rawAccent = if (config.useMonetAccent && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                runCatching {
                    context.getColor(
                        if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_600
                    )
                }.getOrDefault(QsConfig.parseColorSafe(config.accentColor, Color.parseColor(if (dark) "#B7DEFA" else "#1B6EA5")))
            } else if (!dark && config.accentColor.equals("#B7DEFA", ignoreCase = true)) {
                Color.parseColor("#1B6EA5")
            } else {
                QsConfig.parseColorSafe(config.accentColor, Color.parseColor(if (dark) "#B7DEFA" else "#1B6EA5"))
            }

            // Guarantee crisp icon contrast on active accent regardless of dark/light/wallpaper Monet shade
            val activeIcon = if (QsConfig.isLightColor(rawAccent)) {
                Color.parseColor("#0E1A22")
            } else {
                Color.WHITE
            }

            val panelBase = if (dark) {
                QsConfig.parseColorSafe(config.panelTintColor, Color.parseColor("#0C181D"))
            } else {
                if (config.panelTintColor.equals("#0C181D", ignoreCase = true)) Color.parseColor("#EAF0F5")
                else QsConfig.parseColorSafe(config.panelTintColor, Color.parseColor("#EAF0F5"))
            }
            val panelAlpha = config.effectivePanelAlpha()

            val tileAlpha = config.effectiveSurfaceAlpha(config.tileBgAlpha)
            val mediaAlpha = config.effectiveSurfaceAlpha(config.mediaBgAlpha)
            val trackAlpha = config.effectiveSurfaceAlpha(config.sliderTrackAlpha)

            val inactiveSurface = QsConfig.resolveGlassSurface(
                context = context,
                fallbackHex = config.inactiveSurfaceColor,
                fallbackAlpha = tileAlpha,
                useAxionGlass = config.useAxionGlassTint,
                darkOverride = dark
            )
            val mediaSurface = if (config.useAxionGlassTint) {
                QsConfig.applyAlpha(inactiveSurface, mediaAlpha)
            } else {
                val base = if (dark) QsConfig.parseColorSafe(config.inactiveSurfaceColor, Color.parseColor("#1A2328"))
                else Color.parseColor("#FFFFFF")
                QsConfig.applyAlpha(base, mediaAlpha)
            }
            val sliderTrack = if (config.useAxionGlassTint && config.sliderStyle == 1) {
                QsConfig.applyAlpha(inactiveSurface, trackAlpha)
            } else {
                val base = if (dark) QsConfig.parseColorSafe(config.sliderTrackColor, Color.parseColor("#10171B"))
                else Color.parseColor("#D9E3EA")
                QsConfig.applyAlpha(base, trackAlpha)
            }

            val primaryText = if (dark) {
                if (config.primaryTextColor.equals("#111C22", ignoreCase = true)) Color.parseColor("#F2F7FA")
                else QsConfig.parseColorSafe(config.primaryTextColor, Color.parseColor("#F2F7FA"))
            } else {
                if (config.primaryTextColor.equals("#F2F7FA", ignoreCase = true)) Color.parseColor("#111C22")
                else QsConfig.parseColorSafe(config.primaryTextColor, Color.parseColor("#111C22"))
            }
            val secondaryText = if (dark) {
                QsConfig.parseColorSafe(config.secondaryTextColor, Color.parseColor("#A9BBC4"))
            } else {
                if (config.secondaryTextColor.equals("#A9BBC4", ignoreCase = true)) Color.parseColor("#4A5F6B")
                else QsConfig.parseColorSafe(config.secondaryTextColor, Color.parseColor("#4A5F6B"))
            }

            val inactiveBadge = if (dark) Color.argb(40, 255, 255, 255) else Color.argb(24, 17, 28, 34)
            val ripple = if (dark) Color.argb(65, 255, 255, 255) else Color.argb(42, 17, 28, 34)
            val cutoutInactive = if (dark) Color.parseColor("#2A353B") else Color.parseColor("#DCE5EC")
            val glassStroke = Color.TRANSPARENT

            val dialogBg = if (blurOn) {
                Color.argb(if (dark) 182 else 208, if (dark) 18 else 242, if (dark) 26 else 246, if (dark) 31 else 250)
            } else {
                Color.parseColor(if (dark) "#F5172228" else "#F7F3F7FB")
            }
            val dialogStroke = if (dark) Color.parseColor("#2B414D") else Color.parseColor("#C7D5DF")
            val dialogChipBg = if (dark) Color.parseColor("#22333D") else Color.parseColor("#E1EAF0")

            return QsPalette(
                isDark = dark,
                panelBase = panelBase,
                panelAlpha = panelAlpha,
                accent = rawAccent,
                activeIcon = activeIcon,
                inactiveSurface = inactiveSurface,
                mediaSurface = mediaSurface,
                sliderTrack = sliderTrack,
                primaryText = primaryText,
                secondaryText = secondaryText,
                inactiveBadge = inactiveBadge,
                ripple = ripple,
                cutoutInactive = cutoutInactive,
                glassStroke = glassStroke,
                dialogBg = dialogBg,
                dialogStroke = dialogStroke,
                dialogChipBg = dialogChipBg
            )
        }
    }
}
