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
        onCleanup: () -> Unit = {}
    ): Dialog? {
        dismissActive()
        val candidates = intArrayOf(
            2009, // TYPE_KEYGUARD_DIALOG (floats over shade & lockscreen inside SystemUI)
            2020, // TYPE_VOLUME_OVERLAY
            2008, // TYPE_SYSTEM_DIALOG
            2038  // TYPE_APPLICATION_OVERLAY
        )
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
                dialog.window?.setType(t)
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
