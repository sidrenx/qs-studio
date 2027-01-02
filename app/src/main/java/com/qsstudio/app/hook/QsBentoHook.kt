package com.qsstudio.app.hook

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.qsstudio.app.config.ConfigStore
import com.qsstudio.app.config.QsConfig
import com.qsstudio.app.ui.BentoQqsBarView
import com.qsstudio.app.ui.BentoQsView
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.ref.WeakReference

/**
 * Hooks Android 17 PixelOS QSFragmentCompose lifecycle & expansion safely.
 * - Double swipe (qsExpansion > 0.06f): mounts full AxionOS-style BentoQsView
 * - Single swipe (panelExpansion > 0.12f && qsExpansion <= 0.06f): mounts compact BentoQqsBarView
 * - Keeps stock ComposeView alive for native Edit Mode, collapsed shade, and Safe Mode fallback.
 */
object QsBentoHook {
    private const val QS_FRAGMENT_COMPOSE = "com.android.systemui.qs.composefragment.QSFragmentCompose"

    private val mainHandler = Handler(Looper.getMainLooper())
    private var appContextRef: WeakReference<Context>? = null
    private var rootFrameRef: WeakReference<FrameLayout>? = null
    private var stockComposeRef: WeakReference<View>? = null
    private var bentoViewRef: WeakReference<BentoQsView>? = null
    private var qqsBarRef: WeakReference<BentoQqsBarView>? = null
    private var bridgeRef: SystemUiBridge? = null

    private var config: QsConfig = QsConfig()
    private var editModeBypass = false
    private var sessionBypass = false
    private var lastQsExpansion = 0f
    private var lastPanelExpansion = 0f
    private var landLoggedCount = 0
    private var prevLandPull = 0f
    private var landAnimValue = -1f
    private var landAnimator: android.animation.ValueAnimator? = null
    private var receiversRegistered = false
    private var healthyPosted = false
    private var loggedFirstExpansion = false
    private var loggedMinHeight = false
    private var loggedTopPadding = false
    private var loggedSplitShade = false
    private var lastStockMediaHidden: Boolean? = null
    private var splitShadeResId: Int = 0
    private var splitShadeHooksInstalled = false
    private var bentoWasShown = false
    private var qqsWasShown = false
    private var bentoPrewarmed = false
    private var lastBentoRefreshMs = 0L
    private var lastStatusReportMs = 0L
    private var isTransitioningNow = false
    private var lastQsExpTimeNs = 0L
    private var qsVelocityPerSec = 0f
    private var peakOpenVelocity = 0f
    private var isClosingQs = false
    private var detentInFull = false
    private val deferredBentoRefreshRunnable = Runnable {
        if (isTransitioningNow) return@Runnable
        val b = bentoViewRef?.get() ?: return@Runnable
        if (!b.isAttachedToWindow) return@Runnable
        lastBentoRefreshMs = android.os.SystemClock.uptimeMillis()
        runCatching { b.refreshAllStates() }
    }

    private fun scheduleDeferredBentoRefresh(delayMs: Long, force: Boolean = false) {
        val now = android.os.SystemClock.uptimeMillis()
        if (!force && now - lastBentoRefreshMs < 450L) return
        mainHandler.removeCallbacks(deferredBentoRefreshRunnable)
        if (delayMs <= 0L) mainHandler.post(deferredBentoRefreshRunnable)
        else mainHandler.postDelayed(deferredBentoRefreshRunnable, delayMs)
    }
    private var keyguardManager: android.app.KeyguardManager? = null
    private var lastContainerKey = ""
    private var shadeRootRef: WeakReference<View>? = null
    private var lastFragmentRef: WeakReference<Any>? = null
    private var lastRootRef: WeakReference<View>? = null
    private val hookedShadeRootClasses = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var qqsTouchCaptured = false
    private var qqsGestureLocked = false
    private var qqsHitVerticalSlider = false
    private var qqsHitHorizontalControl = false
    private var qqsDownRawX = 0f
    private var qqsDownRawY = 0f
    private var qqsPendingDownEvent: android.view.MotionEvent? = null
    private var replayingShadeDown = false
    private val qqsScreenLoc = IntArray(2)

    private fun resetQqsTouchState(qqs: BentoQqsBarView? = qqsBarRef?.get()) {
        qqsTouchCaptured = false
        qqsGestureLocked = false
        qqsHitVerticalSlider = false
        qqsHitHorizontalControl = false
        qqsPendingDownEvent?.recycle()
        qqsPendingDownEvent = null
        qqs?.yieldingToShade = false
    }
    private var loggedQqsHierarchy = false
    private val pendingTileSpecs = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile private var tileFlushScheduled = false
    private val tileFlushRunnable = Runnable {
        tileFlushScheduled = false
        val batch = pendingTileSpecs.toList()
        pendingTileSpecs.clear()
        val bento = bentoViewRef?.get()
        val qqs = qqsBarRef?.get()
        val bentoVis = bento != null && bento.visibility == View.VISIBLE
        val qqsVis = qqs != null && qqs.visibility == View.VISIBLE
        if (!bentoVis && !qqsVis) return@Runnable
        for (spec in batch) {
            if (bentoVis) bento?.refreshTilePublic(spec)
            if (qqsVis) qqs?.refreshTilePublic(spec)
            // Alias propagation: "internet" updates "wifi", etc.
            when (spec.lowercase()) {
                "internet" -> {
                    if (bentoVis) bento?.refreshTilePublic("wifi")
                    if (qqsVis) qqs?.refreshTilePublic("wifi")
                }
                "bluetooth" -> {
                    if (bentoVis) bento?.refreshTilePublic("bt")
                    if (qqsVis) qqs?.refreshTilePublic("bt")
                }
                "modes" -> {
                    if (bentoVis) bento?.refreshTilePublic("dnd")
                    if (qqsVis) qqs?.refreshTilePublic("dnd")
                }
                "datasaver" -> {
                    if (bentoVis) bento?.refreshTilePublic("saver")
                    if (qqsVis) qqs?.refreshTilePublic("saver")
                }
            }
        }
    }
    private val savedMediaViewStates = java.util.WeakHashMap<View, Pair<Int, Float>>()

    private fun isSplitShadeActiveFor(res: android.content.res.Resources?): Boolean {
        if (!config.enabled || !config.landscapeSplitShade || CrashGuard.safeModeActive || config.forceBypass) return false
        val r = res ?: appContextRef?.get()?.resources ?: return false
        return r.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    }

    private fun smoothStep(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return c * c * c * (c * (c * 6f - 15f) + 10f)
    }

    private val configReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            runCatching {
                when (intent.action) {
                    QsConfig.ACTION_CONFIG_UPDATED -> {
                        // Always reload from our ConfigProvider/XSharedPreferences rather than
                        // blindly trusting arbitrary broadcast extras from third-party apps.
                        config = ConfigStore.loadInSystemUi(context)
                        com.qsstudio.app.config.MicroLogger.setEnabled(config.microLogEnabled)
                        sessionBypass = config.forceBypass
                        bridgeRef?.config = config
                        bridgeRef?.hapticsEnabled = config.sliderHaptics
                        com.qsstudio.app.config.MicroLogger.log("CFG", "broadcast configUpdated en=${config.enabled} bypass=${config.forceBypass} split=${config.landscapeSplitShade} qqs=${config.showBentoQqs} qqsCollapse=${config.qqsCollapseEmptySpace} cols=${config.columns} rows=${config.qsRowsPerPage} log=${config.microLogEnabled}")
                        mainHandler.post {
                            lastContainerKey = ""
                            applyContainerLayoutForOrientation(force = true)
                            bentoViewRef?.get()?.updateConfig(config, forceRebuild = true)
                            qqsBarRef?.get()?.updateConfig(config, forceRebuild = true)
                            applyVisibility()
                        }
                    }

                    QsConfig.ACTION_RESET_SAFE_MODE -> {
                        if (CrashGuard.safeModeActive || sessionBypass || bentoViewRef?.get() == null) {
                            CrashGuard.reset(context)
                            sessionBypass = false
                            config = ConfigStore.loadInSystemUi(context)
                            bridgeRef?.config = config
                            bridgeRef?.hapticsEnabled = config.sliderHaptics
                            reportStatus(context, "Active (Safe Mode reset)")
                            mainHandler.post {
                                val frag = lastFragmentRef?.get()
                                val rt = lastRootRef?.get()
                                if (bentoViewRef?.get() == null && frag != null && rt != null) {
                                    runCatching { handleViewCreated(frag, rt) }
                                }
                                applyVisibility()
                            }
                        }
                    }

                    Intent.ACTION_SCREEN_OFF -> {
                        stopMediaTicker()
                        mainHandler.post {
                            bentoViewRef?.get()?.exitEditMode(save = false)
                            bentoViewRef?.get()?.resetToMainPage()
                        }
                        com.qsstudio.app.ui.SystemUiDialogs.dismissActive()
                        com.qsstudio.app.ui.IosExpandedOverlay.dismissActive()
                        com.qsstudio.app.ui.IosTorchOverlay.dismissActive()
                    com.qsstudio.app.ui.IosControlsGallerySheet.dismissActive()
                        com.qsstudio.app.ui.OneUiExpandedOverlay.dismissActive()
                    }

                    "android.media.VOLUME_CHANGED_ACTION" -> {
                        mainHandler.post { bentoViewRef?.get()?.refreshSliders() }
                    }

                    android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED,
                    android.bluetooth.BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED,
                    android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED,
                    android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED,
                    android.bluetooth.BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
                    android.bluetooth.BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
                        enqueueTileRefresh("bt")
                    }

                    android.net.wifi.WifiManager.WIFI_STATE_CHANGED_ACTION,
                    android.net.wifi.WifiManager.NETWORK_STATE_CHANGED_ACTION -> {
                        enqueueTileRefresh("wifi")
                        enqueueTileRefresh("internet")
                    }

                    Intent.ACTION_AIRPLANE_MODE_CHANGED -> {
                        enqueueTileRefresh("airplane")
                        enqueueTileRefresh("wifi")
                        enqueueTileRefresh("cell")
                    }

                    android.app.NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> {
                        enqueueTileRefresh("dnd")
                        enqueueTileRefresh("modes")
                    }

                    android.media.AudioManager.RINGER_MODE_CHANGED_ACTION,
                    "android.media.INTERNAL_RINGER_MODE_CHANGED_ACTION" -> {
                        enqueueTileRefresh("sound")
                        mainHandler.post {
                            bentoViewRef?.get()?.refreshAllStates()
                            qqsBarRef?.get()?.refreshAll()
                        }
                    }

                    android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                        enqueueTileRefresh("battery")
                    }

