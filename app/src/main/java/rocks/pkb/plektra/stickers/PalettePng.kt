package rocks.pkb.plektra.stickers

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * A palette PNG (colour type 3) with per-colour transparency, laid out like the stickers Gboard
 * sends: IHDR PLTE tRNS IDAT IEND and nothing else. Colours with transparency come first so the
 * tRNS chunk stays short.
 *
 * Colours: pixels under alpha 8 become colour 0, fully transparent; the rest are grouped by
 * 5 bits of red, green and blue and 3 bits of alpha, the groups are split into 255 boxes by
 * median cut (each box gives its average colour), and every pixel takes the nearest colour.
 */
internal object PalettePng {

    /** [maxColours] counts the transparent colour too: 2–256. */
    fun encode(argb: IntArray, width: Int, height: Int, maxColours: Int = 256): ByteArray {
        require(argb.size == width * height && width > 0 && height > 0)
        val (palette, indexOf) = quantize(argb, maxColours.coerceIn(2, 256) - 1)
        val indices = ByteArray(argb.size) { indexOf(argb[it]).toByte() }

        // Rows with filter byte 0 (none).
        val raw = ByteArray(height * (width + 1))
        for (y in 0 until height) {
            System.arraycopy(indices, y * width, raw, y * (width + 1) + 1, width)
        }
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        deflater.setInput(raw)
        deflater.finish()
        val compressed = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (!deflater.finished()) compressed.write(buffer, 0, deflater.deflate(buffer))
        deflater.end()

        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        chunk(out, "IHDR", ByteArrayOutputStream().apply {
            u32(this, width)
            u32(this, height)
            write(8) // bit depth
            write(3) // colour type: palette
            write(0)
            write(0)
            write(0)
        }.toByteArray())
        chunk(out, "PLTE", ByteArray(palette.size * 3).also { bytes ->
            palette.forEachIndexed { i, colour ->
                bytes[i * 3] = (colour shr 16).toByte()
                bytes[i * 3 + 1] = (colour shr 8).toByte()
                bytes[i * 3 + 2] = colour.toByte()
            }
        })
        val translucent = palette.indexOfLast { (it ushr 24) < 255 } + 1
        if (translucent > 0) {
            chunk(out, "tRNS", ByteArray(translucent) { (palette[it] ushr 24).toByte() })
        }
        chunk(out, "IDAT", compressed.toByteArray())
        chunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    /** The palette (ARGB, translucent colours first, colour 0 fully clear) and the pixel → index map. */
    internal fun quantize(argb: IntArray, boxCount: Int = 255): Pair<List<Int>, (Int) -> Int> {
        // Histogram of 5-bit RGB + 3-bit alpha groups, with the exact average colour of each.
        val buckets = 1 shl 18
        val count = IntArray(buckets)
        val sums = Array(4) { LongArray(buckets) }
        for (pixel in argb) {
            val a = pixel ushr 24
            if (a < CLEAR_BELOW) continue
            val key = key(pixel)
            count[key]++
            sums[0][key] += a.toLong()
            sums[1][key] += ((pixel shr 16) and 0xFF).toLong()
            sums[2][key] += ((pixel shr 8) and 0xFF).toLong()
            sums[3][key] += (pixel and 0xFF).toLong()
        }
        val keys = (0 until buckets).filter { count[it] > 0 }
        // Channel values per group: alpha counts double, as in [nearest].
        val channel = Array(4) { c -> IntArray(keys.size) { i -> (sums[c][keys[i]] / count[keys[i]]).toInt() } }
        val weight = IntArray(keys.size) { count[keys[it]] }

        // Median cut: split the box with the widest spread until there are 255 boxes.
        val boxes = mutableListOf((0 until keys.size).toMutableList())
        fun spread(box: List<Int>, c: Int): Int {
            var low = Int.MAX_VALUE
            var high = Int.MIN_VALUE
            for (i in box) {
                val v = channel[c][i]
                if (v < low) low = v
                if (v > high) high = v
            }
            return (high - low) * if (c == 0) 2 else 1
        }
        while (keys.isNotEmpty() && boxes.size < boxCount) {
            var bestBox = -1
            var bestAxis = 0
            var bestSpread = 0
            boxes.forEachIndexed { b, box ->
                if (box.size < 2) return@forEachIndexed
                for (c in 0 until 4) {
                    val s = spread(box, c)
                    if (s > bestSpread) {
                        bestSpread = s
                        bestBox = b
                        bestAxis = c
                    }
                }
            }
            if (bestBox < 0) break
            val box = boxes[bestBox].sortedBy { channel[bestAxis][it] }
            val half = box.sumOf { weight[it].toLong() } / 2
            var running = 0L
            var cut = 1
            for (j in box.indices) {
                running += weight[box[j]]
                if (running >= half) {
                    cut = (j + 1).coerceIn(1, box.size - 1)
                    break
                }
            }
            boxes[bestBox] = box.subList(0, cut).toMutableList()
            boxes += box.subList(cut, box.size).toMutableList()
        }
        val colours = boxes.filter { it.isNotEmpty() }.map { box ->
            val total = box.sumOf { weight[it].toLong() }.coerceAtLeast(1)
            val mean = IntArray(4) { c -> (box.sumOf { channel[c][it].toLong() * weight[it] } / total).toInt() }
            (mean[0] shl 24) or (mean[1] shl 16) or (mean[2] shl 8) or mean[3]
        }
        // Colour 0 is clear, then translucent colours, then opaque ones.
        val palette = listOf(0) + colours.sortedBy { if ((it ushr 24) < 255) 0 else 1 }
        val cache = HashMap<Int, Int>()
        val mapper: (Int) -> Int = { pixel ->
            if ((pixel ushr 24) < CLEAR_BELOW) 0
            else cache.getOrPut(key(pixel)) { nearest(palette, pixel) }
        }
        return palette to mapper
    }

    /** Colours in the PLTE chunk of a PNG made by [encode] (it follows the 25-byte IHDR). */
    fun colourCount(png: ByteArray): Int {
        if (png.size < 41 || String(png, 37, 4, Charsets.US_ASCII) != "PLTE") return 0
        val length = ((png[33].toInt() and 0xFF) shl 24) or ((png[34].toInt() and 0xFF) shl 16) or
            ((png[35].toInt() and 0xFF) shl 8) or (png[36].toInt() and 0xFF)
        return length / 3
    }

    private const val CLEAR_BELOW = 8

    private fun key(pixel: Int): Int =
        (((pixel ushr 24) shr 5) shl 15) or (((pixel shr 19) and 31) shl 10) or
            (((pixel shr 11) and 31) shl 5) or ((pixel shr 3) and 31)

    private fun nearest(palette: List<Int>, pixel: Int): Int {
        var best = 1
        var bestDistance = Long.MAX_VALUE
        for (i in 1 until palette.size) {
            val colour = palette[i]
            val da = ((pixel ushr 24) - (colour ushr 24)).toLong()
            val dr = (((pixel shr 16) and 0xFF) - ((colour shr 16) and 0xFF)).toLong()
            val dg = (((pixel shr 8) and 0xFF) - ((colour shr 8) and 0xFF)).toLong()
            val db = ((pixel and 0xFF) - (colour and 0xFF)).toLong()
            val distance = 2 * da * da + dr * dr + dg * dg + db * db
            if (distance < bestDistance) {
                bestDistance = distance
                best = i
            }
        }
        return if (palette.size > 1) best else 0
    }

    private fun chunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        u32(out, data.size)
        out.write(typeBytes)
        out.write(data)
        val crc = CRC32().apply {
            update(typeBytes)
            update(data)
        }
        u32(out, crc.value.toInt())
    }

    private fun u32(out: ByteArrayOutputStream, value: Int) {
        out.write(value ushr 24)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }
}
