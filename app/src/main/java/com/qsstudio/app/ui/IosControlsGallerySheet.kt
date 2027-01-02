package com.qsstudio.app.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.qsstudio.app.config.BentoItem
import com.qsstudio.app.config.IosControlSpec
import com.qsstudio.app.config.IosSemanticColors
import com.qsstudio.app.config.ThemePresets
import com.qsstudio.app.hook.SystemUiBridge
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

/**
 * Authentic iOS 26 Controls Gallery Bottom Sheet:
 * - Opens from "+ Add a Control" or top-left '+' in iOS Edit Mode
 * - Categorized pills (All, Widgets, Connectivity, Display, Utilities, Custom)
 * - Frosted Light/Dark Liquid Glass surface with live "Added" state & SF-style previews
 */
object IosControlsGallerySheet {

    private var activeRef: WeakReference<Dialog>? = null

    fun dismissActive() {
        runCatching { activeRef?.get()?.dismiss() }
        activeRef = null
    }

    private data class Entry(
        val item: BentoItem,
        val label: String,
        val category: String
    )

    fun show(
        context: Context,
        bridge: SystemUiBridge,
        availableSpecs: List<String>,
        usedKeys: Set<String>,
        isDark: Boolean,
        tinted: Boolean,
        hapticsEnabled: Boolean,
        onAddControl: (BentoItem) -> Unit
    ): Dialog? {
        dismissActive()
        val dm = context.resources.displayMetrics
        val d = dm.density
        fun dp(v: Float): Int = (v * d).roundToInt()
        fun dpF(v: Float): Float = v * d

        val tokens = ThemePresets.Ios26
        val primaryCol = if (isDark) Color.WHITE else IosSemanticColors.darkInk()
        val secondaryCol = if (isDark) Color.argb(170, 235, 235, 245) else Color.argb(166, 28, 28, 30)
        val tileFill = IosSemanticColors.inactiveTileFill(isDark, tinted)
        val activeUsed = usedKeys.toMutableSet()

        fun categoryFor(item: BentoItem): String {
            val id = item.id.lowercase()
            return when {
                item.isWidget -> "Widgets"
                id.startsWith("custom(") -> "Custom"
                id in setOf("wifi", "internet", "bt", "bluetooth", "cell", "hotspot", "airplane", "quickshare", "saver", "nfc") -> "Connectivity"
                id in setOf("dark", "night", "reduce_brightness", "rotation", "cast", "auto_brightness", "screenrecord") -> "Display"
                else -> "Utilities"
            }
        }

        val catalog = mutableListOf<Entry>()
        val seen = HashSet<String>()
        val builtins = listOf(
            BentoItem(BentoItem.ID_CONNECTIVITY, 2, 2) to "Connectivity",
            BentoItem(BentoItem.ID_MEDIA, 2, 2) to "Now Playing",
            BentoItem(BentoItem.ID_BRIGHTNESS, 1, 2) to "Brightness",
            BentoItem(BentoItem.ID_VOLUME, 1, 2) to "Volume",
            BentoItem("dnd", 2, 1) to "Focus",
            BentoItem("flashlight", 1, 1) to "Flashlight",
            BentoItem("rotation", 1, 1) to "Rotation Lock",
            BentoItem("cast", 1, 1) to "Screen Mirroring",
            BentoItem("dark", 1, 1) to "Dark Mode",
            BentoItem("night", 1, 1) to "Night Shift",
            BentoItem("battery", 1, 1) to "Low Power",
            BentoItem("alarm", 1, 1) to "Alarm",
            BentoItem("screenrecord", 1, 1) to "Screen Record",
            BentoItem("cameratoggle", 1, 1) to "Camera",
            BentoItem("mictoggle", 1, 1) to "Microphone",
            BentoItem("location", 1, 1) to "Location",
            BentoItem("sound", 1, 1) to "Silent / Sound",
            BentoItem("wifi", 1, 1) to "Wi-Fi",
            BentoItem("bt", 1, 1) to "Bluetooth",
            BentoItem("cell", 1, 1) to "Cellular Data",
            BentoItem("hotspot", 1, 1) to "Hotspot",
            BentoItem("airplane", 1, 1) to "Airplane Mode",
            BentoItem("reduce_brightness", 1, 1) to "Extra Dim",
            BentoItem("qr_code_scanner", 1, 1) to "Code Scanner",
            BentoItem("wallet", 1, 1) to "Wallet",
            BentoItem("controls", 1, 1) to "Home",
            BentoItem("sync", 1, 1) to "Auto-Sync",
            BentoItem("nfc", 1, 1) to "NFC"
        )
        builtins.forEach { (item, lbl) ->
            val k = BentoItem.canonicalKey(item.id)
            if (seen.add(k)) catalog.add(Entry(item, lbl, categoryFor(item)))
        }
        (availableSpecs + com.qsstudio.app.hook.SystemUiRegistry.tiles.keys.sorted()).forEach { spec ->
            val clean = spec.trim()
            if (clean.isNotEmpty() && seen.add(BentoItem.canonicalKey(clean))) {
                val item = BentoItem(clean, 1, 1)
                catalog.add(Entry(item, BentoItem.friendlyName(clean), categoryFor(item)))
            }
        }

        val candidates = intArrayOf(2009, 2020, 2008, 2038)
        for (winType in candidates) {
            val dialog = Dialog(context, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen).apply {
                requestWindowFeature(Window.FEATURE_NO_TITLE)
                setCanceledOnTouchOutside(true)
            }
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(if (isDark) 0.45f else 0.24f)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching {
                        addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                        attributes = attributes.apply {
                            blurBehindRadius = (72f * d).roundToInt().coerceIn(48, 120)
                        }
                    }
                }
            }

