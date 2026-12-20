package org.relay.extensions.tidal

import dev.relay.music.source.api.BaseRelaySource
import dev.relay.music.source.api.RelaySource
import dev.relay.music.source.api.RelaySourceAccount
import dev.relay.music.source.api.RelaySourceAccountSpec
import dev.relay.music.source.api.RelaySourceApi
import dev.relay.music.source.api.RelaySourceFactory
import dev.relay.music.source.api.RelaySourceListing
import dev.relay.music.source.api.RelaySourcePage
import dev.relay.music.source.api.RelaySourceSetting
import dev.relay.music.source.api.RelaySourceTrack
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import org.json.JSONObject

/**
 * The host detects the account on the factory entry object. Keeping one source instance here lets
 * the factory forward the spec and access token to the source that uses them.
 */
class TidalSourceFactory : RelaySourceFactory, RelaySourceAccount {
    private val source = TidalSource()

    override fun getApiVersion() = RelaySourceApi.DEVICE_ACCOUNT_VERSION
    override fun createSources(): List<RelaySource> = listOf(source)
    override fun getAccountSpec(): RelaySourceAccountSpec? = createTidalAccountSpec(
        BuildConfig.TIDAL_DEVICE_CLIENT_ID,
        BuildConfig.TIDAL_DEVICE_CLIENT_SECRET,
        BuildConfig.TIDAL_REFRESH_CLIENT_ID,
        BuildConfig.TIDAL_REFRESH_CLIENT_SECRET,
    )
    override fun applyAccessToken(accessToken: String?, expiresAtEpochMs: Long) {
        source.applyAccountToken(accessToken, expiresAtEpochMs)
    }

}

internal fun createTidalAccountSpec(
    clientId: String,
    clientSecret: String,
    refreshClientId: String,
    refreshClientSecret: String,
): RelaySourceAccountSpec? {
    val id = clientId.trim()
    val secret = clientSecret.trim()
    if (id.isEmpty() || secret.isEmpty()) return null
    return RelaySourceAccountSpec.deviceCode(
        "Tidal",
        DEVICE_AUTHORIZATION_URL,
        TOKEN_URL,
        id,
        secret,
        ACCOUNT_SCOPES,
        refreshClientId.trim().ifEmpty { id },
        refreshClientSecret.trim().ifEmpty { secret },
    )
}

private class TidalSource : BaseRelaySource() {
    @Volatile private var accessToken: String? = null
    @Volatile private var audioQuality = RelaySourceApi.QUALITY_HIGH
    @Volatile private var countryOverride = ""
    @Volatile private var userInfo: TidalUserInfo? = null
    private val requestGate = TidalRequestGate()

    override fun getId() = "tidal"

    override fun getName() = "Tidal"

    override fun getListings(): List<RelaySourceListing> = listOf(
        RelaySourceListing(FAVORITES_LISTING, "Favorites"),
    )

    override fun getSettings(): List<RelaySourceSetting> = listOf(
        RelaySourceSetting("country", "Country code", RelaySourceSetting.Type.TEXT, ""),
    )

    override fun applySettings(values: Map<String, String>) {
        val nextCountry = values["country"]?.trim()?.uppercase(Locale.ROOT)?.takeIf(::isCountryCode) ?: ""
        if (nextCountry != countryOverride) userInfo = null
        countryOverride = nextCountry
    }

    fun applyAccountToken(accessToken: String?, expiresAtEpochMs: Long) {
        val nextToken = accessToken?.trim()?.takeIf(String::isNotEmpty)
        if (nextToken != this.accessToken) userInfo = null
        this.accessToken = nextToken
    }

    override fun search(query: String, page: Int): RelaySourcePage {
        require(page in 1..MAX_PAGE) { "Tidal page is out of range." }
        val term = tidalSearchTerm(query)
        if (term.isEmpty()) {
            // Favorites are a best-effort default; search itself must remain available if the
            // account's collection scope is missing.
            return try {
                favoritesPage(page)
            } catch (error: TidalRateLimitedException) {
                throw error
            } catch (_: Exception) {
                RelaySourcePage(emptyList(), false)
            }
        }
        val offset = (page - 1) * PAGE_SIZE
        val country = countryForRequest()
        val url = tidalUrl(
            "$API_V1/search/tracks",
            listOf(
                "query" to term,
                "limit" to PAGE_SIZE.toString(),
                "offset" to offset.toString(),
                "countryCode" to country,
            ),
        )
        return parseTidalTrackPage(fetchJson(url), pageSize = PAGE_SIZE, offset = offset).toRelayPage()
    }

