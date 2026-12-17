// WebRTCModule.h first: it brings in WebRTCImports.h, which settles STREAM_AUDIO_ONLY.
#import "WebRTCModule.h"
#if !STREAM_AUDIO_ONLY
#import "CaptureController.h"
#import "VideoEffectProcessor.h"
#endif

@interface WebRTCModule (RTCMediaStream)

#if !STREAM_AUDIO_ONLY
@property(nonatomic, strong) VideoEffectProcessor *videoEffectProcessor;

- (RTCVideoTrack *)createVideoTrackWithCaptureController:
    (CaptureController * (^)(RTCVideoSource *))captureControllerCreator;
#endif
- (NSArray *)createMediaStream:(NSArray<RTCMediaStreamTrack *> *)tracks;

#if !STREAM_AUDIO_ONLY
- (void)addLocalVideoTrackDimensionDetection:(RTCVideoTrack *)videoTrack;
- (void)removeLocalVideoTrackDimensionDetection:(RTCVideoTrack *)videoTrack;
#endif

- (RTCMediaStreamTrack *)trackForId:(nonnull NSString *)trackId pcId:(nonnull NSNumber *)pcId;

- (void)mediaStreamTrackRelease:(nonnull NSString *)trackID;
- (void)mediaStreamRelease:(nonnull NSString *)streamID;
@end
