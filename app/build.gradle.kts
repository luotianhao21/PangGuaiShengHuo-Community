plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

/**
 * Signing material never lives in the repository. It is injected either through
 * Gradle properties (-PPANGGUAI_KEYSTORE_FILE=...) or through environment
 * variables. A release is only produced when all four values are present —
 * `verifyReleaseSigning` fails the build otherwise, so no debug-signed artifact
 * can ever ship under the release application id. [BuildConfig.SIGNING_MODE]
 * records how the artifact was signed.
 */
data class ReleaseSigning(
    val storeFile: String?,
    val storePassword: String?,
    val keyAlias: String?,
    val keyPassword: String?,
) {
    val isComplete: Boolean
        get() = !storeFile.isNullOrBlank() &&
            !storePassword.isNullOrBlank() &&
            !keyAlias.isNullOrBlank() &&
            !keyPassword.isNullOrBlank()
}

fun stringFromAnyProperty(providers: org.gradle.api.provider.ProviderFactory, key: String): String? =
    providers.gradleProperty(key).orNull ?: providers.environmentVariable(key).orNull

val releaseSigning = ReleaseSigning(
    storeFile = stringFromAnyProperty(providers, "PANGGUAI_KEYSTORE_FILE"),
    storePassword = stringFromAnyProperty(providers, "PANGGUAI_KEYSTORE_PASSWORD"),
    keyAlias = stringFromAnyProperty(providers, "PANGGUAI_KEY_ALIAS"),
    keyPassword = stringFromAnyProperty(providers, "PANGGUAI_KEY_PASSWORD"),
)

val apiBaseUrlOverride = providers.gradleProperty("pangguai.apiBaseUrl").orNull

/**
 * Upstream (official PangGuai) signing secrets. They are optional: when absent the gateway
 * reports "not configured" and never pretends a network call succeeded. Real values must be
 * injected from the local Gradle properties or the environment, never committed.
 */
val upstreamAppSecret = stringFromAnyProperty(providers, "PANGGUAI_UPSTREAM_APP_SECRET")
val upstreamLocationSecret = stringFromAnyProperty(providers, "PANGGUAI_UPSTREAM_LOCATION_SECRET")

/**
 * Explicit opt-in for baking the upstream secrets into a **release** build.
 *
 * Property: `pangguai.embeddedUpstream=true` — Environment: `PANGGUAI_EMBEDDED_UPSTREAM=true`.
 * Off by default: a release then gets empty `UPSTREAM_*` and reports "not configured" at runtime.
 * When on, both secrets must be present and well-formed, otherwise configuration fails (the
 * message never echoes the value or a digest of it).
 */
val embeddedUpstreamRequested: Boolean = run {
    val raw = providers.gradleProperty("pangguai.embeddedUpstream").orNull
        ?: providers.environmentVariable("PANGGUAI_EMBEDDED_UPSTREAM").orNull
    raw?.trim()?.equals("true", ignoreCase = true) == true
}

val SECRET_MIN_LENGTH = 8
val SECRET_MAX_LENGTH = 256

/** Validates a credential without ever putting its value (or a digest) into an error message. */
fun requireWellFormedSecret(label: String, value: String?): String {
    if (value.isNullOrEmpty()) {
        throw GradleException(
            "$label 缺失：开启 pangguai.embeddedUpstream=true 时必须同时提供 UPSTREAM_APP_SECRET 与 " +
                "UPSTREAM_LOCATION_SECRET（Gradle 属性或同名环境变量）。",
        )
    }
    if (value.any { it == '\n' || it == '\r' || it.code < 0x20 || it.code == 0x7f }) {
        throw GradleException("$label 含换行或控制字符：必须是单行文本。")
    }
    if (value != value.trim()) {
        throw GradleException("$label 首尾含空白：请去掉空格/制表符。")
    }
    if (value.length !in SECRET_MIN_LENGTH..SECRET_MAX_LENGTH) {
        throw GradleException(
            "$label 长度不合法：需要在 $SECRET_MIN_LENGTH..$SECRET_MAX_LENGTH 之间（实际 ${value.length}）。",
        )
    }
    return value
}

/** Non-null only when the embedded-upstream switch is on; validated eagerly at configuration time. */
val embeddedUpstreamSecrets: Pair<String, String>? = if (embeddedUpstreamRequested) {
    val app = requireWellFormedSecret("PANGGUAI_UPSTREAM_APP_SECRET", upstreamAppSecret)
    val location = requireWellFormedSecret("PANGGUAI_UPSTREAM_LOCATION_SECRET", upstreamLocationSecret)
    app to location
} else {
    null
}

