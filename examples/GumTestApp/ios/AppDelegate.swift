//
//  AppDelegate.swift
//  GumTestApp
//
//  Created by Oliver Lazoroski on 22.7.25.
//  Mirrors the RN 0.88 community template (AppDelegate + SceneDelegate).
//

import React
import React_RCTAppDelegate
import ReactAppDependencyProvider
import UIKit
import stream_react_native_webrtc

@main
class AppDelegate: UIResponder, UIApplicationDelegate {
  func application(
    _ application: UIApplication,
    didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
  ) -> Bool {
    true
  }
}

class SceneDelegate: RCTDefaultReactNativeFactoryDelegate, UIWindowSceneDelegate {
  var window: UIWindow?
  var reactNativeFactory: RCTReactNativeFactory?

  func scene(
    _ scene: UIScene,
    willConnectTo session: UISceneSession,
    options connectionOptions: UIScene.ConnectionOptions
  ) {
    guard let windowScene = scene as? UIWindowScene else {
      return
    }

    dependencyProvider = RCTAppDependencyProvider()
    reactNativeFactory = RCTReactNativeFactory(delegate: self)
    window = UIWindow(windowScene: windowScene)

    #if DEBUG
    let devMenuConfiguration = RCTDevMenuConfiguration(
      devMenuEnabled: true,
      shakeGestureEnabled: true,
      keyboardShortcutsEnabled: true
    )
    reactNativeFactory?.devMenuConfiguration = devMenuConfiguration
    #endif

    reactNativeFactory?.startReactNative(
      withModuleName: "GumTestApp",
      in: window,
      connectionOptions: connectionOptions
    )
  }

  func scene(_ scene: UIScene, openURLContexts URLContexts: Set<UIOpenURLContext>) {
    RCTLinkingManager.scene(scene, openURLContexts: URLContexts)
  }

  func scene(_ scene: UIScene, continue userActivity: NSUserActivity) {
    RCTLinkingManager.scene(scene, continue: userActivity)
  }

  override func bundleURL() -> URL? {
    #if DEBUG
    RCTBundleURLProvider.sharedSettings().jsBundleURL(forBundleRoot: "index")
    #else
    Bundle.main.url(forResource: "main", withExtension: "jsbundle")
    #endif
  }
}

// Never called. It only has to compile: Stream's downstream libs `import stream_react_native_webrtc` and use
// these Swift, Objective-C and WebRTC types, so CI catches a broken module surface (CocoaPods and SwiftPM builds).
private func compileCheckStreamReactNativeWebRTCModuleSurface(_ webRTCModule: WebRTCModule) {
  _ = WebRTCModuleOptions.sharedInstance()
  _ = AudioDeviceModule.self
  _ = ScreenAudioCapture.self
  _ = PeerConnectionFactoryRegistry.self
  _ = ProcessorProvider.self
  _ = RTCVideoViewManager.self
  _ = RTCPeerConnectionFactory.self
  // WebRTCModule members typed with its Swift classes (under SwiftPM, spm/.../WebRTCModule+SwiftTypes.swift).
  let audioDeviceModule: AudioDeviceModule? = webRTCModule.audioDeviceModule
  let currentAudioDeviceModule: AudioDeviceModule? = webRTCModule.currentAudioDeviceModuleOrNil()
  let factoryRegistry: PeerConnectionFactoryRegistry? = webRTCModule.factoryRegistry
  _ = (audioDeviceModule, currentAudioDeviceModule, factoryRegistry)
}
