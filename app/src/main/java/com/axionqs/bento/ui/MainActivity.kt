package com.axionqs.bento.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.axionqs.bento.BuildConfig
import com.axionqs.bento.config.ConfigStore
import com.axionqs.bento.config.MicroLogger
import com.axionqs.bento.config.QsConfig
import com.axionqs.bento.update.AppUpdater
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Rebuilt Axion QS Bento companion app following PixelOS 17 / Material 3 Expressive UX:
 * - 3 calm, zero-duplicate tabs: Home | Style | System
 * - Custom animated M3Switch, capsule M3Slider, vector UiIconView, floating pill navigation
 * - Progressive disclosure: rare micro-tweaks (Play/Pause button, Custom Colors, Header & Spacing)
 *   live cleanly one tap away inside dedicated dialogs so main screens stay airy and obvious.
 * - Full feature parity: live preview, presets, TileEditor, AppUpdater, Micro-Trace, Torch preview, Backup.
 */
class MainActivity : Activity() {

    private lateinit var config: QsConfig
    private lateinit var rootContainer: LinearLayout
    private lateinit var contentScroll: ScrollView
    private lateinit var contentColumn: LinearLayout
    private lateinit var statusPillDot: View
    private lateinit var statusPillText: TextView
    private lateinit var previewHost: FrameLayout
    private var livePreview: BentoPreviewView? = null

    private data class NavItem(
        val container: LinearLayout,
        val pill: FrameLayout,
        val icon: UiIconView,
        val label: TextView,
        val iconName: String
    )
    private val navItems = mutableListOf<NavItem>()

    private var activeTab = 0 // 0=Home, 1=Style, 2=System
    private var previewExpandedInPortrait = true
    private var previewQqs = false
    private var previewLandscape = false
    private var lastIsDark = true
    private var lastIsLandscape = false
    private var pendingUpdateInfo: AppUpdater.UpdateInfo? = null
    private var updatePromptShown = false
    private var checkingUpdate = false

