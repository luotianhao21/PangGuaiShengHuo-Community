package io.github.luotianhao21.pangguai.community.data.repository

/**
 * Which account owns local rows.
 *
 * The app is local-first: folders, ordering, remarks and device cards exist **before** an account
 * is bound. Those rows live under a per-install guest key and are migrated to the real account
 * once the user signs in; sync then pushes them like any other change.
 */
object AccountScope {

    const val GUEST_PREFIX = "local-"

    /** Fallback used only until the persisted install id has been read. */
    const val PENDING_GUEST_KEY = "local-pending"

    fun keyFor(sessionAccountKey: String?, installId: String?): String =
        sessionAccountKey?.takeIf { it.isNotBlank() }
            ?: if (installId.isNullOrBlank()) PENDING_GUEST_KEY else GUEST_PREFIX + installId

    fun isGuest(accountKey: String): Boolean = accountKey.startsWith(GUEST_PREFIX)

    /** Guest keys that may still hold rows and therefore must be migrated on sign-in. */
    fun guestKeysFor(installId: String?): List<String> = buildList {
        add(PENDING_GUEST_KEY)
        if (!installId.isNullOrBlank()) add(GUEST_PREFIX + installId)
    }
}
