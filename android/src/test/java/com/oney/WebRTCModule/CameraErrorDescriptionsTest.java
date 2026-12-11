package com.oney.WebRTCModule;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Tests for {@link CameraErrorDescriptions}: which libwebrtc errors mean what. */
public class CameraErrorDescriptionsTest {

    private static final String FATAL_ERROR = "Camera device has encountered a fatal error.";

    @Test
    public void recognizesTheStartTimeoutOnly() {
        assertTrue(CameraErrorDescriptions.isStartTimeout(CameraErrorDescriptions.CAMERA_START_TIMEOUT));

        assertFalse(CameraErrorDescriptions.isStartTimeout("Camera device is in use already."));
        assertFalse(CameraErrorDescriptions.isStartTimeout(FATAL_ERROR));
        assertFalse(CameraErrorDescriptions.isStartTimeout(null));
    }

    @Test
    public void recognizesACameraHeldByAnotherApp() {
        assertTrue(CameraErrorDescriptions.isCameraInUse(CameraErrorDescriptions.CAMERA_IN_USE));
        assertTrue(CameraErrorDescriptions.isCameraInUse(CameraErrorDescriptions.MAX_CAMERAS_IN_USE));
        // Camera2Session's text when CameraManager.openCamera() throws.
        assertTrue(CameraErrorDescriptions.isCameraInUse("Failed to open camera: android.hardware.camera2"
                + ".CameraAccessException: CAMERA_IN_USE (4): connectHelper:1912: Camera in use"));
        assertTrue(CameraErrorDescriptions.isCameraInUse("Failed to open camera: android.hardware.camera2"
                + ".CameraAccessException: MAX_CAMERAS_IN_USE (5): too many cameras"));

        assertFalse(CameraErrorDescriptions.isCameraInUse(FATAL_ERROR));
        assertFalse(CameraErrorDescriptions.isCameraInUse(CameraErrorDescriptions.CAMERA_START_TIMEOUT));
        assertFalse(CameraErrorDescriptions.isCameraInUse(null));
    }
}
