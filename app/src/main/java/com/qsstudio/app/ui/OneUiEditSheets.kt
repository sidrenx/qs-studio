package com.qsstudio.app.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.qsstudio.app.config.OneUiSemanticColors
import com.qsstudio.app.config.QsConfig
import com.qsstudio.app.config.TileStyle
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

/**
 * Pure-Framework One UI 9 / 9.5 In-Shade Edit Sheets:
 * 1) showTileStyleSheet()    — Per-tile label, colors, icon size, and corner shape with live ON/OFF preview
 * 2) showPanelSettingsSheet() — Live in-shade One UI 9/9.5 layout, surface, active style, and 1-Swipe settings
 */
object OneUiEditSheets {

    private var activeRef: WeakReference<Dialog>? = null

    fun dismissActive() {
        runCatching { activeRef?.get()?.dismiss() }
        activeRef = null
    }

    private fun overlayFill(isDark: Boolean, layoutStyle: Int, surfaceMode: Int): Int {
        val base = OneUiSemanticColors.cardFill(isDark, surfaceMode, layoutStyle)
        val minA = when (surfaceMode) {
            2 -> if (isDark) 248 else 254
            1 -> if (isDark) 232 else 246
            else -> if (isDark) 222 else 244
        }
        return Color.argb(maxOf(Color.alpha(base), minA), Color.red(base), Color.green(base), Color.blue(base))
    }

    private fun showSheetDialog(
        context: Context,
        isDark: Boolean,
        allowIme: Boolean,
        contentBuilder: (dismiss: () -> Unit) -> View
    ): Dialog? {
        dismissActive()
        val d = context.resources.displayMetrics.density
        val candidates = intArrayOf(2009, 2020, 2008, 2038)

        for (winType in candidates) {
            val dialog = Dialog(context, android.R.style.Theme_Translucent_NoTitleBar).apply {
                requestWindowFeature(Window.FEATURE_NO_TITLE)
                setCanceledOnTouchOutside(true)
            }
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setWindowAnimations(0)
                setGravity(Gravity.BOTTOM)
                setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(if (isDark) 0.44f else 0.24f)
                if (allowIme) {
                    clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
                    setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching {
                        addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                        attributes = attributes.apply {
                            blurBehindRadius = (46f * d).roundToInt().coerceIn(30, 84)
                        }
                    }
                }
            }

            val outer = FrameLayout(context).apply {
                setPadding((12f * d).roundToInt(), (10f * d).roundToInt(), (12f * d).roundToInt(), (14f * d).roundToInt())
            }
            val sheet = contentBuilder { runCatching { dialog.dismiss() } }
            outer.addView(sheet, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))

            dialog.setOnDismissListener {
                if (activeRef?.get() === dialog) activeRef = null
            }

            val ok = runCatching {
                dialog.setContentView(outer)
                dialog.window?.setType(winType)
                dialog.show()
                true
            }.getOrDefault(false)

