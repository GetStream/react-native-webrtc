package com.oney.WebRTCModule;

import android.util.*;

import com.facebook.react.bridge.Arguments;
import com.facebook.react.bridge.WritableMap;

import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Sends a capturer's events to JavaScript: mute / unmute when capture stops and starts again for a
 * reason outside the app, and ended when it can't continue.
 *
 * <p>The events go to every track that shares the capturer: the track it was created for, and its
 * clones ({@link #addTrack}). A clone has its own id in JavaScript, and a JS track only handles
 * events with its own id.
 */
public class TrackCapturerEventsEmitter implements AbstractVideoCaptureController.CapturerEventsListener {
    private static final String TAG = TrackCapturerEventsEmitter.class.getCanonicalName();

    private final WebRTCModule webRTCModule;

    /** The track this emitter was created for, and its live clones. Read on any thread. */
    private final Set<String> trackIds = new CopyOnWriteArraySet<>();

    /** The last mute state sent, so a clone made while muted starts muted too. */
    private volatile boolean muted = false;

    public TrackCapturerEventsEmitter(WebRTCModule webRTCModule, String trackId) {
        this.webRTCModule = webRTCModule;
        trackIds.add(trackId);
    }

    /**
     * Also send this capturer's events to {@code trackId}, a clone of a track that uses it. If
     * capture is interrupted right now, the clone gets mute at once: a JS clone starts unmuted.
     */
    public void addTrack(String trackId) {
        trackIds.add(trackId);
        if (muted) {
            sendMuteChanged(trackId, true);
        }
    }

    /** Stop sending events to {@code trackId}, a clone that was released. */
    public void removeTrack(String trackId) {
        trackIds.remove(trackId);
    }

    /** Notify that the capturer has been stopped. */
    public void onCapturerEnded() {
        for (String trackId : trackIds) {
            WritableMap params = Arguments.createMap();
            params.putString("trackId", trackId);

            Log.d(TAG, "ended event trackId: " + trackId);

            webRTCModule.sendEvent("mediaStreamTrackEnded", params);
        }
    }

    /** Notify that the capturer stopped or started sending frames, without ending the track. */
    @Override
    public void onCapturerMuteChanged(boolean muted) {
        this.muted = muted;
        for (String trackId : trackIds) {
            sendMuteChanged(trackId, muted);
        }
    }

    private void sendMuteChanged(String trackId, boolean muted) {
        WritableMap params = Arguments.createMap();
        // -1 marks a local track, the same value VideoTrackAdapter uses for local tracks.
        params.putInt("pcId", -1);
        params.putString("trackId", trackId);
        params.putBoolean("muted", muted);

        Log.d(TAG, (muted ? "mute" : "unmute") + " event trackId: " + trackId);

        webRTCModule.sendEvent("mediaStreamTrackMuteChanged", params);
    }
}
