package com.oney.WebRTCModule;

import androidx.annotation.Nullable;

/**
 * Error descriptions that libwebrtc passes to {@code CameraEventsHandler.onCameraError}, and what
 * they mean for {@link CameraRecoveryController}.
 *
 * <p>Copied from io.getstream:stream-video-webrtc-android 156.0.7. Check it when updating WebRTC:
 * if it changes, the warning no longer matches and counts as a failed try.
 */
final class CameraErrorDescriptions {

    /** CameraCapturer: a warning after 10 s. The open continues and may still succeed. */
    static final String CAMERA_START_TIMEOUT = "Camera failed to start within timeout.";

    /** True if the camera is only slow to start: the open continues. */
    static boolean isStartTimeout(@Nullable String errorDescription) {
        return CAMERA_START_TIMEOUT.equals(errorDescription);
    }

    private CameraErrorDescriptions() {}
}
