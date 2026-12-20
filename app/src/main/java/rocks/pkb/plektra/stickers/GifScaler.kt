package rocks.pkb.plektra.stickers

import java.io.ByteArrayOutputStream
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Shrinks an animated GIF without re-quantizing it.
 *
 * Every frame keeps its own palette, delay, transparency and disposal; only the canvas, the
 * frame rectangles and the pixel indices are scaled (nearest neighbour). Android has no GIF
 * encoder, and colour palettes would suffer from decoding to RGB and quantizing again.
 */
internal object GifScaler {

    class GifFormatException(message: String) : Exception(message)

    /** Width and height of the GIF canvas, or null when [bytes] is not a GIF. */
    fun size(bytes: ByteArray): Pair<Int, Int>? {
        if (bytes.size < 10 || !isGif(bytes)) return null
        return u16(bytes, 6) to u16(bytes, 8)
    }

    fun isGif(bytes: ByteArray): Boolean =
        bytes.size >= 6 && String(bytes, 0, 6, Charsets.US_ASCII).let { it == "GIF87a" || it == "GIF89a" }

    /**
     * The GIF scaled so that its longer side is at most [maxSide]; the same bytes when it already
     * fits. Throws [GifFormatException] for data that is not a readable GIF.
     */
    fun fitWithin(bytes: ByteArray, maxSide: Int): ByteArray {
        val (width, height) = size(bytes) ?: throw GifFormatException("Not a GIF")
        if (width <= maxSide && height <= maxSide) return bytes
        val (newWidth, newHeight) = StickerImages.fitWithin(width, height, maxSide)
        return scale(bytes, newWidth, newHeight)
    }

    /** All frames' pixel indices, as stored (for tests and checks). */
    fun frames(bytes: ByteArray): List<Frame> = Reader(bytes).let { reader ->
        val frames = mutableListOf<Frame>()
        reader.walk(onFrame = { frames += it }, onOther = { _, _ -> })
        frames
    }

    class Frame(
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int,
        val minCodeSize: Int,
        /** Packed byte of the image descriptor (local palette flag and size, interlace). */
        val packed: Int,
        val localPalette: ByteArray?,
        /** Row-major palette indices, already de-interlaced. */
        val indices: ByteArray,
    )

    private fun scale(bytes: ByteArray, newWidth: Int, newHeight: Int): ByteArray {
        val reader = Reader(bytes)
        val (width, height) = size(bytes)!!
        val sx = newWidth.toDouble() / width
        val sy = newHeight.toDouble() / height
        val out = ByteArrayOutputStream(bytes.size / 2)

        // Header, logical screen descriptor (new size) and global palette.
        out.write(bytes, 0, 6)
        writeU16(out, newWidth)
        writeU16(out, newHeight)
        out.write(bytes, 10, reader.afterGlobalPalette - 10)

        reader.walk(
            onFrame = { frame -> writeFrame(out, frame, sx, sy, newWidth, newHeight) },
            onOther = { start, end -> out.write(bytes, start, end - start) },
        )
        out.write(0x3B)
        return out.toByteArray()
    }

    private fun writeFrame(out: ByteArrayOutputStream, frame: Frame, sx: Double, sy: Double, canvasW: Int, canvasH: Int) {
        val x0 = min((frame.left * sx).roundToInt(), canvasW - 1)
        val y0 = min((frame.top * sy).roundToInt(), canvasH - 1)
        val x1 = min(max((frame.left + frame.width) * sx, 0.0).roundToInt(), canvasW)
        val y1 = min(max((frame.top + frame.height) * sy, 0.0).roundToInt(), canvasH)
        val w = max(1, x1 - x0)
        val h = max(1, y1 - y0)

        val sourceX = IntArray(w) { i ->
            (floor((x0 + i + 0.5) / sx).toInt() - frame.left).coerceIn(0, frame.width - 1)
        }
        val scaled = ByteArray(w * h)
        for (j in 0 until h) {
            val sourceY = (floor((y0 + j + 0.5) / sy).toInt() - frame.top).coerceIn(0, frame.height - 1)
            val row = sourceY * frame.width
            for (i in 0 until w) scaled[j * w + i] = frame.indices[row + sourceX[i]]
        }

        out.write(0x2C)
        writeU16(out, x0)
        writeU16(out, y0)
        writeU16(out, w)
        writeU16(out, h)
        out.write(frame.packed and INTERLACE_FLAG.inv())
        frame.localPalette?.let { out.write(it) }
        out.write(frame.minCodeSize)
        writeSubBlocks(out, Lzw.encode(scaled, frame.minCodeSize))
    }

