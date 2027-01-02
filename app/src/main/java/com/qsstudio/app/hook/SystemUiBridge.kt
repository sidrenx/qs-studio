package com.qsstudio.app.hook

import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.location.LocationManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserHandle
import android.provider.Settings
import android.telephony.TelephonyManager
import android.view.Display
import de.robv.android.xposed.XposedBridge
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.math.pow
import kotlin.math.roundToInt

data class TileUiState(
    val spec: String,
    val label: String,
    val subtitle: String = "",
    val active: Boolean = false,
    val available: Boolean = true
)

data class MediaUiState(
    val title: String? = null,
    val artist: String? = null,
    val playing: Boolean = false,
    val art: android.graphics.Bitmap? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val packageName: String? = null
)

/**
 * Real SystemUI hardware/controller adapter backed by SystemUiRegistry.
 * - Authoritative live hardware/controller state readers prevent false OFF flickers & update lag.
 * - Universal rules:
 *   * 1x1 tiles & left badge of 2x1/1x2/2x2 pills -> toggleTileDirect() (instant ON/OFF)
 *   * Right body of 2x1/1x2/2x2 pills -> openTileDialog() (native popup if available, else direct Settings)
 *   * Long-press on any tile -> openTileSettings() (except Torch -> intensity slider)
 */
