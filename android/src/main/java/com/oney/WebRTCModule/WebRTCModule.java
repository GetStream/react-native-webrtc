package com.oney.WebRTCModule;

import android.util.Log;
import android.util.Pair;
import android.util.SparseArray;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.util.Consumer;

import com.facebook.react.bridge.Arguments;
import com.facebook.react.bridge.Callback;
import com.facebook.react.bridge.Promise;
import com.facebook.react.bridge.ReactApplicationContext;
import com.facebook.react.bridge.ReactContextBaseJavaModule;
import com.facebook.react.bridge.ReactMethod;
import com.facebook.react.bridge.ReadableArray;
import com.facebook.react.bridge.ReadableMap;
import com.facebook.react.bridge.ReadableMapKeySetIterator;
import com.facebook.react.bridge.ReadableType;
import com.facebook.react.bridge.WritableArray;
import com.facebook.react.bridge.WritableMap;
import com.facebook.react.module.annotations.ReactModule;
import com.facebook.react.modules.core.DeviceEventManagerModule;
import com.oney.WebRTCModule.webrtcutils.SelectiveVideoDecoderFactory;

import org.webrtc.*;
import org.webrtc.audio.AudioDeviceModule;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;

@ReactModule(name = "WebRTCModule")
public class WebRTCModule extends ReactContextBaseJavaModule {
    static final String TAG = WebRTCModule.class.getCanonicalName();

    /**
     * True in {@code @stream-io/react-native-webrtc-audio-only}, which links the audio-only WebRTC
     * artifact. That artifact keeps the whole {@code org.webrtc} Java API but stubs video in native
     * code, so this module never creates EGL contexts, video codec factories, capturers, video
     * effects, data channels or frame cryptors there, and refuses those calls with
     * {@link #NOT_SUPPORTED_ERROR} instead. See Documentation/AudioOnly.md.
     */
    static final boolean AUDIO_ONLY = BuildConfig.STREAM_AUDIO_ONLY;

    /** Error name (and promise rejection code) for calls the audio-only build refuses. */
    static final String NOT_SUPPORTED_ERROR = "NotSupportedError";

    static String notSupportedMessage(String what) {
        return what + " is not supported in the audio-only build of react-native-webrtc";
    }

    // Shared across every per-call PeerConnectionFactory and also used to read codec capabilities.
    VideoEncoderFactory mVideoEncoderFactory;
    VideoDecoderFactory mVideoDecoderFactory;

    // Owns the per-call factories + the lazy default, and routes PCs/tracks/streams to their factory.
    final PeerConnectionFactoryRegistry factoryRegistry;

    // Build inputs captured at module init and reused for every factory built later.
    @Nullable
    private AudioProcessingFactory audioProcessingFactory;

    // Need to expose the peer connection codec factories here to get capabilities
    private final SparseArray<PeerConnectionObserver> mPeerConnectionObservers;
    final Map<String, MediaStream> localStreams;

    // Accessed only on ThreadUtils' executor. Lifecycle requests wait for both teardown phases.
    private final ArrayDeque<Runnable> pendingFactoryOperations = new ArrayDeque<>();
    private boolean factoryDisposalPending;

    // Store generated certificates by ID to avoid exposing private keys to JS
    private static final Map<String, RtcCertificatePem> mCertificates = new HashMap<>();

    private final GetUserMediaImpl getUserMediaImpl;

    private final EncryptionManagerBridge encryptionManagerBridge = new EncryptionManagerBridge(this);

    @Nullable
    private RTCCameraPreviewView activeCameraPreview;

    private final Object cameraOwnershipLock = new Object();
    private int cameraTrackClaims = 0;

    public WebRTCModule(ReactApplicationContext reactContext) {
        super(reactContext);

        mPeerConnectionObservers = new SparseArray<>();
        localStreams = new HashMap<>();

        WebRTCModuleOptions options = WebRTCModuleOptions.getInstance();

        VideoEncoderFactory encoderFactory = options.videoEncoderFactory;
        VideoDecoderFactory decoderFactory = options.videoDecoderFactory;
        Loggable injectableLogger = options.injectableLogger;
        Logging.Severity loggingSeverity = options.loggingSeverity;

        String fieldTrials = options.fieldTrials;

        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions
                .builder(reactContext)
                .setFieldTrials(fieldTrials)
                .setNativeLibraryLoader(new LibraryLoader())
                .setInjectableLogger(injectableLogger, loggingSeverity)
                .createInitializationOptions());

        if (injectableLogger == null && loggingSeverity != null) {
            Logging.enableLogToDebugOutput(loggingSeverity);
        }

        if (AUDIO_ONLY) {
            // No video: no EGL context and no video codec factories. The factory is built without them.
            if (encoderFactory != null || decoderFactory != null) {
                Log.w(TAG, "Ignoring WebRTCModuleOptions video encoder/decoder factories in the audio-only build");
            }
            encoderFactory = null;
            decoderFactory = null;
        } else if (encoderFactory == null || decoderFactory == null) {
            // Initialize EGL context required for HW acceleration.
            EglBase.Context eglContext = EglUtils.getRootEglBaseContext();
            encoderFactory = new SimulcastAlignedVideoEncoderFactory(
                    eglContext, true, true, ResolutionAdjustment.MULTIPLE_OF_16);
            decoderFactory = new SelectiveVideoDecoderFactory(eglContext, false, Arrays.asList("VP9", "AV1"));
        }

        try {
            if (options.audioProcessingFactoryProvider != null) {
                audioProcessingFactory = options.audioProcessingFactoryProvider.getFactory();
            } else if (options.audioProcessingFactoryFactory != null) {
                audioProcessingFactory = options.audioProcessingFactoryFactory.call();
            }
        } catch (Exception e) {
            // do nothing.
        }

        if (encoderFactory != null && decoderFactory != null) {
            Log.d(TAG, "Using video encoder factory: " + encoderFactory.getClass().getCanonicalName());
            Log.d(TAG, "Using video decoder factory: " + decoderFactory.getClass().getCanonicalName());
        } else {
            Log.d(TAG, "Audio-only build: no video encoder/decoder factories");
        }

        mVideoEncoderFactory = encoderFactory;
        mVideoDecoderFactory = decoderFactory;

        final String networkMonitorFieldTrial =
                PeerConnectionFactoryProvider.networkMonitorFieldTrialValue(fieldTrials);

