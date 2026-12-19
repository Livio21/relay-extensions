package dev.relay.music.source.api;

/**
 * Host-managed OAuth 2.0 account configuration for a source extension.
 *
 * <p>By default this describes an authorization-code flow with PKCE: Relay creates the state and
 * redirect URI itself, opens the provider's authorization URL, and supplies a public client ID.
 * {@link #deviceCode(String, String, String, String, String, String)} instead selects the OAuth
 * 2.0 device authorization flow, where Relay opens the provider's verification URL and polls for
 * approval. Device-code accounts require source API level
 * {@link RelaySourceApi#DEVICE_ACCOUNT_VERSION} (4).</p>
 *
 * <p>Client secrets are supplied only for a device-code account. They are kept in memory and in
 * Relay's encrypted pending-account record, never in settings, logs or backups.</p>
 */
public final class RelaySourceAccountSpec {
    private final String providerName;
    private final String authorizationUrl;
    private final String tokenUrl;
    private final String clientId;
    private final String clientSecret;
    private final String refreshClientId;
    private final String refreshClientSecret;
    private final boolean deviceCode;
    private final String scopes;

    public RelaySourceAccountSpec(String providerName, String authorizationUrl, String tokenUrl,
                                  String clientId, String scopes) {
        this(providerName, authorizationUrl, tokenUrl, clientId, scopes, "", clientId, "", false);
    }

    private RelaySourceAccountSpec(String providerName, String authorizationUrl, String tokenUrl,
                                   String clientId, String scopes, String clientSecret,
                                   String refreshClientId, String refreshClientSecret, boolean deviceCode) {
        this.providerName = providerName;
        this.authorizationUrl = authorizationUrl;
        this.tokenUrl = tokenUrl;
        this.clientId = clientId;
        this.clientSecret = clientSecret == null ? "" : clientSecret;
        this.refreshClientId = refreshClientId == null ? "" : refreshClientId;
        this.refreshClientSecret = refreshClientSecret == null ? "" : refreshClientSecret;
        this.deviceCode = deviceCode;
        this.scopes = scopes == null ? "" : scopes;
    }

    /** A device-code account that refreshes with the same client credentials. */
    public static RelaySourceAccountSpec deviceCode(String providerName, String deviceAuthorizationUrl,
                                                    String tokenUrl, String clientId, String clientSecret,
                                                    String scopes) {
        return deviceCode(providerName, deviceAuthorizationUrl, tokenUrl, clientId, clientSecret, scopes,
                clientId, clientSecret);
    }

    /**
     * A device-code account whose refresh token is redeemed under a separate OAuth client.
     * This is optional; pass the same pair as the authorization client when the provider does not
     * split them.
     */
    public static RelaySourceAccountSpec deviceCode(String providerName, String deviceAuthorizationUrl,
                                                    String tokenUrl, String clientId, String clientSecret,
                                                    String scopes, String refreshClientId,
                                                    String refreshClientSecret) {
        return new RelaySourceAccountSpec(providerName, deviceAuthorizationUrl, tokenUrl, clientId, scopes,
                clientSecret, refreshClientId, refreshClientSecret, true);
    }

    public String getProviderName() {
        return providerName;
    }

    /** The authorization-code URL, or the device-authorization endpoint for a device-code spec. */
    public String getAuthorizationUrl() {
        return authorizationUrl;
    }

    /** Alias for the device-authorization endpoint when {@link #isDeviceCode()} is true. */
    public String getDeviceAuthorizationUrl() {
        return authorizationUrl;
    }

    public String getTokenUrl() {
        return tokenUrl;
    }

    public String getClientId() {
        return clientId;
    }

    /** Empty for browser accounts; the confidential client secret for a device-code account. */
    public String getClientSecret() {
        return clientSecret;
    }

    /** Client used to redeem a refresh token. Falls back to {@link #getClientId()} when empty. */
    public String getRefreshClientId() {
        return refreshClientId;
    }

    /** Empty when the refresh client has no separate secret. */
    public String getRefreshClientSecret() {
        return refreshClientSecret;
    }

    public boolean isDeviceCode() {
        return deviceCode;
    }

    /** Space-separated OAuth scopes; empty when the provider needs none. */
    public String getScopes() {
        return scopes;
    }
}
