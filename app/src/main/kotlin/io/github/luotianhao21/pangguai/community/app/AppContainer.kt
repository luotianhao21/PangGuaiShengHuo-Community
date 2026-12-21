package io.github.luotianhao21.pangguai.community.app

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import io.github.luotianhao21.pangguai.community.core.id.IdGenerator
import io.github.luotianhao21.pangguai.community.core.id.UuidGenerator
import io.github.luotianhao21.pangguai.community.core.time.TimeProvider
import io.github.luotianhao21.pangguai.community.data.local.db.PangGuaiDatabase
import io.github.luotianhao21.pangguai.community.data.local.prefs.SettingsStore
import io.github.luotianhao21.pangguai.community.data.local.secure.KeystoreSessionStore
import io.github.luotianhao21.pangguai.community.data.local.secure.SessionStore
import io.github.luotianhao21.pangguai.community.data.remote.api.CommunityApi
import io.github.luotianhao21.pangguai.community.data.remote.api.HttpCommunityApi
import io.github.luotianhao21.pangguai.community.data.remote.http.JsonHttpClient
import io.github.luotianhao21.pangguai.community.data.remote.official.OfficialConfig
import io.github.luotianhao21.pangguai.community.data.remote.official.OfficialGateway
import io.github.luotianhao21.pangguai.community.data.remote.official.OfficialHttpGateway
import io.github.luotianhao21.pangguai.community.data.remote.official.UpstreamTokenStore
import io.github.luotianhao21.pangguai.community.data.repository.ChangeWriter
import io.github.luotianhao21.pangguai.community.data.repository.DeviceRepository
import io.github.luotianhao21.pangguai.community.data.repository.DeviceStateCache
import io.github.luotianhao21.pangguai.community.data.repository.HlcProvider
import io.github.luotianhao21.pangguai.community.data.repository.LibraryRepository
import io.github.luotianhao21.pangguai.community.data.repository.OrderRepository
import io.github.luotianhao21.pangguai.community.data.repository.PaymentRepository
import io.github.luotianhao21.pangguai.community.data.repository.SessionRepository
import io.github.luotianhao21.pangguai.community.data.repository.SessionCommunityLinker
import io.github.luotianhao21.pangguai.community.data.repository.UpstreamAuthRepository
import io.github.luotianhao21.pangguai.community.data.repository.UpstreamTokenVault
import io.github.luotianhao21.pangguai.community.app.alipay.AlipayBridge
import io.github.luotianhao21.pangguai.community.app.alipay.AlipaySdkBridge
import io.github.luotianhao21.pangguai.community.data.update.UpdateRepository
import io.github.luotianhao21.pangguai.community.data.sync.SyncCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/**
 * Manual dependency graph.
 *
 * One container per process, created by [PangGuaiApplication]. Everything that touches I/O is a
 * singleton here: one OkHttp client, one Room database, one HLC per account.
 */
