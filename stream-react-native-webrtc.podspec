require 'json'
require 'digest'
require 'fileutils'
require 'tmpdir'

package = JSON.parse(File.read(File.join(__dir__, 'package.json')))

# Full and audio-only builds come from this one podspec. `"streamWebRTC": { "audioOnly": true }`
# in package.json marks the audio-only package (@stream-io/react-native-webrtc-audio-only); see
# Documentation/AudioOnly.md.
audio_only = package.dig('streamWebRTC', 'audioOnly') == true

full_package_name       = '@stream-io/react-native-webrtc'
audio_only_package_name = '@stream-io/react-native-webrtc-audio-only'

# Both packages ship the same pod and native module, so an app can link only one. React Native's
# autolinking evaluates the podspec of every package it links, then silently keeps the first of two
# pods with the same name. So each podspec records itself for this `pod install`, and the second one
# fails, naming the one to keep. A package that is only installed, such as for another app of the same
# monorepo, isn't evaluated and doesn't count.
$stream_react_native_webrtc_linked ||= {}
$stream_react_native_webrtc_linked[package['name']] = __dir__
if $stream_react_native_webrtc_linked.key?(full_package_name) &&
   $stream_react_native_webrtc_linked.key?(audio_only_package_name)
  raise Pod::Informative, "[stream-react-native-webrtc] This app links both #{full_package_name} and " \
                          "#{audio_only_package_name}. They provide the same native module " \
                          "and cannot be linked together. Keep #{full_package_name} (it supports audio too) " \
                          "and remove #{audio_only_package_name} from your dependencies"
end

# WebRTC binary from https://github.com/GetStream/stream-video-swift-webrtc releases.
# CocoaPods trunk is read-only (permanently from 2026-12-02), so the `StreamWebRTC` pod can no longer be published there.
# The xcframework is vendored instead: same release asset the `StreamWebRTC` podspec in that
# repo points at. CocoaPods skips `prepare_command` for `:path` pods (how React Native
# autolinks this module), so the fetch happens here: the podspec is plain Ruby, evaluated
# on every `pod install`. The zip is cached per checksum; a stamp file skips re-extracting.
# When bumping: update both values of the variant. SHA-256 is of the release asset
# (`shasum -a 256 WebRTC.xcframework.zip`), not the SPM checksum in the release notes.
# Each variant has its own framework directory and stamp, so switching variants never reuses
# the other's binary.
if audio_only
  # Audio-only binary: module `StreamWebRTCAudioOnly`. It has a macOS slice but no tvOS one;
  # this package uses it on iOS only.
  webrtc_version   = '156.0.10'
  webrtc_sha256    = 'fd1dcbdde06009c722e563c987269898bcba4cb0ee69c09939e6ca4b0a7f6acc'
  webrtc_name      = 'StreamWebRTCAudioOnly.xcframework'
  webrtc_dir       = File.join(__dir__, 'third_party', 'stream-webrtc-audio-only')
  webrtc_stamp     = File.join(webrtc_dir, '.webrtc-version')
else
  webrtc_version   = '156.0.10'
  webrtc_sha256    = '4c0d37cd58c505439a1d6e34bcc8120b2ab42f91a8006d89ca5ee9c98c667dbb'
  webrtc_name      = 'WebRTC.xcframework'
  webrtc_dir       = File.join(__dir__, 'third_party')
  webrtc_stamp     = File.join(webrtc_dir, '.webrtc-version')
end

webrtc_url       = "https://github.com/GetStream/stream-video-swift-webrtc/releases/download/#{webrtc_version}/#{webrtc_name}.zip"
webrtc_framework = File.join(webrtc_dir, webrtc_name)

unless File.directory?(webrtc_framework) && File.exist?(webrtc_stamp) && File.read(webrtc_stamp).strip == webrtc_sha256
  # Zip cached per checksum outside node_modules, so clean installs and CI cache restores skip the download.
  cache_dir = File.join(ENV.fetch('XDG_CACHE_HOME', File.join(Dir.home, 'Library', 'Caches')), 'stream-react-native-webrtc')
  zip       = File.join(cache_dir, "#{webrtc_name}-#{webrtc_sha256}.zip")
  FileUtils.mkdir_p(cache_dir)

  unless File.exist?(zip) && Digest::SHA256.file(zip).hexdigest == webrtc_sha256
    Pod::UI.puts "[stream-react-native-webrtc] Downloading #{webrtc_name} #{webrtc_version}"
    partial = "#{zip}.#{Process.pid}.partial"
    begin
      raise "Failed to download #{webrtc_url}" unless system('curl', '-fsSL', '--retry', '3', '-o', partial, webrtc_url)

      actual = Digest::SHA256.file(partial).hexdigest
      raise "Checksum mismatch for #{webrtc_url}: expected #{webrtc_sha256}, got #{actual}" unless actual == webrtc_sha256

      FileUtils.mv(partial, zip)
    ensure
      FileUtils.rm_f(partial)
    end
  end

  FileUtils.mkdir_p(webrtc_dir)
  Dir.mktmpdir('stream-webrtc', webrtc_dir) do |tmp|
    raise "Failed to unzip #{zip}" unless system('unzip', '-q', '-o', zip, '-x', '__MACOSX/*', '-d', tmp)
    extracted = File.join(tmp, webrtc_name)
    raise "#{webrtc_url} did not contain #{webrtc_name}" unless File.directory?(extracted)

    # Swap in only after a complete extract, so an interrupted install never leaves a partial framework.
    FileUtils.rm_rf([webrtc_framework, webrtc_stamp])
    FileUtils.mv(extracted, webrtc_framework)
    File.write(webrtc_stamp, webrtc_sha256)
  end
