package com.axionqs.bento.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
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
import com.axionqs.bento.config.QsConfig
import kotlin.math.roundToInt

/**
 * Custom iPhone Control Center / PixelOS-style Bento Tile Editor.
 * Supports:
 *  - Independent layouts for Full QS (2-Swipe) and Short QS (1-Swipe)
 *  - Resizing any widget/tile across 1x1, 2x1, 1x2, 2x2 (plus 4x1 & 4x2 for Media/Sliders)
 *  - Step-by-step Width-/+ and Height-/+ scaling buttons
 *  - 2x2 quick split helpers: Replace any 2x2 slot with 2x(2x1), 2x(1x2), or 4x(1x1)
 *  - Reorder (Left/Right) & Remove + Categorized '+' Add Catalog
 */
class TileEditorActivity : Activity() {

    private lateinit var config: QsConfig
    private var editingQqs = false
    private val fullItems = mutableListOf<BentoItem>()
    private val qqsItems = mutableListOf<BentoItem>()
    private var selectedIndex: Int = -1

    private lateinit var gridCanvas: FrameLayout
    private lateinit var gridWrapper: FrameLayout
    private lateinit var inspectorCard: LinearLayout
    private lateinit var catalogContainer: LinearLayout
    private lateinit var tabFullBtn: Button
    private lateinit var tabQqsBtn: Button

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
        val mergedCustom = (systemCustom + knownCustom).distinctBy { it.id }

