package io.github.luotianhao21.pangguai.community

import io.github.luotianhao21.pangguai.community.app.captcha.AliyunCaptchaHtml
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The captcha page must match the official client's document field-by-field: the Ali Cloud SDK
 * binds to these option names, element ids and bridge methods, so a "modernised" rewrite silently
 * yields a blank overlay.
 *
 * Reference: `AliyunCaptchaManager.captchaHtml()` from the official 1.152.0 client.
 */
class AliyunCaptchaHtmlTest {

    private val html = AliyunCaptchaHtml.HTML

    @Test
    fun `config script precedes the sdk and carries region and prefix`() {
        val configIndex = html.indexOf("window.AliyunCaptchaConfig")
        val scriptIndex = html.indexOf(AliyunCaptchaHtml.SCRIPT_URL)
        assertTrue(configIndex > 0, "window.AliyunCaptchaConfig is missing")
        assertTrue(scriptIndex > configIndex, "the SDK script must be loaded after the config script")
        assertTrue(html.contains("region: \"cn\""), "region missing")
        assertTrue(html.contains("prefix: \"90dsv7\""), "prefix missing")
        assertEquals("https://o.alicdn.com/captcha-frontend/aliyunCaptcha/AliyunCaptcha.js", AliyunCaptchaHtml.SCRIPT_URL)
        assertEquals("https://o.alicdn.com", AliyunCaptchaHtml.BASE_URL)
    }

    @Test
    fun `element ids and hidden layout match the official page`() {
        assertTrue(html.contains("<div id=\"captcha-element\"></div>"))
        assertTrue(html.contains("<button id=\"captcha-button\" type=\"button\"></button>"))
        assertTrue(html.contains("#captcha-element { width: 0; height: 0; overflow: hidden; }"))
        assertTrue(html.contains("#captcha-button { display: none; }"))
        assertTrue(html.contains("background: transparent"))
    }

    @Test
    fun `initAliyunCaptcha uses the official option set`() {
        val expected = listOf(
            "SceneId: \"1vll7svy\"",
            "mode: \"popup\"",
            "element: \"#captcha-element\"",
            "button: \"#captcha-button\"",
            "language: \"cn\"",
            "timeout: 10000",
            "rem: rem",
            "success: function(captchaVerifyParam)",
            "fail: function(result)",
            "getInstance: function(instance)",
            "onError: function(errorInfo)",
            "onClose: function(reason)",
        )
        expected.forEach { fragment ->
            assertTrue(html.contains(fragment), "missing initAliyunCaptcha option: $fragment")
        }
        // `getInstance` must also show the instance, otherwise the popup never appears.
        assertTrue(html.contains("captcha.show()"), "getInstance must call captcha.show()")
    }

    @Test
    fun `bridge calls are direct, named QeCaptchaBridge and never dynamic`() {
        assertEquals("QeCaptchaBridge", AliyunCaptchaHtml.BRIDGE_NAME)
        assertTrue(html.contains("window.QeCaptchaBridge.getCaptchaVerifyParam(p)"))
        assertTrue(html.contains("window.QeCaptchaBridge.captchaReady()"))
        assertTrue(html.contains("window.QeCaptchaBridge.captchaClose(p)"))
        assertTrue(html.contains("window.QeCaptchaBridge.captchaError(p)"))
        // A dynamic obj[name] lookup silently fails on the injected native proxy.
        assertFalse(Regex("""window\.\w+\[[^\]]]""").containsMatchIn(html), "dynamic bridge lookup")
    }

    @Test
    fun `newer api names that this client does not support are absent`() {
        val forbidden = listOf(
            "captchaVerifyCallback",
            "onBizResultCallback",
            "captchaReadyCallback",
            "failCallback",
            "closeCallback",
            "immediate:",
            "prefix: \"90dsv7\",\n    region",
        )
        forbidden.forEach { fragment ->
            assertFalse(html.contains(fragment), "newer API leaked into the page: $fragment")
        }
    }

    @Test
    fun `only userDismiss counts as a cancel`() {
        assertTrue(AliyunCaptchaHtml.isUserDismiss("userDismiss"))
        assertFalse(AliyunCaptchaHtml.isUserDismiss("close"))
        assertFalse(AliyunCaptchaHtml.isUserDismiss(""))
        assertFalse(AliyunCaptchaHtml.isUserDismiss(null))
    }

    @Test
    fun `init timeout matches the official twelve seconds`() {
        assertEquals(12_000L, AliyunCaptchaHtml.INIT_TIMEOUT_MILLIS)
    }
}
