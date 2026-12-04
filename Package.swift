// swift-tools-version: 6.0

import Foundation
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
// Version and SHA-256 come from `streamWebRTC` in package.json, which the podspec reads too; bump them there.
func streamWebRTCConfig() -> (version: String, sha256: String) {
  let packageJSON = URL(fileURLWithPath: Context.packageDirectory).appendingPathComponent("package.json")
  guard let data = FileManager.default.contents(atPath: packageJSON.path),
    let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
    let config = json["streamWebRTC"] as? [String: Any],
    let version = config["version"] as? String,
    let sha256 = config["sha256"] as? String
  else {
    fatalError("\(packageJSON.path) must define streamWebRTC.version and streamWebRTC.sha256")
  }
  return (version, sha256)
}

let webrtc = streamWebRTCConfig()
let webrtcURL =
  "https://github.com/GetStream/stream-video-swift-webrtc/releases/download/\(webrtc.version)/WebRTC.xcframework.zip"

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
    .binaryTarget(name: "WebRTC", url: webrtcURL, checksum: webrtc.sha256),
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
