package com.qsstudio.app.config

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.SystemClock
import android.view.Choreographer
import android.view.Display
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Zero-jank micro-telemetry & diagnostics engine shared by SystemUI hooks and the companion app:
 * - Real-time VSYNC FPS, smoothness %, p95/max frame time, dropped/jank/frozen frames (zero alloc in doFrame)
 * - Process RAM (PSS, Java Heap, Native Heap) & System available RAM snapshots
 * - Full device, SoC, display refresh-rate modes, thermal & battery specs
 * - Non-destructive uncaught crash recorder for com.qsstudio stack frames
 */
object MicroTelemetry {

    @Volatile private var crashHookInstalled = false
    @Volatile private var deviceSpecLogged = false

    // ---- Zero-allocation VSYNC Frame Session Tracker ----
    @Volatile private var sessionActive = false
    private var sessionTag = "shade"
    private var sessionStartNs = 0L
    private var lastFrameNs = 0L
    private var targetHz = 60f
    private var budgetMs = 16.67f
    private var frameCount = 0
    private var smoothFrames = 0
    private var jankFrames = 0
    private var severeJankFrames = 0
    private var frozenFrames = 0
    private var droppedFrames = 0
    private var maxFrameMs = 0f
    private var lastSpikeLogNs = 0L

    // Fixed ring buffer of recent frame durations (ms) for p95 calculation without per-frame allocation
    private val frameWindowMs = FloatArray(240)
    private var frameWindowCursor = 0
    private var frameWindowFilled = 0

    // Primitive live drag context updated by QsBentoHook with zero allocations
    @Volatile private var ctxQsExp = 0f
    @Volatile private var ctxPanelExp = 0f
    @Volatile private var ctxVelocity = 0f
    @Volatile private var ctxClosing = false
    @Volatile private var ctxEditing = false
    @Volatile private var ctxStyle = 0