                    android.location.LocationManager.MODE_CHANGED_ACTION -> {
                        enqueueTileRefresh("location")
                    }

                    android.nfc.NfcAdapter.ACTION_ADAPTER_STATE_CHANGED -> {
                        enqueueTileRefresh("nfc")
                    }
                }
            }
        }
    }

    private var expandSpring: com.qsstudio.app.ui.BentoMotion.SpringRunner? = null

    private fun cancelExpandAnimator() {
        expandSpring?.cancel()
        expandSpring = null
    }

    private fun isSplitShadeLandscape(): Boolean {
        val ctx = appContextRef?.get() ?: return false
        return config.landscapeSplitShade &&
            ctx.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    }

    private fun cancelLandAnimator() {
        landAnimator?.cancel()
        landAnimator = null
        landAnimValue = -1f
    }

    private fun animateLandProgress(
        from: Float,
        to: Float,
        durationMs: Long,
        interp: android.animation.TimeInterpolator
    ) {
        landAnimator?.cancel()
        landAnimValue = from.coerceIn(0f, 1f)
        val anim = android.animation.ValueAnimator.ofFloat(landAnimValue, to.coerceIn(0f, 1f)).apply {
            duration = durationMs
            interpolator = interp
            addUpdateListener {
                landAnimValue = (it.animatedValue as Float).coerceIn(0f, 1f)
                applyVisibility()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (animation === landAnimator) {
                        landAnimator = null
                        landAnimValue = -1f
                        applyVisibility()
                    }
                }
            })
        }
        landAnimator = anim
        anim.start()
    }

    private fun animateQsExpansionTo(target: Float) {
        cancelExpandAnimator()
        val start = lastQsExpansion.coerceIn(0f, 1f)
        if (kotlin.math.abs(target - start) < 0.02f) {
            lastQsExpansion = target
            applyVisibility()
            if (target >= 0.95f) scheduleDeferredBentoRefresh(0L)
            return
        }
        val initialVel = if (target > start) qsVelocityPerSec.coerceAtLeast(1.4f) else qsVelocityPerSec.coerceAtMost(-1.4f)
        val spring = com.qsstudio.app.ui.BentoMotion.SpringRunner(
            stiffness = 340f,
            dampingRatio = 0.88f,
            valueThreshold = 0.004f,
            velocityThreshold = 0.02f,
            onUpdate = { v ->
                val clamped = v.coerceIn(0f, 1f)
                isClosingQs = clamped < lastQsExpansion - 0.001f
                qsVelocityPerSec = expandSpring?.velocity ?: 0f
                lastQsExpansion = clamped
                applyVisibility()
            },
            onEnd = {
                expandSpring = null
                lastQsExpansion = target
                qsVelocityPerSec = 0f
                applyVisibility()
                if (target >= 0.95f) scheduleDeferredBentoRefresh(0L)
            }
        )
        spring.snapTo(start)
        expandSpring = spring
        spring.setTarget(target, initialVelocity = initialVel)
    }

    private fun enqueueTileRefresh(spec: String) {
        bridgeRef?.invalidateTileCache(spec)
        pendingTileSpecs.add(spec)
        if (!tileFlushScheduled) {
            tileFlushScheduled = true
            mainHandler.postDelayed(tileFlushRunnable, 16L)
        }
    }

    private val brightnessObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            runCatching { bentoViewRef?.get()?.refreshSliders() }
        }
    }

    private val quickStateObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean, uri: android.net.Uri?) {
            val key = uri?.lastPathSegment.orEmpty()
            when (key) {
                "mobile_data" -> { enqueueTileRefresh("cell"); enqueueTileRefresh("internet") }
                Settings.Global.AIRPLANE_MODE_ON -> enqueueTileRefresh("airplane")
                Settings.System.ACCELEROMETER_ROTATION -> enqueueTileRefresh("rotation")
                Settings.System.SCREEN_BRIGHTNESS_MODE -> {
                    enqueueTileRefresh("auto_brightness")
                    mainHandler.post { bentoViewRef?.get()?.refreshSliders() }
                }
                "night_display_activated" -> enqueueTileRefresh("night")
                "reduce_bright_colors_activated" -> enqueueTileRefresh("reduce_brightness")
            }
        }
    }

    fun install(lpparam: XC_LoadPackage.LoadPackageParam) {
        installSplitShadeHooks(lpparam.classLoader)

        val qsClass = runCatching {
            XposedHelpers.findClass(QS_FRAGMENT_COMPOSE, lpparam.classLoader)
        }.getOrElse {
            XposedBridge.log("[QsStudio] Class not found: $QS_FRAGMENT_COMPOSE (${it.message})")
            return
        }

        // Wire live MediaData callback straight to both BentoQsView and BentoQqsBarView
        SystemUiRegistry.onMediaChanged = {
            mainHandler.post {
                val snap = bridgeRef?.readMediaState()
                if (snap != null) {
                    bentoViewRef?.get()?.applyMediaState(snap)
                    qqsBarRef?.get()?.applyMediaState(snap)
                    if (snap.playing && (bentoViewRef?.get()?.visibility == View.VISIBLE || qqsBarRef?.get()?.visibility == View.VISIBLE)) {
                        startMediaTicker()
                    } else if (!snap.playing) {
                        stopMediaTicker()
                    }
                }
            }
        }

        // Wire event-driven QSTile state updates directly to ONLY the changed tile (zero polling delay!)
        SystemUiRegistry.onTileUpdated = { spec ->
            bridgeRef?.invalidateTileCache(spec)
            pendingTileSpecs.add(spec)
            if (!tileFlushScheduled) {
                tileFlushScheduled = true
                mainHandler.postDelayed(tileFlushRunnable, 16L)
            }
        }

        // 1) Mount BentoQsView + BentoQqsBarView from onCreateView
        var viewHookCount = 0
        runCatching {
            val unhooks = XposedBridge.hookAllMethods(qsClass, "onCreateView", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    runCatching {
                        val root = param.result as? View ?: return
                        val fragment = param.thisObject ?: return
                        XposedBridge.log("[QsStudio] onCreateView returned ${root.javaClass.name}")
                        handleViewCreated(fragment, root)
                    }.onFailure {
                        handleHookFailure("onCreateView", it)
                    }
                }
            })
            viewHookCount += unhooks.size
            XposedBridge.log("[QsStudio] Hooked onCreateView x${unhooks.size}")
        }.onFailure {
            XposedBridge.log("[QsStudio] Failed hooking onCreateView: ${it.message}")
        }

        if (viewHookCount == 0) {
            runCatching {
                val m = findMethodInHierarchy(qsClass, "onViewCreated", View::class.java, Bundle::class.java)
                if (m != null) {
                    XposedBridge.hookMethod(m, object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            if (param.thisObject?.javaClass != qsClass) return
                            runCatching {
                                val root = param.args[0] as? View ?: return
                                handleViewCreated(param.thisObject, root)
                            }.onFailure { handleHookFailure("onViewCreated", it) }
                        }
                    })
                    XposedBridge.log("[QsStudio] Fallback hooked ${m.declaringClass.simpleName}.onViewCreated")
                }
            }
        }

        // 2) Sync expansion (arg0 = qsExpansion, arg1 = panelExpansionFraction)
        runCatching {
            val unhooks = XposedBridge.hookAllMethods(qsClass, "setQsExpansion", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    runCatching {
                        val qsExp = (param.args.getOrNull(0) as? Float ?: 0f).coerceIn(0f, 1f)
                        val panelExp = (param.args.getOrNull(1) as? Float ?: qsExp).coerceIn(0f, 1f)
                        if (kotlin.math.abs(qsExp - lastQsExpansion) > 0.01f || kotlin.math.abs(panelExp - lastPanelExpansion) > 0.01f) {
                            cancelExpandAnimator()
                        }
                        if (!loggedFirstExpansion && (qsExp > 0.05f || panelExp > 0.15f)) {
                            loggedFirstExpansion = true
                            XposedBridge.log("[QsStudio] setQsExpansion active (qs=$qsExp, panel=$panelExp, args=${param.args.size})")
                            bridgeRef?.discoverSystemUiGraph()
                            appContextRef?.get()?.let { reportStatus(it, "Active on QSFragmentCompose") }
                        }
                        if (isSplitShadeLandscape()) {
                            val newPull = minOf(qsExp, panelExp)
                            val qb = (qsExp * 20).toInt(); val pb = (panelExp * 20).toInt()
                            com.qsstudio.app.config.MicroLogger.logIfChanged(
                                "land_exp",
                                "LAND",
                                "setQsExpansion qs=${qb * 5}% panel=${pb * 5}% arg2=${param.args.getOrNull(2)} pull=${"%.2f".format(newPull)} anim=${"%.2f".format(landAnimValue)}"
                            )
                            if (newPull - prevLandPull > 0.45f && prevLandPull < 0.08f && newPull > 0.65f) {
                                com.qsstudio.app.config.MicroLogger.log("LAND", "jump OPEN ${"%.2f".format(prevLandPull)}->${"%.2f".format(newPull)} triggering 280ms anim")
                                animateLandProgress(0f, newPull, 280L, com.qsstudio.app.ui.BentoMotion.emphasizedDecel)
                            } else if (prevLandPull - newPull > 0.45f && newPull < 0.08f && prevLandPull > 0.65f) {
                                com.qsstudio.app.config.MicroLogger.log("LAND", "jump CLOSE ${"%.2f".format(prevLandPull)}->${"%.2f".format(newPull)} triggering 210ms anim")
                                animateLandProgress(prevLandPull, 0f, 210L, com.qsstudio.app.ui.BentoMotion.emphasizedAccel)
                            } else if (landAnimator != null && kotlin.math.abs(newPull - prevLandPull) > 0.01f && newPull in 0.05f..0.95f) {
                                com.qsstudio.app.config.MicroLogger.log("LAND", "finger drag resumed pull=${"%.3f".format(newPull)} cancel anim")
                                cancelLandAnimator()
                            }
                            prevLandPull = newPull
                        } else {
                            if (config.microLogEnabled) {
                                val qb = (qsExp * 20).toInt(); val pb = (panelExp * 20).toInt()
                                com.qsstudio.app.config.MicroLogger.logIfChanged(
                                    "port_exp",
                                    "EXP",
                                    "setQsExpansion qs=${qb * 5}% panel=${pb * 5}% arg2=${param.args.getOrNull(2)}"
                                )
                            }
                            if (landAnimator != null || landAnimValue >= 0f) {
                                cancelLandAnimator()
                                prevLandPull = 0f
                            }
                        }
                        val curEditExp = if (isSplitShadeLandscape()) minOf(qsExp, panelExp) else qsExp
                        // If System Back / system gesture collapses Full QS while editing, exit Edit Mode cleanly!
                        // (Normal vertical scrolling in Edit Mode is blocked by the shade touch forwarder, so qsExp stays 1f.)
                        if (bentoViewRef?.get()?.isEditing == true && curEditExp <= 0.18f) {
                            bentoViewRef?.get()?.exitEditMode(save = false)
                        }
                        val nowNs = System.nanoTime()
                        val prevExp = lastQsExpansion
                        if (lastQsExpTimeNs > 0L && (nowNs - lastQsExpTimeNs) < 120_000_000L) {
                            val dtSec = ((nowNs - lastQsExpTimeNs) * 1e-9f).coerceIn(0.004f, 0.08f)
                            val instVel = ((qsExp - prevExp) / dtSec).coerceIn(-12f, 12f)
                            qsVelocityPerSec = qsVelocityPerSec * 0.55f + instVel * 0.45f
                        } else {
                            qsVelocityPerSec = 0f
                        }
                        lastQsExpTimeNs = nowNs

                        if (qsExp < prevExp - 0.0015f) {
                            isClosingQs = true
                            peakOpenVelocity = 0f
                        } else if (qsExp > prevExp + 0.0015f) {
                            isClosingQs = false
                            if (qsExp in 0.12f..0.985f) {
                                peakOpenVelocity = maxOf(peakOpenVelocity * 0.90f, qsVelocityPerSec)
                            }
                        }

                        lastQsExpansion = qsExp
                        lastPanelExpansion = panelExp
                        applyVisibility()

                        if (!isSplitShadeLandscape() && !isClosingQs && prevExp < 0.985f && qsExp >= 0.985f) {
                            val launchVel = maxOf(peakOpenVelocity, qsVelocityPerSec)
                            peakOpenVelocity = 0f
                            if (launchVel > 0.55f) {
                                bentoViewRef?.get()?.triggerLandingElastic(launchVel)
                            }
                        }
                    }
                }
            })
            XposedBridge.log("[QsStudio] Hooked setQsExpansion x${unhooks.size}")
        }.onFailure {
            XposedBridge.log("[QsStudio] Failed hooking setQsExpansion: ${it.message}")
        }

        // 3) Track setExpanded(boolean)
        runCatching {
            val unhooks = XposedBridge.hookAllMethods(qsClass, "setExpanded", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    runCatching {
                        val expanded = param.args.firstOrNull() as? Boolean ?: return
                        com.qsstudio.app.config.MicroLogger.log("EXP", "setExpanded($expanded) split=${isSplitShadeLandscape()} qs=${"%.3f".format(lastQsExpansion)} panel=${"%.3f".format(lastPanelExpansion)} prevLand=${"%.3f".format(prevLandPull)}")
                        if (!expanded) {
                                // System Back / shade collapse exits Edit Mode cleanly so Compact QS & notifications stay responsive
                                cancelExpandAnimator()
                                editModeBypass = false
                                val animateLandClose = isSplitShadeLandscape() && prevLandPull > 0.4f &&
                                    bentoViewRef?.get()?.visibility == View.VISIBLE
                                val closeFrom = prevLandPull
                                prevLandPull = 0f
                                lastQsExpansion = 0f
                                lastPanelExpansion = 0f
                                bentoViewRef?.get()?.exitEditMode(save = false)
                                bentoViewRef?.get()?.resetToMainPage()
                                com.qsstudio.app.ui.SystemUiDialogs.dismissActive()
                                com.qsstudio.app.ui.IosExpandedOverlay.dismissActive()
                                com.qsstudio.app.ui.IosTorchOverlay.dismissActive()
                    com.qsstudio.app.ui.IosControlsGallerySheet.dismissActive()
                        com.qsstudio.app.ui.OneUiExpandedOverlay.dismissActive()
                            if (animateLandClose) {
                                animateLandProgress(closeFrom, 0f, 210L, com.qsstudio.app.ui.BentoMotion.emphasizedAccel)
                            } else {
                                if (!isSplitShadeLandscape()) cancelLandAnimator()
                                applyVisibility()
                            }
                        } else {
                                if (!isSplitShadeLandscape() && lastQsExpansion < 0.9f) {
                                    animateQsExpansionTo(1f)
                                } else {
                                    applyVisibility()
                                    scheduleDeferredBentoRefresh(0L)
                                }
                            }
                    }
                }
            })
            XposedBridge.log("[QsStudio] Hooked setExpanded x${unhooks.size}")
        }

        // 4) Track setQsVisible(boolean) for clean hide when shade closes
        runCatching {
            XposedBridge.hookAllMethods(qsClass, "setQsVisible", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val visible = param.args.firstOrNull() as? Boolean ?: return
                    com.qsstudio.app.config.MicroLogger.logIfChanged("qs_vis", "EXP", "setQsVisible($visible) split=${isSplitShadeLandscape()}")
                    if (!visible) {
                            cancelExpandAnimator()
                            val animateLandClose = isSplitShadeLandscape() && prevLandPull > 0.4f &&
                                bentoViewRef?.get()?.visibility == View.VISIBLE
                            val closeFrom = prevLandPull
                            prevLandPull = 0f
                            lastQsExpansion = 0f
                            lastPanelExpansion = 0f
                            bentoViewRef?.get()?.exitEditMode(save = false)
                            bentoViewRef?.get()?.resetToMainPage()
                            com.qsstudio.app.ui.SystemUiDialogs.dismissActive()
                            com.qsstudio.app.ui.IosExpandedOverlay.dismissActive()
                            com.qsstudio.app.ui.IosTorchOverlay.dismissActive()
                    com.qsstudio.app.ui.IosControlsGallerySheet.dismissActive()
                        com.qsstudio.app.ui.OneUiExpandedOverlay.dismissActive()
                        if (animateLandClose) {
                            animateLandProgress(closeFrom, 0f, 200L, com.qsstudio.app.ui.BentoMotion.emphasizedAccel)
                        } else {
                            if (!isSplitShadeLandscape()) cancelLandAnimator()
                            applyVisibility()
                        }
                    }
                }
            })
        }

        // 4b) Dynamically fit Short QS height (both shrink dead space AND grow for 3-4 rows)
        runCatching {
            val unhooks = XposedBridge.hookAllMethods(qsClass, "getQsMinExpansionHeight", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val orig = param.result as? Int ?: return
                    if (orig <= 120 || !shouldCollapseQqsSpace()) {
                        com.qsstudio.app.config.MicroLogger.logIfChanged(
                            "qqs_minh",
                            "QQS",
                            "getQsMinExpansionHeight SKIP orig=$orig en=${config.enabled} showQqs=${config.showBentoQqs} collapse=${config.qqsCollapseEmptySpace} safe=${CrashGuard.safeModeActive} qqsNull=${qqsBarRef?.get()==null} orient=${appContextRef?.get()?.resources?.configuration?.orientation}"
                        )
                        return
                    }
                    val qqs = qqsBarRef?.get() ?: return
                    val desired = qqs.getDesiredBottomPx()
                    val maxAllowed = (qqs.resources.displayMetrics.heightPixels * 0.62f).toInt().coerceAtLeast(orig)
                    val applied = desired in 120..maxAllowed && desired != orig
                    com.qsstudio.app.config.MicroLogger.logIfChanged(
                        "qqs_minh",
                        "QQS",
                        "getQsMinExpansionHeight orig=$orig desired=$desired max=$maxAllowed applied=$applied qqsH=${qqs.height} measH=${qqs.measuredHeight} vis=${qqs.visibility}"
                    )
                    if (applied) {
                        if (!loggedMinHeight) {
                            loggedMinHeight = true
                            XposedBridge.log("[QsStudio] getQsMinExpansionHeight $orig -> $desired")
                        }
                        param.result = desired
                    }
                }
            })
            XposedBridge.log("[QsStudio] Hooked getQsMinExpansionHeight x${unhooks.size}")
        }

        runCatching {
            val unhooks = XposedBridge.hookAllMethods(qsClass, "calculateNotificationsTopPadding", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val isQsExpanding = param.args.firstOrNull() as? Boolean ?: false
                    val orig = (param.result as? Number)?.toFloat() ?: return
                    if (isQsExpanding || orig <= 120f || !shouldCollapseQqsSpace()) {
                        com.qsstudio.app.config.MicroLogger.logIfChanged(
                            "qqs_tpad",
                            "QQS",
                            "calcNotifTopPad SKIP orig=${orig.toInt()} expanding=$isQsExpanding should=${shouldCollapseQqsSpace()}"
                        )
                        return
                    }
                    val qqs = qqsBarRef?.get() ?: return
                    val desired = qqs.getDesiredBottomPx().toFloat()
                    val maxAllowed = (qqs.resources.displayMetrics.heightPixels * 0.62f).coerceAtLeast(orig)
                    val applied = desired in 120f..maxAllowed && desired != orig
                    com.qsstudio.app.config.MicroLogger.logIfChanged(
                        "qqs_tpad",
                        "QQS",
                        "calcNotifTopPad orig=${orig.toInt()} desired=${desired.toInt()} max=${maxAllowed.toInt()} applied=$applied qqsH=${qqs.height} measH=${qqs.measuredHeight} vis=${qqs.visibility}"
                    )
                    if (applied) {
                        if (!loggedTopPadding) {
                            loggedTopPadding = true
                            XposedBridge.log("[QsStudio] calculateNotificationsTopPadding $orig -> $desired")
                        }
                        param.result = desired
                    }
                }
            })
            XposedBridge.log("[QsStudio] Hooked calculateNotificationsTopPadding x${unhooks.size}")
        }

        // 5) Clean up on onDestroyView
        runCatching {
            val m = findMethodInHierarchy(qsClass, "onDestroyView")
            if (m != null) {
                XposedBridge.hookMethod(m, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (param.thisObject?.javaClass != qsClass) return
                        runCatching {
                            cancelExpandAnimator()
                            stopMediaTicker()
                            mainHandler.removeCallbacks(tileFlushRunnable)
                            mainHandler.removeCallbacks(deferredBentoRefreshRunnable)
                            tileFlushScheduled = false
                            bentoPrewarmed = false
                            isTransitioningNow = false
                            pendingTileSpecs.clear()
                            lastContainerKey = ""
                            resetQqsTouchState()
                            shadeRootRef = null
                            com.qsstudio.app.ui.SystemUiDialogs.dismissActive()
                            setStockMediaHidden(null, false)
                            bentoViewRef?.get()?.let { (it.parent as? ViewGroup)?.removeView(it) }
                            qqsBarRef?.get()?.let { (it.parent as? ViewGroup)?.removeView(it) }
                            bridgeRef?.destroy()
                            bridgeRef = null
                            bentoViewRef = null
                            qqsBarRef = null
                            stockComposeRef = null
                            rootFrameRef = null
                            scannedRootForMedia = false
                            lastStockMediaHidden = null
                            SystemUiRegistry.pruneStockMediaViews()
                        }
                    }
                })
            }
        }

        // 4c) React promptly to orientation / dark-light mode changes
        runCatching {
            val m = findMethodInHierarchy(qsClass, "onConfigurationChanged", android.content.res.Configuration::class.java)
            if (m != null) {
                XposedBridge.hookMethod(m, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        mainHandler.post {
                            runCatching {
                                applyContainerLayoutForOrientation()
                                bentoViewRef?.get()?.ensureLayoutBuilt()
                                bentoViewRef?.get()?.refreshAllStates()
                                qqsBarRef?.get()?.refreshAll()
                            }
                        }
                    }
                })
            }
        }

        XposedBridge.log("[QsStudio] Hooks registered on $QS_FRAGMENT_COMPOSE")
    }

    private fun shouldCollapseQqsSpace(): Boolean {
        if (!config.enabled || !config.showBentoQqs || !config.qqsCollapseEmptySpace) return false
        if (CrashGuard.safeModeActive || editModeBypass || sessionBypass) return false
        if (qqsBarRef?.get() == null) return false
        val ctx = appContextRef?.get() ?: return false
        if (ctx.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) return false
        return true
    }

    private fun findMethodInHierarchy(start: Class<*>, name: String, vararg params: Class<*>): java.lang.reflect.Method? {
        var c: Class<*>? = start
        while (c != null && c != Any::class.java) {
            runCatching { return c!!.getDeclaredMethod(name, *params) }
            c = c.superclass
        }
        return null
    }

    private fun handleViewCreated(fragment: Any, root: View) {
        val ctx = root.context ?: return
        appContextRef = WeakReference(ctx.applicationContext)
        SystemUiRegistry.appContext = ctx.applicationContext
        lastFragmentRef = WeakReference(fragment)
        lastRootRef = WeakReference(root)
        config = ConfigStore.loadInSystemUi(ctx)
        com.qsstudio.app.config.MicroLogger.init(ctx.applicationContext, systemUi = true, enabledFlag = config.microLogEnabled)
        com.qsstudio.app.config.MicroTelemetry.installCrashInterceptor(ctx.applicationContext, "systemui")
        com.qsstudio.app.config.MicroTelemetry.logDeviceSnapshotOnce(ctx.applicationContext)
        sessionBypass = config.forceBypass
        com.qsstudio.app.config.MicroLogger.log("HOOK", "handleViewCreated orient=${ctx.resources.configuration.orientation} en=${config.enabled} bypass=${config.forceBypass} split=${config.landscapeSplitShade} qqs=${config.showBentoQqs} qqsCollapse=${config.qqsCollapseEmptySpace}")
        // Always register observers before Safe Mode check so ACTION_RESET_SAFE_MODE
        // and config updates are never deadlocked when Safe Mode is active.
        registerObservers(ctx)

        val safeToRun = CrashGuard.checkAndRecordStart(ctx, config.crashGuardEnabled)
        if (!safeToRun) {
            com.qsstudio.app.config.MicroLogger.log("ERR", "SAFE MODE active: ${CrashGuard.lastReason}")
            reportStatus(ctx, "SAFE MODE: ${CrashGuard.lastReason}")
            return
        }

        val frame = findFrameLayout(root) ?: run {
            XposedBridge.log("[QsStudio] Could not locate FrameLayoutTouchPassthrough root")
            reportStatus(ctx, "Fallback: FrameLayout not found")
            return
        }

        val stockCompose = findStockComposeView(frame)
        rootFrameRef = WeakReference(frame)
        stockComposeRef = stockCompose?.let { WeakReference(it) }

        bridgeRef?.destroy()
        val bridge = SystemUiBridge(ctx, fragment).apply {
            config = this@QsBentoHook.config
            hapticsEnabled = this@QsBentoHook.config.sliderHaptics
            onTileStateChanged = { spec ->
                invalidateTileCache(spec)
                mainHandler.post {
                    bentoViewRef?.get()?.refreshTilePublic(spec)
                    qqsBarRef?.get()?.refreshTilePublic(spec)
                }
            }
        }
        bridgeRef = bridge

        // Remove any previous instances before mounting
        frame.findViewWithTag<View>("axion_bento_qs_root")?.let { frame.removeView(it) }
        frame.findViewWithTag<View>("axion_bento_qqs_bar")?.let { frame.removeView(it) }

        // Full expanded Bento QS panel (double swipe)
        val bento = BentoQsView(
            context = ctx,
            bridge = bridge,
            config = config,
            onRequestStyleEditor = {
                lastQsExpansion = 0f
                lastPanelExpansion = 0f
                applyVisibility()
                bridge.openTileEditorApp()
            },
            onRequestToggleStock = {
                sessionBypass = !sessionBypass
                applyVisibility()
            },
            onSaveConfig = { updatedCfg, openStyleAfter ->
                config = updatedCfg
                bridgeRef?.config = updatedCfg
                bridgeRef?.hapticsEnabled = updatedCfg.sliderHaptics
                qqsBarRef?.get()?.updateConfig(updatedCfg, forceRebuild = true)
                val appCtx = ctx.applicationContext
                Thread {
                    runCatching { ConfigStore.saveFromSystemUi(appCtx, updatedCfg) }
                    if (openStyleAfter) {
                        mainHandler.post {
                            lastQsExpansion = 0f
                            lastPanelExpansion = 0f
                            applyVisibility()
                            bridge.openTileEditorApp()
                        }
                    }
                }.start()
            }
        ).apply {
            tag = "axion_bento_qs_root"
            visibility = View.GONE
            alpha = 0f
            onEditModeChanged = { editing ->
                if (editing) {
                    installShadeRootTouchForwarder(this)
                    applyVisibility()
                } else {
                    applyVisibility()
                    val snap = bridge.readMediaState()
                    applyMediaState(snap)
                    if (snap.playing) startMediaTicker()
                }
            }
        }

        // Compact Bento QQS strip (single swipe notification shade)
        val qqsBar = BentoQqsBarView(
            context = ctx,
            bridge = bridge,
            config = config
        ).apply {
            tag = "axion_bento_qqs_bar"
            visibility = View.GONE
            alpha = 0f
        }

        frame.addView(
            qqsBar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        )
        frame.addView(
            bento,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        bentoViewRef = WeakReference(bento)
        qqsBarRef = WeakReference(qqsBar)
        scannedRootForMedia = false
        lastStockMediaHidden = null
        applyContainerLayoutForOrientation()
        runCatching { bento.ensureLayoutBuilt() }

        registerObservers(ctx)
        reportStatus(ctx, "Active on QSFragmentCompose")

        if (!healthyPosted) {
            healthyPosted = true
            mainHandler.postDelayed({
                appContextRef?.get()?.let { CrashGuard.markHealthy(it) }
            }, 12_000L)
        }
    }

    private fun applyContainerLayoutForOrientation(force: Boolean = false) {
        val ctx = appContextRef?.get() ?: return
        val isLand = ctx.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val split = isLand && config.landscapeSplitShade
        val dmW = ctx.resources.displayMetrics.widthPixels
        val rootW = rootFrameRef?.get()?.width ?: 0
        val key = "$isLand|$split|$dmW|$rootW"
        if (!force && key == lastContainerKey) return
        lastContainerKey = key

        val frameW = rootW.takeIf {
            it > 0 && if (isLand) it >= (dmW * 0.85f).toInt() else it <= (dmW * 1.15f).toInt()
        } ?: dmW
        val targetW = if (split) {
            // Check if SystemUI native split-shade ALREADY narrowed the QS container to ~50% width!
            val alreadySplitBySystem = rootW in 1 until (dmW * 0.72f).toInt()
            if (alreadySplitBySystem) FrameLayout.LayoutParams.MATCH_PARENT else (frameW * 0.50f).toInt()
        } else {
            FrameLayout.LayoutParams.MATCH_PARENT
        }
        com.qsstudio.app.config.MicroLogger.log(
            if (isLand) "LAND" else "HOOK",
            "applyContainer land=$isLand split=$split dmW=$dmW rootW=$rootW frameW=$frameW targetW=$targetW"
        )

        bentoViewRef?.get()?.let { bento ->
            val lp = (bento.layoutParams as? FrameLayout.LayoutParams)
                ?: FrameLayout.LayoutParams(targetW, FrameLayout.LayoutParams.MATCH_PARENT)
            val newGravity = if (split && targetW != FrameLayout.LayoutParams.MATCH_PARENT) Gravity.START else Gravity.FILL
            if (lp.width != targetW || lp.height != FrameLayout.LayoutParams.MATCH_PARENT || lp.gravity != newGravity) {
                lp.width = targetW
                lp.height = FrameLayout.LayoutParams.MATCH_PARENT
                lp.gravity = newGravity
                bento.layoutParams = lp
            }
        }
        qqsBarRef?.get()?.let { qqs ->
            val lp = (qqs.layoutParams as? FrameLayout.LayoutParams)
                ?: FrameLayout.LayoutParams(targetW, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP)
            val newGravity = if (split && targetW != FrameLayout.LayoutParams.MATCH_PARENT) (Gravity.START or Gravity.TOP) else Gravity.TOP
            if (lp.width != targetW || lp.height != FrameLayout.LayoutParams.WRAP_CONTENT || lp.gravity != newGravity) {
                lp.width = targetW
                lp.height = FrameLayout.LayoutParams.WRAP_CONTENT
                lp.gravity = newGravity
                qqs.layoutParams = lp
            }
        }
    }

    private fun installSplitShadeHooks(cl: ClassLoader) {
        if (splitShadeHooksInstalled) return
        splitShadeHooksInstalled = true

        // 1) Hook Resources.getBoolean for SystemUI's config_use_split_notification_shade
        runCatching {
            val resClass = android.content.res.Resources::class.java
            val m = resClass.getDeclaredMethod("getBoolean", Int::class.javaPrimitiveType)
            XposedBridge.hookMethod(m, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val id = param.args.firstOrNull() as? Int ?: return
                    val res = param.thisObject as? android.content.res.Resources ?: return
                    if (splitShadeResId == 0) {
                        val pkg = runCatching { res.getResourcePackageName(id) }.getOrNull()
                        if (pkg == "com.android.systemui") {
                            val name = runCatching { res.getResourceEntryName(id) }.getOrNull()
                            if (name == "config_use_split_notification_shade") {
                                splitShadeResId = id
                                XposedBridge.log("[QsStudio] Found config_use_split_notification_shade=0x${id.toString(16)}")
                            }
                        }
                    }
                    if (id == splitShadeResId && splitShadeResId != 0 && isSplitShadeActiveFor(res)) {
                        if (!loggedSplitShade) {
                            loggedSplitShade = true
                            XposedBridge.log("[QsStudio] Enabling native SystemUI landscape split shade")
                        }
                        param.result = true
                    }
                }
            })
        }.onFailure {
            XposedBridge.log("[QsStudio] split-shade res hook skipped: ${it.message}")
        }

        // 2) Hook SplitShadeStateControllerImpl & LargeScreenUtils shouldUseSplitNotificationShade
        listOf(
            "com.android.systemui.statusbar.policy.SplitShadeStateControllerImpl",
            "com.android.systemui.util.LargeScreenUtils"
        ).forEach { clsName ->
            runCatching {
                val cls = XposedHelpers.findClass(clsName, cl)
                val unhooks = XposedBridge.hookAllMethods(cls, "shouldUseSplitNotificationShade", object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val res = param.args.firstOrNull { it is android.content.res.Resources } as? android.content.res.Resources
                        if (isSplitShadeActiveFor(res)) {
                            param.result = true
                        }
                    }
                })
                if (unhooks.isNotEmpty()) {
                    XposedBridge.log("[QsStudio] Hooked ${cls.simpleName}.shouldUseSplitNotificationShade x${unhooks.size}")
                }
            }
        }
    }

    private fun findFrameLayout(root: View): FrameLayout? {
        if (root is FrameLayout) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val child = root.getChildAt(i)
                if (child.javaClass.name.contains("FrameLayoutTouchPassthrough") && child is FrameLayout) {
                    return child
                }
            }
        }
        return root.parent as? FrameLayout
    }

    private fun findStockComposeView(frame: FrameLayout): View? {
        for (i in 0 until frame.childCount) {
            val child = frame.getChildAt(i)
            if (child.tag == "axion_bento_qs_root" || child.tag == "axion_bento_qqs_bar") continue
            if (child.javaClass.name.contains("ComposeView")) return child
        }
        for (i in 0 until frame.childCount) {
            val child = frame.getChildAt(i)
            if (child.tag != "axion_bento_qs_root" && child.tag != "axion_bento_qqs_bar") return child
        }
        return null
    }

    private fun dispatchToViewLocal(target: View, ev: android.view.MotionEvent) {
        target.getLocationOnScreen(qqsScreenLoc)
        val copy = android.view.MotionEvent.obtain(ev)
        val dx = ev.rawX - ev.x - qqsScreenLoc[0]
        val dy = ev.rawY - ev.y - qqsScreenLoc[1]
        copy.offsetLocation(dx, dy)
        runCatching { target.dispatchTouchEvent(copy) }
        copy.recycle()
    }

    private fun dispatchToQqsLocal(qqs: BentoQqsBarView, ev: android.view.MotionEvent) =
        dispatchToViewLocal(qqs, ev)

    private fun installShadeRootTouchForwarder(anchor: View) {
        val winRoot = anchor.rootView ?: return
        if (winRoot === anchor || winRoot === rootFrameRef?.get()) return
        if (shadeRootRef?.get() !== winRoot) {
            shadeRootRef = WeakReference(winRoot)
        }
        val cls = winRoot.javaClass
        if (cls == FrameLayout::class.java || cls == ViewGroup::class.java) return
        if (!loggedQqsHierarchy && anchor is BentoQqsBarView && anchor.isAttachedToWindow) {
            loggedQqsHierarchy = true
            runCatching {
                val sb = StringBuilder("[QsStudio] QQS hierarchy: ")
                var cur: View? = anchor
                var depth = 0
                while (cur != null && depth < 6) {
                    val clip = if (cur is ViewGroup) cur.clipChildren else true
                    sb.append("${cur.javaClass.simpleName}(h=${cur.height},b=${cur.bottom},w=${cur.width},clip=$clip) -> ")
                    cur = cur.parent as? View
                    depth++
                }
                XposedBridge.log(sb.toString())
                com.qsstudio.app.config.MicroLogger.log("QQS", sb.toString().removePrefix("[QsStudio] "))
            }
        }
        val clsName = cls.name
        if (!hookedShadeRootClasses.add(clsName)) return
        runCatching {
            val m = findMethodInHierarchy(cls, "dispatchTouchEvent", android.view.MotionEvent::class.java) ?: return@runCatching
            XposedBridge.hookMethod(m, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (replayingShadeDown) return
                    val winRoot = shadeRootRef?.get() ?: return
                    if (param.thisObject !== winRoot) return
                    runCatching {
                        val ev = param.args.firstOrNull() as? android.view.MotionEvent ?: return@runCatching
                        val action = ev.actionMasked

                        // EDIT MODE LOCK: route ALL shade touches strictly into BentoQsView so SystemUI
                        // can NEVER reveal notifications or dismiss Edit Mode until Done / Back is tapped!
                        val curBento = bentoViewRef?.get()
                        val editExpOk = isSplitShadeLandscape() || lastQsExpansion > 0.18f
                        if (curBento != null && curBento.isEditing && curBento.visibility == View.VISIBLE && curBento.alpha > 0.5f && curBento.isAttachedToWindow && editExpOk) {
                            dispatchToViewLocal(curBento, ev)
                            param.result = true
                            return@runCatching
                        }

                        val curQqs = qqsBarRef?.get() ?: run {
                            resetQqsTouchState(null)
                            return@runCatching
                        }

                        if (curQqs.yieldingToShade) {
                            if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) {
                                curQqs.yieldingToShade = false
                            } else if (action != android.view.MotionEvent.ACTION_DOWN) {
                                return@runCatching
                            } else {
                                curQqs.yieldingToShade = false
                            }
                        }

                        if (qqsTouchCaptured) {
                            if (action == android.view.MotionEvent.ACTION_MOVE && !qqsGestureLocked) {
                                val dx = kotlin.math.abs(ev.rawX - qqsDownRawX)
                                val dy = kotlin.math.abs(ev.rawY - qqsDownRawY)
                                val slop = android.view.ViewConfiguration.get(curQqs.context).scaledTouchSlop.toFloat()

                                if (!qqsHitVerticalSlider && dy > slop * 0.85f && dy > dx * 1.15f) {
                                    // Vertical swipe on QQS -> cancel pressed QQS tile & hand gesture back to SystemUI shade!
                                    val cancelEv = android.view.MotionEvent.obtain(ev)
                                    cancelEv.action = android.view.MotionEvent.ACTION_CANCEL
                                    dispatchToQqsLocal(curQqs, cancelEv)
                                    cancelEv.recycle()

                                    val savedDown = qqsPendingDownEvent
                                    qqsPendingDownEvent = null
                                    qqsTouchCaptured = false
                                    qqsGestureLocked = false
                                    curQqs.yieldingToShade = true

                                    if (savedDown != null) {
                                        try {
                                            replayingShadeDown = true
                                            winRoot.dispatchTouchEvent(savedDown)
                                        } finally {
                                            replayingShadeDown = false
                                            savedDown.recycle()
                                        }
                                    }
                                    com.qsstudio.app.config.MicroLogger.log(
                                        "TOUCH",
                                        "SHADE_FWD YIELD_VERT dx=${dx.toInt()} dy=${dy.toInt()} -> shade"
                                    )
                                    return@runCatching
                                } else if (qqsHitHorizontalControl && dx > slop * 0.85f && dx >= dy * 1.1f) {
                                    qqsGestureLocked = true
                                    qqsPendingDownEvent?.recycle()
                                    qqsPendingDownEvent = null
                                } else if (qqsHitVerticalSlider && dy > slop * 0.85f && dy >= dx * 1.1f) {
                                    qqsGestureLocked = true
                                    qqsPendingDownEvent?.recycle()
                                    qqsPendingDownEvent = null
                                }
                            }

                            dispatchToQqsLocal(curQqs, ev)
                            if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) {
                                resetQqsTouchState(curQqs)
                            }
                            param.result = true
                            return@runCatching
                        }

                        if (action != android.view.MotionEvent.ACTION_DOWN) return@runCatching
                        resetQqsTouchState(curQqs)
                        if (!config.enabled || !config.showBentoQqs || CrashGuard.safeModeActive || editModeBypass || sessionBypass) return@runCatching
                        if (curQqs.visibility != View.VISIBLE || curQqs.alpha <= 0.45f || lastQsExpansion > 0.08f || lastPanelExpansion <= 0.25f) return@runCatching
                        if (!curQqs.isAttachedToWindow || curQqs.width <= 0 || curQqs.height <= 0) return@runCatching
                        val ctx = appContextRef?.get() ?: return@runCatching
                        val km = keyguardManager ?: (ctx.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager)
                            ?.also { keyguardManager = it }
                        if (runCatching { km?.isKeyguardLocked == true }.getOrDefault(false)) return@runCatching
                        val hit = curQqs.hitsInteractiveChild(ev.rawX, ev.rawY)
                        if (!hit) {
                            com.qsstudio.app.config.MicroLogger.log("TOUCH", "SHADE_FWD MISS raw=(${ev.rawX.toInt()},${ev.rawY.toInt()}) qqs=(${curQqs.width}x${curQqs.height},a=${"%.2f".format(curQqs.alpha)})")
                            return@runCatching
                        }
                        qqsDownRawX = ev.rawX
                        qqsDownRawY = ev.rawY
                        qqsHitVerticalSlider = curQqs.hitsVerticalSlider(ev.rawX, ev.rawY)
                        qqsHitHorizontalControl = curQqs.hitsHorizontalControl(ev.rawX, ev.rawY)
                        qqsGestureLocked = false
                        qqsPendingDownEvent = android.view.MotionEvent.obtain(ev)
                        qqsTouchCaptured = true
                        com.qsstudio.app.config.MicroLogger.log("TOUCH", "SHADE_FWD CAPTURE raw=(${ev.rawX.toInt()},${ev.rawY.toInt()}) hCtrl=$qqsHitHorizontalControl vSl=$qqsHitVerticalSlider")
                        dispatchToQqsLocal(curQqs, ev)
                        param.result = true
                    }
                }
            })
            XposedBridge.log("[QsStudio] Hooked shade root touch forwarder on $clsName")
        }.onFailure {
            hookedShadeRootClasses.remove(clsName)
            XposedBridge.log("[QsStudio] Failed hooking shade root dispatchTouchEvent: ${it.message}")
        }
    }

    private fun bringToFrontIfNeeded(v: View) {
        val p = v.parent as? ViewGroup ?: return
        if (p.indexOfChild(v) != p.childCount - 1) {
            v.bringToFront()
        }
    }

    private fun applyVisibility() {
        val bento = bentoViewRef?.get() ?: return
        val qqs = qqsBarRef?.get()
        var stock = stockComposeRef?.get()
        if (stock == null) {
            rootFrameRef?.get()?.let { frame ->
                stock = findStockComposeView(frame)
                stockComposeRef = stock?.let { WeakReference(it) }
            }
        }

        val active = config.enabled && !CrashGuard.safeModeActive && !editModeBypass && !sessionBypass
        if (bento.isEditing && bridgeRef?.isDeviceLocked() == true) {
            bento.exitEditMode(save = false)
        }
        val d = bento.resources.displayMetrics.density
        val qsExp = lastQsExpansion.coerceIn(0f, 1f)
        val panelExp = lastPanelExpansion.coerceIn(0f, 1f)
        val isSplitLand = isSplitShadeLandscape()
        val landPull = if (isSplitLand) {
            (if (landAnimValue >= 0f) landAnimValue else minOf(qsExp, panelExp)).coerceIn(0f, 1f)
        } else 0f

        val shadeOpen = active && (panelExp > 0.02f || qsExp > 0.02f || landPull > 0.02f)

        // Pre-warm Bento Full QS while QQS is open (View.INVISIBLE = pre-measured & laid out,
        // zero touch interception, zero draw cost, zero layout stall when swiping QQS -> Full QS!)
        if (shadeOpen && bento.isLayoutEmpty()) {
            applyContainerLayoutForOrientation()
            bento.ensureLayoutBuilt()
        }

        val transitioning = active && if (isSplitLand) {
            landPull > 0.01f && landPull < 0.99f
        } else {
            (qsExp > 0.01f && qsExp < 0.99f) || (panelExp > 0.01f && panelExp < 0.99f && qsExp <= 0.01f)
        }
        isTransitioningNow = transitioning

        // Full-range finger-locked QQS <-> Full QS curves (zero halfway freeze):
        //   QQS glides up & fades out across qsExp 0.00 -> 0.44
        //   Full QS fades in smoothly across qsExp 0.06 -> 0.64 while gliding across 0.02 -> 1.00
        val qqsEnter = smoothStep((panelExp - 0.06f) / 0.28f)
        val qqsExit = smoothStep(qsExp / 0.44f)
        val qqsAlpha = if (active && !isSplitLand && !bento.isEditing && config.showBentoQqs && qqs != null) {
            (qqsEnter * (1f - qqsExit)).coerceIn(0f, 1f)
        } else 0f

        val editLocked = active && bento.isEditing && bridgeRef?.isDeviceLocked() != true && (if (isSplitLand) landPull > 0.18f else qsExp > 0.18f)
        val bentoMotionRaw = if (!active) {
            0f
        } else if (isSplitLand) {
            ((landPull - 0.01f) / 0.92f).coerceIn(0f, 1f)
        } else if (qsExp > 0.02f) {
            ((qsExp - 0.02f) / 0.98f).coerceIn(0f, 1f)
        } else 0f
        val bentoAlpha = if (editLocked) 1f else if (isSplitLand) {
            smoothStep(((landPull - 0.01f) / 0.55f).coerceIn(0f, 1f))
        } else if (qsExp > 0.06f) {
            smoothStep(((qsExp - 0.06f) / 0.58f).coerceIn(0f, 1f))
        } else 0f
        // True 1:1 finger coupling during drag — no artificial double-curve lag!
        val bentoMotion = if (editLocked) 1f else bentoMotionRaw

        val anyCustomVisible = active && (bentoAlpha > 0.01f || qqsAlpha > 0.01f)

        if (anyCustomVisible) {
            com.qsstudio.app.config.MicroTelemetry.startFrameSession(
                bento.context,
                tag = if (isSplitLand) "land" else if (bentoAlpha > 0.01f) "full" else "qqs"
            )
            com.qsstudio.app.config.MicroTelemetry.updateFrameState(
                qsExp = qsExp,
                panelExp = panelExp,
                velocity = qsVelocityPerSec,
                closing = isClosingQs,
                editing = bento.isEditing,
                themeStyle = config.themeStyle
            )
            // 1) Full QS (Bento)
            if (bentoAlpha > 0.01f) {
                if (bento.visibility != View.VISIBLE) {
                    bento.visibility = View.VISIBLE
                }
                if (!bentoWasShown) {
                    bentoWasShown = true
                    bento.notifyPanelOpened()
                    // Do NOT run synchronous 20-IPC refreshAllStates() on frame 1 of swipe!
                    // If already settled (or not transitioning), refresh on next frame; else wait for settle.
                    if (!transitioning) scheduleDeferredBentoRefresh(0L)
                } else if (!transitioning && (if (isSplitLand) landPull >= 0.99f else qsExp >= 0.99f)) {
                    scheduleDeferredBentoRefresh(0L)
                }
                // Fixed child order + zero-layout Z-order swap (no bringToFront() requestLayout!)
                val bentoZ = if (bentoAlpha >= qqsAlpha) 26f * d else 0f
                if (bento.translationZ != bentoZ) bento.translationZ = bentoZ
                val slideDist = (bento.height.takeIf { it > 0 } ?: bento.resources.displayMetrics.heightPixels).toFloat() * 0.28f
                // Subtle tactile detent tick when crossing QQS <-> Full QS threshold (with hysteresis)
                if (!isSplitLand && !bento.isEditing && config.sliderHaptics) {
                    if (!detentInFull && qsExp >= 0.28f) {
                        detentInFull = true
                        com.qsstudio.app.ui.BentoMotion.performDetentHaptic(bento, closing = false)
                    } else if (detentInFull && qsExp <= 0.14f) {
                        detentInFull = false
                        if (panelExp > 0.15f) {
                            com.qsstudio.app.ui.BentoMotion.performDetentHaptic(bento, closing = true)
                        }
                    }
                }
                bento.applyExpansionTransition(
                    alpha = bentoAlpha,
                    rawProgress = bentoMotion,
                    velocityPerSec = qsVelocityPerSec,
                    isClosing = isClosingQs,
                    isSplitLand = isSplitLand,
                    transitioning = transitioning && !editLocked,
                    slideDistPx = slideDist
                )
            } else {
                if (bentoWasShown) {
                    bentoWasShown = false
                    bento.resetToMainPage()
                }
                bento.resetTransitionHidden()
                if (bento.translationZ != 0f) bento.translationZ = 0f
                // Keep INVISIBLE (pre-measured) while shade is open so QQS -> Full QS has ZERO layout hitch!
                val hiddenVis = if (!isSplitLand && shadeOpen) View.INVISIBLE else View.GONE
                if (bento.visibility != hiddenVis) bento.visibility = hiddenVis
                if (!isSplitLand && shadeOpen && !bentoPrewarmed) {
                    bentoPrewarmed = true
                    scheduleDeferredBentoRefresh(delayMs = 110L, force = true)
                }
            }

            // 2) Short QS (QQS)
            if (qqs != null) {
                if (qqsAlpha > 0.01f) {
                    val qqsLayer = if (transitioning) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE
                    if (qqs.layerType != qqsLayer) qqs.setLayerType(qqsLayer, null)
                    if (qqs.visibility != View.VISIBLE) {
                        qqs.visibility = View.VISIBLE
                        if (!qqsWasShown) {
                            qqsWasShown = true
                            qqs.refreshAll()
                        }
                    }
                    installShadeRootTouchForwarder(qqs)
                    val qqsZ = if (qqsAlpha > bentoAlpha) 26f * d else 0f
                    if (qqs.elevation != qqsZ) qqs.elevation = qqsZ
                    if (qqs.translationZ != qqsZ) qqs.translationZ = qqsZ
                    if (qqs.height > 0) qqs.pivotY = 0f
                    qqs.alpha = qqsAlpha
                    qqs.translationY = (-24f * d) * qqsExit
                    val qScale = 1f - 0.048f * qqsExit
                    qqs.scaleX = qScale
                    qqs.scaleY = qScale
                } else {
                    qqsWasShown = false
                    resetQqsTouchState(qqs)
                    if (qqs.layerType != View.LAYER_TYPE_NONE) qqs.setLayerType(View.LAYER_TYPE_NONE, null)
                    if (qqs.elevation != 0f) qqs.elevation = 0f
                    if (qqs.translationZ != 0f) qqs.translationZ = 0f
                    qqs.alpha = 0f
                    qqs.translationY = 0f
                    qqs.scaleX = 1f
                    qqs.scaleY = 1f
                    // Keep INVISIBLE while Full QS is open so swiping back up to QQS has ZERO layout hitch!
                    val qHidden = if (!isSplitLand && config.showBentoQqs && shadeOpen) View.INVISIBLE else View.GONE
                    if (qqs.visibility != qHidden) qqs.visibility = qHidden
                }
            }

            if (config.microLogEnabled) {
                val qqsPar = qqs?.parent as? View
                val qB = (qsExp * 10).toInt(); val pB = (panelExp * 10).toInt(); val lB = (landPull * 10).toInt()
                val baB = (bentoAlpha * 10).toInt(); val qaB = ((qqs?.alpha ?: 0f) * 10).toInt()
                com.qsstudio.app.config.MicroLogger.logIfChanged(
                    "vis_state",
                    if (isSplitLand) "LAND" else "EXP",
                    "applyVis qs=${qB * 10}% pan=${pB * 10}% lPull=${lB * 10}% bento=(v=${bento.visibility},a=${baB * 10}%,${bento.width}x${bento.height}) qqs=(v=${qqs?.visibility},a=${qaB * 10}%,${qqs?.width}x${qqs?.height},mh=${qqs?.measuredHeight},parH=${qqsPar?.height}) stockV=${stock?.visibility}"
                )
            }

            if (stock != null) {
                if (stock.alpha != 0f) stock.alpha = 0f
                if (stock.visibility != View.INVISIBLE) stock.visibility = View.INVISIBLE
            }
            setStockMediaHidden(bento.rootView, true)
            startMediaTicker()
        } else {
            bentoWasShown = false
            qqsWasShown = false
            bentoPrewarmed = false
            isTransitioningNow = false
            qsVelocityPerSec = 0f
            peakOpenVelocity = 0f
            isClosingQs = false
            detentInFull = false
            lastQsExpTimeNs = 0L
            mainHandler.removeCallbacks(deferredBentoRefreshRunnable)
            bento.resetTransitionHidden()
            if (bento.translationZ != 0f) bento.translationZ = 0f
            if (bento.visibility != View.GONE) bento.visibility = View.GONE
            if (qqs != null) {
                resetQqsTouchState(qqs)
                if (qqs.layerType != View.LAYER_TYPE_NONE) qqs.setLayerType(View.LAYER_TYPE_NONE, null)
                if (qqs.elevation != 0f) qqs.elevation = 0f
                if (qqs.translationZ != 0f) qqs.translationZ = 0f
                qqs.alpha = 0f
                qqs.translationY = 0f
                qqs.scaleX = 1f
                qqs.scaleY = 1f
                if (qqs.visibility != View.GONE) qqs.visibility = View.GONE
            }
            if (stock != null) {
                if (stock.alpha != 1f) stock.alpha = 1f
                if (stock.visibility != View.VISIBLE) stock.visibility = View.VISIBLE
            }
            setStockMediaHidden(bento.rootView, false)
            stopMediaTicker()
            com.qsstudio.app.config.MicroTelemetry.endFrameSession(bento.context, reason = "shade_close")
            val nowMs = android.os.SystemClock.uptimeMillis()
            if (nowMs - lastStatusReportMs > 2000L) {
                lastStatusReportMs = nowMs
                appContextRef?.get()?.let { ctx -> reportStatus(ctx, "Active on QSFragmentCompose") }
            }
        }
    }

    private var tickerRunning = false
    private val mediaTickRunnable = object : Runnable {
        override fun run() {
            if (!tickerRunning) return
            if (isTransitioningNow) {
                mainHandler.postDelayed(this, 260L)
                return
            }
            var keepTicking = false
            runCatching {
                val bento = bentoViewRef?.get()
                val qqs = qqsBarRef?.get()
                val bentoVis = bento != null && bento.visibility == View.VISIBLE
                val qqsVis = qqs != null && qqs.visibility == View.VISIBLE
                if (bentoVis || qqsVis) {
                    val snap = bridgeRef?.readMediaState()
                    if (snap != null) {
                        if (bentoVis) bento?.applyMediaState(snap)
                        if (qqsVis) qqs?.applyMediaState(snap)
                        keepTicking = snap.playing
                    }
                }
            }
            if (keepTicking) {
                mainHandler.postDelayed(this, 1000L)
            } else {
                tickerRunning = false
            }
        }
    }

    private fun startMediaTicker() {
        if (tickerRunning) return
        tickerRunning = true
        mainHandler.postDelayed(mediaTickRunnable, 1000L)
    }

    private fun stopMediaTicker() {
        if (!tickerRunning) return
        tickerRunning = false
        mainHandler.removeCallbacks(mediaTickRunnable)
    }

    private var scannedRootForMedia = false

    private fun setStockMediaHidden(rootView: View?, hide: Boolean) {
        if (hide && !scannedRootForMedia && rootView is ViewGroup) {
            scannedRootForMedia = true
            scanAndRegisterStockMedia(rootView, 0)
        }
        if (lastStockMediaHidden == hide) return
        lastStockMediaHidden = hide

        if (hide) {
            for (ref in SystemUiRegistry.stockMediaViews) {
                val v = ref.get() ?: continue
                if (v.tag == "axion_bento_qs_root" || v.tag == "axion_bento_qqs_bar") continue
                runCatching {
                    if (!savedMediaViewStates.containsKey(v)) {
                        savedMediaViewStates[v] = v.visibility to v.alpha
                    }
                    v.alpha = 0f
                    if (v.visibility != View.INVISIBLE) v.visibility = View.INVISIBLE
                }
            }
        } else {
            val entries = savedMediaViewStates.entries.toList()
            savedMediaViewStates.clear()
            for ((v, orig) in entries) {
                runCatching {
                    v.alpha = orig.second
                    if (v.visibility != orig.first) v.visibility = orig.first
                }
            }
        }
    }

    private fun scanAndRegisterStockMedia(group: ViewGroup, depth: Int) {
        if (depth > 8) return
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child.tag == "axion_bento_qs_root" || child.tag == "axion_bento_qqs_bar") continue
            val name = child.javaClass.name
            val resName = runCatching {
                if (child.id != View.NO_ID) child.resources.getResourceEntryName(child.id) else ""
            }.getOrDefault("")
            val isMediaHost = name.contains("MediaScrollView", true) ||
                resName.contains("media_carousel", true) ||
                resName.contains("qs_media_controls", true)
            if (isMediaHost) {
                SystemUiRegistry.registerStockMediaView(child)
                continue
            }
            if (child is ViewGroup) {
                scanAndRegisterStockMedia(child, depth + 1)
            }
        }
    }

    private fun registerObservers(ctx: Context) {
        if (receiversRegistered) return
        receiversRegistered = true
        runCatching {
            val filter = IntentFilter().apply {
                addAction(QsConfig.ACTION_CONFIG_UPDATED)
                addAction(QsConfig.ACTION_RESET_SAFE_MODE)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction("android.media.VOLUME_CHANGED_ACTION")
                addAction(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(android.bluetooth.BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
                addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED)
                addAction(android.bluetooth.BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
                addAction(android.bluetooth.BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
                addAction(android.net.wifi.WifiManager.WIFI_STATE_CHANGED_ACTION)
                addAction(android.net.wifi.WifiManager.NETWORK_STATE_CHANGED_ACTION)
                addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
                addAction(android.app.NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
                addAction(android.media.AudioManager.RINGER_MODE_CHANGED_ACTION)
                addAction("android.media.INTERNAL_RINGER_MODE_CHANGED_ACTION")
                addAction(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
                addAction(android.location.LocationManager.MODE_CHANGED_ACTION)
                addAction(android.nfc.NfcAdapter.ACTION_ADAPTER_STATE_CHANGED)
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                ctx.applicationContext.registerReceiver(configReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                ctx.applicationContext.registerReceiver(configReceiver, filter)
            }
        }
        runCatching {
            ctx.contentResolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS),
                false,
                brightnessObserver
            )
            listOf(
                Settings.Global.getUriFor("mobile_data"),
                Settings.Global.getUriFor(Settings.Global.AIRPLANE_MODE_ON),
                Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION),
                Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS_MODE),
                Settings.Secure.getUriFor("night_display_activated"),
                Settings.Secure.getUriFor("reduce_bright_colors_activated")
            ).forEach { uri ->
                runCatching { ctx.contentResolver.registerContentObserver(uri, false, quickStateObserver) }
            }
        }
    }

    private fun handleHookFailure(where: String, t: Throwable) {
        com.qsstudio.app.config.MicroLogger.logError("HOOK", where, t)
        XposedBridge.log("[QsStudio] Error in $where: ${t.stackTraceToString()}")
        val ctx = appContextRef?.get() ?: return
        CrashGuard.tripNow(ctx, "$where crashed: ${t.javaClass.simpleName}: ${t.message}")
        lastQsExpansion = 0f
        lastPanelExpansion = 0f
        applyVisibility()
        reportStatus(ctx, "SAFE MODE: $where error")
    }

    private fun reportStatus(ctx: Context, status: String) {
        val bento = bentoViewRef?.get()
        val qqs = qqsBarRef?.get()
        val isLand = ctx.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val frameW = rootFrameRef?.get()?.width ?: -1
        val dmW = ctx.resources.displayMetrics.widthPixels
        val diag = buildString {
            append("Status: $status\n")
            append("SafeMode: ${CrashGuard.safeModeActive}\n")
            append("Enabled: ${config.enabled} Bypass(cfg/sess/edit)=${config.forceBypass}/$sessionBypass/$editModeBypass\n")
            append("Orient: ${if (isLand) "LANDSCAPE" else "PORTRAIT"} Cols: ${config.effectiveColumns(isLand)} Rows/Pg: ${config.qsRowsPerPage} Paged: ${config.qsHorizontalPaging}\n")
            append("SplitShade: cfg=${config.landscapeSplitShade} resId=0x${splitShadeResId.toString(16)} frameW=${frameW}/${dmW}\n")
            append("Theme: mode=${config.themeMode} dark=${config.isDarkResolved(ctx)} BlurOn: ${QsConfig.isWindowBlurEnabled(ctx)} Intensity: ${config.transparencyIntensity}% Alpha: ${config.panelTintAlpha} (eff=${config.effectivePanelAlpha()})\n")
            append("QsExp: $lastQsExpansion PanelExp: $lastPanelExpansion\n")
            append("TorchMaxLvl: ${bridgeRef?.torchMaxLevel ?: -1} LastDlg: ${bridgeRef?.lastDialogDebug ?: "none"}\n")
            append("Bento: mounted=${bento != null} size=${bento?.width ?: -1}x${bento?.height ?: -1} vis=${bento?.visibility ?: -1} items=${bento?.contentItemCount() ?: -1} err=${bento?.lastBuildError ?: "none"}\n")
            append("Perf: ${com.qsstudio.app.config.MicroTelemetry.lastPerfSummary}\n")
            append("SystemUI RAM: ${com.qsstudio.app.config.MicroTelemetry.compactRamLine(ctx)}\n")
            append("Qqs: mounted=${qqs != null} size=${qqs?.width ?: -1}x${qqs?.height ?: -1} vis=${qqs?.visibility ?: -1}\n")
            bridgeRef?.diagnosticSummary?.let { append("\n").append(it) }
        }
        ConfigStore.reportStatusToApp(ctx, status, diag)
    }
}
