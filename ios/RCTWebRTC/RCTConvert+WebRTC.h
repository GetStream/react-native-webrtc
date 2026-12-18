#import <React/RCTConvert.h>
#import "WebRTCImports.h"

@interface RCTConvert (WebRTC)

+ (RTCIceCandidate *)RTCIceCandidate:(id)json;
+ (RTCSessionDescription *)RTCSessionDescription:(id)json;
+ (RTCIceServer *)RTCIceServer:(id)json;
#if !STREAM_AUDIO_ONLY
+ (RTCDataChannelConfiguration *)RTCDataChannelConfiguration:(id)json;
#endif
+ (RTCConfiguration *)RTCConfiguration:(id)json;

@end
