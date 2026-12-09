// Swift Package Manager only (CocoaPods never compiles spm/).
//
// WebRTCModule.h forward-declares the Swift classes it uses (`@class AudioDeviceModule;`). Under CocoaPods the pod
// is one module, so Swift sees these members. Under SwiftPM the classes live in the separate RCTWebRTCSwift target,
// whose module map Xcode does not pass to other packages, so the header cannot import them. The Swift importer then
// drops every WebRTCModule member typed with them. These accessors give Swift code the same API as under CocoaPods,
// sending the same Objective-C messages.

@objc private protocol WebRTCModuleSwiftTypedMembers {
  var audioDeviceModule: AudioDeviceModule! { get set }
  var factoryRegistry: PeerConnectionFactoryRegistry! { get set }
  func currentAudioDeviceModuleOrNil() -> AudioDeviceModule?
}

extension WebRTCModule {
  private var swiftTypedMembers: WebRTCModuleSwiftTypedMembers {
    unsafeBitCast(self, to: WebRTCModuleSwiftTypedMembers.self)
  }

  @nonobjc public var audioDeviceModule: AudioDeviceModule! {
    get { swiftTypedMembers.audioDeviceModule }
    set { swiftTypedMembers.audioDeviceModule = newValue }
  }

  @nonobjc public var factoryRegistry: PeerConnectionFactoryRegistry! {
    get { swiftTypedMembers.factoryRegistry }
    set { swiftTypedMembers.factoryRegistry = newValue }
  }

  @nonobjc public func currentAudioDeviceModuleOrNil() -> AudioDeviceModule? {
    swiftTypedMembers.currentAudioDeviceModuleOrNil()
  }
}
