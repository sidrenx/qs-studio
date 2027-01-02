package com.qsstudio.app.config

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import de.robv.android.xposed.XposedBridge
import java.io.File
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * High-precision flight-recorder logger shared by SystemUI hooks and the companion app.
 *
 * - In SystemUI: buffers lines on any thread and flushes in batches on a dedicated background
 *   HandlerThread via ConfigProvider.call("appendLog") so 120Hz shade rendering never stalls.
 * - In the companion app: reads/writes filesDir/axion_micro_trace.log directly with rotation.
 * - Provides logIfChanged(key, cat, msg) so high-frequency hooks capture every single micro-change
 *   (even 1px or 0.005f) without flooding the ring buffer with identical repeats.
 */
object MicroLogger {
    private const val LOG_FILE = "axion_micro_trace.log"
    private const val PREV_LOG_FILE = "axion_micro_trace.prev.log"
    private const val MAX_FILE_BYTES = 2_500_000L
    private const val MAX_BATCH_SIZE = 140
    private const val FLUSH_DELAY_MS = 320L
    private const val MAX_QUEUE_SIZE = 4000

    @Volatile
    var enabled: Boolean = true
        private set

    @Volatile
    private var isSystemUiProcess: Boolean = false

    @Volatile
    private var appCtxRef: WeakReference<Context>? = null

    @Volatile
    private var lastEventElapsedMs: Long = 0L

    private val lastByKey = ConcurrentHashMap<String, String>()
    private val queueLock = Any()
    private val pendingLines = ArrayList<String>(128)
    private var flushScheduled = false

