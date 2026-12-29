package com.axionqs.bento.hook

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
    val art: android.graphics.Bitmap? = null
)

/**
 * Real SystemUI hardware/controller adapter.
 * - Uses native privileged SystemUI APIs for core toggles, brightness, volume, and media.
 * - Also discovers native QSTile / QSFragmentComposeViewModel objects reflectively so
 *   custom tiles and native Compose Edit Mode can be invoked directly.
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

    private var torchEnabled = false
    private var torchCameraId: String? = null
    private var lastNonZeroVolume = 5

    // Discovered native SystemUI objects (best-effort reflection for Android 17 QSFragmentCompose)
    private val nativeTiles = HashMap<String, Any>()
    private var discoveredViewModel: Any? = null
    var diagnosticSummary: String = "Scanning..."
        private set

    init {
        initTorch()
        discoverSystemUiGraph()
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
                    break
                }
            }
            cm.registerTorchCallback(object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                    if (cameraId == torchCameraId) torchEnabled = enabled
                }
            }, null)
        }
    }

    fun discoverSystemUiGraph() {
        val report = StringBuilder()
        report.append("Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n")
        report.append("Fragment: ${fragment.javaClass.name}\n")

        runCatching {
            val visited = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
            val queue = ArrayDeque<Pair<Any, Int>>()
            queue.add(fragment to 0)
            visited.add(fragment)

            val interestingFields = mutableListOf<String>()

            while (queue.isNotEmpty() && visited.size < 180) {
                val (obj, depth) = queue.removeFirst()
                if (depth > 3) continue
                val cls = obj.javaClass

                for (field in cls.declaredFields) {
                    if (Modifier.isStatic(field.modifiers)) continue
                    val fname = field.name
                    val ftype = field.type.simpleName
                    if (depth == 0 || fname.contains("tile", true) || fname.contains("viewModel", true) ||
                        fname.contains("edit", true) || fname.contains("qsHost", true) ||
                        fname.contains("brightness", true) || fname.contains("media", true) ||
                        fname.contains("interactor", true)
                    ) {
                        interestingFields.add("d$depth:${cls.simpleName}.$fname:$ftype")
                    }

                    val value = runCatching {
                        field.isAccessible = true
                        field.get(obj)
                    }.getOrNull() ?: continue

                    val vName = value.javaClass.name
                    if (vName.contains("QSFragmentComposeViewModel") && discoveredViewModel == null) {
                        discoveredViewModel = value
                    }

                    // Capture QSTile-like instances by spec
                    if (vName.contains("QSTile") || vName.contains("TileImpl")) {
                        val spec = runCatching {
                            val m = value.javaClass.methods.firstOrNull { it.name == "getTileSpec" && it.parameterCount == 0 }
                            m?.invoke(value)?.toString()
                        }.getOrNull()
                        if (!spec.isNullOrBlank()) {
                            nativeTiles[spec] = value
                        }
                    }

                    // Traverse maps/collections of tiles safely
                    if (value is Collection<*>) {
                        if (value.size in 1..60) {
                            value.forEach { item ->
                                if (item != null && item.javaClass.name.startsWith("com.android.systemui") && visited.add(item)) {
                                    queue.add(item to (depth + 1))
                                }
                            }
                        }
                        continue
                    }

                    if (value is Map<*, *>) {
                        if (value.size in 1..60) {
                            value.values.forEach { item ->
                                if (item != null && item.javaClass.name.startsWith("com.android.systemui") && visited.add(item)) {
                                    queue.add(item to (depth + 1))
                                }
                            }
                        }
                        continue
                    }

                    if (vName.startsWith("com.android.systemui.qs.") && visited.add(value)) {
                        queue.add(value to (depth + 1))
                    }
                }
            }

            report.append("ViewModel found: ${discoveredViewModel != null}\n")
            report.append("Native tiles bound: ${nativeTiles.size}\n")
            if (nativeTiles.isNotEmpty()) {
                report.append("Specs: ${nativeTiles.keys.take(20).joinToString(",")}\n")
            }
            report.append("Fields:\n")
            interestingFields.take(18).forEach { report.append("  • $it\n") }
        }.onFailure {
            report.append("Scan error: ${it.message}\n")
        }

        diagnosticSummary = report.toString().trim()
        XposedBridge.log("[AxionQsBento] $diagnosticSummary")
    }

    /** Attempts to launch PixelOS's native Compose QS Edit Mode. */
    fun openNativeEditMode(): Boolean {
        val vm = discoveredViewModel
        if (vm != null) {
            val invoked = runCatching {
                val editMethod = vm.javaClass.methods.firstOrNull {
                    it.name.contains("edit", true) && it.parameterCount == 0
                }
                if (editMethod != null) {
                    editMethod.invoke(vm)
                    true
                } else false
            }.getOrDefault(false)
            if (invoked) return true

            // Try common nested containerViewModel -> editModeViewModel -> startEditing()
            val nested = runCatching {
                val f = vm.javaClass.declaredFields.firstOrNull {
                    it.name.contains("editMode", true)
                }?.apply { isAccessible = true }?.get(vm)
                val m = f?.javaClass?.methods?.firstOrNull {
                    it.name == "startEditing" && it.parameterCount == 0
                }
                if (m != null) {
                    m.invoke(f)
                    true
                } else false
            }.getOrDefault(false)
            if (nested) return true
        }
        return false
    }

    fun getTileOrderFromSystem(fallbackOrder: String): List<String> {
        val raw = runCatching {
            Settings.Secure.getString(context.contentResolver, "sysui_qs_tiles")
        }.getOrNull()
        val source = if (!raw.isNullOrBlank()) raw else fallbackOrder
        return source.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    fun readTileState(spec: String): TileUiState {
        // First try native bound QSTile if available
        nativeTiles[spec]?.let { tile ->
            val fromNative = runCatching {
                val stateObj = tile.javaClass.methods
                    .firstOrNull { it.name == "getState" && it.parameterCount == 0 }
                    ?.invoke(tile) ?: return@runCatching null
                val label = runCatching { stateObj.javaClass.getField("label").get(stateObj)?.toString() }.getOrNull()
                val sec = runCatching { stateObj.javaClass.getField("secondaryLabel").get(stateObj)?.toString() }.getOrNull()
                val st = runCatching { stateObj.javaClass.getField("state").getInt(stateObj) }.getOrDefault(1)
                if (!label.isNullOrBlank()) {
                    TileUiState(spec, label, sec ?: "", active = (st == 2), available = (st != 0))
                } else null
            }.getOrNull()
            if (fromNative != null) return fromNative
        }

        // Direct system readers (100% real state)
        val s = spec.lowercase()
        return when {
            s == "wifi" || s == "internet" -> {
                val enabled = runCatching { wifiManager?.isWifiEnabled == true }.getOrDefault(false)
                val ssid = if (enabled) {
                    runCatching {
                        val info = wifiManager?.connectionInfo
                        val raw = info?.ssid?.replace("\"", "")
                        if (raw.isNullOrBlank() || raw == "<unknown ssid>") "Connected" else raw
                    }.getOrDefault("On")
                } else "Off"
                TileUiState(spec, "Wi-Fi", ssid, active = enabled)
            }

            s == "bt" || s == "bluetooth" -> {
                val adapter: BluetoothAdapter? = runCatching { btManager?.adapter }.getOrNull()
                val on = runCatching { adapter?.isEnabled == true }.getOrDefault(false)
                TileUiState(spec, "Bluetooth", if (on) "On" else "Off", active = on)
            }

            s == "cell" -> {
                val on = runCatching {
                    Settings.Global.getInt(context.contentResolver, "mobile_data", 0) == 1
                }.getOrDefault(false)
                val op = runCatching { telephonyManager?.networkOperatorName }.getOrNull().orEmpty()
                TileUiState(spec, "Mobile data", if (on && op.isNotBlank()) op else if (on) "On" else "Off", active = on)
            }

            s == "flashlight" -> TileUiState(spec, "Flashlight", if (torchEnabled) "On" else "Off", active = torchEnabled)

            s == "airplane" -> {
                val on = runCatching {
                    Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
                }.getOrDefault(false)
                TileUiState(spec, "Airplane", if (on) "On" else "Off", active = on)
            }

            s == "rotation" -> {
                val auto = runCatching {
                    Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
                }.getOrDefault(false)
                TileUiState(spec, "Auto-rotate", if (auto) "On" else "Off", active = auto)
            }

            s == "dark" -> {
                val night = (context.resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                    android.content.res.Configuration.UI_MODE_NIGHT_YES
                TileUiState(spec, "Dark mode", if (night) "On" else "Off", active = night)
            }

            s == "dnd" -> {
                val filter = runCatching { notificationManager?.currentInterruptionFilter }.getOrDefault(NotificationManager.INTERRUPTION_FILTER_ALL)
                val active = filter != NotificationManager.INTERRUPTION_FILTER_ALL
                TileUiState(spec, "DND", if (active) "On" else "Off", active = active)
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
                    Settings.System.getInt(
                        context.contentResolver,
                        Settings.System.SCREEN_BRIGHTNESS_MODE,
                        Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                    ) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                }.getOrDefault(false)
                TileUiState(spec, "Auto bright", if (auto) "On" else "Off", active = auto)
            }

            s == "hotspot" -> TileUiState(spec, "Hotspot", "Tap", active = false)
            s == "screenrecord" -> TileUiState(spec, "Record", "", active = false)
            s == "night" -> {
                val on = runCatching {
                    Settings.Secure.getInt(context.contentResolver, "night_display_activated", 0) == 1
                }.getOrDefault(false)
                TileUiState(spec, "Night light", if (on) "On" else "Off", active = on)
            }
            s == "reduce_brightness" -> {
                val on = runCatching {
                    Settings.Secure.getInt(context.contentResolver, "reduce_bright_colors_activated", 0) == 1
                }.getOrDefault(false)
                TileUiState(spec, "Extra dim", if (on) "On" else "Off", active = on)
            }
            s == "cast" -> TileUiState(spec, "Cast", "", active = false)
            s == "alarm" -> TileUiState(spec, "Alarm", "", active = false)
            s == "cameratoggle" -> TileUiState(spec, "Camera", "", active = true)
            s == "mictoggle" -> TileUiState(spec, "Mic", "", active = true)
            s.startsWith("custom(") -> {
                val shortName = s.substringAfterLast(".").removeSuffix(")").replace("TileService", "").ifBlank { "Tile" }
                TileUiState(spec, shortName, "", active = false)
            }
            else -> TileUiState(spec, spec.replaceFirstChar { it.uppercase() }, "", active = false)
        }
    }

    fun clickTile(spec: String) {
        // 1) Try native bound QSTile.click()
        nativeTiles[spec]?.let { tile ->
            val clicked = runCatching {
                val m = tile.javaClass.methods.firstOrNull {
                    it.name == "click" && (it.parameterCount == 0 || it.parameterCount == 1)
                }
                when (m?.parameterCount) {
                    0 -> { m.invoke(tile); true }
                    1 -> { m.invoke(tile, null); true }
                    else -> false
                }
            }.getOrDefault(false)
            if (clicked) return
        }

        // 2) Direct system toggles / settings fallbacks
        runCatching {
            when (spec.lowercase()) {
                "wifi", "internet" -> {
                    val on = wifiManager?.isWifiEnabled == true
                    val toggled = runCatching {
                        @Suppress("DEPRECATION")
                        wifiManager?.setWifiEnabled(!on) ?: false
                    }.getOrDefault(false)
                    if (!toggled) launchIntent(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))
                }

                "bt", "bluetooth" -> {
                    val adapter = btManager?.adapter
                    val on = adapter?.isEnabled == true
                    val toggled = runCatching {
                        @Suppress("DEPRECATION")
                        if (on) adapter?.disable() ?: false else adapter?.enable() ?: false
                    }.getOrDefault(false)
                    if (!toggled) launchIntent(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                }

                "cell" -> launchIntent(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))
                "hotspot" -> launchIntent(Intent("android.settings.TETHER_SETTINGS"))

                "flashlight" -> {
                    val id = torchCameraId ?: return
                    cameraManager?.setTorchMode(id, !torchEnabled)
                    torchEnabled = !torchEnabled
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

                "dnd" -> {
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

                "auto_brightness" -> toggleAutoBrightness()
                "location" -> launchIntent(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                "battery" -> launchIntent(Intent(Intent.ACTION_POWER_USAGE_SUMMARY))
                "cast" -> launchIntent(Intent(Settings.ACTION_CAST_SETTINGS))
                "alarm" -> launchIntent(Intent("android.intent.action.SHOW_ALARMS"))
                else -> launchIntent(Intent(Settings.ACTION_SETTINGS))
            }
        }
    }

    fun longClickTile(spec: String) {
        nativeTiles[spec]?.let { tile ->
            val ok = runCatching {
                val m = tile.javaClass.methods.firstOrNull {
                    it.name == "longClick" && (it.parameterCount == 0 || it.parameterCount == 1)
                }
                when (m?.parameterCount) {
                    0 -> { m.invoke(tile); true }
                    1 -> { m.invoke(tile, null); true }
                    else -> false
                }
            }.getOrDefault(false)
            if (ok) return
        }

        val intent = when (spec.lowercase()) {
            "wifi", "internet" -> Intent(Settings.ACTION_WIFI_SETTINGS)
            "bt", "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            "cell" -> Intent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS)
            "location" -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            "battery" -> Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
            "dnd" -> Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS)
            "dark", "night", "auto_brightness", "reduce_brightness" -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
            "hotspot" -> Intent("android.settings.TETHER_SETTINGS")
            "cast" -> Intent(Settings.ACTION_CAST_SETTINGS)
            else -> Intent(Settings.ACTION_SETTINGS)
        }
        launchIntent(intent)
    }

    // ---- Brightness (perceptual gamma curve) ----

    fun getBrightnessProgress(): Float {
        return runCatching {
            val raw = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            val linear = (raw.coerceIn(1, 255) / 255f)
            linear.pow(1f / 2.2f).coerceIn(0f, 1f)
        }.getOrDefault(0.5f)
    }

    fun setBrightnessProgress(progress: Float) {
        val p = progress.coerceIn(0.01f, 1f)
        val linear = p.pow(2.2f).coerceIn(0.01f, 1f)
        runCatching {
            // Smooth temporary display brightness via DisplayManager if accessible
            val dm = displayManager
            if (dm != null) {
                val m = dm.javaClass.methods.firstOrNull {
                    it.name == "setTemporaryBrightness" && it.parameterCount == 2
                }
                m?.invoke(dm, Display.DEFAULT_DISPLAY, linear)
            }
        }
        runCatching {
            val value = (linear * 255f).roundToInt().coerceIn(1, 255)
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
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

    // ---- Media Volume ----

    fun getVolumeProgress(): Float {
        val am = audioManager ?: return 0.5f
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (cur > 0) lastNonZeroVolume = cur
        return (cur.toFloat() / max.toFloat()).coerceIn(0f, 1f)
    }

    fun setVolumeProgress(progress: Float) {
        val am = audioManager ?: return
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val target = (progress.coerceIn(0f, 1f) * max).roundToInt()
        if (target > 0) lastNonZeroVolume = target
        runCatching {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        }
    }

    fun toggleVolumeMute() {
        val am = audioManager ?: return
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val next = if (cur > 0) 0 else lastNonZeroVolume.coerceAtLeast(1)
        runCatching {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
        }
    }

    // ---- Active Media Session ----

    fun getActiveMediaController(): MediaController? {
        return runCatching {
            val sessions = mediaSessionManager?.getActiveSessions(null) ?: return null
            sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                ?: sessions.firstOrNull()
        }.getOrNull()
    }

    fun readMediaState(): MediaUiState {
        val c = getActiveMediaController() ?: return MediaUiState()
        val md = c.metadata
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        val art = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val playing = c.playbackState?.state == PlaybackState.STATE_PLAYING
        return MediaUiState(title, artist, playing, art)
    }

    fun mediaPrev() = runCatching { getActiveMediaController()?.transportControls?.skipToPrevious() }
    fun mediaNext() = runCatching { getActiveMediaController()?.transportControls?.skipToNext() }
    fun mediaPlayPause() = runCatching {
        val c = getActiveMediaController() ?: return@runCatching
        if (c.playbackState?.state == PlaybackState.STATE_PLAYING) {
            c.transportControls.pause()
        } else {
            c.transportControls.play()
        }
    }

    fun openMediaApp() {
        runCatching {
            val pi = getActiveMediaController()?.sessionActivity
            if (pi != null) {
                pi.send()
            } else {
                launchIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC))
            }
        }
    }

    fun openMediaOutput() {
        runCatching {
            val pkg = getActiveMediaController()?.packageName
            val i = Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG").apply {
                setPackage("com.android.systemui")
                if (pkg != null) putExtra("package_name", pkg)
            }
            context.sendBroadcast(i)
        }.onFailure {
            launchIntent(Intent(Settings.ACTION_SOUND_SETTINGS))
        }
    }

    fun openSettings() = launchIntent(Intent(Settings.ACTION_SETTINGS))

    fun openCustomizerApp() {
        runCatching {
            val pm: PackageManager = context.packageManager
            val i = pm.getLaunchIntentForPackage("com.axionqs.bento")
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(i)
            }
        }
    }

    fun openPowerMenu() {
        runCatching {
            context.sendBroadcast(Intent("android.intent.action.ACTION_CLOSE_SYSTEM_DIALOGS"))
            val i = Intent(Settings.ACTION_SETTINGS)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        // Trigger global actions via SystemUI WindowManagerGlobal/IWindowManager if available
        runCatching {
            val svcMgr = Class.forName("android.os.ServiceManager")
            val binder = svcMgr.getMethod("getService", String::class.java).invoke(null, "statusbar")
            val stub = Class.forName("com.android.internal.statusbar.IStatusBarService\$Stub")
            val svc = stub.getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)
            svc?.javaClass?.getMethod("showPowerMenu")?.invoke(svc)
        }
    }

    fun launchIntent(intent: Intent) {
        runCatching {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            context.startActivity(intent)
        }
    }
}
