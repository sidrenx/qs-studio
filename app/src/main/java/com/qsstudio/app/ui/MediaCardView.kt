package com.qsstudio.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 2x2 / 4x2 Media Card with 6 modern styles & auto-trimmed edge-to-edge artwork:
 *   0 = Pixel Squiggly (Full art + top app icon/title/output + right-center vibrant Play pill + bottom wavy seek bar)
 *   1 = Showcase       (Full clean edge-to-edge art + bottom gradient scrim)
 *   2 = Split Banner   (Top pure unobstructed thumbnail window + bottom solid deck)
 *   3 = Minimal Glass  (Soft blurred backdrop + crisp rounded-square thumbnail top-left)
 *   4 = Vinyl Disc     (Clean dark card + circular glossy vinyl disc + side title/artist)
 *   5 = Ambient Glow   (Dominant art-tinted card + rounded thumb beside text + accent Play pill)
 */
class MediaCardView(context: Context) : FrameLayout(context) {

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private fun dpI(v: Float) = (v * density).roundToInt()

    var cornerRadiusPx: Float = dp(28f)
        set(value) { field = value; invalidate() }

    var surfaceColor: Int = Color.parseColor("#DC1A2328")
        set(value) { field = value; bgPaint.color = value; invalidate() }

    var cardPaddingPx: Int = dpI(14f)
        set(value) {
            field = value
            rebuildStructure()
        }

    var accentColor: Int = Color.parseColor("#B7DEFA")
        set(value) {
            field = value
            seekBarView.fillColor = value
            updatePlayButtonAppearance()
            invalidate()
        }

    var activeIconColor: Int = Color.parseColor("#0E1A22")
        set(value) {
            field = value
            updatePlayButtonAppearance()
        }

    var hapticsEnabled: Boolean = true
        set(value) {
            field = value
            seekBarView.hapticsEnabled = value
        }

    val isSeekDragging: Boolean get() = seekBarView.isDragging

    var mediaStyle: Int = 0
        set(value) {
            val clamped = value.coerceIn(0, 6)
            if (field != clamped) {
                field = clamped
                lastGradientStyle = -1
                rebuildStructure()
                applyCurrentArt()
                invalidate()
            }
        }

    var artDimPercent: Int = 42
        set(value) {
            field = value.coerceIn(0, 90)
            lastGradientDim = -1
            invalidate()
        }

    var showSeekBar: Boolean = true
        set(value) {
            field = value
            updateSeekVisibility()
        }

