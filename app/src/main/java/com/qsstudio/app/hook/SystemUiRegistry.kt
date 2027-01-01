package com.qsstudio.app.hook

import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.media.session.MediaSession
import android.view.View
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight constructor/method hook registry capturing real SystemUI singletons & QSTiles
 * directly as they are instantiated — avoids fragile deep reflection on Compose ViewModels.
 */
object SystemUiRegistry {
    // Live QSTileImpl instances keyed by tileSpec
    val tiles = ConcurrentHashMap<String, WeakReference<Any>>()

    // Live native dialog controllers (for Bluetooth/Internet/Flashlight popup sheets)
    @Volatile var bluetoothDialogVmRef: WeakReference<Any>? = null
    @Volatile var internetDialogMgrRef: WeakReference<Any>? = null
    @Volatile var internetDialogDelegateRef: WeakReference<Any>? = null
    @Volatile var internetDialogDelegateLegacyRef: WeakReference<Any>? = null
    @Volatile var internetDetailsVmRef: WeakReference<Any>? = null
    @Volatile var internetInteractorRef: WeakReference<Any>? = null
    @Volatile var flashlightDialogDelegateRef: WeakReference<Any>? = null
    @Volatile var flashlightInteractorRef: WeakReference<Any>? = null
    @Volatile var modesDialogDelegateRef: WeakReference<Any>? = null
    @Volatile var splitShadeControllerRef: WeakReference<Any>? = null

    // Live native statusbar controllers
    @Volatile var bluetoothControllerRef: WeakReference<Any>? = null
    @Volatile var hotspotControllerRef: WeakReference<Any>? = null
    @Volatile var batteryControllerRef: WeakReference<Any>? = null
    @Volatile var rotationControllerRef: WeakReference<Any>? = null
    @Volatile var locationControllerRef: WeakReference<Any>? = null
    @Volatile var flashlightControllerRef: WeakReference<Any>? = null
    @Volatile var activityStarterRef: WeakReference<Any>? = null

    // Live MediaData captured straight from SystemUI's media pipeline
    data class CapturedMedia(
        val title: String?,
        val artist: String?,
        val playing: Boolean,
        val art: Bitmap?,
        val token: MediaSession.Token?,
        val clickIntent: PendingIntent?,
        val packageName: String?,
        val updatedAt: Long = System.currentTimeMillis()
    )

    // Live floating stock PixelOS media host / carousel views (to hide duplicate overlay)
    val stockMediaViews = java.util.concurrent.CopyOnWriteArrayList<WeakReference<View>>()

    @Volatile var capturedMedia: CapturedMedia? = null
    @Volatile var capturedMediaKey: String? = null
    @Volatile var onMediaChanged: (() -> Unit)? = null
    @Volatile var onTileUpdated: ((String) -> Unit)? = null
    @Volatile var appContext: Context? = null

    val hookStatusLog: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    fun registerStockMediaView(v: View?) {
        if (v == null) return
        // Prune dead references safely (CopyOnWriteArrayList forbids iterator.remove())
        val dead = stockMediaViews.filter { it.get() == null }
        if (dead.isNotEmpty()) stockMediaViews.removeAll(dead)
        if (stockMediaViews.any { it.get() === v }) return
        stockMediaViews.add(WeakReference(v))
    }

    fun pruneStockMediaViews() {
        val dead = stockMediaViews.filter { it.get() == null }
        if (dead.isNotEmpty()) stockMediaViews.removeAll(dead)
    }

