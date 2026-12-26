package com.shilapi.xcertplay;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Owns one registration on the factory media center's worker. */
final class FlymeMediaOwnership {
    interface Provider {
        boolean register() throws Exception;
        String currentSource() throws Exception;
        default void advertiseMusicSource() throws Exception { }
        boolean requestPlay() throws Exception;
        boolean requestFocus() throws Exception;
        void abandon() throws Exception;
        boolean unregister() throws Exception;
    }

    enum Release {
        PREVIOUS_RESTORED,
        PREVIOUS_UNCONFIRMED,
        SOURCE_CHANGED,
        NO_PREVIOUS_SOURCE,
        SOURCE_UNCHANGED,
        UNREGISTER_DECLINED,
        NOT_REGISTERED
    }

    enum Start {
        WAITING_FOR_PLAYBACK,
        FOREIGN_SOURCE_SELECTED,
        ACCEPTED,
        DECLINED
    }

    private final Provider provider;
    private final String ownPackage;
    private boolean registered;
    private boolean requested;
    private boolean musicSourceSelected;
    private String previousSource;

    FlymeMediaOwnership(Provider provider, String ownPackage) {
        this.provider = provider;
        this.ownPackage = ownPackage;
    }

    private boolean ensureRegistered() throws Exception {
        if (!registered) registered = provider.register();
        return registered;
    }

    boolean offerPaused() throws Exception {
        if (!ensureRegistered()) return false;
        provider.advertiseMusicSource();
        return true;
    }

    boolean isRegistered() { return registered; }

    Start requestPlay(BooleanSupplier playing) throws Exception {
        return requestPlay(playing, false);
    }

    Start requestPlay(BooleanSupplier playing, boolean keepExistingSource) throws Exception {
        return requestPlay(playing, keepExistingSource, source -> {});
    }

    Start requestPlay(BooleanSupplier playing, boolean keepExistingSource, Consumer<String> beforePlayRequest) throws Exception {
        if (requested) return Start.DECLINED;
        if (!playing.getAsBoolean()) return Start.WAITING_FOR_PLAYBACK;
        if (!ensureRegistered()) return Start.DECLINED;
        if (!playing.getAsBoolean()) return Start.WAITING_FOR_PLAYBACK;
        String source = provider.currentSource();
        if (!playing.getAsBoolean()) return Start.WAITING_FOR_PLAYBACK;
        if (keepExistingSource && external(source)) {
            provider.advertiseMusicSource();
            return Start.FOREIGN_SOURCE_SELECTED;
        }
        previousSource = source;
        requested = true;
        beforePlayRequest.accept(source);
        musicSourceSelected = provider.requestPlay();
        return musicSourceSelected ? Start.ACCEPTED : Start.DECLINED;
    }

    boolean reclaimFocus(String source, BooleanSupplier currentProjection) throws Exception {
        if (!registered || !currentProjection.getAsBoolean()) return false;
        if (!(musicSourceSelected ? provider.requestFocus() : provider.requestPlay())) return false;
        musicSourceSelected = true;
        requested = true;
        previousSource = source;
        return true;
    }

    private boolean external(String source) {
        return source != null && !source.isEmpty() && !"null".equals(source) && !ownPackage.equals(source);
    }

    // Keep the token just long enough to confirm an asynchronous focus change on the media worker.
    private Release readRelease() throws Exception {
        for (int attempt = 0; attempt < 3; attempt++) {
            if (attempt > 0) Thread.sleep(100L);
            String source = provider.currentSource();
            if (!ownPackage.equals(source) && !external(previousSource)) return Release.NO_PREVIOUS_SOURCE;
            if (external(source)) {
                return source.equals(previousSource) ? Release.PREVIOUS_RESTORED : Release.SOURCE_CHANGED;
            }
        }
        return Release.PREVIOUS_UNCONFIRMED;
    }

    Release release() throws Exception {
        if (!registered) return Release.NOT_REGISTERED;
        registered = false;
        Release result = Release.SOURCE_UNCHANGED;
        boolean unregistered;
        try {
            if (ownPackage.equals(provider.currentSource())) {
                provider.abandon();
                result = readRelease();
            }
        } finally {
            unregistered = provider.unregister();
        }
        return unregistered ? result : Release.UNREGISTER_DECLINED;
    }
}
