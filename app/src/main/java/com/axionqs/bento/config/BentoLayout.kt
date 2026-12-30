package com.axionqs.bento.config

import org.json.JSONArray
import org.json.JSONObject

/**
 * A single resizable block inside our 4-column (or 3-5 col) Bento Quick Settings grid.
 * Special ids:
 *   "media"              -> Live Media Player widget
 *   "slider_volume"      -> Live Media Volume slider (horizontal or vertical by aspect ratio)
 *   "slider_brightness"  -> Live Display Brightness slider (horizontal or vertical by aspect ratio)
 * Any other id is treated as a real Android Quick Settings tile spec (e.g. "wifi", "bt", "flashlight", "custom(...)").
 */
data class BentoItem(
    val id: String,
    val colSpan: Int = 1,
    val rowSpan: Int = 1
) {
    val isMedia: Boolean get() = id == ID_MEDIA
    val isVolume: Boolean get() = id == ID_VOLUME
    val isBrightness: Boolean get() = id == ID_BRIGHTNESS
    val isRinger: Boolean get() = id == ID_RINGER
    val isAutoBrightness: Boolean get() = id == ID_AUTO_BRIGHTNESS
    val isVolumeMute: Boolean get() = id == ID_VOLUME_MUTE
    val isSlider: Boolean get() = isVolume || isBrightness
    val isWidget: Boolean get() = isMedia || isSlider || isRinger || isAutoBrightness || isVolumeMute

    fun normalized(maxCols: Int = 4): BentoItem = copy(
        colSpan = colSpan.coerceIn(1, maxCols),
        rowSpan = rowSpan.coerceIn(1, 2)
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("cs", colSpan)
        put("rs", rowSpan)
    }

    companion object {
        const val ID_MEDIA = "media"
        const val ID_VOLUME = "slider_volume"
        const val ID_BRIGHTNESS = "slider_brightness"
        const val ID_RINGER = "control:ringer"
        const val ID_AUTO_BRIGHTNESS = "control:auto_brightness"
        const val ID_VOLUME_MUTE = "control:volume_mute"

        fun fromJson(obj: JSONObject): BentoItem? {
            val id = obj.optString("id", "").trim()
            if (id.isEmpty()) return null
            val cs = obj.optInt("cs", 1).coerceIn(1, 5)
            val rs = obj.optInt("rs", 1).coerceIn(1, 3)
            return BentoItem(id, cs, rs)
        }

        fun allowedSizesFor(item: BentoItem): List<Pair<Int, Int>> = when {
            item.isMedia -> listOf(
                1 to 1, 2 to 1, 1 to 2, 2 to 2, 4 to 1, 4 to 2
            )
            item.isSlider -> listOf(
                1 to 1, 2 to 1, 1 to 2, 2 to 2, 4 to 1
            )
            item.isRinger -> listOf(
                2 to 1, 3 to 1, 4 to 1
            )
            item.isAutoBrightness || item.isVolumeMute -> listOf(
                1 to 1, 2 to 1
            )
            else -> listOf(
                1 to 1, 2 to 1, 1 to 2, 2 to 2
            )
        }

        /** Maps alias tile specs to a single canonical key to prevent duplicate tiles. */
        fun canonicalKey(id: String): String = when (val s = id.lowercase().trim()) {
            "internet", "wifi" -> "wifi"
            "bluetooth", "bt" -> "bt"
            "datasaver", "saver" -> "saver"
            "devicecontrols", "controls" -> "controls"
            "qr", "qr_code_scanner" -> "qr_code_scanner"
            "modes", "dnd" -> "dnd"
            else -> if (s.startsWith("custom(")) {
                val cls = s.substringAfterLast(".").removeSuffix(")")
                if (cls.isNotBlank()) "custom_cls:$cls" else s
            } else s
        }

        fun friendlyName(id: String): String {
            return when (id.lowercase()) {
                ID_MEDIA -> "Media Player"
                ID_VOLUME -> "Volume Slider"
                ID_BRIGHTNESS -> "Brightness Slider"
                ID_RINGER -> "Ringer Mode"
                ID_AUTO_BRIGHTNESS -> "Auto Brightness"
                ID_VOLUME_MUTE -> "Volume Mute"
                "wifi" -> "Wi-Fi"
                "internet" -> "Internet"
                "bt", "bluetooth" -> "Bluetooth"
                "cell" -> "Mobile data"
                "hotspot" -> "Hotspot"
                "battery" -> "Battery saver"
                "airplane" -> "Aeroplane mode"
                "cast" -> "Cast"
                "dnd", "modes" -> "Modes / DND"
                "rotation" -> "Auto-rotate"
                "flashlight" -> "Torch"
                "alarm" -> "Alarm"
                "screenrecord", "screen_record" -> "Screen record"
                "night" -> "Night light"
                "reduce_brightness" -> "Extra dim"
                "dark" -> "Dark theme"
                "auto_brightness" -> "Auto brightness"
                "cameratoggle" -> "Camera access"
                "mictoggle" -> "Mic access"
                "location" -> "Location"
                "saver", "datasaver" -> "Data saver"
                "sync" -> "Sync"
                "controls", "devicecontrols" -> "Device controls"
                "wallet" -> "Wallet"
                "qr", "qr_code_scanner" -> "QR scanner"
                "sound" -> "Sound"
                else -> {
                    if (id.startsWith("custom(")) {
                        val cls = id.substringAfterLast(".").removeSuffix(")").replace("TileService", "")
                        when {
                            cls.contains("Vqe", true) -> "Message Enhancer"
                            cls.contains("AudioEffect", true) -> "Dolby Atmos"
                            cls.contains("Network", true) -> "Network Mode"
                            cls.contains("SoundSearch", true) -> "Song search"
                            cls.contains("Sharing", true) -> "Quick Share"
                            cls.isNotBlank() -> cls
                            else -> "Custom tile"
                        }
                    } else {
                        id.replace("_", " ").replaceFirstChar { it.uppercase() }
                    }
                }
            }
        }

        fun encodeList(items: List<BentoItem>): String {
            val arr = JSONArray()
            items.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }

        fun decodeList(raw: String?): List<BentoItem> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                val out = mutableListOf<BentoItem>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { fromJson(it)?.let(out::add) }
                }
                out
            }.getOrDefault(emptyList())
        }

        /** Default AxionOS 2.8 double-swipe full QS layout. */
        fun defaultFullLayout(availableSpecs: List<String> = emptyList()): List<BentoItem> {
            val core = mutableListOf(
                BentoItem(ID_MEDIA, 2, 2),
                BentoItem("wifi", 2, 1),
                BentoItem("bt", 2, 1),
                BentoItem("cell", 1, 1),
                BentoItem("hotspot", 1, 1),
                BentoItem(ID_VOLUME, 1, 2),
                BentoItem(ID_BRIGHTNESS, 1, 2),
                BentoItem("battery", 1, 1),
                BentoItem("airplane", 1, 1)
            )
            val usedKeys = core.map { canonicalKey(it.id) }.toMutableSet()
            val extras = if (availableSpecs.isNotEmpty()) availableSpecs else listOf(
                "cast", "dnd", "rotation", "flashlight",
                "alarm", "screenrecord", "night", "reduce_brightness",
                "dark", "cameratoggle", "location", "mictoggle"
            )
            for (s in extras) {
                val norm = s.trim()
                if (norm.isEmpty()) continue
                val key = canonicalKey(norm)
                if (!usedKeys.add(key)) continue
                core.add(BentoItem(norm, 1, 1))
            }
            return core
        }

        /** Default single-swipe QQS layout (Media Card left + Wi-Fi top-right + Bluetooth bottom-right). */
        fun defaultQqsLayout(): List<BentoItem> = listOf(
            BentoItem(ID_MEDIA, 2, 2),
            BentoItem("wifi", 2, 1),
            BentoItem("bt", 2, 1)
        )
    }
}

