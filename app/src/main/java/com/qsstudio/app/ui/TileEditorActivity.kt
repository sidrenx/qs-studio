package com.qsstudio.app.ui

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.qsstudio.app.config.BentoGridPacker
import com.qsstudio.app.config.BentoItem
import com.qsstudio.app.config.ConfigStore
import com.qsstudio.app.config.PackedBentoGrid
import com.qsstudio.app.config.PackedBentoItem
import com.qsstudio.app.config.QsConfig
import com.qsstudio.app.config.TileStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * PixelOS 17 / Material 3 Expressive Bento Tile Editor.
 * Matches Home, Style, and System screens identically:
 *  - Full Light & Dark mode via M3Tokens + shared SurfaceStyle (Tonal / Outline / Flat)
 *  - Spacious header with vector Back, Undo stack, Reset, Save pill, and scroll-aware hairline
 *  - Connected Full QS / Short QS switcher + compact Cols / Rows / Paging layout strip
 *  - Recessed borderless WYSIWYG grid canvas using the real QS palette & animated selection
 *  - Slide-in bottom inspector with vector 4-way Move pad, size presets, W/H steppers & 2×2 Split
 *  - Searchable, category-filtered tile catalog inside segmented tonal groups
 *  - Redesigned per-tile Style sheet with pinned 1:1 live preview, M3Sliders, and color swatches
 */
class TileEditorActivity : Activity() {

    private data class EditorSnapshot(
        val full: List<BentoItem>,
        val qqs: List<BentoItem>,
        val columns: Int,
        val rowsPerPage: Int,
        val horizontalPaging: Boolean
    )

    private lateinit var config: QsConfig
    private var surfaceStyle = SurfaceStyle.TONAL
    private var editingQqs = false
    private val fullItems = mutableListOf<BentoItem>()
    private val qqsItems = mutableListOf<BentoItem>()
    private val undoStack = ArrayDeque<EditorSnapshot>()

    private var selectedIndex: Int = -1
    private var copiedStyle: TileStyle? = null
    private var isDirty: Boolean = false
    private var lastGridWidthPx: Int = -1
    private var lastIsDark: Boolean = true
    private var lastIsLandscape: Boolean = false
    private var activeCatalogCategory: String = "All"
    private var catalogQuery: String = ""
    private var inspectorVisible: Boolean = false
    private var lastSelectedForAnim: Int = -1

    private lateinit var mainScroll: ScrollView
    private lateinit var topDivider: View
    private lateinit var headerSubtitle: TextView
    private lateinit var undoBtn: FrameLayout
    private lateinit var undoIcon: UiIconView
    private lateinit var saveBtn: LinearLayout
    private lateinit var saveLabel: TextView
    private lateinit var tabSwitcherHolder: FrameLayout
    private lateinit var gridSizeBar: LinearLayout
    private lateinit var gridWrapper: FrameLayout
    private lateinit var gridCanvas: FrameLayout
    private lateinit var inspectorCard: LinearLayout
    private lateinit var catalogListContainer: LinearLayout
    private lateinit var catalogFilterRow: LinearLayout

