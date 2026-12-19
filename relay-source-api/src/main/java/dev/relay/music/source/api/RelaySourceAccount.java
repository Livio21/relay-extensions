package dev.relay.music.source.api;

/**
 * Optional browser sign-in for a source extension. Implement this on the source or on its
 * {@link RelaySourceFactory}. An implementation requires source API level
 * {@link RelaySourceApi#ACCOUNT_VERSION} (3).
 *
 * <p>Relay performs the OAuth 2.0 authorization-code flow with PKCE described by
 * {@link #getAccountSpec()}, stores the access and refresh tokens in its no-backup store,
 * refreshes them, and calls {@link #applyAccessToken(String, long)} before source operations.
 * The extension never receives the refresh token and must not persist the access token.</p>
 */
public interface RelaySourceAccount {
    /**
     * Returns the OAuth configuration, or {@code null} when this extension does not currently
     * use an account. Relay validates every field before using it.
     */
    RelaySourceAccountSpec getAccountSpec() throws Exception;

    /**
     * Receives the current user access token, or {@code null} when the user is signed out.
     * Called after the extension is loaded and whenever the token changes. The expiry is zero
     * when the token is {@code null}.
     */
    void applyAccessToken(String accessToken, long expiresAtEpochMs) throws Exception;
}
