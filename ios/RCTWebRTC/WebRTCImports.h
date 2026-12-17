// The one place that names the WebRTC module. The full package vendors `WebRTC`; the audio-only
// package vendors `StreamWebRTCAudioOnly`, and its podspec sets STREAM_AUDIO_ONLY=1.
// See Documentation/AudioOnly.md.
#if STREAM_AUDIO_ONLY
#import <StreamWebRTCAudioOnly/StreamWebRTCAudioOnly.h>
#else
#import <WebRTC/WebRTC.h>
#endif
