package com.axionqs.bento.hook

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.axionqs.bento.config.ConfigStore
import com.axionqs.bento.config.QsConfig
import com.axionqs.bento.ui.BentoQsView
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.ref.WeakReference

/**
 * Hooks Android 17 PixelOS QSFragmentCompose lifecycle & expansion safely.
 * Keeps stock ComposeView alive for native Edit Mode, collapsed shade, and Safe Mode fallback.
 */
object QsBentoHook {
    private const val QS_FRAGMENT_COMPOSE = "com.android.systemui.qs.composefragment.QSFragmentCompose"

    private val mainHandler = Handler(Looper.getMainLooper())
    private var appContextRef: WeakReference<Context>? = null
    private var rootFrameRef: WeakReference<FrameLayout>? = null
    private var stockComposeRef: WeakReference<View>? = null
    private var bentoViewRef: WeakReference<BentoQsView>? = null
    private var bridgeRef: SystemUiBridge? = null

    private var config: QsConfig = QsConfig()
    private var editModeBypass = false
    private var sessionBypass = false
    private var lastExpansion = 0f
    private var receiversRegistered = false
    private var healthyPosted = false
    private var loggedFirstExpansion = false

    private val configReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            runCatching {
                when (intent.action) {
                    QsConfig.ACTION_CONFIG_UPDATED -> {
                        val json = intent.getStringExtra(QsConfig.KEY_CONFIG_JSON)
                        config = if (!json.isNullOrBlank()) QsConfig.fromJson(json) else ConfigStore.loadInSystemUi(context)
                        sessionBypass = config.forceBypass
                        mainHandler.post {
                            bentoViewRef?.get()?.updateConfig(config, forceRebuild = true)
                            applyVisibility(lastExpansion)
                        }
                    }

                    QsConfig.ACTION_RESET_SAFE_MODE -> {
                        CrashGuard.reset(context)
                        sessionBypass = false
                        config = ConfigStore.loadInSystemUi(context)
                        reportStatus(context, "Active (Safe Mode reset)")
                        mainHandler.post { applyVisibility(lastExpansion) }
                    }

                    "android.media.VOLUME_CHANGED_ACTION" -> {
                        mainHandler.post { bentoViewRef?.get()?.refreshSliders() }
                    }
                }
            }
        }
    }

    private val brightnessObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            runCatching { bentoViewRef?.get()?.refreshSliders() }
        }
    }

    fun install(lpparam: XC_LoadPackage.LoadPackageParam) {
        val qsClass = runCatching {
            XposedHelpers.findClass(QS_FRAGMENT_COMPOSE, lpparam.classLoader)
        }.getOrElse {
            XposedBridge.log("[AxionQsBento] Class not found: $QS_FRAGMENT_COMPOSE (${it.message})")
            return
        }

        // 1) Mount BentoQsView from onCreateView (confirmed present in PixelOS 17 SystemUI)
        var viewHookCount = 0
        runCatching {
            val unhooks = XposedBridge.hookAllMethods(qsClass, "onCreateView", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    runCatching {
                        val root = param.result as? View ?: return
                        val fragment = param.thisObject ?: return
                        XposedBridge.log("[AxionQsBento] onCreateView returned ${root.javaClass.name}")
                        handleViewCreated(fragment, root)
                    }.onFailure {
                        handleHookFailure("onCreateView", it)
                    }
                }
            })
            viewHookCount += unhooks.size
            XposedBridge.log("[AxionQsBento] Hooked onCreateView x${unhooks.size}")
        }.onFailure {
            XposedBridge.log("[AxionQsBento] Failed hooking onCreateView: ${it.message}")
        }

        // Also try onViewCreated on superclass chain as backup (avoids duplicate mount via tag check)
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
                    XposedBridge.log("[AxionQsBento] Fallback hooked ${m.declaringClass.simpleName}.onViewCreated")
                } else {
                    XposedBridge.log("[AxionQsBento] No onViewCreated found in hierarchy")
                }
            }
        }

        // 2) Sync expansion smoothly across all setQsExpansion overloads
        runCatching {
            val unhooks = XposedBridge.hookAllMethods(qsClass, "setQsExpansion", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    runCatching {
                        val exp = (param.args.firstOrNull() as? Float ?: 0f).coerceIn(0f, 1f)
                        if (!loggedFirstExpansion && exp > 0.05f) {
                            loggedFirstExpansion = true
                            XposedBridge.log("[AxionQsBento] setQsExpansion active (exp=$exp, args=${param.args.size})")
                            // Rescan ViewModel once QS is actually opened (guarantees fields are populated)
                            bridgeRef?.discoverSystemUiGraph()
                            appContextRef?.get()?.let { reportStatus(it, "Active on QSFragmentCompose") }
                        }
                        lastExpansion = exp
                        applyVisibility(exp)
                    }
                }
            })
            XposedBridge.log("[AxionQsBento] Hooked setQsExpansion x${unhooks.size}")
        }.onFailure {
            XposedBridge.log("[AxionQsBento] Failed hooking setQsExpansion: ${it.message}")
        }

        // 3) Track setExpanded(boolean)
        runCatching {
            val unhooks = XposedBridge.hookAllMethods(qsClass, "setExpanded", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    runCatching {
                        val expanded = param.args.firstOrNull() as? Boolean ?: return
                        if (!expanded) {
                            editModeBypass = false
                            lastExpansion = 0f
                        } else {
                            if (lastExpansion < 0.9f) lastExpansion = 1f
                            mainHandler.post { bentoViewRef?.get()?.refreshAllStates() }
                        }
                        applyVisibility(lastExpansion)
                    }
                }
            })
            XposedBridge.log("[AxionQsBento] Hooked setExpanded x${unhooks.size}")
        }.onFailure {
            XposedBridge.log("[AxionQsBento] Failed hooking setExpanded: ${it.message}")
        }

        // 4) Clean up on onDestroyView (declared or inherited)
        runCatching {
            val m = findMethodInHierarchy(qsClass, "onDestroyView")
            if (m != null) {
                XposedBridge.hookMethod(m, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (param.thisObject?.javaClass != qsClass) return
                        runCatching {
                            bentoViewRef?.get()?.let { v ->
                                (v.parent as? ViewGroup)?.removeView(v)
                            }
                            bentoViewRef = null
                            stockComposeRef = null
                            rootFrameRef = null
                        }
                    }
                })
                XposedBridge.log("[AxionQsBento] Hooked ${m.declaringClass.simpleName}.onDestroyView")
            }
        }

        XposedBridge.log("[AxionQsBento] Hooks registered on $QS_FRAGMENT_COMPOSE")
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
        config = ConfigStore.loadInSystemUi(ctx)
        sessionBypass = config.forceBypass

        // Check anti-crash-loop guard before injecting UI
        val safeToRun = CrashGuard.checkAndRecordStart(ctx, config.crashGuardEnabled)
        if (!safeToRun) {
            reportStatus(ctx, "SAFE MODE: ${CrashGuard.lastReason}")
            return
        }

        val frame = findFrameLayout(root) ?: run {
            XposedBridge.log("[AxionQsBento] Could not locate FrameLayoutTouchPassthrough root")
            reportStatus(ctx, "Fallback: FrameLayout not found")
            return
        }

        // Identify stock ComposeView inside the frame
        val stockCompose = findStockComposeView(frame)
        rootFrameRef = WeakReference(frame)
        stockComposeRef = stockCompose?.let { WeakReference(it) }

        val bridge = SystemUiBridge(ctx, fragment)
        bridgeRef = bridge

        // Remove any previous instance before mounting
        frame.findViewWithTag<View>("axion_bento_qs_root")?.let { frame.removeView(it) }

        val bento = BentoQsView(
            context = ctx,
            bridge = bridge,
            config = config,
            onRequestEditMode = {
                editModeBypass = true
                applyVisibility(lastExpansion)
                bridge.openNativeEditMode()
            },
            onRequestToggleStock = {
                sessionBypass = !sessionBypass
                applyVisibility(lastExpansion)
            }
        ).apply {
            tag = "axion_bento_qs_root"
            visibility = View.GONE
            alpha = 0f
        }

        frame.addView(
            bento,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        bentoViewRef = WeakReference(bento)

        registerObservers(ctx)
        reportStatus(ctx, "Active on QSFragmentCompose")

        // Mark SystemUI healthy after 12 seconds without crashing
        if (!healthyPosted) {
            healthyPosted = true
            mainHandler.postDelayed({
                appContextRef?.get()?.let { CrashGuard.markHealthy(it) }
            }, 12_000L)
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
            if (child.tag == "axion_bento_qs_root") continue
            if (child.javaClass.name.contains("ComposeView")) return child
        }
        for (i in 0 until frame.childCount) {
            val child = frame.getChildAt(i)
            if (child.tag != "axion_bento_qs_root") return child
        }
        return null
    }

    private fun applyVisibility(expansion: Float) {
        val bento = bentoViewRef?.get() ?: return
        var stock = stockComposeRef?.get()
        if (stock == null) {
            val frame = rootFrameRef?.get()
            if (frame != null) {
                stock = findStockComposeView(frame)
                stockComposeRef = stock?.let { WeakReference(it) }
            }
        }

        val shouldShow = config.enabled &&
            !CrashGuard.safeModeActive &&
            !editModeBypass &&
            !sessionBypass &&
            expansion > 0.06f

        if (shouldShow) {
            val mappedAlpha = ((expansion - 0.06f) / 0.45f).coerceIn(0f, 1f)
            if (bento.visibility != View.VISIBLE) {
                bento.visibility = View.VISIBLE
                bento.bringToFront()
                bento.refreshAllStates()
            }
            bento.alpha = mappedAlpha
            bento.translationY = (1f - mappedAlpha) * -28f

            if (stock != null) {
                stock.alpha = 0f
                if (stock.visibility != View.INVISIBLE) {
                    stock.visibility = View.INVISIBLE
                }
            }
        } else {
            bento.alpha = 0f
            if (bento.visibility != View.GONE) {
                bento.visibility = View.GONE
            }
            if (stock != null) {
                stock.alpha = 1f
                if (stock.visibility != View.VISIBLE) {
                    stock.visibility = View.VISIBLE
                }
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
                addAction("android.media.VOLUME_CHANGED_ACTION")
            }
            ctx.applicationContext.registerReceiver(configReceiver, filter, Context.RECEIVER_EXPORTED)
        }
        runCatching {
            ctx.contentResolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS),
                false,
                brightnessObserver
            )
        }
    }

    private fun handleHookFailure(where: String, t: Throwable) {
        XposedBridge.log("[AxionQsBento] Error in $where: ${t.stackTraceToString()}")
        val ctx = appContextRef?.get() ?: return
        CrashGuard.tripNow(ctx, "$where crashed: ${t.javaClass.simpleName}: ${t.message}")
        applyVisibility(0f)
        reportStatus(ctx, "SAFE MODE: $where error")
    }

    private fun reportStatus(ctx: Context, status: String) {
        val diag = buildString {
            append("Status: $status\n")
            append("SafeMode: ${CrashGuard.safeModeActive}\n")
            append("Enabled: ${config.enabled}\n")
            append("BentoMounted: ${bentoViewRef?.get() != null}\n")
            bridgeRef?.diagnosticSummary?.let {
                append("\n").append(it)
            }
        }
        ConfigStore.reportStatusToApp(ctx, status, diag)
    }
}
