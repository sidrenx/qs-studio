package com.qsstudio.app.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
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
import com.qsstudio.app.BuildConfig
import com.qsstudio.app.config.ConfigStore
import com.qsstudio.app.config.CustomPreset
import com.qsstudio.app.config.MicroLogger
import com.qsstudio.app.config.PresetStore
import com.qsstudio.app.config.QsConfig
import com.qsstudio.app.update.AppUpdater
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Companion app crafted after authentic Android 16/17 PixelOS Settings (M3 Expressive):
 *  - Borderless tonal segmented item groups (22dp outer / 4dp inner corners, 2dp seams)
 *  - Instant Surface Style switch: Tonal (no border) | Outline (1dp hairline) | Flat (canvas dividers)
 *  - Grounded M3 bottom navigation bar (Home | Style | System), zero floating pill clutter
 *  - Restrained neutral palette, calm typography, tabular slider readouts, zero redundant icon badges
 */
class MainActivity : Activity() {

    private lateinit var config: QsConfig
    private lateinit var rootContainer: LinearLayout
    private lateinit var contentScroll: ScrollView
    private lateinit var contentColumn: LinearLayout
    private lateinit var statusLine: TextView
    private var livePreview: BentoPreviewView? = null

    private data class NavItem(
        val pill: FrameLayout,
        val icon: UiIconView,
        val label: TextView,
        val iconName: String
    )
    private val navItems = mutableListOf<NavItem>()

    private var activeTab = 0 // 0=Home, 1=Style, 2=System
    private var savedScrollY = 0
    private var surfaceStyle = SurfaceStyle.TONAL
    private var activePresetName: String = "Bento Classic"
    private var previewExpanded = true
    private var previewQqs = false
    private var previewLandscape = false
    private var lastIsDark = true
    private var lastIsLandscape = false
    private var pendingUpdateInfo: AppUpdater.UpdateInfo? = null
    private var updatePromptShown = false
    private var checkingUpdate = false

    private val saveHandler = Handler(Looper.getMainLooper())
    private var pendingSaveRunnable: Runnable? = null

