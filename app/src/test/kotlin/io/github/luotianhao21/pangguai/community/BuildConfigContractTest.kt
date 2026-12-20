package io.github.luotianhao21.pangguai.community

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Contract for the build-time knobs of the release pipeline. These values are generated from
 * `app/build.gradle.kts`; the test only reads them, so it fails loudly when the two drift.
 */
class BuildConfigContractTest {

    @Test
    fun `version is the 0_1_2 release candidate`() {
        assertEquals(3, BuildConfig.VERSION_CODE)
        assertEquals(
            "0.1.2",
            BuildConfig.VERSION_NAME.removeSuffix("-debug").removeSuffix("-staging"),
        )
    }

    @Test
    fun `debug variant keeps its own application id`() {
        assertEquals("io.github.luotianhao21.pangguai.community.debug", BuildConfig.APPLICATION_ID)
    }

    @Test
    fun `upstream credential mode always matches whether secrets are present`() {
        val mode = BuildConfig.UPSTREAM_CREDENTIAL_MODE
        assertTrue(mode == "embedded" || mode == "unavailable", "unexpected mode: $mode")
        val secretsPresent = BuildConfig.UPSTREAM_APP_SECRET.isNotEmpty() &&
            BuildConfig.UPSTREAM_LOCATION_SECRET.isNotEmpty()
        assertEquals(
            secretsPresent,
            mode == "embedded",
            "UPSTREAM_CREDENTIAL_MODE must reflect whether both secrets were baked in",
        )
    }
}
