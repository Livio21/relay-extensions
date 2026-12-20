package org.relay.extensions.tidal

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

internal enum class TidalCooldownKind { RATE_LIMIT, ABUSE }

internal class TidalRateLimitedException(
    val waitSeconds: Long,
    val kind: TidalCooldownKind,
    message: String,
) : Exception(message)

/**
 * Tidal's API rate limits are account-wide: requests made while a limit is active only prolong
 * the cooldown. This gate stops all Tidal API requests until the current cooldown expires.
 *
 * 429 uses the Retry-After header, falling back to 60 seconds. Tidal's anti-abuse 403 is
 * recognised by the body's "abuse" or "suspend" wording (the same signal python-tidal uses) and
 * falls back to 30 minutes. A longer active cooldown is never shortened.
 */
internal class TidalRequestGate(
    private val nowEpochMs: () -> Long = System::currentTimeMillis,
) {
    private var blockedUntilEpochMs = 0L
    private var blockedKind = TidalCooldownKind.RATE_LIMIT

    /** Throws when a prior 429 or anti-abuse response is still in its cooldown. */
    @Synchronized
    fun requireReady() {
        val remaining = remainingSecondsLocked()
        if (remaining > 0L) throw tidalCooldown(blockedKind, remaining)
    }

    /**
     * Registers a rate-limit or anti-abuse response. Returns the error for the caller to throw,
     * or null when the response is an ordinary failure. This does not wait or retry: the caller
     * fails the operation immediately and every later request fails until the cooldown ends.
     */
    @Synchronized
    fun onHttpFailure(
        status: Int,
        body: String,
        retryAfterHeader: String?,
    ): TidalRateLimitedException? {
        val kind = when {
            status == 429 -> TidalCooldownKind.RATE_LIMIT
            status == 403 && looksLikeTidalAbuse(body) -> TidalCooldownKind.ABUSE
            else -> return null
        }
        val now = nowEpochMs()
        val requested = parseTidalRetryAfterSeconds(retryAfterHeader, now)
            ?: if (kind == TidalCooldownKind.ABUSE) {
                TIDAL_ABUSE_BACKOFF_SECONDS
            } else {
                TIDAL_RATE_LIMIT_BACKOFF_SECONDS
            }
        val waitSeconds = requested.coerceIn(1L, TIDAL_MAX_BACKOFF_SECONDS)
        val until = now + waitSeconds * 1_000L
        if (until > blockedUntilEpochMs) {
            blockedUntilEpochMs = until
            blockedKind = kind
        }
        return tidalCooldown(blockedKind, remainingSecondsLocked())
    }

    private fun remainingSecondsLocked(): Long {
        val remainingMs = blockedUntilEpochMs - nowEpochMs()
        return if (remainingMs > 0L) (remainingMs + 999L) / 1_000L else 0L
    }

    private fun tidalCooldown(kind: TidalCooldownKind, seconds: Long): TidalRateLimitedException {
        val wait = formatTidalWait(seconds)
        val message = when (kind) {
            TidalCooldownKind.RATE_LIMIT ->
                "Tidal rate-limited the request (HTTP 429). Try again in $wait."
            TidalCooldownKind.ABUSE ->
                "Tidal blocked the request for suspected abuse (HTTP 403). Wait $wait before trying again."
        }
        return TidalRateLimitedException(seconds, kind, message)
    }
}

internal fun looksLikeTidalAbuse(body: String): Boolean =
    body.contains("abuse", ignoreCase = true) || body.contains("suspend", ignoreCase = true)

/** Reads Retry-After as delta-seconds or an HTTP-date. Invalid, zero and past values are null. */
internal fun parseTidalRetryAfterSeconds(value: String?, nowEpochMs: Long): Long? {
    val text = value?.trim().orEmpty()
    if (text.isEmpty()) return null
    text.toLongOrNull()?.let { return it.takeIf { seconds -> seconds > 0L } }
    val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("GMT")
        isLenient = false
    }
    val position = ParsePosition(0)
    val date = format.parse(text, position) ?: return null
    if (position.index != text.length) return null
    return ((date.time - nowEpochMs + 999L) / 1_000L).takeIf { it > 0L }
}

internal fun formatTidalWait(seconds: Long): String {
    val safe = seconds.coerceAtLeast(1L)
    return when {
        safe < 60L -> "$safe ${if (safe == 1L) "second" else "seconds"}"
        safe < 3_600L -> {
            val minutes = (safe + 59L) / 60L
            "$minutes ${if (minutes == 1L) "minute" else "minutes"}"
        }
        else -> {
            val hours = (safe + 3_599L) / 3_600L
            "$hours ${if (hours == 1L) "hour" else "hours"}"
        }
    }
}

private const val TIDAL_RATE_LIMIT_BACKOFF_SECONDS = 60L
private const val TIDAL_ABUSE_BACKOFF_SECONDS = 30 * 60L
private const val TIDAL_MAX_BACKOFF_SECONDS = 24 * 60 * 60L