    fun install(lpparam: XC_LoadPackage.LoadPackageParam) {
        val cl = lpparam.classLoader
        hookStatusLog.clear()

        // 1) Capture ALL live QSTileImpl instances (built-in + custom TileServices!)
        hookConstructors(cl, "com.android.systemui.qs.tileimpl.QSTileImpl") { tile ->
            registerTile(tile)
        }
        hookMethodAll(cl, "com.android.systemui.qs.tileimpl.QSTileImpl", "setTileSpec") { param ->
            val spec = param.args.firstOrNull() as? String ?: return@hookMethodAll
            tiles[spec] = WeakReference(param.thisObject)
        }
        hookMethodAll(cl, "com.android.systemui.qs.tileimpl.QSTileImpl", "refreshState") { param ->
            registerTile(param.thisObject)
        }
        // Event-driven live updates right AFTER QSTileImpl finishes updating mState
        hookMethodAll(cl, "com.android.systemui.qs.tileimpl.QSTileImpl", "handleStateChanged") { param ->
            val spec = registerTile(param.thisObject) ?: return@hookMethodAll
            onTileUpdated?.invoke(spec)
        }
        hookMethodAll(cl, "com.android.systemui.qs.tileimpl.QSTileImpl", "fireStateChanged") { param ->
            val spec = registerTile(param.thisObject) ?: return@hookMethodAll
            onTileUpdated?.invoke(spec)
        }

        // 2) Capture native Bluetooth popup dialog ViewModel
        hookConstructors(cl, "com.android.systemui.bluetooth.qsdialog.BluetoothTileDialogViewModel") { obj ->
            bluetoothDialogVmRef = WeakReference(obj)
        }

        // 3) Capture native Internet / Wi-Fi / Flashlight popup dialog managers, delegates & interactors
        listOf(
            "com.android.systemui.qs.tiles.dialog.InternetDialogManager",
            "com.android.systemui.qs.tiles.dialog.internet.InternetDialogManager"
        ).forEach { hookConstructors(cl, it) { obj -> internetDialogMgrRef = WeakReference(obj) } }

        listOf(
            "com.android.systemui.qs.tiles.dialog.InternetDialogDelegate",
            "com.android.systemui.qs.tiles.dialog.internet.InternetDialogDelegate"
        ).forEach { hookConstructors(cl, it) { obj -> internetDialogDelegateRef = WeakReference(obj) } }

        listOf(
            "com.android.systemui.qs.tiles.dialog.InternetDialogDelegateLegacy",
            "com.android.systemui.qs.tiles.dialog.internet.InternetDialogDelegateLegacy"
        ).forEach { hookConstructors(cl, it) { obj -> internetDialogDelegateLegacyRef = WeakReference(obj) } }

        listOf(
            "com.android.systemui.qs.tiles.dialog.InternetDetailsViewModel",
            "com.android.systemui.qs.tiles.dialog.internet.InternetDetailsViewModel"
        ).forEach { hookConstructors(cl, it) { obj -> internetDetailsVmRef = WeakReference(obj) } }

        hookConstructors(cl, "com.android.systemui.qs.tiles.impl.internet.domain.interactor.InternetTileUserActionInteractor") { obj ->
            internetInteractorRef = WeakReference(obj)
        }

        listOf(
            "com.android.systemui.flashlight.ui.dialog.FlashlightDialogDelegate",
            "com.android.systemui.flashlight.ui.dialog.FlashlightStrengthDialogDelegate",
            "com.android.systemui.flashlight.ui.viewmodel.FlashlightDialogViewModel",
            "com.android.systemui.qs.tiles.dialog.FlashlightDialogDelegate",
            "com.android.systemui.qs.tiles.dialog.FlashlightStrengthDialogDelegate"
        ).forEach { hookConstructors(cl, it) { obj -> flashlightDialogDelegateRef = WeakReference(obj) } }

        hookConstructors(cl, "com.android.systemui.qs.tiles.impl.flashlight.domain.interactor.FlashlightTileUserActionInteractor") { obj ->
            flashlightInteractorRef = WeakReference(obj)
        }

        hookConstructors(cl, "com.android.systemui.statusbar.policy.SplitShadeStateControllerImpl") { obj ->
            splitShadeControllerRef = WeakReference(obj)
        }

        // 4) Capture native controllers for instant direct toggles
        listOf(
            "com.android.systemui.statusbar.policy.ui.dialog.ModesDialogDelegate",
            "com.android.systemui.qs.tiles.dialog.ModesDialogDelegate",
            "com.android.systemui.statusbar.policy.ZenModeDialogDelegate"
        ).forEach { hookConstructors(cl, it) { obj -> modesDialogDelegateRef = WeakReference(obj) } }

        hookConstructors(cl, "com.android.systemui.statusbar.policy.BluetoothControllerImpl") { obj ->
            bluetoothControllerRef = WeakReference(obj)
        }
        listOf("onBluetoothStateChanged", "onConnectionStateChanged", "onActiveDeviceChanged", "onDeviceAttributesChanged", "fireStateChange").forEach { mName ->
            hookMethodAll(cl, "com.android.systemui.statusbar.policy.BluetoothControllerImpl", mName) {
                onTileUpdated?.invoke("bt")
            }
        }
        hookConstructors(cl, "com.android.systemui.statusbar.policy.HotspotControllerImpl") { obj ->
            hotspotControllerRef = WeakReference(obj)
        }
        hookMethodAll(cl, "com.android.systemui.statusbar.policy.HotspotControllerImpl", "fireHotspotChangedCallback") {
            onTileUpdated?.invoke("hotspot")
        }
        hookConstructors(cl, "com.android.systemui.statusbar.policy.BatteryControllerImpl") { obj ->
            batteryControllerRef = WeakReference(obj)
        }
        hookConstructors(cl, "com.android.systemui.statusbar.policy.RotationLockControllerImpl") { obj ->
            rotationControllerRef = WeakReference(obj)
        }
        hookConstructors(cl, "com.android.systemui.statusbar.policy.LocationControllerImpl") { obj ->
            locationControllerRef = WeakReference(obj)
        }
        hookConstructors(cl, "com.android.systemui.statusbar.policy.FlashlightControllerImpl") { obj ->
            flashlightControllerRef = WeakReference(obj)
        }
        listOf(
            "com.android.systemui.statusbar.phone.ActivityStarterImpl",
            "com.android.systemui.statusbar.phone.StatusBarActivityStarter"
        ).forEach { clsName ->
            hookConstructors(cl, clsName) { obj ->
                activityStarterRef = WeakReference(obj)
            }
        }

        // 5) Capture stock MediaCarouselController / MediaHierarchyManager views to hide duplicate floating player
        // (Avoid blindly hiding every UniqueObjectHostView since SystemUI reuses it outside media.)
        listOf(
            "com.android.systemui.media.controls.ui.controller.MediaCarouselController",
            "com.android.systemui.media.controls.ui.controller.MediaHierarchyManager",
            "com.android.systemui.media.controls.ui.view.MediaHost"
        ).forEach { clsName ->
            hookConstructors(cl, clsName) { obj ->
                runCatching {
                    obj.javaClass.declaredFields.forEach { f ->
                        if (View::class.java.isAssignableFrom(f.type)) {
                            f.isAccessible = true
                            val v = f.get(obj) as? View
                            if (v != null && (f.name.contains("media", true) || f.name.contains("host", true) || f.name.contains("frame", true) || f.name.contains("carousel", true))) {
                                registerStockMediaView(v)
                            }
                        }
                    }
                }
            }
        }
        hookConstructors(cl, "com.android.systemui.media.controls.ui.view.MediaScrollView") { obj ->
            if (obj is View) registerStockMediaView(obj)
        }

        // 6) Capture real MediaData straight from SystemUI's Media pipeline (A14-A17)
        val mediaClasses = listOf(
            "com.android.systemui.media.controls.domain.pipeline.MediaDataProcessor",
            "com.android.systemui.media.controls.domain.pipeline.MediaDataFilterImpl",
            "com.android.systemui.media.controls.domain.pipeline.MediaDataCombineLatest",
            "com.android.systemui.media.controls.domain.pipeline.MediaDataManager",
            "com.android.systemui.media.controls.domain.pipeline.LegacyMediaDataManagerImpl",
            "com.android.systemui.media.controls.ui.controller.MediaControlPanel",
            "com.android.systemui.media.controls.domain.pipeline.interactor.MediaCarouselInteractor"
        )
        mediaClasses.forEach { clsName ->
            hookMethodAll(cl, clsName, "onMediaDataLoaded") { param ->
                val data = param.args.firstOrNull { it != null && it.javaClass.name.contains("MediaData") }
                val key = param.args.firstOrNull() as? String
                if (data != null) captureFromMediaData(data, key)
            }
            hookMethodAll(cl, clsName, "bindPlayer") { param ->
                val data = param.args.firstOrNull { it != null && it.javaClass.name.contains("MediaData") }
                if (data != null) captureFromMediaData(data, null)
            }
            hookMethodAll(cl, clsName, "onMediaDataRemoved") { param ->
                val removedKey = param.args.firstOrNull() as? String
                val curKey = capturedMediaKey
                // Only clear if the removed session matches our currently captured session (or no key tracked)
                if (removedKey == null || curKey == null || removedKey == curKey) {
                    capturedMedia = null
                    capturedMediaKey = null
                    onMediaChanged?.invoke()
                }
            }
        }

        XposedBridge.log("[QsStudio] Registry hooks: ${hookStatusLog.joinToString(", ")}")
    }