    override fun browse(listingId: String, page: Int): RelaySourcePage {
        require(page in 1..MAX_PAGE) { "Tidal page is out of range." }
        require(listingId == FAVORITES_LISTING) { "Unknown Tidal listing." }
        return favoritesPage(page)
    }

    override fun resolveStreamUrl(trackId: String): String {
        return resolveTidalStreamUrl(trackId, audioQuality, ::fetchJson)
    }

    override fun applyQuality(quality: String) {
        audioQuality = when (quality) {
            RelaySourceApi.QUALITY_MEDIUM -> RelaySourceApi.QUALITY_MEDIUM
            RelaySourceApi.QUALITY_LOW -> RelaySourceApi.QUALITY_LOW
            else -> RelaySourceApi.QUALITY_HIGH
        }
    }

    override fun getMediaRequestHeaders(): Map<String, String> = mapOf(
        "User-Agent" to USER_AGENT,
        "Accept" to "audio/*, */*",
    )

    private fun favoritesPage(page: Int): RelaySourcePage {
        val user = requireUserInfo()
        val offset = (page - 1) * PAGE_SIZE
        val country = countryForRequest()
        val url = tidalUrl(
            "$API_V1/users/${user.id}/favorites/tracks",
            listOf(
                "limit" to PAGE_SIZE.toString(),
                "offset" to offset.toString(),
                "countryCode" to country,
                "order" to "DATE",
                "orderDirection" to "DESC",
            ),
        )
        return parseTidalTrackPage(fetchJson(url), pageSize = PAGE_SIZE, offset = offset).toRelayPage()
    }

    private fun requireUserInfo(): TidalUserInfo {
        userInfo?.let { return it }
        val fetched = parseTidalUserInfo(fetchJson("$API_V2/users/me"))
            ?: error("Tidal did not return your account details.")
        userInfo = fetched
        return fetched
    }

    private fun countryForRequest(): String {
        if (countryOverride.isNotEmpty()) return countryOverride
        userInfo?.country?.takeIf(::isCountryCode)?.let { return it }
        val fetched = try {
            requireUserInfo()
        } catch (error: TidalRateLimitedException) {
            throw error
        } catch (_: Exception) {
            null
        }
        if (fetched != null && isCountryCode(fetched.country)) return fetched.country
        val localeCountry = Locale.getDefault().country.uppercase(Locale.ROOT)
        return localeCountry.takeIf(::isCountryCode) ?: DEFAULT_COUNTRY
    }

    private fun requireToken(): String = accessToken?.takeIf(String::isNotEmpty)
        ?: error("Sign in to Tidal first.")

    private fun fetchJson(url: String): String {
        require(url.startsWith("https://")) { "Tidal requests must use HTTPS." }
        val token = requireToken()
        requestGate.requireReady()
        val connection = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "*/*")
            setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            setRequestProperty("X-Platform", "android")
            setRequestProperty("X-Tidal-Platform", "android")
        }
        return try {
            val status = connection.responseCode
            val retryAfter = connection.getHeaderField("Retry-After")
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { readBounded(it) }.orEmpty()
            if (status !in 200..299) {
                requestGate.onHttpFailure(status, body, retryAfter)?.let { throw it }
                error(tidalErrorMessage(status, body))
            }
            body
        } finally {
            connection.disconnect()
        }
    }
}

internal fun resolveTidalStreamUrl(
    trackId: String,
    quality: String = RelaySourceApi.QUALITY_HIGH,
    getJson: (String) -> String,
): String {
    val id = requireTidalTrackId(trackId)
    var lastProblem: String? = null
    for (streamQuality in tidalQualityOrder(quality)) {
        try {
            val json = getJson(
                tidalUrl(
                    "$API_V1/tracks/$id/playbackinfo",
                    listOf(
                        "audioquality" to streamQuality,
                        "playbackmode" to "STREAM",
                        "assetpresentation" to "FULL",
                        "immersiveaudio" to "false",
                    ),
                ),
            )
            val playback = parseTidalPlayback(json)
            playback.streamUrl?.let { return it }
            lastProblem = playback.failure ?: lastProblem
        } catch (error: TidalRateLimitedException) {
            // A lower quality is no help while the account is out of API budget. Retrying HIGH
            // immediately would only extend the cooldown.
            throw error
        } catch (error: Exception) {
            lastProblem = error.message ?: lastProblem
        }
    }
    throw IllegalStateException(lastProblem ?: "Tidal did not return a playable stream for this track.")
}