        factoryRegistry = new PeerConnectionFactoryRegistry((id, bypassVoiceProcessing, stereoInputEnabled) -> {
            PeerConnectionFactoryProvider.BuildOptions buildOptions = new PeerConnectionFactoryProvider.BuildOptions();
            buildOptions.context = getReactApplicationContext();
            buildOptions.videoEncoderFactory = mVideoEncoderFactory;
            buildOptions.videoDecoderFactory = mVideoDecoderFactory;
            buildOptions.audioProcessingFactory = audioProcessingFactory;
            buildOptions.bypassVoiceProcessing = bypassVoiceProcessing;
            buildOptions.stereoInputEnabled = stereoInputEnabled;
            buildOptions.speechActivityListener = createSpeechActivityListener();
            buildOptions.networkMonitorFieldTrial = networkMonitorFieldTrial;
            return PeerConnectionFactoryProvider.build(id, buildOptions);
        });
        getUserMediaImpl = new GetUserMediaImpl(this, reactContext);
    }

    @ReactMethod
    public void createCallFactory(ReadableMap options, Promise promise) {
        runFactoryOperation(() -> {
            try {
                boolean bypassVoiceProcessing = options != null && options.hasKey("bypassVoiceProcessing")
                        && options.getBoolean("bypassVoiceProcessing");
                boolean stereoInputEnabled = options != null && options.hasKey("stereoInputEnabled")
                        && options.getBoolean("stereoInputEnabled");

                final Runnable create = () -> {
                    try {
                        factoryRegistry.create(bypassVoiceProcessing, stereoInputEnabled);
                        promise.resolve(null);
                    } catch (Exception e) {
                        Log.e(TAG, "createCallFactory() failed", e);
                        promise.reject("E_FACTORY_CREATE", e);
                    }
                };

                // Tear a stale bare-fork default down in order first. The teardown is two-phase, so
                // the new factory must be built from the completion callback — building it inline
                // would create it while the old factory's PeerConnections were still alive.
                if (factoryRegistry.isBareForkDefaultLive()) {
                    Log.d(TAG, "createCallFactory(): tearing down stale bare-fork default (ordered) "
                            + "before creating the call factory");
                    disposeCurrentFactoryOrdered(disposed -> create.run());
                } else {
                    create.run();
                }
            } catch (Exception e) {
                Log.e(TAG, "createCallFactory() failed", e);
                promise.reject("E_FACTORY_CREATE", e);
            }
        });
    }

    @ReactMethod
    public void disposeCallFactory(Promise promise) {
        runFactoryOperation(() -> disposeCurrentFactoryOrdered(promise::resolve));
    }

    private void runFactoryOperation(Runnable operation) {
        ThreadUtils.runOnExecutor(() -> {
            pendingFactoryOperations.addLast(operation);
            drainFactoryOperations();
        });
    }

    private void drainFactoryOperations() {
        while (!factoryDisposalPending && !pendingFactoryOperations.isEmpty()) {
            pendingFactoryOperations.removeFirst().run();
        }
    }

    /**
     * Disposes the live factory and its dependents in order: streams → PeerConnections → owned tracks
     * → factory + ADM. Dependents go before the factory (disposing a libwebrtc factory with live
     * PCs/tracks is a use-after-free); streams go first so {@code removeTrack()} runs while their
     * tracks are still alive. Also clears {@code localStreams}, otherwise only released in
     * {@link #invalidate()} (else it leaks across join/leave). No-op unless this is the last
     * reference; {@code onDisposed} receives whether the factory was actually disposed.
     *
     * <p>Split across two executor tasks: phase 1 only closes the PeerConnections, phase 2 frees
     * them. libwebrtc callbacks arrive on its own threads and hand their work to this executor by
     * appending a task to its queue, holding raw {@code PeerConnection} / {@code RtpReceiver}
     * handles. Phase 2 is appended to that same queue at the end of phase 1, so every callback
     * queued up to that point sits ahead of it and runs first — while the PeerConnections are still
     * alive. Freeing inline at the end of phase 1 would instead run before that backlog drained,
     * leaving those callbacks to dereference freed memory.
     */
    private void disposeCurrentFactoryOrdered(Consumer<Boolean> onDisposed) {
        if (!factoryRegistry.releaseReference()) {
            onDisposed.accept(false);
            return;
        }

        factoryDisposalPending = true;
        for (int pcId : factoryRegistry.currentOwnedPcIds()) {
            try {
                PeerConnectionObserver pco = mPeerConnectionObservers.get(pcId);
                if (pco != null) {
                    pco.close();
                }
            } catch (Exception e) {
                Log.w(TAG, "disposeCurrentFactoryOrdered(): error closing pc " + pcId, e);
            }
        }

        ThreadUtils.runOnExecutor(() -> {
            try {
                for (Map.Entry<String, MediaStream> entry : localStreams.entrySet()) {
                    try {
                        MediaStream stream = entry.getValue();
                        for (AudioTrack t : new ArrayList<>(stream.audioTracks)) stream.removeTrack(t);
                        for (VideoTrack t : new ArrayList<>(stream.videoTracks)) stream.removeTrack(t);
                        stream.dispose();
                    } catch (Exception e) {
                        Log.w(TAG, "disposeCurrentFactoryOrdered(): error disposing stream " + entry.getKey(), e);
                    }
                }
                localStreams.clear();

                for (int pcId : factoryRegistry.currentOwnedPcIds()) {
                    try {
                        disposePeerConnection(pcId);
                    } catch (Exception e) {
                        Log.w(TAG, "disposeCurrentFactoryOrdered(): error disposing pc " + pcId, e);
                    }
                }

                for (String trackId : factoryRegistry.currentOwnedTrackIds()) {
                    try {
                        getUserMediaImpl.disposeTrack(trackId);
                    } catch (Exception e) {
                        Log.w(TAG, "disposeCurrentFactoryOrdered(): error disposing track " + trackId, e);
                    }
                }

                onDisposed.accept(factoryRegistry.disposeCurrent());
            } finally {
                factoryDisposalPending = false;
                drainFactoryOperations();
            }
        });
    }

    @Override
    public void invalidate() {
        Log.d(TAG, "invalidate()");

        try {
            ThreadUtils
                    .submitToExecutor(() -> {
                        // 0. Dispose E2EE managers. JS is gone after a reload, so nothing else can
                        //    release them. The order relative to the PeerConnections does not matter
                        //    for safety; on a normal leave the PeerConnections go first.
                        if (!AUDIO_ONLY) {
                            encryptionManagerBridge.disposeAll();
                        }

                        // 1. Dispose PeerConnections (dispose() calls close() internally)
                        for (int i = 0; i < mPeerConnectionObservers.size(); i++) {
                            try {
                                mPeerConnectionObservers.valueAt(i).dispose();
                            } catch (Exception e) {
                                Log.w(TAG, "invalidate(): error disposing PC " + mPeerConnectionObservers.keyAt(i), e);
                            }
                        }
                        mPeerConnectionObservers.clear();

                        // 2. Detach tracks, then dispose streams. Tracks themselves get disposed in step 3.
                        for (Map.Entry<String, MediaStream> entry : localStreams.entrySet()) {
                            try {
                                MediaStream stream = entry.getValue();
                                for (AudioTrack t : new ArrayList<>(stream.audioTracks)) stream.removeTrack(t);
                                for (VideoTrack t : new ArrayList<>(stream.videoTracks)) stream.removeTrack(t);
                                stream.dispose();
                            } catch (Exception e) {
                                Log.w(TAG, "invalidate(): error disposing stream " + entry.getKey(), e);
                            }
                        }
                        localStreams.clear();

                        // 3. Stop capturers + dispose tracks (prevents use-after-free on factory threads)
                        getUserMediaImpl.disposeAllTracks();

                        // 4. Dispose all factories (frees each C++ factory + its ADM + 3 threads)
                        factoryRegistry.disposeAll();

                        return null;
                    })
                    .get();
        } catch (InterruptedException | ExecutionException e) {
            Log.e(TAG, "invalidate() error", e);
        }

        super.invalidate();
    }

    private SpeechActivityDetector.Listener createSpeechActivityListener() {
        return new SpeechActivityDetector.Listener() {
            @Override
            public void onSpeechStarted() {
                WritableMap params = Arguments.createMap();
                params.putString("event", "started");
                sendEvent("audioDeviceModuleSpeechActivity", params);
            }

            @Override
            public void onSpeechEnded() {
                WritableMap params = Arguments.createMap();
                params.putString("event", "ended");
                sendEvent("audioDeviceModuleSpeechActivity", params);
            }
        };
    }

    @NonNull
    @Override
    public String getName() {
        return "WebRTCModule";
    }

    @Nullable
    @Override
    public Map<String, Object> getConstants() {
        Map<String, Object> constants = new HashMap<>();
        constants.put("isAudioOnly", AUDIO_ONLY);
        constants.put("webrtcVersion", BuildConfig.WEBRTC_VERSION);
        return constants;
    }

    @Nullable
    public AudioDeviceModule getAudioDeviceModule() {
        PeerConnectionFactoryProvider factory = factoryRegistry.getOrCreateDefault();
        return factory == null ? null : factory.adm;
    }

    @Nullable
    public AudioDeviceModule currentAudioDeviceModuleOrNil() {
        PeerConnectionFactoryProvider factory = factoryRegistry.resolveCurrentOrNil();
        return factory == null ? null : factory.adm;
    }

    public GetUserMediaImpl getUserMediaImpl() {
        return getUserMediaImpl;
    }

    void setActiveCameraPreview(RTCCameraPreviewView preview) {
        synchronized (cameraOwnershipLock) {
            this.activeCameraPreview = preview;
        }
    }

    void clearActiveCameraPreview(RTCCameraPreviewView preview) {
        synchronized (cameraOwnershipLock) {
            if (this.activeCameraPreview == preview) {
                this.activeCameraPreview = null;
            }
        }
    }

    @Nullable
    RTCCameraPreviewView getActiveCameraPreview() {
        synchronized (cameraOwnershipLock) {
            return this.activeCameraPreview;
        }
    }

    /**
     * Called by getUserMedia before it acquires the camera for a call track. Returns the registered
     * lobby preview, if any, so the track adopts its running session. Otherwise records a camera
     * claim and returns null, and the caller opens a fresh capturer. Checking for a preview and
     * claiming happen under one lock, so a preview can't register in between and then open a second
     * camera session alongside the fresh capturer.
     */
    @Nullable
    RTCCameraPreviewView claimCameraForTrack() {
        synchronized (cameraOwnershipLock) {
            if (this.activeCameraPreview != null) {
                return this.activeCameraPreview;
            }
            cameraTrackClaims++;
            return null;
        }
    }

    void addCameraClaim() {
        synchronized (cameraOwnershipLock) {
            cameraTrackClaims++;
        }
    }

    void releaseCameraClaim() {
        synchronized (cameraOwnershipLock) {
            if (cameraTrackClaims > 0) {
                cameraTrackClaims--;
            } else {
                Log.w(TAG, "releaseCameraClaim: no claim to release");
            }
        }
    }

    /**
     * Called by a lobby preview right before it opens the camera. Returns false while a call track
     * owns the camera; the preview must not start then, since a second session would make Camera2
     * close the track's session.
     */
    boolean canPreviewOpenCamera() {
        synchronized (cameraOwnershipLock) {
            return cameraTrackClaims == 0;
        }
    }

    public PeerConnectionObserver getPeerConnectionObserver(int id) {
        return mPeerConnectionObservers.get(id);
    }

    private PeerConnection getPeerConnection(int id) {
        PeerConnectionObserver pco = mPeerConnectionObservers.get(id);
        return (pco == null) ? null : pco.getPeerConnection();
    }

    private void runWithPeerConnection(
            PeerConnectionObserver pco, Promise promise, Consumer<PeerConnection> action) {
        ThreadUtils.runOnExecutor(() -> {
            PeerConnection pc = pco.getPeerConnection();
            if (pc == null) {
                Log.d(TAG, "PeerConnection disposed before callback ran");
                promise.reject("E_PC_DISPOSED", "PeerConnection disposed");
                return;
            }
            action.accept(pc);
        });
    }

    void sendEvent(String eventName, @Nullable ReadableMap params) {
        if (getReactApplicationContext().hasActiveReactInstance()) {
            getReactApplicationContext()
                    .getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter.class)
                    .emit(eventName, params);
        }
    }

    private PeerConnection.IceServer createIceServer(String url) {
        return PeerConnection.IceServer.builder(url).createIceServer();
    }

    private PeerConnection.IceServer createIceServer(String url, String username, String credential) {
        return PeerConnection.IceServer.builder(url).setUsername(username).setPassword(credential).createIceServer();
    }

    private List<PeerConnection.IceServer> createIceServers(ReadableArray iceServersArray) {
        final int size = (iceServersArray == null) ? 0 : iceServersArray.size();
        List<PeerConnection.IceServer> iceServers = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            ReadableMap iceServerMap = iceServersArray.getMap(i);
            boolean hasUsernameAndCredential = iceServerMap.hasKey("username") && iceServerMap.hasKey("credential");
            if (iceServerMap.hasKey("urls")) {
                switch (iceServerMap.getType("urls")) {
                    case String:
                        if (hasUsernameAndCredential) {
                            iceServers.add(createIceServer(iceServerMap.getString("urls"),
                                    iceServerMap.getString("username"),
                                    iceServerMap.getString("credential")));
                        } else {
                            iceServers.add(createIceServer(iceServerMap.getString("urls")));
                        }
                        break;
                    case Array:
                        ReadableArray urls = iceServerMap.getArray("urls");
                        for (int j = 0; j < urls.size(); j++) {
                            String url = urls.getString(j);
                            if (hasUsernameAndCredential) {
                                iceServers.add(createIceServer(
                                        url, iceServerMap.getString("username"), iceServerMap.getString("credential")));
                            } else {
                                iceServers.add(createIceServer(url));
                            }
                        }
                        break;
                }
            }
        }
        return iceServers;
    }

    private PeerConnection.RTCConfiguration parseRTCConfiguration(ReadableMap map) {
        ReadableArray iceServersArray = null;
        if (map != null && map.hasKey("iceServers")) {
            iceServersArray = map.getArray("iceServers");
        }
        List<PeerConnection.IceServer> iceServers = createIceServers(iceServersArray);

        PeerConnection.RTCConfiguration conf = new PeerConnection.RTCConfiguration(iceServers);
        conf.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN;

        // Required for perfect negotiation.
        conf.enableImplicitRollback = true;

        // Enable GCM ciphers.
        CryptoOptions cryptoOptions = CryptoOptions.builder()
                                              .setEnableGcmCryptoSuites(true)
                                              .setEnableAes128Sha1_32CryptoCipher(false)
                                              .setEnableEncryptedRtpHeaderExtensions(false)
                                              .setRequireFrameEncryption(false)
                                              .createCryptoOptions();
        conf.cryptoOptions = cryptoOptions;

        if (map == null) {
            return conf;
        }

        // iceTransportPolicy (public api)
        if (map.hasKey("iceTransportPolicy") && map.getType("iceTransportPolicy") == ReadableType.String) {
            final String v = map.getString("iceTransportPolicy");
            if (v != null) {
                switch (v) {
                    case "all": // public
                        conf.iceTransportsType = PeerConnection.IceTransportsType.ALL;
                        break;
                    case "relay": // public
                        conf.iceTransportsType = PeerConnection.IceTransportsType.RELAY;
                        break;
                    case "nohost":
                        conf.iceTransportsType = PeerConnection.IceTransportsType.NOHOST;
                        break;
                    case "none":
                        conf.iceTransportsType = PeerConnection.IceTransportsType.NONE;
                        break;
                }
            }
        }

        // bundlePolicy (public api)
        if (map.hasKey("bundlePolicy") && map.getType("bundlePolicy") == ReadableType.String) {
            final String v = map.getString("bundlePolicy");
            if (v != null) {
                switch (v) {
                    case "balanced": // public
                        conf.bundlePolicy = PeerConnection.BundlePolicy.BALANCED;
                        break;
                    case "max-compat": // public
                        conf.bundlePolicy = PeerConnection.BundlePolicy.MAXCOMPAT;
                        break;
                    case "max-bundle": // public
                        conf.bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE;
                        break;
                }
            }
        }

        // rtcpMuxPolicy (public api)
        if (map.hasKey("rtcpMuxPolicy") && map.getType("rtcpMuxPolicy") == ReadableType.String) {
            final String v = map.getString("rtcpMuxPolicy");
            if (v != null) {
                switch (v) {
                    case "negotiate": // public
                        conf.rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.NEGOTIATE;
                        break;
                    case "require": // public
                        conf.rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE;
                        break;
                }
            }
        }

        // FIXME: peerIdentity of type DOMString (public api)

        // certificates (public api)
        if (map.hasKey("certificates") && map.getType("certificates") == ReadableType.Array) {
            ReadableArray certificates = map.getArray("certificates");
            if (certificates.size() > 0) {
                ReadableMap certMap = certificates.getMap(0);
                if (certMap.hasKey("certificateId")) {
                    String certId = certMap.getString("certificateId");
                    RtcCertificatePem cert;
                    synchronized (mCertificates) {
                        cert = mCertificates.get(certId);
                    }
                    if (cert != null) {
                        conf.certificate = cert;
                    }
                }
            }
        }

        // iceCandidatePoolSize of type unsigned short, defaulting to 0
        if (map.hasKey("iceCandidatePoolSize") && map.getType("iceCandidatePoolSize") == ReadableType.Number) {
            final int v = map.getInt("iceCandidatePoolSize");
            if (v > 0) {
                conf.iceCandidatePoolSize = v;
            }
        }

        // === below is private api in webrtc ===

        // tcpCandidatePolicy (private api)
        if (map.hasKey("tcpCandidatePolicy") && map.getType("tcpCandidatePolicy") == ReadableType.String) {
            final String v = map.getString("tcpCandidatePolicy");
            if (v != null) {
                switch (v) {
                    case "enabled":
                        conf.tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.ENABLED;
                        break;
                    case "disabled":
                        conf.tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.DISABLED;
                        break;
                }
            }
        }

        // candidateNetworkPolicy (private api)
        if (map.hasKey("candidateNetworkPolicy") && map.getType("candidateNetworkPolicy") == ReadableType.String) {
            final String v = map.getString("candidateNetworkPolicy");
            if (v != null) {
                switch (v) {
                    case "all":
                        conf.candidateNetworkPolicy = PeerConnection.CandidateNetworkPolicy.ALL;
                        break;
                    case "low_cost":
                        conf.candidateNetworkPolicy = PeerConnection.CandidateNetworkPolicy.LOW_COST;
                        break;
                }
            }
        }

        // KeyType (private api)
        if (map.hasKey("keyType") && map.getType("keyType") == ReadableType.String) {
            final String v = map.getString("keyType");
            if (v != null) {
                switch (v) {
                    case "RSA":
                        conf.keyType = PeerConnection.KeyType.RSA;
                        break;
                    case "ECDSA":
                        conf.keyType = PeerConnection.KeyType.ECDSA;
                        break;
                }
            }
        }

        // continualGatheringPolicy (private api)
        if (map.hasKey("continualGatheringPolicy") && map.getType("continualGatheringPolicy") == ReadableType.String) {
            final String v = map.getString("continualGatheringPolicy");
            if (v != null) {
                switch (v) {
                    case "gather_once":
                        conf.continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_ONCE;
                        break;
                    case "gather_continually":
                        conf.continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY;
                        break;
                }
            }
        }

        // audioJitterBufferMaxPackets (private api)
        if (map.hasKey("audioJitterBufferMaxPackets")
                && map.getType("audioJitterBufferMaxPackets") == ReadableType.Number) {
            final int v = map.getInt("audioJitterBufferMaxPackets");
            if (v > 0) {
                conf.audioJitterBufferMaxPackets = v;
            }
        }

        // iceConnectionReceivingTimeout (private api)
        if (map.hasKey("iceConnectionReceivingTimeout")
                && map.getType("iceConnectionReceivingTimeout") == ReadableType.Number) {
            final int v = map.getInt("iceConnectionReceivingTimeout");
            conf.iceConnectionReceivingTimeout = v;
        }

        // iceBackupCandidatePairPingInterval (private api)
        if (map.hasKey("iceBackupCandidatePairPingInterval")
                && map.getType("iceBackupCandidatePairPingInterval") == ReadableType.Number) {
            final int v = map.getInt("iceBackupCandidatePairPingInterval");
            conf.iceBackupCandidatePairPingInterval = v;
        }

        // audioJitterBufferFastAccelerate (private api)
        if (map.hasKey("audioJitterBufferFastAccelerate")
                && map.getType("audioJitterBufferFastAccelerate") == ReadableType.Boolean) {
            final boolean v = map.getBoolean("audioJitterBufferFastAccelerate");
            conf.audioJitterBufferFastAccelerate = v;
        }

        // pruneTurnPorts (private api)
        if (map.hasKey("pruneTurnPorts") && map.getType("pruneTurnPorts") == ReadableType.Boolean) {
            final boolean v = map.getBoolean("pruneTurnPorts");
            conf.pruneTurnPorts = v;
        }

        // presumeWritableWhenFullyRelayed (private api)
        if (map.hasKey("presumeWritableWhenFullyRelayed")
                && map.getType("presumeWritableWhenFullyRelayed") == ReadableType.Boolean) {
            final boolean v = map.getBoolean("presumeWritableWhenFullyRelayed");
            conf.presumeWritableWhenFullyRelayed = v;
        }

        return conf;
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    public boolean peerConnectionInit(ReadableMap configuration, int id) {
        PeerConnection.RTCConfiguration rtcConfiguration = parseRTCConfiguration(configuration);

        try {
            return (boolean) ThreadUtils
                    .submitToExecutor(() -> {
                        PeerConnectionFactoryProvider spcf = factoryRegistry.getOrCreateDefault();
                        PeerConnectionObserver observer = new PeerConnectionObserver(this, id);
                        PeerConnection peerConnection = spcf.factory.createPeerConnection(rtcConfiguration, observer);
                        if (peerConnection == null) {
                            return false;
                        }
                        observer.setPeerConnection(peerConnection);
                        mPeerConnectionObservers.put(id, observer);
                        factoryRegistry.bindPeerConnection(id, spcf);
                        return true;
                    })
                    .get();
        } catch (ExecutionException | InterruptedException e) {
            e.printStackTrace();
            throw new RuntimeException(e);
        }
    }

    // Must be called in the executor.
    public MediaStream getStreamForReactTag(String streamReactTag) {
        MediaStream stream = localStreams.get(streamReactTag);

        if (stream != null) {
            return stream;
        }

        for (int i = 0, size = mPeerConnectionObservers.size(); i < size; i++) {
            PeerConnectionObserver pco = mPeerConnectionObservers.valueAt(i);
            stream = pco.remoteStreams.get(streamReactTag);
            if (stream != null) {
                return stream;
            }
        }

        return null;
    }

    public MediaStreamTrack getTrack(int pcId, String trackId) {
        if (pcId == -1) {
            return getLocalTrack(trackId);
        }

        PeerConnectionObserver pco = mPeerConnectionObservers.get(pcId);
        if (pco == null) {
            Log.d(TAG, "getTrack(): could not find PeerConnection");
            return null;
        }

        return pco.remoteTracks.get(trackId);
    }

    MediaStreamTrack getLocalTrack(String trackId) {
        return getUserMediaImpl.getTrack(trackId);
    }

    @Nullable
    public MediaStreamTrack getTrackById(String trackId) {
        if (trackId == null) {
            return null;
        }
        MediaStreamTrack local = getLocalTrack(trackId);
        if (local != null) {
            return local;
        }
        // Use the track wrapper the observer keeps. Do not use pc.getReceivers() here:
        // it disposes the wrappers from its previous call, which detaches their sinks.
        for (int i = 0, size = mPeerConnectionObservers.size(); i < size; i++) {
            PeerConnectionObserver pco = mPeerConnectionObservers.valueAt(i);
            MediaStreamTrack track = pco.remoteTracks.get(trackId);
            if (track != null) {
                return track;
            }
        }
        return null;
    }

    @Nullable
    public VideoTrack createVideoTrack(AbstractVideoCaptureController videoCaptureController) {
        if (AUDIO_ONLY) {
            Log.w(TAG, notSupportedMessage("createVideoTrack()"));
            return null;
        }
        return getUserMediaImpl.createVideoTrack(videoCaptureController, factoryRegistry.getOrCreateDefault());
    }

    public void registerTrack(AudioTrack track, AudioSource source) {
        getUserMediaImpl.registerTrack(track, source);
    }

    public void registerTrack(VideoTrack track, VideoSource source, AbstractVideoCaptureController controller,
            SurfaceTextureHelper surfaceTextureHelper) {
        getUserMediaImpl.registerTrack(track, source, controller, surfaceTextureHelper);
    }

    public void createStream(
            MediaStreamTrack[] tracks, GetUserMediaImpl.BiConsumer<String, ArrayList<WritableMap>> successCallback) {
        getUserMediaImpl.createStream(tracks, factoryRegistry.getOrCreateDefault(), successCallback);
    }

    /**
     * Turns an "options" <tt>ReadableMap</tt> into a <tt>MediaConstraints</tt> object.
     *
     * @param options A <tt>ReadableMap</tt> which represents a JavaScript
     * object specifying the options to be parsed into a
     * <tt>MediaConstraints</tt> instance.
     * @return A new <tt>MediaConstraints</tt> instance initialized with the
     * mandatory keys and values specified by <tt>options</tt>.
     */
    MediaConstraints constraintsForOptions(ReadableMap options) {
        MediaConstraints mediaConstraints = new MediaConstraints();
        ReadableMapKeySetIterator keyIterator = options.keySetIterator();

        while (keyIterator.hasNextKey()) {
            String key = keyIterator.nextKey();
            String value = ReactBridgeUtil.getMapStrValue(options, key);

            mediaConstraints.mandatory.add(new MediaConstraints.KeyValuePair(key, value));
        }

        return mediaConstraints;
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    public WritableMap peerConnectionAddTransceiver(int id, ReadableMap options) {
        try {
            return (WritableMap) ThreadUtils
                    .submitToExecutor((Callable<Object>) () -> {
                        PeerConnectionObserver pco = mPeerConnectionObservers.get(id);
                        if (pco == null) {
                            Log.d(TAG, "peerConnectionAddTransceiver() peerConnection is null");
                            return null;
                        }

                        RtpTransceiver transceiver = null;
                        if (options.hasKey("type")) {
                            String kind = options.getString("type");
                            if (AUDIO_ONLY && !"audio".equals(kind)) {
                                Log.w(TAG, notSupportedMessage("peerConnectionAddTransceiver(" + kind + ")"));
                                return null;
                            }
                            transceiver = pco.addTransceiver(SerializeUtils.parseMediaType(kind),
                                    SerializeUtils.parseTransceiverOptions(options.getMap("init")));
                        } else if (options.hasKey("trackId")) {
                            String trackId = options.getString("trackId");
                            MediaStreamTrack track = getLocalTrack(trackId);
                            if (AUDIO_ONLY && !(track instanceof AudioTrack)) {
                                Log.w(TAG,
                                        notSupportedMessage("peerConnectionAddTransceiver() with a non-audio track"));
                                return null;
                            }
                            transceiver = pco.addTransceiver(
                                    track, SerializeUtils.parseTransceiverOptions(options.getMap("init")));

                            // Add mute detection for local video tracks (dimension detection is handled at track
                            // creation)
                            if (track instanceof VideoTrack) {
                                pco.videoTrackAdapters.addAdapter((VideoTrack) track);
                            }

                        } else {
                            // This should technically never happen as the JS side checks for that.
                            Log.d(TAG, "peerConnectionAddTransceiver() no type nor trackId provided in options");
                            return null;
                        }

                        if (transceiver == null) {
                            Log.d(TAG, "peerConnectionAddTransceiver() Error adding transceiver");
                            return null;
                        }
                        WritableMap params = Arguments.createMap();
                        // We need to get a unique order at which the transceiver was created
                        // to reorder the cached array of transceivers on the JS layer.
                        params.putInt("transceiverOrder", pco.getNextTransceiverId());
                        params.putMap("transceiver", SerializeUtils.serializeTransceiver(id, transceiver));
                        return params;
                    })
                    .get();
        } catch (InterruptedException | ExecutionException e) {
            Log.d(TAG, "peerConnectionAddTransceiver() " + e.getMessage());
            return null;
        }
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    public WritableMap peerConnectionAddTrack(int id, String trackId, ReadableMap options) {
        try {
            return (WritableMap) ThreadUtils
                    .submitToExecutor((Callable<Object>) () -> {
                        PeerConnectionObserver pco = mPeerConnectionObservers.get(id);
                        if (pco == null) {
                            Log.d(TAG, "peerConnectionAddTrack() peerConnection is null");
                            return null;
                        }

                        MediaStreamTrack track = getLocalTrack(trackId);
                        if (track == null) {
                            Log.w(TAG, "peerConnectionAddTrack() couldn't find track " + trackId);
                            return null;
                        }
                        if (AUDIO_ONLY && !(track instanceof AudioTrack)) {
                            Log.w(TAG, notSupportedMessage("peerConnectionAddTrack() with a non-audio track"));
                            return null;
                        }

                        List<String> streamIds = new ArrayList<>();
                        if (options.hasKey("streamIds")) {
                            ReadableArray rawStreamIds = options.getArray("streamIds");
                            if (rawStreamIds != null) {
                                for (int i = 0; i < rawStreamIds.size(); i++) {
                                    streamIds.add(rawStreamIds.getString(i));
                                }
                            }
                        }
                        RtpSender sender = pco.getPeerConnection().addTrack(track, streamIds);

                        // Add mute detection for local video tracks (dimension detection is handled at track creation)
                        if (track instanceof VideoTrack) {
                            pco.videoTrackAdapters.addAdapter((VideoTrack) track);
                        }

                        // Need to get the corresponding transceiver as well
                        RtpTransceiver transceiver = pco.getTransceiver(sender.id());

                        // We need the transceiver creation order to reorder the transceivers array
                        // in the JS layer.
                        WritableMap params = Arguments.createMap();
                        params.putInt("transceiverOrder", pco.getNextTransceiverId());
                        params.putMap("transceiver", SerializeUtils.serializeTransceiver(id, transceiver));
                        params.putMap("sender", SerializeUtils.serializeSender(id, sender));
                        return params;
                    })
                    .get();
        } catch (InterruptedException | ExecutionException e) {
            Log.d(TAG, "peerConnectionAddTrack() " + e.getMessage());
            return null;
        }
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    public boolean peerConnectionRemoveTrack(int id, String senderId) {
        try {
            return (boolean) ThreadUtils
                    .submitToExecutor((Callable<Object>) () -> {
                        PeerConnectionObserver pco = mPeerConnectionObservers.get(id);
                        if (pco == null) {
                            Log.d(TAG, "peerConnectionRemoveTrack() peerConnection is null");
                            return false;
                        }
                        RtpSender sender = pco.getSender(senderId);
                        if (sender == null) {
                            Log.w(TAG, "peerConnectionRemoveTrack() sender is null");
                            return false;
                        }

                        // Remove video track adapters for local tracks
                        MediaStreamTrack track = sender.track();
                        if (track instanceof VideoTrack) {
                            pco.videoTrackAdapters.removeAdapter((VideoTrack) track);
                            // Note: dimension detection for local tracks is cleaned up when track is disposed
                        }

                        return pco.getPeerConnection().removeTrack(sender);
                    })
                    .get();
        } catch (InterruptedException | ExecutionException e) {
            Log.d(TAG, "peerConnectionRemoveTrack() " + e.getMessage());
            return false;
        }
    }

    @ReactMethod
    public void senderSetParameters(int id, String senderId, ReadableMap options, Promise promise) {
        ThreadUtils.runOnExecutor(() -> {
            try {
                PeerConnectionObserver pco = mPeerConnectionObservers.get(id);
                if (pco == null) {
                    Log.d(TAG, "senderSetParameters() peerConnectionObserver is null");
                    promise.reject(new Exception("Peer Connection is not initialized"));
                    return;
                }

                RtpSender sender = pco.getSender(senderId);
                if (sender == null) {
                    Log.w(TAG, "senderSetParameters() sender is null");
                    promise.reject(new Exception("Could not get sender"));
                    return;
                }

                RtpParameters params = sender.getParameters();
                params = SerializeUtils.updateRtpParameters(options, params);
                sender.setParameters(params);
                promise.resolve(SerializeUtils.serializeRtpParameters(sender.getParameters()));
            } catch (Exception e) {
                Log.d(TAG, "senderSetParameters: " + e.getMessage());
                promise.reject(e);
            }
        });
    }

    @ReactMethod
    public void transceiverStop(int id, String senderId, Promise promise) {
        ThreadUtils.runOnExecutor(() -> {
            try {
                PeerConnectionObserver pco = mPeerConnectionObservers.get(id);
                if (pco == null) {
                    Log.d(TAG, "transceiverStop() peerConnectionObserver is null");
                    promise.reject(new Exception("Peer Connection is not initialized"));
                    return;
                }
                RtpTransceiver transceiver = pco.getTransceiver(senderId);
                if (transceiver == null) {
                    Log.w(TAG, "transceiverStop() transceiver is null");
                    promise.reject(new Exception("Could not get transceiver"));
                    return;
                }

                transceiver.stopStandard();
                promise.resolve(true);
            } catch (Exception e) {
                Log.d(TAG, "transceiverStop(): " + e.getMessage());
                promise.reject(e);
            }
        });
    }

    @ReactMethod
    public void senderReplaceTrack(int id, String senderId, String trackId, Promise promise) {
        ThreadUtils.runOnExecutor(() -> {
            try {
                PeerConnectionObserver pco = mPeerConnectionObservers.get(id);
                if (pco == null) {
                    Log.d(TAG, "senderReplaceTrack() peerConnectionObserver is null");
                    promise.reject(new Exception("Peer Connection is not initialized"));
                    return;
                }

                RtpSender sender = pco.getSender(senderId);
                if (sender == null) {
                    Log.w(TAG, "senderReplaceTrack() sender is null");
                    promise.reject(new Exception("Could not get sender"));
                    return;
                }

                MediaStreamTrack track = getLocalTrack(trackId);
                sender.setTrack(track, false);
                promise.resolve(true);
            } catch (Exception e) {
                Log.d(TAG, "senderReplaceTrack(): " + e.getMessage());
                promise.reject(e);
            }
        });
    }

    @ReactMethod
    public void transceiverSetDirection(int id, String senderId, String direction, Promise promise) {
        ThreadUtils.runOnExecutor(() -> {
            WritableMap identifier = Arguments.createMap();
            WritableMap params = Arguments.createMap();
            identifier.putInt("peerConnectionId", id);
            identifier.putString("transceiverId", senderId);
            try {
                PeerConnectionObserver pco = mPeerConnectionObservers.get(id);
                if (pco == null) {
                    Log.d(TAG, "transceiverSetDirection() peerConnectionObserver is null");
                    promise.reject(new Exception("Peer Connection is not initialized"));
                    return;
                }
                RtpTransceiver transceiver = pco.getTransceiver(senderId);
                if (transceiver == null) {
                    Log.d(TAG, "transceiverSetDirection() transceiver is null");
                    promise.reject(new Exception("Could not get sender"));
                    return;
                }

                transceiver.setDirection(SerializeUtils.parseDirection(direction));

                promise.resolve(true);
            } catch (Exception e) {
                Log.d(TAG, "transceiverSetDirection(): " + e.getMessage());
                promise.reject(e);
            }
        });
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    public boolean transceiverSetCodecPreferences(int id, String senderId, ReadableArray codecPreferences) {
        ThreadUtils.runOnExecutor(() -> {
            WritableMap identifier = Arguments.createMap();
            WritableMap params = Arguments.createMap();
            identifier.putInt("peerConnectionId", id);
            identifier.putString("transceiverId", senderId);
            try {
                PeerConnectionObserver pco = mPeerConnectionObservers.get(id);
                if (pco == null) {
                    Log.d(TAG, "transceiverSetDirection() peerConnectionObserver is null");
                    return;
                }
                RtpTransceiver transceiver = pco.getTransceiver(senderId);
                if (transceiver == null) {
                    Log.d(TAG, "transceiverSetDirection() transceiver is null");
                    return;
                }

                // Codec capabilities come from the live call factory.
                PeerConnectionFactory factory = factoryRegistry.getOrCreateDefault().factory;
                RtpTransceiver.RtpTransceiverDirection direction = transceiver.getDirection();
                List<Pair<Map<String, Object>, RtpCapabilities.CodecCapability>> availableCodecs = new ArrayList<>();

                if (direction.equals(RtpTransceiver.RtpTransceiverDirection.SEND_RECV)
                        || direction.equals(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY)) {
                    RtpCapabilities capabilities = factory.getRtpSenderCapabilities(transceiver.getMediaType());
                    for (RtpCapabilities.CodecCapability codec : capabilities.codecs) {
                        Map<String, Object> codecDict = SerializeUtils.serializeRtpCapabilitiesCodec(codec).toHashMap();
                        availableCodecs.add(new Pair<>(codecDict, codec));
                    }
                }

                if (direction.equals(RtpTransceiver.RtpTransceiverDirection.SEND_RECV)
                        || direction.equals(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)) {
                    RtpCapabilities capabilities = factory.getRtpReceiverCapabilities(transceiver.getMediaType());
                    for (RtpCapabilities.CodecCapability codec : capabilities.codecs) {
                        Map<String, Object> codecDict = SerializeUtils.serializeRtpCapabilitiesCodec(codec).toHashMap();
                        availableCodecs.add(new Pair<>(codecDict, codec));
                    }
                }

                // Codec preferences is order sensitive.
                List<RtpCapabilities.CodecCapability> codecsToSet = new ArrayList<>();

                for (int i = 0; i < codecPreferences.size(); i++) {
                    Map<String, Object> codecPref = codecPreferences.getMap(i).toHashMap();
                    for (Pair<Map<String, Object>, RtpCapabilities.CodecCapability> pair : availableCodecs) {
                        Map<String, Object> availableCodecDict = pair.first;
                        if (codecPref.equals(availableCodecDict)) {
                            codecsToSet.add(pair.second);
                            break;
                        }
                    }
                }

                transceiver.setCodecPreferences(codecsToSet);
            } catch (Exception e) {
                Log.d(TAG, "transceiverSetCodecPreferences(): " + e.getMessage());
            }
        });
        return true;
    }

    @ReactMethod
    public void getDisplayMedia(ReadableMap constraints, Promise promise) {
        if (AUDIO_ONLY) {
            promise.reject(NOT_SUPPORTED_ERROR, notSupportedMessage("getDisplayMedia()"));
            return;
        }
        ThreadUtils.runOnExecutor(() -> getUserMediaImpl.getDisplayMedia(constraints, promise));
    }

    @ReactMethod
    public void getUserMedia(ReadableMap constraints, Callback successCallback, Callback errorCallback) {
        ThreadUtils.runOnExecutor(() -> getUserMediaImpl.getUserMedia(
                constraints, successCallback, errorCallback));
    }

    @ReactMethod
    public void enumerateDevices(Callback callback) {
        ThreadUtils.runOnExecutor(() -> callback.invoke(getUserMediaImpl.enumerateDevices()));
    }

    @ReactMethod
    public void mediaStreamCreate(String id) {
        ThreadUtils.runOnExecutor(() -> {
            PeerConnectionFactoryProvider spcf = factoryRegistry.getOrCreateDefault();
            MediaStream mediaStream = spcf.factory.createLocalMediaStream(id);
            localStreams.put(id, mediaStream);
        });
    }

    @ReactMethod
    public void mediaStreamAddTrack(String streamId, int pcId, String trackId) {
        ThreadUtils.runOnExecutor(() -> {
            MediaStream stream = localStreams.get(streamId);
            if (stream == null) {
                Log.d(TAG, "mediaStreamAddTrack() could not find stream " + streamId);
                return;
            }

            MediaStreamTrack track = getTrack(pcId, trackId);
            if (track == null) {
                Log.d(TAG, "mediaStreamAddTrack() could not find track " + trackId);
                return;
            }

            String kind = track.kind();
            if ("audio".equals(kind)) {
                stream.addTrack((AudioTrack) track);
            } else if ("video".equals(kind)) {
                stream.addTrack((VideoTrack) track);
            }
        });
    }

    @ReactMethod
    public void mediaStreamRemoveTrack(String streamId, int pcId, String trackId) {
        ThreadUtils.runOnExecutor(() -> {
            MediaStream stream = localStreams.get(streamId);
            if (stream == null) {
                Log.d(TAG, "mediaStreamRemoveTrack() could not find stream " + streamId);
                return;
            }

            MediaStreamTrack track = getTrack(pcId, trackId);
            if (track == null) {
                Log.d(TAG, "mediaStreamRemoveTrack() could not find track " + trackId);
                return;
            }

            String kind = track.kind();
            if ("audio".equals(kind)) {
                stream.removeTrack((AudioTrack) track);
            } else if ("video".equals(kind)) {
                stream.removeTrack((VideoTrack) track);
            }
        });
    }

    @ReactMethod
    public void mediaStreamRelease(String id) {
        ThreadUtils.runOnExecutor(() -> {
            MediaStream stream = localStreams.get(id);
            if (stream == null) {
                Log.d(TAG, "mediaStreamRelease() stream is null");
                return;
            }
            localStreams.remove(id);
            stream.dispose();
        });
    }

    @ReactMethod
    public void mediaStreamTrackRelease(String id) {
        ThreadUtils.runOnExecutor(() -> {
            MediaStreamTrack track = getLocalTrack(id);
            if (track == null) {
                Log.d(TAG, "mediaStreamTrackRelease() track is null");
                return;
            }
            track.setEnabled(false);
            getUserMediaImpl.disposeTrack(id);
        });
    }

    @ReactMethod
    public void mediaStreamTrackSetEnabled(int pcId, String id, boolean enabled) {
        ThreadUtils.runOnExecutor(() -> {
            MediaStreamTrack track = getTrack(pcId, id);
            if (track == null) {
                Log.d(TAG, "mediaStreamTrackSetEnabled() could not find track " + id);
                return;
            }

            if (track.enabled() == enabled) {
                return;
            }
            track.setEnabled(enabled);
            getUserMediaImpl.mediaStreamTrackSetEnabled(id, enabled);
        });
    }

    @ReactMethod
    public void mediaStreamTrackApplyConstraints(String id, ReadableMap constraints, Promise promise) {
        ThreadUtils.runOnExecutor(() -> {
            MediaStreamTrack track = getLocalTrack(id);
            if (track != null) {
                getUserMediaImpl.applyConstraints(id, constraints, promise);
            } else {
                promise.reject(new Exception("mediaStreamTrackApplyConstraints() could not find track " + id));
            }
        });
    }

    @ReactMethod
    public void mediaStreamTrackSetVolume(int pcId, String id, double volume) {
        ThreadUtils.runOnExecutor(() -> {
            MediaStreamTrack track = getTrack(pcId, id);
            if (track == null) {
                Log.d(TAG, "mediaStreamTrackSetVolume() could not find track " + id);
                return;
            }

            if (!(track instanceof AudioTrack)) {
                Log.d(TAG, "mediaStreamTrackSetVolume() track is not an AudioTrack!");
                return;
            }

            ((AudioTrack) track).setVolume(volume);
        });
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    public String mediaStreamTrackClone(String id) {
        try {
            return (String) ThreadUtils
                    .submitToExecutor((Callable<Object>) () -> {
                        MediaStreamTrack track = getLocalTrack(id);
                        if (track == null) {
                            Log.d(TAG, "mediaStreamTrackClone() could not find track " + id);
                            return null;
                        }
                        MediaStreamTrack clonedTrack = getUserMediaImpl.cloneTrack(id);
                        return clonedTrack.id();
                    })
                    .get();
        } catch (ExecutionException | InterruptedException e) {
            Log.d(TAG, "mediaStreamTrackClone() " + e.getMessage());
            return null;
        }
    }

    /**
     * This serializes the transceivers current direction and mid and returns them
     * for update when an sdp negotiation/renegotiation happens
     */
    private ReadableArray getTransceiversInfo(PeerConnection peerConnection) {
        WritableArray transceiverUpdates = Arguments.createArray();

        for (RtpTransceiver transceiver : peerConnection.getTransceivers()) {
            WritableMap transceiverUpdate = Arguments.createMap();

            RtpTransceiver.RtpTransceiverDirection direction = transceiver.getCurrentDirection();
            if (direction != null) {
                String directionSerialized = SerializeUtils.serializeDirection(direction);
                transceiverUpdate.putString("currentDirection", directionSerialized);
            }

            transceiverUpdate.putString("transceiverId", transceiver.getSender().id());
            transceiverUpdate.putString("mid", transceiver.getMid());
            transceiverUpdate.putBoolean("isStopped", transceiver.isStopped());
            transceiverUpdate.putMap("senderRtpParameters",
                    SerializeUtils.serializeRtpParameters(transceiver.getSender().getParameters()));
            transceiverUpdate.putMap("receiverRtpParameters",
                    SerializeUtils.serializeRtpParameters(transceiver.getReceiver().getParameters()));
            transceiverUpdates.pushMap(transceiverUpdate);
        }
        return transceiverUpdates;
    }

    @ReactMethod
    public void mediaStreamTrackSetVideoEffects(String id, ReadableArray names) {
        if (AUDIO_ONLY) {
            Log.w(TAG, notSupportedMessage("mediaStreamTrackSetVideoEffects()"));
            return;
        }
        ThreadUtils.runOnExecutor(() -> { getUserMediaImpl.setVideoEffects(id, names); });
    }

    @ReactMethod
    public void peerConnectionSetConfiguration(ReadableMap configuration, int id) {
        ThreadUtils.runOnExecutor(() -> {
            PeerConnection peerConnection = getPeerConnection(id);
            if (peerConnection == null) {
                Log.d(TAG, "peerConnectionSetConfiguration() peerConnection is null");
                return;
            }
            peerConnection.setConfiguration(parseRTCConfiguration(configuration));
        });
    }

    @ReactMethod
    public void peerConnectionCreateOffer(int id, ReadableMap options, Promise promise) {
        ThreadUtils.runOnExecutor(() -> {
            PeerConnectionObserver pco = mPeerConnectionObservers.get(id);
            PeerConnection peerConnection = pco == null ? null : pco.getPeerConnection();

            if (peerConnection == null) {
                Log.d(TAG, "peerConnectionCreateOffer() peerConnection is null");
                promise.reject(new Exception("PeerConnection not found"));
                return;
            }

            List<String> receiversIds = new ArrayList<>();
            for (RtpTransceiver transceiver : peerConnection.getTransceivers()) {
                receiversIds.add(transceiver.getReceiver().id());
            }

            final SdpObserver observer = new SdpObserver() {
                @Override
                public void onCreateFailure(String s) {
                    ThreadUtils.runOnExecutor(() -> { promise.reject("E_OPERATION_ERROR", s); });
                }

                @Override
                public void onCreateSuccess(SessionDescription sdp) {
                    runWithPeerConnection(pco, promise, livePc -> {
                        WritableMap params = Arguments.createMap();
                        WritableMap sdpInfo = Arguments.createMap();

                        sdpInfo.putString("sdp", sdp.description);
                        sdpInfo.putString("type", sdp.type.canonicalForm());

                        params.putArray("transceiversInfo", getTransceiversInfo(livePc));
                        params.putMap("sdpInfo", sdpInfo);

                        WritableArray newTransceivers = Arguments.createArray();
                        for (RtpTransceiver transceiver : livePc.getTransceivers()) {
                            if (!receiversIds.contains(transceiver.getReceiver().id())) {
                                WritableMap newTransceiver = Arguments.createMap();
                                newTransceiver.putInt("transceiverOrder", pco.getNextTransceiverId());
                                newTransceiver.putMap(
                                        "transceiver", SerializeUtils.serializeTransceiver(id, transceiver));
                                newTransceivers.pushMap(newTransceiver);
                            }
                        }

                        params.putArray("newTransceivers", newTransceivers);

                        promise.resolve(params);
                    });
                }

                @Override
                public void onSetFailure(String s) {}

                @Override
                public void onSetSuccess() {}
            };

            peerConnection.createOffer(observer, constraintsForOptions(options));
        });
    }

    @ReactMethod
    public void peerConnectionCreateAnswer(int id, ReadableMap options, Promise promise) {
        ThreadUtils.runOnExecutor(() -> {
            PeerConnectionObserver pco = mPeerConnectionObservers.get(id);
            PeerConnection peerConnection = pco == null ? null : pco.getPeerConnection();

            if (peerConnection == null) {
                Log.d(TAG, "peerConnectionCreateAnswer() peerConnection is null");
                promise.reject(new Exception("PeerConnection not found"));
                return;
            }

            final SdpObserver observer = new SdpObserver() {
                @Override
                public void onCreateFailure(String s) {
                    ThreadUtils.runOnExecutor(() -> { promise.reject("E_OPERATION_ERROR", s); });
                }

                @Override
                public void onCreateSuccess(SessionDescription sdp) {
                    runWithPeerConnection(pco, promise, livePc -> {
                        WritableMap params = Arguments.createMap();
                        WritableMap sdpInfo = Arguments.createMap();

                        sdpInfo.putString("sdp", sdp.description);
                        sdpInfo.putString("type", sdp.type.canonicalForm());

                        params.putArray("transceiversInfo", getTransceiversInfo(livePc));
                        params.putMap("sdpInfo", sdpInfo);

                        promise.resolve(params);
                    });
                }

                @Override
                public void onSetFailure(String s) {}

                @Override
                public void onSetSuccess() {}
            };

            peerConnection.createAnswer(observer, constraintsForOptions(options));
        });
    }

    @ReactMethod
    public void peerConnectionSetLocalDescription(int pcId, ReadableMap desc, Promise promise) {
        ThreadUtils.runOnExecutor(() -> {
            PeerConnectionObserver pco = mPeerConnectionObservers.get(pcId);
            PeerConnection peerConnection = pco == null ? null : pco.getPeerConnection();
            if (peerConnection == null) {
                Log.d(TAG, "peerConnectionSetLocalDescription() peerConnection is null");
                promise.reject(new Exception("PeerConnection not found"));
                return;
            }

            final SdpObserver observer = new SdpObserver() {
                @Override
                public void onCreateSuccess(SessionDescription sdp) {}

                @Override
                public void onSetSuccess() {
                    runWithPeerConnection(pco, promise, livePc -> {
                        WritableMap newSdpMap = Arguments.createMap();
                        WritableMap params = Arguments.createMap();

                        SessionDescription newSdp = livePc.getLocalDescription();
                        // Can happen when doing a rollback.
                        if (newSdp != null) {
                            newSdpMap.putString("type", newSdp.type.canonicalForm());
                            newSdpMap.putString("sdp", newSdp.description);
                        }

                        params.putMap("sdpInfo", newSdpMap);
                        params.putArray("transceiversInfo", getTransceiversInfo(livePc));

                        promise.resolve(params);
                    });
                }

                @Override
                public void onCreateFailure(String s) {}

                @Override
                public void onSetFailure(String s) {
                    ThreadUtils.runOnExecutor(() -> { promise.reject("E_OPERATION_ERROR", s); });
                }
            };

            if (desc != null) {
                SessionDescription sdp = new SessionDescription(
                        SessionDescription.Type.fromCanonicalForm(Objects.requireNonNull(desc.getString("type"))),
                        desc.getString("sdp"));

                peerConnection.setLocalDescription(observer, sdp);
            } else {
                peerConnection.setLocalDescription(observer);
            }
        });
    }

    @ReactMethod
    public void peerConnectionSetRemoteDescription(int id, ReadableMap desc, Promise promise) {
        ThreadUtils.runOnExecutor(() -> {
            PeerConnectionObserver pco = mPeerConnectionObservers.get(id);
            PeerConnection peerConnection = pco == null ? null : pco.getPeerConnection();

            if (peerConnection == null) {
                Log.d(TAG, "peerConnectionSetRemoteDescription() peerConnection is null");
                promise.reject(new Exception("PeerConnection not found"));
                return;
            }

            SessionDescription sdp = new SessionDescription(
                    SessionDescription.Type.fromCanonicalForm(desc.getString("type")), desc.getString("sdp"));

            List<String> receiversIds = new ArrayList<>();
            for (RtpTransceiver transceiver : peerConnection.getTransceivers()) {
                receiversIds.add(transceiver.getReceiver().id());
            }

            final SdpObserver observer = new SdpObserver() {
                @Override
                public void onCreateSuccess(final SessionDescription sdp) {}

                @Override
                public void onSetSuccess() {
                    runWithPeerConnection(pco, promise, livePc -> {
                        WritableMap newSdpMap = Arguments.createMap();
                        WritableMap params = Arguments.createMap();

                        SessionDescription newSdp = livePc.getRemoteDescription();
                        // Be defensive for the rollback cases.
                        if (newSdp != null) {
                            newSdpMap.putString("type", newSdp.type.canonicalForm());
                            newSdpMap.putString("sdp", newSdp.description);
                        }

                        params.putArray("transceiversInfo", getTransceiversInfo(livePc));
                        params.putMap("sdpInfo", newSdpMap);

                        WritableArray newTransceivers = Arguments.createArray();
                        for (RtpTransceiver transceiver : livePc.getTransceivers()) {
                            if (!receiversIds.contains(transceiver.getReceiver().id())) {
                                WritableMap newTransceiver = Arguments.createMap();
                                newTransceiver.putInt("transceiverOrder", pco.getNextTransceiverId());
                                newTransceiver.putMap(
                                        "transceiver", SerializeUtils.serializeTransceiver(id, transceiver));
                                newTransceivers.pushMap(newTransceiver);
                            }
                        }

                        params.putArray("newTransceivers", newTransceivers);

                        promise.resolve(params);
                    });
                }

                @Override
                public void onCreateFailure(String s) {}

                @Override
                public void onSetFailure(String s) {
                    ThreadUtils.runOnExecutor(() -> { promise.reject("E_OPERATION_ERROR", s); });
                }
            };

            peerConnection.setRemoteDescription(observer, sdp);
        });
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    public WritableMap receiverGetCapabilities(String kind) {
        try {
            return (WritableMap) ThreadUtils
                    .submitToExecutor((Callable<Object>) () -> {
                        MediaStreamTrack.MediaType mediaType;
                        if (kind.equals("audio")) {
                            mediaType = MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO;
                        } else if (kind.equals("video")) {
                            mediaType = MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO;
                        } else {
                            return Arguments.createMap();
                        }

                        RtpCapabilities capabilities =
                                factoryRegistry.getOrCreateDefault().factory.getRtpReceiverCapabilities(mediaType);
                        return SerializeUtils.serializeRtpCapabilities(capabilities);
                    })
                    .get();
        } catch (ExecutionException | InterruptedException e) {
            Log.d(TAG, "receiverGetCapabilities() " + e.getMessage());
            return null;
        }
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    public WritableMap senderGetCapabilities(String kind) {
        try {
            return (WritableMap) ThreadUtils
                    .submitToExecutor((Callable<Object>) () -> {
                        MediaStreamTrack.MediaType mediaType;
                        if (kind.equals("audio")) {
                            mediaType = MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO;
                        } else if (kind.equals("video")) {
                            mediaType = MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO;
                        } else {
                            return Arguments.createMap();
                        }

                        RtpCapabilities capabilities =
                                factoryRegistry.getOrCreateDefault().factory.getRtpSenderCapabilities(mediaType);
                        return SerializeUtils.serializeRtpCapabilities(capabilities);
                    })
                    .get();
        } catch (ExecutionException | InterruptedException e) {
            Log.d(TAG, "senderGetCapabilities() " + e.getMessage());
            return null;
        }
    }

    @ReactMethod
    public void receiverGetStats(int pcId, String receiverId, Promise promise) {
        ThreadUtils.runOnExecutor(() -> {
            PeerConnectionObserver pco = mPeerConnectionObservers.get(pcId);
            if (pco == null || pco.getPeerConnection() == null) {
                Log.d(TAG, "receiverGetStats() peerConnection is null");
                promise.resolve(StringUtils.statsToJSON(new RTCStatsReport(0, new HashMap<>())));
            } else {
                pco.receiverGetStats(receiverId, promise);
            }
        });
    }

    @ReactMethod
    public void senderGetStats(int pcId, String senderId, Promise promise) {
        ThreadUtils.runOnExecutor(() -> {
            PeerConnectionObserver pco = mPeerConnectionObservers.get(pcId);
            if (pco == null || pco.getPeerConnection() == null) {
                Log.d(TAG, "senderGetStats() peerConnection is null");
                promise.resolve(StringUtils.statsToJSON(new RTCStatsReport(0, new HashMap<>())));
            } else {
                pco.senderGetStats(senderId, promise);
            }
        });
    }

    @ReactMethod
    public void peerConnectionAddICECandidate(int pcId, ReadableMap candidateMap, Promise promise) {
        ThreadUtils.runOnExecutor(() -> {
            final PeerConnectionObserver pco = mPeerConnectionObservers.get(pcId);
            PeerConnection peerConnection = pco == null ? null : pco.getPeerConnection();
            if (peerConnection == null) {
                Log.d(TAG, "peerConnectionAddICECandidate() peerConnection is null");
                promise.reject(new Exception("PeerConnection not found"));
                return;
            }

            if (!candidateMap.hasKey("sdpMid") && !candidateMap.hasKey("sdpMLineIndex")) {
                promise.reject("E_TYPE_ERROR", "Invalid argument");
                return;
            }

            IceCandidate candidate = new IceCandidate(candidateMap.hasKey("sdpMid") && !candidateMap.isNull("sdpMid")
                            ? candidateMap.getString("sdpMid")
                            : "",
                    candidateMap.hasKey("sdpMLineIndex") && !candidateMap.isNull("sdpMLineIndex")
                            ? candidateMap.getInt("sdpMLineIndex")
                            : 0,
                    candidateMap.getString("candidate"));

            peerConnection.addIceCandidate(candidate, new AddIceObserver() {
                @Override
                public void onAddSuccess() {
                    runWithPeerConnection(pco, promise, livePc -> {
                        WritableMap newSdpMap = Arguments.createMap();
                        SessionDescription newSdp = livePc.getRemoteDescription();
                        newSdpMap.putString("type", newSdp.type.canonicalForm());
                        newSdpMap.putString("sdp", newSdp.description);
                        promise.resolve(newSdpMap);
                    });
                }

                @Override
                public void onAddFailure(String s) {
                    ThreadUtils.runOnExecutor(() -> { promise.reject("E_OPERATION_ERROR", s); });
                }
            });
        });
    }

    @ReactMethod
    public void peerConnectionGetStats(int peerConnectionId, Promise promise) {
        ThreadUtils.runOnExecutor(() -> {
            PeerConnectionObserver pco = mPeerConnectionObservers.get(peerConnectionId);
            if (pco == null || pco.getPeerConnection() == null) {
                Log.d(TAG, "peerConnectionGetStats() peerConnection is null");
                promise.resolve(StringUtils.statsToJSON(new RTCStatsReport(0, new HashMap<>())));
            } else {
                pco.getStats(promise);
            }
        });
    }

    @ReactMethod
    public void peerConnectionClose(int id) {
        ThreadUtils.runOnExecutor(() -> {
            PeerConnectionObserver pco = mPeerConnectionObservers.get(id);
            if (pco == null || pco.getPeerConnection() == null) {
                Log.d(TAG, "peerConnectionClose() peerConnection is null");
                return;
            }
            pco.close();
        });
    }

    @ReactMethod
    public void peerConnectionDispose(int id) {
        ThreadUtils.runOnExecutor(() -> disposePeerConnection(id));
    }

    private void disposePeerConnection(int id) {
        PeerConnectionObserver pco = mPeerConnectionObservers.get(id);
        try {
            if (pco == null) {
                Log.d(TAG, "peerConnectionDispose() peerConnection observer is null");
            } else {
                pco.dispose();
            }
        } finally {
            mPeerConnectionObservers.remove(id);
            factoryRegistry.unbindPeerConnection(id);
        }
    }

    @ReactMethod
    public void peerConnectionRestartIce(int pcId) {
        ThreadUtils.runOnExecutor(() -> {
            PeerConnection peerConnection = getPeerConnection(pcId);
            if (peerConnection == null) {
                Log.w(TAG, "peerConnectionRestartIce() peerConnection is null");
                return;
            }

            peerConnection.restartIce();
        });
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    public WritableMap createDataChannel(int peerConnectionId, String label, ReadableMap config) {
        if (AUDIO_ONLY) {
            Log.w(TAG, notSupportedMessage("createDataChannel()"));
            return null;
        }
        try {
            return (WritableMap) ThreadUtils
                    .submitToExecutor((Callable<Object>) () -> {
                        PeerConnectionObserver pco = mPeerConnectionObservers.get(peerConnectionId);
                        if (pco == null || pco.getPeerConnection() == null) {
                            Log.d(TAG, "createDataChannel() peerConnection is null");
                            return null;
                        } else {
                            return pco.createDataChannel(label, config);
                        }
                    })
                    .get();
        } catch (ExecutionException | InterruptedException e) {
            return null;
        }
    }

    @ReactMethod
    public void dataChannelClose(int peerConnectionId, String reactTag) {
        if (AUDIO_ONLY) {
            Log.w(TAG, notSupportedMessage("dataChannelClose()"));
            return;
        }
        ThreadUtils.runOnExecutor(() -> {
            // Forward to PeerConnectionObserver which deals with DataChannels
            // because DataChannel is owned by PeerConnection.
            PeerConnectionObserver pco = mPeerConnectionObservers.get(peerConnectionId);
            if (pco == null || pco.getPeerConnection() == null) {
                Log.d(TAG, "dataChannelClose() peerConnection is null");
                return;
            }

            pco.dataChannelClose(reactTag);
        });
    }

    @ReactMethod
    public void dataChannelDispose(int peerConnectionId, String reactTag) {
        if (AUDIO_ONLY) {
            Log.w(TAG, notSupportedMessage("dataChannelDispose()"));
            return;
        }
        ThreadUtils.runOnExecutor(() -> {
            PeerConnectionObserver pco = mPeerConnectionObservers.get(peerConnectionId);
            if (pco == null || pco.getPeerConnection() == null) {
                Log.d(TAG, "dataChannelDispose() peerConnection is null");
                return;
            }

            pco.dataChannelDispose(reactTag);
        });
    }

    @ReactMethod
    public void dataChannelSend(int peerConnectionId, String reactTag, String data, String type) {
        if (AUDIO_ONLY) {
            Log.w(TAG, notSupportedMessage("dataChannelSend()"));
            return;
        }
        ThreadUtils.runOnExecutor(() -> {
            // Forward to PeerConnectionObserver which deals with DataChannels
            // because DataChannel is owned by PeerConnection.
            PeerConnectionObserver pco = mPeerConnectionObservers.get(peerConnectionId);
            if (pco == null || pco.getPeerConnection() == null) {
                Log.d(TAG, "dataChannelSend() peerConnection is null");
                return;
            }

            pco.dataChannelSend(reactTag, data, type);
        });
    }

    /**
     * The E2EE key and attach operations below are blocking-synchronous on purpose. An async attach
     * would leave a window where a sender exists before its transform is installed, which is a
     * plaintext window. Only the observational calls use promises.
     */
    private WritableMap submitEncryptionCall(Callable<WritableMap> callable) {
        if (AUDIO_ONLY) {
            // Same {error} result shape the bridge uses for failures; JS throws it.
            WritableMap result = Arguments.createMap();
            result.putString("error", NOT_SUPPORTED_ERROR + ": " + notSupportedMessage("End-to-end encryption"));
            return result;
        }
        try {
            return ThreadUtils.submitToExecutor(callable).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } catch (ExecutionException e) {
            e.printStackTrace();
            throw new RuntimeException(e);
        }
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    public boolean encryptionManagerIsSupported() {
        return !AUDIO_ONLY && encryptionManagerBridge.isSupported();
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    public WritableMap encryptionManagerCreate(ReadableMap options) {
        return submitEncryptionCall(() -> encryptionManagerBridge.create(options));
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    public WritableMap encryptionManagerDispose(ReadableMap options) {
        return submitEncryptionCall(() -> encryptionManagerBridge.dispose(options));
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    public WritableMap encryptionManagerSetKey(ReadableMap options) {
        return submitEncryptionCall(() -> encryptionManagerBridge.setKey(options));
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    public WritableMap encryptionManagerSetSharedKey(ReadableMap options) {
        return submitEncryptionCall(() -> encryptionManagerBridge.setSharedKey(options));
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    public WritableMap encryptionManagerRemoveKey(ReadableMap options) {
        return submitEncryptionCall(() -> encryptionManagerBridge.removeKey(options));
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    public WritableMap encryptionManagerRemoveAllKeys(ReadableMap options) {
        return submitEncryptionCall(() -> encryptionManagerBridge.removeAllKeys(options));
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    public WritableMap encryptionManagerRemoveSharedKey(ReadableMap options) {
        return submitEncryptionCall(() -> encryptionManagerBridge.removeSharedKey(options));
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    public WritableMap encryptionManagerEncrypt(ReadableMap options) {
        return submitEncryptionCall(() -> encryptionManagerBridge.encrypt(options));
    }

    @ReactMethod(isBlockingSynchronousMethod = true)
    public WritableMap encryptionManagerDecrypt(ReadableMap options) {
        return submitEncryptionCall(() -> encryptionManagerBridge.decrypt(options));
    }

    @ReactMethod
    public void encryptionManagerEnablePerformanceReporting(String handle, boolean enabled, Promise promise) {
        if (AUDIO_ONLY) {
            promise.reject(NOT_SUPPORTED_ERROR, notSupportedMessage("End-to-end encryption"));
            return;
        }
        ThreadUtils.runOnExecutor(() -> {
            try {
                encryptionManagerBridge.enablePerformanceReporting(handle, enabled);
                promise.resolve(null);
            } catch (RuntimeException e) {
                promise.reject("encryptionManagerEnablePerformanceReportingFailed", e.getMessage(), e);
            }
        });
    }

    @ReactMethod
    public void encryptionManagerRequestKeyState(String handle, Promise promise) {
        if (AUDIO_ONLY) {
            promise.reject(NOT_SUPPORTED_ERROR, notSupportedMessage("End-to-end encryption"));
            return;
        }
        ThreadUtils.runOnExecutor(() -> {
            try {
                encryptionManagerBridge.requestKeyState(handle);
                promise.resolve(null);
            } catch (RuntimeException e) {
                promise.reject("encryptionManagerRequestKeyStateFailed", e.getMessage(), e);
            }
        });
    }

    @ReactMethod
    public void addListener(String eventName) {
        // Keep: Required for RN built in Event Emitter Calls.
    }

    @ReactMethod
    public void removeListeners(Integer count) {
        // Keep: Required for RN built in Event Emitter Calls.
    }
}
