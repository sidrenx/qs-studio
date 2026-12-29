package com.axionqs.bento.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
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

/**
 * 2x2 AxionOS 2.8-style Media Card with live album art, output switcher,
 * track title/artist, interactive seek bar with elapsed/total timing, and transport controls.
 */
class MediaCardView(context: Context) : FrameLayout(context) {

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    var cornerRadiusPx: Float = dp(28f)
        set(value) {
            field = value
            invalidate()
        }

    var surfaceColor: Int = Color.parseColor("#DC1A2328")
        set(value) {
            field = value
            bgPaint.color = value
            invalidate()
        }

    var cardPaddingPx: Int = dp(14f).toInt()
        set(value) {
            field = value
            content.setPadding(value, value, value, (value * 0.78f).toInt())
        }

    var accentColor: Int = Color.parseColor("#B7DEFA")
        set(value) {
            field = value
            seekBarView.fillColor = value
        }

    var isPlaying: Boolean = false
        set(value) {
            field = value
            playBtn.setImageDrawable(
                BentoIconDrawable.forContext(context, if (value) BentoIcon.PAUSE else BentoIcon.PLAY, primaryTextColor)
            )
        }

    var primaryTextColor: Int = Color.parseColor("#F2F7FA")
        set(value) {
            field = value
            titleView.setTextColor(value)
            prevBtn.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.PREV, value))
            nextBtn.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.NEXT, value))
            outputBtn.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.PHONE_DEVICE, value))
            playBtn.setImageDrawable(
                BentoIconDrawable.forContext(context, if (isPlaying) BentoIcon.PAUSE else BentoIcon.PLAY, value)
            )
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

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surfaceColor }
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        alpha = 115
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0.9f) })
    }
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(135, 10, 18, 22) }
    private val clipPath = Path()
    private val rect = RectF()
    private val srcRect = Rect()
    private var albumArt: Bitmap? = null

    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(cardPaddingPx, cardPaddingPx, cardPaddingPx, (cardPaddingPx * 0.78f).toInt())
    }

    private val badgeArt = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#44FFFFFF"))
            cornerRadius = dp(10f)
        }
        clipToOutline = true
        setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.MUSIC, Color.WHITE))
        val p = dp(9f).toInt()
        setPadding(p, p, p, p)
    }

    private val outputBtn = ImageView(context).apply {
        setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.PHONE_DEVICE, primaryTextColor))
        val p = dp(5f).toInt()
        setPadding(p, p, p, p)
        setOnClickListener { onOutputClick?.invoke() }
    }

    private val titleView = TextView(context).apply {
        text = "No media playing"
        setTextColor(primaryTextColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private val artistView = TextView(context).apply {
        text = ""
        setTextColor(secondaryTextColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        visibility = View.GONE
    }

    private val elapsedView = TextView(context).apply {
        text = "0:00"
        setTextColor(secondaryTextColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
    }

    private val durationView = TextView(context).apply {
        text = "0:00"
        setTextColor(secondaryTextColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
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

    init {
        setWillNotDraw(false)
        setOnClickListener { onCardClick?.invoke() }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val badgeSize = dp(38f).toInt()
        topRow.addView(badgeArt, LinearLayout.LayoutParams(badgeSize, badgeSize))
        topRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        val outSize = dp(30f).toInt()
        topRow.addView(outputBtn, LinearLayout.LayoutParams(outSize, outSize))

        content.addView(topRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        content.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))
        content.addView(titleView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        content.addView(artistView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Interactive slim seek bar + elapsed/duration timing row
        seekRow.addView(seekBarView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(14f).toInt()))
        val timesRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        timesRow.addView(elapsedView, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        timesRow.addView(durationView, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        seekRow.addView(timesRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        content.addView(seekRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4f).toInt()
        })

        val controls = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val btnSize = dp(30f).toInt()
        controls.addView(prevBtn, LinearLayout.LayoutParams(0, btnSize, 1f))
        controls.addView(playBtn, LinearLayout.LayoutParams(0, btnSize, 1f))
        controls.addView(nextBtn, LinearLayout.LayoutParams(0, btnSize, 1f))

        content.addView(controls, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4f).toInt()
        })

        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun updateMedia(
        title: String?,
        artist: String?,
        playing: Boolean,
        art: Bitmap?,
        positionMs: Long = 0L,
        durationMs: Long = 0L
    ) {
        val hasTrack = !title.isNullOrBlank()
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

        if (hasTrack && durationMs > 0L) {
            seekRow.visibility = View.VISIBLE
            val frac = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            if (!seekBarView.isDragging) {
                seekBarView.progress = frac
                elapsedView.text = formatTime(positionMs)
            }
            durationView.text = formatTime(durationMs)
        } else {
            seekRow.visibility = View.GONE
        }

        if (art != null) {
            badgeArt.setPadding(0, 0, 0, 0)
            badgeArt.setImageBitmap(art)
        } else {
            val p = dp(9f).toInt()
            badgeArt.setPadding(p, p, p, p)
            badgeArt.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.MUSIC, primaryTextColor))
        }
        invalidate()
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

        val art = albumArt
        if (art != null && !art.isRecycled) {
            val viewRatio = w / h
            val bmpRatio = art.width.toFloat() / art.height.toFloat().coerceAtLeast(1f)
            if (bmpRatio > viewRatio) {
                val cropW = (art.height * viewRatio).toInt()
                val left = (art.width - cropW) / 2
                srcRect.set(left, 0, left + cropW, art.height)
            } else {
                val cropH = (art.width / viewRatio).toInt()
                val top = (art.height - cropH) / 2
                srcRect.set(0, top, art.width, top + cropH)
            }
            canvas.drawBitmap(art, srcRect, rect, artPaint)
            canvas.drawRect(rect, scrimPaint)
        }
        canvas.restore()
    }

    private fun makeControlBtn(icon: BentoIcon, onClick: () -> Unit): ImageView =
        ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(BentoIconDrawable.forContext(context, icon, primaryTextColor))
            val p = dp(5f).toInt()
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

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(75, 255, 255, 255) }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor }
        private val r = RectF()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val barH = h * 0.24f
            val cy = h / 2f
            r.set(0f, cy - barH / 2f, w, cy + barH / 2f)
            canvas.drawRoundRect(r, barH / 2f, barH / 2f, trackPaint)

            val fx = (w * progress).coerceIn(0f, w)
            if (fx > 0f) {
                r.set(0f, cy - barH / 2f, fx, cy + barH / 2f)
                canvas.drawRoundRect(r, barH / 2f, barH / 2f, fillPaint)
            }
            val thumbR = if (isDragging) h * 0.38f else h * 0.28f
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
