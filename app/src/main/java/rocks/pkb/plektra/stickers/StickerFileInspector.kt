package rocks.pkb.plektra.stickers

/**
 * Describes a picture file from its bytes alone: the real format, and for PNG and WebP every
 * chunk in order with the details that decide how transparency is stored. Used by the sticker
 * receiving lab to compare what other keyboards send with what Plektra sends.
 */
internal object StickerFileInspector {

    fun format(bytes: ByteArray): String = when {
        bytes.startsWith(PNG_SIGNATURE) -> "PNG"
        bytes.size >= 12 && ascii(bytes, 0, 4) == "RIFF" && ascii(bytes, 8, 4) == "WEBP" -> "WebP"
        bytes.size >= 6 && ascii(bytes, 0, 3) == "GIF" -> "GIF"
        bytes.size >= 3 && u8(bytes, 0) == 0xFF && u8(bytes, 1) == 0xD8 && u8(bytes, 2) == 0xFF -> "JPEG"
        bytes.size >= 12 && ascii(bytes, 4, 4) == "ftyp" -> "ISO-BMFF (${ascii(bytes, 8, 4)})"
        else -> "không rõ"
    }

    /** One line per fact, starting with the format; never throws. */
    fun describe(bytes: ByteArray): List<String> {
        val lines = mutableListOf(
            "Định dạng thật: ${format(bytes)} · ${bytes.size} byte",
            "16 byte đầu: " + bytes.take(16).joinToString(" ") { "%02X".format(it.toInt() and 0xFF) },
        )
        runCatching {
            when (format(bytes)) {
                "PNG" -> lines += png(bytes)
                "WebP" -> lines += webp(bytes)
                "GIF" -> lines += gif(bytes)
                "JPEG" -> lines += jpeg(bytes)
            }
        }.onFailure { lines += "Lỗi đọc cấu trúc: ${it.message}" }
        return lines
    }

    // ---- PNG ----

    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    fun png(bytes: ByteArray): List<String> {
        val lines = mutableListOf<String>()
        val chunks = mutableListOf<String>()
        var pos = 8
        while (pos + 8 <= bytes.size) {
            val length = u32be(bytes, pos)
            val type = ascii(bytes, pos + 4, 4)
            val data = pos + 8
            if (length < 0 || data + length > bytes.size) {
                chunks += "$type(hỏng: dài $length)"
                break
            }
            chunks += "$type($length)"
            when (type) {
                "IHDR" -> {
                    val colorType = u8(bytes, data + 9)
                    lines += "IHDR: ${u32be(bytes, data)}×${u32be(bytes, data + 4)}, bit depth ${u8(bytes, data + 8)}, " +
                        "color type $colorType (${PNG_COLOR_TYPES[colorType] ?: "?"}), " +
                        "interlace ${u8(bytes, data + 12)}"
                }
                "sRGB" -> lines += "sRGB: rendering intent ${u8(bytes, data)}"
                "gAMA" -> lines += "gAMA: ${u32be(bytes, data) / 100000.0}"
                "iCCP" -> lines += "iCCP: profile \"${latin1Until0(bytes, data, length)}\""
                "tRNS" -> lines += "tRNS: $length byte"
                "pHYs" -> lines += "pHYs: ${u32be(bytes, data)}×${u32be(bytes, data + 4)} đơn vị ${u8(bytes, data + 8)}"
                "cHRM" -> lines += "cHRM: có"
                "acTL" -> lines += "acTL (APNG): ${u32be(bytes, data)} khung, lặp ${u32be(bytes, data + 4)}"
                "tEXt", "iTXt", "zTXt" -> lines += "$type: key \"${latin1Until0(bytes, data, length)}\""
                "eXIf" -> lines += "eXIf: $length byte"
            }
            pos = data + length + 4
            if (type == "IEND") break
        }
        if (pos < bytes.size) chunks += "(+${bytes.size - pos} byte sau IEND)"
        lines += "Chunk PNG: " + chunks.joinToString(" ")
        return lines
    }

