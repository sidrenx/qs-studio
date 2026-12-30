package com.axionqs.bento.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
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
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.axionqs.bento.BuildConfig
import com.axionqs.bento.config.ConfigStore
import com.axionqs.bento.config.QsConfig
import com.axionqs.bento.update.AppUpdater
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Companion customization app redesigned with clear UI/UX structure:
 * - Adaptive Light / Dark / Auto theme honoring system night mode & user Theme Mode
 * - Responsive Portrait (pinned top preview) & Landscape (side-by-side split pane)
 * - 4 focused bottom-nav tabs: Home | Glass & Style | Layout | Shade & Tools
 * - Live Transparency Intensity control (0-100%) + Portrait/Landscape preview toggle
 */
class MainActivity : Activity() {

    private data class UiTokens(
        val isDark: Boolean,
        val bgRoot: Int,
        val bgCard: Int,
        val bgElevated: Int,
        val bgNav: Int,
        val stroke: Int,
        val accent: Int,
        val accentInk: Int,
        val textPrimary: Int,
        val textSecondary: Int,
        val statusOkBg: Int,
        val statusWarnBg: Int,
        val statusWarnText: Int
    )

    private lateinit var config: QsConfig
    private lateinit var rootContainer: LinearLayout
    private lateinit var preview: BentoPreviewView
    private lateinit var statusText: TextView
    private lateinit var controlsScroll: ScrollView
    private lateinit var controlsContainer: LinearLayout
    private val navButtons = mutableListOf<Button>()

    private var activeTab = 0 // 0=Home, 1=Style, 2=Layout, 3=Shade & Tools
    private var previewQqs = false
    private var previewLandscape = false
    private var lastIsDark = true
    private var lastIsLandscape = false
    private var pendingUpdateInfo: AppUpdater.UpdateInfo? = null
    private var updatePromptShown = false
    private var checkingUpdate = false