    private fun registerTile(tile: Any?): String? {
        tile ?: return null
        if (tiles.size > 40) {
            tiles.entries.removeIf { it.value.get() == null }
        }
        val spec = runCatching {
            val m = tile.javaClass.methods.firstOrNull { it.name == "getTileSpec" && it.parameterCount == 0 }
            m?.invoke(tile)?.toString()
        }.getOrNull()
        if (!spec.isNullOrBlank()) {
            tiles[spec] = WeakReference(tile)
            return spec
        }
        return null
    }

    private fun captureFromMediaData(data: Any, key: String?) {
        runCatching {
            val title = readString(data, "getSong", "song")
            val artist = readString(data, "getArtist", "artist")
            val playing = readBoolean(data, "isPlaying") ?: false
            val token = readFieldOrGetter(data, "getToken", "token") as? MediaSession.Token
            val clickIntent = readFieldOrGetter(data, "getClickIntent", "clickIntent") as? PendingIntent
            val pkg = readString(data, "getPackageName", "packageName")
            val artIcon = readFieldOrGetter(data, "getArtwork", "artwork") as? Icon
            val artBmp = artIcon?.let { iconToBitmap(it) }

            // Avoid clobbering an actively playing track with a different paused track
            val prev = capturedMedia
            if (prev != null && prev.playing && !playing && prev.token != null && token != null && prev.token != token) {
                return@runCatching
            }

            capturedMedia = CapturedMedia(title, artist, playing, artBmp, token, clickIntent, pkg)
            if (!key.isNullOrBlank()) capturedMediaKey = key
            onMediaChanged?.invoke()
        }.onFailure {
            XposedBridge.log("[QsStudio] MediaData capture error: ${it.message}")
        }
    }