    private val PNG_COLOR_TYPES = mapOf(
        0 to "xám", 2 to "RGB", 3 to "bảng màu", 4 to "xám + alpha", 6 to "RGBA",
    )

    // ---- WebP ----

    fun webp(bytes: ByteArray): List<String> {
        val lines = mutableListOf("RIFF khai báo ${u32le(bytes, 4) + 8} byte")
        val chunks = mutableListOf<String>()
        var pos = 12
        var frames = 0
        while (pos + 8 <= bytes.size) {
            val type = ascii(bytes, pos, 4)
            val length = u32le(bytes, pos + 4)
            val data = pos + 8
            if (length < 0 || data + length > bytes.size) {
                chunks += "$type(hỏng: dài $length)"
                break
            }
            chunks += "$type($length)"
            when (type) {
                "VP8X" -> {
                    val flags = u8(bytes, data)
                    val named = listOfNotNull(
                        "ICC".takeIf { flags and 0x20 != 0 },
                        "alpha".takeIf { flags and 0x10 != 0 },
                        "EXIF".takeIf { flags and 0x08 != 0 },
                        "XMP".takeIf { flags and 0x04 != 0 },
                        "động".takeIf { flags and 0x02 != 0 },
                    )
                    lines += "VP8X: cờ 0x%02X (%s), canvas %d×%d".format(
                        flags, named.joinToString(", ").ifEmpty { "không cờ nào" },
                        u24le(bytes, data + 4) + 1, u24le(bytes, data + 7) + 1,
                    )
                }
                "VP8L" -> {
                    // Signature 0x2F, then 14 bits width-1, 14 bits height-1, 1 bit alpha_is_used, 3 bits version.
                    val bits = u32le(bytes, data + 1).toLong() and 0xFFFFFFFFL
                    val width = (bits and 0x3FFF).toInt() + 1
                    val height = ((bits shr 14) and 0x3FFF).toInt() + 1
                    val alpha = (bits shr 28) and 1
                    lines += "VP8L (lossless): $width×$height, alpha_is_used $alpha, version ${(bits shr 29) and 7}"
                }
                "VP8 " -> {
                    val width = u16le(bytes, data + 6) and 0x3FFF
                    val height = u16le(bytes, data + 8) and 0x3FFF
                    lines += "VP8 (nén mất): $width×$height"
                }
                "ALPH" -> {
                    val header = u8(bytes, data)
                    lines += "ALPH: nén ${header and 3} (${if (header and 3 == 1) "lossless" else "không nén"}), " +
                        "lọc ${(header shr 2) and 3}, tiền xử lý ${(header shr 4) and 3}"
                }
                "ICCP" -> lines += "ICCP: $length byte"
                "ANIM" -> lines += "ANIM: lặp ${u16le(bytes, data + 4)}"
                "ANMF" -> frames++
            }
            pos = data + length + (length and 1)
        }
        if (frames > 0) lines += "ANMF: $frames khung"
        lines += "Chunk WebP: " + chunks.joinToString(" ")
        return lines
    }

    // ---- GIF ----

    fun gif(bytes: ByteArray): List<String> {
        val frames = GifScaler.frames(bytes)
        var transparent = false
        var pos = 0
        while (pos + 3 < bytes.size) {
            if (u8(bytes, pos) == 0x21 && u8(bytes, pos + 1) == 0xF9 && u8(bytes, pos + 2) == 4 &&
                (u8(bytes, pos + 3) and 1) == 1
            ) {
                transparent = true
                break
            }
            pos++
        }
        return listOf(
            "GIF ${ascii(bytes, 3, 3)}: ${u16le(bytes, 6)}×${u16le(bytes, 8)}, ${frames.size} khung, " +
                "màu trong suốt: ${if (transparent) "có" else "không"}",
        )
    }

