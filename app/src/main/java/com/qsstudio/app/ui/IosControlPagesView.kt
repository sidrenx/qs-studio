package com.qsstudio.app.ui

import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.qsstudio.app.config.IosControlSpec
import com.qsstudio.app.hook.MediaUiState
import com.qsstudio.app.hook.SystemUiBridge
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * iOS 18+ multi-page Control Center pages (Pages 2-4) + Controls Gallery catalog model.
 * Page 0 (Favorites) stays anchored to BentoQsView while vertical swipes step between
 * Media (Page 1), Home Controls (Page 2), and Connectivity (Page 3).
 */
class IosControlPagesView(
    context: Context,
    private val bridge: SystemUiBridge,
    private val onRequestExitToFavorites: () -> Unit,
    private val onOpenSettings: (String) -> Unit = {}
) : FrameLayout(context) {

    data class GalleryControl(
        val id: String,
        val title: String,
        val subtitle: String,
        val category: String,
        val isWidePill: Boolean = false,
        val accentHex: Int = IosControlSpec.COLOR_BLUE
    )

    companion object {
        val GALLERY_CONTROLS: List<GalleryControl> = listOf(
            GalleryControl("camera", "Camera", "Open Camera", "Capture", false, Color.WHITE),
            GalleryControl("video", "Video", "Record Video", "Capture", false, IosControlSpec.COLOR_RED),
            GalleryControl("selfie", "Selfie", "Front Camera", "Capture", false, Color.WHITE),
            GalleryControl("cinematic", "Cinematic", "Depth Video", "Capture", false, IosControlSpec.COLOR_ORANGE),
            GalleryControl("magnifier", "Magnifier", "Zoom View", "Accessibility", true, IosControlSpec.COLOR_BLUE),
            GalleryControl("live_speech", "Live Speech", "Speak Typed Text", "Accessibility", true, IosControlSpec.COLOR_GREEN),
            GalleryControl("voiceover", "VoiceOver", "Screen Reader", "Accessibility", false, IosControlSpec.COLOR_BLUE),
            GalleryControl("assistive_touch", "AssistiveTouch", "Floating Menu", "Accessibility", false, IosControlSpec.COLOR_INDIGO),
            GalleryControl("calculator", "Calculator", "Quick Math", "Utilities", true, IosControlSpec.COLOR_ORANGE),
            GalleryControl("voice_memos", "Voice Memos", "Audio Note", "Utilities", true, IosControlSpec.COLOR_RED),
            GalleryControl("alarm", "Alarm", "Timers & Alarms", "Utilities", false, IosControlSpec.COLOR_ORANGE),
            GalleryControl("shazam", "Shazam", "Recognize Song", "Utilities", false, IosControlSpec.COLOR_BLUE)
        )
    }

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * density).roundToInt()

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downY = 0f
    private var activeIndex = 0 // 0=Media, 1=Home, 2=Connectivity

    private val pages = ArrayList<View>(3)
    private val mediaTitle = TextView(context)
    private val mediaArtist = TextView(context)
    private val mediaArt = ImageView(context)
    private val mediaPlayBtn = TextView(context)
    private val mediaElapsed = TextView(context)
    private val mediaRemaining = TextView(context)
    private val mediaProgressFill = View(context)
    private val mediaProgressTrack = FrameLayout(context)

    init {
        setBackgroundColor(Color.argb(115, 0, 0, 0))
        val mediaPage = buildMediaPage()
        val homePage = buildHomePage()
        val connPage = buildConnectivityPage()
        pages.addAll(listOf(mediaPage, homePage, connPage))
        pages.forEachIndexed { idx, v ->
            v.visibility = if (idx == 0) View.VISIBLE else View.GONE
            addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
    }

    fun showSubPage(subIndex: Int) {
        val clamped = subIndex.coerceIn(0, 2)
        activeIndex = clamped
        pages.forEachIndexed { idx, v ->
            v.visibility = if (idx == clamped) View.VISIBLE else View.GONE
        }
    }

    fun applyMediaState(state: MediaUiState) {
        mediaTitle.text = state.title?.takeIf { it.isNotBlank() } ?: "No Media Playing"
        mediaArtist.text = state.artist?.takeIf { it.isNotBlank() } ?: "System Audio"
        mediaPlayBtn.text = if (state.playing) "❚❚" else "▶"
        mediaElapsed.text = formatTime(state.positionMs)
        val rem = (state.durationMs - state.positionMs).coerceAtLeast(0L)
        mediaRemaining.text = "-${formatTime(rem)}"
        val ratio = if (state.durationMs > 0L) {
            (state.positionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f)
        } else 0f
        mediaProgressTrack.post {
            val lp = mediaProgressFill.layoutParams
            lp.width = (mediaProgressTrack.width * ratio).roundToInt()
            mediaProgressFill.layoutParams = lp
        }
        state.art?.takeIf { !it.isRecycled }?.let { mediaArt.setImageBitmap(it) }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> downY = ev.y
            MotionEvent.ACTION_MOVE -> {
                val dy = ev.y - downY
                if (abs(dy) > touchSlop * 3f) {
                    if (dy > 0 && activeIndex == 0) {
                        onRequestExitToFavorites()
                        return true
                    }
                }
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    private fun buildMediaPage(): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24f), dp(IosControlSpec.TOP_INSET_DP + 14f), dp(24f), dp(IosControlSpec.BOTTOM_INSET_DP))
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = IosLiquidGlassDrawable(Color.argb(64, 30, 38, 48), dp(38f).toFloat())
            setPadding(dp(18f), dp(20f), dp(18f), dp(18f))
        }

        mediaArt.apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = IosLiquidGlassDrawable(Color.argb(70, 255, 255, 255), dp(16f).toFloat())
            clipToOutline = true
        }
        card.addView(mediaArt, LinearLayout.LayoutParams(dp(180f), dp(180f)))

        mediaTitle.apply {
            text = "No Media Playing"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setPadding(0, dp(14f), 0, 0)
        }
        card.addView(mediaTitle)

        mediaArtist.apply {
            text = "System Audio"
            setTextColor(Color.argb(166, 255, 255, 255))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
        }
        card.addView(mediaArtist)

        mediaProgressTrack.apply {
            background = IosLiquidGlassDrawable(Color.argb(46, 255, 255, 255), dp(2f).toFloat(), 0f, false)
            mediaProgressFill.setBackgroundColor(Color.WHITE)
            addView(mediaProgressFill, LayoutParams(0, LayoutParams.MATCH_PARENT))
        }
        val scrubLp = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(4f)).apply {
            topMargin = dp(14f)
        }
        card.addView(mediaProgressTrack, scrubLp)

        val timesRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6f), 0, dp(10f))
        }
        mediaElapsed.apply {
            text = "0:00"
            setTextColor(Color.argb(170, 255, 255, 255))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = android.graphics.Typeface.MONOSPACE
        }
        mediaRemaining.apply {
            text = "-0:00"
            setTextColor(Color.argb(170, 255, 255, 255))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = android.graphics.Typeface.MONOSPACE
            gravity = Gravity.END
        }
        timesRow.addView(mediaElapsed, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        timesRow.addView(mediaRemaining, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        card.addView(timesRow)

        val transport = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val prevBtn = makeCircleAction("⏮", 48f) { invokeBridge(bridge, "skipToPrevious", "previous", "prevMedia") }
        mediaPlayBtn.apply {
            text = "▶"
            setTextColor(Color.BLACK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            gravity = Gravity.CENTER
            background = IosLiquidGlassDrawable(Color.WHITE, dp(24f).toFloat(), 0f, false)
            setOnClickListener { invokeBridge(bridge, "togglePlayPause", "playPause", "toggleMedia") }
        }
        val nextBtn = makeCircleAction("⏭", 48f) { invokeBridge(bridge, "skipToNext", "next", "nextMedia") }
        transport.addView(prevBtn, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        transport.addView(mediaPlayBtn, LinearLayout.LayoutParams(dp(56f), dp(48f)).apply {
            leftMargin = dp(18f)
            rightMargin = dp(18f)
        })
        transport.addView(nextBtn, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        card.addView(transport)

        root.addView(card, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val routeBar = makePillRow("Audio Output", "Bluetooth / Device", IosControlSpec.COLOR_BLUE) {
            invokeBridge(bridge, "openMediaOutputSwitcher", "openOutputSwitcher", "showOutputDialog")
        }
        root.addView(routeBar, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(56f)).apply {
            topMargin = dp(14f)
        })

        val bottomRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            topMarginOrPad(dp(14f))
        }
        val sharePill = makePillRow("Audio Sharing", "Nearby", Color.argb(38, 255, 255, 255)) {
            invokeBridge(bridge, "openMediaOutputSwitcher", "openOutputSwitcher", "showOutputDialog")
        }
        val spatialPill = makePillRow("Spatial", "Auto", Color.argb(38, 255, 255, 255)) {
            onOpenSettings("sound")
        }
        bottomRow.addView(sharePill, LinearLayout.LayoutParams(0, dp(52f), 1f).apply { rightMargin = dp(8f) })
        bottomRow.addView(spatialPill, LinearLayout.LayoutParams(0, dp(52f), 1f).apply { leftMargin = dp(8f) })
        root.addView(bottomRow)

        return ScrollView(context).apply {
            isFillViewport = true
            addView(root)
        }
    }

    private fun buildHomePage(): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24f), dp(IosControlSpec.TOP_INSET_DP + 14f), dp(24f), dp(IosControlSpec.BOTTOM_INSET_DP))
        }
        root.addView(makeSectionHeader("⌂ Home"))

        val scenes = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        scenes.addView(makePillRow("Good Morning", "Scene", Color.argb(190, 212, 160, 23)) { onOpenSettings("home") },
            LinearLayout.LayoutParams(0, dp(72f), 1f).apply { rightMargin = dp(8f) })
        scenes.addView(makePillRow("Good Night", "Scene", Color.argb(190, 62, 61, 107)) { onOpenSettings("home") },
            LinearLayout.LayoutParams(0, dp(72f), 1f).apply { leftMargin = dp(8f) })
        root.addView(scenes, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12f)
        })

        val cameraRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val camCard = TextView(context).apply {
            text = "● LIVE\nCamera Feed"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.BOTTOM or Gravity.START
            setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
            background = IosLiquidGlassDrawable(Color.argb(72, 28, 32, 38), dp(28f).toFloat())
            setOnClickListener { onOpenSettings("home") }
        }
        val rightStack = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        rightStack.addView(makePillRow("Door Lock", "Secured", IosControlSpec.COLOR_GREEN) { onOpenSettings("home") },
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(72f)).apply { bottomMargin = dp(8f) })
        rightStack.addView(makePillRow("Thermostat", "Auto", IosControlSpec.COLOR_ORANGE) { onOpenSettings("home") },
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(72f)).apply { topMargin = dp(8f) })
        cameraRow.addView(camCard, LinearLayout.LayoutParams(0, dp(160f), 1f).apply { rightMargin = dp(8f) })
        cameraRow.addView(rightStack, LinearLayout.LayoutParams(0, dp(160f), 1f).apply { leftMargin = dp(8f) })
        root.addView(cameraRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(16f)
        })

        val openBtn = makePillRow("Open Home App", "", Color.argb(42, 255, 255, 255)) {
            onOpenSettings("home")
        }
        root.addView(openBtn, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(44f)).apply {
            topMargin = dp(20f)
        })
        return ScrollView(context).apply {
            isFillViewport = true
            addView(root)
        }
    }

    private fun buildConnectivityPage(): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24f), dp(IosControlSpec.TOP_INSET_DP + 14f), dp(24f), dp(IosControlSpec.BOTTOM_INSET_DP))
        }
        root.addView(makeSectionHeader("((•)) Connectivity"))

        val specs = listOf(
            Triple("Airplane Mode", "wifi", IosControlSpec.COLOR_ORANGE),
            Triple("Quick Share", "quickshare", IosControlSpec.COLOR_BLUE),
            Triple("Wi-Fi", "wifi", IosControlSpec.COLOR_BLUE),
            Triple("Cellular Data", "cell", IosControlSpec.COLOR_GREEN),
            Triple("Bluetooth", "bt", IosControlSpec.COLOR_BLUE),
            Triple("Personal Hotspot", "hotspot", IosControlSpec.COLOR_GREEN),
            Triple("VPN", "location", Color.argb(42, 255, 255, 255)),
            Triple("Satellite", "airplane", Color.argb(42, 255, 255, 255))
        )

        var idx = 0
        while (idx < specs.size) {
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            val left = specs[idx]
            row.addView(
                makePillRow(left.first, "Tap to toggle", left.third) { invokeBridgeTile(bridge, left.second) },
                LinearLayout.LayoutParams(0, dp(72f), 1f).apply { rightMargin = dp(8f) }
            )
            if (idx + 1 < specs.size) {
                val right = specs[idx + 1]
                row.addView(
                    makePillRow(right.first, "Tap to toggle", right.third) { invokeBridgeTile(bridge, right.second) },
                    LinearLayout.LayoutParams(0, dp(72f), 1f).apply { leftMargin = dp(8f) }
                )
            }
            root.addView(row, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12f)
            })
            idx += 2
        }

        val settingsBtn = makePillRow("Wi-Fi & Network Settings", "", Color.argb(42, 255, 255, 255)) {
            onOpenSettings("wifi")
        }
        root.addView(settingsBtn, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(44f)).apply {
            topMargin = dp(18f)
        })
        return ScrollView(context).apply {
            isFillViewport = true
            addView(root)
        }
    }

    private fun makeSectionHeader(text: String): TextView = TextView(context).apply {
        this.text = text
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }

    private fun makePillRow(title: String, subtitle: String, fillColor: Int, onClick: () -> Unit): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            background = IosLiquidGlassDrawable(fillColor, dp(36f).toFloat())
            setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
            setOnClickListener { onClick() }
            addView(TextView(context).apply {
                text = title
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            if (subtitle.isNotEmpty()) {
                addView(TextView(context).apply {
                    text = subtitle
                    setTextColor(Color.argb(175, 255, 255, 255))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
        }

    private fun makeCircleAction(glyph: String, sizeDp: Float, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = glyph
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER
            background = IosLiquidGlassDrawable(Color.argb(46, 255, 255, 255), dp(sizeDp * 0.5f).toFloat())
            setOnClickListener { onClick() }
        }

    private fun View.topMarginOrPad(px: Int) {
        setPadding(paddingLeft, px, paddingRight, paddingBottom)
    }

    private fun formatTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val min = totalSec / 60L
        val sec = totalSec % 60L
        return String.format(Locale.US, "%d:%02d", min, sec)
    }

    private fun invokeBridge(target: Any, vararg names: String) {
        for (name in names) {
            val m = runCatching { target.javaClass.getMethod(name) }.getOrNull() ?: continue
            if (runCatching { m.invoke(target); true }.getOrDefault(false)) return
        }
    }

    private fun invokeBridgeTile(target: Any, spec: String) {
        for (name in listOf("toggleTile", "clickTile", "refreshTile")) {
            val m = runCatching { target.javaClass.getMethod(name, String::class.java) }.getOrNull() ?: continue
            if (runCatching { m.invoke(target, spec); true }.getOrDefault(false)) return
        }
    }
}
