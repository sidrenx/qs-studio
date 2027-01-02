package com.qsstudio.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.qsstudio.app.config.IosControlSpec
import com.qsstudio.app.config.IosSemanticColors
import com.qsstudio.app.config.ThemeTokens
import com.qsstudio.app.hook.SystemUiBridge
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** G2 continuous-corner squircle path (superellipse corner blending). */
fun buildSquirclePath(
    path: Path,
    l: Float,
    t: Float,
    r: Float,
    b: Float,
    radius: Float,
    smoothing: Float
) {
    val w = r - l
    val h = b - t
    if (w <= 0f || h <= 0f) return
    val rad = radius.coerceIn(0f, min(w, h) / 2f)
    if (rad <= 0.01f) {
        path.reset()
        path.addRect(l, t, r, b, Path.Direction.CW)
        return
    }
    val s = smoothing.coerceIn(0f, 1f)
    val n = 2f + 4f * s
    val exp = 2f / n
    path.reset()
    if (rad >= min(w, h) / 2f - 0.25f) {
        path.addRoundRect(l, t, r, b, rad, rad, Path.Direction.CW)
        return
    }
    val steps = 9
    path.moveTo(l + rad, t)
    path.lineTo(r - rad, t)
    for (i in 1..steps) {
        val a = (i.toFloat() / steps) * (PI.toFloat() / 2f)
        val px = r - rad + rad * sin(a).toDouble().coerceAtLeast(0.0).toFloat().pow(exp)
        val py = t + rad - rad * cos(a).toDouble().coerceAtLeast(0.0).toFloat().pow(exp)
        path.lineTo(px, py)
    }
    path.lineTo(r, b - rad)
    for (i in 1..steps) {
        val a = (i.toFloat() / steps) * (PI.toFloat() / 2f)
        val px = r - rad + rad * cos(a).toDouble().coerceAtLeast(0.0).toFloat().pow(exp)
        val py = b - rad + rad * sin(a).toDouble().coerceAtLeast(0.0).toFloat().pow(exp)
        path.lineTo(px, py)
    }
    path.lineTo(l + rad, b)
    for (i in 1..steps) {
        val a = (i.toFloat() / steps) * (PI.toFloat() / 2f)
        val px = l + rad - rad * sin(a).toDouble().coerceAtLeast(0.0).toFloat().pow(exp)
        val py = b - rad + rad * cos(a).toDouble().coerceAtLeast(0.0).toFloat().pow(exp)
        path.lineTo(px, py)
    }
    path.lineTo(l, t + rad)
    for (i in 1..steps) {
        val a = (i.toFloat() / steps) * (PI.toFloat() / 2f)
        val px = l + rad - rad * cos(a).toDouble().coerceAtLeast(0.0).toFloat().pow(exp)
        val py = t + rad - rad * sin(a).toDouble().coerceAtLeast(0.0).toFloat().pow(exp)
        path.lineTo(px, py)
    }
    path.close()
}

private val sharedRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeJoin = Paint.Join.ROUND
    strokeCap = Paint.Cap.ROUND
}

fun drawGlassRim(
    canvas: Canvas,
    path: Path,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    tokens: ThemeTokens,
    density: Float,
    isDark: Boolean = true
) {
    if (tokens.rimStrokeDp <= 0f || tokens.rimTopAlpha <= 0) return
    val topA = if (isDark) tokens.rimTopAlpha else 242
    val midA = if (isDark) tokens.rimMidAlpha else 132
    val botA = if (isDark) tokens.rimBottomAlpha else 192
    if (!isDark) {
        sharedRimPaint.shader = null
        sharedRimPaint.strokeWidth = 2.0f * density
        sharedRimPaint.color = Color.argb(24, 20, 26, 36)
        canvas.drawPath(path, sharedRimPaint)
    }
    sharedRimPaint.strokeWidth = (if (isDark) tokens.rimStrokeDp else 1.25f) * density
    sharedRimPaint.shader = LinearGradient(
        left, top, right, bottom,
        intArrayOf(
            Color.argb(topA, 255, 255, 255),
            Color.argb(midA, 255, 255, 255),
            Color.argb(botA, 255, 255, 255)
        ),
        floatArrayOf(0f, 0.5f, 1f),
        Shader.TileMode.CLAMP
    )
    canvas.drawPath(path, sharedRimPaint)
    sharedRimPaint.shader = null
}