    private val saveHandler = Handler(Looper.getMainLooper())
    private var pendingSaveRunnable: Runnable? = null

    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Int): Int = (v * density).roundToInt()
    private fun dpF(v: Int): Float = v * density

    private fun tokens(): M3Tokens = M3Tokens.of(config.isDarkResolved(this))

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

    override fun onResume() {
        super.onResume()
        val latest = ConfigStore.loadConfig(this)
        val specs = readSystemTileSpecs()
        if (latest.isDarkResolved(this) != lastIsDark) {
            config = latest
            buildShell()
            return
        }
        if (latest != config || (livePreview != null && specs != livePreview?.systemSpecs)) {
            config = latest
            livePreview?.let {
                it.systemSpecs = specs
                it.config = latest
            }
            renderActiveTab()
        }
        refreshStatusPill()
    }

    override fun onPause() {
        super.onPause()
        pendingSaveRunnable?.let {
            saveHandler.removeCallbacks(it)
            pendingSaveRunnable = null
            ConfigStore.saveConfig(this, config, notifySystemUi = true, syncCommit = true)
        }
    }

    private fun isLandscape(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
            resources.displayMetrics.widthPixels > resources.displayMetrics.heightPixels

    private fun applyConfig(
        newCfg: QsConfig,
        immediateSave: Boolean = false,
        rebuildThemeIfChanged: Boolean = false,
        rerenderTab: Boolean = false
    ) {
        val oldDark = lastIsDark
        config = newCfg
        livePreview?.config = newCfg
        refreshStatusPill()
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
        } else if (rerenderTab) {
            renderActiveTab()
        }
    }

    private fun buildShell() {
        val t = tokens()
        lastIsDark = t.isDark
        lastIsLandscape = isLandscape()
        navItems.clear()

        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(t.bgRoot)
            setOnApplyWindowInsetsListener { v, insets ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    v.setPadding(
                        insets.systemWindowInsetLeft,
                        insets.systemWindowInsetTop,
                        insets.systemWindowInsetRight,
                        insets.systemWindowInsetBottom
                    )
                }
                insets
            }
        }

        // ---- CLEAN TOP HEADER ----
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(if (lastIsLandscape) 10 else 16), dp(16), dp(10))
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(this).apply {
            text = "Axion QS Bento"
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (lastIsLandscape) 19f else 22f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = -0.02f
        })
        val statusPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3), 0, 0)
        }
        statusPillDot = View(this)
        statusPill.addView(statusPillDot, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(6) })
        statusPillText = TextView(this).apply {
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 1
        }
        statusPill.addView(statusPillText)
        titleCol.addView(statusPill)
        topBar.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        // Single clean Restart UI pill button in header
        val restartBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = m3Ripple(t.bgCard, t.ripple, 999f, dp(1), t.stroke)
            setPadding(dp(12), dp(8), dp(14), dp(8))
            addView(UiIconView(this@MainActivity, "refresh", t.accent), LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(6) })
            addView(TextView(this@MainActivity).apply {
                text = "Restart UI"
                setTextColor(t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            })
            setOnClickListener { restartSystemUi() }
        }
        topBar.addView(restartBtn)
        rootContainer.addView(topBar)

        // ---- MAIN BODY ----
        contentScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        contentColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(22))
        }
        contentScroll.addView(contentColumn)

        previewHost = FrameLayout(this)

        if (lastIsLandscape) {
            val split = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(16), 0, dp(8), dp(4))
            }
            val landPreviewCard = buildPreviewCard(t, compactForLand = true)
            split.addView(landPreviewCard, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.44f).apply {
                marginEnd = dp(10)
                bottomMargin = dp(8)
            })
            split.addView(contentScroll, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.56f))
            rootContainer.addView(split, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            rootContainer.addView(contentScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }

        // ---- FLOATING BOTTOM NAVIGATION BAR (3 CALM TABS) ----
        val navOuter = FrameLayout(this).apply {
            setPadding(dp(20), dp(6), dp(20), dp(12))
        }
        val navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = m3Rounded(t.bgNav, dpF(32), dp(1), t.stroke)
            elevation = dpF(6)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val tabs = listOf(
            Triple("Home", "home", 0),
            Triple("Style", "style", 1),
            Triple("System", "system", 2)
        )
        tabs.forEach { (title, iconName, idx) ->
            val itemWrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setPadding(dp(4), dp(2), dp(4), dp(2))
                setOnClickListener {
                    if (activeTab != idx) {
                        activeTab = idx
                        updateNavStyles()
                        renderActiveTab()
                        contentScroll.scrollTo(0, 0)
                    }
                }
            }
            val pill = FrameLayout(this)
            val icon = UiIconView(this, iconName, t.textSecondary)
            pill.addView(icon, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            itemWrap.addView(pill, LinearLayout.LayoutParams(dp(60), dp(32)).apply { bottomMargin = dp(3) })
            val label = TextView(this).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                gravity = Gravity.CENTER
            }
            itemWrap.addView(label)
            navItems.add(NavItem(itemWrap, pill, icon, label, iconName))
            navBar.addView(itemWrap, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        navOuter.addView(navBar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        rootContainer.addView(navOuter)

        setContentView(rootContainer)
        rootContainer.requestApplyInsets()
        applySystemBars(t)
        updateNavStyles()
        refreshStatusPill()
        renderActiveTab()
    }

    private fun applySystemBars(t: M3Tokens) {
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
                window.navigationBarColor = t.bgRoot
            }
        }
    }

    private fun updateNavStyles() {
        val t = tokens()
        navItems.forEachIndexed { idx, item ->
            val sel = idx == activeTab
            item.pill.background = if (sel) m3Rounded(t.accentContainer, 999f) else null
            item.icon.setIcon(item.iconName, if (sel) t.onAccentContainer else t.textSecondary)
            item.label.setTextColor(if (sel) t.textPrimary else t.textSecondary)
            item.label.typeface = if (sel) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
        }
    }

    private fun refreshStatusPill() {
        val t = tokens()
        val (status, _, ts) = ConfigStore.getLastStatus(this)
        val lower = status.lowercase(Locale.US)
        val isSafe = lower.contains("safe mode")
        val isBypass = config.forceBypass || !config.enabled
        val dotColor = when {
            isSafe -> Color.parseColor("#FFB74D")
            isBypass -> t.warn
            lower.contains("active") -> t.ok
            else -> t.textTertiary
        }
        statusPillDot.background = m3Rounded(dotColor, 999f)
        val shortTime = if (ts > 0L) SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts)) else ""
        val label = when {
            !config.enabled -> "Disabled · v${BuildConfig.VERSION_NAME}"
            config.forceBypass -> "Stock QS bypass · v${BuildConfig.VERSION_NAME}"
            isSafe -> "Safe Mode · tap Reset on Home"
            lower.contains("active") -> "Active" + (if (shortTime.isNotEmpty()) " · $shortTime" else "") + " · v${BuildConfig.VERSION_NAME}"
            else -> "v${BuildConfig.VERSION_NAME} · Ready"
        }
        statusPillText.text = label
        statusPillText.setTextColor(if (isSafe) Color.parseColor("#FFB74D") else if (isBypass) t.warn else t.textSecondary)
    }

    private fun renderActiveTab() {
        contentColumn.removeAllViews()
        when (activeTab) {
            0 -> buildHomeTab()
            1 -> buildStyleTab()
            else -> buildSystemTab()
        }
    }

    // =========================================================================
    // TAB 0 — HOME (Calm Status Dashboard, Update Alert, Preview, Edit, Presets)
    // =========================================================================
    private fun buildHomeTab() {
        val t = tokens()
        val (status, _, _) = ConfigStore.getLastStatus(this)
        val inSafeMode = status.lowercase(Locale.US).contains("safe mode")

        // Contextual warning banner ONLY when Safe Mode is actually tripped
        if (inSafeMode) {
            val warnCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = m3Rounded(t.warnBg, dpF(24), dp(1), t.warn)
                setPadding(dp(18), dp(16), dp(18), dp(16))
            }
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(UiIconView(this, "warn", t.warn), LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(10) })
            top.addView(TextView(this).apply {
                text = "Safe Mode Active"
                setTextColor(t.warn)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            })
            warnCard.addView(top)
            warnCard.addView(TextView(this).apply {
                text = status
                setTextColor(t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, dp(4), 0, dp(12))
            })
            val resetBtn = makePillButton("Reset Safe Mode & Restore", t.warn, if (t.isDark) Color.parseColor("#2B0F0D") else Color.WHITE) {
                resetSafeMode()
            }
            warnCard.addView(resetBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)))
            addCardMargin(warnCard)
        }

        // Update available banner ONLY when a newer release is found
        pendingUpdateInfo?.let { info ->
            val updCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = m3Rounded(t.accentContainer, dpF(24))
                setPadding(dp(18), dp(16), dp(18), dp(16))
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(iconBadge("update", t.accent, t.accentInk, t), LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(12) })
            val txt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            txt.addView(TextView(this).apply {
                text = "Update ready · ${info.tagName}"
                setTextColor(t.onAccentContainer)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            })
            val sz = AppUpdater.formatBytes(info.sizeBytes)
            txt.addView(TextView(this).apply {
                text = "v${BuildConfig.VERSION_NAME} → ${info.tagName}" + if (sz.isNotEmpty()) "  ·  $sz" else ""
                setTextColor(t.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            })
            row.addView(txt, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            updCard.addView(row)
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(12), 0, 0)
            }
            actions.addView(makePillButton("Download & Install", t.accent, t.accentInk) {
                showUpdateDialog(info)
            }, LinearLayout.LayoutParams(0, dp(38), 1.4f).apply { marginEnd = dp(8) })
            actions.addView(makePillButton("Later", t.bgCard, t.textPrimary) {
                pendingUpdateInfo = null
                renderActiveTab()
            }, LinearLayout.LayoutParams(0, dp(38), 0.7f))
            updCard.addView(actions)
            addCardMargin(updCard)
        }

        // Hero master toggle card
        val heroCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = m3Rounded(
                if (config.enabled) t.accentContainer else t.bgCard,
                dpF(26),
                if (config.enabled) 0 else dp(1),
                t.stroke
            )
            setPadding(dp(20), dp(18), dp(18), dp(18))
            isClickable = true
        }
        val heroText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heroText.addView(TextView(this).apply {
            text = if (config.enabled) "Bento QS is On" else "Bento QS is Off"
            setTextColor(if (config.enabled) t.onAccentContainer else t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        heroText.addView(TextView(this).apply {
            val mode = QsConfig.themeModeNames.getOrElse(config.themeMode) { "Auto" }
            text = "${config.columns} cols · ${config.qsRowsPerPage} rows · ${config.transparencyIntensity}% glass · $mode"
            setTextColor(if (config.enabled) t.onAccentContainer else t.textSecondary)
            alpha = if (config.enabled) 0.78f else 1f
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(2), 0, 0)
        })
        heroCard.addView(heroText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(12) })
        val masterSwitch = M3Switch(this, t).apply {
            setCheckedState(config.enabled, animate = false)
            onCheckedChanged = { on ->
                applyConfig(config.copy(enabled = on), immediateSave = true, rerenderTab = true)
            }
        }
        heroCard.addView(masterSwitch)
        heroCard.setOnClickListener { masterSwitch.toggle(notify = true) }
        addCardMargin(heroCard)

        // Primary Action: Edit Tiles directly
        addGroupCard(null) { card ->
            addActionRow(
                card = card,
                t = t,
                icon = "grid",
                iconBg = t.accent,
                iconTint = t.accentInk,
                title = "Edit Tiles & Layout",
                subtitle = "Drag, resize, or customize — or long-press directly in QS",
                badge = null
            ) {
                startActivity(Intent(this, TileEditorActivity::class.java))
            }
        }

        // Collapsible Live Preview Card (Portrait only — Landscape already shows it side-by-side)
        if (!lastIsLandscape) {
            addCardMargin(buildPreviewCard(t, compactForLand = false))
        }

        // Quick Style Presets
        addSectionTitle("Quick Presets", t)
        addGroupCard(null) { card ->
            card.addView(TextView(this).apply {
                text = "Tap a preset to restyle glass & spacing without losing your tiles"
                setTextColor(t.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(18), dp(14), dp(18), dp(4))
            })
            val pScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(dp(14), dp(8), dp(14), dp(14))
                clipToPadding = false
            }
            val pRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            QsConfig.presets.forEach { (name, presetCfg) ->
                val isSelected = config.sliderStyle == presetCfg.sliderStyle &&
                    config.panelTranslucentMode == presetCfg.panelTranslucentMode &&
                    config.transparencyIntensity == presetCfg.transparencyIntensity &&
                    config.themeMode == presetCfg.themeMode &&
                    config.gapH == presetCfg.gapH
                val chip = makePillButton(
                    name,
                    if (isSelected) t.accent else t.bgHigh,
                    if (isSelected) t.accentInk else t.textPrimary
                ) {
                    applyConfig(
                        presetCfg.copy(
                            enabled = config.enabled,
                            crashGuardEnabled = config.crashGuardEnabled,
                            microLogEnabled = config.microLogEnabled,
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
                        rebuildThemeIfChanged = true,
                        rerenderTab = true
                    )
                    toast("Applied $name")
                }
                pRow.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)).apply {
                    marginEnd = dp(8)
                })
            }
            pScroll.addView(pRow)
            card.addView(pScroll)
        }
    }

    private fun buildPreviewCard(t: M3Tokens, compactForLand: Boolean): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = m3Rounded(t.bgCard, dpF(24), dp(1), t.stroke)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(2), if (previewExpandedInPortrait || compactForLand) dp(10) else 0)
        }
        val titleBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = !compactForLand
            addView(UiIconView(this@MainActivity, "eye", t.accent), LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
            addView(TextView(this@MainActivity).apply {
                text = "Live Preview"
                setTextColor(t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            })
            if (!compactForLand) {
                setOnClickListener {
                    previewExpandedInPortrait = !previewExpandedInPortrait
                    renderActiveTab()
                }
            }
        }
        header.addView(titleBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        if (previewExpandedInPortrait || compactForLand) {
            val modeChip = makeMiniChip(if (previewQqs) "Short" else "Full", true, t) {
                previewQqs = !previewQqs
                livePreview?.previewQqs = previewQqs
                if (compactForLand) buildShell() else renderActiveTab()
            }
            val orientChip = makeMiniChip(if (previewLandscape) "Land" else "Port", false, t) {
                previewLandscape = !previewLandscape
                livePreview?.previewLandscape = previewLandscape
                if (compactForLand) buildShell() else renderActiveTab()
            }
            val expandBtn = FrameLayout(this).apply {
                background = m3Ripple(t.bgHigh, t.ripple, 999f)
                addView(UiIconView(this@MainActivity, "expand", t.textPrimary), FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
                setOnClickListener { showExpandedPreviewDialog() }
            }
            header.addView(modeChip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)).apply { marginEnd = dp(6) })
            header.addView(orientChip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)).apply { marginEnd = dp(6) })
            header.addView(expandBtn, LinearLayout.LayoutParams(dp(28), dp(28)))
        } else {
            header.addView(TextView(this).apply {
                text = "Show"
                setTextColor(t.accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(dp(8), dp(4), dp(8), dp(4))
                setOnClickListener {
                    previewExpandedInPortrait = true
                    renderActiveTab()
                }
            })
        }
        card.addView(header)

        if (previewExpandedInPortrait || compactForLand) {
            val pScroll = ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                background = m3Rounded(
                    if (t.isDark) Color.parseColor("#0A0F13") else Color.parseColor("#DCE5EE"),
                    dpF(18),
                    dp(1),
                    t.stroke
                )
                clipToOutline = true
            }
            val pv = BentoPreviewView(this).apply {
                systemSpecs = readSystemTileSpecs()
                this.previewQqs = this@MainActivity.previewQqs
                this.previewLandscape = this@MainActivity.previewLandscape
                config = this@MainActivity.config
            }
            livePreview = pv
            pScroll.addView(pv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            card.addView(
                pScroll,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    if (compactForLand) 0 else dp(220),
                    if (compactForLand) 1f else 0f
                )
            )
        }
        return card
    }

    // =========================================================================
    // TAB 1 — STYLE (Only Visuals — Airy, Scannable, Zero Clutter)
    // =========================================================================
    private fun buildStyleTab() {
        val t = tokens()

        addSectionTitle("Glass & Theme", t)
        addGroupCard(null) { card ->
            addLabeledSegmented(card, "Appearance", QsConfig.themeModeNames, config.themeMode, t) { idx ->
                applyConfig(config.copy(themeMode = idx), immediateSave = true, rebuildThemeIfChanged = true)
            }
            addInsetDivider(card, t, hasIcon = false)
            addSliderRow(card, "Glass Transparency", config.transparencyIntensity, 0, 100, "%", t) { v ->
                applyConfig(config.copy(transparencyIntensity = v, panelTranslucentMode = v > 0))
            }
            addQuickChips(
                card,
                listOf("Solid" to 0, "Frost" to 45, "Glass" to 65, "Clear" to 85),
                config.transparencyIntensity,
                t
            ) { pct ->
                applyConfig(config.copy(transparencyIntensity = pct, panelTranslucentMode = pct > 0), immediateSave = true, rerenderTab = true)
            }
            addInsetDivider(card, t, hasIcon = false)
            addSliderRow(card, "Scrim Tint Depth", config.panelTintAlpha, 0, 255, "", t) { v ->
                applyConfig(config.copy(panelTintAlpha = v))
            }
            addInsetDivider(card, t, hasIcon = false)
            addSwitchRow(card, t, null, "Dynamic Monet Accent", "Match wallpaper colors in light & dark mode", config.useMonetAccent) {
                applyConfig(config.copy(useMonetAccent = it))
            }
            addInsetDivider(card, t, hasIcon = false)
            addSwitchRow(card, t, null, "Adaptive Axion Frost", "Auto neutral glass tint with blur", config.useAxionGlassTint) {
                applyConfig(config.copy(useAxionGlassTint = it))
            }
            addInsetDivider(card, t, hasIcon = false)
            addActionRow(card, t, "palette", t.bgHigh, t.accent, "Custom Colors", "Accent, icon, surface & track hex colors", null) {
                showCustomColorsDialog()
            }
        }

        addSectionTitle("Media Player", t)
        addGroupCard(null) { card ->
            addSwitchRow(card, t, null, "Show Media Card", "Live album art & playback controls", config.showMediaCard) {
                applyConfig(config.copy(showMediaCard = it), rerenderTab = true)
            }
            if (config.showMediaCard) {
                addInsetDivider(card, t, hasIcon = false)
                addScrollableChoiceRow(card, "Card Style", QsConfig.mediaStyleNames, config.mediaStyle, t) { idx ->
                    applyConfig(config.copy(mediaStyle = idx), immediateSave = true)
                }
                addInsetDivider(card, t, hasIcon = false)
                addSliderRow(card, "Artwork Dim", config.mediaArtDim, 0, 90, "%", t) { v ->
                    applyConfig(config.copy(mediaArtDim = v))
                }
                addInsetDivider(card, t, hasIcon = false)
                addSwitchRow(card, t, null, "Show Seek Bar", "Progress bar & playback timestamps", config.mediaShowSeekBar) {
                    applyConfig(config.copy(mediaShowSeekBar = it))
                }
                addInsetDivider(card, t, hasIcon = false)
                addSwitchRow(card, t, null, "Auto-Crop Black Bars", "Trim letterbox bars from album art", config.mediaTrimLetterbox) {
                    applyConfig(config.copy(mediaTrimLetterbox = it))
                }
                addInsetDivider(card, t, hasIcon = false)
                addSwitchRow(card, t, null, "Long-Press for Popup", "Tap opens music app · long-press expands", config.mediaPopupOnLongPress) {
                    applyConfig(config.copy(mediaPopupOnLongPress = it))
                }
                addInsetDivider(card, t, hasIcon = false)
                addActionRow(card, t, "music", t.bgHigh, t.accent, "Play/Pause Button Tuning", "Size, corner shape, border & offset", null) {
                    showPlayButtonTuningDialog()
                }
            }
        }

        addSectionTitle("Tiles & Sliders", t)
        addGroupCard(null) { card ->
            addSwitchRow(card, t, null, "Volume & Brightness Sliders", "Vertical capsule sliders inside the grid", config.showVerticalSliders) {
                applyConfig(config.copy(showVerticalSliders = it))
            }
            addInsetDivider(card, t, hasIcon = false)
            addLabeledSegmented(card, "Slider Style", QsConfig.sliderStyleNames, config.sliderStyle, t) { idx ->
                applyConfig(config.copy(sliderStyle = idx), immediateSave = true)
            }
            addInsetDivider(card, t, hasIcon = false)
            addSliderRow(card, "Tile Corner Shape", config.tileRadius.coerceAtMost(60), 0, 60, "dp", t, circleThreshold = 56) { v ->
                applyConfig(config.copy(tileRadius = if (v >= 56) 999 else v))
            }
            addInsetDivider(card, t, hasIcon = false)
            addSwitchRow(card, t, null, "Labels on 1×1 Tiles", "Show compact text inside circular tiles", config.tileShowLabel) {
                applyConfig(config.copy(tileShowLabel = it))
            }
            addInsetDivider(card, t, hasIcon = false)
            addSwitchRow(card, t, null, "Subtitles on 2×1 Pills", "Show Wi-Fi SSID & Bluetooth status", config.pillShowSubtitle) {
                applyConfig(config.copy(pillShowSubtitle = it))
            }
            addInsetDivider(card, t, hasIcon = false)
            addSwitchRow(card, t, null, "Haptic Feedback", "Crisp ticks on tiles & sliders", config.sliderHaptics) {
                applyConfig(config.copy(sliderHaptics = it))
            }
            addInsetDivider(card, t, hasIcon = false)
            addSwitchRow(card, t, null, "Press Scale Physics", "Subtle tactile squeeze on touch", config.areaPressScale) {
                applyConfig(config.copy(areaPressScale = it))
            }
        }
    }

    // =========================================================================
    // TAB 2 — SYSTEM (Short QS, Landscape, Torch, Updates, Backup, Troubleshooting)
    // =========================================================================
    private fun buildSystemTab() {
        val t = tokens()

        addSectionTitle("Short QS (Single Swipe)", t)
        addGroupCard(null) { card ->
            addSwitchRow(card, t, null, "Customize Short QS", "Bento widgets on single notification pull", config.showBentoQqs) {
                applyConfig(config.copy(showBentoQqs = it), rerenderTab = true)
            }
            if (config.showBentoQqs) {
                addInsetDivider(card, t, hasIcon = false)
                addSwitchRow(card, t, null, "Pull Notifications Up", "Remove dead space below Short QS", config.qqsCollapseEmptySpace) {
                    applyConfig(config.copy(qqsCollapseEmptySpace = it))
                }
                addInsetDivider(card, t, hasIcon = false)
                addSwitchRow(card, t, null, "Extra 4-Icon Row", "Quick circular row under Short QS", config.qqsShowIconRow) {
                    applyConfig(config.copy(qqsShowIconRow = it))
                }
                addInsetDivider(card, t, hasIcon = false)
                addSliderRow(card, "Notification Gap", config.qqsBottomGap, 0, 48, "dp", t) { v ->
                    applyConfig(config.copy(qqsBottomGap = v))
                }
            }
        }

        addSectionTitle("Grid & Landscape", t)
        addGroupCard(null) { card ->
            addSwitchRow(card, t, null, "Horizontal Paged Full QS", "Swipe pages left/right instead of scrolling", config.qsHorizontalPaging) {
                applyConfig(config.copy(qsHorizontalPaging = it))
            }
            addInsetDivider(card, t, hasIcon = false)
            addSliderRow(card, "Rows per Page", config.qsRowsPerPage, 3, 7, "", t) { v ->
                applyConfig(config.copy(qsRowsPerPage = v))
            }
            addInsetDivider(card, t, hasIcon = false)
            addLabeledSegmented(card, "Columns", listOf("4 Columns", "5 Columns"), if (config.columns == 5) 1 else 0, t) { idx ->
                applyConfig(config.copy(columns = if (idx == 1) 5 else 4), immediateSave = true)
            }
            addInsetDivider(card, t, hasIcon = false)
            addSwitchRow(card, t, null, "Landscape Split-Shade", "QS left · Notifications right (restart UI)", config.landscapeSplitShade) {
                applyConfig(config.copy(landscapeSplitShade = it), immediateSave = true)
            }
            addInsetDivider(card, t, hasIcon = false)
            addActionRow(card, t, "tune", t.bgHigh, t.accent, "Header & Spacing", "Header buttons, gaps, padding & widget heights", null) {
                showHeaderAndSpacingDialog()
            }
        }

        addSectionTitle("Torch Popup", t)
        addGroupCard(null) { card ->
            addSwitchRow(card, t, null, "Themed Torch Slider", "System-matched torch brightness popup", config.customTorchDialog) {
                applyConfig(config.copy(customTorchDialog = it), immediateSave = true)
            }
            addInsetDivider(card, t, hasIcon = false)
            addSliderRow(card, "Default Brightness", config.torchIntensityPercent, 10, 100, "%", t) { v ->
                applyConfig(config.copy(torchIntensityPercent = v))
            }
            addInsetDivider(card, t, hasIcon = false)
            addActionRow(card, t, "torch", t.bgHigh, t.accent, "Preview Torch Popup", "Test live flashlight intensity dialog", null) {
                previewTorchDialog()
            }
        }

        addSectionTitle("Updates", t)
        addGroupCard(null) { card ->
            val tokenSet = AppUpdater.getToken(this).isNotEmpty()
            val updHeader = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(14), dp(16), dp(10))
            }
            updHeader.addView(iconBadge("update", t.accentContainer, t.onAccentContainer, t), LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(12) })
            val utxt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            utxt.addView(TextView(this).apply {
                text = "Axion QS Bento v${BuildConfig.VERSION_NAME}"
                setTextColor(t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            })
            utxt.addView(TextView(this).apply {
                text = "Build ${BuildConfig.VERSION_CODE} · " + if (tokenSet) "Token saved" else "Public APK mirror"
                setTextColor(t.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            })
            updHeader.addView(utxt, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(updHeader)

            val btnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(16), 0, dp(16), dp(12))
            }
            btnRow.addView(makePillButton(if (checkingUpdate) "Checking…" else "Check for Updates", t.accent, t.accentInk) {
                runUpdateCheck(manual = true)
            }, LinearLayout.LayoutParams(0, dp(38), 1.35f).apply { marginEnd = dp(8) })
            btnRow.addView(makePillButton("Releases", t.bgHigh, t.textPrimary) {
                openReleasesInBrowser(AppUpdater.RELEASES_PAGE_URL)
            }, LinearLayout.LayoutParams(0, dp(38), 0.75f))
            card.addView(btnRow)

            addInsetDivider(card, t, hasIcon = false)
            addSwitchRow(card, t, null, "Auto-Check Every 6h", "Silently check GitHub Releases on app open", AppUpdater.isAutoCheckEnabled(this)) {
                AppUpdater.setAutoCheckEnabled(this, it)
            }
            addInsetDivider(card, t, hasIcon = false)
            addActionRow(card, t, "layers", t.bgHigh, t.textSecondary, "Private Repo Token", if (tokenSet) "Configured locally" else "Optional · not needed for public mirror", null) {
                showPrivateRepoTokenDialog()
            }
        }

        addSectionTitle("Backup", t)
        addGroupCard(null) { card ->
            val bRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(16), dp(14), dp(16), dp(14))
            }
            bRow.addView(makePillButton("Export JSON", t.bgHigh, t.textPrimary) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Axion QS Bento Config", config.toJson()))
                toast("Config copied to clipboard")
            }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(8) })
            bRow.addView(makePillButton("Import JSON", t.bgHigh, t.textPrimary) {
                showImportDialog()
            }, LinearLayout.LayoutParams(0, dp(38), 1f))
            card.addView(bRow)
        }

        addSectionTitle("Troubleshooting", t)
        addGroupCard(null) { card ->
            addSwitchRow(card, t, null, "Accidental Touch Guard", "Lock slider axis & ignore stray taps", config.accidentalTouchGuard) {
                applyConfig(config.copy(accidentalTouchGuard = it), immediateSave = true)
            }
            addInsetDivider(card, t, hasIcon = false)
            addSwitchRow(card, t, null, "Crash-Loop Watchdog", "Auto-pause after 3 crashes in 30s", config.crashGuardEnabled) {
                applyConfig(config.copy(crashGuardEnabled = it))
            }
            addInsetDivider(card, t, hasIcon = false)
            addSwitchRow(card, t, null, "Force Stock QS", "Temporarily show PixelOS stock QS", config.forceBypass) {
                applyConfig(config.copy(forceBypass = it), immediateSave = true)
            }
            addInsetDivider(card, t, hasIcon = false)
            addSwitchRow(card, t, null, "Micro-Trace Logging", "Record every micro UI & layout change", config.microLogEnabled) {
                MicroLogger.setEnabled(it)
                applyConfig(config.copy(microLogEnabled = it), immediateSave = true)
            }
            addInsetDivider(card, t, hasIcon = true)
            addActionRow(card, t, "info", t.bgHigh, t.accent, "SystemUI Diagnostics", "Hook status, sizes & expansion snapshot", null) {
                showDiagnosticsDialog()
            }
            addInsetDivider(card, t, hasIcon = true)
            val kb = MicroLogger.fileSizeBytes(this) / 1024L
            addActionRow(card, t, "log", t.bgHigh, t.accent, "Micro-Trace Logs", "Filter & copy captured micro-events", "${kb} KB") {
                showMicroLogsDialog()
            }
            addInsetDivider(card, t, hasIcon = true)
            addActionRow(card, t, "shield", t.bgHigh, t.warn, "Reset Safe Mode", "Clear CrashGuard lock & restore Bento QS", null) {
                resetSafeMode()
            }
        }
    }

    // =========================================================================
    // REUSABLE M3 EXPRESSIVE UI BUILDERS
    // =========================================================================
    private fun addCardMargin(v: View) {
        contentColumn.addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        })
    }

    private fun addSectionTitle(title: String, t: M3Tokens) {
        contentColumn.addView(TextView(this).apply {
            text = title
            setTextColor(t.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = 0.02f
            setPadding(dp(12), dp(8), dp(12), dp(6))
        })
    }

    private fun addGroupCard(parent: LinearLayout? = null, builder: (LinearLayout) -> Unit) {
        val t = tokens()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = m3Rounded(t.bgCard, dpF(24), dp(1), t.stroke)
            clipToOutline = true
        }
        builder(card)
        val target = parent ?: contentColumn
        target.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        })
    }

    private fun addInsetDivider(card: LinearLayout, t: M3Tokens, hasIcon: Boolean) {
        val line = View(this).apply { setBackgroundColor(t.divider) }
        card.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
            marginStart = dp(if (hasIcon) 64 else 18)
            marginEnd = dp(18)
        })
    }

    private fun iconBadge(name: String, bg: Int, tint: Int, t: M3Tokens): FrameLayout =
        FrameLayout(this).apply {
            background = m3Rounded(bg, 999f)
            addView(UiIconView(this@MainActivity, name, tint), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        }

    private fun addActionRow(
        card: LinearLayout,
        t: M3Tokens,
        icon: String,
        iconBg: Int,
        iconTint: Int,
        title: String,
        subtitle: String,
        badge: String?,
        onClick: () -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = m3Ripple(Color.TRANSPARENT, t.ripple, 0f)
            setPadding(dp(16), dp(13), dp(14), dp(13))
            setOnClickListener { onClick() }
        }
        row.addView(iconBadge(icon, iconBg, iconTint, t), LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(12) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = title
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        if (subtitle.isNotEmpty()) {
            col.addView(TextView(this).apply {
                text = subtitle
                setTextColor(t.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, dp(1), 0, 0)
            })
        }
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        if (!badge.isNullOrEmpty()) {
            row.addView(TextView(this).apply {
                text = badge
                setTextColor(t.onAccentContainer)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                background = m3Rounded(t.accentContainer, 999f)
                setPadding(dp(9), dp(3), dp(9), dp(3))
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6)
            })
        }
        row.addView(UiIconView(this, "chevron", t.textTertiary), LinearLayout.LayoutParams(dp(16), dp(16)))
        card.addView(row)
    }

    private fun addSwitchRow(
        card: LinearLayout,
        t: M3Tokens,
        icon: String?,
        title: String,
        subtitle: String,
        checked: Boolean,
        onToggle: (Boolean) -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = m3Ripple(Color.TRANSPARENT, t.ripple, 0f)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        if (icon != null) {
            row.addView(iconBadge(icon, t.bgHigh, t.accent, t), LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(12) })
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = title
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        if (subtitle.isNotEmpty()) {
            col.addView(TextView(this).apply {
                text = subtitle
                setTextColor(t.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, dp(1), 0, 0)
            })
        }
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(12) })
        val sw = M3Switch(this, t).apply {
            setCheckedState(checked, animate = false)
            onCheckedChanged = onToggle
        }
        row.addView(sw)
        row.setOnClickListener { sw.toggle(notify = true) }
        card.addView(row)
    }

    private fun addSliderRow(
        card: LinearLayout,
        label: String,
        value: Int,
        min: Int,
        max: Int,
        unit: String,
        t: M3Tokens,
        circleThreshold: Int = -1,
        onChange: (Int) -> Unit
    ) {
        fun fmt(v: Int): String = if (circleThreshold > 0 && v >= circleThreshold) "Circle" else "$v$unit"
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(10))
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(2))
        }
        top.addView(TextView(this).apply {
            text = label
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val valBadge = TextView(this).apply {
            text = fmt(value)
            setTextColor(t.onAccentContainer)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = m3Rounded(t.accentContainer, 999f)
            setPadding(dp(10), dp(3), dp(10), dp(3))
        }
        top.addView(valBadge)
        wrap.addView(top)

        val slider = M3Slider(this, t, min, max).apply {
            setSliderValue(value)
            onValueChanged = { v, fromUser ->
                valBadge.text = fmt(v)
                if (fromUser) onChange(v)
            }
        }
        wrap.addView(slider, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(32)))
        card.addView(wrap)
    }

    private fun addQuickChips(
        card: LinearLayout,
        items: List<Pair<String, Int>>,
        activeVal: Int,
        t: M3Tokens,
        onSelect: (Int) -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), 0, dp(16), dp(12))
        }
        items.forEachIndexed { idx, (label, v) ->
            val sel = v == activeVal
            row.addView(
                makeMiniChip(label, sel, t) { onSelect(v) },
                LinearLayout.LayoutParams(0, dp(30), 1f).apply {
                    if (idx < items.lastIndex) marginEnd = dp(6)
                }
            )
        }
        card.addView(row)
    }

    private fun addLabeledSegmented(
        card: LinearLayout,
        label: String,
        options: List<String>,
        activeIdx: Int,
        t: M3Tokens,
        onSelect: (Int) -> Unit
    ) {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        wrap.addView(TextView(this).apply {
            text = label
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(0, 0, 0, dp(8))
        })
        val seg = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = m3Rounded(t.bgHigh, 999f)
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        val btns = mutableListOf<Button>()
        options.forEachIndexed { idx, text ->
            val sel = idx == activeIdx
            val b = Button(this).apply {
                this.text = text
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = if (sel) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                setTextColor(if (sel) t.accentInk else t.textSecondary)
                background = m3Rounded(if (sel) t.accent else Color.TRANSPARENT, 999f)
                setPadding(dp(8), 0, dp(8), 0)
                minHeight = 0
                minimumHeight = 0
                minWidth = 0
                minimumWidth = 0
                setOnClickListener {
                    btns.forEachIndexed { i, ob ->
                        val s = i == idx
                        ob.background = m3Rounded(if (s) t.accent else Color.TRANSPARENT, 999f)
                        ob.setTextColor(if (s) t.accentInk else t.textSecondary)
                        ob.typeface = if (s) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                    }
                    onSelect(idx)
                }
            }
            btns.add(b)
            seg.addView(b, LinearLayout.LayoutParams(0, dp(34), 1f))
        }
        wrap.addView(seg)
        card.addView(wrap)
    }

    private fun addScrollableChoiceRow(
        card: LinearLayout,
        label: String,
        options: List<String>,
        activeIdx: Int,
        t: M3Tokens,
        onSelect: (Int) -> Unit
    ) {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        wrap.addView(TextView(this).apply {
            text = label
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(0, 0, 0, dp(8))
        })
        val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btns = mutableListOf<Button>()
        options.forEachIndexed { idx, name ->
            val sel = idx == activeIdx
            val b = Button(this).apply {
                text = name
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = if (sel) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                setTextColor(if (sel) t.accentInk else t.textPrimary)
                background = m3Ripple(if (sel) t.accent else t.bgHigh, t.ripple, 999f)
                setPadding(dp(14), 0, dp(14), 0)
                minHeight = 0
                minimumHeight = 0
                minWidth = 0
                minimumWidth = 0
                setOnClickListener {
                    btns.forEachIndexed { i, ob ->
                        val s = i == idx
                        ob.background = m3Ripple(if (s) t.accent else t.bgHigh, t.ripple, 999f)
                        ob.setTextColor(if (s) t.accentInk else t.textPrimary)
                        ob.typeface = if (s) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                    }
                    onSelect(idx)
                }
            }
            btns.add(b)
            row.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply {
                marginEnd = dp(8)
            })
        }
        scroll.addView(row)
        wrap.addView(scroll)
        card.addView(wrap)
    }

    private fun makePillButton(label: String, bg: Int, fg: Int, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = m3Ripple(bg, tokens().ripple, 999f)
            setPadding(dp(14), 0, dp(14), 0)
            minHeight = 0
            minimumHeight = 0
            minWidth = 0
            minimumWidth = 0
            stateListAnimator = null
            setOnClickListener { onClick() }
        }

    private fun makeMiniChip(label: String, selected: Boolean, t: M3Tokens, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(if (selected) t.accentInk else t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = if (selected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
            background = m3Ripple(if (selected) t.accent else t.bgHigh, t.ripple, 999f)
            setPadding(dp(10), 0, dp(10), 0)
            minHeight = 0
            minimumHeight = 0
            minWidth = 0
            minimumWidth = 0
            stateListAnimator = null
            setOnClickListener { onClick() }
        }

    private fun addHexRow(card: LinearLayout, label: String, hex: String, t: M3Tokens, onSave: (String) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        row.addView(TextView(this).apply {
            text = label
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(View(this).apply {
            background = m3Rounded(QsConfig.parseColorSafe(hex, t.accent), dpF(8), dp(1), t.stroke)
        }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(8) })
        row.addView(makeMiniChip(hex, false, t) {
            val input = EditText(this).apply {
                setText(hex)
                inputType = InputType.TYPE_CLASS_TEXT
            }
            AlertDialog.Builder(this)
                .setTitle(label)
                .setMessage("Enter hex color (e.g. #A8D8FF)")
                .setView(input)
                .setPositiveButton("Apply") { _, _ ->
                    val next = input.text.toString().trim()
                    if (runCatching { Color.parseColor(next) }.isSuccess) {
                        onSave(next)
                    } else {
                        toast("Invalid hex color")
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)))
        card.addView(row)
    }

    // =========================================================================
    // CLEAN DRILL-DOWN DIALOGS (Progressive Disclosure)
    // =========================================================================
    private fun showCustomColorsDialog() {
        val t = tokens()
        val scroll = ScrollView(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        addHexRow(col, "Accent Color", config.accentColor, t) { applyConfig(config.copy(accentColor = it), immediateSave = true) }
        addHexRow(col, "Active Icon", config.activeIconColor, t) { applyConfig(config.copy(activeIconColor = it), immediateSave = true) }
        addHexRow(col, "Inactive Surface", config.inactiveSurfaceColor, t) { applyConfig(config.copy(inactiveSurfaceColor = it), immediateSave = true) }
        addHexRow(col, "Slider Track", config.sliderTrackColor, t) { applyConfig(config.copy(sliderTrackColor = it), immediateSave = true) }
        addHexRow(col, "Panel Tint", config.panelTintColor, t) { applyConfig(config.copy(panelTintColor = it), immediateSave = true) }
        scroll.addView(col)
        AlertDialog.Builder(this)
            .setTitle("Custom Colors")
            .setView(scroll)
            .setNegativeButton("Done", null)
            .show()
    }

    private fun showPlayButtonTuningDialog() {
        val t = tokens()
        val scroll = ScrollView(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(8))
        }
        addScrollableChoiceRow(col, "Position", QsConfig.mediaPlayBtnPosNames, config.mediaPlayBtnPos, t) { idx ->
            applyConfig(config.copy(mediaPlayBtnPos = idx), immediateSave = true)
        }
        addSliderRow(col, "Icon Size", config.mediaPlayBtnIconSize, 10, 28, "dp", t) { applyConfig(config.copy(mediaPlayBtnIconSize = it)) }
        addSliderRow(col, "Button Width", config.mediaPlayBtnWidth, 24, 64, "dp", t) { applyConfig(config.copy(mediaPlayBtnWidth = it)) }
        addSliderRow(col, "Button Height", config.mediaPlayBtnHeight, 22, 56, "dp", t) { applyConfig(config.copy(mediaPlayBtnHeight = it)) }
        addSliderRow(col, "Corner Radius", config.mediaPlayBtnRadius.coerceAtMost(32), 0, 32, "dp", t, circleThreshold = 28) {
            applyConfig(config.copy(mediaPlayBtnRadius = if (it >= 28) 999 else it))
        }
        addSliderRow(col, "Border Width", config.mediaPlayBtnBorderWidth, 0, 4, "dp", t) { applyConfig(config.copy(mediaPlayBtnBorderWidth = it)) }
        addSliderRow(col, "Border Opacity", config.mediaPlayBtnBorderAlpha, 0, 255, "", t) { applyConfig(config.copy(mediaPlayBtnBorderAlpha = it)) }
        addHexRow(col, "Border Color", config.mediaPlayBtnBorderColor, t) { applyConfig(config.copy(mediaPlayBtnBorderColor = it), immediateSave = true) }
        addSliderRow(col, "Horizontal Offset (X)", config.mediaPlayBtnOffsetX, -60, 60, "dp", t) { applyConfig(config.copy(mediaPlayBtnOffsetX = it)) }
        addSliderRow(col, "Vertical Offset (Y)", config.mediaPlayBtnOffsetY, -60, 60, "dp", t) { applyConfig(config.copy(mediaPlayBtnOffsetY = it)) }
        scroll.addView(col)
        AlertDialog.Builder(this)
            .setTitle("Play/Pause Button Tuning")
            .setView(scroll)
            .setNegativeButton("Done", null)
            .show()
    }

    private fun showHeaderAndSpacingDialog() {
        val t = tokens()
        val scroll = ScrollView(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(8))
        }
        addSwitchRow(col, t, null, "Show Header Buttons", "Edit / Settings / More row in portrait", config.showHeader) {
            applyConfig(config.copy(showHeader = it))
        }
        addSwitchRow(col, t, null, "Show Date Label", "Compact date beside header buttons", config.showHeaderDate) {
            applyConfig(config.copy(showHeaderDate = it))
        }
        addSwitchRow(col, t, null, "Auto-Clear Top Bar", "Automatically push below status bar", config.autoClearHeader) {
            applyConfig(config.copy(autoClearHeader = it))
        }
        addSliderRow(col, "Outer Padding (L/R)", config.outerPaddingH, 6, 32, "dp", t) { applyConfig(config.copy(outerPaddingH = it)) }
        addSliderRow(col, "Horizontal Gap", config.gapH, 4, 24, "dp", t) { applyConfig(config.copy(gapH = it)) }
        addSliderRow(col, "Vertical Gap", config.gapV, 4, 24, "dp", t) { applyConfig(config.copy(gapV = it)) }
        addSliderRow(col, "Extra Top Offset", config.extraTopOffset, 0, 48, "dp", t) { applyConfig(config.copy(extraTopOffset = it)) }
        addSliderRow(col, "Media Card Height", config.mediaHeight, 120, 240, "dp", t) { applyConfig(config.copy(mediaHeight = it)) }
        addSliderRow(col, "Pill Height", config.pillHeight, 56, 110, "dp", t) { applyConfig(config.copy(pillHeight = it)) }
        addSliderRow(col, "Slider Height", config.sliderHeight, 120, 260, "dp", t) { applyConfig(config.copy(sliderHeight = it)) }
        addSliderRow(col, "QQS Top Padding", config.qqsTopPadding, 24, 96, "dp", t) { applyConfig(config.copy(qqsTopPadding = it)) }
        addSliderRow(col, "QQS Extra Row Height", config.qqsTileHeight, 48, 84, "dp", t) { applyConfig(config.copy(qqsTileHeight = it)) }
        scroll.addView(col)
        AlertDialog.Builder(this)
            .setTitle("Header & Spacing")
            .setView(scroll)
            .setNegativeButton("Done", null)
            .show()
    }

    private fun readSystemTileSpecs(): List<String> {
        val raw = runCatching {
            Settings.Secure.getString(contentResolver, "sysui_qs_tiles")
        }.getOrNull().orEmpty()
        return raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    private fun showExpandedPreviewDialog() {
        val t = tokens()
        val scroll = ScrollView(this).apply {
            setBackgroundColor(if (t.isDark) Color.parseColor("#0A0F13") else Color.parseColor("#DCE5EE"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val bigPreview = BentoPreviewView(this).apply {
            systemSpecs = readSystemTileSpecs()
            this.previewQqs = this@MainActivity.previewQqs
            this.previewLandscape = this@MainActivity.previewLandscape
            config = this@MainActivity.config
        }
        scroll.addView(bigPreview, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val label = (if (previewQqs) "Short QS" else "Full QS") + (if (previewLandscape) " · Landscape" else " · Portrait")
        AlertDialog.Builder(this)
            .setTitle("$label Preview")
            .setView(scroll)
            .setPositiveButton("Edit Tiles") { _, _ -> startActivity(Intent(this, TileEditorActivity::class.java)) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showDiagnosticsDialog() {
        val t = tokens()
        val (status, diag, _) = ConfigStore.getLastStatus(this)
        val fullReport = "$status\n\n$diag"
        val scroll = ScrollView(this).apply { setPadding(dp(18), dp(10), dp(18), dp(6)) }
        scroll.addView(TextView(this).apply {
            text = fullReport
            typeface = Typeface.MONOSPACE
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
        val t = tokens()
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
            typeface = Typeface.MONOSPACE
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(this).apply {
            background = m3Rounded(t.bgRoot, dpF(14))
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
                btn.background = m3Ripple(if (sel) t.accent else t.bgHigh, t.ripple, 999f)
                btn.setTextColor(if (sel) t.accentInk else t.textSecondary)
            }
            val shownCount = if (activeCat == "ALL") allLines.size else allLines.count { it.contains("[$activeCat]") }
            metaTv.text = "Showing $shownCount / ${allLines.size} lines (${totalBytes / 1024L} KB) · logging=${config.microLogEnabled}"
            logTv.text = filteredText()
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }

        val raw = MicroLogger.readRecent(this, 260_000)
        totalBytes = MicroLogger.fileSizeBytes(this)
        allLines = if (raw.isBlank()) emptyList() else raw.trimEnd().lines()

        categories.forEach { cat ->
            val btn = makeMiniChip(cat, cat == activeCat, t) {
                activeCat = cat
                renderFilter()
            }
            chipViews.add(cat to btn)
            chipRow.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply {
                marginEnd = dp(6)
            })
        }
        renderFilter()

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
                MicroLogger.clearLocal(this)
                toast("Micro-trace logs cleared")
                renderActiveTab()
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
                    applyConfig(imported, immediateSave = true, rebuildThemeIfChanged = true, rerenderTab = true)
                    toast("Imported config")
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
                    refreshStatusPill()
                    renderActiveTab()
                }
            }
        }.start()
    }

    private fun restartSystemUi() {
        toast("Restarting SystemUI...")
        Thread {
            val result = runCatching {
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
            val cm = getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            var camId: String? = null
            var maxLvl = 1
            if (cm != null) {
                for (id in cm.cameraIdList) {
                    val chars = cm.getCameraCharacteristics(id)
                    val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                    val facing = chars.get(CameraCharacteristics.LENS_FACING)
                    if (hasFlash && facing == CameraCharacteristics.LENS_FACING_BACK) {
                        camId = id
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            maxLvl = runCatching {
                                chars.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
                            }.getOrDefault(1)
                        }
                        break
                    }
                }
            }
            val safeMax = maxLvl.coerceAtLeast(1)
            val initLvl = ((config.torchIntensityPercent.coerceIn(10, 100) / 100f) * safeMax).roundToInt().coerceIn(1, safeMax)
            var localOn = false
            var previewCb: CameraManager.TorchCallback? = null
            if (cm != null && camId != null) {
                val targetId = camId
                val cb = object : CameraManager.TorchCallback() {
                    override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                        if (cameraId == targetId) localOn = enabled
                    }
                    override fun onTorchModeUnavailable(cameraId: String) {
                        if (cameraId == targetId) localOn = false
                    }
                }
                val registered = runCatching {
                    cm.registerTorchCallback(cb, Handler(Looper.getMainLooper()))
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
        if (manual && activeTab == 2) renderActiveTab()
        AppUpdater.checkForUpdate(this, isManual = manual) { result ->
            checkingUpdate = false
            if (isFinishing || isDestroyed) return@checkForUpdate
            when (result) {
                is AppUpdater.CheckResult.UpdateAvailable -> {
                    pendingUpdateInfo = result.info
                    if (activeTab == 0 || activeTab == 2) renderActiveTab()
                    if (manual || !updatePromptShown) {
                        updatePromptShown = true
                        showUpdateDialog(result.info)
                    }
                }
                is AppUpdater.CheckResult.UpToDate -> {
                    pendingUpdateInfo = null
                    if (manual) {
                        renderActiveTab()
                        val latestNote = result.latestTag?.let { " (latest: $it)" }.orEmpty()
                        toast("You're up to date: v${result.currentVersion}$latestNote")
                    }
                }
                is AppUpdater.CheckResult.AuthRequired -> {
                    if (manual) {
                        renderActiveTab()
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
                        renderActiveTab()
                        toast("Update check failed: ${result.message}")
                    }
                }
            }
        }
    }

    private fun showUpdateDialog(info: AppUpdater.UpdateInfo) {
        val t = tokens()
        val bodyCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }
        val sz = AppUpdater.formatBytes(info.sizeBytes)
        bodyCol.addView(TextView(this).apply {
            text = "v${BuildConfig.VERSION_NAME} → ${info.tagName}" + (if (sz.isNotEmpty()) "  ·  $sz" else "") +
                (if (!info.sha256Hex.isNullOrBlank()) "\nSHA-256 verified automatically" else "")
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, 0, 0, dp(10))
        })

        val notesScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(180))
        }
        notesScroll.addView(TextView(this).apply {
            text = info.notes.ifBlank { "New release available on GitHub." }
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setLineSpacing(2f * density, 1.05f)
        })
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
                if (activeTab == 0) renderActiveTab()
                toast("Skipped ${info.tagName}")
            }
            .setNegativeButton("Later", null)
            .create()

        dialog.setOnShowListener {
            val posBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val neuBtn = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            posBtn.setOnClickListener {
                if (readyToInstall) {
                    if (!AppUpdater.launchInstaller(this)) {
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
                                if (!AppUpdater.launchInstaller(this)) {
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
                text = "Only needed if ${AppUpdater.REPO_OWNER}/${AppUpdater.REPO_NAME} is private. Stored locally and sent only to api.github.com."
                setTextColor(tokens().textSecondary)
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
                if (activeTab == 2) renderActiveTab()
                toast(if (AppUpdater.getToken(this).isNotEmpty()) "Token saved locally" else "Token cleared")
            }
            .setNeutralButton("Clear") { _, _ ->
                AppUpdater.setToken(this, "")
                if (activeTab == 2) renderActiveTab()
                toast("Token cleared")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openReleasesInBrowser(url: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            toast("Unable to open browser: ${it.message}")
        }
    }

    private fun toast(msg: String) =
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
