package com.qsstudio.app.config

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
/**
 * Optional per-tile appearance & placement overrides.
 * Every field defaults to "inherit global" so untouched tiles stay lightweight and compact.
 */
data class TileStyle(
    val customLabel: String = "",
    val showLabel: Int = -1,          // -1 = inherit global, 0 = hide, 1 = show
    val showSubtitle: Int = -1,       // -1 = inherit global, 0 = hide, 1 = show
    val radiusDp: Int = -1,           // -1 = inherit, 0..999 (999 = circle/pill)
    val iconSizeDp: Int = -1,         // -1 = inherit, 12..38
    val badgeSizeDp: Int = -1,        // -1 = inherit, 26..68
    val titleSizeSp: Int = -1,        // -1 = inherit, 8..22
    val subtitleSizeSp: Int = -1,     // -1 = inherit, 8..18
    val activeBgHex: String = "",
    val inactiveBgHex: String = "",
    val activeIconHex: String = "",
    val inactiveIconHex: String = "",
    val bgAlpha: Int = -1,            // -1 = inherit, 0..255
    val borderWidthDp: Int = 0,       // 0 = none (default borderless), 1..4 = custom border
    val borderHex: String = "",
    val page: Int = -1                // -1 = auto-pack, 0..4 = preferred page index
) {
    val isEmpty: Boolean
        get() = customLabel.isEmpty() && showLabel == -1 && showSubtitle == -1 &&
            radiusDp == -1 && iconSizeDp == -1 && badgeSizeDp == -1 &&
            titleSizeSp == -1 && subtitleSizeSp == -1 &&
            activeBgHex.isEmpty() && inactiveBgHex.isEmpty() &&
            activeIconHex.isEmpty() && inactiveIconHex.isEmpty() &&
            bgAlpha == -1 && borderWidthDp == 0 && borderHex.isEmpty() && page == -1

    fun toJson(): JSONObject = JSONObject().apply {
        if (customLabel.isNotEmpty()) put("lbl", customLabel)
        if (showLabel != -1) put("sl", showLabel)
        if (showSubtitle != -1) put("ss", showSubtitle)
        if (radiusDp != -1) put("r", radiusDp)
        if (iconSizeDp != -1) put("is", iconSizeDp)
        if (badgeSizeDp != -1) put("bs", badgeSizeDp)
        if (titleSizeSp != -1) put("ts", titleSizeSp)
        if (subtitleSizeSp != -1) put("sts", subtitleSizeSp)
        if (activeBgHex.isNotEmpty()) put("abg", activeBgHex)
        if (inactiveBgHex.isNotEmpty()) put("ibg", inactiveBgHex)
        if (activeIconHex.isNotEmpty()) put("aic", activeIconHex)
        if (inactiveIconHex.isNotEmpty()) put("iic", inactiveIconHex)
        if (bgAlpha != -1) put("ba", bgAlpha)
        if (borderWidthDp > 0) put("bw", borderWidthDp)
        if (borderHex.isNotEmpty()) put("bc", borderHex)
        if (page >= 0) put("pg", page)
    }

    companion object {
        fun fromJson(o: JSONObject?): TileStyle? {
            o ?: return null
            val st = TileStyle(
                customLabel = o.optString("lbl", "").trim(),
                showLabel = o.optInt("sl", -1).coerceIn(-1, 1),
                showSubtitle = o.optInt("ss", -1).coerceIn(-1, 1),
                radiusDp = o.optInt("r", -1).let { if (it < 0) -1 else it.coerceIn(0, 999) },
                iconSizeDp = o.optInt("is", -1).let { if (it < 0) -1 else it.coerceIn(12, 38) },
                badgeSizeDp = o.optInt("bs", -1).let { if (it < 0) -1 else it.coerceIn(26, 68) },
                titleSizeSp = o.optInt("ts", -1).let { if (it < 0) -1 else it.coerceIn(8, 22) },
                subtitleSizeSp = o.optInt("sts", -1).let { if (it < 0) -1 else it.coerceIn(8, 18) },
                activeBgHex = o.optString("abg", "").trim(),
                inactiveBgHex = o.optString("ibg", "").trim(),
                activeIconHex = o.optString("aic", "").trim(),
                inactiveIconHex = o.optString("iic", "").trim(),
                bgAlpha = o.optInt("ba", -1).let { if (it < 0) -1 else it.coerceIn(0, 255) },
                borderWidthDp = o.optInt("bw", 0).coerceIn(0, 4),
                borderHex = o.optString("bc", "").trim(),
                page = o.optInt("pg", -1).let { if (it < 0) -1 else it.coerceIn(0, 4) }
            )
            return if (st.isEmpty) null else st
        }
    }
}

