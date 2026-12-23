# Audio-only build

Status: **design**. This describes what the audio-only build is called, how an app or a library tells which build it runs on, and what the audio-only build refuses. The iOS, Android and JS changes are built against it.

## Why

Voice agents built with `@stream-io/stream-agents-react-native` need only audio. The audio-only WebRTC build is about 60–70% smaller than the full one. iOS goes from 12.9 MB to 4.2 MB, and Android from 13.4 MB to 5.2 MB per ABI.

## Two packages, one source

| | Full | Audio-only |
|---|---|---|
| npm package | `@stream-io/react-native-webrtc` | `@stream-io/react-native-webrtc-audio-only` |
| Version | the same for both, released together from the same commit | |
| CocoaPods pod | `stream-react-native-webrtc` | `stream-react-native-webrtc` (same name, so the two can never both be linked) |
| iOS binary | `WebRTC.xcframework.zip` from GetStream/stream-video-swift-webrtc | `StreamWebRTCAudioOnly.xcframework.zip` from the same release |
| iOS module | `WebRTC` | `StreamWebRTCAudioOnly` |
| Android artifact | `io.getstream:stream-video-webrtc-android` | `io.getstream:stream-video-webrtc-android-audioonly` |
| Android API | `org.webrtc.*` | `org.webrtc.*`: the same Java API, with video stubbed in JNI |

Both packages are published from this repository. Only `package.json`'s `name`, and a marker that the build scripts read, tell them apart. The marker is `"streamWebRTC": { "audioOnly": true }` in `package.json`.

- The podspec reads the marker to pick the binary, its SHA-256 and `STREAM_AUDIO_ONLY=1`.
- `android/build.gradle` reads it to pick the artifact and the `includeModule` filters.

### Both linked

An app that has Stream Video and also adds the audio-only package ends up linking both. The build has to fail early, with a message that says what to do: keep the full one.

- **iOS:** React Native's autolinking silently keeps the first of two pods with the same name. So each package's podspec records itself during `pod install`, and the second one fails with the message.
- **Android:** each package's `android/build.gradle` looks for a linked Gradle project of the other one and fails with the same message.

Only linking counts. A package that is merely installed, such as one hoisted to the root `node_modules` of a monorepo for another app, doesn't stop the build. So one app of a monorepo can use the full package and another the audio-only one.

A library that works with either, such as the agents SDK, lists both as optional peers and uses whichever is installed. An app with Stream Video keeps only the full one.

## iOS: the binary

Checked by unpacking `StreamWebRTCAudioOnly.xcframework.zip` from the stream-video-swift-webrtc `156.0.10` release. SHA-256 `fd1dcbdde06009c722e563c987269898bcba4cb0ee69c09939e6ca4b0a7f6acc`, 15,311,832 bytes. The `ios-arm64` binary is 4,189,672 bytes, against 12,963,288 for the full `WebRTC.xcframework` of the same release.

- `framework module StreamWebRTCAudioOnly`, umbrella header `StreamWebRTCAudioOnly.h`, install name `@rpath/StreamWebRTCAudioOnly.framework/StreamWebRTCAudioOnly`.
- Slices: `ios-arm64`, `ios-arm64_x86_64-simulator`, `ios-arm64_x86_64-maccatalyst` and, since `156.0.10`, `macos-arm64_x86_64`. There is no tvOS slice. The audio-only package supports iOS only.
- 54 public headers. `RTCPeerConnectionFactory` keeps `init`, `initWithAudioDevice:` and `initWithAudioDeviceModuleType:…`, `audioSourceWithConstraints:`, `audioTrackWith…`, `mediaStreamWithStreamId:` and `peerConnectionWith…`. All the `video*` factory methods are gone.

Of the 31 `<WebRTC/…>` headers this package imports, these 14 are **not** in the audio-only binary:

`WebRTC.h` (the umbrella), `RTCCVPixelBuffer.h`, `RTCCameraVideoCapturer.h`, `RTCDataChannel.h`, `RTCDataChannelConfiguration.h`, `RTCMTLNSVideoView.h`, `RTCVideoCapturer.h`, `RTCVideoCodecInfo.h`, `RTCVideoFrame.h`, `RTCVideoFrameBuffer.h`, `RTCVideoRenderer.h`, `RTCVideoRenderingView.h`, `RTCVideoSource.h`, `RTCVideoTrack.h`.

