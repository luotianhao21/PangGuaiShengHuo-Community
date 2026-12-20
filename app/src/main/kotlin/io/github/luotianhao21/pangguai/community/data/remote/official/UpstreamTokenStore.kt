package io.github.luotianhao21.pangguai.community.data.remote.official

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Holds the upstream PangGuai login token obtained by the user's own login flow.
 *
 * Deliberately memory-only: the upstream token can place orders and is therefore never written
 * to disk, never logged and never included in backups. It is also never *required* — without it
 * the gateway simply reports `401` for authenticated calls.
 */
class UpstreamTokenStore {
    private val _token = MutableStateFlow<String?>(null)
    val token: StateFlow<String?> = _token.asStateFlow()

    fun set(token: String?) {
        _token.value = token?.takeIf { it.isNotBlank() }
    }

    fun clear() = set(null)

    suspend fun current(): String? = _token.value

    val isSignedIn: Boolean get() = !_token.value.isNullOrBlank()
}