            if (ok) {
                activeRef = WeakReference(dialog)
                sheet.alpha = 0f
                sheet.translationY = 26f * d
                sheet.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(230L)
                    .setInterpolator(BentoMotion.emphasizedDecel)
                    .start()
                return dialog
            }
        }
        return null
    }

    // =========================================================================
    // 1. PER-TILE CUSTOMIZATION SHEET
    // =========================================================================
    fun showTileStyleSheet(
        context: Context,
        spec: String,
        defaultLabel: String,
        nativeIcon: Drawable?,
        initialStyle: TileStyle?,
        config: QsConfig,
        isDark: Boolean,
        accentColor: Int,
        isCompactTopQs: Boolean,
        onApply: (TileStyle?) -> Unit
    ) {
        val dm = context.resources.displayMetrics
        val d = dm.density
        fun dp(v: Float): Int = (v * d).roundToInt()
        fun dpF(v: Float): Float = v * d

        val primary = OneUiSemanticColors.primaryText(isDark)
        val secondary = OneUiSemanticColors.secondaryText(isDark)
        val cardFill = overlayFill(isDark, config.oneUiLayoutStyle, config.oneUiSurfaceMode)
        val optMode = OneUiSemanticColors.opticalMode(config.oneUiLayoutStyle, config.oneUiSurfaceMode)

        var curLabel = initialStyle?.customLabel.orEmpty()
        var curShowLabel = initialStyle?.showLabel ?: -1
        var curRadius = initialStyle?.radiusDp ?: -1
        var curIconSize = initialStyle?.iconSizeDp ?: -1
        var curActiveBg = initialStyle?.activeBgHex.orEmpty()
        var curInactiveBg = initialStyle?.inactiveBgHex.orEmpty()
        var previewOn = true

        val activeSwatches = listOf(
            "Default" to "",
            "Blue" to "#2B7FFF",
            "White" to "#FFFFFF",
            "Indigo" to "#5C6CFF",
            "Mint" to "#12B886",
            "Violet" to "#845EF7",
            "Coral" to "#FF5A5F",
            "Amber" to "#F59F00",
            "Obsidian" to "#181C22"
        )
        val inactiveSwatches = listOf(
            "Default" to "",
            "Smoke" to "#26303D",
            "Pearl" to "#E6ECF5",
            "Navy" to "#18263C",
            "Charcoal" to "#22252A",
            "Slate" to "#363B44",
            "Warm" to "#362E2B"
        )
        val shapeOptions = listOf(
            "Auto" to -1,
            "Circle" to 999,
            "Squircle" to 16,
            "Rounded" to 12,
            "Square" to 5
        )
        val iconSizeOptions = listOf(
            "Auto" to -1,
            "16dp" to 16,
            "20dp" to 20,
            "24dp" to 24,
            "28dp" to 28
        )

        showSheetDialog(context, isDark, allowIme = true) { dismiss ->
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = OneUiGlassDrawable(cardFill, dpF(28f), d, isDark, optMode, isCircle = false)
                setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
                isClickable = true
                applyIosShadow(this, 18f, if (isDark) 82 else 38)
            }

            // Header: Title + Reset pill
            val hdr = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2f), 0, dp(2f), dp(10f))
            }
            val titleCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            titleCol.addView(TextView(context).apply {
                text = "Customize tile"
                setTextColor(primary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            })
            titleCol.addView(TextView(context).apply {
                text = defaultLabel
                setTextColor(secondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
            })
            hdr.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            val resetPill = TextView(context).apply {
                text = "Reset"
                setTextColor(secondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                includeFontPadding = false
                setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
                background = GradientDrawable().apply {
                    setColor(OneUiSemanticColors.inactiveTileFill(isDark))
                    cornerRadius = 999f
                }
                BentoMotion.attachOneUiSpringPress(this)
            }
            hdr.addView(resetPill)
            root.addView(hdr)

            // Live 1:1 Interactive Preview Banner (tap to flip ON / OFF state)
            val previewBanner = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    setColor(if (isDark) Color.argb(72, 12, 16, 24) else Color.argb(96, 218, 226, 238))
                    cornerRadius = dpF(20f)
                }
                setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            }
            val prevTileBg = GradientDrawable()
            val prevIconDr = BentoIconDrawable.forContext(context, iconForSpec(spec), primary)
            val prevNative = nativeIcon?.constantState?.newDrawable()?.mutate()
            val prevIconView = ImageView(context).apply { setImageDrawable(prevNative ?: prevIconDr) }
            val prevCircleSz = dp(52f)
            val prevTileBox = FrameLayout(context).apply {
                background = prevTileBg
                addView(prevIconView, FrameLayout.LayoutParams(dp(23f), dp(23f), Gravity.CENTER))
            }
            val prevTileWrap = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                addView(prevTileBox, LinearLayout.LayoutParams(prevCircleSz, prevCircleSz))
            }
            val prevLblTv = TextView(context).apply {
                setTextColor(primary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.6f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setPadding(0, dp(4f), 0, 0)
            }
            prevTileWrap.addView(prevLblTv)

            val prevMetaCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14f), 0, dp(8f), 0)
            }
            val prevStateTv = TextView(context).apply {
                setTextColor(primary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }
            prevMetaCol.addView(prevStateTv)
            prevMetaCol.addView(TextView(context).apply {
                text = "Tap preview to toggle ON / OFF"
                setTextColor(secondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f)
                setPadding(0, dp(2f), 0, 0)
            })
            previewBanner.addView(prevTileWrap)
            previewBanner.addView(prevMetaCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            BentoMotion.attachOneUiSpringPress(previewBanner, pressedScale = 0.97f)
            root.addView(previewBanner, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            })

            fun syncPreview() {
                if (curRadius in 0..998) {
                    prevTileBg.shape = GradientDrawable.RECTANGLE
                    prevTileBg.cornerRadius = dpF(curRadius.toFloat()).coerceAtMost(prevCircleSz * 0.5f)
                } else {
                    prevTileBg.shape = GradientDrawable.OVAL
                }
                val actVis = OneUiSemanticColors.resolveActiveVisual(spec, accentColor, config.oneUiActiveStyle, isDark)
                val activeFill = if (curActiveBg.isNotEmpty()) QsConfig.parseColorSafe(curActiveBg, actVis.fill) else actVis.fill
                val activeInk = if (curActiveBg.isNotEmpty()) {
                    if (QsConfig.isLightColor(activeFill)) Color.parseColor("#12161E") else Color.WHITE
                } else actVis.icon
                val offFill = if (curInactiveBg.isNotEmpty()) {
                    QsConfig.parseColorSafe(curInactiveBg, OneUiSemanticColors.inactiveTileFill(isDark))
                } else {
                    OneUiSemanticColors.inactiveTileFill(isDark)
                }
                val offInk = if (curInactiveBg.isNotEmpty()) {
                    if (QsConfig.isLightColor(offFill)) Color.parseColor("#161B22") else Color.WHITE
                } else {
                    OneUiSemanticColors.inactiveIcon(isDark)
                }
                val bgCol = if (previewOn) activeFill else offFill
                val ink = if (previewOn) activeInk else offInk
                prevTileBg.setColor(bgCol)
                val stW = if (previewOn && curActiveBg.isEmpty() && actVis.stroke != Color.TRANSPARENT) dp(1.8f).coerceAtLeast(2) else 0
                prevTileBg.setStroke(stW, if (previewOn) actVis.stroke else Color.TRANSPARENT)

                val icSz = if (curIconSize > 0) dp(curIconSize.toFloat()).coerceIn(dp(14f), prevCircleSz - dp(10f)) else dp(23f)
                val lp = prevIconView.layoutParams
                if (lp != null && (lp.width != icSz || lp.height != icSz)) {
                    lp.width = icSz
                    lp.height = icSz
                    prevIconView.layoutParams = lp
                }
                if (prevNative != null) {
                    prevNative.setTintMode(android.graphics.PorterDuff.Mode.SRC_IN)
                    prevNative.setTint(ink)
                    prevIconView.invalidate()
                } else {
                    prevIconDr.iconTint = ink
                    prevIconDr.invalidateSelf()
                }
                val showLbl = if (isCompactTopQs) false else when (curShowLabel) {
                    1 -> true
                    0 -> false
                    else -> config.tileShowLabel
                }
                prevLblTv.visibility = if (showLbl) View.VISIBLE else View.GONE
                prevLblTv.text = curLabel.ifBlank { defaultLabel }
                prevStateTv.text = if (previewOn) "Preview · Active (ON)" else "Preview · Inactive (OFF)"
            }

            previewBanner.setOnClickListener {
                previewOn = !previewOn
                if (config.sliderHaptics) BentoMotion.performHaptic(previewBanner, BentoMotion.HapticKind.TICK)
                syncPreview()
            }

            // Scrollable customization controls
            val maxBodyH = (dm.heightPixels * 0.44f).roundToInt().coerceAtLeast(dp(220f))
            val scroll = ScrollView(context).apply {
                isVerticalScrollBarEnabled = false
            }
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            scroll.addView(col)

            fun addSectionTitle(text: String) {
                col.addView(TextView(context).apply {
                    this.text = text
                    setTextColor(secondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setPadding(dp(2f), dp(10f), 0, dp(6f))
                })
            }

            // Custom label input (hidden on icon-only 1-Swipe unless user wants to rename edit label)
            addSectionTitle("Custom label")
            val labelPill = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    setColor(OneUiSemanticColors.inactiveTileFill(isDark))
                    cornerRadius = dpF(16f)
                }
                setPadding(dp(12f), dp(2f), dp(8f), dp(2f))
            }
            val labelEt = EditText(context).apply {
                setText(curLabel)
                hint = defaultLabel
                setHintTextColor(secondary)
                setTextColor(primary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                background = null
                isSingleLine = true
                imeOptions = EditorInfo.IME_ACTION_DONE
                setPadding(0, dp(8f), 0, dp(8f))
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                        curLabel = s?.toString()?.trim().orEmpty()
                        syncPreview()
                    }
                    override fun afterTextChanged(s: Editable?) {}
                })
            }
            labelPill.addView(labelEt, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            labelPill.addView(TextView(context).apply {
                text = "✕"
                setTextColor(secondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(dp(8f), dp(6f), dp(6f), dp(6f))
                setOnClickListener { labelEt.setText("") }
            })
            col.addView(labelPill)

            // Helper for segmented pills
            fun addChipPicker(
                title: String,
                options: List<Pair<String, Int>>,
                getCur: () -> Int,
                onPick: (Int) -> Unit
            ): () -> Unit {
                addSectionTitle(title)
                val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                val views = mutableListOf<Pair<Int, TextView>>()
                fun sync() {
                    val cur = getCur()
                    views.forEach { (v, tv) ->
                        val sel = v == cur
                        tv.setTextColor(if (sel) Color.WHITE else primary)
                        tv.typeface = Typeface.create("sans-serif-medium", if (sel) Typeface.BOLD else Typeface.NORMAL)
                        tv.background = GradientDrawable().apply {
                            setColor(if (sel) accentColor else OneUiSemanticColors.inactiveTileFill(isDark))
                            cornerRadius = 999f
                        }
                    }
                }
                options.forEachIndexed { idx, (lbl, value) ->
                    val tv = TextView(context).apply {
                        text = lbl
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f)
                        gravity = Gravity.CENTER
                        maxLines = 1
                        includeFontPadding = false
                        setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
                        BentoMotion.attachOneUiSpringPress(this)
                        setOnClickListener {
                            if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                            onPick(value)
                            sync()
                            syncPreview()
                        }
                    }
                    views.add(value to tv)
                    row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx > 0) marginStart = dp(5f)
                    })
                }
                sync()
                col.addView(row)
                return { sync() }
            }

            // Helper for horizontal color swatches
            fun addColorSwatches(
                title: String,
                swatches: List<Pair<String, String>>,
                getCur: () -> String,
                onPick: (String) -> Unit
            ): () -> Unit {
                addSectionTitle(title)
                val hs = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val items = mutableListOf<Triple<String, View, GradientDrawable>>()
                fun sync() {
                    val cur = getCur()
                    items.forEach { (hex, _, bg) ->
                        val sel = hex.equals(cur, ignoreCase = true)
                        bg.setStroke(
                            if (sel) dp(2.4f).coerceAtLeast(3) else dp(1f).coerceAtLeast(1),
                            if (sel) accentColor else OneUiSemanticColors.antiBleedStroke(isDark)
                        )
                    }
                }
                swatches.forEachIndexed { idx, (name, hex) ->
                    val chip = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        BentoMotion.attachOneUiSpringPress(this)
                        setOnClickListener {
                            if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                            onPick(hex)
                            sync()
                            syncPreview()
                        }
                    }
                    val dotBg = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (hex.isEmpty()) OneUiSemanticColors.inactiveTileFill(isDark) else QsConfig.parseColorSafe(hex, accentColor))
                    }
                    val dot = FrameLayout(context).apply {
                        background = dotBg
                        if (hex.isEmpty()) {
                            addView(TextView(context).apply {
                                text = "A"
                                setTextColor(primary)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                                gravity = Gravity.CENTER
                            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
                        }
                    }
                    chip.addView(dot, LinearLayout.LayoutParams(dp(32f), dp(32f)))
                    chip.addView(TextView(context).apply {
                        text = name
                        setTextColor(secondary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.6f)
                        setPadding(0, dp(3f), 0, 0)
                    })
                    items.add(Triple(hex, dot, dotBg))
                    row.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        if (idx > 0) marginStart = dp(10f)
                    })
                }
                sync()
                hs.addView(row)
                col.addView(hs)
                return { sync() }
            }

            val syncShowLbl = if (!isCompactTopQs) {
                addChipPicker("Tile label visibility", listOf("Auto" to -1, "Show" to 1, "Hide" to 0), { curShowLabel }) { curShowLabel = it }
            } else { {} }
            val syncShape = addChipPicker("Corner shape", shapeOptions, { curRadius }) { curRadius = it }
            val syncIconSz = addChipPicker("Icon size", iconSizeOptions, { curIconSize }) { curIconSize = it }
            val syncActiveCol = addColorSwatches("Active (ON) fill", activeSwatches, { curActiveBg }) {
                curActiveBg = it
                previewOn = true
            }
            val syncInactiveCol = addColorSwatches("Inactive (OFF) surface", inactiveSwatches, { curInactiveBg }) {
                curInactiveBg = it
                previewOn = false
            }

            resetPill.setOnClickListener {
                curLabel = ""
                curShowLabel = -1
                curRadius = -1
                curIconSize = -1
                curActiveBg = ""
                curInactiveBg = ""
                labelEt.setText("")
                syncShowLbl()
                syncShape()
                syncIconSz()
                syncActiveCol()
                syncInactiveCol()
                syncPreview()
                if (config.sliderHaptics) BentoMotion.performHaptic(resetPill, BentoMotion.HapticKind.TOGGLE_ON)
            }

            root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, maxBodyH))

            // Footer: Cancel + Apply
            val footer = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(12f), 0, 0)
            }
            val cancelBtn = TextView(context).apply {
                text = "Cancel"
                setTextColor(primary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(OneUiSemanticColors.inactiveTileFill(isDark))
                    cornerRadius = 999f
                }
                BentoMotion.attachOneUiSpringPress(this)
                setOnClickListener { dismiss() }
            }
            val applyBtn = TextView(context).apply {
                text = "Apply"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(accentColor)
                    cornerRadius = 999f
                }
                BentoMotion.attachOneUiSpringPress(this)
                setOnClickListener {
                    val result = TileStyle(
                        customLabel = curLabel,
                        showLabel = curShowLabel,
                        radiusDp = curRadius,
                        iconSizeDp = curIconSize,
                        activeBgHex = curActiveBg,
                        inactiveBgHex = curInactiveBg
                    )
                    if (config.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TOGGLE_ON)
                    onApply(if (result.isEmpty) null else result)
                    dismiss()
                }
            }
            footer.addView(cancelBtn, LinearLayout.LayoutParams(0, dp(44f), 1f).apply { marginEnd = dp(8f) })
            footer.addView(applyBtn, LinearLayout.LayoutParams(0, dp(44f), 1.25f))
            root.addView(footer)

            syncPreview()
            root
        }
    }

    // =========================================================================
    // 2. IN-SHADE PANEL SETTINGS SHEET (One UI 9 / 9.5 Quick Panel Settings)
    // =========================================================================
    fun showPanelSettingsSheet(
        context: Context,
        initialConfig: QsConfig,
        isDark: Boolean,
        accentColor: Int,
        onConfigLiveUpdate: (QsConfig) -> Unit
    ) {
        val dm = context.resources.displayMetrics
        val d = dm.density
        fun dp(v: Float): Int = (v * d).roundToInt()
        fun dpF(v: Float): Float = v * d

        val primary = OneUiSemanticColors.primaryText(isDark)
        val secondary = OneUiSemanticColors.secondaryText(isDark)
        var cfg = initialConfig

        showSheetDialog(context, isDark, allowIme = false) { dismiss ->
            val cardFill = overlayFill(isDark, cfg.oneUiLayoutStyle, cfg.oneUiSurfaceMode)
            val optMode = OneUiSemanticColors.opticalMode(cfg.oneUiLayoutStyle, cfg.oneUiSurfaceMode)

            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = OneUiGlassDrawable(cardFill, dpF(28f), d, isDark, optMode, isCircle = false)
                setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
                isClickable = true
                applyIosShadow(this, 18f, if (isDark) 82 else 38)
            }

            // Header
            val hdr = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2f), 0, dp(2f), dp(10f))
            }
            val titleCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            titleCol.addView(TextView(context).apply {
                text = "Panel settings"
                setTextColor(primary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            })
            titleCol.addView(TextView(context).apply {
                text = "Live preview · tap Done in editor to save"
                setTextColor(secondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f)
            })
            hdr.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val closeBtn = TextView(context).apply {
                text = "Done"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                includeFontPadding = false
                setPadding(dp(14f), dp(7f), dp(14f), dp(7f))
                background = GradientDrawable().apply {
                    setColor(accentColor)
                    cornerRadius = 999f
                }
                BentoMotion.attachOneUiSpringPress(this)
                setOnClickListener { dismiss() }
            }
            hdr.addView(closeBtn)
            root.addView(hdr)

            val maxBodyH = (dm.heightPixels * 0.56f).roundToInt().coerceAtLeast(dp(260f))
            val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false }
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            scroll.addView(col)

            fun emit(next: QsConfig) {
                cfg = next
                onConfigLiveUpdate(next)
            }

            fun addSegmented(label: String, options: List<String>, getIdx: () -> Int, onSelect: (Int) -> Unit) {
                col.addView(TextView(context).apply {
                    text = label
                    setTextColor(secondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setPadding(dp(2f), dp(10f), 0, dp(6f))
                })
                val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                val btns = mutableListOf<TextView>()
                fun sync() {
                    val active = getIdx()
                    btns.forEachIndexed { idx, tv ->
                        val sel = idx == active
                        tv.setTextColor(if (sel) Color.WHITE else primary)
                        tv.typeface = Typeface.create("sans-serif-medium", if (sel) Typeface.BOLD else Typeface.NORMAL)
                        tv.background = GradientDrawable().apply {
                            setColor(if (sel) accentColor else OneUiSemanticColors.inactiveTileFill(isDark))
                            cornerRadius = 999f
                        }
                    }
                }
                options.forEachIndexed { idx, opt ->
                    val tv = TextView(context).apply {
                        text = opt
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f)
                        gravity = Gravity.CENTER
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        includeFontPadding = false
                        setPadding(dp(6f), dp(8f), dp(6f), dp(8f))
                        BentoMotion.attachOneUiSpringPress(this)
                        setOnClickListener {
                            if (cfg.sliderHaptics) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                            onSelect(idx)
                            sync()
                        }
                    }
                    btns.add(tv)
                    row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx > 0) marginStart = dp(5f)
                    })
                }
                sync()
                col.addView(row)
            }

            fun addSwitchRow(title: String, subtitle: String, getVal: () -> Boolean, onToggle: (Boolean) -> Unit) {
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(2f), dp(10f), dp(2f), dp(10f))
                }
                val tCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                tCol.addView(TextView(context).apply {
                    text = title
                    setTextColor(primary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.8f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                })
                tCol.addView(TextView(context).apply {
                    text = subtitle
                    setTextColor(secondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                val sw = SheetPillSwitch(context, accentColor, isDark).apply {
                    setChecked(getVal(), animate = false)
                }
                val toggleAction = {
                    val next = !getVal()
                    onToggle(next)
                    sw.setChecked(next, animate = true)
                    if (cfg.sliderHaptics) BentoMotion.performHaptic(row, BentoMotion.HapticKind.TOGGLE_ON)
                }
                row.setOnClickListener { toggleAction() }
                sw.setOnClickListener { toggleAction() }
                row.addView(tCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10f) })
                row.addView(sw, LinearLayout.LayoutParams(dp(46f), dp(26f)))
                col.addView(row)
            }

            addSegmented("One UI layout", listOf("7 / 8.5", "One UI 9.0", "One UI 9.5"), { cfg.oneUiLayoutStyle }) { idx ->
                emit(cfg.copy(oneUiLayoutStyle = idx))
            }
            addSegmented("Active tile style", listOf("White Glass", "Color Fill", "Glow Ring"), { cfg.oneUiActiveStyle }) { idx ->
                emit(cfg.copy(oneUiActiveStyle = idx))
            }
            addSegmented("Card surface", listOf("Airy Glass", "Frosted", "Solid"), { cfg.oneUiSurfaceMode }) { idx ->
                emit(cfg.copy(oneUiSurfaceMode = idx))
            }

            // Card roundness slider (18..36 dp)
            val radHdr = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2f), dp(12f), dp(2f), dp(4f))
            }
            radHdr.addView(TextView(context).apply {
                text = "Card roundness"
                setTextColor(secondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val radValTv = TextView(context).apply {
                text = "${cfg.oneUiCardRadius}dp"
                setTextColor(primary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                fontFeatureSettings = "tnum"
            }
            radHdr.addView(radValTv)
            col.addView(radHdr)
            val radSeek = SeekBar(context).apply {
                max = 18
                progress = (cfg.oneUiCardRadius - 18).coerceIn(0, 18)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                        val v = 18 + p
                        radValTv.text = "${v}dp"
                        if (fromUser) emit(cfg.copy(oneUiCardRadius = v))
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
            }
            col.addView(radSeek, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

            addSegmented("1-Swipe style", listOf("Classic Cards", "One UI 9"), { cfg.oneUiCompactStyle }) { idx ->
                emit(cfg.copy(oneUiCompactStyle = idx))
            }
            addSegmented("1-Swipe toggle tray", listOf("Floating (9.0)", "Glass Tray (9.5)"), { if (cfg.oneUiCompactGlassTray) 1 else 0 }) { idx ->
                emit(cfg.copy(oneUiCompactGlassTray = idx == 1))
            }
            addSegmented("1-Swipe brightness companion", listOf("Auto", "Dark mode", "None"), { cfg.oneUiCompactBrightCompanion }) { idx ->
                emit(cfg.copy(oneUiCompactBrightCompanion = idx))
            }

            addSwitchRow("Show toggle labels", "Display tile names beneath dock circles", { cfg.tileShowLabel }) { on ->
                emit(cfg.copy(tileShowLabel = on))
            }
            addSwitchRow("Show slider percentage", "Numeric % readout on Brightness & Volume", { cfg.oneUiShowSliderPercent }) { on ->
                emit(cfg.copy(oneUiShowSliderPercent = on))
            }
            addSwitchRow("Accent slider bar", "Tint progress bar with accent color instead of white", { cfg.oneUiAccentSliders }) { on ->
                emit(cfg.copy(oneUiAccentSliders = on))
            }
            addSwitchRow("1-Swipe brightness bar", "Show brightness control on single swipe", { cfg.oneUiCompactShowBrightness }) { on ->
                emit(cfg.copy(oneUiCompactShowBrightness = on))
            }
            addSwitchRow("1-Swipe utility pills", "Show Device control & Media output on single swipe", { cfg.oneUiCompactShowUtility }) { on ->
                emit(cfg.copy(oneUiCompactShowUtility = on))
            }

            root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, maxBodyH))
            root
        }
    }

    private class SheetPillSwitch(
        context: Context,
        private val activeColor: Int,
        private val isDark: Boolean
    ) : View(context) {
        private val d = context.resources.displayMetrics.density
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val rect = android.graphics.RectF()
        private var checked = false
        private var frac = 0f
        private var anim: android.animation.ValueAnimator? = null

        fun setChecked(v: Boolean, animate: Boolean) {
            checked = v
            anim?.cancel()
            val target = if (v) 1f else 0f
            if (animate) {
                val start = frac
                anim = android.animation.ValueAnimator.ofFloat(start, target).apply {
                    duration = 180L
                    interpolator = android.view.animation.DecelerateInterpolator(1.5f)
                    addUpdateListener { frac = it.animatedValue as Float; invalidate() }
                    start()
                }
            } else {
                frac = target
                invalidate()
            }
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val off = if (isDark) Color.argb(92, 255, 255, 255) else Color.argb(72, 24, 28, 36)
            val a = (Color.alpha(off) + (Color.alpha(activeColor) - Color.alpha(off)) * frac).roundToInt()
            val r = (Color.red(off) + (Color.red(activeColor) - Color.red(off)) * frac).roundToInt()
            val g = (Color.green(off) + (Color.green(activeColor) - Color.green(off)) * frac).roundToInt()
            val b = (Color.blue(off) + (Color.blue(activeColor) - Color.blue(off)) * frac).roundToInt()
            trackPaint.color = Color.argb(a, r, g, b)
            rect.set(0f, 0f, w, h)
            canvas.drawRoundRect(rect, h * 0.5f, h * 0.5f, trackPaint)
            val pad = 3f * d
            val thumbR = (h * 0.5f - pad).coerceAtLeast(4f)
            val cx = pad + thumbR + (w - 2f * (pad + thumbR)) * frac
            canvas.drawCircle(cx, h * 0.5f, thumbR, thumbPaint)
        }

        override fun onDetachedFromWindow() {
            anim?.cancel()
            super.onDetachedFromWindow()
        }
    }
}
