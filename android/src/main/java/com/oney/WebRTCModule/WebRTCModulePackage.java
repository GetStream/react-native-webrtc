package com.oney.WebRTCModule;

import com.facebook.react.ReactPackage;
import com.facebook.react.bridge.NativeModule;
import com.facebook.react.bridge.ReactApplicationContext;
import com.facebook.react.uimanager.ViewManager;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class WebRTCModulePackage implements ReactPackage {
    @Override
    public List<NativeModule> createNativeModules(ReactApplicationContext reactContext) {
        return Arrays.<NativeModule>asList(new WebRTCModule(reactContext));
    }

    @Override
    public List<ViewManager> createViewManagers(ReactApplicationContext reactContext) {
        if (WebRTCModule.AUDIO_ONLY) {
            // No video views in the audio-only build, as on iOS: JS renders nothing for them there.
            return Collections.emptyList();
        }
        return Arrays.<ViewManager>asList(new RTCVideoViewManager(), new RTCCameraPreviewViewManager());
    }
}