    private fun iconToBitmap(icon: Icon): Bitmap? {
        val ctx = appContext ?: return null
        return runCatching {
            val d: Drawable = icon.loadDrawable(ctx) ?: return null
            if (d is BitmapDrawable && d.bitmap != null) return d.bitmap
            val w = d.intrinsicWidth.coerceIn(64, 512)
            val h = d.intrinsicHeight.coerceIn(64, 512)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            d.setBounds(0, 0, w, h)
            d.draw(c)
            bmp
        }.getOrNull()
    }

    private fun readFieldOrGetter(obj: Any, getter: String, fieldName: String): Any? {
        runCatching {
            val m = obj.javaClass.methods.firstOrNull { it.name == getter && it.parameterCount == 0 }
            if (m != null) return m.invoke(obj)
        }
        return runCatching {
            val f = obj.javaClass.getDeclaredField(fieldName).apply { isAccessible = true }
            f.get(obj)
        }.getOrNull()
    }

    private fun readString(obj: Any, getter: String, fieldName: String): String? =
        readFieldOrGetter(obj, getter, fieldName)?.toString()

    private fun readBoolean(obj: Any, getter: String): Boolean? =
        runCatching {
            val m = obj.javaClass.methods.firstOrNull { it.name == getter && it.parameterCount == 0 }
            m?.invoke(obj) as? Boolean
        }.getOrNull()

    private fun hookConstructors(cl: ClassLoader, className: String, onCreated: (Any) -> Unit) {
        val cls = runCatching { XposedHelpers.findClass(className, cl) }.getOrNull() ?: return
        runCatching {
            val unhooks = XposedBridge.hookAllConstructors(cls, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    param.thisObject?.let { runCatching { onCreated(it) } }
                }
            })
            if (unhooks.isNotEmpty()) {
                hookStatusLog.add("${cls.simpleName}(ctor x${unhooks.size})")
            }
        }.onFailure {
            XposedBridge.log("[QsStudio] ctor hook failed $className: ${it.message}")
        }
    }

    private fun hookMethodAll(cl: ClassLoader, className: String, methodName: String, cb: (XC_MethodHook.MethodHookParam) -> Unit) {
        val cls = runCatching { XposedHelpers.findClass(className, cl) }.getOrNull() ?: return
        runCatching {
            val unhooks = XposedBridge.hookAllMethods(cls, methodName, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    runCatching { cb(param) }
                }
            })
            if (unhooks.isNotEmpty()) {
                hookStatusLog.add("${cls.simpleName}.$methodName(x${unhooks.size})")
            }
        }
    }

    fun summary(): String = buildString {
        tiles.entries.removeIf { it.value.get() == null }
        append("Registry tiles: ${tiles.size}")
        if (tiles.isNotEmpty()) {
            append(" [${tiles.keys.sorted().take(24).joinToString(",")}]")
        }
        append("\nDialogs: btVm=${bluetoothDialogVmRef?.get() != null}, inetMgr=${internetDialogMgrRef?.get() != null}, inetDel=${internetDialogDelegateRef?.get() != null}, inetLeg=${internetDialogDelegateLegacyRef?.get() != null}, inetVm=${internetDetailsVmRef?.get() != null}, inetInt=${internetInteractorRef?.get() != null}, flashDel=${flashlightDialogDelegateRef?.get() != null}, flashInt=${flashlightInteractorRef?.get() != null}, splitCtrl=${splitShadeControllerRef?.get() != null}")
        append("\nControllers: bt=${bluetoothControllerRef?.get() != null}, hs=${hotspotControllerRef?.get() != null}, bat=${batteryControllerRef?.get() != null}, rot=${rotationControllerRef?.get() != null}, loc=${locationControllerRef?.get() != null}, flash=${flashlightControllerRef?.get() != null}")
        append("\nMediaCaptured: ${capturedMedia != null} (${capturedMedia?.title ?: "none"})")
        append("\nHooks: ${hookStatusLog.joinToString(", ")}")
    }
}
