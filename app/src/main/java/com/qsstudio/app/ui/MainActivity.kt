package com.qsstudio.app.ui

import android.app.Activity
import android.app.AlertDialog
import com.qsstudio.app.config.BentoItem
import android.widget.ImageView
import android.view.WindowManager
import android.view.ViewTreeObserver
import android.graphics.drawable.ColorDrawable
import android.app.Dialog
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
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.Window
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
import com.qsstudio.app.config.MicroTelemetry
import com.qsstudio.app.config.PresetStore
import com.qsstudio.app.config.QsConfig
import com.qsstudio.app.update.AppUpdater
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Clean, style-aware QS Studio companion app:
 * - Single cohesive Material 3 Expressive tonal surface language (no wireframe toggles or bloat)
 * - 3 focused tabs: Home (Style picker + Preview + Presets) | Customize (Style-aware) | System (Updates + Backup + Safety)
 * - Hides irrelevant Bento-only knobs when One UI or iOS Control is active so every control works cleanly
 * - Tucks developer/debug tools neatly inside a single "Developer & diagnostics" sheet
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

    private var activeTab = 0 // 0=Home, 1=Customize, 2=System
    private var savedScrollY = 0
    private var activePresetName: String = "One UI"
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
        MicroLogger.init(this, systemUi = false, enabledFlag = config.microLogEnabled)
        MicroTelemetry.installCrashInterceptor(this, "app")
        activePresetName = appPrefs.getString("active_preset_name", inferStyleName(config)).orEmpty().ifBlank { "Custom" }
        if (activePresetName != "Custom" &&
            QsConfig.presets.none { it.first == activePresetName } &&
            PresetStore.loadAll(this).none { it.name == activePresetName }
        ) {
            setActivePreset(inferStyleName(config))
        }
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

    private fun inferStyleName(cfg: QsConfig): String = when {
        cfg.isOneUiStyle -> "One UI"
        cfg.isIosStyle -> "iOS Control"
        else -> "Axion OS"
    }

    private fun isLandscape(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
            resources.displayMetrics.widthPixels > resources.displayMetrics.heightPixels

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
            // Keep preset name when toggling simple theme/behavior switches on One UI or iOS
            if (newCfg.themeStyle != config.themeStyle) {
                setActivePreset(inferStyleName(newCfg))
            }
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
        if (::contentScroll.isInitialized) savedScrollY = contentScroll.scrollY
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

        // ---- CLEAN HEADER ----
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(if (lastIsLandscape) 12 else 18), dp(16), dp(if (lastIsLandscape) 8 else 10))
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(this).apply {
            text = "QS Studio"
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (lastIsLandscape) 20f else 24f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = -0.015f
        })
        statusLine = TextView(this).apply {
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(2), 0, 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleCol.addView(statusLine)
        topBar.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val restartBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = m3Ripple(t.bgCard, t.ripple, 999f)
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
            setPadding(dp(16), dp(6), dp(16), dp(28))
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

        // ---- GROUNDED 3-TAB BOTTOM NAV ----
        val navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(t.bgNav)
            setPadding(dp(12), dp(8), dp(12), dp(10))
        }
        listOf(
            Triple("Home", "home", 0),
            Triple("Customize", "style", 1),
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
                item.pill.animate().scaleX(1f).alpha(1f).setDuration(180L).setInterpolator(BentoMotion.emphasizedDecel).start()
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
            !config.enabled -> "Paused · v${BuildConfig.VERSION_NAME}"
            config.forceBypass -> "Stock QS active · v${BuildConfig.VERSION_NAME}"
            isSafe -> "Safe Mode active — reset below"
            lower.contains("active") -> "Active" + (if (time.isNotEmpty()) " since $time" else "") + " · v${BuildConfig.VERSION_NAME}"
            else -> "v${BuildConfig.VERSION_NAME}"
        }
        statusLine.setTextColor(if (isSafe || config.forceBypass) t.warn else t.textSecondary)
    }

    private fun renderActiveTab(animate: Boolean = false) {
        contentColumn.animate().cancel()
        contentColumn.removeAllViews()
        when (activeTab) {
            0 -> buildHomeTab()
            1 -> buildCustomizeTab()
            else -> buildSystemTab()
        }
        if (animate) {
            contentColumn.alpha = 0f
            contentColumn.translationY = 8f * density
            contentColumn.animate().alpha(1f).translationY(0f).setDuration(160L).setInterpolator(BentoMotion.emphasizedDecel).start()
        } else {
            contentColumn.alpha = 1f
            contentColumn.translationY = 0f
        }
    }

    // =========================================================================
    // TAB 0 — HOME (Status · Style Picker · Live Preview · Quick Actions)
    // =========================================================================
    private fun buildHomeTab() {
        val t = tokens()
        val (status, _, _) = ConfigStore.getLastStatus(this)
        val inSafeMode = status.lowercase(Locale.US).contains("safe mode")

        if (inSafeMode) {
            val warnCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = m3Rounded(t.warnBg, dpF(22))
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
                text = "Installed v${BuildConfig.VERSION_NAME}" + if (sz.isNotEmpty()) " · $sz" else ""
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

        // Master Enable Banner
        val masterBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val bg = if (config.enabled) t.accentContainer else t.bgCard
            background = m3Ripple(bg, t.ripple, dpF(26))
            setPadding(dp(20), dp(18), dp(18), dp(18))
            isClickable = true
        }
        val mTxt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mTxt.addView(TextView(this).apply {
            text = "Custom Quick Settings"
            setTextColor(if (config.enabled) t.onAccentContainer else t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        mTxt.addView(TextView(this).apply {
            val mode = QsConfig.themeModeNames.getOrElse(config.themeMode) { "Auto" }
            val styleName = inferStyleName(config)
            text = if (config.enabled) "$styleName · $mode theme" else "Paused — stock Quick Settings active"
            setTextColor(if (config.enabled) t.onAccentContainer else t.textSecondary)
            alpha = if (config.enabled) 0.80f else 1f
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

        // 2x2 Modern Panel Style Cards
        addSectionHeader("Panel style", t, topDp = 18)
        buildStyleGrid(t)

        // Live Preview (Portrait)
        if (!lastIsLandscape) {
            addBlock(buildPreviewSection(t, forLandscape = false), topDp = 16)
        }

        // Clean 2-Item Quick Actions
        val customPresets = PresetStore.loadAll(this)
        addSectionGroup("Quick actions", t) {
            if (config.isOneUiStyle) {
                actionItem(
                    "Edit tiles & layout",
                    "Reorder cards, add or move toggles, and pick 1-Swipe controls",
                    null
                ) {
                    showOneUiEditorDialog()
                }
            } else {
                actionItem(
                    "Edit tiles & layout",
                    "Arrange, resize and customize Full & Short Quick Settings",
                    null
                ) {
                    startActivity(Intent(this@MainActivity, TileEditorActivity::class.java))
                }
            }
            actionItem(
                "Saved presets",
                if (customPresets.isEmpty()) "Save your setup or import a shared preset"
                else "${customPresets.size} saved · Apply, share or import",
                if (customPresets.isEmpty()) null else "${customPresets.size}"
            ) {
                showPresetsManagerDialog()
            }
        }
    }

    private fun buildStyleGrid(t: M3Tokens) {
        data class StyleMeta(val desc: String, val dotColor: Int)
        fun metaFor(name: String): StyleMeta = when (name) {
            "One UI" -> StyleMeta("One UI 7/8.5, 9.0 & 9.5 Glass · QuickStar", Color.parseColor("#2B7FFF"))
            "iOS Control" -> StyleMeta("Liquid Glass · Semantic controls", Color.parseColor("#0A84FF"))
            else -> StyleMeta("Inspired by Axion OS · Solid by default, blur optional", Color.parseColor("#67B7F7"))
        }

        val currentStyleName = inferStyleName(config)
        val presets = QsConfig.presets
        var idx = 0
        while (idx < presets.size) {
            val isLastSingle = (idx == presets.lastIndex && presets.size % 2 == 1)
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val colsInRow = if (isLastSingle) 1 else 2
            for (c in 0 until colsInRow) {
                val entry = presets.getOrNull(idx + c) ?: continue
                val (name, presetCfg) = entry
                val meta = metaFor(name)
                val sel = activePresetName == name || (activePresetName == "Custom" && currentStyleName == name)
                val bg = if (sel) t.accentContainer else t.bgCard
                val titleCol = if (sel) t.onAccentContainer else t.textPrimary
                val subCol = if (sel) t.onAccentContainer else t.textSecondary

                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    isClickable = true
                    isFocusable = true
                    background = m3Ripple(bg, t.ripple, dpF(20))
                    setPadding(dp(14), dp(13), dp(14), dp(13))
                    setOnClickListener {
                        if (::contentScroll.isInitialized) savedScrollY = contentScroll.scrollY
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
                        toast("Switched to $name")
                    }
                }

                val topRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                topRow.addView(View(this).apply {
                    background = m3Rounded(meta.dotColor, 999f)
                }, LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(8) })
                topRow.addView(TextView(this).apply {
                    text = name
                    setTextColor(titleCol)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                if (sel) {
                    topRow.addView(UiIconView(this, "check", titleCol), LinearLayout.LayoutParams(dp(15), dp(15)))
                }
                card.addView(topRow)

                card.addView(TextView(this).apply {
                    text = meta.desc
                    setTextColor(subCol)
                    alpha = if (sel) 0.78f else 1f
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(5), 0, 0)
                })

                row.addView(card, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (!isLastSingle && c == 0) marginEnd = dp(8)
                })
            }
            contentColumn.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                if (idx > 0) topMargin = dp(8)
            })
            idx += colsInRow
        }
    }


    private fun showOneUiEditorDialog(initialTab: Int = 0) {
        val t = tokens()
        val dm = resources.displayMetrics
        val isLand = dm.widthPixels > dm.heightPixels

        val decoded = BentoItem.decodeList(config.qsLayoutJson)
        val explicitCards = decoded.map { it.id }.filter { it.startsWith("oneui:") }.distinct()
        val visibleInit = if (explicitCards.isNotEmpty()) explicitCards else OneUiPanelView.ALL_CARDS
        val editCardOrder = mutableListOf<String>().apply {
            addAll(visibleInit)
            OneUiPanelView.ALL_CARDS.forEach { if (it !in this) add(it) }
        }
        val editHiddenCards = OneUiPanelView.ALL_CARDS.filterNot { it in visibleInit }.toMutableSet()

        val explicitToggles = decoded
            .filter { item ->
                val k = BentoItem.canonicalKey(item.id)
                !item.id.startsWith("oneui:") && !item.isWidget && k != "wifi" && k != "bt"
            }
            .map { it.id }
            .distinctBy { BentoItem.canonicalKey(it) }
        val editToggles = (if (explicitToggles.isNotEmpty()) explicitToggles else OneUiPanelView.DEFAULT_TOGGLES).toMutableList()

        val qqsCustom = config.resolvedQqsLayout()
            .filter { item ->
                val k = BentoItem.canonicalKey(item.id)
                !item.isWidget && k != "wifi" && k != "bt"
            }
            .map { it.id }
        val compactCap = config.oneUiCompactToggleCount.coerceIn(4, 6)
        val editCompactToggles = (qqsCustom + listOf("sound", "cell", "flashlight", "location", "rotation", "dark"))
            .distinctBy { BentoItem.canonicalKey(it) }
            .take(compactCap)
            .toMutableList()

        var editTab = initialTab.coerceIn(0, 2)
        var editFilter = 0 // 0=All, 1=System, 2=Custom
        var selectedToggleIdx = -1
        var selectedCompactIdx = -1
        var resetArmed = false
        var statusMsg: String? = null

        val dlg = Dialog(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setCanceledOnTouchOutside(true)
        }

        val dlgRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = m3Rounded(t.bgRoot, dpF(28))
            clipToOutline = true
        }

        var disarmResetTask: Runnable? = null
        var clearToastTask: Runnable? = null

        fun friendlyName(spec: String): String = when (spec.lowercase(Locale.US)) {
            "sound" -> "Sound"
            "quickshare" -> "Quick Share"
            else -> BentoItem.friendlyName(spec)
        }

        fun collectPool(usedKeys: Set<String>): List<String> {
            val sysSpecs = readSystemTileSpecs()
            val all = (OneUiPanelView.DEFAULT_TOGGLES + listOf(
                "hotspot", "dnd", "reduce_brightness", "saver", "alarm",
                "cameratoggle", "mictoggle", "qr_code_scanner", "wallet", "cast", "controls", "quickshare"
            ) + sysSpecs)
                .filter { spec ->
                    val k = BentoItem.canonicalKey(spec)
                    k != "wifi" && k != "bt"
                }
                .distinctBy { BentoItem.canonicalKey(it) }
                .filter { BentoItem.canonicalKey(it) !in usedKeys }
            return when (editFilter) {
                1 -> all.filter { !it.startsWith("custom(", true) }
                2 -> all.filter { it.startsWith("custom(", true) }
                else -> all
            }
        }

        // ---- Header ----
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(t.bgCard)
            setPadding(dp(18), dp(14), dp(14), dp(10))
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(this).apply {
            text = "Edit One UI panel"
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
        })
        titleCol.addView(TextView(this).apply {
            text = "Also editable via the pencil icon inside Quick Settings"
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        topRow.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })

        val resetBtn = TextView(this).apply {
            text = "Reset"
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            background = m3Ripple(t.bgHigh, t.ripple, 999f)
            setPadding(dp(12), dp(7), dp(12), dp(7))
        }
        topRow.addView(resetBtn)
        header.addView(topRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val tabHolder = FrameLayout(this).apply { setPadding(0, dp(10), 0, 0) }
        header.addView(tabHolder, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // Fixed-height pinned action / hint bar (prevents grid shifting)
        val actionSlot = FrameLayout(this).apply {
            setBackgroundColor(t.bgCard)
            setPadding(dp(14), dp(0), dp(14), dp(10))
        }
        val bodyScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipChildren = true
            clipToPadding = true
            setBackgroundColor(t.bgRoot)
        }
        val bodyCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(16))
        }
        bodyScroll.addView(bodyCol, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))

        dlgRoot.addView(header)
        dlgRoot.addView(actionSlot, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(54)))
        dlgRoot.addView(View(this).apply { setBackgroundColor(t.divider) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)))
        dlgRoot.addView(bodyScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        lateinit var renderTabs: () -> Unit
        lateinit var renderActionBar: () -> Unit
        lateinit var renderBody: () -> Unit

        fun showStatus(msg: String) {
            clearToastTask?.let { dlgRoot.removeCallbacks(it) }
            statusMsg = msg
            renderActionBar()
            val task = Runnable {
                statusMsg = null
                renderActionBar()
            }
            clearToastTask = task
            dlgRoot.postDelayed(task, 1600L)
        }

        fun syncResetBtn() {
            resetBtn.text = if (resetArmed) "Confirm?" else "Reset"
            resetBtn.setTextColor(if (resetArmed) Color.WHITE else t.textSecondary)
            resetBtn.background = m3Ripple(if (resetArmed) t.warn else t.bgHigh, t.ripple, 999f)
        }

        resetBtn.setOnClickListener {
            if (!resetArmed) {
                resetArmed = true
                syncResetBtn()
                disarmResetTask?.let { dlgRoot.removeCallbacks(it) }
                val task = Runnable {
                    resetArmed = false
                    syncResetBtn()
                }
                disarmResetTask = task
                dlgRoot.postDelayed(task, 2600L)
            } else {
                disarmResetTask?.let { dlgRoot.removeCallbacks(it) }
                resetArmed = false
                syncResetBtn()
                when (editTab) {
                    0 -> {
                        editCardOrder.clear(); editCardOrder.addAll(OneUiPanelView.ALL_CARDS); editHiddenCards.clear()
                        showStatus("Cards reset to default")
                    }
                    1 -> {
                        editToggles.clear(); editToggles.addAll(OneUiPanelView.DEFAULT_TOGGLES); selectedToggleIdx = -1
                        showStatus("Toggles reset to default")
                    }
                    else -> {
                        editCompactToggles.clear(); editCompactToggles.addAll(OneUiPanelView.DEFAULT_COMPACT_TOGGLES); selectedCompactIdx = -1
                        showStatus("1-Swipe reset to default")
                    }
                }
                renderTabs()
                renderBody()
            }
        }

        renderTabs = {
            tabHolder.removeAllViews()
            val visCards = editCardOrder.count { it !in editHiddenCards }
            val labels = listOf("Cards · $visCards", "Toggles · ${editToggles.size}", "1-Swipe · ${editCompactToggles.size}")
            tabHolder.addView(
                makeConnectedSegments(labels, editTab, t, heightDp = 36, compact = false) { idx ->
                    if (editTab != idx) {
                        editTab = idx
                        selectedToggleIdx = -1
                        selectedCompactIdx = -1
                        resetArmed = false
                        statusMsg = null
                        syncResetBtn()
                        renderTabs()
                        renderActionBar()
                        renderBody()
                        bodyScroll.scrollTo(0, 0)
                    }
                },
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(36))
            )
        }

        fun buildMoveBar(
            label: String,
            canLeft: Boolean,
            canRight: Boolean,
            canUp: Boolean,
            canDown: Boolean,
            showVert: Boolean,
            canRemove: Boolean,
            onMove: (Int) -> Unit,
            onRemove: () -> Unit
        ): View {
            val bar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = m3Rounded(t.bgHigh, dpF(16))
                setPadding(dp(12), dp(6), dp(8), dp(6))
            }
            bar.addView(TextView(this).apply {
                text = label
                setTextColor(t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })

            fun dirBtn(iconName: String, enabled: Boolean, delta: Int): FrameLayout = FrameLayout(this).apply {
                isClickable = enabled
                isFocusable = enabled
                alpha = if (enabled) 1f else 0.35f
                background = m3Ripple(if (enabled) t.accent else t.bgCard, t.ripple, 999f)
                addView(
                    UiIconView(this@MainActivity, iconName, if (enabled) t.accentInk else t.textTertiary),
                    FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER)
                )
                if (enabled) setOnClickListener { onMove(delta) }
            }
            val bSz = dp(28)
            bar.addView(dirBtn("arrow_left", canLeft, -1), LinearLayout.LayoutParams(bSz, bSz).apply { marginEnd = dp(4) })
            if (showVert) {
                bar.addView(dirBtn("arrow_up", canUp, -4), LinearLayout.LayoutParams(bSz, bSz).apply { marginEnd = dp(4) })
                bar.addView(dirBtn("arrow_down", canDown, +4), LinearLayout.LayoutParams(bSz, bSz).apply { marginEnd = dp(4) })
            }
            bar.addView(dirBtn("arrow_right", canRight, +1), LinearLayout.LayoutParams(bSz, bSz).apply { marginEnd = dp(6) })
            if (canRemove) {
                bar.addView(FrameLayout(this).apply {
                    isClickable = true
                    isFocusable = true
                    background = m3Ripple(t.warnBg, t.ripple, 999f)
                    addView(UiIconView(this@MainActivity, "trash", t.warn), FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER))
                    setOnClickListener { onRemove() }
                }, LinearLayout.LayoutParams(bSz, bSz))
            }
            return bar
        }

        renderActionBar = {
            actionSlot.removeAllViews()
            val curMsg = statusMsg
            val barView: View = when {
                curMsg != null -> TextView(this).apply {
                    text = curMsg
                    setTextColor(t.accentInk)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    gravity = Gravity.CENTER
                    background = m3Rounded(t.accent, dpF(16))
                }
                editTab == 1 && selectedToggleIdx in editToggles.indices -> buildMoveBar(
                    label = "${friendlyName(editToggles[selectedToggleIdx])} · #${selectedToggleIdx + 1}",
                    canLeft = selectedToggleIdx > 0,
                    canRight = selectedToggleIdx < editToggles.lastIndex,
                    canUp = selectedToggleIdx >= 4,
                    canDown = selectedToggleIdx + 4 < editToggles.size,
                    showVert = true,
                    canRemove = editToggles.size > 1,
                    onMove = { delta ->
                        val dest = (selectedToggleIdx + delta).coerceIn(0, editToggles.lastIndex)
                        if (dest != selectedToggleIdx) {
                            val moved = editToggles.removeAt(selectedToggleIdx)
                            editToggles.add(dest, moved)
                            selectedToggleIdx = dest
                            renderBody()
                            renderActionBar()
                        }
                    },
                    onRemove = {
                        val removed = friendlyName(editToggles.removeAt(selectedToggleIdx))
                        selectedToggleIdx = -1
                        renderTabs()
                        renderBody()
                        showStatus("Removed $removed")
                    }
                )
                editTab == 2 && selectedCompactIdx in editCompactToggles.indices -> buildMoveBar(
                    label = "Slot #${selectedCompactIdx + 1}: ${friendlyName(editCompactToggles[selectedCompactIdx])}",
                    canLeft = selectedCompactIdx > 0,
                    canRight = selectedCompactIdx < editCompactToggles.lastIndex,
                    canUp = false,
                    canDown = false,
                    showVert = false,
                    canRemove = editCompactToggles.size > 1,
                    onMove = { delta ->
                        val dest = (selectedCompactIdx + delta).coerceIn(0, editCompactToggles.lastIndex)
                        if (dest != selectedCompactIdx) {
                            val moved = editCompactToggles.removeAt(selectedCompactIdx)
                            editCompactToggles.add(dest, moved)
                            selectedCompactIdx = dest
                            renderBody()
                            renderActionBar()
                        }
                    },
                    onRemove = {
                        val removed = friendlyName(editCompactToggles.removeAt(selectedCompactIdx))
                        selectedCompactIdx = -1
                        renderTabs()
                        renderBody()
                        showStatus("Removed $removed")
                    }
                )
                else -> TextView(this).apply {
                    text = when (editTab) {
                        0 -> "Reorder the 5 modular cards or switch any card off"
                        1 -> "Tap a toggle above to move or remove it · Tap + below to add"
                        else -> "Tap a 1-Swipe slot to move or replace it"
                    }
                    setTextColor(t.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                    maxLines = 2
                    setPadding(dp(12), 0, dp(12), 0)
                    background = m3Rounded(t.bgHigh, dpF(16))
                }
            }
            actionSlot.addView(barView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(44)))
        }

        fun buildPoolCard(title: String, usedKeys: Set<String>, onPick: (String) -> Unit): View {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = m3Rounded(t.bgCard, dpF(22))
                setPadding(dp(12), dp(14), dp(12), dp(10))
            }
            card.addView(TextView(this).apply {
                text = title
                setTextColor(t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(4), 0, dp(4), dp(8))
            })

            val filterRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(2), 0, dp(2), dp(10))
            }
            listOf("All", "System", "Custom").forEachIndexed { idx, lbl ->
                val sel = editFilter == idx
                val chip = TextView(this).apply {
                    text = lbl
                    setTextColor(if (sel) t.onAccentContainer else t.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
                    typeface = Typeface.create(if (sel) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
                    background = m3Ripple(if (sel) t.accentContainer else t.bgHigh, t.ripple, 999f)
                    setPadding(dp(12), dp(5), dp(12), dp(5))
                    setOnClickListener {
                        if (editFilter != idx) {
                            editFilter = idx
                            renderBody()
                        }
                    }
                }
                filterRow.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(6)
                })
            }
            card.addView(filterRow)

            val pool = collectPool(usedKeys)
            if (pool.isEmpty()) {
                card.addView(TextView(this).apply {
                    text = if (editFilter == 2) "No unused custom app tiles found." else "All toggles in this category are already added."
                    setTextColor(t.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                    setPadding(dp(4), dp(4), dp(4), dp(8))
                })
                return card
            }

            var i = 0
            while (i < pool.size) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 0, 0, dp(10))
                }
                for (c in 0 until 4) {
                    val spec = pool.getOrNull(i + c)
                    val cell = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                    }
                    if (spec != null) {
                        val iconWrap = FrameLayout(this)
                        val circle = FrameLayout(this).apply {
                            background = m3Rounded(t.bgHigh, 999f)
                            addView(
                                ImageView(this@MainActivity).apply {
                                    setImageDrawable(BentoIconDrawable.forContext(this@MainActivity, iconForSpec(spec), t.textPrimary))
                                },
                                FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
                            )
                        }
                        iconWrap.addView(circle, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER))
                        val plus = FrameLayout(this).apply {
                            background = m3Rounded(t.accent, 999f)
                            addView(UiIconView(this@MainActivity, "plus", t.accentInk), FrameLayout.LayoutParams(dp(10), dp(10), Gravity.CENTER))
                        }
                        iconWrap.addView(plus, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.TOP or Gravity.END))
                        cell.addView(iconWrap, LinearLayout.LayoutParams(dp(52), dp(48)))
                        cell.addView(TextView(this).apply {
                            text = friendlyName(spec)
                            setTextColor(t.textPrimary)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            gravity = Gravity.CENTER
                            setPadding(dp(2), dp(4), dp(2), 0)
                        })
                        cell.isClickable = true
                        cell.background = m3Ripple(Color.TRANSPARENT, t.ripple, dpF(14))
                        cell.setOnClickListener { onPick(spec) }
                    }
                    row.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                }
                card.addView(row)
                i += 4
            }
            return card
        }

        renderBody = {
            val savedY = bodyScroll.scrollY
            bodyCol.removeAllViews()

            when (editTab) {
                0 -> {
                    val outerR = dpF(20)
                    val innerR = dpF(4)
                    editCardOrder.forEachIndexed { idx, cardId ->
                        val (title, subtitle, icon) = when (cardId) {
                            OneUiPanelView.CARD_CONNECTIVITY -> Triple("Connectivity", "Wi-Fi & Bluetooth pills", BentoIcon.WIFI)
                            OneUiPanelView.CARD_TOGGLES -> Triple("Quick Toggles", "${editToggles.size} buttons · 4×3 grid", BentoIcon.GRID)
                            OneUiPanelView.CARD_MEDIA -> Triple("Media Player", "Now playing & Media output", BentoIcon.MUSIC)
                            OneUiPanelView.CARD_SLIDERS -> Triple("Brightness & Volume", "Dual sliders with auto & mixer", BentoIcon.BRIGHTNESS)
                            else -> Triple("Bottom Shortcuts", "Device Control & Smart View", BentoIcon.HOME_CONTROLS)
                        }
                        val isVis = cardId !in editHiddenCards
                        val rowCard = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            background = m3ShapeRipple(t.bgCard, t.ripple, m3ItemRadii(idx, editCardOrder.size, outerR, innerR))
                            setPadding(dp(12), dp(11), dp(12), dp(11))
                            alpha = if (isVis) 1f else 0.54f
                        }
                        val badgeIcon = ImageView(this).apply {
                            setImageDrawable(BentoIconDrawable.forContext(this@MainActivity, icon, if (isVis) t.accentInk else t.textPrimary))
                        }
                        val badge = FrameLayout(this).apply {
                            background = m3Rounded(if (isVis) t.accent else t.bgHigh, 999f)
                            addView(badgeIcon, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
                        }
                        rowCard.addView(badge, LinearLayout.LayoutParams(dp(36), dp(36)))

                        val txtCol = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(dp(10), 0, dp(6), 0)
                        }
                        txtCol.addView(TextView(this).apply {
                            text = title
                            setTextColor(t.textPrimary)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        })
                        val subTv = TextView(this).apply {
                            text = if (isVis) subtitle else "Hidden"
                            setTextColor(t.textSecondary)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        }
                        txtCol.addView(subTv)
                        rowCard.addView(txtCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

                        if (cardId == OneUiPanelView.CARD_TOGGLES) {
                            rowCard.addView(TextView(this).apply {
                                text = "Tiles ›"
                                setTextColor(t.onAccentContainer)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                                background = m3Ripple(t.accentContainer, t.ripple, 999f)
                                setPadding(dp(8), dp(4), dp(8), dp(4))
                                setOnClickListener {
                                    editTab = 1
                                    renderTabs()
                                    renderActionBar()
                                    renderBody()
                                    bodyScroll.scrollTo(0, 0)
                                }
                            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
                        }

                        fun arrowBtn(iconName: String, enabled: Boolean, delta: Int): FrameLayout = FrameLayout(this).apply {
                            isClickable = enabled
                            alpha = if (enabled) 1f else 0.32f
                            background = m3Ripple(t.bgHigh, t.ripple, 999f)
                            addView(UiIconView(this@MainActivity, iconName, t.textPrimary), FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER))
                            if (enabled) setOnClickListener {
                                val dest = (idx + delta).coerceIn(0, editCardOrder.lastIndex)
                                if (dest != idx) {
                                    val moved = editCardOrder.removeAt(idx)
                                    editCardOrder.add(dest, moved)
                                    renderBody()
                                }
                            }
                        }
                        rowCard.addView(arrowBtn("arrow_up", idx > 0, -1), LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(4) })
                        rowCard.addView(arrowBtn("arrow_down", idx < editCardOrder.lastIndex, +1), LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(8) })

                        val sw = M3Switch(this, t).apply { setCheckedState(isVis, animate = false) }
                        sw.onCheckedChanged = { checked ->
                            val visNow = editCardOrder.count { it !in editHiddenCards }
                            if (!checked && cardId !in editHiddenCards && visNow <= 1) {
                                sw.setCheckedState(true, animate = true)
                                showStatus("Keep at least 1 card visible")
                            } else {
                                if (checked) editHiddenCards.remove(cardId) else editHiddenCards.add(cardId)
                                rowCard.alpha = if (checked) 1f else 0.54f
                                badge.background = m3Rounded(if (checked) t.accent else t.bgHigh, 999f)
                                badgeIcon.setImageDrawable(
                                    BentoIconDrawable.forContext(this@MainActivity, icon, if (checked) t.accentInk else t.textPrimary)
                                )
                                subTv.text = if (checked) subtitle else "Hidden"
                                renderTabs()
                            }
                        }
                        rowCard.addView(sw)

                        bodyCol.addView(rowCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            if (idx > 0) topMargin = dp(2)
                        })
                    }
                }

                1 -> {
                    val activeCard = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = m3Rounded(t.bgCard, dpF(22))
                        setPadding(dp(10), dp(12), dp(10), dp(10))
                    }
                    val pages = ((editToggles.size + 11) / 12).coerceAtLeast(1)
                    activeCard.addView(TextView(this).apply {
                        text = "Active toggles · ${editToggles.size} tiles · $pages ${if (pages == 1) "page" else "pages"}"
                        setTextColor(t.textPrimary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setPadding(dp(6), 0, dp(6), dp(8))
                    })

                    val rows = ((editToggles.size + 3) / 4).coerceAtLeast(1)
                    for (r in 0 until rows) {
                        if (r > 0 && r % 3 == 0) {
                            activeCard.addView(TextView(this).apply {
                                text = "Page ${(r / 3) + 1}"
                                setTextColor(t.accent)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                                setPadding(dp(6), dp(8), 0, dp(4))
                            })
                        }
                        val row = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            setPadding(0, 0, 0, dp(6))
                        }
                        for (c in 0 until 4) {
                            val idx = r * 4 + c
                            val spec = editToggles.getOrNull(idx)
                            val cell = LinearLayout(this).apply {
                                orientation = LinearLayout.VERTICAL
                                gravity = Gravity.CENTER_HORIZONTAL
                                setPadding(dp(2), dp(4), dp(2), dp(4))
                            }
                            if (spec != null) {
                                val sel = idx == selectedToggleIdx
                                val ink = if (sel) t.accentInk else t.textPrimary
                                cell.addView(FrameLayout(this).apply {
                                    background = m3Rounded(if (sel) t.accent else t.bgHigh, 999f)
                                    addView(
                                        ImageView(this@MainActivity).apply {
                                            setImageDrawable(BentoIconDrawable.forContext(this@MainActivity, iconForSpec(spec), ink))
                                        },
                                        FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER)
                                    )
                                }, LinearLayout.LayoutParams(dp(46), dp(46)))
                                cell.addView(TextView(this).apply {
                                    text = friendlyName(spec)
                                    setTextColor(if (sel) t.accent else t.textPrimary)
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
                                    typeface = Typeface.create(if (sel) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
                                    maxLines = 1
                                    ellipsize = TextUtils.TruncateAt.END
                                    gravity = Gravity.CENTER
                                    setPadding(dp(2), dp(4), dp(2), 0)
                                })
                                cell.isClickable = true
                                cell.background = m3Ripple(Color.TRANSPARENT, t.ripple, dpF(14))
                                cell.setOnClickListener {
                                    selectedToggleIdx = if (selectedToggleIdx == idx) -1 else idx
                                    renderBody()
                                    renderActionBar()
                                }
                            }
                            row.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                        }
                        activeCard.addView(row)
                    }
                    bodyCol.addView(activeCard)

                    val usedKeys = editToggles.map { BentoItem.canonicalKey(it) }.toSet()
                    bodyCol.addView(
                        buildPoolCard("Available toggles", usedKeys) { spec ->
                            editToggles.add(spec)
                            selectedToggleIdx = -1
                            renderTabs()
                            renderBody()
                            showStatus("Added ${friendlyName(spec)} · ${editToggles.size} toggles")
                        },
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
                    )
                }

                else -> {
                    val previewCard = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = m3Rounded(t.bgCard, dpF(22))
                        setPadding(dp(12), dp(14), dp(12), dp(14))
                    }
                    previewCard.addView(TextView(this).apply {
                        text = "1-Swipe Quick Strip (${editCompactToggles.size}/$compactCap)"
                        setTextColor(t.textPrimary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setPadding(dp(4), 0, 0, dp(12))
                    })
                    val slotRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    for (i in 0 until compactCap) {
                        val spec = editCompactToggles.getOrNull(i)
                        val sel = i == selectedCompactIdx
                        val cell = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER_HORIZONTAL
                            setPadding(dp(2), dp(2), dp(2), dp(2))
                        }
                        if (spec != null) {
                            val ink = if (sel) t.accentInk else t.textPrimary
                            cell.addView(FrameLayout(this).apply {
                                background = m3Rounded(if (sel) t.accent else t.bgHigh, 999f)
                                addView(
                                    ImageView(this@MainActivity).apply {
                                        setImageDrawable(BentoIconDrawable.forContext(this@MainActivity, iconForSpec(spec), ink))
                                    },
                                    FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
                                )
                            }, LinearLayout.LayoutParams(dp(50), dp(50)))
                            cell.addView(TextView(this).apply {
                                text = friendlyName(spec)
                                setTextColor(if (sel) t.accent else t.textPrimary)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                                typeface = Typeface.create(if (sel) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                gravity = Gravity.CENTER
                                setPadding(dp(2), dp(5), dp(2), 0)
                            })
                            cell.isClickable = true
                            cell.background = m3Ripple(Color.TRANSPARENT, t.ripple, dpF(14))
                            cell.setOnClickListener {
                                selectedCompactIdx = if (selectedCompactIdx == i) -1 else i
                                renderBody()
                                renderActionBar()
                            }
                        } else {
                            cell.addView(FrameLayout(this).apply {
                                background = m3Rounded(Color.TRANSPARENT, 999f, dp(1), t.accent)
                                addView(UiIconView(this@MainActivity, "plus", t.accent), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
                            }, LinearLayout.LayoutParams(dp(50), dp(50)))
                            cell.addView(TextView(this).apply {
                                text = "Empty"
                                setTextColor(t.textSecondary)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                                gravity = Gravity.CENTER
                                setPadding(0, dp(5), 0, 0)
                            })
                        }
                        slotRow.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    }
                    previewCard.addView(slotRow)
                    bodyCol.addView(previewCard)

                    val usedKeys = editCompactToggles.map { BentoItem.canonicalKey(it) }.toSet()
                    val poolTitle = when {
                        editCompactToggles.size < compactCap -> "Tap a toggle to add to 1-Swipe"
                            selectedCompactIdx in editCompactToggles.indices -> "Replace Slot #${selectedCompactIdx + 1} (${friendlyName(editCompactToggles[selectedCompactIdx])})"
                            else -> "Tap a slot above, or tap below to replace Slot #$compactCap"
                    }
                    bodyCol.addView(
                        buildPoolCard(poolTitle, usedKeys) { spec ->
                            val msg: String
                            if (editCompactToggles.size < compactCap) {
                                editCompactToggles.add(spec)
                                selectedCompactIdx = editCompactToggles.lastIndex
                                msg = "Added ${friendlyName(spec)} to Slot #${editCompactToggles.size}"
                            } else {
                                val at = if (selectedCompactIdx in editCompactToggles.indices) selectedCompactIdx else (compactCap - 1)
                                editCompactToggles[at] = spec
                                selectedCompactIdx = at
                                msg = "Set Slot #${at + 1} to ${friendlyName(spec)}"
                            }
                            renderTabs()
                            renderBody()
                            showStatus(msg)
                        },
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
                    )
                }
            }

            if (savedY > 0) {
                val vto = bodyScroll.viewTreeObserver
                if (vto != null && vto.isAlive) {
                    vto.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                        override fun onPreDraw(): Boolean {
                            val cv = bodyScroll.viewTreeObserver
                            if (cv != null && cv.isAlive) cv.removeOnPreDrawListener(this)
                            bodyScroll.scrollTo(0, savedY)
                            return true
                        }
                    })
                }
            }
        }

        // ---- Footer ----
        dlgRoot.addView(View(this).apply { setBackgroundColor(t.divider) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)))
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(t.bgCard)
            setPadding(dp(14), dp(10), dp(14), dp(12))
        }
        footer.addView(
            makePillButton("Cancel", t.bgHigh, t.textPrimary, t) { dlg.dismiss() },
            LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(8) }
        )
        footer.addView(
            makePillButton("Save", t.accent, t.accentInk, t) {
                val activeCards = editCardOrder.filterNot { it in editHiddenCards }.ifEmpty { listOf(OneUiPanelView.CARD_TOGGLES) }
                val fullItems = mutableListOf<BentoItem>()
                activeCards.forEach { cardId ->
                    val rs = when (cardId) {
                        OneUiPanelView.CARD_TOGGLES -> 3
                        OneUiPanelView.CARD_SLIDERS -> 2
                        else -> 1
                    }
                    fullItems.add(BentoItem(cardId, 4, rs))
                }
                val finalToggles = editToggles.ifEmpty { OneUiPanelView.DEFAULT_TOGGLES }
                finalToggles.forEach { spec -> fullItems.add(BentoItem(spec, 1, 1)) }

                val finalCompact = editCompactToggles.take(compactCap).ifEmpty { OneUiPanelView.DEFAULT_COMPACT_TOGGLES }
                val qqsItems = listOf(BentoItem("wifi", 2, 1), BentoItem("bt", 2, 1)) +
                    finalCompact.map { BentoItem(it, 1, 1) } +
                    listOf(BentoItem(BentoItem.ID_BRIGHTNESS, 4, 1))

                val nextCfg = config.copy(
                    qsLayoutJson = BentoItem.encodeList(fullItems),
                    qqsLayoutJson = BentoItem.encodeList(qqsItems)
                )
                applyConfig(nextCfg, immediateSave = true, rerenderTab = true)
                dlg.dismiss()
                toast("One UI layout saved")
            },
            LinearLayout.LayoutParams(0, dp(40), 1.2f)
        )
        dlgRoot.addView(footer)

        dlg.setOnDismissListener {
            disarmResetTask?.let { dlgRoot.removeCallbacks(it) }
            clearToastTask?.let { dlgRoot.removeCallbacks(it) }
        }

        renderTabs()
        renderActionBar()
        renderBody()

        dlg.setContentView(dlgRoot)
        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.55f)
            val targetW = (dm.widthPixels * if (isLand) 0.86f else 0.94f).roundToInt().coerceAtMost(dp(if (isLand) 680 else 440))
            val targetH = (dm.heightPixels * if (isLand) 0.92f else 0.86f).roundToInt()
            setLayout(targetW, targetH)
        }
        dlg.show()
    }

    // =========================================================================
    // TAB 1 — CUSTOMIZE (100% Style-Aware — Only Working Settings Shown!)
    // =========================================================================
    private fun buildCustomizeTab() {
        val t = tokens()
        val isOneUi = config.isOneUiStyle
        val isIos = config.isIosStyle
        val isBento = !isOneUi && !isIos

        // Subtle banner telling the user which style they're tuning
        val pill = TextView(this).apply {
            text = "Customizing ${inferStyleName(config)} · showing only options for this style"
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            setPadding(dp(14), dp(9), dp(14), dp(9))
            background = m3Rounded(t.bgCard, dpF(16))
        }
        addBlock(pill, topDp = 2)

        // 1) APPEARANCE
        addSectionGroup("Appearance", t) {
            segmentedItem("Theme", QsConfig.themeModeNames, config.themeMode) { idx ->
                applyConfig(config.copy(themeMode = idx), immediateSave = true, rebuildThemeIfChanged = true, rerenderTab = true)
            }
            if (isOneUi) {
                segmentedItem("One UI layout", listOf("7 / 8.5", "One UI 9.0", "One UI 9.5"), config.oneUiLayoutStyle) { idx ->
                    applyConfig(config.copy(oneUiLayoutStyle = idx), immediateSave = true, rerenderTab = true)
                }
                segmentedItem("Active tile style", listOf("White Glass", "Color Fill", "Glow Ring"), config.oneUiActiveStyle) { idx ->
                    applyConfig(config.copy(oneUiActiveStyle = idx), immediateSave = true)
                }
                segmentedItem("Card surface", listOf("Airy Glass", "Frosted", "Solid"), config.oneUiSurfaceMode) { idx ->
                    applyConfig(config.copy(oneUiSurfaceMode = idx), immediateSave = true)
                }
                sliderItem("Card roundness", config.oneUiCardRadius, 18, 36, "dp") { v ->
                    applyConfig(config.copy(oneUiCardRadius = v))
                }
                switchItem("Dynamic wallpaper accent", "Use Monet color instead of Samsung Blue", config.useMonetAccent) {
                    applyConfig(config.copy(useMonetAccent = it), immediateSave = true, rerenderTab = true)
                }
                if (!config.useMonetAccent) {
                    val accentChoices = listOf(
                        "Samsung Blue" to "#2B7FFF",
                        "Galaxy Indigo" to "#5C6CFF",
                        "Mint" to "#12B886",
                        "Violet" to "#845EF7",
                        "Coral" to "#FF5A5F",
                        "Amber" to "#F59F00"
                    )
                    val curAccentIdx = accentChoices.indexOfFirst { it.second.equals(config.accentColor, true) }.let { if (it >= 0) it else 0 }
                    scrollableChoiceItem("Accent color", accentChoices.map { it.first }, curAccentIdx) { idx ->
                        applyConfig(config.copy(accentColor = accentChoices[idx].second), immediateSave = true)
                    }
                }
                switchItem("Clock & date in panel", "Show extra clock below the status bar", config.showHeaderDate) {
                    applyConfig(config.copy(showHeaderDate = it), immediateSave = true)
                }
            } else if (isIos) {
                segmentedItem("Liquid Glass finish", listOf("Clear", "Tinted"), config.glassTintMode) { idx ->
                    applyConfig(config.copy(glassTintMode = idx), immediateSave = true)
                }
                if (config.themeMode == 0) {
                    switchItem(
                        "Light glass in Light mode",
                        if (config.iosFollowSystemLight) "Frosted white Light glass with dark icons in system Light mode"
                        else "Keeps smoked dark glass even in system Light mode",
                        config.iosFollowSystemLight
                    ) {
                        applyConfig(config.copy(iosFollowSystemLight = it), immediateSave = true, rerenderTab = true)
                    }
                }
            } else {
                switchItem(
                    "Background blur",
                    if (config.panelTranslucentMode) "Frosted live blur on — adjust below"
                    else "Off — solid surface matching device theme",
                    config.panelTranslucentMode
                ) { blurOn ->
                    if (blurOn) {
                        val restoreInt = appPrefs.getInt("axion_last_blur_intensity", 55).coerceIn(10, 100)
                        val restoreTint = appPrefs.getInt("axion_last_blur_tint", 72).coerceIn(0, 96)
                        applyConfig(
                            config.copy(
                                panelTranslucentMode = true,
                                transparencyIntensity = restoreInt,
                                panelTintAlpha = restoreTint
                            ),
                            immediateSave = true,
                            rerenderTab = true
                        )
                    } else {
                        if (config.transparencyIntensity > 0) {
                            appPrefs.edit()
                                .putInt("axion_last_blur_intensity", config.transparencyIntensity)
                                .putInt("axion_last_blur_tint", config.panelTintAlpha.coerceIn(0, 96))
                                .apply()
                        }
                        applyConfig(
                            config.copy(
                                panelTranslucentMode = false,
                                transparencyIntensity = 0,
                                panelTintAlpha = 225
                            ),
                            immediateSave = true,
                            rerenderTab = true
                        )
                    }
                }
                if (config.panelTranslucentMode) {
                    sliderItem(
                        "Blur transparency",
                        config.transparencyIntensity.coerceIn(10, 100), 10, 100, "%",
                        quickChips = listOf("Soft" to 30, "Frost" to 55, "Glass" to 70, "Clear" to 85)
                    ) { v ->
                        appPrefs.edit().putInt("axion_last_blur_intensity", v).apply()
                        applyConfig(config.copy(transparencyIntensity = v, panelTranslucentMode = true))
                    }
                    sliderItem("Backdrop tint", config.panelTintAlpha.coerceIn(0, 96), 0, 96, "") { v ->
                        appPrefs.edit().putInt("axion_last_blur_tint", v).apply()
                        applyConfig(config.copy(panelTintAlpha = v))
                    }
                    switchItem("Adaptive frost tint", "Blend neutral tint while blur is enabled", config.useAxionGlassTint) {
                        applyConfig(config.copy(useAxionGlassTint = it))
                    }
                }
                switchItem("Dynamic wallpaper accent", "Follow system Monet palette", config.useMonetAccent) {
                    applyConfig(config.copy(useMonetAccent = it), rerenderTab = true)
                }
                actionItem(
                    "Custom colors",
                    if (config.useMonetAccent) "Monet accent active" else "Accent, surfaces, icons and tint",
                    null
                ) {
                    showCustomColorsDialog()
                }
            }
        }

        // 1b) ONE UI 8.5 QUICKSTAR CONTROLS (ONLY shown for One UI)
        if (isOneUi) {
            val utilChoices = listOf(
                "Device Control" to "controls",
                "Smart View" to "cast",
                "Modes" to "dnd",
                "Quick Share" to "quickshare",
                "Wallet" to "wallet",
                "QR Scanner" to "qr_code_scanner",
                "Screen Record" to "screenrecord",
                "Settings" to "settings"
            )
            val leftIdx = utilChoices.indexOfFirst { it.second.equals(config.oneUiUtilLeftSpec, true) }.let { if (it >= 0) it else 0 }
            val rightIdx = utilChoices.indexOfFirst { it.second.equals(config.oneUiUtilRightSpec, true) }.let { if (it >= 0) it else 1 }

            addSectionGroup("One UI QuickStar", t) {
                if (config.oneUiLayoutStyle == 0) {
                    segmentedItem("Slider layout", listOf("Horizontal", "Vertical"), if (config.oneUiVerticalSliders) 1 else 0) { idx ->
                        applyConfig(config.copy(oneUiVerticalSliders = idx == 1), immediateSave = true, rerenderTab = true)
                    }
                    if (!config.oneUiVerticalSliders) {
                        switchItem("Dock Eye comfort & Dark mode", "Show quick toggles inside the slider card", config.oneUiSliderDockToggles) {
                            applyConfig(config.copy(oneUiSliderDockToggles = it), immediateSave = true)
                        }
                    }
                }
                segmentedItem("1-Swipe style", listOf("Classic Cards", "One UI 9"), config.oneUiCompactStyle) { idx ->
                    applyConfig(config.copy(oneUiCompactStyle = idx), immediateSave = true, rerenderTab = true)
                }
                segmentedItem("Slider bar style", listOf("White", "Accent"), if (config.oneUiAccentSliders) 1 else 0) { idx ->
                    applyConfig(config.copy(oneUiAccentSliders = idx == 1), immediateSave = true)
                }
                switchItem("Show slider percentage", "Display numeric % level on Brightness & Volume bars", config.oneUiShowSliderPercent) {
                    applyConfig(config.copy(oneUiShowSliderPercent = it), immediateSave = true)
                }
                switchItem("Show toggle labels", "Display tile names beneath the 4×3 quick circles", config.tileShowLabel) {
                    applyConfig(config.copy(tileShowLabel = it), immediateSave = true)
                }
                switchItem("1-Swipe Wi-Fi & BT pills", "Show top Connectivity pills on single swipe", config.oneUiCompactShowConn) {
                    applyConfig(config.copy(oneUiCompactShowConn = it), immediateSave = true)
                }
                switchItem("1-Swipe brightness bar", "Show quick brightness slider on single swipe", config.oneUiCompactShowBrightness) {
                    applyConfig(config.copy(oneUiCompactShowBrightness = it), immediateSave = true)
                }
                segmentedItem("1-Swipe quick toggles", listOf("4 toggles", "6 toggles"), if (config.oneUiCompactToggleCount >= 6) 1 else 0) { idx ->
                    applyConfig(config.copy(oneUiCompactToggleCount = if (idx == 1) 6 else 4), immediateSave = true)
                }
                scrollableChoiceItem("Left bottom shortcut", utilChoices.map { it.first }, leftIdx) { idx ->
                    applyConfig(config.copy(oneUiUtilLeftSpec = utilChoices[idx].second), immediateSave = true)
                }
                scrollableChoiceItem("Right bottom shortcut", utilChoices.map { it.first }, rightIdx) { idx ->
                    applyConfig(config.copy(oneUiUtilRightSpec = utilChoices[idx].second), immediateSave = true)
                }
            }
        }

        // 2) BEHAVIOR & SHORT QS
        addSectionGroup("Quick Settings behavior", t) {
            switchItem("1-Swipe Compact strip", "Show custom quick controls above notifications", config.showBentoQqs) {
                applyConfig(config.copy(showBentoQqs = it), immediateSave = true, rerenderTab = true)
            }
            if (config.showBentoQqs) {
                switchItem("Remove empty notification gap", "Pull notifications snugly below Compact QS", config.qqsCollapseEmptySpace) {
                    applyConfig(config.copy(qqsCollapseEmptySpace = it), immediateSave = true)
                }
                sliderItem("Notification gap", config.qqsBottomGap, 0, 36, "dp") { v ->
                    applyConfig(config.copy(qqsBottomGap = v))
                }
            }
            switchItem("Landscape split-shade", "QS on left, notifications on right (Restart UI)", config.landscapeSplitShade) {
                applyConfig(config.copy(landscapeSplitShade = it), immediateSave = true)
            }
            switchItem("Haptic feedback", "Subtle tactile ticks on toggles and sliders", config.sliderHaptics) {
                applyConfig(config.copy(sliderHaptics = it), immediateSave = true)
            }
        }

        // 3) MEDIA & FLASHLIGHT
        addSectionGroup("Media & flashlight", t) {
            if (isBento) {
                switchItem("Show media card", "Album artwork and playback controls", config.showMediaCard) {
                    applyConfig(config.copy(showMediaCard = it), rerenderTab = true)
                }
                if (config.showMediaCard) {
                    scrollableChoiceItem("Media card style", QsConfig.mediaStyleNames, config.mediaStyle) { idx ->
                        applyConfig(config.copy(mediaStyle = idx), immediateSave = true)
                    }
                    switchItem("Show timeline seek bar", "Draggable playback scrubber", config.mediaShowSeekBar) {
                        applyConfig(config.copy(mediaShowSeekBar = it))
                    }
                }
            }
            switchItem("Auto-crop video black bars", "Trim letterbox bars on YouTube & video art", config.mediaTrimLetterbox) {
                applyConfig(config.copy(mediaTrimLetterbox = it), immediateSave = true)
            }
            switchItem("Long-press media to expand", "Tap opens app · long-press opens expanded player", config.mediaPopupOnLongPress) {
                applyConfig(config.copy(mediaPopupOnLongPress = it), immediateSave = true)
            }
            sliderItem("Flashlight default brightness", config.torchIntensityPercent, 10, 100, "%") { v ->
                applyConfig(config.copy(torchIntensityPercent = v))
            }
            actionItem(
                "Test flashlight popup",
                "Preview ${inferStyleName(config)} intensity slider live",
                null
            ) {
                previewTorchDialog()
            }
        }

        // 4) AXION OS LAYOUT & SHAPES (ONLY shown for Axion OS)
        if (isBento) {
            addSectionGroup("Grid & tile shapes", t) {
                segmentedItem("Columns", listOf("4 columns", "5 columns"), if (config.columns == 5) 1 else 0) { idx ->
                    applyConfig(config.copy(columns = if (idx == 1) 5 else 4), immediateSave = true)
                }
                switchItem("Horizontal paged swipe", "Swipe pages left/right instead of vertical scroll", config.qsHorizontalPaging) {
                    applyConfig(config.copy(qsHorizontalPaging = it))
                }
                sliderItem("Rows per page", config.qsRowsPerPage, 3, 7, "") { v ->
                    applyConfig(config.copy(qsRowsPerPage = v))
                }
                segmentedItem("Slider style", QsConfig.sliderStyleNames, config.sliderStyle) { idx ->
                    applyConfig(config.copy(sliderStyle = idx), immediateSave = true)
                }
                sliderItem("Tile corner shape", config.tileRadius.coerceAtMost(60), 0, 60, "dp", circleAt = 56) { v ->
                    applyConfig(config.copy(tileRadius = if (v >= 56) 999 else v))
                }
                switchItem("Labels on 1×1 tiles", "Show text under single icons", config.tileShowLabel) {
                    applyConfig(config.copy(tileShowLabel = it))
                }
                switchItem("Subtitles on 2×1 pills", "Wi-Fi network & Bluetooth device name", config.pillShowSubtitle) {
                    applyConfig(config.copy(pillShowSubtitle = it))
                }
                actionItem("Density & spacing", "Side margins, gaps and pill height", null) {
                    showCompactSpacingDialog()
                }
            }
        }
    }

    // =========================================================================
    // TAB 2 — SYSTEM (Updates · Backup & Reset · Safety & Developer Sheet)
    // =========================================================================
    private fun buildSystemTab() {
        val t = tokens()

        addSectionGroup("Updates", t) {
            customItem {
                val wrap = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(18), dp(15), dp(18), dp(15))
                }
                wrap.addView(TextView(this@MainActivity).apply {
                    text = "QS Studio v${BuildConfig.VERSION_NAME}"
                    setTextColor(t.textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                })
                wrap.addView(TextView(this@MainActivity).apply {
                    text = "Build ${BuildConfig.VERSION_CODE} · Direct GitHub APK updates"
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
            switchItem("Auto-check every 6 hours", "Check for new releases when opening app", AppUpdater.isAutoCheckEnabled(this@MainActivity)) {
                AppUpdater.setAutoCheckEnabled(this@MainActivity, it)
            }
        }

        addSectionGroup("Backup & reset", t) {
            actionItem("Export config JSON", "Copy your full settings & layout to clipboard", null) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("QS Studio Config", config.toJson()))
                toast("Config copied to clipboard")
            }
            actionItem("Import config JSON", "Restore settings from a copied backup", null) {
                showImportDialog()
            }
            actionItem("Reset current style", "Restore clean defaults for ${inferStyleName(config)}", null, titleColor = t.warn) {
                val targetName = inferStyleName(config)
                val targetPreset = QsConfig.presets.firstOrNull { it.first == targetName }?.second ?: QsConfig()
                styleAndShow(
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Reset $targetName?")
                        .setMessage("Restores default layout and settings for $targetName.")
                        .setPositiveButton("Reset") { _, _ ->
                            setActivePreset(targetName)
                            applyConfig(
                                targetPreset.copy(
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
                            toast("Restored $targetName defaults")
                        }
                        .setNegativeButton("Cancel", null),
                    t
                )
            }
        }

        addSectionGroup("Safety & tools", t) {
            switchItem(
                "Temporarily use stock QS",
                if (config.forceBypass) "Bypass active — custom QS paused" else "Switch back to system Quick Settings without disabling module",
                config.forceBypass,
                titleColor = if (config.forceBypass) t.warn else null
            ) {
                applyConfig(config.copy(forceBypass = it), immediateSave = true, rerenderTab = true)
            }
            switchItem("Accidental touch guard", "Lock slider axis and ignore stray touches during swipe", config.accidentalTouchGuard) {
                applyConfig(config.copy(accidentalTouchGuard = it), immediateSave = true)
            }
            val kb = MicroLogger.fileSizeBytes(this@MainActivity) / 1024L
            actionItem(
                "Developer & diagnostics",
                "Crash watchdog, hook health, micro-trace logs & Safe Mode",
                if (kb > 0L) "${kb} KB" else null
            ) {
                showDeveloperToolsDialog()
            }
        }
    }

    private fun showDeveloperToolsDialog() {
        val t = tokens()
        val kb = MicroLogger.fileSizeBytes(this) / 1024L
        val recentTail = MicroLogger.readRecent(this, 120_000)
        val errCount = if (recentTail.isBlank()) 0 else recentTail.lines().count { it.contains("[ERR]") }
        val jankCount = if (recentTail.isBlank()) 0 else recentTail.lines().count { it.contains("JANK_SPIKE") }
        val hz = MicroTelemetry.readCurrentRefreshRate(this).roundToInt()
        val tokenSet = AppUpdater.getToken(this).isNotEmpty()
        showSheetDialog("Developer & diagnostics") {
            customItem {
                val box = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(13), dp(16), dp(13))
                }
                box.addView(TextView(this@MainActivity).apply {
                    text = "Live telemetry · ${hz}Hz display"
                    setTextColor(t.accent)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                })
                box.addView(TextView(this@MainActivity).apply {
                    text = "Logs: ${kb} KB · Errors: $errCount · Jank spikes: $jankCount\n${MicroTelemetry.compactRamLine(this@MainActivity)}"
                    setTextColor(t.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = Typeface.MONOSPACE
                    setPadding(0, dp(4), 0, 0)
                })
                box
            }
            switchItem("Crash-loop watchdog", "Auto-pause module after 3 crashes in 30s", config.crashGuardEnabled) {
                applyConfig(config.copy(crashGuardEnabled = it), immediateSave = true)
            }
            switchItem("Micro-trace logging", "Record FPS, jank, RAM, tile response, popups & edit actions", config.microLogEnabled) {
                MicroLogger.setEnabled(it)
                applyConfig(config.copy(microLogEnabled = it), immediateSave = true)
            }
            actionItem("Hook diagnostics & device specs", "SystemUI hook health, FPS/smoothness, RAM & hardware specs", null) {
                showDiagnosticsDialog()
            }
            actionItem("Micro-trace logs", "Search, filter by category (PERF, TILE, POPUP, EDIT, ERR...)", "${kb} KB") {
                showMicroLogsDialog()
            }
            actionItem("Save full report (.txt) to Downloads", "Exports 100% uncut logs, config & specs (zero cuts)", null, titleColor = t.accent) {
                saveUncutReportToDownloads()
            }
            actionItem("Share full report (.txt file)", "Share complete uncut .txt attachment via share sheet", null) {
                shareDiagnosticTxtFile()
            }
            actionItem("Copy compact bug report", "Rollups + recent tail for quick clipboard paste", null) {
                val bundle = MicroTelemetry.buildFullDiagnosticBundle(this@MainActivity, config, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("QS Studio Full Bug Report", bundle))
                toast("Compact diagnostic bundle copied (${bundle.length / 1024} KB)")
            }
            actionItem("Capture device & RAM snapshot now", "Write a fresh hardware, display & memory snapshot into logs", null) {
                MicroLogger.log("DEV", "MANUAL_SNAPSHOT ${MicroTelemetry.buildDeviceSpecBlock(this@MainActivity).replace("\n", " | ")}")
                MicroTelemetry.logRamSnapshot(this@MainActivity, "MANUAL")
                MicroLogger.flushNow()
                toast("Snapshot written to micro-trace logs")
            }
            actionItem("Reset Safe Mode", "Clear CrashGuard lock and re-enable QS", null) {
                resetSafeMode()
            }
            actionItem("GitHub token", if (tokenSet) "Saved locally" else "Optional (only for private repos)", null) {
                showPrivateRepoTokenDialog()
            }
        }
    }

    private fun showCompactSpacingDialog() {
        val t = tokens()
        showSheetDialog("Density & spacing") {
            sliderItem("Side margins", config.outerPaddingH, 8, 32, "dp") { applyConfig(config.copy(outerPaddingH = it)) }
            sliderItem("Grid gap", config.gapH, 6, 22, "dp") { applyConfig(config.copy(gapH = it, gapV = it)) }
            sliderItem("Pill height", config.pillHeight, 56, 96, "dp") { applyConfig(config.copy(pillHeight = it)) }
            actionItem("Restore defaults", "Reset margins, gap and pill height", null, titleColor = t.accent) {
                val d = QsConfig()
                applyConfig(
                    config.copy(outerPaddingH = d.outerPaddingH, gapH = d.gapH, gapV = d.gapV, pillHeight = d.pillHeight),
                    immediateSave = true,
                    rerenderTab = true
                )
                toast("Spacing restored")
            }
        }
    }

    // =========================================================================
    // LIVE PREVIEW CARD
    // =========================================================================
    private fun buildPreviewSection(t: M3Tokens, forLandscape: Boolean): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = m3Rounded(t.bgCard, dpF(22))
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(2), if (previewExpanded || forLandscape) dp(10) else 0)
        }
        val title = TextView(this).apply {
            text = "Live preview"
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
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
            val modeToggle = makeConnectedSegments(listOf("Full", "1-Swipe"), if (previewQqs) 1 else 0, t, heightDp = 30, compact = true) { idx ->
                previewQqs = idx == 1
                livePreview?.previewQqs = previewQqs
            }
            val orientToggle = makeConnectedSegments(listOf("Port", "Land"), if (previewLandscape) 1 else 0, t, heightDp = 30, compact = true) { idx ->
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
                background = m3Rounded(if (t.isDark) Color.parseColor("#0D1012") else Color.parseColor("#DCE3EA"), dpF(16))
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
                    if (forLandscape) 0 else dp(232),
                    if (forLandscape) 1f else 0f
                )
            )
        }
        return card
    }

    // =========================================================================
    // MATERIAL 3 EXPRESSIVE GROUP DSL (BORDERLESS TONAL)
    // =========================================================================
    private inner class GroupScope(private val ctx: Context, private val t: M3Tokens) {
        val items = mutableListOf<View>()

        fun customItem(factory: () -> View) { items.add(factory()) }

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
                setPadding(dp(18), dp(14), dp(16), dp(14))
                setOnClickListener { onClick() }
            }
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            col.addView(TextView(ctx).apply {
                text = title
                setTextColor(titleColor ?: t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.2f)
            })
            if (subtitle.isNotEmpty()) {
                col.addView(TextView(ctx).apply {
                    text = subtitle
                    setTextColor(t.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
                    setLineSpacing(2f * density, 1f)
                    setPadding(0, dp(2), 0, 0)
                })
            }
            row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10) })
            if (!trailingValue.isNullOrEmpty()) {
                row.addView(TextView(ctx).apply {
                    text = trailingValue
                    setTextColor(t.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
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
                setPadding(dp(18), dp(13), dp(16), dp(13))
            }
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            col.addView(TextView(ctx).apply {
                text = title
                setTextColor(titleColor ?: t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.2f)
            })
            if (subtitle.isNotEmpty()) {
                col.addView(TextView(ctx).apply {
                    text = subtitle
                    setTextColor(t.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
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
                setPadding(dp(18), dp(13), dp(18), dp(11))
            }
            val top = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(2))
            }
            top.addView(TextView(ctx).apply {
                text = label
                setTextColor(t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.2f)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val readout = TextView(ctx).apply {
                text = fmt(value)
                setTextColor(t.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.2f)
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
                setPadding(dp(18), dp(13), dp(18), dp(13))
            }
            wrap.addView(TextView(ctx).apply {
                text = label
                setTextColor(t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.2f)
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
                setPadding(dp(18), dp(13), dp(18), dp(13))
            }
            wrap.addView(TextView(ctx).apply {
                text = label
                setTextColor(t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.2f)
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

    private fun addSectionHeader(title: String, t: M3Tokens, topDp: Int = 18) {
        contentColumn.addView(TextView(this).apply {
            text = title
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(10), dp(topDp), dp(10), dp(7))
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
        if (title != null) addSectionHeader(title, t, topDp = 18)
        else contentColumn.addView(View(this), LinearLayout.LayoutParams(1, dp(10)))

        val count = scope.items.size
        val outerR = dpF(22)
        val innerR = dpF(4)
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
            b.background = m3ShapeRipple(if (sel) t.accentContainer else t.bgHigh, t.ripple, radii)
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
    // DIALOGS & SHEETS
    // =========================================================================
    private fun applyDialogChrome(dialog: AlertDialog, t: M3Tokens) {
        dialog.window?.setBackgroundDrawable(m3Rounded(t.bgCard, dpF(28)))
        val titleId = resources.getIdentifier("alertTitle", "id", "android")
        if (titleId != 0) {
            dialog.findViewById<TextView>(titleId)?.apply {
                setTextColor(t.textPrimary)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
        }
        dialog.findViewById<TextView>(android.R.id.message)?.setTextColor(t.textSecondary)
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
        scope.items.forEachIndexed { idx, view ->
            val radii = m3ItemRadii(idx, count, outerR, innerR)
            view.background = m3ShapeRipple(t.bgRoot, t.ripple, radii)
            col.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                if (idx < count - 1) bottomMargin = dp(2)
            })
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
                        .setMessage("Enter hex color (e.g. #1B76FF)")
                        .setView(wrap)
                        .setPositiveButton("Apply") { _, _ ->
                            val next = input.text.toString().trim()
                            if (runCatching { Color.parseColor(next) }.isSuccess) onSave(next)
                            else toast("Invalid hex color")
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
            hint = "Preset name (e.g. My Clean One UI)"
            setTextColor(t.textPrimary); setHintTextColor(t.textTertiary); setSingleLine(true)
        }
        val descEt = EditText(this).apply {
            hint = "Short note (optional)"
            setTextColor(t.textPrimary); setHintTextColor(t.textTertiary); setSingleLine(true)
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), 0)
            addView(nameEt)
            addView(descEt, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        styleAndShow(
            AlertDialog.Builder(this)
                .setTitle("Save current preset")
                .setView(wrap)
                .setPositiveButton("Save") { _, _ ->
                    val name = nameEt.text?.toString()?.trim().orEmpty()
                    if (name.isEmpty()) { toast("Enter a preset name"); return@setPositiveButton }
                    if (QsConfig.isReservedPresetName(name)) { toast("\"$name\" is a built-in name — pick another"); return@setPositiveButton }
                    PresetStore.save(this, name = name, author = "", description = descEt.text?.toString().orEmpty(), config = config)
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
            setTextColor(t.textPrimary); setHintTextColor(t.textTertiary); minLines = 5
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
                    if (parsed == null) { toast("Invalid preset JSON"); return@setPositiveButton }
                    val safePreset = if (QsConfig.isReservedPresetName(parsed.name)) parsed.copy(name = "${parsed.name} Custom") else parsed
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
            setText(preset.name); setTextColor(t.textPrimary); setHintTextColor(t.textTertiary); setSingleLine(true)
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(8), dp(22), 0); addView(input)
        }
        styleAndShow(
            AlertDialog.Builder(this)
                .setTitle("Rename preset")
                .setView(wrap)
                .setPositiveButton("Save") { _, _ ->
                    val next = input.text?.toString()?.trim().orEmpty()
                    if (next.isEmpty()) { toast("Enter a preset name"); return@setPositiveButton }
                    if (QsConfig.isReservedPresetName(next)) { toast("\"$next\" is a built-in name"); return@setPositiveButton }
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
        showSheetDialog("Saved presets") {
            actionItem("Save current setup", "Snapshot your active panel & toggles", null, titleColor = t.accent) {
                showSavePresetDialog()
            }
            actionItem("Import preset JSON", "Paste a shared preset from clipboard", null) {
                showImportPresetDialog()
            }
            if (list.isEmpty()) {
                customItem {
                    TextView(this@MainActivity).apply {
                        text = "No saved presets yet."
                        setTextColor(t.textSecondary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setPadding(dp(18), dp(14), dp(18), dp(14))
                    }
                }
            } else {
                list.forEach { preset ->
                    val meta = preset.description.ifBlank { "Custom preset · Tap for options" }
                    actionItem(preset.name, meta, null) {
                        val options = arrayOf("Apply", "Rename", "Copy JSON", "Share preset", "Delete")
                        styleAndShow(
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle(preset.name)
                                .setItems(options) { _, which ->
                                    when (which) {
                                        0 -> {
                                            preset.toConfigOrNull()?.let { cfg ->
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
                                            if (activePresetName == preset.name) setActivePreset(inferStyleName(config))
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

    private fun readSystemTileSpecs(): List<String> {
        val raw = runCatching { Settings.Secure.getString(contentResolver, "sysui_qs_tiles") }.getOrNull().orEmpty()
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
        val label = (if (previewQqs) "1-Swipe" else "Full QS") + (if (previewLandscape) " · Landscape" else " · Portrait")
        val builder = AlertDialog.Builder(this)
            .setTitle("${inferStyleName(config)} · $label")
            .setView(wrap)
            .setNegativeButton("Close", null)
        builder.setPositiveButton("Edit tiles") { _, _ ->
            if (config.isOneUiStyle) showOneUiEditorDialog()
            else startActivity(Intent(this, TileEditorActivity::class.java))
        }
        styleAndShow(builder, t)
    }

    private fun showDiagnosticsDialog() {
        val t = tokens()
        val (status, diag, _) = ConfigStore.getLastStatus(this)
        val fullReport = buildString {
            append("=== DEVICE & DISPLAY ===\n")
            append(MicroTelemetry.buildDeviceSpecBlock(this@MainActivity)).append("\n")
            append("App RAM: ").append(MicroTelemetry.compactRamLine(this@MainActivity)).append("\n\n")
            append("=== SYSTEMUI HOOK & PERF ===\n")
            append("Status: ").append(status).append("\n\n")
            append(diag)
        }
        val scroll = ScrollView(this).apply {
            background = m3Rounded(t.bgRoot, dpF(14))
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(4))
            addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(420)))
        }
        scroll.addView(TextView(this).apply {
            text = fullReport
            typeface = Typeface.MONOSPACE
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
            setTextIsSelectable(true)
        })
        styleAndShow(
            AlertDialog.Builder(this)
                .setTitle("Hook diagnostics & specs")
                .setView(wrap)
                .setPositiveButton("Copy") { _, _ ->
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("QS Studio Diagnostics", fullReport))
                    toast("Diagnostics copied")
                }
                .setNeutralButton("Save .txt") { _, _ ->
                    saveUncutReportToDownloads()
                }
                .setNegativeButton("Close", null),
            t
        )
    }

    private fun showMicroLogsDialog() {
        val t = tokens()
        val categories = listOf("ALL", "ERR", "PERF", "RAM", "TILE", "POPUP", "EDIT", "TOUCH", "EXP", "FULL", "QQS", "LAND", "HOOK", "CFG", "DEV")
        var activeCat = "ALL"
        var searchQuery = ""
        var allLines = emptyList<String>()
        var totalBytes = 0L

        fun reloadDisk() {
            val raw = MicroLogger.readRecent(this, 320_000)
            totalBytes = MicroLogger.fileSizeBytes(this)
            allLines = if (raw.isBlank()) emptyList() else raw.trimEnd().lines()
        }
        reloadDisk()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(4))
        }
        val topMetaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(6))
        }
        val metaTv = TextView(this).apply {
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
        }
        val refreshBtn = Button(this).apply {
            text = "Refresh"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
            setTextColor(t.accent)
            background = m3Ripple(t.bgHigh, t.ripple, 999f)
            setPadding(dp(10), 0, dp(10), 0)
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0; stateListAnimator = null
        }
        topMetaRow.addView(metaTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topMetaRow.addView(refreshBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)))
        root.addView(topMetaRow)

        val searchInput = EditText(this).apply {
            hint = "Search logs (e.g. wifi, JANK, NO_CHANGE, RESIZE)..."
            setTextColor(t.textPrimary)
            setHintTextColor(t.textTertiary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            setSingleLine(true)
            background = m3Rounded(t.bgRoot, dpF(12))
            setPadding(dp(12), dp(7), dp(12), dp(7))
        }
        root.addView(searchInput, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })

        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val chipScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chipRow) }
        root.addView(chipScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })

        val logTv = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.0f)
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(this).apply {
            background = m3Rounded(t.bgRoot, dpF(14))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            addView(logTv)
        }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(340)))

        fun filteredLines(): List<String> {
            val catFiltered = if (activeCat == "ALL") allLines else allLines.filter { it.contains("[$activeCat]") }
            val q = searchQuery.trim()
            return if (q.isEmpty()) catFiltered else catFiltered.filter { it.contains(q, ignoreCase = true) }
        }

        fun filteredText(): String {
            val shown = filteredLines()
            return if (shown.isEmpty()) "(No matching $activeCat events recorded yet)" else shown.joinToString("\n")
        }

        val chipBtns = mutableListOf<Pair<String, Button>>()
        fun renderFilter() {
            chipBtns.forEach { (cat, b) ->
                val sel = cat == activeCat
                b.background = m3Ripple(if (sel) t.accentContainer else t.bgHigh, t.ripple, 999f)
                b.setTextColor(if (sel) t.onAccentContainer else t.textSecondary)
                b.typeface = Typeface.create(if (sel) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
            }
            val shown = filteredLines()
            val errCnt = allLines.count { it.contains("[ERR]") }
            metaTv.text = "${shown.size}/${allLines.size} lines · ${totalBytes / 1024L} KB · ERR:$errCnt"
            logTv.text = if (shown.isEmpty()) "(No matching $activeCat events recorded yet)" else shown.joinToString("\n")
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }

        refreshBtn.setOnClickListener {
            reloadDisk()
            renderFilter()
            toast("Refreshed logs")
        }

        searchInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString().orEmpty()
                renderFilter()
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })

        categories.forEach { cat ->
            val b = Button(this).apply {
                text = cat; isAllCaps = false; setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
                setPadding(dp(11), 0, dp(11), 0); minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0; stateListAnimator = null
                setOnClickListener { activeCat = cat; renderFilter() }
            }
            chipBtns.add(cat to b)
            chipRow.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(29)).apply { marginEnd = dp(5) })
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
            setTextColor(t.textPrimary); setHintTextColor(t.textTertiary); minLines = 4
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0); addView(input)
        }
        styleAndShow(
            AlertDialog.Builder(this)
                .setTitle("Import config JSON")
                .setView(wrap)
                .setPositiveButton("Import") { _, _ ->
                    val imported = QsConfig.fromJsonOrNull(input.text.toString())
                    if (imported == null) toast("Invalid JSON config")
                    else {
                        setActivePreset(inferStyleName(imported))
                        applyConfig(imported, immediateSave = true, rebuildThemeIfChanged = true, rerenderTab = true)
                        toast("Imported config")
                    }
                }
                .setNegativeButton("Cancel", null),
            t
        )
    }

    private fun resetSafeMode() {
        runCatching { sendBroadcast(Intent(QsConfig.ACTION_RESET_SAFE_MODE).setPackage("com.android.systemui")) }
        toast("Resetting Safe Mode...")
        Thread {
            val cleared = runCatching {
                val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "rm -f /data/user_de/0/com.android.systemui/files/axion_qs_bento_guard.json"))
                val code = p.waitFor()
                p.destroy()
                code == 0
            }.getOrDefault(false)
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    toast(if (cleared) "Safe Mode cleared" else "Sent Safe Mode reset")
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
                val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "rm -f /data/user_de/0/com.android.systemui/files/axion_qs_bento_guard.json; killall com.android.systemui"))
                val code = p.waitFor()
                p.destroy()
                if (code == 0) "SystemUI restarting..." else "Root command failed (code $code)"
            }.getOrElse { "Grant root permission to restart SystemUI" }
            runOnUiThread { if (!isFinishing && !isDestroyed) toast(result) }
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
                            maxLvl = runCatching { chars.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1 }.getOrDefault(1)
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

            val setLevel: (Int) -> Unit = { lvl ->
                val id = camId
                if (id != null) {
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
                }
            }
            val savePct: (Int) -> Unit = { pct -> applyConfig(config.copy(torchIntensityPercent = pct), immediateSave = true) }
            val cleanup: () -> Unit = {
                previewCb?.let { cb -> runCatching { cm?.unregisterTorchCallback(cb) } }
                previewCb = null
            }

            val pal = config.resolvePalette(this)
            when {
                config.isOneUiStyle -> OneUiExpandedOverlay.showTorchDialog(
                    context = this,
                    anchorView = null,
                    isDark = pal.isDark,
                    accentColor = pal.accent,
                    maxLevel = safeMax,
                    initialLevel = initLvl,
                    isCurrentlyOn = { localOn },
                    onSetLevel = setLevel,
                    onSavePreferredPercent = savePct,
                    hapticsEnabled = config.sliderHaptics,
                    useActivityWindow = true,
                    onDismiss = cleanup
                )
                config.isIosStyle -> IosTorchOverlay.show(
                    context = this,
                    maxLevel = safeMax,
                    initialLevel = initLvl,
                    isCurrentlyOn = { localOn },
                    onSetLevel = setLevel,
                    onSavePreferredPercent = savePct,
                    hapticsEnabled = config.sliderHaptics,
                    useActivityWindow = true,
                    isDark = pal.isDark,
                    tinted = config.isGlassTinted,
                    onDismiss = cleanup
                )
                else -> SystemUiDialogs.showTorchIntensityDialog(
                    context = this,
                    palette = pal,
                    maxLevel = safeMax,
                    initialLevel = initLvl,
                    isCurrentlyOn = { localOn },
                    onSetLevel = setLevel,
                    onSavePreferredPercent = savePct,
                    hapticsEnabled = config.sliderHaptics,
                    useActivityWindow = true,
                    onDismiss = cleanup
                )
            }
        }.onFailure {
            toast("Unable to open flashlight popup: ${it.message}")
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
                        styleAndShow(
                            AlertDialog.Builder(this)
                                .setTitle("GitHub access required")
                                .setMessage("HTTP ${result.httpCode} for ${AppUpdater.REPO_OWNER}/${AppUpdater.REPO_NAME}.")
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
            text = "v${BuildConfig.VERSION_NAME} → ${info.tagName}" + (if (sz.isNotEmpty()) " · $sz" else "")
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
            max = 100; progress = 0; visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        }
        val progressTv = TextView(this).apply {
            visibility = View.GONE; setTextColor(t.textSecondary); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f); setPadding(0, dp(4), 0, 0)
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
                posBtn.isEnabled = false; posBtn.text = "Downloading…"; neuBtn.isEnabled = false
                progressBar.visibility = View.VISIBLE; progressTv.visibility = View.VISIBLE
                progressBar.isIndeterminate = info.sizeBytes <= 0L; progressTv.text = "Connecting…"

                AppUpdater.downloadUpdate(
                    context = this,
                    info = info,
                    onProgress = { got, total ->
                        if (isFinishing || isDestroyed || !dialog.isShowing) return@downloadUpdate
                        if (total > 0L) {
                            val pct = ((got * 100L) / total).toInt().coerceIn(0, 100)
                            progressBar.isIndeterminate = false; progressBar.progress = pct
                            progressTv.text = "$pct% · ${AppUpdater.formatBytes(got)} / ${AppUpdater.formatBytes(total)}"
                        } else {
                            progressBar.isIndeterminate = true; progressTv.text = AppUpdater.formatBytes(got)
                        }
                    },
                    onComplete = { res ->
                        downloading = false
                        if (isFinishing || isDestroyed) return@downloadUpdate
                        when (res) {
                            is AppUpdater.DownloadResult.Ready -> {
                                readyToInstall = true; progressBar.isIndeterminate = false; progressBar.progress = 100
                                progressTv.text = "Ready to install"; posBtn.isEnabled = true; posBtn.text = "Install now"
                                if (!AppUpdater.launchInstaller(this)) toast("Allow 'Install unknown apps', then tap Install now")
                            }
                            is AppUpdater.DownloadResult.Error -> {
                                progressBar.isIndeterminate = false; progressTv.text = "Error: ${res.message}"
                                posBtn.isEnabled = true; posBtn.text = "Retry"; neuBtn.isEnabled = true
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
        val input = EditText(this).apply {
            hint = "github_pat_..."
            setText(AppUpdater.getToken(this@MainActivity))
            setTextColor(t.textPrimary); setHintTextColor(t.textTertiary)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(10), dp(20), dp(4))
            addView(TextView(this@MainActivity).apply {
                text = "Only needed for private repos. Stored locally on device."
                setTextColor(t.textSecondary); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f); setPadding(0, 0, 0, dp(8))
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
                    toast(if (AppUpdater.getToken(this).isNotEmpty()) "Token saved" else "Token cleared")
                }
                .setNeutralButton("Clear") { _, _ ->
                    AppUpdater.setToken(this, "")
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

    private fun saveUncutReportToDownloads() {
        toast("Exporting 100% uncut logs to Downloads...")
        Thread {
            val bundle = MicroTelemetry.buildFullDiagnosticBundle(
                this, config, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, includeAllUncut = true
            )
            val savedPath = MicroTelemetry.saveBundleToDownloads(this, bundle, BuildConfig.VERSION_NAME)
            val lines = if (bundle.isEmpty()) 0 else bundle.count { it == '\n' } + 1
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (savedPath != null) {
                    toast("Saved uncut ($lines lines · ${bundle.length / 1024} KB) -> $savedPath")
                } else {
                    toast("Save failed — use Share .txt file instead")
                }
            }
        }.start()
    }

    private fun shareDiagnosticTxtFile() {
        toast("Preparing full uncut .txt report...")
        Thread {
            val bundle = MicroTelemetry.buildFullDiagnosticBundle(
                this, config, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, includeAllUncut = true
            )
            val outFile = com.qsstudio.app.update.ApkFileProvider.reportFile(this)
            val ok = runCatching { outFile.writeText(bundle, Charsets.UTF_8); true }.getOrDefault(false)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (!ok) {
                    toast("Failed to prepare .txt report")
                    return@runOnUiThread
                }
                val uri = com.qsstudio.app.update.ApkFileProvider.uriForReportTxt()
                runCatching {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "QS Studio Full Uncut Logs v${BuildConfig.VERSION_NAME}")
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        clipData = ClipData.newRawUri("QS Studio Full Uncut Logs", uri)
                    }
                    startActivity(Intent.createChooser(intent, "Share uncut logs (.txt)"))
                }.onFailure {
                    toast("Share failed: ${it.message}")
                }
            }
        }.start()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
