package io.github.luotianhao21.pangguai.community.core.log

import android.util.Log

/**
 * Logging facade with a hard rule: sensitive values never reach the log.
 *
 * Callers pass short opaque identifiers (accountKey prefix, orderNo) — the helpers below
 * additionally mask anything that looks like a token or a phone number, so an accidental
 * `PgLogger.d(tag, session.toString())` cannot leak a credential.
 */
interface LogSink {
    fun write(level: Int, tag: String, message: String, throwable: Throwable?)
}

object PgLogger {
    private const val DEFAULT_TAG = "PangGuai"

    @Volatile
    private var sink: LogSink = NoopSink

    fun install(newSink: LogSink) {
        sink = newSink
    }

    fun v(tag: String = DEFAULT_TAG, message: String) = sink.write(Log.VERBOSE, tag, redact(message), null)
    fun d(tag: String = DEFAULT_TAG, message: String) = sink.write(Log.DEBUG, tag, redact(message), null)
    fun i(tag: String = DEFAULT_TAG, message: String) = sink.write(Log.INFO, tag, redact(message), null)
    fun w(tag: String = DEFAULT_TAG, message: String, throwable: Throwable? = null) =
        sink.write(Log.WARN, tag, redact(message), throwable)

    fun e(tag: String = DEFAULT_TAG, message: String, throwable: Throwable? = null) =
        sink.write(Log.ERROR, tag, redact(message), throwable)

    /** Masks long hex/base64 blobs, phone numbers and bearer tokens. */
    fun redact(message: String): String {
        var result = message
        result = PHONE.replace(result) { match -> match.value.replaceRange(3, 7, "****") }
        result = BEARER.replace(result, "$1***")
        result = LONG_SECRET.replace(result, "<redacted>")
        return result
    }

    private val PHONE = Regex("(?<!\\d)(1[3-9]\\d)(\\d{4})(\\d{4})(?!\\d)")
    private val BEARER = Regex("(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]{8,}")
    private val LONG_SECRET = Regex("(?<![A-Za-z0-9])[A-Za-z0-9+/_-]{32,}={0,2}(?![A-Za-z0-9])")

    private object NoopSink : LogSink {
        override fun write(level: Int, tag: String, message: String, throwable: Throwable?) = Unit
    }
}

/** Android logcat implementation, used in both debug and release (release filters INFO+). */
class AndroidLogger(private val verbose: Boolean) : LogSink {
    override fun write(level: Int, tag: String, message: String, throwable: Throwable?) {
        if (!verbose && level < Log.INFO) return
        val safeTag = tag.take(23)
        when {
            throwable != null -> Log.println(level, safeTag, "$message\n${Log.getStackTraceString(throwable)}")
            else -> Log.println(level, safeTag, message)
        }
    }
}
