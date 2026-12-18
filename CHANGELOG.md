## [156.0.2](https://github.com/GetStream/react-native-webrtc/compare/v156.0.1...v156.0.2) (2026-12-18)

### Bug Fixes

* **ios:** prevent ADM calls racing call factory dispose ([#95](https://github.com/GetStream/react-native-webrtc/issues/95)) ([914f26b](https://github.com/GetStream/react-native-webrtc/commit/914f26bf8c01a9b77da549754373a5f5d184deef))

## [156.0.1](https://github.com/GetStream/react-native-webrtc/compare/v156.0.0...v156.0.1) (2026-12-11)

### Bug Fixes

* **android:** open the camera again after another app takes it ([#82](https://github.com/GetStream/react-native-webrtc/issues/82)) ([a00b067](https://github.com/GetStream/react-native-webrtc/commit/a00b067e0bf99437077c5ab484e56f7472abe74a))
* **ios:** skip receiver/data-channel callbacks for a disposed peer connection ([#72](https://github.com/GetStream/react-native-webrtc/issues/72)) ([4c77647](https://github.com/GetStream/react-native-webrtc/commit/4c77647bec52b0f277204e2816d001350d58467f))

## [156.0.1](https://github.com/GetStream/react-native-webrtc/compare/v156.0.0...v156.0.1) (2026-12-11)

### Bug Fixes

* **android:** open the camera again after another app takes it ([#82](https://github.com/GetStream/react-native-webrtc/issues/82)) ([a00b067](https://github.com/GetStream/react-native-webrtc/commit/a00b067e0bf99437077c5ab484e56f7472abe74a))
* **ios:** skip receiver/data-channel callbacks for a disposed peer connection ([#72](https://github.com/GetStream/react-native-webrtc/issues/72)) ([4c77647](https://github.com/GetStream/react-native-webrtc/commit/4c77647bec52b0f277204e2816d001350d58467f))

## [156.0.0](https://github.com/GetStream/react-native-webrtc/compare/v145.4.3...v156.0.0) (2026-11-23)

### Features

* update WebRTC to M156 ([#77](https://github.com/GetStream/react-native-webrtc/issues/77)) ([15f051e](https://github.com/GetStream/react-native-webrtc/commit/15f051e1b6e3dbbcbe66b08e9f22cd2b2f10a1cc))

## [145.4.3](https://github.com/GetStream/react-native-webrtc/compare/v145.4.2...v145.4.3) (2026-11-18)

### Bug Fixes

* **android:** extended lifetime of network monitoring during the call ([#79](https://github.com/GetStream/react-native-webrtc/issues/79)) ([f65a10b](https://github.com/GetStream/react-native-webrtc/commit/f65a10b81033874c50d89d049eee4867eadbae32))
* stop camera preview starting camera session in case of active track ([#76](https://github.com/GetStream/react-native-webrtc/issues/76)) ([0c8b620](https://github.com/GetStream/react-native-webrtc/commit/0c8b62061ca954b2022f4fea447480af153d912d))

## [145.4.2](https://github.com/GetStream/react-native-webrtc/compare/v145.4.1...v145.4.2) (2026-11-04)

### Bug Fixes

* **ios:** sync engine hooks, recoverEngineIfNeeded and engine error events for a dead audio engine ([#75](https://github.com/GetStream/react-native-webrtc/issues/75)) ([c9dfe9f](https://github.com/GetStream/react-native-webrtc/commit/c9dfe9f2c477d751c9f8acd745cc0cd855839437))

## [145.4.1](https://github.com/GetStream/react-native-webrtc/compare/v145.4.0...v145.4.1) (2026-09-28)

### Bug Fixes

* **android:** E2EE review follow-ups ([#73](https://github.com/GetStream/react-native-webrtc/issues/73)) ([bb6a629](https://github.com/GetStream/react-native-webrtc/commit/bb6a6291aaea2f3ea7a1a6c3fcba71b2904bb081))

## [145.4.0](https://github.com/GetStream/react-native-webrtc/compare/v145.3.3...v145.4.0) (2026-09-28)

### Features

* add end-to-end encryption support ([#68](https://github.com/GetStream/react-native-webrtc/issues/68)) ([669ad14](https://github.com/GetStream/react-native-webrtc/commit/669ad1440f34ab71204db7b28058bc8a2e4b288c))

## [145.3.3](https://github.com/GetStream/react-native-webrtc/compare/v145.3.2...v145.3.3) (2026-09-23)

### Bug Fixes

* **android:** skip explicit Kotlin plugin when AGP registers the kotlin extension ([#67](https://github.com/GetStream/react-native-webrtc/issues/67)) ([5601e99](https://github.com/GetStream/react-native-webrtc/commit/5601e997445e2343fab6c761da57b68bbe5a34a9))
* fixed pc close/dispose race ([#70](https://github.com/GetStream/react-native-webrtc/issues/70)) ([36956b9](https://github.com/GetStream/react-native-webrtc/commit/36956b94eb4c6437a32959861b1ebb2eeafd1015))

## [145.3.1](https://github.com/GetStream/react-native-webrtc/compare/v145.3.0...v145.3.1) (2026-08-14)

### Bug Fixes

* reconfigure iOS audio after post-reset CallKit activation ([#60](https://github.com/GetStream/react-native-webrtc/issues/60)) ([22800b4](https://github.com/GetStream/react-native-webrtc/commit/22800b451d5814a089f4725ea2a26c624c031271))

## [145.3.0](https://github.com/GetStream/react-native-webrtc/compare/v145.2.0...v145.3.0) (2026-08-12)

### Features

* hi-fi audio ([#50](https://github.com/GetStream/react-native-webrtc/issues/50)) ([1be1f5b](https://github.com/GetStream/react-native-webrtc/commit/1be1f5be8a14acbccf38bd0772fb65235ead170a))

### Bug Fixes

* iOS boolean conversion never parsed false ([#59](https://github.com/GetStream/react-native-webrtc/issues/59)) ([a0dac58](https://github.com/GetStream/react-native-webrtc/commit/a0dac58ae3f090ea0084c06ceb4a07934e88e73d))

## [145.2.0](https://github.com/GetStream/react-native-webrtc/compare/v145.1.1...v145.2.0) (2026-08-04)

### Features

* added audio capture for ios broadcast screensharing mode ([#58](https://github.com/GetStream/react-native-webrtc/issues/58)) ([aa011d1](https://github.com/GetStream/react-native-webrtc/commit/aa011d11dc3c7d12ad6ee322ab8a97d6cd46621d))

## [145.1.1](https://github.com/GetStream/react-native-webrtc/compare/v145.1.0...v145.1.1) (2026-07-29)

### Bug Fixes

* rare crashes on iOS AVAudioEngine with webrtc 145.12.0 update ([c65cd0f](https://github.com/GetStream/react-native-webrtc/commit/c65cd0fae5882c92b9c9810986af1ab0c7f36deb))

## [145.1.0](https://github.com/GetStream/react-native-webrtc/compare/v145.0.0...v145.1.0) (2026-07-29)

### Features

* **ios:** ios audio setEngineAvailability support ([#53](https://github.com/GetStream/react-native-webrtc/issues/53)) ([7c971e1](https://github.com/GetStream/react-native-webrtc/commit/7c971e1faa527c8675cce75972c603ad30a27d47))

### Bug Fixes

* in stereo always disable the recordingAlwaysPreparedMode ([8972b28](https://github.com/GetStream/react-native-webrtc/commit/8972b28280c58d2cffdb623940adbe8735c46fa9))