    private val appPrefs by lazy { getSharedPreferences("axion_qs_app_state", Context.MODE_PRIVATE) }
    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Int): Int = (v * density).roundToInt()
    private fun dpF(v: Int): Float = v * density
    private fun tokens(): M3Tokens = M3Tokens.of(config.isDarkResolved(this))

    private val activeList: MutableList<BentoItem> get() = if (editingQqs) qqsItems else fullItems

    private val catalogGroups: List<Pair<String, List<BentoItem>>> by lazy {
        val extras = readSystemTileSpecs()
        val systemCustom = extras.filter { it.startsWith("custom(") }.map { BentoItem(it, 1, 1) }
        val knownCustom = listOf(
            BentoItem("custom(com.siddharth.networkswitcher/.NetworkTileService)", 1, 1),
            BentoItem("custom(com.dolby.daxservice/.VqeTileService)", 1, 1),
            BentoItem("custom(com.motorola.dolby.dolbyui/.AudioEffectTileService)", 1, 1),
            BentoItem("custom(com.google.android.googlequicksearchbox/com.google.android.apps.search.soundsearch.quicksettings.SoundSearchTileService)", 1, 1),
            BentoItem("custom(com.google.android.gms/.nearby.sharing.SharingTileService)", 1, 1)
        )
        val mergedCustom = (systemCustom + knownCustom).distinctBy { BentoItem.canonicalKey(it.id) }

        listOf(
            "Widgets" to listOf(
                BentoItem(BentoItem.ID_MEDIA, 2, 2),
                BentoItem(BentoItem.ID_VOLUME, 1, 2),
                BentoItem(BentoItem.ID_BRIGHTNESS, 1, 2),
                BentoItem(BentoItem.ID_RINGER, 2, 1),
                BentoItem(BentoItem.ID_AUTO_BRIGHTNESS, 1, 1),
                BentoItem(BentoItem.ID_VOLUME_MUTE, 1, 1)
            ),
            "Connect" to listOf(
                BentoItem("wifi", 2, 1),
                BentoItem("bt", 2, 1),
                BentoItem("cell", 1, 1),
                BentoItem("hotspot", 1, 1),
                BentoItem("airplane", 1, 1),
                BentoItem("cast", 1, 1),
                BentoItem("saver", 1, 1),
                BentoItem("sync", 1, 1)
            ),
            "Display" to listOf(
                BentoItem("flashlight", 1, 1),
                BentoItem("battery", 1, 1),
                BentoItem("alarm", 1, 1),
                BentoItem("dnd", 1, 1),
                BentoItem("rotation", 1, 1),
                BentoItem("dark", 1, 1),
                BentoItem("night", 1, 1),
                BentoItem("reduce_brightness", 1, 1),
                BentoItem("auto_brightness", 1, 1),
                BentoItem("screenrecord", 1, 1),
                BentoItem("location", 1, 1),
                BentoItem("sound", 1, 1),
                BentoItem("cameratoggle", 1, 1),
                BentoItem("mictoggle", 1, 1),
                BentoItem("qr_code_scanner", 1, 1),
                BentoItem("controls", 1, 1),
                BentoItem("wallet", 1, 1)
            ),
            "Apps" to mergedCustom
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        config = ConfigStore.loadConfig(this)
        surfaceStyle = SurfaceStyle.fromIndex(appPrefs.getInt("app_surface_style", SurfaceStyle.TONAL.index))
        val systemSpecs = readSystemTileSpecs()
        fullItems.addAll(dedupeItems(config.resolvedFullLayout(systemSpecs)))
        qqsItems.addAll(dedupeItems(config.resolvedQqsLayout()))
        buildShell()
    }

    override fun onResume() {
        super.onResume()
        val latestSurface = SurfaceStyle.fromIndex(appPrefs.getInt("app_surface_style", SurfaceStyle.TONAL.index))
        val latestDark = config.isDarkResolved(this)
        if (latestSurface != surfaceStyle || latestDark != lastIsDark) {
            surfaceStyle = latestSurface
            buildShell()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val curLand = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        val curDark = config.isDarkResolved(this)
        if (curDark != lastIsDark || curLand != lastIsLandscape) {
            lastGridWidthPx = -1
            buildShell()
            return
        }
        lastGridWidthPx = -1
        gridWrapper.post {
            val innerW = gridWrapper.width - gridWrapper.paddingLeft - gridWrapper.paddingRight
            if (innerW > dp(180)) {
                lastGridWidthPx = innerW
                renderGrid()
            } else {
                renderAll()
            }
        }
    }

    private fun isLandscape(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
            resources.displayMetrics.widthPixels > resources.displayMetrics.heightPixels

    private fun buildShell() {
        val t = tokens()
        lastIsDark = t.isDark
        lastIsLandscape = isLandscape()
        lastGridWidthPx = -1

        val root = LinearLayout(this).apply {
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

        // ---- CALM, SPACIOUS PIXEL SETTINGS TOP BAR ----
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(if (lastIsLandscape) 10 else 14), dp(14), dp(10))
        }

        val backBtn = makeCircleIconButton("back", t.textPrimary, t, sizeDp = 40, iconDp = 20) {
            handleBack()
        }
        topBar.addView(backBtn, LinearLayout.LayoutParams(dp(40), dp(40)))

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(8), 0)
        }
        titleCol.addView(TextView(this).apply {
            text = "Edit tiles"
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (lastIsLandscape) 19f else 22f)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            letterSpacing = -0.015f
            maxLines = 1
        })
        headerSubtitle = TextView(this).apply {
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            fontFeatureSettings = "tnum"
            setPadding(0, dp(1), 0, 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleCol.addView(headerSubtitle)
        topBar.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        undoIcon = UiIconView(this, "undo", t.textTertiary)
        undoBtn = FrameLayout(this).apply {
            isClickable = true
            isFocusable = true
            val outlineW = if (surfaceStyle == SurfaceStyle.OUTLINE) dp(1) else 0
            background = m3Ripple(t.bgCard, t.ripple, 999f, outlineW, t.stroke)
            addView(undoIcon, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            setOnClickListener { performUndo() }
        }
        topBar.addView(undoBtn, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(6) })

        val resetBtn = makeCircleIconButton("refresh", t.textPrimary, t, sizeDp = 38, iconDp = 17) {
            confirmResetLayout()
        }
        topBar.addView(resetBtn, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(8) })

        saveLabel = TextView(this).apply {
            text = "Save"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
        }
        saveBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dp(16), 0, dp(16), 0)
            addView(saveLabel)
            setOnClickListener { saveAndApply() }
        }
        topBar.addView(saveBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)))
        root.addView(topBar)

        // Scroll-aware top divider
        topDivider = View(this).apply {
            setBackgroundColor(t.divider)
            alpha = 0f
        }
        root.addView(topDivider, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)))

        // ---- SCROLLABLE BODY ----
        mainScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            setOnScrollChangeListener { _, _, sy, _, _ ->
                topDivider.alpha = ((sy - dp(2)) / (14f * density)).coerceIn(0f, 1f)
            }
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(28))
        }

        // Connected Full QS / Short QS switcher
        tabSwitcherHolder = FrameLayout(this)
        body.addView(tabSwitcherHolder, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })

        // Compact Grid Controls strip (Cols | Rows stepper | Paging)
        gridSizeBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val outlineW = if (surfaceStyle == SurfaceStyle.OUTLINE) dp(1) else 0
            background = m3Rounded(
                if (surfaceStyle == SurfaceStyle.FLAT) Color.TRANSPARENT else t.bgCard,
                dpF(18),
                outlineW,
                t.stroke
            )
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        body.addView(gridSizeBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) })

        // Recessed borderless WYSIWYG Grid Canvas
        val stageBg = if (t.isDark) Color.parseColor("#0B0D0F") else Color.parseColor("#DDE3EA")
        val stageStroke = if (surfaceStyle == SurfaceStyle.OUTLINE) dp(1) else 0
        gridWrapper = FrameLayout(this).apply {
            background = m3Rounded(stageBg, dpF(24), stageStroke, t.stroke)
            clipToOutline = true
            setPadding(dp(12), dp(12), dp(12), dp(12))
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                val innerW = v.width - v.paddingLeft - v.paddingRight
                if (innerW > dp(180) && innerW != lastGridWidthPx) {
                    lastGridWidthPx = innerW
                    v.post { renderGrid() }
                }
            }
        }
        gridCanvas = FrameLayout(this)
        gridWrapper.addView(gridCanvas, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ))
        body.addView(gridWrapper, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        // Subtle caption directly on canvas
        body.addView(TextView(this).apply {
            text = "Tap any tile to move, resize, split, or customize its style."
            setTextColor(t.textTertiary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(8), dp(8), dp(8), dp(4))
        })

        // ---- SEARCHABLE TILE CATALOG ----
        body.addView(TextView(this).apply {
            text = "Add tiles"
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(8), dp(16), dp(8), dp(8))
        })

        // Clean M3 Search bar
        val searchBg = if (surfaceStyle == SurfaceStyle.FLAT) t.bgHigh else t.bgCard
        val searchStroke = if (surfaceStyle == SurfaceStyle.OUTLINE) dp(1) else 0
        val searchBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = m3Rounded(searchBg, 999f, searchStroke, t.stroke)
            setPadding(dp(16), 0, dp(10), 0)
        }
        searchBar.addView(UiIconView(this, "search", t.textSecondary), LinearLayout.LayoutParams(dp(17), dp(17)).apply {
            marginEnd = dp(10)
        })
        val clearSearchBtn = FrameLayout(this).apply {
            visibility = if (catalogQuery.isNotEmpty()) View.VISIBLE else View.GONE
            background = m3Ripple(Color.TRANSPARENT, t.ripple, 999f)
            addView(UiIconView(this@TileEditorActivity, "close", t.textSecondary), FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER))
        }
        val searchInput = EditText(this).apply {
            hint = "Search tiles & widgets"
            setText(catalogQuery)
            setTextColor(t.textPrimary)
            setHintTextColor(t.textTertiary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = null
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            setPadding(0, dp(11), 0, dp(11))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    catalogQuery = s?.toString().orEmpty()
                    clearSearchBtn.visibility = if (catalogQuery.isNotEmpty()) View.VISIBLE else View.GONE
                    renderCatalogList()
                }
            })
        }
        clearSearchBtn.setOnClickListener {
            searchInput.setText("")
        }
        searchBar.addView(searchInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        searchBar.addView(clearSearchBtn, LinearLayout.LayoutParams(dp(32), dp(32)))
        body.addView(searchBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })

        // Category Filter Chips
        val filterScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            setPadding(0, 0, 0, dp(10))
        }
        catalogFilterRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        filterScroll.addView(catalogFilterRow)
        body.addView(filterScroll)

        catalogListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(catalogListContainer)

        mainScroll.addView(body)
        root.addView(mainScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // ---- STICKY SLIDE-IN BOTTOM INSPECTOR ----
        val inspStroke = if (surfaceStyle == SurfaceStyle.OUTLINE) dp(1) else 0
        val inspRadii = floatArrayOf(dpF(24), dpF(24), dpF(24), dpF(24), 0f, 0f, 0f, 0f)
        inspectorCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(t.bgNav)
                cornerRadii = inspRadii
                if (inspStroke > 0) setStroke(inspStroke, t.stroke)
            }
            elevation = if (t.isDark) 0f else 8f * density
            setPadding(dp(16), dp(12), dp(16), dp(14))
            visibility = View.GONE
        }
        inspectorVisible = false
        root.addView(inspectorCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        setContentView(root)
        root.requestApplyInsets()
        applySystemBars(t)
        updateTabSwitcher()
        updateHeaderMeta()
        renderAll()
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

    private fun pushUndo() {
        undoStack.addLast(
            EditorSnapshot(
                full = fullItems.map { it.copy() },
                qqs = qqsItems.map { it.copy() },
                columns = config.columns,
                rowsPerPage = config.qsRowsPerPage,
                horizontalPaging = config.qsHorizontalPaging
            )
        )
        while (undoStack.size > 25) undoStack.removeFirst()
    }

    private fun performUndo() {
        val snap = undoStack.removeLastOrNull() ?: return
        fullItems.clear(); fullItems.addAll(snap.full)
        qqsItems.clear(); qqsItems.addAll(snap.qqs)
        config = config.copy(
            columns = snap.columns,
            qsRowsPerPage = snap.rowsPerPage,
            qsHorizontalPaging = snap.horizontalPaging
        )
        if (selectedIndex !in activeList.indices) selectedIndex = -1
        isDirty = true
        tick()
        updateHeaderMeta()
        renderAll()
    }

    private fun markDirty() {
        isDirty = true
        updateHeaderMeta()
    }

    private fun clearDirty() {
        isDirty = false
        updateHeaderMeta()
    }

    private fun updateHeaderMeta() {
        val t = tokens()
        val mode = if (editingQqs) "Short QS" else "Full QS"
        val gridTxt = if (editingQqs) "${config.columns} cols" else "${config.columns}×${config.qsRowsPerPage}"
        headerSubtitle.text = if (isDirty) {
            "$mode · ${activeList.size} tiles · Unsaved"
        } else {
            "$mode · ${activeList.size} tiles · $gridTxt"
        }
        headerSubtitle.setTextColor(if (isDirty) t.accent else t.textSecondary)

        val canUndo = undoStack.isNotEmpty()
        undoBtn.isEnabled = canUndo
        undoBtn.alpha = if (canUndo) 1f else 0.42f
        undoIcon.setIcon("undo", if (canUndo) t.textPrimary else t.textTertiary)

        val saveBg = if (isDirty) t.accent else t.bgCard
        val saveFg = if (isDirty) t.accentInk else t.textSecondary
        val saveOutline = if (!isDirty && surfaceStyle == SurfaceStyle.OUTLINE) dp(1) else 0
        saveBtn.background = m3Ripple(saveBg, t.ripple, 999f, saveOutline, t.stroke)
        saveLabel.setTextColor(saveFg)
        saveLabel.text = if (isDirty) "Save" else "Saved"
    }

    private fun confirmResetLayout() {
        val t = tokens()
        styleAndShow(
            AlertDialog.Builder(this)
                .setTitle("Reset layout?")
                .setMessage(
                    if (editingQqs) "Restore default Short QS (Media + Wi-Fi & Bluetooth)?"
                    else "Restore default Full QS Bento layout?"
                )
                .setPositiveButton("Reset") { _, _ ->
                    pushUndo()
                    if (editingQqs) {
                        qqsItems.clear()
                        qqsItems.addAll(BentoItem.defaultQqsLayout())
                    } else {
                        fullItems.clear()
                        fullItems.addAll(BentoItem.defaultFullLayout(readSystemTileSpecs()))
                    }
                    selectedIndex = -1
                    markDirty()
                    renderAll()
                }
                .setNegativeButton("Cancel", null),
            t
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        handleBack()
    }

    private fun handleBack() {
        if (!isDirty) {
            finish()
            return
        }
        val t = tokens()
        styleAndShow(
            AlertDialog.Builder(this)
                .setTitle("Save changes?")
                .setMessage("Your tile layout edits haven't been saved yet.")
                .setPositiveButton("Save & exit") { _, _ ->
                    if (saveAndApply()) finish()
                }
                .setNeutralButton("Discard") { _, _ -> finish() }
                .setNegativeButton("Cancel", null),
            t
        )
    }

    private fun dedupeItems(raw: List<BentoItem>): List<BentoItem> {
        val seen = HashSet<String>()
        return raw.filter { seen.add(BentoItem.canonicalKey(it.id)) }
    }

    private fun updateTabSwitcher() {
        val t = tokens()
        tabSwitcherHolder.removeAllViews()
        val seg = makeConnectedSegments(
            listOf("Full QS", "Short QS"),
            if (editingQqs) 1 else 0,
            t,
            heightDp = 42,
            compact = false
        ) { idx ->
            val nextQqs = idx == 1
            if (nextQqs != editingQqs) {
                editingQqs = nextQqs
                selectedIndex = -1
                lastSelectedForAnim = -1
                updateHeaderMeta()
                renderAll()
            }
        }
        tabSwitcherHolder.addView(seg, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            dp(42)
        ))
    }

    private fun renderAll() {
        updateHeaderMeta()
        renderGridSizeBar()
        renderGrid()
        renderInspector()
        renderCatalogFilters()
        renderCatalogList()
    }

    private fun renderGridSizeBar() {
        if (!::gridSizeBar.isInitialized) return
        val t = tokens()
        gridSizeBar.removeAllViews()

        // Cols compact connected segment: 4 | 5
        gridSizeBar.addView(TextView(this).apply {
            text = "Cols"
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(0, 0, dp(6), 0)
        })
        val colsSeg = makeConnectedSegments(
            listOf("4", "5"),
            if (config.columns == 5) 1 else 0,
            t,
            heightDp = 30,
            compact = true
        ) { idx ->
            val next = if (idx == 1) 5 else 4
            if (config.columns != next) {
                pushUndo()
                config = config.copy(columns = next)
                markDirty()
                renderGrid()
                renderInspector()
            }
        }
        gridSizeBar.addView(colsSeg, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(30)
        ))

        if (!editingQqs) {
            gridSizeBar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

            // Rows compact stepper: (−) 7 (+)
            gridSizeBar.addView(TextView(this).apply {
                text = "Rows"
                setTextColor(t.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(4), 0, dp(6), 0)
            })
            val rowMinus = makeCircleIconButton("minus", if (config.qsRowsPerPage > 3) t.textPrimary else t.textTertiary, t, sizeDp = 28, iconDp = 13, fill = t.bgHigh) {
                if (config.qsRowsPerPage > 3) {
                    pushUndo()
                    config = config.copy(qsRowsPerPage = config.qsRowsPerPage - 1)
                    markDirty()
                    renderGridSizeBar()
                    renderGrid()
                }
            }.apply { isEnabled = config.qsRowsPerPage > 3; alpha = if (isEnabled) 1f else 0.4f }

            val rowVal = TextView(this).apply {
                text = "${config.qsRowsPerPage}"
                setTextColor(t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                fontFeatureSettings = "tnum"
                gravity = Gravity.CENTER
            }
            val rowPlus = makeCircleIconButton("plus", if (config.qsRowsPerPage < 7) t.textPrimary else t.textTertiary, t, sizeDp = 28, iconDp = 13, fill = t.bgHigh) {
                if (config.qsRowsPerPage < 7) {
                    pushUndo()
                    config = config.copy(qsRowsPerPage = config.qsRowsPerPage + 1)
                    markDirty()
                    renderGridSizeBar()
                    renderGrid()
                }
            }.apply { isEnabled = config.qsRowsPerPage < 7; alpha = if (isEnabled) 1f else 0.4f }

            gridSizeBar.addView(rowMinus, LinearLayout.LayoutParams(dp(28), dp(28)))
            gridSizeBar.addView(rowVal, LinearLayout.LayoutParams(dp(24), dp(28)))
            gridSizeBar.addView(rowPlus, LinearLayout.LayoutParams(dp(28), dp(28)))

            gridSizeBar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

            // Paged vs Scroll pill
            val pagedOn = config.qsHorizontalPaging
            val pageBtn = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                background = m3Ripple(if (pagedOn) t.accentContainer else t.bgHigh, t.ripple, 999f)
                setPadding(dp(11), 0, dp(11), 0)
                addView(TextView(this@TileEditorActivity).apply {
                    text = if (pagedOn) "Paged" else "Scroll"
                    setTextColor(if (pagedOn) t.onAccentContainer else t.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                })
                setOnClickListener {
                    pushUndo()
                    config = config.copy(qsHorizontalPaging = !config.qsHorizontalPaging)
                    markDirty()
                    tick()
                    renderGridSizeBar()
                    renderGrid()
                }
            }
            gridSizeBar.addView(pageBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)))
        } else {
            gridSizeBar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            gridSizeBar.addView(TextView(this).apply {
                text = "Auto height · 2–4 rows"
                setTextColor(t.textTertiary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                fontFeatureSettings = "tnum"
            })
        }
    }

    private fun renderGrid() {
        gridCanvas.removeAllViews()
        val t = tokens()
        val pal = config.resolvePalette(this)
        val cols = config.columns.coerceIn(3, 5)
        val measured = if (::gridWrapper.isInitialized && gridWrapper.width > 0) {
            gridWrapper.width - gridWrapper.paddingLeft - gridWrapper.paddingRight
        } else 0
        val baseW = if (measured > dp(180)) measured else resources.displayMetrics.widthPixels - dp(16 * 2 + 12 * 2)
        val innerW = baseW.coerceAtLeast(dp(220))
        val gap = dp(8)
        val cellW = ((innerW - gap * (cols - 1)) / cols.toFloat()).roundToInt()
        val cellH = if (editingQqs) {
            val scale = innerW / 432f
            (config.pillHeight * scale).roundToInt().coerceAtLeast(dp(48))
        } else if (config.tileSquareLock) {
            cellW
        } else {
            (cellW * 0.90f).roundToInt().coerceAtLeast(dp(56))
        }

        if (activeList.isEmpty()) {
            gridCanvas.layoutParams = FrameLayout.LayoutParams(innerW, dp(140))
            gridCanvas.addView(TextView(this).apply {
                text = "No tiles yet — add some from below"
                setTextColor(t.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                gravity = Gravity.CENTER
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            return
        }

        val showPaged = !editingQqs && config.qsHorizontalPaging
        val pages = if (showPaged) {
            BentoGridPacker.packPaged(activeList, cols, config.qsRowsPerPage.coerceIn(3, 7))
        } else {
            listOf(BentoGridPacker.pack(activeList, cols))
        }

        val pageHeaderH = if (showPaged) dp(24) else 0
        val pageGap = if (showPaged) dp(18) else 0
        var totalH = 0
        val pageOffsets = IntArray(pages.size)
        pages.forEachIndexed { pgIdx, pg ->
            if (pgIdx > 0) totalH += pageGap
            pageOffsets[pgIdx] = totalH + pageHeaderH
            val pgH = if (pg.totalRows > 0) pg.totalRows * cellH + (pg.totalRows - 1) * gap else dp(60)
            totalH += pageHeaderH + pgH
        }
        if (totalH <= 0) totalH = dp(80)
        gridCanvas.layoutParams = FrameLayout.LayoutParams(innerW, totalH)

        pages.forEachIndexed { pgIdx, packed ->
            val offsetY = pageOffsets[pgIdx]
            if (showPaged) {
                val hdrY = offsetY - pageHeaderH
                if (pgIdx > 0) {
                    gridCanvas.addView(View(this).apply {
                        setBackgroundColor(t.divider)
                    }, FrameLayout.LayoutParams(innerW, dp(1).coerceAtLeast(1)).apply { topMargin = hdrY - dp(9) })
                }
                gridCanvas.addView(TextView(this).apply {
                    text = "Page ${pgIdx + 1}  ·  ${packed.totalRows}/${config.qsRowsPerPage} rows"
                    setTextColor(t.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    fontFeatureSettings = "tnum"
                }, FrameLayout.LayoutParams(innerW, pageHeaderH).apply { topMargin = hdrY })
            }

            packed.placements.forEach { p ->
                val wPx = p.colSpan * cellW + (p.colSpan - 1) * gap
                val hPx = p.rowSpan * cellH + (p.rowSpan - 1) * gap
                val left = p.col * (cellW + gap)
                val top = offsetY + p.row * (cellH + gap)
                val isSel = p.index == selectedIndex
                val st = p.item.style

                val radius = when {
                    st != null && st.radiusDp >= 0 -> dpF(st.radiusDp)
                    p.item.isMedia && p.colSpan >= 2 && p.rowSpan >= 2 -> dpF(22)
                    p.colSpan >= 2 && p.rowSpan >= 2 -> dpF(22)
                    else -> minOf(wPx, hPx) / 2f
                }.coerceAtMost(minOf(wPx, hPx) / 2f)

                val baseBg = when {
                    st?.inactiveBgHex?.isNotEmpty() == true -> QsConfig.parseColorSafe(st.inactiveBgHex, pal.inactiveSurface)
                    p.item.isSlider -> pal.sliderTrack
                    p.item.isMedia -> pal.mediaSurface
                    else -> pal.inactiveSurface
                }
                val effBg = if (st != null && st.bgAlpha >= 0) QsConfig.applyAlpha(baseBg, st.bgAlpha) else baseBg
                val effAccent = if (st?.activeBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeBgHex, pal.accent) else pal.accent
                val effActiveIcon = if (st?.activeIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeIconHex, pal.activeIcon) else pal.activeIcon
                val effPrimary = if (st?.inactiveIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.inactiveIconHex, pal.primaryText) else pal.primaryText
                val effSecondary = pal.secondaryText

                val card = FrameLayout(this).apply {
                    isClickable = true
                    isFocusable = true
                    val strokeW = when {
                        isSel -> dp(2)
                        st != null && st.borderWidthDp > 0 -> dp(st.borderWidthDp).coerceAtLeast(1)
                        else -> 0
                    }
                    val strokeCol = when {
                        isSel -> t.accent
                        st != null && st.borderWidthDp > 0 -> {
                            if (st.borderHex.isNotEmpty()) QsConfig.parseColorSafe(st.borderHex, t.stroke)
                            else if (pal.isDark) Color.argb(110, 255, 255, 255) else Color.argb(80, 17, 28, 34)
                        }
                        else -> Color.TRANSPARENT
                    }
                    background = m3Ripple(effBg, t.ripple, radius, strokeW, strokeCol)
                    setOnClickListener {
                        tick()
                        selectedIndex = if (selectedIndex == p.index) -1 else p.index
                        renderGrid()
                        renderInspector()
                    }
                }

                when {
                    p.item.isMedia -> populateEditorMedia(card, p, wPx, effAccent, effPrimary, effSecondary, isSel)
                    p.item.isSlider -> populateEditorSlider(card, p, wPx, hPx, effAccent, effActiveIcon, effPrimary, isSel)
                    p.item.isRinger -> {
                        val row = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(6), dp(6), dp(6), dp(6))
                        }
                        listOf(BentoIcon.SILENT, BentoIcon.VIBRATE, BentoIcon.SOUND).forEachIndexed { idx, bi ->
                            val slot = FrameLayout(this).apply {
                                if (idx == 2) background = m3Rounded(effAccent, 999f)
                            }
                            slot.addView(ImageView(this).apply {
                                setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, bi, if (idx == 2) effActiveIcon else effPrimary))
                            }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
                            row.addView(slot, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
                        }
                        card.addView(row, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                    }
                    p.item.isAutoBrightness || p.item.isVolumeMute -> {
                        val icon = if (p.item.isAutoBrightness) BentoIcon.AUTO_BRIGHTNESS else BentoIcon.VOLUME_MUTE
                        card.addView(ImageView(this).apply {
                            setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, icon, if (isSel) t.accent else effPrimary))
                        }, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER).apply { bottomMargin = dp(6) })
                    }
                    p.rowSpan == 1 && p.colSpan >= 2 -> populateEditorPill(card, p, hPx, effAccent, effActiveIcon, effPrimary, effSecondary, isSel, t)
                    else -> populateEditorTile(card, p, wPx, hPx, effBg, effPrimary, isSel, t)
                }

                // Subtle size pill (uses accent container dot instead of ASCII star when styled)
                val hasStyle = st != null && !st.isEmpty
                val badgeBg = if (isSel) t.accent else if (pal.isDark) Color.argb(140, 12, 16, 20) else Color.argb(165, 255, 255, 255)
                val badgeFg = if (isSel) t.accentInk else pal.primaryText
                val badgeGravity = if (p.colSpan == 1 && p.rowSpan == 1) {
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                } else {
                    Gravity.TOP or Gravity.END
                }
                val sizePill = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = m3Rounded(badgeBg, 999f)
                    setPadding(dp(5), dp(1), dp(5), dp(1))
                    if (hasStyle) {
                        addView(View(this@TileEditorActivity).apply {
                            background = m3Rounded(if (isSel) t.accentInk else t.accent, 999f)
                        }, LinearLayout.LayoutParams(dp(4), dp(4)).apply { marginEnd = dp(3) })
                    }
                    addView(TextView(this@TileEditorActivity).apply {
                        text = "${p.colSpan}×${p.rowSpan}"
                        setTextColor(badgeFg)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 8f)
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        fontFeatureSettings = "tnum"
                    })
                }
                card.addView(sizePill, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    badgeGravity
                ).apply {
                    if (p.colSpan == 1 && p.rowSpan == 1) bottomMargin = dp(3)
                    else { topMargin = dp(6); rightMargin = dp(8) }
                })

                if (isSel && lastSelectedForAnim != p.index) {
                    card.scaleX = 0.95f
                    card.scaleY = 0.95f
                    card.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(150L)
                        .setInterpolator(BentoMotion.emphasizedDecel)
                        .start()
                    lastSelectedForAnim = p.index
                }

                gridCanvas.addView(card, FrameLayout.LayoutParams(wPx, hPx).apply {
                    leftMargin = left
                    topMargin = top
                })
            }
        }
        if (selectedIndex < 0) lastSelectedForAnim = -1
    }

    private fun populateEditorMedia(
        card: FrameLayout,
        p: PackedBentoItem,
        wPx: Int,
        accent: Int,
        primaryText: Int,
        secondaryText: Int,
        isSel: Boolean
    ) {
        val t = tokens()
        if (p.colSpan >= 2 && p.rowSpan >= 2) {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(10))
            }
            val artBox = FrameLayout(this).apply {
                background = m3Rounded(Color.argb(if (t.isDark) 36 else 22, 128, 148, 168), dpF(10))
            }
            artBox.addView(ImageView(this).apply {
                setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, BentoIcon.MUSIC, primaryText))
            }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            col.addView(artBox, LinearLayout.LayoutParams(dp(34), dp(34)))
            col.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

            col.addView(TextView(this).apply {
                text = "Media Player"
                setTextColor(if (isSel) t.accent else primaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            col.addView(TextView(this).apply {
                text = "Live art & controls"
                setTextColor(secondaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                maxLines = 1
            })
            val bar = FrameLayout(this).apply {
                background = m3Rounded(Color.argb(55, 128, 148, 168), 999f)
            }
            bar.addView(View(this).apply {
                background = m3Rounded(accent, 999f)
            }, FrameLayout.LayoutParams((wPx * 0.40f).roundToInt(), dp(3)))
            col.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(3)).apply {
                topMargin = dp(6)
                bottomMargin = dp(6)
            })
            val ctrls = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            listOf(BentoIcon.PREV to 14, BentoIcon.PLAY to 16, BentoIcon.NEXT to 14).forEach { (bi, sz) ->
                ctrls.addView(ImageView(this).apply {
                    setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, bi, primaryText))
                }, LinearLayout.LayoutParams(dp(sz), dp(sz)).apply {
                    marginStart = dp(8); marginEnd = dp(8)
                })
            }
            col.addView(ctrls, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            card.addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        } else {
            val isHoriz = p.colSpan >= 2 && p.rowSpan == 1
            val inner = LinearLayout(this).apply {
                orientation = if (isHoriz) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(6), dp(8), dp(if (p.colSpan == 1 && p.rowSpan == 1) 14 else 6))
            }
            inner.addView(ImageView(this).apply {
                setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, BentoIcon.MUSIC, if (isSel) t.accent else primaryText))
            }, LinearLayout.LayoutParams(dp(20), dp(20)).apply {
                if (isHoriz) marginEnd = dp(6)
            })
            if (p.colSpan > 1 || p.rowSpan > 1) {
                inner.addView(TextView(this).apply {
                    text = "Media"
                    setTextColor(primaryText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    maxLines = 1
                })
                if (isHoriz) {
                    inner.addView(ImageView(this).apply {
                        setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, BentoIcon.PLAY, accent))
                    }, LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginStart = dp(8) })
                }
            }
            card.addView(inner, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
    }

    private fun populateEditorSlider(
        card: FrameLayout,
        p: PackedBentoItem,
        wPx: Int,
        hPx: Int,
        accent: Int,
        activeIcon: Int,
        primaryText: Int,
        isSel: Boolean
    ) {
        val isHoriz = wPx > hPx * 1.25f
        val bi = if (p.item.isVolume) BentoIcon.VOLUME else BentoIcon.BRIGHTNESS
        val prog = if (p.item.isVolume) 0.48f else 0.62f

        val fillView = View(this).apply {
            background = m3Rounded(accent, minOf(wPx, hPx) / 2f)
        }
        val fillLp = if (isHoriz) {
            FrameLayout.LayoutParams((wPx * prog).roundToInt(), hPx, Gravity.START)
        } else {
            FrameLayout.LayoutParams(wPx, (hPx * prog).roundToInt(), Gravity.BOTTOM)
        }
        card.addView(fillView, fillLp)

        val iconSize = dp(if (p.colSpan >= 2 && p.rowSpan >= 2) 26 else 20)
        val iconGrav = if (isHoriz) Gravity.START or Gravity.CENTER_VERTICAL else Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        card.addView(ImageView(this).apply {
            setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, bi, activeIcon))
        }, FrameLayout.LayoutParams(iconSize, iconSize, iconGrav).apply {
            if (isHoriz) leftMargin = dp(14) else bottomMargin = dp(if (p.colSpan == 1 && p.rowSpan == 1) 18 else 14)
        })

        if (p.colSpan >= 2 || p.rowSpan >= 2) {
            val pctTop = dp(24)
            val fillCoversTop = !isHoriz && hPx * (1f - prog) <= pctTop + dp(12)
            val pctTv = TextView(this).apply {
                text = if (p.item.isVolume) "Vol ${(prog * 100).roundToInt()}%" else "Bright ${(prog * 100).roundToInt()}%"
                setTextColor(when {
                    fillCoversTop -> activeIcon
                    isSel -> tokens().accent
                    else -> primaryText
                })
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                fontFeatureSettings = "tnum"
                gravity = Gravity.CENTER
            }
            val pctGrav = if (isHoriz) Gravity.END or Gravity.CENTER_VERTICAL else Gravity.TOP or Gravity.CENTER_HORIZONTAL
            card.addView(pctTv, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                pctGrav
            ).apply {
                if (isHoriz) rightMargin = dp(14) else topMargin = pctTop
            })
        }
    }

    private fun populateEditorPill(
        card: FrameLayout,
        p: PackedBentoItem,
        hPx: Int,
        accent: Int,
        activeIcon: Int,
        primaryText: Int,
        secondaryText: Int,
        isSel: Boolean,
        t: M3Tokens
    ) {
        val st = p.item.style
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val badgeSz = (if (st != null && st.badgeSizeDp > 0) dp(st.badgeSizeDp) else hPx - dp(20)).coerceIn(dp(26), hPx - dp(8))
            val padStart = ((hPx - badgeSz) / 2).coerceAtLeast(dp(8))
            setPadding(padStart, 0, dp(10), 0)

            val badge = FrameLayout(this@TileEditorActivity).apply {
                background = m3Rounded(accent, 999f)
            }
            val icSz = dp(if (st != null && st.iconSizeDp > 0) st.iconSizeDp else 18).coerceAtMost(badgeSz - dp(6))
            badge.addView(ImageView(this@TileEditorActivity).apply {
                setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, iconForSpec(p.item.id), activeIcon).apply {
                    cutoutColor = accent
                })
            }, FrameLayout.LayoutParams(icSz, icSz, Gravity.CENTER))
            addView(badge, LinearLayout.LayoutParams(badgeSz, badgeSz))

            val col = LinearLayout(this@TileEditorActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), 0, 0, 0)
            }
            val showTitle = (st?.showLabel ?: -1) != 0
            if (showTitle) {
                col.addView(TextView(this@TileEditorActivity).apply {
                    text = if (st?.customLabel?.isNotEmpty() == true) st.customLabel else BentoItem.friendlyName(p.item.id)
                    setTextColor(if (isSel) t.accent else primaryText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (st != null && st.titleSizeSp > 0) st.titleSizeSp.toFloat() else 11.5f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
            val showSub = when (st?.showSubtitle ?: -1) {
                1 -> true
                0 -> false
                else -> true
            }
            if (showSub) {
                val subText = when (p.item.id.lowercase(Locale.US)) {
                    "wifi", "internet", "cell" -> "Internet popup"
                    "bt", "bluetooth" -> "Devices popup"
                    "flashlight", "torch" -> "System torch"
                    else -> "Tap to toggle"
                }
                col.addView(TextView(this@TileEditorActivity).apply {
                    text = subText
                    setTextColor(secondaryText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (st != null && st.subtitleSizeSp > 0) st.subtitleSizeSp.toFloat() else 9f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
            addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        card.addView(row, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    private fun populateEditorTile(
        card: FrameLayout,
        p: PackedBentoItem,
        wPx: Int,
        hPx: Int,
        effBg: Int,
        primaryText: Int,
        isSel: Boolean,
        t: M3Tokens
    ) {
        val st = p.item.style
        val isSingle = p.colSpan == 1 && p.rowSpan == 1
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(6), dp(6), dp(if (isSingle) 15 else 8))
        }
        val baseIc = if (st != null && st.iconSizeDp > 0) st.iconSizeDp else if (p.colSpan >= 2 && p.rowSpan >= 2) 28 else 22
        val iconSz = dp(baseIc).coerceAtMost(minOf(wPx, hPx) - dp(24)).coerceAtLeast(dp(12))
        inner.addView(ImageView(this).apply {
            setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, iconForSpec(p.item.id), if (isSel) t.accent else primaryText).apply {
                cutoutColor = effBg
            })
        }, LinearLayout.LayoutParams(iconSz, iconSz))

        val showLabel = if (isSingle) (st?.showLabel ?: -1) == 1 else (st?.showLabel ?: -1) != 0
        if (showLabel) {
            inner.addView(TextView(this).apply {
                text = if (st?.customLabel?.isNotEmpty() == true) st.customLabel else BentoItem.friendlyName(p.item.id)
                setTextColor(if (isSel) t.accent else primaryText)
                val sz = if (st != null && st.titleSizeSp > 0) st.titleSizeSp.toFloat() else if (isSingle) 7.5f else if (p.colSpan >= 2) 12f else 10f
                setTextSize(TypedValue.COMPLEX_UNIT_SP, sz)
                maxLines = if (isSingle) 1 else 2
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setPadding(dp(2), dp(if (isSingle) 1 else 6), dp(2), 0)
            })
        }
        card.addView(inner, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    // ---- 4-Way Spatial Moving Helpers ----

    private fun packedForNav(list: List<BentoItem>, idx: Int, cols: Int): PackedBentoGrid? {
        return if (!editingQqs && config.qsHorizontalPaging) {
            val pages = BentoGridPacker.packPaged(list, cols, config.qsRowsPerPage.coerceIn(3, 7))
            pages.firstOrNull { pg -> pg.placements.any { it.index == idx } }
        } else {
            BentoGridPacker.pack(list, cols)
        }
    }

    private fun findUpTarget(list: List<BentoItem>, idx: Int, cols: Int): Int? {
        val packed = packedForNav(list, idx, cols) ?: return null
        val cur = packed.placements.firstOrNull { it.index == idx } ?: return null
        val above = packed.placements.filter { it.row < cur.row }
        if (above.isEmpty()) return null
        val curCenter = cur.col + cur.colSpan / 2f
        return above.sortedWith(
            compareByDescending<PackedBentoItem> { it.row + it.rowSpan }
                .thenByDescending { overlapWidth(cur, it) }
                .thenBy { abs((it.col + it.colSpan / 2f) - curCenter) }
        ).first().index
    }

    private fun findDownTarget(list: List<BentoItem>, idx: Int, cols: Int): Int? {
        val packed = packedForNav(list, idx, cols) ?: return null
        val cur = packed.placements.firstOrNull { it.index == idx } ?: return null
        val below = packed.placements.filter { it.row > cur.row }
        if (below.isEmpty()) return null
        val curCenter = cur.col + cur.colSpan / 2f
        return below.sortedWith(
            compareBy<PackedBentoItem> { it.row }
                .thenByDescending { overlapWidth(cur, it) }
                .thenBy { abs((it.col + it.colSpan / 2f) - curCenter) }
        ).first().index
    }

    private fun overlapWidth(a: PackedBentoItem, b: PackedBentoItem): Int {
        val start = maxOf(a.col, b.col)
        val end = minOf(a.col + a.colSpan, b.col + b.colSpan)
        return (end - start).coerceAtLeast(0)
    }

    private fun moveItemTo(fromIndex: Int, targetIndex: Int, insertAfter: Boolean) {
        val list = activeList
        if (fromIndex !in list.indices || targetIndex !in list.indices || fromIndex == targetIndex) return
        pushUndo()
        val item = list.removeAt(fromIndex)
        val adjustedTarget = if (fromIndex < targetIndex) targetIndex - 1 else targetIndex
        val dest = (if (insertAfter) adjustedTarget + 1 else adjustedTarget).coerceIn(0, list.size)
        list.add(dest, item)
        selectedIndex = dest
        lastSelectedForAnim = dest
        markDirty()
        renderGrid()
        renderInspector()
    }

    // =========================================================================
    // REDESIGNED BOTTOM INSPECTOR SHEET (Slide-in, crisp vector controls)
    // =========================================================================
    private fun renderInspector() {
        inspectorCard.removeAllViews()
        val list = activeList
        if (selectedIndex !in list.indices) {
            inspectorCard.animate().cancel()
            inspectorCard.visibility = View.GONE
            inspectorVisible = false
            return
        }
        val t = tokens()
        val wasHidden = !inspectorVisible
        inspectorCard.visibility = View.VISIBLE
        inspectorVisible = true

        val item = list[selectedIndex]
        val maxCols = config.columns.coerceIn(3, 5)
        val upTarget = findUpTarget(list, selectedIndex, maxCols)
        val downTarget = findDownTarget(list, selectedIndex, maxCols)
        val canLeft = selectedIndex > 0
        val canRight = selectedIndex < list.lastIndex
        val hasStyle = item.style != null && !item.style.isEmpty

        // Drag handle affordance
        val handle = View(this).apply { background = m3Rounded(t.textTertiary, 999f); alpha = 0.4f }
        inspectorCard.addView(handle, LinearLayout.LayoutParams(dp(34), dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(10)
        })

        // Row 1: Title + Size + Style + Remove + Close
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        val nameCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val dispName = if (item.style?.customLabel?.isNotEmpty() == true) item.style.customLabel else BentoItem.friendlyName(item.id)
        nameCol.addView(TextView(this).apply {
            text = dispName
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        nameCol.addView(TextView(this).apply {
            text = "${item.colSpan}×${item.rowSpan}" + if (hasStyle) " · Custom style" else " · Default style"
            setTextColor(if (hasStyle) t.accent else t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            fontFeatureSettings = "tnum"
        })
        head.addView(nameCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })

        // Style pill button
        val styleBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = m3Ripple(if (hasStyle) t.accentContainer else t.bgHigh, t.ripple, 999f)
            setPadding(dp(12), 0, dp(14), 0)
            addView(UiIconView(this@TileEditorActivity, "tune", if (hasStyle) t.onAccentContainer else t.textPrimary),
                LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(6) })
            addView(TextView(this@TileEditorActivity).apply {
                text = "Style"
                setTextColor(if (hasStyle) t.onAccentContainer else t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            })
            setOnClickListener { showTileStyleDialog(selectedIndex) }
        }
        head.addView(styleBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(6) })

        val rmBtn = makeCircleIconButton("trash", t.warn, t, sizeDp = 34, iconDp = 16, fill = t.warnBg) {
            pushUndo()
            list.removeAt(selectedIndex)
            selectedIndex = -1
            lastSelectedForAnim = -1
            markDirty()
            tick()
            renderAll()
        }
        head.addView(rmBtn, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(6) })

        val closeBtn = makeCircleIconButton("close", t.textSecondary, t, sizeDp = 34, iconDp = 15, fill = t.bgHigh) {
            selectedIndex = -1
            lastSelectedForAnim = -1
            renderGrid()
            renderInspector()
        }
        head.addView(closeBtn, LinearLayout.LayoutParams(dp(34), dp(34)))
        inspectorCard.addView(head)

        // Row 2: Connected 4-Way Vector Move Pad
        val moveRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        moveRow.addView(TextView(this).apply {
            text = "Move"
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(0, 0, dp(10), 0)
        })
        val dirs = listOf(
            Triple("arrow_left", canLeft) {
                pushUndo()
                val tmp = list[selectedIndex - 1]
                list[selectedIndex - 1] = list[selectedIndex]
                list[selectedIndex] = tmp
                selectedIndex--
                lastSelectedForAnim = selectedIndex
                markDirty()
                renderGrid()
                renderInspector()
            },
            Triple("arrow_up", upTarget != null) {
                upTarget?.let { moveItemTo(selectedIndex, it, insertAfter = false) }
            },
            Triple("arrow_down", downTarget != null) {
                downTarget?.let { moveItemTo(selectedIndex, it, insertAfter = true) }
            },
            Triple("arrow_right", canRight) {
                pushUndo()
                val tmp = list[selectedIndex + 1]
                list[selectedIndex + 1] = list[selectedIndex]
                list[selectedIndex] = tmp
                selectedIndex++
                lastSelectedForAnim = selectedIndex
                markDirty()
                renderGrid()
                renderInspector()
            }
        )
        dirs.forEachIndexed { i, (iconName, enabled, action) ->
            val radii = m3SegmentRadii(i, dirs.size, 999f, dpF(6))
            val btn = FrameLayout(this).apply {
                isClickable = enabled
                isFocusable = enabled
                background = m3ShapeRipple(if (enabled) t.bgHigh else t.bgCard, t.ripple, radii)
                alpha = if (enabled) 1f else 0.45f
                addView(UiIconView(this@TileEditorActivity, iconName, if (enabled) t.textPrimary else t.textTertiary),
                    FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
                setOnClickListener {
                    if (enabled) {
                        tick()
                        action()
                    }
                }
            }
            moveRow.addView(btn, LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                if (i < dirs.lastIndex) marginEnd = dp(2)
            })
        }
        inspectorCard.addView(moveRow)

        // Row 3: Size Presets + W/H Steppers
        val sizeScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val sizeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        sizeRow.addView(TextView(this).apply {
            text = "Size"
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(0, 0, dp(10), 0)
        })
        BentoItem.allowedSizesFor(item).forEach { (cs, rs) ->
            val clampedCs = cs.coerceAtMost(maxCols)
            val isCur = item.colSpan == clampedCs && item.rowSpan == rs
            sizeRow.addView(makeChipPill(
                label = "${clampedCs}×$rs",
                selected = isCur,
                t = t,
                heightDp = 32
            ) {
                if (!isCur) {
                    pushUndo()
                    list[selectedIndex] = item.copy(colSpan = clampedCs, rowSpan = rs)
                    markDirty()
                    tick()
                    renderGrid()
                    renderInspector()
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)).apply { marginEnd = dp(6) })
        }

        val steppers = listOf(
            "W−" to (item.colSpan > 1) to { list[selectedIndex] = item.copy(colSpan = (item.colSpan - 1).coerceAtLeast(1)) },
            "W+" to (item.colSpan < maxCols) to { list[selectedIndex] = item.copy(colSpan = (item.colSpan + 1).coerceAtMost(maxCols)) },
            "H−" to (item.rowSpan > 1) to { list[selectedIndex] = item.copy(rowSpan = (item.rowSpan - 1).coerceAtLeast(1)) },
            "H+" to (item.rowSpan < 2) to { list[selectedIndex] = item.copy(rowSpan = (item.rowSpan + 1).coerceAtMost(2)) }
        )
        steppers.forEachIndexed { idx, (pair, action) ->
            val (lbl, enabled) = pair
            val b = TextView(this).apply {
                text = lbl
                setTextColor(if (enabled) t.accent else t.textTertiary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                fontFeatureSettings = "tnum"
                gravity = Gravity.CENTER
                isClickable = enabled
                isFocusable = enabled
                alpha = if (enabled) 1f else 0.45f
                background = m3Ripple(t.bgHigh, t.ripple, 999f)
                setPadding(dp(11), 0, dp(11), 0)
                setOnClickListener {
                    if (!enabled) return@setOnClickListener
                    pushUndo()
                    action()
                    markDirty()
                    tick()
                    renderGrid()
                    renderInspector()
                }
            }
            sizeRow.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)).apply {
                if (idx < steppers.lastIndex) marginEnd = dp(5)
            })
        }
        sizeScroll.addView(sizeRow)
        inspectorCard.addView(sizeScroll)

        // Row 3b: Bulk Style Copy / Paste / Apply to other tiles
        val batchScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(8), 0, 0)
        }
        val batchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        batchRow.addView(TextView(this).apply {
            text = "Batch"
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(0, 0, dp(10), 0)
        })
        batchRow.addView(makeChipPill(
            label = if (hasStyle) "Copy style" else "Copy default",
            selected = false,
            t = t,
            heightDp = 30
        ) {
            copiedStyle = (item.style ?: TileStyle()).copy(customLabel = "", page = -1)
            tick()
            toast(if (hasStyle) "Copied style from $dispName" else "Copied default style (paste to reset)")
            renderInspector()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(6) })

        val clipStyle = copiedStyle
        if (clipStyle != null) {
            val isClipDefault = clipStyle.isEmpty
            batchRow.addView(makeChipPill(
                label = if (isClipDefault) "Paste default" else "Paste style",
                selected = true,
                t = t,
                heightDp = 30
            ) {
                pushUndo()
                val merged = mergeVisualStyle(clipStyle, item.style)
                list[selectedIndex] = item.copy(style = merged)
                markDirty()
                tick()
                renderGrid()
                renderInspector()
                toast(if (isClipDefault) "Reset $dispName to default" else "Pasted style onto $dispName")
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(6) })
        }

        val anyStyledInTab = list.any { it.style != null && !it.style.isEmpty }
        if (hasStyle || anyStyledInTab) {
            batchRow.addView(makeChipPill(
                label = "Apply to…",
                selected = false,
                t = t,
                heightDp = 30
            ) {
                showApplyStyleToOthersDialog(
                    sourceIndex = selectedIndex,
                    sourceLabel = dispName,
                    sourceStyle = item.style ?: TileStyle()
                )
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)))
        }
        batchScroll.addView(batchRow)
        inspectorCard.addView(batchScroll)

        // Row 4: Split 2×2 helpers
        if (item.colSpan == 2 && item.rowSpan == 2) {
            val splitScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, dp(8), 0, 0)
            }
            val splitRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            splitRow.addView(TextView(this).apply {
                text = "Split"
                setTextColor(t.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(0, 0, dp(10), 0)
            })
            val splits = listOf(
                "2× Pills" to {
                    pickUnusedBatch(
                        preferred = listOf("wifi", "bt"),
                        fallbacks = listOf("cell", "hotspot", "flashlight", "dnd", "rotation", "dark", "sound", "location"),
                        cs = 2, rs = 1
                    )
                },
                "2× Sliders" to {
                    pickUnusedBatch(
                        preferred = listOf(BentoItem.ID_VOLUME, BentoItem.ID_BRIGHTNESS),
                        fallbacks = listOf("wifi", "bt", "cell", "hotspot", "flashlight", "dnd", "rotation", "dark", "sound"),
                        cs = 1, rs = 2
                    )
                },
                "4× Icons" to {
                    pickUnusedBatch(
                        preferred = emptyList(),
                        fallbacks = listOf("flashlight", "airplane", "rotation", "dnd", "hotspot", "battery", "dark", "location", "sound", "cast", "night"),
                        cs = 1, rs = 1, count = 4
                    )
                }
            )
            splits.forEachIndexed { idx, (lbl, picker) ->
                val expected = if (lbl.startsWith("4")) 4 else 2
                splitRow.addView(makeChipPill(lbl, selected = false, t = t, heightDp = 30) {
                    val picks = picker()
                    if (picks.size == expected) {
                        tick()
                        splitSelectedSlot(picks)
                    } else {
                        toast("Not enough unused tiles left — remove some first")
                    }
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply {
                    if (idx < splits.lastIndex) marginEnd = dp(6)
                })
            }
            splitScroll.addView(splitRow)
            inspectorCard.addView(splitScroll)
        }

        if (wasHidden) {
            inspectorCard.translationY = 26f * density
            inspectorCard.alpha = 0f
            inspectorCard.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(190L)
                .setInterpolator(BentoMotion.emphasizedDecel)
                .start()
        }
    }

    private fun pickUnusedBatch(
        preferred: List<String>,
        fallbacks: List<String>,
        cs: Int,
        rs: Int,
        count: Int = preferred.size.coerceAtLeast(1)
    ): List<BentoItem> {
        val usedKeys = activeList.map { BentoItem.canonicalKey(it.id) }.toMutableSet()
        val result = mutableListOf<BentoItem>()
        for (cand in preferred + fallbacks) {
            if (result.size >= count) break
            val key = BentoItem.canonicalKey(cand)
            if (usedKeys.add(key)) result.add(BentoItem(cand, cs, rs))
        }
        return result
    }

    private fun splitSelectedSlot(replacements: List<BentoItem>) {
        if (selectedIndex !in activeList.indices) return
        pushUndo()
        val idx = selectedIndex
        activeList.removeAt(idx)
        activeList.addAll(idx, replacements)
        selectedIndex = idx
        lastSelectedForAnim = idx
        markDirty()
        renderAll()
    }

    // =========================================================================
    // SEARCHABLE, CATEGORY-FILTERED TILE CATALOG (M3 Segmented Groups)
    // =========================================================================
    private fun renderCatalogFilters() {
        val t = tokens()
        catalogFilterRow.removeAllViews()
        val cats = listOf("All") + catalogGroups.filter { it.second.isNotEmpty() }.map { it.first }
        cats.forEachIndexed { idx, name ->
            val sel = name == activeCatalogCategory
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                val bg = if (sel) t.accentContainer else t.bgCard
                val fg = if (sel) t.onAccentContainer else t.textPrimary
                val outline = if (!sel && surfaceStyle == SurfaceStyle.OUTLINE) dp(1) else 0
                background = m3Ripple(bg, t.ripple, 999f, outline, t.stroke)
                setPadding(dp(if (sel) 12 else 15), 0, dp(15), 0)
                if (sel) {
                    addView(UiIconView(this@TileEditorActivity, "check", fg),
                        LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(6) })
                }
                addView(TextView(this@TileEditorActivity).apply {
                    text = name
                    setTextColor(fg)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    typeface = Typeface.create(if (sel) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
                })
                setOnClickListener {
                    if (activeCatalogCategory != name) {
                        activeCatalogCategory = name
                        tick()
                        renderCatalogFilters()
                        renderCatalogList()
                    }
                }
            }
            catalogFilterRow.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)).apply {
                if (idx < cats.lastIndex) marginEnd = dp(8)
            })
        }
    }

    private fun renderCatalogList() {
        catalogListContainer.removeAllViews()
        val t = tokens()
        val presentKeys = activeList.map { BentoItem.canonicalKey(it.id) }.toSet()
        val q = catalogQuery.trim().lowercase(Locale.US)

        val visibleGroups = catalogGroups.mapNotNull { (groupName, rawItems) ->
            if (activeCatalogCategory != "All" && activeCatalogCategory != groupName) return@mapNotNull null
            val filtered = if (q.isEmpty()) rawItems else rawItems.filter {
                BentoItem.friendlyName(it.id).lowercase(Locale.US).contains(q) ||
                    it.id.lowercase(Locale.US).contains(q)
            }
            if (filtered.isEmpty()) null else groupName to filtered
        }

        if (visibleGroups.isEmpty()) {
            catalogListContainer.addView(TextView(this).apply {
                text = "No tiles match \"$catalogQuery\""
                setTextColor(t.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(24), dp(16), dp(24))
            })
            return
        }

        // Single connected Pixel OS 17 catalog surface (categories separated by thin hairlines)
        val outlineW = if (surfaceStyle == SurfaceStyle.OUTLINE) dp(1) else 0
        val sheetBg = if (surfaceStyle == SurfaceStyle.FLAT) Color.TRANSPARENT else t.bgCard
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = m3Rounded(sheetBg, dpF(28), outlineW, t.stroke)
            clipToOutline = true
            setPadding(dp(10), dp(6), dp(10), dp(10))
        }

        visibleGroups.forEachIndexed { gIdx, (groupName, groupItems) ->
            if (gIdx > 0) {
                sheet.addView(
                    View(this).apply { setBackgroundColor(t.divider) },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
                        topMargin = dp(8)
                        bottomMargin = dp(4)
                        marginStart = dp(10)
                        marginEnd = dp(10)
                    }
                )
            }

            val groupLabel = when (groupName) {
                "Widgets" -> "Media & sliders"
                "Connect" -> "Connectivity"
                "Display" -> "Display & utilities"
                "Apps" -> "From apps that you installed"
                else -> groupName
            }
            val groupIcon = when (groupName) {
                "Widgets" -> BentoIcon.MUSIC
                "Connect" -> BentoIcon.WIFI
                "Display" -> BentoIcon.BRIGHTNESS
                "Apps" -> BentoIcon.AUTO_BRIGHTNESS
                else -> BentoIcon.SETTINGS
            }

            val head = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(14), dp(12), dp(12))
            }
            head.addView(
                ImageView(this).apply {
                    setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, groupIcon, t.textPrimary))
                },
                LinearLayout.LayoutParams(dp(19), dp(19)).apply { marginEnd = dp(10) }
            )
            head.addView(TextView(this).apply {
                text = groupLabel
                setTextColor(t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            sheet.addView(head)

            var i = 0
            while (i < groupItems.size) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 0, 0, dp(14))
                }
                for (c in 0 until 4) {
                    val item = groupItems.getOrNull(i + c)
                    val cell = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        setPadding(dp(2), dp(2), dp(2), dp(2))
                    }
                    if (item != null) {
                        val added = presentKeys.contains(BentoItem.canonicalKey(item.id))
                        cell.isClickable = true
                        cell.isFocusable = true
                        cell.alpha = if (added) 0.38f else 1f
                        cell.background = m3Ripple(Color.TRANSPARENT, t.ripple, dpF(18))

                        val iconBox = FrameLayout(this)
                        val circleBg = if (t.isDark) t.bgRoot else t.bgHigh
                        val box = FrameLayout(this).apply {
                            background = m3Rounded(circleBg, 999f)
                        }
                        val bi = when {
                            item.isMedia -> BentoIcon.MUSIC
                            item.isVolume -> BentoIcon.VOLUME
                            item.isBrightness -> BentoIcon.BRIGHTNESS
                            item.isRinger -> BentoIcon.SOUND
                            item.isAutoBrightness -> BentoIcon.AUTO_BRIGHTNESS
                            item.isVolumeMute -> BentoIcon.VOLUME_MUTE
                            else -> iconForSpec(item.id)
                        }
                        box.addView(ImageView(this).apply {
                            setImageDrawable(BentoIconDrawable.forContext(
                                this@TileEditorActivity,
                                bi,
                                t.textPrimary
                            ).apply {
                                cutoutColor = circleBg
                            })
                        }, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
                        iconBox.addView(box, FrameLayout.LayoutParams(dp(60), dp(60), Gravity.CENTER))

                        // Pixel OS 17 rule: '+' badge ONLY on available (unadded) tiles; none on added tiles
                        if (!added) {
                            val badge = FrameLayout(this).apply {
                                background = m3Rounded(t.accent, 999f)
                                addView(
                                    UiIconView(this@TileEditorActivity, "plus", t.accentInk),
                                    FrameLayout.LayoutParams(dp(12), dp(12), Gravity.CENTER)
                                )
                            }
                            iconBox.addView(
                                badge,
                                FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP or Gravity.END).apply {
                                    topMargin = dp(0)
                                    rightMargin = dp(0)
                                }
                            )
                        }

                        cell.addView(iconBox, LinearLayout.LayoutParams(dp(66), dp(64)))
                        cell.addView(TextView(this).apply {
                            text = BentoItem.friendlyName(item.id)
                            setTextColor(t.textPrimary)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                            gravity = Gravity.CENTER
                            setPadding(dp(2), dp(6), dp(2), 0)
                        })
                        if (item.colSpan > 1 || item.rowSpan > 1) {
                            cell.addView(TextView(this).apply {
                                text = "${item.colSpan}×${item.rowSpan}"
                                setTextColor(t.textTertiary)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                                fontFeatureSettings = "tnum"
                            })
                        }
                        cell.setOnClickListener {
                            tick()
                            if (!added) {
                                pushUndo()
                                activeList.add(item)
                                selectedIndex = activeList.lastIndex
                                lastSelectedForAnim = -1
                                markDirty()
                                renderAll()
                                toast("Added ${BentoItem.friendlyName(item.id)}")
                                mainScroll.post { mainScroll.smoothScrollTo(0, 0) }
                            } else {
                                val existingIdx = activeList.indexOfFirst {
                                    BentoItem.canonicalKey(it.id) == BentoItem.canonicalKey(item.id)
                                }
                                if (existingIdx >= 0) {
                                    selectedIndex = existingIdx
                                    lastSelectedForAnim = -1
                                    renderGrid()
                                    renderInspector()
                                    mainScroll.post { mainScroll.smoothScrollTo(0, 0) }
                                }
                            }
                        }
                    }
                    row.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                }
                sheet.addView(row)
                i += 4
            }
        }

        catalogListContainer.addView(
            sheet,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        // Centered Reset pill at the bottom matching real Pixel OS 17 Edit tiles
        val resetWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, dp(8))
        }
        resetWrap.addView(
            makeDialogPill("Reset", t.accent, t.accentInk, t) {
                confirmResetLayout()
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40))
        )
        catalogListContainer.addView(resetWrap)
    }

    // =========================================================================
    // REDESIGNED PER-TILE STYLE SHEET (M3Tokens, M3Slider, Segmented Groups)
    // =========================================================================
    private fun showTileStyleDialog(idx: Int) {
        val list = activeList
        if (idx !in list.indices) return
        val item = list[idx]
        val cur = item.style ?: TileStyle()
        val t = tokens()
        val pal = config.resolvePalette(this)

        var dShowLabel = cur.showLabel
        var dShowSub = cur.showSubtitle
        var dPage = cur.page
        var dRadius = cur.radiusDp
        var dIconSz = cur.iconSizeDp
        var dBadgeSz = cur.badgeSizeDp
        var dTitleSp = cur.titleSizeSp
        var dSubSp = cur.subtitleSizeSp
        var dBgAlpha = cur.bgAlpha
        var dBorderW = cur.borderWidthDp
        var previewActive = true

        val isSingle = item.colSpan == 1 && item.rowSpan == 1
        val isPillOrCard = !item.isWidget && !isSingle
        val isBigCard = !item.isWidget && item.colSpan >= 2 && item.rowSpan >= 2
        val isHorizPill = !item.isWidget && item.rowSpan == 1 && item.colSpan >= 2

        val outlineW = if (surfaceStyle == SurfaceStyle.OUTLINE) dp(1) else 0
        val dialogRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = m3Rounded(t.bgRoot, dpF(28), outlineW, t.stroke)
            clipToOutline = true
        }

        val dlg = Dialog(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setCanceledOnTouchOutside(true)
        }

        // ---- 0) HEADER ----
        val dlgHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(t.bgCard)
            setPadding(dp(20), dp(14), dp(12), dp(10))
        }
        val hCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        hCol.addView(TextView(this).apply {
            text = BentoItem.friendlyName(item.id)
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val previewMetaTv = TextView(this).apply {
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            fontFeatureSettings = "tnum"
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        hCol.addView(previewMetaTv)
        dlgHeader.addView(hCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })

        lateinit var refreshLivePreview: () -> Unit
        if (!item.isMedia && !item.isSlider) {
            val stateSeg = makeConnectedSegments(listOf("ON", "OFF"), 0, t, heightDp = 30, compact = true) { i ->
                previewActive = i == 0
                refreshLivePreview()
            }
            dlgHeader.addView(stateSeg, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)))
        }
        dialogRoot.addView(dlgHeader)

        // ---- 1) PINNED LIVE 1:1 PREVIEW STAGE ----
        val previewStage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(t.bgCard)
            setPadding(dp(16), 0, dp(16), dp(12))
        }
        val wallGrad = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            if (pal.isDark) intArrayOf(
                Color.parseColor("#183247"),
                Color.parseColor("#312645"),
                Color.parseColor("#0F1A22")
            ) else intArrayOf(
                Color.parseColor("#C7DFF5"),
                Color.parseColor("#E5D8F2"),
                Color.parseColor("#C8E4E8")
            )
        ).apply { cornerRadius = dpF(18) }
        val tintLayer = GradientDrawable().apply {
            setColor(QsConfig.applyAlpha(pal.panelBase, pal.panelAlpha))
            cornerRadius = dpF(18)
        }
        val backdropFrame = FrameLayout(this).apply {
            background = LayerDrawable(arrayOf(wallGrad, tintLayer))
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val previewBox = FrameLayout(this)
        backdropFrame.addView(previewBox, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        previewStage.addView(backdropFrame, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val previewHintTv = TextView(this).apply {
            setTextColor(t.textTertiary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(4), dp(6), dp(4), 0)
        }
        previewStage.addView(previewHintTv)
        dialogRoot.addView(previewStage)

        dialogRoot.addView(View(this).apply { setBackgroundColor(t.divider) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)))

        // ---- 2) SCROLLABLE M3 SEGMENTED GROUPS ----
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            setBackgroundColor(t.bgRoot)
        }
        val contentCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(4), dp(14), dp(16))
        }
        scroll.addView(contentCol, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        dialogRoot.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        fun addSheetGroup(title: String, rows: List<View>) {
            if (rows.isEmpty()) return
            contentCol.addView(TextView(this).apply {
                text = title
                setTextColor(t.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(10), dp(14), dp(10), dp(6))
            })
            val outerR = dpF(20)
            val innerR = dpF(4)
            when (surfaceStyle) {
                SurfaceStyle.TONAL -> {
                    rows.forEachIndexed { i, v ->
                        v.background = m3ShapeRipple(t.bgCard, Color.TRANSPARENT, m3ItemRadii(i, rows.size, outerR, innerR))
                        contentCol.addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            if (i < rows.lastIndex) bottomMargin = dp(2)
                        })
                    }
                }
                SurfaceStyle.OUTLINE -> {
                    val box = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = m3Rounded(t.bgCard, outerR, dp(1), t.stroke)
                        clipToOutline = true
                    }
                    rows.forEachIndexed { i, v ->
                        box.addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                        if (i < rows.lastIndex) {
                            box.addView(View(this).apply { setBackgroundColor(t.divider) },
                                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
                                    marginStart = dp(16); marginEnd = dp(16)
                                })
                        }
                    }
                    contentCol.addView(box)
                }
                SurfaceStyle.FLAT -> {
                    rows.forEachIndexed { i, v ->
                        contentCol.addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                        if (i < rows.lastIndex) {
                            contentCol.addView(View(this).apply { setBackgroundColor(t.divider) },
                                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
                                    marginStart = dp(16); marginEnd = dp(16)
                                })
                        }
                    }
                }
            }
        }

        fun makeTextRow(label: String, initial: String, hint: String, isHex: Boolean, dimmed: Boolean = false): Pair<View, EditText> {
            val wrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(12), dp(16), dp(12))
                alpha = if (dimmed) 0.55f else 1f
            }
            wrap.addView(TextView(this).apply {
                text = label
                setTextColor(t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(0, 0, 0, dp(6))
            })
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val swatch = if (isHex) View(this) else null
            val statusTv = if (isHex) TextView(this).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(8), 0, 0, 0)
            } else null
            val et = EditText(this).apply {
                setText(initial)
                this.hint = hint
                setHintTextColor(t.textTertiary)
                setTextColor(t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = if (isHex) Typeface.MONOSPACE else Typeface.DEFAULT
                isSingleLine = true
                isEnabled = !dimmed
                setPadding(dp(12), dp(9), dp(12), dp(9))
                background = m3Rounded(t.bgHigh, dpF(12))
            }
            fun syncSwatch(rawIn: String) {
                if (swatch == null || statusTv == null) return
                val raw = rawIn.trim()
                if (raw.isEmpty()) {
                    swatch.background = m3Rounded(Color.TRANSPARENT, dpF(8), dp(1), t.stroke)
                    statusTv.text = "Auto"
                    statusTv.setTextColor(t.textTertiary)
                } else {
                    val norm = if (raw.startsWith("#")) raw else "#$raw"
                    val parsed = runCatching { Color.parseColor(norm) }.getOrNull()
                    if (parsed != null) {
                        swatch.background = m3Rounded(parsed, dpF(8), dp(1), t.stroke)
                        statusTv.text = "OK"
                        statusTv.setTextColor(t.ok)
                    } else {
                        swatch.background = m3Rounded(t.warnBg, dpF(8), dp(1), t.warn)
                        statusTv.text = "Invalid"
                        statusTv.setTextColor(t.warn)
                    }
                }
            }
            syncSwatch(initial)
            swatch?.let { row.addView(it, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(8) }) }
            row.addView(et, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            statusTv?.let { row.addView(it) }
            wrap.addView(row)
            et.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    syncSwatch(s?.toString().orEmpty())
                    refreshLivePreview()
                }
            })
            return wrap to et
        }

        fun makeSegRow(label: String, options: List<Pair<String, Int>>, initial: Int, dimmed: Boolean = false, onPick: (Int) -> Unit): View {
            val wrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(12), dp(16), dp(12))
                alpha = if (dimmed) 0.52f else 1f
            }
            wrap.addView(TextView(this).apply {
                text = label
                setTextColor(t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(0, 0, 0, dp(8))
            })
            val startIdx = options.indexOfFirst { it.second == initial }.coerceAtLeast(0)
            wrap.addView(
                makeConnectedSegments(options.map { it.first }, startIdx, t, heightDp = 34, compact = false) { i ->
                    onPick(options[i].second)
                    refreshLivePreview()
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(34))
            )
            return wrap
        }

        fun makeSliderRow(
            label: String,
            min: Int,
            max: Int,
            initial: Int,
            dimmed: Boolean = false,
            fmt: (Int) -> String,
            onChange: (Int) -> Unit
        ): View {
            val wrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(12), dp(16), dp(10))
                alpha = if (dimmed) 0.52f else 1f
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
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val readout = TextView(this).apply {
                text = fmt(initial)
                setTextColor(t.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                fontFeatureSettings = "tnum"
            }
            top.addView(readout)
            wrap.addView(top)

            val slider = M3Slider(this, t, min, max).apply {
                setSliderValue(initial)
                isEnabled = !dimmed
                onValueChanged = { v, fromUser ->
                    readout.text = fmt(v)
                    if (fromUser) {
                        onChange(v)
                        refreshLivePreview()
                    }
                }
            }
            wrap.addView(slider, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(34)))
            return wrap
        }

        val (labelRow, labelField) = makeTextRow(
            if (item.isWidget) "Custom label (widgets excluded)" else "Custom label",
            cur.customLabel,
            BentoItem.friendlyName(item.id),
            isHex = false,
            dimmed = item.isWidget
        )
        val identityRows = mutableListOf<View>(
            labelRow,
            makeSegRow(
                "Label visibility",
                listOf("Global" to -1, "Hide" to 0, "Show" to 1),
                dShowLabel,
                dimmed = item.isWidget
            ) { dShowLabel = it },
            makeSegRow(
                if (isHorizPill || isBigCard) "Subtitle visibility" else "Subtitle visibility (2×1 / 2×2 only)",
                listOf("Global" to -1, "Hide" to 0, "Show" to 1),
                dShowSub,
                dimmed = !(isHorizPill || isBigCard)
            ) { dShowSub = it }
        )
        if (!editingQqs) {
            identityRows += makeSegRow(
                "Preferred page",
                listOf("Auto" to -1, "P1" to 0, "P2" to 1, "P3" to 2, "P4" to 3, "P5" to 4),
                dPage
            ) { dPage = it }
        }
        addSheetGroup("Identity & placement", identityRows)

        addSheetGroup("Shape & sizing", listOf(
            makeSliderRow("Corner radius", -1, 48, if (cur.radiusDp >= 48) 48 else cur.radiusDp, false, { v ->
                when {
                    v < 0 -> "Global"
                    v >= 48 -> "Pill"
                    else -> "${v}dp"
                }
            }) { v -> dRadius = if (v < 0) -1 else if (v >= 48) 999 else v },
            makeSliderRow(
                if (item.isMedia || item.isRinger) "Icon size (N/A for widget)" else "Icon size",
                11, 38, if (cur.iconSizeDp < 0) 11 else cur.iconSizeDp,
                dimmed = item.isMedia || item.isRinger,
                fmt = { v -> if (v <= 11) "Global" else "${v}dp" }
            ) { v -> dIconSz = if (v <= 11) -1 else v },
            makeSliderRow(
                if (isPillOrCard) "Badge size" else "Badge size (pills / cards only)",
                25, 68, if (cur.badgeSizeDp < 0) 25 else cur.badgeSizeDp,
                dimmed = !isPillOrCard,
                fmt = { v -> if (v <= 25) "Global" else "${v}dp" }
            ) { v -> dBadgeSz = if (v <= 25) -1 else v },
            makeSliderRow(
                if (item.isWidget) "Title size (N/A for widget)" else "Title size",
                7, 22, if (cur.titleSizeSp < 0) 7 else cur.titleSizeSp,
                dimmed = item.isWidget,
                fmt = { v -> if (v <= 7) "Global" else "${v}sp" }
            ) { v -> dTitleSp = if (v <= 7) -1 else v },
            makeSliderRow(
                if (isHorizPill || isBigCard) "Subtitle size" else "Subtitle size (2×1 / 2×2 only)",
                7, 18, if (cur.subtitleSizeSp < 0) 7 else cur.subtitleSizeSp,
                dimmed = !(isHorizPill || isBigCard),
                fmt = { v -> if (v <= 7) "Global" else "${v}sp" }
            ) { v -> dSubSp = if (v <= 7) -1 else v }
        ))

        val (borderHexRow, borderHexField) = makeTextRow("Border color", cur.borderHex, "#FFFFFF (blank = auto)", isHex = true)
        val (activeBgRow, activeBgField) = makeTextRow("Active background", cur.activeBgHex, "#A9CEEE (blank = global)", isHex = true)
        val (inactiveBgRow, inactiveBgField) = makeTextRow("Inactive background", cur.inactiveBgHex, "#1B1E22 (blank = global)", isHex = true)
        val (activeIconRow, activeIconField) = makeTextRow("Active icon / text", cur.activeIconHex, "#0D2F48 (blank = global)", isHex = true)
        val (inactiveIconRow, inactiveIconField) = makeTextRow("Inactive icon / text", cur.inactiveIconHex, "#E3E6EA (blank = global)", isHex = true)

        addSheetGroup("Surface & colors", listOf(
            makeSliderRow("Background opacity", -1, 255, cur.bgAlpha, false, { v ->
                if (v < 0) "Global" else "${(v * 100 / 255)}%"
            }) { v -> dBgAlpha = if (v < 0) -1 else v },
            makeSliderRow("Border width", 0, 4, cur.borderWidthDp, false, { v ->
                if (v <= 0) "None" else "${v}dp"
            }) { v -> dBorderW = v },
            borderHexRow,
            activeBgRow,
            inactiveBgRow,
            activeIconRow,
            inactiveIconRow
        ))

        fun cleanHex(et: EditText): String {
            val raw = et.text?.toString()?.trim().orEmpty()
            if (raw.isEmpty()) return ""
            val norm = if (raw.startsWith("#")) raw else "#$raw"
            return if (runCatching { Color.parseColor(norm) }.isSuccess) norm else ""
        }

        fun buildCurrentStyle(): TileStyle = TileStyle(
            customLabel = labelField.text?.toString()?.trim().orEmpty(),
            showLabel = dShowLabel,
            showSubtitle = dShowSub,
            radiusDp = dRadius,
            iconSizeDp = dIconSz,
            badgeSizeDp = dBadgeSz,
            titleSizeSp = dTitleSp,
            subtitleSizeSp = dSubSp,
            activeBgHex = cleanHex(activeBgField),
            inactiveBgHex = cleanHex(inactiveBgField),
            activeIconHex = cleanHex(activeIconField),
            inactiveIconHex = cleanHex(inactiveIconField),
            bgAlpha = dBgAlpha,
            borderWidthDp = dBorderW,
            borderHex = cleanHex(borderHexField),
            page = dPage
        )

        // Exact 1:1 dimensions mirroring BentoQsView.kt
        val cols = config.columns.coerceIn(3, 5)
        val dm = resources.displayMetrics
        val refW = minOf(dm.widthPixels, dm.heightPixels)
        val padH = dp(config.outerPaddingH)
        val gapH = dp(config.gapH)
        val gapV = dp(config.gapV)
        val cellW = ((refW - padH * 2 - gapH * (cols - 1)).coerceAtLeast(dp(200)) / cols.toFloat()).roundToInt()
        val rawTileW = (cellW * (config.tileWidthPercent / 100f)).roundToInt()
        val pillH = dp(config.pillHeight)
        val rowUnitH = if (config.tileSquareLock) rawTileW else dp(config.tileHeight)
        val mediaH = dp(config.mediaHeight)
        val sliderH = dp(config.sliderHeight)

        val realW = if (isSingle) rawTileW else item.colSpan * cellW + (item.colSpan - 1) * gapH
        val realH = when {
            item.isMedia && item.rowSpan >= 2 -> mediaH
            item.isSlider && item.rowSpan >= 2 -> sliderH
            item.rowSpan == 1 && item.colSpan >= 2 -> pillH
            isSingle -> if (config.tileSquareLock) rawTileW else rowUnitH
            else -> item.rowSpan * rowUnitH + (item.rowSpan - 1) * gapV
        }
        val maxAvailW = (refW - dp(84)).coerceAtLeast(dp(180))
        val maxAvailH = dp(136)
        val fit = minOf(1f, maxAvailW.toFloat() / realW.coerceAtLeast(1), maxAvailH.toFloat() / realH.coerceAtLeast(1))
        val pvW = (realW * fit).roundToInt().coerceAtLeast(dp(44))
        val pvH = (realH * fit).roundToInt().coerceAtLeast(dp(44))

        refreshLivePreview = {
            val st = buildCurrentStyle()
            previewBox.removeAllViews()

            val pAccent = if (st.activeBgHex.isNotEmpty()) QsConfig.parseColorSafe(st.activeBgHex, pal.accent) else pal.accent
            val pActiveIcon = if (st.activeIconHex.isNotEmpty()) QsConfig.parseColorSafe(st.activeIconHex, pal.activeIcon) else pal.activeIcon
            val baseInact = if (st.inactiveBgHex.isNotEmpty()) QsConfig.parseColorSafe(st.inactiveBgHex, pal.inactiveSurface) else pal.inactiveSurface
            val pInactive = if (st.bgAlpha >= 0) QsConfig.applyAlpha(baseInact, st.bgAlpha) else baseInact
            val pActiveBg = if (st.bgAlpha >= 0) QsConfig.applyAlpha(pAccent, st.bgAlpha) else pAccent
            val pPrimary = if (st.inactiveIconHex.isNotEmpty()) QsConfig.parseColorSafe(st.inactiveIconHex, pal.primaryText) else pal.primaryText
            val pLabel = if (st.customLabel.isNotEmpty()) st.customLabel else BentoItem.friendlyName(item.id)
            val pBorderW = if (st.borderWidthDp > 0) dp(st.borderWidthDp).coerceAtLeast(1) else 0
            val pBorderCol = if (pBorderW > 0) {
                if (st.borderHex.isNotEmpty()) QsConfig.parseColorSafe(st.borderHex, Color.argb(110, 255, 255, 255))
                else if (pal.isDark) Color.argb(95, 255, 255, 255) else Color.argb(72, 17, 28, 34)
            } else Color.TRANSPARENT

            val effShowSingleLabel = when (st.showLabel) {
                1 -> true; 0 -> false; else -> config.tileShowLabel
            }
            val effShowPillTitle = st.showLabel != 0
            val effShowSubtitle = when (st.showSubtitle) {
                1 -> true; 0 -> false; else -> config.pillShowSubtitle
            }
            val effTitleSp = (if (st.titleSizeSp > 0) st.titleSizeSp.toFloat() else config.pillTitleSize.toFloat()) * fit
            val effSubSp = (if (st.subtitleSizeSp > 0) st.subtitleSizeSp.toFloat() else config.pillSubtitleSize.toFloat()) * fit

            val realView: View = when {
                item.isMedia && item.colSpan >= 2 && item.rowSpan >= 2 -> MediaCardView(this).apply {
                    cornerRadiusPx = dpF(if (st.radiusDp >= 0) st.radiusDp else config.mediaRadius) * fit
                    val baseMedia = if (st.inactiveBgHex.isNotEmpty()) QsConfig.parseColorSafe(st.inactiveBgHex, pal.mediaSurface) else pal.mediaSurface
                    surfaceColor = if (st.bgAlpha >= 0) QsConfig.applyAlpha(baseMedia, st.bgAlpha) else baseMedia
                    accentColor = pAccent
                    activeIconColor = pActiveIcon
                    mediaStyle = config.mediaStyle
                    artDimPercent = config.mediaArtDim
                    showSeekBar = config.mediaShowSeekBar
                    this.primaryTextColor = pPrimary
                    this.secondaryTextColor = pal.secondaryText
                    applyPlayBtnConfig(config)
                    updateMedia("Midnight Echoes", "Demo Track", true, null, 62_000L, 180_000L, null)
                    if (pBorderW > 0) foreground = m3Rounded(Color.TRANSPARENT, cornerRadiusPx, pBorderW, pBorderCol)
                }
                item.isMedia -> CompactMediaView(this, item.colSpan, item.rowSpan).apply {
                    cornerRadiusPx = dpF(if (st.radiusDp >= 0) st.radiusDp else if (isSingle) config.tileRadius else config.mediaRadius) * fit
                    val baseMedia = if (st.inactiveBgHex.isNotEmpty()) QsConfig.parseColorSafe(st.inactiveBgHex, pal.mediaSurface) else pal.mediaSurface
                    surfaceColor = if (st.bgAlpha >= 0) QsConfig.applyAlpha(baseMedia, st.bgAlpha) else baseMedia
                    this.primaryTextColor = pPrimary
                    updateMedia("Midnight Echoes", "Demo Track", true, null)
                    if (pBorderW > 0) foreground = m3Rounded(Color.TRANSPARENT, cornerRadiusPx, pBorderW, pBorderCol)
                }
                item.isSlider -> VerticalSliderView(this, if (item.isVolume) BentoIcon.VOLUME else BentoIcon.BRIGHTNESS).apply {
                    cornerRadiusPx = dpF(if (st.radiusDp >= 0) st.radiusDp else config.sliderRadius) * fit
                    sliderStyle = config.sliderStyle
                    val baseTrack = if (st.inactiveBgHex.isNotEmpty()) QsConfig.parseColorSafe(st.inactiveBgHex, pal.sliderTrack) else pal.sliderTrack
                    val baseFill = if (st.activeBgHex.isNotEmpty()) QsConfig.parseColorSafe(st.activeBgHex, pal.accent) else pal.accent
                    trackColor = if (st.bgAlpha >= 0) QsConfig.applyAlpha(baseTrack, st.bgAlpha) else baseTrack
                    fillColor = if (st.bgAlpha >= 0) QsConfig.applyAlpha(baseFill, st.bgAlpha) else baseFill
                    iconColorOnFill = pActiveIcon
                    iconColorOnTrack = pPrimary
                    iconSizePx = dpF(if (st.iconSizeDp > 0) st.iconSizeDp else config.sliderIconSize) * fit
                    progress = if (item.isVolume) 0.48f else 0.65f
                    if (pBorderW > 0) foreground = m3Rounded(Color.TRANSPARENT, cornerRadiusPx, pBorderW, pBorderCol)
                }
                item.isRinger -> RingerSliderView(this).apply {
                    surfaceColor = pInactive
                    activeColor = pActiveBg
                    activeIconColor = pActiveIcon
                    inactiveIconColor = pPrimary
                    cornerRadiusPx = dpF(if (st.radiusDp >= 0) st.radiusDp else config.pillRadius) * fit
                    setModeImmediate(if (previewActive) 2 else 0)
                    if (pBorderW > 0) foreground = m3Rounded(Color.TRANSPARENT, cornerRadiusPx, pBorderW, pBorderCol)
                }
                item.isAutoBrightness || item.isVolumeMute || isSingle -> {
                    val r = (dpF(if (st.radiusDp >= 0) st.radiusDp else config.tileRadius) * fit).coerceAtMost(minOf(pvW, pvH) / 2f)
                    val icSz = (dp(if (st.iconSizeDp > 0) st.iconSizeDp else config.tileIconSize) * fit).roundToInt().coerceAtMost(minOf(pvW, pvH) - dp(8))
                    val bi = when {
                        item.isAutoBrightness -> BentoIcon.AUTO_BRIGHTNESS
                        item.isVolumeMute -> BentoIcon.VOLUME_MUTE
                        else -> iconForSpec(item.id)
                    }
                    val bgCol = if (previewActive) pActiveBg else pInactive
                    LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        background = m3Rounded(bgCol, r, pBorderW, pBorderCol)
                        addView(ImageView(this@TileEditorActivity).apply {
                            setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, bi, if (previewActive) pActiveIcon else pPrimary).apply {
                                cutoutColor = bgCol
                            })
                        }, LinearLayout.LayoutParams(icSz, icSz))
                        if (!item.isWidget && effShowSingleLabel) {
                            addView(TextView(this@TileEditorActivity).apply {
                                text = pLabel
                                setTextColor(if (previewActive) pActiveIcon else pPrimary)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, (if (st.titleSizeSp > 0) st.titleSizeSp.toFloat() else 8.5f) * fit)
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                gravity = Gravity.CENTER
                                setPadding((dp(6) * fit).roundToInt(), (dp(2) * fit).roundToInt(), (dp(6) * fit).roundToInt(), 0)
                            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                        }
                    }
                }
                isHorizPill -> {
                    val r = (dpF(if (st.radiusDp >= 0) st.radiusDp else config.pillRadius) * fit).coerceAtMost(minOf(pvW, pvH) / 2f)
                    val bSz = (dp(if (st.badgeSizeDp > 0) st.badgeSizeDp else config.pillBadgeSize) * fit).roundToInt().coerceAtMost(pvH - dp(8))
                    val icSz = (dp(if (st.iconSizeDp > 0) st.iconSizeDp else config.pillIconSize) * fit).roundToInt().coerceAtMost(bSz - dp(6))
                    val badgeBg = if (previewActive) pActiveBg else pal.inactiveBadge
                    LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        val pStart = ((pvH - bSz) / 2).coerceAtLeast((dp(8) * fit).roundToInt())
                        setPadding(pStart, 0, (dp(14) * fit).roundToInt(), 0)
                        background = m3Rounded(pInactive, r, pBorderW, pBorderCol)
                        val badge = FrameLayout(this@TileEditorActivity).apply {
                            background = m3Rounded(badgeBg, bSz / 2f)
                            addView(ImageView(this@TileEditorActivity).apply {
                                setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, iconForSpec(item.id), if (previewActive) pActiveIcon else pPrimary).apply {
                                    cutoutColor = if (previewActive) pActiveBg else pal.cutoutInactive
                                })
                            }, FrameLayout.LayoutParams(icSz, icSz, Gravity.CENTER))
                        }
                        addView(badge, LinearLayout.LayoutParams(bSz, bSz))
                        val texts = LinearLayout(this@TileEditorActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding((dp(12) * fit).roundToInt(), 0, 0, 0)
                        }
                        if (effShowPillTitle) {
                            texts.addView(TextView(this@TileEditorActivity).apply {
                                text = pLabel
                                setTextColor(pPrimary)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, effTitleSp)
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                            })
                        }
                        val mockSub = when (item.id.lowercase(Locale.US)) {
                            "wifi", "internet" -> if (previewActive) "Connected" else "Off"
                            "bt", "bluetooth" -> if (previewActive) "On" else "Off"
                            "cell" -> if (previewActive) "5G" else "Off"
                            else -> if (previewActive) "On" else "Off"
                        }
                        if (effShowSubtitle) {
                            texts.addView(TextView(this@TileEditorActivity).apply {
                                text = mockSub
                                setTextColor(pal.secondaryText)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, effSubSp)
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                            })
                        }
                        addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    }
                }
                else -> {
                    val r = (dpF(if (st.radiusDp >= 0) st.radiusDp else if (isBigCard) config.mediaRadius else config.pillRadius) * fit).coerceAtMost(minOf(pvW, pvH) / 2f)
                    val bSz = (dp(if (st.badgeSizeDp > 0) st.badgeSizeDp else if (isBigCard) 50 else 44) * fit).roundToInt().coerceAtMost(minOf(pvW, pvH) - dp(12))
                    val icSz = (if (st.iconSizeDp > 0) dp(st.iconSizeDp) * fit else bSz * 0.48f).roundToInt().coerceAtMost(bSz - dp(6))
                    val badgeBg = if (previewActive) pActiveBg else pal.inactiveBadge
                    val pad = (dp(if (isBigCard) 16 else 10) * fit).roundToInt()
                    LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = if (isBigCard) Gravity.START else Gravity.CENTER_HORIZONTAL
                        setPadding(pad, pad, pad, pad)
                        background = m3Rounded(pInactive, r, pBorderW, pBorderCol)
                        val badge = FrameLayout(this@TileEditorActivity).apply {
                            background = m3Rounded(badgeBg, bSz / 2f)
                            addView(ImageView(this@TileEditorActivity).apply {
                                setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, iconForSpec(item.id), if (previewActive) pActiveIcon else pPrimary).apply {
                                    cutoutColor = if (previewActive) pActiveBg else pal.cutoutInactive
                                })
                            }, FrameLayout.LayoutParams(icSz, icSz, Gravity.CENTER))
                        }
                        addView(badge, LinearLayout.LayoutParams(bSz, bSz))
                        addView(View(this@TileEditorActivity), LinearLayout.LayoutParams(1, 0, 1f))
                        if (effShowPillTitle) {
                            addView(TextView(this@TileEditorActivity).apply {
                                text = pLabel
                                setTextColor(pPrimary)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, (if (st.titleSizeSp > 0) st.titleSizeSp.toFloat() else if (isBigCard) 15f else 11f) * fit)
                                maxLines = 2
                                ellipsize = TextUtils.TruncateAt.END
                                gravity = if (isBigCard) Gravity.START else Gravity.CENTER
                            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                        }
                        if (isBigCard && effShowSubtitle) {
                            addView(TextView(this@TileEditorActivity).apply {
                                text = if (previewActive) "On" else "Off"
                                setTextColor(pal.secondaryText)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, effSubSp)
                                maxLines = 1
                            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                        }
                    }
                }
            }

            previewBox.addView(realView, FrameLayout.LayoutParams(pvW, pvH, Gravity.CENTER))

            val realWDp = (realW / density).roundToInt()
            val realHDp = (realH / density).roundToInt()
            val scalePct = (fit * 100f).roundToInt()
            val pgTxt = if (st.page >= 0) "P${st.page + 1}" else "Auto"
            previewMetaTv.text = "${item.colSpan}×${item.rowSpan} · ${realWDp}×${realHDp}dp${if (scalePct < 100) " ($scalePct%)" else ""} · $pgTxt"

            val hints = mutableListOf<String>()
            val badFields = listOf(
                "Border" to borderHexField,
                "Active BG" to activeBgField,
                "Inactive BG" to inactiveBgField,
                "Active Icon" to activeIconField,
                "Inactive Icon" to inactiveIconField
            ).filter { (_, et) ->
                val raw = et.text?.toString()?.trim().orEmpty()
                if (raw.isEmpty()) false else {
                    val norm = if (raw.startsWith("#")) raw else "#$raw"
                    runCatching { Color.parseColor(norm) }.isFailure
                }
            }.map { it.first }
            if (badFields.isNotEmpty()) {
                hints += "Ignored invalid hex: ${badFields.joinToString(", ")}"
            } else if (isSingle && !item.isWidget) {
                hints += "Badge & subtitle apply to 2×1 / 1×2 / 2×2 tiles"
            } else if (item.isMedia) {
                hints += "Play/pause button options live in Style → Media player"
            } else if (item.isSlider) {
                hints += "Active / Inactive background tint the fill & track"
            } else if (st.isEmpty) {
                hints += "Using global QS defaults"
            }
            previewHintTv.text = hints.joinToString(" · ")
            previewHintTv.setTextColor(if (badFields.isNotEmpty()) t.warn else t.textTertiary)
        }

        // ---- 3) PINNED FOOTER ----
        dialogRoot.addView(View(this).apply { setBackgroundColor(t.divider) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)))
        val batchStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = m3Ripple(t.accentContainer, t.ripple, 0f)
            setPadding(dp(16), dp(9), dp(16), dp(9))
            addView(UiIconView(this@TileEditorActivity, "tune", t.onAccentContainer),
                LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(8) })
            addView(TextView(this@TileEditorActivity).apply {
                text = "Save & apply this style to other tiles…"
                setTextColor(t.onAccentContainer)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(UiIconView(this@TileEditorActivity, "chevron", t.onAccentContainer),
                LinearLayout.LayoutParams(dp(15), dp(15)))
            setOnClickListener {
                val newStyle = buildCurrentStyle()
                pushUndo()
                list[idx] = item.copy(style = if (newStyle.isEmpty) null else newStyle)
                copiedStyle = newStyle.copy(customLabel = "", page = -1)
                markDirty()
                renderGrid()
                renderInspector()
                dlg.dismiss()
                val lbl = if (newStyle.customLabel.isNotEmpty()) newStyle.customLabel else BentoItem.friendlyName(item.id)
                showApplyStyleToOthersDialog(
                    sourceIndex = idx,
                    sourceLabel = lbl,
                    sourceStyle = newStyle
                )
            }
        }
        dialogRoot.addView(batchStrip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(t.bgCard)
            setPadding(dp(16), dp(10), dp(16), dp(12))
        }
        footer.addView(makeDialogPill("Reset", t.bgHigh, t.textPrimary, t) {
            pushUndo()
            list[idx] = item.copy(style = null)
            markDirty()
            renderGrid()
            renderInspector()
            dlg.dismiss()
            toast("Style reset")
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)))
        footer.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        footer.addView(makeDialogPill("Cancel", Color.TRANSPARENT, t.textSecondary, t) {
            dlg.dismiss()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)).apply { marginEnd = dp(6) })
        footer.addView(makeDialogPill("Apply", t.accent, t.accentInk, t) {
            val rawBad = listOf(borderHexField, activeBgField, inactiveBgField, activeIconField, inactiveIconField).any { et ->
                val s = et.text?.toString()?.trim().orEmpty()
                if (s.isEmpty()) false else {
                    val norm = if (s.startsWith("#")) s else "#$s"
                    runCatching { Color.parseColor(norm) }.isFailure
                }
            }
            val newStyle = buildCurrentStyle()
            pushUndo()
            list[idx] = item.copy(style = if (newStyle.isEmpty) null else newStyle)
            markDirty()
            renderGrid()
            renderInspector()
            dlg.dismiss()
            if (rawBad) toast("Applied (ignored invalid hex)")
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)))
        dialogRoot.addView(footer)

        refreshLivePreview()
        dlg.setContentView(dialogRoot)
        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.55f)
            @Suppress("DEPRECATION")
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            val isLand = dm.widthPixels > dm.heightPixels
            val targetW = (dm.widthPixels * if (isLand) 0.86f else 0.94f).roundToInt().coerceAtMost(dp(if (isLand) 680 else 440))
            val targetH = (dm.heightPixels * if (isLand) 0.92f else 0.86f).roundToInt()
            setLayout(targetW, targetH)
        }
        dlg.show()
    }

    /** Copies only visual overrides onto [target], always preserving its own label & page. */
    private fun mergeVisualStyle(source: TileStyle, target: TileStyle?): TileStyle? {
        val merged = source.copy(
            customLabel = target?.customLabel.orEmpty(),
            page = target?.page ?: -1
        )
        return if (merged.isEmpty) null else merged
    }

    private fun applyStyleToIndices(targetIndices: List<Int>, sourceStyle: TileStyle, summaryLabel: String) {
        val list = activeList
        val valid = targetIndices.filter { it in list.indices }.distinct()
        if (valid.isEmpty()) {
            toast("No matching tiles to update")
            return
        }
        pushUndo()
        valid.forEach { i ->
            val target = list[i]
            list[i] = target.copy(style = mergeVisualStyle(sourceStyle, target.style))
        }
        markDirty()
        tick()
        renderGrid()
        renderInspector()
        toast(summaryLabel.replace("{n}", valid.size.toString()))
    }

    private fun showApplyStyleToOthersDialog(
        sourceIndex: Int,
        sourceLabel: String,
        sourceStyle: TileStyle
    ) {
        val list = activeList
        if (sourceIndex !in list.indices) return
        val src = list[sourceIndex]
        val t = tokens()
        val tabName = if (editingQqs) "Short QS" else "Full QS"
        val visualSource = sourceStyle.copy(customLabel = "", page = -1)
        val isResetOnly = visualSource.isEmpty
        copiedStyle = visualSource

        val sameSizeIndices = list.indices.filter { i ->
            i != sourceIndex &&
                list[i].colSpan == src.colSpan &&
                list[i].rowSpan == src.rowSpan &&
                list[i].isWidget == src.isWidget
        }
        val regularIndices = list.indices.filter { i -> i != sourceIndex && !list[i].isWidget }
        val allOtherIndices = list.indices.filter { it != sourceIndex }
        val allStyledIndices = list.indices.filter { list[it].style != null && !list[it].style!!.isEmpty }

        val dlg = Dialog(this).apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }
        val outlineW = if (surfaceStyle == SurfaceStyle.OUTLINE) dp(1) else 0
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = m3Rounded(t.bgCard, dpF(26), outlineW, t.stroke)
            setPadding(dp(18), dp(18), dp(18), dp(14))
        }
        card.addView(TextView(this).apply {
            text = if (isResetOnly) "Apply default style" else "Apply style to others"
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        card.addView(TextView(this).apply {
            text = "From $sourceLabel ($tabName) · keeps each tile's label & page"
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3), 0, dp(14))
        })

        fun addOption(title: String, subtitle: String, enabled: Boolean = true, tintWarn: Boolean = false, onClick: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = enabled
                isFocusable = enabled
                alpha = if (enabled) 1f else 0.42f
                background = m3Ripple(if (tintWarn) t.warnBg else t.bgHigh, t.ripple, dpF(18))
                setPadding(dp(14), dp(12), dp(14), dp(12))
                if (enabled) setOnClickListener {
                    dlg.dismiss()
                    onClick()
                }
            }
            val txtCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            txtCol.addView(TextView(this).apply {
                text = title
                setTextColor(if (tintWarn) t.warn else t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            })
            txtCol.addView(TextView(this).apply {
                text = subtitle
                setTextColor(t.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            })
            row.addView(txtCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (enabled) {
                row.addView(UiIconView(this, "chevron", if (tintWarn) t.warn else t.textTertiary),
                    LinearLayout.LayoutParams(dp(16), dp(16)))
            }
            card.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            })
        }

        val kindLbl = if (src.isWidget) "${src.colSpan}×${src.rowSpan} widgets" else "${src.colSpan}×${src.rowSpan} tiles"
        addOption(
            title = "Same size ($kindLbl)",
            subtitle = if (sameSizeIndices.isEmpty()) "No other matching tiles" else "${sameSizeIndices.size} tile${if (sameSizeIndices.size == 1) "" else "s"} in $tabName",
            enabled = sameSizeIndices.isNotEmpty()
        ) {
            applyStyleToIndices(sameSizeIndices, visualSource, "Applied style to {n} matching tile(s)")
        }

        addOption(
            title = "All regular tiles",
            subtitle = if (regularIndices.isEmpty()) "No other regular tiles" else "${regularIndices.size} tiles (skips media, sliders & ringer)",
            enabled = regularIndices.isNotEmpty()
        ) {
            applyStyleToIndices(regularIndices, visualSource, "Applied style to {n} regular tile(s)")
        }

        addOption(
            title = "All tiles & widgets in $tabName",
            subtitle = if (allOtherIndices.isEmpty()) "No other items in $tabName" else "${allOtherIndices.size} items in this tab",
            enabled = allOtherIndices.isNotEmpty()
        ) {
            applyStyleToIndices(allOtherIndices, visualSource, "Applied style to {n} item(s)")
        }

        addOption(
            title = "Choose specific tiles…",
            subtitle = "Pick exactly which tiles should get this style",
            enabled = allOtherIndices.isNotEmpty()
        ) {
            showPickTilesForStyleDialog(sourceIndex, sourceLabel, visualSource)
        }

        if (allStyledIndices.isNotEmpty()) {
            addOption(
                title = "Reset all styles in $tabName",
                subtitle = "Revert ${allStyledIndices.size} customized item(s) to defaults (keeps labels & pages)",
                enabled = true,
                tintWarn = true
            ) {
                applyStyleToIndices(allStyledIndices, TileStyle(), "Reset visual style on {n} item(s)")
            }
        }

        val foot = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(4), 0, 0)
        }
        foot.addView(makeDialogPill("Close", Color.TRANSPARENT, t.textSecondary, t) { dlg.dismiss() },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)))
        card.addView(foot)

        dlg.setContentView(card)
        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.55f)
            val dm = resources.displayMetrics
            val targetW = (dm.widthPixels * 0.90f).roundToInt().coerceAtMost(dp(400))
            setLayout(targetW, WindowManager.LayoutParams.WRAP_CONTENT)
        }
        dlg.show()
    }

    private fun showPickTilesForStyleDialog(
        sourceIndex: Int,
        sourceLabel: String,
        visualSource: TileStyle
    ) {
        val list = activeList
        val src = list.getOrNull(sourceIndex) ?: return
        val candidates = list.indices.filter { it != sourceIndex }
        if (candidates.isEmpty()) return

        val t = tokens()
        val selected = candidates.filter { i ->
            list[i].colSpan == src.colSpan && list[i].rowSpan == src.rowSpan && list[i].isWidget == src.isWidget
        }.toMutableSet()

        val dlg = Dialog(this).apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }
        val outlineW = if (surfaceStyle == SurfaceStyle.OUTLINE) dp(1) else 0
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = m3Rounded(t.bgCard, dpF(26), outlineW, t.stroke)
            setPadding(dp(18), dp(18), dp(18), dp(12))
        }
        card.addView(TextView(this).apply {
            text = "Choose tiles"
            setTextColor(t.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        card.addView(TextView(this).apply {
            text = "Apply style from $sourceLabel to checked tiles"
            setTextColor(t.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3), 0, dp(10))
        })

        val applyBtn = makeDialogPill("Apply (${selected.size})", t.accent, t.accentInk, t) {
            if (selected.isEmpty()) {
                toast("Select at least 1 tile")
                return@makeDialogPill
            }
            dlg.dismiss()
            applyStyleToIndices(selected.toList(), visualSource, "Applied style to {n} selected tile(s)")
        }
        val rowViews = mutableListOf<Pair<Int, Triple<LinearLayout, FrameLayout, UiIconView>>>()

        fun refreshChecks() {
            applyBtn.text = "Apply (${selected.size})"
            rowViews.forEach { (idx, views) ->
                val (row, box, icon) = views
                val on = idx in selected
                row.background = m3Ripple(if (on) t.accentContainer else t.bgHigh, t.ripple, dpF(14))
                box.background = m3Rounded(if (on) t.accent else Color.TRANSPARENT, dpF(6), if (on) 0 else dp(1), t.stroke)
                icon.visibility = if (on) View.VISIBLE else View.INVISIBLE
            }
        }

        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(10))
        }
        quickRow.addView(makeChipPill("All", false, t, 28) {
            selected.addAll(candidates); refreshChecks()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)).apply { marginEnd = dp(6) })
        quickRow.addView(makeChipPill("Same size", false, t, 28) {
            selected.clear()
            selected.addAll(candidates.filter { list[it].colSpan == src.colSpan && list[it].rowSpan == src.rowSpan && list[it].isWidget == src.isWidget })
            refreshChecks()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)).apply { marginEnd = dp(6) })
        quickRow.addView(makeChipPill("None", false, t, 28) {
            selected.clear(); refreshChecks()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)))
        card.addView(quickRow)

        val scroll = ScrollView(this)
        val rowsCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        candidates.forEach { idx ->
            val tile = list[idx]
            val name = if (tile.style?.customLabel?.isNotEmpty() == true) tile.style.customLabel else BentoItem.friendlyName(tile.id)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            val checkIcon = UiIconView(this, "check", t.accentInk)
            val checkBox = FrameLayout(this).apply {
                addView(checkIcon, FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER))
            }
            row.addView(checkBox, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(12) })
            row.addView(TextView(this).apply {
                text = name
                setTextColor(t.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(TextView(this).apply {
                text = "${tile.colSpan}×${tile.rowSpan}"
                setTextColor(t.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                fontFeatureSettings = "tnum"
            })
            row.setOnClickListener {
                if (idx in selected) selected.remove(idx) else selected.add(idx)
                refreshChecks()
            }
            rowViews.add(idx to Triple(row, checkBox, checkIcon))
            rowsCol.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            })
        }
        scroll.addView(rowsCol)
        card.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val foot = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(10), 0, 0)
        }
        foot.addView(makeDialogPill("Cancel", Color.TRANSPARENT, t.textSecondary, t) { dlg.dismiss() },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)).apply { marginEnd = dp(6) })
        foot.addView(applyBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)))
        card.addView(foot)

        refreshChecks()
        dlg.setContentView(card)
        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.55f)
            val dm = resources.displayMetrics
            val targetW = (dm.widthPixels * 0.90f).roundToInt().coerceAtMost(dp(400))
            val targetH = (dm.heightPixels * 0.72f).roundToInt()
            setLayout(targetW, targetH)
        }
        dlg.show()
    }

    // =========================================================================
    // SHARED M3 HELPERS
    // =========================================================================
    private fun saveAndApply(): Boolean {
        if (fullItems.isEmpty()) {
            toast("Add at least 1 tile to Full QS before saving")
            return false
        }
        if (qqsItems.isEmpty()) {
            toast("Add at least 1 tile to Short QS before saving")
            return false
        }
        val updated = config.copy(
            qsLayoutJson = BentoItem.encodeList(fullItems),
            qqsLayoutJson = BentoItem.encodeList(qqsItems)
        )
        config = updated
        ConfigStore.saveConfig(this, updated, notifySystemUi = true, syncCommit = true)
        clearDirty()
        tick()
        toast("Layout saved & applied")
        return true
    }

    private fun readSystemTileSpecs(): List<String> {
        val raw = runCatching {
            Settings.Secure.getString(contentResolver, "sysui_qs_tiles")
        }.getOrNull().orEmpty()
        return raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    private fun makeCircleIconButton(
        iconName: String,
        iconColor: Int,
        t: M3Tokens,
        sizeDp: Int = 38,
        iconDp: Int = 18,
        fill: Int = t.bgCard,
        onClick: () -> Unit
    ): FrameLayout = FrameLayout(this).apply {
        isClickable = true
        isFocusable = true
        val outlineW = if (surfaceStyle == SurfaceStyle.OUTLINE && fill == t.bgCard) dp(1) else 0
        background = m3Ripple(fill, t.ripple, 999f, outlineW, t.stroke)
        addView(UiIconView(this@TileEditorActivity, iconName, iconColor),
            FrameLayout.LayoutParams(dp(iconDp), dp(iconDp), Gravity.CENTER))
        setOnClickListener { onClick() }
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
            val outline = if (!sel && surfaceStyle == SurfaceStyle.OUTLINE) dp(1) else 0
            b.background = m3ShapeRipple(if (sel) t.accentContainer else t.bgHigh, t.ripple, radii, outline, t.stroke)
            b.setTextColor(if (sel) t.onAccentContainer else t.textSecondary)
            b.typeface = Typeface.create(if (sel) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        }

        options.forEachIndexed { idx, label ->
            val tight = !compact && count >= 5
            val b = Button(this).apply {
                text = label
                isAllCaps = false
                maxLines = 1
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact || tight) 11.5f else 13f)
                setPadding(dp(if (compact) 11 else if (tight) 4 else 8), 0, dp(if (compact) 11 else if (tight) 4 else 8), 0)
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

    private fun makeChipPill(
        label: String,
        selected: Boolean,
        t: M3Tokens,
        heightDp: Int,
        onClick: () -> Unit
    ): TextView = TextView(this).apply {
        text = label
        setTextColor(if (selected) t.onAccentContainer else t.textPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = Typeface.create(if (selected) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        fontFeatureSettings = "tnum"
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        background = m3Ripple(if (selected) t.accentContainer else t.bgHigh, t.ripple, 999f)
        setPadding(dp(12), 0, dp(12), 0)
        setOnClickListener { onClick() }
    }

    private fun makeDialogPill(label: String, bg: Int, fg: Int, t: M3Tokens, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = m3Ripple(bg, t.ripple, 999f)
            setPadding(dp(16), 0, dp(16), 0)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            stateListAnimator = null
            setOnClickListener { onClick() }
        }

    private fun styleAndShow(builder: AlertDialog.Builder, t: M3Tokens): AlertDialog {
        val d = builder.create()
        d.setOnShowListener {
            val outlineW = if (surfaceStyle == SurfaceStyle.OUTLINE) dp(1) else 0
            d.window?.setBackgroundDrawable(m3Rounded(t.bgCard, dpF(28), outlineW, t.stroke))
            val titleId = resources.getIdentifier("alertTitle", "id", "android")
            if (titleId != 0) {
                d.findViewById<TextView>(titleId)?.apply {
                    setTextColor(t.textPrimary)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                }
            }
            d.findViewById<TextView>(android.R.id.message)?.setTextColor(t.textSecondary)
            listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL).forEach { which ->
                d.getButton(which)?.apply {
                    setTextColor(t.accent)
                    isAllCaps = false
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                }
            }
        }
        d.show()
        return d
    }

    private fun tick() {
        runCatching { mainScroll.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
