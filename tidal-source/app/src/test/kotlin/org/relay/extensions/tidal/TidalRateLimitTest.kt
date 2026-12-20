package org.relay.extensions.tidal

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TidalRateLimitTest {
    @Test
    fun parsesRetryAfterAsSecondsOrAnHttpDate() {
        assertEquals(120L, parseTidalRetryAfterSeconds("120", 1_000_000L))
        assertNull(parseTidalRetryAfterSeconds(null, 1_000_000L))
        assertNull(parseTidalRetryAfterSeconds("0", 1_000_000L))
        assertNull(parseTidalRetryAfterSeconds("-5", 1_000_000L))
        assertNull(parseTidalRetryAfterSeconds("later", 1_000_000L))

        val header = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("GMT") }
            .format(Date(1_000_000L + 90_000L))
        assertEquals(90L, parseTidalRetryAfterSeconds(header, 1_000_000L))
    }

    @Test
    fun rateLimitGateHonorsRetryAfterAndNeverShortensACooldown() {
        var now = 1_000_000L
        val gate = TidalRequestGate { now }
        gate.requireReady()

        val first = gate.onHttpFailure(429, "", "3")
        assertNotNull(first)
        assertEquals(3L, first!!.waitSeconds)
        assertEquals(TidalCooldownKind.RATE_LIMIT, first.kind)
        assertTrue(first.message!!.contains("3 seconds"))

        now += 1_000L
        val shorter = gate.onHttpFailure(429, "{}", "1")
        assertNotNull(shorter)
        assertEquals(2L, shorter!!.waitSeconds)

        now += 1_999L
        val stillBlocked = assertThrows(TidalRateLimitedException::class.java) { gate.requireReady() }
        assertEquals(1L, stillBlocked.waitSeconds)

        now += 1L
        gate.requireReady()
    }

    @Test
    fun antiAbuse403StartsALongCooldownButAnOrdinary403DoesNot() {
        val abuseGate = TidalRequestGate { 0L }
        val abuse = abuseGate.onHttpFailure(403, """{"error":"abuse_detected"}""", null)
        assertNotNull(abuse)
        assertEquals(TidalCooldownKind.ABUSE, abuse!!.kind)
        assertEquals(1_800L, abuse.waitSeconds)
        assertTrue(abuse.message!!.contains("30 minutes"))
        assertEquals(TidalCooldownKind.ABUSE, assertThrows(TidalRateLimitedException::class.java) { abuseGate.requireReady() }.kind)

        val ordinaryGate = TidalRequestGate { 0L }
        assertNull(ordinaryGate.onHttpFailure(403, """{"error":"forbidden"}""", null))
        ordinaryGate.requireReady()
    }

    @Test
    fun rateLimitedPlaybackDoesNotImmediatelyTryHighQuality() {
        val blocked = TidalRequestGate { 0L }.onHttpFailure(429, "", "4")!!
        val urls = mutableListOf<String>()
        val thrown = assertThrows(TidalRateLimitedException::class.java) {
            resolveTidalStreamUrl("123") { url ->
                urls += url
                throw blocked
            }
        }
        assertSame(blocked, thrown)
        assertEquals(1, urls.size)
        assertTrue(urls.single().contains("audioquality=LOSSLESS"))
        assertFalse(urls.single().contains("audioquality=HIGH"))
    }

    @Test
    fun ordinaryPlaybackFailureStillTriesHighQuality() {
        val urls = mutableListOf<String>()
        assertThrows(IllegalStateException::class.java) {
            resolveTidalStreamUrl("123") { url ->
                urls += url
                throw IllegalStateException("not available")
            }
        }
        assertEquals(3, urls.size)
        assertTrue(urls[0].contains("audioquality=LOSSLESS"))
        assertTrue(urls[1].contains("audioquality=HIGH"))
        assertTrue(urls[2].contains("audioquality=LOW"))
    }

    @Test
    fun requestedQualityPutsItsTierFirst() {
        val urls = mutableListOf<String>()
        assertThrows(IllegalStateException::class.java) {
            resolveTidalStreamUrl("123", "low") { url ->
                urls += url
                throw IllegalStateException("not available")
            }
        }
        assertEquals(3, urls.size)
        assertTrue(urls[0].contains("audioquality=LOW"))
        assertTrue(urls[1].contains("audioquality=HIGH"))
        assertTrue(urls[2].contains("audioquality=LOSSLESS"))
    }
}