class SystemUiBridge(
    private val context: Context,
    private val fragment: Any
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    private val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
    private val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
    private val telephonyManager = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
    private val mediaSessionManager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
    private val keyguardManager = context.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager

    @Volatile private var torchEnabled = false
    @Volatile private var torchCallbackRegistered = false
    @Volatile private var torchOverrideState: Boolean? = null
    @Volatile private var torchOverrideUntilMs: Long = 0L
    private var torchCameraId: String? = null
    private var torchCallback: CameraManager.TorchCallback? = null
    private var cameraAvailCallback: CameraManager.AvailabilityCallback? = null
    private val busyCameras = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile var torchMaxLevel: Int = 1
        private set
    @Volatile private var torchCurrentLevel: Int = 0
    private var lastNonZeroVolume = 5

    private val discoveredTiles = HashMap<String, java.lang.ref.WeakReference<Any>>()
    private var discoveredViewModel: Any? = null
    private var graphScannedOnce = false
    private var lastMediaDebug = "uninitialized"
    @Volatile var lastDialogDebug: String = "none"
    @Volatile private var sessionTorchPercent: Int = -1
    @Volatile private var lastConfigTorchPercent: Int = 100
    var config: com.qsstudio.app.config.QsConfig = com.qsstudio.app.config.QsConfig()
        set(value) {
            if (value.torchIntensityPercent != lastConfigTorchPercent) {
                lastConfigTorchPercent = value.torchIntensityPercent
                sessionTorchPercent = -1
            }
            field = value
        }
    var hapticsEnabled: Boolean = true
    var onTileStateChanged: ((String) -> Unit)? = null
    var diagnosticSummary: String = "Scanning..."
        private set

    init {
        lastConfigTorchPercent = config.torchIntensityPercent
        SystemUiRegistry.appContext = context.applicationContext
        initTorch()
    }

    private val bridgeHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val nativeIconCache = java.util.concurrent.ConcurrentHashMap<String, android.graphics.drawable.Drawable>()

    fun readCustomTileIcon(spec: String): android.graphics.drawable.Drawable? {
        if (!spec.startsWith("custom(", ignoreCase = true)) return null
        nativeIconCache[spec]?.let { return it.constantState?.newDrawable(context.resources)?.mutate() ?: it.mutate() }
        val tile = getTile(spec) ?: return null
        val loaded = runCatching {
            val stateObj = tile.javaClass.methods
                .firstOrNull { it.name == "getState" && it.parameterCount == 0 }
                ?.invoke(tile) ?: return@runCatching null
            val iconObj = runCatching { stateObj.javaClass.getField("icon").get(stateObj) }.getOrNull()
                ?: return@runCatching null
            val getDrawableM = iconObj.javaClass.methods.firstOrNull {
                it.name == "getDrawable" && it.parameterCount == 1 && Context::class.java.isAssignableFrom(it.parameterTypes[0])
            } ?: iconObj.javaClass.methods.firstOrNull {
                it.name == "getInvisibleDrawable" && it.parameterCount == 1 && Context::class.java.isAssignableFrom(it.parameterTypes[0])
            } ?: return@runCatching null
            val d = getDrawableM.invoke(iconObj, context) as? android.graphics.drawable.Drawable
            d?.mutate()
        }.getOrNull() ?: return null
        nativeIconCache[spec] = loaded
        return loaded.constantState?.newDrawable(context.resources)?.mutate() ?: loaded.mutate()
    }

    fun destroy() {
        torchCallback?.let { cb ->
            runCatching { cameraManager?.unregisterTorchCallback(cb) }
        }
        torchCallback = null
        cameraAvailCallback?.let { cb ->
            runCatching { cameraManager?.unregisterAvailabilityCallback(cb) }
        }
        cameraAvailCallback = null
        busyCameras.clear()
        torchCallbackRegistered = false
        cachedMediaController = null
        cachedMediaToken = null
        discoveredTiles.clear()
        tileStateCache.clear()
        nativeIconCache.clear()
        discoveredViewModel = null
        onTileStateChanged = null
    }

    fun resolveQuickShareSpec(): String {
        val candidates = SystemUiRegistry.tiles.keys + discoveredTiles.keys +
            getTileOrderFromSystem("").filter { it.isNotBlank() }
        candidates.firstOrNull {
            val l = it.lowercase()
            l.contains("sharingtileservice") || l.contains("nearby.sharing") || l.contains("quickshare")
        }?.let { return it }
        return "custom(com.google.android.gms/.nearby.sharing.SharingTileService)"
    }

    private fun getTile(spec: String): Any? {
        val effSpec = if (spec.equals("quickshare", ignoreCase = true)) resolveQuickShareSpec() else spec
        SystemUiRegistry.tiles[effSpec]?.get()?.let { return it }
        discoveredTiles[effSpec]?.get()?.let { return it }

        val s = effSpec.lowercase()
        val aliases = when (s) {
            "wifi" -> listOf("internet", "wifi")
            "internet" -> listOf("wifi", "internet")
            "bt", "bluetooth" -> listOf("bt", "bluetooth")
            "saver", "datasaver" -> listOf("saver", "datasaver")
            "controls", "devicecontrols" -> listOf("controls", "devicecontrols")
            "qr", "qr_code_scanner" -> listOf("qr", "qr_code_scanner")
            "dnd", "modes" -> listOf("modes", "dnd")
            "flashlight", "torch" -> listOf("flashlight", "torch")
            else -> listOf(s)
        }

        val maps = listOf(
            SystemUiRegistry.tiles.entries.mapNotNull { (k, v) -> v.get()?.let { k to it } },
            discoveredTiles.entries.mapNotNull { (k, v) -> v.get()?.let { k to it } }
        )

        for (entries in maps) {
            for (alias in aliases) {
                entries.firstOrNull { it.first.equals(alias, ignoreCase = true) }?.let { return it.second }
            }
            if (s.startsWith("custom(")) {
                val cls = s.substringAfterLast(".").removeSuffix(")")
                if (cls.length >= 6) {
                    entries.firstOrNull { it.first.lowercase().contains(cls) }?.let { return it.second }
                }
            }
        }
        return null
    }

    private fun initTorch() {
        runCatching {
            val cm = cameraManager ?: return
            for (id in cm.cameraIdList) {
                val chars = cm.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                if (hasFlash && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    torchCameraId = id
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        torchMaxLevel = runCatching {
                            chars.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
                        }.getOrDefault(1)
                    }
                    break
                }
            }
            val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
            val cb = object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                    if (cameraId == torchCameraId || torchCameraId == null) {
                        torchEnabled = enabled
                        torchOverrideState = enabled
                        torchOverrideUntilMs = SystemClock.uptimeMillis() + 600L
                        if (!enabled) {
                            torchCurrentLevel = 0
                        } else if (torchCurrentLevel <= 0) {
                            torchCurrentLevel = preferredTorchLevel()
                        }
                        onTileStateChanged?.invoke("flashlight")
                    }
                }
                override fun onTorchModeUnavailable(cameraId: String) {
                    if (cameraId == torchCameraId) {
                        torchEnabled = false
                        torchOverrideState = false
                        torchOverrideUntilMs = SystemClock.uptimeMillis() + 400L
                        torchCurrentLevel = 0
                        onTileStateChanged?.invoke("flashlight")
                    }
                }
                override fun onTorchStrengthLevelChanged(cameraId: String, newStrengthLevel: Int) {
                    if (cameraId == torchCameraId || torchCameraId == null) {
                        torchCurrentLevel = newStrengthLevel
                        if (newStrengthLevel > 0) {
                            torchEnabled = true
                            torchOverrideState = true
                            torchOverrideUntilMs = SystemClock.uptimeMillis() + 600L
                        }
                        onTileStateChanged?.invoke("flashlight")
                    }
                }
            }
            torchCallback = cb
            cm.registerTorchCallback(cb, mainHandler)
            torchCallbackRegistered = true
            val availCb = object : CameraManager.AvailabilityCallback() {
                override fun onCameraAvailable(cameraId: String) {
                    busyCameras.remove(cameraId)
                }
                override fun onCameraUnavailable(cameraId: String) {
                    busyCameras.add(cameraId)
                }
            }
            cameraAvailCallback = availCb
            runCatching { cm.registerAvailabilityCallback(availCb, mainHandler) }
        }
    }

    private fun preferredTorchLevel(): Int {
        val max = torchMaxLevel.coerceAtLeast(1)
        if (max <= 1) return 1
        val pct = sessionTorchPercent.takeIf { it in 10..100 } ?: config.torchIntensityPercent.coerceIn(10, 100)
        return ((pct / 100f) * max).roundToInt().coerceIn(1, max)
    }

    private fun setTorchLevel(level: Int): Boolean {
        val safeMax = torchMaxLevel.coerceAtLeast(1)
        val clamped = level.coerceIn(0, safeMax)
        val id = torchCameraId
        if (clamped == 0) {
            torchEnabled = false
            torchCurrentLevel = 0
            torchOverrideState = false
            torchOverrideUntilMs = SystemClock.uptimeMillis() + 900L
            val ctrlOk = runCatching {
                val c = SystemUiRegistry.flashlightControllerRef?.get() ?: return@runCatching false
                val m = c.javaClass.methods.firstOrNull { it.name == "setFlashlight" && it.parameterCount == 1 }
                    ?: return@runCatching false
                m.invoke(c, false)
                true
            }.getOrDefault(false)
            val camOk = if (id != null) {
                runCatching {
                    cameraManager?.setTorchMode(id, false)
                    true
                }.getOrDefault(false)
            } else false
            onTileStateChanged?.invoke("flashlight")
            return ctrlOk || camOk
        }
        torchEnabled = true
        torchCurrentLevel = clamped
        torchOverrideState = true
        torchOverrideUntilMs = SystemClock.uptimeMillis() + 900L
        if (id != null && safeMax > 1 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val strengthOk = runCatching {
                cameraManager?.turnOnTorchWithStrengthLevel(id, clamped)
                true
            }.getOrDefault(false)
            if (strengthOk) {
                onTileStateChanged?.invoke("flashlight")
                return true
            }
        }
        val ctrlOk = runCatching {
            val c = SystemUiRegistry.flashlightControllerRef?.get() ?: return@runCatching false
            val m = c.javaClass.methods.firstOrNull { it.name == "setFlashlight" && it.parameterCount == 1 }
                ?: return@runCatching false
            m.invoke(c, true)
            true
        }.getOrDefault(false)
        val ok = if (!ctrlOk && id != null) {
            runCatching {
                cameraManager?.setTorchMode(id, true)
                true
            }.getOrDefault(false)
        } else ctrlOk
        onTileStateChanged?.invoke("flashlight")
        return ok
    }

    fun openTorchDialog(anchorView: android.view.View? = null) {
        if (config.isIosStyle || config.isOneUiStyle || config.customTorchDialog || !openSystemFlashlightDialog("flashlight")) {
            showCustomTorchDialog(anchorView)
        }
    }

    private fun showCustomTorchDialog(anchorView: android.view.View? = null) {
        val pal = config.resolvePalette(context)
        val liveMax = torchMaxLevel.coerceAtLeast(1)
        val initLvl = if (isTorchCurrentlyOn()) {
            val curFromHw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && torchCameraId != null) {
                runCatching { cameraManager?.getTorchStrengthLevel(torchCameraId!!) ?: 0 }.getOrDefault(0)
            } else 0
            (if (curFromHw > 0) curFromHw else torchCurrentLevel.takeIf { it > 0 } ?: preferredTorchLevel()).coerceIn(1, liveMax)
        } else {
            preferredTorchLevel()
        }
        if (config.isOneUiStyle) {
            lastDialogDebug = "flash->oneUiOverlay(maxLvl=$liveMax,init=$initLvl)"
            com.qsstudio.app.ui.OneUiExpandedOverlay.showTorchDialog(
                context = context,
                anchorView = anchorView,
                isDark = pal.isDark,
                accentColor = pal.accent,
                maxLevel = liveMax,
                initialLevel = initLvl,
                isCurrentlyOn = { isTorchCurrentlyOn() },
                onSetLevel = { lvl -> setTorchLevel(lvl) },
                onSavePreferredPercent = { pct ->
                    sessionTorchPercent = pct.coerceIn(10, 100)
                    config = config.copy(torchIntensityPercent = pct)
                },
                hapticsEnabled = hapticsEnabled,
                onDismiss = { onTileStateChanged?.invoke("flashlight") }
            )
            return
        }
        if (config.isIosStyle) {
            lastDialogDebug = "flash->iosOverlay(maxLvl=$liveMax,init=$initLvl)"
            com.qsstudio.app.ui.IosTorchOverlay.show(
                context = context,
                maxLevel = liveMax,
                isDark = pal.isDark,
                tinted = config.isGlassTinted,
                initialLevel = initLvl,
                isCurrentlyOn = { isTorchCurrentlyOn() },
                onSetLevel = { lvl -> setTorchLevel(lvl) },
                onSavePreferredPercent = { pct ->
                    sessionTorchPercent = pct.coerceIn(10, 100)
                    config = config.copy(torchIntensityPercent = pct)
                },
                hapticsEnabled = hapticsEnabled,
                onDismiss = { onTileStateChanged?.invoke("flashlight") }
            )
            return
        }
        lastDialogDebug = "flash->customDialog(maxLvl=$liveMax,init=$initLvl)"
        com.qsstudio.app.ui.SystemUiDialogs.showTorchIntensityDialog(
            context = context,
            palette = pal,
            maxLevel = liveMax,
            initialLevel = initLvl,
            isCurrentlyOn = { isTorchCurrentlyOn() },
            onSetLevel = { lvl -> setTorchLevel(lvl) },
            onSavePreferredPercent = { pct ->
                sessionTorchPercent = pct.coerceIn(10, 100)
                config = config.copy(torchIntensityPercent = pct)
            },
            hapticsEnabled = hapticsEnabled,
            onDismiss = { onTileStateChanged?.invoke("flashlight") }
        )
    }

    private fun isTorchCurrentlyOn(): Boolean {
        val now = SystemClock.uptimeMillis()
        torchOverrideState?.let { ov ->
            if (now <= torchOverrideUntilMs) return ov
        }
        if (torchCallbackRegistered) {
            return torchEnabled
        }
        SystemUiRegistry.flashlightControllerRef?.get()?.let { ctrl ->
            val fromCtrl = runCatching {
                ctrl.javaClass.methods.firstOrNull {
                    it.name == "isEnabled" && it.parameterCount == 0
                }?.invoke(ctrl) as? Boolean
            }.getOrNull()
            if (fromCtrl != null) {
                torchEnabled = fromCtrl
                return fromCtrl
            }
        }
        getTile("flashlight")?.let { tile ->
            val fromTile = runCatching {
                val stObj = tile.javaClass.methods
                    .firstOrNull { it.name == "getState" && it.parameterCount == 0 }
                    ?.invoke(tile) ?: return@runCatching null
                stObj.javaClass.getField("state").getInt(stObj) == 2
            }.getOrNull()
            if (fromTile != null) {
                torchEnabled = fromTile
                return fromTile
            }
        }
        return torchEnabled
    }

    fun discoverSystemUiGraph(force: Boolean = false) {
        if (graphScannedOnce && !force) return
        graphScannedOnce = true
        val report = StringBuilder()
        report.append("Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n")
        report.append("Fragment: ${fragment.javaClass.name}\n")

        runCatching {
            val visited = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
            val queue = ArrayDeque<Pair<Any, Int>>()
            queue.add(fragment to 0)
            visited.add(fragment)

            while (queue.isNotEmpty() && visited.size < 180) {
                val (obj, depth) = queue.removeFirst()
                if (depth > 3) continue
                for (field in obj.javaClass.declaredFields) {
                    if (Modifier.isStatic(field.modifiers)) continue
                    val value = runCatching {
                        field.isAccessible = true
                        field.get(obj)
                    }.getOrNull() ?: continue
                    val vName = value.javaClass.name
                    if (vName.contains("QSFragmentComposeViewModel") && discoveredViewModel == null) {
                        discoveredViewModel = value
                    }
                    if (vName.contains("QSTile") || vName.contains("TileImpl")) {
                        val spec = runCatching {
                            value.javaClass.methods.firstOrNull { it.name == "getTileSpec" && it.parameterCount == 0 }
                                ?.invoke(value)?.toString()
                        }.getOrNull()
                        if (!spec.isNullOrBlank()) discoveredTiles[spec] = java.lang.ref.WeakReference(value)
                    }
                    if (value is Collection<*> && value.size in 1..60) {
                        value.forEach { item ->
                            if (item != null && item.javaClass.name.startsWith("com.android.systemui") && visited.add(item)) {
                                queue.add(item to (depth + 1))
                            }
                        }
                    } else if (value is Map<*, *> && value.size in 1..60) {
                        value.values.forEach { item ->
                            if (item != null && item.javaClass.name.startsWith("com.android.systemui") && visited.add(item)) {
                                queue.add(item to (depth + 1))
                            }
                        }
                    } else if (vName.startsWith("com.android.systemui.qs.") && visited.add(value)) {
                        queue.add(value to (depth + 1))
                    }
                }
            }
        }

        report.append("ViewModel: ${discoveredViewModel != null}\n")
        report.append("Media debug: $lastMediaDebug\n")
        report.append(SystemUiRegistry.summary())
        diagnosticSummary = report.toString().trim()
        XposedBridge.log("[QsStudio] $diagnosticSummary")
    }

    fun openNativeEditMode(): Boolean {
        val vm = discoveredViewModel ?: return false
        val visited = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
        val queue = ArrayDeque<Pair<Any, Int>>()
        queue.add(vm to 0)
        visited.add(vm)

        while (queue.isNotEmpty() && visited.size < 40) {
            val (cur, depth) = queue.removeFirst()
            if (depth > 3) continue
            val ok = runCatching {
                val methods = cur.javaClass.methods
                val startM = methods.firstOrNull {
                    (it.name.equals("startEditing", true) ||
                        it.name.equals("enterEditMode", true) ||
                        it.name.equals("setEditing", true) ||
                        it.name.equals("onEditClick", true)) && it.parameterCount == 0
                }
                if (startM != null) {
                    XposedBridge.log("[QsStudio] Invoking edit mode: ${cur.javaClass.simpleName}.${startM.name}()")
                    startM.invoke(cur)
                    return@runCatching true
                }
                val boolM = methods.firstOrNull {
                    (it.name.equals("setIsEditing", true) || it.name.equals("setEditing", true)) &&
                        it.parameterCount == 1 &&
                        (it.parameterTypes[0] == Boolean::class.javaPrimitiveType || it.parameterTypes[0] == Boolean::class.javaObjectType)
                }
                if (boolM != null) {
                    XposedBridge.log("[QsStudio] Invoking edit mode: ${cur.javaClass.simpleName}.${boolM.name}(true)")
                    boolM.invoke(cur, true)
                    return@runCatching true
                }
                false
            }.getOrDefault(false)
            if (ok) return true

            for (f in cur.javaClass.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                val n = f.name.lowercase()
                if (n.contains("edit") || n.contains("container") || n.contains("footer") || n.contains("panel") || n.contains("qs")) {
                    val v = runCatching { f.isAccessible = true; f.get(cur) }.getOrNull() ?: continue
                    if (v.javaClass.name.startsWith("com.android.systemui") && visited.add(v)) {
                        queue.add(v to (depth + 1))
                    }
                }
            }
        }
        XposedBridge.log("[QsStudio] openNativeEditMode: no edit method found on ${vm.javaClass.simpleName}")
        return false
    }

    fun getTileOrderFromSystem(fallbackOrder: String): List<String> {
        val raw = runCatching {
            Settings.Secure.getString(context.contentResolver, "sysui_qs_tiles")
        }.getOrNull()
        val source = if (!raw.isNullOrBlank()) raw else fallbackOrder
        return source.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    private val tileStateCache = java.util.concurrent.ConcurrentHashMap<String, TileUiState>()

    fun invalidateTileCache(spec: String) {
        tileStateCache.remove(spec)
        when (spec.lowercase()) {
            "internet" -> tileStateCache.remove("wifi")
            "wifi" -> tileStateCache.remove("internet")
            "bluetooth" -> tileStateCache.remove("bt")
            "bt" -> tileStateCache.remove("bluetooth")
            "modes" -> tileStateCache.remove("dnd")
            "dnd" -> tileStateCache.remove("modes")
            "datasaver" -> tileStateCache.remove("saver")
            "saver" -> tileStateCache.remove("datasaver")
            "flashlight" -> tileStateCache.remove("torch")
            "torch" -> tileStateCache.remove("flashlight")
        }
    }

    private fun readConnectedBluetoothName(): String? {
        SystemUiRegistry.bluetoothControllerRef?.get()?.let { ctrl ->
            val name = runCatching {
                ctrl.javaClass.methods.firstOrNull {
                    it.name == "getConnectedDeviceName" && it.parameterCount == 0
                }?.invoke(ctrl) as? String
            }.getOrNull()
            if (!name.isNullOrBlank()) return name
            val connected = runCatching {
                ctrl.javaClass.methods.firstOrNull {
                    it.name == "isBluetoothConnected" && it.parameterCount == 0
                }?.invoke(ctrl) as? Boolean
            }.getOrDefault(false)
            val connecting = runCatching {
                ctrl.javaClass.methods.firstOrNull {
                    it.name == "isBluetoothConnecting" && it.parameterCount == 0
                }?.invoke(ctrl) as? Boolean
            }.getOrDefault(false)
            if (connecting == true) return "Connecting…"
            if (connected == true) return "Connected"
        }
        val adapter = runCatching { btManager?.adapter }.getOrNull() ?: return null
        return runCatching {
            val bonded = adapter.bondedDevices ?: return@runCatching null
            for (dev in bonded) {
                val isConn = runCatching {
                    dev.javaClass.getMethod("isConnected").invoke(dev) as? Boolean ?: false
                }.getOrDefault(false)
                if (isConn) {
                    val dn = runCatching { dev.name }.getOrNull()
                    if (!dn.isNullOrBlank()) return@runCatching dn
                }
            }
            null
        }.getOrNull()
    }

    private fun isHotspotLiveEnabled(): Pair<Boolean, Int>? {
        SystemUiRegistry.hotspotControllerRef?.get()?.let { ctrl ->
            val on = runCatching {
                ctrl.javaClass.methods.firstOrNull { it.name == "isHotspotEnabled" && it.parameterCount == 0 }
                    ?.invoke(ctrl) as? Boolean
            }.getOrNull()
            if (on != null) {
                val count = runCatching {
                    ctrl.javaClass.methods.firstOrNull { it.name == "getNumConnectedDevices" && it.parameterCount == 0 }
                        ?.invoke(ctrl) as? Int ?: 0
                }.getOrDefault(0)
                return on to count
            }
        }
        val wm = wifiManager ?: return null
        return runCatching {
            val on = wm.javaClass.methods.firstOrNull { it.name == "isWifiApEnabled" && it.parameterCount == 0 }
                ?.invoke(wm) as? Boolean ?: return@runCatching null
            on to 0
        }.getOrNull()
    }

    private fun readNativeTileSnapshot(spec: String): TileUiState? {
        val tile = getTile(spec) ?: return null
        return runCatching {
            val stateObj = tile.javaClass.methods
                .firstOrNull { it.name == "getState" && it.parameterCount == 0 }
                ?.invoke(tile) ?: return@runCatching null
            val rawLabel = runCatching { stateObj.javaClass.getField("label").get(stateObj)?.toString() }.getOrNull()
            val rawSec = runCatching { stateObj.javaClass.getField("secondaryLabel").get(stateObj)?.toString() }.getOrNull()
            val st = runCatching { stateObj.javaClass.getField("state").getInt(stateObj) }.getOrDefault(1)
            if (!rawLabel.isNullOrBlank()) {
                TileUiState(spec, rawLabel, rawSec.orEmpty(), active = (st == 2), available = (st != 0))
            } else null
        }.getOrNull()
    }

    fun readTileState(spec: String, allowCache: Boolean = false): TileUiState {
        if (allowCache) {
            tileStateCache[spec]?.let { return it }
        }
        val s = spec.lowercase()
        val friendly = com.qsstudio.app.config.BentoItem.friendlyName(spec)
        val nativeSnap = readNativeTileSnapshot(spec)

        val resolved: TileUiState = when {
            s == "flashlight" || s == "torch" -> {
                val on = isTorchCurrentlyOn()
                val sub = when {
                    !on -> "Off"
                    torchMaxLevel > 1 && torchCurrentLevel > 0 -> "Level $torchCurrentLevel/$torchMaxLevel"
                    else -> "On"
                }
                TileUiState(spec, nativeSnap?.label ?: "Torch", sub, active = on, available = true)
            }
            s == "wifi" -> {
                val enabled = runCatching { wifiManager?.isWifiEnabled == true }.getOrDefault(nativeSnap?.active == true)
                val ssid = if (enabled) {
                    runCatching {
                        @Suppress("DEPRECATION")
                        val raw = wifiManager?.connectionInfo?.ssid?.replace("\"", "")
                        if (raw.isNullOrBlank() || raw == "<unknown ssid>") {
                            nativeSnap?.subtitle?.takeIf { it.isNotBlank() && !it.equals("Off", true) } ?: "On"
                        } else raw
                    }.getOrDefault("On")
                } else "Off"
                TileUiState(spec, "Wi-Fi", ssid, active = enabled, available = true)
            }
            s == "internet" -> {
                val wifiOn = runCatching { wifiManager?.isWifiEnabled == true }.getOrDefault(false)
                val cellOn = runCatching {
                    telephonyManager?.isDataEnabled
                        ?: (Settings.Global.getInt(context.contentResolver, "mobile_data", 0) == 1)
                }.getOrDefault(false)
                val active = wifiOn || cellOn || (nativeSnap?.active == true)
                val sub = nativeSnap?.subtitle?.takeIf { it.isNotBlank() } ?: if (wifiOn) "Wi-Fi" else if (cellOn) "Mobile data" else "Off"
                TileUiState(spec, nativeSnap?.label ?: "Internet", sub, active = active, available = true)
            }
            s == "bt" || s == "bluetooth" -> {
                val adapter: BluetoothAdapter? = runCatching { btManager?.adapter }.getOrNull()
                val ctrlOn = SystemUiRegistry.bluetoothControllerRef?.get()?.let { ctrl ->
                    runCatching {
                        ctrl.javaClass.methods.firstOrNull { it.name == "isBluetoothEnabled" && it.parameterCount == 0 }
                            ?.invoke(ctrl) as? Boolean
                    }.getOrNull()
                }
                val on = ctrlOn ?: runCatching { adapter?.isEnabled == true }.getOrDefault(nativeSnap?.active == true)
                val sub = if (on) {
                    readConnectedBluetoothName()
                        ?: nativeSnap?.subtitle?.takeIf { it.isNotBlank() && !it.equals("Off", true) }
                        ?: "On"
                } else "Off"
                TileUiState(spec, "Bluetooth", sub, active = on, available = true)
            }
            s == "cell" -> {
                val on = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && telephonyManager != null) {
                        telephonyManager.isDataEnabled
                    } else {
                        Settings.Global.getInt(context.contentResolver, "mobile_data", 0) == 1
                    }
                }.getOrDefault(nativeSnap?.active == true)
                val op = runCatching { telephonyManager?.networkOperatorName }.getOrNull().orEmpty()
                val sub = if (on) {
                    op.ifBlank { nativeSnap?.subtitle?.takeIf { it.isNotBlank() && !it.equals("Off", true) } ?: "On" }
                } else "Off"
                TileUiState(spec, "Mobile data", sub, active = on, available = true)
            }
            s == "airplane" -> {
                val on = runCatching {
                    Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
                }.getOrDefault(nativeSnap?.active == true)
                TileUiState(spec, nativeSnap?.label ?: "Aeroplane mode", if (on) "On" else "Off", active = on, available = true)
            }
            s == "dnd" || s == "modes" -> {
                val filter = runCatching { notificationManager?.currentInterruptionFilter }
                    .getOrDefault(NotificationManager.INTERRUPTION_FILTER_ALL)
                val on = (filter != NotificationManager.INTERRUPTION_FILTER_ALL) || (nativeSnap?.active == true)
                val sub = if (on) {
                    nativeSnap?.subtitle?.takeIf { it.isNotBlank() && !it.equals("Off", true) } ?: "On"
                } else "Off"
                TileUiState(spec, nativeSnap?.label ?: "Modes", sub, active = on, available = true)
            }
            s == "hotspot" -> {
                val live = isHotspotLiveEnabled()
                val on = live?.first ?: (nativeSnap?.active == true)
                val sub = if (on) {
                    val cnt = live?.second ?: 0
                    if (cnt > 0) "$cnt connected" else nativeSnap?.subtitle?.takeIf { it.isNotBlank() } ?: "On"
                } else "Off"
                TileUiState(spec, nativeSnap?.label ?: "Hotspot", sub, active = on, available = true)
            }
            s == "rotation" -> {
                val auto = isAutoRotateLive()
                TileUiState(spec, nativeSnap?.label ?: "Auto-rotate", if (auto) "On" else "Off", active = auto, available = true)
            }
            s == "dark" -> {
                val night = isDarkModeLive()
                TileUiState(spec, nativeSnap?.label ?: "Dark theme", if (night) "On" else "Off", active = night, available = true)
            }
            s == "location" -> {
                val on = runCatching { locationManager?.isLocationEnabled == true }.getOrDefault(nativeSnap?.active == true)
                TileUiState(spec, nativeSnap?.label ?: "Location", if (on) "On" else "Off", active = on, available = true)
            }
            s == "battery" -> {
                val saver = runCatching { powerManager?.isPowerSaveMode == true }.getOrDefault(nativeSnap?.active == true)
                TileUiState(spec, nativeSnap?.label ?: "Battery saver", if (saver) "On" else "Off", active = saver, available = true)
            }
            s == "auto_brightness" -> {
                val auto = isAutoBrightnessEnabled()
                TileUiState(spec, nativeSnap?.label ?: "Auto brightness", if (auto) "On" else "Off", active = auto, available = true)
            }
            s == "night" || s == "night_display" -> {
                val on = isNightDisplayLive()
                TileUiState(spec, nativeSnap?.label ?: "Night light", if (on) "On" else "Off", active = on, available = true)
            }
            s == "reduce_brightness" -> {
                val on = isReduceBrightColorsLive()
                TileUiState(spec, nativeSnap?.label ?: "Extra dim", if (on) "On" else "Off", active = on, available = true)
            }
            s == "nfc" -> {
                val adapter = runCatching { android.nfc.NfcAdapter.getDefaultAdapter(context) }.getOrNull()
                val avail = adapter != null
                val on = runCatching { adapter?.isEnabled == true }.getOrDefault(nativeSnap?.active == true)
                TileUiState(spec, nativeSnap?.label ?: "NFC", if (!avail) "Unavailable" else if (on) "On" else "Off", active = on, available = avail)
            }
            s == "sync" -> {
                val on = runCatching { android.content.ContentResolver.getMasterSyncAutomatically() }
                    .getOrDefault(nativeSnap?.active == true)
                TileUiState(spec, nativeSnap?.label ?: "Auto-sync", if (on) "On" else "Off", active = on, available = true)
            }
            s == "sound" || s == "ringer" -> {
                val rm = getRingerModeIndex()
                val lbl = when (rm) {
                    0 -> "Mute"
                    1 -> "Vibrate"
                    else -> "Sound"
                }
                TileUiState(spec, lbl, if (rm == 0) "Muted" else lbl, active = rm != 0, available = true)
            }
            s == "quickshare" -> {
                TileUiState(
                    spec,
                    nativeSnap?.label ?: "Quick Share",
                    nativeSnap?.subtitle?.takeIf { it.isNotBlank() } ?: if (nativeSnap?.active == true) "On" else "Tap to share",
                    active = nativeSnap?.active == true,
                    available = nativeSnap?.available ?: true
                )
            }
            nativeSnap != null -> nativeSnap
            else -> TileUiState(spec, friendly, "", active = false)
        }
        tileStateCache[spec] = resolved
        return resolved
    }

    fun isDeviceLocked(): Boolean = runCatching {
        keyguardManager?.isKeyguardLocked == true
    }.getOrDefault(false)

    fun isActionRestrictedOnLockscreen(spec: String): Boolean {
        val s = spec.lowercase()
        return s == "wifi" || s == "internet" || s == "cell" ||
            s == "bt" || s == "bluetooth" || s == "airplane" ||
            s == "hotspot" || s == "location" || s == "saver" || s == "datasaver" ||
            s == "cameratoggle" || s == "mictoggle" || s == "nfc" ||
            s == "sync" || s == "controls" || s == "devicecontrols" ||
            s == "wallet" || s == "qr" || s == "qr_code_scanner" ||
            s == "screenrecord" || s == "cast" || s == "quickshare" || s.startsWith("custom(")
    }

    fun runAfterUnlock(reason: String, action: () -> Unit) {
        if (!isDeviceLocked()) {
            action()
            return
        }
        val startedPrompt = runCatching {
            val starter = SystemUiRegistry.activityStarterRef?.get() ?: return@runCatching false
            val r = Runnable { runCatching { action() } }
            val m1 = starter.javaClass.methods.firstOrNull {
                it.name == "postQSRunnableDismissingKeyguard" && it.parameterCount == 1 &&
                    Runnable::class.java.isAssignableFrom(it.parameterTypes[0])
            }
            if (m1 != null) {
                m1.invoke(starter, r)
                return@runCatching true
            }
            val m2 = starter.javaClass.methods.firstOrNull {
                it.name == "executeRunnableDismissingKeyguard" && it.parameterCount >= 1 &&
                    Runnable::class.java.isAssignableFrom(it.parameterTypes[0])
            }
            if (m2 != null) {
                val args = Array<Any?>(m2.parameterCount) { i ->
                    when {
                        i == 0 -> r
                        m2.parameterTypes[i] == Boolean::class.javaPrimitiveType -> false
                        else -> null
                    }
                }
                m2.invoke(starter, *args)
                return@runCatching true
            }
            false
        }.getOrDefault(false)
        if (!startedPrompt) {
            runCatching {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    android.widget.Toast.makeText(
                        context,
                        "Unlock device to $reason",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    /**
     * Direct ON/OFF toggle for ALL 1x1 tiles and the left icon badge of 2x1 / 1x2 / 2x2 pills.
     * Never opens a popup dialog for Wi-Fi, Bluetooth, Mobile Data, Modes/DND, Auto-Brightness, or Torch.
     */
    fun toggleTileDirect(spec: String) {
        val logOn = com.qsstudio.app.config.MicroLogger.enabled
        val before = if (logOn) readTileState(spec, allowCache = false) else null
        val t0 = if (logOn) SystemClock.elapsedRealtimeNanos() else 0L
        val locked = isDeviceLocked()
        toggleTileDirectInternal(spec)
        if (logOn && before != null) {
            val durMs = (SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000f
            com.qsstudio.app.config.MicroLogger.log(
                "TILE",
                "TOGGLE_PRESS spec=$spec locked=$locked before=(on=${before.active},avail=${before.available},sub=\"${before.subtitle}\") execMs=${String.format(java.util.Locale.US, "%.2f", durMs)}ms"
            )
            if (!locked || !isActionRestrictedOnLockscreen(spec)) {
                bridgeHandler.postDelayed({
                    runCatching {
                        invalidateTileCache(spec)
                        val after = readTileState(spec, allowCache = false)
                        val responded = (after.active != before.active) || (after.subtitle != before.subtitle)
                        com.qsstudio.app.config.MicroLogger.log(
                            "TILE",
                            "TOGGLE_VERIFY spec=$spec responded=${if (responded) "YES" else "NO_CHANGE"} active=${before.active}->${after.active} sub=\"${before.subtitle}\"->\"${after.subtitle}\""
                        )
                    }
                }, 320L)
            }
        }
    }

    private fun toggleTileDirectInternal(spec: String) {
        if (isDeviceLocked() && isActionRestrictedOnLockscreen(spec)) {
            runAfterUnlock("toggle ${com.qsstudio.app.config.BentoItem.friendlyName(spec)}") {
                toggleTileDirect(spec)
            }
            return
        }
        when (spec.lowercase()) {
            "wifi", "internet" -> {
                val on = runCatching { wifiManager?.isWifiEnabled == true }.getOrDefault(false)
                val ok = runCatching {
                    @Suppress("DEPRECATION")
                    wifiManager?.setWifiEnabled(!on) ?: false
                }.getOrDefault(false)
                if (!ok) {
                    if (!invokeTileClick(spec, "secondaryClick")) invokeTileClick(spec, "click")
                }
                invalidateTileCache("wifi")
                onTileStateChanged?.invoke("wifi")
            }
            "bt", "bluetooth" -> {
                val adapter = runCatching { btManager?.adapter }.getOrNull()
                val on = runCatching { adapter?.isEnabled == true }.getOrDefault(false)
                val ctrlOk = runCatching {
                    val ctrl = SystemUiRegistry.bluetoothControllerRef?.get() ?: return@runCatching false
                    val m = ctrl.javaClass.methods.firstOrNull {
                        it.name == "setBluetoothEnabled" && it.parameterCount == 1
                    } ?: return@runCatching false
                    m.invoke(ctrl, !on)
                    true
                }.getOrDefault(false)
                if (!ctrlOk) {
                    val adOk = runCatching {
                        @Suppress("DEPRECATION")
                        if (on) adapter?.disable() ?: false else adapter?.enable() ?: false
                    }.getOrDefault(false)
                    if (!adOk) invokeTileClick(spec, "secondaryClick")
                }
                invalidateTileCache("bt")
                onTileStateChanged?.invoke("bt")
            }
            "cell" -> {
                val on = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && telephonyManager != null) {
                        telephonyManager.isDataEnabled
                    } else {
                        Settings.Global.getInt(context.contentResolver, "mobile_data", 0) == 1
                    }
                }.getOrDefault(false)
                val next = !on
                val toggled = runCatching {
                    val tm = telephonyManager ?: return@runCatching false
                    val mReason = tm.javaClass.methods.firstOrNull {
                        it.name == "setDataEnabledForReason" && it.parameterCount == 2
                    }
                    if (mReason != null) {
                        mReason.invoke(tm, 0, next)
                        return@runCatching true
                    }
                    val m = tm.javaClass.methods.firstOrNull {
                        it.name == "setDataEnabled" && it.parameterCount == 1
                    }
                    if (m != null) {
                        m.invoke(tm, next)
                        return@runCatching true
                    }
                    false
                }.getOrDefault(false)
                if (!toggled) {
                    runCatching {
                        Settings.Global.putInt(context.contentResolver, "mobile_data", if (next) 1 else 0)
                    }
                }
                invalidateTileCache("cell")
                onTileStateChanged?.invoke("cell")
            }
            "dnd", "modes" -> {
                val nm = notificationManager
                if (nm != null) {
                    val active = runCatching {
                        nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
                    }.getOrDefault(false)
                    runCatching {
                        nm.setInterruptionFilter(
                            if (active) NotificationManager.INTERRUPTION_FILTER_ALL
                            else NotificationManager.INTERRUPTION_FILTER_PRIORITY
                        )
                    }
                } else {
                    invokeTileClick("modes", "secondaryClick")
                }
                invalidateTileCache("dnd")
                invalidateTileCache("modes")
                onTileStateChanged?.invoke("dnd")
                onTileStateChanged?.invoke("modes")
            }
            "flashlight", "torch" -> {
                val targetOn = !isTorchCurrentlyOn()
                val ok = setTorchLevel(if (targetOn) preferredTorchLevel() else 0)
                if (!ok) invokeTileClick(spec, "click")
            }
            "auto_brightness" -> {
                toggleAutoBrightness()
            }
            "sound", "ringer" -> {
                val next = (getRingerModeIndex() + 1) % 3
                setRingerModeIndex(next)
            }
            "night", "night_display" -> {
                val next = !isNightDisplayLive()
                val okCdm = colorDisplayManager()?.let { cdm ->
                    runCatching {
                        cdm.javaClass.getMethod("setNightDisplayActivated", Boolean::class.javaPrimitiveType)
                            .invoke(cdm, next) as? Boolean ?: true
                    }.getOrDefault(false)
                } ?: false
                if (!okCdm) {
                    val okSec = writeSecureIntForCurrentUser("night_display_activated", if (next) 1 else 0)
                    if (!okSec) invokeTileClick(spec, "click")
                }
                invalidateTileCache("night")
                invalidateTileCache("night_display")
                onTileStateChanged?.invoke("night")
            }
            "reduce_brightness" -> {
                val next = !isReduceBrightColorsLive()
                val okCdm = colorDisplayManager()?.let { cdm ->
                    runCatching {
                        cdm.javaClass.getMethod("setReduceBrightColorsActivated", Boolean::class.javaPrimitiveType)
                            .invoke(cdm, next) as? Boolean ?: true
                    }.getOrDefault(false)
                } ?: false
                if (!okCdm) {
                    val okSec = writeSecureIntForCurrentUser("reduce_bright_colors_activated", if (next) 1 else 0)
                    if (!okSec) invokeTileClick(spec, "click")
                }
                invalidateTileCache("reduce_brightness")
                onTileStateChanged?.invoke("reduce_brightness")
            }
            "dark" -> {
                val next = !isDarkModeLive()
                val uiMgr = context.getSystemService(Context.UI_MODE_SERVICE) as? android.app.UiModeManager
                val okMgr = uiMgr?.let {
                    runCatching {
                        val m = it.javaClass.getMethod("setNightModeActivated", Boolean::class.javaPrimitiveType)
                        m.invoke(it, next) as? Boolean ?: true
                    }.getOrDefault(false)
                } ?: false
                if (!okMgr) invokeTileClick(spec, "click")
                invalidateTileCache("dark")
                onTileStateChanged?.invoke("dark")
            }
            "rotation" -> {
                val currentlyAuto = isAutoRotateLive()
                val ctrlOk = SystemUiRegistry.rotationControllerRef?.get()?.let { ctrl ->
                    runCatching {
                        val m1 = ctrl.javaClass.methods.firstOrNull {
                            it.name == "setRotationLocked" && it.parameterCount == 2 &&
                                it.parameterTypes[0] == Boolean::class.javaPrimitiveType
                        }
                        if (m1 != null) {
                            m1.invoke(ctrl, currentlyAuto, "QsStudio")
                            return@runCatching true
                        }
                        val m0 = ctrl.javaClass.methods.firstOrNull {
                            it.name == "setRotationLocked" && it.parameterCount == 1 &&
                                it.parameterTypes[0] == Boolean::class.javaPrimitiveType
                        }
                        if (m0 != null) {
                            m0.invoke(ctrl, currentlyAuto)
                            return@runCatching true
                        }
                        false
                    }.getOrDefault(false)
                } ?: false
                if (!ctrlOk) {
                    val wOk = writeSystemIntForCurrentUser(
                        Settings.System.ACCELEROMETER_ROTATION,
                        if (currentlyAuto) 0 else 1
                    )
                    if (!wOk) invokeTileClick(spec, "click")
                }
                invalidateTileCache("rotation")
                onTileStateChanged?.invoke("rotation")
            }
            "battery" -> {
                val next = !(powerManager?.isPowerSaveMode == true)
                val ctrlOk = SystemUiRegistry.batteryControllerRef?.get()?.let { c ->
                    runCatching {
                        val m = c.javaClass.methods.firstOrNull { it.name == "setPowerSaveMode" && it.parameterCount == 1 }
                            ?: return@runCatching false
                        m.invoke(c, next)
                        true
                    }.getOrDefault(false)
                } ?: false
                if (!ctrlOk) {
                    val pmOk = powerManager?.let { pm ->
                        runCatching {
                            pm.javaClass.getMethod("setPowerSaveModeEnabled", Boolean::class.javaPrimitiveType)
                                .invoke(pm, next) as? Boolean ?: true
                        }.getOrDefault(false)
                    } ?: false
                    if (!pmOk) invokeTileClick(spec, "click")
                }
                invalidateTileCache("battery")
                onTileStateChanged?.invoke("battery")
            }
            "location" -> {
                val next = !(locationManager?.isLocationEnabled == true)
                val ctrlOk = SystemUiRegistry.locationControllerRef?.get()?.let { c ->
                    runCatching {
                        val m = c.javaClass.methods.firstOrNull { it.name == "setLocationEnabled" && it.parameterCount == 1 }
                            ?: return@runCatching false
                        m.invoke(c, next)
                        true
                    }.getOrDefault(false)
                } ?: false
                if (!ctrlOk) {
                    val lmOk = locationManager?.let { lm ->
                        runCatching {
                            val uh = UserHandle::class.java.getMethod("of", Int::class.javaPrimitiveType).invoke(null, -2) as UserHandle
                            lm.javaClass.getMethod("setLocationEnabledForUser", Boolean::class.javaPrimitiveType, UserHandle::class.java)
                                .invoke(lm, next, uh)
                            true
                        }.getOrDefault(false)
                    } ?: false
                    if (!lmOk) invokeTileClick(spec, "click")
                }
                invalidateTileCache("location")
                onTileStateChanged?.invoke("location")
            }
            "hotspot" -> {
                val curOn = isHotspotLiveEnabled()?.first == true
                val ctrlOk = SystemUiRegistry.hotspotControllerRef?.get()?.let { c ->
                    runCatching {
                        val m = c.javaClass.methods.firstOrNull { it.name == "setHotspotEnabled" && it.parameterCount == 1 }
                            ?: return@runCatching false
                        m.invoke(c, !curOn)
                        true
                    }.getOrDefault(false)
                } ?: false
                if (!ctrlOk) invokeTileClick(spec, "click")
                invalidateTileCache("hotspot")
                onTileStateChanged?.invoke("hotspot")
            }
            "airplane", "aeroplane" -> {
                val curOn = runCatching {
                    Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
                }.getOrDefault(false)
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                val cmOk = cm?.let {
                    runCatching {
                        it.javaClass.getMethod("setAirplaneMode", Boolean::class.javaPrimitiveType).invoke(it, !curOn)
                        true
                    }.getOrDefault(false)
                } ?: false
                if (!cmOk && !invokeTileClick(spec, "click")) {
                    runCatching {
                        Settings.Global.putInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, if (curOn) 0 else 1)
                        context.sendBroadcast(Intent(Intent.ACTION_AIRPLANE_MODE_CHANGED).putExtra("state", !curOn))
                    }
                }
                invalidateTileCache("airplane")
                onTileStateChanged?.invoke("airplane")
            }
            "nfc" -> {
                val adapter = runCatching { android.nfc.NfcAdapter.getDefaultAdapter(context) }.getOrNull()
                val curOn = runCatching { adapter?.isEnabled == true }.getOrDefault(false)
                val nfcOk = adapter?.let {
                    runCatching {
                        val m = it.javaClass.getMethod(if (curOn) "disable" else "enable")
                        m.invoke(it) as? Boolean ?: true
                    }.getOrDefault(false)
                } ?: false
                if (!nfcOk) invokeTileClick(spec, "click")
                invalidateTileCache("nfc")
                onTileStateChanged?.invoke("nfc")
            }
            "sync" -> {
                val curOn = runCatching { android.content.ContentResolver.getMasterSyncAutomatically() }.getOrDefault(false)
                val ok = runCatching {
                    android.content.ContentResolver.setMasterSyncAutomatically(!curOn)
                    true
                }.getOrDefault(false)
                if (!ok) invokeTileClick(spec, "click")
                invalidateTileCache("sync")
                onTileStateChanged?.invoke("sync")
            }
            "quickshare" -> {
                openQuickShare()
            }
            else -> clickTile(spec)
        }
    }

    fun openQuickShare() {
        if (isDeviceLocked()) {
            runAfterUnlock("open Quick Share") { openQuickShare() }
            return
        }
        val qsSpec = resolveQuickShareSpec()
        if (invokeTileClick(qsSpec, "click")) return
        val intents = listOf(
            Intent().setClassName("com.google.android.gms", "com.google.android.gms.nearby.sharing.QuickShareActivity"),
            Intent().setClassName("com.google.android.gms", "com.google.android.gms.nearby.sharing.SettingsActivity"),
            Intent("com.google.android.gms.settings.NEARBY_SHARE_SETTINGS")
        )
        for (i in intents) {
            val resolved = runCatching { context.packageManager.resolveActivity(i, 0) != null }.getOrDefault(false)
            if (resolved) {
                collapsePanelsAndLaunch(i)
                return
            }
        }
        collapsePanelsAndLaunch(Intent(Settings.ACTION_SETTINGS))
    }

    private fun openSystemModesDialog(): Boolean {
        if (tryShowDialogOnObject(SystemUiRegistry.modesDialogDelegateRef?.get(), "modesDel")) return true
        val tile = getTile("modes") ?: getTile("dnd")
        if (tile != null) {
            val scanned = runCatching {
                var fCls: Class<*>? = tile.javaClass
                while (fCls != null && fCls != Any::class.java) {
                    for (f in fCls.declaredFields) {
                        val fn = f.name.lowercase()
                        if (fn.contains("dialog") || fn.contains("modes")) {
                            f.isAccessible = true
                            val obj = f.get(tile) ?: continue
                            if (tryShowDialogOnObject(obj, "modesTile.${f.name}")) return@runCatching true
                        }
                    }
                    fCls = fCls.superclass
                }
                false
            }.getOrDefault(false)
            if (scanned) return true
        }
        if (invokeTileClick("modes", "click") || invokeTileClick("dnd", "click")) {
            lastDialogDebug = "modes->tile.click"
            return true
        }
        return false
    }

    /**
     * Right-side tap handler for 2x1 / 1x2 / 2x2 pills:
     * - Opens native popup sheet if the tile has one (Wi-Fi/Internet/Cell, Bluetooth, Modes/DND, Torch)
     * - Opens direct Settings for all other tiles (Alarm, Hotspot, Rotation, Dark Mode, etc.)
     */
    fun openTileDialog(spec: String) {
        val logOn = com.qsstudio.app.config.MicroLogger.enabled
        val t0 = if (logOn) SystemClock.elapsedRealtimeNanos() else 0L
        val locked = isDeviceLocked()
        lastDialogDebug = "pending"
        openTileDialogInternal(spec)
        if (logOn) {
            val durMs = (SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000f
            com.qsstudio.app.config.MicroLogger.log(
                "POPUP",
                "TILE_DIALOG spec=$spec locked=$locked route=$lastDialogDebug execMs=${String.format(java.util.Locale.US, "%.2f", durMs)}ms"
            )
        }
    }

    private fun openTileDialogInternal(spec: String) {
        val s = spec.lowercase()
        if (isDeviceLocked() && s != "flashlight" && s != "torch") {
            runAfterUnlock("open ${com.qsstudio.app.config.BentoItem.friendlyName(spec)}") {
                openTileDialog(spec)
            }
            return
        }
        when (s) {
            "bt", "bluetooth" -> {
                val vmOk = runCatching {
                    val vm = SystemUiRegistry.bluetoothDialogVmRef?.get() ?: return@runCatching false
                    val m = vm.javaClass.methods.firstOrNull { it.name == "showDialog" && it.parameterCount <= 1 }
                        ?: return@runCatching false
                    if (m.parameterCount == 0) m.invoke(vm) else m.invoke(vm, null)
                    lastDialogDebug = "bt->vm.${m.name}"
                    true
                }.getOrDefault(false)
                if (vmOk) return
                if (invokeTileClick(spec, "click")) {
                    lastDialogDebug = "bt->tile.click"
                    return
                }
                lastDialogDebug = "bt->settings"
                collapsePanelsAndLaunch(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            }

            "wifi", "internet", "cell" -> {
                if (openSystemInternetDialog()) return
                if (invokeTileClick("internet", "click") || invokeTileClick("wifi", "click")) {
                    lastDialogDebug = "$spec->tile.click"
                    return
                }
                lastDialogDebug = "$spec->panel.INTERNET_CONNECTIVITY"
                collapsePanelsAndLaunch(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))
            }

            "dnd", "modes" -> {
                if (openSystemModesDialog()) return
                openTileSettings(spec)
            }

            "flashlight", "torch" -> {
                if (config.isIosStyle || config.isOneUiStyle || config.customTorchDialog || !openSystemFlashlightDialog(spec)) {
                    showCustomTorchDialog()
                }
            }

            "quickshare" -> {
                openQuickShare()
            }

            else -> openTileSettings(spec)
        }
    }

    private fun buildSafeArgs(m: java.lang.reflect.Method, firstBoolTrue: Boolean = false): Array<Any?> {
        var boolIndex = 0
        return Array(m.parameterCount) { i ->
            when (m.parameterTypes[i]) {
                Boolean::class.javaPrimitiveType, java.lang.Boolean::class.java -> {
                    val v = firstBoolTrue && boolIndex == 0
                    boolIndex++
                    v
                }
                Int::class.javaPrimitiveType, java.lang.Integer::class.java -> 0
                Long::class.javaPrimitiveType, java.lang.Long::class.java -> 0L
                Float::class.javaPrimitiveType, java.lang.Float::class.java -> 0f
                Double::class.javaPrimitiveType, java.lang.Double::class.java -> 0.0
                Short::class.javaPrimitiveType, java.lang.Short::class.java -> 0.toShort()
                Byte::class.javaPrimitiveType, java.lang.Byte::class.java -> 0.toByte()
                Char::class.javaPrimitiveType, java.lang.Character::class.java -> ' '
                else -> null
            }
        }
    }

    private fun buildInternetCreateArgs(m: java.lang.reflect.Method): Array<Any?> {
        var boolIndex = 0
        return Array(m.parameterCount) { i ->
            when (m.parameterTypes[i]) {
                Boolean::class.javaPrimitiveType, java.lang.Boolean::class.java -> {
                    val v = boolIndex < 3
                    boolIndex++
                    v
                }
                Int::class.javaPrimitiveType, java.lang.Integer::class.java -> 0
                Long::class.javaPrimitiveType, java.lang.Long::class.java -> 0L
                Float::class.javaPrimitiveType, java.lang.Float::class.java -> 0f
                Double::class.javaPrimitiveType, java.lang.Double::class.java -> 0.0
                Short::class.javaPrimitiveType, java.lang.Short::class.java -> 0.toShort()
                Byte::class.javaPrimitiveType, java.lang.Byte::class.java -> 0.toByte()
                Char::class.javaPrimitiveType, java.lang.Character::class.java -> ' '
                else -> null
            }
        }
    }

    private fun tryShowDialogOnObject(target: Any?, label: String): Boolean {
        target ?: return false
        val methods = (target.javaClass.methods + target.javaClass.declaredMethods)
            .distinctBy { "${it.name}:${it.parameterTypes.joinToString { p -> p.name }}" }
        val showCandidates = methods.filter {
            (it.name == "showDialog" || it.name == "show" || it.name == "createAndShow") &&
                it.parameterCount <= 4
        }.sortedBy { it.parameterCount }
        for (m in showCandidates) {
            val ok = runCatching {
                m.isAccessible = true
                m.invoke(target, *buildSafeArgs(m, firstBoolTrue = (m.parameterCount == 1)))
                lastDialogDebug = "$label.${m.name}(x${m.parameterCount})"
                true
            }.getOrDefault(false)
            if (ok) return true
        }
        val createCandidates = methods.filter {
            it.name == "createDialog" && it.parameterCount <= 2
        }.sortedBy { it.parameterCount }
        for (m in createCandidates) {
            val ok = runCatching {
                m.isAccessible = true
                val dlg = m.invoke(target, *buildSafeArgs(m, firstBoolTrue = (m.parameterCount == 1))) as? android.app.Dialog
                    ?: return@runCatching false
                dlg.show()
                lastDialogDebug = "$label.${m.name}().show"
                true
            }.getOrDefault(false)
            if (ok) return true
        }
        return false
    }

    private fun openSystemInternetDialog(): Boolean {
        val mgrOk = runCatching {
            val mgr = SystemUiRegistry.internetDialogMgrRef?.get() ?: return@runCatching false
            val methods = (mgr.javaClass.methods + mgr.javaClass.declaredMethods)
                .distinctBy { "${it.name}:${it.parameterTypes.joinToString { p -> p.name }}" }
                .filter { it.name == "create" && it.parameterCount >= 3 }
                .sortedBy { it.parameterCount }
            for (m in methods) {
                val ok = runCatching {
                    m.isAccessible = true
                    m.invoke(mgr, *buildInternetCreateArgs(m))
                    lastDialogDebug = "inetMgr.create(x${m.parameterCount})"
                    true
                }.getOrDefault(false)
                if (ok) return@runCatching true
            }
            false
        }.getOrDefault(false)
        if (mgrOk) return true

        if (tryShowDialogOnObject(SystemUiRegistry.internetDialogDelegateRef?.get(), "inetDel")) return true
        if (tryShowDialogOnObject(SystemUiRegistry.internetDialogDelegateLegacyRef?.get(), "inetLeg")) return true
        if (tryShowDialogOnObject(SystemUiRegistry.internetDetailsVmRef?.get(), "inetVm")) return true

        val tile = getTile("internet") ?: getTile("wifi")
        if (tile != null) {
            val scanned = runCatching {
                var fCls: Class<*>? = tile.javaClass
                while (fCls != null && fCls != Any::class.java) {
                    for (f in fCls.declaredFields) {
                        val fn = f.name.lowercase()
                        if (fn.contains("dialog") || fn.contains("internetdetails")) {
                            f.isAccessible = true
                            val obj = f.get(tile) ?: continue
                            if (tryShowDialogOnObject(obj, "tile.${f.name}")) return@runCatching true
                            val cm = (obj.javaClass.methods + obj.javaClass.declaredMethods)
                                .firstOrNull { it.name == "create" && it.parameterCount >= 3 }
                            if (cm != null && runCatching { cm.isAccessible = true; cm.invoke(obj, *buildInternetCreateArgs(cm)); true }.getOrDefault(false)) {
                                lastDialogDebug = "tile.${f.name}.create"
                                return@runCatching true
                            }
                        }
                    }
                    fCls = fCls.superclass
                }
                false
            }.getOrDefault(false)
            if (scanned) return true
        }
        return false
    }

    private fun openSystemFlashlightDialog(spec: String): Boolean {
        if (tryShowDialogOnObject(SystemUiRegistry.flashlightDialogDelegateRef?.get(), "flashDel")) return true
        val tile = getTile(spec) ?: getTile("flashlight")
        if (tile != null) {
            val scanned = runCatching {
                var fCls: Class<*>? = tile.javaClass
                while (fCls != null && fCls != Any::class.java) {
                    for (f in fCls.declaredFields) {
                        val fn = f.name.lowercase()
                        if (fn.contains("dialog") || fn.contains("strength")) {
                            f.isAccessible = true
                            val obj = f.get(tile) ?: continue
                            if (tryShowDialogOnObject(obj, "flashTile.${f.name}")) return@runCatching true
                        }
                    }
                    fCls = fCls.superclass
                }
                false
            }.getOrDefault(false)
            if (scanned) return true
        }
        if (invokeTileClick(spec, "secondaryClick")) {
            lastDialogDebug = "flash->secondaryClick"
            return true
        }
        if (invokeTileClick(spec, "longClick")) {
            lastDialogDebug = "flash->longClick"
            return true
        }
        val tileInfo = tile?.let {
            val ms = it.javaClass.declaredMethods.map { m -> m.name }.distinct().take(12).joinToString(",")
            "${it.javaClass.simpleName}[$ms]"
        } ?: "nullTile"
        lastDialogDebug = "flash->none(maxLvl=$torchMaxLevel,$tileInfo)"
        return false
    }

    private fun invokeTileClick(spec: String, methodName: String): Boolean {
        val tile = getTile(spec) ?: return false
        val names = buildList {
            add(methodName)
            val cap = methodName.replaceFirstChar { it.uppercase() }
            add("handle$cap")
        }
        for (name in names) {
            val candidates = (tile.javaClass.methods + tile.javaClass.declaredMethods)
                .distinctBy { "${it.name}:${it.parameterTypes.joinToString { p -> p.name }}" }
                .filter {
                    it.name == name && (it.parameterCount == 0 ||
                        (it.parameterCount == 1 && !it.parameterTypes[0].isPrimitive))
                }
                .sortedBy { it.parameterCount }
            for (m in candidates) {
                val ok = runCatching {
                    m.isAccessible = true
                    if (m.parameterCount == 0) m.invoke(tile) else m.invoke(tile, null)
                    true
                }.getOrDefault(false)
                if (ok) return true
            }
        }
        return false
    }

    fun clickTile(spec: String) {
        val s = spec.lowercase()
        if (isDeviceLocked() && isActionRestrictedOnLockscreen(spec)) {
            runAfterUnlock("use ${com.qsstudio.app.config.BentoItem.friendlyName(spec)}") {
                clickTile(spec)
            }
            return
        }
        if (s == "flashlight" || s == "torch") {
            val targetOn = !isTorchCurrentlyOn()
            val ok = setTorchLevel(if (targetOn) preferredTorchLevel() else 0)
            if (!ok) invokeTileClick(spec, "click")
            return
        }
        if (s == "auto_brightness") {
            toggleAutoBrightness()
            return
        }
        if (s == "quickshare") {
            openQuickShare()
            return
        }

        if (invokeTileClick(spec, "click")) return

        runCatching {
            when (s) {
                "wifi", "internet" -> openTileDialog(spec)
                "bt", "bluetooth" -> openTileDialog(spec)
                "cell" -> openTileDialog(spec)

                "hotspot" -> {
                    val ok = runCatching {
                        val c = SystemUiRegistry.hotspotControllerRef?.get() ?: return@runCatching false
                        val isOn = c.javaClass.methods.firstOrNull { it.name == "isHotspotEnabled" && it.parameterCount == 0 }
                            ?.invoke(c) as? Boolean ?: false
                        val m = c.javaClass.methods.firstOrNull { it.name == "setHotspotEnabled" && it.parameterCount == 1 }
                            ?: return@runCatching false
                        m.invoke(c, !isOn)
                        true
                    }.getOrDefault(false)
                    if (!ok) collapsePanelsAndLaunch(Intent("android.settings.TETHER_SETTINGS"))
                }

                "battery" -> {
                    val ok = runCatching {
                        val c = SystemUiRegistry.batteryControllerRef?.get() ?: return@runCatching false
                        val saver = powerManager?.isPowerSaveMode == true
                        val m = c.javaClass.methods.firstOrNull { it.name == "setPowerSaveMode" && it.parameterCount == 1 }
                            ?: return@runCatching false
                        m.invoke(c, !saver)
                        true
                    }.getOrDefault(false)
                    if (!ok) {
                        val saver = powerManager?.isPowerSaveMode == true
                        Settings.Global.putInt(context.contentResolver, "low_power", if (saver) 0 else 1)
                    }
                }

                "airplane" -> {
                    val on = Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
                    Settings.Global.putInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, if (on) 0 else 1)
                    context.sendBroadcast(Intent(Intent.ACTION_AIRPLANE_MODE_CHANGED).putExtra("state", !on))
                }

                "rotation" -> {
                    val on = Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
                    Settings.System.putInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (on) 0 else 1)
                }

                "dark" -> {
                    val night = (context.resources.configuration.uiMode and
                        android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                        android.content.res.Configuration.UI_MODE_NIGHT_YES
                    Settings.Secure.putInt(context.contentResolver, "ui_night_mode", if (night) 1 else 2)
                }

                "dnd", "modes" -> {
                    val nm = notificationManager ?: return
                    val active = nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
                    nm.setInterruptionFilter(
                        if (active) NotificationManager.INTERRUPTION_FILTER_ALL
                        else NotificationManager.INTERRUPTION_FILTER_PRIORITY
                    )
                }

                "night" -> {
                    val on = Settings.Secure.getInt(context.contentResolver, "night_display_activated", 0) == 1
                    Settings.Secure.putInt(context.contentResolver, "night_display_activated", if (on) 0 else 1)
                }

                "reduce_brightness" -> {
                    val on = Settings.Secure.getInt(context.contentResolver, "reduce_bright_colors_activated", 0) == 1
                    Settings.Secure.putInt(context.contentResolver, "reduce_bright_colors_activated", if (on) 0 else 1)
                }

                "location" -> {
                    val ok = runCatching {
                        val c = SystemUiRegistry.locationControllerRef?.get() ?: return@runCatching false
                        val on = locationManager?.isLocationEnabled == true
                        val m = c.javaClass.methods.firstOrNull { it.name == "setLocationEnabled" && it.parameterCount == 1 }
                            ?: return@runCatching false
                        m.invoke(c, !on)
                        true
                    }.getOrDefault(false)
                    if (!ok) collapsePanelsAndLaunch(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                }

                "cast" -> collapsePanelsAndLaunch(Intent(Settings.ACTION_CAST_SETTINGS))
                "alarm" -> collapsePanelsAndLaunch(Intent("android.intent.action.SHOW_ALARMS"))
                else -> collapsePanelsAndLaunch(Intent(Settings.ACTION_SETTINGS))
            }
        }
    }

    fun longClickTile(spec: String) = openTileSettings(spec)

    /**
     * Direct Settings opener for long-press on ANY tile (1x1 or 2x1/1x2/2x2)
     * and right-side tap on tiles without a popup sheet.
     * Exception: Torch/Flashlight opens the intensity slider popup on long-press.
     */
    fun openTileSettings(spec: String) {
        val logOn = com.qsstudio.app.config.MicroLogger.enabled
        val t0 = if (logOn) SystemClock.elapsedRealtimeNanos() else 0L
        val locked = isDeviceLocked()
        openTileSettingsInternal(spec)
        if (logOn) {
            val durMs = (SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000f
            com.qsstudio.app.config.MicroLogger.log(
                "TILE",
                "LONG_PRESS_SETTINGS spec=$spec locked=$locked dlg=$lastDialogDebug execMs=${String.format(java.util.Locale.US, "%.2f", durMs)}ms"
            )
        }
    }

    private fun resolveFirstAvailableIntent(vararg intents: Intent): Intent? {
        for (i in intents) {
            val ok = runCatching { context.packageManager.resolveActivity(i, 0) != null }.getOrDefault(false)
            if (ok) return i
        }
        return null
    }

    private fun openTileSettingsInternal(spec: String) {
        val s = spec.lowercase()
        if (s == "flashlight" || s == "torch" || s.contains("flashlight") || s.contains("torch")) {
            if (config.isIosStyle || config.isOneUiStyle || config.customTorchDialog || !openSystemFlashlightDialog(spec)) {
                showCustomTorchDialog()
            }
            return
        }
        if (isDeviceLocked()) {
            runAfterUnlock("open ${com.qsstudio.app.config.BentoItem.friendlyName(spec)} settings") {
                openTileSettings(spec)
            }
            return
        }
        if (s == "quickshare" || s.contains("sharing") || s.contains("nearby")) {
            val i = resolveFirstAvailableIntent(
                Intent().setClassName("com.google.android.gms", "com.google.android.gms.nearby.sharing.SettingsActivity"),
                Intent("com.google.android.gms.settings.NEARBY_SHARE_SETTINGS")
            )
            if (i != null) {
                lastDialogDebug = "quickshare->gmsSettings"
                collapsePanelsAndLaunch(i)
                return
            }
            openQuickShare()
            return
        }

        // 1) Primary: invoke Android SystemUI's native tile.longClick() so every system & custom tile
        // opens its exact real Android Settings sub-screen (Extra Dim, Dark Theme, Night Light, Sync, etc.)
        if (invokeTileClick(spec, "longClick")) {
            lastDialogDebug = "$spec->tile.longClick"
            return
        }

        // 2) Fallback: exact Android Settings intents per tile (never dumping straight to root Settings unless unavoidable)
        val intent = when {
            s == "wifi" -> Intent(Settings.ACTION_WIFI_SETTINGS)
            s == "bt" || s == "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            s == "internet" -> Intent(Settings.ACTION_WIRELESS_SETTINGS)
            s == "cell" -> resolveFirstAvailableIntent(
                Intent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS),
                Intent(Settings.ACTION_DATA_ROAMING_SETTINGS)
            ) ?: Intent(Settings.ACTION_WIRELESS_SETTINGS)
            s == "hotspot" -> resolveFirstAvailableIntent(
                Intent("android.settings.TETHER_SETTINGS"),
                Intent(Settings.ACTION_WIRELESS_SETTINGS)
            ) ?: Intent(Settings.ACTION_WIRELESS_SETTINGS)
            s == "airplane" -> Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
            s == "battery" -> resolveFirstAvailableIntent(
                Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS),
                Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
            ) ?: Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
            s == "dnd" || s == "modes" -> resolveFirstAvailableIntent(
                Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS),
                Intent("android.settings.ZEN_MODE_SETTINGS")
            ) ?: Intent(Settings.ACTION_SOUND_SETTINGS)
            s == "location" -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            s == "night" || s == "night_display" -> resolveFirstAvailableIntent(
                Intent("android.settings.NIGHT_DISPLAY_SETTINGS"),
                Intent(Settings.ACTION_DISPLAY_SETTINGS)
            ) ?: Intent(Settings.ACTION_DISPLAY_SETTINGS)
            s == "reduce_brightness" -> resolveFirstAvailableIntent(
                Intent("android.settings.REDUCE_BRIGHT_COLORS_SETTINGS"),
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                Intent(Settings.ACTION_DISPLAY_SETTINGS)
            ) ?: Intent(Settings.ACTION_DISPLAY_SETTINGS)
            s == "dark" -> resolveFirstAvailableIntent(
                Intent("android.settings.DARK_THEME_SETTINGS"),
                Intent(Settings.ACTION_DISPLAY_SETTINGS)
            ) ?: Intent(Settings.ACTION_DISPLAY_SETTINGS)
            s == "auto_brightness" || s == "rotation" -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
            s == "sound" || s.contains("dolby") || s.contains("audioeffect") || s.contains("vqe") ->
                Intent(Settings.ACTION_SOUND_SETTINGS)
            s == "cast" -> Intent(Settings.ACTION_CAST_SETTINGS)
            s == "alarm" -> Intent("android.intent.action.SHOW_ALARMS")
            s == "saver" || s == "datasaver" -> Intent(Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS)
            s == "sync" -> Intent(Settings.ACTION_SYNC_SETTINGS)
            s == "nfc" -> Intent(Settings.ACTION_NFC_SETTINGS)
            s == "cameratoggle" || s == "mictoggle" -> Intent(Settings.ACTION_PRIVACY_SETTINGS)
            s == "screenrecord" -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
            s.startsWith("custom(") -> {
                val inner = spec.removePrefix("custom(").removeSuffix(")")
                val pkg = inner.substringBefore("/")
                val cn = android.content.ComponentName.unflattenFromString(inner)
                val prefsIntent = Intent("android.service.quicksettings.action.QS_TILE_PREFERENCES").apply {
                    setPackage(pkg)
                    if (cn != null) putExtra(Intent.EXTRA_COMPONENT_NAME, cn)
                }
                resolveFirstAvailableIntent(prefsIntent)
                    ?: context.packageManager.getLaunchIntentForPackage(pkg)
                    ?: Intent(Settings.ACTION_SETTINGS)
            }
            else -> Intent(Settings.ACTION_SETTINGS)
        }
        lastDialogDebug = "$spec->intent(${intent.action ?: intent.component?.shortClassName ?: "app"})"
        collapsePanelsAndLaunch(intent)
    }

    // ---- Brightness & Auto-Brightness (perceptual gamma + USER_CURRENT + temp override cleanup) ----

    private fun colorDisplayManager(): Any? =
        runCatching { context.getSystemService("color_display") }.getOrNull()

    private fun readSecureIntForCurrentUser(key: String, defaultVal: Int): Int {
        val forUser = runCatching {
            val m = Settings.Secure::class.java.getMethod(
                "getIntForUser",
                android.content.ContentResolver::class.java,
                String::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            )
            m.invoke(null, context.contentResolver, key, defaultVal, -2) as? Int
        }.getOrNull()
        return forUser ?: runCatching {
            Settings.Secure.getInt(context.contentResolver, key, defaultVal)
        }.getOrDefault(defaultVal)
    }

    private fun writeSecureIntForCurrentUser(key: String, value: Int): Boolean {
        val okUser = runCatching {
            val m = Settings.Secure::class.java.getMethod(
                "putIntForUser",
                android.content.ContentResolver::class.java,
                String::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            )
            m.invoke(null, context.contentResolver, key, value, -2) as? Boolean ?: true
        }.getOrDefault(false)
        if (okUser) return true
        return runCatching {
            Settings.Secure.putInt(context.contentResolver, key, value)
        }.getOrDefault(false)
    }

    private fun isNightDisplayLive(): Boolean {
        val cdm = colorDisplayManager()
        val fromCdm = cdm?.let {
            runCatching {
                it.javaClass.getMethod("isNightDisplayActivated").invoke(it) as? Boolean
            }.getOrNull()
        }
        return fromCdm ?: (readSecureIntForCurrentUser("night_display_activated", 0) == 1)
    }

    private fun isReduceBrightColorsLive(): Boolean {
        val cdm = colorDisplayManager()
        val fromCdm = cdm?.let {
            runCatching {
                it.javaClass.getMethod("isReduceBrightColorsActivated").invoke(it) as? Boolean
            }.getOrNull()
        }
        return fromCdm ?: (readSecureIntForCurrentUser("reduce_bright_colors_activated", 0) == 1)
    }

    private fun isDarkModeLive(): Boolean {
        val uiMgr = context.getSystemService(Context.UI_MODE_SERVICE) as? android.app.UiModeManager
        val fromMgr = uiMgr?.let {
            runCatching {
                when (it.nightMode) {
                    android.app.UiModeManager.MODE_NIGHT_YES -> true
                    android.app.UiModeManager.MODE_NIGHT_NO -> false
                    else -> null
                }
            }.getOrNull()
        }
        return fromMgr ?: ((context.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES)
    }

    private fun isAutoRotateLive(): Boolean {
        val fromCtrl = SystemUiRegistry.rotationControllerRef?.get()?.let { ctrl ->
            runCatching {
                val locked = ctrl.javaClass.methods.firstOrNull {
                    it.name == "isRotationLocked" && it.parameterCount == 0
                }?.invoke(ctrl) as? Boolean
                if (locked != null) !locked else null
            }.getOrNull()
        }
        return fromCtrl ?: (readSystemIntForCurrentUser(Settings.System.ACCELEROMETER_ROTATION, 0) == 1)
    }

    private fun readSystemIntForCurrentUser(key: String, defaultVal: Int): Int {
        val forUser = runCatching {
            val m = Settings.System::class.java.getMethod(
                "getIntForUser",
                android.content.ContentResolver::class.java,
                String::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            )
            m.invoke(null, context.contentResolver, key, defaultVal, -2) as? Int
        }.getOrNull()
        return forUser ?: runCatching {
            Settings.System.getInt(context.contentResolver, key, defaultVal)
        }.getOrDefault(defaultVal)
    }

    private fun writeSystemIntForCurrentUser(key: String, value: Int): Boolean {
        val okUser = runCatching {
            val m = Settings.System::class.java.getMethod(
                "putIntForUser",
                android.content.ContentResolver::class.java,
                String::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            )
            m.invoke(null, context.contentResolver, key, value, -2) as? Boolean ?: true
        }.getOrDefault(false)
        if (okUser) return true
        return runCatching {
            Settings.System.putInt(context.contentResolver, key, value)
        }.getOrDefault(false)
    }

    private fun clearTemporaryBrightnessOverride() {
        val dm = displayManager ?: return
        runCatching {
            dm.javaClass.methods.firstOrNull {
                it.name == "setTemporaryBrightness" && it.parameterCount == 2
            }?.invoke(dm, Display.DEFAULT_DISPLAY, Float.NaN)
        }
        runCatching {
            dm.javaClass.methods.firstOrNull {
                it.name == "setTemporaryAutoBrightnessAdjustment" && it.parameterCount == 1
            }?.invoke(dm, Float.NaN)
        }
    }

    fun getBrightnessProgress(): Float = runCatching {
        val dm = displayManager
        val fromDm = dm?.let {
            runCatching {
                it.javaClass.methods.firstOrNull { m ->
                    m.name == "getBrightness" && m.parameterCount == 1
                }?.invoke(it, Display.DEFAULT_DISPLAY) as? Float
            }.getOrNull()
        }
        if (fromDm != null && !fromDm.isNaN() && fromDm in 0f..1f) {
            return@runCatching fromDm.coerceIn(0.005f, 1f).pow(1f / 2.2f).coerceIn(0f, 1f)
        }
        val raw = readSystemIntForCurrentUser(Settings.System.SCREEN_BRIGHTNESS, 128)
        (raw.coerceIn(1, 255) / 255f).pow(1f / 2.2f).coerceIn(0f, 1f)
    }.getOrDefault(0.5f)

    private var lastBrightnessWriteMs = 0L

    fun setBrightnessProgress(progress: Float, forceWrite: Boolean = false) {
        val linear = progress.coerceIn(0.01f, 1f).pow(2.2f).coerceIn(0.01f, 1f)
        val dm = displayManager
        if (!forceWrite) {
            runCatching {
                dm?.javaClass?.methods?.firstOrNull {
                    it.name == "setTemporaryBrightness" && it.parameterCount == 2
                }?.invoke(dm, Display.DEFAULT_DISPLAY, linear)
            }
        }
        val now = System.currentTimeMillis()
        if (forceWrite || now - lastBrightnessWriteMs >= 45L) {
            lastBrightnessWriteMs = now
            // On final commit, apply persistent brightness and clear the temporary override so
            // Adaptive / Auto-Brightness is never stuck frozen on next toggle!
            if (forceWrite) {
                val appliedDm = runCatching {
                    val m = dm?.javaClass?.methods?.firstOrNull {
                        it.name == "setBrightness" && it.parameterCount == 2
                    } ?: return@runCatching false
                    m.invoke(dm, Display.DEFAULT_DISPLAY, linear)
                    true
                }.getOrDefault(false)
                clearTemporaryBrightnessOverride()
                if (!appliedDm) {
                    val value = (linear * 255f).roundToInt().coerceIn(1, 255)
                    writeSystemIntForCurrentUser(Settings.System.SCREEN_BRIGHTNESS, value)
                }
            } else {
                val value = (linear * 255f).roundToInt().coerceIn(1, 255)
                writeSystemIntForCurrentUser(Settings.System.SCREEN_BRIGHTNESS, value)
            }
        }
    }

    fun toggleAutoBrightness() {
        runCatching {
            val wasAuto = isAutoBrightnessEnabled()
            val next = if (wasAuto) {
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            } else {
                Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
            }
            // Always release any stuck temporary brightness override before switching mode!
            clearTemporaryBrightnessOverride()
            writeSystemIntForCurrentUser(Settings.System.SCREEN_BRIGHTNESS_MODE, next)
            // Verify write took effect; fall back to native auto_brightness tile click if blocked
            if (isAutoBrightnessEnabled() == wasAuto) {
                invokeTileClick("auto_brightness", "click")
            }
            invalidateTileCache("auto_brightness")
            onTileStateChanged?.invoke("auto_brightness")
        }
    }

    fun isAutoBrightnessEnabled(): Boolean =
        readSystemIntForCurrentUser(
            Settings.System.SCREEN_BRIGHTNESS_MODE,
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
        ) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC

    // ---- Media Volume ----

    fun getVolumeProgress(): Float {
        val am = audioManager ?: return 0.5f
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (cur > 0) lastNonZeroVolume = cur
        return (cur.toFloat() / max.toFloat()).coerceIn(0f, 1f)
    }

    fun isVolumeMuted(): Boolean {
        val am = audioManager ?: return false
        return runCatching { am.getStreamVolume(AudioManager.STREAM_MUSIC) <= 0 }.getOrDefault(false)
    }

    fun setVolumeProgress(progress: Float) {
        val am = audioManager ?: return
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val target = (progress.coerceIn(0f, 1f) * max).roundToInt()
        if (target > 0) lastNonZeroVolume = target
        runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0) }
    }

    fun toggleVolumeMute() {
        val am = audioManager ?: return
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val next = if (cur > 0) 0 else lastNonZeroVolume.coerceAtLeast(1)
        runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0) }
        onTileStateChanged?.invoke("volume_mute")
    }

    fun getStreamVolumeProgress(streamType: Int): Float {
        val am = audioManager ?: return 0.5f
        return runCatching {
            val max = am.getStreamMaxVolume(streamType).coerceAtLeast(1)
            val cur = am.getStreamVolume(streamType).coerceIn(0, max)
            (cur.toFloat() / max.toFloat()).coerceIn(0f, 1f)
        }.getOrDefault(0.5f)
    }

    fun setStreamVolumeProgress(streamType: Int, progress: Float) {
        val am = audioManager ?: return
        runCatching {
            val max = am.getStreamMaxVolume(streamType).coerceAtLeast(1)
            val target = (progress.coerceIn(0f, 1f) * max).roundToInt().coerceIn(0, max)
            if (streamType == AudioManager.STREAM_MUSIC && target > 0) {
                lastNonZeroVolume = target
            }
            am.setStreamVolume(streamType, target, 0)
        }
    }

    // ---- Ringer Mode (0=Silent, 1=Vibrate, 2=Ring) ----

    fun getRingerModeIndex(): Int {
        val am = audioManager ?: return 2
        val mode = runCatching {
            val m = am.javaClass.getMethod("getRingerModeInternal")
            m.invoke(am) as? Int
        }.getOrNull() ?: runCatching { am.ringerMode }.getOrDefault(AudioManager.RINGER_MODE_NORMAL)
        return when (mode) {
            AudioManager.RINGER_MODE_SILENT -> 0
            AudioManager.RINGER_MODE_VIBRATE -> 1
            else -> 2
        }
    }

    fun isZenMuted(): Boolean {
        val nm = notificationManager ?: return false
        return runCatching {
            val filter = nm.currentInterruptionFilter
            filter == NotificationManager.INTERRUPTION_FILTER_NONE ||
                filter == NotificationManager.INTERRUPTION_FILTER_ALARMS
        }.getOrDefault(false)
    }

    fun getDndFilter(): Int = runCatching {
        notificationManager?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
    }.getOrDefault(NotificationManager.INTERRUPTION_FILTER_ALL)

    fun setDndFilter(filter: Int) {
        val nm = notificationManager ?: return
        runCatching { nm.setInterruptionFilter(filter) }
        invalidateTileCache("dnd")
        invalidateTileCache("modes")
        onTileStateChanged?.invoke("dnd")
        onTileStateChanged?.invoke("modes")
    }

    fun isMicActiveNow(): Boolean = runCatching {
        audioManager?.activeRecordingConfigurations?.isNotEmpty() == true
    }.getOrDefault(false)

    fun isCameraActiveNow(): Boolean = busyCameras.isNotEmpty()

    fun setRingerModeIndex(index: Int) {
        val am = audioManager ?: return
        val target = when (index.coerceIn(0, 2)) {
            0 -> AudioManager.RINGER_MODE_SILENT
            1 -> AudioManager.RINGER_MODE_VIBRATE
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        // Use hidden SystemUI API setRingerModeInternal() so RINGER_MODE_SILENT
        // mutes the phone cleanly WITHOUT activating Do Not Disturb / Modes!
        val internalOk = runCatching {
            val m = am.javaClass.getMethod("setRingerModeInternal", Int::class.javaPrimitiveType)
            m.invoke(am, target)
            true
        }.getOrDefault(false)
        if (!internalOk) {
            val pubOk = runCatching {
                am.ringerMode = target
                true
            }.getOrDefault(false)
            if (!pubOk && target == AudioManager.RINGER_MODE_SILENT) {
                runCatching { am.ringerMode = AudioManager.RINGER_MODE_VIBRATE }
            }
        }
        invalidateTileCache("sound")
        invalidateTileCache("ringer")
        onTileStateChanged?.invoke("sound")
    }

    fun openForegroundServicesDialog() {
        if (isDeviceLocked()) {
            runAfterUnlock("view Running Services") { openForegroundServicesDialog() }
            return
        }
        runCatching {
            val i = Intent(Settings.ACTION_SETTINGS).apply {
                putExtra(":settings:show_fragment", "com.android.settings.applications.RunningServices")
            }
            collapsePanelsAndLaunch(i)
        }
    }

    // ---- Active Media (MediaData pipeline + MediaSessionManager ALL users) ----

    private var cachedMediaToken: android.media.session.MediaSession.Token? = null
    private var cachedMediaController: MediaController? = null

    private fun controllerForToken(tok: android.media.session.MediaSession.Token): MediaController? {
        if (cachedMediaToken === tok && cachedMediaController != null) return cachedMediaController
        return runCatching {
            MediaController(context, tok).also {
                cachedMediaToken = tok
                cachedMediaController = it
            }
        }.getOrNull()
    }

    fun getActiveMediaController(): MediaController? {
        val capController = SystemUiRegistry.capturedMedia?.token?.let { controllerForToken(it) }
        val capState = capController?.playbackState?.state
        if (capState == PlaybackState.STATE_PLAYING || capState == PlaybackState.STATE_BUFFERING) {
            return capController
        }

        val forAll = runCatching {
            val msm = mediaSessionManager ?: return@runCatching null
            val m = msm.javaClass.methods.firstOrNull {
                it.name == "getActiveSessionsForUser" && it.parameterCount == 2
            } ?: return@runCatching null
            val userAll = UserHandle::class.java.getField("ALL").get(null) as UserHandle
            @Suppress("UNCHECKED_CAST")
            val list = m.invoke(msm, null, userAll) as? List<MediaController> ?: return@runCatching null
            lastMediaDebug = "allUsers=${list.size}"
            list.firstOrNull {
                val st = it.playbackState?.state
                st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING
            } ?: list.firstOrNull()
        }.onFailure {
            lastMediaDebug = "allUsersErr=${it.message}"
        }.getOrNull()
        if (forAll != null && (forAll.playbackState?.state == PlaybackState.STATE_PLAYING ||
                forAll.playbackState?.state == PlaybackState.STATE_BUFFERING ||
                capController == null)
        ) {
            return forAll
        }

        val def = runCatching {
            val sessions = mediaSessionManager?.getActiveSessions(null) ?: return@runCatching null
            lastMediaDebug = "defaultSessions=${sessions.size}"
            sessions.firstOrNull {
                val st = it.playbackState?.state
                st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING
            } ?: sessions.firstOrNull()
        }.onFailure {
            lastMediaDebug = "defaultErr=${it.message}"
        }.getOrNull()
        if (def != null && (def.playbackState?.state == PlaybackState.STATE_PLAYING ||
                def.playbackState?.state == PlaybackState.STATE_BUFFERING ||
                capController == null)
        ) {
            return def
        }

        return capController ?: forAll ?: def
    }

    fun readMediaState(): MediaUiState {
        val c = getActiveMediaController()
        val cap = SystemUiRegistry.capturedMedia

        val pb = c?.playbackState
        val isPlayingLive = when (pb?.state) {
            PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING -> true
            PlaybackState.STATE_PAUSED, PlaybackState.STATE_STOPPED -> false
            else -> cap?.playing ?: false
        }

        val md = c?.metadata
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: cap?.title
        val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: cap?.artist
        val art = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            ?: cap?.art

        val durationMs = md?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
        var positionMs = pb?.position?.coerceAtLeast(0L) ?: 0L
        if (pb != null && isPlayingLive && pb.lastPositionUpdateTime > 0L) {
            val delta = SystemClock.elapsedRealtime() - pb.lastPositionUpdateTime
            if (delta > 0L) {
                positionMs = (positionMs + (delta * pb.playbackSpeed).toLong())
                    .let { if (durationMs > 0L) it.coerceIn(0L, durationMs) else it }
            }
        }

        val pkg = c?.packageName ?: cap?.packageName
        if (!title.isNullOrBlank()) {
            lastMediaDebug = "active=$pkg playing=$isPlayingLive pos=${positionMs / 1000}s/${durationMs / 1000}s"
        }
        return MediaUiState(title, artist, isPlayingLive, art, positionMs, durationMs, pkg)
    }

    fun seekMedia(positionMs: Long) {
        runCatching {
            getActiveMediaController()?.transportControls?.seekTo(positionMs.coerceAtLeast(0L))
        }
    }

    fun mediaPrev() {
        val ok = runCatching {
            val tc = getActiveMediaController()?.transportControls ?: return@runCatching false
            tc.skipToPrevious()
            true
        }.getOrDefault(false)
        if (!ok) dispatchMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS)
    }

    fun mediaNext() {
        val ok = runCatching {
            val tc = getActiveMediaController()?.transportControls ?: return@runCatching false
            tc.skipToNext()
            true
        }.getOrDefault(false)
        if (!ok) dispatchMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_NEXT)
    }

    fun mediaPlayPause() {
        val c = getActiveMediaController()
        if (c != null) {
            val ok = runCatching {
                val state = c.playbackState?.state
                if (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) {
                    c.transportControls.pause()
                } else {
                    c.transportControls.play()
                }
                true
            }.getOrDefault(false)
            if (ok) return
        }
        dispatchMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
    }

    private fun dispatchMediaKey(keyCode: Int) {
        runCatching {
            val am = audioManager ?: return
            val down = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, keyCode)
            val up = android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, keyCode)
            am.dispatchMediaKeyEvent(down)
            am.dispatchMediaKeyEvent(up)
        }
    }

    fun openMediaApp() {
        val c = getActiveMediaController()
        val cap = SystemUiRegistry.capturedMedia
        val pkg = c?.packageName ?: cap?.packageName

        collapsePanelsOnly()

        val pi = cap?.clickIntent ?: c?.sessionActivity
        if (pi != null) {
            val piOk = runCatching {
                val opts = android.app.ActivityOptions.makeBasic()
                if (Build.VERSION.SDK_INT >= 34) {
                    runCatching {
                        opts.javaClass.methods.firstOrNull {
                            it.name == "setPendingIntentBackgroundActivityStartMode" && it.parameterCount == 1
                        }?.invoke(opts, 1)
                    }
                }
                if (Build.VERSION.SDK_INT >= 34) {
                    pi.send(context, 0, null, null, null, null, opts.toBundle())
                } else {
                    pi.send()
                }
                true
            }.getOrDefault(false)
            if (piOk) return
        }

        if (!pkg.isNullOrBlank()) {
            val launch = runCatching { context.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull()
            if (launch != null) {
                launchIntent(launch)
                return
            }
        }

        launchIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC))
    }

    private var cachedStatusBarSvc: Any? = null

    private fun statusBarService(): Any? {
        cachedStatusBarSvc?.let { return it }
        return runCatching {
            val svcMgr = Class.forName("android.os.ServiceManager")
            val binder = svcMgr.getMethod("getService", String::class.java).invoke(null, "statusbar")
            val stub = Class.forName("com.android.internal.statusbar.IStatusBarService\$Stub")
            stub.getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)
                ?.also { cachedStatusBarSvc = it }
        }.getOrNull()
    }

    private fun collapsePanelsOnly() {
        runCatching {
            val svc = statusBarService() ?: return
            svc.javaClass.getMethod("collapsePanels").invoke(svc)
        }
    }

    fun openMediaOutput() {
        runCatching {
            val pkg = SystemUiRegistry.capturedMedia?.packageName
                ?: getActiveMediaController()?.packageName
            val i = Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG").apply {
                setPackage("com.android.systemui")
                if (pkg != null) putExtra("package_name", pkg)
            }
            context.sendBroadcast(i)
        }.onFailure {
            collapsePanelsAndLaunch(Intent(Settings.ACTION_SOUND_SETTINGS))
        }
    }

    fun openSettings() = runAfterUnlock("open Settings") {
        collapsePanelsAndLaunch(Intent(Settings.ACTION_SETTINGS))
    }

    fun openCustomizerApp() = runAfterUnlock("open Axion QS Bento") {
        collapsePanelsOnly()
        runCatching {
            val pm: PackageManager = context.packageManager
            val i = pm.getLaunchIntentForPackage("com.qsstudio.app")
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(i)
            }
        }
    }

    fun openTileEditorApp() = runAfterUnlock("edit Quick Settings") {
        collapsePanelsOnly()
        runCatching {
            val i = Intent().apply {
                setClassName("com.qsstudio.app", "com.qsstudio.app.ui.TileEditorActivity")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            context.startActivity(i)
        }.onFailure {
            openCustomizerApp()
        }
    }

    fun openPowerMenu() {
        val logOn = com.qsstudio.app.config.MicroLogger.enabled
        val t0 = if (logOn) SystemClock.elapsedRealtimeNanos() else 0L
        val ok = openPowerMenuInternal()
        if (logOn) {
            val durMs = (SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000f
            com.qsstudio.app.config.MicroLogger.log(
                "POPUP",
                "POWER_MENU ok=$ok execMs=${String.format(java.util.Locale.US, "%.2f", durMs)}ms"
            )
        }
    }

    private fun openPowerMenuInternal(): Boolean {
        // Keep the QS panel open behind GlobalActions so the power menu floats directly over QS
        // 1) Primary: IWindowManager.showGlobalActions() (native Android power menu)
        val wmOk = runCatching {
            val svcMgr = Class.forName("android.os.ServiceManager")
            val binder = svcMgr.getMethod("getService", String::class.java).invoke(null, "window")
                ?: return@runCatching false
            val stub = Class.forName("android.view.IWindowManager\$Stub")
            val wm = stub.getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)
                ?: return@runCatching false
            wm.javaClass.getMethod("showGlobalActions").invoke(wm)
            true
        }.getOrDefault(false)
        if (wmOk) return true

        // 2) Fallback: WindowManagerGlobal.getWindowManagerService().showGlobalActions()
        val wmgOk = runCatching {
            val wmg = Class.forName("android.view.WindowManagerGlobal")
            val wm = wmg.getMethod("getWindowManagerService").invoke(null) ?: return@runCatching false
            wm.javaClass.getMethod("showGlobalActions").invoke(wm)
            true
        }.getOrDefault(false)
        if (wmgOk) return true

        // 3) Fallback: IStatusBarService.showGlobalActions() / showPowerMenu()
        return runCatching {
            val svc = statusBarService() ?: return@runCatching false
            val m = svc.javaClass.methods.firstOrNull {
                (it.name == "showGlobalActions" || it.name == "showPowerMenu") && it.parameterCount == 0
            } ?: return@runCatching false
            m.invoke(svc)
            true
        }.getOrDefault(false)
    }

    private fun collapsePanelsAndLaunch(intent: Intent) {
        collapsePanelsOnly()
        launchIntent(intent)
    }

    fun launchIntent(intent: Intent) {
        runCatching {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            context.startActivity(intent)
        }
    }
}
