package com.componentvault.android.data

import java.util.Locale

/**
 * Serializes NFC reads, throttles rapid tag callbacks and deduplicates successful
 * reads by physical tag UID. Failed reads are deliberately not remembered so the
 * same spool can be presented again after the cooldown.
 */
internal class FilamentRfidScanGate(
    private val minimumIntervalMillis: Long = 900L,
) {
    enum class Decision { ACCEPTED, BUSY, COOLDOWN, DUPLICATE, INVALID_UID }

    private val successfulUids = linkedSetOf<String>()
    private var inFlight = false
    private var lastAttemptAt = Long.MIN_VALUE

    @Synchronized
    fun tryStart(uid: String?, nowMillis: Long): Decision {
        val normalized = normalizeUid(uid)
        if (normalized.isBlank()) return Decision.INVALID_UID
        if (normalized in successfulUids) return Decision.DUPLICATE
        if (inFlight) return Decision.BUSY
        if (lastAttemptAt != Long.MIN_VALUE && nowMillis - lastAttemptAt < minimumIntervalMillis) {
            return Decision.COOLDOWN
        }
        inFlight = true
        lastAttemptAt = nowMillis
        return Decision.ACCEPTED
    }

    @Synchronized
    fun finish(uid: String?, success: Boolean) {
        if (success) {
            normalizeUid(uid).takeIf(String::isNotBlank)?.let(successfulUids::add)
        }
        inFlight = false
    }

    @Synchronized
    fun hasRead(uid: String): Boolean = normalizeUid(uid) in successfulUids

    @Synchronized
    fun markRead(uid: String) {
        normalizeUid(uid).takeIf(String::isNotBlank)?.let(successfulUids::add)
    }

    @Synchronized
    fun forget(uid: String) {
        successfulUids.remove(normalizeUid(uid))
    }

    /** Clears the current batch while keeping UIDs already present in local inventory blocked. */
    @Synchronized
    fun clearSuccessful(preservedUids: Iterable<String> = emptyList()) {
        successfulUids.clear()
        preservedUids.asSequence().map(::normalizeUid).filter(String::isNotBlank).forEach(successfulUids::add)
    }

    @Synchronized
    fun successfulCount(): Int = successfulUids.size

    private fun normalizeUid(uid: String?): String = uid.orEmpty()
        .filterNot(Char::isWhitespace)
        .uppercase(Locale.ROOT)
}
