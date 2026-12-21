package io.github.luotianhao21.pangguai.community

import io.github.luotianhao21.pangguai.community.data.local.secure.SessionCodec
import io.github.luotianhao21.pangguai.community.data.local.secure.SessionMaterial
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The sealed session payload is persisted on user devices, so its codec must round-trip every
 * field and stay readable when a newer field is absent (payloads written by older builds).
 */
class SessionCodecTest {

    private val material = SessionMaterial(
        accountKey = "acc-u-1",
        accessToken = "access-token",
        refreshToken = "refresh-token",
        accessExpiresAtMillis = 1_766_232_000_000,
        refreshExpiresAtMillis = 1_766_292_000_000,
        deviceKey = "android-install-1",
        displayName = "小胖",
        maskedPhone = "138****8000",
        upstreamUid = "u-1",
    )

    @Test
    fun `round trip keeps every field including the upstream uid`() {
        val decoded = SessionCodec.decode(SessionCodec.encode(material))

        assertEquals(material, decoded)
    }

    @Test
    fun `payload written before upstream uid existed still decodes`() {
        // Exactly the 8-field layout v0.1.2 wrote (no trailing separator, no ninth field).
        val legacy = listOf(
            "acc-u-1",
            "access-token",
            "refresh-token",
            "1766232000000",
            "1766292000000",
            "android-install-1",
            "小胖",
            "138****8000",
        ).joinToString("\u001f")

        val decoded = SessionCodec.decode(legacy)

        assertEquals("acc-u-1", decoded?.accountKey)
        assertEquals("小胖", decoded?.displayName)
        assertEquals("138****8000", decoded?.maskedPhone)
        assertNull(decoded?.upstreamUid, "legacy payloads have no uid; callers must stay conservative")
    }

    @Test
    fun `empty optional fields decode as null`() {
        val decoded = SessionCodec.decode(SessionCodec.encode(material.copy(displayName = null, maskedPhone = null, upstreamUid = null)))

        assertNull(decoded?.displayName)
        assertNull(decoded?.maskedPhone)
        assertNull(decoded?.upstreamUid)
    }

    @Test
    fun `truncated payload is rejected`() {
        assertNull(SessionCodec.decode("btc\u001fon-gold"))
        assertNull(SessionCodec.decode("a\u001fb\u001fc\u001fnot-a-number\u001f5\u001f6\u001f7\u001f8"))
    }
}
