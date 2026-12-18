#import "WebRTCImports.h"
#if !STREAM_AUDIO_ONLY
#import "DataChannelWrapper.h"
#endif
#import "WebRTCModule.h"

@interface RTCPeerConnection (React)

@property(nonatomic, strong) NSNumber *reactTag;
#if !STREAM_AUDIO_ONLY
@property(nonatomic, strong) NSMutableDictionary<NSString *, DataChannelWrapper *> *dataChannels;
#endif
@property(nonatomic, strong) NSMutableDictionary<NSString *, RTCMediaStream *> *remoteStreams;
@property(nonatomic, strong) NSMutableDictionary<NSString *, RTCMediaStreamTrack *> *remoteTracks;
@property(nonatomic, weak) id webRTCModule;

@end

@interface WebRTCModule (RTCPeerConnection)<RTCPeerConnectionDelegate>

+ (RTCCertificate *)getCertificate:(NSString *)certId;

- (void)peerConnectionClose:(nonnull NSNumber *)objectID;
- (void)peerConnectionDispose:(nonnull NSNumber *)objectID;

- (nullable RTCRtpSender *)getSenderByPeerConnectionId:(nonnull NSNumber *)peerConnectionId
                                             senderId:(nonnull NSString *)senderId;
- (nullable RTCRtpReceiver *)getReceiverByPeerConnectionId:(nonnull NSNumber *)peerConnectionId
                                               receiverId:(nonnull NSString *)receiverId;

@end
