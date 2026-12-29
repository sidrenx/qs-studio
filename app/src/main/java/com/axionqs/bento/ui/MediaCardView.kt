package com.axionqs.bento.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 2x2 / 4x2 Media Card with 5 distinct modern styles & auto-trimmed letterbox artwork:
 *   0 = Showcase     (Full clean edge-to-edge art + bottom gradient scrim, NO blocking thumbnail badge!)
 *   1 = Split Banner (Top pure unobstructed thumbnail window + bottom solid control deck)
 *   2 = Minimal Glass(Soft blurred backdrop + crisp rounded-square thumbnail + centered clean deck)
 *   3 = Vinyl Disc   (Clean dark card + circular album disc + side title/artist)
 *   4 = Ambient Glow (Dominant art-tinted card + rounded thumb beside text + accent Play/Pause pill)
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

    var mediaStyle: Int = 0
        set(value) {
            val clamped = value.coerceIn(0, 4)
            if (field != clamped) {
                field = clamped
                rebuildStructure()
                applyCurrentArt()
                invalidate()
            }
        }

    var artDimPercent: Int = 42
        set(value) {
            field = value.coerceIn(0, 90)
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
                invalidate()
            }
        }

    var isPlaying: Boolean = false
        set(value) {
            field = value
            updatePlayButtonAppearance()
        }

    var primaryTextColor: Int = Color.parseColor("#F2F7FA")
        set(value) {
            field = value
            titleView.setTextColor(value)
            prevBtn.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.PREV, value))
            nextBtn.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.NEXT, value))
            outputBtn.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.PHONE_DEVICE, value))
            updatePlayButtonAppearance()
        }

    var secondaryTextColor: Int = Color.parseColor("#A9BBC4")
        set(value) {
            field = value
            artistView.setTextColor(value)
            elapsedView.setTextColor(value)
            durationView.setTextColor(value)
        }

    var onPrevClick: (() -> Unit)? = null
    var onPlayPauseClick: (() -> Unit)? = null
    var onNextClick: (() -> Unit)? = null
    var onOutputClick: (() -> Unit)? = null
    var onCardClick: (() -> Unit)? = null
    var onSeekTo: ((Long) -> Unit)? = null

    private var currentDurationMs: Long = 0L
    private var hasTrack: Boolean = false
    private var albumArt: Bitmap? = null
    private var processedArt: MediaArtUtils.ProcessedArt? = null

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surfaceColor }
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val softPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { isDither = true }
    private val overlayPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipPath = Path()
    private val bannerClipPath = Path()
    private val rect = RectF()
    private val bannerRect = RectF()
    private val dstRect = Rect()
    private val spindlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lastGradientH = -1f
    private var lastGradientDim = -1
    private var lastGradientStyle = -1
    private var bottomGradient: LinearGradient? = null

    private val rootFrame = FrameLayout(context)

    private val thumbView = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        clipToOutline = true
    }

    private val discHolder = FrameLayout(context)

    private val outputBtn = ImageView(context).apply {
        setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.PHONE_DEVICE, primaryTextColor))
        val p = dpI(5.5f)
        setPadding(p, p, p, p)
        background = GradientDrawable().apply {
            setColor(Color.argb(115, 10, 18, 22))
            cornerRadius = 999f
        }
        setOnClickListener { onOutputClick?.invoke() }
    }

    private val titleView = TextView(context).apply {
        text = "No media playing"
        setTextColor(primaryTextColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        isSingleLine = true
        setShadowLayer(4f, 0f, 1f, Color.argb(120, 0, 0, 0))
    }

    private val artistView = TextView(context).apply {
        text = ""
        setTextColor(secondaryTextColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        isSingleLine = true
        visibility = View.GONE
        setShadowLayer(3f, 0f, 1f, Color.argb(110, 0, 0, 0))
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

    private val seekBarView = SlimSeekBar(context).apply {
        fillColor = accentColor
        onSeekRelease = { fraction ->
            if (currentDurationMs > 0L) {
                val target = (currentDurationMs * fraction).toLong()
                elapsedView.text = formatTime(target)
                onSeekTo?.invoke(target)
            }
        }
    }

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
        setOnClickListener { onCardClick?.invoke() }

        seekRow.addView(seekBarView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dpI(12f)))
        val timesRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        timesRow.addView(elapsedView, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        timesRow.addView(durationView, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        seekRow.addView(timesRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        addView(rootFrame, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        rebuildStructure()
        updatePlayButtonAppearance()
    }

    private fun detachFromParent(v: View) {
        (v.parent as? android.view.ViewGroup)?.removeView(v)
    }

    private fun rebuildStructure() {
        rootFrame.removeAllViews()
        discHolder.removeAllViews()
        controlsRow.removeAllViews()
        listOf(thumbView, discHolder, outputBtn, titleView, artistView, seekRow, controlsRow, prevBtn, playBtn, nextBtn)
            .forEach(::detachFromParent)

        val pad = cardPaddingPx.coerceIn(dpI(8f), dpI(18f))
        val outSz = dpI(26f)
        val btnH = dpI(28f)

        // Build controls row (Ambient Glow gives Play/Pause a crisp accent pill!)
        if (mediaStyle == 4) {
            controlsRow.addView(prevBtn, LinearLayout.LayoutParams(0, btnH, 1f))
            controlsRow.addView(playBtn, LinearLayout.LayoutParams(dpI(50f), dpI(30f)).apply {
                marginStart = dpI(6f); marginEnd = dpI(6f)
            })
            controlsRow.addView(nextBtn, LinearLayout.LayoutParams(0, btnH, 1f))
        } else {
            controlsRow.addView(prevBtn, LinearLayout.LayoutParams(0, btnH, 1f))
            controlsRow.addView(playBtn, LinearLayout.LayoutParams(0, btnH, 1f))
            controlsRow.addView(nextBtn, LinearLayout.LayoutParams(0, btnH, 1f))
        }
        updatePlayButtonAppearance()

        when (mediaStyle) {
            // 0) SHOWCASE: Full clean art edge-to-edge + bottom gradient deck (NO blocking small thumb!)
            0 -> {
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

                titleView.gravity = Gravity.START
                artistView.gravity = Gravity.START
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

            // 1) SPLIT BANNER: Top ~48% 100% pure unobstructed thumbnail, bottom control deck
            1 -> {
                val col = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                }
                // Transparent top spacer where onDraw paints the pure unobstructed thumbnail banner!
                val bannerSpacer = FrameLayout(context).apply {
                    setPadding(dpI(8f), dpI(8f), dpI(8f), dpI(4f))
                    addView(outputBtn, LayoutParams(outSz, outSz, Gravity.TOP or Gravity.END))
                }
                col.addView(bannerSpacer, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 0.92f))

                val deck = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dpI(12f), dpI(5f), dpI(12f), dpI(7f))
                }
                titleView.gravity = Gravity.START
                artistView.gravity = Gravity.START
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

            // 2) MINIMAL GLASS: Soft blurred backdrop + crisp rounded-square thumbnail top-left
            2 -> {
                val col = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(pad, dpI(12f), pad, dpI(9f))
                }
                val topRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.TOP
                }
                val thumbSz = dpI(50f)
                thumbView.background = GradientDrawable().apply {
                    setColor(Color.argb(55, 255, 255, 255))
                    cornerRadius = dp(12f)
                }
                topRow.addView(thumbView, LinearLayout.LayoutParams(thumbSz, thumbSz))
                topRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                topRow.addView(outputBtn, LinearLayout.LayoutParams(outSz, outSz))
                col.addView(topRow)
                col.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))

                titleView.gravity = Gravity.START
                artistView.gravity = Gravity.START
                titleView.setShadowLayer(2f, 0f, 1f, Color.argb(80, 0, 0, 0))
                artistView.setShadowLayer(2f, 0f, 1f, Color.argb(70, 0, 0, 0))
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

            // 3) VINYL DISC: Circular glossy disc + title/artist beside it (0% overlap!)
            3 -> {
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
                // Center vinyl spindle hole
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
                titleView.gravity = Gravity.START
                artistView.gravity = Gravity.START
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

            // 4) AMBIENT GLOW: Dominant art color + thumb next to title + accent Play/Pause pill
            else -> {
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
                titleView.gravity = Gravity.START
                artistView.gravity = Gravity.START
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
        updateSeekVisibility()
    }

    private fun updatePlayButtonAppearance() {
        val icon = if (isPlaying) BentoIcon.PAUSE else BentoIcon.PLAY
        if (mediaStyle == 4) {
            playBtn.background = GradientDrawable().apply {
                setColor(accentColor)
                cornerRadius = 999f
            }
            val p = dpI(6f)
            playBtn.setPadding(p, p, p, p)
            playBtn.setImageDrawable(BentoIconDrawable.forContext(context, icon, activeIconColor))
        } else {
            playBtn.background = null
            val p = dpI(4.5f)
            playBtn.setPadding(p, p, p, p)
            playBtn.setImageDrawable(BentoIconDrawable.forContext(context, icon, primaryTextColor))
        }
    }

    private fun updateSeekVisibility() {
        seekRow.visibility = if (showSeekBar && hasTrack && currentDurationMs > 0L) View.VISIBLE else View.GONE
    }

    fun updateMedia(
        title: String?,
        artist: String?,
        playing: Boolean,
        art: Bitmap?,
        positionMs: Long = 0L,
        durationMs: Long = 0L
    ) {
        hasTrack = !title.isNullOrBlank()
        titleView.text = if (hasTrack) title else "No media playing"
        if (artist.isNullOrBlank()) {
            artistView.visibility = View.GONE
        } else {
            artistView.text = artist
            artistView.visibility = View.VISIBLE
        }
        isPlaying = playing
        albumArt = art
        currentDurationMs = durationMs

        processedArt = if (art != null && !art.isRecycled) {
            MediaArtUtils.process(art, trimLetterbox, surfaceColor)
        } else null

        if (hasTrack && durationMs > 0L) {
            val frac = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            if (!seekBarView.isDragging) {
                seekBarView.progress = frac
                elapsedView.text = formatTime(positionMs)
            }
            durationView.text = formatTime(durationMs)
        }
        updateSeekVisibility()
        applyCurrentArt()
        invalidate()
    }

    private fun applyCurrentArt() {
        val proc = processedArt
        if (proc != null && !proc.croppedThumb.isRecycled) {
            thumbView.setPadding(0, 0, 0, 0)
            thumbView.setImageBitmap(proc.croppedThumb)
        } else {
            val p = dpI(11f)
            thumbView.setPadding(p, p, p, p)
            thumbView.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.MUSIC, primaryTextColor))
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val r = cornerRadiusPx.coerceIn(0f, minOf(w, h) / 2f)

        rect.set(0f, 0f, w, h)
        clipPath.reset()
        clipPath.addRoundRect(rect, r, r, Path.Direction.CW)

        canvas.save()
        canvas.clipPath(clipPath)

        val proc = processedArt
        val dimAlpha = ((artDimPercent / 100f) * 230f).roundToInt().coerceIn(0, 235)

        when (mediaStyle) {
            // 0) SHOWCASE: full crisp trimmed art + smooth bottom-only gradient scrim
            0 -> {
                canvas.drawRect(rect, bgPaint)
                if (proc != null && !proc.croppedThumb.isRecycled) {
                    val src = MediaArtUtils.computeCenterCropSrc(proc.croppedThumb.width, proc.croppedThumb.height, w, h)
                    dstRect.set(0, 0, w.roundToInt(), h.roundToInt())
                    artPaint.alpha = 255
                    canvas.drawBitmap(proc.croppedThumb, src, dstRect, artPaint)

                    if (bottomGradient == null || lastGradientH != h || lastGradientDim != dimAlpha || lastGradientStyle != 0) {
                        lastGradientH = h
                        lastGradientDim = dimAlpha
                        lastGradientStyle = 0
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

            // 1) SPLIT BANNER: Top ~48% pure crisp art window, bottom solid surface
            1 -> {
                canvas.drawRect(rect, bgPaint)
                val bannerH = (h * 0.48f).coerceAtLeast(dp(56f))
                bannerRect.set(0f, 0f, w, bannerH)
                if (proc != null && !proc.croppedThumb.isRecycled) {
                    val src = MediaArtUtils.computeCenterCropSrc(proc.croppedThumb.width, proc.croppedThumb.height, w, bannerH)
                    dstRect.set(0, 0, w.roundToInt(), bannerH.roundToInt())
                    artPaint.alpha = 255
                    canvas.drawBitmap(proc.croppedThumb, src, dstRect, artPaint)
                    // Subtle feather into bottom control deck
                    if (bottomGradient == null || lastGradientH != bannerH || lastGradientStyle != 1) {
                        lastGradientH = bannerH
                        lastGradientStyle = 1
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

            // 2) MINIMAL GLASS: silky blurred backdrop (no black bars!) + soft tint
            2 -> {
                canvas.drawRect(rect, bgPaint)
                if (proc != null && !proc.softBackdrop.isRecycled) {
                    val src = MediaArtUtils.computeCenterCropSrc(proc.softBackdrop.width, proc.softBackdrop.height, w, h)
                    dstRect.set(0, 0, w.roundToInt(), h.roundToInt())
                    softPaint.alpha = 205
                    canvas.drawBitmap(proc.softBackdrop, src, dstRect, softPaint)
                    overlayPaint.color = Color.argb((dimAlpha * 0.85f + 45).roundToInt().coerceAtMost(215), 10, 16, 20)
                    canvas.drawRect(rect, overlayPaint)
                }
            }

            // 3) VINYL DISC: sleek solid card with subtle dominant tint wash top-left
            3 -> {
                canvas.drawRect(rect, bgPaint)
                if (proc != null) {
                    val dom = proc.dominantColor
                    val grad = LinearGradient(
                        0f, 0f, w, h,
                        Color.argb(120, Color.red(dom), Color.green(dom), Color.blue(dom)),
                        Color.argb(20, 0, 0, 0),
                        Shader.TileMode.CLAMP
                    )
                    overlayPaint.shader = grad
                    canvas.drawRect(rect, overlayPaint)
                    overlayPaint.shader = null
                }
            }

            // 4) AMBIENT GLOW: rich extracted album color card + soft wash
            else -> {
                if (proc != null) {
                    val dom = proc.dominantColor
                    bgPaint.color = Color.argb(Color.alpha(surfaceColor).coerceAtLeast(215), Color.red(dom), Color.green(dom), Color.blue(dom))
                    canvas.drawRect(rect, bgPaint)
                    bgPaint.color = surfaceColor
                    if (!proc.softBackdrop.isRecycled) {
                        val src = MediaArtUtils.computeCenterCropSrc(proc.softBackdrop.width, proc.softBackdrop.height, w, h)
                        dstRect.set(0, 0, w.roundToInt(), h.roundToInt())
                        softPaint.alpha = 95
                        canvas.drawBitmap(proc.softBackdrop, src, dstRect, softPaint)
                    }
                    overlayPaint.color = Color.argb((dimAlpha * 0.55f).roundToInt().coerceAtMost(140), 0, 0, 0)
                    canvas.drawRect(rect, overlayPaint)
                } else {
                    canvas.drawRect(rect, bgPaint)
                }
            }
        }

        canvas.restore()
    }

    private fun makeControlBtn(icon: BentoIcon, onClick: () -> Unit): ImageView =
        ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(BentoIconDrawable.forContext(context, icon, primaryTextColor))
            val p = dpI(4.5f)
            setPadding(p, p, p, p)
            setOnClickListener { onClick() }
        }

    private fun formatTime(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000L)
        val m = totalSec / 60L
        val s = totalSec % 60L
        return String.format(Locale.US, "%d:%02d", m, s)
    }

    private class SlimSeekBar(context: Context) : View(context) {
        var progress: Float = 0f
            set(value) {
                val c = value.coerceIn(0f, 1f)
                if (field != c) {
                    field = c
                    invalidate()
                }
            }
        var fillColor: Int = Color.parseColor("#B7DEFA")
            set(value) {
                field = value
                fillPaint.color = value
                invalidate()
            }
        var isDragging = false
            private set
        var onSeekRelease: ((Float) -> Unit)? = null

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(85, 255, 255, 255) }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor }
        private val r = RectF()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val barH = h * 0.25f
            val cy = h / 2f
            r.set(0f, cy - barH / 2f, w, cy + barH / 2f)
            canvas.drawRoundRect(r, barH / 2f, barH / 2f, trackPaint)

            val fx = (w * progress).coerceIn(0f, w)
            if (fx > 0f) {
                r.set(0f, cy - barH / 2f, fx, cy + barH / 2f)
                canvas.drawRoundRect(r, barH / 2f, barH / 2f, fillPaint)
            }
            val thumbR = if (isDragging) h * 0.40f else h * 0.30f
            canvas.drawCircle(fx.coerceIn(thumbR, w - thumbR), cy, thumbR, fillPaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    isDragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    progress = (event.x / width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    progress = (event.x / width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                    val p = (event.x / width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                    progress = p
                    onSeekRelease?.invoke(p)
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }
}
