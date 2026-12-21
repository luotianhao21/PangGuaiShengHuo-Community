package io.github.luotianhao21.pangguai.community.domain.qr

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer

/**
 * One luminance plane as delivered by a camera or a decoded bitmap.
 *
 * `data` holds the raw, strided buffer (as `ImageProxy` returns it): row `y`, column `x` lives at
 * `offset + y * rowStride + x * pixelStride`. [crop] is optional and in plane coordinates.
 */
data class LumaPlane(
    val data: ByteArray,
    val width: Int,
    val height: Int,
    val rowStride: Int = width,
    val pixelStride: Int = 1,
    val offset: Int = 0,
    val crop: CropRect? = null,
)

/** Inclusive-exclusive crop rectangle in plane coordinates. */
data class CropRect(val left: Int, val top: Int, val width: Int, val height: Int) {
    fun clamp(maxWidth: Int, maxHeight: Int): CropRect? {
        val l = left.coerceIn(0, maxWidth)
        val t = top.coerceIn(0, maxHeight)
        val r = (left + width).coerceIn(l, maxWidth)
        val b = (top + height).coerceIn(t, maxHeight)
        return if (r > l && b > t) CropRect(l, t, r - l, b - t) else null
    }
}

/**
 * QR decoding that tolerates real camera frames and phone photos.
 *
 * The old path handed the whole frame to one `HybridBinarizer`/`MultiFormatReader`, which fails on
 * big, low-contrast or polarity-inverted photos and ignores `rowStride`/`pixelStride`/`cropRect`.
 *
 * Here the buffer is copied with its real strides and a bounded ladder runs over *regions* and
 * *binarisations*:
 *  - regions: full frame → centre 50 % → centre 36 % → quadrants → 3×3 tiles;
 *  - binarisations per region: raw Hybrid, raw GlobalHistogram, inverted, Otsu, **Otsu inverted**,
 *    contrast stretch, and fixed thresholds (110/120/135/150) **inverted**.
 *
 * The Otsu-inverted / threshold-inverted variants are what recover a sticker photographed off a
 * screen: bright modules on a darker background must become black-on-white before ZXing matches.
 *
 * Every attempt is wrapped: a strategy can only return a string or `null`, never throw, and the
 * number of decode calls is capped per level ([QUICK_ATTEMPTS] for camera frames,
 * [THOROUGH_ATTEMPTS] for a one-shot photo).
 *
 * Pure JVM on purpose (no Android types) so it is unit-tested against synthetic QR images.
 */
object QrDecoder {

    /** How many decode attempts a caller tolerates. Camera frames use [Level.QUICK]. */
    enum class Level { QUICK, THOROUGH }

    /** Decodes a strided luminance plane. Returns the payload or `null`. */
    fun decodeLuma(plane: LumaPlane, level: Level = Level.QUICK): String? {
        val packed = pack(plane) ?: return null
        return decodePacked(packed.first, packed.second, packed.third, level)
    }