    private val appPrefs by lazy { getSharedPreferences("axion_qs_app_state", Context.MODE_PRIVATE) }
    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Int): Int = (v * density).roundToInt()
    private fun dpF(v: Int): Float = v * density

    private fun tokens(): M3Tokens = M3Tokens.of(config.isDarkResolved(this))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        config = ConfigStore.loadConfig(this)
        surfaceStyle = SurfaceStyle.fromIndex(appPrefs.getInt("app_surface_style", SurfaceStyle.TONAL.index))
        activePresetName = appPrefs.getString("active_preset_name", "Bento Classic").orEmpty().ifBlank { "Custom" }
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
        refreshStatusLine()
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

    private fun setSurfaceStyle(style: SurfaceStyle) {
        if (surfaceStyle == style) return
        surfaceStyle = style
        appPrefs.edit().putInt("app_surface_style", style.index).apply()
        buildShell()
    }

    private fun setActivePreset(name: String) {
        activePresetName = name
        appPrefs.edit().putString("active_preset_name", name).apply()
    }

    private fun applyConfig(
        newCfg: QsConfig,
        immediateSave: Boolean = false,
        rebuildThemeIfChanged: Boolean = false,
        rerenderTab: Boolean = false,
        fromPreset: Boolean = false
    ) {
        val oldDark = lastIsDark
        if (!fromPreset && activePresetName != "Custom" && newCfg != config) {
            setActivePreset("Custom")
        }
        config = newCfg
        livePreview?.config = newCfg
        refreshStatusLine()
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
        if (::contentScroll.isInitialized) {
            savedScrollY = contentScroll.scrollY
        }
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

        // ---- CALM, SPACIOUS PIXEL SETTINGS HEADER ----
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(if (lastIsLandscape) 12 else 20), dp(16), dp(if (lastIsLandscape) 8 else 12))
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(this).apply {
            text = "QS Studio"
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (lastIsLandscape) 20f else 25f)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            letterSpacing = -0.015f
        })
        statusLine = TextView(this).apply {
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(2), 0, 0)
            maxLines = 1
        }
        titleCol.addView(statusLine)
        topBar.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        // Quiet tonal Restart UI action (no 1dp border box!)
        val restartBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            val outlineW = if (surfaceStyle == SurfaceStyle.OUTLINE) dp(1) else 0
            background = m3Ripple(t.bgCard, t.ripple, 999f, outlineW, t.stroke)
            setPadding(dp(12), dp(8), dp(14), dp(8))
            addView(UiIconView(this@MainActivity, "refresh", t.textPrimary), LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(6) })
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

        // Subtle scroll-aware hairline under the header (fades in once scrolled)
        val topDivider = View(this).apply {
            setBackgroundColor(t.divider)
            alpha = 0f
        }
        rootContainer.addView(topDivider, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)))

        // ---- BODY ----
        contentScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            setOnScrollChangeListener { _, _, sy, _, _ ->
                topDivider.alpha = ((sy - dp(2)) / (14f * density)).coerceIn(0f, 1f)
            }
        }
        contentColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(24))
        }
        contentScroll.addView(contentColumn)

        if (lastIsLandscape) {
            val split = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(16), dp(4), dp(4), 0)
            }
            val landPreview = buildPreviewSection(t, forLandscape = true)
            split.addView(landPreview, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.43f).apply {
                marginEnd = dp(12)
                bottomMargin = dp(12)
            })
            split.addView(contentScroll, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.57f))
            rootContainer.addView(split, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            rootContainer.addView(contentScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }

        // ---- GROUNDED, BORDERLESS M3 BOTTOM NAVIGATION BAR ----
        val navDivider = View(this).apply {
            setBackgroundColor(if (surfaceStyle == SurfaceStyle.FLAT) t.divider else Color.TRANSPARENT)
        }
        rootContainer.addView(navDivider, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)))

        val navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(t.bgNav)
            setPadding(dp(12), dp(8), dp(12), dp(10))
        }
        listOf(
            Triple("Home", "home", 0),
            Triple("Style", "style", 1),
            Triple("System", "system", 2)
        ).forEach { (title, iconName, idx) ->
            val wrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                background = m3Ripple(Color.TRANSPARENT, t.ripple, dpF(16))
                setPadding(0, dp(2), 0, dp(2))
                setOnClickListener {
                    if (activeTab != idx) {
                        activeTab = idx
                        savedScrollY = 0
                        updateNavStyles(animatePill = true)
                        renderActiveTab(animate = true)
                        contentScroll.scrollTo(0, 0)
                        topDivider.alpha = 0f
                    }
                }
            }
            val pill = FrameLayout(this)
            val icon = UiIconView(this, iconName, t.textSecondary)
            pill.addView(icon, FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER))
            wrap.addView(pill, LinearLayout.LayoutParams(dp(64), dp(32)).apply { bottomMargin = dp(4) })
            val label = TextView(this).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                gravity = Gravity.CENTER
            }
            wrap.addView(label)
            navItems.add(NavItem(pill, icon, label, iconName))
            navBar.addView(wrap, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        rootContainer.addView(navBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        setContentView(rootContainer)
        rootContainer.requestApplyInsets()
        applySystemBars(t)
        updateNavStyles(animatePill = false)
        refreshStatusLine()
        renderActiveTab(animate = false)
        val restoreY = savedScrollY
        if (restoreY > 0) {
            contentScroll.post {
                if (!isFinishing && !isDestroyed) {
                    contentScroll.scrollTo(0, restoreY)
                    topDivider.alpha = ((restoreY - dp(2)) / (14f * density)).coerceIn(0f, 1f)
                }
            }
        }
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
                window.navigationBarColor = t.bgNav
            }
        }
    }

    private fun updateNavStyles(animatePill: Boolean = false) {
        val t = tokens()
        navItems.forEachIndexed { idx, item ->
            val sel = idx == activeTab
            item.pill.animate().cancel()
            item.pill.background = if (sel) m3Rounded(t.accentContainer, 999f) else null
            if (sel && animatePill) {
                item.pill.scaleX = 0.72f
                item.pill.alpha = 0.6f
                item.pill.animate()
                    .scaleX(1f)
                    .alpha(1f)
                    .setDuration(180L)
                    .setInterpolator(BentoMotion.emphasizedDecel)
                    .start()
            } else {
                item.pill.scaleX = 1f
                item.pill.alpha = 1f
            }
            item.icon.setIcon(item.iconName, if (sel) t.onAccentContainer else t.textSecondary)
            item.label.setTextColor(if (sel) t.textPrimary else t.textSecondary)
            item.label.typeface = Typeface.create(if (sel) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        }
    }

    private fun refreshStatusLine() {
        val t = tokens()
        val (status, _, ts) = ConfigStore.getLastStatus(this)
        val lower = status.lowercase(Locale.US)
        val isSafe = lower.contains("safe mode")
        val time = if (ts > 0L) SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts)) else ""
        statusLine.text = when {
            !config.enabled -> "Disabled · v${BuildConfig.VERSION_NAME}"
            config.forceBypass -> "Stock QS bypass active · v${BuildConfig.VERSION_NAME}"
            isSafe -> "Safe Mode active — reset below"
            lower.contains("active") -> "Active" + (if (time.isNotEmpty()) " since $time" else "") + " · v${BuildConfig.VERSION_NAME}"
            else -> "v${BuildConfig.VERSION_NAME}"
        }
        statusLine.setTextColor(
            when {
                isSafe || config.forceBypass -> t.warn
                else -> t.textSecondary
            }
        )
    }

    private fun renderActiveTab(animate: Boolean = false) {
        contentColumn.animate().cancel()
        contentColumn.removeAllViews()
        when (activeTab) {
            0 -> buildHomeTab()
            1 -> buildStyleTab()
            else -> buildSystemTab()
        }
        if (animate) {
            contentColumn.alpha = 0f
            contentColumn.translationY = 8f * density
            contentColumn.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(160L)
                .setInterpolator(BentoMotion.emphasizedDecel)
                .start()
        } else {
            contentColumn.alpha = 1f
            contentColumn.translationY = 0f
        }
    }

    // =========================================================================
    // TAB 0 — HOME
    // =========================================================================
    private fun buildHomeTab() {
        val t = tokens()
        val (status, _, _) = ConfigStore.getLastStatus(this)
        val inSafeMode = status.lowercase(Locale.US).contains("safe mode")

        if (inSafeMode) {
            val warnCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = m3Rounded(t.warnBg, dpF(22), if (surfaceStyle == SurfaceStyle.OUTLINE) dp(1) else 0, t.warn)
                setPadding(dp(18), dp(16), dp(18), dp(16))
            }
            warnCard.addView(TextView(this).apply {
                text = "Safe Mode Active"
                setTextColor(t.warn)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            })
            warnCard.addView(TextView(this).apply {
                text = status
                setTextColor(t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(0, dp(3), 0, dp(12))
            })
            warnCard.addView(
                makePillButton("Reset Safe Mode", t.warn, if (t.isDark) Color.parseColor("#2B110F") else Color.WHITE, t) { resetSafeMode() },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42))
            )
            addBlock(warnCard, topDp = 4)
        }

        pendingUpdateInfo?.let { info ->
            val updCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = m3Rounded(t.accentContainer, dpF(22))
                setPadding(dp(18), dp(16), dp(18), dp(16))
            }
            val sz = AppUpdater.formatBytes(info.sizeBytes)
            updCard.addView(TextView(this).apply {
                text = "Update available · ${info.tagName}"
                setTextColor(t.onAccentContainer)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            })
            updCard.addView(TextView(this).apply {
                text = "Installed v${BuildConfig.VERSION_NAME}" + if (sz.isNotEmpty()) "  ·  $sz" else ""
                setTextColor(t.onAccentContainer)
                alpha = 0.78f
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(0, dp(2), 0, dp(12))
            })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(makePillButton("Install", t.accent, t.accentInk, t) { showUpdateDialog(info) },
                LinearLayout.LayoutParams(0, dp(40), 1.3f).apply { marginEnd = dp(8) })
            row.addView(makePillButton("Later", t.bgCard, t.textPrimary, t) {
                pendingUpdateInfo = null
                renderActiveTab()
            }, LinearLayout.LayoutParams(0, dp(40), 0.7f))
            updCard.addView(row)
            addBlock(updCard, topDp = 4)
        }

        // Authentic Android 17 "Use Bento QS" master pill switch banner
        val masterBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val bg = if (config.enabled) t.accentContainer else t.bgCard
            val sw = if (!config.enabled && surfaceStyle == SurfaceStyle.OUTLINE) dp(1) else 0
            background = m3Ripple(bg, t.ripple, dpF(26), sw, t.stroke)
            setPadding(dp(20), dp(18), dp(18), dp(18))
            isClickable = true
        }
        val mTxt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mTxt.addView(TextView(this).apply {
            text = "Use Bento Quick Settings"
            setTextColor(if (config.enabled) t.onAccentContainer else t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        mTxt.addView(TextView(this).apply {
            val mode = QsConfig.themeModeNames.getOrElse(config.themeMode) { "Auto" }
            text = "${config.columns} × ${config.qsRowsPerPage} grid  ·  ${config.transparencyIntensity}% glass  ·  $mode"
            setTextColor(if (config.enabled) t.onAccentContainer else t.textSecondary)
            alpha = if (config.enabled) 0.78f else 1f
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(2), 0, 0)
        })
        masterBar.addView(mTxt, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(12) })
        val masterSw = M3Switch(this, t).apply {
            setCheckedState(config.enabled, animate = false)
            onCheckedChanged = { on -> applyConfig(config.copy(enabled = on), immediateSave = true, rerenderTab = true) }
        }
        masterBar.addView(masterSw)
        masterBar.setOnClickListener { masterSw.toggle(notify = true) }
        addBlock(masterBar, topDp = 4)

        // Primary action group
        addSectionGroup(null, t) {
            actionItem("Edit tiles & layout", "Open drag-and-resize editor, or long-press directly in QS", null) {
                startActivity(Intent(this@MainActivity, TileEditorActivity::class.java))
            }
        }

        // Collapsible Live Preview in Portrait
        if (!lastIsLandscape) {
            addBlock(buildPreviewSection(t, forLandscape = false), topDp = 16)
        }

        // Presets directly on canvas (no card-inside-card!)
        addSectionHeader("Presets · $activePresetName", t, topDp = 22)
        val pScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            setPadding(0, dp(2), 0, dp(4))
        }
        val pRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        QsConfig.presets.forEachIndexed { idx, (name, presetCfg) ->
            val sel = activePresetName == name
            val bg = if (sel) t.accentContainer else t.bgCard
            val fg = if (sel) t.onAccentContainer else t.textPrimary
            val outline = if (!sel && surfaceStyle == SurfaceStyle.OUTLINE) dp(1) else 0
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                background = m3Ripple(bg, t.ripple, 999f, outline, t.stroke)
                setPadding(dp(if (sel) 12 else 16), 0, dp(16), 0)
                if (sel) {
                    addView(UiIconView(this@MainActivity, "check", fg), LinearLayout.LayoutParams(dp(15), dp(15)).apply {
                        marginEnd = dp(6)
                    })
                }
                addView(TextView(this@MainActivity).apply {
                    text = name
                    setTextColor(fg)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = Typeface.create(if (sel) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
                    maxLines = 1
                })
                setOnClickListener {
                    setActivePreset(name)
                    applyConfig(
                        presetCfg.copy(
                            enabled = config.enabled,
                            crashGuardEnabled = config.crashGuardEnabled,
                            microLogEnabled = config.microLogEnabled,
                            forceBypass = config.forceBypass
                        ),
                        immediateSave = true,
                        rebuildThemeIfChanged = true,
                        rerenderTab = true,
                        fromPreset = true
                    )
                    toast("Applied $name")
                }
            }
            pRow.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).apply {
                if (idx < QsConfig.presets.size - 1) marginEnd = dp(8)
            })
        }
        pScroll.addView(pRow)
        contentColumn.addView(pScroll)

        // Custom Presets Builder & Share group
        val customPresets = PresetStore.loadAll(this)
        addSectionGroup("Preset studio", t) {
            actionItem(
                "Save current as preset",
                "Snapshot your current panel style and layout to reuse or share",
                null
            ) {
                showSavePresetDialog()
            }
            actionItem(
                "Manage & share presets",
                if (customPresets.isEmpty()) "Import a friend's preset JSON or browse saved ones"
                else "${customPresets.size} saved · Apply, export JSON, share or delete",
                if (customPresets.isEmpty()) null else "${customPresets.size}"
            ) {
                showPresetsManagerDialog()
            }
        }
    }

    private fun shareText(title: String, text: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, title)
                putExtra(Intent.EXTRA_TEXT, text)
            }
            startActivity(Intent.createChooser(intent, title))
        }.onFailure {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(title, text))
            toast("Copied preset JSON to clipboard")
        }
    }

    private fun showSavePresetDialog() {
        val t = tokens()
        val nameEt = EditText(this).apply {
            hint = "Preset name (e.g. Clean Glass)"
            setTextColor(t.textPrimary)
            setHintTextColor(t.textTertiary)
            setSingleLine(true)
        }
        val authorEt = EditText(this).apply {
            hint = "Author (optional)"
            setTextColor(t.textPrimary)
            setHintTextColor(t.textTertiary)
            setSingleLine(true)
        }
        val descEt = EditText(this).apply {
            hint = "Short note (optional)"
            setTextColor(t.textPrimary)
            setHintTextColor(t.textTertiary)
            setSingleLine(true)
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), 0)
            addView(nameEt)
            addView(authorEt, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
            addView(descEt, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        styleAndShow(
            AlertDialog.Builder(this)
                .setTitle("Save current preset")
                .setView(wrap)
                .setPositiveButton("Save") { _, _ ->
                    val name = nameEt.text?.toString()?.trim().orEmpty()
                    if (name.isEmpty()) {
                        toast("Enter a preset name")
                        return@setPositiveButton
                    }
                    if (QsConfig.isReservedPresetName(name)) {
                        toast("\"$name\" is a built-in preset name — pick a custom name")
                        return@setPositiveButton
                    }
                    PresetStore.save(
                        this,
                        name = name,
                        author = authorEt.text?.toString().orEmpty(),
                        description = descEt.text?.toString().orEmpty(),
                        config = config
                    )
                    setActivePreset(name)
                    renderActiveTab()
                    toast("Saved \"$name\"")
                }
                .setNegativeButton("Cancel", null),
            t
        )
    }

    private fun showImportPresetDialog() {
        val t = tokens()
        val input = EditText(this).apply {
            hint = "Paste QS Studio preset JSON..."
            setTextColor(t.textPrimary)
            setHintTextColor(t.textTertiary)
            minLines = 5
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), 0)
            addView(input)
        }
        styleAndShow(
            AlertDialog.Builder(this)
                .setTitle("Import preset JSON")
                .setView(wrap)
                .setPositiveButton("Import") { _, _ ->
                    val parsed = CustomPreset.parseImport(input.text?.toString().orEmpty())
                    if (parsed == null) {
                        toast("Invalid preset JSON")
                        return@setPositiveButton
                    }
                    val safePreset = if (QsConfig.isReservedPresetName(parsed.name)) {
                        parsed.copy(name = "${parsed.name} Custom")
                    } else parsed
                    PresetStore.addImported(this, safePreset)
                    renderActiveTab()
                    toast("Imported \"${safePreset.name}\"")
                }
                .setNegativeButton("Cancel", null),
            t
        )
    }

    private fun showRenamePresetDialog(preset: CustomPreset) {
        val t = tokens()
        val input = EditText(this).apply {
            setText(preset.name)
            setTextColor(t.textPrimary)
            setHintTextColor(t.textTertiary)
            setSingleLine(true)
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), 0)
            addView(input)
        }
        styleAndShow(
            AlertDialog.Builder(this)
                .setTitle("Rename preset")
                .setView(wrap)
                .setPositiveButton("Save") { _, _ ->
                    val next = input.text?.toString()?.trim().orEmpty()
                    if (next.isEmpty()) {
                        toast("Enter a preset name")
                        return@setPositiveButton
                    }
                    if (QsConfig.isReservedPresetName(next)) {
                        toast("\"$next\" is a built-in preset name — pick another")
                        return@setPositiveButton
                    }
                    if (PresetStore.rename(this, preset.id, next)) {
                        if (activePresetName == preset.name) setActivePreset(next)
                        renderActiveTab()
                        toast("Renamed to \"$next\"")
                    }
                }
                .setNegativeButton("Cancel", null),
            t
        )
    }

    private fun showPresetsManagerDialog() {
        val t = tokens()
        val list = PresetStore.loadAll(this)
        showSheetDialog("Your presets") {
            actionItem("Import preset JSON", "Paste a shared preset from clipboard", null, titleColor = t.accent) {
                showImportPresetDialog()
            }
            if (list.isEmpty()) {
                customItem {
                    TextView(this@MainActivity).apply {
                        text = "No saved presets yet. Use \"Save current as preset\" on Home to build your first one."
                        setTextColor(t.textSecondary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setPadding(dp(18), dp(16), dp(18), dp(16))
                    }
                }
            } else {
                list.forEach { preset ->
                    val meta = buildString {
                        if (preset.author.isNotBlank()) append("by ${preset.author}")
                        if (preset.description.isNotBlank()) {
                            if (isNotEmpty()) append(" · ")
                            append(preset.description)
                        }
                        if (isEmpty()) append("Custom preset · Tap for options")
                    }
                    actionItem(preset.name, meta, null) {
                        val options = arrayOf("Apply", "Rename", "Copy JSON", "Share preset", "Delete")
                        styleAndShow(
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle(preset.name)
                                .setItems(options) { _, which ->
                                    when (which) {
                                        0 -> {
                                            val cfg = preset.toConfigOrNull()
                                            if (cfg != null) {
                                                setActivePreset(preset.name)
                                                applyConfig(
                                                    cfg.copy(
                                                        enabled = config.enabled,
                                                        crashGuardEnabled = config.crashGuardEnabled,
                                                        microLogEnabled = config.microLogEnabled,
                                                        forceBypass = config.forceBypass
                                                    ),
                                                    immediateSave = true,
                                                    rebuildThemeIfChanged = true,
                                                    rerenderTab = true,
                                                    fromPreset = true
                                                )
                                                toast("Applied \"${preset.name}\"")
                                            }
                                        }
                                        1 -> showRenamePresetDialog(preset)
                                        2 -> {
                                            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cm.setPrimaryClip(ClipData.newPlainText("QS Studio Preset", preset.toShareJson()))
                                            toast("Copied \"${preset.name}\" JSON")
                                        }
                                        3 -> shareText("QS Studio preset: ${preset.name}", preset.toShareJson())
                                        4 -> {
                                            PresetStore.delete(this@MainActivity, preset.id)
                                            if (activePresetName == preset.name) setActivePreset("Custom")
                                            renderActiveTab()
                                            toast("Deleted \"${preset.name}\"")
                                        }
                                    }
                                }
                                .setNegativeButton("Close", null),
                            t
                        )
                    }
                }
            }
        }
    }

    private fun buildPreviewSection(t: M3Tokens, forLandscape: Boolean): View {
        val outlineW = if (surfaceStyle == SurfaceStyle.OUTLINE) dp(1) else 0
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = m3Rounded(
                if (surfaceStyle == SurfaceStyle.FLAT) Color.TRANSPARENT else t.bgCard,
                dpF(22),
                outlineW,
                t.stroke
            )
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(2), if (previewExpanded || forLandscape) dp(10) else 0)
        }
        val title = TextView(this).apply {
            text = "Preview"
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            if (!forLandscape) {
                setOnClickListener {
                    previewExpanded = !previewExpanded
                    renderActiveTab()
                }
            }
        }
        bar.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        if (previewExpanded || forLandscape) {
            val modeToggle = makeConnectedSegments(
                listOf("Full", "Short"),
                if (previewQqs) 1 else 0,
                t,
                heightDp = 30,
                compact = true
            ) { idx ->
                previewQqs = idx == 1
                livePreview?.previewQqs = previewQqs
            }
            val orientToggle = makeConnectedSegments(
                listOf("Port", "Land"),
                if (previewLandscape) 1 else 0,
                t,
                heightDp = 30,
                compact = true
            ) { idx ->
                previewLandscape = idx == 1
                livePreview?.previewLandscape = previewLandscape
            }
            val expandBtn = FrameLayout(this).apply {
                background = m3Ripple(t.bgHigh, t.ripple, 999f)
                addView(UiIconView(this@MainActivity, "expand", t.textPrimary), FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER))
                setOnClickListener { showExpandedPreviewDialog() }
            }
            bar.addView(modeToggle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(6) })
            bar.addView(orientToggle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(6) })
            bar.addView(expandBtn, LinearLayout.LayoutParams(dp(30), dp(30)))
        } else {
            bar.addView(TextView(this).apply {
                text = "Show"
                setTextColor(t.accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(8), dp(4), dp(4), dp(4))
                setOnClickListener {
                    previewExpanded = true
                    renderActiveTab()
                }
            })
        }
        card.addView(bar)

        if (previewExpanded || forLandscape) {
            val pScroll = ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                background = m3Rounded(
                    if (t.isDark) Color.parseColor("#0D1012") else Color.parseColor("#DCE3EA"),
                    dpF(16)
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
                    if (forLandscape) 0 else dp(224),
                    if (forLandscape) 1f else 0f
                )
            )
        }
        return card
    }

    // =========================================================================
    // TAB 1 — STYLE
    // =========================================================================
    private fun buildStyleTab() {
        val t = tokens()

        addSectionGroup("App appearance", t) {
            segmentedItem("Theme", QsConfig.themeModeNames, config.themeMode) { idx ->
                applyConfig(config.copy(themeMode = idx), immediateSave = true, rebuildThemeIfChanged = true)
            }
            segmentedItem("Surface & border", SurfaceStyle.values().map { it.label }, surfaceStyle.index) { idx ->
                setSurfaceStyle(SurfaceStyle.fromIndex(idx))
            }
        }

        addSectionGroup("Panel glass", t) {
            sliderItem("Transparency", config.transparencyIntensity, 0, 100, "%", quickChips = listOf("Solid" to 0, "Frost" to 45, "Glass" to 65, "Clear" to 85)) { v ->
                applyConfig(config.copy(transparencyIntensity = v, panelTranslucentMode = v > 0))
            }
            sliderItem("Scrim tint depth", config.panelTintAlpha, 0, 255, "") { v ->
                applyConfig(config.copy(panelTintAlpha = v))
            }
            switchItem("Dynamic Monet accent", "Follow wallpaper colors in light and dark mode", config.useMonetAccent) {
                applyConfig(config.copy(useMonetAccent = it), rerenderTab = true)
            }
            switchItem("Adaptive Axion frost", "Neutral glass tint when blur is active", config.useAxionGlassTint) {
                applyConfig(config.copy(useAxionGlassTint = it))
            }
            actionItem(
                "Custom colors",
                if (config.useMonetAccent) "Using wallpaper palette (Monet on)" else "Override accent, icons, surfaces and tracks",
                null
            ) {
                showCustomColorsDialog()
            }
        }

        addSectionGroup("Media player", t) {
            switchItem("Show media card", "Album artwork and playback controls", config.showMediaCard) {
                applyConfig(config.copy(showMediaCard = it), rerenderTab = true)
            }
            if (config.showMediaCard) {
                scrollableChoiceItem("Card style", QsConfig.mediaStyleNames, config.mediaStyle) { idx ->
                    applyConfig(config.copy(mediaStyle = idx), immediateSave = true)
                }
                sliderItem("Artwork dim", config.mediaArtDim, 0, 90, "%") { v ->
                    applyConfig(config.copy(mediaArtDim = v))
                }
                switchItem("Show seek bar", "Progress bar and playback timestamps", config.mediaShowSeekBar) {
                    applyConfig(config.copy(mediaShowSeekBar = it))
                }
                switchItem("Auto-crop black bars", "Trim letterbox bars on videos and thumbnails", config.mediaTrimLetterbox) {
                    applyConfig(config.copy(mediaTrimLetterbox = it))
                }
                switchItem("Long-press for popup", "Tap opens app, long-press expands media", config.mediaPopupOnLongPress) {
                    applyConfig(config.copy(mediaPopupOnLongPress = it))
                }
                actionItem("Play/pause button", "Size, corner radius, border and position", null) {
                    showPlayButtonTuningDialog()
                }
            }
        }

        addSectionGroup("Tiles & sliders", t) {
            switchItem("Volume & brightness sliders", "Vertical capsule sliders in the grid", config.showVerticalSliders) {
                applyConfig(config.copy(showVerticalSliders = it))
            }
            segmentedItem("Slider style", QsConfig.sliderStyleNames, config.sliderStyle) { idx ->
                applyConfig(config.copy(sliderStyle = idx), immediateSave = true)
            }
            sliderItem("Tile corner shape", config.tileRadius.coerceAtMost(60), 0, 60, "dp", circleAt = 56) { v ->
                applyConfig(config.copy(tileRadius = if (v >= 56) 999 else v))
            }
            switchItem("Labels on 1×1 tiles", "Show text under circular icons", config.tileShowLabel) {
                applyConfig(config.copy(tileShowLabel = it))
            }
            switchItem("Subtitles on 2×1 pills", "Wi-Fi network name and Bluetooth status", config.pillShowSubtitle) {
                applyConfig(config.copy(pillShowSubtitle = it))
            }
            switchItem("Haptic feedback", "Subtle ticks on taps and sliders", config.sliderHaptics) {
                applyConfig(config.copy(sliderHaptics = it))
            }
            switchItem("Press scale physics", "Tactile squeeze matching tile size", config.areaPressScale) {
                applyConfig(config.copy(areaPressScale = it))
            }
        }
    }

    // =========================================================================
    // TAB 2 — SYSTEM
    // =========================================================================
    private fun buildSystemTab() {
        val t = tokens()

        addSectionGroup("Short QS (single swipe)", t) {
            switchItem("Customize Short QS", "Show Bento widgets on single shade pull", config.showBentoQqs) {
                applyConfig(config.copy(showBentoQqs = it), rerenderTab = true)
            }
            if (config.showBentoQqs) {
                switchItem("Pull notifications up", "Fit notification shade snugly below Short QS", config.qqsCollapseEmptySpace) {
                    applyConfig(config.copy(qqsCollapseEmptySpace = it))
                }
                switchItem("Extra icon row", "Add a quick circular row below widgets", config.qqsShowIconRow) {
                    applyConfig(config.copy(qqsShowIconRow = it))
                }
                sliderItem("Notification gap", config.qqsBottomGap, 0, 48, "dp") { v ->
                    applyConfig(config.copy(qqsBottomGap = v))
                }
            }
        }

        addSectionGroup("Grid & landscape", t) {
            switchItem("Horizontal paged Full QS", "Swipe pages left/right instead of vertical scroll", config.qsHorizontalPaging) {
                applyConfig(config.copy(qsHorizontalPaging = it))
            }
            sliderItem("Rows per page", config.qsRowsPerPage, 3, 7, "") { v ->
                applyConfig(config.copy(qsRowsPerPage = v))
            }
            segmentedItem("Columns", listOf("4 columns", "5 columns"), if (config.columns == 5) 1 else 0) { idx ->
                applyConfig(config.copy(columns = if (idx == 1) 5 else 4), immediateSave = true)
            }
            switchItem("Landscape split-shade", "QS on left, notifications on right (restart UI)", config.landscapeSplitShade) {
                applyConfig(config.copy(landscapeSplitShade = it), immediateSave = true)
            }
            actionItem("Header & spacing", "Header row, gaps, padding and widget heights", null) {
                showHeaderAndSpacingDialog()
            }
        }

        addSectionGroup("Torch popup", t) {
            switchItem("Themed torch slider", "System-matched brightness intensity popup", config.customTorchDialog) {
                applyConfig(config.copy(customTorchDialog = it), immediateSave = true)
            }
            sliderItem("Default brightness", config.torchIntensityPercent, 10, 100, "%") { v ->
                applyConfig(config.copy(torchIntensityPercent = v))
            }
            actionItem("Preview torch popup", "Test flashlight brightness slider live", null) {
                previewTorchDialog()
            }
        }

        addSectionGroup("Updates", t) {
            val tokenSet = AppUpdater.getToken(this@MainActivity).isNotEmpty()
            customItem {
                val wrap = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(18), dp(15), dp(18), dp(15))
                }
                wrap.addView(TextView(this@MainActivity).apply {
                    text = "Version ${BuildConfig.VERSION_NAME}"
                    setTextColor(t.textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                })
                wrap.addView(TextView(this@MainActivity).apply {
                    text = "Build ${BuildConfig.VERSION_CODE} · " + if (tokenSet) "Private token saved" else "Public APK mirror"
                    setTextColor(t.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setPadding(0, dp(2), 0, dp(12))
                })
                val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(makePillButton(if (checkingUpdate) "Checking…" else "Check for updates", t.accent, t.accentInk, t) {
                    runUpdateCheck(manual = true)
                }, LinearLayout.LayoutParams(0, dp(40), 1.35f).apply { marginEnd = dp(8) })
                row.addView(makePillButton("Releases", t.bgHigh, t.textPrimary, t) {
                    openReleasesInBrowser(AppUpdater.RELEASES_PAGE_URL)
                }, LinearLayout.LayoutParams(0, dp(40), 0.75f))
                wrap.addView(row)
                wrap
            }
            switchItem("Auto-check every 6 hours", "Check GitHub Releases when opening app", AppUpdater.isAutoCheckEnabled(this@MainActivity)) {
                AppUpdater.setAutoCheckEnabled(this@MainActivity, it)
            }
            val betaOn = AppUpdater.isBetaChannelEnabled(this@MainActivity)
            switchItem(
                "Beta testing updates",
                if (betaOn) "Showing latest beta & OxygenOS test APKs" else "Showing stable releases only",
                betaOn
            ) { enabled ->
                AppUpdater.setBetaChannelEnabled(this@MainActivity, enabled)
                renderActiveTab()
                toast(if (enabled) "Beta channel enabled — check for updates" else "Switched to stable channel")
            }
            if (!BuildConfig.IS_BETA) {
                actionItem(
                    "Download Beta APK",
                    "Install QS Studio Beta (com.qsstudio.beta) side by side",
                    null,
                    titleColor = t.accent
                ) {
                    runBetaApkLookup()
                }
            }
            actionItem("GitHub token", if (tokenSet) "Configured locally" else "Optional, only for private repos", null) {
                showPrivateRepoTokenDialog()
            }
        }

        addSectionGroup("Backup", t) {
            customItem {
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(dp(18), dp(14), dp(18), dp(14))
                }
                row.addView(makePillButton("Export JSON", t.bgHigh, t.textPrimary, t) {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("QS Studio Config", config.toJson()))
                    toast("Config copied to clipboard")
                }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(8) })
                row.addView(makePillButton("Import JSON", t.bgHigh, t.textPrimary, t) {
                    showImportDialog()
                }, LinearLayout.LayoutParams(0, dp(40), 1f))
                row
            }
        }

        addSectionGroup("Troubleshooting", t) {
            switchItem("Accidental touch guard", "Lock slider axis and ignore stray taps", config.accidentalTouchGuard) {
                applyConfig(config.copy(accidentalTouchGuard = it), immediateSave = true)
            }
            switchItem("Crash-loop watchdog", "Auto-pause after 3 crashes in 30s", config.crashGuardEnabled) {
                applyConfig(config.copy(crashGuardEnabled = it))
            }
            switchItem(
                "Force stock QS",
                if (config.forceBypass) "Bypass active — Bento QS paused" else "Temporarily bypass Bento QS",
                config.forceBypass,
                titleColor = if (config.forceBypass) t.warn else null
            ) {
                applyConfig(config.copy(forceBypass = it), immediateSave = true, rerenderTab = true)
            }
            switchItem("Micro-trace logging", "Record UI, layout and touch events", config.microLogEnabled) {
                MicroLogger.setEnabled(it)
                applyConfig(config.copy(microLogEnabled = it), immediateSave = true)
            }
            actionItem("Diagnostics", "Hook health, dimensions and state snapshot", null) {
                showDiagnosticsDialog()
            }
            val kb = MicroLogger.fileSizeBytes(this@MainActivity) / 1024L
            actionItem("Micro-trace logs", "Filter and copy recorded events", "${kb} KB") {
                showMicroLogsDialog()
            }
            actionItem("Reset Safe Mode", "Clear CrashGuard lock and restore Bento QS", null) {
                resetSafeMode()
            }
        }
    }

    // =========================================================================
    // ANDROID 17 M3 EXPRESSIVE SEGMENTED GROUP DSL
    // =========================================================================
    private inner class GroupScope(private val ctx: Context, private val t: M3Tokens) {
        val items = mutableListOf<View>()

        fun customItem(factory: () -> View) {
            items.add(factory())
        }

        fun actionItem(
            title: String,
            subtitle: String,
            trailingValue: String?,
            titleColor: Int? = null,
            onClick: () -> Unit
        ) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(dp(18), dp(15), dp(16), dp(15))
                setOnClickListener { onClick() }
            }
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            col.addView(TextView(ctx).apply {
                text = title
                setTextColor(titleColor ?: t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            })
            if (subtitle.isNotEmpty()) {
                col.addView(TextView(ctx).apply {
                    text = subtitle
                    setTextColor(t.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setLineSpacing(2f * density, 1f)
                    setPadding(0, dp(2), 0, 0)
                })
            }
            row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10) })
            if (!trailingValue.isNullOrEmpty()) {
                row.addView(TextView(ctx).apply {
                    text = trailingValue
                    setTextColor(t.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    fontFeatureSettings = "tnum"
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(6)
                })
            }
            row.addView(UiIconView(ctx, "chevron", t.textTertiary), LinearLayout.LayoutParams(dp(16), dp(16)))
            items.add(row)
        }

        fun switchItem(
            title: String,
            subtitle: String,
            checked: Boolean,
            titleColor: Int? = null,
            onToggle: (Boolean) -> Unit
        ) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(dp(18), dp(14), dp(16), dp(14))
            }
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            col.addView(TextView(ctx).apply {
                text = title
                setTextColor(titleColor ?: t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            })
            if (subtitle.isNotEmpty()) {
                col.addView(TextView(ctx).apply {
                    text = subtitle
                    setTextColor(t.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setLineSpacing(2f * density, 1f)
                    setPadding(0, dp(2), 0, 0)
                })
            }
            row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(14) })
            val sw = M3Switch(ctx, t).apply {
                setCheckedState(checked, animate = false)
                onCheckedChanged = onToggle
            }
            row.addView(sw)
            row.setOnClickListener { sw.toggle(notify = true) }
            items.add(row)
        }

        fun sliderItem(
            label: String,
            value: Int,
            min: Int,
            max: Int,
            unit: String,
            circleAt: Int = -1,
            quickChips: List<Pair<String, Int>>? = null,
            onChange: (Int) -> Unit
        ) {
            fun fmt(v: Int) = if (circleAt > 0 && v >= circleAt) "Circle" else "$v$unit"
            val wrap = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(14), dp(18), dp(12))
            }
            val top = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(2))
            }
            top.addView(TextView(ctx).apply {
                text = label
                setTextColor(t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val readout = TextView(ctx).apply {
                text = fmt(value)
                setTextColor(t.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                fontFeatureSettings = "tnum"
            }
            top.addView(readout)
            wrap.addView(top)

            val chipBtns = mutableListOf<Pair<Int, Button>>()
            fun syncChips(curVal: Int) {
                chipBtns.forEach { (tv, b) ->
                    val s = tv == curVal
                    b.background = m3Ripple(if (s) t.accentContainer else t.bgHigh, t.ripple, 999f)
                    b.setTextColor(if (s) t.onAccentContainer else t.textSecondary)
                    b.typeface = Typeface.create(if (s) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
                }
            }

            val slider = M3Slider(ctx, t, min, max).apply {
                setSliderValue(value)
                onValueChanged = { v, fromUser ->
                    readout.text = fmt(v)
                    if (chipBtns.isNotEmpty()) syncChips(v)
                    if (fromUser) onChange(v)
                }
            }
            wrap.addView(slider, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36)))

            if (quickChips != null) {
                val chipRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(4), 0, dp(2))
                }
                quickChips.forEachIndexed { idx, (lbl, target) ->
                    val btn = Button(ctx).apply {
                        text = lbl
                        isAllCaps = false
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setPadding(dp(8), 0, dp(8), 0)
                        minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                        stateListAnimator = null
                        setOnClickListener {
                            slider.setSliderValue(target)
                            readout.text = fmt(target)
                            syncChips(target)
                            onChange(target)
                        }
                    }
                    chipBtns.add(target to btn)
                    chipRow.addView(btn, LinearLayout.LayoutParams(0, dp(30), 1f).apply {
                        if (idx < quickChips.lastIndex) marginEnd = dp(6)
                    })
                }
                syncChips(value)
                wrap.addView(chipRow)
            }
            items.add(wrap)
        }

        fun segmentedItem(label: String, options: List<String>, activeIdx: Int, onSelect: (Int) -> Unit) {
            val wrap = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(14), dp(18), dp(14))
            }
            wrap.addView(TextView(ctx).apply {
                text = label
                setTextColor(t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                setPadding(0, 0, 0, dp(10))
            })
            wrap.addView(
                makeConnectedSegments(options, activeIdx, t, heightDp = 38, compact = false, onSelect = onSelect),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(38))
            )
            items.add(wrap)
        }

        fun scrollableChoiceItem(label: String, options: List<String>, activeIdx: Int, onSelect: (Int) -> Unit) {
            val wrap = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(14), dp(18), dp(14))
            }
            wrap.addView(TextView(ctx).apply {
                text = label
                setTextColor(t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                setPadding(0, 0, 0, dp(10))
            })
            val scroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false }
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            val btns = mutableListOf<Button>()
            options.forEachIndexed { idx, name ->
                val sel = idx == activeIdx
                val b = Button(ctx).apply {
                    text = name
                    isAllCaps = false
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    typeface = Typeface.create(if (sel) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
                    setTextColor(if (sel) t.onAccentContainer else t.textPrimary)
                    background = m3Ripple(if (sel) t.accentContainer else t.bgHigh, t.ripple, 999f)
                    setPadding(dp(14), 0, dp(14), 0)
                    minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                    stateListAnimator = null
                    setOnClickListener {
                        btns.forEachIndexed { i, ob ->
                            val s = i == idx
                            ob.background = m3Ripple(if (s) t.accentContainer else t.bgHigh, t.ripple, 999f)
                            ob.setTextColor(if (s) t.onAccentContainer else t.textPrimary)
                            ob.typeface = Typeface.create(if (s) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
                        }
                        onSelect(idx)
                    }
                }
                btns.add(b)
                row.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply {
                    if (idx < options.lastIndex) marginEnd = dp(8)
                })
            }
            scroll.addView(row)
            wrap.addView(scroll)
            items.add(wrap)
        }
    }

    private fun addSectionHeader(title: String, t: M3Tokens, topDp: Int = 20) {
        contentColumn.addView(TextView(this).apply {
            text = title
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(12), dp(topDp), dp(12), dp(8))
        })
    }

    private fun addBlock(v: View, topDp: Int = 0) {
        contentColumn.addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            if (topDp > 0) topMargin = dp(topDp)
        })
    }

    private fun addSectionGroup(title: String?, t: M3Tokens, block: GroupScope.() -> Unit) {
        val scope = GroupScope(this, t)
        scope.block()
        if (scope.items.isEmpty()) return

        if (title != null) {
            addSectionHeader(title, t, topDp = 20)
        } else {
            contentColumn.addView(View(this), LinearLayout.LayoutParams(1, dp(12)))
        }

        val count = scope.items.size
        val outerR = dpF(22)
        val innerR = dpF(4)

        when (surfaceStyle) {
            SurfaceStyle.TONAL -> {
                scope.items.forEachIndexed { idx, view ->
                    val radii = m3ItemRadii(idx, count, outerR, innerR)
                    view.background = m3ShapeRipple(t.bgCard, t.ripple, radii)
                    contentColumn.addView(
                        view,
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            if (idx < count - 1) bottomMargin = dp(2)
                        }
                    )
                }
            }
            SurfaceStyle.OUTLINE -> {
                val container = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = m3Rounded(t.bgCard, outerR, dp(1), t.stroke)
                    clipToOutline = true
                }
                scope.items.forEachIndexed { idx, view ->
                    view.background = m3Ripple(Color.TRANSPARENT, t.ripple, 0f)
                    container.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                    if (idx < count - 1) {
                        val line = View(this).apply { setBackgroundColor(t.divider) }
                        container.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
                            marginStart = dp(18)
                            marginEnd = dp(18)
                        })
                    }
                }
                contentColumn.addView(container, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }
            SurfaceStyle.FLAT -> {
                scope.items.forEachIndexed { idx, view ->
                    view.background = m3Ripple(Color.TRANSPARENT, t.ripple, dpF(14))
                    contentColumn.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                    if (idx < count - 1) {
                        val line = View(this).apply { setBackgroundColor(t.divider) }
                        contentColumn.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
                            marginStart = dp(18)
                            marginEnd = dp(18)
                        })
                    }
                }
            }
        }
    }

    /** Android 16/17 M3 Expressive connected horizontal segment buttons. */
    private fun makeConnectedSegments(
        options: List<String>,
        activeIdx: Int,
        t: M3Tokens,
        heightDp: Int,
        compact: Boolean,
        onSelect: (Int) -> Unit
    ): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btns = mutableListOf<Button>()
        val outerR = 999f
        val innerR = dpF(6)
        val count = options.size

        fun styleAt(i: Int, sel: Boolean, b: Button) {
            val radii = if (sel) floatArrayOf(outerR, outerR, outerR, outerR, outerR, outerR, outerR, outerR)
            else m3SegmentRadii(i, count, outerR, innerR)
            val outline = if (!sel && surfaceStyle == SurfaceStyle.OUTLINE) dp(1) else 0
            b.background = m3ShapeRipple(if (sel) t.accentContainer else t.bgHigh, t.ripple, radii, outline, t.stroke)
            b.setTextColor(if (sel) t.onAccentContainer else t.textSecondary)
            b.typeface = Typeface.create(if (sel) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        }

        options.forEachIndexed { idx, label ->
            val b = Button(this).apply {
                text = label
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 11.5f else 13f)
                setPadding(dp(if (compact) 10 else 8), 0, dp(if (compact) 10 else 8), 0)
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                stateListAnimator = null
                setOnClickListener {
                    btns.forEachIndexed { i, ob -> styleAt(i, i == idx, ob) }
                    onSelect(idx)
                }
            }
            styleAt(idx, idx == activeIdx, b)
            btns.add(b)
            val lp = if (compact) {
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(heightDp))
            } else {
                LinearLayout.LayoutParams(0, dp(heightDp), 1f)
            }
            if (idx < count - 1) lp.marginEnd = dp(2)
            row.addView(b, lp)
        }
        return row
    }

    private fun makePillButton(label: String, bg: Int, fg: Int, t: M3Tokens, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = m3Ripple(bg, t.ripple, 999f)
            setPadding(dp(16), 0, dp(16), 0)
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            stateListAnimator = null
            setOnClickListener { onClick() }
        }

    // =========================================================================
    // CLEAN DRILL-DOWN DIALOGS
    // =========================================================================
    private fun applyDialogChrome(dialog: AlertDialog, t: M3Tokens) {
        val outlineW = if (surfaceStyle == SurfaceStyle.OUTLINE) dp(1) else 0
        dialog.window?.setBackgroundDrawable(m3Rounded(t.bgCard, dpF(28), outlineW, t.stroke))
        val titleId = resources.getIdentifier("alertTitle", "id", "android")
        if (titleId != 0) {
            dialog.findViewById<TextView>(titleId)?.apply {
                setTextColor(t.textPrimary)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
        }
        val msgView = dialog.findViewById<TextView>(android.R.id.message)
        msgView?.setTextColor(t.textSecondary)
        listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL).forEach { which ->
            dialog.getButton(which)?.apply {
                setTextColor(t.accent)
                isAllCaps = false
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
        }
    }

    private fun styleAndShow(builder: AlertDialog.Builder, t: M3Tokens = tokens()): AlertDialog {
        val d = builder.create()
        d.setOnShowListener { applyDialogChrome(d, t) }
        d.show()
        return d
    }

    private fun showSheetDialog(title: String, block: GroupScope.() -> Unit) {
        val t = tokens()
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            setBackgroundColor(Color.TRANSPARENT)
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val scope = GroupScope(this, t)
        scope.block()
        val count = scope.items.size
        val outerR = dpF(18)
        val innerR = dpF(4)
        when (surfaceStyle) {
            SurfaceStyle.TONAL -> {
                scope.items.forEachIndexed { idx, view ->
                    val radii = m3ItemRadii(idx, count, outerR, innerR)
                    view.background = m3ShapeRipple(t.bgRoot, t.ripple, radii)
                    col.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        if (idx < count - 1) bottomMargin = dp(2)
                    })
                }
            }
            SurfaceStyle.OUTLINE -> {
                val box = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = m3Rounded(Color.TRANSPARENT, outerR, dp(1), t.stroke)
                    clipToOutline = true
                }
                scope.items.forEachIndexed { idx, view ->
                    view.background = m3Ripple(Color.TRANSPARENT, t.ripple, 0f)
                    box.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                    if (idx < count - 1) {
                        val line = View(this).apply { setBackgroundColor(t.divider) }
                        box.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
                            marginStart = dp(18)
                            marginEnd = dp(18)
                        })
                    }
                }
                col.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }
            SurfaceStyle.FLAT -> {
                scope.items.forEachIndexed { idx, view ->
                    view.background = m3Ripple(Color.TRANSPARENT, t.ripple, dpF(14))
                    col.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                    if (idx < count - 1) {
                        val line = View(this).apply { setBackgroundColor(t.divider) }
                        col.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
                            marginStart = dp(18)
                            marginEnd = dp(18)
                        })
                    }
                }
            }
        }
        scroll.addView(col)
        styleAndShow(
            AlertDialog.Builder(this)
                .setTitle(title)
                .setView(scroll)
                .setNegativeButton("Done", null),
            t
        )
    }

    private fun GroupScope.hexItem(label: String, hex: String, t: M3Tokens, onSave: (String) -> Unit) {
        customItem {
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(18), dp(12), dp(16), dp(12))
            }
            row.addView(TextView(this@MainActivity).apply {
                text = label
                setTextColor(t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(View(this@MainActivity).apply {
                background = m3Rounded(QsConfig.parseColorSafe(hex, t.accent), dpF(8), dp(1), t.stroke)
            }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(10) })
            row.addView(TextView(this@MainActivity).apply {
                text = hex
                setTextColor(t.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.MONOSPACE
            })
            row.setOnClickListener {
                val input = EditText(this@MainActivity).apply {
                    setText(hex)
                    setTextColor(t.textPrimary)
                    setHintTextColor(t.textTertiary)
                    inputType = InputType.TYPE_CLASS_TEXT
                }
                val wrap = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(22), dp(4), dp(22), 0)
                    addView(input)
                }
                styleAndShow(
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle(label)
                        .setMessage("Enter hex color (e.g. #A9CEEE)")
                        .setView(wrap)
                        .setPositiveButton("Apply") { _, _ ->
                            val next = input.text.toString().trim()
                            if (runCatching { Color.parseColor(next) }.isSuccess) {
                                onSave(next)
                            } else {
                                toast("Invalid hex color")
                            }
                        }
                        .setNegativeButton("Cancel", null),
                    t
                )
            }
            row
        }
    }

    private fun showCustomColorsDialog() {
        val t = tokens()
        showSheetDialog("Custom colors") {
            hexItem("Accent", config.accentColor, t) { applyConfig(config.copy(accentColor = it), immediateSave = true) }
            hexItem("Active icon", config.activeIconColor, t) { applyConfig(config.copy(activeIconColor = it), immediateSave = true) }
            hexItem("Inactive surface", config.inactiveSurfaceColor, t) { applyConfig(config.copy(inactiveSurfaceColor = it), immediateSave = true) }
            hexItem("Slider track", config.sliderTrackColor, t) { applyConfig(config.copy(sliderTrackColor = it), immediateSave = true) }
            hexItem("Panel tint", config.panelTintColor, t) { applyConfig(config.copy(panelTintColor = it), immediateSave = true) }
        }
    }

    private fun showPlayButtonTuningDialog() {
        val t = tokens()
        showSheetDialog("Play/pause button") {
            scrollableChoiceItem("Position", QsConfig.mediaPlayBtnPosNames, config.mediaPlayBtnPos) { idx ->
                applyConfig(config.copy(mediaPlayBtnPos = idx), immediateSave = true)
            }
            sliderItem("Icon size", config.mediaPlayBtnIconSize, 10, 28, "dp") { applyConfig(config.copy(mediaPlayBtnIconSize = it)) }
            sliderItem("Width", config.mediaPlayBtnWidth, 24, 64, "dp") { applyConfig(config.copy(mediaPlayBtnWidth = it)) }
            sliderItem("Height", config.mediaPlayBtnHeight, 22, 56, "dp") { applyConfig(config.copy(mediaPlayBtnHeight = it)) }
            sliderItem("Corner radius", config.mediaPlayBtnRadius.coerceAtMost(32), 0, 32, "dp", circleAt = 28) {
                applyConfig(config.copy(mediaPlayBtnRadius = if (it >= 28) 999 else it))
            }
            sliderItem("Border width", config.mediaPlayBtnBorderWidth, 0, 4, "dp") { applyConfig(config.copy(mediaPlayBtnBorderWidth = it)) }
            sliderItem("Border opacity", config.mediaPlayBtnBorderAlpha, 0, 255, "") { applyConfig(config.copy(mediaPlayBtnBorderAlpha = it)) }
            hexItem("Border color", config.mediaPlayBtnBorderColor, t) { applyConfig(config.copy(mediaPlayBtnBorderColor = it), immediateSave = true) }
            sliderItem("Offset X", config.mediaPlayBtnOffsetX, -60, 60, "dp") { applyConfig(config.copy(mediaPlayBtnOffsetX = it)) }
            sliderItem("Offset Y", config.mediaPlayBtnOffsetY, -60, 60, "dp") { applyConfig(config.copy(mediaPlayBtnOffsetY = it)) }
        }
    }

    private fun showHeaderAndSpacingDialog() {
        val t = tokens()
        showSheetDialog("Header & spacing") {
            switchItem("Show header buttons", "Edit, Settings and More row in portrait", config.showHeader) { applyConfig(config.copy(showHeader = it)) }
            switchItem("Show date label", "Compact date beside header buttons", config.showHeaderDate) { applyConfig(config.copy(showHeaderDate = it)) }
            switchItem("Auto-clear status bar", "Push automatically below clock bar", config.autoClearHeader) { applyConfig(config.copy(autoClearHeader = it)) }
            sliderItem("Outer padding (L/R)", config.outerPaddingH, 6, 32, "dp") { applyConfig(config.copy(outerPaddingH = it)) }
            sliderItem("Horizontal gap", config.gapH, 4, 24, "dp") { applyConfig(config.copy(gapH = it)) }
            sliderItem("Vertical gap", config.gapV, 4, 24, "dp") { applyConfig(config.copy(gapV = it)) }
            sliderItem("Extra top offset", config.extraTopOffset, 0, 48, "dp") { applyConfig(config.copy(extraTopOffset = it)) }
            sliderItem("Media card height", config.mediaHeight, 120, 240, "dp") { applyConfig(config.copy(mediaHeight = it)) }
            sliderItem("Pill height", config.pillHeight, 56, 110, "dp") { applyConfig(config.copy(pillHeight = it)) }
            sliderItem("Slider height", config.sliderHeight, 120, 260, "dp") { applyConfig(config.copy(sliderHeight = it)) }
            sliderItem("Short QS top padding", config.qqsTopPadding, 24, 96, "dp") { applyConfig(config.copy(qqsTopPadding = it)) }
            sliderItem("Short QS extra row height", config.qqsTileHeight, 48, 84, "dp") { applyConfig(config.copy(qqsTileHeight = it)) }
            actionItem("Reset spacing defaults", "Restore default header, gaps and widget heights", null, titleColor = t.accent) {
                styleAndShow(
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Reset spacing defaults?")
                        .setMessage("Resets header toggles, padding, gaps, and widget heights. Your tiles and colors stay unchanged.")
                        .setPositiveButton("Reset") { _, _ ->
                            val d = QsConfig()
                            applyConfig(
                                config.copy(
                                    showHeader = d.showHeader,
                                    showHeaderDate = d.showHeaderDate,
                                    autoClearHeader = d.autoClearHeader,
                                    outerPaddingH = d.outerPaddingH,
                                    gapH = d.gapH,
                                    gapV = d.gapV,
                                    extraTopOffset = d.extraTopOffset,
                                    mediaHeight = d.mediaHeight,
                                    pillHeight = d.pillHeight,
                                    sliderHeight = d.sliderHeight,
                                    qqsTopPadding = d.qqsTopPadding,
                                    qqsTileHeight = d.qqsTileHeight
                                ),
                                immediateSave = true,
                                rerenderTab = true
                            )
                            toast("Spacing defaults restored")
                        }
                        .setNegativeButton("Cancel", null),
                    t
                )
            }
        }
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
            isVerticalScrollBarEnabled = false
            background = m3Rounded(if (t.isDark) Color.parseColor("#0D1012") else Color.parseColor("#DCE3EA"), dpF(16))
            clipToOutline = true
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(4))
            addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        val bigPreview = BentoPreviewView(this).apply {
            systemSpecs = readSystemTileSpecs()
            this.previewQqs = this@MainActivity.previewQqs
            this.previewLandscape = this@MainActivity.previewLandscape
            config = this@MainActivity.config
        }
        scroll.addView(bigPreview, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val label = (if (previewQqs) "Short QS" else "Full QS") + (if (previewLandscape) " · Landscape" else " · Portrait")
        styleAndShow(
            AlertDialog.Builder(this)
                .setTitle("$label preview")
                .setView(wrap)
                .setPositiveButton("Edit tiles") { _, _ -> startActivity(Intent(this, TileEditorActivity::class.java)) }
                .setNegativeButton("Close", null),
            t
        )
    }

    private fun showDiagnosticsDialog() {
        val t = tokens()
        val (status, diag, _) = ConfigStore.getLastStatus(this)
        val fullReport = "$status\n\n$diag"
        val scroll = ScrollView(this).apply {
            background = m3Rounded(t.bgRoot, dpF(14))
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(4))
            addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        scroll.addView(TextView(this).apply {
            text = fullReport
            typeface = Typeface.MONOSPACE
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextIsSelectable(true)
        })
        styleAndShow(
            AlertDialog.Builder(this)
                .setTitle("Diagnostics")
                .setView(wrap)
                .setPositiveButton("Copy") { _, _ ->
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("QS Studio Diagnostics", fullReport))
                    toast("Diagnostics copied")
                }
                .setNegativeButton("Close", null),
            t
        )
    }

    private fun showMicroLogsDialog() {
        val t = tokens()
        val categories = listOf("ALL", "QQS", "FULL", "EXP", "LAND", "TOUCH", "CFG", "HOOK", "ERR")
        var activeCat = "ALL"
        val raw = MicroLogger.readRecent(this, 260_000)
        val totalBytes = MicroLogger.fileSizeBytes(this)
        val allLines = if (raw.isBlank()) emptyList() else raw.trimEnd().lines()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(4))
        }
        val metaTv = TextView(this).apply {
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(2), 0, dp(2), dp(8))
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

        val chipBtns = mutableListOf<Pair<String, Button>>()
        fun renderFilter() {
            chipBtns.forEach { (cat, b) ->
                val sel = cat == activeCat
                b.background = m3Ripple(if (sel) t.accentContainer else t.bgHigh, t.ripple, 999f)
                b.setTextColor(if (sel) t.onAccentContainer else t.textSecondary)
                b.typeface = Typeface.create(if (sel) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
            }
            val shownCount = if (activeCat == "ALL") allLines.size else allLines.count { it.contains("[$activeCat]") }
            metaTv.text = "$shownCount / ${allLines.size} lines · ${totalBytes / 1024L} KB · logging=${config.microLogEnabled}"
            logTv.text = filteredText()
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }

        categories.forEach { cat ->
            val b = Button(this).apply {
                text = cat
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(12), 0, dp(12), 0)
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                stateListAnimator = null
                setOnClickListener {
                    activeCat = cat
                    renderFilter()
                }
            }
            chipBtns.add(cat to b)
            chipRow.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(6) })
        }
        renderFilter()

        styleAndShow(
            AlertDialog.Builder(this)
                .setTitle("Micro-trace logs")
                .setView(root)
                .setPositiveButton("Copy") { _, _ ->
                    val header = "=== QS Studio Micro-Trace ($activeCat) v${BuildConfig.VERSION_NAME} ===\n"
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("QS Studio Micro Trace", header + filteredText()))
                    toast("Copied $activeCat trace logs")
                }
                .setNeutralButton("Clear") { _, _ ->
                    MicroLogger.clearLocal(this)
                    toast("Logs cleared")
                    renderActiveTab()
                }
                .setNegativeButton("Close", null),
            t
        )
    }

    private fun showImportDialog() {
        val t = tokens()
        val input = EditText(this).apply {
            hint = "{\"columns\":4,...}"
            setTextColor(t.textPrimary)
            setHintTextColor(t.textTertiary)
            minLines = 4
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
        }
        styleAndShow(
            AlertDialog.Builder(this)
                .setTitle("Import JSON config")
                .setView(wrap)
                .setPositiveButton("Import") { _, _ ->
                    val imported = QsConfig.fromJsonOrNull(input.text.toString())
                    if (imported == null) {
                        toast("Invalid JSON config")
                    } else {
                        applyConfig(imported, immediateSave = true, rebuildThemeIfChanged = true, rerenderTab = true)
                        toast("Imported config")
                    }
                }
                .setNegativeButton("Cancel", null),
            t
        )
    }

    private fun resetSafeMode() {
        runCatching {
            sendBroadcast(Intent(QsConfig.ACTION_RESET_SAFE_MODE).setPackage("com.android.systemui"))
        }
        toast("Resetting Safe Mode...")
        Thread {
            val cleared = runCatching {
                val p = Runtime.getRuntime().exec(
                    arrayOf("su", "-c", "rm -f /data/user_de/0/com.android.systemui/files/axion_qs_bento_guard.json")
                )
                val code = p.waitFor()
                p.destroy()
                code == 0
            }.getOrDefault(false)
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    toast(if (cleared) "Safe Mode cleared — tap Restart UI if needed" else "Sent Safe Mode reset")
                    refreshStatusLine()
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
                "Grant root permission to restart SystemUI"
            }
            runOnUiThread {
                if (!isFinishing && !isDestroyed) toast(result)
            }
        }.start()
    }

    private fun syncConfigIfAppUpdated() {
        runCatching {
            val pi = packageManager.getPackageInfo(packageName, 0)
            val currentVer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pi.longVersionCode else {
                @Suppress("DEPRECATION") pi.versionCode.toLong()
            }
            val lastVer = appPrefs.getLong("last_synced_version_code", -1L)
            if (currentVer != lastVer) {
                ConfigStore.saveConfig(this, config, notifySystemUi = true, syncCommit = true)
                appPrefs.edit().putLong("last_synced_version_code", currentVer).apply()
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
                if (runCatching { cm.registerTorchCallback(cb, Handler(Looper.getMainLooper())); true }.getOrDefault(false)) {
                    previewCb = cb
                }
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
                onSavePreferredPercent = { pct -> applyConfig(config.copy(torchIntensityPercent = pct), immediateSave = true) },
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

    private fun runBetaApkLookup() {
        toast("Checking latest Beta APK...")
        AppUpdater.checkLatestBetaApk(this) { result ->
            if (isFinishing || isDestroyed) return@checkLatestBetaApk
            when (result) {
                is AppUpdater.CheckResult.UpdateAvailable -> showUpdateDialog(result.info)
                is AppUpdater.CheckResult.UpToDate -> toast("No beta APK found")
                is AppUpdater.CheckResult.AuthRequired -> toast("GitHub access error (HTTP ${result.httpCode})")
                is AppUpdater.CheckResult.Error -> toast("Beta lookup failed: ${result.message}")
            }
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
                        toast("Up to date: v${result.currentVersion}$latestNote")
                    }
                }
                is AppUpdater.CheckResult.AuthRequired -> {
                    if (manual) {
                        renderActiveTab()
                        val msg = if (result.hasToken) {
                            "GitHub returned HTTP ${result.httpCode}. Saved token may be expired for ${AppUpdater.REPO_OWNER}/${AppUpdater.REPO_NAME}."
                        } else {
                            "Repository ${AppUpdater.REPO_OWNER}/${AppUpdater.REPO_NAME} is private (HTTP ${result.httpCode})."
                        }
                        styleAndShow(
                            AlertDialog.Builder(this)
                                .setTitle("GitHub access required")
                                .setMessage(msg)
                                .setPositiveButton("Set token") { _, _ -> showPrivateRepoTokenDialog() }
                                .setNeutralButton("Open releases") { _, _ -> openReleasesInBrowser(AppUpdater.RELEASES_PAGE_URL) }
                                .setNegativeButton("Close", null),
                            tokens()
                        )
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
            .setTitle(info.title)
            .setView(bodyCol)
            .setPositiveButton("Download & install", null)
            .setNeutralButton("Skip") { _, _ ->
                AppUpdater.setSkippedTag(this, info.tagName)
                pendingUpdateInfo = null
                if (activeTab == 0) renderActiveTab()
                toast("Skipped ${info.tagName}")
            }
            .setNegativeButton("Later", null)
            .create()

        dialog.setOnShowListener {
            applyDialogChrome(dialog, t)
            val posBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val neuBtn = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            posBtn.setOnClickListener {
                if (readyToInstall) {
                    if (!AppUpdater.launchInstaller(this)) toast("Allow 'Install unknown apps' then tap Install now")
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
                progressTv.text = "Connecting…"

                AppUpdater.downloadUpdate(
                    context = this,
                    info = info,
                    onProgress = { got, total ->
                        if (isFinishing || isDestroyed || !dialog.isShowing) return@downloadUpdate
                        if (total > 0L) {
                            val pct = ((got * 100L) / total).toInt().coerceIn(0, 100)
                            progressBar.isIndeterminate = false
                            progressBar.progress = pct
                            progressTv.text = "$pct%  ·  ${AppUpdater.formatBytes(got)} / ${AppUpdater.formatBytes(total)}"
                        } else {
                            progressBar.isIndeterminate = true
                            progressTv.text = AppUpdater.formatBytes(got)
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
                                progressTv.text = if (!info.sha256Hex.isNullOrBlank()) "Ready · SHA-256 verified" else "Ready to install"
                                posBtn.isEnabled = true
                                posBtn.text = "Install now"
                                if (!AppUpdater.launchInstaller(this)) toast("Allow 'Install unknown apps', then tap Install now")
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
        val t = tokens()
        val current = AppUpdater.getToken(this)
        val input = EditText(this).apply {
            hint = "github_pat_..."
            setText(current)
            setTextColor(t.textPrimary)
            setHintTextColor(t.textTertiary)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(4))
            addView(TextView(this@MainActivity).apply {
                text = "Only needed for private repos. Stored locally on device."
                setTextColor(t.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, 0, 0, dp(8))
            })
            addView(input)
        }
        styleAndShow(
            AlertDialog.Builder(this)
                .setTitle("GitHub token")
                .setView(wrap)
                .setPositiveButton("Save") { _, _ ->
                    AppUpdater.setToken(this, input.text?.toString().orEmpty())
                    AppUpdater.clearSkippedTag(this)
                    if (activeTab == 2) renderActiveTab()
                    toast(if (AppUpdater.getToken(this).isNotEmpty()) "Token saved" else "Token cleared")
                }
                .setNeutralButton("Clear") { _, _ ->
                    AppUpdater.setToken(this, "")
                    if (activeTab == 2) renderActiveTab()
                    toast("Token cleared")
                }
                .setNegativeButton("Cancel", null),
            t
        )
    }

    private fun openReleasesInBrowser(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { toast("Unable to open browser: ${it.message}") }
    }

    private fun toast(msg: String) =
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
