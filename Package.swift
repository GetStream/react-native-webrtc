// swift-tools-version: 6.0

import PackageDescription

// Swift Package Manager manifest, for apps that React Native 0.88+ builds with SwiftPM
// (`npx react-native spm`). CocoaPods builds use stream-react-native-webrtc.podspec and never read it.
//
// React Native links this package through `<app>/ios/build/generated/autolinking/libs/stream_react_native_webrtc`,
// so the relative paths below point at the app's prebuilt React Native and codegen packages.
// The manifest is not in `ios/` because the podspec's `ios/**/*.swift` glob would compile it; for the
// same reason the umbrella target lives in `spm/`.

let packageName = "stream_react_native_webrtc"

// Stream's WebRTC build (module `WebRTC`): the exact asset and SHA-256 the podspec downloads.
// When bumping: update both here and in stream-react-native-webrtc.podspec.
let webrtcVersion = "156.0.7"
let webrtcSHA256 = "76a2e7b2cb668cfd03acdb5b3f6cf69e7587665cd4d0f2214c0c0a1a28544d6b"
let webrtcURL =
  "https://github.com/GetStream/stream-video-swift-webrtc/releases/download/\(webrtcVersion)/WebRTC.xcframework.zip"

// SwiftPM cannot compile Swift and Objective-C in one target, so the sources are split:
//   RCTWebRTCSocket  - `SocketConnection` (plain Foundation), the only Objective-C class the Swift code uses;
//                      separate so the Swift target does not depend on the Objective-C target (a cycle).
//   RCTWebRTCSwift   - the Swift sources. The Objective-C target imports it with `@import RCTWebRTCSwift;`,
//                      the fallback after the CocoaPods `-Swift.h` imports.
//   RCTWebRTCObjC    - the Objective-C sources. Its public headers are flat, so dependents keep
//                      `#import "WebRTCModule.h"`-style imports.
//   stream_react_native_webrtc - re-exports all of the above plus `WebRTC`, so Swift code keeps
//                      `import stream_react_native_webrtc` as with CocoaPods.
let swiftSources = [
  "ScreenAudioCapture.swift",
  "Utils/AudioDeviceModule/AudioDeviceModule.swift",
  "Utils/AudioDeviceModule/AudioEngineLevelNodeAdapter.swift",
  "Utils/AudioDeviceModule/RTCAudioDeviceModuleControlling.swift",
  "Utils/AudioDeviceModule/ScreenShare/AudioRingBuffer.swift",
  "Utils/AudioDeviceModule/ScreenShare/ScreenShareAudioConverter.swift",
  "Utils/AudioDeviceModule/ScreenShare/ScreenShareAudioMixer.swift",
  "Utils/PeerConnectionFactory/PeerConnectionFactoryProvider.swift",
  "Utils/PeerConnectionFactory/PeerConnectionFactoryRegistry.swift",
]

let package = Package(
  name: packageName,
  platforms: [.iOS("15.1")],
  products: [
    .library(name: packageName, targets: [packageName]),
  ],
  dependencies: [
    .package(name: "ReactNative", path: "../../../../xcframeworks"),
    .package(name: "React-GeneratedCode", path: "../../../ios"),
  ],
  targets: [
    .binaryTarget(name: "WebRTC", url: webrtcURL, checksum: webrtcSHA256),
    .target(
      name: "RCTWebRTCSocket",
      path: "ios/RCTWebRTCSocket",
      publicHeadersPath: "include"
    ),
    .target(
      name: "RCTWebRTCSwift",
      dependencies: ["RCTWebRTCSocket", "WebRTC"],
      path: "ios/RCTWebRTC",
      sources: swiftSources
    ),
    .target(
      name: "RCTWebRTCObjC",
      dependencies: [
        "RCTWebRTCSocket",
        "RCTWebRTCSwift",
        "WebRTC",
        .product(name: "ReactHeaders", package: "ReactNative"),
        .product(name: "ReactNativeHeaders", package: "ReactNative"),
        .product(name: "ReactNativeDependenciesHeaders", package: "ReactNative"),
        .product(name: "ReactAppHeaders", package: "React-GeneratedCode"),
      ],
      path: "ios/RCTWebRTC",
      exclude: swiftSources,
      publicHeadersPath: ".",
      cSettings: [.define("RCT_NEW_ARCH_ENABLED", to: "1")],
      cxxSettings: [
        .define("RCT_NEW_ARCH_ENABLED", to: "1"),
        // Fabric C++ has to match the NDEBUG state of the prebuilt React framework.
        .define("DEBUG", .when(configuration: .debug)),
        .define("NDEBUG", .when(configuration: .release)),
      ],
      linkerSettings: [
        .linkedLibrary("c"),
        .linkedLibrary("sqlite3"),
        .linkedLibrary("stdc++"),
        .linkedFramework("AudioToolbox"),
        .linkedFramework("AVFoundation"),
        .linkedFramework("CoreAudio"),
        .linkedFramework("CoreGraphics"),
        .linkedFramework("CoreVideo"),
        .linkedFramework("GLKit"),
        .linkedFramework("VideoToolbox"),
      ]
    ),
    .target(
      name: packageName,
      dependencies: ["RCTWebRTCObjC", "RCTWebRTCSwift", "WebRTC"],
      path: "spm/stream_react_native_webrtc"
    ),
  ],
  // The language mode CocoaPods compiles these sources with.
  swiftLanguageModes: [.v5],
  cxxLanguageStandard: .cxx20
)