    private val saveHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pendingSaveRunnable: Runnable? = null

    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Int): Int = (v * density).roundToInt()
    private fun dpF(v: Int): Float = v * density

    private fun ui(): UiTokens {
        val dark = config.isDarkResolved(this)
        return if (dark) {
            UiTokens(
                isDark = true,
                bgRoot = Color.parseColor("#0B1216"),
                bgCard = Color.parseColor("#141E24"),
                bgElevated = Color.parseColor("#1E2C34"),
                bgNav = Color.parseColor("#10191F"),
                stroke = Color.parseColor("#253742"),
                accent = Color.parseColor("#B7DEFA"),
                accentInk = Color.parseColor("#0D1920"),
                textPrimary = Color.parseColor("#F1F6FA"),
                textSecondary = Color.parseColor("#92A8B4"),
                statusOkBg = Color.parseColor("#16302A"),
                statusWarnBg = Color.parseColor("#3B2224"),
                statusWarnText = Color.parseColor("#FFB4B4")
            )
        } else {
            UiTokens(
                isDark = false,
                bgRoot = Color.parseColor("#EEF3F8"),
                bgCard = Color.parseColor("#FFFFFF"),
                bgElevated = Color.parseColor("#E3ECF3"),
                bgNav = Color.parseColor("#F8FBFD"),
                stroke = Color.parseColor("#CFDCE6"),
                accent = Color.parseColor("#1B6EA5"),
                accentInk = Color.WHITE,
                textPrimary = Color.parseColor("#101C23"),
                textSecondary = Color.parseColor("#526874"),
                statusOkBg = Color.parseColor("#D9F1E8"),
                statusWarnBg = Color.parseColor("#FBE2E2"),
                statusWarnText = Color.parseColor("#9E2B2B")
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        config = ConfigStore.loadConfig(this)
        syncConfigIfAppUpdated()
        AppUpdater.cleanupStaleApk(this)
        buildShell()
        if (AppUpdater.shouldAutoCheckNow(this)) {
            runUpdateCheck(manual = false)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val curLand = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        val curDark = config.isDarkResolved(this)
        if (curLand != lastIsLandscape || curDark != lastIsDark) {
            buildShell()
        }
    }

    private fun isLandscape(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
            resources.displayMetrics.widthPixels > resources.displayMetrics.heightPixels

    private fun buildShell() {
        val t = ui()
        lastIsDark = t.isDark
        lastIsLandscape = isLandscape()
        navButtons.clear()

        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(t.bgRoot)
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

        // Top Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(if (lastIsLandscape) 8 else 12), dp(16), dp(8))
        }
        val titleStack = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleStack.addView(TextView(this).apply {
            text = "Axion QS Bento"
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (lastIsLandscape) 17f else 20f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        statusText = TextView(this).apply {
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        }
        titleStack.addView(statusText)
        topBar.addView(titleStack, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        topBar.addView(makeChipButton("Edit Tiles", t.accent, t.accentInk) {
            startActivity(Intent(this, TileEditorActivity::class.java))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)).apply { marginEnd = dp(6) })

        topBar.addView(makeChipButton("Restart UI", t.bgElevated, t.textPrimary) {
            restartSystemUi()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)))
        rootContainer.addView(topBar)

        // Preview pane (reused cleanly for portrait top or landscape left split)
        val previewPane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(if (lastIsLandscape) 6 else 12), dp(if (lastIsLandscape) 8 else 6))
        }

        val previewBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(6))
        }
        lateinit var fullModeBtn: Button
        lateinit var qqsModeBtn: Button
        lateinit var orientBtn: Button
        fun stylePreviewTabs() {
            fullModeBtn.background = rounded(if (!previewQqs) t.accent else t.bgElevated, 999)
            fullModeBtn.setTextColor(if (!previewQqs) t.accentInk else t.textSecondary)
            qqsModeBtn.background = rounded(if (previewQqs) t.accent else t.bgElevated, 999)
            qqsModeBtn.setTextColor(if (previewQqs) t.accentInk else t.textSecondary)
            orientBtn.text = if (previewLandscape) "Land" else "Port"
            orientBtn.background = rounded(if (previewLandscape) t.accent else t.bgElevated, 999)
            orientBtn.setTextColor(if (previewLandscape) t.accentInk else t.textSecondary)
        }
        fullModeBtn = makeChipButton("Full QS", t.accent, t.accentInk) {
            previewQqs = false; preview.previewQqs = false; stylePreviewTabs()
        }
        qqsModeBtn = makeChipButton("Short QS", t.bgElevated, t.textSecondary) {
            previewQqs = true; preview.previewQqs = true; stylePreviewTabs()
        }
        orientBtn = makeChipButton("Port", t.bgElevated, t.textSecondary) {
            previewLandscape = !previewLandscape
            preview.previewLandscape = previewLandscape
            stylePreviewTabs()
        }
        val expandBtn = makeChipButton("⤢", t.bgElevated, t.textPrimary) {
            showExpandedPreviewDialog()
        }
        previewBar.addView(fullModeBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)).apply { marginEnd = dp(5) })
        previewBar.addView(qqsModeBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)).apply { marginEnd = dp(5) })
        previewBar.addView(orientBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)).apply { marginEnd = dp(5) })
        previewBar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        previewBar.addView(expandBtn, LinearLayout.LayoutParams(dp(34), dp(28)))
        previewPane.addView(previewBar)

        val previewScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
            background = GradientDrawable().apply {
                setColor(if (t.isDark) Color.parseColor("#0A1115") else Color.parseColor("#DCE6EF"))
                cornerRadius = dpF(20)
                setStroke(dp(1), t.stroke)
            }
            clipToOutline = true
        }
        preview = BentoPreviewView(this).apply {
            systemSpecs = readSystemTileSpecs()
            this.previewQqs = this@MainActivity.previewQqs
            this.previewLandscape = this@MainActivity.previewLandscape
            config = this@MainActivity.config
        }
        previewScroll.addView(
            preview,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )
        previewPane.addView(
            previewScroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                if (lastIsLandscape) 0 else dp(235),
                if (lastIsLandscape) 1f else 0f
            )
        )
        stylePreviewTabs()

        // Tabbed Controls Scroll
        controlsScroll = ScrollView(this).apply { isVerticalScrollBarEnabled = true }
        controlsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(if (lastIsLandscape) 6 else 12), dp(2), dp(12), dp(18))
        }
        controlsScroll.addView(controlsContainer)

        if (lastIsLandscape) {
            val split = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            split.addView(previewPane, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.46f))
            split.addView(controlsScroll, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.54f))
            rootContainer.addView(split, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            rootContainer.addView(previewPane, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            rootContainer.addView(controlsScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }

        // Bottom Navigation Bar
        val navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(t.bgNav)
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        val tabNames = listOf("Home", "Glass", "Layout", "Shade")
        tabNames.forEachIndexed { idx, label ->
            val btn = Button(this).apply {
                text = label
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(8), dp(4), dp(8), dp(4))
                minHeight = dp(36)
                setOnClickListener {
                    if (activeTab != idx) {
                        activeTab = idx
                        updateNavBarStyle()
                        rebuildControls()
                        controlsScroll.scrollTo(0, 0)
                    }
                }
            }
            navButtons.add(btn)
            navBar.addView(btn, LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                if (idx < tabNames.lastIndex) marginEnd = dp(4)
            })
        }
        val navDivider = View(this).apply { setBackgroundColor(t.stroke) }
        rootContainer.addView(navDivider, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)))
        rootContainer.addView(navBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        setContentView(rootContainer)
        rootContainer.requestApplyInsets()
        applySystemBarAppearance(t)
        updateNavBarStyle()
        refreshStatus()
        rebuildControls()
    }

    private fun applySystemBarAppearance(t: UiTokens) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val flags = if (t.isDark) 0 else {
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                }
                window.decorView.windowInsetsController?.setSystemBarsAppearance(
                    flags,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                )
            }
            @Suppress("DEPRECATION")
            run {
                window.statusBarColor = t.bgRoot
                window.navigationBarColor = t.bgNav
            }
        }
    }

    private fun updateNavBarStyle() {
        val t = ui()
        navButtons.forEachIndexed { idx, btn ->
            val sel = idx == activeTab
            btn.background = rounded(if (sel) t.accent else Color.TRANSPARENT, 999)
            btn.setTextColor(if (sel) t.accentInk else t.textSecondary)
            btn.typeface = if (sel) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
        }
    }

    override fun onResume() {
        super.onResume()
        val latest = ConfigStore.loadConfig(this)
        val specs = readSystemTileSpecs()
        if (latest.isDarkResolved(this) != lastIsDark) {
            config = latest
            buildShell()
            return
        }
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
        val t = ui()
        val scroll = ScrollView(this).apply {
            setBackgroundColor(if (t.isDark) Color.parseColor("#0A1115") else Color.parseColor("#DCE6EF"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val bigPreview = BentoPreviewView(this).apply {
            systemSpecs = preview.systemSpecs
            this.previewQqs = this@MainActivity.previewQqs
            this.previewLandscape = this@MainActivity.previewLandscape
            config = this@MainActivity.config
        }
        scroll.addView(
            bigPreview,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )
        val label = buildString {
            append(if (previewQqs) "Short QS" else "Full QS")
            append(if (previewLandscape) " · Landscape" else " · Portrait")
            append(" Preview")
        }
        AlertDialog.Builder(this)
            .setTitle(label)
            .setView(scroll)
            .setPositiveButton("Edit Tiles") { _, _ ->
                startActivity(Intent(this, TileEditorActivity::class.java))
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun refreshStatus() {
        val t = ui()
        val (status, _, ts) = ConfigStore.getLastStatus(this)
        val time = if (ts > 0L) SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ts)) else ""
        val base = if (time.isNotEmpty()) "$status • $time" else status
        statusText.text = if (config.forceBypass) "STOCK BYPASS ON · $base" else base
        statusText.setTextColor(if (config.forceBypass) t.statusWarnText else t.textSecondary)
    }

    private fun applyConfig(newCfg: QsConfig, immediateSave: Boolean = false, rebuildThemeIfChanged: Boolean = false) {
        val oldDark = lastIsDark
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
        if (rebuildThemeIfChanged && newCfg.isDarkResolved(this) != oldDark) {
            buildShell()
        }
    }

    private fun rebuildControls() {
        controlsContainer.removeAllViews()
        when (activeTab) {
            0 -> buildHomeTab()
            1 -> buildGlassStyleTab()
            2 -> buildLayoutTab()
            else -> buildShadeToolsTab()
        }
    }

    // ---- TAB 0: HOME ----
    private fun buildHomeTab() {
        val t = ui()
        pendingUpdateInfo?.let { info ->
            addSection("Update Available · ${info.tagName}") { card ->
                val sz = AppUpdater.formatBytes(info.sizeBytes)
                addLabel(
                    card,
                    "New version ready: v${BuildConfig.VERSION_NAME} → ${info.tagName}" + if (sz.isNotEmpty()) " ($sz)" else "",
                    t,
                    isSubtitle = true
                )
                val btnRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(8), 0, 0)
                }
                btnRow.addView(
                    makeChipButton("Download & Install", t.accent, t.accentInk) {
                        showUpdateDialog(info)
                    },
                    LinearLayout.LayoutParams(0, dp(36), 1.4f).apply { marginEnd = dp(6) }
                )
                btnRow.addView(
                    makeChipButton("Later", t.bgElevated, t.textPrimary) {
                        pendingUpdateInfo = null
                        rebuildControls()
                    },
                    LinearLayout.LayoutParams(0, dp(36), 0.6f)
                )
                card.addView(btnRow)
            }
        }
        addSection("Quick Controls") { card ->
            addSwitch(card, "Enable Bento QS Panel", "Replace expanded QS with Axion Bento grid", config.enabled) {
                applyConfig(config.copy(enabled = it), immediateSave = true)
            }
            addDivider(card, t)
            addLabel(card, "Theme Mode (Light / Dark)", t)
            addSegmentedRow(card, QsConfig.themeModeNames, config.themeMode, t) { idx ->
                applyConfig(config.copy(themeMode = idx), immediateSave = true, rebuildThemeIfChanged = true)
            }
            addDivider(card, t)
            addLabel(card, "Transparency Intensity (${config.transparencyIntensity}%)", t)
            addTransparencyRow(card, t)
        }

        addSection("Presets") { card ->
            addLabel(card, "Applies style & spacing while keeping your custom tile layout", t, isSubtitle = true)
            val presetScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, dp(8), 0, dp(2))
            }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            QsConfig.presets.forEach { (name, presetCfg) ->
                val isSelected = config.sliderStyle == presetCfg.sliderStyle &&
                    config.panelTranslucentMode == presetCfg.panelTranslucentMode &&
                    config.transparencyIntensity == presetCfg.transparencyIntensity &&
                    config.themeMode == presetCfg.themeMode &&
                    config.gapH == presetCfg.gapH
                row.addView(
                    makeChipButton(name, if (isSelected) t.accent else t.bgElevated, if (isSelected) t.accentInk else t.textPrimary) {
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
                                mediaPlayBtnIconSize = config.mediaPlayBtnIconSize,
                                mediaPlayBtnWidth = config.mediaPlayBtnWidth,
                                mediaPlayBtnHeight = config.mediaPlayBtnHeight,
                                mediaPlayBtnRadius = config.mediaPlayBtnRadius,
                                mediaPlayBtnBorderWidth = config.mediaPlayBtnBorderWidth,
                                mediaPlayBtnBorderAlpha = config.mediaPlayBtnBorderAlpha,
                                mediaPlayBtnBorderColor = config.mediaPlayBtnBorderColor,
                                mediaPlayBtnPos = config.mediaPlayBtnPos,
                                mediaPlayBtnOffsetX = config.mediaPlayBtnOffsetX,
                                mediaPlayBtnOffsetY = config.mediaPlayBtnOffsetY,
                                qsRowsPerPage = config.qsRowsPerPage,
                                qsHorizontalPaging = config.qsHorizontalPaging,
                                accidentalTouchGuard = config.accidentalTouchGuard,
                                landscapeSplitShade = config.landscapeSplitShade,
                                customTorchDialog = config.customTorchDialog,
                                torchIntensityPercent = config.torchIntensityPercent,
                                sliderHaptics = config.sliderHaptics,
                                qsLayoutJson = config.qsLayoutJson,
                                qqsLayoutJson = config.qqsLayoutJson
                            ),
                            immediateSave = true,
                            rebuildThemeIfChanged = true
                        )
                        rebuildControls()
                        toast("Preset applied: $name")
                    },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(8) }
                )
            }
            presetScroll.addView(row)
            card.addView(presetScroll)
        }

        addSection("Customize Grid") { card ->
            card.addView(
                makeChipButton("Edit Tiles & Layout  (1×1 · 2×1 · 1×2 · 2×2 · 4×1)", t.accent, t.accentInk) {
                    startActivity(Intent(this, TileEditorActivity::class.java))
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply { bottomMargin = dp(8) }
            )
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(makeChipButton("Diagnostics", t.bgElevated, t.textPrimary) {
                showDiagnosticsDialog()
            }, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(6) })
            row.addView(makeChipButton("Reset Safe Mode", t.bgElevated, t.textPrimary) {
                resetSafeMode()
            }, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginStart = dp(6) })
            card.addView(row)
            val kb = (com.axionqs.bento.config.MicroLogger.fileSizeBytes(this) / 1024L)
            card.addView(makeChipButton("Micro-Trace Logs (${kb} KB)", t.bgElevated, t.accent) {
                showMicroLogsDialog()
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36)).apply { topMargin = dp(8) })
        }
    }

    // ---- TAB 1: GLASS & STYLE ----
    private fun buildGlassStyleTab() {
        val t = ui()
        addSection("Glass & Transparency") { card ->
            addSwitch(card, "Translucent Glass Backdrop", "Let PixelOS 17 live blurred wallpaper shine through", config.panelTranslucentMode) {
                applyConfig(config.copy(panelTranslucentMode = it), immediateSave = true)
            }
            addTransparencyRow(card, t)
            addSlider(card, "Background Scrim Tint", config.panelTintAlpha, 0, 255, "") {
                applyConfig(config.copy(panelTintAlpha = it))
            }
            addSwitch(card, "Axion 2.8 Adaptive Glass Tint", "Auto neutral frost when blur ON, accent2 fallback when OFF", config.useAxionGlassTint) {
                applyConfig(config.copy(useAxionGlassTint = it), immediateSave = true)
            }
            addSwitch(card, "Use Dynamic Monet Accent", "Follow PixelOS wallpaper colors in light & dark mode", config.useMonetAccent) {
                applyConfig(config.copy(useMonetAccent = it), immediateSave = true)
            }
        }

        addSection("Media Player Style (2×2)") { card ->
            addSwitch(card, "Show Media Card", "Live album art & transport controls", config.showMediaCard) {
                applyConfig(config.copy(showMediaCard = it))
            }
            val styleScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, dp(6), 0, dp(6))
            }
            val styleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val btns = mutableListOf<Button>()
            fun syncStyle(activeIdx: Int) {
                btns.forEachIndexed { i, b ->
                    val s = i == activeIdx
                    b.background = rounded(if (s) t.accent else t.bgElevated, 999)
                    b.setTextColor(if (s) t.accentInk else t.textPrimary)
                }
            }
            QsConfig.mediaStyleNames.forEachIndexed { idx, name ->
                val b = makeChipButton(name, if (idx == config.mediaStyle) t.accent else t.bgElevated, if (idx == config.mediaStyle) t.accentInk else t.textPrimary) {
                    applyConfig(config.copy(mediaStyle = idx), immediateSave = true)
                    syncStyle(idx)
                }
                btns.add(b)
                styleRow.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(8) })
            }
            styleScroll.addView(styleRow)
            card.addView(styleScroll)
            addSwitch(card, "Auto-Crop Black Bars", "Trim YouTube / Music letterbox bars automatically", config.mediaTrimLetterbox) {
                applyConfig(config.copy(mediaTrimLetterbox = it))
            }
            addSwitch(card, "Show Seek Bar & Timing", "Turn off for a cleaner artwork look", config.mediaShowSeekBar) {
                applyConfig(config.copy(mediaShowSeekBar = it))
            }
            addSwitch(card, "Popup on Long-Press", "ON: long-press popup (tap app). OFF: tap popup", config.mediaPopupOnLongPress) {
                applyConfig(config.copy(mediaPopupOnLongPress = it))
            }
            addSlider(card, "Artwork Dim / Scrim", config.mediaArtDim, 0, 90, "%") {
                applyConfig(config.copy(mediaArtDim = it))
            }
        }

        addSection("Media Play/Pause Button") { card ->
            addLabel(card, "Position (Style 0)", t)
            val posScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, dp(4), 0, dp(6))
            }
            val posRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val posBtns = mutableListOf<Button>()
            QsConfig.mediaPlayBtnPosNames.forEachIndexed { idx, name ->
                val b = makeChipButton(name, if (idx == config.mediaPlayBtnPos) t.accent else t.bgElevated, if (idx == config.mediaPlayBtnPos) t.accentInk else t.textPrimary) {
                    applyConfig(config.copy(mediaPlayBtnPos = idx), immediateSave = true)
                    posBtns.forEachIndexed { i, ob ->
                        val s = i == idx
                        ob.background = rounded(if (s) t.accent else t.bgElevated, 999)
                        ob.setTextColor(if (s) t.accentInk else t.textPrimary)
                    }
                }
                posBtns.add(b)
                posRow.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(6) })
            }
            posScroll.addView(posRow)
            card.addView(posScroll)
            addSlider(card, "Icon Size", config.mediaPlayBtnIconSize, 10, 28, "dp") {
                applyConfig(config.copy(mediaPlayBtnIconSize = it))
            }
            addSlider(card, "Background Width", config.mediaPlayBtnWidth, 24, 64, "dp") {
                applyConfig(config.copy(mediaPlayBtnWidth = it))
            }
            addSlider(card, "Background Height", config.mediaPlayBtnHeight, 22, 56, "dp") {
                applyConfig(config.copy(mediaPlayBtnHeight = it))
            }
            addSlider(card, "Corner Radius (28+ = Pill)", config.mediaPlayBtnRadius.coerceAtMost(32), 0, 32, "dp", circleAt = 28) {
                applyConfig(config.copy(mediaPlayBtnRadius = if (it >= 28) 999 else it))
            }
            addSlider(card, "Border Width", config.mediaPlayBtnBorderWidth, 0, 4, "dp") {
                applyConfig(config.copy(mediaPlayBtnBorderWidth = it))
            }
            addSlider(card, "Border Opacity", config.mediaPlayBtnBorderAlpha, 0, 255, "") {
                applyConfig(config.copy(mediaPlayBtnBorderAlpha = it))
            }
            addHexRow(card, "Border Color", config.mediaPlayBtnBorderColor, t) {
                applyConfig(config.copy(mediaPlayBtnBorderColor = it))
            }
            addSlider(card, "Horizontal Offset (X)", config.mediaPlayBtnOffsetX, -60, 60, "dp") {
                applyConfig(config.copy(mediaPlayBtnOffsetX = it))
            }
            addSlider(card, "Vertical Offset (Y)", config.mediaPlayBtnOffsetY, -60, 60, "dp") {
                applyConfig(config.copy(mediaPlayBtnOffsetY = it))
            }
        }

        addSection("Sliders & Motion") { card ->
            addSwitch(card, "Show Vertical Sliders", "Volume & brightness capsules", config.showVerticalSliders) {
                applyConfig(config.copy(showVerticalSliders = it))
            }
            addLabel(card, "Slider Style", t)
            addSegmentedRow(card, QsConfig.sliderStyleNames, config.sliderStyle, t) { idx ->
                applyConfig(config.copy(sliderStyle = idx), immediateSave = true)
            }
            addSwitch(card, "Haptic & Motion Feedback", "Crisp clicks on tiles, pills, media & sliders", config.sliderHaptics) {
                applyConfig(config.copy(sliderHaptics = it))
            }
            addSwitch(card, "Axion 2.8 Area Press Physics", "Scale 0.92 on icons up to 0.98 on large cards", config.areaPressScale) {
                applyConfig(config.copy(areaPressScale = it))
            }
        }

        addSection("Custom Colors") { card ->
            addHexRow(card, "Accent Color", config.accentColor, t) { applyConfig(config.copy(accentColor = it)) }
            addHexRow(card, "Active Icon Color", config.activeIconColor, t) { applyConfig(config.copy(activeIconColor = it)) }
            addHexRow(card, "Inactive Surface", config.inactiveSurfaceColor, t) { applyConfig(config.copy(inactiveSurfaceColor = it)) }
            addHexRow(card, "Slider Track", config.sliderTrackColor, t) { applyConfig(config.copy(sliderTrackColor = it)) }
            addHexRow(card, "Panel Tint Color", config.panelTintColor, t) { applyConfig(config.copy(panelTintColor = it)) }
        }
    }

    // ---- TAB 2: LAYOUT ----
    private fun buildLayoutTab() {
        val t = ui()
        addSection("Grid & Landscape") { card ->
            addSwitch(card, "Horizontal Paged Full QS", "Fixed grid page in portrait (no vertical scroll) — swipe left/right", config.qsHorizontalPaging) {
                applyConfig(config.copy(qsHorizontalPaging = it), immediateSave = true)
            }
            addSlider(card, "Rows per Page (max 7)", config.qsRowsPerPage, 3, 7, "") {
                applyConfig(config.copy(qsRowsPerPage = it))
            }
            addSlider(card, "Columns (4–5)", config.columns.coerceIn(4, 5), 4, 5, "") {
                applyConfig(config.copy(columns = it))
            }
            addSwitch(card, "Landscape Split-Shade (Native)", "Uses PixelOS split shade: QS left · Notifications right (restart SystemUI if toggled)", config.landscapeSplitShade) {
                applyConfig(config.copy(landscapeSplitShade = it), immediateSave = true)
            }
            addLabel(card, "Landscape Columns (when Split-Shade OFF)", t)
            val landOpts = listOf("Auto", "6 Cols", "7 Cols", "8 Cols")
            val landSel = when (config.landscapeColumns) { 6 -> 1; 7 -> 2; 8 -> 3; else -> 0 }
            addSegmentedRow(card, landOpts, landSel, t) { idx ->
                val v = when (idx) { 1 -> 6; 2 -> 7; 3 -> 8; else -> 0 }
                applyConfig(config.copy(landscapeColumns = v), immediateSave = true)
            }
            addSwitch(card, "Auto-Clear Top Header", "Automatically push below clock/carrier bar", config.autoClearHeader) {
                applyConfig(config.copy(autoClearHeader = it))
            }
            addSlider(card, "Extra Top Offset", config.extraTopOffset, 0, 48, "dp") {
                applyConfig(config.copy(extraTopOffset = it))
            }
            addSlider(card, "Fallback Top Padding", config.outerPaddingTop, 20, 160, "dp") {
                applyConfig(config.copy(outerPaddingTop = it))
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
            addSlider(card, "Icon Tile Rows (when paging OFF)", config.maxIconTileRows, 1, 6, "") {
                applyConfig(config.copy(maxIconTileRows = it))
            }
        }

        addSection("Header Row") { card ->
            addSwitch(card, "Show Header", "Edit / Settings / More buttons", config.showHeader) {
                applyConfig(config.copy(showHeader = it))
            }
            addSwitch(card, "Show Date Label", "Also shown automatically in landscape", config.showHeaderDate) {
                applyConfig(config.copy(showHeaderDate = it))
            }
            addSlider(card, "Button Size", config.headerBtnSize, 28, 52, "dp") {
                applyConfig(config.copy(headerBtnSize = it))
            }
            addSlider(card, "Button Radius (38+ = Circle)", config.headerBtnRadius.coerceAtMost(40), 0, 40, "dp", circleAt = 38) {
                applyConfig(config.copy(headerBtnRadius = if (it >= 38) 999 else it))
            }
            addSlider(card, "Header Bottom Gap", config.headerBottomGap, 4, 36, "dp") {
                applyConfig(config.copy(headerBottomGap = it))
            }
        }

        addSection("Pills, Media & Sliders") { card ->
            addSlider(card, "Media Card Height", config.mediaHeight, 120, 240, "dp") {
                applyConfig(config.copy(mediaHeight = it))
            }
            addSlider(card, "Media Border Radius", config.mediaRadius, 0, 64, "dp") {
                applyConfig(config.copy(mediaRadius = it))
            }
            addSlider(card, "Pill Height", config.pillHeight, 56, 110, "dp") {
                applyConfig(config.copy(pillHeight = it))
            }
            addSlider(card, "Pill Badge Size", config.pillBadgeSize, 32, 64, "dp") {
                applyConfig(config.copy(pillBadgeSize = it))
            }
            addSwitch(card, "Show Pill Subtitle", "SSID / status under pill title", config.pillShowSubtitle) {
                applyConfig(config.copy(pillShowSubtitle = it))
            }
            addSlider(card, "Slider Width", config.sliderWidthPercent, 55, 100, "%") {
                applyConfig(config.copy(sliderWidthPercent = it))
            }
            addSlider(card, "Slider Height", config.sliderHeight, 120, 260, "dp") {
                applyConfig(config.copy(sliderHeight = it))
            }
            addSlider(card, "Slider Radius (56+ = Capsule)", config.sliderRadius.coerceAtMost(60), 0, 60, "dp", circleAt = 56) {
                applyConfig(config.copy(sliderRadius = if (it >= 56) 999 else it))
            }
        }

        addSection("Icon Tiles (1×1)") { card ->
            addSwitch(card, "Lock 1:1 Perfect Circles", "Match tile height to column width", config.tileSquareLock) {
                applyConfig(config.copy(tileSquareLock = it))
            }
            addSlider(card, "Tile Height (unlocked)", config.tileHeight, 56, 112, "dp") {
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
            addSwitch(card, "Show Labels Inside Tiles", "Compact text label under icon", config.tileShowLabel) {
                applyConfig(config.copy(tileShowLabel = it))
            }
        }
    }

    // ---- TAB 3: SHADE & TOOLS ----
    private fun buildShadeToolsTab() {
        val t = ui()
        addSection("Single-Swipe Shade (QQS)") { card ->
            addSwitch(card, "Customize Single-Swipe QQS", "Media (left) + Wi-Fi / BT pills (right)", config.showBentoQqs) {
                applyConfig(config.copy(showBentoQqs = it))
            }
            addSwitch(card, "Collapse Empty Space", "Pull notifications up below QQS (portrait)", config.qqsCollapseEmptySpace) {
                applyConfig(config.copy(qqsCollapseEmptySpace = it))
            }
            addSlider(card, "QQS Notification Gap", config.qqsBottomGap, 0, 48, "dp") {
                applyConfig(config.copy(qqsBottomGap = it))
            }
            addSwitch(card, "Add Extra 4-Icon Row", "Quick circular row below QQS widgets", config.qqsShowIconRow) {
                applyConfig(config.copy(qqsShowIconRow = it))
            }
            addSlider(card, "QQS Tile Height (extra row)", config.qqsTileHeight, 48, 84, "dp") {
                applyConfig(config.copy(qqsTileHeight = it))
            }
            addSlider(card, "QQS Top Padding", config.qqsTopPadding, 24, 96, "dp") {
                applyConfig(config.copy(qqsTopPadding = it))
            }
        }

        addSection("Torch & Popups") { card ->
            addSwitch(
                card,
                "System-Matched Torch Intensity Dialog",
                "Uses PixelOS 17 M3 Expressive slider dialog (long-press Torch tile or tap Torch pill body)",
                config.customTorchDialog
            ) {
                applyConfig(config.copy(customTorchDialog = it), immediateSave = true)
            }
            addSlider(card, "Default Torch Brightness", config.torchIntensityPercent, 10, 100, "%") {
                applyConfig(config.copy(torchIntensityPercent = it))
            }
            card.addView(makeChipButton("Preview Torch Dialog (Live)", t.accent, t.accentInk) {
                previewTorchDialog()
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36)).apply { topMargin = dp(8) })
        }

        addSection("Safety & Diagnostics") { card ->
            addSwitch(card, "Accidental Touch Guard", "Axis-lock sliders & ignore stray taps/post-swipe clicks", config.accidentalTouchGuard) {
                applyConfig(config.copy(accidentalTouchGuard = it), immediateSave = true)
            }
            addSwitch(card, "Crash-Loop Watchdog", "Auto-disable after 3 SystemUI restarts in 30s", config.crashGuardEnabled) {
                applyConfig(config.copy(crashGuardEnabled = it))
            }
            addSwitch(card, "Force Stock QS Bypass", "Temporarily show PixelOS stock Compose QS", config.forceBypass) {
                applyConfig(config.copy(forceBypass = it), immediateSave = true)
            }
            addSwitch(card, "Micro-Trace Logging", "Capture every micro UI/layout/expansion/touch change", config.microLogEnabled) {
                com.axionqs.bento.config.MicroLogger.setEnabled(it)
                applyConfig(config.copy(microLogEnabled = it), immediateSave = true)
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }
            row.addView(makeChipButton("Reset Safe Mode", t.bgElevated, t.textPrimary) {
                resetSafeMode()
            }, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(6) })
            row.addView(makeChipButton("Diagnostics", t.bgElevated, t.textPrimary) {
                showDiagnosticsDialog()
            }, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginStart = dp(6) })
            card.addView(row)
            val kb = (com.axionqs.bento.config.MicroLogger.fileSizeBytes(this) / 1024L)
            card.addView(makeChipButton("Micro-Trace Logs (${kb} KB)", t.accent, t.accentInk) {
                showMicroLogsDialog()
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(38)).apply { topMargin = dp(8) })
            card.addView(makeChipButton("Restart SystemUI (Apply Split-Shade)", t.bgElevated, t.textPrimary) {
                restartSystemUi()
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36)).apply { topMargin = dp(8) })
        }

        addSection("App Updates (GitHub Releases)") { card ->
            val tokenSet = AppUpdater.getToken(this).isNotEmpty()
            addLabel(
                card,
                "Installed: v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE}) · " +
                    if (tokenSet) "Token saved" else "Public / Zero-setup",
                t,
                isSubtitle = true
            )
            addSwitch(
                card,
                "Auto-Check on App Open",
                "Silently checks GitHub Releases every 6 hours (no server needed)",
                AppUpdater.isAutoCheckEnabled(this)
            ) {
                AppUpdater.setAutoCheckEnabled(this, it)
            }
            val uRow1 = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }
            uRow1.addView(
                makeChipButton(
                    if (checkingUpdate) "Checking…" else "Check for Updates",
                    t.accent,
                    t.accentInk
                ) {
                    runUpdateCheck(manual = true)
                },
                LinearLayout.LayoutParams(0, dp(36), 1.3f).apply { marginEnd = dp(6) }
            )
            uRow1.addView(
                makeChipButton("Releases", t.bgElevated, t.textPrimary) {
                    openReleasesInBrowser(AppUpdater.RELEASES_PAGE_URL)
                },
                LinearLayout.LayoutParams(0, dp(36), 0.7f)
            )
            card.addView(uRow1)
            card.addView(
                makeChipButton(
                    if (tokenSet) "GitHub Token (Private Repo · Configured)" else "GitHub Token (Optional · Private Repo)",
                    t.bgElevated,
                    t.textPrimary
                ) {
                    showPrivateRepoTokenDialog()
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(34)).apply { topMargin = dp(8) }
            )
        }

        addSection("Backup & System") { card ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(makeChipButton("Export JSON", t.bgElevated, t.textPrimary) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Axion QS Bento Config", config.toJson()))
                toast("Copied JSON config to clipboard")
            }, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(6) })
            row.addView(makeChipButton("Import JSON", t.bgElevated, t.textPrimary) {
                showImportDialog()
            }, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginStart = dp(6) })
            card.addView(row)
        }
    }

    private fun addTransparencyRow(card: LinearLayout, t: UiTokens) {
        addSlider(card, "Transparency Intensity", config.transparencyIntensity, 0, 100, "%") {
            applyConfig(config.copy(transparencyIntensity = it, panelTranslucentMode = it > 0))
        }
        val chips = listOf("Solid 0%" to 0, "Frost 45%" to 45, "Glass 65%" to 65, "Clear 85%" to 85)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(2))
        }
        chips.forEachIndexed { idx, (label, pct) ->
            val sel = config.transparencyIntensity == pct
            row.addView(makeChipButton(label, if (sel) t.accent else t.bgElevated, if (sel) t.accentInk else t.textPrimary) {
                applyConfig(config.copy(transparencyIntensity = pct, panelTranslucentMode = pct > 0), immediateSave = true)
                rebuildControls()
            }, LinearLayout.LayoutParams(0, dp(30), 1f).apply {
                if (idx < chips.lastIndex) marginEnd = dp(5)
            })
        }
        card.addView(row)
    }

    private fun addSegmentedRow(parent: LinearLayout, labels: List<String>, activeIdx: Int, t: UiTokens, onSelect: (Int) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(4))
        }
        val btns = mutableListOf<Button>()
        labels.forEachIndexed { idx, label ->
            val sel = idx == activeIdx
            val b = makeChipButton(label, if (sel) t.accent else t.bgElevated, if (sel) t.accentInk else t.textPrimary) {
                btns.forEachIndexed { i, ob ->
                    val s = i == idx
                    ob.background = rounded(if (s) t.accent else t.bgElevated, 999)
                    ob.setTextColor(if (s) t.accentInk else t.textPrimary)
                }
                onSelect(idx)
            }
            btns.add(b)
            row.addView(b, LinearLayout.LayoutParams(0, dp(32), 1f).apply {
                if (idx < labels.lastIndex) marginEnd = dp(6)
            })
        }
        parent.addView(row)
    }

    private fun addSection(title: String, builder: (LinearLayout) -> Unit) {
        val t = ui()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(t.bgCard)
                cornerRadius = dpF(18)
                setStroke(dp(1).coerceAtLeast(1), t.stroke)
            }
            setPadding(dp(15), dp(13), dp(15), dp(13))
        }
        card.addView(TextView(this).apply {
            text = title
            setTextColor(t.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(6))
        })
        builder(card)
        controlsContainer.addView(
            card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        )
    }

    private fun addDivider(parent: LinearLayout, t: UiTokens) {
        parent.addView(
            View(this).apply { setBackgroundColor(t.stroke) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
                topMargin = dp(6)
                bottomMargin = dp(6)
            }
        )
    }

    private fun addLabel(parent: LinearLayout, text: String, t: UiTokens, isSubtitle: Boolean = false) {
        parent.addView(TextView(this).apply {
            this.text = text
            setTextColor(if (isSubtitle) t.textSecondary else t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isSubtitle) 11.5f else 13f)
            setPadding(0, dp(2), 0, dp(2))
        })
    }

    private fun addSwitch(parent: LinearLayout, label: String, subtitle: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
        val t = ui()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(5), 0, dp(5))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = label
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        })
        texts.addView(TextView(this).apply {
            text = subtitle
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        })
        val sw = Switch(this).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
        }
        row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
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
        val t = ui()
        fun formatVal(v: Int): String = if (circleAt > 0 && v >= circleAt) "Circle" else "$v$unit"
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(5), 0, dp(1))
        }
        header.addView(TextView(this).apply {
            text = label
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val valueTv = TextView(this).apply {
            text = formatVal(current)
            setTextColor(t.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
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

    private fun addHexRow(parent: LinearLayout, label: String, hex: String, t: UiTokens, onSave: (String) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(5), 0, dp(5))
        }
        row.addView(TextView(this).apply {
            text = label
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val swatch = View(this).apply {
            background = GradientDrawable().apply {
                setColor(QsConfig.parseColorSafe(hex, t.accent))
                cornerRadius = dpF(8)
                setStroke(dp(1), t.stroke)
            }
        }
        row.addView(swatch, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(8) })
        row.addView(makeChipButton(hex, t.bgElevated, t.textPrimary) {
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
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)))
        parent.addView(row)
    }

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dpF(radiusDp)
    }

    private fun makeChipButton(label: String, bgColor: Int, textColor: Int, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(11), dp(2), dp(11), dp(2))
            minHeight = dp(28)
            minWidth = 0
            minimumWidth = 0
            background = rounded(bgColor, 999)
            setOnClickListener { onClick() }
        }

    private fun showDiagnosticsDialog() {
        val t = ui()
        val (status, diag, _) = ConfigStore.getLastStatus(this)
        val fullReport = "$status\n\n$diag"
        val scroll = ScrollView(this).apply { setPadding(dp(18), dp(10), dp(18), dp(6)) }
        scroll.addView(TextView(this).apply {
            text = fullReport
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(t.textPrimary)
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

    private fun showMicroLogsDialog() {
        val t = ui()
        val categories = listOf("ALL", "QQS", "FULL", "EXP", "LAND", "TOUCH", "CFG", "HOOK", "ERR")
        var activeCat = "ALL"
        var allLines: List<String> = emptyList()
        var totalBytes = 0L

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(6))
        }
        val metaTv = TextView(this).apply {
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(2), 0, dp(2), dp(6))
        }
        root.addView(metaTv)

        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        }
        root.addView(chipScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })

        val logTv = TextView(this).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(t.bgRoot)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            addView(logTv)
        }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(360)))

        fun filteredText(): String {
            val shown = if (activeCat == "ALL") allLines else allLines.filter { it.contains("[$activeCat]") }
            return if (shown.isEmpty()) "(No $activeCat events recorded yet)" else shown.joinToString("\n")
        }

        val chipViews = mutableListOf<Pair<String, Button>>()
        fun renderFilter() {
            chipViews.forEach { (cat, btn) ->
                val sel = cat == activeCat
                btn.background = rounded(if (sel) t.accent else t.bgElevated, 999)
                btn.setTextColor(if (sel) t.accentInk else t.textPrimary)
            }
            val shownCount = if (activeCat == "ALL") allLines.size else allLines.count { it.contains("[$activeCat]") }
            metaTv.text = "Showing $shownCount / ${allLines.size} lines (${totalBytes / 1024L} KB) • logging=${config.microLogEnabled}"
            logTv.text = filteredText()
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }

        fun reload() {
            val raw = com.axionqs.bento.config.MicroLogger.readRecent(this, 260_000)
            totalBytes = com.axionqs.bento.config.MicroLogger.fileSizeBytes(this)
            allLines = if (raw.isBlank()) emptyList() else raw.trimEnd().lines()
            renderFilter()
        }

        categories.forEach { cat ->
            val btn = makeChipButton(cat, t.bgElevated, t.textPrimary) {
                activeCat = cat
                renderFilter()
            }
            chipViews.add(cat to btn)
            chipRow.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply {
                marginEnd = dp(6)
            })
        }

        reload()

        AlertDialog.Builder(this)
            .setTitle("Micro-Trace Logs")
            .setView(root)
            .setPositiveButton("Copy") { _, _ ->
                val header = "=== Axion QS Bento Micro-Trace ($activeCat) v${BuildConfig.VERSION_NAME} ===\n"
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Axion Micro Trace", header + filteredText()))
                toast("Copied $activeCat trace logs")
            }
            .setNeutralButton("Clear") { _, _ ->
                com.axionqs.bento.config.MicroLogger.clearLocal(this)
                toast("Micro-trace logs cleared")
                rebuildControls()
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
                    applyConfig(imported, immediateSave = true, rebuildThemeIfChanged = true)
                    rebuildControls()
                    toast("Imported preset")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun resetSafeMode() {
        runCatching {
            sendBroadcast(Intent(QsConfig.ACTION_RESET_SAFE_MODE).setPackage("com.android.systemui"))
        }
        toast("Resetting Safe Mode...")
        Thread {
            val clearedFile = runCatching {
                val p = Runtime.getRuntime().exec(
                    arrayOf("su", "-c", "rm -f /data/user_de/0/com.android.systemui/files/axion_qs_bento_guard.json")
                )
                val code = p.waitFor()
                p.destroy()
                code == 0
            }.getOrDefault(false)
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    toast(if (clearedFile) "Safe Mode cleared — tap Restart UI if still stock QS" else "Sent Safe Mode reset")
                }
            }
        }.start()
    }

    private fun restartSystemUi() {
        toast("Restarting SystemUI...")
        Thread {
            val result = runCatching {
                // Intentional manual restart should not trip CrashGuard's crash-loop counter
                val p = Runtime.getRuntime().exec(
                    arrayOf("su", "-c", "rm -f /data/user_de/0/com.android.systemui/files/axion_qs_bento_guard.json; killall com.android.systemui")
                )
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

    private fun previewTorchDialog() {
        runCatching {
            val cm = getSystemService(Context.CAMERA_SERVICE) as? android.hardware.camera2.CameraManager
            var camId: String? = null
            var maxLvl = 1
            if (cm != null) {
                for (id in cm.cameraIdList) {
                    val chars = cm.getCameraCharacteristics(id)
                    val hasFlash = chars.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                    val facing = chars.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING)
                    if (hasFlash && facing == android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK) {
                        camId = id
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            maxLvl = runCatching {
                                chars.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
                            }.getOrDefault(1)
                        }
                        break
                    }
                }
            }
            val safeMax = maxLvl.coerceAtLeast(1)
            val initLvl = ((config.torchIntensityPercent.coerceIn(10, 100) / 100f) * safeMax).roundToInt().coerceIn(1, safeMax)
            var localOn = false
            var previewCb: android.hardware.camera2.CameraManager.TorchCallback? = null
            if (cm != null && camId != null) {
                val targetId = camId
                val cb = object : android.hardware.camera2.CameraManager.TorchCallback() {
                    override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                        if (cameraId == targetId) localOn = enabled
                    }
                    override fun onTorchModeUnavailable(cameraId: String) {
                        if (cameraId == targetId) localOn = false
                    }
                }
                val registered = runCatching {
                    cm.registerTorchCallback(cb, android.os.Handler(android.os.Looper.getMainLooper()))
                    true
                }.getOrDefault(false)
                if (registered) previewCb = cb
            }
            SystemUiDialogs.showTorchIntensityDialog(
                context = this,
                palette = config.resolvePalette(this),
                maxLevel = safeMax,
                initialLevel = initLvl,
                isCurrentlyOn = { localOn },
                onSetLevel = { lvl ->
                    val id = camId ?: return@showTorchIntensityDialog
                    if (lvl <= 0) {
                        localOn = false
                        runCatching { cm?.setTorchMode(id, false) }
                    } else {
                        localOn = true
                        val ok = if (safeMax > 1 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            runCatching { cm?.turnOnTorchWithStrengthLevel(id, lvl); true }.getOrDefault(false)
                        } else false
                        if (!ok) runCatching { cm?.setTorchMode(id, true) }
                    }
                },
                onSavePreferredPercent = { pct ->
                    applyConfig(config.copy(torchIntensityPercent = pct), immediateSave = true)
                },
                hapticsEnabled = config.sliderHaptics,
                useActivityWindow = true,
                onDismiss = {
                    previewCb?.let { cb -> runCatching { cm?.unregisterTorchCallback(cb) } }
                    previewCb = null
                }
            )
        }.onFailure {
            toast("Unable to open Torch dialog: ${it.message}")
        }
    }

    private fun runUpdateCheck(manual: Boolean) {
        if (checkingUpdate) return
        checkingUpdate = true
        if (manual && activeTab == 3) rebuildControls()
        AppUpdater.checkForUpdate(this, isManual = manual) { result ->
            checkingUpdate = false
            if (isFinishing || isDestroyed) return@checkForUpdate
            when (result) {
                is AppUpdater.CheckResult.UpdateAvailable -> {
                    pendingUpdateInfo = result.info
                    if (activeTab == 0 || activeTab == 3) rebuildControls()
                    if (manual || !updatePromptShown) {
                        updatePromptShown = true
                        showUpdateDialog(result.info)
                    }
                }
                is AppUpdater.CheckResult.UpToDate -> {
                    pendingUpdateInfo = null
                    if (manual) {
                        rebuildControls()
                        val latestNote = result.latestTag?.let { " (latest: $it)" }.orEmpty()
                        toast("You're up to date: v${result.currentVersion}$latestNote")
                    }
                }
                is AppUpdater.CheckResult.AuthRequired -> {
                    if (manual) {
                        rebuildControls()
                        val msg = if (result.hasToken) {
                            "GitHub returned HTTP ${result.httpCode}. Your saved token may be expired or missing Contents/Metadata read access for ${AppUpdater.REPO_OWNER}/${AppUpdater.REPO_NAME}."
                        } else {
                            "Repository ${AppUpdater.REPO_OWNER}/${AppUpdater.REPO_NAME} is private (HTTP ${result.httpCode}).\n\n" +
                                "• Make the repo Public on GitHub for 100% zero-setup automatic updates, OR\n" +
                                "• Save a read-only fine-grained GitHub token locally on this device."
                        }
                        AlertDialog.Builder(this)
                            .setTitle("GitHub Access Required")
                            .setMessage(msg)
                            .setPositiveButton("Set Token") { _, _ -> showPrivateRepoTokenDialog() }
                            .setNeutralButton("Open Releases") { _, _ -> openReleasesInBrowser(AppUpdater.RELEASES_PAGE_URL) }
                            .setNegativeButton("Close", null)
                            .show()
                    }
                }
                is AppUpdater.CheckResult.Error -> {
                    if (manual) {
                        rebuildControls()
                        toast("Update check failed: ${result.message}")
                    }
                }
            }
        }
    }

    private fun showUpdateDialog(info: AppUpdater.UpdateInfo) {
        val t = ui()
        val bodyCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }
        val sz = AppUpdater.formatBytes(info.sizeBytes)
        val metaTv = TextView(this).apply {
            text = "v${BuildConfig.VERSION_NAME} → ${info.tagName}" + (if (sz.isNotEmpty()) "  ·  $sz" else "") +
                (if (!info.sha256Hex.isNullOrBlank()) "\nSHA-256 verified automatically" else "")
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, 0, 0, dp(10))
        }
        bodyCol.addView(metaTv)

        val notesScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(180))
        }
        val notesTv = TextView(this).apply {
            text = info.notes.ifBlank { "New release available on GitHub." }
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setLineSpacing(dpF(2), 1.05f)
        }
        notesScroll.addView(notesTv)
        bodyCol.addView(notesScroll)

        val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
            }
        }
        val progressTv = TextView(this).apply {
            visibility = View.GONE
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(4), 0, 0)
        }
        bodyCol.addView(progressBar)
        bodyCol.addView(progressTv)

        var readyToInstall = false
        var downloading = false

        val dialog = AlertDialog.Builder(this)
            .setTitle("Update Available: ${info.title}")
            .setView(bodyCol)
            .setPositiveButton("Download & Install", null)
            .setNeutralButton("Skip Version") { _, _ ->
                AppUpdater.setSkippedTag(this, info.tagName)
                pendingUpdateInfo = null
                if (activeTab == 0) rebuildControls()
                toast("Skipped ${info.tagName}")
            }
            .setNegativeButton("Later", null)
            .create()

        dialog.setOnShowListener {
            val posBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val neuBtn = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            posBtn.setOnClickListener {
                if (readyToInstall) {
                    val launched = AppUpdater.launchInstaller(this)
                    if (!launched) {
                        toast("Allow 'Install unknown apps' then tap Install Now")
                    }
                    return@setOnClickListener
                }
                if (downloading) return@setOnClickListener
                downloading = true
                posBtn.isEnabled = false
                posBtn.text = "Downloading…"
                neuBtn.isEnabled = false
                progressBar.visibility = View.VISIBLE
                progressTv.visibility = View.VISIBLE
                progressBar.isIndeterminate = info.sizeBytes <= 0L
                progressTv.text = "Connecting to GitHub…"

                AppUpdater.downloadUpdate(
                    context = this,
                    info = info,
                    onProgress = { got, total ->
                        if (isFinishing || isDestroyed || !dialog.isShowing) return@downloadUpdate
                        if (total > 0L) {
                            val pct = ((got * 100L) / total).toInt().coerceIn(0, 100)
                            progressBar.isIndeterminate = false
                            progressBar.progress = pct
                            progressTv.text = "Downloading… $pct%  (${AppUpdater.formatBytes(got)} / ${AppUpdater.formatBytes(total)})"
                        } else {
                            progressBar.isIndeterminate = true
                            progressTv.text = "Downloading… ${AppUpdater.formatBytes(got)}"
                        }
                    },
                    onComplete = { res ->
                        downloading = false
                        if (isFinishing || isDestroyed) return@downloadUpdate
                        when (res) {
                            is AppUpdater.DownloadResult.Ready -> {
                                readyToInstall = true
                                progressBar.isIndeterminate = false
                                progressBar.progress = 100
                                progressTv.text = if (!info.sha256Hex.isNullOrBlank()) {
                                    "Download complete · SHA-256 verified"
                                } else {
                                    "Download complete · Ready to install"
                                }
                                posBtn.isEnabled = true
                                posBtn.text = "Install Now"
                                val launched = AppUpdater.launchInstaller(this)
                                if (!launched) {
                                    toast("Enable 'Install unknown apps', then return and tap Install Now")
                                }
                            }
                            is AppUpdater.DownloadResult.Error -> {
                                progressBar.isIndeterminate = false
                                progressTv.text = "Error: ${res.message}"
                                posBtn.isEnabled = true
                                posBtn.text = "Retry"
                                neuBtn.isEnabled = true
                                toast("Download failed: ${res.message}")
                            }
                        }
                    }
                )
            }
        }
        dialog.show()
    }

    private fun showPrivateRepoTokenDialog() {
        val current = AppUpdater.getToken(this)
        val input = EditText(this).apply {
            hint = "github_pat_... (read-only Contents/Metadata)"
            setText(current)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(4))
            addView(TextView(this@MainActivity).apply {
                text = "Only needed if ${AppUpdater.REPO_OWNER}/${AppUpdater.REPO_NAME} is private. Stored locally on this device and sent only to api.github.com."
                setTextColor(ui().textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, 0, 0, dp(8))
            })
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle("GitHub Token (Optional)")
            .setView(wrap)
            .setPositiveButton("Save") { _, _ ->
                AppUpdater.setToken(this, input.text?.toString().orEmpty())
                AppUpdater.clearSkippedTag(this)
                if (activeTab == 3) rebuildControls()
                toast(if (AppUpdater.getToken(this).isNotEmpty()) "Token saved locally" else "Token cleared")
            }
            .setNeutralButton("Clear") { _, _ ->
                AppUpdater.setToken(this, "")
                if (activeTab == 3) rebuildControls()
                toast("Token cleared")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openReleasesInBrowser(url: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        }.onFailure {
            toast("Unable to open browser: ${it.message}")
        }
    }

    private fun toast(msg: String) =
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