private fun tidalUrl(base: String, parameters: List<Pair<String, String>>): String =
    base + "?" + parameters.joinToString("&") { (name, value) ->
        "${name.encode()}=" + value.encode()
    }

internal data class TidalUserInfo(val id: String, val country: String)

internal data class TidalPlayback(val streamUrl: String?, val failure: String? = null)

internal data class TidalPage(val tracks: List<RelaySourceTrack>, val hasNext: Boolean)

private fun TidalPage.toRelayPage(): RelaySourcePage = RelaySourcePage(tracks, hasNext)

internal fun tidalSearchTerm(query: String): String {
    val trimmed = query.trim()
    for (prefix in listOf("title:", "artist:", "album:")) {
        if (trimmed.startsWith(prefix, ignoreCase = true)) return trimmed.substring(prefix.length).trim()
    }
    return trimmed
}

internal fun isCountryCode(value: String): Boolean = value.matches(Regex("[A-Z]{2}"))

internal fun isUsableClientId(value: String): Boolean {
    val trimmed = value.trim()
    return trimmed.isNotEmpty() && trimmed.length <= MAX_CLIENT_ID_CHARS &&
        trimmed.none { it.isWhitespace() || it.code < 0x20 || it.code in 0x7F..0x9F }
}

internal fun requireTidalTrackId(value: String): String {
    val id = value.trim()
    require(id.matches(Regex("[0-9]{1,20}"))) { "Tidal track ID is invalid." }
    return id
}

internal fun tidalArtworkUrl(cover: String?): String? {
    val raw = cover?.trim()?.takeIf(COVER_ID_PATTERN::matches) ?: return null
    val slug = raw.replace('-', '/')
    return "https://resources.tidal.com/images/$slug/640x640.jpg"
}

/** Parses one Tidal track page (search results or a favorites page). */
internal fun parseTidalTrackPage(json: String, pageSize: Int, offset: Int): TidalPage {
    require(json.length <= MAX_RESPONSE_CHARS) { "Tidal response was too large." }
    val root = JSONObject(json)
    val page = root.optJSONObject("tracks")
        ?: root.optJSONObject("data")?.optJSONObject("tracks")
        ?: root
    val items = page.optJSONArray("items") ?: return TidalPage(emptyList(), false)
    val total = page.optLong("totalNumberOfItems", -1L)
    val returnedItems = items.length()
    val maximum = pageSize.coerceAtMost(MAX_PAGE_SIZE)
    val tracks = ArrayList<RelaySourceTrack>(returnedItems.coerceAtMost(maximum))
    val seen = HashSet<String>()
    for (index in 0 until returnedItems) {
        if (tracks.size >= maximum) break
        val item = items.optJSONObject(index) ?: continue
        val track = parseTidalTrack(item) ?: continue
        if (seen.add(track.id)) tracks += track
    }
    val hasNext = if (total >= 0L) {
        offset + returnedItems < total
    } else {
        returnedItems >= pageSize || returnedItems > maximum
    }
    return TidalPage(tracks, hasNext)
}