        listOf(
            "Widgets (Media & Sliders)" to listOf(
                BentoItem(BentoItem.ID_MEDIA, 2, 2),
                BentoItem(BentoItem.ID_VOLUME, 1, 2),
                BentoItem(BentoItem.ID_BRIGHTNESS, 1, 2)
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
        fullItems.addAll(config.resolvedFullLayout(systemSpecs))
        qqsItems.addAll(config.resolvedQqsLayout())

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0C1418"))
        }

        // Top Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(14), dp(8))
        }
        val backBtn = FrameLayout(this).apply {
            background = roundBg("#162229", 999f)
            setOnClickListener { finish() }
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
            text = "Tap a block to resize, split, or move"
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
                    renderAll()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(6) })

        topBar.addView(makePill("Save", "#B7DEFA", "#0E1A22") {
            saveAndApply()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)))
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
        updateTabs()
        renderAll()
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

    private fun renderGrid() {
        gridCanvas.removeAllViews()
        val cols = config.columns.coerceIn(3, 5)
        val screenW = resources.displayMetrics.widthPixels
        val innerW = (screenW - dp(14 * 2 + 12 * 2)).coerceAtLeast(dp(220))
        val gap = dp(8)
        val cellW = ((innerW - gap * (cols - 1)) / cols.toFloat()).roundToInt()
        val cellH = (cellW * 0.86f).roundToInt().coerceAtLeast(dp(54))

        val packed = BentoGridPacker.pack(activeList, cols)
        val totalH = if (packed.totalRows > 0) {
            packed.totalRows * cellH + (packed.totalRows - 1) * gap
        } else dp(80)

        gridCanvas.layoutParams = FrameLayout.LayoutParams(innerW, totalH)

        val accent = Color.parseColor(if (config.useMonetAccent) "#B7DEFA" else config.accentColor)
        val primaryText = Color.parseColor("#F2F7FA")

        packed.placements.forEach { p ->
            val wPx = p.colSpan * cellW + (p.colSpan - 1) * gap
            val hPx = p.rowSpan * cellH + (p.rowSpan - 1) * gap
            val left = p.col * (cellW + gap)
            val top = p.row * (cellH + gap)
            val isSel = p.index == selectedIndex

            val radius = dpF(if (p.colSpan >= 2 && p.rowSpan >= 2) 20 else 999).coerceAtMost(minOf(wPx, hPx) / 2f)
            val card = FrameLayout(this).apply {
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(when {
                        p.item.isMedia -> "#22343D"
                        p.item.isSlider -> "#1C2F39"
                        else -> "#1B252B"
                    }))
                    cornerRadius = radius
                    if (isSel) {
                        setStroke(dp(2), accent)
                    }
                }
                setOnClickListener {
                    selectedIndex = if (selectedIndex == p.index) -1 else p.index
                    renderGrid()
                    renderInspector()
                }
            }

            // Icon + label inside block
            val icon = when {
                p.item.isMedia -> BentoIcon.MUSIC
                p.item.isVolume -> BentoIcon.VOLUME
                p.item.isBrightness -> BentoIcon.BRIGHTNESS
                else -> iconForSpec(p.item.id)
            }
            val inner = LinearLayout(this).apply {
                orientation = if (p.rowSpan == 1 && p.colSpan >= 2) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                val pad = dp(8)
                setPadding(pad, pad, pad, pad)
            }
            val iconSize = dp(if (p.colSpan >= 2 && p.rowSpan >= 2) 26 else 20)
            val iv = ImageView(this).apply {
                setImageDrawable(BentoIconDrawable.forContext(this@TileEditorActivity, icon, if (isSel) accent else primaryText))
            }
            inner.addView(iv, LinearLayout.LayoutParams(iconSize, iconSize).apply {
                if (p.rowSpan == 1 && p.colSpan >= 2) marginEnd = dp(8)
            })

            if (p.colSpan > 1 || p.rowSpan > 1) {
                inner.addView(TextView(this).apply {
                    text = BentoItem.friendlyName(p.item.id)
                    setTextColor(primaryText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (p.colSpan >= 2 && p.rowSpan >= 2) 12f else 10.5f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    setPadding(0, if (p.rowSpan == 1 && p.colSpan >= 2) 0 else dp(4), 0, 0)
                })
            }
            card.addView(inner, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

            // Tiny size badge (e.g. "2×2") on top-right or bottom-center
            card.addView(TextView(this).apply {
                text = "${p.colSpan}×${p.rowSpan}"
                setTextColor(if (isSel) Color.parseColor("#0E1A22") else Color.parseColor("#B7DEFA"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
                setPadding(dp(5), dp(1), dp(5), dp(1))
                background = roundBg(if (isSel) "#B7DEFA" else "#55000000", 999f)
            }, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = dp(4) })

            // iPhone-style right-edge resize dot indicator on selected tile
            if (isSel) {
                val dot = View(this).apply {
                    background = roundBg("#B7DEFA", 999f)
                }
                card.addView(dot, FrameLayout.LayoutParams(dp(10), dp(10), Gravity.END or Gravity.CENTER_VERTICAL).apply {
                    rightMargin = dp(3)
                })
            }

            gridCanvas.addView(card, FrameLayout.LayoutParams(wPx, hPx).apply {
                leftMargin = left
                topMargin = top
            })
        }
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

        // Header line: name + current size + Move Left / Move Right / Remove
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

        head.addView(makePill("◀", "#243740", "#F2F7FA") {
            if (selectedIndex > 0) {
                val tmp = list[selectedIndex - 1]
                list[selectedIndex - 1] = list[selectedIndex]
                list[selectedIndex] = tmp
                selectedIndex--
                renderGrid()
                renderInspector()
            }
        }, LinearLayout.LayoutParams(dp(42), dp(30)).apply { marginEnd = dp(4) })

        head.addView(makePill("▶", "#243740", "#F2F7FA") {
            if (selectedIndex < list.lastIndex) {
                val tmp = list[selectedIndex + 1]
                list[selectedIndex + 1] = list[selectedIndex]
                list[selectedIndex] = tmp
                selectedIndex++
                renderGrid()
                renderInspector()
            }
        }, LinearLayout.LayoutParams(dp(42), dp(30)).apply { marginEnd = dp(6) })

        head.addView(makePill("Remove", "#4A2328", "#FFB4B4") {
            list.removeAt(selectedIndex)
            selectedIndex = -1
            renderAll()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)))
        inspectorCard.addView(head)

        // Row 1: Direct size chips (1x1, 2x1, 1x2, 2x2, 4x1, 4x2) + W-/W+/H-/H+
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
                list[selectedIndex] = item.copy(colSpan = clampedCs, rowSpan = rs)
                renderGrid()
                renderInspector()
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(6) })
        }

        // Manual scaling steppers (iPhone-style grow/shrink)
        listOf(
            "W−" to { list[selectedIndex] = item.copy(colSpan = (item.colSpan - 1).coerceAtLeast(1)) },
            "W+" to { list[selectedIndex] = item.copy(colSpan = (item.colSpan + 1).coerceAtMost(maxCols)) },
            "H−" to { list[selectedIndex] = item.copy(rowSpan = (item.rowSpan - 1).coerceAtLeast(1)) },
            "H+" to { list[selectedIndex] = item.copy(rowSpan = (item.rowSpan + 1).coerceAtMost(2)) }
        ).forEach { (lbl, action) ->
            sizeRow.addView(makePill(lbl, "#2A3E48", "#B7DEFA") {
                action()
                renderGrid()
                renderInspector()
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(5) })
        }

        sizeScroll.addView(sizeRow)
        inspectorCard.addView(sizeScroll)

        // Row 2: 2x2 Sub-Slot Split Helpers (iPhone-style swap 2x2 -> 2x(2x1), 2x(1x2), or 4x(1x1)!)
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
                splitSelectedSlot(listOf(
                    pickUnusedOr("wifi", 2, 1),
                    pickUnusedOr("bt", 2, 1)
                ))
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)).apply { marginEnd = dp(6) })

            splitRow.addView(makePill("2× Sliders (1×2)", "#1D323C", "#B7DEFA") {
                splitSelectedSlot(listOf(
                    pickUnusedOr(BentoItem.ID_VOLUME, 1, 2),
                    pickUnusedOr(BentoItem.ID_BRIGHTNESS, 1, 2)
                ))
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)).apply { marginEnd = dp(6) })

            splitRow.addView(makePill("4× Icons (1×1)", "#1D323C", "#B7DEFA") {
                val picks = listOf("flashlight", "airplane", "rotation", "dnd", "hotspot", "battery", "dark", "location")
                    .filterNot { id -> list.any { it.id == id } }
                    .take(4)
                    .map { BentoItem(it, 1, 1) }
                if (picks.size == 4) splitSelectedSlot(picks)
                else toast("Not enough unused tiles left — remove some first")
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)))

            splitScroll.addView(splitRow)
            inspectorCard.addView(splitScroll)
        }
    }

    private fun pickUnusedOr(preferred: String, cs: Int, rs: Int): BentoItem {
        if (activeList.none { it.id == preferred }) return BentoItem(preferred, cs, rs)
        val fallback = listOf("wifi", "bt", "cell", "hotspot", "flashlight", "dnd", "rotation", "dark")
            .firstOrNull { cand -> activeList.none { it.id == cand } } ?: preferred
        return BentoItem(fallback, cs, rs)
    }

    private fun splitSelectedSlot(replacements: List<BentoItem>) {
        if (selectedIndex !in activeList.indices) return
        val idx = selectedIndex
        activeList.removeAt(idx)
        activeList.addAll(idx, replacements)
        selectedIndex = idx
        renderAll()
    }

    private fun renderCatalog() {
        catalogContainer.removeAllViews()
        val present = activeList.map { it.id }.toSet()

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

            // 4-column catalog grid (just like PixelOS Edit tiles!)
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
                        val added = present.contains(item.id)
                        val iconBox = FrameLayout(this).apply {
                            val box = FrameLayout(this@TileEditorActivity).apply {
                                background = roundBg(if (added) "#172025" else "#202D34", 999f)
                            }
                            val bi = when {
                                item.isMedia -> BentoIcon.MUSIC
                                item.isVolume -> BentoIcon.VOLUME
                                item.isBrightness -> BentoIcon.BRIGHTNESS
                                else -> iconForSpec(item.id)
                            }
                            val iv = ImageView(this@TileEditorActivity).apply {
                                setImageDrawable(BentoIconDrawable.forContext(
                                    this@TileEditorActivity, bi,
                                    Color.parseColor(if (added) "#566872" else "#F2F7FA")
                                ))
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
                                    renderAll()
                                    toast("Added ${BentoItem.friendlyName(item.id)} (${item.colSpan}×${item.rowSpan})")
                                } else {
                                    toast("Already in layout — tap it above to resize")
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

    private fun saveAndApply() {
        val updated = config.copy(
            qsLayoutJson = BentoItem.encodeList(fullItems),
            qqsLayoutJson = BentoItem.encodeList(qqsItems)
        )
        config = updated
        ConfigStore.saveConfig(this, updated, notifySystemUi = true)
        toast("Layout saved & applied live!")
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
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
