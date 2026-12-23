// The one place that names the WebRTC module. The full package vendors `WebRTC`; the audio-only
// package vendors `StreamWebRTCAudioOnly`, and its podspec sets STREAM_AUDIO_ONLY=1.
// See Documentation/AudioOnly.md.
//
// The podspec's define reaches only this pod's own targets. Other pods and the app that import
// these headers get STREAM_AUDIO_ONLY from here, so the guards in the public headers match the
// binary. They look for a header that only the audio-only package has, not for the WebRTC framework
// itself: after switching packages, the other one's framework can still be in the build folder.
#ifndef STREAM_AUDIO_ONLY
#if __has_include("StreamWebRTCAudioOnlyVariant.h")
#define STREAM_AUDIO_ONLY 1
#else
#define STREAM_AUDIO_ONLY 0
#endif
#endif

#if STREAM_AUDIO_ONLY
#import <StreamWebRTCAudioOnly/StreamWebRTCAudioOnly.h>
#else
#import <WebRTC/WebRTC.h>
#endif