internal fun parseTidalTrack(wrapper: JSONObject): RelaySourceTrack? {
    val track = unwrapTidalTrack(wrapper) ?: return null
    if (track.has("streamReady") && !track.isNull("streamReady") && !track.optBoolean("streamReady")) return null
    if (track.has("allowStreaming") && !track.isNull("allowStreaming") && !track.optBoolean("allowStreaming")) return null
    val id = when (val raw = track.opt("id")) {
        is Number -> raw.toLong().takeIf { it > 0L }?.toString()
        is String -> raw.trim().toLongOrNull()?.takeIf { it > 0L }?.toString()
        else -> null
    } ?: return null
    val title = track.textOrNull("title")?.take(MAX_TEXT_CHARS) ?: return null
    val artist = tidalArtist(track)?.take(MAX_TEXT_CHARS) ?: return null
    val albumObject = track.optJSONObject("album")
    val album = albumObject?.textOrNull("title")?.take(MAX_TEXT_CHARS)
    val albumArtist = albumObject?.optJSONObject("artist")?.textOrNull("name")?.take(MAX_TEXT_CHARS)
    val releaseDate = (albumObject?.textOrNull("releaseDate") ?: track.textOrNull("releaseDate"))?.take(MAX_DATE_CHARS)
    val seconds = track.optLong("duration", -1L)
    val durationMs = seconds.takeIf { it in 1..86_400L }?.times(1_000L)
    return RelaySourceTrack(
        id,
        null,
        title,
        artist,
        album,
        albumArtist,
        releaseDate,
        durationMs,
        tidalArtworkUrl(albumObject?.textOrNull("cover")),
    )
}

internal fun parseTidalUserInfo(json: String): TidalUserInfo? {
    if (json.length > MAX_RESPONSE_CHARS) return null
    val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
    val data = root.optJSONObject("data") ?: root
    val id = when (val raw = data.opt("id")) {
        is Number -> raw.toLong().takeIf { it > 0L }?.toString()
        is String -> raw.trim().takeIf { it.matches(Regex("[0-9]{1,20}")) }
        else -> null
    } ?: return null
    val attributes = data.optJSONObject("attributes") ?: return null
    val country = (attributes.textOrNull("country") ?: attributes.textOrNull("countryCode"))
        ?.uppercase(Locale.ROOT)
        ?.takeIf(::isCountryCode)
        ?: ""
    return TidalUserInfo(id, country)
}

internal fun parseTidalPlayback(json: String): TidalPlayback {
    val root = runCatching { JSONObject(json) }.getOrNull()
        ?: return TidalPlayback(null, "Tidal returned an invalid playback response.")
    val presentation = root.textOrNull("assetPresentation")
    if (presentation != null && presentation != "FULL") {
        return TidalPlayback(
            null,
            "Tidal returned a preview, not the full track. A streaming subscription is required.",
        )
    }
    val mime = root.textOrNull("manifestMimeType")
    if (mime != BTS_MIME) {
        return TidalPlayback(null, "Tidal returned an unsupported playback manifest.")
    }
    val manifestBase64 = root.textOrNull("manifest")
        ?: return TidalPlayback(null, "Tidal returned no playback manifest.")
    val manifestBytes = runCatching { decodeTidalBase64(manifestBase64) }.getOrNull()
        ?: return TidalPlayback(null, "Tidal returned an invalid playback manifest.")
    val manifest = runCatching { JSONObject(String(manifestBytes, StandardCharsets.UTF_8)) }.getOrNull()
        ?: return TidalPlayback(null, "Tidal returned an invalid playback manifest.")
    val encryption = manifest.textOrNull("encryptionType")
    if (encryption != null && encryption != "NONE") {
        return TidalPlayback(null, "Tidal returned an encrypted stream this extension cannot play yet.")
    }
    val urls = manifest.optJSONArray("urls")
    for (index in 0 until (urls?.length() ?: 0)) {
        val url = urls?.optString(index)?.trim().orEmpty()
        if (url.startsWith("https://") && url.length <= MAX_URL_CHARS) return TidalPlayback(url)
    }
    return TidalPlayback(null, "Tidal returned no playable stream URL.")
}

/** Standard Base64, also tolerating URL-safe characters and whitespace. */
internal fun decodeTidalBase64(value: String): ByteArray {
    val cleaned = value.filterNot(Char::isWhitespace).trimEnd('=')
    require(cleaned.length % 4 != 1) { "Base64 length is invalid." }
    val output = ByteArrayOutputStream(cleaned.length * 3 / 4 + 2)
    var bits = 0
    var bitsRead = 0
    for (character in cleaned) {
        val decoded = when (character) {
            in 'A'..'Z' -> character - 'A'
            in 'a'..'z' -> character - 'a' + 26
            in '0'..'9' -> character - '0' + 52
            '+', '-' -> 62
            '/', '_' -> 63
            else -> -1
        }
        require(decoded >= 0) { "Base64 character is invalid." }
        bits = ((bits shl 6) or decoded) and 0xFFFFFF
        bitsRead += 6
        if (bitsRead >= 8) {
            bitsRead -= 8
            output.write((bits shr bitsRead) and 0xFF)
        }
    }
    return output.toByteArray()
}