class AppContainer(context: Context) {

    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val json: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        isLenient = true
        encodeDefaults = false
    }

    val time: TimeProvider = TimeProvider.Wall
    val ids: IdGenerator = UuidGenerator

    val database: PangGuaiDatabase = PangGuaiDatabase.build(context)

    val settingsStore: SettingsStore = SettingsStore(
        context = context,
        idGenerator = ids,
        defaultBaseUrl = BuildConfigCompat.apiBaseUrl(),
    )

    val sessionStore: SessionStore = KeystoreSessionStore(context)

    private val appContext = context.applicationContext

    /** 系统是否处于深色模式（跟随系统时使用）。 */
    fun systemDark(): Boolean {
        val mode = appContext.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK
        return mode == android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

    /** Upstream PangGuai token; held in memory only, never persisted. */
    val upstreamTokens: UpstreamTokenStore = UpstreamTokenStore()

    val okHttpClient: OkHttpClient = JsonHttpClient.defaultClient()

    /** Holds the current Activity for the few APIs that require one (Alipay SDK, installer). */
    val androidHost: AndroidHost = AndroidHost()

    val alipayBridge: AlipayBridge = AlipaySdkBridge(activityProvider = { androidHost.activity() })

    val communityApi: CommunityApi by lazy {
        val base = BuildConfigCompat.apiBaseUrl().toHttpUrlOrNull() ?: "https://pangguai.invalid/".toHttpUrl()
        HttpCommunityApi(JsonHttpClient(base, json, okHttpClient), json)
    }

    val sessionRepository: SessionRepository = SessionRepository(
        api = communityApi,
        sessionStore = sessionStore,
        settingsStore = settingsStore,
        database = database,
        time = time,
    )

    val upstreamTokenVault: UpstreamTokenVault = UpstreamTokenVault(context)

    val upstreamAuthRepository: UpstreamAuthRepository by lazy {
        UpstreamAuthRepository(
            gateway = officialGateway,
            tokenStore = upstreamTokens,
            identityStore = upstreamTokenVault,
            linker = SessionCommunityLinker(sessionRepository),
        )
    }

    val officialConfig: OfficialConfig = OfficialConfig(
        appSecret = BuildConfigCompat.upstreamAppSecret().ifBlank { null },
        locationSecret = BuildConfigCompat.upstreamLocationSecret().ifBlank { null },
        installId = "",
    )

    /**
     * Real gateway when the upstream secret is present, otherwise the fixture adapter that
     * reports "not configured" instead of faking a connection.
     */
    /**
     * Always the real HTTP gateway. When the signing secret is absent every call fails with
     * OfficialErrors.NOT_CONFIGURED; there is no fixture fallback in a production build, so the
     * app can never present sample devices or orders as real data.
     */
    val officialGateway: OfficialGateway by lazy {
        OfficialHttpGateway(
            config = officialConfig,
            tokenProvider = { upstreamTokens.current() },
            installIdProvider = { settingsStore.installId() },
            client = okHttpClient,
            json = json,
            time = time,
        )
    }

    val hlcProvider: HlcProvider = HlcProvider(
        deviceIdProvider = { settingsStore.installId() },
        time = time,
        database = database,
    )

    val changeWriter: ChangeWriter = ChangeWriter(database, json, ids, time)

    val libraryRepository: LibraryRepository = LibraryRepository(
        database = database,
        writer = changeWriter,
        hlcProvider = hlcProvider,
        ids = ids,
        time = time,
        json = json,
    )

    val deviceStateCache: DeviceStateCache = DeviceStateCache(
        scope = applicationScope,
        time = time,
    )

    val deviceRepository: DeviceRepository = DeviceRepository(
        gateway = officialGateway,
        cache = deviceStateCache,
        time = time,
    )

    val orderRepository: OrderRepository = OrderRepository(
        database = database,
        gateway = officialGateway,
        time = time,
    )

    val paymentRepository: PaymentRepository = PaymentRepository(
        gateway = officialGateway,
        time = time,
    )

    val syncCoordinator: SyncCoordinator = SyncCoordinator(
        api = communityApi,
        sessionRepository = sessionRepository,
        database = database,
        settingsStore = settingsStore,
        hlcProvider = hlcProvider,
        json = json,
        time = time,
    )

    val updateRepository: UpdateRepository = UpdateRepository(
        context = context,
        api = communityApi,
        client = okHttpClient,
        currentVersionCode = { BuildConfigCompat.versionCode() },
    )

    private val lifecycleObserver = object : DefaultLifecycleObserver {
        override fun onStop(owner: LifecycleOwner) {
            // Device availability is not worth caching across a background trip.
            deviceStateCache.invalidateAll()
        }

        override fun onStart(owner: LifecycleOwner) {
            applicationScope.launch { runCatching { settingsStore.ensureInstallId() } }
        }
    }

    fun attachLifecycle() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(lifecycleObserver)
    }
}
