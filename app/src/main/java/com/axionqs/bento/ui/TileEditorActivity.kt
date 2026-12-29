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
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.axionqs.bento.config.BentoGridPacker
import com.axionqs.bento.config.BentoItem
import com.axionqs.bento.config.ConfigStore
import com.axionqs.bento.config.PackedBentoItem
import com.axionqs.bento.config.QsConfig
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Custom iPhone Control Center / PixelOS-style Bento Tile Editor.
 * Supports:
 *  - Independent layouts for Full QS (2-Swipe) and Short QS (1-Swipe)
 *  - True 1:1 WYSIWYG block previews (Media art+bar, capsule Sliders, split Pills, Circles)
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
        renderGrid()
        renderInspector()
        renderCatalog()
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

        val packed = BentoGridPacker.pack(activeList, cols)
        val totalH = if (packed.totalRows > 0) {
            packed.totalRows * cellH + (packed.totalRows - 1) * gap
        } else dp(80)

        gridCanvas.layoutParams = FrameLayout.LayoutParams(innerW, totalH)

        val accent = resolveAccentInt()
        val activeIcon = QsConfig.parseColorSafe(config.activeIconColor, Color.parseColor("#0E1A22"))
        val primaryText = Color.parseColor("#F2F7FA")
        val secondaryText = Color.parseColor("#9CB1BC")
        val trackColor = QsConfig.parseColorSafe(config.sliderTrackColor, Color.parseColor("#10171B"))

        packed.placements.forEach { p ->
            val wPx = p.colSpan * cellW + (p.colSpan - 1) * gap
            val hPx = p.rowSpan * cellH + (p.rowSpan - 1) * gap
            val left = p.col * (cellW + gap)
            val top = p.row * (cellH + gap)
            val isSel = p.index == selectedIndex

            val radius = when {
                p.item.isMedia && p.colSpan >= 2 && p.rowSpan >= 2 -> dpF(22)
                p.colSpan >= 2 && p.rowSpan >= 2 -> dpF(22)
                else -> minOf(wPx, hPx) / 2f
            }.coerceAtMost(minOf(wPx, hPx) / 2f)

            val card = FrameLayout(this).apply {
                background = GradientDrawable().apply {
                    setColor(
                        when {
                            p.item.isSlider -> trackColor
                            p.item.isMedia -> Color.parseColor("#22343D")
                            p.item.id.lowercase() in setOf("wifi", "internet", "bt", "bluetooth") -> Color.parseColor("#1B2830")
                            else -> Color.parseColor("#1B252B")
                        }
                    )
                    cornerRadius = radius
                    if (isSel) setStroke(dp(2), accent)
                }
                setOnClickListener {
                    selectedIndex = if (selectedIndex == p.index) -1 else p.index
                    renderGrid()
                    renderInspector()
                }
            }

            when {
                p.item.isMedia -> populateEditorMedia(card, p, wPx, hPx, accent, primaryText, secondaryText, isSel)
                p.item.isSlider -> populateEditorSlider(card, p, wPx, hPx, accent, activeIcon, primaryText, isSel)
                p.item.isRinger -> {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(6), dp(6), dp(6), dp(6))
                    }
                    listOf(BentoIcon.SILENT, BentoIcon.VIBRATE, BentoIcon.SOUND).forEachIndexed { idx, bi ->
                        val slot = FrameLayout(this).apply {
                            if (idx == 2) background = GradientDrawable().apply { setColor(accent); cornerRadius = 999f }
                        }
                        slot.addView(ImageView(this).apply {
                            setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, bi, if (idx == 2) activeIcon else primaryText))
                        }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
                        row.addView(slot, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
                    }
                    card.addView(row, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                }
                p.item.isAutoBrightness || p.item.isVolumeMute -> {
                    val icon = if (p.item.isAutoBrightness) BentoIcon.AUTO_BRIGHTNESS else BentoIcon.VOLUME_MUTE
                    card.addView(ImageView(this).apply {
                        setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, icon, if (isSel) accent else primaryText))
                    }, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER).apply { bottomMargin = dp(6) })
                }
                p.rowSpan == 1 && p.colSpan >= 2 -> populateEditorPill(card, p, hPx, accent, activeIcon, primaryText, secondaryText, isSel)
                else -> populateEditorTile(card, p, wPx, hPx, accent, primaryText, isSel)
            }

            // Crisp size badge positioned cleanly away from center icon
            val badgeBg = if (isSel) accent else Color.parseColor("#88081116")
            val badgeTxtColor = if (isSel) activeIcon else Color.parseColor("#D5E7F1")
            val badgeGravity = if (p.colSpan == 1 && p.rowSpan == 1) {
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            } else {
                Gravity.TOP or Gravity.END
            }
            val sizeBadge = TextView(this).apply {
                text = "${p.colSpan}×${p.rowSpan}"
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
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val badgeSz = (hPx - dp(20)).coerceIn(dp(30), dp(44))
            val padStart = ((hPx - badgeSz) / 2).coerceAtLeast(dp(8))
            setPadding(padStart, 0, dp(10), 0)

            val badge = FrameLayout(this@TileEditorActivity).apply {
                background = GradientDrawable().apply { setColor(accent); cornerRadius = 999f }
            }
            badge.addView(ImageView(this@TileEditorActivity).apply {
                setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, iconForSpec(p.item.id), activeIcon).apply {
                    cutoutColor = accent
                })
            }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            addView(badge, LinearLayout.LayoutParams(badgeSz, badgeSz))

            val col = LinearLayout(this@TileEditorActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), 0, 0, 0)
            }
            col.addView(TextView(this@TileEditorActivity).apply {
                text = BentoItem.friendlyName(p.item.id)
                setTextColor(if (isSel) accent else primaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            val subText = when (p.item.id.lowercase()) {
                "wifi" -> "Wi-Fi popup"
                "bt", "bluetooth" -> "Devices popup"
                else -> "Tap to toggle"
            }
            col.addView(TextView(this@TileEditorActivity).apply {
                text = subText
                setTextColor(secondaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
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
        val isSingle = p.colSpan == 1 && p.rowSpan == 1
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            // Leave tiny bottom breathing room on 1x1 so size badge never overlaps icon
            setPadding(dp(6), dp(6), dp(6), dp(if (isSingle) 14 else 8))
        }
        val iconSz = dp(if (p.colSpan >= 2 && p.rowSpan >= 2) 28 else 22).coerceAtMost(minOf(wPx, hPx) - dp(24))
        inner.addView(ImageView(this).apply {
            setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, iconForSpec(p.item.id), if (isSel) accent else primaryText).apply {
                cutoutColor = Color.parseColor("#1B252B")
            })
        }, LinearLayout.LayoutParams(iconSz, iconSz))

        if (!isSingle) {
            inner.addView(TextView(this).apply {
                text = BentoItem.friendlyName(p.item.id)
                setTextColor(if (isSel) accent else primaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (p.colSpan >= 2) 12f else 10f)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(6), dp(4), 0)
            })
        }
        card.addView(inner, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    // ---- 4-Way Spatial Moving Helpers (▲ ▼ ◀ ▶) ----

    private fun findUpTarget(list: List<BentoItem>, idx: Int, cols: Int): Int? {
        val packed = BentoGridPacker.pack(list, cols)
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
        val packed = BentoGridPacker.pack(list, cols)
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

        // Header line: name + current size + Remove
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        head.addView(TextView(this).apply {
            text = "${BentoItem.friendlyName(item.id)}  •  ${item.colSpan}×${item.rowSpan}"
            setTextColor(Color.parseColor("#F2F7FA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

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
