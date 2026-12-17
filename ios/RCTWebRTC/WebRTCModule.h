#import <AVFoundation/AVFoundation.h>
#import <Foundation/Foundation.h>

#import <React/RCTBridgeModule.h>
#import <React/RCTConvert.h>
#import <React/RCTEventEmitter.h>

#import "WebRTCImports.h"

static NSString *const kEventPeerConnectionSignalingStateChanged = @"peerConnectionSignalingStateChanged";
static NSString *const kEventPeerConnectionStateChanged = @"peerConnectionStateChanged";
static NSString *const kEventPeerConnectionOnRenegotiationNeeded = @"peerConnectionOnRenegotiationNeeded";
static NSString *const kEventPeerConnectionIceConnectionChanged = @"peerConnectionIceConnectionChanged";
static NSString *const kEventPeerConnectionIceGatheringChanged = @"peerConnectionIceGatheringChanged";
static NSString *const kEventPeerConnectionGotICECandidate = @"peerConnectionGotICECandidate";
static NSString *const kEventPeerConnectionDidOpenDataChannel = @"peerConnectionDidOpenDataChannel";
static NSString *const kEventDataChannelDidChangeBufferedAmount = @"dataChannelDidChangeBufferedAmount";
static NSString *const kEventDataChannelStateChanged = @"dataChannelStateChanged";
static NSString *const kEventDataChannelReceiveMessage = @"dataChannelReceiveMessage";
static NSString *const kEventMediaStreamTrackMuteChanged = @"mediaStreamTrackMuteChanged";
static NSString *const kEventVideoTrackDimensionChanged = @"videoTrackDimensionChanged";
static NSString *const kEventMediaStreamTrackEnded = @"mediaStreamTrackEnded";
static NSString *const kEventPeerConnectionOnRemoveTrack = @"peerConnectionOnRemoveTrack";
static NSString *const kEventPeerConnectionOnTrack = @"peerConnectionOnTrack";
static NSString *const kEventAudioDeviceModuleSpeechActivity = @"audioDeviceModuleSpeechActivity";
static NSString *const kEventAudioDeviceModuleEngineCreated = @"audioDeviceModuleEngineCreated";
static NSString *const kEventAudioDeviceModuleEngineWillEnable = @"audioDeviceModuleEngineWillEnable";
static NSString *const kEventAudioDeviceModuleEngineWillStart = @"audioDeviceModuleEngineWillStart";
static NSString *const kEventAudioDeviceModuleEngineDidStop = @"audioDeviceModuleEngineDidStop";
static NSString *const kEventAudioDeviceModuleEngineDidDisable = @"audioDeviceModuleEngineDidDisable";
static NSString *const kEventAudioDeviceModuleEngineWillRelease = @"audioDeviceModuleEngineWillRelease";
static NSString *const kEventAudioDeviceModuleDevicesUpdated = @"audioDeviceModuleDevicesUpdated";
static NSString *const kEventAudioDeviceModuleAudioProcessingStateUpdated =
    @"audioDeviceModuleAudioProcessingStateUpdated";
static NSString *const kEventAudioDeviceModuleEngineError = @"audioDeviceModuleEngineError";
static NSString *const kEventEncryptionManagerEvent = @"encryptionManagerEvent";

// Rejection code for the calls the audio-only build refuses. JS surfaces it as an error whose
// `name` is `NotSupportedError`. See Documentation/AudioOnly.md.
static NSString *const kNotSupportedError = @"NotSupportedError";

@class AudioDeviceModule;
@class CaptureController;
@class PeerConnectionFactoryRegistry;

@protocol RTCCameraPreviewControl;

@interface WebRTCModule : RCTEventEmitter<RCTBridgeModule>

@property(nonatomic, strong) dispatch_queue_t workerQueue;

@property(nonatomic, strong) PeerConnectionFactoryRegistry *factoryRegistry;
@property(nonatomic, strong) RTCPeerConnectionFactory *peerConnectionFactory;
#if !STREAM_AUDIO_ONLY
@property(nonatomic, strong) id<RTCVideoDecoderFactory> decoderFactory;
@property(nonatomic, strong) id<RTCVideoEncoderFactory> encoderFactory;
#endif
@property(nonatomic, strong) AudioDeviceModule *audioDeviceModule;

@property(nonatomic, strong) NSMutableDictionary<NSNumber *, RTCPeerConnection *> *peerConnections;
@property(nonatomic, strong) NSMutableDictionary<NSString *, RTCMediaStream *> *localStreams;
@property(nonatomic, strong) NSMutableDictionary<NSString *, RTCMediaStreamTrack *> *localTracks;
#if !STREAM_AUDIO_ONLY
@property(nonatomic, strong)
    NSMutableDictionary<NSString *, RTC_OBJC_TYPE(RTCEncryptionManager) *> *encryptionManagers;

@property(nonatomic, weak) id<RTCCameraPreviewControl> activeCameraPreview;

- (nullable CaptureController *)claimCameraForTrackId:(NSString *)trackId
                              adoptingPreviewForSource:(RTCVideoSource *)source;

- (void)releaseCameraClaimForTrackId:(NSString *)trackId;

- (BOOL)registerCameraPreviewIfAllowed:(id<RTCCameraPreviewControl>)preview;

- (void)clearActiveCameraPreview:(id<RTCCameraPreviewControl>)preview;
#endif

- (RTCMediaStream *)streamForReactTag:(NSString *)reactTag;

- (nullable RTCMediaStreamTrack *)trackForId:(NSString *)trackId;

- (nullable AudioDeviceModule *)currentAudioDeviceModuleOrNil;

/// Copy of the recent ADM warning/error log lines (oldest first, at most 50). Thread-safe.
- (NSArray<NSDictionary *> *)recentEngineErrors;

@end