    private val timeFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    }

    private val writerThread: HandlerThread by lazy {
        HandlerThread("AxionMicroTrace", android.os.Process.THREAD_PRIORITY_BACKGROUND).apply {
            isDaemon = true
            start()
        }
    }

    private val writerHandler: Handler by lazy { Handler(writerThread.looper) }

    private val flushRunnable = Runnable { flushNow() }

    fun init(context: Context, systemUi: Boolean, enabledFlag: Boolean) {
        appCtxRef = WeakReference(context.applicationContext ?: context)
        isSystemUiProcess = systemUi
        enabled = enabledFlag
        if (enabledFlag) {
            log("HOOK", "MicroLogger init proc=${if (systemUi) "systemui" else "app"} sdk=${android.os.Build.VERSION.SDK_INT}")
        }
    }

    fun setEnabled(enabledFlag: Boolean) {
        enabled = enabledFlag
        if (!enabledFlag) {
            lastByKey.clear()
        }
    }

    fun resetChangeKeys() {
        lastByKey.clear()
    }

    fun log(cat: String, msg: String, mirrorToXposed: Boolean = false) {
        if (!enabled && cat != "ERR") return
        val nowWall = System.currentTimeMillis()
        val nowMono = SystemClock.elapsedRealtime()
        val prev = lastEventElapsedMs
        val delta = if (prev == 0L) 0L else (nowMono - prev).coerceAtLeast(0L)
        lastEventElapsedMs = nowMono
        val ts = timeFmt.get()?.format(Date(nowWall)) ?: "$nowWall"
        val cleanMsg = msg.replace('\n', ' ').replace('\r', ' ')
        val line = "$ts +${delta}ms [$cat] $cleanMsg"
        enqueue(line)
        if (mirrorToXposed || cat == "ERR") {
            runCatching { XposedBridge.log("[QsStudio][$cat] $cleanMsg") }
                .onFailure { runCatching { Log.i("AxionTrace", "[$cat] $cleanMsg") } }
        }
    }

    /** Logs only when [msg] differs from the previous value logged under [key]. */
    fun logIfChanged(key: String, cat: String, msg: String, mirrorToXposed: Boolean = false) {
        if (!enabled && cat != "ERR") return
        val prev = lastByKey.put(key, msg)
        if (prev == msg) return
        log(cat, msg, mirrorToXposed)
    }

    fun logError(cat: String, where: String, t: Throwable) {
        val root = generateSequence(t) { it.cause }.last()
        val top = root.stackTrace.take(6).joinToString(" <- ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        val causeNote = if (root !== t) " cause=${root.javaClass.simpleName}:${root.message}" else ""
        log("ERR", "$cat/$where: ${t.javaClass.simpleName}: ${t.message}$causeNote @ $top", mirrorToXposed = true)
    }

    private fun enqueue(line: String) {
        val shouldFlushNow: Boolean
        val schedule: Boolean
        synchronized(queueLock) {
            if (pendingLines.size >= MAX_QUEUE_SIZE) {
                pendingLines.removeAt(0)
            }
            pendingLines.add(line)
            shouldFlushNow = pendingLines.size >= MAX_BATCH_SIZE
            schedule = !flushScheduled
            if (schedule) flushScheduled = true
        }
        val ctx = appCtxRef?.get() ?: return
        if (!ctx.isAttachedSafe()) return
        runCatching {
            if (shouldFlushNow) {
                writerHandler.removeCallbacks(flushRunnable)
                writerHandler.post(flushRunnable)
            } else if (schedule) {
                writerHandler.postDelayed(flushRunnable, FLUSH_DELAY_MS)
            }
        }
    }

    private fun Context.isAttachedSafe(): Boolean = true

    fun flushNow() {
        val batch: ArrayList<String>
        synchronized(queueLock) {
            flushScheduled = false
            if (pendingLines.isEmpty()) return
            batch = ArrayList(pendingLines)
            pendingLines.clear()
        }
        val ctx = appCtxRef?.get() ?: return
        val payload = batch.joinToString("\n", postfix = "\n")
        if (isSystemUiProcess) {
            runCatching {
                val uri = Uri.parse("content://${QsConfig.PROVIDER_AUTHORITY}")
                val extras = Bundle().apply { putString("chunk", payload) }
                ctx.contentResolver.call(uri, "appendLog", null, extras)
            }.onFailure {
                // Keep quiet on IPC failures (e.g., during app update/Direct Boot)
                runCatching { Log.w("AxionTrace", "appendLog IPC failed: ${it.message}") }
            }
        } else {
            appendToLocalFile(ctx, payload)
        }
    }

    internal fun appendToLocalFile(context: Context, chunk: String) {
        if (chunk.isEmpty()) return
        synchronized(MicroLogger::class.java) {
            runCatching {
                val dir = context.filesDir ?: return@runCatching
                val file = File(dir, LOG_FILE)
                if (file.exists() && file.length() + chunk.length > MAX_FILE_BYTES) {
                    val prev = File(dir, PREV_LOG_FILE)
                    if (prev.exists()) prev.delete()
                    file.renameTo(prev)
                }
                file.appendText(chunk, Charsets.UTF_8)
            }
        }
    }

    /** Reads 100% of both rotated and active micro-trace log files with zero truncation. */
    fun readAllUncut(context: Context): String {
        flushNow()
        synchronized(MicroLogger::class.java) {
            return runCatching {
                val dir = context.filesDir ?: return@runCatching ""
                val prev = File(dir, PREV_LOG_FILE)
                val cur = File(dir, LOG_FILE)
                val totalCap = ((if (prev.exists()) prev.length() else 0L) +
                    (if (cur.exists()) cur.length() else 0L)).coerceIn(0L, 12_000_000L).toInt()
                val sb = StringBuilder(totalCap)
                if (prev.exists() && prev.length() > 0L) {
                    sb.append(prev.readText(Charsets.UTF_8))
                }
                if (cur.exists() && cur.length() > 0L) {
                    sb.append(cur.readText(Charsets.UTF_8))
                }
                sb.toString()
            }.getOrDefault("")
        }
    }

    fun readRecent(context: Context, maxBytes: Int = 260_000): String {
        flushNow()
        synchronized(MicroLogger::class.java) {
            return runCatching {
                val dir = context.filesDir ?: return@runCatching ""
                val cur = File(dir, LOG_FILE)
                val prev = File(dir, PREV_LOG_FILE)
                val sb = StringBuilder()
                if (prev.exists() && (!cur.exists() || cur.length() < maxBytes / 2)) {
                    val take = (maxBytes / 2).coerceAtMost(prev.length().toInt())
                    if (take > 0) sb.append(readTail(prev, take))
                }
                if (cur.exists()) {
                    val remaining = (maxBytes - sb.length).coerceAtLeast(maxBytes / 2)
                    sb.append(readTail(cur, remaining))
                }
                sb.toString()
            }.getOrDefault("")
        }
    }

    fun clearLocal(context: Context) {
        lastByKey.clear()
        synchronized(queueLock) { pendingLines.clear() }
        synchronized(MicroLogger::class.java) {
            runCatching {
                val dir = context.filesDir ?: return@runCatching
                File(dir, LOG_FILE).delete()
                File(dir, PREV_LOG_FILE).delete()
            }
        }
    }

    fun fileSizeBytes(context: Context): Long = runCatching {
        val dir = context.filesDir ?: return@runCatching 0L
        File(dir, LOG_FILE).length() + File(dir, PREV_LOG_FILE).length()
    }.getOrDefault(0L)

    private fun readTail(file: File, maxBytes: Int): String {
        val len = file.length()
        if (len <= 0L) return ""
        val bytesToRead = len.coerceAtMost(maxBytes.toLong()).toInt()
        val buf = ByteArray(bytesToRead)
        java.io.RandomAccessFile(file, "r").use { raf ->
            val start = (len - bytesToRead).coerceAtLeast(0L)
            raf.seek(start)
            raf.readFully(buf)
        }
        val text = String(buf, Charsets.UTF_8)
        return if (len > bytesToRead) {
            val nl = text.indexOf('\n')
            if (nl >= 0) text.substring(nl + 1) else text
        } else text
    }
}
