# Writing a Relay source extension

This document is a complete brief. Hand it to a coding agent (or read it yourself) and it should
be enough to build, verify, and publish a working source extension without further context.

Relay is an Android-first music player. A **source extension** is a separately installed APK that
Relay loads into its own process to browse and search a music service, returning normalised
records. Relay owns the library, playback, queue, downloads, and all UI; your extension only
answers questions about a catalogue.

---

## 1. Before writing any code: qualify the source

Most failed extensions fail here, not in the Kotlin. Work through this in order and stop at the
first "no".

**Sourcing policy (2026-12-17).** Relay is a personal, noncommercial player, and extensions are
for personal use. Relay supplies the extension mechanism and the signed catalogue; it does not
audit, review, endorse, or take responsibility for what an extension connects to, how it obtains
audio, or how it uses an account. The extension author and the user who installs it are
responsible for the service terms, licences, and laws that apply to them.

An extension may use a documented API, the mobile/web API the official client uses, a scraped
page, the user's own account, or a DRM-protected path. Official APIs are usually the most stable,
but official status and Terms-of-Service language are not selection gates. Practical consequences
still apply: unofficial endpoints break without notice, a source that hammers a host gets
blocked, and one that gets user accounts banned is a bad source.

Relay has no decryption path. If the audio is encrypted, or the provider releases it only through
its own player SDK, the extension must handle the licence, decryption, or remuxing itself and
return a URL Relay can play. That is normally a loopback HTTP server on `127.0.0.1` (§1.5).

1. **How does the source get access — anonymous, key, account, or peer-to-peer?** Any of those is
   allowed. The API v2 host reaches user-provided values through the source's declared settings,
   so the practical shapes today are:

   - **Key in settings**: the service hands out a free developer/playback key to any user, and
     **the user enters it themselves in the source's settings** (a `TEXT` setting).
   - **Account in settings**: the service needs a user account (for example Soulseek, a
     self-hosted bridge, or a personal cloud). The user enters **their own** username and
     password (or instance URL + API key) in the source's settings. Never embed a key, secret,
     token, or default credential in the APK, repository, or catalog, never log a credential or
     derived secret, and never ship an account of your own.
   - **Peer-to-peer network**: the source speaks the network's peer protocol directly from inside
     Relay's process (see §1.5). This is allowed, but it inherits every rule here plus the P2P
     rules below.
   - **Browser account (API level 3)**: implement `RelaySourceAccount` on the source or its
     factory; Relay runs OAuth 2.0 authorization-code + PKCE in the system browser, stores the
     tokens in its encrypted no-backup store, and hands the source an access token. See §3.1 and
     `docs/SOURCE_API.md`. Register the fixed redirect `relay://oauth/callback` on the provider's
     OAuth application. A public client and client ID are required; browser accounts do not
     accept client secrets. For a provider's OAuth device-authorization flow use API level 4
     (§3.2): Relay opens the provider's verification page and polls until the user approves.

2. **Does one request return a list of *tracks*?** Endpoints that return albums/items force one
   extra request per result to find playable files, which will not fit inside Relay's 10-second
   search budget. If the API is item-shaped, either find a track-shaped endpoint or pick another
   source. A P2P search that fans out across peers must collect and rank within the same budget.
3. **Is everything HTTPS?** Relay rejects `http://` for catalogues, artwork, downloads, and
   streams — with one exception: an extension may serve audio it produces itself (P2P transfers,
   DRM handling, remuxing) from `http://127.0.0.1:<port>/...` (loopback only, see §1.5). No other
   exceptions.
4. **Verify the media URL actually fetches — this is the step people skip.** Getting JSON back
   from the API proves nothing about the audio. Take a real file URL from the API response and
   fetch it from a plain client:

   ```sh
   curl -s -o /dev/null -w '%{http_code} %{content_type}\n' -L "<file url from the API>"
   ```

   You want `200` and an `audio/*` content type. A `403` means hotlink protection: the host wants
   a `Referer`, a specific `User-Agent`, or a cookie. Retry with the headers you intend to declare
   in `getMediaRequestHeaders()`:

   ```sh
   curl -s -o /dev/null -w '%{http_code} %{content_type}\n' -L \
     -A "<your user agent>" -H "Referer: <the page the file belongs to>" "<file url>"
   ```

   If a direct provider URL cannot return `200` with the headers Relay can send (see §5), the
   source can still stream by fetching, decrypting, or remuxing the audio itself and serving it
   from its loopback server (§1.5). Test that local URL the same way.