data class PackedBentoItem(
    val item: BentoItem,
    val index: Int,
    val col: Int,
    val row: Int,
    val colSpan: Int,
    val rowSpan: Int
)

data class PackedBentoGrid(
    val columns: Int,
    val totalRows: Int,
    val placements: List<PackedBentoItem>
)

/**
 * Deterministic 2D first-fit Bento grid packer.
 * Guarantees ZERO overlaps and lets 2x2 regions hold any combination of:
 *   1x (2x2), 2x (2x1), 2x (1x2), 4x (1x1), or mixed shapes!
 */
object BentoGridPacker {
    fun pack(items: List<BentoItem>, columns: Int): PackedBentoGrid {
        val cols = columns.coerceIn(3, 10)
        val occupied = mutableListOf<BooleanArray>()
        val placements = mutableListOf<PackedBentoItem>()

        fun ensureRows(count: Int) {
            while (occupied.size < count) occupied.add(BooleanArray(cols))
        }

        fun canPlace(r: Int, c: Int, cs: Int, rs: Int): Boolean {
            if (c + cs > cols) return false
            ensureRows(r + rs)
            for (rr in r until r + rs) {
                for (cc in c until c + cs) {
                    if (occupied[rr][cc]) return false
                }
            }
            return true
        }

        fun mark(r: Int, c: Int, cs: Int, rs: Int) {
            ensureRows(r + rs)
            for (rr in r until r + rs) {
                for (cc in c until c + cs) {
                    occupied[rr][cc] = true
                }
            }
        }

        items.forEachIndexed { idx, rawItem ->
            val cs = rawItem.colSpan.coerceIn(1, cols)
            val rs = rawItem.rowSpan.coerceIn(1, 2)
            var r = 0
            var placed = false
            while (!placed && r < 200) {
                for (c in 0..(cols - cs)) {
                    if (canPlace(r, c, cs, rs)) {
                        mark(r, c, cs, rs)
                        placements.add(PackedBentoItem(rawItem.copy(colSpan = cs, rowSpan = rs), idx, c, r, cs, rs))
                        placed = true
                        break
                    }
                }
                r++
            }
        }

        val maxRow = placements.maxOfOrNull { it.row + it.rowSpan } ?: 0
        return PackedBentoGrid(cols, maxRow, placements)
    }
}