/**
 * Applies soft ambient Liquid Glass shadow to an iOS tile or card.
 */
/**
 * Living Liquid Glass tilt lighting (iOS 26 signature):
 * Listens to gravity/accelerometer ONLY while Full QS is visible in iOS mode,
 * low-pass filters device tilt into [-1, +1] light shift, and updates specular rims
 * via zero-allocation Matrix transforms at ~30Hz.
 */
object IosTiltLighting : SensorEventListener {
    @Volatile var lightX: Float = 0f
        private set
    @Volatile var lightY: Float = 0f
        private set
    @Volatile var wallpaperTintColor: Int = Color.TRANSPARENT

    private var sensorManager: SensorManager? = null
    private var active = false
    private var lastEmitMs = 0L
    private var lastMotionMs = 0L
    private var isSleeping = false
    private var lastEmittedX = 0f
    private var lastEmittedY = 0f
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    fun addListener(cb: () -> Unit) {
        if (!listeners.contains(cb)) listeners.add(cb)
    }

    fun removeListener(cb: () -> Unit) {
        listeners.remove(cb)
    }

    fun start(context: Context) {
        if (active) return
        runCatching {
            val sm = sensorManager ?: (context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)
                ?.also { sensorManager = it } ?: return
            val sensor = sm.getDefaultSensor(Sensor.TYPE_GRAVITY)
                ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                ?: return
            active = sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
        }
    }

    fun stop() {
        if (!active) return
        active = false
        runCatching { sensorManager?.unregisterListener(this) }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val gx = event.values.getOrNull(0) ?: return
        val gy = event.values.getOrNull(1) ?: return
        val targetX = (-gx / 6.5f).coerceIn(-1f, 1f)
        val targetY = ((gy - 5.2f) / 6.5f).coerceIn(-1f, 1f)
        lightX = lightX * 0.80f + targetX * 0.20f
        lightY = lightY * 0.80f + targetY * 0.20f

        val now = android.os.SystemClock.uptimeMillis()
        val dx = kotlin.math.abs(lightX - lastEmittedX)
        val dy = kotlin.math.abs(lightY - lastEmittedY)
        val wakeThresh = if (isSleeping) 0.055f else 0.028f
        if (dx < wakeThresh && dy < wakeThresh) {
            if (!isSleeping && lastMotionMs > 0L && (now - lastMotionMs) > 2200L) {
                isSleeping = true
            }
            return
        }
        isSleeping = false
        lastMotionMs = now
        if (now - lastEmitMs < 34L) return
        lastEmitMs = now
        lastEmittedX = lightX
        lastEmittedY = lightY
        for (cb in listeners) cb()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}

fun applyIosShadow(view: View, elevationDp: Float, alpha: Int = 46) {
    val d = view.resources.displayMetrics.density
    view.elevation = elevationDp * d
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val c = Color.argb(alpha.coerceIn(0, 255), 0, 0, 0)
        view.outlineAmbientShadowColor = c
        view.outlineSpotShadowColor = c
    }
}

/**
 * Zero-allocation Liquid Glass tile surface: G2 squircle fill + cached 1dp specular inner rim.
 */
