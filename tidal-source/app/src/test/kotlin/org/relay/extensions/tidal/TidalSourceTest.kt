package org.relay.extensions.tidal

import dev.relay.music.source.api.RelaySourceAccount
import dev.relay.music.source.api.RelaySourceFactory
import dev.relay.music.source.api.RelaySourceApi
import dev.relay.music.source.contract.RelaySourceContractTest
import java.nio.charset.StandardCharsets
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TidalSourceTest : RelaySourceContractTest() {
    override fun createFactory(): RelaySourceFactory = TidalSourceFactory()

    @Test
    fun sourceDeclaresADeviceAccountAtApiLevelFour() {
        val factory = TidalSourceFactory()
        assertEquals(RelaySourceApi.DEVICE_ACCOUNT_VERSION, factory.getApiVersion())
        val source = factory.createSources().single()
        source.applySettings(emptyMap())
        assertTrue(source.getListings().any { it.id == "favorites" })
        assertTrue(source.getSettings().none { it.id == "client-id" })
        val spec = (factory as RelaySourceAccount).getAccountSpec()
        if (BuildConfig.TIDAL_DEVICE_CLIENT_ID.isBlank() || BuildConfig.TIDAL_DEVICE_CLIENT_SECRET.isBlank()) {
            assertNull(spec)
        } else {
            assertNotNull(spec)
            assertTrue(spec!!.isDeviceCode)
            assertEquals("Tidal", spec.providerName)
            assertEquals("https://auth.tidal.com/v1/oauth2/device_authorization", spec.authorizationUrl)
            assertEquals("https://auth.tidal.com/v1/oauth2/token", spec.tokenUrl)
            assertTrue(spec.clientSecret.isNotBlank())
            assertTrue(spec.scopes.contains("r_usr"))
        }
    }

    @Test
    fun deviceAccountSpecCarriesCredentialsAndLegacyScopes() {
        val spec = createTidalAccountSpec("client-id", "client-secret", "", "")
        assertNotNull(spec)
        assertTrue(spec!!.isDeviceCode)
        assertEquals("Tidal", spec.providerName)
        assertEquals("https://auth.tidal.com/v1/oauth2/device_authorization", spec.authorizationUrl)
        assertEquals("r_usr w_usr w_sub", spec.scopes)
        assertEquals("client-secret", spec.clientSecret)
        assertEquals("client-id", spec.refreshClientId)
        assertEquals("client-secret", spec.refreshClientSecret)
        assertNull(createTidalAccountSpec("", "", "", ""))
    }

    @Test
    fun parsesSearchTracksAndSkipsRowsRelayCannotUse() {
        val json = """
            {
              "tracks": {
                "limit": 50,
                "offset": 0,
                "totalNumberOfItems": 10,
                "items": [
                  {
                    "track": {
                      "id": 101,
                      "title": "First Light",
                      "duration": 205,
                      "streamReady": true,
                      "allowStreaming": true,
                      "artist": { "name": "Artist One" },
                      "album": {
                        "title": "Album One",
                        "cover": "8f2d544e-2452-46de-ba70-25498434e2ef"
                      }
                    },
                    "sources": ["SUGGESTED_TRACKS"]
                  },
                  {
                    "id": 102,
                    "title": "Second",
                    "duration": 180,
                    "streamReady": true,
                    "allowStreaming": true,
                    "artists": [{ "name": "Artist A" }, { "name": "Artist B" }],
                    "album": { "title": "Album Two", "cover": "not-a-cover" }
                  },
                  {
                    "track": {
                      "id": 103,
                      "title": "Unavailable",
                      "duration": 100,
                      "streamReady": false,
                      "artist": { "name": "Nobody" }
                    }
                  },
                  {
                    "track": {
                      "id": 104,
                      "title": "No artist",
                      "duration": 100
                    }
                  }
                ]
              }
            }
        """.trimIndent()
        val page = parseTidalTrackPage(json, pageSize = 50, offset = 0)
        assertEquals(2, page.tracks.size)
        assertTrue(page.hasNext)
        assertEquals("101", page.tracks[0].id)
        assertEquals("First Light", page.tracks[0].title)
        assertEquals("Artist One", page.tracks[0].artist)
        assertEquals("Album One", page.tracks[0].album)
        assertEquals(205_000L, page.tracks[0].durationMs)
        assertEquals(
            "https://resources.tidal.com/images/8f2d544e/2452/46de/ba70/25498434e2ef/640x640.jpg",
            page.tracks[0].artworkUrl,
        )
        assertNull(page.tracks[0].streamUrl)
        assertEquals("102", page.tracks[1].id)
        assertEquals("Artist A, Artist B", page.tracks[1].artist)
        assertNull(page.tracks[1].artworkUrl)
    }

    @Test
    fun parsesFavoritesItemsAndPageEndFromTheReportedTotal() {
        val json = """
            {
              "limit": 50,
              "offset": 50,
              "totalNumberOfItems": 51,
              "items": [
                {
                  "created": "2026-01-01T00:00:00.000Z",
                  "item": {
                    "id": 201,
                    "title": "Saved Track",
                    "duration": 90,
                    "artist": { "name": "Saved Artist" },
                    "album": { "title": "Saved Album" }
                  }
                }
              ]
            }
        """.trimIndent()
        val page = parseTidalTrackPage(json, pageSize = 50, offset = 50)
        assertEquals(1, page.tracks.size)
        assertEquals("201", page.tracks[0].id)
        assertEquals("Saved Track", page.tracks[0].title)
        assertFalse(page.hasNext)
    }

    @Test
    fun parsesCurrentUserAndPlaybackManifest() {
        val user = parseTidalUserInfo(
            """{"data":{"id":"123456","type":"users","attributes":{"country":"AL","username":"listener"}}}""",
        )
        assertEquals(TidalUserInfo("123456", "AL"), user)
        assertNull(parseTidalUserInfo("""{"data":{"attributes":{"country":"AL"}}}"""))

        val manifest = """{"mimeType":"audio/flac","codecs":"flac","encryptionType":"NONE","urls":["https://cdn.example/stream.flac?token=x"]}"""
        val encoded = Base64.getEncoder().encodeToString(manifest.toByteArray(StandardCharsets.UTF_8))
        val full = """{"assetPresentation":"FULL","manifestMimeType":"application/vnd.tidal.bts","manifest":"$encoded"}"""
        val playback = parseTidalPlayback(full)
        assertEquals("https://cdn.example/stream.flac?token=x", playback.streamUrl)
        assertNull(playback.failure)

        val preview = parseTidalPlayback("""{"assetPresentation":"PREVIEW"}""")
        assertNull(preview.streamUrl)
        assertTrue(preview.failure.orEmpty().contains("preview"))
        val encrypted = parseTidalPlayback(
            """{"assetPresentation":"FULL","manifestMimeType":"application/vnd.tidal.bts","manifest":"${
                Base64.getEncoder().encodeToString(
                    """{"encryptionType":"AES","urls":["https://cdn.example/a.flac"]}""".toByteArray()
                )
            }"}""",
        )
        assertNull(encrypted.streamUrl)
        assertTrue(encrypted.failure.orEmpty().contains("encrypted"))
    }

    @Test
    fun helpersValidateTrackIdsCoversAndBase64() {
        assertEquals("hello", String(decodeTidalBase64("aGVsbG8="), StandardCharsets.UTF_8))
        assertEquals("??", String(decodeTidalBase64("Pz8="), StandardCharsets.UTF_8))
        assertEquals("Hello", tidalSearchTerm("title: Hello"))
        assertEquals("Hello", tidalSearchTerm("artist: Hello"))
        assertEquals("Plain query", tidalSearchTerm("Plain query"))
        assertEquals("123", requireTidalTrackId(" 123 "))
        assertTrue(runCatching { requireTidalTrackId("../123") }.isFailure)
        assertNotNull(tidalArtworkUrl("8f2d544e-2452-46de-ba70-25498434e2ef"))
        assertNull(tidalArtworkUrl("../../etc/passwd"))
        assertTrue(isCountryCode("AL"))
        assertFalse(isCountryCode("al"))
        assertFalse(isUsableClientId("two words"))
    }
}