The frame-cryptor (E2EE) and logger classes are gone too. About 36 files under `ios/` use one of the removed classes, and 30 import `<WebRTC/…>` directly.

### The import pattern

Nothing in `ios/` names the module directly.

- **Objective-C** imports one header of this package's own, `ios/RCTWebRTC/WebRTCImports.h`:

  ```objc
  #if STREAM_AUDIO_ONLY
  #import <StreamWebRTCAudioOnly/StreamWebRTCAudioOnly.h>
  #else
  #import <WebRTC/WebRTC.h>
  #endif
  ```

  Every `#import <WebRTC/RTCxxx.h>` becomes `#import "WebRTCImports.h"`. The podspec sets `STREAM_AUDIO_ONLY` in `GCC_PREPROCESSOR_DEFINITIONS` for both packages, to `1` or `0`. That define reaches only this pod. For other pods and the app, `WebRTCImports.h` sets it by looking for `StreamWebRTCAudioOnlyVariant.h`, a header only the audio-only package ships.
- **Swift** files use:

  ```swift
  #if STREAM_AUDIO_ONLY
  import StreamWebRTCAudioOnly
  #else
  import WebRTC
  #endif
  ```

  The podspec sets `STREAM_AUDIO_ONLY` in `SWIFT_ACTIVE_COMPILATION_CONDITIONS` for the audio-only package.
- **Don't detect the package from the frameworks**, with `canImport` or `__has_include`. Both packages share a build folder, so after switching from one to the other the old framework can still be there.
- **Code that uses removed classes** sits inside `#if !STREAM_AUDIO_ONLY`. These are the video track adapter, the view managers, the capturers, screen share, data channels, encryption and video effects. Whole files are left out with the podspec's `exclude_files` where that is cleaner.
- Code that keeps a removed **type** in a signature keeps the method and returns the error below.

If the module is ever renamed, only `WebRTCImports.h`, the Swift imports and the podspec change.

## Android

The audio-only artifact keeps the whole `org.webrtc` Java API and stubs the video JNI, so the Kotlin and Java code compiles unchanged against either artifact. What differs is behaviour at runtime: video calls return `UNSUPPORTED_OPERATION` from native code. This package checks first and rejects with the error below, rather than letting a native error through. The `includeModule` filters in `android/build.gradle` (lines 35 and 42 today) name whichever artifact the marker picks.

## JS: telling which build is running

The native module exports two constants: `getConstants()` on iOS and Android, so they are read synchronously.

| Constant | Type | Value |
|---|---|---|
| `isAudioOnly` | `boolean` | `true` in the audio-only package |
| `webrtcVersion` | `string` | the WebRTC binary's version, such as `156.0.10` |

`src/index.ts` exports both as named exports, `isAudioOnly` and `webrtcVersion`. The agents SDK reads them for the SFU's `ClientDetails` (`webrtcVersion`) and to choose its path.

```ts
import { isAudioOnly, webrtcVersion } from '@stream-io/react-native-webrtc-audio-only';
```

Both packages export the same names, so code written for one compiles against the other. When the native module reports no constants, `isAudioOnly` is `false` and `webrtcVersion` is `''`. Both are read once, when the package loads (`src/AudioOnly.ts`).

## What the audio-only package refuses

Each refusal is a rejected promise or a thrown error, never a crash. It is always a `NotSupportedError`: a `DOMException`-shaped `Error` with `name === 'NotSupportedError'`, which matches what browsers throw for unsupported media. It is exported from `src/index.ts`.

| Call | In the audio-only package |
|---|---|
| `mediaDevices.getUserMedia({ video })` with `video` set | rejects. `{ audio }` alone works |
| `mediaDevices.getDisplayMedia()` | rejects |
| `pc.addTransceiver('video' \| videoTrack)`, `pc.addTrack(videoTrack)` | throws |
| `pc.createDataChannel()` | throws |
| `setRemoteDescription` with a video m-line | rejects, as the native parser does |
| `RTCView`, `RTCCameraPreviewView`, `ScreenCapturePickerView` | render nothing and log a warning once |
| `RTCEncryptionManager`, `CallFactory` video options | throw |