    /** Decodes ARGB pixels (already cropped by the caller). Returns the payload or `null`. */
    fun decodeArgb(pixels: IntArray, width: Int, height: Int, level: Level = Level.QUICK): String? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        val luma = ByteArray(width * height)
        for (i in 0 until width * height) {
            val color = pixels[i]
            val r = (color shr 16) and 0xFF
            val g = (color shr 8) and 0xFF
            val b = color and 0xFF
            luma[i] = (((r * 299 + g * 587 + b * 114) / 1000).coerceIn(0, 255)).toByte()
        }
        return decodePacked(luma, width, height, level)
    }

    // -----------------------------------------------------------------------------------------
    // buffer handling
    // -----------------------------------------------------------------------------------------

    private fun pack(plane: LumaPlane): Triple<ByteArray, Int, Int>? {
        if (plane.width <= 0 || plane.height <= 0) return null
        if (plane.rowStride < plane.width * plane.pixelStride) return null
        val crop = plane.crop?.clamp(plane.width, plane.height)
        val left = crop?.left ?: 0
        val top = crop?.top ?: 0
        val width = crop?.width ?: plane.width
        val height = crop?.height ?: plane.height
        val out = ByteArray(width * height)
        var outIndex = 0
        for (y in 0 until height) {
            var index = plane.offset + (top + y) * plane.rowStride + left * plane.pixelStride
            for (x in 0 until width) {
                if (index < 0 || index >= plane.data.size) return null
                out[outIndex++] = plane.data[index]
                index += plane.pixelStride
            }
        }
        return Triple(out, width, height)
    }

    // -----------------------------------------------------------------------------------------
    // strategy ladder
    // -----------------------------------------------------------------------------------------

    /** One way to turn a region into a bitmap ZXing can attempt. */
    private class Variant(val kind: Kind, val threshold: Int = 0) {
        enum class Kind { RAW_HYBRID, RAW_GLOBAL, INVERTED, OTSU, OTSU_INVERTED, STRETCH, THRESHOLD_INV }
    }

    private class Candidate(val rect: CropRect?, val variants: List<Variant>)

    private fun decodePacked(luma: ByteArray, width: Int, height: Int, level: Level): String? {
        if (width < 8 || height < 8 || luma.size < width * height) return null
        var attempts = 0
        val limit = if (level == Level.QUICK) QUICK_ATTEMPTS else THOROUGH_ATTEMPTS

        val quickHints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))
        val hardHints = mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            DecodeHintType.TRY_HARDER to true,
        )

        fun decodeOnce(bytes: ByteArray, w: Int, h: Int, hints: Map<DecodeHintType, Any>, hybrid: Boolean): String? {
            if (attempts >= limit) return null
            attempts += 1
            return runCatching {
                val source = PlanarYUVLuminanceSource(bytes, w, h, 0, 0, w, h, false)
                val bitmap = BinaryBitmap(if (hybrid) HybridBinarizer(source) else GlobalHistogramBinarizer(source))
                val reader = MultiFormatReader()
                reader.setHints(hints)
                reader.decodeWithState(bitmap).text
            }.getOrNull()
        }

        for (candidate in candidates(width, height, level)) {
            if (attempts >= limit) return null
            val rect = candidate.rect
            val w = rect?.width ?: width
            val h = rect?.height ?: height
            if (w < 8 || h < 8) continue
            val sub = if (rect == null) luma else extract(luma, width, rect)

            // Derived buffers are computed at most once per region.
            var inverted: ByteArray? = null
            var otsu: ByteArray? = null
            var otsuInverted: ByteArray? = null
            var stretched: ByteArray? = null
            var thresholded: MutableMap<Int, ByteArray>? = null

            for (variant in candidate.variants) {
                if (attempts >= limit) return null
                when (variant.kind) {
                    Variant.Kind.RAW_HYBRID ->
                        decodeOnce(sub, w, h, quickHints, hybrid = true)?.let { return it }
                    Variant.Kind.RAW_GLOBAL ->
                        decodeOnce(sub, w, h, hardHints, hybrid = false)?.let { return it }
                    Variant.Kind.INVERTED -> {
                        val buffer = inverted ?: invert(sub).also { inverted = it }
                        decodeOnce(buffer, w, h, hardHints, hybrid = false)?.let { return it }
                    }
                    Variant.Kind.OTSU -> {
                        val buffer = otsu ?: otsuBinarize(sub).also { otsu = it }
                        decodeOnce(buffer, w, h, hardHints, hybrid = false)?.let { return it }
                    }
                    Variant.Kind.OTSU_INVERTED -> {
                        val buffer = otsuInverted ?: invert(otsu ?: otsuBinarize(sub).also { otsu = it })
                            .also { otsuInverted = it }
                        decodeOnce(buffer, w, h, hardHints, hybrid = false)?.let { return it }
                    }
                    Variant.Kind.STRETCH -> {
                        val buffer = stretched ?: stretch(sub).also { stretched = it }
                        decodeOnce(buffer, w, h, hardHints, hybrid = false)?.let { return it }
                    }
                    Variant.Kind.THRESHOLD_INV -> {
                        val map = thresholded ?: mutableMapOf<Int, ByteArray>().also { thresholded = it }
                        val buffer = map.getOrPut(variant.threshold) {
                            invert(fixedThreshold(sub, variant.threshold))
                        }
                        decodeOnce(buffer, w, h, hardHints, hybrid = false)?.let { return it }
                    }
                }
            }
        }
        return null
    }

    /**
     * Candidate regions in priority order. All fractions of the frame — no device- or
     * photo-specific coordinates.
     */
    private fun candidates(width: Int, height: Int, level: Level): List<Candidate> {
        val full = listOf(
            Variant(Variant.Kind.RAW_HYBRID),
            Variant(Variant.Kind.OTSU_INVERTED),
        )
        val list = mutableListOf<Candidate>()
        if (level == Level.QUICK) {
            list += Candidate(null, full)
            roiRect(width, height, 0.5)?.let {
                list += Candidate(it, listOf(Variant(Variant.Kind.RAW_HYBRID), Variant(Variant.Kind.OTSU_INVERTED)))
            }
            roiRect(width, height, 0.36)?.let {
                list += Candidate(it, listOf(Variant(Variant.Kind.OTSU_INVERTED)))
            }
            return list
        }

        // THOROUGH: the full frame first — a good photo decodes without any cropping.
        list += Candidate(
            null,
            listOf(
                Variant(Variant.Kind.RAW_HYBRID),
                Variant(Variant.Kind.RAW_GLOBAL),
                Variant(Variant.Kind.INVERTED),
                Variant(Variant.Kind.OTSU),
                Variant(Variant.Kind.OTSU_INVERTED),
                Variant(Variant.Kind.STRETCH),
                Variant(Variant.Kind.THRESHOLD_INV, 110),
                Variant(Variant.Kind.THRESHOLD_INV, 120),
                Variant(Variant.Kind.THRESHOLD_INV, 135),
                Variant(Variant.Kind.THRESHOLD_INV, 150),
            ),
        )
        roiRect(width, height, 0.5)?.let {
            list += Candidate(
                it,
                listOf(
                    Variant(Variant.Kind.RAW_HYBRID),
                    Variant(Variant.Kind.RAW_GLOBAL),
                    Variant(Variant.Kind.INVERTED),
                    Variant(Variant.Kind.OTSU),
                    Variant(Variant.Kind.OTSU_INVERTED),
                    Variant(Variant.Kind.STRETCH),
                ),
            )
        }
        roiRect(width, height, 0.36)?.let {
            list += Candidate(
                it,
                listOf(
                    Variant(Variant.Kind.RAW_HYBRID),
                    Variant(Variant.Kind.OTSU),
                    Variant(Variant.Kind.OTSU_INVERTED),
                    Variant(Variant.Kind.STRETCH),
                ),
            )
        }
        quadrantRects(width, height).forEach {
            list += Candidate(it, listOf(Variant(Variant.Kind.RAW_HYBRID), Variant(Variant.Kind.OTSU_INVERTED)))
        }
        tileRects(width, height, rows = 3, cols = 3).forEach {
            list += Candidate(it, listOf(Variant(Variant.Kind.OTSU_INVERTED)))
        }
        return list
    }

    private fun roiRect(width: Int, height: Int, fraction: Double): CropRect? {
        val w = (width * fraction).toInt().coerceAtLeast(16)
        val h = (height * fraction).toInt().coerceAtLeast(16)
        if (w >= width && h >= height) return null
        return CropRect((width - w) / 2, (height - h) / 2, w, h)
    }

    private fun quadrantRects(width: Int, height: Int): List<CropRect> {
        val w = (width * 0.55).toInt().coerceAtLeast(16)
        val h = (height * 0.55).toInt().coerceAtLeast(16)
        val xs = listOf(0, width - w).distinct()
        val ys = listOf(0, height - h).distinct()
        return xs.flatMap { x -> ys.map { y -> CropRect(x, y, w, h) } }
    }

    /** Uniform grid coverage, so a code anywhere in a large photo is inside some tile. */
    private fun tileRects(width: Int, height: Int, rows: Int, cols: Int): List<CropRect> {
        val w = (width.toDouble() / cols * 1.6).toInt().coerceAtLeast(16).coerceAtMost(width)
        val h = (height.toDouble() / rows * 1.6).toInt().coerceAtLeast(16).coerceAtMost(height)
        val xs = (0 until cols).map { ((width - w) * it / (cols - 1).coerceAtLeast(1)) }
        val ys = (0 until rows).map { ((height - h) * it / (rows - 1).coerceAtLeast(1)) }
        return ys.flatMap { y -> xs.map { x -> CropRect(x, y, w, h) } }
    }

    private fun extract(luma: ByteArray, width: Int, rect: CropRect): ByteArray {
        val out = ByteArray(rect.width * rect.height)
        var i = 0
        for (y in 0 until rect.height) {
            val row = (rect.top + y) * width + rect.left
            System.arraycopy(luma, row, out, i, rect.width)
            i += rect.width
        }
        return out
    }

    private fun invert(luma: ByteArray): ByteArray =
        ByteArray(luma.size) { (255 - (luma[it].toInt() and 0xFF)).toByte() }

    /** Linear contrast stretch over the observed min/max. */
    private fun stretch(luma: ByteArray): ByteArray {
        var min = 255
        var max = 0
        for (value in luma) {
            val v = value.toInt() and 0xFF
            if (v < min) min = v
            if (v > max) max = v
        }
        if (max - min < 8) return luma
        val out = ByteArray(luma.size)
        val scale = 255.0 / (max - min)
        for (i in luma.indices) {
            out[i] = ((((luma[i].toInt() and 0xFF) - min) * scale).toInt().coerceIn(0, 255)).toByte()
        }
        return out
    }

    /** Otsu global threshold: black = below threshold, white = above. */
    private fun otsuBinarize(luma: ByteArray): ByteArray {
        val histogram = IntArray(256)
        for (value in luma) histogram[value.toInt() and 0xFF] += 1
        val total = luma.size
        var sum = 0.0
        for (i in 0..255) sum += i.toDouble() * histogram[i]
        var sumB = 0.0
        var wB = 0
        var best = 0.0
        var threshold = 127
        for (t in 0..255) {
            wB += histogram[t]
            if (wB == 0) continue
            val wF = total - wB
            if (wF == 0) break
            sumB += t.toDouble() * histogram[t]
            val mB = sumB / wB
            val mF = (sum - sumB) / wF
            val between = wB.toDouble() * wF * (mB - mF) * (mB - mF)
            if (between > best) {
                best = between
                threshold = t
            }
        }
        return fixedThreshold(luma, threshold)
    }

    /** Fixed global threshold: black = at or below [threshold], white = above. */
    private fun fixedThreshold(luma: ByteArray, threshold: Int): ByteArray {
        val t = threshold.coerceIn(0, 255)
        return ByteArray(luma.size) { if ((luma[it].toInt() and 0xFF) <= t) 0 else 255.toByte() }
    }

    private const val QUICK_ATTEMPTS = 6
    private const val THOROUGH_ATTEMPTS = 48
}
