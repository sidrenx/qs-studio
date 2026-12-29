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
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 2x2 AxionOS 2.8-style Media Card with optional blurred/dimmed album art background,
 * top-left art badge, top-right output switcher button, track title, and transport controls.
 */
class MediaCardView(context: Context) : FrameLayout(context) {

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    var cornerRadiusPx: Float = dp(28f)
        set(value) {
            field = value
            invalidate()
        }

    var surfaceColor: Int = Color.parseColor("#D81B2429")
        set(value) {
            field = value
            bgPaint.color = value
            invalidate()
        }

    var cardPaddingPx: Int = dp(16f).toInt()
        set(value) {
            field = value
            content.setPadding(value, value, value, value)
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
        }

    var onPrevClick: (() -> Unit)? = null
    var onPlayPauseClick: (() -> Unit)? = null
    var onNextClick: (() -> Unit)? = null
    var onOutputClick: (() -> Unit)? = null
    var onCardClick: (() -> Unit)? = null

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surfaceColor }
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        alpha = 95
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0.9f) })
    }
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(120, 10, 18, 22) }
    private val clipPath = Path()
    private val rect = RectF()
    private val srcRect = Rect()
    private var albumArt: Bitmap? = null

    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(cardPaddingPx, cardPaddingPx, cardPaddingPx, cardPaddingPx)
    }

    private val badgeArt = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = roundedBg(Color.parseColor("#44FFFFFF"), dp(12f))
        clipToOutline = true
        setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.MUSIC, Color.WHITE))
        val p = dp(10f).toInt()
        setPadding(p, p, p, p)
    }

    private val outputBtn = ImageView(context).apply {
        setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.PHONE_DEVICE, primaryTextColor))
        val p = dp(6f).toInt()
        setPadding(p, p, p, p)
        setOnClickListener { onOutputClick?.invoke() }
    }

    private val titleView = TextView(context).apply {
        text = "No media playing"
        setTextColor(primaryTextColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private val artistView = TextView(context).apply {
        text = ""
        setTextColor(secondaryTextColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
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
        val badgeSize = dp(44f).toInt()
        topRow.addView(badgeArt, LinearLayout.LayoutParams(badgeSize, badgeSize))
        topRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        val outSize = dp(32f).toInt()
        topRow.addView(outputBtn, LinearLayout.LayoutParams(outSize, outSize))

        content.addView(topRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        content.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))
        content.addView(titleView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        content.addView(artistView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(1f).toInt()
        })

        val controls = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val btnSize = dp(34f).toInt()
        controls.addView(prevBtn, LinearLayout.LayoutParams(0, btnSize, 1f))
        controls.addView(playBtn, LinearLayout.LayoutParams(0, btnSize, 1f))
        controls.addView(nextBtn, LinearLayout.LayoutParams(0, btnSize, 1f))

        content.addView(controls, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10f).toInt()
        })

        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun updateMedia(title: String?, artist: String?, playing: Boolean, art: Bitmap?) {
        val safeTitle = if (title.isNullOrBlank()) "No media playing" else title
        titleView.text = safeTitle
        if (artist.isNullOrBlank()) {
            artistView.visibility = View.GONE
        } else {
            artistView.text = artist
            artistView.visibility = View.VISIBLE
        }
        isPlaying = playing
        albumArt = art
        if (art != null) {
            badgeArt.setPadding(0, 0, 0, 0)
            badgeArt.setImageBitmap(art)
        } else {
            val p = dp(10f).toInt()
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
            // Center-crop background album art smoothly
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
            val p = dp(7f).toInt()
            setPadding(p, p, p, p)
            setOnClickListener { onClick() }
        }

    private fun roundedBg(color: Int, radius: Float) =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
        }
}
