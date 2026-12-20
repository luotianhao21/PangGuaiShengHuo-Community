package io.github.luotianhao21.pangguai.community.data.remote.http

import io.github.luotianhao21.pangguai.community.core.log.PgLogger
import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * OkHttp + kotlinx.serialization transport.
 *
 * Design notes:
 *  - Requests are cancellable: the coroutine cancellation cancels the underlying [Call].
 *  - Bodies are never logged (they may contain the upstream proof); only method, path, status
 *    and duration are logged.
 *  - Server errors are decoded from the shared `{"error":{"code","message"}}` envelope.
 */
class JsonHttpClient(
    private val baseUrl: HttpUrl,
    private val json: Json,
    private val client: OkHttpClient = defaultClient(),
) {

    suspend fun <T> get(
        path: String,
        serializer: DeserializationStrategy<T>,
        query: Map<String, String> = emptyMap(),
        bearer: String? = null,
    ): Outcome<T> {
        val url = buildUrl(path, query)
        val request = buildRequest(url, bearer) { get() }
        return execute(request, serializer)
    }

    suspend fun <T> post(
        path: String,
        body: String?,
        serializer: DeserializationStrategy<T>,
        bearer: String? = null,
    ): Outcome<T> {
        val request = buildRequest(buildUrl(path, emptyMap()), bearer) {
            post((body ?: "{}").toRequestBody(JSON_MEDIA_TYPE))
        }
        return execute(request, serializer)
    }

    suspend fun postNoContent(path: String, body: String?, bearer: String? = null): Outcome<Unit> {
        val request = buildRequest(buildUrl(path, emptyMap()), bearer) {
            post((body ?: "{}").toRequestBody(JSON_MEDIA_TYPE))
        }
        return executeNoContent(request)
    }

    suspend fun delete(path: String, bearer: String? = null): Outcome<Unit> {
        val request = buildRequest(buildUrl(path, emptyMap()), bearer) { delete() }
        return executeNoContent(request)
    }

    private fun buildUrl(path: String, query: Map<String, String>): HttpUrl {
        val builder = baseUrl.newBuilder()
        path.trimStart('/').split('/').filter { it.isNotEmpty() }.forEach { segment ->
            builder.addPathSegment(segment)
        }
        query.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        return builder.build()
    }

    private fun buildRequest(url: HttpUrl, bearer: String?, block: Request.Builder.() -> Request.Builder): Request {
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("X-Client", "pangguai-community-android")
        if (!bearer.isNullOrBlank()) builder.header("Authorization", "Bearer $bearer")
        return builder.block().build()
    }

    private suspend fun <T> execute(
        request: Request,
        serializer: DeserializationStrategy<T>,
    ): Outcome<T> {
        val started = System.nanoTime()
        val result = enqueue(request)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        PgLogger.d(
            "http",
            "${request.method} ${request.url.encodedPath} -> ${result.statusCode} ${elapsedMs}ms",
        )
        return when {
            result.error != null -> Outcome.failure(result.error)
            result.statusCode in 200..299 -> {
                val body = result.body
                if (body.isNullOrBlank()) {
                    Outcome.failure(AppError.Serialization("响应为空"))
                } else {
                    runCatching { json.decodeFromString(serializer, body) }
                        .fold(
                            onSuccess = { Outcome.success(it) },
                            onFailure = { Outcome.failure(AppError.Serialization("响应解析失败", it)) },
                        )
                }
            }
            else -> Outcome.failure(mapError(result.statusCode, result.body))
        }
    }

    private suspend fun executeNoContent(request: Request): Outcome<Unit> {
        val result = enqueue(request)
        return when {
            result.error != null -> Outcome.failure(result.error)
            result.statusCode in 200..299 -> Outcome.success(Unit)
            else -> Outcome.failure(mapError(result.statusCode, result.body))
        }
    }

    private class RawResponse(
        val statusCode: Int,
        val body: String?,
        val error: AppError? = null,
    )

    private suspend fun enqueue(request: Request): RawResponse =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    val error = when (e) {
                        is SocketTimeoutException -> AppError.Timeout(cause = e)
                        else -> AppError.Network(cause = e)
                    }
                    continuation.resume(RawResponse(0, null, error))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        val body = runCatching { response.body?.string() }.getOrNull()
                        continuation.resume(RawResponse(response.code, body))
                    }
                }
            })
        }

    private fun mapError(statusCode: Int, body: String?): AppError {
        val parsed = body?.let { runCatching { json.decodeFromString(ErrorEnvelopeDto.serializer(), it) }.getOrNull() }
        val code = parsed?.error?.code
        val message = parsed?.error?.message
        return when {
            statusCode == 401 -> AppError.Unauthorized(message ?: "登录状态已失效")
            statusCode == 403 -> AppError.Forbidden(message ?: "没有操作权限")
            statusCode == 404 -> AppError.NotFound(message ?: "资源不存在")
            statusCode == 409 -> AppError.Conflict(message ?: "数据版本冲突")
            statusCode == 413 -> AppError.InvalidInput(message ?: "请求内容过大")
            statusCode == 415 -> AppError.InvalidInput(message ?: "请求格式不受支持")
            statusCode == 422 && code == "clock_skew" -> {
                val details = body?.let {
                    runCatching {
                        json.parseToJsonElement(it).jsonObject["error"]?.jsonObject
                            ?.get("details")?.jsonObject
                    }.getOrNull()
                }
                fun field(name: String): Long? =
                    (details?.get(name) as? JsonPrimitive)?.content?.toLongOrNull()
                AppError.ClockSkew(
                    serverTimeMs = field("serverTimeMs"),
                    maxFutureOffsetMs = field("maxFutureOffsetMs"),
                    message = message ?: "本机时钟与服务器偏差过大",
                )
            }
            statusCode == 422 -> AppError.InvalidInput(message ?: "请求参数不合法")
            statusCode == 429 -> AppError.RateLimited(message ?: "请求过于频繁", retryAfterMillis = 5_000L)
            statusCode >= 500 -> AppError.Server(statusCode, code, message ?: "服务暂时不可用")
            else -> AppError.Server(statusCode, code, message ?: "请求失败（$statusCode）")
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}

/** `{"error":{"code","message"},"requestId"}` — shared by every endpoint (`openapi.yaml`). */
@kotlinx.serialization.Serializable
data class ErrorEnvelopeDto(
    val error: ErrorBodyDto? = null,
    val requestId: String? = null,
)

@kotlinx.serialization.Serializable
data class ErrorBodyDto(
    val code: String = "",
    val message: String = "",
)