    @Volatile var lastPerfSummary: String = "No shade session measured yet"
        private set

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!sessionActive) return
            if (lastFrameNs > 0L) {
                val dtMs = ((frameTimeNanos - lastFrameNs) * 1e-6f).coerceIn(0.5f, 4000f)
                frameCount++
                frameWindowMs[frameWindowCursor] = dtMs
                frameWindowCursor = (frameWindowCursor + 1) % frameWindowMs.size
                if (frameWindowFilled < frameWindowMs.size) frameWindowFilled++

                if (dtMs > maxFrameMs) maxFrameMs = dtMs

                val jankThresh = budgetMs * 1.30f
                val severeThresh = budgetMs * 2.15f
                if (dtMs <= jankThresh) {
                    smoothFrames++
                } else {
                    jankFrames++
                    val dropped = ((dtMs / budgetMs) - 1f).roundToInt().coerceAtLeast(1)
                    droppedFrames += dropped
                    if (dtMs >= severeThresh) severeJankFrames++
                    if (dtMs >= 700f) frozenFrames++

                    // Log individual stutter spikes (throttled to >= 140ms apart to avoid log storms)
                    val isIdleNow = !ctxEditing && (ctxQsExp <= 0.02f || ctxQsExp >= 0.98f) && (ctxPanelExp <= 0.02f || ctxPanelExp >= 0.98f)
                    val isVrrIdleCadence = isIdleNow && (abs(dtMs - 16.67f) < 1.1f || abs(dtMs - 33.33f) < 1.5f)
                    if (MicroLogger.enabled && !isVrrIdleCadence && (frameTimeNanos - lastSpikeLogNs) > 140_000_000L && dtMs >= budgetMs * 1.65f) {
                        lastSpikeLogNs = frameTimeNanos
                        val phase = when {
                            ctxEditing -> "EDIT"
                            ctxQsExp in 0.02f..0.98f -> if (ctxClosing) "FULL->QQS" else "QQS->FULL"
                            ctxQsExp >= 0.98f -> "FULL_IDLE"
                            ctxPanelExp in 0.02f..0.98f -> "SHADE_PULL"
                            else -> "QQS_IDLE"
                        }
                        MicroLogger.log(
                            "PERF",
                            "JANK_SPIKE dt=${fmt1(dtMs)}ms budget=${fmt1(budgetMs)}ms(${targetHz.roundToInt()}Hz) drop=$dropped phase=$phase qs=${(ctxQsExp * 100).toInt()}% pan=${(ctxPanelExp * 100).toInt()}% vel=${fmt1(ctxVelocity)} style=$ctxStyle"
                        )
                    }
                }
            }
            lastFrameNs = frameTimeNanos
            if (sessionActive) {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    fun updateFrameState(
        qsExp: Float,
        panelExp: Float,
        velocity: Float,
        closing: Boolean,
        editing: Boolean,
        themeStyle: Int
    ) {
        ctxQsExp = qsExp
        ctxPanelExp = panelExp
        ctxVelocity = velocity
        ctxClosing = closing
        ctxEditing = editing
        ctxStyle = themeStyle
    }

    fun startFrameSession(context: Context, tag: String = "shade") {
        if (sessionActive) return
        val hz = readCurrentRefreshRate(context)
        targetHz = hz.coerceIn(30f, 240f)
        budgetMs = 1000f / targetHz
        sessionTag = tag
        sessionStartNs = SystemClock.elapsedRealtimeNanos()
        lastFrameNs = 0L
        lastSpikeLogNs = 0L
        frameCount = 0
        smoothFrames = 0
        jankFrames = 0
        severeJankFrames = 0
        frozenFrames = 0
        droppedFrames = 0
        maxFrameMs = 0f
        frameWindowCursor = 0
        frameWindowFilled = 0
        sessionActive = true
        runCatching { Choreographer.getInstance().postFrameCallback(frameCallback) }
    }

    fun endFrameSession(context: Context, reason: String = "close") {
        if (!sessionActive) return
        sessionActive = false
        runCatching { Choreographer.getInstance().removeFrameCallback(frameCallback) }

        val durMs = ((SystemClock.elapsedRealtimeNanos() - sessionStartNs) / 1_000_000L).coerceAtLeast(1L)
        if (frameCount < 3) return

        val avgFps = (frameCount * 1000f / durMs.toFloat()).coerceIn(0f, targetHz + 2f)
        val smoothPct = (smoothFrames * 100f / frameCount.toFloat()).coerceIn(0f, 100f)
        val p95Ms = computePercentile(0.95f)
        val avgFrameMs = durMs.toFloat() / frameCount.toFloat()
        val ramCompact = compactRamLine(context)

        val summary = "fps=${fmt1(avgFps)}/${targetHz.roundToInt()}Hz smooth=${fmt1(smoothPct)}% avg=${fmt1(avgFrameMs)}ms p95=${fmt1(p95Ms)}ms max=${fmt1(maxFrameMs)}ms frames=$frameCount jank=$jankFrames(sev=$severeJankFrames,frz=$frozenFrames) drop=$droppedFrames dur=${durMs}ms"
        lastPerfSummary = "$summary | $ramCompact"

        if (MicroLogger.enabled) {
            MicroLogger.log("PERF", "SESSION($sessionTag/$reason) $summary")
            MicroLogger.log("RAM", "SESSION_END $ramCompact")
        }
    }

    private fun computePercentile(p: Float): Float {
        val n = frameWindowFilled
        if (n <= 0) return 0f
        val copy = FloatArray(n)
        System.arraycopy(frameWindowMs, 0, copy, 0, n)
        copy.sort()
        val idx = ((n - 1) * p).roundToInt().coerceIn(0, n - 1)
        return copy[idx]
    }

    fun readCurrentRefreshRate(context: Context): Float = runCatching {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val disp = dm?.getDisplay(Display.DEFAULT_DISPLAY)
        disp?.refreshRate?.takeIf { it > 1f } ?: 60f
    }.getOrDefault(60f)

    fun readSupportedRefreshRates(context: Context): String = runCatching {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val disp = dm?.getDisplay(Display.DEFAULT_DISPLAY) ?: return@runCatching "unknown"
        val rates = disp.supportedModes.map { it.refreshRate.roundToInt() }.distinct().sorted()
        if (rates.isEmpty()) "${disp.refreshRate.roundToInt()}Hz" else rates.joinToString("/") + "Hz"
    }.getOrDefault("unknown")

    fun compactRamLine(context: Context): String = runCatching {
        val rt = Runtime.getRuntime()
        val javaUsedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
        val javaMaxMb = rt.maxMemory() / (1024L * 1024L)
        val nativeMb = Debug.getNativeHeapAllocatedSize() / (1024L * 1024L)
        val mi = Debug.MemoryInfo()
        Debug.getMemoryInfo(mi)
        val pssMb = mi.totalPss / 1024
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val sysMi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(sysMi)
        val sysAvailMb = sysMi.availMem / (1024L * 1024L)
        val sysTotalMb = sysMi.totalMem / (1024L * 1024L)
        "pss=${pssMb}MB java=${javaUsedMb}/${javaMaxMb}MB nat=${nativeMb}MB sysFree=${sysAvailMb}/${sysTotalMb}MB lowMem=${sysMi.lowMemory}"
    }.getOrDefault("ram=unavailable")

    fun logRamSnapshot(context: Context, tag: String) {
        if (!MicroLogger.enabled) return
        MicroLogger.log("RAM", "$tag ${compactRamLine(context)}")
    }

    fun thermalStatusLabel(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "N/A"
        return runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return@runCatching "unknown"
            when (pm.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "NONE"
                PowerManager.THERMAL_STATUS_LIGHT -> "LIGHT"
                PowerManager.THERMAL_STATUS_MODERATE -> "MODERATE"
                PowerManager.THERMAL_STATUS_SEVERE -> "SEVERE"
                PowerManager.THERMAL_STATUS_CRITICAL -> "CRITICAL"
                PowerManager.THERMAL_STATUS_EMERGENCY -> "EMERGENCY"
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "SHUTDOWN"
                else -> "CODE(${pm.currentThermalStatus})"
            }
        }.getOrDefault("unknown")
    }

    fun batterySummary(context: Context): String = runCatching {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val tempC = (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val saver = pm?.isPowerSaveMode == true
        "${pct}% (${fmt1(tempC)}°C, chg=$charging, saver=$saver)"
    }.getOrDefault("unknown")

    fun buildDeviceSpecBlock(context: Context): String = runCatching {
        val dm = context.resources.displayMetrics
        val cfg = context.resources.configuration
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val sysMi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(sysMi)
        val totalRamGb = sysMi.totalMem / (1024f * 1024f * 1024f)
        val availRamMb = sysMi.availMem / (1024L * 1024L)
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}".trim()
        } else Build.HARDWARE
        val curHz = readCurrentRefreshRate(context)
        val modes = readSupportedRefreshRates(context)
        val blurOn = QsConfig.isWindowBlurEnabled(context)
        buildString {
            append("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE} / ${Build.BOARD})\n")
            append("SoC/CPU: $soc · ${Runtime.getRuntime().availableProcessors()} cores · ${Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"}\n")
            append("OS: Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) · Patch ${Build.VERSION.SECURITY_PATCH}\n")
            append("Build: ${Build.DISPLAY}\n")
            append("Display: ${dm.widthPixels}x${dm.heightPixels}px · ${fmt1(dm.density)}x (${dm.densityDpi}dpi) · sw${cfg.smallestScreenWidthDp}dp\n")
            append("Refresh: ${fmt1(curHz)}Hz live (modes: $modes) · WindowBlur=$blurOn\n")
            append("RAM: ${fmt1(totalRamGb)}GB total · ${availRamMb}MB free · memClass=${am?.memoryClass ?: -1}/${am?.largeMemoryClass ?: -1}MB · lowMem=${sysMi.lowMemory}\n")
            append("Thermal/Batt: thermal=${thermalStatusLabel(context)} · batt=${batterySummary(context)}")
        }
    }.getOrDefault("Device specs unavailable")

    fun logDeviceSnapshotOnce(context: Context) {
        if (deviceSpecLogged) return
        deviceSpecLogged = true
        val dm = context.resources.displayMetrics
        val curHz = readCurrentRefreshRate(context)
        val modes = readSupportedRefreshRates(context)
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else Build.HARDWARE
        MicroLogger.log(
            "DEV",
            "SPECS model=${Build.MANUFACTURER}/${Build.MODEL}(${Build.DEVICE}) soc=$soc cores=${Runtime.getRuntime().availableProcessors()} sdk=${Build.VERSION.SDK_INT}(${Build.VERSION.RELEASE}) disp=${dm.widthPixels}x${dm.heightPixels}@${dm.densityDpi}dpi hz=${fmt1(curHz)}($modes) blur=${QsConfig.isWindowBlurEnabled(context)} thermal=${thermalStatusLabel(context)} batt=${batterySummary(context)}"
        )
        MicroLogger.log("RAM", "BOOT ${compactRamLine(context)}")
    }

    /**
     * Installs a non-destructive uncaught exception recorder that logs any crash whose stack
     * touches QS Studio before delegating cleanly to the original handler.
     */
    fun installCrashInterceptor(context: Context, procName: String) {
        if (crashHookInstalled) return
        crashHookInstalled = true
        val appCtx = context.applicationContext ?: context
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val traceStr = throwable.stackTraceToString()
                val ours = procName == "app" ||
                    traceStr.contains("com.qsstudio", ignoreCase = true) ||
                    traceStr.contains("QsBentoHook", ignoreCase = true) ||
                    traceStr.contains("BentoQs", ignoreCase = true)
                if (ours) {
                    val root = generateSequence(throwable) { it.cause }.last()
                    val frames = root.stackTrace.take(8).joinToString(" <- ") {
                        "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}"
                    }
                    MicroLogger.log(
                        "ERR",
                        "UNCAUGHT_CRASH($procName/${thread.name}): ${throwable.javaClass.simpleName}: ${throwable.message} | root=${root.javaClass.simpleName}:${root.message} @ $frames | ${compactRamLine(appCtx)}",
                        mirrorToXposed = true
                    )
                    MicroLogger.flushNow()
                }
            }
            prev?.uncaughtException(thread, throwable)
        }
    }

    fun buildFullDiagnosticBundle(
        context: Context,
        config: QsConfig,
        versionName: String,
        versionCode: Int,
        maxLogBytes: Int = 90_000,
        includeAllUncut: Boolean = false
    ): String {
        val (status, hookDiag, ts) = ConfigStore.getLastStatus(context)
        val logs = if (includeAllUncut) {
            MicroLogger.readAllUncut(context)
        } else {
            MicroLogger.readRecent(context, maxLogBytes)
        }
        val allLines = if (logs.isBlank()) emptyList() else logs.trimEnd().lines()
        val errLines = allLines.filter { it.contains("[ERR]") }
        val perfLines = allLines.filter { it.contains("[PERF]") }
        val tileLines = allLines.filter { it.contains("[TILE]") }
        val popupLines = allLines.filter { it.contains("[POPUP]") }
        val editLines = allLines.filter { it.contains("[EDIT]") }
        val styleName = when {
            config.isOneUiStyle -> "One UI"
            config.isIosStyle -> "iOS Control"
            else -> "Axion OS"
        }
        val capErr = if (includeAllUncut) errLines else errLines.takeLast(20)
        val capPerf = if (includeAllUncut) perfLines else perfLines.takeLast(15)
        val capTile = if (includeAllUncut) tileLines else tileLines.takeLast(16)
        val capPopup = if (includeAllUncut) popupLines else popupLines.takeLast(12)
        val capEdit = if (includeAllUncut) editLines else editLines.takeLast(15)
        return buildString(logs.length + 16_384) {
            append("==================================================\n")
            append("QS STUDIO FULL MICRO-DIAGNOSTIC BUNDLE")
            if (includeAllUncut) append(" (100% UNCUT)")
            append("\n")
            append("App: v$versionName (build $versionCode)\n")
            append("Style: $styleName | ThemeMode=${config.themeMode} | GlassTint=${config.glassTintMode} | Enabled=${config.enabled} | Bypass=${config.forceBypass}\n")
            append("Log Bytes On Disk: ${MicroLogger.fileSizeBytes(context)} B | Exported Lines: ${allLines.size}\n")
            append("==================================================\n\n")
            append("--- DEVICE & DISPLAY SPECS ---\n")
            append(buildDeviceSpecBlock(context)).append("\n")
            append("App Process RAM: ").append(compactRamLine(context)).append("\n\n")
            append("--- SYSTEMUI HOOK DIAGNOSTICS (ts=$ts) ---\n")
            append("Status: ").append(status).append("\n")
            append(hookDiag).append("\n\n")
            if (includeAllUncut) {
                append("--- ACTIVE CONFIG JSON ---\n")
                append(config.toJson()).append("\n\n")
            }
            append("--- ERROR SUMMARY (${capErr.size} of ${errLines.size}) ---\n")
            if (capErr.isEmpty()) append("(none)\n\n")
            else { capErr.forEach { append(it).append("\n") }; append("\n") }
            append("--- PERF & FPS SESSIONS (${capPerf.size} of ${perfLines.size}) ---\n")
            if (capPerf.isEmpty()) append("(none yet — pull & close QS shade first)\n\n")
            else { capPerf.forEach { append(it).append("\n") }; append("\n") }
            append("--- TILE PRESS & RESPONSE (${capTile.size} of ${tileLines.size}) ---\n")
            if (capTile.isEmpty()) append("(none)\n\n")
            else { capTile.forEach { append(it).append("\n") }; append("\n") }
            append("--- POPUPS & OVERLAYS (${capPopup.size} of ${popupLines.size}) ---\n")
            if (capPopup.isEmpty()) append("(none)\n\n")
            else { capPopup.forEach { append(it).append("\n") }; append("\n") }
            append("--- EDIT MODE EVENTS (${capEdit.size} of ${editLines.size}) ---\n")
            if (capEdit.isEmpty()) append("(none)\n\n")
            else { capEdit.forEach { append(it).append("\n") }; append("\n") }
            append("--- FULL CHRONOLOGICAL MICRO-TRACE (${allLines.size} lines, ${if (includeAllUncut) "UNCUT" else "TAIL"}) ---\n")
            append(if (logs.isBlank()) "(No micro-trace logs recorded yet)\n" else logs)
        }
    }

    /** Saves the complete uncut diagnostic bundle as a .txt file directly into Downloads (zero permissions on Android 10+). */
    fun saveBundleToDownloads(context: Context, bundleText: String, versionName: String): String? {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(java.util.Date())
        val fileName = "qs_studio_v${versionName}_$stamp.txt"
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(android.provider.MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(android.provider.MediaStore.Downloads.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = context.contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return@runCatching null
                context.contentResolver.openOutputStream(uri)?.use { os ->
                    os.write(bundleText.toByteArray(Charsets.UTF_8))
                }
                "Downloads/$fileName"
            } else {
                val outFile = java.io.File(context.getExternalFilesDir(null) ?: context.filesDir, fileName)
                outFile.writeText(bundleText, Charsets.UTF_8)
                outFile.absolutePath
            }
        }.getOrNull()
    }

    private fun fmt1(v: Float): String = String.format(Locale.US, "%.1f", v)
}