end

# Files that serve only video, screen share, data channels or E2EE. None of them builds against the
# audio-only binary, so the audio-only package leaves them out, together with their bridged methods and
# view managers: JS checks `isAudioOnly` before reaching those. Video paths in the shared files reject
# with NotSupportedError instead.
audio_only_excluded_files = [
  'ios/RCTWebRTC/CaptureController.{h,m}',
  'ios/RCTWebRTC/CapturerEventsDelegate.h',
  'ios/RCTWebRTC/DataChannelWrapper.{h,m}',
  'ios/RCTWebRTC/InAppScreenCaptureController.{h,m}',
  'ios/RCTWebRTC/InAppScreenCapturer.{h,m}',
  'ios/RCTWebRTC/RTCCameraPreviewViewManager.{h,m}',
  'ios/RCTWebRTC/RTCMediaStreamTrack+React.{h,m}',
  'ios/RCTWebRTC/RTCVideoViewManager.{h,m}',
  'ios/RCTWebRTC/ScreenAudioCapture.swift',
  'ios/RCTWebRTC/ScreenCaptureController.{h,m}',
  'ios/RCTWebRTC/ScreenCapturePickerViewManager.{h,m}',
  'ios/RCTWebRTC/ScreenCapturer.{h,m}',
  'ios/RCTWebRTC/SocketConnection.{h,m}',
  'ios/RCTWebRTC/TrackCapturerEventsEmitter.{h,m}',
  'ios/RCTWebRTC/VideoCaptureController.{h,m}',
  'ios/RCTWebRTC/WebRTCModule+RTCDataChannel.{h,m}',
  'ios/RCTWebRTC/WebRTCModule+RTCEncryption.m',
  'ios/RCTWebRTC/WebRTCModule+VideoTrackAdapter.{h,m}',
  'ios/RCTWebRTC/videoEffects/**/*'
]

Pod::Spec.new do |s|
  s.name                = 'stream-react-native-webrtc'
  s.version             = package['version']
  s.summary             = package['description']
  s.homepage            = 'https://github.com/GetStream/react-native-webrtc'
  s.license             = package['license']
  s.author              = 'https://github.com/GetStream/react-native-webrtc/graphs/contributors'
  s.source              = { :git => 'git@github.com:GetStream/react-native-webrtc.git', :tag => 'release #{s.version}' }
  s.requires_arc        = true

  # iOS only. The audio-only binary has no tvOS or macOS slices.
  s.platform            = :ios, '13.0'

  s.preserve_paths      = 'ios/**/*'
  s.source_files        = 'ios/**/*.{h,m,mm,swift}'
  s.libraries           = 'c', 'sqlite3', 'stdc++'
  s.framework           = 'AudioToolbox','AVFoundation', 'CoreAudio', 'CoreGraphics', 'CoreVideo', 'GLKit', 'VideoToolbox'
  s.swift_version       = '5.0'
  s.dependency          'React-Core'
  # Stream WebRTC (StreamWebRTC or StreamWebRTCAudioOnly), fetched above.
  s.vendored_frameworks = webrtc_framework.delete_prefix("#{__dir__}/")

  # Swift/Objective-C compatibility #https://blog.cocoapods.org/CocoaPods-1.5.0/
  xcconfig = {
    'DEFINES_MODULE' => 'YES',
    # Exported to JS as the `webrtcVersion` constant.
    # STREAM_AUDIO_ONLY is always set, so the code never has to guess the package from the frameworks
    # it can see.
    'GCC_PREPROCESSOR_DEFINITIONS' => "$(inherited) STREAM_WEBRTC_VERSION=\\\"#{webrtc_version}\\\" " \
                                      "STREAM_AUDIO_ONLY=#{audio_only ? 1 : 0}"
  }

  if audio_only
    # Video, screen share, data channels and E2EE are not in the audio-only binary.
    # Files that only serve those are left out; shared files guard them with `#if !STREAM_AUDIO_ONLY`.
    xcconfig['SWIFT_ACTIVE_COMPILATION_CONDITIONS'] = '$(inherited) STREAM_AUDIO_ONLY'
    s.exclude_files = audio_only_excluded_files
  else
    # The header that marks the audio-only package. See WebRTCImports.h.
    s.exclude_files = 'ios/RCTWebRTC/AudioOnly/**/*'
  end

  s.pod_target_xcconfig = xcconfig
end