    var trimLetterbox: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                processedArt = albumArt?.let { MediaArtUtils.process(it, value, surfaceColor) }
                applyCurrentArt()
                updatePlayButtonAppearance()
                invalidate()
            }
        }

    var isPlaying: Boolean = false
        set(value) {
            val changed = field != value
            field = value
            seekBarView.isPlaying = value
            if (changed) updatePlayButtonAppearance()
        }

    var primaryTextColor: Int = Color.parseColor("#F2F7FA")
        set(value) {
            field = value
            syncStyle0Colors()
            updatePlayButtonAppearance()
        }

    var secondaryTextColor: Int = Color.parseColor("#A9BBC4")
        set(value) {
            field = value
            syncStyle0Colors()
            elapsedView.setTextColor(value)
            durationView.setTextColor(value)
        }

    // Customizable Play/Pause button (smaller sleeker defaults)
    var playBtnIconSizePx: Int = dpI(16f)
    var playBtnWidthPx: Int = dpI(34f)
    var playBtnHeightPx: Int = dpI(28f)
    var playBtnRadiusPx: Float = dp(9f)
    var playBtnBorderWidthPx: Int = 0
    var playBtnBorderColor: Int = Color.argb(160, 255, 255, 255)
    var playBtnPos: Int = 0
    var playBtnOffsetXPx: Int = 0
    var playBtnOffsetYPx: Int = dpI(4f)
    var accidentalTouchGuard: Boolean = true
        set(value) {
            field = value
            seekBarView.accidentalTouchGuard = value
        }

    var iosDark: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                if (mediaStyle == 6) {
                    val fgCol = if (value) Color.WHITE else com.qsstudio.app.config.IosSemanticColors.darkInk()
                    val badgeBgCol = if (value) Color.argb(46, 255, 255, 255) else Color.argb(34, 28, 30, 36)
                    outputBtn.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(badgeBgCol)
                    }
                    seekBarView.fillColor = fgCol
                    applyCurrentArt()
                    syncStyle0Colors()
                    updatePlayButtonAppearance()
                    invalidate()
                }
            }
        }

    var iosTinted: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (mediaStyle == 6) invalidate()
            }
        }

    private var iosCardPressed: Boolean = false
    private val iosSheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iosRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val iosRimPath = Path()
    private val iosRimMatrix = Matrix()
    private var lastIosCacheW = -1f
    private var lastIosCacheH = -1f
    private var lastIosCacheDark = true
    private var waveLoopScheduled = false
    private val iosAirPlayWaveDrawable by lazy { IosAirPlayWaveDrawable(density) }

    fun applyPlayBtnConfig(cfg: com.qsstudio.app.config.QsConfig) {
        playBtnIconSizePx = dpI(cfg.mediaPlayBtnIconSize.toFloat())
        playBtnWidthPx = dpI(cfg.mediaPlayBtnWidth.toFloat())
        playBtnHeightPx = dpI(cfg.mediaPlayBtnHeight.toFloat())
        playBtnRadiusPx = dp(cfg.mediaPlayBtnRadius.toFloat())
        playBtnBorderWidthPx = if (cfg.mediaPlayBtnBorderWidth > 0) dpI(cfg.mediaPlayBtnBorderWidth.toFloat()).coerceAtLeast(1) else 0
        val bCol = com.qsstudio.app.config.QsConfig.parseColorSafe(cfg.mediaPlayBtnBorderColor, Color.WHITE)
        playBtnBorderColor = com.qsstudio.app.config.QsConfig.applyAlpha(bCol, cfg.mediaPlayBtnBorderAlpha)
        playBtnPos = cfg.mediaPlayBtnPos
        playBtnOffsetXPx = dpI(cfg.mediaPlayBtnOffsetX.toFloat())
        playBtnOffsetYPx = dpI(cfg.mediaPlayBtnOffsetY.toFloat())
        rebuildStructure()
    }

    var onPrevClick: (() -> Unit)? = null
    var onPlayPauseClick: (() -> Unit)? = null
    var onNextClick: (() -> Unit)? = null
    var onOutputClick: (() -> Unit)? = null
    var onCardClick: (() -> Unit)? = null
    var onCardLongClick: (() -> Unit)? = null
    var onSeekTo: ((Long) -> Unit)? = null

    private var currentDurationMs: Long = 0L
    private var hasTrack: Boolean = false
    private var albumArt: Bitmap? = null
    private var processedArt: MediaArtUtils.ProcessedArt? = null
    private var currentPackageName: String? = null
    private var lastTitle: String? = null
    private var lastArtist: String? = null
    private var lastArtId: Int = 0
    private var lastArtGen: Int = 0
    private var lastVibrantColor: Int = 0
    private var mediaInitialized: Boolean = false

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surfaceColor }
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val softPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { isDither = true }
    private val overlayPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipPath = Path()
    private val rect = RectF()
    private val bannerRect = RectF()
    private val srcRect = Rect()
    private val dstRect = Rect()
    private val spindlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lastGradientH = -1f
    private var lastGradientW = -1f
    private var lastGradientDim = -1
    private var lastGradientStyle = -1
    private var lastGradientSurface = 0
    private var lastVinylDom = 0
    private var topGradient: LinearGradient? = null
    private var bottomGradient: LinearGradient? = null
    private var vinylGradient: LinearGradient? = null

    companion object {
        private val sharedAppIconCache = java.util.concurrent.ConcurrentHashMap<String, Drawable>()
    }

    private val rootFrame = FrameLayout(context)

    private val appIconBadge = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
    }

    private val thumbView = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        clipToOutline = true
        outlineProvider = ViewOutlineProvider.BACKGROUND
    }

    private val discHolder = FrameLayout(context)

    private val outputBtn = ImageView(context).apply {
        setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.PHONE_DEVICE, primaryTextColor))
        val p = dpI(5.5f)
        setPadding(p, p, p, p)
        BentoMotion.attachSpringPress(this, 0.86f, { hapticsEnabled }, BentoMotion.HapticKind.TICK)
        setOnClickListener {
            BentoMotion.pulsePop(this)
            onOutputClick?.invoke()
        }
    }

    private val titleView = TextView(context).apply {
        text = "No media playing"
        setTextColor(primaryTextColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        isSingleLine = true
    }

    private val artistView = TextView(context).apply {
        text = ""
        setTextColor(secondaryTextColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        isSingleLine = true
        visibility = View.GONE
    }

    private val elapsedView = TextView(context).apply {
        text = "0:00"
        setTextColor(secondaryTextColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
    }

    private val durationView = TextView(context).apply {
        text = "0:00"
        setTextColor(secondaryTextColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
    }

    private val seekBarView = WavySeekBar(context).apply {
        fillColor = accentColor
        onSeekRelease = { fraction ->
            if (currentDurationMs > 0L) {
                val target = (currentDurationMs * fraction).toLong()
                elapsedView.text = formatTime(target)
                onSeekTo?.invoke(target)
            }
        }
    }

    private val timesRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }

    private val seekRow = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
    }

    private val prevBtn = makeControlBtn(BentoIcon.PREV) { onPrevClick?.invoke() }
    private val playBtn = makeControlBtn(BentoIcon.PLAY) { onPlayPauseClick?.invoke() }
    private val nextBtn = makeControlBtn(BentoIcon.NEXT) { onNextClick?.invoke() }
    private val controlsRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    init {
        setWillNotDraw(false)
        setOnClickListener {
            if (hapticsEnabled) {
                if (mediaStyle == 6) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                else BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
            }
            onCardClick?.invoke()
        }
        setOnLongClickListener {
            if (hapticsEnabled) {
                if (mediaStyle == 6) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.medium)
                else BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
            }
            (onCardLongClick ?: onCardClick)?.invoke()
            true
        }
        BentoMotion.attachSpringPress(this, 0.97f, { false })

        timesRow.addView(elapsedView, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        timesRow.addView(durationView, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        addView(rootFrame, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        rebuildStructure()
        updatePlayButtonAppearance()
    }

    private fun detachFromParent(v: View) {
        (v.parent as? ViewGroup)?.removeView(v)
    }

    private fun rebuildStructure() {
        rootFrame.removeAllViews()
        discHolder.removeAllViews()
        controlsRow.removeAllViews()
        seekRow.removeAllViews()
        listOf(appIconBadge, thumbView, discHolder, outputBtn, titleView, artistView, seekRow, seekBarView, timesRow, controlsRow, prevBtn, playBtn, nextBtn)
            .forEach(::detachFromParent)

        val pad = cardPaddingPx.coerceIn(dpI(8f), dpI(18f))
        val outSz = if (mediaStyle == 0) dpI(24f) else dpI(28f)
        val outPad = if (mediaStyle == 0) dpI(4f) else dpI(5.5f)
        outputBtn.setPadding(outPad, outPad, outPad, outPad)
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (mediaStyle == 0) 12f else 13.5f)
        val btnH = dpI(28f)

        seekBarView.useWave = (mediaStyle == 0)

        when (mediaStyle) {
            // 0) PIXEL SQUIGGLY: Exact custom design (top app icon+title+output, right-center vibrant Play pill, bottom Prev + wavy seek + Next)
            0 -> {
                outputBtn.background = null
                val outer = FrameLayout(context)

                // Top header row inside soft top scrim
                val topRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dpI(9f), dpI(9f), dpI(5f), dpI(4f))
                }
                val iconSz = dpI(19f)
                topRow.addView(appIconBadge, LinearLayout.LayoutParams(iconSz, iconSz).apply {
                    marginEnd = dpI(5f)
                    gravity = Gravity.TOP
                    topMargin = dpI(2f)
                })
                val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                titleView.gravity = Gravity.START
                artistView.gravity = Gravity.START
                titleView.setTextColor(Color.WHITE)
                artistView.setTextColor(Color.argb(225, 240, 245, 248))
                titleView.setShadowLayer(6f, 0f, 1.5f, Color.argb(180, 0, 0, 0))
                artistView.setShadowLayer(5f, 0f, 1f, Color.argb(165, 0, 0, 0))
                texts.addView(titleView)
                texts.addView(artistView)
                topRow.addView(texts, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                topRow.addView(outputBtn, LinearLayout.LayoutParams(outSz, outSz).apply {
                    gravity = Gravity.TOP
                    marginStart = dpI(2f)
                })
                outer.addView(topRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP))

                // Floating customizable Play/Pause pill (smaller sleeker defaults)
                val pbGrav = when (playBtnPos) {
                    1 -> Gravity.CENTER
                    2 -> Gravity.START or Gravity.CENTER_VERTICAL
                    3 -> Gravity.END or Gravity.BOTTOM
                    4 -> Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
                    5 -> Gravity.END or Gravity.TOP
                    else -> Gravity.END or Gravity.CENTER_VERTICAL
                }
                val pbLp = LayoutParams(playBtnWidthPx.coerceAtLeast(dpI(22f)), playBtnHeightPx.coerceAtLeast(dpI(20f)), pbGrav).apply {
                    when (playBtnPos) {
                        0 -> rightMargin = dpI(12f)
                        2 -> leftMargin = dpI(12f)
                        3 -> { rightMargin = dpI(12f); bottomMargin = dpI(38f) }
                        4 -> bottomMargin = dpI(38f)
                        5 -> { rightMargin = dpI(34f); topMargin = dpI(10f) }
                    }
                }
                playBtn.translationX = playBtnOffsetXPx.toFloat()
                playBtn.translationY = playBtnOffsetYPx.toFloat()
                outer.addView(playBtn, pbLp)

                // Bottom row: Prev | Animated Wavy Seek Bar | Next
                val bottomRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dpI(8f), dpI(2f), dpI(8f), dpI(9f))
                }
                bottomRow.addView(prevBtn, LinearLayout.LayoutParams(dpI(34f), dpI(30f)))
                bottomRow.addView(seekBarView, LinearLayout.LayoutParams(0, dpI(22f), 1f).apply {
                    marginStart = dpI(4f)
                    marginEnd = dpI(4f)
                })
                bottomRow.addView(nextBtn, LinearLayout.LayoutParams(dpI(34f), dpI(30f)))
                outer.addView(bottomRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

                rootFrame.addView(outer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }

            // 1) SHOWCASE: Full clean art edge-to-edge + bottom gradient deck
            1 -> {
                setupStandardSeekRow()
                outputBtn.background = floatingChipBg()
                controlsRow.addView(prevBtn, LinearLayout.LayoutParams(0, btnH, 1f))
                controlsRow.addView(playBtn, LinearLayout.LayoutParams(0, btnH, 1f))
                controlsRow.addView(nextBtn, LinearLayout.LayoutParams(0, btnH, 1f))

                val col = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(pad, dpI(10f), pad, dpI(8f))
                }
                val topRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                }
                topRow.addView(outputBtn, LinearLayout.LayoutParams(outSz, outSz))
                col.addView(topRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                col.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))

                titleView.setTextColor(primaryTextColor)
                artistView.setTextColor(secondaryTextColor)
                titleView.setShadowLayer(5f, 0f, 1.5f, Color.argb(170, 0, 0, 0))
                artistView.setShadowLayer(4f, 0f, 1f, Color.argb(150, 0, 0, 0))

                col.addView(titleView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                col.addView(artistView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                col.addView(seekRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dpI(3f)
                })
                col.addView(controlsRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dpI(2f)
                })
                rootFrame.addView(col, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }

            // 2) SPLIT BANNER: Top ~48% pure unobstructed thumbnail, bottom solid control deck
            2 -> {
                setupStandardSeekRow()
                outputBtn.background = floatingChipBg()
                controlsRow.addView(prevBtn, LinearLayout.LayoutParams(0, btnH, 1f))
                controlsRow.addView(playBtn, LinearLayout.LayoutParams(0, btnH, 1f))
                controlsRow.addView(nextBtn, LinearLayout.LayoutParams(0, btnH, 1f))

                val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                val bannerSpacer = FrameLayout(context).apply {
                    setPadding(dpI(8f), dpI(8f), dpI(8f), dpI(4f))
                    addView(outputBtn, LayoutParams(outSz, outSz, Gravity.TOP or Gravity.END))
                }
                col.addView(bannerSpacer, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 0.92f))

                val deck = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dpI(12f), dpI(5f), dpI(12f), dpI(7f))
                }
                titleView.setTextColor(primaryTextColor)
                artistView.setTextColor(secondaryTextColor)
                titleView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                artistView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                deck.addView(titleView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                deck.addView(artistView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                deck.addView(seekRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dpI(2f)
                })
                deck.addView(controlsRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dpI(1f)
                })
                col.addView(deck, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                rootFrame.addView(col, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }

            // 3) MINIMAL GLASS: Soft blurred backdrop + crisp rounded-square thumbnail top-left
            3 -> {
                setupStandardSeekRow()
                outputBtn.background = floatingChipBg()
                controlsRow.addView(prevBtn, LinearLayout.LayoutParams(0, btnH, 1f))
                controlsRow.addView(playBtn, LinearLayout.LayoutParams(0, btnH, 1f))
                controlsRow.addView(nextBtn, LinearLayout.LayoutParams(0, btnH, 1f))

                val col = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(pad, dpI(10f), pad, dpI(8f))
                }
                val topRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val thumbSz = dpI(46f)
                thumbView.background = GradientDrawable().apply {
                    setColor(Color.argb(55, 255, 255, 255))
                    cornerRadius = dp(11f)
                }
                topRow.addView(thumbView, LinearLayout.LayoutParams(thumbSz, thumbSz).apply {
                    marginEnd = dpI(10f)
                })
                titleView.setTextColor(primaryTextColor)
                artistView.setTextColor(secondaryTextColor)
                titleView.setShadowLayer(2f, 0f, 1f, Color.argb(80, 0, 0, 0))
                artistView.setShadowLayer(2f, 0f, 1f, Color.argb(70, 0, 0, 0))
                val metaCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(titleView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                    addView(artistView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                }
                topRow.addView(metaCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dpI(8f)
                })
                topRow.addView(outputBtn, LinearLayout.LayoutParams(outSz, outSz))
                col.addView(topRow)
                col.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))
                col.addView(seekRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                col.addView(controlsRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dpI(2f)
                })
                rootFrame.addView(col, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }

            // 4) VINYL DISC: Glossy circular album disc + title/artist beside it
            4 -> {
                setupStandardSeekRow()
                outputBtn.background = floatingChipBg()
                controlsRow.addView(prevBtn, LinearLayout.LayoutParams(0, btnH, 1f))
                controlsRow.addView(playBtn, LinearLayout.LayoutParams(0, btnH, 1f))
                controlsRow.addView(nextBtn, LinearLayout.LayoutParams(0, btnH, 1f))

                val col = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dpI(12f), dpI(12f), dpI(12f), dpI(10f))
                }
                val topRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val discSz = dpI(56f)
                thumbView.background = GradientDrawable().apply {
                    setColor(Color.argb(45, 255, 255, 255))
                    shape = GradientDrawable.OVAL
                    setStroke(dpI(1.5f), Color.argb(95, 255, 255, 255))
                }
                discHolder.addView(thumbView, LayoutParams(discSz, discSz, Gravity.CENTER))
                val hole = View(context).apply {
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#E60D161A"))
                        shape = GradientDrawable.OVAL
                        setStroke(dpI(1f), Color.argb(120, 255, 255, 255))
                    }
                }
                discHolder.addView(hole, LayoutParams(dpI(11f), dpI(11f), Gravity.CENTER))
                topRow.addView(discHolder, LinearLayout.LayoutParams(discSz, discSz))

                val info = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dpI(10f), 0, dpI(4f), 0)
                }
                titleView.setTextColor(primaryTextColor)
                artistView.setTextColor(secondaryTextColor)
                titleView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                artistView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                info.addView(titleView)
                info.addView(artistView)
                topRow.addView(info, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                topRow.addView(outputBtn, LinearLayout.LayoutParams(outSz, outSz).apply { gravity = Gravity.TOP })
                col.addView(topRow)

                col.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))
                col.addView(seekRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                col.addView(controlsRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dpI(4f)
                })
                rootFrame.addView(col, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }

            // 6) iOS 18–26 LIQUID GLASS: authentic 2x2 Now Playing (48dp art top-left, circular AirPlay badge top-right,
            // full-width title/artist middle, evenly weighted Prev / Play / Next bottom with zero clipping)
            6 -> {
                val fgCol = if (iosDark) Color.WHITE else com.qsstudio.app.config.IosSemanticColors.darkInk()
                val subCol = if (iosDark) Color.argb(168, 255, 255, 255) else Color.argb(160, 28, 28, 30)
                val badgeBgCol = if (iosDark) Color.argb(46, 255, 255, 255) else Color.argb(34, 28, 30, 36)
                applyIosShadow(this, com.qsstudio.app.config.IosControlSpec.SHADOW_IDLE_ELEV_DP)
                BentoMotion.attachIosPress(this, 1.035f, { hapticsEnabled }, onDownHaptic = null) { pressed ->
                    iosCardPressed = pressed
                    applyIosShadow(
                        this,
                        if (pressed) com.qsstudio.app.config.IosControlSpec.SHADOW_PRESSED_ELEV_DP
                        else com.qsstudio.app.config.IosControlSpec.SHADOW_IDLE_ELEV_DP,
                        if (pressed) 76 else 46
                    )
                    invalidate()
                }
                outputBtn.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(badgeBgCol)
                }
                outputBtn.setPadding(dpI(6f), dpI(6f), dpI(6f), dpI(6f))
                BentoMotion.attachIosPress(outputBtn, 1.12f, { hapticsEnabled }, onDownHaptic = null)

                titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.8f)
                titleView.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
                titleView.ellipsize = TextUtils.TruncateAt.MARQUEE
                titleView.marqueeRepeatLimit = -1
                titleView.isSelected = true
                artistView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
                titleView.setTextColor(fgCol)
                artistView.setTextColor(subCol)
                titleView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                artistView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                elapsedView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                durationView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                elapsedView.typeface = android.graphics.Typeface.MONOSPACE
                durationView.typeface = android.graphics.Typeface.MONOSPACE
                elapsedView.setTextColor(subCol)
                durationView.setTextColor(subCol)
                seekBarView.useWave = false
                seekBarView.fillColor = fgCol
                seekBarView.trackColor = if (iosDark) Color.argb(64, 255, 255, 255) else Color.argb(46, 28, 28, 30)

                setupStandardSeekRow()
                controlsRow.gravity = Gravity.CENTER_VERTICAL
                val ctrlH = dpI(34f)
                prevBtn.setPadding(dpI(7f), dpI(7f), dpI(7f), dpI(7f))
                nextBtn.setPadding(dpI(7f), dpI(7f), dpI(7f), dpI(7f))
                playBtn.setPadding(dpI(5f), dpI(5f), dpI(5f), dpI(5f))
                listOf(prevBtn, playBtn, nextBtn).forEach { b ->
                    BentoMotion.attachIosPress(b, 1.16f, { hapticsEnabled }, onDownHaptic = null)
                }
                controlsRow.addView(prevBtn, LinearLayout.LayoutParams(0, ctrlH, 1f))
                controlsRow.addView(playBtn, LinearLayout.LayoutParams(0, ctrlH, 1.15f))
                controlsRow.addView(nextBtn, LinearLayout.LayoutParams(0, ctrlH, 1f))

                val col = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dpI(14f), dpI(14f), dpI(14f), dpI(11f))
                }
                val topRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.TOP
                }
                val thumbSz = dpI(48f)
                thumbView.background = GradientDrawable().apply {
                    setColor(if (iosDark) badgeBgCol else Color.argb(232, 255, 255, 255))
                    if (!iosDark) setStroke(dpI(0.8f).coerceAtLeast(1), Color.argb(18, 28, 30, 36))
                    cornerRadius = dp(15f)
                }
                topRow.addView(thumbView, LinearLayout.LayoutParams(thumbSz, thumbSz))
                topRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                topRow.addView(outputBtn, LinearLayout.LayoutParams(dpI(28f), dpI(28f)))
                col.addView(topRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

                col.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))
                col.addView(titleView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                col.addView(artistView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dpI(1f)
                })
                col.addView(seekRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dpI(4f)
                    bottomMargin = dpI(2f)
                })
                col.addView(controlsRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dpI(6f)
                })
                rootFrame.addView(col, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }

            // 5) AMBIENT GLOW: Dominant art color + thumb next to title + accent Play/Pause pill
            else -> {
                setupStandardSeekRow()
                outputBtn.background = floatingChipBg()
                controlsRow.addView(prevBtn, LinearLayout.LayoutParams(0, btnH, 1f))
                controlsRow.addView(playBtn, LinearLayout.LayoutParams(playBtnWidthPx.coerceAtLeast(dpI(24f)), playBtnHeightPx.coerceAtLeast(dpI(22f))).apply {
                    marginStart = dpI(6f); marginEnd = dpI(6f)
                })
                controlsRow.addView(nextBtn, LinearLayout.LayoutParams(0, btnH, 1f))

                val col = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dpI(12f), dpI(12f), dpI(12f), dpI(10f))
                }
                val topRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val thumbSz = dpI(48f)
                thumbView.background = GradientDrawable().apply {
                    setColor(Color.argb(60, 255, 255, 255))
                    cornerRadius = dp(11f)
                }
                topRow.addView(thumbView, LinearLayout.LayoutParams(thumbSz, thumbSz))

                val info = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dpI(9f), 0, dpI(4f), 0)
                }
                titleView.setTextColor(primaryTextColor)
                artistView.setTextColor(secondaryTextColor)
                titleView.setShadowLayer(2f, 0f, 1f, Color.argb(70, 0, 0, 0))
                artistView.setShadowLayer(1f, 0f, 1f, Color.argb(50, 0, 0, 0))
                info.addView(titleView)
                info.addView(artistView)
                topRow.addView(info, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                topRow.addView(outputBtn, LinearLayout.LayoutParams(outSz, outSz).apply { gravity = Gravity.TOP })
                col.addView(topRow)

                col.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))
                col.addView(seekRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                col.addView(controlsRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dpI(5f)
                })
                rootFrame.addView(col, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }
        }
        if (mediaStyle != 0) {
            playBtn.translationX = 0f
            playBtn.translationY = 0f
        }
        if (mediaStyle != 6) {
            elevation = 0f
            titleView.typeface = android.graphics.Typeface.DEFAULT
            titleView.ellipsize = TextUtils.TruncateAt.END
            titleView.isSelected = false
            BentoMotion.attachSpringPress(this, 0.97f, { false })
            listOf(prevBtn, playBtn, nextBtn).forEach { b ->
                BentoMotion.attachSpringPress(b, 0.85f, { hapticsEnabled }, BentoMotion.HapticKind.TICK)
            }
            BentoMotion.attachSpringPress(outputBtn, 0.86f, { hapticsEnabled }, BentoMotion.HapticKind.TICK)
        }
        updatePlayButtonAppearance()
        updateSeekVisibility()
    }

    private fun setupStandardSeekRow() {
        seekRow.addView(seekBarView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dpI(13f)))
        seekRow.addView(timesRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    private fun floatingChipBg() = GradientDrawable().apply {
        setColor(Color.argb(115, 10, 18, 22))
        cornerRadius = 999f
    }

    private fun updatePlayButtonAppearance() {
        val icon = if (isPlaying) BentoIcon.PAUSE else BentoIcon.PLAY
        val maxR = minOf(playBtnWidthPx, playBtnHeightPx) / 2f
        val padH = ((playBtnWidthPx - playBtnIconSizePx) / 2).coerceAtLeast(dpI(2f))
        val padV = ((playBtnHeightPx - playBtnIconSizePx) / 2).coerceAtLeast(dpI(2f))
        when (mediaStyle) {
            0 -> {
                val pillColor = processedArt?.vibrantColor ?: Color.parseColor("#C95035")
                playBtn.background = GradientDrawable().apply {
                    setColor(pillColor)
                    cornerRadius = playBtnRadiusPx.coerceIn(0f, maxR)
                    if (playBtnBorderWidthPx > 0) setStroke(playBtnBorderWidthPx, playBtnBorderColor)
                }
                playBtn.elevation = dp(3f)
                playBtn.setPadding(padH, padV, padH, padV)
                playBtn.setImageDrawable(BentoIconDrawable.forContext(context, icon, Color.WHITE))
            }
            5 -> {
                playBtn.background = GradientDrawable().apply {
                    setColor(accentColor)
                    cornerRadius = playBtnRadiusPx.coerceIn(0f, maxR)
                    if (playBtnBorderWidthPx > 0) setStroke(playBtnBorderWidthPx, playBtnBorderColor)
                }
                playBtn.elevation = 0f
                playBtn.setPadding(padH, padV, padH, padV)
                playBtn.setImageDrawable(BentoIconDrawable.forContext(context, icon, activeIconColor))
            }
            6 -> {
                val fgCol = if (iosDark) Color.WHITE else com.qsstudio.app.config.IosSemanticColors.darkInk()
                playBtn.background = null
                playBtn.elevation = 0f
                playBtn.setPadding(dpI(5f), dpI(5f), dpI(5f), dpI(5f))
                playBtn.setImageDrawable(BentoIconDrawable.forContext(context, icon, fgCol, iosStyle = true))
                prevBtn.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.PREV, fgCol, iosStyle = true))
                nextBtn.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.NEXT, fgCol, iosStyle = true))
                if (isAttachedToWindow) {
                    playBtn.animate().cancel()
                    playBtn.scaleX = 0.78f; playBtn.scaleY = 0.78f
                    playBtn.animate().scaleX(1f).scaleY(1f).setDuration(200L)
                        .setInterpolator(android.view.animation.OvershootInterpolator(1.7f)).start()
                }
                iosAirPlayWaveDrawable.tintColor = fgCol
                iosAirPlayWaveDrawable.isPlaying = isPlaying
                outputBtn.setImageDrawable(iosAirPlayWaveDrawable)
                if (isPlaying) kickWaveAnimation()
                val artScale = if (isPlaying) 1f else 0.85f
                if (isAttachedToWindow) {
                    thumbView.animate().cancel()
                    thumbView.animate()
                        .scaleX(artScale)
                        .scaleY(artScale)
                        .setDuration(240L)
                        .setInterpolator(android.view.animation.OvershootInterpolator(1.3f))
                        .start()
                } else {
                    thumbView.scaleX = artScale
                    thumbView.scaleY = artScale
                }
            }
            else -> {
                playBtn.background = if (playBtnBorderWidthPx > 0) GradientDrawable().apply {
                    setColor(Color.TRANSPARENT)
                    cornerRadius = playBtnRadiusPx.coerceIn(0f, maxR)
                    setStroke(playBtnBorderWidthPx, playBtnBorderColor)
                } else null
                playBtn.elevation = 0f
                val p = ((dpI(28f) - playBtnIconSizePx) / 2).coerceAtLeast(dpI(2f))
                playBtn.setPadding(p, p, p, p)
                playBtn.setImageDrawable(BentoIconDrawable.forContext(context, icon, primaryTextColor))
            }
        }
    }

    private fun updateSeekVisibility() {
        if (mediaStyle == 0) {
            seekBarView.visibility = if (showSeekBar) View.VISIBLE else View.GONE
        } else if (mediaStyle == 6) {
            // 2x2 (≈160dp) shows artwork + transport only; 4x2/4x4 adds 4dp scrubber + timestamps
            seekRow.visibility = if (showSeekBar && width >= dpI(210f)) View.VISIBLE else View.GONE
        } else {
            seekRow.visibility = if (showSeekBar && hasTrack && currentDurationMs > 0L) View.VISIBLE else View.GONE
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw) updateSeekVisibility()
    }

    fun updateMedia(
        title: String?,
        artist: String?,
        playing: Boolean,
        art: Bitmap?,
        positionMs: Long = 0L,
        durationMs: Long = 0L,
        packageName: String? = null
    ) {
        val artId = if (art != null) System.identityHashCode(art) else 0
        val artGen = if (art != null && !art.isRecycled) runCatching { art.generationId }.getOrDefault(artId) else 0
        val artChanged = !mediaInitialized || artId != lastArtId || artGen != lastArtGen
        val textChanged = !mediaInitialized || title != lastTitle || artist != lastArtist
        val pkgChanged = !mediaInitialized || packageName != currentPackageName
        val durChanged = !mediaInitialized || durationMs != currentDurationMs
        val playChanged = !mediaInitialized || playing != isPlaying

        mediaInitialized = true
        hasTrack = !title.isNullOrBlank()

        if (textChanged) {
            lastTitle = title
            lastArtist = artist
            titleView.text = if (hasTrack) title else "No media playing"
            if (artist.isNullOrBlank()) {
                artistView.visibility = View.GONE
            } else {
                artistView.text = artist
                artistView.visibility = View.VISIBLE
            }
        }

        if (pkgChanged) {
            currentPackageName = packageName
            updateAppIconBadge(packageName)
        }

        if (artChanged) {
            lastArtId = artId
            lastArtGen = artGen
            albumArt = art
            processedArt = if (art != null && !art.isRecycled) {
                MediaArtUtils.process(art, trimLetterbox, surfaceColor)
            } else null
            applyCurrentArt()
            val newVib = processedArt?.vibrantColor ?: Color.parseColor("#C95035")
            if (newVib != lastVibrantColor) {
                lastVibrantColor = newVib
                updatePlayButtonAppearance()
            }
            invalidate()
        }

        if (playChanged) {
            isPlaying = playing
        }

        currentDurationMs = durationMs
        if (hasTrack && durationMs > 0L) {
            val frac = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            if (!seekBarView.isDragging) {
                seekBarView.progress = frac
                elapsedView.text = formatTime(positionMs)
            }
            if (durChanged) {
                durationView.text = formatTime(durationMs)
            }
        } else if (!seekBarView.isDragging) {
            seekBarView.progress = 0f
            if (durChanged || textChanged) {
                elapsedView.text = "0:00"
                durationView.text = "0:00"
            }
        }
        if (textChanged || durChanged) {
            updateSeekVisibility()
        }
    }

    private fun syncStyle0Colors() {
        val hasArt = processedArt?.croppedThumb?.let { !it.isRecycled } == true
        val isIosGlass = mediaStyle == 6
        val useWhite = (mediaStyle == 0 && hasArt) || (isIosGlass && iosDark)
        val fg = if (isIosGlass) {
            if (iosDark) Color.WHITE else com.qsstudio.app.config.IosSemanticColors.darkInk()
        } else if (useWhite) Color.WHITE else primaryTextColor
        val sub = if (isIosGlass) {
            if (iosDark) Color.argb(168, 255, 255, 255) else Color.argb(160, 28, 28, 30)
        } else if (useWhite) Color.argb(225, 240, 245, 248) else secondaryTextColor
        titleView.setTextColor(fg)
        artistView.setTextColor(sub)
        if (mediaStyle == 0) {
            if (useWhite) {
                titleView.setShadowLayer(6f, 0f, 1.5f, Color.argb(180, 0, 0, 0))
                artistView.setShadowLayer(5f, 0f, 1f, Color.argb(165, 0, 0, 0))
            } else {
                titleView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                artistView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
        }
        prevBtn.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.PREV, fg, iosStyle = isIosGlass))
        nextBtn.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.NEXT, fg, iosStyle = isIosGlass))
        if (isIosGlass) {
            iosAirPlayWaveDrawable.tintColor = fg
            iosAirPlayWaveDrawable.isPlaying = isPlaying
            outputBtn.setImageDrawable(iosAirPlayWaveDrawable)
        } else {
            outputBtn.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.PHONE_DEVICE, fg))
        }
        if (currentPackageName.isNullOrBlank()) {
            appIconBadge.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.MUSIC, fg))
        }
        seekBarView.trackColor = if (isIosGlass) (if (iosDark) Color.argb(64, 255, 255, 255) else Color.argb(46, 28, 28, 30)) else if (useWhite) Color.argb(120, 255, 255, 255) else Color.argb(72, Color.red(primaryTextColor), Color.green(primaryTextColor), Color.blue(primaryTextColor))
    }

    private fun updateAppIconBadge(pkg: String?) {
        val fg = if (mediaStyle == 0 && processedArt?.croppedThumb?.let { !it.isRecycled } == true) Color.WHITE else primaryTextColor
        if (pkg.isNullOrBlank()) {
            appIconBadge.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.MUSIC, fg))
            appIconBadge.background = null
            appIconBadge.setPadding(0, 0, 0, 0)
            return
        }
        // Crisp iconic YouTube badge when playing from YouTube
        if (pkg == "com.google.android.youtube") {
            appIconBadge.background = GradientDrawable().apply {
                setColor(Color.parseColor("#FF0000"))
                cornerRadius = dp(5.5f)
            }
            val p = dpI(5f)
            appIconBadge.setPadding(p, p, p, p)
            appIconBadge.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.PLAY, Color.WHITE))
            return
        }
        val cached = sharedAppIconCache[pkg] ?: runCatching {
            context.packageManager.getApplicationIcon(pkg).also { sharedAppIconCache[pkg] = it }
        }.getOrNull()
        if (cached != null) {
            appIconBadge.background = null
            appIconBadge.setPadding(0, 0, 0, 0)
            appIconBadge.setImageDrawable(cached)
        } else {
            appIconBadge.background = null
            appIconBadge.setPadding(0, 0, 0, 0)
            appIconBadge.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.MUSIC, fg))
        }
    }

    private fun applyCurrentArt() {
        val proc = processedArt
        if (mediaStyle == 6) {
            thumbView.background = GradientDrawable().apply {
                setColor(if (iosDark) Color.argb(46, 255, 255, 255) else Color.argb(232, 255, 255, 255))
                if (!iosDark) setStroke(dpI(0.8f).coerceAtLeast(1), Color.argb(18, 28, 30, 36))
                cornerRadius = dp(15f)
            }
        }
        if (proc != null && !proc.croppedThumb.isRecycled) {
            thumbView.setPadding(0, 0, 0, 0)
            thumbView.setImageBitmap(proc.croppedThumb)
        } else {
            val p = dpI(11f)
            thumbView.setPadding(p, p, p, p)
            val noteTint = when {
                mediaStyle == 6 && !iosDark -> Color.parseColor("#6E6E73")
                mediaStyle == 6 -> Color.WHITE
                else -> primaryTextColor
            }
            thumbView.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.MUSIC, noteTint))
        }
        syncStyle0Colors()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val r = cornerRadiusPx.coerceAtMost(minOf(width, height) * 0.5f).coerceIn(0f, minOf(w, h) / 2f)

        rect.set(0f, 0f, w, h)
        clipPath.reset()
        if (mediaStyle == 6) {
            buildSquirclePath(clipPath, 0f, 0f, w, h, r, 0.6f)
        } else {
            clipPath.addRoundRect(rect, r, r, Path.Direction.CW)
        }

        canvas.save()
        canvas.clipPath(clipPath)

        val proc = processedArt
        val dimAlpha = ((artDimPercent / 100f) * 230f).roundToInt().coerceIn(0, 235)

        when (mediaStyle) {
            // 0) PIXEL SQUIGGLY: full crisp trimmed art + subtle top & bottom scrims (middle stays 100% vivid!)
            0 -> {
                canvas.drawRect(rect, bgPaint)
                val hasArt = proc != null && !proc.croppedThumb.isRecycled
                if (hasArt && proc != null) {
                    MediaArtUtils.computeCenterCropSrc(proc.croppedThumb.width, proc.croppedThumb.height, w, h, srcRect)
                    dstRect.set(0, 0, w.roundToInt(), h.roundToInt())
                    artPaint.alpha = 255
                    canvas.drawBitmap(proc.croppedThumb, srcRect, dstRect, artPaint)
                    if (topGradient == null || bottomGradient == null || lastGradientH != h || lastGradientDim != dimAlpha || lastGradientStyle != 0) {
                        lastGradientH = h
                        lastGradientDim = dimAlpha
                        lastGradientStyle = 0
                        val edgeA = (dimAlpha * 0.9f + 95).toInt().coerceAtMost(215)
                        topGradient = LinearGradient(
                            0f, 0f, 0f, h * 0.42f,
                            intArrayOf(Color.argb(edgeA, 0, 0, 0), Color.TRANSPARENT),
                            floatArrayOf(0f, 1f),
                            Shader.TileMode.CLAMP
                        )
                        bottomGradient = LinearGradient(
                            0f, h * 0.62f, 0f, h,
                            intArrayOf(Color.TRANSPARENT, Color.argb((edgeA * 1.05f).toInt().coerceAtMost(225), 0, 0, 0)),
                            floatArrayOf(0f, 1f),
                            Shader.TileMode.CLAMP
                        )
                    }
                    overlayPaint.shader = topGradient
                    canvas.drawRect(0f, 0f, w, h * 0.45f, overlayPaint)
                    overlayPaint.shader = bottomGradient
                    canvas.drawRect(0f, h * 0.60f, w, h, overlayPaint)
                    overlayPaint.shader = null
                }
            }

            // 1) SHOWCASE: full crisp trimmed art + smooth bottom-only gradient scrim
            1 -> {
                canvas.drawRect(rect, bgPaint)
                if (proc != null && !proc.croppedThumb.isRecycled) {
                    MediaArtUtils.computeCenterCropSrc(proc.croppedThumb.width, proc.croppedThumb.height, w, h, srcRect)
                    dstRect.set(0, 0, w.roundToInt(), h.roundToInt())
                    artPaint.alpha = 255
                    canvas.drawBitmap(proc.croppedThumb, srcRect, dstRect, artPaint)

                    if (bottomGradient == null || lastGradientH != h || lastGradientDim != dimAlpha || lastGradientStyle != 1) {
                        lastGradientH = h
                        lastGradientDim = dimAlpha
                        lastGradientStyle = 1
                        val topAlpha = (dimAlpha * 0.14f).roundToInt()
                        val midAlpha = (dimAlpha * 0.68f).roundToInt()
                        val botAlpha = (dimAlpha * 0.96f + 65).toInt().coerceAtMost(242)
                        bottomGradient = LinearGradient(
                            0f, 0f, 0f, h,
                            intArrayOf(
                                Color.argb(topAlpha, 8, 14, 18),
                                Color.argb(midAlpha, 8, 14, 18),
                                Color.argb(botAlpha, 8, 14, 18)
                            ),
                            floatArrayOf(0f, 0.45f, 1f),
                            Shader.TileMode.CLAMP
                        )
                    }
                    overlayPaint.shader = bottomGradient
                    canvas.drawRect(rect, overlayPaint)
                    overlayPaint.shader = null
                }
            }

            // 2) SPLIT BANNER: Top ~48% pure crisp art window, bottom solid surface
            2 -> {
                canvas.drawRect(rect, bgPaint)
                val bannerH = (h * 0.48f).coerceAtLeast(dp(56f))
                bannerRect.set(0f, 0f, w, bannerH)
                if (proc != null && !proc.croppedThumb.isRecycled) {
                    MediaArtUtils.computeCenterCropSrc(proc.croppedThumb.width, proc.croppedThumb.height, w, bannerH, srcRect)
                    dstRect.set(0, 0, w.roundToInt(), bannerH.roundToInt())
                    artPaint.alpha = 255
                    canvas.drawBitmap(proc.croppedThumb, srcRect, dstRect, artPaint)
                    if (bottomGradient == null || lastGradientH != bannerH || lastGradientStyle != 2 || lastGradientSurface != surfaceColor) {
                        lastGradientH = bannerH
                        lastGradientStyle = 2
                        lastGradientSurface = surfaceColor
                        bottomGradient = LinearGradient(
                            0f, bannerH * 0.62f, 0f, bannerH,
                            Color.TRANSPARENT,
                            Color.argb(215, Color.red(surfaceColor), Color.green(surfaceColor), Color.blue(surfaceColor)),
                            Shader.TileMode.CLAMP
                        )
                    }
                    overlayPaint.shader = bottomGradient
                    canvas.drawRect(bannerRect, overlayPaint)
                    overlayPaint.shader = null
                } else {
                    spindlePaint.color = Color.argb(28, 255, 255, 255)
                    canvas.drawRect(bannerRect, spindlePaint)
                }
            }

            // 3) MINIMAL GLASS: silky blurred backdrop + soft tint
            3 -> {
                canvas.drawRect(rect, bgPaint)
                if (proc != null && !proc.softBackdrop.isRecycled) {
                    MediaArtUtils.computeCenterCropSrc(proc.softBackdrop.width, proc.softBackdrop.height, w, h, srcRect)
                    dstRect.set(0, 0, w.roundToInt(), h.roundToInt())
                    softPaint.alpha = 205
                    canvas.drawBitmap(proc.softBackdrop, srcRect, dstRect, softPaint)
                    overlayPaint.color = Color.argb((dimAlpha * 0.85f + 45).roundToInt().coerceAtMost(215), 10, 16, 20)
                    canvas.drawRect(rect, overlayPaint)
                }
            }

            // 4) VINYL DISC: sleek solid card with subtle dominant tint wash
            4 -> {
                canvas.drawRect(rect, bgPaint)
                if (proc != null) {
                    val dom = proc.dominantColor
                    if (vinylGradient == null || lastGradientW != w || lastGradientH != h || lastVinylDom != dom) {
                        lastGradientW = w
                        lastGradientH = h
                        lastVinylDom = dom
                        vinylGradient = LinearGradient(
                            0f, 0f, w, h,
                            Color.argb(120, Color.red(dom), Color.green(dom), Color.blue(dom)),
                            Color.argb(20, 0, 0, 0),
                            Shader.TileMode.CLAMP
                        )
                    }
                    overlayPaint.shader = vinylGradient
                    canvas.drawRect(rect, overlayPaint)
                    overlayPaint.shader = null
                }
            }

            // 6) iOS 18–26 LIQUID GLASS: adaptive Clear/Tinted surface + soft blurred art wash + optical inner sheen
            6 -> {
                bgPaint.color = com.qsstudio.app.config.IosSemanticColors.inactiveTileFill(iosDark, iosTinted)
                canvas.drawRect(rect, bgPaint)
                bgPaint.color = surfaceColor
                if (proc != null && !proc.softBackdrop.isRecycled) {
                    MediaArtUtils.computeCenterCropSrc(proc.softBackdrop.width, proc.softBackdrop.height, w, h, srcRect)
                    dstRect.set(0, 0, w.roundToInt(), h.roundToInt())
                    softPaint.alpha = if (iosDark) 82 else 46
                    canvas.drawBitmap(proc.softBackdrop, srcRect, dstRect, softPaint)
                    overlayPaint.color = if (iosDark) Color.argb(66, 0, 0, 0) else Color.argb(72, 255, 255, 255)
                    canvas.drawRect(rect, overlayPaint)
                }
                if (w != lastIosCacheW || h != lastIosCacheH || iosDark != lastIosCacheDark) {
                    lastIosCacheW = w; lastIosCacheH = h; lastIosCacheDark = iosDark
                    val tokens = com.qsstudio.app.config.ThemePresets.Ios26
                    val inset = (tokens.rimStrokeDp * density) * 0.5f
                    buildSquirclePath(iosRimPath, inset, inset, w - inset, h - inset, (r - inset).coerceAtLeast(0f), 0.6f)
                    iosSheenPaint.shader = LinearGradient(
                        0f, 0f, 0f, h,
                        intArrayOf(
                            Color.argb(if (iosDark) 34 else 76, 255, 255, 255),
                            Color.argb(if (iosDark) 6 else 14, 255, 255, 255),
                            Color.argb(if (iosDark) 18 else 36, 255, 255, 255)
                        ),
                        floatArrayOf(0f, 0.52f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    val rimTop = if (iosDark) tokens.rimTopAlpha else 242
                    val rimMid = if (iosDark) tokens.rimMidAlpha else 132
                    val rimBot = if (iosDark) tokens.rimBottomAlpha else 192
                    iosRimPaint.strokeWidth = (if (iosDark) tokens.rimStrokeDp else 1.25f) * density
                    iosRimPaint.shader = LinearGradient(
                        inset, inset, w - inset, h - inset,
                        intArrayOf(
                            Color.argb(rimTop, 255, 255, 255),
                            Color.argb(rimMid, 255, 255, 255),
                            Color.argb(rimBot, 255, 255, 255)
                        ),
                        floatArrayOf(0f, 0.5f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRect(rect, iosSheenPaint)
                if (iosCardPressed) {
                    overlayPaint.color = Color.argb(if (iosDark) 32 else 48, 255, 255, 255)
                    canvas.drawRect(rect, overlayPaint)
                }
            }

            // 5) AMBIENT GLOW: rich extracted album color card + soft wash
            else -> {
                if (proc != null) {
                    val dom = proc.dominantColor
                    bgPaint.color = Color.argb(Color.alpha(surfaceColor).coerceAtLeast(215), Color.red(dom), Color.green(dom), Color.blue(dom))
                    canvas.drawRect(rect, bgPaint)
                    bgPaint.color = surfaceColor
                    if (!proc.softBackdrop.isRecycled) {
                        MediaArtUtils.computeCenterCropSrc(proc.softBackdrop.width, proc.softBackdrop.height, w, h, srcRect)
                        dstRect.set(0, 0, w.roundToInt(), h.roundToInt())
                        softPaint.alpha = 95
                        canvas.drawBitmap(proc.softBackdrop, srcRect, dstRect, softPaint)
                    }
                    overlayPaint.color = Color.argb((dimAlpha * 0.55f).roundToInt().coerceAtMost(140), 0, 0, 0)
                    canvas.drawRect(rect, overlayPaint)
                } else {
                    canvas.drawRect(rect, bgPaint)
                }
            }
        }

        canvas.restore()
        if (mediaStyle == 6) {
            iosRimPaint.shader?.let { sh ->
                iosRimMatrix.reset()
                iosRimMatrix.setRotate(IosTiltLighting.lightX * 28f + IosTiltLighting.lightY * 12f, w * 0.5f, h * 0.5f)
                iosRimMatrix.postTranslate(IosTiltLighting.lightX * w * 0.12f, IosTiltLighting.lightY * h * 0.12f)
                sh.setLocalMatrix(iosRimMatrix)
            }
            if (!iosDark) {
                val prevShader = iosRimPaint.shader
                val prevW = iosRimPaint.strokeWidth
                iosRimPaint.shader = null
                iosRimPaint.strokeWidth = 2.0f * density
                iosRimPaint.color = Color.argb(24, 20, 26, 36)
                canvas.drawPath(iosRimPath, iosRimPaint)
                iosRimPaint.shader = prevShader
                iosRimPaint.strokeWidth = prevW
            }
            canvas.drawPath(iosRimPath, iosRimPaint)
        }
    }

    private fun makeControlBtn(icon: BentoIcon, onClick: () -> Unit): ImageView =
        ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(BentoIconDrawable.forContext(context, icon, primaryTextColor))
            val p = dpI(4.5f)
            setPadding(p, p, p, p)
            BentoMotion.attachSpringPress(this, 0.85f, { hapticsEnabled }, BentoMotion.HapticKind.TICK)
            setOnClickListener {
                if (mediaStyle == 6) {
                    if (hapticsEnabled) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                } else {
                    BentoMotion.pulsePop(this)
                }
                onClick()
            }
        }

    private fun formatTime(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000L)
        val m = totalSec / 60L
        val s = totalSec % 60L
        return String.format(Locale.US, "%d:%02d", m, s)
    }

    /**
     * Dual-mode seek bar:
     *  - Wavy / squiggly animated Material 3 path when useWave=true & playing & visibly shown
     *  - Clean flat track when paused or in non-squiggly styles
     */
    private class WavySeekBar(context: Context) : View(context) {
        private val d = context.resources.displayMetrics.density
        private val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        var hapticsEnabled: Boolean = true
        var accidentalTouchGuard: Boolean = true
        var progress: Float = 0f
            set(value) {
                val c = value.coerceIn(0f, 1f)
                if (field != c) {
                    field = c
                    invalidate()
                }
            }
        var useWave: Boolean = true
            set(value) { field = value; invalidate() }
        var isPlaying: Boolean = false
            set(value) {
                if (field != value) {
                    field = value
                    invalidate()
                }
            }
        var fillColor: Int = Color.parseColor("#B7DEFA")
            set(value) {
                field = value
                wavePaint.color = value
                thumbPaint.color = value
                invalidate()
            }
        var trackColor: Int = Color.argb(110, 255, 255, 255)
            set(value) {
                field = value
                trackPaint.color = value
                invalidate()
            }
        var isDragging = false
            private set
        var onSeekRelease: ((Float) -> Unit)? = null
        private var downX = 0f
        private var downY = 0f
        private var axisRejected = false

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = trackColor
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fillColor
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor }
        private val wavePath = Path()

        private fun thumbRadius(): Float = (if (isDragging) 6.2f else if (useWave) 5.0f else 4.2f) * d

        private fun touchToProgress(x: Float): Float {
            val padX = thumbRadius() + 1f
            val usableW = (width.toFloat() - padX * 2f).coerceAtLeast(1f)
            return ((x - padX) / usableW).coerceIn(0f, 1f)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cy = h / 2f
            val stroke = (if (useWave) 3.1f else 3.0f) * d
            val thumbR = thumbRadius()
            val padX = thumbR + 1f
            val usableW = (w - padX * 2f).coerceAtLeast(1f)
            val fx = padX + usableW * progress

            trackPaint.strokeWidth = stroke
            wavePaint.strokeWidth = stroke

            // Inactive remaining flat track
            if (fx < padX + usableW) {
                canvas.drawLine(fx, cy, padX + usableW, cy, trackPaint)
            }

            // Active elapsed track (animated squiggly sine wave when playing & actually shown!)
            if (fx > padX) {
                if (useWave && isPlaying) {
                    val amp = (2.6f * d).coerceAtMost(h * 0.24f)
                    val wavelength = 17f * d
                    val phase = ((SystemClock.uptimeMillis() % 1800L) / 1800f) * (2f * PI.toFloat())
                    wavePath.reset()
                    var x = padX
                    var first = true
                    while (x <= fx) {
                        val y = cy + amp * sin(((x - padX) / wavelength) * 2f * PI.toFloat() - phase)
                        if (first) {
                            wavePath.moveTo(x, y)
                            first = false
                        } else {
                            wavePath.lineTo(x, y)
                        }
                        x += 2.5f * d
                    }
                    val endY = cy + amp * sin(((fx - padX) / wavelength) * 2f * PI.toFloat() - phase)
                    wavePath.lineTo(fx, endY)
                    canvas.drawPath(wavePath, wavePaint)
                    if (isAttachedToWindow && isShown && windowVisibility == VISIBLE && getLocalVisibleRect(visibleRect) && visibleRect.width() > 0 && visibleRect.height() > 0) {
                        postInvalidateOnAnimation()
                    }
                } else {
                    canvas.drawLine(padX, cy, fx, cy, wavePaint)
                }
            }

            // Crisp thumb dot
            canvas.drawCircle(fx, cy, thumbR, thumbPaint)
        }

        private val visibleRect = Rect()

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    axisRejected = false
                    isDragging = false
                    if (!accidentalTouchGuard) {
                        isDragging = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                        if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                        progress = touchToProgress(event.x)
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (axisRejected) return false
                    if (!isDragging) {
                        val dx = kotlin.math.abs(event.x - downX)
                        val dy = kotlin.math.abs(event.y - downY)
                        if (dy > touchSlop && dy > dx * 1.15f) {
                            axisRejected = true
                            parent?.requestDisallowInterceptTouchEvent(false)
                            return false
                        }
                        if (dx > touchSlop * 0.85f && dx > dy * 1.1f) {
                            isDragging = true
                            parent?.requestDisallowInterceptTouchEvent(true)
                            if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TICK)
                        }
                    }
                    if (isDragging) progress = touchToProgress(event.x)
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (isDragging) {
                        val p = touchToProgress(event.x)
                        progress = p
                        onSeekRelease?.invoke(p)
                    }
                    isDragging = false
                    axisRejected = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                    axisRejected = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    private val tmpSeekLoc = IntArray(2)

    fun isSeekBarAt(rawX: Float, rawY: Float): Boolean {
        if (!showSeekBar || seekBarView.visibility != View.VISIBLE || seekBarView.width <= 0 || seekBarView.height <= 0) return false
        seekBarView.getLocationOnScreen(tmpSeekLoc)
        val pad = dp(8f)
        val l = tmpSeekLoc[0] - pad
        val t = tmpSeekLoc[1] - pad
        val r = tmpSeekLoc[0] + seekBarView.width + pad
        val b = tmpSeekLoc[1] + seekBarView.height + pad
        return rawX >= l && rawX <= r && rawY >= t && rawY <= b
    }

    fun kickWaveAnimation() {
        if (showSeekBar && isPlaying && seekBarView.visibility == View.VISIBLE) {
            seekBarView.invalidate()
        }
        if (mediaStyle == 6 && isPlaying && isAttachedToWindow && isShown && !waveLoopScheduled) {
            waveLoopScheduled = true
            outputBtn.postOnAnimation(waveTickRunnable)
        }
    }

    private val waveTickRunnable = object : Runnable {
        override fun run() {
            if (mediaStyle == 6 && isPlaying && isAttachedToWindow && isShown) {
                iosAirPlayWaveDrawable.invalidateSelf()
                outputBtn.invalidate()
                outputBtn.postOnAnimation(this)
            } else {
                waveLoopScheduled = false
            }
        }
    }

    override fun onDetachedFromWindow() {
        waveLoopScheduled = false
        outputBtn.removeCallbacks(waveTickRunnable)
        super.onDetachedFromWindow()
    }

    /** Authentic iOS AirPlay icon (when paused) morphing into a live 3-bar audio waveform (when playing). */
    private class IosAirPlayWaveDrawable(private val d: Float) : Drawable() {
        var tintColor: Int = Color.WHITE
            set(value) { field = value; invalidateSelf() }
        var isPlaying: Boolean = false
            set(value) { field = value; invalidateSelf() }

        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val arcRect = RectF()
        private val triPath = Path()
        private val barRect = RectF()

        override fun draw(canvas: Canvas) {
            val b = bounds
            val sz = minOf(b.width(), b.height()).toFloat()
            if (sz <= 0f) return
            val cx = b.exactCenterX()
            val cy = b.exactCenterY()

            if (isPlaying) {
                fillPaint.color = tintColor
                val t = (SystemClock.uptimeMillis() % 1200L) / 1200f * (2f * PI.toFloat())
                val barW = (sz * 0.16f).coerceAtLeast(1.8f * d)
                val gap = sz * 0.12f
                val totalW = barW * 3f + gap * 2f
                val startX = cx - totalW * 0.5f
                val phases = floatArrayOf(0f, 1.9f, 3.6f)
                val maxH = sz * 0.78f
                val minH = sz * 0.24f
                for (i in 0..2) {
                    val wave = 0.5f + 0.5f * sin(t + phases[i])
                    val bh = minH + (maxH - minH) * wave
                    val l = startX + i * (barW + gap)
                    barRect.set(l, cy - bh * 0.5f, l + barW, cy + bh * 0.5f)
                    canvas.drawRoundRect(barRect, barW * 0.5f, barW * 0.5f, fillPaint)
                }
                return
            }

            // Authentic iOS AirPlay concentric arcs + bottom triangle
            val u = sz / 24f
            strokePaint.color = tintColor
            strokePaint.strokeWidth = (1.85f * u).coerceAtLeast(1.3f * d * 0.65f)
            fillPaint.color = tintColor
            val arcCy = cy + 0.8f * u
            val radii = floatArrayOf(8.6f * u, 5.4f * u, 2.5f * u)
            for (r in radii) {
                arcRect.set(cx - r, arcCy - r, cx + r, arcCy + r)
                canvas.drawArc(arcRect, -210f, 240f, false, strokePaint)
            }
            triPath.reset()
            triPath.moveTo(cx, cy + 3.8f * u)
            triPath.lineTo(cx - 4.4f * u, cy + 9.2f * u)
            triPath.lineTo(cx + 4.4f * u, cy + 9.2f * u)
            triPath.close()
            canvas.drawPath(triPath, fillPaint)
        }

        override fun setAlpha(alpha: Int) {
            strokePaint.alpha = alpha
            fillPaint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
            strokePaint.colorFilter = colorFilter
            fillPaint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
    }
}
