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
}
