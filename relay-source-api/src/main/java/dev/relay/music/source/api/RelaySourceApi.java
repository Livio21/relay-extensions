package dev.relay.music.source.api;

/** Public binary API shared by Relay and trusted Android source-extension APKs. */
public final class RelaySourceApi {
    private RelaySourceApi() {
    }

    /** Base source ABI. Existing extensions declare this value. */
    public static final int VERSION = 2;
    /** Source API level for extensions that implement a browser {@code RelaySourceAccount}. */
    public static final int ACCOUNT_VERSION = 3;
    /** Source API level for extensions whose account uses the OAuth device authorization flow. */
    public static final int DEVICE_ACCOUNT_VERSION = 4;
    /** Redirect URI Relay handles for host-managed browser sign-ins. */
    public static final String OAUTH_REDIRECT_URI = "relay://oauth/callback";
    public static final String EXTENSION_FEATURE = "dev.relay.music.source.extension";
    public static final String METADATA_API_VERSION = "relay.source.api";
    public static final String METADATA_ENTRY_CLASS = "relay.source.class";
    public static final String METADATA_EXTENSION_ID = "relay.source.id";

    /** Values passed to {@link RelaySourceQuality#applyQuality(String)}. */
    public static final String QUALITY_HIGH = "high";
    public static final String QUALITY_MEDIUM = "medium";
    public static final String QUALITY_LOW = "low";
}
