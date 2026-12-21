package io.github.luotianhao21.pangguai.community

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import io.github.luotianhao21.pangguai.community.domain.qr.CropRect
import io.github.luotianhao21.pangguai.community.domain.qr.LumaPlane
import io.github.luotianhao21.pangguai.community.domain.qr.QrDecoder
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Synthetic QR images only — no real device number, no photo, no network.
 *
 * These cover the frame shapes `ImageProxy` actually produces (strided Y plane, padded rows,
 * crop window) and the hard cases that made the old single-`HybridBinarizer` path fail: inverted
 * codes, low contrast, small codes inside a large frame, and junk buffers.
 */
class QrDecoderTest {

    private val payload = "https://example.invalid/pg?SN=SYNTH-0001"

    private fun qrMatrix(text: String, size: Int = 240): Array<BooleanArray> {
        val matrix = QRCodeWriter().encode(
            text,
            BarcodeFormat.QR_CODE,
            size,
            size,
            mapOf(EncodeHintType.MARGIN to 1),
        )
        return Array(size) { y -> BooleanArray(size) { x -> matrix[x, y] } }
    }

    /** Dark modules on light background, as an ARGB image. */
    private fun argbFrom(matrix: Array<BooleanArray>, dark: Int = 0xFF000000.toInt(), light: Int = 0xFFFFFFFF.toInt()): IntArray {
        val size = matrix.size
        val pixels = IntArray(size * size)
        for (y in 0 until size) for (x in 0 until size) {
            pixels[y * size + x] = if (matrix[y][x]) dark else light
        }
        return pixels
    }

    private fun lumaOf(pixels: IntArray): ByteArray = ByteArray(pixels.size) { i ->
        val c = pixels[i]
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        (((r * 299 + g * 587 + b * 114) / 1000).coerceIn(0, 255)).toByte()
    }

    @Test
    fun `decodes a clean synthetic code from argb pixels`() {
        val matrix = qrMatrix(payload)
        val text = QrDecoder.decodeArgb(argbFrom(matrix), matrix.size, matrix.size, QrDecoder.Level.THOROUGH)

        assertEquals(payload, text)
    }

    @Test
    fun `the default level is the cheap camera level and still decodes a clean code`() {
        val matrix = qrMatrix(payload)
        // No explicit level: the default must stay QUICK for the live camera path.
        assertEquals(payload, QrDecoder.decodeArgb(argbFrom(matrix), matrix.size, matrix.size))
    }

    @Test
    fun `decodes a plane whose rows are padded and followed by garbage`() {
        val matrix = qrMatrix(payload)
        val width = matrix.size
        val height = matrix.size
        val rowStride = width + 37
        val tail = 200
        val buffer = ByteArray(rowStride * height + tail)
        // Garbage everywhere first: only the valid window may be read.
        Random(7).nextBytes(buffer)
        val pixels = argbFrom(matrix)
        val luma = lumaOf(pixels)
        for (y in 0 until height) {
            System.arraycopy(luma, y * width, buffer, y * rowStride, width)
        }

        val text = QrDecoder.decodeLuma(
            LumaPlane(data = buffer, width = width, height = height, rowStride = rowStride),
            QrDecoder.Level.THOROUGH,
        )

        assertEquals(payload, text)
    }

    @Test
    fun `decodes a plane with pixelStride two`() {
        val matrix = qrMatrix(payload)
        val width = matrix.size
        val height = matrix.size
        val pixelStride = 2
        val rowStride = width * pixelStride + 11
        val buffer = ByteArray(rowStride * height + 64)
        Random(11).nextBytes(buffer)
        val luma = lumaOf(argbFrom(matrix))
        for (y in 0 until height) {
            for (x in 0 until width) {
                buffer[y * rowStride + x * pixelStride] = luma[y * width + x]
            }
        }

        val text = QrDecoder.decodeLuma(
            LumaPlane(
                data = buffer,
                width = width,
                height = height,
                rowStride = rowStride,
                pixelStride = pixelStride,
            ),
            QrDecoder.Level.THOROUGH,
        )

        assertEquals(payload, text)
    }

