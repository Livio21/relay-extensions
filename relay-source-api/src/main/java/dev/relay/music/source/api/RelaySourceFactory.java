package dev.relay.music.source.api;

import java.util.List;

/** Lets an extension APK expose more than one source from a single manifest entry class. */
public interface RelaySourceFactory {
    /**
     * Return {@link RelaySourceApi#VERSION}, {@link RelaySourceApi#ACCOUNT_VERSION} for a
     * browser-account extension, or {@link RelaySourceApi#DEVICE_ACCOUNT_VERSION} for an
     * extension whose account uses the device authorization flow.
     */
    int getApiVersion();

    List<RelaySource> createSources();
}