The JS layer refuses before it calls native code, because the audio-only native module leaves out the data-channel, encryption and view-manager methods entirely: calling one would fail with `undefined is not a function`. More precisely:

- `getUserMedia` rejects when `video` is truthy, before it asks for any permission.
- `addTrack` and `addTransceiver` throw for any kind other than `audio`.
- The three views never call `requireNativeComponent`, so nothing looks up a view manager that isn't there.
- `RTCEncryptionManager.isSupported()` returns `false`; `RTCEncryptionManager.create()`, its constructor and `encryptionManagerEvents.addEncryptionManagerEventListener()` throw.
- `CallFactory` has no video options today (only `bypassVoiceProcessing` and `stereoInputEnabled`), so nothing in it refuses yet. A video option added later must throw in the audio-only package.

These keep working unchanged: `RTCPeerConnection` (audio), `MediaStream`, `MediaStreamTrack` (audio), `RTCRtpSender`/`Receiver`/`Transceiver` (audio), `getStats`, `RTCAudioSession`, `AudioDeviceModule` (except as below), permissions and `registerGlobals`.

Two things don't work with the audio-only package yet:

- **Audio engine errors on iOS.** The audio-only binary has no `RTCCallbackLogger`, which they come from. `audioDeviceModuleEvents.addEngineErrorListener()` never fires, and `AudioDeviceModule.getRecentEngineErrors()` returns an empty list.
- **`@stream-io/noise-cancellation-react-native`.** It requires `@stream-io/react-native-webrtc` by name, as a peer dependency and as a Gradle project. An app that needs noise cancellation has to use the full package.

At start-up, `src/index.ts` must not register listeners for native modules the audio-only build doesn't have. `encryptionManagerEvents.setupListeners()` runs only when `!isAudioOnly`.

## Release

- Both packages are released from the same commit, with the same version.
- semantic-release publishes `@stream-io/react-native-webrtc` and creates the GitHub release as it does today. `@semantic-release/exec`, the last plugin, then runs `node tools/audio-only-package.mjs publish <channel>`, which sets the marker, renames the package, runs `npm publish --access public` with the same dist-tag, and restores `package.json`. Auth is npm Trusted Publishing, as for the full package, so `@stream-io/react-native-webrtc-audio-only` needs this repository's Release workflow set up as its trusted publisher on npmjs.com.
- Every release run, dry runs included, first packs the audio-only package (`verifyConditionsCmd`), so a broken variant stops the release before anything is published.
- Before anything is published, `node tools/audio-only-package.mjs verify` checks that the Android WebRTC artifact `android/build.gradle` pins for each package is on Stream's Maven repositories, and stops the release otherwise: neither package goes out while one of them can't build on Android.
- When semantic-release adds an existing release to another channel, such as a maintenance branch cut from a release tag, it runs `addChannel` instead of publishing: `@semantic-release/npm` moves the full package's dist-tag, and `@semantic-release/exec` runs `node tools/audio-only-package.mjs add-channel <version> <channel>`, which runs `npm dist-tag add` for the audio-only package with the same dist-tag.
- If the full package is published and the audio-only publish fails, fix the cause and run the Release workflow again with `audio_only_tag` set to the release tag, and `audio_only_channel` to its channel (empty for `latest`). It publishes only the audio-only package, with Trusted Publishing. Running it without the tag finds nothing to release.
- To see what would be published: `npm pack --dry-run` for the full package, `node tools/audio-only-package.mjs run -- npm pack --dry-run` for the audio-only one.
- Both packages use WebRTC `156.0.10`, on iOS and Android.
- CI builds the `examples/` app once per package: iOS and Android, for both. `tools/audio-only-package.mjs apply` turns the checkout into the audio-only package, and the example app then shows an audio loopback call (`examples/GumTestApp/AudioLoopback.js`) instead of the camera.

## Open

- The iOS asset and module name (`StreamWebRTCAudioOnly` from stream-video-swift-webrtc) are still to be confirmed as stable.