            val rootOverlay = FrameLayout(context).apply {
                setBackgroundColor(if (isDark) Color.argb(102, 0, 0, 0) else Color.argb(66, 232, 237, 244))
                alpha = 0f
                isClickable = true
                isFocusable = true
            }

            val sheetH = (dm.heightPixels * 0.76f).roundToInt()
            val sheet = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = IosGlassDrawable(
                    fillColor = IosSemanticColors.expandedCardFill(isDark),
                    radiusPx = dpF(36f),
                    smoothing = 0.6f,
                    tokens = tokens,
                    density = d,
                    isDark = isDark
                )
                setPadding(dp(18f), dp(10f), dp(18f), dp(18f))
                isClickable = true
                translationY = sheetH.toFloat()
            }

            var dismissing = false
            val dismissWithAnim: () -> Unit = {
                if (!dismissing) {
                    dismissing = true
                    sheet.animate()
                        .translationY(sheetH.toFloat())
                        .setDuration(220L)
                        .setInterpolator(DecelerateInterpolator(1.5f))
                        .withEndAction { runCatching { dialog.dismiss() } }
                        .start()
                    rootOverlay.animate().alpha(0f).setDuration(200L).start()
                }
            }
            rootOverlay.setOnClickListener { dismissWithAnim() }

            val grabber = View(context).apply {
                background = GradientDrawable().apply {
                    setColor(if (isDark) Color.argb(95, 255, 255, 255) else Color.argb(72, 28, 28, 30))
                    cornerRadius = 999f
                }
            }
            sheet.addView(grabber, LinearLayout.LayoutParams(dp(40f), dp(4.5f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(12f)
            })

            val header = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            header.addView(TextView(context).apply {
                text = "Controls Gallery"
                setTextColor(primaryCol)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

            val doneBtn = TextView(context).apply {
                text = "Done"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(dp(14f), dp(7f), dp(14f), dp(7f))
                background = GradientDrawable().apply {
                    setColor(IosControlSpec.COLOR_BLUE)
                    cornerRadius = 999f
                }
                setOnClickListener { dismissWithAnim() }
            }
            header.addView(doneBtn)
            sheet.addView(header, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            val categories = listOf("All", "Widgets", "Connectivity", "Display", "Utilities", "Custom")
            var activeCat = "All"
            val chipRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            val chipScroll = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(chipRow)
            }
            sheet.addView(chipScroll, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12f)
                bottomMargin = dp(10f)
            })

            val listHost = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val listScroll = ScrollView(context).apply {
                isVerticalScrollBarEnabled = false
                addView(listHost, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }
            sheet.addView(listScroll, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

            fun rebuildGrid() {
                chipRow.removeAllViews()
                categories.forEach { cat ->
                    val sel = cat == activeCat
                    val chip = TextView(context).apply {
                        text = cat
                        setTextColor(if (sel) Color.WHITE else secondaryCol)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                        typeface = Typeface.create("sans-serif-medium", if (sel) Typeface.BOLD else Typeface.NORMAL)
                        setPadding(dp(13f), dp(6f), dp(13f), dp(6f))
                        background = GradientDrawable().apply {
                            setColor(if (sel) IosControlSpec.COLOR_BLUE else tileFill)
                            cornerRadius = 999f
                        }
                        setOnClickListener {
                            if (activeCat != cat) {
                                activeCat = cat
                                if (hapticsEnabled) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.selection)
                                rebuildGrid()
                            }
                        }
                    }
                    chipRow.addView(chip, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(7f)
                    })
                }

                listHost.removeAllViews()
                val filtered = if (activeCat == "All") catalog else catalog.filter { it.category == activeCat }
                if (filtered.isEmpty()) {
                    listHost.addView(TextView(context).apply {
                        text = "No controls in this category"
                        setTextColor(secondaryCol)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        gravity = Gravity.CENTER
                        setPadding(0, dp(24f), 0, dp(24f))
                    })
                    return
                }

                var i = 0
                while (i < filtered.size) {
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, dp(4f), 0, dp(10f))
                    }
                    for (c in 0 until 4) {
                        val entry = filtered.getOrNull(i + c)
                        val cell = LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER_HORIZONTAL
                            setPadding(dp(3f), dp(2f), dp(3f), dp(2f))
                        }
                        if (entry != null) {
                            val key = BentoItem.canonicalKey(entry.item.id)
                            val already = key in activeUsed
                            val iconBox = FrameLayout(context)
                            val circleR = if (entry.item.colSpan >= 2 || entry.item.rowSpan >= 2) dpF(16f) else dpF(27f)
                            val g = IosGlassDrawable(tileFill, circleR, 0.6f, tokens, d, isDark = isDark)
                            val circle = FrameLayout(context).apply {
                                background = g
                                alpha = if (already) 0.50f else 1f
                                val ic = iconForSpec(entry.item.id)
                                val nativeIc = if (entry.item.id.startsWith("custom(", true)) {
                                    bridge.readCustomTileIcon(entry.item.id)?.apply {
                                        setTintMode(android.graphics.PorterDuff.Mode.SRC_IN)
                                        setTint(primaryCol)
                                    }
                                } else null
                                addView(
                                    ImageView(context).apply {
                                        setImageDrawable(
                                            nativeIc ?: BentoIconDrawable.forContext(context, ic, primaryCol, iosStyle = true)
                                        )
                                    },
                                    FrameLayout.LayoutParams(dp(23f), dp(23f), Gravity.CENTER)
                                )
                            }
                            iconBox.addView(circle, FrameLayout.LayoutParams(dp(54f), dp(54f), Gravity.CENTER))

                            val badge = TextView(context).apply {
                                text = if (already) "✓" else "+"
                                setTextColor(Color.WHITE)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                                typeface = Typeface.DEFAULT_BOLD
                                gravity = Gravity.CENTER
                                includeFontPadding = false
                                background = GradientDrawable().apply {
                                    shape = GradientDrawable.OVAL
                                    setColor(if (already) IosControlSpec.COLOR_GREEN else IosControlSpec.COLOR_BLUE)
                                }
                            }
                            iconBox.addView(badge, FrameLayout.LayoutParams(dp(18f), dp(18f), Gravity.TOP or Gravity.END))
                            cell.addView(iconBox, LinearLayout.LayoutParams(dp(60f), dp(58f)))

                            cell.addView(TextView(context).apply {
                                text = entry.label
                                setTextColor(primaryCol)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                                maxLines = 2
                                ellipsize = TextUtils.TruncateAt.END
                                gravity = Gravity.CENTER
                                setPadding(dp(2f), dp(4f), dp(2f), 0)
                            })

                            if (!already) {
                                BentoMotion.attachIosPress(cell, 1.07f, { hapticsEnabled }, onDownHaptic = null) { p ->
                                    g.setPressedHighlight(p)
                                }
                                cell.setOnClickListener {
                                    activeUsed.add(key)
                                    if (hapticsEnabled) BentoMotion.performIosHaptic(cell, BentoMotion.IosHapticKind.light)
                                    onAddControl(entry.item)
                                    rebuildGrid()
                                }
                            }
                        }
                        row.addView(cell, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                    }
                    listHost.addView(row)
                    i += 4
                }
            }

            rebuildGrid()

            var dragY0 = 0f
            header.setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { dragY0 = ev.rawY; false }
                    MotionEvent.ACTION_MOVE -> {
                        val dy = (ev.rawY - dragY0).coerceAtLeast(0f)
                        sheet.translationY = dy
                        false
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (sheet.translationY > dp(65f)) dismissWithAnim()
                        else sheet.animate().translationY(0f).setDuration(180L).start()
                        false
                    }
                    else -> false
                }
            }

            rootOverlay.addView(
                sheet,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    sheetH,
                    Gravity.BOTTOM
                ).apply {
                    leftMargin = dp(8f)
                    rightMargin = dp(8f)
                    bottomMargin = dp(8f)
                }
            )

            dialog.setOnDismissListener {
                if (activeRef?.get() === dialog) activeRef = null
            }

            val ok = runCatching {
                dialog.setContentView(rootOverlay)
                dialog.window?.setType(winType)
                dialog.show()
                true
            }.getOrDefault(false)

            if (ok) {
                activeRef = WeakReference(dialog)
                sheet.post {
                    com.qsstudio.app.config.MicroLogger.log(
                        "POPUP",
                        "OPEN tag=ControlsGallery winType=$winType dark=$isDark sheet=${sheet.width}x${sheet.height} screen=${dm.widthPixels}x${dm.heightPixels} catalog=${catalog.size}"
                    )
                }
                rootOverlay.animate().alpha(1f).setDuration(200L).start()
                sheet.animate()
                    .translationY(0f)
                    .setDuration(IosControlSpec.GALLERY_SHEET_DURATION_MS)
                    .setInterpolator(BentoMotion.emphasizedDecel)
                    .start()
                return dialog
            }
        }
        return null
    }
}
