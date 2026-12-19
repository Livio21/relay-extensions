package dev.relay.music.source.api;

import java.util.List;

/** Lets an extension APK expose more than one source from a single manifest entry class. */
public interface RelaySourceFactory {
    /** Return {@link RelaySourceApi#VERSION}, or {@link RelaySourceApi#ACCOUNT_VERSION} for a browser-account extension. */
    int getApiVersion();

    List<RelaySource> createSources();
}
