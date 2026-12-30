# Relay source extensions

This repository is a signed Relay source catalog of Android music source extensions.

[![Add to Relay](docs/add-to-relay.svg)](https://livio21.github.io/relay-extensions/)

## Add it to Relay

On the phone that has Relay installed, open **[the install page](https://livio21.github.io/relay-extensions/)** and press **Add to Relay**. Relay fetches the descriptor and shows its signing-key fingerprint; nothing is trusted, installed, or enabled until you accept it.

To add it by hand instead, paste either of these into Relay's **Settings → Source repositories**:

```
Livio21/relay-extensions
https://raw.githubusercontent.com/Livio21/relay-extensions/main/repository.json
```

> The install page needs GitHub Pages enabled for this repository (**Settings → Pages → Deploy from branch → `main` / `/docs`**). The `relay://add-repo` link cannot live in this README directly: GitHub strips non-web URL schemes from rendered Markdown.

## Included sources

- **Audius** — searches Audius's public discovery API and trending charts for user-uploaded originals and remixes. No user key is needed; search and trending listings return track-shaped results and the source resolves a CID stream at playback time.
- **Free Music Archive** — searches Free Music Archive's public music pages and returns its public stream redirect URLs. It neither logs in nor circumvents access controls. Music availability and licences are determined by Free Music Archive per track; check the linked FMA page before reusing a work.
- **ccMixter** — queries ccMixter's public JSON API for Creative Commons remixes and originals. ccMixter's media host rejects requests without a `Referer` from its own site, so the source declares one through `getMediaRequestHeaders()`; Relay attaches it to every stream, artwork, and download fetch.
- **Tidal** — signs in to your own Tidal account through the Tidal limited-input device-code flow (the extension opens a code-prefilled Tidal page; Relay polls for approval), searches the Tidal catalogue and lists your Tidal favorites. Playback asks Tidal for a lossless, then high-quality, BTS manifest and uses it only when it is an unencrypted stream. A preview, encrypted manifest, or unsupported playback response is reported as an error rather than bypassed. A 429 or Tidal anti-abuse 403 starts an in-memory cooldown across all Tidal requests using Retry-After (60 seconds / 30 minutes when absent), and a rate-limited playback no longer tries the other quality immediately. Personal-use only: the APK embeds the community Tidal device-client credentials.
- **Octave (proof of concept)** — a test-only source that accepts a manually entered numeric track ID and a user-provided public development key. It does not scrape, browse, embed keys, or use account credentials; it is not a general-purpose client and must not be used for downloads. Retained frozen for testing; no further catalog changes.

## Writing an extension

[EXTENSION_AUTHORING.md](EXTENSION_AUTHORING.md) is a complete brief for building, verifying, and publishing a source extension — the ABI, the trust rules, the host's validation limits, the failure modes we have actually hit, and the verification steps to run before publishing. It is written to be handed to a coding agent as-is.

## Repository maintainers

The catalog is signed with a local ECDSA P-256 key. Run `scripts/create-signing-key.sh` once, retain `keys/repository-private.pem` securely outside Git, and run `scripts/sign-index.sh` after every `index.json` change. The repository public key is published in `repository.json`.

Each source is a separate Android APK that Relay verifies against the signed catalog before loading. Source APKs use the Relay source API as a compile-only dependency. They may use documented, unofficial, or scraped endpoints, and may handle DRM their own way; Relay supplies the extension surface and does not audit, endorse, or take responsibility for them. They must not embed credentials, ship an account of their own, or expect Relay itself to decrypt or licence DRM content.

The initial FMA artifact is a test build. Before distributing it beyond personal testing, configure a private release APK signing key and update the catalog's APK certificate digest.
