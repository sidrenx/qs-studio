package com.qsstudio.app.ui

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.qsstudio.app.config.IosControlSpec
import com.qsstudio.app.config.IosSemanticColors
import com.qsstudio.app.config.ThemePresets
import com.qsstudio.app.hook.SystemUiBridge
import java.lang.ref.WeakReference
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Screen 2 — iOS 18–26 Expanded Detail Overlays (Long-Press Context Morph):
 * - Shared-bounds scale + translation spring morph (~280 ms) from source tile rect to center.
 * - Light/Dark & Clear/Tinted adaptive optical Liquid Glass + 80 dp cross-window blur.
 * - Dismisses via tap outside OR downward swipe > 40 dp with reverse morph.
 * - Includes:
 *   1) Connectivity Expanded Card (336 x 420 dp, G2 Squircle r=38 dp, 6 live rows)
 *   2) Brightness / Volume Expanded Slider (130 x 320 dp capsule r=44 dp + 3x circular toggles)
 *   3) Now Playing Expanded Media Card (large concentric art, live scrubber, transport & volume slider)
 */
object IosExpandedOverlay {

    private var activeRef: WeakReference<Dialog>? = null
    private var activeRootRef: WeakReference<View>? = null
    private var activeMorphRef: WeakReference<View>? = null
    private var activeCleanup: (() -> Unit)? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    fun dismissActive() {
        runCatching { activeMorphRef?.get()?.animate()?.cancel() }
        runCatching { activeRootRef?.get()?.animate()?.cancel() }
        activeMorphRef = null
        activeRootRef = null
        runCatching { activeCleanup?.invoke() }
        activeCleanup = null
        runCatching { activeRef?.get()?.dismiss() }
        activeRef = null
    }

    private fun captureScreenRect(anchor: View?): Rect? {
        if (anchor == null || !anchor.isAttachedToWindow || anchor.width <= 0 || anchor.height <= 0) return null
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        return Rect(loc[0], loc[1], loc[0] + anchor.width, loc[1] + anchor.height)
    }

    private fun showMorphDialog(
        context: Context,
        anchorRect: Rect?,
        isDark: Boolean = true,
        tag: String = "IosOverlay",
        onCleanup: () -> Unit = {},
        contentBuilder: (dismissWithAnim: () -> Unit) -> View
    ): Dialog? {
        val openAtMs = android.os.SystemClock.uptimeMillis()
        dismissActive()
        val d = context.resources.displayMetrics.density
        val candidates = intArrayOf(
            2009, // TYPE_KEYGUARD_DIALOG
            2020, // TYPE_VOLUME_OVERLAY
            2008, // TYPE_SYSTEM_DIALOG
            2038  // TYPE_APPLICATION_OVERLAY
        )

        for (winType in candidates) {
            val dialog = Dialog(context, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen).apply {
                requestWindowFeature(Window.FEATURE_NO_TITLE)
                setCanceledOnTouchOutside(true)
            }
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setWindowAnimations(0)
                setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(if (isDark) 0.45f else 0.24f)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching {
                        addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                        attributes = attributes.apply {
                            blurBehindRadius = (80f * d).roundToInt().coerceIn(56, 130)
                        }
                    }
                }
            }

            val rootOverlay = FrameLayout(context).apply {
                setBackgroundColor(
                    if (isDark) Color.argb(115, 0, 0, 0)
                    else Color.argb(72, 232, 237, 244)
                )
                alpha = 0f
                isClickable = true
                isFocusable = true
            }

            var morphView: View? = null
            var startTx = 0f
            var startTy = 0f
            var startSx = 0.72f
            var startSy = 0.72f
            var dismissing = false
            var cleaned = false

            val runCleanupOnce = {
                if (!cleaned) {
                    cleaned = true
                    val shownMs = (android.os.SystemClock.uptimeMillis() - openAtMs).coerceAtLeast(0L)
                    com.qsstudio.app.config.MicroLogger.log("POPUP", "DISMISS tag=$tag shownMs=${shownMs}ms")
                    runCatching { onCleanup() }
                    if (activeRef?.get() === dialog) {
                        activeRef = null
                        activeCleanup = null
                    }
                }
            }

            val dismissWithAnim: () -> Unit = {
                if (!dismissing) {
                    dismissing = true
                    val mv = morphView
                    val dismissDur = (IosControlSpec.MORPH_DISMISS_MS + 40L).coerceAtMost(240L)
                if (mv != null) {
                        mv.animate().cancel()
                        mv.animate()
                            .translationX(startTx * 0.72f)
                            .translationY(startTy * 0.72f + 16f * d)
                            .scaleX((startSx * 0.96f).coerceAtLeast(0.5f))
                            .scaleY((startSy * 0.96f).coerceAtLeast(0.5f))
                            .alpha(0f)
                            .setDuration(dismissDur)
                            .setInterpolator(BentoMotion.emphasizedAccel)
                            .withEndAction { runCatching { dialog.dismiss() } }
                            .start()
                    } else {
                        runCatching { dialog.dismiss() }
                    }
                    rootOverlay.animate().cancel()
                    rootOverlay.animate()
                        .alpha(0f)
                        .setDuration(dismissDur)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                }
            }

            val content = contentBuilder(dismissWithAnim)
            morphView = content
            rootOverlay.addView(
                content,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            )

