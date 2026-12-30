package com.axionqs.bento.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

/**
 * Floating in-shade dialogs:
 *  - Axion 2.9 blurred Expanded Media Player popup
 * (Wi-Fi & Torch popups delegate directly to SystemUI's native dialogs via SystemUiBridge.)
 */
object SystemUiDialogs {

    private var activeDialogRef: WeakReference<Dialog>? = null
    private var activeCleanup: (() -> Unit)? = null

    fun dismissActive() {
        runCatching { activeCleanup?.invoke() }
        activeCleanup = null
        runCatching { activeDialogRef?.get()?.dismiss() }
        activeDialogRef = null
    }

    private fun buildDialogShell(context: Context): Dialog {
        return Dialog(context, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setCanceledOnTouchOutside(true)
            window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0.50f)
                val dm = context.resources.displayMetrics
                val d = dm.density
                val isLandscape = dm.widthPixels > dm.heightPixels
                val maxW = ((if (isLandscape) 600f else 420f) * d).roundToInt()
                val w = (dm.widthPixels * if (isLandscape) 0.72f else 0.90f).roundToInt().coerceAtMost(maxW)
                setLayout(w, WindowManager.LayoutParams.WRAP_CONTENT)
            }
        }
    }

    private fun showDialogSafely(
        context: Context,
        cardBuilder: (Dialog) -> View,
        onShown: (Dialog) -> Unit = {},
        onCleanup: () -> Unit = {},
        useActivityWindow: Boolean = false
    ): Dialog? {
        dismissActive()
        val candidates = if (useActivityWindow) {
            intArrayOf(WindowManager.LayoutParams.TYPE_APPLICATION)
        } else {
            intArrayOf(
                2009, // TYPE_KEYGUARD_DIALOG (floats over shade & lockscreen inside SystemUI)
                2020, // TYPE_VOLUME_OVERLAY
                2008, // TYPE_SYSTEM_DIALOG
                2038  // TYPE_APPLICATION_OVERLAY
            )
        }
        for (t in candidates) {
            val dialog = buildDialogShell(context)
            var cleaned = false
            val cleanupOnce = {
                if (!cleaned) {
                    cleaned = true
                    runCatching { onCleanup() }
                    if (activeDialogRef?.get() === dialog) {
                        activeDialogRef = null
                        activeCleanup = null
                    }
                }
            }
            dialog.setOnDismissListener { cleanupOnce() }
            val ok = runCatching {
                dialog.setContentView(cardBuilder(dialog))
                if (!useActivityWindow) dialog.window?.setType(t)
                dialog.show()
                true
            }.getOrDefault(false)
            if (ok) {
                activeDialogRef = WeakReference(dialog)
                activeCleanup = cleanupOnce
                runCatching { onShown(dialog) }
                return dialog
            } else {
                cleanupOnce()
            }
        }
        return null
    }

    /**
     * AxionOS 2.9 Expanded Media Player Popup:
     *   - FLAG_BLUR_BEHIND (radius 90px, dim 0.25f) when cross-window blur is enabled,
     *     falling back cleanly to dim 0.65f + solid card when blur is off.
     *   - Adaptive portrait (32dp radius, 420dp max) and landscape (28dp radius, 640dp max) layouts.
     *   - Large cover art, seek bar + timestamps, Prev / Play-Pause pill / Next,
     *     inline Media Volume slider, Output switcher, and Open App button.
     */
    fun showExpandedMediaDialog(
        context: Context,
        readMedia: () -> com.axionqs.bento.hook.MediaUiState,
        readVolume: () -> Float,
        onVolumeChange: (Float) -> Unit,
        onPrev: () -> Unit,
        onPlayPause: () -> Unit,
        onNext: () -> Unit,
        onSeekTo: (Long) -> Unit,
        onOutput: () -> Unit,
        onOpenApp: () -> Unit,
        accentColor: Int = Color.parseColor("#B7DEFA"),
        activeIconColor: Int = Color.parseColor("#0E1A22"),
        trimLetterbox: Boolean = true,
        hapticsEnabled: Boolean = true
    ) {
        val d = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).roundToInt()
        fun dpF(v: Int) = v * d

        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var alive = false
        var lastArtGen = -1
        var lastArtSize = 0
        var lastDurationMs = 0L
        var isSeeking = false
        var isVolDragging = false
        var syncState: (() -> Unit)? = null

        val tick = object : Runnable {
            override fun run() {
                if (!alive) return
                runCatching { syncState?.invoke() }
                handler.postDelayed(this, 850L)
            }
        }

        val blurOn = com.axionqs.bento.config.QsConfig.isWindowBlurEnabled(context)
        val dm = context.resources.displayMetrics
        val isLandscape = dm.widthPixels > dm.heightPixels
        val dark = com.axionqs.bento.config.QsConfig.isDarkUi(context)
        val cardBg = if (blurOn) {
            Color.argb(168, if (dark) 18 else 238, if (dark) 26 else 242, if (dark) 31 else 246)
        } else {
            Color.parseColor(if (dark) "#F5172228" else "#F5EEF3F6")
        }
        val fgColor = Color.parseColor(if (dark) "#F2F7FA" else "#101A20")
        val subColor = Color.parseColor(if (dark) "#A3B8C2" else "#4C616B")
        val chipBg = Color.argb(if (dark) 42 else 28, if (dark) 255 else 0, if (dark) 255 else 0, if (dark) 255 else 0)

        showDialogSafely(
            context = context,
            cardBuilder = { dialog ->
                val root = LinearLayout(context).apply {
                    orientation = if (isLandscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                    gravity = if (isLandscape) Gravity.CENTER_VERTICAL else Gravity.NO_GRAVITY
                    background = GradientDrawable().apply {
                        setColor(cardBg)
                        cornerRadius = dpF(if (isLandscape) 28 else 32)
                        setStroke(dp(1), Color.argb(if (dark) 45 else 30, 255, 255, 255))
                    }
                    setPadding(dp(20), dp(18), dp(20), dp(18))
                }

                val artSz = if (isLandscape) {
                    (minOf(dm.heightPixels - dp(120), (dm.widthPixels * 0.30f).roundToInt())).coerceIn(dp(116), dp(200))
                } else {
                    (minOf(dm.widthPixels - dp(96), (dm.heightPixels * 0.34f).roundToInt())).coerceIn(dp(160), dp(280))
                }
                val artView = ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = GradientDrawable().apply {
                        setColor(chipBg)
                        cornerRadius = dpF(if (isLandscape) 20 else 24)
                    }
                    clipToOutline = true
                }

                val infoCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                }

                // Header bar (title + Output + Open App)
                val headRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                headRow.addView(TextView(context).apply {
                    text = "Media player"
                    setTextColor(fgColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                headRow.addView(makePill(context, "Output", chipBg, fgColor, dpF(999), hapticsEnabled) {
                    dialog.dismiss()
                    onOutput()
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(6) })
                headRow.addView(makePill(context, "Open", accentColor, activeIconColor, dpF(999), hapticsEnabled) {
                    dialog.dismiss()
                    onOpenApp()
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)))

                if (isLandscape) {
                    root.addView(artView, LinearLayout.LayoutParams(artSz, artSz).apply { marginEnd = dp(20) })
                    infoCol.addView(headRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
                } else {
                    root.addView(headRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) })
                    val artWrap = FrameLayout(context)
                    artWrap.addView(artView, FrameLayout.LayoutParams(artSz, artSz, Gravity.CENTER))
                    root.addView(artWrap, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(14) })
                }

                val titleTv = TextView(context).apply {
                    text = "No media playing"
                    setTextColor(fgColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                val artistTv = TextView(context).apply {
                    text = ""
                    setTextColor(subColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                infoCol.addView(titleTv)
                infoCol.addView(artistTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(2); bottomMargin = dp(10)
                })

                val timeRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                val elapsedTv = TextView(context).apply {
                    text = "0:00"; setTextColor(subColor); setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                }
                val durTv = TextView(context).apply {
                    text = "0:00"; setTextColor(subColor); setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                }
                timeRow.addView(elapsedTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                timeRow.addView(durTv)

                val seekBar = SeekBar(context).apply {
                    max = 1000
                    runCatching {
                        progressTintList = android.content.res.ColorStateList.valueOf(accentColor)
                        thumbTintList = android.content.res.ColorStateList.valueOf(accentColor)
                        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.argb(80, 140, 165, 178))
                    }
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                            if (fromUser && lastDurationMs > 0L) {
                                elapsedTv.text = formatPopupTime((lastDurationMs * progress) / 1000L)
                            }
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) { isSeeking = true }
                        override fun onStopTrackingTouch(sb: SeekBar?) {
                            isSeeking = false
                            if (lastDurationMs > 0L) {
                                onSeekTo((lastDurationMs * (sb?.progress ?: 0)) / 1000L)
                                handler.postDelayed({ syncState?.invoke() }, 180L)
                            }
                        }
                    })
                }
                infoCol.addView(seekBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                infoCol.addView(timeRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                })

                // Transport buttons
                val ctrlRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                }
                fun iconBtn(icon: BentoIcon, sz: Int, bg: Int, tint: Int, action: () -> Unit): FrameLayout {
                    return FrameLayout(context).apply {
                        background = GradientDrawable().apply { setColor(bg); cornerRadius = 999f }
                        addView(ImageView(context).apply {
                            setImageDrawable(BentoIconDrawable.forContext(context, icon, tint))
                        }, FrameLayout.LayoutParams(dp(sz), dp(sz), Gravity.CENTER))
                        BentoMotion.attachSpringPress(this, 0.90f, { hapticsEnabled }, BentoMotion.HapticKind.TICK)
                        setOnClickListener {
                            BentoMotion.pulsePop(this)
                            if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                            action()
                            handler.postDelayed({ syncState?.invoke() }, 180L)
                        }
                    }
                }
                val prevView = iconBtn(BentoIcon.PREV, 22, chipBg, fgColor, onPrev)
                val playIcon = ImageView(context).apply {
                    setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.PLAY, activeIconColor))
                }
                val playView = FrameLayout(context).apply {
                    background = GradientDrawable().apply { setColor(accentColor); cornerRadius = 999f }
                    addView(playIcon, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
                    BentoMotion.attachSpringPress(this, 0.90f, { hapticsEnabled }, BentoMotion.HapticKind.TICK)
                    setOnClickListener {
                        BentoMotion.pulsePop(this)
                        if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                        onPlayPause()
                        handler.postDelayed({ syncState?.invoke() }, 180L)
                    }
                }
                val nextView = iconBtn(BentoIcon.NEXT, 22, chipBg, fgColor, onNext)
                ctrlRow.addView(prevView, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(18) })
                ctrlRow.addView(playView, LinearLayout.LayoutParams(dp(64), dp(50)))
                ctrlRow.addView(nextView, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginStart = dp(18) })
                infoCol.addView(ctrlRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(14)
                })

                // Inline Volume row (matching Axion 2.9 PopupVolumeRow)
                val volRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val volIconLow = ImageView(context).apply {
                    setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.VOLUME_MUTE, subColor))
                }
                val volSeek = SeekBar(context).apply {
                    max = 100
                    progress = (readVolume() * 100f).roundToInt().coerceIn(0, 100)
                    runCatching {
                        progressTintList = android.content.res.ColorStateList.valueOf(accentColor)
                        thumbTintList = android.content.res.ColorStateList.valueOf(accentColor)
                        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.argb(80, 140, 165, 178))
                    }
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                            if (fromUser) onVolumeChange(p / 100f)
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) { isVolDragging = true }
                        override fun onStopTrackingTouch(sb: SeekBar?) { isVolDragging = false }
                    })
                }
                val volIconHigh = ImageView(context).apply {
                    setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.VOLUME, subColor))
                }
                volRow.addView(volIconLow, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(6) })
                volRow.addView(volSeek, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                volRow.addView(volIconHigh, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(6) })
                infoCol.addView(volRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

                root.addView(
                    infoCol,
                    if (isLandscape) LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    else LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                )

                syncState = {
                    val m = readMedia()
                    titleTv.text = m.title?.takeIf { it.isNotBlank() } ?: "No media playing"
                    artistTv.text = m.artist.orEmpty()
                    artistTv.visibility = if (artistTv.text.isNullOrBlank()) View.GONE else View.VISIBLE
                    playIcon.setImageDrawable(
                        BentoIconDrawable.forContext(context, if (m.playing) BentoIcon.PAUSE else BentoIcon.PLAY, activeIconColor)
                    )
                    lastDurationMs = m.durationMs.coerceAtLeast(0L)
                    if (!isSeeking) {
                        seekBar.isEnabled = lastDurationMs > 0L
                        seekBar.progress = if (lastDurationMs > 0L) ((m.positionMs * 1000L) / lastDurationMs).toInt().coerceIn(0, 1000) else 0
                        elapsedTv.text = formatPopupTime(m.positionMs.coerceAtLeast(0L))
                        durTv.text = formatPopupTime(lastDurationMs)
                    }
                    if (!isVolDragging) {
                        volSeek.progress = (readVolume() * 100f).roundToInt().coerceIn(0, 100)
                    }
                    val bmp = m.art
                    if (bmp != null && !bmp.isRecycled) {
                        val gen = runCatching { bmp.generationId }.getOrDefault(System.identityHashCode(bmp))
                        val sz = bmp.width * 31 + bmp.height
                        if (gen != lastArtGen || sz != lastArtSize) {
                            lastArtGen = gen; lastArtSize = sz
                            val proc = MediaArtUtils.process(bmp, trimLetterbox, cardBg)
                            artView.setPadding(0, 0, 0, 0)
                            artView.setImageBitmap(proc.croppedThumb)
                        }
                    } else if (lastArtGen != 0) {
                        lastArtGen = 0; lastArtSize = 0
                        val p = dp(36)
                        artView.setPadding(p, p, p, p)
                        artView.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.MUSIC, fgColor))
                    }
                }
                syncState?.invoke()

                val scrollWrap = ScrollView(context).apply {
                    addView(root, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
                }
                scrollWrap
            },
            onShown = { dialog ->
                // Apply AxionOS 2.9 window blur behind (radius 90px, dim 0.25f) when supported
                runCatching {
                    dialog.window?.let { win ->
                        val maxW = dp(if (isLandscape) 640 else 420)
                        val targetW = (dm.widthPixels * 0.90f).roundToInt().coerceAtMost(maxW)
                        win.setLayout(targetW, WindowManager.LayoutParams.WRAP_CONTENT)
                        if (blurOn && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            win.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                            win.attributes = win.attributes.apply { blurBehindRadius = 90 }
                            win.setDimAmount(0.25f)
                        } else {
                            win.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                            win.setDimAmount(0.65f)
                        }
                    }
                }
                alive = true
                handler.postDelayed(tick, 850L)
            },
            onCleanup = {
                alive = false
                handler.removeCallbacks(tick)
            }
        )
    }

    /**
     * SystemUI-matched Torch Intensity Dialog (PixelOS 17 / Material 3 Expressive):
     *   - Uses exact QsPalette + FLAG_BLUR_BEHIND (API 31+) so it feels like a native OS sheet.
     *   - M3 Expressive segmented horizontal capsule slider with curve-aware detached pill thumb,
     *     discrete hardware step dots (when maxLevel in 2..10), and per-step CLOCK_TICK haptics.
     *   - Dragging down to 0 turns Torch OFF; dragging across 1..maxLevel calls Camera2 strength live.
     *   - When hardware only supports ON/OFF (maxLevel <= 1), honestly shows single-level toggle state.
     */
    fun showTorchIntensityDialog(
        context: Context,
        palette: com.axionqs.bento.config.QsPalette,
        maxLevel: Int,
        initialLevel: Int,
        isCurrentlyOn: () -> Boolean,
        onSetLevel: (Int) -> Unit,
        onSavePreferredPercent: (Int) -> Unit = {},
        hapticsEnabled: Boolean = true,
        useActivityWindow: Boolean = false,
        onDismiss: () -> Unit = {}
    ) {
        val d = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).roundToInt()
        fun dpF(v: Int) = v * d

        val safeMax = maxLevel.coerceAtLeast(1)
        val hasLevels = safeMax > 1
        var curLevel = if (isCurrentlyOn()) initialLevel.coerceIn(1, safeMax) else 0
        var lastPreferred = initialLevel.coerceIn(1, safeMax)

        val blurOn = com.axionqs.bento.config.QsConfig.isWindowBlurEnabled(context)
        val dm = context.resources.displayMetrics
        val isLandscape = dm.widthPixels > dm.heightPixels
        val dark = palette.isDark
        val accent = palette.accent
        val activeIcon = palette.activeIcon
        val fg = palette.primaryText
        val sub = palette.secondaryText
        val cardBg = if (blurOn) {
            Color.argb(if (dark) 196 else 218, if (dark) 20 else 242, if (dark) 26 else 245, if (dark) 32 else 250)
        } else {
            Color.parseColor(if (dark) "#F5192127" else "#F7F2F6FA")
        }
        val trackBg = Color.argb(if (dark) 54 else 38, Color.red(fg), Color.green(fg), Color.blue(fg))
        val chipBg = palette.dialogChipBg
        val strokeCol = if (dark) Color.argb(46, 255, 255, 255) else Color.argb(32, 17, 28, 34)

        showDialogSafely(
            context = context,
            useActivityWindow = useActivityWindow,
            onCleanup = onDismiss,
            cardBuilder = { dialog ->
                val root = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    background = GradientDrawable().apply {
                        setColor(cardBg)
                        cornerRadius = dpF(28)
                        setStroke(dp(1).coerceAtLeast(1), strokeCol)
                    }
                    setPadding(dp(24), dp(24), dp(24), dp(20))
                }

                // Icon halo badge (scales warm glow alpha with Torch brightness!)
                val iconDrawable = BentoIconDrawable.forContext(context, BentoIcon.FLASHLIGHT, fg)
                val iconHalo = FrameLayout(context).apply {
                    addView(ImageView(context).apply {
                        setImageDrawable(iconDrawable)
                    }, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
                }
                root.addView(iconHalo, LinearLayout.LayoutParams(dp(56), dp(56)).apply {
                    bottomMargin = dp(12)
                })

                // Title & live readout
                val titleTv = TextView(context).apply {
                    text = "Flashlight"
                    setTextColor(fg)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                    gravity = Gravity.CENTER
                }
                root.addView(titleTv)

                val statusTv = TextView(context).apply {
                    setTextColor(sub)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    gravity = Gravity.CENTER
                }
                root.addView(statusTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(2)
                    bottomMargin = dp(20)
                })

                var sliderView: TorchIntensitySliderView? = null
                val toggleBtn = makePill(context, "Turn on", chipBg, fg, dpF(999), hapticsEnabled) { }

                fun updateUi(level: Int) {
                    val on = level > 0
                    val frac = if (on) level.toFloat() / safeMax.toFloat() else 0f
                    val haloAlpha = if (on) (145 + (frac * 110f).roundToInt()).coerceIn(145, 255) else 255
                    val haloBg = if (on) com.axionqs.bento.config.QsConfig.applyAlpha(accent, haloAlpha) else chipBg
                    iconHalo.background = GradientDrawable().apply {
                        setColor(haloBg)
                        cornerRadius = 999f
                        if (on) {
                            setStroke(dp(3), com.axionqs.bento.config.QsConfig.applyAlpha(accent, (frac * 95f).roundToInt()))
                        }
                    }
                    iconDrawable.iconTint = if (on) activeIcon else fg
                    iconDrawable.cutoutColor = haloBg
                    iconDrawable.invalidateSelf()

                    statusTv.text = when {
                        !on -> "Off"
                        hasLevels -> "${(frac * 100f).roundToInt()}%  ·  Level $level of $safeMax"
                        else -> "On"
                    }
                    statusTv.setTextColor(if (on) accent else sub)
                    toggleBtn.text = if (on) "Turn off" else "Turn on"
                    toggleBtn.background = GradientDrawable().apply {
                        setColor(if (on) Color.argb(46, Color.red(accent), Color.green(accent), Color.blue(accent)) else chipBg)
                        cornerRadius = dpF(999)
                    }
                    toggleBtn.setTextColor(if (on) accent else fg)
                    sliderView?.setProgressSilently(frac)
                }

                if (hasLevels) {
                    val sv = TorchIntensitySliderView(context).apply {
                        this.accentColor = accent
                        this.trackColor = trackBg
                        this.dotColor = if (dark) Color.argb(110, 255, 255, 255) else Color.argb(95, 17, 28, 34)
                        this.dotOnFillColor = com.axionqs.bento.config.QsConfig.applyAlpha(activeIcon, 120)
                        this.maxSteps = safeMax
                        this.hapticsEnabled = hapticsEnabled
                        this.onStepChanged = { step ->
                            val clamped = step.coerceIn(0, safeMax)
                            if (clamped != curLevel) {
                                curLevel = clamped
                                if (clamped > 0) lastPreferred = clamped
                                onSetLevel(clamped)
                                updateUi(clamped)
                            }
                        }
                        this.onDragEnd = {
                            if (lastPreferred > 0) {
                                val pct = ((lastPreferred.toFloat() / safeMax.toFloat()) * 100f).roundToInt().coerceIn(10, 100)
                                onSavePreferredPercent(pct)
                            }
                        }
                    }
                    sliderView = sv
                    root.addView(sv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52)).apply {
                        bottomMargin = dp(8)
                    })

                    val scaleLabels = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                    }
                    scaleLabels.addView(TextView(context).apply {
                        text = "Off"
                        setTextColor(sub)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    scaleLabels.addView(TextView(context).apply {
                        text = "Max"
                        setTextColor(sub)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        gravity = Gravity.END
                    })
                    root.addView(scaleLabels, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(18)
                    })
                } else {
                    val info = TextView(context).apply {
                        text = "This device's camera flash supports ON / OFF only (no hardware brightness levels)."
                        setTextColor(sub)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        gravity = Gravity.CENTER
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        background = GradientDrawable().apply {
                            setColor(chipBg)
                            cornerRadius = dpF(16)
                        }
                    }
                    root.addView(info, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(18)
                    })
                }

                // Bottom action bar: Turn on/off | Done
                toggleBtn.setOnClickListener {
                    BentoMotion.pulsePop(toggleBtn)
                    if (hapticsEnabled) BentoMotion.performHaptic(toggleBtn, BentoMotion.HapticKind.TOGGLE_ON)
                    val target = if (curLevel > 0) 0 else lastPreferred.coerceIn(1, safeMax)
                    curLevel = target
                    onSetLevel(target)
                    updateUi(target)
                }
                val doneBtn = makePill(context, "Done", accent, activeIcon, dpF(999), hapticsEnabled) {
                    dialog.dismiss()
                }
                val btnRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                btnRow.addView(toggleBtn, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
                btnRow.addView(doneBtn, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(8) })
                root.addView(btnRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

                updateUi(curLevel)
                root
            },
            onShown = { dialog ->
                runCatching {
                    dialog.window?.let { win ->
                        val maxW = dp(if (isLandscape) 380 else 340)
                        val targetW = (dm.widthPixels * if (isLandscape) 0.56f else 0.86f).roundToInt().coerceAtMost(maxW)
                        win.setLayout(targetW, WindowManager.LayoutParams.WRAP_CONTENT)
                        if (blurOn && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            win.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                            win.attributes = win.attributes.apply { blurBehindRadius = 90 }
                            win.setDimAmount(0.28f)
                        } else {
                            win.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                            win.setDimAmount(0.56f)
                        }
                    }
                }
            }
        )
    }

    /**
     * Pure-Canvas Material 3 Expressive horizontal slider matching PixelOS 17's
     * Flashlight strength slider and Bento's VerticalSliderView (Style 1).
     */
    private class TorchIntensitySliderView(context: Context) : View(context) {
        private val d = context.resources.displayMetrics.density
        private fun dp(v: Float): Float = v * d

        var accentColor: Int = Color.parseColor("#B7DEFA")
        var trackColor: Int = Color.argb(60, 255, 255, 255)
        var dotColor: Int = Color.argb(120, 255, 255, 255)
        var dotOnFillColor: Int = Color.argb(120, 14, 26, 34)
        var maxSteps: Int = 5
        var hapticsEnabled: Boolean = true
        var onStepChanged: ((Int) -> Unit)? = null
        var onDragEnd: (() -> Unit)? = null

        private var progress: Float = 0f
        private var lastStep: Int = -1
        private val fillPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val trackPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val dotPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val segRect = android.graphics.RectF()
        private val segPath = android.graphics.Path()
        private val radii = FloatArray(8)

        fun setProgressSilently(frac: Float) {
            val c = frac.coerceIn(0f, 1f)
            if (kotlin.math.abs(c - progress) > 0.001f) {
                progress = c
                lastStep = (c * maxSteps).roundToInt().coerceIn(0, maxSteps)
                invalidate()
            }
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val outerR = (h / 2f).coerceAtMost(dp(26f))
            val innerR = dp(4f)
            val gap = dp(6f)
            val thumbW = dp(4.5f)
            val edgePad = dp(3f)
            val minC = edgePad + thumbW / 2f
            val maxC = (w - edgePad - thumbW / 2f).coerceAtLeast(minC)
            val tc = minC + (maxC - minC) * progress

            fillPaint.color = accentColor
            trackPaint.color = trackColor

            val actR = (tc - thumbW / 2f - gap).coerceAtLeast(0f)
            val inactL = (tc + thumbW / 2f + gap).coerceAtMost(w)

            if (actR > 1f) {
                radii[0] = outerR; radii[1] = outerR
                radii[2] = innerR; radii[3] = innerR
                radii[4] = innerR; radii[5] = innerR
                radii[6] = outerR; radii[7] = outerR
                segRect.set(0f, 0f, actR, h)
                segPath.reset(); segPath.addRoundRect(segRect, radii, android.graphics.Path.Direction.CW)
                canvas.drawPath(segPath, fillPaint)
            }
            if (inactL < w - 1f) {
                radii[0] = innerR; radii[1] = innerR
                radii[2] = outerR; radii[3] = outerR
                radii[4] = outerR; radii[5] = outerR
                radii[6] = innerR; radii[7] = innerR
                segRect.set(inactL, 0f, w, h)
                segPath.reset(); segPath.addRoundRect(segRect, radii, android.graphics.Path.Direction.CW)
                canvas.drawPath(segPath, trackPaint)
            }

            // Discrete hardware stop dots (PixelOS 17 flashlight slider parity)
            if (maxSteps in 2..10) {
                val dotR = dp(2.2f)
                for (i in 1..maxSteps) {
                    val f = i.toFloat() / maxSteps.toFloat()
                    val dx = minC + (maxC - minC) * f
                    if (kotlin.math.abs(dx - tc) < gap + thumbW) continue
                    dotPaint.color = if (dx < tc) dotOnFillColor else dotColor
                    canvas.drawCircle(dx, h / 2f, dotR, dotPaint)
                }
            }

            // Detached thumb pill with curve-aware vertical inset
            val distEdge = minOf(tc, w - tc)
            val curveInset = if (distEdge < outerR) {
                val dy = outerR - distEdge
                outerR - kotlin.math.sqrt((outerR * outerR - dy * dy).coerceAtLeast(0f))
            } else 0f
            val ti = (dp(1.5f) + curveInset).coerceAtMost(h * 0.28f)
            segRect.set(tc - thumbW / 2f, ti, tc + thumbW / 2f, h - ti)
            canvas.drawRoundRect(segRect, thumbW / 2f, thumbW / 2f, fillPaint)
        }

        override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
            val w = width.toFloat().coerceAtLeast(1f)
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    applyTouchX(event.x, w)
                    return true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    applyTouchX(event.x, w)
                    return true
                }
                android.view.MotionEvent.ACTION_UP -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    onDragEnd?.invoke()
                    return true
                }
                android.view.MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        private fun applyTouchX(x: Float, w: Float) {
            val pad = dp(6f)
            val raw = ((x - pad) / (w - pad * 2f).coerceAtLeast(1f)).coerceIn(0f, 1f)
            val step = (raw * maxSteps).roundToInt().coerceIn(0, maxSteps)
            progress = step.toFloat() / maxSteps.toFloat()
            invalidate()
            if (step != lastStep) {
                lastStep = step
                if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                onStepChanged?.invoke(step)
            }
        }
    }

    private fun formatPopupTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val min = totalSec / 60L
        val sec = totalSec % 60L
        return String.format(java.util.Locale.US, "%d:%02d", min, sec)
    }

    private fun makePill(
        context: Context,
        label: String,
        bgColor: Int,
        fgColor: Int,
        radius: Float,
        hapticsEnabled: Boolean,
        onClick: (View) -> Unit
    ): Button =
        Button(context).apply {
            text = label
            isAllCaps = false
            setTextColor(fgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            val d = context.resources.displayMetrics.density
            setPadding((16 * d).roundToInt(), 0, (16 * d).roundToInt(), 0)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = radius
            }
            BentoMotion.attachSpringPress(this, 0.92f, { hapticsEnabled })
            setOnClickListener { onClick(this) }
        }
}