data class BentoItem(
    val id: String,
    val colSpan: Int = 1,
    val rowSpan: Int = 1,
    val style: TileStyle? = null
) {
    val isMedia: Boolean get() = id == ID_MEDIA
    val isVolume: Boolean get() = id == ID_VOLUME
    val isBrightness: Boolean get() = id == ID_BRIGHTNESS
    val isRinger: Boolean get() = id == ID_RINGER
    val isConnectivity: Boolean get() = id == ID_CONNECTIVITY
    val isAutoBrightness: Boolean get() = id == ID_AUTO_BRIGHTNESS
    val isVolumeMute: Boolean get() = id == ID_VOLUME_MUTE
    val isSlider: Boolean get() = isVolume || isBrightness
    val isWidget: Boolean get() = isMedia || isSlider || isRinger || isAutoBrightness || isVolumeMute || isConnectivity

    fun normalized(maxCols: Int = 4): BentoItem = copy(
        colSpan = colSpan.coerceIn(1, maxCols),
        rowSpan = rowSpan.coerceIn(1, 4)
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("cs", colSpan)
        put("rs", rowSpan)
        if (style != null && !style.isEmpty) {
            put("st", style.toJson())
        }
    }

    companion object {
        const val ID_MEDIA = "media"
        const val ID_VOLUME = "slider_volume"
        const val ID_BRIGHTNESS = "slider_brightness"
        const val ID_RINGER = "control:ringer"
        const val ID_CONNECTIVITY = "control:connectivity"
        const val ID_AUTO_BRIGHTNESS = "control:auto_brightness"
        const val ID_VOLUME_MUTE = "control:volume_mute"

        fun fromJson(obj: JSONObject): BentoItem? {
            val id = obj.optString("id", "").trim()
            if (id.isEmpty()) return null
            val cs = obj.optInt("cs", 1).coerceIn(1, 5)
            val rs = obj.optInt("rs", 1).coerceIn(1, 4)
            val st = TileStyle.fromJson(obj.optJSONObject("st"))
            return BentoItem(id, cs, rs, st)
        }

        fun allowedSizesFor(item: BentoItem): List<Pair<Int, Int>> = when {
            item.isConnectivity -> listOf(
                2 to 2, 4 to 2
            )
            item.isMedia -> listOf(
                1 to 1, 2 to 1, 1 to 2, 2 to 2, 4 to 1, 4 to 2, 4 to 4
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
            "quickshare" -> "quickshare"
            else -> if (s.startsWith("custom(")) {
                if (s.contains("sharingtileservice") || s.contains("nearby.sharing") || s.contains("quickshare")) {
                    "quickshare"
                } else {
                    val cls = s.substringAfterLast(".").removeSuffix(")")
                    if (cls.isNotBlank()) "custom_cls:$cls" else s
                }
            } else s
        }

        fun friendlyName(id: String): String {
            return when (id.lowercase()) {
                ID_MEDIA -> "Media Player"
                ID_VOLUME -> "Volume Slider"
                ID_BRIGHTNESS -> "Brightness Slider"
                ID_RINGER -> "Ringer Mode"
                ID_CONNECTIVITY -> "Connectivity"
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

        /** Default AxionOS 2.8 double-swipe full QS layout (7x4 Page 1 + overflow on Page 2). */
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
                BentoItem("airplane", 1, 1),
                BentoItem("cast", 1, 1),
                BentoItem("dnd", 1, 1),
                BentoItem("rotation", 1, 1),
                BentoItem("flashlight", 1, 1),
                BentoItem("alarm", 1, 1),
                BentoItem("screenrecord", 1, 1),
                BentoItem("night", 1, 1),
                BentoItem("reduce_brightness", 1, 1),
                BentoItem(ID_RINGER, 3, 1),
                BentoItem("dark", 1, 1)
            )
            val usedKeys = core.map { canonicalKey(it.id) }.toMutableSet()
            val extras = if (availableSpecs.isNotEmpty()) availableSpecs else listOf(
                "cameratoggle", "location", "mictoggle", "saver", "sync", "qr_code_scanner", "controls", "wallet"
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
 * Supports both continuous grids (pack) and horizontal swipeable pages (packPaged).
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
            val rs = rawItem.rowSpan.coerceIn(1, 4)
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

    /**
     * Packs items cleanly into fixed-height horizontal pages (maxRowsPerPage rows per page, 3..7).
     * Honors optional per-tile TileStyle.page preference; overflow flows cleanly to subsequent pages.
     */
    fun packPaged(items: List<BentoItem>, columns: Int, maxRowsPerPage: Int): List<PackedBentoGrid> {
        val cols = columns.coerceIn(3, 10)
        val maxRows = maxRowsPerPage.coerceIn(2, 8)
        if (items.isEmpty()) return listOf(PackedBentoGrid(cols, 0, emptyList()))

        class PageBuf {
            val occ = Array(maxRows) { BooleanArray(cols) }
            val list = mutableListOf<PackedBentoItem>()
            fun tryPlace(item: BentoItem, origIndex: Int, cs: Int, rs: Int): Boolean {
                val effRs = rs.coerceAtMost(maxRows)
                for (r in 0..(maxRows - effRs)) {
                    for (c in 0..(cols - cs)) {
                        var ok = true
                        for (rr in r until r + effRs) {
                            for (cc in c until c + cs) {
                                if (occ[rr][cc]) { ok = false; break }
                            }
                            if (!ok) break
                        }
                        if (ok) {
                            for (rr in r until r + effRs) {
                                for (cc in c until c + cs) occ[rr][cc] = true
                            }
                            list.add(PackedBentoItem(item.copy(colSpan = cs, rowSpan = effRs), origIndex, c, r, cs, effRs))
                            return true
                        }
                    }
                }
                return false
            }
        }

        val pages = mutableListOf<PageBuf>()
        fun ensurePage(idx: Int): PageBuf {
            while (pages.size <= idx) pages.add(PageBuf())
            return pages[idx]
        }

        // First place items that requested an explicit page so their slot is honored cleanly
        val pinned = items.mapIndexedNotNull { idx, it ->
            val p = it.style?.page ?: -1
            if (p >= 0) idx to it else null
        }
        val auto = items.mapIndexedNotNull { idx, it ->
            val p = it.style?.page ?: -1
            if (p < 0) idx to it else null
        }

        for ((idx, raw) in pinned) {
            val cs = raw.colSpan.coerceIn(1, cols)
            val rs = raw.rowSpan.coerceIn(1, 4)
            var pg = (raw.style?.page ?: 0).coerceIn(0, 8)
            while (pg < 12) {
                if (ensurePage(pg).tryPlace(raw, idx, cs, rs)) break
                pg++
            }
        }

        var cursorPage = 0
        for ((idx, raw) in auto) {
            val cs = raw.colSpan.coerceIn(1, cols)
            val rs = raw.rowSpan.coerceIn(1, 4)
            var pg = cursorPage
            while (pg < 16) {
                if (ensurePage(pg).tryPlace(raw, idx, cs, rs)) {
                    cursorPage = pg
                    break
                }
                pg++
            }
        }

        // Drop trailing empty pages if any
        val nonEmpty = pages.filter { it.list.isNotEmpty() }
        if (nonEmpty.isEmpty()) return listOf(PackedBentoGrid(cols, 0, emptyList()))
        return nonEmpty.map { buf ->
            val totalR = buf.list.maxOfOrNull { it.row + it.rowSpan } ?: 0
            PackedBentoGrid(cols, totalR, buf.list)
        }
    }
}
