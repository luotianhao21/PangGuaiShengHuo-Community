package io.github.luotianhao21.pangguai.community.core.util

/**
 * Explicit success/failure channel used across the data layer. Coroutines + exceptions
 * are used only for genuinely exceptional conditions (cancellation, programming errors).
 */
sealed interface Outcome<out T> {
    data class Success<T>(val value: T) : Outcome<T>
    data class Failure(val error: AppError) : Outcome<Nothing>

    val isSuccess: Boolean get() = this is Success

    fun valueOrNull(): T? = (this as? Success)?.value

    fun errorOrNull(): AppError? = (this as? Failure)?.error

    fun <R> map(transform: (T) -> R): Outcome<R> = when (this) {
        is Success -> Success(transform(value))
        is Failure -> this
    }

    fun <R> flatMap(transform: (T) -> Outcome<R>): Outcome<R> = when (this) {
        is Success -> transform(value)
        is Failure -> this
    }

    fun onSuccess(action: (T) -> Unit): Outcome<T> {
        if (this is Success) action(value)
        return this
    }

    fun onFailure(action: (AppError) -> Unit): Outcome<T> {
        if (this is Failure) action(error)
        return this
    }

    companion object {
        fun <T> success(value: T): Outcome<T> = Success(value)
        fun <T> failure(error: AppError): Outcome<T> = Failure(error)
    }
}

/**
 * Domain-level error taxonomy. Messages are already user-safe: they never contain
 * tokens, phone numbers or raw server payloads.
 */
sealed class AppError(open val message: String, open val cause: Throwable? = null) {
    data class Network(override val message: String = "网络连接不可用", override val cause: Throwable? = null) : AppError(message, cause)

    data class Timeout(override val message: String = "请求超时", override val cause: Throwable? = null) : AppError(message, cause)

    data class Unauthorized(override val message: String = "登录状态已失效") : AppError(message)

    data class Forbidden(override val message: String = "没有操作权限") : AppError(message)

    data class NotFound(override val message: String = "资源不存在") : AppError(message)

    data class Conflict(override val message: String = "数据版本冲突", val serverHlc: String? = null) : AppError(message)

    /**
     * `422 clock_skew`: the HLC wall clock is further ahead of the server than allowed. The
     * response carries the server time so the client can correct once instead of dropping data.
     */
    data class ClockSkew(
        val serverTimeMs: Long? = null,
        val maxFutureOffsetMs: Long? = null,
        override val message: String = "本机时钟与服务器偏差过大",
    ) : AppError(message)

    data class RateLimited(
        override val message: String = "请求过于频繁",
        val retryAfterMillis: Long = 0L,
    ) : AppError(message)

    data class Server(
        val code: Int,
        val serverCode: String? = null,
        override val message: String = "服务暂时不可用",
    ) : AppError(message)

    data class Serialization(override val message: String = "数据格式不正确", override val cause: Throwable? = null) : AppError(message, cause)

    data class InvalidInput(override val message: String) : AppError(message)

    data class Storage(override val message: String = "本地存储异常", override val cause: Throwable? = null) : AppError(message, cause)

    data object Cancelled : AppError("操作已取消")

    data class Unknown(override val message: String = "未知错误", override val cause: Throwable? = null) : AppError(message, cause)

    /** Short, log-safe identifier. Never includes the raw message payload. */
    val kind: String
        get() = when (this) {
            is Network -> "network"
            is Timeout -> "timeout"
            is Unauthorized -> "unauthorized"
            is Forbidden -> "forbidden"
            is NotFound -> "not_found"
            is Conflict -> "conflict"
            is ClockSkew -> "clock_skew"
            is RateLimited -> "rate_limited"
            is Server -> "server_$code"
            is Serialization -> "serialization"
            is InvalidInput -> "invalid_input"
            is Storage -> "storage"
            Cancelled -> "cancelled"
            is Unknown -> "unknown"
        }

    /** Retryable errors are the only ones the sync engine keeps in the outbox. */
    val isRetryable: Boolean
        get() = when (this) {
            is Network, is Timeout, is RateLimited -> true
            is Server -> code >= 500
            else -> false
        }
}