/** Escapes a value for a generated Java string literal (quotes and backslashes only). */
fun javaStringLiteral(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "io.github.luotianhao21.pangguai.community"

    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "io.github.luotianhao21.pangguai.community"
        minSdk = 26
        targetSdk = 37
        versionCode = 3
        versionName = "0.1.2"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
    }

    signingConfigs {
        if (releaseSigning.isComplete) {
            create("release") {
                storeFile = file(releaseSigning.storeFile!!)
                storePassword = releaseSigning.storePassword
                keyAlias = releaseSigning.keyAlias
                keyPassword = releaseSigning.keyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            isMinifyEnabled = false
            buildConfigField(
                "String",
                "API_BASE_URL",
                "\"${apiBaseUrlOverride ?: "http://124.221.150.117/pangguai-community/"}\"",
            )
            buildConfigField("String", "SIGNING_MODE", "\"debug\"")
            buildConfigField("boolean", "VERBOSE_HTTP_LOG", "true")
            // Upstream secrets may only live in a throwaway local debug build.
            buildConfigField("String", "UPSTREAM_APP_SECRET", "\"${upstreamAppSecret ?: ""}\"")
            buildConfigField("String", "UPSTREAM_LOCATION_SECRET", "\"${upstreamLocationSecret ?: ""}\"")
            buildConfigField(
                "String",
                "UPSTREAM_CREDENTIAL_MODE",
                "\"${if (upstreamAppSecret.isNullOrEmpty() || upstreamLocationSecret.isNullOrEmpty()) "unavailable" else "embedded"}\"",
            )
            manifestPlaceholders["usesCleartextTraffic"] = "true"
        }
        /**
         * QA-only variant: debug-signed but with a *distinct* application id so it can never
         * collide with, or block upgrades of, a real release installation.
         */
        create("staging") {
            applicationIdSuffix = ".debugfallback"
            versionNameSuffix = "-staging"
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField(
                "String",
                "API_BASE_URL",
                "\"${apiBaseUrlOverride ?: "http://124.221.150.117/pangguai-community/"}\"",
            )
            buildConfigField("String", "SIGNING_MODE", "\"debug-fallback\"")
            buildConfigField("boolean", "VERBOSE_HTTP_LOG", "true")
            buildConfigField("String", "UPSTREAM_APP_SECRET", "\"\"")
            buildConfigField("String", "UPSTREAM_LOCATION_SECRET", "\"\"")
            buildConfigField("String", "UPSTREAM_CREDENTIAL_MODE", "\"unavailable\"")
            manifestPlaceholders["usesCleartextTraffic"] = "true"
            matchingFallbacks += listOf("debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            buildConfigField(
                "String",
                "API_BASE_URL",
                "\"${apiBaseUrlOverride ?: "http://124.221.150.117/pangguai-community/"}\"",
            )
            // A release is always signed with the injected production keystore; there is no
            // debug-signing fallback that could ship under the release application id.
            buildConfigField("String", "SIGNING_MODE", "\"keystore\"")
            buildConfigField("boolean", "VERBOSE_HTTP_LOG", "false")
            // Compile-time upstream secrets are never baked into a distributable build.
            // The only way in is the explicit `pangguai.embeddedUpstream=true` opt-in, which also
            // validates that both secrets are present, single-line and of sane length.
            val releaseAppSecret = embeddedUpstreamSecrets?.first.orEmpty()
            val releaseLocationSecret = embeddedUpstreamSecrets?.second.orEmpty()
            buildConfigField("String", "UPSTREAM_APP_SECRET", javaStringLiteral(releaseAppSecret))
            buildConfigField("String", "UPSTREAM_LOCATION_SECRET", javaStringLiteral(releaseLocationSecret))
            buildConfigField(
                "String",
                "UPSTREAM_CREDENTIAL_MODE",
                "\"${if (embeddedUpstreamSecrets != null) "embedded" else "unavailable"}\"",
            )
            manifestPlaceholders["usesCleartextTraffic"] = "false"
            if (releaseSigning.isComplete) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    /**
     * Fails fast instead of producing an unsigned/debug-signed artifact under the release
     * application id. The production keystore is injected by the release pipeline via
     * PANGGUAI_KEYSTORE_FILE / _PASSWORD / _KEY_ALIAS / _KEY_PASSWORD.
     */
    val verifyReleaseSigning = tasks.register("verifyReleaseSigning") {
        doLast {
            if (!releaseSigning.isComplete) {
                throw GradleException(
                    "release 构建需要显式签名配置：PANGGUAI_KEYSTORE_FILE、PANGGUAI_KEYSTORE_PASSWORD、" +
                        "PANGGUAI_KEY_ALIAS、PANGGUAI_KEY_PASSWORD（gradle property 或同名环境变量）。" +
                        "调试/QA 请用 debug 或 staging 变体。",
                )
            }
        }
    }
    tasks.matching { it.name == "preReleaseBuild" }.configureEach {
        dependsOn(verifyReleaseSigning)
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "/META-INF/INDEX.LIST",
                "META-INF/*.kotlin_module",
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    lint {
        abortOnError = false
        checkDependencies = false
        warningsAsErrors = false
    }
}

ksp {
    arg("room.generateKotlin", "true")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.miuix.ui)
    implementation(libs.miuix.icons.symbol)

    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.zxing.core)
    implementation(libs.alipay.sdk)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