private fun unwrapTidalTrack(item: JSONObject): JSONObject? {
    if (item.has("id") && item.has("title")) return item
    item.optJSONObject("track")?.let { return unwrapTidalTrack(it) }
    item.optJSONObject("item")?.let { return unwrapTidalTrack(it) }
    return null
}

private fun tidalArtist(track: JSONObject): String? {
    track.optJSONObject("artist")?.textOrNull("name")?.let { return it }
    val artists = track.optJSONArray("artists") ?: return null
    val names = ArrayList<String>()
    for (index in 0 until artists.length()) {
        val name = artists.optJSONObject(index)?.textOrNull("name") ?: continue
        names += name
        if (names.size >= 3) break
    }
    return names.joinToString(", ").takeIf { it.isNotBlank() }
}

private fun JSONObject.textOrNull(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return when (val value = opt(key)) {
        is String -> value.trim().takeIf(String::isNotEmpty)
        is Number -> value.toString()
        else -> null
    }
}

private fun tidalErrorMessage(status: Int, body: String): String {
    val root = runCatching { JSONObject(body) }.getOrNull()
    val detail = (root?.textOrNull("message")
        ?: root?.textOrNull("error_description")
        ?: root?.textOrNull("error")
        ?: body.takeIf(String::isNotBlank))
        ?.map { if (it.isISOControl()) ' ' else it }
        ?.joinToString("")
        ?.replace(Regex("\\s+"), " ")
        ?.trim()
        ?.take(200)
    val prefix = when (status) {
        401 -> "Tidal rejected the session (HTTP 401). Sign in again."
        403 -> "Tidal refused the request (HTTP 403)."
        429 -> "Tidal rate-limited the request. Try again shortly."
        else -> "Tidal request failed (HTTP $status)."
    }
    return if (detail.isNullOrBlank()) prefix else "$prefix $detail"
}

private fun readBounded(stream: InputStream): String {
    val content = StringBuilder()
    val buffer = CharArray(8_192)
    stream.bufferedReader(StandardCharsets.UTF_8).use { reader ->
        while (true) {
            val count = reader.read(buffer)
            if (count < 0) break
            check(content.length + count <= MAX_RESPONSE_CHARS) { "Tidal response was too large." }
            content.append(buffer, 0, count)
        }
    }
    return content.toString()
}

private fun String.encode(): String = URLEncoder.encode(this, StandardCharsets.UTF_8.name())

private const val API_V1 = "https://api.tidal.com/v1"
private const val API_V2 = "https://openapi.tidal.com/v2"
private const val DEVICE_AUTHORIZATION_URL = "https://auth.tidal.com/v1/oauth2/device_authorization"
private const val TOKEN_URL = "https://auth.tidal.com/v1/oauth2/token"
private const val ACCOUNT_SCOPES = "r_usr w_usr w_sub"
private const val DEFAULT_COUNTRY = "US"
private const val FAVORITES_LISTING = "favorites"
private const val BTS_MIME = "application/vnd.tidal.bts"
private const val PAGE_SIZE = 50
private const val MAX_PAGE = 1_000
private const val MAX_PAGE_SIZE = 100
private const val MAX_TEXT_CHARS = 1_024
private const val MAX_DATE_CHARS = 32
private const val MAX_CLIENT_ID_CHARS = 512
private const val MAX_URL_CHARS = 8_192
private const val MAX_RESPONSE_CHARS = 2_000_000
private const val CONNECT_TIMEOUT_MS = 10_000
private const val READ_TIMEOUT_MS = 15_000
private const val USER_AGENT = "okhttp/5.3.2"
/** Preferred Tidal tier first, then the nearest remaining tiers; unknown values keep the old best-first order. */
internal fun tidalQualityOrder(quality: String): List<String> = when (quality) {
    RelaySourceApi.QUALITY_MEDIUM -> listOf("HIGH", "LOSSLESS", "LOW")
    RelaySourceApi.QUALITY_LOW -> listOf("LOW", "HIGH", "LOSSLESS")
    else -> listOf("LOSSLESS", "HIGH", "LOW")
}
private val COVER_ID_PATTERN = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