Record the answers to 1–4 in your PR or commit message. A reviewer should not have to re-derive
them.

### 1.5. Local streams and peer-to-peer sources

When the provider does not hand out a playable HTTPS URL — a peer-to-peer network, a DRM-protected
service, or audio that must be decrypted or remuxed — the extension produces the audio itself.
Relay's player can only fetch URLs, so the extension binds a minimal HTTP server to `127.0.0.1`
(never `0.0.0.0` or any routable interface) and returns `http://127.0.0.1:<port>/...` from
`resolveStreamUrl`. Relay's host enforces the loopback shape; everything else must remain HTTPS.
The server must support byte ranges so seeking and downloads work.

- **DRM.** Relay has no decryption path and holds no licence. An extension that supports DRM
  handles the licence, decryption, and remuxing itself and serves the result from loopback. Use
  the user's own account and keep it to personal playback. The extension author is responsible
  for the access and for the service's terms.
- **P2P.** A source may implement a peer-to-peer protocol directly (raw TCP, peer discovery,
  account login to the network's server) inside Relay's process. The Soulseek source is the
  reference. P2P sources follow the rules below as well.
- **Login is the user's account.** Credentials come from `TEXT` settings, are held in memory
  only, and are never logged, cached to disk, or sent anywhere except the network's own login
  endpoint.
- **Peer listen port.** Accepting inbound peer connections is part of the protocol; bind a
  normal port and declare it to the network. This is expected behavior for a P2P client, not a
  deviation from §2.
- **Bounded threads and memory.** Name every thread (`relay-<source>-...`), mark them daemon,
  cap concurrent connections and transfers, and cap how much of a transfer may buffer in memory.
  Never block a host call past its documented timeout budget (10 s for search and stream
  resolution).
- **Be a good network citizen.** Respect the network's own etiquette: no bulk-farming, no
  automated account creation, one connection per peer, honest upload/share reporting. A source
  that gets its users banned fails qualification regardless of code quality.
- **Failures surface, never hang.** If a transfer cannot start (denied, queued too long, peer
  offline), the stream URL must fail fast with a readable reason instead of stalling the player.

---

## 2. The trust model, and what it means for you

Relay verifies the repository catalogue signature and the APK signing certificate, then loads your
classes **into its own process**. The signature proves who built the APK; it does not review,
endorse, or take responsibility for what the code does. There is no OS sandbox between your code
and Relay's. That trust is why the rules below are absolute rather than stylistic.

Your extension **may**: make its own network requests against official, unofficial, or scraped
endpoints (including direct peer-to-peer connections per §1.5), parse responses, keep in-memory
caches, declare bounded settings — including the user's own account credentials for the service it
fronts — and handle decryption or remuxing for that user's personal playback.

Your extension **must not**: read or write Relay's database or files, request Android permissions
beyond `INTERNET`, embed credentials or API secrets (an account or key the *user* enters into
settings is their configuration, not yours — see §1.1), load code at runtime, spawn unbounded or
non-daemon threads, or block indefinitely. Relay bounds every call it makes to you, but bad
behaviour inside that window is still your responsibility.

---

## 3. The ABI (source API levels 2 and 3)

Extend `BaseRelaySource`. **Never implement the `RelaySource` interface directly** — see §9 for why.

| Member | Required | Contract |
| --- | --- | --- |
| `getId()` | yes | Stable source id, `[a-z0-9][a-z0-9._-]{0,127}`. Never change it after release: Relay keys library records on it. |
| `getName()` | yes | Human-readable, ≤128 chars. |
| `search(query, page)` | yes | `page` starts at 1. Empty query should browse a sensible default rather than returning everything. Field-scoped queries arrive as `title:`, `artist:`, or `album:` prefixes — strip them or honour them. |
| `getListings()` | no | Browse shelves shown before any query (max 24). Ids follow `[a-z0-9][a-z0-9._-]{0,63}`. |
| `browse(listingId, page)` | if you declare listings | One page of a listing. |
| `resolveStreamUrl(trackId)` | see §4 | Called immediately before playback. |
| `resolveArtworkUrl(trackId)` | no | Lazy per-track artwork. Never fire one request per search row. |
| `resolveDownloadUrl(trackId)` | no | Only when downloads use a different endpoint than streaming. Relay falls back to the stream URL, then to the track's own url. |
| `getMediaRequestHeaders()` | no | Headers Relay attaches to stream, artwork, and download requests. |
| `getSettings()` / `applySettings(values)` | no | User-editable preferences, rendered by Relay (max 16). |

`RelaySourcePage(tracks, hasNextPage)` — set `hasNextPage` only when a further page exists. A
common honest approximation is `results.size == pageSize`.

`RelaySourceTrack(id, streamUrl, title, artist, album, durationMs, artworkUrl)` — `id` must be
stable for the source; `title` and `artist` must be non-blank or Relay drops the row.

### 3.1. Browser accounts (API level 3)

A source that needs the user's own account can implement `RelaySourceAccount` on the source or on
its `RelaySourceFactory`, declare `relay.source.api` 3 (and return 3 from the factory's
`getApiVersion()`), and publish catalog `"api": {"minimum": 3, "maximum": 3}`. This is source
API level 3; API level 4 adds device-code sign-in. Relay supports levels 2–4 and existing level-2 sources keep loading.

| Member | Contract |
| --- | --- |
| `getAccountSpec()` | Return `RelaySourceAccountSpec(providerName, authorizationUrl, tokenUrl, clientId, scopes)`, or `null` when this source does not currently use an account. Both URLs must be HTTPS. Use the user's own public OAuth client ID and space-separated scopes. |
| `applyAccessToken(accessToken, expiresAtEpochMs)` | Relay calls this after loading and after any token change. The token is `null` when signed out. Never persist or log it. |

Relay performs OAuth 2.0 authorization-code + PKCE (S256), opens the system browser, exchanges the
code, stores access and refresh tokens encrypted outside backups, refreshes them, and owns sign-out.
Register `relay://oauth/callback` (`RelaySourceApi.OAUTH_REDIRECT_URI`) on the provider's OAuth
application. Client secrets are not supported; use a public client. The client ID is configuration,
not a secret — never embed a client secret, refresh token, or user token in a browser-account source.

The account is extension-wide: implement the interface on the factory for a multi-source
extension. An extension may declare at most one account. When an account spec is present, Relay
labels the source as needing sign-in, hides BROWSE until connected, and skips the source in global
search until then. Returning `null` from `getAccountSpec()` hides the account UI. Full notes and
an example are in `docs/SOURCE_API.md` under "Browser accounts (API level 3)".

### 3.2 Device-code accounts (API level 4)

Return `RelaySourceAccountSpec.deviceCode(providerName, deviceAuthorizationUrl, tokenUrl,
clientId, clientSecret, scopes)` (optionally plus a separate refresh-client ID/secret) and declare
manifest/factory/catalog API level 4. Relay posts `client_id` + `scope` to the device
authorization endpoint, opens the returned `verificationUriComplete` in the browser, and polls the
token endpoint while showing `OPEN <PROVIDER> AGAIN` / `CANCEL SIGN-IN` on the source detail
screen. It stores tokens in its encrypted no-backup store like a browser account; the pending
record is also encrypted.

A device code can use a confidential client. Inject a required client secret at build time from
CI/user secrets rather than committing it to the repository. It is still present in the APK if
built that way, so use only credentials you are entitled to use. Never put the secret in source
settings, logs, backups, or the catalog. The host validates HTTPS endpoints, client IDs ≤512,
secrets ≤1024 and scopes ≤1024, and rejects a device spec on an API-3 source.

---

## 4. Eager or lazy streams — pick deliberately

**Eager** (`streamUrl` filled in on every track, no `resolveStreamUrl`): correct when the search
response already contains a durable file URL. One request per page, instant playback.

**Lazy** (`streamUrl = null`, implement `resolveStreamUrl`): correct when URLs are short-lived,
signed, or need an extra page fetch per track. Relay stores a `relay-extension://` placeholder and
calls you once, immediately before the track loads — so nothing stale is ever persisted.

Scraped sources are almost always lazy. Do not fabricate a URL at search time that will have
expired by the time it is played.

---

## 5. Media request headers

Relay forwards only these header names, max 8, values ≤4096 chars, no CR/LF:

```
User-Agent   Referer   Origin   Cookie   Authorization   Accept
```

Anything else is dropped silently. Declare an identifiable `User-Agent`. If §1.4 showed the host
needs a `Referer`, return it here — that is exactly what this hook is for.

---

## 6. Project layout

```
<name>-source/
  app/
    build.gradle.kts
    src/main/AndroidManifest.xml
    src/main/kotlin/org/relay/extensions/<name>/<Name>Source.kt
```

Add `include(":<name>-source:app")` to `settings.gradle.kts`.

`build.gradle.kts`:

```kotlin
plugins { id("com.android.application") }

android {
    namespace = "org.relay.extensions.<name>"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.relay.extensions.<name>"
        minSdk = 23
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    // Relay parent-loads the API: do not package a duplicate in the source APK.
    compileOnly(project(":relay-source-api"))
}
```

`AndroidManifest.xml` — the three `meta-data` values are how Relay finds your class:

```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-permission android:name="android.permission.INTERNET" />
    <uses-feature android:name="dev.relay.music.source.extension" android:required="false" />

    <application android:label="<Display name>">
        <meta-data android:name="relay.source.api" android:value="2" />
        <meta-data android:name="relay.source.id" android:value="org.relay.extensions.<name>" />
        <meta-data android:name="relay.source.class" android:value=".<Name>SourceFactory" />
    </application>
</manifest>
```

`relay.source.id` must equal the catalogue entry id, and `relay.source.api` must be 2 for a base
source or 3 for a source implementing `RelaySourceAccount`, matching the factory's
`getApiVersion()` and the catalog `api` range. Otherwise Relay refuses to enable the extension
with a stated reason.

---

## 7. Skeleton

```kotlin
class ExampleSourceFactory : RelaySourceFactory {
    override fun getApiVersion() = RelaySourceApi.VERSION
    override fun createSources(): List<RelaySource> = listOf(ExampleSource())
}

private class ExampleSource : BaseRelaySource() {
    @Volatile private var pageSize = 20

    override fun getId() = "example"
    override fun getName() = "Example"

    override fun getListings() = listOf(RelaySourceListing("recent", "Recent"))

    override fun browse(listingId: String, page: Int): RelaySourcePage =
        query("sort=date", page)

    override fun search(query: String, page: Int): RelaySourcePage {
        val term = query.removeFieldPrefix().trim()
        return if (term.isEmpty()) query("sort=date", page) else query("q=${term.encoded()}", page)
    }

    override fun getSettings() = listOf(
        RelaySourceSetting("page-size", "Results per page",
            RelaySourceSetting.Type.CHOICE, "20", listOf("10", "20", "40")),
    )

    override fun applySettings(values: Map<String, String>) {
        values["page-size"]?.toIntOrNull()?.takeIf { it in 1..50 }?.let { pageSize = it }
    }

    override fun getMediaRequestHeaders() = mapOf("User-Agent" to USER_AGENT)
}
```

Fetch helper rules: set connect/read timeouts (10s/15s is typical), send your `User-Agent`, check
the response code, and **bound the response size** while reading — never `readText()` an unbounded
stream from a host you do not control.

---

## 8. What the host rejects

Relay validates everything you return and disables a misbehaving source with a visible reason.

- URLs must be HTTPS and ≤8192 chars — except an extension's own loopback streams
  (`http://127.0.0.1:<port>/...` or `http://localhost:<port>/...`, never any other host); track
  ids ≤512 chars.
- Account metadata: HTTPS authorization/token URLs, provider name ≤64 chars, client ID ≤512,
  secrets ≤1024, scopes ≤1024, no control characters, and at most one account per extension.
  Browser accounts require source API level 3; device-code accounts require level 4.
- `title` and `artist` non-blank, ≤1024 chars; `durationMs` within 1 ms…24 h.
- ≤100 tracks per page, ≤24 listings, ≤16 settings, ≤32 sources per APK.
- Queries arrive ≤256 chars; pages 1…1000.
- Timeouts: 5 s for load/listings/artwork/settings, 10 s for search, browse, stream and download
  resolution.
- Duplicate source ids or listing ids inside one APK are refused.

---

## 9. Failure modes seen in practice

- **`Failed resolution of RelaySource$-CC`** — you implemented the interface directly and relied on
  interface default methods. Android desugars those into a `$-CC` companion that is private to each
  dex compilation, so it does not resolve across the APK boundary. **Extend `BaseRelaySource`.**
- **`NoSuchMethodError` on a JDK collection** — `List.copyOf`, `Map.of`, and friends are API 31+ on
  Android while extensions target `minSdk 23`. Use `ArrayList`/`Collections.unmodifiableList`.
- **Silent 403 on audio** — the API worked, the media host has hotlink protection. See §1.4 and §5.
- **Search timing out** — you are making one request per result. Redesign around a track-shaped
  endpoint or make the work lazy.
- **Tracks vanish after an app restart** — you returned unstable ids. Relay keys playlists, history,
  and downloads on `(sourceId, trackId)`; they must survive restarts.

---

## 10. Verify before publishing

Do not publish on a green build alone.

```sh
# 1. builds
./gradlew :<name>-source:app:assembleDebug

# 2. the API returns what you think, including page 2
curl -s "<api url page 1>" | head -c 400
curl -s "<api url page 2>" | head -c 400

# 3. the media actually fetches with the headers you declare  (§1.4)
curl -s -o /dev/null -w '%{http_code} %{content_type}\n' -L -A "<your UA>" "<file url>"

# 4. manifest metadata is what Relay looks for
aapt2 dump xmltree --file AndroidManifest.xml <apk> | grep -A1 relay.source
```

Then install through Relay: **Extensions → REFRESH → AVAILABLE → your extension → INSTALL APK**,
and confirm on the device that browse listings load, search paginates with LOAD MORE, a track
plays, and DOWNLOAD saves a file. An extension that lists tracks but cannot play them is not done.
If the source declares an account, also verify that its primary action is **SIGN IN WITH …**,
the browser round-trip completes, BROWSE appears after connection, and sign-out clears it.

---

## 11. Publish

```sh
shasum -a 256 <apk>          # sha256 for the catalogue
stat -f%z <apk>              # artifactSizeBytes
```

Add the entry to `index.json`:

```json
{
  "id": "org.relay.extensions.<name>",
  "name": "<Display name>",
  "version": "0.1.0",
  "kind": "SOURCE",
  "api": { "minimum": 2, "maximum": 2 },
  "artifactUrl": "https://github.com/<owner>/relay-extensions/releases/download/<name>-v0.1.0/app-debug.apk",
  "sha256": "<sha256>",
  "artifactSizeBytes": <bytes>,
  "permissions": ["NETWORK"],
  "androidPackageName": "org.relay.extensions.<name>",
  "androidSigningCertificateSha256": "<apk signer sha256, lowercase hex>",
  "supportUrl": "https://<service>/support"
}
```

For a source implementing `RelaySourceAccount`, set this catalog `api` range to `3–3` (and the
manifest/factory API level to 3). The signer must match the fingerprint already trusted for this repository — Relay treats a signer
change as a trust break and refuses the install. `supportUrl` is optional, must be HTTPS, and is
shown as Relay's host-owned **SUPPORT** button for donations or source support. Then:

```sh
sh scripts/sign-index.sh                     # re-sign the catalogue (required)
git commit -am "Add <name> source extension" && git push
gh release create <name>-v0.1.0 <apk> --title "<name> source v0.1.0" --notes "..."
```

Bump `versionCode`, `versionName`, `sha256`, and `artifactSizeBytes` together on every release, and
re-sign the index. A digest that does not match the artifact fails closed at install time.

### Making your repository one-tap installable

Relay registers `relay://add-repo?url=<url-encoded descriptor url>`. Opening that link fetches the
descriptor and opens Relay's importer for review — it never trusts a repository on its own, because
a web page must not be able to add a signing identity.

GitHub strips non-web schemes from rendered Markdown, so the link cannot go in `README.md`. Serve a
small HTML page instead (this repository uses `docs/index.html` with GitHub Pages) containing:

```html
<a href="relay://add-repo?url=https%3A%2F%2Fraw.githubusercontent.com%2F<owner>%2F<repo>%2Fmain%2Frepository.json">Add to Relay</a>
```

Always print the plain descriptor URL on the same page as a fallback for desktop visitors and for
anyone who does not have Relay installed.
