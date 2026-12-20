package io.github.luotianhao21.pangguai.community.app

import android.app.Application
import io.github.luotianhao21.pangguai.community.core.log.AndroidLogger
import io.github.luotianhao21.pangguai.community.core.log.PgLogger

/**
 * Process entry point. Owns the single [AppContainer] instance; nothing else in the app is
 * allowed to build its own OkHttp client, database or keystore wrapper.
 */
class PangGuaiApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        PgLogger.install(AndroidLogger(BuildConfigCompat.isDebug()))
        container = AppContainer(applicationContext)
        container.attachLifecycle()
        PgLogger.i("PangGuaiApplication", "started version=${BuildConfigCompat.versionName()} signing=${BuildConfigCompat.signingMode()}")
    }
}

/**
 * Thin indirection over the generated `BuildConfig` so unit tests and previews can run
 * without the generated class.
 */
internal object BuildConfigCompat {
    fun isDebug(): Boolean = runCatching {
        io.github.luotianhao21.pangguai.community.BuildConfig.DEBUG
    }.getOrDefault(false)

    fun versionName(): String = runCatching {
        io.github.luotianhao21.pangguai.community.BuildConfig.VERSION_NAME
    }.getOrDefault("0.0.0")

    fun signingMode(): String = runCatching {
        io.github.luotianhao21.pangguai.community.BuildConfig.SIGNING_MODE
    }.getOrDefault("unknown")

    fun apiBaseUrl(): String = runCatching {
        io.github.luotianhao21.pangguai.community.BuildConfig.API_BASE_URL
    }.getOrDefault("https://pangguai.invalid/")

    fun upstreamAppSecret(): String = runCatching {
        io.github.luotianhao21.pangguai.community.BuildConfig.UPSTREAM_APP_SECRET
    }.getOrDefault("")

    fun upstreamLocationSecret(): String = runCatching {
        io.github.luotianhao21.pangguai.community.BuildConfig.UPSTREAM_LOCATION_SECRET
    }.getOrDefault("")

    fun versionCode(): Int = runCatching {
        io.github.luotianhao21.pangguai.community.BuildConfig.VERSION_CODE
    }.getOrDefault(0)
}