class IosGlassDrawable(
    var fillColor: Int,
    var radiusPx: Float,
    var smoothing: Float,
    private val tokens: ThemeTokens,
    private val density: Float,
    var isDark: Boolean = true
) : Drawable() {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tintBleedPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val depthRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val pressPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()
    private val rimMatrix = Matrix()
    private var lastL = Float.NaN
    private var lastT = Float.NaN
    private var lastR = Float.NaN
    private var lastB = Float.NaN
    private var lastRad = Float.NaN
    private var lastDark = true
    private var pressHighlight = 0f
    private var pressAnim: android.animation.ValueAnimator? = null
    private var touchX = Float.NaN
    private var touchY = Float.NaN

    fun setPressPoint(x: Float, y: Float) {
        touchX = x
        touchY = y
        if (pressHighlight > 0.01f) invalidateSelf()
    }

    fun setPressedHighlight(pressed: Boolean) {
        val target = if (pressed) 1f else 0f
        if (kotlin.math.abs(pressHighlight - target) < 0.01f) return
        pressAnim?.cancel()
        pressAnim = android.animation.ValueAnimator.ofFloat(pressHighlight, target).apply {
            duration = if (pressed) 105L else 210L
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { va ->
                pressHighlight = va.animatedValue as Float
                invalidateSelf()
            }
            start()
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val hasRim = tokens.rimStrokeDp > 0f && tokens.rimTopAlpha > 0
        val inset = if (hasRim) (tokens.rimStrokeDp * density) * 0.5f else 0f
        val l = b.left + inset
        val t = b.top + inset
        val r = b.right - inset
        val bot = b.bottom - inset
        val effRad = (radiusPx - inset).coerceAtLeast(0f)

        if (l != lastL || t != lastT || r != lastR || bot != lastB || effRad != lastRad || isDark != lastDark) {
            lastL = l; lastT = t; lastR = r; lastB = bot; lastRad = effRad; lastDark = isDark
            buildSquirclePath(path, l, t, r, bot, effRad, smoothing)
            if (hasRim) {
                val topSheen = if (isDark) 34 else 76
                val midSheen = if (isDark) 6 else 14
                val botSheen = if (isDark) 18 else 36
                sheenPaint.shader = LinearGradient(
                    l, t, l, bot,
                    intArrayOf(
                        Color.argb(topSheen, 255, 255, 255),
                        Color.argb(midSheen, 255, 255, 255),
                        Color.argb(botSheen, 255, 255, 255)
                    ),
                    floatArrayOf(0f, 0.52f, 1f),
                    Shader.TileMode.CLAMP
                )
                val rimTop = if (isDark) tokens.rimTopAlpha else 242
                val rimMid = if (isDark) tokens.rimMidAlpha else 132
                val rimBot = if (isDark) tokens.rimBottomAlpha else 192
                rimPaint.strokeWidth = (if (isDark) tokens.rimStrokeDp else 1.25f) * density
                rimPaint.shader = LinearGradient(
                    l, t, r, bot,
                    intArrayOf(
                        Color.argb(rimTop, 255, 255, 255),
                        Color.argb(rimMid, 255, 255, 255),
                        Color.argb(rimBot, 255, 255, 255)
                    ),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
            } else {
                sheenPaint.shader = null
                rimPaint.shader = null
            }
        }
        fillPaint.color = fillColor
        canvas.drawPath(path, fillPaint)
        if (hasRim) {
            val wp = IosTiltLighting.wallpaperTintColor
            if (wp != Color.TRANSPARENT && Color.alpha(fillColor) < 215) {
                val bleedA = if (isDark) 22 else 14
                tintBleedPaint.color = Color.argb(bleedA, Color.red(wp), Color.green(wp), Color.blue(wp))
                canvas.drawPath(path, tintBleedPaint)
            }
            canvas.drawPath(path, sheenPaint)
            if (pressHighlight > 0.01f) {
                val maxA = if (isDark) 62f else 84f
                val edgeA = if (isDark) 18f else 28f
                val cx = if (touchX.isFinite()) touchX.coerceIn(l, r) else (l + r) * 0.5f
                val cy = if (touchY.isFinite()) touchY.coerceIn(t, bot) else (t + bot) * 0.5f
                val rad = maxOf(w, h).coerceAtLeast(1f) * 0.78f
                pressPaint.shader = android.graphics.RadialGradient(
                    cx, cy, rad,
                    intArrayOf(
                        Color.argb((pressHighlight * maxA).toInt().coerceIn(0, 255), 255, 255, 255),
                        Color.argb((pressHighlight * edgeA).toInt().coerceIn(0, 255), 255, 255, 255),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawPath(path, pressPaint)
                pressPaint.shader = null
            }
            rimPaint.shader?.let { sh ->
                rimMatrix.reset()
                rimMatrix.setRotate(IosTiltLighting.lightX * 32f + IosTiltLighting.lightY * 14f, (l + r) * 0.5f, (t + bot) * 0.5f)
                rimMatrix.postTranslate(IosTiltLighting.lightX * w * 0.14f, IosTiltLighting.lightY * h * 0.14f)
                sh.setLocalMatrix(rimMatrix)
            }
            // Subtle inner Fresnel depth edge + tilt-reactive specular highlight rim
            depthRimPaint.strokeWidth = (tokens.rimStrokeDp * density) * (if (isDark) 1.9f else 2.2f)
            depthRimPaint.color = if (isDark) Color.argb(24, 0, 0, 0) else Color.argb(24, 20, 26, 36)
            canvas.drawPath(path, depthRimPaint)
            rimPaint.alpha = (255f.coerceAtMost(215f + pressHighlight * 40f)).toInt()
            canvas.drawPath(path, rimPaint)
            rimPaint.alpha = 255
        }
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}

/**
 * iOS 18–26 Connectivity 2x2 module (160x160 dp, G2 Squircle r=36 dp, 14 dp padding):
 * - Top-left, Top-right, Bottom-left: 58x58 dp circles (Airplane, AirDrop/QuickShare, Wi-Fi) -> tap toggles directly
 * - Bottom-right: 2x2 cluster of 26x26 dp mini-circles (6 dp gap: BT, Cell, Hotspot, VPN/DataSaver) -> tap opens Expanded Connectivity card!
 * - Holding anywhere for 220 ms triggers medium haptic + shared-bounds Context Morph overlay.
 */
class IosConnectivityView(
    context: Context,
    private val bridge: SystemUiBridge,
    private var isDark: Boolean,
    private var tinted: Boolean,
    private val tokens: ThemeTokens,
    private val hapticsEnabled: () -> Boolean,
    private val onExpand: () -> Unit
) : View(context) {

    private val density = context.resources.displayMetrics.density
    private fun dpF(v: Float) = v * density
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cardRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val pressPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var cardPressed = false
    private var cachedW = -1f
    private var cachedH = -1f
    private var cachedDark = true
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpF(0.75f)
        color = Color.argb(46, 255, 255, 255)
    }
    private val cardPath = Path()
    private val path = Path()
    private val rimMatrix = Matrix()
    private val miniClusterRect = RectF()
    private val iconDrawables = HashMap<BentoIcon, BentoIconDrawable>()
    private val handler = Handler(Looper.getMainLooper())
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private data class Cell(val spec: String, val icon: BentoIcon, val small: Boolean, val rect: RectF)
    private val cells = listOf(
        Cell("airplane", BentoIcon.AIRPLANE, false, RectF()),
        Cell("quickshare", BentoIcon.QUICK_SHARE, false, RectF()),
        Cell("wifi", BentoIcon.WIFI, false, RectF()),
        Cell("bt", BentoIcon.BLUETOOTH, true, RectF()),
        Cell("cell", BentoIcon.CELL, true, RectF()),
        Cell("hotspot", BentoIcon.HOTSPOT, true, RectF()),
        Cell("saver", BentoIcon.DATA_SAVER, true, RectF())
    )

    private val cellActive = BooleanArray(cells.size)
    private val cellFillCol = IntArray(cells.size)
    private val cellIconCol = IntArray(cells.size)
    private val cellInit = BooleanArray(cells.size)
    private val cellColorAnim = arrayOfNulls<android.animation.ValueAnimator>(cells.size)
    private val cellScale = FloatArray(cells.size) { 1f }
    private val cellScaleAnim = arrayOfNulls<android.animation.ValueAnimator>(cells.size)

    private var pressedCell = -1
    private var pressedMiniCluster = false
    private var downX = 0f
    private var downY = 0f
    private var longFired = false
    private val preSwellRunnable = Runnable {
        if (!longFired && (pressedCell >= 0 || pressedMiniCluster)) {
            cardPressed = true
            invalidate()
            animate().cancel()
            animate().scaleX(1.035f).scaleY(1.035f).setDuration(140L).start()
            applyIosShadow(this, IosControlSpec.SHADOW_PRESSED_ELEV_DP, 80)
        }
    }
    private val longRunnable = Runnable {
        longFired = true
        if (pressedCell in cells.indices) animateCellScale(pressedCell, 1f, 140L)
        if (hapticsEnabled()) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.medium)
        animate().cancel()
        animate().scaleX(1.06f).scaleY(1.06f).setDuration(120L).start()
        onExpand()
    }

    init {
        isClickable = true
        isFocusable = true
        applyIosShadow(this, IosControlSpec.SHADOW_IDLE_ELEV_DP)
    }

    private fun lerpColor(from: Int, to: Int, f: Float): Int {
        val c = f.coerceIn(0f, 1f)
        val a = (Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * c).toInt()
        val r = (Color.red(from) + (Color.red(to) - Color.red(from)) * c).toInt()
        val g = (Color.green(from) + (Color.green(to) - Color.green(from)) * c).toInt()
        val b = (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * c).toInt()
        return Color.argb(a, r, g, b)
    }

    private fun animateCellScale(idx: Int, target: Float, durationMs: Long, overshoot: Boolean = false) {
        if (idx !in cells.indices) return
        cellScaleAnim[idx]?.cancel()
        val start = cellScale[idx]
        cellScaleAnim[idx] = android.animation.ValueAnimator.ofFloat(start, target).apply {
            duration = durationMs
            interpolator = if (overshoot) {
                android.view.animation.OvershootInterpolator(2.2f)
            } else {
                android.view.animation.DecelerateInterpolator()
            }
            addUpdateListener { va ->
                cellScale[idx] = va.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun refresh(animate: Boolean = true) {
        for (i in cells.indices) {
            val c = cells[i]
            val active = runCatching { bridge.readTileState(c.spec).active }.getOrDefault(false)
            val targetFill = if (active) IosSemanticColors.activeFor(c.spec).fill
            else IosSemanticColors.inactiveBadge(isDark, tinted)
            val targetIcon = if (active) IosSemanticColors.activeFor(c.spec).icon
            else IosSemanticColors.inactiveIcon(isDark)
            cellActive[i] = active

            if (!cellInit[i] || !animate || !isAttachedToWindow) {
                cellColorAnim[i]?.cancel()
                cellColorAnim[i] = null
                cellFillCol[i] = targetFill
                cellIconCol[i] = targetIcon
                cellInit[i] = true
            } else if (cellFillCol[i] != targetFill || cellIconCol[i] != targetIcon) {
                cellColorAnim[i]?.cancel()
                val fFill = cellFillCol[i]
                val fIcon = cellIconCol[i]
                cellColorAnim[i] = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 210L
                    interpolator = android.view.animation.DecelerateInterpolator()
                    addUpdateListener { va ->
                        val f = va.animatedValue as Float
                        cellFillCol[i] = lerpColor(fFill, targetFill, f)
                        cellIconCol[i] = lerpColor(fIcon, targetIcon, f)
                        invalidate()
                    }
                    start()
                }
            }
        }
        invalidate()
    }

    private fun layoutCells() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val minDim = min(w, h)
        val scale = minDim / 160f
        val pad = 14f * scale
        val bigSz = 58f * scale
        val miniSz = 26f * scale
        val miniGap = 6f * scale
        val miniBlock = miniSz * 2f + miniGap

        // Anchor each 2x2 quadrant symmetrically inside the actual w x h card
        // so portrait (1:1) and landscape (wide) both keep crisp even margins
        val leftX = pad
        val rightX = (w - pad - bigSz).coerceAtLeast(leftX + bigSz * 0.8f)
        val topY = pad
        val botY = (h - pad - bigSz).coerceAtLeast(topY + bigSz * 0.8f)

        cells[0].rect.set(leftX, topY, leftX + bigSz, topY + bigSz)
        cells[1].rect.set(rightX, topY, rightX + bigSz, topY + bigSz)
        cells[2].rect.set(leftX, botY, leftX + bigSz, botY + bigSz)

        val mx = rightX + (bigSz - miniBlock) * 0.5f
        val my = botY + (bigSz - miniBlock) * 0.5f
        cells[3].rect.set(mx, my, mx + miniSz, my + miniSz)
        cells[4].rect.set(mx + miniSz + miniGap, my, mx + miniBlock, my + miniSz)
        cells[5].rect.set(mx, my + miniSz + miniGap, mx + miniSz, my + miniBlock)
        cells[6].rect.set(mx + miniSz + miniGap, my + miniSz + miniGap, mx + miniBlock, my + miniBlock)
        miniClusterRect.set(
            mx - 4f * scale,
            my - 4f * scale,
            mx + miniBlock + 4f * scale,
            my + miniBlock + 4f * scale
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val hasRim = tokens.rimStrokeDp > 0f && tokens.rimTopAlpha > 0
        if (w != cachedW || h != cachedH || isDark != cachedDark) {
            cachedW = w; cachedH = h; cachedDark = isDark
            val scale = min(w, h) / 160f
            val inset = if (hasRim) (tokens.rimStrokeDp * density) * 0.5f else 0f
            val cardRadius = (IosControlSpec.RADIUS_MODULE_DP * scale - inset)
                .coerceAtLeast(0f)
                .coerceAtMost(min(w, h) * 0.5f)
            buildSquirclePath(cardPath, inset, inset, w - inset, h - inset, cardRadius, tokens.cornerSmoothing)
            sheenPaint.shader = LinearGradient(
                inset, inset, inset, h - inset,
                intArrayOf(
                    Color.argb(if (isDark) 34 else 76, 255, 255, 255),
                    Color.argb(if (isDark) 6 else 14, 255, 255, 255),
                    Color.argb(if (isDark) 18 else 36, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            if (hasRim) {
                val topA = if (isDark) tokens.rimTopAlpha else 242
                val midA = if (isDark) tokens.rimMidAlpha else 132
                val botA = if (isDark) tokens.rimBottomAlpha else 192
                cardRimPaint.strokeWidth = (if (isDark) tokens.rimStrokeDp else 1.25f) * density
                cardRimPaint.shader = LinearGradient(
                    inset, inset, w - inset, h - inset,
                    intArrayOf(
                        Color.argb(topA, 255, 255, 255),
                        Color.argb(midA, 255, 255, 255),
                        Color.argb(botA, 255, 255, 255)
                    ),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
            } else {
                cardRimPaint.shader = null
            }
            layoutCells()
        }
        fillPaint.color = IosSemanticColors.inactiveTileFill(isDark, tinted)
        canvas.drawPath(cardPath, fillPaint)
        canvas.drawPath(cardPath, sheenPaint)
        if (cardPressed) {
            pressPaint.color = Color.argb(if (isDark) 32 else 48, 255, 255, 255)
            canvas.drawPath(cardPath, pressPaint)
        }
        if (hasRim) {
            cardRimPaint.shader?.let { sh ->
                rimMatrix.reset()
                rimMatrix.setRotate(IosTiltLighting.lightX * 28f + IosTiltLighting.lightY * 12f, w * 0.5f, h * 0.5f)
                rimMatrix.postTranslate(IosTiltLighting.lightX * w * 0.12f, IosTiltLighting.lightY * h * 0.12f)
                sh.setLocalMatrix(rimMatrix)
            }
            if (!isDark) {
                rimPaint.strokeWidth = 2.0f * density
                rimPaint.color = Color.argb(24, 20, 26, 36)
                canvas.drawPath(cardPath, rimPaint)
            }
            canvas.drawPath(cardPath, cardRimPaint)
        }
        for (i in cells.indices) {
            val c = cells[i]
            if (!cellInit[i]) {
                val active = runCatching { bridge.readTileState(c.spec).active }.getOrDefault(false)
                cellActive[i] = active
                cellFillCol[i] = if (active) IosSemanticColors.activeFor(c.spec).fill
                else IosSemanticColors.inactiveBadge(isDark, tinted)
                cellIconCol[i] = if (active) IosSemanticColors.activeFor(c.spec).icon
                else IosSemanticColors.inactiveIcon(isDark)
                cellInit[i] = true
            }
            val cx = c.rect.centerX()
            val cy = c.rect.centerY()
            val sc = cellScale[i]

            canvas.save()
            if (sc != 1f) canvas.scale(sc, sc, cx, cy)
            path.reset()
            path.addOval(c.rect, Path.Direction.CW)
            fillPaint.color = cellFillCol[i]
            canvas.drawPath(path, fillPaint)
            if (!cellActive[i]) {
                rimPaint.strokeWidth = dpF(0.75f)
                rimPaint.color = if (isDark) Color.argb(46, 255, 255, 255) else Color.argb(24, 28, 30, 36)
                canvas.drawPath(path, rimPaint)
            }
            val iconColor = cellIconCol[i]
            val icon = iconDrawables.getOrPut(c.icon) { BentoIconDrawable(c.icon, iconColor, density = density, iosStyle = true) }
            icon.iconTint = iconColor
            val iconSize = c.rect.width() * if (c.small) 0.54f else 0.48f
            icon.setBounds(
                (cx - iconSize / 2f).toInt(), (cy - iconSize / 2f).toInt(),
                (cx + iconSize / 2f).toInt(), (cy + iconSize / 2f).toInt()
            )
            icon.draw(canvas)
            canvas.restore()
        }
    }

    private fun hitLargeCell(x: Float, y: Float): Int {
        layoutCells()
        for (i in 0..2) {
            if (cells[i].rect.contains(x, y)) return i
        }
        return -1
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                longFired = false
                pressedCell = hitLargeCell(event.x, event.y)
                pressedMiniCluster = pressedCell < 0 && miniClusterRect.contains(event.x, event.y)
                handler.removeCallbacks(preSwellRunnable)
                handler.removeCallbacks(longRunnable)
                handler.postDelayed(longRunnable, IosControlSpec.LONG_PRESS_MORPH_MS)
                if (pressedCell >= 0) {
                    // Authentic iOS: pressing a primary connectivity circle pops only that circle first
                    animateCellScale(pressedCell, 1.09f, 110L)
                    handler.postDelayed(preSwellRunnable, 150L)
                } else {
                    cardPressed = true
                    invalidate()
                    animate().cancel()
                    animate().scaleX(1.035f).scaleY(1.035f).setDuration(130L).start()
                    applyIosShadow(this, IosControlSpec.SHADOW_PRESSED_ELEV_DP, 80)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot((event.x - downX).toDouble(), (event.y - downY).toDouble()) > slop * 1.35) {
                    handler.removeCallbacks(preSwellRunnable)
                    handler.removeCallbacks(longRunnable)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(preSwellRunnable)
                handler.removeCallbacks(longRunnable)
                val idx = pressedCell
                if (idx >= 0) animateCellScale(idx, 1f, 240L, overshoot = true)
                cardPressed = false
                invalidate()
                animate().cancel()
                animate().scaleX(1f).scaleY(1f).setDuration(220L).start()
                applyIosShadow(this, IosControlSpec.SHADOW_IDLE_ELEV_DP)
                if (!longFired) {
                    if (idx >= 0) {
                        val spec = cells[idx].spec
                        runCatching { bridge.toggleTileDirect(spec) }
                        if (hapticsEnabled()) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.light)
                        post { refresh(animate = true) }
                        postDelayed({ refresh(animate = true) }, 160L)
                        postDelayed({ refresh(animate = true) }, 520L)
                    } else if (pressedMiniCluster || hitLargeCell(event.x, event.y) < 0) {
                        if (hapticsEnabled()) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.medium)
                        onExpand()
                    }
                }
                pressedCell = -1
                pressedMiniCluster = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(preSwellRunnable)
                handler.removeCallbacks(longRunnable)
                if (pressedCell >= 0) animateCellScale(pressedCell, 1f, 160L)
                cardPressed = false
                invalidate()
                animate().cancel()
                animate().scaleX(1f).scaleY(1f).setDuration(160L).start()
                applyIosShadow(this, IosControlSpec.SHADOW_IDLE_ELEV_DP)
                pressedCell = -1
                pressedMiniCluster = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(preSwellRunnable)
        handler.removeCallbacks(longRunnable)
        cellColorAnim.forEach { it?.cancel() }
        cellScaleAnim.forEach { it?.cancel() }
        super.onDetachedFromWindow()
    }
}

/** Dashed 72dp edit-mode placeholder circle (Light/Dark aware). */
class DashedCircleView(
    context: Context,
    isDark: Boolean = true
) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.15f * density
        color = if (isDark) Color.argb(62, 255, 255, 255) else Color.argb(54, 28, 28, 30)
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(4.5f * density, 4.5f * density), 0f)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val inset = paint.strokeWidth
        val d = minOf(width, height).toFloat() - inset * 2
        if (d <= 0f) return
        canvas.drawCircle(width / 2f, height / 2f, d / 2f, paint)
    }
}

/** Curved resize arc hugging the bottom-right corner of editable iOS controls. */
class IosResizeArcView(
    context: Context,
    isDark: Boolean = true
) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.6f * density
        strokeCap = Paint.Cap.ROUND
        color = if (isDark) Color.argb(230, 255, 255, 255) else Color.argb(215, 28, 28, 30)
    }
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val r = minOf(width, height) * 0.62f
        val pad = paint.strokeWidth * 0.5f + 2f * density
        rect.set(width - r * 2f - pad, height - r * 2f - pad, width - pad, height - pad)
        canvas.drawArc(rect, 6f, 78f, false, paint)
    }
}

/**
 * Circular 36dp Liquid Glass icon button used by iOS header (+ / Power).
 * When glyph == 1 (Power) and onPowerHoldTriggered != null, requires an authentic iOS
 * ~420ms press-and-hold with progressive halo ring + swell + Taptic medium haptic.
 */
class IosCircleGlyphView(
    context: Context,
    private val glyph: Int, // 0 = plus, 1 = power
    private val tokens: ThemeTokens,
    private val isDark: Boolean = true
) : View(context) {
    var onPowerHoldTriggered: (() -> Unit)? = null
    var hapticsEnabled: () -> Boolean = { true }

    private val density = context.resources.displayMetrics.density
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val circlePath = Path()
    private val arcRect = RectF()
    private val ringRect = RectF()
    private var holdProgress = 0f
    private var holdAnim: android.animation.ValueAnimator? = null
    private var holdFired = false

    init {
        applyIosShadow(this, 4f, 38)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val holdCb = if (glyph == 1) onPowerHoldTriggered else null
        if (holdCb == null) return super.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                holdFired = false
                holdAnim?.cancel()
                animate().cancel()
                animate().scaleX(1.14f).scaleY(1.14f).setDuration(380L).start()
                if (hapticsEnabled()) BentoMotion.performIosHaptic(this, BentoMotion.IosHapticKind.selection)
                holdAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 420L
                    interpolator = android.view.animation.DecelerateInterpolator()
                    addUpdateListener { va ->
                        holdProgress = va.animatedValue as Float
                        invalidate()
                        if (!holdFired && holdProgress >= 0.99f) {
                            holdFired = true
                            if (hapticsEnabled()) BentoMotion.performIosHaptic(this@IosCircleGlyphView, BentoMotion.IosHapticKind.medium)
                            holdCb()
                            holdProgress = 0f
                            invalidate()
                            animate().cancel()
                            animate().scaleX(1f).scaleY(1f).setDuration(240L)
                                .setInterpolator(android.view.animation.OvershootInterpolator(1.8f))
                                .start()
                        }
                    }
                    start()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                holdAnim?.cancel()
                holdAnim = null
                if (!holdFired) {
                    holdProgress = 0f
                    invalidate()
                    animate().cancel()
                    animate().scaleX(1f).scaleY(1f).setDuration(220L)
                        .setInterpolator(android.view.animation.OvershootInterpolator(2.0f))
                        .start()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        holdAnim?.cancel()
        holdAnim = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val inset = (tokens.rimStrokeDp * density) * 0.5f
        circlePath.reset()
        circlePath.addOval(RectF(inset, inset, w - inset, h - inset), Path.Direction.CW)
        fillPaint.color = if (isDark) Color.argb(44, 255, 255, 255) else Color.argb(192, 255, 255, 255)
        canvas.drawPath(circlePath, fillPaint)
        sheenPaint.shader = LinearGradient(
            inset, inset, inset, h - inset,
            intArrayOf(
                Color.argb(if (isDark) 32 else 74, 255, 255, 255),
                Color.argb(6, 255, 255, 255),
                Color.argb(if (isDark) 16 else 32, 255, 255, 255)
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(circlePath, sheenPaint)
        sheenPaint.shader = null
        drawGlassRim(canvas, circlePath, inset, inset, w - inset, h - inset, tokens, density, isDark)

        if (holdProgress > 0.01f) {
            val rInset = ringPaint.strokeWidth * 0.65f
            ringRect.set(rInset, rInset, w - rInset, h - rInset)
            ringPaint.color = if (isDark) Color.argb(235, 255, 255, 255) else IosControlSpec.COLOR_RED
            canvas.drawArc(ringRect, -90f, 360f * holdProgress, false, ringPaint)
        }

        val cx = w * 0.5f
        val cy = h * 0.5f
        val r = min(w, h) * 0.24f
        strokePaint.color = if (isDark) Color.WHITE else IosSemanticColors.darkInk()
        if (glyph == 0) {
            canvas.drawLine(cx - r, cy, cx + r, cy, strokePaint)
            canvas.drawLine(cx, cy - r, cx, cy + r, strokePaint)
        } else {
            val pr = r * 0.88f
            arcRect.set(cx - pr, cy - pr + pr * 0.1f, cx + pr, cy + pr + pr * 0.1f)
            canvas.drawArc(arcRect, -55f, 290f, false, strokePaint)
            canvas.drawLine(cx, cy - pr * 1.15f, cx, cy - pr * 0.05f, strokePaint)
        }
    }
}