    private class Reader(private val bytes: ByteArray) {
        val afterGlobalPalette: Int

        init {
            if (!isGif(bytes) || bytes.size < 13) throw GifFormatException("Not a GIF")
            val packed = bytes[10].toInt() and 0xFF
            afterGlobalPalette = 13 + if (packed and 0x80 != 0) 3 * (1 shl ((packed and 7) + 1)) else 0
            if (afterGlobalPalette > bytes.size) throw GifFormatException("Truncated palette")
        }

        /** Calls [onFrame] for every image and [onOther] with the byte range of every extension. */
        fun walk(onFrame: (Frame) -> Unit, onOther: (Int, Int) -> Unit) {
            var pos = afterGlobalPalette
            while (pos < bytes.size) {
                when (bytes[pos].toInt() and 0xFF) {
                    0x3B -> return
                    0x21 -> {
                        val start = pos
                        val label = byte(pos + 1)
                        pos = skipSubBlocks(pos + 2)
                        // Plain text extensions draw on the canvas at its old size: leave them out.
                        if (label != 0x01) onOther(start, pos)
                    }
                    0x2C -> pos = readFrame(pos, onFrame)
                    else -> throw GifFormatException("Unknown block at $pos")
                }
            }
            // A missing trailer is common enough to accept.
        }

        private fun readFrame(start: Int, onFrame: (Frame) -> Unit): Int {
            if (start + 10 > bytes.size) throw GifFormatException("Truncated image")
            val left = u16(bytes, start + 1)
            val top = u16(bytes, start + 3)
            val width = u16(bytes, start + 5)
            val height = u16(bytes, start + 7)
            val packed = byte(start + 9)
            var pos = start + 10
            val localPalette = if (packed and 0x80 != 0) {
                val length = 3 * (1 shl ((packed and 7) + 1))
                if (pos + length > bytes.size) throw GifFormatException("Truncated palette")
                bytes.copyOfRange(pos, pos + length).also { pos += length }
            } else null
            val minCodeSize = byte(pos)
            if (minCodeSize !in 2..8) throw GifFormatException("Bad LZW code size $minCodeSize")
            val dataStart = pos + 1
            val end = skipSubBlocks(dataStart)
            if (width == 0 || height == 0) return end

            val data = joinSubBlocks(dataStart)
            val decoded = Lzw.decode(data, minCodeSize, width * height)
            val indices = if (packed and INTERLACE_FLAG != 0) deinterlace(decoded, width, height) else decoded
            onFrame(Frame(left, top, width, height, minCodeSize, packed, localPalette, indices))
            return end
        }

        private fun byte(pos: Int): Int {
            if (pos >= bytes.size) throw GifFormatException("Truncated at $pos")
            return bytes[pos].toInt() and 0xFF
        }

        private fun skipSubBlocks(from: Int): Int {
            var pos = from
            while (true) {
                val length = byte(pos)
                pos += 1 + length
                if (length == 0) return pos
            }
        }

        private fun joinSubBlocks(from: Int): ByteArray {
            val out = ByteArrayOutputStream()
            var pos = from
            while (true) {
                val length = byte(pos)
                if (length == 0) return out.toByteArray()
                if (pos + 1 + length > bytes.size) throw GifFormatException("Truncated data")
                out.write(bytes, pos + 1, length)
                pos += 1 + length
            }
        }
    }

    private fun deinterlace(data: ByteArray, width: Int, height: Int): ByteArray {
        val out = ByteArray(width * height)
        var row = 0
        for ((startRow, step) in listOf(0 to 8, 4 to 8, 2 to 4, 1 to 2)) {
            var y = startRow
            while (y < height) {
                System.arraycopy(data, row * width, out, y * width, width)
                row++
                y += step
            }
        }
        return out
    }

    private fun writeSubBlocks(out: ByteArrayOutputStream, data: ByteArray) {
        var pos = 0
        while (pos < data.size) {
            val length = min(255, data.size - pos)
            out.write(length)
            out.write(data, pos, length)
            pos += length
        }
        out.write(0)
    }

    private fun u16(bytes: ByteArray, pos: Int): Int =
        (bytes[pos].toInt() and 0xFF) or ((bytes[pos + 1].toInt() and 0xFF) shl 8)

