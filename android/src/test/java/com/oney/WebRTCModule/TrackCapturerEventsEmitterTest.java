package com.oney.WebRTCModule;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

import com.facebook.react.bridge.Arguments;
import com.facebook.react.bridge.JavaOnlyMap;
import com.facebook.react.bridge.ReadableMap;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.MockedStatic;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Tests for {@link TrackCapturerEventsEmitter}: a camera's mute / unmute / ended events reach the
 * track and every clone of it (review: a clone showed black video but never got mute).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TrackCapturerEventsEmitterTest {

    private static final String TRACK = "track";
    private static final String CLONE = "clone";

    /** What reached JavaScript, as "event trackId", for example "mute clone". */
    private final List<String> sent = new ArrayList<>();
    private MockedStatic<Arguments> arguments;
    private TrackCapturerEventsEmitter emitter;

    @Before
    public void setUp() {
        // Arguments.createMap() needs React Native's native code; a plain Java map does the same here.
        arguments = mockStatic(Arguments.class);
        arguments.when(Arguments::createMap).thenAnswer(invocation -> new JavaOnlyMap());

        WebRTCModule webRTCModule = mock(WebRTCModule.class);
        doAnswer(invocation -> {
            String eventName = invocation.getArgument(0);
            ReadableMap params = invocation.getArgument(1);
            sent.add(describe(eventName, params));
            return null;
        }).when(webRTCModule).sendEvent(anyString(), any(ReadableMap.class));

        emitter = new TrackCapturerEventsEmitter(webRTCModule, TRACK);
    }

    @After
    public void tearDown() {
        arguments.close();
    }

    @Test
    public void sendsMuteAndUnmuteToTheTrackAndItsClone() {
        emitter.addTrack(CLONE);

        emitter.onCapturerMuteChanged(true);
        emitter.onCapturerMuteChanged(false);

        assertEquals(Arrays.asList("mute track", "mute clone", "unmute track", "unmute clone"), sent);
    }

    @Test
    public void sendsEndedToTheTrackAndItsClone() {
        emitter.addTrack(CLONE);

        emitter.onCapturerEnded();

        assertEquals(Arrays.asList("ended track", "ended clone"), sent);
    }

    @Test
    public void aCloneMadeWhileTheCameraIsInterruptedStartsMuted() {
        emitter.onCapturerMuteChanged(true);
        sent.clear();

        emitter.addTrack(CLONE);

        assertEquals(Arrays.asList("mute clone"), sent);
    }

    @Test
    public void aCloneMadeWhileTheCameraWorksGetsNoEventAtOnce() {
        emitter.addTrack(CLONE);

        assertEquals(new ArrayList<String>(), sent);
    }

    @Test
    public void aReleasedCloneGetsNoMoreEvents() {
        emitter.addTrack(CLONE);
        emitter.removeTrack(CLONE);

        emitter.onCapturerMuteChanged(true);
        emitter.onCapturerEnded();

        assertEquals(Arrays.asList("mute track", "ended track"), sent);
    }

    private static String describe(String eventName, ReadableMap params) {
        String trackId = params.getString("trackId");
        if (eventName.equals("mediaStreamTrackEnded")) {
            return "ended " + trackId;
        }
        assertEquals(-1, params.getInt("pcId"));
        return (params.getBoolean("muted") ? "mute " : "unmute ") + trackId;
    }
}
