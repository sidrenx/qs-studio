package com.axionqs.bento.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Compact adaptive Media Player for 1x1, 2x1, 1x2, and 4x1 Bento slots.
 * Full 2x2 / 4x2 slots continue using MediaCardView (with seek bar & timing).
 */
class CompactMediaView(
    context: Context,
    private val colSpan: Int,
    private val rowSpan: Int
) : FrameLayout(context) {

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    var cornerRadiusPx: Float = dp(24f)
        set(value) { field = value; invalidate() }
    var surfaceColor: Int = Color.parseColor("#DC1A2328")
        set(value) { field = value; bgPaint.color = value; invalidate() }
    var primaryTextColor: Int = Color.parseColor("#F2F7FA")
        set(value) {
            field = value
            val darkInk = com.axionqs.bento.config.QsConfig.isLightColor(value).not()
            placeholderBadgeBg.setColor(if (darkInk) Color.argb(26, 17, 28, 34) else Color.argb(65, 255, 255, 255))
            titleView.setTextColor(value)
            artistView.setTextColor(Color.argb(185, Color.red(value), Color.green(value), Color.blue(value)))
            refreshIcons()
        }
    var hapticsEnabled: Boolean = true

    var onPrevClick: (() -> Unit)? = null
    var onPlayPauseClick: (() -> Unit)? = null
    var onNextClick: (() -> Unit)? = null
    var onCardClick: (() -> Unit)? = null
    var onCardLongClick: (() -> Unit)? = null

    var trimLetterbox: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                processedArt = albumArt?.let { MediaArtUtils.process(it, value, surfaceColor) }
                applyProcessedArt()
                invalidate()
            }
        }
    var artDimPercent: Int = 42
        set(value) { field = value.coerceIn(0, 90); invalidate() }

    private var playing = false
    private var albumArt: Bitmap? = null
    private var processedArt: MediaArtUtils.ProcessedArt? = null
    private var lastTitle: String? = null
    private var lastArtist: String? = null
    private var lastArtId: Int = 0
    private var lastArtGen: Int = 0
    private var hasInitialized = false

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surfaceColor }
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        isDither = true
    }
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipPath = Path()
    private val rect = RectF()
    private val srcRect = Rect()
    private val dstRect = Rect()

    private val placeholderBadgeBg = GradientDrawable().apply {
        setColor(Color.argb(65, 255, 255, 255))
        cornerRadius = dp(10f)
    }

    private val artBadge = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = placeholderBadgeBg
        clipToOutline = true
    }
    private val titleView = TextView(context).apply {
        text = "No media"
        setTextColor(primaryTextColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (colSpan >= 4) 14f else 12.5f)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val artistView = TextView(context).apply {
        text = ""
        setTextColor(Color.parseColor("#A9BBC4"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        visibility = View.GONE
    }
    private val prevBtn = makeBtn { onPrevClick?.invoke() }
    private val playBtn = makeBtn { onPlayPauseClick?.invoke() }
    private val nextBtn = makeBtn { onNextClick?.invoke() }

    init {
        setWillNotDraw(false)
        BentoMotion.attachSpringPress(this, 0.96f, { hapticsEnabled }, BentoMotion.HapticKind.TICK)
        setOnClickListener {
            if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
            onCardClick?.invoke()
        }
        setOnLongClickListener {
            if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.LONG_PRESS)
            (onCardLongClick ?: onCardClick)?.invoke()
            true
        }
        buildLayout()
        refreshIcons()
    }

    private fun buildLayout() {
        val p = dp(10f).toInt()
        when {
            colSpan == 1 && rowSpan == 1 -> {
                // 1x1: Play/pause circle with subtle album art behind
                addView(playBtn, LayoutParams(dp(34f).toInt(), dp(34f).toInt(), Gravity.CENTER))
            }
            colSpan == 1 && rowSpan >= 2 -> {
                // 1x2: Vertical mini player
                val col = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(p, p, p, p)
                }
                val bs = dp(40f).toInt()
                col.addView(artBadge, LinearLayout.LayoutParams(bs, bs))
                col.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))
                col.addView(prevBtn, LinearLayout.LayoutParams(dp(30f).toInt(), dp(30f).toInt()))
                col.addView(playBtn, LinearLayout.LayoutParams(dp(34f).toInt(), dp(34f).toInt()))
                col.addView(nextBtn, LinearLayout.LayoutParams(dp(30f).toInt(), dp(30f).toInt()))
                addView(col, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }
            else -> {
                // 2x1 or 4x1: Horizontal pill/bar player
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12f).toInt(), 0, dp(10f).toInt(), 0)
                }
                val bs = dp(if (colSpan >= 4) 46f else 38f).toInt()
                row.addView(artBadge, LinearLayout.LayoutParams(bs, bs))

                val texts = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10f).toInt(), 0, dp(6f).toInt(), 0)
                }
                texts.addView(titleView)
                texts.addView(artistView)
                row.addView(texts, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

                if (colSpan >= 4) {
                    row.addView(prevBtn, LinearLayout.LayoutParams(dp(34f).toInt(), dp(34f).toInt()))
                }
                row.addView(playBtn, LinearLayout.LayoutParams(dp(34f).toInt(), dp(34f).toInt()))
                row.addView(nextBtn, LinearLayout.LayoutParams(dp(34f).toInt(), dp(34f).toInt()))
                addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }
        }
    }

    fun updateMedia(title: String?, artist: String?, isPlaying: Boolean, art: Bitmap?) {
        val artId = if (art != null) System.identityHashCode(art) else 0
        val artGen = if (art != null && !art.isRecycled) runCatching { art.generationId }.getOrDefault(artId) else 0
        val artChanged = !hasInitialized || artId != lastArtId || artGen != lastArtGen
        val playChanged = !hasInitialized || isPlaying != playing
        val textChanged = !hasInitialized || title != lastTitle || artist != lastArtist
        if (!artChanged && !playChanged && !textChanged) return

        hasInitialized = true
        lastTitle = title
        lastArtist = artist
        lastArtId = artId
        lastArtGen = artGen

        if (textChanged) {
            titleView.text = if (title.isNullOrBlank()) "No media" else title
            if (colSpan >= 4 && !artist.isNullOrBlank()) {
                artistView.text = artist
                artistView.visibility = View.VISIBLE
            } else {
                artistView.visibility = View.GONE
            }
        }
        playing = isPlaying
        if (artChanged) {
            albumArt = art
            processedArt = if (art != null && !art.isRecycled) {
                MediaArtUtils.process(art, trimLetterbox, surfaceColor)
            } else null
            applyProcessedArt()
            invalidate()
        }
        if (playChanged) {
            playBtn.setImageDrawable(BentoIconDrawable.forContext(context, if (playing) BentoIcon.PAUSE else BentoIcon.PLAY, primaryTextColor))
        }
    }

    private fun applyProcessedArt() {
        val proc = processedArt
        if (proc != null && !proc.croppedThumb.isRecycled) {
            artBadge.background = null
            artBadge.setPadding(0, 0, 0, 0)
            artBadge.setImageBitmap(proc.croppedThumb)
        } else {
            artBadge.background = placeholderBadgeBg
            val pad = dp(8f).toInt()
            artBadge.setPadding(pad, pad, pad, pad)
            artBadge.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.MUSIC, primaryTextColor))
        }
    }

    private fun refreshIcons() {
        prevBtn.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.PREV, primaryTextColor))
        playBtn.setImageDrawable(BentoIconDrawable.forContext(context, if (playing) BentoIcon.PAUSE else BentoIcon.PLAY, primaryTextColor))
        nextBtn.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.NEXT, primaryTextColor))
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
        canvas.drawRect(rect, bgPaint)
        val proc = processedArt
        if (proc != null && !proc.softBackdrop.isRecycled) {
            MediaArtUtils.computeCenterCropSrc(proc.softBackdrop.width, proc.softBackdrop.height, w, h, srcRect)
            dstRect.set(0, 0, w.toInt(), h.toInt())
            artPaint.alpha = 185
            canvas.drawBitmap(proc.softBackdrop, srcRect, dstRect, artPaint)
            val dimA = ((artDimPercent / 100f) * 200f).toInt().coerceIn(25, 220)
            scrimPaint.color = Color.argb(dimA, 10, 18, 22)
            canvas.drawRect(rect, scrimPaint)
        }
        canvas.restore()
    }

    private fun makeBtn(onClick: () -> Unit) = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        val p = dp(5f).toInt()
        setPadding(p, p, p, p)
        BentoMotion.attachSpringPress(this, 0.85f, { hapticsEnabled }, BentoMotion.HapticKind.TICK)
        setOnClickListener {
            BentoMotion.pulsePop(this)
            if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
            onClick()
        }
    }
}
