package com.oney.WebRTCModule;

import androidx.annotation.Nullable;

/**
 * Error descriptions that libwebrtc passes to {@code CameraEventsHandler.onCameraError}, and what
 * they mean for {@link CameraRecoveryController}.
 *
 * <p>Copied from io.getstream:stream-video-webrtc-android 156.0.7 ({@code CameraCapturer} and
 * {@code Camera2Session}). Check them when updating WebRTC: if one changes, it no longer matches.
 * A start timeout would then end a try, and a camera held by another app would count as a failed
 * try.
 */
final class CameraErrorDescriptions {

    /** CameraCapturer: a warning after 10 s. The open continues and may still succeed. */
    static final String CAMERA_START_TIMEOUT = "Camera failed to start within timeout.";

    /** Camera2Session, {@code CameraDevice.StateCallback.ERROR_CAMERA_IN_USE}. */
    static final String CAMERA_IN_USE = "Camera device is in use already.";

    /**
     * Camera2Session, {@code CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE}. Seen on a
     * Samsung Galaxy S21 Ultra while its Camera app runs.
     */
    static final String MAX_CAMERAS_IN_USE =
            "Camera device could not be opened because there are too many other open camera devices.";

    /**
     * Camera2Session reports "Failed to open camera: " plus a {@code CameraAccessException} when
     * {@code openCamera()} throws. Its message starts with the reason's name, for example
     * {@code CAMERA_IN_USE (4): ...} or {@code MAX_CAMERAS_IN_USE (5): ...}.
     */
    private static final String[] IN_USE_REASONS = {"CAMERA_IN_USE", "MAX_CAMERAS_IN_USE"};

    /** True if the camera is only slow to start: the open continues. */
    static boolean isStartTimeout(@Nullable String errorDescription) {
        return CAMERA_START_TIMEOUT.equals(errorDescription);
    }

    /** True if the camera could not be opened because another app holds a camera. */
    static boolean isCameraInUse(@Nullable String errorDescription) {
        if (errorDescription == null) {
            return false;
        }
        if (CAMERA_IN_USE.equals(errorDescription) || MAX_CAMERAS_IN_USE.equals(errorDescription)) {
            return true;
        }
        for (String reason : IN_USE_REASONS) {
            if (errorDescription.contains(reason)) {
                return true;
            }
        }
        return false;
    }

    private CameraErrorDescriptions() {}
}