    // ---- JPEG ----

    private fun jpeg(bytes: ByteArray): List<String> {
        var pos = 2
        while (pos + 9 < bytes.size && u8(bytes, pos) == 0xFF) {
            val marker = u8(bytes, pos + 1)
            val length = u16be(bytes, pos + 2)
            if (marker in 0xC0..0xC3) {
                return listOf("JPEG: ${u16be(bytes, pos + 7)}×${u16be(bytes, pos + 5)} (không có alpha)")
            }
            pos += 2 + length
        }
        return listOf("JPEG: không thấy kích thước")
    }

    // ---- Pixels ----

    /** What the decoded pixels show: transparency, square frame, padding around the subject. */
    data class PixelReport(
        val width: Int,
        val height: Int,
        val clearShare: Float,
        val partlyClearShare: Float,
        /** Left, top, right, bottom of the visible pixels, or null when all are transparent. */
        val subject: IntArray?,
        val corners: List<Int>,
    ) {
        fun lines(): List<String> {
            val lines = mutableListOf(
                "Điểm ảnh: $width×$height, ${if (width == height) "vuông" else "KHÔNG vuông"}, " +
                    "trong suốt hoàn toàn ${percent(clearShare)}, bán trong suốt ${percent(partlyClearShare)}",
                "Màu 4 góc (ARGB): " + corners.joinToString(" ") { "%08X".format(it) },
            )
            lines += subject?.let { (l, t, r, b) ->
                "Chủ thể: ${r - l + 1}×${b - t + 1} tại ($l,$t); đệm trong suốt trái $l, trên $t, " +
                    "phải ${width - 1 - r}, dưới ${height - 1 - b} px"
            } ?: "Chủ thể: không có (trong suốt hết)"
            return lines
        }

        private fun percent(share: Float) = "%.1f%%".format(share * 100)
    }

    fun pixels(argb: IntArray, width: Int, height: Int): PixelReport {
        var clear = 0
        var partly = 0
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) for (x in 0 until width) {
            val alpha = argb[y * width + x] ushr 24
            when {
                alpha == 0 -> clear++
                alpha < 255 -> partly++
            }
            if (alpha > 0) {
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
        }
        val total = (width * height).coerceAtLeast(1).toFloat()
        val corners = if (argb.isEmpty()) emptyList() else listOf(
            argb[0], argb[width - 1], argb[(height - 1) * width], argb[height * width - 1],
        )
        return PixelReport(
            width, height, clear / total, partly / total,
            if (right < 0) null else intArrayOf(left, top, right, bottom), corners,
        )
    }

    // ---- Bytes ----

    private fun ByteArray.startsWith(prefix: ByteArray) =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

    private fun u8(b: ByteArray, i: Int) = if (i in b.indices) b[i].toInt() and 0xFF else 0
    private fun u16le(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8)
    private fun u16be(b: ByteArray, i: Int) = (u8(b, i) shl 8) or u8(b, i + 1)
    private fun u24le(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8) or (u8(b, i + 2) shl 16)
    private fun u32le(b: ByteArray, i: Int) = u24le(b, i) or (u8(b, i + 3) shl 24)
    private fun u32be(b: ByteArray, i: Int) = (u8(b, i) shl 24) or (u8(b, i + 1) shl 16) or (u8(b, i + 2) shl 8) or u8(b, i + 3)

    private fun ascii(b: ByteArray, from: Int, count: Int): String =
        (from until (from + count).coerceAtMost(b.size)).map { (b[it].toInt() and 0xFF).toChar() }.joinToString("")

    private fun latin1Until0(b: ByteArray, from: Int, max: Int): String {
        val end = (from until (from + max).coerceAtMost(b.size)).firstOrNull { b[it].toInt() == 0 } ?: (from + max).coerceAtMost(b.size)
        return String(b, from, (end - from).coerceAtLeast(0), Charsets.ISO_8859_1)
    }
}