            var downY = 0f
            var swiping = false
            val dismissDistPx = IosControlSpec.DISMISS_SWIPE_DP * d
            rootOverlay.setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downY = ev.rawY
                        swiping = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dy = ev.rawY - downY
                        if (dy > 10f * d) {
                            swiping = true
                            content.translationY = dy * 0.65f
                            rootOverlay.alpha = (1f - (dy / (dismissDistPx * 3.5f))).coerceIn(0.35f, 1f)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        val dy = ev.rawY - downY
                        if (swiping && dy >= dismissDistPx) {
                            dismissWithAnim()
                        } else if (!swiping && abs(dy) < 12f * d) {
                            dismissWithAnim()
                        } else {
                            content.animate().translationY(0f).setDuration(180L).start()
                            rootOverlay.animate().alpha(1f).setDuration(180L).start()
                        }
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        content.animate().translationY(0f).setDuration(180L).start()
                        rootOverlay.animate().alpha(1f).setDuration(180L).start()
                        true
                    }
                    else -> false
                }
            }

            dialog.setOnDismissListener { runCleanupOnce() }

            val ok = runCatching {
                dialog.setContentView(rootOverlay)
                dialog.window?.setType(winType)
                dialog.show()
                true
            }.getOrDefault(false)

            if (ok) {
                activeRef = WeakReference(dialog)
                activeRootRef = WeakReference(rootOverlay)
                activeMorphRef = WeakReference(content)
                activeCleanup = runCleanupOnce
                val dm = context.resources.displayMetrics
                val ancStr = anchorRect?.let { "(${it.left},${it.top}-${it.right},${it.bottom} ${it.width()}x${it.height()})" } ?: "none"
                content.post {
                    com.qsstudio.app.config.MicroLogger.log(
                        "POPUP",
                        "OPEN tag=$tag winType=$winType dark=$isDark card=${content.width}x${content.height} screen=${dm.widthPixels}x${dm.heightPixels} anchor=$ancStr"
                    )
                }
                content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        if (content.viewTreeObserver.isAlive) {
                            content.viewTreeObserver.removeOnPreDrawListener(this)
                        }
                        if (anchorRect != null && content.width > 0 && content.height > 0) {
                            val loc = IntArray(2)
                            content.getLocationOnScreen(loc)
                            val cx = loc[0] + content.width * 0.5f
                            val cy = loc[1] + content.height * 0.5f
                            startTx = anchorRect.exactCenterX() - cx
                            startTy = anchorRect.exactCenterY() - cy
                            startSx = (anchorRect.width().toFloat() / content.width.toFloat()).coerceIn(0.38f, 1.0f)
                            startSy = (anchorRect.height().toFloat() / content.height.toFloat()).coerceIn(0.38f, 1.0f)
                        } else {
                            startTx = 0f
                            startTy = 16f * d
                            startSx = 0.82f
                            startSy = 0.82f
                        }
                        content.translationX = startTx * 0.85f
                        content.translationY = startTy * 0.85f
                        content.scaleX = startSx
                        content.scaleY = startSy
                        content.alpha = 0f

                        rootOverlay.animate().cancel()
                        rootOverlay.animate()
                            .alpha(1f)
                            .setDuration(260L)
                            .setInterpolator(BentoMotion.emphasizedDecel)
                            .start()
                        content.animate().cancel()
                        content.animate()
                            .translationX(0f)
                            .translationY(0f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .alpha(1f)
                            .setDuration((IosControlSpec.MORPH_DURATION_MS + 40L).coerceAtMost(340L))
                            .setInterpolator(BentoMotion.emphasizedDecel)
                            .start()
                        return true
                    }
                })
                return dialog
            } else {
                runCleanupOnce()
            }
        }
        return null
    }

    /**
     * 1) Connectivity Expanded Card (336 x 420 dp, G2 Squircle r=38 dp, 6 live 54 dp rows).
     */
    fun showConnectivity(
        context: Context,
        bridge: SystemUiBridge,
        anchorView: View?,
        isDark: Boolean = true,
        tinted: Boolean = false,
        hapticsEnabled: Boolean = true,
        onChanged: () -> Unit = {}
    ) {
        val dm = context.resources.displayMetrics
        val d = dm.density
        val isLandscape = dm.widthPixels > dm.heightPixels
        val shortDp = minOf(dm.widthPixels, dm.heightPixels) / d
        val scale = IosControlSpec.scaleForWidth(shortDp)
        fun dp(v: Float): Int = (v * d * scale).roundToInt()
        fun dpF(v: Float): Float = v * d * scale

        val tokens = ThemePresets.Ios26
        val anchorRect = captureScreenRect(anchorView)
        val primaryCol = if (isDark) Color.WHITE else IosSemanticColors.darkInk()
        val secondaryCol = if (isDark) Color.argb(172, 235, 235, 245) else Color.argb(166, 28, 28, 30)
        val dividerCol = if (isDark) IosSemanticColors.hairlineDivider() else Color.argb(24, 28, 28, 30)
        val inactiveBadge = IosSemanticColors.inactiveBadge(isDark, tinted)
        val inactiveIcon = IosSemanticColors.inactiveIcon(isDark)

        data class ConnRowDef(val spec: String, val fallbackTitle: String, val icon: BentoIcon)
        val rowDefs = listOf(
            ConnRowDef("airplane", "Airplane mode", BentoIcon.AIRPLANE),
            ConnRowDef("quickshare", "Quick Share", BentoIcon.QUICK_SHARE),
            ConnRowDef("wifi", "Wi-Fi", BentoIcon.WIFI),
            ConnRowDef("bt", "Bluetooth", BentoIcon.BLUETOOTH),
            ConnRowDef("cell", "Mobile data", BentoIcon.CELL),
            ConnRowDef("hotspot", "Hotspot", BentoIcon.HOTSPOT)
        )

        showMorphDialog(context, anchorRect, isDark = isDark, tag = "Connectivity") { dismissWithAnim ->
            val maxCardW = if (isLandscape) {
                (dm.widthPixels * 0.84f).roundToInt().coerceAtMost((620f * d).roundToInt())
            } else {
                dp(IosControlSpec.EXPANDED_CARD_W_DP).coerceAtMost((dm.widthPixels * 0.90f).roundToInt())
            }
            val innerW = maxCardW - dp(if (isLandscape) 28f else 32f)
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = IosGlassDrawable(
                    fillColor = IosSemanticColors.expandedCardFill(isDark),
                    radiusPx = dpF(if (isLandscape) 30f else IosControlSpec.RADIUS_EXPANDED_CARD_DP),
                    smoothing = IosControlSpec.SQUIRCLE_SMOOTHING,
                    tokens = tokens,
                    density = d,
                    isDark = isDark
                )
                setPadding(
                    dp(if (isLandscape) 14f else 16f),
                    dp(if (isLandscape) 12f else 16f),
                    dp(if (isLandscape) 14f else 16f),
                    dp(if (isLandscape) 12f else 14f)
                )
                isClickable = true
                applyIosShadow(this, IosControlSpec.SHADOW_EXPANDED_ELEV_DP, if (isDark) 102 else 54)
            }

            card.addView(TextView(context).apply {
                text = "Connectivity"
                setTextColor(primaryCol)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isLandscape) 14.5f else 15f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, dp(if (isLandscape) 8f else 10f))
            }, LinearLayout.LayoutParams(innerW, LinearLayout.LayoutParams.WRAP_CONTENT))

            data class RowHolder(
                val def: ConnRowDef,
                val badgeBg: IosGlassDrawable,
                val iconDrawable: BentoIconDrawable,
                val titleTv: TextView,
                val subTv: TextView
            )
            val holders = mutableListOf<RowHolder>()

            fun syncRows() {
                holders.forEach { h ->
                    val st = runCatching { bridge.readTileState(h.def.spec) }.getOrNull()
                    val active = st?.active == true
                    val sem = IosSemanticColors.activeFor(h.def.spec)
                    h.badgeBg.fillColor = if (active) sem.fill else inactiveBadge
                    h.badgeBg.invalidateSelf()
                    h.iconDrawable.iconTint = if (active) sem.icon else inactiveIcon
                    h.iconDrawable.invalidateSelf()
                    h.titleTv.text = h.def.fallbackTitle
                    val sub = st?.subtitle?.takeIf { it.isNotBlank() } ?: if (active) "On" else "Off"
                    h.subTv.text = sub
                }
            }

            fun makeRowView(def: ConnRowDef): LinearLayout {
                val badgeSz = dp(if (isLandscape) 40f else IosControlSpec.EXPANDED_BADGE_DP)
                val badgeBg = IosGlassDrawable(inactiveBadge, badgeSz * 0.5f, 0f, tokens, d, isDark = isDark)
                val iconDr = BentoIconDrawable.forContext(context, def.icon, inactiveIcon, iosStyle = true)
                val iconSz = dp(if (isLandscape) 19f else 21f)

                val badge = FrameLayout(context).apply {
                    background = badgeBg
                    addView(ImageView(context).apply { setImageDrawable(iconDr) },
                        FrameLayout.LayoutParams(iconSz, iconSz, Gravity.CENTER))
                    BentoMotion.attachIosPress(this, 1.08f, { hapticsEnabled }, onDownHaptic = null) { p ->
                        badgeBg.setPressedHighlight(p)
                    }
                    setOnClickListener {
                        if (def.spec == "quickshare") {
                            if (hapticsEnabled) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                            dismissWithAnim()
                            mainHandler.postDelayed({ bridge.openQuickShare() }, 120L)
                            return@setOnClickListener
                        }
                        runCatching { bridge.toggleTileDirect(def.spec) }
                        if (hapticsEnabled) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                        mainHandler.post { syncRows(); onChanged() }
                        mainHandler.postDelayed({ syncRows(); onChanged() }, 180L)
                        mainHandler.postDelayed({ syncRows(); onChanged() }, 520L)
                    }
                }

                val titleTv = TextView(context).apply {
                    text = def.fallbackTitle
                    setTextColor(primaryCol)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isLandscape) 13.5f else 15f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    includeFontPadding = false
                }
                val subTv = TextView(context).apply {
                    text = "Off"
                    setTextColor(secondaryCol)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isLandscape) 11f else 12f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    includeFontPadding = false
                    setPadding(0, dp(2f), 0, 0)
                }

                val textCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10f), 0, dp(4f), 0)
                    addView(titleTv)
                    addView(subTv)
                }

                holders.add(RowHolder(def, badgeBg, iconDr, titleTv, subTv))
                return LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
                    addView(badge, LinearLayout.LayoutParams(badgeSz, badgeSz))
                    addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    setOnClickListener {
                        if (hapticsEnabled) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.medium)
                        dismissWithAnim()
                        mainHandler.postDelayed({
                            when (def.spec) {
                                "quickshare" -> bridge.openQuickShare()
                                "wifi", "bt", "cell" -> bridge.openTileDialog(def.spec)
                                else -> bridge.openTileSettings(def.spec)
                            }
                        }, 140L)
                    }
                }
            }

            if (isLandscape) {
                val rowH = dp(48f)
                var i = 0
                while (i < rowDefs.size) {
                    if (i > 0) {
                        val divider = View(context).apply { setBackgroundColor(dividerCol) }
                        card.addView(divider, LinearLayout.LayoutParams(innerW, (0.5f * d).roundToInt().coerceAtLeast(1)))
                    }
                    val pairRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    pairRow.addView(makeRowView(rowDefs[i]), LinearLayout.LayoutParams(0, rowH, 1f).apply { marginEnd = dp(8f) })
                    if (i + 1 < rowDefs.size) {
                        pairRow.addView(makeRowView(rowDefs[i + 1]), LinearLayout.LayoutParams(0, rowH, 1f).apply { marginStart = dp(8f) })
                    }
                    card.addView(pairRow, LinearLayout.LayoutParams(innerW, rowH))
                    i += 2
                }
            } else {
                rowDefs.forEachIndexed { idx, def ->
                    if (idx > 0) {
                        val divider = View(context).apply { setBackgroundColor(dividerCol) }
                        card.addView(divider, LinearLayout.LayoutParams(
                            innerW,
                            (0.5f * d).roundToInt().coerceAtLeast(1)
                        ).apply { marginStart = dp(56f) })
                    }
                    card.addView(makeRowView(def), LinearLayout.LayoutParams(innerW, dp(IosControlSpec.EXPANDED_ROW_H_DP)))
                }
            }

            syncRows()
            card
        }
    }

    /**
     * 2) Brightness or Volume Expanded Slider (130 x 320 dp capsule r=44 dp + 3x 56 dp circular toggles).
     */
    fun showSlider(
        context: Context,
        bridge: SystemUiBridge,
        isVolume: Boolean,
        anchorView: View?,
        isDark: Boolean = true,
        tinted: Boolean = false,
        hapticsEnabled: Boolean = true,
        onChanged: () -> Unit = {}
    ) {
        val dm = context.resources.displayMetrics
        val d = dm.density
        val isLandscape = dm.widthPixels > dm.heightPixels
        val shortDp = minOf(dm.widthPixels, dm.heightPixels) / d
        val scale = IosControlSpec.scaleForWidth(shortDp)
        fun dp(v: Float): Int = (v * d * scale).roundToInt()

        val tokens = ThemePresets.Ios26
        val anchorRect = captureScreenRect(anchorView)
        val primaryCol = if (isDark) Color.WHITE else IosSemanticColors.darkInk()
        val secondaryCol = if (isDark) Color.argb(176, 235, 235, 245) else Color.argb(166, 28, 28, 30)
        val offFill = IosSemanticColors.inactiveTileFill(isDark, tinted)
        val offInk = IosSemanticColors.inactiveIcon(isDark)

        showMorphDialog(context, anchorRect, isDark = isDark, tag = if (isVolume) "Volume" else "Brightness") { dismissWithAnim ->
            val initProg = if (isVolume) bridge.getVolumeProgress() else bridge.getBrightnessProgress()

            val iconView = ImageView(context).apply {
                setImageDrawable(
                    BentoIconDrawable.forContext(
                        context,
                        if (isVolume) BentoIcon.VOLUME else BentoIcon.BRIGHTNESS,
                        primaryCol
                    )
                )
            }
            val titleTv = TextView(context).apply {
                text = if (isVolume) "Volume" else "Brightness"
                setTextColor(primaryCol)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isLandscape) 16.5f else 18f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
            }
            val pctTv = TextView(context).apply {
                text = "${(initProg * 100f).roundToInt()}%"
                setTextColor(secondaryCol)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                fontFeatureSettings = "tnum"
                gravity = Gravity.CENTER
            }

            val capScale = if (isLandscape) scale * 0.72f else scale
            val capsule = ExpandedIosCapsuleSlider(
                context = context,
                isVolume = isVolume,
                isDark = isDark,
                tinted = tinted,
                initialProgress = initProg,
                scaleFactor = capScale,
                hapticsEnabled = hapticsEnabled,
                onProgress = { p, commit ->
                    pctTv.text = "${(p * 100f).roundToInt()}%"
                    if (isVolume) bridge.setVolumeProgress(p)
                    else bridge.setBrightnessProgress(p, forceWrite = commit)
                    onChanged()
                }
            )

            val toggleRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }

            data class ToggleButton(
                val icon: BentoIcon,
                val label: String,
                val activeFill: Int,
                val activeIconColor: Int,
                val isActive: () -> Boolean,
                val onTap: () -> Unit
            )

            val defs = if (isVolume) {
                listOf(
                    ToggleButton(
                        BentoIcon.VOLUME_MUTE, "Mute", IosControlSpec.COLOR_RED, Color.WHITE,
                        { bridge.isVolumeMuted() },
                        {
                            bridge.toggleVolumeMute()
                            capsule.setExternalProgress(bridge.getVolumeProgress())
                            pctTv.text = "${(bridge.getVolumeProgress() * 100f).roundToInt()}%"
                            onChanged()
                        }
                    ),
                    ToggleButton(
                        BentoIcon.VIBRATE, "Ringer", IosControlSpec.COLOR_INDIGO, Color.WHITE,
                        { bridge.getRingerModeIndex() != 2 },
                        {
                            val next = (bridge.getRingerModeIndex() + 1) % 3
                            bridge.setRingerModeIndex(next)
                            onChanged()
                        }
                    ),
                    ToggleButton(
                    BentoIcon.PHONE_DEVICE, "Media output", IosControlSpec.COLOR_BLUE, Color.WHITE,
                        { false },
                        {
                            dismissWithAnim()
                            mainHandler.postDelayed({ bridge.openMediaOutput() }, 140L)
                        }
                    )
                )
            } else {
                listOf(
                    ToggleButton(
                    BentoIcon.DARK_MODE, "Dark theme", Color.argb(238, 255, 255, 255), IosControlSpec.COLOR_DARK_INK,
                    { bridge.readTileState("dark").active },
                    { bridge.toggleTileDirect("dark"); onChanged() }
                ),
                ToggleButton(
                    BentoIcon.NIGHT_LIGHT, "Night light", IosControlSpec.COLOR_ORANGE, Color.WHITE,
                    { bridge.readTileState("night").active },
                    { bridge.toggleTileDirect("night"); onChanged() }
                ),
                ToggleButton(
                    BentoIcon.AUTO_BRIGHTNESS, "Auto brightness", IosControlSpec.COLOR_BLUE, Color.WHITE,
                        { bridge.isAutoBrightnessEnabled() },
                        { bridge.toggleAutoBrightness(); onChanged() }
                    )
                )
            }

            val btnSz = dp(if (isLandscape) 48f else IosControlSpec.EXPANDED_TOGGLE_DP)
            val refreshers = mutableListOf<() -> Unit>()
            defs.forEachIndexed { idx, tb ->
                val itemCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                val bg = IosGlassDrawable(offFill, btnSz * 0.5f, 0f, tokens, d, isDark = isDark)
                val dr = BentoIconDrawable.forContext(context, tb.icon, offInk, iosStyle = true)
                val circle = FrameLayout(context).apply {
                    background = bg
                    applyIosShadow(this, 6f, if (isDark) 52 else 28)
                    addView(ImageView(context).apply { setImageDrawable(dr) },
                        FrameLayout.LayoutParams(dp(if (isLandscape) 21f else 24f), dp(if (isLandscape) 21f else 24f), Gravity.CENTER))
                    BentoMotion.attachIosPress(this, 1.07f, { hapticsEnabled }, onDownHaptic = null) { p ->
                        bg.setPressedHighlight(p)
                    }
                }
                val lbl = TextView(context).apply {
                    text = tb.label
                    setTextColor(primaryCol)
                    alpha = 0.88f
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(6f), 0, 0)
                }
                val syncOne = {
                    val on = runCatching { tb.isActive() }.getOrDefault(false)
                    bg.fillColor = if (on) tb.activeFill else offFill
                    bg.invalidateSelf()
                    dr.iconTint = if (on) tb.activeIconColor else offInk
                    dr.invalidateSelf()
                }
                refreshers.add(syncOne)
                circle.setOnClickListener {
                    tb.onTap()
                    if (hapticsEnabled) BentoMotion.performIosHaptic(circle, BentoMotion.IosHapticKind.light)
                    syncOne()
                    mainHandler.postDelayed({ refreshers.forEach { it() } }, 180L)
                }
                itemCol.addView(circle, LinearLayout.LayoutParams(btnSz, btnSz))
                itemCol.addView(lbl)
                toggleRow.addView(itemCol, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx > 0) marginStart = dp(if (isLandscape) 14f else 20f)
                })
            }
            refreshers.forEach { it() }

            if (isLandscape) {
                val hRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    isClickable = false
                }
                val capW = (IosControlSpec.EXPANDED_SLIDER_W_DP * d * capScale).roundToInt()
                val capH = ((IosControlSpec.EXPANDED_SLIDER_H_DP + 20f) * d * capScale).roundToInt()
                hRow.addView(capsule, LinearLayout.LayoutParams(capW, capH))

                val rightCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(24f), 0, 0, 0)
                }
                rightCol.addView(iconView, LinearLayout.LayoutParams(dp(30f), dp(30f)))
                rightCol.addView(titleTv, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6f) })
                rightCol.addView(pctTv, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(2f); bottomMargin = dp(18f) })
                rightCol.addView(toggleRow)
                hRow.addView(rightCol)
                hRow
            } else {
                val col = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    isClickable = false
                }
                col.addView(iconView, LinearLayout.LayoutParams(dp(34f), dp(34f)))
                col.addView(titleTv, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6f) })
                col.addView(pctTv, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(2f); bottomMargin = dp(24f) })
                col.addView(
                    capsule,
                    LinearLayout.LayoutParams(
                        dp(IosControlSpec.EXPANDED_SLIDER_W_DP),
                        dp(IosControlSpec.EXPANDED_SLIDER_H_DP) + dp(20f)
                    )
                )
                col.addView(toggleRow, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(22f) })
                col
            }
        }
    }

    /**
     * 3) Now Playing Expanded Liquid Glass Card (morphs smoothly from 2x2 Media module).
     */
    fun showMedia(
        context: Context,
        bridge: SystemUiBridge,
        anchorView: View?,
        isDark: Boolean = true,
        tinted: Boolean = false,
        trimLetterbox: Boolean = true,
        hapticsEnabled: Boolean = true,
        onChanged: () -> Unit = {}
    ) {
        val dm = context.resources.displayMetrics
        val d = dm.density
        val isLandscape = dm.widthPixels > dm.heightPixels
        val shortDp = minOf(dm.widthPixels, dm.heightPixels) / d
        val scale = IosControlSpec.scaleForWidth(shortDp)
        fun dp(v: Float): Int = (v * d * scale).roundToInt()
        fun dpF(v: Float): Float = v * d * scale

        val tokens = ThemePresets.Ios26
        val anchorRect = captureScreenRect(anchorView)
        val primaryCol = if (isDark) Color.WHITE else IosSemanticColors.darkInk()
        val secondaryCol = if (isDark) Color.argb(170, 235, 235, 245) else Color.argb(166, 28, 28, 30)
        val badgeBgCol = IosSemanticColors.inactiveBadge(isDark, tinted)

        var alive = true
        var lastArtId = -1
        var lastArtGen = -1
        var curDurationMs = 0L
        var syncNow: (() -> Unit)? = null

        val ticker = object : Runnable {
            override fun run() {
                if (!alive) return
                runCatching { syncNow?.invoke() }
                mainHandler.postDelayed(this, 800L)
            }
        }

        showMorphDialog(
            context = context,
            anchorRect = anchorRect,
            isDark = isDark,
            tag = "Media",
            onCleanup = {
                alive = false
                mainHandler.removeCallbacks(ticker)
            }
        ) { dismissWithAnim ->
            val cardW = if (isLandscape) {
                (dm.widthPixels * 0.62f).roundToInt().coerceAtMost((440f * d).roundToInt())
            } else {
                dp(IosControlSpec.EXPANDED_CARD_W_DP).coerceAtMost((dm.widthPixels * 0.90f).roundToInt())
            }
            val innerW = cardW - dp(36f)
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = IosGlassDrawable(
                    fillColor = IosSemanticColors.expandedCardFill(isDark),
                    radiusPx = dpF(IosControlSpec.RADIUS_EXPANDED_CARD_DP),
                    smoothing = IosControlSpec.SQUIRCLE_SMOOTHING,
                    tokens = tokens,
                    density = d,
                    isDark = isDark
                )
                setPadding(dp(18f), dp(18f), dp(18f), dp(18f))
                isClickable = true
                applyIosShadow(this, IosControlSpec.SHADOW_EXPANDED_ELEV_DP, if (isDark) 102 else 54)
            }

            // Header: 68dp concentric artwork + Title/Artist + AirPlay Output circle
            val topRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val artSz = dp(if (isLandscape) 56f else 68f)
            val artView = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply {
                    setColor(if (isDark) badgeBgCol else Color.argb(232, 255, 255, 255))
                    if (!isDark) setStroke(dp(0.8f).coerceAtLeast(1), Color.argb(18, 28, 30, 36))
                    cornerRadius = dpF(16f)
                }
                clipToOutline = true
                outlineProvider = ViewOutlineProvider.BACKGROUND
                setOnClickListener {
                    if (hapticsEnabled) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                    dismissWithAnim()
                    mainHandler.postDelayed({ bridge.openMediaApp() }, 130L)
                }
            }
            val titleTv = TextView(context).apply {
                text = "Not Playing"
                setTextColor(primaryCol)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.MARQUEE
                marqueeRepeatLimit = -1
                isSelected = true
            }
            val artistTv = TextView(context).apply {
                text = ""
                setTextColor(secondaryCol)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2f), 0, 0)
            }
            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12f), 0, dp(8f), 0)
                addView(titleTv)
                addView(artistTv)
                setOnClickListener {
                    if (hapticsEnabled) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                    dismissWithAnim()
                    mainHandler.postDelayed({ bridge.openMediaApp() }, 130L)
                }
            }
            val outBtn = FrameLayout(context).apply {
                val bg = IosGlassDrawable(badgeBgCol, dpF(18f), 0f, tokens, d, isDark = isDark)
                background = bg
                addView(
                    ImageView(context).apply {
                        setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.PHONE_DEVICE, primaryCol))
                    },
                    FrameLayout.LayoutParams(dp(18f), dp(18f), Gravity.CENTER)
                )
                BentoMotion.attachIosPress(this, 1.10f, { hapticsEnabled }, onDownHaptic = null) { p ->
                    bg.setPressedHighlight(p)
                }
                setOnClickListener {
                    if (hapticsEnabled) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                    dismissWithAnim()
                    mainHandler.postDelayed({ bridge.openMediaOutput() }, 130L)
                }
            }
            topRow.addView(artView, LinearLayout.LayoutParams(artSz, artSz))
            topRow.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            topRow.addView(outBtn, LinearLayout.LayoutParams(dp(36f), dp(36f)))
            card.addView(topRow, LinearLayout.LayoutParams(innerW, LinearLayout.LayoutParams.WRAP_CONTENT))

            // Scrubber + monospace timestamps
            val elapsedTv = TextView(context).apply {
                text = "0:00"
                setTextColor(secondaryCol)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.MONOSPACE
            }
            val remainTv = TextView(context).apply {
                text = "-0:00"
                setTextColor(secondaryCol)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.MONOSPACE
                gravity = Gravity.END
            }
            val scrubber = IosHorizontalGlassBar(
                context = context,
                isDark = isDark,
                thinScrubber = true,
                hapticsEnabled = hapticsEnabled,
                onScrub = { frac, commit ->
                    if (curDurationMs > 0L) {
                        val target = (curDurationMs * frac).toLong()
                        elapsedTv.text = fmtTime(target)
                        remainTv.text = "-${fmtTime((curDurationMs - target).coerceAtLeast(0L))}"
                        if (commit) {
                            bridge.seekMedia(target)
                            mainHandler.postDelayed({ syncNow?.invoke(); onChanged() }, 160L)
                        }
                    }
                }
            )
            card.addView(scrubber, LinearLayout.LayoutParams(innerW, dp(22f)).apply { topMargin = dp(14f) })

            val timesRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            timesRow.addView(elapsedTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            timesRow.addView(remainTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(timesRow, LinearLayout.LayoutParams(innerW, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2f) })

            // Transport row: Prev / Play-Pause / Next
            val transport = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            fun makeTransportBtn(icon: BentoIcon, iconDp: Float, onClick: () -> Unit): ImageView =
                ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    setImageDrawable(BentoIconDrawable.forContext(context, icon, primaryCol, iosStyle = true))
                    val p = dp(((48f - iconDp) * 0.5f).coerceAtLeast(6f))
                    setPadding(p, p, p, p)
                    BentoMotion.attachIosPress(this, 1.15f, { hapticsEnabled }, onDownHaptic = null)
                    setOnClickListener {
                        if (hapticsEnabled) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                        onClick()
                    }
                }
            val playIconDr = BentoIconDrawable.forContext(context, BentoIcon.PLAY, primaryCol, iosStyle = true)
            val prevBtn = makeTransportBtn(BentoIcon.PREV, 24f) {
                bridge.mediaPrev()
                mainHandler.postDelayed({ syncNow?.invoke(); onChanged() }, 180L)
            }
            val playBtn = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setImageDrawable(playIconDr)
                val p = dp(8f)
                setPadding(p, p, p, p)
                BentoMotion.attachIosPress(this, 1.16f, { hapticsEnabled }, onDownHaptic = null)
                setOnClickListener {
                    if (hapticsEnabled) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                    bridge.mediaPlayPause()
                    mainHandler.postDelayed({ syncNow?.invoke(); onChanged() }, 160L)
                }
            }
            val nextBtn = makeTransportBtn(BentoIcon.NEXT, 24f) {
                bridge.mediaNext()
                mainHandler.postDelayed({ syncNow?.invoke(); onChanged() }, 180L)
            }
            val tSz = dp(52f)
            transport.addView(prevBtn, LinearLayout.LayoutParams(tSz, tSz))
            transport.addView(playBtn, LinearLayout.LayoutParams(dp(64f), tSz).apply {
                marginStart = dp(18f); marginEnd = dp(18f)
            })
            transport.addView(nextBtn, LinearLayout.LayoutParams(tSz, tSz))
            card.addView(transport, LinearLayout.LayoutParams(innerW, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(if (isLandscape) 8f else 14f)
            })

            // Inline Liquid Glass Volume Slider
            val volRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            volRow.addView(
                ImageView(context).apply {
                    setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.VOLUME_MUTE, secondaryCol))
                },
                LinearLayout.LayoutParams(dp(16f), dp(16f)).apply { marginEnd = dp(10f) }
            )
            val volBar = IosHorizontalGlassBar(
                context = context,
                isDark = isDark,
                thinScrubber = false,
                hapticsEnabled = hapticsEnabled,
                onScrub = { frac, _ ->
                    bridge.setVolumeProgress(frac)
                    onChanged()
                }
            ).apply { setExternalProgress(bridge.getVolumeProgress()) }
            volRow.addView(volBar, LinearLayout.LayoutParams(0, dp(24f), 1f))
            volRow.addView(
                ImageView(context).apply {
                    setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.VOLUME, secondaryCol))
                },
                LinearLayout.LayoutParams(dp(18f), dp(18f)).apply { marginStart = dp(10f) }
            )
            card.addView(volRow, LinearLayout.LayoutParams(innerW, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(if (isLandscape) 10f else 16f)
            })

            var lastPlaying = false
            var firstSync = true
            syncNow = {
                val m = bridge.readMediaState()
                titleTv.text = m.title?.takeIf { it.isNotBlank() } ?: "Not Playing"
                artistTv.text = m.artist.orEmpty()
                artistTv.visibility = if (m.artist.isNullOrBlank()) View.GONE else View.VISIBLE
                curDurationMs = m.durationMs

                if (firstSync || m.playing != lastPlaying) {
                    lastPlaying = m.playing
                    playBtn.setImageDrawable(
                        BentoIconDrawable.forContext(
                            context,
                            if (m.playing) BentoIcon.PAUSE else BentoIcon.PLAY,
                            primaryCol,
                            iosStyle = true
                        )
                    )
                    val artSc = if (m.playing) 1f else 0.88f
                    if (firstSync) {
                        artView.scaleX = artSc
                        artView.scaleY = artSc
                    } else {
                        artView.animate().cancel()
                        artView.animate()
                            .scaleX(artSc).scaleY(artSc)
                            .setDuration(240L)
                            .setInterpolator(OvershootInterpolator(1.3f))
                            .start()
                    }
                }
                firstSync = false

                val aId = if (m.art != null) System.identityHashCode(m.art) else 0
                val aGen = if (m.art != null && !m.art.isRecycled) runCatching { m.art.generationId }.getOrDefault(aId) else 0
                if (aId != lastArtId || aGen != lastArtGen) {
                    lastArtId = aId
                    lastArtGen = aGen
                    val bmp = m.art?.takeIf { !it.isRecycled }?.let {
                        MediaArtUtils.process(it, trimLetterbox, Color.BLACK).croppedThumb
                    }
                    if (bmp != null && !bmp.isRecycled) {
                        artView.setPadding(0, 0, 0, 0)
                        artView.setImageBitmap(bmp)
                    } else {
                        val p = dp(16f)
                        artView.setPadding(p, p, p, p)
                        artView.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.MUSIC, primaryCol))
                    }
                }

                if (!scrubber.isDragging) {
                    if (m.durationMs > 0L) {
                        val frac = (m.positionMs.toFloat() / m.durationMs.toFloat()).coerceIn(0f, 1f)
                        scrubber.setExternalProgress(frac)
                        elapsedTv.text = fmtTime(m.positionMs)
                        remainTv.text = "-${fmtTime((m.durationMs - m.positionMs).coerceAtLeast(0L))}"
                    } else {
                        scrubber.setExternalProgress(0f)
                        elapsedTv.text = "0:00"
                        remainTv.text = "-0:00"
                    }
                }
                if (!volBar.isDragging) {
                    volBar.setExternalProgress(bridge.getVolumeProgress())
                }
            }

            syncNow?.invoke()
            mainHandler.postDelayed(ticker, 800L)
            card
        }
    }

    /**
     * 4) Focus / Do Not Disturb Liquid Glass Picker (morphs smoothly from Focus pill).
     */
    fun showFocus(
        context: Context,
        bridge: SystemUiBridge,
        anchorView: View?,
        isDark: Boolean = true,
        tinted: Boolean = false,
        hapticsEnabled: Boolean = true,
        onChanged: () -> Unit = {}
    ) {
        val dm = context.resources.displayMetrics
        val d = dm.density
        val isLandscape = dm.widthPixels > dm.heightPixels
        val shortDp = minOf(dm.widthPixels, dm.heightPixels) / d
        val scale = IosControlSpec.scaleForWidth(shortDp)
        fun dp(v: Float): Int = (v * d * scale).roundToInt()
        fun dpF(v: Float): Float = v * d * scale

        val tokens = ThemePresets.Ios26
        val anchorRect = captureScreenRect(anchorView)
        val primaryCol = if (isDark) Color.WHITE else IosSemanticColors.darkInk()
        val secondaryCol = if (isDark) Color.argb(172, 235, 235, 245) else Color.argb(166, 28, 28, 30)
        val dividerCol = if (isDark) IosSemanticColors.hairlineDivider() else Color.argb(24, 28, 28, 30)
        val inactiveBadge = IosSemanticColors.inactiveBadge(isDark, tinted)
        val inactiveIcon = IosSemanticColors.inactiveIcon(isDark)

        data class FocusModeDef(
            val filter: Int,
            val title: String,
            val subtitle: String,
            val icon: BentoIcon,
            val activeFill: Int
        )
        val modes = listOf(
            FocusModeDef(
                android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY,
                "Do Not Disturb",
                "Silence notifications, allow priority",
                BentoIcon.DND,
                IosControlSpec.COLOR_INDIGO
            ),
            FocusModeDef(
                android.app.NotificationManager.INTERRUPTION_FILTER_ALARMS,
                "Alarms Only",
                "Only alarms will sound",
                BentoIcon.ALARM,
                IosControlSpec.COLOR_ORANGE
            ),
            FocusModeDef(
                android.app.NotificationManager.INTERRUPTION_FILTER_NONE,
                "Total Silence",
                "Mute all sounds & alerts",
                BentoIcon.SILENT,
                IosControlSpec.COLOR_RED
            ),
            FocusModeDef(
                android.app.NotificationManager.INTERRUPTION_FILTER_ALL,
                "Modes off",
                "Allow all notifications",
                BentoIcon.SOUND,
                IosControlSpec.COLOR_BLUE
            )
        )

        showMorphDialog(context, anchorRect, isDark = isDark, tag = "Modes") { dismissWithAnim ->
            val cardW = if (isLandscape) {
                (dm.widthPixels * 0.62f).roundToInt().coerceAtMost((420f * d).roundToInt())
            } else {
                dp(320f).coerceAtMost((dm.widthPixels * 0.88f).roundToInt())
            }
            val innerW = cardW - dp(32f)
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = IosGlassDrawable(
                    fillColor = IosSemanticColors.expandedCardFill(isDark),
                    radiusPx = dpF(IosControlSpec.RADIUS_EXPANDED_CARD_DP),
                    smoothing = IosControlSpec.SQUIRCLE_SMOOTHING,
                    tokens = tokens,
                    density = d,
                    isDark = isDark
                )
                setPadding(dp(16f), dp(16f), dp(16f), dp(14f))
                isClickable = true
                applyIosShadow(this, IosControlSpec.SHADOW_EXPANDED_ELEV_DP, if (isDark) 102 else 54)
            }

            card.addView(TextView(context).apply {
                text = "Modes"
                setTextColor(primaryCol)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, dp(10f))
            }, LinearLayout.LayoutParams(innerW, LinearLayout.LayoutParams.WRAP_CONTENT))

            val curFilter = bridge.getDndFilter()
            modes.forEachIndexed { idx, m ->
                if (idx > 0) {
                    val div = View(context).apply { setBackgroundColor(dividerCol) }
                    card.addView(div, LinearLayout.LayoutParams(
                        innerW, (0.5f * d).roundToInt().coerceAtLeast(1)
                    ).apply { marginStart = dp(54f) })
                }
                val isSelected = curFilter == m.filter
                val badgeSz = dp(42f)
                val badgeBg = IosGlassDrawable(
                    if (isSelected) m.activeFill else inactiveBadge,
                    badgeSz * 0.5f, 0f, tokens, d, isDark = isDark
                )
                val iconDr = BentoIconDrawable.forContext(
                    context, m.icon, if (isSelected) Color.WHITE else inactiveIcon, iosStyle = true
                )
                val badge = FrameLayout(context).apply {
                    background = badgeBg
                    addView(ImageView(context).apply { setImageDrawable(iconDr) },
                        FrameLayout.LayoutParams(dp(20f), dp(20f), Gravity.CENTER))
                }
                val txtCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12f), 0, dp(8f), 0)
                    addView(TextView(context).apply {
                        text = m.title
                        setTextColor(primaryCol)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                        typeface = Typeface.create("sans-serif-medium", if (isSelected) Typeface.BOLD else Typeface.NORMAL)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    addView(TextView(context).apply {
                        text = m.subtitle
                        setTextColor(secondaryCol)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                }
                val checkTv = TextView(context).apply {
                    text = if (isSelected) "✓" else ""
                    setTextColor(m.activeFill)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                }
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4f), dp(8f), dp(6f), dp(8f))
                    addView(badge, LinearLayout.LayoutParams(badgeSz, badgeSz))
                    addView(txtCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    addView(checkTv, LinearLayout.LayoutParams(dp(24f), dp(24f)))
                    BentoMotion.attachIosPress(this, 1.03f, { hapticsEnabled }, onDownHaptic = null)
                    setOnClickListener {
                        if (hapticsEnabled) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                        bridge.setDndFilter(m.filter)
                        onChanged()
                        mainHandler.postDelayed({ dismissWithAnim() }, 120L)
                    }
                }
                card.addView(row, LinearLayout.LayoutParams(innerW, LinearLayout.LayoutParams.WRAP_CONTENT))
            }

            // Bottom Settings button
            val settingsGlass = IosGlassDrawable(
                IosSemanticColors.inactiveTileFill(isDark, tinted),
                dpF(20f), 0.6f, tokens, d, isDark = isDark
            )
            val settingsBtn = TextView(context).apply {
                text = "Modes settings"
                setTextColor(primaryCol)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
                background = settingsGlass
                setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
                BentoMotion.attachIosPress(this, 1.04f, { hapticsEnabled }, onDownHaptic = null) { p ->
                    settingsGlass.setPressedHighlight(p)
                }
                setOnClickListener {
                    if (hapticsEnabled) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                    dismissWithAnim()
                    mainHandler.postDelayed({ bridge.openTileSettings("dnd") }, 140L)
                }
            }
            card.addView(settingsBtn, LinearLayout.LayoutParams(innerW, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10f)
            })

            card
        }
    }

    private fun fmtTime(ms: Long): String {
        val sec = (ms.coerceAtLeast(0L) / 1000L)
        return String.format(Locale.US, "%d:%02d", sec / 60L, sec % 60L)
    }

    /** Sleek iOS horizontal scrubber / volume bar that thickens gently while being dragged. */
    private class IosHorizontalGlassBar(
        context: Context,
        private val isDark: Boolean,
        private val thinScrubber: Boolean,
        private val hapticsEnabled: Boolean,
        private val onScrub: (Float, Boolean) -> Unit
    ) : View(context) {
        private val d = context.resources.displayMetrics.density
        private var progress = 0f
        var isDragging = false
            private set
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val clipPath = Path()
        private var lastStep = -1

        fun setExternalProgress(p: Float) {
            progress = p.coerceIn(0f, 1f)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val barH = ((if (thinScrubber) 5.5f else 7.5f) + (if (isDragging) 3.5f else 0f)) * d
            val top = (h - barH) * 0.5f
            val r = barH * 0.5f
            rect.set(0f, top, w, top + barH)
            clipPath.reset()
            clipPath.addRoundRect(rect, r, r, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipPath)
            trackPaint.color = if (isDark) Color.argb(56, 255, 255, 255) else Color.argb(42, 28, 28, 30)
            fillPaint.color = if (isDark) Color.argb(238, 255, 255, 255) else IosSemanticColors.darkInk()
            canvas.drawRect(rect, trackPaint)
            val fillR = w * progress
            if (fillR > 0f) canvas.drawRect(0f, top, fillR, top + barH, fillPaint)
            canvas.restore()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    isDragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    val next = (event.x / width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                    progress = next
                    onScrub(next, false)
                    if (hapticsEnabled) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.selection)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val next = (event.x / width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                    progress = next
                    onScrub(next, false)
                    val step = (next * 14f).roundToInt()
                    if (hapticsEnabled && step != lastStep) {
                        lastStep = step
                        if (step == 0 || step == 14) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.rigid)
                        else BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.selection)
                    }
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                    lastStep = -1
                    onScrub(progress, true)
                    parent?.requestDisallowInterceptTouchEvent(false)
                    invalidate()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    /** 130 x 320 dp iOS expanded capsule slider (r = 44 dp) with rubber-band stretch, Light/Dark glass & rotating sun. */
    private class ExpandedIosCapsuleSlider(
        context: Context,
        private val isVolume: Boolean,
        private val isDark: Boolean,
        private val tinted: Boolean,
        initialProgress: Float,
        private val scaleFactor: Float,
        private val hapticsEnabled: Boolean,
        private val onProgress: (Float, Boolean) -> Unit
    ) : View(context) {

        private val d = context.resources.displayMetrics.density
        private fun dp(v: Float): Float = v * d * scaleFactor

        private var progress = initialProgress.coerceIn(0f, 1f)
        private val maxStretchY = dp(10f)
        private val maxShrinkX = dp(2f)
        private var stretchY = 0f
        private val stretchSpring = BentoMotion.SpringRunner(
            stiffness = 380f,
            dampingRatio = 0.72f,
            valueThreshold = 0.15f,
            velocityThreshold = 2f,
            onUpdate = { v ->
                stretchY = v
                invalidate()
            }
        )
        private val speakerFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val speakerPath = Path()
        private val waveRect = RectF()
        private var iconBounceScale = 1f
        private var bounceAnim: ValueAnimator? = null
        private var lastEdgeBounce = 0
        private var downY = 0f
        private var startProg = progress
        private var lastStep = -1

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(1f).coerceAtLeast(1f)
        }
        private val clipPath = Path()
        private val boundsRect = RectF()
        private val iconDrawable = BentoIconDrawable(
            if (isVolume) BentoIcon.VOLUME else BentoIcon.BRIGHTNESS,
            Color.WHITE,
            density = d
        )
        private val muteDrawable by lazy {
            BentoIconDrawable(BentoIcon.VOLUME_MUTE, Color.WHITE, density = d)
        }

        init {
            isClickable = true
            isFocusable = true
        }

        fun setExternalProgress(p: Float) {
            progress = p.coerceIn(0f, 1f)
            invalidate()
        }

        private fun triggerEndpointBounce() {
            bounceAnim?.cancel()
            bounceAnim = ValueAnimator.ofFloat(1.18f, 1f).apply {
                duration = 210L
                interpolator = OvershootInterpolator(2.2f)
                addUpdateListener { va ->
                    iconBounceScale = va.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        private fun computeCapsuleBounds(): RectF {
            val baseH = dp(IosControlSpec.EXPANDED_SLIDER_H_DP).coerceAtMost(height - maxStretchY * 2f).coerceAtLeast(dp(160f))
            val baseW = dp(IosControlSpec.EXPANDED_SLIDER_W_DP).coerceAtMost(width.toFloat()).coerceAtLeast(dp(80f))
            val frac = (abs(stretchY) / maxStretchY).coerceIn(0f, 1f)
            val w = baseW - maxShrinkX * frac
            val h = baseH + abs(stretchY)
            val l = (width - w) * 0.5f
            val t = (height - h) * 0.5f - stretchY * 0.35f
            boundsRect.set(l, t, l + w, t + h)
            return boundsRect
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val b = computeCapsuleBounds()
            val w = b.width()
            val h = b.height()
            if (w <= 0f || h <= 0f) return
            val inset = rimPaint.strokeWidth * 0.5f
            val r = (dp(IosControlSpec.RADIUS_EXPANDED_SLIDER_DP) - inset).coerceIn(0f, minOf(w, h) * 0.5f)
            buildSquirclePath(clipPath, b.left + inset, b.top + inset, b.right - inset, b.bottom - inset, r, 0.6f)

            canvas.save()
            canvas.clipPath(clipPath)
            trackPaint.color = IosSemanticColors.sliderTrackFill(isDark, tinted)
            fillPaint.color = IosSemanticColors.sliderActiveFill(isDark)
            canvas.drawRect(b, trackPaint)
            sheenPaint.shader = LinearGradient(
                b.left, b.top, b.left, b.bottom,
                intArrayOf(
                    Color.argb(if (isDark) 30 else 64, 255, 255, 255),
                    Color.argb(6, 255, 255, 255),
                    Color.argb(if (isDark) 14 else 28, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(b, sheenPaint)
            sheenPaint.shader = null

            val fillTop = b.bottom - h * progress
            if (fillTop < b.bottom) {
                canvas.drawRect(b.left, fillTop, b.right, b.bottom, fillPaint)
            }
            canvas.restore()

            val rimTop = if (isDark) 97 else 244
            val rimMid = if (isDark) 15 else 140
            val rimBot = if (isDark) 46 else 198
            rimPaint.strokeWidth = (if (isDark) dp(1f) else dp(1.25f)).coerceAtLeast(1f)
            if (!isDark) {
                rimPaint.shader = null
                val prevW = rimPaint.strokeWidth
                rimPaint.strokeWidth = dp(2.0f).coerceAtLeast(2f)
                rimPaint.color = Color.argb(26, 20, 26, 36)
                canvas.drawPath(clipPath, rimPaint)
                rimPaint.strokeWidth = prevW
            }
            rimPaint.shader = LinearGradient(
                b.left, b.top, b.right, b.bottom,
                intArrayOf(
                    Color.argb(rimTop, 255, 255, 255),
                    Color.argb(rimMid, 255, 255, 255),
                    Color.argb(rimBot, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(clipPath, rimPaint)
            rimPaint.shader = null

            val iconSz = dp(28f)
            val half = (iconSz * 0.5f).roundToInt()
            val cx = b.centerX()
            val cy = b.bottom - dp(28f) - iconSz * 0.5f
            val iconCol = if (fillTop <= cy) {
                IosControlSpec.COLOR_SLIDER_DARK_ICON
            } else {
                if (isDark) Color.argb(232, 255, 255, 255) else IosControlSpec.COLOR_DARK_INK
            }
            if (isVolume) {
                canvas.save()
                if (iconBounceScale != 1f) canvas.scale(iconBounceScale, iconBounceScale, cx, cy)
                drawDynamicVolumeIcon(canvas, cx, cy, iconSz, progress, iconCol)
                canvas.restore()
                return
            }
            val activeDr = iconDrawable
            activeDr.iconTint = iconCol
            activeDr.setBounds((cx - half).toInt(), (cy - half).toInt(), (cx + half).toInt(), (cy + half).toInt())
            canvas.save()
            val sunScale = (0.88f + 0.16f * progress) * iconBounceScale
            canvas.translate(cx, cy)
            canvas.rotate(progress * 65f)
            canvas.scale(sunScale, sunScale)
            canvas.translate(-cx, -cy)
            activeDr.draw(canvas)
            canvas.restore()
        }

        private fun drawDynamicVolumeIcon(canvas: Canvas, cx: Float, cy: Float, size: Float, p: Float, tint: Int) {
            val u = size / 24f
            canvas.save()
            canvas.translate(cx - 12f * u, cy - 12f * u)
            canvas.scale(u, u)
            speakerFillPaint.color = tint
            speakerPath.reset()
            speakerPath.moveTo(3.2f, 9.2f); speakerPath.lineTo(6.8f, 9.2f)
            speakerPath.lineTo(11.0f, 5.4f); speakerPath.lineTo(11.0f, 18.6f)
            speakerPath.lineTo(6.8f, 14.8f); speakerPath.lineTo(3.2f, 14.8f)
            speakerPath.close()
            canvas.drawPath(speakerPath, speakerFillPaint)
            val baseA = Color.alpha(tint)
            wavePaint.strokeWidth = 1.85f
            if (p <= 0.02f) {
                wavePaint.color = tint
                canvas.drawLine(14.5f, 9.2f, 19.8f, 14.5f, wavePaint)
                canvas.drawLine(19.8f, 9.2f, 14.5f, 14.5f, wavePaint)
            } else {
                val waves = floatArrayOf(
                    ((p - 0.02f) / 0.16f).coerceIn(0f, 1f),
                    ((p - 0.32f) / 0.20f).coerceIn(0f, 1f),
                    ((p - 0.64f) / 0.22f).coerceIn(0f, 1f)
                )
                val radii = floatArrayOf(3.2f, 6.0f, 8.8f)
                for (i in 0..2) {
                    val f = waves[i]
                    if (f > 0.02f) {
                        wavePaint.color = Color.argb((baseA * f).roundToInt().coerceIn(0, 255), Color.red(tint), Color.green(tint), Color.blue(tint))
                        val r = radii[i]
                        waveRect.set(11.6f - r, 12f - r, 11.6f + r, 12f + r)
                        canvas.drawArc(waveRect, -48f, 96f, false, wavePaint)
                    }
                }
            }
            canvas.restore()
        }

        private fun settleStretch() {
            stretchSpring.snapTo(stretchY)
            stretchSpring.setTarget(0f)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    stretchSpring.cancel()
                    downY = event.y
                    startProg = progress
                    lastEdgeBounce = 0
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val baseH = dp(IosControlSpec.EXPANDED_SLIDER_H_DP).coerceAtLeast(160f)
                    val raw = startProg + (downY - event.y) / baseH
                    val next = raw.coerceIn(0f, 1f)
                    progress = next
                    if (next <= 0.005f && lastEdgeBounce != -1) {
                        lastEdgeBounce = -1
                        triggerEndpointBounce()
                    } else if (next >= 0.995f && lastEdgeBounce != 1) {
                        lastEdgeBounce = 1
                        triggerEndpointBounce()
                    } else if (next in 0.04f..0.96f) {
                        lastEdgeBounce = 0
                    }
                    val over = when {
                        raw > 1f -> (raw - 1f) * baseH
                        raw < 0f -> raw * baseH
                        else -> 0f
                    }
                    stretchY = (over * 0.24f).coerceIn(-maxStretchY, maxStretchY)
                    onProgress(next, false)
                    val step = (next * 12f).roundToInt()
                    if (hapticsEnabled && step != lastStep) {
                        lastStep = step
                        val h = if (step == 0 || step == 12) {
                            if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE
                            else HapticFeedbackConstants.VIRTUAL_KEY
                        } else {
                            if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
                            else HapticFeedbackConstants.CLOCK_TICK
                        }
                        runCatching { performHapticFeedback(h) }
                    }
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    settleStretch()
                    onProgress(progress, true)
                    lastStep = -1
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun onDetachedFromWindow() {
            stretchSpring.cancel()
            bounceAnim?.cancel()
            super.onDetachedFromWindow()
        }
    }
}