    private fun writeU16(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value shr 8) and 0xFF)
    }

    private const val INTERLACE_FLAG = 0x40

    /** GIF's variable-width LZW. */
    internal object Lzw {
        private const val MAX_CODES = 4096

        /** [pixelCount] indices; missing data is filled with 0 as browsers do. */
        fun decode(data: ByteArray, minCodeSize: Int, pixelCount: Int): ByteArray {
            val out = ByteArray(pixelCount)
            var outPos = 0
            val clear = 1 shl minCodeSize
            val end = clear + 1
            val prefix = IntArray(MAX_CODES)
            val suffix = ByteArray(MAX_CODES)
            for (i in 0 until clear) suffix[i] = i.toByte()
            val stack = ByteArray(MAX_CODES + 1)

            var codeSize = minCodeSize + 1
            var nextCode = end + 1
            var previous = -1
            var bitBuffer = 0
            var bitCount = 0
            var dataPos = 0

            while (outPos < pixelCount) {
                while (bitCount < codeSize) {
                    if (dataPos >= data.size) return out
                    bitBuffer = bitBuffer or ((data[dataPos++].toInt() and 0xFF) shl bitCount)
                    bitCount += 8
                }
                val code = bitBuffer and ((1 shl codeSize) - 1)
                bitBuffer = bitBuffer ushr codeSize
                bitCount -= codeSize

                if (code == clear) {
                    codeSize = minCodeSize + 1
                    nextCode = end + 1
                    previous = -1
                    continue
                }
                if (code == end) break

                val firstOfEntry: Byte
                if (previous == -1) {
                    if (code >= clear) throw GifFormatException("Bad first code")
                    out[outPos++] = code.toByte()
                    previous = code
                    continue
                }
                val known = code < nextCode
                if (!known && code != nextCode) throw GifFormatException("Bad code $code")
                // Write the entry for code (or previous + its own first byte).
                var c = if (known) code else previous
                var top = 0
                while (c >= clear) {
                    stack[top++] = suffix[c]
                    c = prefix[c]
                }
                stack[top++] = suffix[c]
                firstOfEntry = suffix[c]
                while (top > 0 && outPos < pixelCount) out[outPos++] = stack[--top]
                // A code not yet in the table is previous + the first byte of previous.
                if (!known && outPos < pixelCount) out[outPos++] = firstOfEntry

                if (nextCode < MAX_CODES) {
                    prefix[nextCode] = previous
                    suffix[nextCode] = firstOfEntry
                    nextCode++
                    if (nextCode == (1 shl codeSize) && codeSize < 12) codeSize++
                }
                previous = code
            }
            return out
        }

        fun encode(indices: ByteArray, minCodeSize: Int): ByteArray {
            val out = ByteArrayOutputStream(indices.size / 2 + 16)
            val clear = 1 shl minCodeSize
            val end = clear + 1
            var bitBuffer = 0L
            var bitCount = 0
            var codeSize = minCodeSize + 1

            fun emit(code: Int) {
                bitBuffer = bitBuffer or (code.toLong() shl bitCount)
                bitCount += codeSize
                while (bitCount >= 8) {
                    out.write((bitBuffer and 0xFF).toInt())
                    bitBuffer = bitBuffer ushr 8
                    bitCount -= 8
                }
            }

            // Dictionary: (prefix code shl 8 | next byte) -> code.
            val table = HashMap<Int, Int>(MAX_CODES * 2)
            var nextCode = end + 1
            emit(clear)
            if (indices.isEmpty()) {
                emit(end)
            } else {
                var current = (indices[0].toInt() and 0xFF) and (clear - 1)
                for (k in 1 until indices.size) {
                    val b = (indices[k].toInt() and 0xFF) and (clear - 1)
                    val key = (current shl 8) or b
                    val found = table[key]
                    if (found != null) {
                        current = found
                        continue
                    }
                    emit(current)
                    if (nextCode < MAX_CODES) {
                        table[key] = nextCode++
                        // The decoder widens one code later than it adds the entry.
                        if (nextCode > (1 shl codeSize) && codeSize < 12) codeSize++
                    } else {
                        emit(clear)
                        table.clear()
                        nextCode = end + 1
                        codeSize = minCodeSize + 1
                    }
                    current = b
                }
                emit(current)
                emit(end)
            }
            if (bitCount > 0) out.write((bitBuffer and 0xFF).toInt())
            return out.toByteArray()
        }
    }
}