    @Test
    fun `crop rectangle restricts decoding to the real image area`() {
        val matrix = qrMatrix(payload)
        val code = matrix.size
        val canvas = 400
        val left = 90
        val top = 60
        val buffer = ByteArray(canvas * canvas) { 0xFF.toByte() } // white canvas
        val luma = lumaOf(argbFrom(matrix))
        for (y in 0 until code) {
            System.arraycopy(luma, y * code, buffer, (top + y) * canvas + left, code)
        }
        // Garbage outside the crop window must not matter.
        for (i in 0 until 500) buffer[(i * 53) % buffer.size] = 0x20

        val text = QrDecoder.decodeLuma(
            LumaPlane(
                data = buffer,
                width = canvas,
                height = canvas,
                crop = CropRect(left, top, code, code),
            ),
            QrDecoder.Level.THOROUGH,
        )

        assertEquals(payload, text)
    }

    @Test
    fun `decodes an inverted code on a dark background`() {
        val matrix = qrMatrix(payload)
        val pixels = argbFrom(matrix, dark = 0xFFF2F2F2.toInt(), light = 0xFF101010.toInt())
        assertEquals(payload, QrDecoder.decodeArgb(pixels, matrix.size, matrix.size, QrDecoder.Level.THOROUGH))
    }

    @Test
    fun `decodes a low contrast code on a blue tinted background`() {
        val matrix = qrMatrix(payload)
        val pixels = argbFrom(matrix, dark = 0xFF5A6E8C.toInt(), light = 0xFF8FA6C8.toInt())
        assertEquals(payload, QrDecoder.decodeArgb(pixels, matrix.size, matrix.size, QrDecoder.Level.THOROUGH))
    }

    @Test
    fun `decodes a small code placed inside a large busy frame`() {
        val matrix = qrMatrix(payload, size = 160)
        val canvas = 900
        val left = (canvas - matrix.size) / 2
        val top = (canvas - matrix.size) / 2
        val pixels = IntArray(canvas * canvas)
        val random = Random(3)
        for (y in 0 until canvas) for (x in 0 until canvas) {
            val shade = 0xA0 + random.nextInt(0x40)
            pixels[y * canvas + x] = (0xFF shl 24) or (shade shl 16) or (shade shl 8) or shade
        }
        val code = argbFrom(matrix)
        for (y in 0 until matrix.size) {
            System.arraycopy(code, y * matrix.size, pixels, (top + y) * canvas + left, matrix.size)
        }

        assertEquals(payload, QrDecoder.decodeArgb(pixels, canvas, canvas, QrDecoder.Level.THOROUGH))
    }

    @Test
    fun `solid and junk frames return null instead of throwing`() {
        assertNull(QrDecoder.decodeArgb(IntArray(200 * 200) { 0xFF000000.toInt() }, 200, 200))
        assertNull(QrDecoder.decodeArgb(IntArray(120 * 120) { 0xFFFFFFFF.toInt() }, 120, 120))
        val noise = IntArray(320 * 240) { Random(it / 7 + 1).nextInt() }
        assertNull(QrDecoder.decodeArgb(noise, 320, 240))
    }

    @Test
    fun `short or inconsistent buffers return null`() {
        assertNull(QrDecoder.decodeLuma(LumaPlane(data = ByteArray(10), width = 100, height = 100)))
        assertNull(
            QrDecoder.decodeLuma(
                LumaPlane(data = ByteArray(100), width = 100, height = 100, rowStride = 4),
            ),
        )
        assertNull(QrDecoder.decodeArgb(IntArray(10), 100, 100))
        assertNull(QrDecoder.decodeArgb(IntArray(0), 0, 0))
    }

    @Test
    fun `official skip link parses into the SN field`() {
        val parsed = io.github.luotianhao21.pangguai.community.domain.qr.QrPayloadParser.parse(
            "https://h5.qiekj.com/skip?SN=SYNTH-0001",
        )

        val official = parsed as io.github.luotianhao21.pangguai.community.domain.qr.QrPayload.OfficialScan
        assertEquals("SN", official.field)
        assertEquals("SYNTH-0001", official.value)
    }
}
