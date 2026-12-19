package dev.relay.music.source.api;

/**
 * Host-managed OAuth 2.0 authorization-code configuration for a source account.
 *
 * <p>Relay adds PKCE, state, and the redirect URI itself. The extension must register
 * {@link RelaySourceApi#OAUTH_REDIRECT_URI} on its OAuth application and supply a public
 * client ID. Client secrets are not supported; use a public client.</p>
 */
public final class RelaySourceAccountSpec {
    private final String providerName;
    private final String authorizationUrl;
    private final String tokenUrl;
    private final String clientId;
    private final String scopes;

    public RelaySourceAccountSpec(String providerName, String authorizationUrl, String tokenUrl,
                                  String clientId, String scopes) {
        this.providerName = providerName;
        this.authorizationUrl = authorizationUrl;
        this.tokenUrl = tokenUrl;
        this.clientId = clientId;
        this.scopes = scopes == null ? "" : scopes;
    }

    public String getProviderName() {
        return providerName;
    }

    public String getAuthorizationUrl() {
        return authorizationUrl;
    }

    public String getTokenUrl() {
        return tokenUrl;
    }

    public String getClientId() {
        return clientId;
    }

    /** Space-separated OAuth scopes; empty when the provider needs none. */
    public String getScopes() {
        return scopes;
    }
}
