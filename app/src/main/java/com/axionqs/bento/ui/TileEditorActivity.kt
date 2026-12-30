package com.axionqs.bento.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.axionqs.bento.config.BentoGridPacker
import com.axionqs.bento.config.BentoItem
import com.axionqs.bento.config.ConfigStore
import com.axionqs.bento.config.PackedBentoItem
import com.axionqs.bento.config.QsConfig
import com.axionqs.bento.config.TileStyle
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Custom iPhone Control Center / PixelOS-style Bento Tile Editor.
 * Supports:
 *  - Independent layouts for Full QS (2-Swipe) and Short QS (1-Swipe)
 *  - True 1:1 WYSIWYG block previews (Media art+bar, capsule Sliders, split Pills, Circles)
 *  - Grid sizing (max 7x5, min <7x4) and visual page breaks when Horizontal Paging is enabled
 *  - Full per-tile customization via TileStyle (label, sizes, radius, colors, opacity, border, page)
 *  - 4-way spatial moving (Up / Down / Left / Right) using 2D BentoGridPacker coordinates
 *  - Resizing across 1x1, 2x1, 1x2, 2x2 (plus 4x1 & 4x2 for Media/Sliders) & W-/W+/H-/H+
 *  - 2x2 quick split helpers: 2x(2x1), 2x(1x2), or 4x(1x1)
 *  - Canonical alias deduplication across editor and '+' catalog
 */
class TileEditorActivity : Activity() {

    private lateinit var config: QsConfig
    private var editingQqs = false
    private val fullItems = mutableListOf<BentoItem>()
    private val qqsItems = mutableListOf<BentoItem>()
    private var selectedIndex: Int = -1
    private var isDirty: Boolean = false
    private var lastGridWidthPx: Int = -1

