// The one place that names the WebRTC module. The full package vendors `WebRTC`; the audio-only
// package vendors `StreamWebRTCAudioOnly`, and its podspec sets STREAM_AUDIO_ONLY=1.
// See Documentation/AudioOnly.md.
//
// The podspec's define reaches only this pod's own targets. Other pods and the app that import
// these headers detect the audio-only module instead, and get STREAM_AUDIO_ONLY from here so the
// guards in the public headers match the binary.
#if !defined(STREAM_AUDIO_ONLY) && __has_include(<StreamWebRTCAudioOnly/StreamWebRTCAudioOnly.h>)
#define STREAM_AUDIO_ONLY 1
#endif

#if STREAM_AUDIO_ONLY
#import <StreamWebRTCAudioOnly/StreamWebRTCAudioOnly.h>
#else
#import <WebRTC/WebRTC.h>
#endif
