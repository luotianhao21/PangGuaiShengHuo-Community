package io.github.luotianhao21.pangguai.community

import io.github.luotianhao21.pangguai.community.domain.qr.QrDecoder
import io.github.luotianhao21.pangguai.community.domain.qr.QrPayload
import io.github.luotianhao21.pangguai.community.domain.qr.QrPayloadParser
import java.io.File
import java.security.MessageDigest
import javax.imageio.ImageIO
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Optional, environment-gated acceptance harness for a **real photo** supplied by the operator.
 *
 * It never ships a photo, a path or a payload in the repository: the file is only read when
 * `PANG_GUAI_QR_PHOTO` points at it, and the report prints the photo digest, the detected field
 * name and the value length — never the value itself. Without the variable the test returns
 * immediately, so CI stays offline and photo-free.
 *
 * Run it once with:
 * `PANG_GUAI_QR_PHOTO=<path> ./gradle :app:testDebugUnitTest --tests "*RealPhotoQrHarness*"`
 * (the Gradle daemon must inherit the variable, so stop an already-running daemon first).
 */
class RealPhotoQrHarness {

    @Test
    fun `decodes the operator supplied photo when a path is provided`() {
        val path = System.getenv("PANG_GUAI_QR_PHOTO")?.takeIf { it.isNotBlank() }
        // Without an explicit path this is *skipped*, not passed: a green suite must not imply the
        // real-photo acceptance ran.
        assumeTrue("PANG_GUAI_QR_PHOTO is not set", path != null)
        val file = File(requireNotNull(path))
        assumeTrue("PANG_GUAI_QR_PHOTO does not point at a file", file.isFile)

        val image = assertNotNull(ImageIO.read(file), "photo could not be read: unreadable image")
        val width = image.width
        val height = image.height
        val pixels = IntArray(width * height)
        image.getRGB(0, 0, width, height, pixels, 0, width)

        val text = QrDecoder.decodeArgb(pixels, width, height, QrDecoder.Level.THOROUGH)

        val digest = MessageDigest.getInstance("SHA-256")
            .digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }
        val parsed = text?.let { QrPayloadParser.parse(it) }
        // Deliberately only structural facts: no payload content in the log.
        println(
            "real-photo: ${width}x$height bytes=${file.length()} sha256=$digest " +
                "decoded=${text != null} field=${(parsed as? QrPayload.OfficialScan)?.field ?: "-"} " +
                "valueLength=${(parsed as? QrPayload.OfficialScan)?.value?.length ?: 0}",
        )

        assertNotNull(text, "the decoder found no QR payload in the supplied photo")
        val official = parsed as? QrPayload.OfficialScan
        assertNotNull(official, "the payload is not an official device sticker")
        assertEquals("SN", official.field)
    }
}
