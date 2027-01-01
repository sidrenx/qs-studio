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
 * - Uses live captured QSTileImpl instances for built-in & custom tiles.
 * - Splits pill clicks: icon badge -> direct toggle, remaining pill area -> native popup dialog.
 * - Reads live media from both SystemUI MediaData pipeline and MediaSessionManager.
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

    private var torchEnabled = false
    private var torchCameraId: String? = null
    private var torchCallback: CameraManager.TorchCallback? = null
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
        cachedMediaController = null
        cachedMediaToken = null
        discoveredTiles.clear()
        tileStateCache.clear()
        nativeIconCache.clear()
        discoveredViewModel = null
        onTileStateChanged = null
    }

    private fun getTile(spec: String): Any? {
        SystemUiRegistry.tiles[spec]?.get()?.let { return it }
        discoveredTiles[spec]?.get()?.let { return it }

        val s = spec.lowercase()
        val aliases = when (s) {
            "wifi" -> listOf("internet", "wifi")
            "internet" -> listOf("wifi", "internet")
            "bt", "bluetooth" -> listOf("bt", "bluetooth")
            "saver", "datasaver" -> listOf("saver", "datasaver")
            "controls", "devicecontrols" -> listOf("controls", "devicecontrols")
            "qr", "qr_code_scanner" -> listOf("qr", "qr_code_scanner")
            "dnd", "modes" -> listOf("dnd", "modes")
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
                        if (!enabled) {
                            torchCurrentLevel = 0
                        } else if (torchCurrentLevel <= 0) {
                            torchCurrentLevel = preferredTorchLevel()
                        }
                    }
                }
                override fun onTorchModeUnavailable(cameraId: String) {
                    if (cameraId == torchCameraId) {
                        torchEnabled = false
                        torchCurrentLevel = 0
                    }
                }
                override fun onTorchStrengthLevelChanged(cameraId: String, newStrengthLevel: Int) {
                    if (cameraId == torchCameraId || torchCameraId == null) {
                        torchCurrentLevel = newStrengthLevel
                        if (newStrengthLevel > 0) torchEnabled = true
                    }
                }
            }
            torchCallback = cb
            cm.registerTorchCallback(cb, mainHandler)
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
            val ctrlOk = runCatching {
                val c = SystemUiRegistry.flashlightControllerRef?.get() ?: return@runCatching false
                val m = c.javaClass.methods.firstOrNull { it.name == "setFlashlight" && it.parameterCount == 1 }
                    ?: return@runCatching false
                m.invoke(c, false)
                true
            }.getOrDefault(false)
            val ok = if (!ctrlOk && id != null) {
                runCatching {
                    cameraManager?.setTorchMode(id, false)
                    true
                }.getOrDefault(false)
            } else ctrlOk
            onTileStateChanged?.invoke("flashlight")
            return ok
        }
        // Turning ON or changing strength level
        torchEnabled = true
        torchCurrentLevel = clamped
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

    private fun showCustomTorchDialog() {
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
        if (config.isIosStyle) {
            lastDialogDebug = "flash->iosOverlay(maxLvl=$liveMax,init=$initLvl)"
            com.qsstudio.app.ui.IosTorchOverlay.show(
                context = context,
                maxLevel = liveMax,
                initialLevel = initLvl,
                isCurrentlyOn = { isTorchCurrentlyOn() },
                onSetLevel = { lvl ->
                    setTorchLevel(lvl)
                },
                onSavePreferredPercent = { pct ->
                    sessionTorchPercent = pct.coerceIn(10, 100)
                    config = config.copy(torchIntensityPercent = pct)
                },
                hapticsEnabled = hapticsEnabled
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
            onSetLevel = { lvl ->
                setTorchLevel(lvl)
            },
            onSavePreferredPercent = { pct ->
                sessionTorchPercent = pct.coerceIn(10, 100)
                config = config.copy(torchIntensityPercent = pct)
            },
            hapticsEnabled = hapticsEnabled
        )
    }

    private fun isTorchCurrentlyOn(): Boolean {
        // 1) Live FlashlightControllerImpl.isEnabled() (most authoritative inside SystemUI)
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
        // 2) Live native Flashlight QSTile state (2 == ACTIVE)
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
        // 3) TorchCallback cached state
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

    /** Attempts to launch PixelOS's native Compose QS Edit Mode cleanly on first tap. */
    fun openNativeEditMode(): Boolean {
        val vm = discoveredViewModel ?: return false
        val visited = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
        val queue = ArrayDeque<Pair<Any, Int>>()
        queue.add(vm to 0)
        visited.add(vm)

        while (queue.isNotEmpty() && visited.size < 40) {
            val (cur, depth) = queue.removeFirst()
            if (depth > 3) continue
            // Look for startEditing() / enterEditMode() / setIsEditing(true)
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
        }
    }

    fun readTileState(spec: String, allowCache: Boolean = false): TileUiState {
        if (allowCache) {
            tileStateCache[spec]?.let { return it }
        }
        // 1) Prefer live native QSTile state (gives exact subtitles like "90% battery", SSID, Dolby state!)
        getTile(spec)?.let { tile ->
            val fromNative = runCatching {
                val stateObj = tile.javaClass.methods
                    .firstOrNull { it.name == "getState" && it.parameterCount == 0 }
                    ?.invoke(tile) ?: return@runCatching null
                val rawLabel = runCatching { stateObj.javaClass.getField("label").get(stateObj)?.toString() }.getOrNull()
                val rawSec = runCatching { stateObj.javaClass.getField("secondaryLabel").get(stateObj)?.toString() }.getOrNull()
                val st = runCatching { stateObj.javaClass.getField("state").getInt(stateObj) }.getOrDefault(1)
                if (!rawLabel.isNullOrBlank()) {
                    // When spec is specifically "wifi" backed by SystemUI's combined "internet" tile,
                    // keep the label crisp as "Wi-Fi" and show SSID when connected.
                    val isWifiAlias = spec.equals("wifi", ignoreCase = true)
                    val label = if (isWifiAlias && rawLabel.equals("Internet", ignoreCase = true)) {
                        "Wi-Fi"
                    } else rawLabel
                    val sec = if (isWifiAlias && rawLabel.equals("Internet", ignoreCase = true)) {
                        val enabled = runCatching { wifiManager?.isWifiEnabled == true }.getOrDefault(false)
                        if (enabled) {
                            runCatching {
                                @Suppress("DEPRECATION")
                                val ssid = wifiManager?.connectionInfo?.ssid?.replace("\"", "")
                                if (ssid.isNullOrBlank() || ssid == "<unknown ssid>") "On" else ssid
                            }.getOrDefault("On")
                        } else "Off"
                    } else rawSec.orEmpty()
                    val active = if (isWifiAlias && rawLabel.equals("Internet", ignoreCase = true)) {
                        runCatching { wifiManager?.isWifiEnabled == true }.getOrDefault(st == 2)
                    } else (st == 2)
                    TileUiState(spec, label, sec, active = active, available = (st != 0))
                } else null
            }.getOrNull()
            if (fromNative != null) {
                tileStateCache[spec] = fromNative
                return fromNative
            }
        }

        // 2) Direct system readers fallback (labels match BentoItem.friendlyName)
        val s = spec.lowercase()
        val friendly = com.qsstudio.app.config.BentoItem.friendlyName(spec)
        return when {
            s == "wifi" || s == "internet" -> {
                val enabled = runCatching { wifiManager?.isWifiEnabled == true }.getOrDefault(false)
                val ssid = if (enabled) {
                    runCatching {
                        @Suppress("DEPRECATION")
                        val raw = wifiManager?.connectionInfo?.ssid?.replace("\"", "")
                        if (raw.isNullOrBlank() || raw == "<unknown ssid>") "On" else raw
                    }.getOrDefault("On")
                } else "Off"
                TileUiState(spec, friendly, ssid, active = enabled)
            }
            s == "bt" || s == "bluetooth" -> {
                val adapter: BluetoothAdapter? = runCatching { btManager?.adapter }.getOrNull()
                val on = runCatching { adapter?.isEnabled == true }.getOrDefault(false)
                TileUiState(spec, "Bluetooth", if (on) "On" else "Off", active = on)
            }
            s == "cell" -> {
                val on = runCatching {
                    telephonyManager?.isDataEnabled
                        ?: (Settings.Global.getInt(context.contentResolver, "mobile_data", 0) == 1)
                }.getOrDefault(false)
                val op = runCatching { telephonyManager?.networkOperatorName }.getOrNull().orEmpty()
                TileUiState(spec, "Mobile data", if (on && op.isNotBlank()) op else if (on) "On" else "Off", active = on)
            }
            s == "flashlight" -> {
                val on = isTorchCurrentlyOn()
                TileUiState(spec, "Torch", if (on) "On" else "Off", active = on)
            }
            s == "airplane" -> {
                val on = runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1 }.getOrDefault(false)
                TileUiState(spec, "Aeroplane mode", if (on) "On" else "Off", active = on)
            }
            s == "rotation" -> {
                val auto = runCatching { Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1 }.getOrDefault(false)
                TileUiState(spec, "Auto-rotate", if (auto) "On" else "Off", active = auto)
            }
            s == "dark" -> {
                val night = (context.resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                    android.content.res.Configuration.UI_MODE_NIGHT_YES
                TileUiState(spec, "Dark theme", if (night) "On" else "Off", active = night)
            }
            s == "dnd" || s == "modes" -> {
                val filter = runCatching { notificationManager?.currentInterruptionFilter }.getOrDefault(NotificationManager.INTERRUPTION_FILTER_ALL)
                TileUiState(spec, "Modes / DND", if (filter != NotificationManager.INTERRUPTION_FILTER_ALL) "On" else "Off", active = filter != NotificationManager.INTERRUPTION_FILTER_ALL)
            }
            s == "location" -> {
                val on = runCatching { locationManager?.isLocationEnabled == true }.getOrDefault(false)
                TileUiState(spec, "Location", if (on) "On" else "Off", active = on)
            }
            s == "battery" -> {
                val saver = runCatching { powerManager?.isPowerSaveMode == true }.getOrDefault(false)
                TileUiState(spec, "Battery saver", if (saver) "On" else "Off", active = saver)
            }
            s == "auto_brightness" -> {
                val auto = runCatching {
                    Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) ==
                        Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                }.getOrDefault(false)
                TileUiState(spec, "Auto brightness", if (auto) "On" else "Off", active = auto)
            }
            s == "night" -> {
                val on = runCatching { Settings.Secure.getInt(context.contentResolver, "night_display_activated", 0) == 1 }.getOrDefault(false)
                TileUiState(spec, "Night light", if (on) "On" else "Off", active = on)
            }
            s == "reduce_brightness" -> {
                val on = runCatching { Settings.Secure.getInt(context.contentResolver, "reduce_bright_colors_activated", 0) == 1 }.getOrDefault(false)
                TileUiState(spec, "Extra dim", if (on) "On" else "Off", active = on)
            }
            s == "hotspot" -> TileUiState(spec, "Hotspot", "", active = false)
            s == "screenrecord" -> TileUiState(spec, "Screen record", "", active = false)
            s == "cast" -> TileUiState(spec, "Cast", "", active = false)
            s == "alarm" -> TileUiState(spec, "Alarm", "", active = false)
            s == "cameratoggle" -> TileUiState(spec, "Camera access", "", active = true)
            s == "mictoggle" -> TileUiState(spec, "Mic access", "", active = true)
            else -> TileUiState(spec, friendly, "", active = false)
        }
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
            s == "screenrecord" || s == "cast" || s.startsWith("custom(")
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
     * Direct ON/OFF toggle triggered when tapping the circular icon badge on 2x1 pills.
     */
    fun toggleTileDirect(spec: String) {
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
                    if (!adOk) invokeTileClick(spec, "click")
                }
            }
            "cell" -> {
                val toggled = runCatching {
                    val on = Settings.Global.getInt(context.contentResolver, "mobile_data", 0) == 1
                    val tm = telephonyManager ?: return@runCatching false
                    val m = tm.javaClass.methods.firstOrNull {
                        it.name == "setDataEnabled" && it.parameterCount == 1
                    } ?: return@runCatching false
                    m.invoke(tm, !on)
                    true
                }.getOrDefault(false)
                if (!toggled) invokeTileClick(spec, "click")
            }
            else -> clickTile(spec)
        }
    }

    /**
     * Opens the native popup dialog sheet (Bluetooth devices / dedicated Wi-Fi panel / Internet panel)
     * when tapping the remaining text/body area of 2x1 connectivity pills.
     */
    fun openTileDialog(spec: String) {
        val s = spec.lowercase()
        if (isDeviceLocked() && s != "flashlight" && s != "torch") {
            runAfterUnlock("open ${com.qsstudio.app.config.BentoItem.friendlyName(spec)}") {
                openTileDialog(spec)
            }
            return
        }
        when (s) {
            "bt", "bluetooth" -> {
                // 1) Try native BluetoothTileDialogViewModel.showDialog(Expandable?)
                val vmOk = runCatching {
                    val vm = SystemUiRegistry.bluetoothDialogVmRef?.get() ?: return@runCatching false
                    val m = vm.javaClass.methods.firstOrNull { it.name == "showDialog" && it.parameterCount <= 1 }
                        ?: return@runCatching false
                    if (m.parameterCount == 0) m.invoke(vm) else m.invoke(vm, null)
                    lastDialogDebug = "bt->vm.${m.name}"
                    true
                }.getOrDefault(false)
                if (vmOk) return

                // 2) Try live Bluetooth QSTile click (on PixelOS 17 Compose QS, BT tile click opens the dialog!)
                if (invokeTileClick(spec, "click")) {
                    lastDialogDebug = "bt->tile.click"
                    return
                }
                lastDialogDebug = "bt->settings"
                collapsePanelsAndLaunch(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            }

            "wifi", "internet", "cell" -> {
                // Always open full native Internet popup (includes BOTH Mobile Data + Wi-Fi!)
                if (openSystemInternetDialog()) return
                if (invokeTileClick("internet", "click") || invokeTileClick("wifi", "click")) {
                    lastDialogDebug = "$spec->tile.click"
                    return
                }
                lastDialogDebug = "$spec->panel.INTERNET_CONNECTIVITY"
                collapsePanelsAndLaunch(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))
            }

            "flashlight", "torch" -> {
                if (config.isIosStyle || config.customTorchDialog || !openSystemFlashlightDialog(spec)) {
                    showCustomTorchDialog()
                }
            }

            else -> clickTile(spec)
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

    /**
     * InternetDialogManager.create(aboveStatusBar, canConfigMobileData, canConfigWifi, ...)
     * wants the first 3 booleans TRUE and any trailing optional flags FALSE.
     */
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
        // Try showDialog / show / open methods first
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
        // Fallback: createDialog(...).show()
        val createCandidates = methods.filter {
            it.name == "createDialog" && it.parameterCount <= 2
        }.sortedBy { it.parameterCount }
        for (m in createCandidates) {
            val ok = runCatching {
                m.isAccessible = true
                val dlg = m.invoke(target, *buildSafeArgs(m, firstBoolTrue = (m.parameterCount == 1))) as? android.app.Dialog ?: return@runCatching false
                dlg.show()
                lastDialogDebug = "$label.${m.name}().show"
                true
            }.getOrDefault(false)
            if (ok) return true
        }
        return false
    }

    private fun openSystemInternetDialog(): Boolean {
        // 1) Captured InternetDialogManager.create(aboveStatusBar, canConfigMobileData=true, canConfigWifi=true, ...)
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

        // 2) Captured InternetDialogDelegate / Legacy / DetailsViewModel
        if (tryShowDialogOnObject(SystemUiRegistry.internetDialogDelegateRef?.get(), "inetDel")) return true
        if (tryShowDialogOnObject(SystemUiRegistry.internetDialogDelegateLegacyRef?.get(), "inetLeg")) return true
        if (tryShowDialogOnObject(SystemUiRegistry.internetDetailsVmRef?.get(), "inetVm")) return true

        // 3) Scan live "internet" / "wifi" tile fields for embedded dialog manager/delegate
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
        // 1) Captured FlashlightDialogDelegate / ViewModel (Android 16/17 native strength dialog)
        if (tryShowDialogOnObject(SystemUiRegistry.flashlightDialogDelegateRef?.get(), "flashDel")) return true

        // 2) Scan live Flashlight tile fields for any embedded dialog delegate / strength dialog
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

        // 3) Native QSTile secondaryClick / longClick (PixelOS 17 opens real flashlight strength dialog)
        if (invokeTileClick(spec, "secondaryClick")) {
            lastDialogDebug = "flash->secondaryClick"
            return true
        }
        if (invokeTileClick(spec, "longClick")) {
            lastDialogDebug = "flash->longClick"
            return true
        }
        // Record available methods/fields for Diagnostics if native dialog wasn't found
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
        // Flashlight: deterministic direct ON <-> OFF toggle respecting preferred intensity level
        if (s == "flashlight" || s == "torch") {
            val targetOn = !isTorchCurrentlyOn()
            val ok = setTorchLevel(if (targetOn) preferredTorchLevel() else 0)
            if (!ok) invokeTileClick(spec, "click")
            return
        }

        // 1) Always try native live QSTileImpl first (fixes Dolby, Spatial, NetworkSwitcher, Record, Camera, Mic, etc.!)
        if (invokeTileClick(spec, "click")) return

        // 2) Native controller fallbacks if tile isn't registered yet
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

                "auto_brightness" -> toggleAutoBrightness()
                "cast" -> collapsePanelsAndLaunch(Intent(Settings.ACTION_CAST_SETTINGS))
                "alarm" -> collapsePanelsAndLaunch(Intent("android.intent.action.SHOW_ALARMS"))
                else -> collapsePanelsAndLaunch(Intent(Settings.ACTION_SETTINGS))
            }
        }
    }

    fun longClickTile(spec: String) {
        val s = spec.lowercase()
        // For Wi-Fi & Bluetooth, open the dedicated popup panel/sheet cleanly first on long press too
        if (s == "wifi") {
            openTileDialog("wifi")
            return
        }
        if (s == "bt" || s == "bluetooth") {
            openTileDialog("bt")
            return
        }
        if (s == "flashlight" || s == "torch" || s.contains("flashlight") || s.contains("torch")) {
            if (config.isIosStyle || config.customTorchDialog || !openSystemFlashlightDialog(spec)) {
                showCustomTorchDialog()
            }
            return
        }
        // Try native QSTile longClick (opens built-in popup dialogs like Modes, custom tile prefs!)
        if (invokeTileClick(spec, "longClick")) return

        val intent = when {
            s == "internet" || s == "cell" -> Intent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS)
            s == "hotspot" -> Intent("android.settings.TETHER_SETTINGS")
            s == "airplane" -> Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
            s == "battery" -> Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
            s == "dnd" || s == "modes" -> Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS)
            s == "location" -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            s == "dark" || s == "night" || s == "auto_brightness" || s == "reduce_brightness" || s == "rotation" ->
                Intent(Settings.ACTION_DISPLAY_SETTINGS)
            s == "sound" || s.contains("dolby") || s.contains("audioeffect") || s.contains("vqe") ->
                Intent(Settings.ACTION_SOUND_SETTINGS)
            s == "cast" -> Intent(Settings.ACTION_CAST_SETTINGS)
            s == "alarm" -> Intent("android.intent.action.SHOW_ALARMS")
            s == "saver" || s == "datasaver" -> Intent(Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS)
            s == "sync" -> Intent(Settings.ACTION_SYNC_SETTINGS)
            s == "cameratoggle" || s == "mictoggle" -> Intent(Settings.ACTION_PRIVACY_SETTINGS)
            s == "flashlight" || s == "torch" -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
            s == "screenrecord" -> Intent(Settings.ACTION_SETTINGS)
            s.contains("sharing") || s.contains("nearby") -> Intent(Settings.ACTION_SETTINGS)
            s.startsWith("custom(") -> {
                val pkg = s.removePrefix("custom(").substringBefore("/")
                context.packageManager.getLaunchIntentForPackage(pkg) ?: Intent(Settings.ACTION_SETTINGS)
            }
            else -> Intent(Settings.ACTION_SETTINGS)
        }
        collapsePanelsAndLaunch(intent)
    }

    // ---- Brightness (perceptual gamma curve) ----

    fun getBrightnessProgress(): Float = runCatching {
        val raw = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        (raw.coerceIn(1, 255) / 255f).pow(1f / 2.2f).coerceIn(0f, 1f)
    }.getOrDefault(0.5f)

    private var lastBrightnessWriteMs = 0L

    fun setBrightnessProgress(progress: Float, forceWrite: Boolean = false) {
        val linear = progress.coerceIn(0.01f, 1f).pow(2.2f).coerceIn(0.01f, 1f)
        runCatching {
            val dm = displayManager ?: return@runCatching
            dm.javaClass.methods.firstOrNull {
                it.name == "setTemporaryBrightness" && it.parameterCount == 2
            }?.invoke(dm, Display.DEFAULT_DISPLAY, linear)
        }
        val now = System.currentTimeMillis()
        if (forceWrite || now - lastBrightnessWriteMs >= 45L) {
            lastBrightnessWriteMs = now
            runCatching {
                val value = (linear * 255f).roundToInt().coerceIn(1, 255)
                Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
            }
        }
    }

    fun toggleAutoBrightness() {
        runCatching {
            val cur = Settings.System.getInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            val next = if (cur == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            else
                Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, next)
        }
    }

    fun isAutoBrightnessEnabled(): Boolean = runCatching {
        Settings.System.getInt(
            context.contentResolver,
            Settings.System.SCREEN_BRIGHTNESS_MODE,
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
        ) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
    }.getOrDefault(false)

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
    }

    // ---- Ringer Mode (AxionOS 2.8 3-way slider: 0=Silent, 1=Vibrate, 2=Ring) ----

    fun getRingerModeIndex(): Int {
        val am = audioManager ?: return 2
        return runCatching {
            when (am.ringerMode) {
                AudioManager.RINGER_MODE_SILENT -> 0
                AudioManager.RINGER_MODE_VIBRATE -> 1
                else -> 2
            }
        }.getOrDefault(2)
    }

    fun isZenMuted(): Boolean {
        val nm = notificationManager ?: return false
        return runCatching {
            val filter = nm.currentInterruptionFilter
            filter == NotificationManager.INTERRUPTION_FILTER_NONE ||
                filter == NotificationManager.INTERRUPTION_FILTER_ALARMS
        }.getOrDefault(false)
    }

    fun setRingerModeIndex(index: Int) {
        val am = audioManager ?: return
        val target = when (index.coerceIn(0, 2)) {
            0 -> AudioManager.RINGER_MODE_SILENT
            1 -> AudioManager.RINGER_MODE_VIBRATE
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        val ok = runCatching {
            am.ringerMode = target
            true
        }.getOrDefault(false)
        if (!ok && target == AudioManager.RINGER_MODE_SILENT) {
            runCatching { am.ringerMode = AudioManager.RINGER_MODE_VIBRATE }
        }
    }

    fun openForegroundServicesDialog() {
        if (isDeviceLocked()) {
            runAfterUnlock("view Running Services") { openForegroundServicesDialog() }
            return
        }
        // Fallback opens Running Services / App Info cleanly across ROMs if FgsManager is uncaptured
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
        // 1) Token captured directly from SystemUI MediaDataManager (return immediately if actively playing)
        val capController = SystemUiRegistry.capturedMedia?.token?.let { controllerForToken(it) }
        val capState = capController?.playbackState?.state
        if (capState == PlaybackState.STATE_PLAYING || capState == PlaybackState.STATE_BUFFERING) {
            return capController
        }

        // 2) Check live sessions across all users so a newer playing app always beats a stale paused token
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

        // 3) Standard getActiveSessions(null)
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
            val delta = android.os.SystemClock.elapsedRealtime() - pb.lastPositionUpdateTime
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

        // 1) Try PendingIntent from MediaData / MediaSession with BAL allowed (Android 14–17)
        val pi = cap?.clickIntent ?: c?.sessionActivity
        if (pi != null) {
            val piOk = runCatching {
                val opts = android.app.ActivityOptions.makeBasic()
                if (Build.VERSION.SDK_INT >= 34) {
                    runCatching {
                        opts.javaClass.methods.firstOrNull {
                            it.name == "setPendingIntentBackgroundActivityStartMode" && it.parameterCount == 1
                        }?.invoke(opts, 1) // MODE_BACKGROUND_ACTIVITY_START_ALLOWED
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

        // 2) Direct launch intent for the exact playing package (YouTube, YT Music, Spotify, etc.)
        if (!pkg.isNullOrBlank()) {
            val launch = runCatching { context.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull()
            if (launch != null) {
                launchIntent(launch)
                return
            }
        }

        // 3) Generic music app fallback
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
        runCatching {
            val svc = statusBarService() ?: return
            svc.javaClass.getMethod("showPowerMenu").invoke(svc)
        }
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