    private lateinit var gridCanvas: FrameLayout
    private lateinit var gridWrapper: FrameLayout
    private lateinit var gridSizeBar: LinearLayout
    private lateinit var inspectorCard: LinearLayout
    private lateinit var catalogContainer: LinearLayout
    private lateinit var tabFullBtn: Button
    private lateinit var tabQqsBtn: Button
    private lateinit var saveBtn: Button

    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Int): Int = (v * density).roundToInt()
    private fun dpF(v: Int): Float = v * density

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
            "Widgets (Media & Sliders)" to listOf(
                BentoItem(BentoItem.ID_MEDIA, 2, 2),
                BentoItem(BentoItem.ID_VOLUME, 1, 2),
                BentoItem(BentoItem.ID_BRIGHTNESS, 1, 2),
                BentoItem(BentoItem.ID_RINGER, 2, 1),
                BentoItem(BentoItem.ID_AUTO_BRIGHTNESS, 1, 1),
                BentoItem(BentoItem.ID_VOLUME_MUTE, 1, 1)
            ),
            "Connectivity" to listOf(
                BentoItem("wifi", 2, 1),
                BentoItem("bt", 2, 1),
                BentoItem("cell", 1, 1),
                BentoItem("hotspot", 1, 1),
                BentoItem("airplane", 1, 1),
                BentoItem("cast", 1, 1),
                BentoItem("saver", 1, 1),
                BentoItem("sync", 1, 1)
            ),
            "Utilities & Display" to listOf(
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
            "From System Apps" to mergedCustom
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        config = ConfigStore.loadConfig(this)
        val systemSpecs = readSystemTileSpecs()
        fullItems.addAll(dedupeItems(config.resolvedFullLayout(systemSpecs)))
        qqsItems.addAll(dedupeItems(config.resolvedQqsLayout()))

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

        // Top Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(14), dp(8))
        }
        val backBtn = FrameLayout(this).apply {
            background = roundBg("#162229", 999f)
            setOnClickListener { handleBack() }
        }
        backBtn.addView(TextView(this).apply {
            text = "←"
            setTextColor(Color.parseColor("#F2F7FA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            gravity = Gravity.CENTER
        }, FrameLayout.LayoutParams(dp(38), dp(38)))
        topBar.addView(backBtn, LinearLayout.LayoutParams(dp(38), dp(38)))

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
        }
        titleCol.addView(TextView(this).apply {
            text = "Edit tiles"
            setTextColor(Color.parseColor("#F2F7FA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        })
        titleCol.addView(TextView(this).apply {
            text = "Tap a block to move (▲▼◀▶), resize, or split"
            setTextColor(Color.parseColor("#8FA3AD"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        })
        topBar.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        topBar.addView(makePill("Reset", "#1E2D35", "#E8F2F7") {
            AlertDialog.Builder(this)
                .setTitle("Reset layout?")
                .setMessage(if (editingQqs) "Restore default Short QS (Media + Wi-Fi/BT)?" else "Restore default AxionOS 2.8 Full QS layout?")
                .setPositiveButton("Reset") { _, _ ->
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
                .setNegativeButton("Cancel", null)
                .show()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(6) })

        saveBtn = makePill("Save", "#B7DEFA", "#0E1A22") {
            saveAndApply()
        }
        topBar.addView(saveBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)))
        root.addView(topBar)

        // Segmented Tabs: Full QS | Short (1-Swipe)
        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), dp(2), dp(14), dp(8))
        }
        tabFullBtn = makePill("Full QS (2-Swipe)", "#B7DEFA", "#0E1A22") {
            editingQqs = false; selectedIndex = -1; updateTabs(); renderAll()
        }
        tabQqsBtn = makePill("Short QS (1-Swipe)", "#162026", "#9BAEB8") {
            editingQqs = true; selectedIndex = -1; updateTabs(); renderAll()
        }
        tabsRow.addView(tabFullBtn, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(6) })
        tabsRow.addView(tabQqsBtn, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginStart = dp(6) })
        root.addView(tabsRow)

        val sizeBarScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(dp(14), 0, dp(14), dp(8))
        }
        gridSizeBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        sizeBarScroll.addView(gridSizeBar)
        root.addView(sizeBarScroll)

        // Scrollable Body: Grid Canvas + Catalog
        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(4), dp(14), dp(18))
        }

        // Bordered Grid Frame (PixelOS-inspired)
        gridWrapper = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F1A1F"))
                cornerRadius = dpF(24)
                setStroke(dp(1), Color.parseColor("#6EA4C4"))
            }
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
        ).apply { bottomMargin = dp(14) })

        // Catalog container
        catalogContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(catalogContainer)

        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // Sticky Selected-Tile Inspector Bar at bottom
        inspectorCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#162329"))
                setStroke(dp(1), Color.parseColor("#2A4250"))
            }
            setPadding(dp(14), dp(10), dp(14), dp(12))
            visibility = View.GONE
        }
        root.addView(inspectorCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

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
        updateTabs()
        renderAll()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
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

    private fun markDirty() {
        isDirty = true
        if (::saveBtn.isInitialized) saveBtn.text = "Save •"
    }

    private fun clearDirty() {
        isDirty = false
        if (::saveBtn.isInitialized) saveBtn.text = "Save"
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
        AlertDialog.Builder(this)
            .setTitle("Discard unsaved changes?")
            .setMessage("Your tile layout edits haven't been saved yet.")
            .setPositiveButton("Save & Exit") { _, _ ->
                if (saveAndApply()) finish()
            }
            .setNeutralButton("Discard") { _, _ -> finish() }
            .setNegativeButton("Keep editing", null)
            .show()
    }

    private fun dedupeItems(raw: List<BentoItem>): List<BentoItem> {
        val seen = HashSet<String>()
        return raw.filter { seen.add(BentoItem.canonicalKey(it.id)) }
    }

    private fun updateTabs() {
        tabFullBtn.background = roundBg(if (!editingQqs) "#B7DEFA" else "#162026", 999f)
        tabFullBtn.setTextColor(Color.parseColor(if (!editingQqs) "#0E1A22" else "#9BAEB8"))
        tabQqsBtn.background = roundBg(if (editingQqs) "#B7DEFA" else "#162026", 999f)
        tabQqsBtn.setTextColor(Color.parseColor(if (editingQqs) "#0E1A22" else "#9BAEB8"))
    }

    private fun renderAll() {
        renderGridSizeBar()
        renderGrid()
        renderInspector()
        renderCatalog()
    }

    private fun renderGridSizeBar() {
        if (!::gridSizeBar.isInitialized) return
        gridSizeBar.removeAllViews()
        gridSizeBar.addView(TextView(this).apply {
            text = "Cols:"
            setTextColor(Color.parseColor("#8FA3AD"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, 0, dp(6), 0)
        })
        listOf(4, 5).forEach { c ->
            val sel = config.columns == c
            gridSizeBar.addView(makePill(
                "$c",
                if (sel) "#B7DEFA" else "#162026",
                if (sel) "#0E1A22" else "#C9D8E0"
            ) {
                config = config.copy(columns = c)
                markDirty()
                renderGridSizeBar()
                renderGrid()
                renderInspector()
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)).apply { marginEnd = dp(5) })
        }
        if (!editingQqs) {
            gridSizeBar.addView(TextView(this).apply {
                text = "  Rows/Pg:"
                setTextColor(Color.parseColor("#8FA3AD"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(4), 0, dp(6), 0)
            })
            (3..7).forEach { r ->
                val sel = config.qsRowsPerPage == r
                gridSizeBar.addView(makePill(
                    "$r",
                    if (sel) "#B7DEFA" else "#162026",
                    if (sel) "#0E1A22" else "#C9D8E0"
                ) {
                    config = config.copy(qsRowsPerPage = r)
                    markDirty()
                    renderGridSizeBar()
                    renderGrid()
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)).apply { marginEnd = dp(5) })
            }
            val pagingSel = config.qsHorizontalPaging
            gridSizeBar.addView(makePill(
                if (pagingSel) "Paged ON" else "Scroll",
                if (pagingSel) "#1D3C4A" else "#162026",
                if (pagingSel) "#B7DEFA" else "#9BAEB8"
            ) {
                config = config.copy(qsHorizontalPaging = !config.qsHorizontalPaging)
                markDirty()
                renderGridSizeBar()
                renderGrid()
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)).apply { marginStart = dp(4) })
        }
    }

    private fun resolveAccentInt(): Int {
        if (config.useMonetAccent) {
            runCatching { return getColor(android.R.color.system_accent1_200) }
        }
        return QsConfig.parseColorSafe(config.accentColor, Color.parseColor("#B7DEFA"))
    }

    private fun renderGrid() {
        gridCanvas.removeAllViews()
        val cols = config.columns.coerceIn(3, 5)
        val measured = if (::gridWrapper.isInitialized && gridWrapper.width > 0) {
            gridWrapper.width - gridWrapper.paddingLeft - gridWrapper.paddingRight
        } else 0
        val baseW = if (measured > dp(180)) measured else resources.displayMetrics.widthPixels - dp(14 * 2 + 12 * 2)
        val innerW = baseW.coerceAtLeast(dp(220))
        val gap = dp(8)
        val cellW = ((innerW - gap * (cols - 1)) / cols.toFloat()).roundToInt()
        // Match real QS proportions: Short QS uses pillHeight ratio, Full QS uses square/tileHeight
        val cellH = if (editingQqs) {
            val scale = innerW / 432f
            (config.pillHeight * scale).roundToInt().coerceAtLeast(dp(48))
        } else if (config.tileSquareLock) {
            cellW
        } else {
            (cellW * 0.90f).roundToInt().coerceAtLeast(dp(56))
        }

        val showPaged = !editingQqs && config.qsHorizontalPaging
        val pages = if (showPaged) {
            BentoGridPacker.packPaged(activeList, cols, config.qsRowsPerPage.coerceIn(3, 7))
        } else {
            listOf(BentoGridPacker.pack(activeList, cols))
        }

        val pageHeaderH = if (showPaged) dp(22) else 0
        val pageGap = if (showPaged) dp(16) else 0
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

        val accent = resolveAccentInt()
        val activeIcon = QsConfig.parseColorSafe(config.activeIconColor, Color.parseColor("#0E1A22"))
        val primaryText = Color.parseColor("#F2F7FA")
        val secondaryText = Color.parseColor("#9CB1BC")
        val trackColor = QsConfig.parseColorSafe(config.sliderTrackColor, Color.parseColor("#10171B"))

        pages.forEachIndexed { pgIdx, packed ->
            val offsetY = pageOffsets[pgIdx]
            if (showPaged) {
                val hdrY = offsetY - pageHeaderH
                if (pgIdx > 0) {
                    gridCanvas.addView(View(this).apply {
                        setBackgroundColor(Color.parseColor("#2A4250"))
                    }, FrameLayout.LayoutParams(innerW, dp(1)).apply { topMargin = hdrY - dp(8) })
                }
                gridCanvas.addView(TextView(this).apply {
                    text = "Page ${pgIdx + 1}  ·  ${packed.totalRows}/${config.qsRowsPerPage} rows (${cols} cols)"
                    setTextColor(Color.parseColor("#8FB3C7"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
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
                    st?.inactiveBgHex?.isNotEmpty() == true -> QsConfig.parseColorSafe(st.inactiveBgHex, Color.parseColor("#1B252B"))
                    p.item.isSlider -> trackColor
                    p.item.isMedia -> Color.parseColor("#22343D")
                    p.item.id.lowercase() in setOf("wifi", "internet", "bt", "bluetooth") -> Color.parseColor("#1B2830")
                    else -> Color.parseColor("#1B252B")
                }
                val effBg = if (st != null && st.bgAlpha >= 0) QsConfig.applyAlpha(baseBg, st.bgAlpha) else baseBg
                val effAccent = if (st?.activeBgHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeBgHex, accent) else accent
                val effActiveIcon = if (st?.activeIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.activeIconHex, activeIcon) else activeIcon
                val effPrimary = if (st?.inactiveIconHex?.isNotEmpty() == true) QsConfig.parseColorSafe(st.inactiveIconHex, primaryText) else primaryText

                val card = FrameLayout(this).apply {
                    background = GradientDrawable().apply {
                        setColor(effBg)
                        cornerRadius = radius
                        if (isSel) {
                            setStroke(dp(2), accent)
                        } else if (st != null && st.borderWidthDp > 0) {
                            val bCol = if (st.borderHex.isNotEmpty()) QsConfig.parseColorSafe(st.borderHex, Color.argb(120, 255, 255, 255))
                            else Color.argb(120, 255, 255, 255)
                            setStroke(dp(st.borderWidthDp).coerceAtLeast(1), bCol)
                        }
                    }
                    setOnClickListener {
                        selectedIndex = if (selectedIndex == p.index) -1 else p.index
                        renderGrid()
                        renderInspector()
                    }
                }

                when {
                    p.item.isMedia -> populateEditorMedia(card, p, wPx, hPx, effAccent, effPrimary, secondaryText, isSel)
                    p.item.isSlider -> populateEditorSlider(card, p, wPx, hPx, effAccent, effActiveIcon, effPrimary, isSel)
                    p.item.isRinger -> {
                        val row = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(6), dp(6), dp(6), dp(6))
                        }
                        listOf(BentoIcon.SILENT, BentoIcon.VIBRATE, BentoIcon.SOUND).forEachIndexed { idx, bi ->
                            val slot = FrameLayout(this).apply {
                                if (idx == 2) background = GradientDrawable().apply { setColor(effAccent); cornerRadius = 999f }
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
                            setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, icon, if (isSel) accent else effPrimary))
                        }, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER).apply { bottomMargin = dp(6) })
                    }
                    p.rowSpan == 1 && p.colSpan >= 2 -> populateEditorPill(card, p, hPx, effAccent, effActiveIcon, effPrimary, secondaryText, isSel)
                    else -> populateEditorTile(card, p, wPx, hPx, effAccent, effPrimary, isSel)
                }

                // Crisp size badge positioned cleanly away from center icon (marks customized tiles)
                val badgeBg = if (isSel) accent else Color.parseColor("#88081116")
                val badgeTxtColor = if (isSel) activeIcon else Color.parseColor("#D5E7F1")
                val badgeGravity = if (p.colSpan == 1 && p.rowSpan == 1) {
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                } else {
                    Gravity.TOP or Gravity.END
                }
                val hasStyle = st != null && !st.isEmpty
                val sizeBadge = TextView(this).apply {
                    text = "${p.colSpan}×${p.rowSpan}" + if (hasStyle) " ★" else ""
                    setTextColor(badgeTxtColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 8f)
                    setPadding(dp(4), dp(1), dp(4), dp(1))
                    background = GradientDrawable().apply {
                        setColor(badgeBg)
                        cornerRadius = 999f
                    }
                }
                card.addView(
                    sizeBadge,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        badgeGravity
                    ).apply {
                        if (p.colSpan == 1 && p.rowSpan == 1) {
                            bottomMargin = dp(2)
                        } else {
                            topMargin = dp(6)
                            rightMargin = dp(8)
                        }
                    }
                )

                gridCanvas.addView(card, FrameLayout.LayoutParams(wPx, hPx).apply {
                    leftMargin = left
                    topMargin = top
                })
            }
        }
    }

    private fun populateEditorMedia(
        card: FrameLayout,
        p: PackedBentoItem,
        wPx: Int,
        hPx: Int,
        accent: Int,
        primaryText: Int,
        secondaryText: Int,
        isSel: Boolean
    ) {
        if (p.colSpan >= 2 && p.rowSpan >= 2) {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(10))
            }
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val artBox = FrameLayout(this).apply { background = roundBg("#33FFFFFF", dpF(8)) }
            artBox.addView(ImageView(this).apply {
                setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, BentoIcon.MUSIC, primaryText))
            }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            top.addView(artBox, LinearLayout.LayoutParams(dp(34), dp(34)))
            top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            col.addView(top)
            col.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

            col.addView(TextView(this).apply {
                text = "Media Player"
                setTextColor(if (isSel) accent else primaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            col.addView(TextView(this).apply {
                text = "Live art & controls"
                setTextColor(secondaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                maxLines = 1
            })
            // Mini seek bar
            val bar = FrameLayout(this).apply {
                background = roundBg("#44FFFFFF", 999f)
            }
            bar.addView(View(this).apply {
                background = GradientDrawable().apply { setColor(accent); cornerRadius = 999f }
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
            // Compact media (1x1, 2x1, 1x2, 4x1)
            val isHoriz = p.colSpan >= 2 && p.rowSpan == 1
            val inner = LinearLayout(this).apply {
                orientation = if (isHoriz) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(6), dp(8), dp(if (p.colSpan == 1 && p.rowSpan == 1) 14 else 6))
            }
            inner.addView(ImageView(this).apply {
                setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, BentoIcon.MUSIC, if (isSel) accent else primaryText))
            }, LinearLayout.LayoutParams(dp(20), dp(20)).apply {
                if (isHoriz) marginEnd = dp(6)
            })
            if (p.colSpan > 1 || p.rowSpan > 1) {
                inner.addView(TextView(this).apply {
                    text = "Media"
                    setTextColor(primaryText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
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
            background = GradientDrawable().apply {
                setColor(accent)
                cornerRadius = minOf(wPx, hPx) / 2f
            }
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
                    isSel -> accent
                    else -> primaryText
                })
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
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
        isSel: Boolean
    ) {
        val st = p.item.style
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val badgeSz = (if (st != null && st.badgeSizeDp > 0) dp(st.badgeSizeDp) else hPx - dp(20)).coerceIn(dp(26), hPx - dp(8))
            val padStart = ((hPx - badgeSz) / 2).coerceAtLeast(dp(8))
            setPadding(padStart, 0, dp(10), 0)

            val badge = FrameLayout(this@TileEditorActivity).apply {
                background = GradientDrawable().apply { setColor(accent); cornerRadius = 999f }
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
                    setTextColor(if (isSel) accent else primaryText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (st != null && st.titleSizeSp > 0) st.titleSizeSp.toFloat() else 11.5f)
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
                val subText = when (p.item.id.lowercase()) {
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
        accent: Int,
        primaryText: Int,
        isSel: Boolean
    ) {
        val st = p.item.style
        val isSingle = p.colSpan == 1 && p.rowSpan == 1
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            // Leave tiny bottom breathing room on 1x1 so size badge never overlaps icon
            setPadding(dp(6), dp(6), dp(6), dp(if (isSingle) 14 else 8))
        }
        val baseIc = if (st != null && st.iconSizeDp > 0) st.iconSizeDp else if (p.colSpan >= 2 && p.rowSpan >= 2) 28 else 22
        val iconSz = dp(baseIc).coerceAtMost(minOf(wPx, hPx) - dp(24)).coerceAtLeast(dp(12))
        inner.addView(ImageView(this).apply {
            setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, iconForSpec(p.item.id), if (isSel) accent else primaryText).apply {
                cutoutColor = Color.parseColor("#1B252B")
            })
        }, LinearLayout.LayoutParams(iconSz, iconSz))

        val showLabel = if (isSingle) (st?.showLabel ?: -1) == 1 else (st?.showLabel ?: -1) != 0
        if (showLabel) {
            inner.addView(TextView(this).apply {
                text = if (st?.customLabel?.isNotEmpty() == true) st.customLabel else BentoItem.friendlyName(p.item.id)
                setTextColor(if (isSel) accent else primaryText)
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

    // ---- 4-Way Spatial Moving Helpers (▲ ▼ ◀ ▶) ----

    private fun packedForNav(list: List<BentoItem>, idx: Int, cols: Int): com.axionqs.bento.config.PackedBentoGrid? {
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
        val best = above.sortedWith(
            compareByDescending<PackedBentoItem> { it.row + it.rowSpan }
                .thenByDescending { overlapWidth(cur, it) }
                .thenBy { abs((it.col + it.colSpan / 2f) - curCenter) }
        ).first()
        return best.index
    }

    private fun findDownTarget(list: List<BentoItem>, idx: Int, cols: Int): Int? {
        val packed = packedForNav(list, idx, cols) ?: return null
        val cur = packed.placements.firstOrNull { it.index == idx } ?: return null
        val below = packed.placements.filter { it.row > cur.row }
        if (below.isEmpty()) return null
        val curCenter = cur.col + cur.colSpan / 2f
        val best = below.sortedWith(
            compareBy<PackedBentoItem> { it.row }
                .thenByDescending { overlapWidth(cur, it) }
                .thenBy { abs((it.col + it.colSpan / 2f) - curCenter) }
        ).first()
        return best.index
    }

    private fun overlapWidth(a: PackedBentoItem, b: PackedBentoItem): Int {
        val start = maxOf(a.col, b.col)
        val end = minOf(a.col + a.colSpan, b.col + b.colSpan)
        return (end - start).coerceAtLeast(0)
    }

    private fun moveItemTo(fromIndex: Int, targetIndex: Int, insertAfter: Boolean) {
        val list = activeList
        if (fromIndex !in list.indices || targetIndex !in list.indices || fromIndex == targetIndex) return
        val item = list.removeAt(fromIndex)
        val adjustedTarget = if (fromIndex < targetIndex) targetIndex - 1 else targetIndex
        val dest = (if (insertAfter) adjustedTarget + 1 else adjustedTarget).coerceIn(0, list.size)
        list.add(dest, item)
        selectedIndex = dest
        markDirty()
        renderGrid()
        renderInspector()
    }

    private fun showTileStyleDialog(idx: Int) {
        val list = activeList
        if (idx !in list.indices) return
        val item = list[idx]
        val cur = item.style ?: TileStyle()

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

        val pal = config.resolvePalette(this)
        val isSingle = item.colSpan == 1 && item.rowSpan == 1
        val isPillOrCard = !item.isWidget && !isSingle
        val isBigCard = !item.isWidget && item.colSpan >= 2 && item.rowSpan >= 2
        val isHorizPill = !item.isWidget && item.rowSpan == 1 && item.colSpan >= 2

        val dialogRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#10191F"))
                cornerRadius = dpF(24)
                setStroke(dp(1), Color.parseColor("#2A4250"))
            }
            clipToOutline = true
        }

        // ---- 0) COMPACT HEADER BAR ----
        val dlgHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(14), dp(14), dp(8))
            setBackgroundColor(Color.parseColor("#152128"))
        }
        dlgHeader.addView(TextView(this).apply {
            text = "Customize ${BentoItem.friendlyName(item.id)}"
            setTextColor(Color.parseColor("#F2F7FA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        dialogRoot.addView(dlgHeader, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // ---- 1) PINNED LIVE 1:1 PREVIEW STAGE (never scrolls off-screen, strictly compact!) ----
        val previewStage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(10))
            setBackgroundColor(Color.parseColor("#152128"))
        }
        val previewHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        val previewMetaTv = TextView(this).apply {
            setTextColor(Color.parseColor("#9CB8C9"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        previewHeader.addView(previewMetaTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        lateinit var btnOn: Button
        lateinit var btnOff: Button
        lateinit var refreshLivePreview: () -> Unit

        fun syncStateBtns() {
            btnOn.background = roundBg(if (previewActive) "#B7DEFA" else "#1D2C34", 999f)
            btnOn.setTextColor(Color.parseColor(if (previewActive) "#0E1A22" else "#C9D8E0"))
            btnOff.background = roundBg(if (!previewActive) "#B7DEFA" else "#1D2C34", 999f)
            btnOff.setTextColor(Color.parseColor(if (!previewActive) "#0E1A22" else "#C9D8E0"))
        }
        btnOn = makePill("ON", "#B7DEFA", "#0E1A22") {
            previewActive = true; syncStateBtns(); refreshLivePreview()
        }
        btnOff = makePill("OFF", "#1D2C34", "#C9D8E0") {
            previewActive = false; syncStateBtns(); refreshLivePreview()
        }
        if (!item.isMedia && !item.isSlider) {
            previewHeader.addView(btnOn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(26)).apply { marginEnd = dp(4) })
            previewHeader.addView(btnOff, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(26)))
        }
        previewStage.addView(previewHeader)

        // Exact translucent wallpaper backdrop + panel tint composited via LayerDrawable
        // (avoids FrameLayout MATCH_PARENT child expanding to full dialog height!)
        val wallGrad = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            if (pal.isDark) intArrayOf(
                Color.parseColor("#183247"),
                Color.parseColor("#35284A"),
                Color.parseColor("#0F1E28")
            ) else intArrayOf(
                Color.parseColor("#C7DFF5"),
                Color.parseColor("#E8D6F5"),
                Color.parseColor("#C6E6EA")
            )
        ).apply { cornerRadius = dpF(18) }
        val tintLayer = GradientDrawable().apply {
            setColor(QsConfig.applyAlpha(pal.panelBase, pal.panelAlpha))
            cornerRadius = dpF(18)
        }
        val backdropFrame = FrameLayout(this).apply {
            background = android.graphics.drawable.LayerDrawable(arrayOf(wallGrad, tintLayer))
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val previewBox = FrameLayout(this)
        backdropFrame.addView(previewBox, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        previewStage.addView(backdropFrame, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val previewHintTv = TextView(this).apply {
            setTextColor(Color.parseColor("#7D97A6"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(2), dp(6), dp(2), 0)
        }
        previewStage.addView(previewHintTv)
        dialogRoot.addView(previewStage, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        dialogRoot.addView(View(this).apply {
            setBackgroundColor(Color.parseColor("#243740"))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))

        // ---- 2) SCROLLABLE CONTROLS (weight=1f ALWAYS fills remaining space!) ----
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#10191F"))
            isVerticalScrollBarEnabled = true
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(18))
        }
        scroll.addView(box, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        dialogRoot.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        fun addTitle(text: String, dimmed: Boolean = false) {
            box.addView(TextView(this).apply {
                this.text = text
                setTextColor(Color.parseColor(if (dimmed) "#586D79" else "#9CB8C9"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(0, dp(10), 0, dp(4))
            })
        }

        fun addTextField(label: String, initial: String, hint: String, isHex: Boolean, dimmed: Boolean = false): EditText {
            addTitle(label, dimmed)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val swatch = if (isHex) {
                View(this).apply {
                    background = GradientDrawable().apply {
                        setColor(Color.TRANSPARENT)
                        cornerRadius = dpF(8)
                        setStroke(dp(1), Color.parseColor("#3E5663"))
                    }
                }
            } else null
            val statusBadge = if (isHex) {
                TextView(this).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    setPadding(dp(6), 0, 0, 0)
                }
            } else null

            val et = EditText(this).apply {
                setText(initial)
                this.hint = hint
                setHintTextColor(Color.parseColor("#546B78"))
                setTextColor(Color.parseColor(if (dimmed) "#7F94A0" else "#F2F7FA"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                isSingleLine = true
                setPadding(dp(10), dp(7), dp(10), dp(7))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#1A2830"))
                    cornerRadius = dpF(10)
                }
            }
            fun syncSwatch(rawIn: String) {
                val raw = rawIn.trim()
                if (swatch == null || statusBadge == null) return
                if (raw.isEmpty()) {
                    swatch.background = GradientDrawable().apply {
                        setColor(Color.TRANSPARENT)
                        cornerRadius = dpF(8)
                        setStroke(dp(1), Color.parseColor("#3E5663"))
                    }
                    statusBadge.text = "auto"
                    statusBadge.setTextColor(Color.parseColor("#6A8290"))
                } else {
                    val norm = if (raw.startsWith("#")) raw else "#$raw"
                    val parsed = runCatching { Color.parseColor(norm) }.getOrNull()
                    if (parsed != null) {
                        swatch.background = GradientDrawable().apply {
                            setColor(parsed)
                            cornerRadius = dpF(8)
                            setStroke(dp(1), Color.parseColor("#8FB3C7"))
                        }
                        statusBadge.text = "✓"
                        statusBadge.setTextColor(Color.parseColor("#7BE3A5"))
                    } else {
                        swatch.background = GradientDrawable().apply {
                            setColor(Color.parseColor("#4A2328"))
                            cornerRadius = dpF(8)
                            setStroke(dp(1), Color.parseColor("#FF7B7B"))
                        }
                        statusBadge.text = "!"
                        statusBadge.setTextColor(Color.parseColor("#FF9E9E"))
                    }
                }
            }
            syncSwatch(initial)
            if (swatch != null) {
                row.addView(swatch, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(8) })
            }
            row.addView(et, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (statusBadge != null) {
                row.addView(statusBadge)
            }
            box.addView(row)
            et.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    syncSwatch(s?.toString().orEmpty())
                    refreshLivePreview()
                }
            })
            return et
        }

        fun addTriChips(label: String, options: List<Pair<String, Int>>, initial: Int, dimmed: Boolean = false, onPick: (Int) -> Unit) {
            addTitle(label, dimmed)
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val btns = mutableListOf<Button>()
            fun sync(activeVal: Int) {
                options.forEachIndexed { i, (_, v) ->
                    val sel = v == activeVal
                    btns[i].background = roundBg(if (sel) "#B7DEFA" else "#1D2C34", 999f)
                    btns[i].setTextColor(Color.parseColor(if (sel) "#0E1A22" else "#C9D8E0"))
                }
            }
            options.forEachIndexed { i, (lbl, v) ->
                val b = makePill(lbl, if (v == initial) "#B7DEFA" else "#1D2C34", if (v == initial) "#0E1A22" else "#C9D8E0") {
                    onPick(v)
                    sync(v)
                    refreshLivePreview()
                }
                btns.add(b)
                row.addView(b, LinearLayout.LayoutParams(0, dp(30), 1f).apply {
                    if (i > 0) marginStart = dp(5)
                })
            }
            box.addView(row)
        }

        fun addStyleSlider(
            label: String,
            min: Int,
            max: Int,
            initial: Int,
            dimmed: Boolean = false,
            fmt: (Int) -> String,
            onChange: (Int) -> Unit
        ) {
            val tv = TextView(this).apply {
                text = "$label: ${fmt(initial)}"
                setTextColor(Color.parseColor(if (dimmed) "#667B87" else "#DCEBF2"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, dp(10), 0, dp(2))
            }
            box.addView(tv)
            val sb = SeekBar(this).apply {
                this.max = (max - min).coerceAtLeast(1)
                progress = (initial - min).coerceIn(0, this.max)
                alpha = if (dimmed) 0.55f else 1f
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                        val v = min + p
                        tv.text = "$label: ${fmt(v)}"
                        onChange(v)
                        refreshLivePreview()
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
            }
            box.addView(sb)
        }

        val labelField = addTextField(
            if (item.isWidget) "Custom Label (N/A for widget)" else "Custom Label (blank = default)",
            cur.customLabel,
            BentoItem.friendlyName(item.id),
            isHex = false,
            dimmed = item.isWidget
        )

        addTriChips(
            if (item.isWidget) "Label Visibility (N/A for widget)" else "Label Visibility",
            listOf("Global" to -1, "Hide" to 0, "Show" to 1),
            dShowLabel,
            dimmed = item.isWidget
        ) { dShowLabel = it }

        addTriChips(
            if (isHorizPill || isBigCard) "Subtitle Visibility" else "Subtitle Visibility (2×1 / 2×2 only)",
            listOf("Global" to -1, "Hide" to 0, "Show" to 1),
            dShowSub,
            dimmed = !(isHorizPill || isBigCard)
        ) { dShowSub = it }

        if (!editingQqs) {
            addTriChips(
                "Preferred Page",
                listOf("Auto" to -1, "P1" to 0, "P2" to 1, "P3" to 2, "P4" to 3, "P5" to 4),
                dPage
            ) { dPage = it }
        }

        addStyleSlider("Corner Radius", -1, 48, if (cur.radiusDp >= 48) 48 else cur.radiusDp, false, { v ->
            when {
                v < 0 -> "Global"
                v >= 48 -> "Pill / Circle"
                else -> "${v}dp"
            }
        }) { v -> dRadius = if (v < 0) -1 else if (v >= 48) 999 else v }

        addStyleSlider(
            if (item.isMedia || item.isRinger) "Icon Size (N/A for this widget)" else "Icon Size",
            11, 38, if (cur.iconSizeDp < 0) 11 else cur.iconSizeDp,
            dimmed = item.isMedia || item.isRinger,
            fmt = { v -> if (v <= 11) "Global" else "${v}dp" }
        ) { v -> dIconSz = if (v <= 11) -1 else v }

        addStyleSlider(
            if (isPillOrCard) "Badge Size" else "Badge Size (Pills / Cards only)",
            25, 68, if (cur.badgeSizeDp < 0) 25 else cur.badgeSizeDp,
            dimmed = !isPillOrCard,
            fmt = { v -> if (v <= 25) "Global" else "${v}dp" }
        ) { v -> dBadgeSz = if (v <= 25) -1 else v }

        addStyleSlider(
            if (item.isWidget) "Title Text Size (N/A for widget)" else "Title Text Size",
            7, 22, if (cur.titleSizeSp < 0) 7 else cur.titleSizeSp,
            dimmed = item.isWidget,
            fmt = { v -> if (v <= 7) "Global" else "${v}sp" }
        ) { v -> dTitleSp = if (v <= 7) -1 else v }

        addStyleSlider(
            if (isHorizPill || isBigCard) "Subtitle Text Size" else "Subtitle Text Size (2×1 / 2×2 only)",
            7, 18, if (cur.subtitleSizeSp < 0) 7 else cur.subtitleSizeSp,
            dimmed = !(isHorizPill || isBigCard),
            fmt = { v -> if (v <= 7) "Global" else "${v}sp" }
        ) { v -> dSubSp = if (v <= 7) -1 else v }

        addStyleSlider("Background Opacity", -1, 255, cur.bgAlpha, false, { v ->
            if (v < 0) "Global" else "${(v * 100 / 255)}%"
        }) { v -> dBgAlpha = if (v < 0) -1 else v }

        addStyleSlider("Border Width", 0, 4, cur.borderWidthDp, false, { v ->
            if (v <= 0) "None (borderless)" else "${v}dp"
        }) { v -> dBorderW = v }

        val borderHexField = addTextField("Border Color Hex", cur.borderHex, "#FFFFFF (blank = auto)", isHex = true)
        val activeBgField = addTextField("Active Background Hex", cur.activeBgHex, "#B7DEFA (blank = global)", isHex = true)
        val inactiveBgField = addTextField("Inactive Background Hex", cur.inactiveBgHex, "#1A2328 (blank = global)", isHex = true)
        val activeIconField = addTextField("Active Icon/Text Hex", cur.activeIconHex, "#0E1A22 (blank = global)", isHex = true)
        val inactiveIconField = addTextField("Inactive Icon/Text Hex", cur.inactiveIconHex, "#F2F7FA (blank = global)", isHex = true)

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

        // Exact 1:1 dimensions mirroring BentoQsView.kt for the selected tile!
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

        val realW = when {
            isSingle -> rawTileW
            else -> item.colSpan * cellW + (item.colSpan - 1) * gapH
        }
        val realH = when {
            item.isMedia && item.rowSpan >= 2 -> mediaH
            item.isSlider && item.rowSpan >= 2 -> sliderH
            item.rowSpan == 1 && item.colSpan >= 2 -> pillH
            isSingle -> if (config.tileSquareLock) rawTileW else rowUnitH
            else -> item.rowSpan * rowUnitH + (item.rowSpan - 1) * gapV
        }
        val maxAvailW = (refW - dp(84)).coerceAtLeast(dp(180))
        val maxAvailH = dp(138)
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
                1 -> true
                0 -> false
                else -> config.tileShowLabel
            }
            val effShowPillTitle = st.showLabel != 0
            val effShowSubtitle = when (st.showSubtitle) {
                1 -> true
                0 -> false
                else -> config.pillShowSubtitle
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
                    if (pBorderW > 0) foreground = GradientDrawable().apply {
                        setColor(Color.TRANSPARENT)
                        cornerRadius = cornerRadiusPx
                        setStroke(pBorderW, pBorderCol)
                    }
                }
                item.isMedia -> CompactMediaView(this, item.colSpan, item.rowSpan).apply {
                    cornerRadiusPx = dpF(if (st.radiusDp >= 0) st.radiusDp else if (isSingle) config.tileRadius else config.mediaRadius) * fit
                    val baseMedia = if (st.inactiveBgHex.isNotEmpty()) QsConfig.parseColorSafe(st.inactiveBgHex, pal.mediaSurface) else pal.mediaSurface
                    surfaceColor = if (st.bgAlpha >= 0) QsConfig.applyAlpha(baseMedia, st.bgAlpha) else baseMedia
                    this.primaryTextColor = pPrimary
                    updateMedia("Midnight Echoes", "Demo Track", true, null)
                    if (pBorderW > 0) foreground = GradientDrawable().apply {
                        setColor(Color.TRANSPARENT)
                        cornerRadius = cornerRadiusPx
                        setStroke(pBorderW, pBorderCol)
                    }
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
                    if (pBorderW > 0) foreground = GradientDrawable().apply {
                        setColor(Color.TRANSPARENT)
                        cornerRadius = cornerRadiusPx
                        setStroke(pBorderW, pBorderCol)
                    }
                }
                item.isRinger -> RingerSliderView(this).apply {
                    surfaceColor = pInactive
                    activeColor = pActiveBg
                    activeIconColor = pActiveIcon
                    inactiveIconColor = pPrimary
                    cornerRadiusPx = dpF(if (st.radiusDp >= 0) st.radiusDp else config.pillRadius) * fit
                    setModeImmediate(if (previewActive) 2 else 0)
                    if (pBorderW > 0) foreground = GradientDrawable().apply {
                        setColor(Color.TRANSPARENT)
                        cornerRadius = cornerRadiusPx
                        setStroke(pBorderW, pBorderCol)
                    }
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
                        background = GradientDrawable().apply {
                            setColor(bgCol)
                            cornerRadius = r
                            if (pBorderW > 0) setStroke(pBorderW, pBorderCol)
                        }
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
                        background = GradientDrawable().apply {
                            setColor(pInactive)
                            cornerRadius = r
                            if (pBorderW > 0) setStroke(pBorderW, pBorderCol)
                        }
                        val badge = FrameLayout(this@TileEditorActivity).apply {
                            background = GradientDrawable().apply {
                                setColor(badgeBg)
                                cornerRadius = bSz / 2f
                            }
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
                        val mockSub = when (item.id.lowercase()) {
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
                        background = GradientDrawable().apply {
                            setColor(pInactive)
                            cornerRadius = r
                            if (pBorderW > 0) setStroke(pBorderW, pBorderCol)
                        }
                        val badge = FrameLayout(this@TileEditorActivity).apply {
                            background = GradientDrawable().apply {
                                setColor(badgeBg)
                                cornerRadius = bSz / 2f
                            }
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
            previewMetaTv.text = "LIVE 1:1  ·  ${item.colSpan}×${item.rowSpan} (${realWDp}×${realHDp}dp${if (scalePct < 100) " @ $scalePct%" else ""})  ·  $pgTxt"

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
                hints += "⚠ Ignored invalid hex: ${badFields.joinToString(", ")}"
            }
            if (isSingle && !item.isWidget) {
                hints += "Badge & Subtitle only apply on 2×1 / 1×2 / 2×2 tiles"
            } else if (item.isMedia) {
                hints += "Play/Pause button settings live in Glass tab → Media Play/Pause"
            } else if (item.isSlider) {
                hints += "Active/Inactive BG tints slider fill & track"
            }
            if (st.isEmpty && badFields.isEmpty()) {
                hints += "Using global QS defaults — adjust anything below to see live change"
            }
            previewHintTv.text = hints.joinToString("  •  ")
            previewHintTv.setTextColor(Color.parseColor(if (badFields.isNotEmpty()) "#FFAD9E" else "#7D97A6"))
        }

        dialogRoot.addView(View(this).apply {
            setBackgroundColor(Color.parseColor("#243740"))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))

        val dlg = android.app.Dialog(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            setCanceledOnTouchOutside(true)
        }

        // ---- 3) PINNED FOOTER ACTION BAR ----
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(12))
            setBackgroundColor(Color.parseColor("#152128"))
        }
        footer.addView(makePill("Reset Style", "#243740", "#DCEBF2") {
            list[idx] = item.copy(style = null)
            markDirty()
            renderGrid()
            renderInspector()
            dlg.dismiss()
            toast("Reset style for ${BentoItem.friendlyName(item.id)}")
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)))
        footer.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        footer.addView(makePill("Cancel", "#1D2C34", "#9BAEB8") {
            dlg.dismiss()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)).apply { marginEnd = dp(8) })
        footer.addView(makePill("Apply", "#B7DEFA", "#0E1A22") {
            val rawBad = listOf(borderHexField, activeBgField, inactiveBgField, activeIconField, inactiveIconField).any { et ->
                val s = et.text?.toString()?.trim().orEmpty()
                if (s.isEmpty()) false else {
                    val norm = if (s.startsWith("#")) s else "#$s"
                    runCatching { Color.parseColor(norm) }.isFailure
                }
            }
            val newStyle = buildCurrentStyle()
            list[idx] = item.copy(style = if (newStyle.isEmpty) null else newStyle)
            markDirty()
            renderGrid()
            renderInspector()
            dlg.dismiss()
            if (rawBad) toast("Applied (ignored invalid hex value)")
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)))
        dialogRoot.addView(footer, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        refreshLivePreview()

        dlg.setContentView(dialogRoot)
        dlg.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.58f)
            @Suppress("DEPRECATION")
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            val isLand = dm.widthPixels > dm.heightPixels
            val targetW = (dm.widthPixels * if (isLand) 0.86f else 0.94f).roundToInt().coerceAtMost(dp(if (isLand) 680 else 440))
            val targetH = (dm.heightPixels * if (isLand) 0.92f else 0.86f).roundToInt()
            setLayout(targetW, targetH)
        }
        dlg.show()
    }

    private fun renderInspector() {
        inspectorCard.removeAllViews()
        val list = activeList
        if (selectedIndex !in list.indices) {
            inspectorCard.visibility = View.GONE
            return
        }
        inspectorCard.visibility = View.VISIBLE
        val item = list[selectedIndex]
        val maxCols = config.columns.coerceIn(3, 5)

        val upTarget = findUpTarget(list, selectedIndex, maxCols)
        val downTarget = findDownTarget(list, selectedIndex, maxCols)
        val canLeft = selectedIndex > 0
        val canRight = selectedIndex < list.lastIndex

        // Header line: name + current size + Customize + Remove
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val hasStyle = item.style != null && !item.style.isEmpty
        head.addView(TextView(this).apply {
            val dispName = if (item.style?.customLabel?.isNotEmpty() == true) item.style.customLabel else BentoItem.friendlyName(item.id)
            text = "$dispName  •  ${item.colSpan}×${item.rowSpan}" + if (hasStyle) " ★" else ""
            setTextColor(Color.parseColor("#F2F7FA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        head.addView(makePill(
            if (hasStyle) "Customize ★" else "Customize",
            if (hasStyle) "#B7DEFA" else "#243740",
            if (hasStyle) "#0E1A22" else "#DCEBF2"
        ) {
            showTileStyleDialog(selectedIndex)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(6) })

        head.addView(makePill("Remove", "#4A2328", "#FFB4B4") {
            list.removeAt(selectedIndex)
            selectedIndex = -1
            markDirty()
            renderAll()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)))
        inspectorCard.addView(head)

        // Row 1: 4-Way Move Controls (◀ ▲ ▼ ▶)
        val moveRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        moveRow.addView(TextView(this).apply {
            text = "Move:"
            setTextColor(Color.parseColor("#8FA3AD"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, 0, dp(8), 0)
        })

        fun addDirBtn(symbol: String, enabled: Boolean, marginEndDp: Int = 6, action: () -> Unit) {
            val bg = if (enabled) "#243740" else "#1A252B"
            val fg = if (enabled) "#F2F7FA" else "#4C606A"
            moveRow.addView(makePill(symbol, bg, fg) {
                if (enabled) action()
            }, LinearLayout.LayoutParams(0, dp(32), 1f).apply { marginEnd = dp(marginEndDp) })
        }

        addDirBtn("◀", canLeft) {
            val tmp = list[selectedIndex - 1]
            list[selectedIndex - 1] = list[selectedIndex]
            list[selectedIndex] = tmp
            selectedIndex--
            markDirty()
            renderGrid()
            renderInspector()
        }
        addDirBtn("▲", upTarget != null) {
            upTarget?.let { moveItemTo(selectedIndex, it, insertAfter = false) }
        }
        addDirBtn("▼", downTarget != null) {
            downTarget?.let { moveItemTo(selectedIndex, it, insertAfter = true) }
        }
        addDirBtn("▶", canRight, marginEndDp = 0) {
            val tmp = list[selectedIndex + 1]
            list[selectedIndex + 1] = list[selectedIndex]
            list[selectedIndex] = tmp
            selectedIndex++
            markDirty()
            renderGrid()
            renderInspector()
        }
        inspectorCard.addView(moveRow)

        // Row 2: Direct size chips (1x1, 2x1, 1x2, 2x2, 4x1, 4x2) + W-/W+/H-/H+
        val sizeScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val sizeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        BentoItem.allowedSizesFor(item).forEach { (cs, rs) ->
            val clampedCs = cs.coerceAtMost(maxCols)
            val isCur = item.colSpan == clampedCs && item.rowSpan == rs
            sizeRow.addView(makePill(
                "${clampedCs}×$rs",
                if (isCur) "#B7DEFA" else "#203038",
                if (isCur) "#0E1A22" else "#DCEBF2"
            ) {
                if (!isCur) {
                    list[selectedIndex] = item.copy(colSpan = clampedCs, rowSpan = rs)
                    markDirty()
                    renderGrid()
                    renderInspector()
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(6) })
        }

        listOf(
            "W−" to { list[selectedIndex] = item.copy(colSpan = (item.colSpan - 1).coerceAtLeast(1)) },
            "W+" to { list[selectedIndex] = item.copy(colSpan = (item.colSpan + 1).coerceAtMost(maxCols)) },
            "H−" to { list[selectedIndex] = item.copy(rowSpan = (item.rowSpan - 1).coerceAtLeast(1)) },
            "H+" to { list[selectedIndex] = item.copy(rowSpan = (item.rowSpan + 1).coerceAtMost(2)) }
        ).forEach { (lbl, action) ->
            sizeRow.addView(makePill(lbl, "#2A3E48", "#B7DEFA") {
                val before = list[selectedIndex]
                action()
                if (list[selectedIndex] != before) markDirty()
                renderGrid()
                renderInspector()
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(5) })
        }

        sizeScroll.addView(sizeRow)
        inspectorCard.addView(sizeScroll)

        // Row 3: 2x2 Sub-Slot Split Helpers (strictly duplicate-free!)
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
                text = "Split 2×2:"
                setTextColor(Color.parseColor("#8FA3AD"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(0, 0, dp(8), 0)
            })
            splitRow.addView(makePill("2× Pills (2×1)", "#1D323C", "#B7DEFA") {
                val picks = pickUnusedBatch(
                    preferred = listOf("wifi", "bt"),
                    fallbacks = listOf("cell", "hotspot", "flashlight", "dnd", "rotation", "dark", "sound", "location"),
                    cs = 2, rs = 1
                )
                if (picks.size == 2) splitSelectedSlot(picks)
                else toast("Not enough unused tiles left — remove some first")
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)).apply { marginEnd = dp(6) })

            splitRow.addView(makePill("2× Sliders (1×2)", "#1D323C", "#B7DEFA") {
                val picks = pickUnusedBatch(
                    preferred = listOf(BentoItem.ID_VOLUME, BentoItem.ID_BRIGHTNESS),
                    fallbacks = listOf("wifi", "bt", "cell", "hotspot", "flashlight", "dnd", "rotation", "dark", "sound"),
                    cs = 1, rs = 2
                )
                if (picks.size == 2) splitSelectedSlot(picks)
                else toast("Not enough unused tiles left — remove some first")
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)).apply { marginEnd = dp(6) })

            splitRow.addView(makePill("4× Icons (1×1)", "#1D323C", "#B7DEFA") {
                val picks = pickUnusedBatch(
                    preferred = emptyList(),
                    fallbacks = listOf("flashlight", "airplane", "rotation", "dnd", "hotspot", "battery", "dark", "location", "sound", "cast", "night"),
                    cs = 1, rs = 1, count = 4
                )
                if (picks.size == 4) splitSelectedSlot(picks)
                else toast("Not enough unused tiles left — remove some first")
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)))

            splitScroll.addView(splitRow)
            inspectorCard.addView(splitScroll)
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
            if (usedKeys.add(key)) {
                result.add(BentoItem(cand, cs, rs))
            }
        }
        return result
    }

    private fun splitSelectedSlot(replacements: List<BentoItem>) {
        if (selectedIndex !in activeList.indices) return
        val idx = selectedIndex
        activeList.removeAt(idx)
        activeList.addAll(idx, replacements)
        selectedIndex = idx
        markDirty()
        renderAll()
    }

    private fun renderCatalog() {
        catalogContainer.removeAllViews()
        val presentKeys = activeList.map { BentoItem.canonicalKey(it.id) }.toSet()

        catalogGroups.forEach { (groupName, groupItems) ->
            if (groupItems.isEmpty()) return@forEach
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundBg("#131D22", dpF(20))
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            card.addView(TextView(this).apply {
                text = groupName
                setTextColor(Color.parseColor("#F2F7FA"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(0, 0, 0, dp(10))
            })

            var i = 0
            while (i < groupItems.size) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 0, 0, dp(10))
                }
                for (c in 0 until 4) {
                    val item = groupItems.getOrNull(i + c)
                    val cell = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                    }
                    if (item != null) {
                        val added = presentKeys.contains(BentoItem.canonicalKey(item.id))
                        val iconBox = FrameLayout(this).apply {
                            val box = FrameLayout(this@TileEditorActivity).apply {
                                background = roundBg(if (added) "#172025" else "#202D34", 999f)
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
                            val iv = ImageView(this@TileEditorActivity).apply {
                                setImageDrawable(BentoIconDrawable.forContext(
                                    this@TileEditorActivity, bi,
                                    Color.parseColor(if (added) "#566872" else "#F2F7FA")
                                ).apply {
                                    cutoutColor = Color.parseColor(if (added) "#172025" else "#202D34")
                                })
                            }
                            box.addView(iv, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
                            addView(box, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))

                            if (!added) {
                                val plus = TextView(this@TileEditorActivity).apply {
                                    text = "+"
                                    setTextColor(Color.parseColor("#0E1A22"))
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                                    gravity = Gravity.CENTER
                                    background = roundBg("#B7DEFA", 999f)
                                }
                                addView(plus, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.TOP or Gravity.END))
                            }
                            setOnClickListener {
                                if (!added) {
                                    activeList.add(item)
                                    selectedIndex = activeList.lastIndex
                                    markDirty()
                                    renderAll()
                                    toast("Added ${BentoItem.friendlyName(item.id)} (${item.colSpan}×${item.rowSpan})")
                                } else {
                                    val existingIdx = activeList.indexOfFirst {
                                        BentoItem.canonicalKey(it.id) == BentoItem.canonicalKey(item.id)
                                    }
                                    if (existingIdx >= 0) {
                                        selectedIndex = existingIdx
                                        renderGrid()
                                        renderInspector()
                                        toast("Selected ${BentoItem.friendlyName(item.id)} above")
                                    }
                                }
                            }
                        }
                        cell.addView(iconBox, LinearLayout.LayoutParams(dp(64), dp(60)))
                        cell.addView(TextView(this).apply {
                            text = BentoItem.friendlyName(item.id)
                            setTextColor(Color.parseColor(if (added) "#5F727C" else "#E2ECF1"))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                            gravity = Gravity.CENTER
                            setPadding(dp(2), dp(4), dp(2), 0)
                        })
                    }
                    row.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                }
                card.addView(row)
                i += 4
            }

            catalogContainer.addView(card, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) })
        }
    }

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
        toast("Layout saved & applied live!")
        return true
    }

    private fun readSystemTileSpecs(): List<String> {
        val raw = runCatching {
            Settings.Secure.getString(contentResolver, "sysui_qs_tiles")
        }.getOrNull().orEmpty()
        return raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    private fun makePill(label: String, bgHex: String, textHex: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.parseColor(textHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(12), 0, dp(12), 0)
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            background = roundBg(bgHex, 999f)
            setOnClickListener { onClick() }
        }

    private fun roundBg(hex: String, radiusPx: Float) = GradientDrawable().apply {
        setColor(Color.parseColor(hex))
        cornerRadius = radiusPx
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
