package com.axionqs.bento.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.axionqs.bento.config.ConfigStore
import com.axionqs.bento.config.QsConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Companion live customization app:
 * - Real-time BentoPreviewView pinned at top
 * - Every slider (size, width, height, length, border radius, gap, icon size, alpha)
 *   broadcasts live updates directly into SystemUI without rebooting!
 * - Built-in presets, JSON export/import, SystemUI diagnostics, Reset Safe Mode & Restart SystemUI.
 */
class MainActivity : Activity() {

    private lateinit var config: QsConfig
    private lateinit var preview: BentoPreviewView
    private lateinit var statusText: TextView
    private lateinit var controlsContainer: LinearLayout
    private val saveHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pendingSaveRunnable: Runnable? = null

    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Int): Int = (v * density).roundToInt()
    private fun dpF(v: Int): Float = v * density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        config = ConfigStore.loadConfig(this)
        syncConfigIfAppUpdated()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0C1418"))
            setOnApplyWindowInsetsListener { v, insets ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                }
                insets
            }
        }

        // Top Title Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(10))
        }
        val titleStack = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleStack.addView(TextView(this).apply {
            text = "Axion QS Bento"
            setTextColor(Color.parseColor("#F2F7FA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        })
        statusText = TextView(this).apply {
            setTextColor(Color.parseColor("#9BAEB8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        }
        titleStack.addView(statusText)
        topBar.addView(titleStack, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        topBar.addView(makeChipButton("Restart UI", "#22343E", "#F2F7FA") {
            restartSystemUi()
        })
        root.addView(topBar)

        // Preview Mode Bar: Full QS | Short QS | Expand
        val previewBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(14), dp(6))
        }
        lateinit var fullModeBtn: Button
        lateinit var qqsModeBtn: Button
        fun stylePreviewTabs(isQqs: Boolean) {
            fullModeBtn.background = GradientDrawable().apply {
                setColor(Color.parseColor(if (!isQqs) "#B7DEFA" else "#162026"))
                cornerRadius = dpF(999)
            }
            fullModeBtn.setTextColor(Color.parseColor(if (!isQqs) "#0E1A22" else "#9BAEB8"))
            qqsModeBtn.background = GradientDrawable().apply {
                setColor(Color.parseColor(if (isQqs) "#B7DEFA" else "#162026"))
                cornerRadius = dpF(999)
            }
            qqsModeBtn.setTextColor(Color.parseColor(if (isQqs) "#0E1A22" else "#9BAEB8"))
        }
        fullModeBtn = makeChipButton("Full QS", "#B7DEFA", "#0E1A22") {
            preview.previewQqs = false
            stylePreviewTabs(false)
        }
        qqsModeBtn = makeChipButton("Short QS", "#162026", "#9BAEB8") {
            preview.previewQqs = true
            stylePreviewTabs(true)
        }
        val expandBtn = makeChipButton("Expand ⤢", "#22343E", "#F2F7FA") {
            showExpandedPreviewDialog()
        }
        previewBar.addView(fullModeBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(6) })
        previewBar.addView(qqsModeBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(6) })
        previewBar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        previewBar.addView(expandBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)))
        root.addView(previewBar)

        // Scrollable full-height live preview card (zero clipped rows!)
        val previewScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0B1317"))
                cornerRadius = dpF(22)
                setStroke(dp(1), Color.parseColor("#243944"))
            }
            clipToOutline = true
        }
        preview = BentoPreviewView(this).apply {
            systemSpecs = readSystemTileSpecs()
            config = this@MainActivity.config
        }
        previewScroll.addView(
            preview,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )
        root.addView(
            previewScroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(305)).apply {
                leftMargin = dp(14)
                rightMargin = dp(14)
                bottomMargin = dp(8)
            }
        )

        // Prominent Edit Tiles & Layout CTA
        root.addView(
            makeChipButton("Edit Tiles & Layout  (1×1 · 2×1 · 1×2 · 2×2 · 4×1)", "#B7DEFA", "#0E1A22") {
                startActivity(Intent(this, TileEditorActivity::class.java))
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply {
                leftMargin = dp(14)
                rightMargin = dp(14)
                bottomMargin = dp(8)
            }
        )

        // Presets strip (preserves custom tile layout!)
        val presetScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(dp(14), dp(2), dp(14), dp(8))
        }
        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        QsConfig.presets.forEach { (name, presetCfg) ->
            presetRow.addView(
                makeChipButton(name, "#1A2830", "#B7DEFA") {
                    applyConfig(
                        presetCfg.copy(
                            enabled = config.enabled,
                            crashGuardEnabled = config.crashGuardEnabled,
                            forceBypass = config.forceBypass,
                            tileOrder = config.tileOrder,
                            showBentoQqs = config.showBentoQqs,
                            qqsTopPadding = config.qqsTopPadding,
                            qqsBottomGap = config.qqsBottomGap,
                            qqsShowIconRow = config.qqsShowIconRow,
                            qqsCollapseEmptySpace = config.qqsCollapseEmptySpace,
                            autoClearHeader = config.autoClearHeader,
                            extraTopOffset = config.extraTopOffset,
                            outerPaddingTop = config.outerPaddingTop,
                            outerPaddingBottom = config.outerPaddingBottom,
                            mediaStyle = config.mediaStyle,
                            mediaArtDim = config.mediaArtDim,
                            mediaShowSeekBar = config.mediaShowSeekBar,
                            mediaTrimLetterbox = config.mediaTrimLetterbox,
                            mediaPopupOnLongPress = config.mediaPopupOnLongPress,
                            sliderHaptics = config.sliderHaptics,
                            qsLayoutJson = config.qsLayoutJson,
                            qqsLayoutJson = config.qqsLayoutJson
                        ),
                        immediateSave = true
                    )
                    rebuildControls()
                    toast("Preset: $name (kept layout & prefs)")
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
            )
        }
        presetScroll.addView(presetRow)
        root.addView(presetScroll)

        // Scrollable controls
        val scroll = ScrollView(this)
        controlsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(4), dp(14), dp(28))
        }
        scroll.addView(controlsContainer)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        root.requestApplyInsets()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.decorView.windowInsetsController?.setSystemBarsAppearance(
                    0,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                )
            }
            @Suppress("DEPRECATION")
            run {
                window.statusBarColor = Color.parseColor("#0C1418")
                window.navigationBarColor = Color.parseColor("#0C1418")
            }
        }
        refreshStatus()
        rebuildControls()
    }

    override fun onResume() {
        super.onResume()
        val latest = ConfigStore.loadConfig(this)
        val specs = readSystemTileSpecs()
        if (latest != config || specs != preview.systemSpecs) {
            config = latest
            preview.systemSpecs = specs
            preview.config = latest
            rebuildControls()
        }
        refreshStatus()
    }

    override fun onPause() {
        super.onPause()
        pendingSaveRunnable?.let {
            saveHandler.removeCallbacks(it)
            pendingSaveRunnable = null
            ConfigStore.saveConfig(this, config, notifySystemUi = true, syncCommit = true)
        }
    }

    private fun readSystemTileSpecs(): List<String> {
        val raw = runCatching {
            Settings.Secure.getString(contentResolver, "sysui_qs_tiles")
        }.getOrNull().orEmpty()
        return raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    private fun showExpandedPreviewDialog() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0B1317"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val bigPreview = BentoPreviewView(this).apply {
            systemSpecs = preview.systemSpecs
            previewQqs = preview.previewQqs
            config = this@MainActivity.config
        }
        scroll.addView(
            bigPreview,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )
        AlertDialog.Builder(this)
            .setTitle(if (preview.previewQqs) "Full Short QS Preview" else "Full QS Panel Preview")
            .setView(scroll)
            .setPositiveButton("Edit Tiles") { _, _ ->
                startActivity(Intent(this, TileEditorActivity::class.java))
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun refreshStatus() {
        val (status, _, ts) = ConfigStore.getLastStatus(this)
        val time = if (ts > 0L) SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ts)) else ""
        val base = if (time.isNotEmpty()) "$status • $time" else status
        statusText.text = if (config.forceBypass) "STOCK BYPASS ON · $base" else base
        statusText.setTextColor(Color.parseColor(if (config.forceBypass) "#FFB4B4" else "#9BAEB8"))
    }

    private fun applyConfig(newCfg: QsConfig, immediateSave: Boolean = false) {
        config = newCfg
        preview.config = newCfg
        refreshStatus()
        pendingSaveRunnable?.let { saveHandler.removeCallbacks(it) }
        if (immediateSave) {
            pendingSaveRunnable = null
            ConfigStore.saveConfig(this, newCfg, notifySystemUi = true)
        } else {
            val task = Runnable {
                pendingSaveRunnable = null
                ConfigStore.saveConfig(this, config, notifySystemUi = true)
            }
            pendingSaveRunnable = task
            saveHandler.postDelayed(task, 35L)
        }
    }

    private fun rebuildControls() {
        controlsContainer.removeAllViews()

        // 1) Master & Safety
        addSection("General & Safety") { card ->
            addSwitch(card, "Enable Bento QS Panel", "Replace expanded QS with Bento layout", config.enabled) {
                applyConfig(config.copy(enabled = it))
            }
            addSwitch(card, "Crash-Loop Watchdog", "Auto-disable after 3 SystemUI restarts in 30s", config.crashGuardEnabled) {
                applyConfig(config.copy(crashGuardEnabled = it))
            }
            addSwitch(card, "Force Stock QS Bypass", "Temporarily show PixelOS stock Compose QS", config.forceBypass) {
                applyConfig(config.copy(forceBypass = it))
            }
            val btnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }
            btnRow.addView(makeChipButton("Reset Safe Mode", "#243740", "#B7DEFA") {
                sendBroadcast(Intent(QsConfig.ACTION_RESET_SAFE_MODE).setPackage("com.android.systemui"))
                toast("Sent Safe Mode reset")
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
            btnRow.addView(makeChipButton("Diagnostics", "#243740", "#F2F7FA") {
                showDiagnosticsDialog()
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
            card.addView(btnRow)
        }

        // 2) Single-Swipe Notification Shade (QQS)
        addSection("Single-Swipe Shade (QQS)") { card ->
            addSwitch(card, "Customize Single-Swipe QQS", "Media Card (left) + Wi-Fi / BT pills (right)", config.showBentoQqs) {
                applyConfig(config.copy(showBentoQqs = it))
            }
            addSwitch(card, "Collapse Empty Space", "Pull notifications up below QQS bar", config.qqsCollapseEmptySpace) {
                applyConfig(config.copy(qqsCollapseEmptySpace = it))
            }
            addSlider(card, "QQS Notification Gap", config.qqsBottomGap, 0, 48, "dp") {
                applyConfig(config.copy(qqsBottomGap = it))
            }
            addSwitch(card, "Add Extra 4-Icon Row in QQS", "Optional quick circular tiles under Media + Wi-Fi/BT", config.qqsShowIconRow) {
                applyConfig(config.copy(qqsShowIconRow = it))
            }
            addSlider(card, "QQS Tile Height (extra row)", config.qqsTileHeight, 48, 84, "dp") {
                applyConfig(config.copy(qqsTileHeight = it))
            }
            addSlider(card, "QQS Top Padding", config.qqsTopPadding, 24, 96, "dp") {
                applyConfig(config.copy(qqsTopPadding = it))
            }
        }

        // 3) Grid & Panel
        addSection("Grid & Panel Spacing") { card ->
            addSwitch(card, "Auto-Clear Top Header Overlap", "Automatically push below clock/carrier bar", config.autoClearHeader) {
                applyConfig(config.copy(autoClearHeader = it))
            }
            addSlider(card, "Extra Top Offset", config.extraTopOffset, 0, 48, "dp") {
                applyConfig(config.copy(extraTopOffset = it))
            }
            addSlider(card, "Fallback Top Padding", config.outerPaddingTop, 20, 160, "dp") {
                applyConfig(config.copy(outerPaddingTop = it))
            }
            addSlider(card, "Columns", config.columns, 3, 5, "") {
                applyConfig(config.copy(columns = it))
            }
            addSlider(card, "Outer Padding (Left/Right)", config.outerPaddingH, 6, 32, "dp") {
                applyConfig(config.copy(outerPaddingH = it))
            }
            addSlider(card, "Horizontal Gap", config.gapH, 4, 24, "dp") {
                applyConfig(config.copy(gapH = it))
            }
            addSlider(card, "Vertical Gap", config.gapV, 4, 24, "dp") {
                applyConfig(config.copy(gapV = it))
            }
            addSwitch(card, "Translucent Glass Backdrop", "Let PixelOS 17 live blurred wallpaper shine through (caps tint ≤90)", config.panelTranslucentMode) {
                applyConfig(config.copy(panelTranslucentMode = it), immediateSave = true)
            }
            addSlider(card, "Background Tint Alpha (0 = Clear)", config.panelTintAlpha, 0, 255, "") {
                applyConfig(config.copy(panelTintAlpha = it))
            }
            addSlider(card, "Bottom Icon Tile Rows (default)", config.maxIconTileRows, 1, 6, "") {
                applyConfig(config.copy(maxIconTileRows = it))
            }
        }

        // 3) Header
        addSection("Header Row") { card ->
            addSwitch(card, "Show Header", "Edit / Settings / More circular buttons", config.showHeader) {
                applyConfig(config.copy(showHeader = it))
            }
            addSwitch(card, "Show Date Label", "Off by default (avoids duplicate PixelOS header date)", config.showHeaderDate) {
                applyConfig(config.copy(showHeaderDate = it))
            }
            addSlider(card, "Date Font Size", config.headerDateSize, 12, 24, "sp") {
                applyConfig(config.copy(headerDateSize = it))
            }
            addSlider(card, "Button Size", config.headerBtnSize, 28, 52, "dp") {
                applyConfig(config.copy(headerBtnSize = it))
            }
            addSlider(card, "Button Border Radius (38+ = Circle)", config.headerBtnRadius.coerceAtMost(40), 0, 40, "dp", circleAt = 38) {
                applyConfig(config.copy(headerBtnRadius = if (it >= 38) 999 else it))
            }
            addSlider(card, "Header Bottom Gap", config.headerBottomGap, 4, 36, "dp") {
                applyConfig(config.copy(headerBottomGap = it))
            }
        }

        // 4) 2x2 Media Card
        addSection("Media Card (2×2)") { card ->
            addSwitch(card, "Show Media Card", "Live album art & transport controls", config.showMediaCard) {
                applyConfig(config.copy(showMediaCard = it))
            }
            card.addView(TextView(this).apply {
                text = "Player Style (tap to preview live)"
                setTextColor(Color.parseColor("#E6EFF3"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(0, dp(8), 0, dp(6))
            })
            val styleScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, 0, 0, dp(6))
            }
            val styleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val styleButtons = mutableListOf<Button>()
            fun updateStyleButtons(activeIdx: Int) {
                styleButtons.forEachIndexed { idx, btn ->
                    val sel = idx == activeIdx
                    btn.background = GradientDrawable().apply {
                        setColor(Color.parseColor(if (sel) "#B7DEFA" else "#203038"))
                        cornerRadius = dpF(999)
                    }
                    btn.setTextColor(Color.parseColor(if (sel) "#0E1A22" else "#DCEBF2"))
                }
            }
            QsConfig.mediaStyleNames.forEachIndexed { idx, name ->
                val btn = makeChipButton(name, if (idx == config.mediaStyle) "#B7DEFA" else "#203038", if (idx == config.mediaStyle) "#0E1A22" else "#DCEBF2") {
                    applyConfig(config.copy(mediaStyle = idx), immediateSave = true)
                    updateStyleButtons(idx)
                }
                BentoMotion.attachSpringPress(btn, 0.92f, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
                styleButtons.add(btn)
                styleRow.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply {
                    marginEnd = dp(8)
                })
            }
            styleScroll.addView(styleRow)
            card.addView(styleScroll)

            addSwitch(card, "Auto-Crop Black Bars", "Trim YouTube / Music letterbox bars automatically", config.mediaTrimLetterbox) {
                applyConfig(config.copy(mediaTrimLetterbox = it))
            }
            addSwitch(card, "Show Seek Bar & Timing", "Turn off for a cleaner, taller thumbnail view", config.mediaShowSeekBar) {
                applyConfig(config.copy(mediaShowSeekBar = it))
            }
            addSwitch(card, "Popup on Long-Press", "ON: long-press opens expanded popup (tap opens app). OFF: tap opens popup (Axion 2.9)", config.mediaPopupOnLongPress) {
                applyConfig(config.copy(mediaPopupOnLongPress = it))
            }
            addSlider(card, "Artwork Dim / Scrim", config.mediaArtDim, 0, 90, "%") {
                applyConfig(config.copy(mediaArtDim = it))
            }
            addSlider(card, "Card Height", config.mediaHeight, 120, 240, "dp") {
                applyConfig(config.copy(mediaHeight = it))
            }
            addSlider(card, "Border Radius", config.mediaRadius, 0, 64, "dp") {
                applyConfig(config.copy(mediaRadius = it))
            }
            addSlider(card, "Inner Padding", config.mediaPadding, 8, 28, "dp") {
                applyConfig(config.copy(mediaPadding = it))
            }
            addSlider(card, "Surface Alpha", config.mediaBgAlpha, 60, 255, "") {
                applyConfig(config.copy(mediaBgAlpha = it))
            }
        }

        // 5) 2x1 Connectivity Pills
        addSection("Connectivity Pills (2×1)") { card ->
            addSlider(card, "Pill Height", config.pillHeight, 56, 110, "dp") {
                applyConfig(config.copy(pillHeight = it))
            }
            addSlider(card, "Pill Border Radius (56+ = Pill)", config.pillRadius.coerceAtMost(60), 0, 60, "dp", circleAt = 56) {
                applyConfig(config.copy(pillRadius = if (it >= 56) 999 else it))
            }
            addSlider(card, "Icon Badge Size", config.pillBadgeSize, 32, 64, "dp") {
                applyConfig(config.copy(pillBadgeSize = it))
            }
            addSlider(card, "Icon Size", config.pillIconSize, 14, 30, "dp") {
                applyConfig(config.copy(pillIconSize = it))
            }
            addSlider(card, "Title Font Size", config.pillTitleSize, 11, 18, "sp") {
                applyConfig(config.copy(pillTitleSize = it))
            }
            addSlider(card, "Subtitle Font Size", config.pillSubtitleSize, 9, 15, "sp") {
                applyConfig(config.copy(pillSubtitleSize = it))
            }
            addSwitch(card, "Show Subtitle", "SSID / status under pill title", config.pillShowSubtitle) {
                applyConfig(config.copy(pillShowSubtitle = it))
            }
        }

        // 6) 1x2 Vertical Sliders
        addSection("Vertical Sliders (Volume & Brightness)") { card ->
            addSwitch(card, "Show Vertical Sliders", "Two capsule sliders beside 2×2 tiles", config.showVerticalSliders) {
                applyConfig(config.copy(showVerticalSliders = it))
            }
            card.addView(TextView(this).apply {
                text = "Slider Style"
                setTextColor(Color.parseColor("#E6EFF3"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(0, dp(8), 0, dp(6))
            })
            val slStyleRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, dp(6))
            }
            val slStyleBtns = mutableListOf<Button>()
            fun updateSlBtns(activeIdx: Int) {
                slStyleBtns.forEachIndexed { idx, btn ->
                    val sel = idx == activeIdx
                    btn.background = GradientDrawable().apply {
                        setColor(Color.parseColor(if (sel) "#B7DEFA" else "#203038"))
                        cornerRadius = dpF(999)
                    }
                    btn.setTextColor(Color.parseColor(if (sel) "#0E1A22" else "#DCEBF2"))
                }
            }
            QsConfig.sliderStyleNames.forEachIndexed { idx, name ->
                val btn = makeChipButton(name, if (idx == config.sliderStyle) "#B7DEFA" else "#203038", if (idx == config.sliderStyle) "#0E1A22" else "#DCEBF2") {
                    applyConfig(config.copy(sliderStyle = idx), immediateSave = true)
                    updateSlBtns(idx)
                }
                BentoMotion.attachSpringPress(btn, 0.92f, { config.sliderHaptics }, BentoMotion.HapticKind.TICK)
                slStyleBtns.add(btn)
                slStyleRow.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(8) })
            }
            card.addView(slStyleRow)
            addSlider(card, "Slider Width", config.sliderWidthPercent, 55, 100, "%") {
                applyConfig(config.copy(sliderWidthPercent = it))
            }
            addSlider(card, "Slider Length (Height)", config.sliderHeight, 120, 260, "dp") {
                applyConfig(config.copy(sliderHeight = it))
            }
            addSlider(card, "Border Radius (56+ = Capsule)", config.sliderRadius.coerceAtMost(60), 0, 60, "dp", circleAt = 56) {
                applyConfig(config.copy(sliderRadius = if (it >= 56) 999 else it))
            }
            addSlider(card, "Icon Size", config.sliderIconSize, 14, 32, "dp") {
                applyConfig(config.copy(sliderIconSize = it))
            }
            addSlider(card, "Track Alpha", config.sliderTrackAlpha, 60, 255, "") {
                applyConfig(config.copy(sliderTrackAlpha = it))
            }
            addSwitch(card, "Haptic & Motion Feedback", "Crisp clicks on tiles, pills, media buttons & sliders", config.sliderHaptics) {
                applyConfig(config.copy(sliderHaptics = it))
            }
            addSwitch(card, "Axion 2.8 Area Press Physics", "Scale 0.92 on icons up to 0.98 on large cards", config.areaPressScale) {
                applyConfig(config.copy(areaPressScale = it))
            }
        }

        // 7) 1x1 Icon Tiles
        addSection("Icon Tiles (1×1)") { card ->
            addSwitch(card, "Lock 1:1 Perfect Circles", "Match tile height to column width", config.tileSquareLock) {
                applyConfig(config.copy(tileSquareLock = it))
            }
            addSlider(card, "Tile Height (when unlocked)", config.tileHeight, 56, 112, "dp") {
                applyConfig(config.copy(tileHeight = it))
            }
            addSlider(card, "Tile Width Scale", config.tileWidthPercent, 65, 100, "%") {
                applyConfig(config.copy(tileWidthPercent = it))
            }
            addSlider(card, "Border Radius (56+ = Circle)", config.tileRadius.coerceAtMost(60), 0, 60, "dp", circleAt = 56) {
                applyConfig(config.copy(tileRadius = if (it >= 56) 999 else it))
            }
            addSlider(card, "Icon Size", config.tileIconSize, 14, 32, "dp") {
                applyConfig(config.copy(tileIconSize = it))
            }
            addSlider(card, "Inactive Surface Alpha", config.tileBgAlpha, 60, 255, "") {
                applyConfig(config.copy(tileBgAlpha = it))
            }
            addSwitch(card, "Show Labels Inside Tiles", "Optional compact label below icon", config.tileShowLabel) {
                applyConfig(config.copy(tileShowLabel = it))
            }
        }

        // 8) Colors & Backup
        addSection("Colors & JSON Backup") { card ->
            addSwitch(card, "Use Dynamic Monet Accent", "Follow PixelOS wallpaper palette", config.useMonetAccent) {
                applyConfig(config.copy(useMonetAccent = it))
            }
            addSwitch(card, "Axion 2.8 Adaptive Glass Tint", "lStar 6/98 @ ~50% when blur ON, accent2 fallback when blur OFF", config.useAxionGlassTint) {
                applyConfig(config.copy(useAxionGlassTint = it))
            }
            addHexRow(card, "Accent Color", config.accentColor) {
                applyConfig(config.copy(accentColor = it))
            }
            addHexRow(card, "Active Icon Color", config.activeIconColor) {
                applyConfig(config.copy(activeIconColor = it))
            }
            addHexRow(card, "Inactive Surface", config.inactiveSurfaceColor) {
                applyConfig(config.copy(inactiveSurfaceColor = it))
            }
            addHexRow(card, "Slider Track", config.sliderTrackColor) {
                applyConfig(config.copy(sliderTrackColor = it))
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            row.addView(makeChipButton("Export JSON", "#243740", "#B7DEFA") {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Axion QS Bento Config", config.toJson()))
                toast("Copied JSON config to clipboard")
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
            row.addView(makeChipButton("Import JSON", "#243740", "#F2F7FA") {
                showImportDialog()
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
            card.addView(row)
        }
    }

    private fun addSection(title: String, builder: (LinearLayout) -> Unit) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#162026"))
                cornerRadius = dpF(18)
            }
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        card.addView(TextView(this).apply {
            text = title
            setTextColor(Color.parseColor("#B7DEFA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(0, 0, 0, dp(8))
        })
        builder(card)
        controlsContainer.addView(
            card,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        )
    }

    private fun addSwitch(
        parent: LinearLayout,
        label: String,
        subtitle: String,
        checked: Boolean,
        onToggle: (Boolean) -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = label
            setTextColor(Color.parseColor("#F2F7FA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        })
        texts.addView(TextView(this).apply {
            text = subtitle
            setTextColor(Color.parseColor("#8FA3AD"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        })
        val sw = Switch(this).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
        }
        row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(sw)
        parent.addView(row)
    }

    private fun addSlider(
        parent: LinearLayout,
        label: String,
        current: Int,
        min: Int,
        max: Int,
        unit: String,
        circleAt: Int = -1,
        onChange: (Int) -> Unit
    ) {
        fun formatVal(v: Int): String =
            if (circleAt > 0 && v >= circleAt) "Circle" else "$v$unit"

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, dp(2))
        }
        header.addView(TextView(this).apply {
            text = label
            setTextColor(Color.parseColor("#E6EFF3"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val valueTv = TextView(this).apply {
            text = formatVal(current)
            setTextColor(Color.parseColor("#B7DEFA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        }
        header.addView(valueTv)
        parent.addView(header)

        val sb = SeekBar(this).apply {
            this.max = (max - min).coerceAtLeast(1)
            progress = (current - min).coerceIn(0, this.max)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = min + p
                    valueTv.text = formatVal(v)
                    if (fromUser) onChange(v)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        parent.addView(sb)
    }

    private fun addHexRow(parent: LinearLayout, label: String, hex: String, onSave: (String) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        row.addView(TextView(this).apply {
            text = label
            setTextColor(Color.parseColor("#E6EFF3"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val swatch = View(this).apply {
            background = GradientDrawable().apply {
                setColor(QsConfig.parseColorSafe(hex, Color.parseColor("#B7DEFA")))
                cornerRadius = dpF(8)
            }
        }
        row.addView(swatch, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(8) })
        row.addView(makeChipButton(hex, "#22343E", "#F2F7FA") {
            val input = EditText(this).apply {
                setText(hex)
                inputType = InputType.TYPE_CLASS_TEXT
            }
            AlertDialog.Builder(this)
                .setTitle(label)
                .setMessage("Enter hex color (e.g. #B7DEFA)")
                .setView(input)
                .setPositiveButton("Apply") { _, _ ->
                    val next = input.text.toString().trim()
                    if (runCatching { Color.parseColor(next) }.isSuccess) {
                        onSave(next)
                        rebuildControls()
                    } else {
                        toast("Invalid hex color")
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        })
        parent.addView(row)
    }

    private fun makeChipButton(label: String, bgHex: String, textHex: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.parseColor(textHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            minHeight = dp(34)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dpF(999)
            }
            setOnClickListener { onClick() }
        }

    private fun showDiagnosticsDialog() {
        val (status, diag, _) = ConfigStore.getLastStatus(this)
        val fullReport = "$status\n\n$diag"
        val scroll = ScrollView(this).apply { setPadding(dp(18), dp(10), dp(18), dp(6)) }
        scroll.addView(TextView(this).apply {
            text = fullReport
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(Color.parseColor("#DCEBF2"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextIsSelectable(true)
        })
        AlertDialog.Builder(this)
            .setTitle("SystemUI Hook Diagnostics")
            .setView(scroll)
            .setPositiveButton("Copy") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Axion QS Diagnostics", fullReport))
                toast("Diagnostics copied")
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showImportDialog() {
        val input = EditText(this).apply {
            hint = "{\"columns\":4,...}"
            minLines = 4
        }
        AlertDialog.Builder(this)
            .setTitle("Import JSON Preset")
            .setView(input)
            .setPositiveButton("Import") { _, _ ->
                val imported = QsConfig.fromJsonOrNull(input.text.toString())
                if (imported == null) {
                    toast("Invalid JSON config — nothing changed")
                } else {
                    applyConfig(imported, immediateSave = true)
                    rebuildControls()
                    toast("Imported preset")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun restartSystemUi() {
        toast("Restarting SystemUI...")
        Thread {
            val result = runCatching {
                val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "killall com.android.systemui"))
                val code = p.waitFor()
                p.destroy()
                if (code == 0) "SystemUI restarting..." else "Root command failed (code $code)"
            }.getOrElse {
                "Grant root permission to restart SystemUI from app"
            }
            runOnUiThread {
                if (!isFinishing && !isDestroyed) toast(result)
            }
        }.start()
    }

    private fun syncConfigIfAppUpdated() {
        runCatching {
            val prefs = getSharedPreferences("axion_qs_app_state", Context.MODE_PRIVATE)
            val pi = packageManager.getPackageInfo(packageName, 0)
            val currentVer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pi.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pi.versionCode.toLong()
            }
            val lastVer = prefs.getLong("last_synced_version_code", -1L)
            if (currentVer != lastVer) {
                ConfigStore.saveConfig(this, config, notifySystemUi = true, syncCommit = true)
                prefs.edit().putLong("last_synced_version_code", currentVer).apply()
            }
        }
    }

    private fun toast(msg: String) =
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
