package dev.relay.music.source.api;

/**
 * Optional source capability for Relay's one simple audio-quality preference.
 *
 * <p>Relay calls {@link #applyQuality(String)} before search/browse and again before it resolves a
 * stream or download URL. A source maps the requested level to its own tiers. The request is a
 * preference: when a tier does not exist, fall back to the nearest one the source can deliver
 * instead of failing the lookup. A source with one fixed quality can ignore the call.</p>
 *
 * <p>This is additive at the base source API — existing API level 2-4 sources keep loading.
 * Extend {@link BaseRelaySource} instead of implementing this interface directly.</p>
 */
public interface RelaySourceQuality {
    /**
     * @param quality one of {@link RelaySourceApi#QUALITY_HIGH},
     *                {@link RelaySourceApi#QUALITY_MEDIUM}, {@link RelaySourceApi#QUALITY_LOW}
     */
    void applyQuality(String quality);
}
