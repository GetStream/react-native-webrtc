import { NativeModules } from 'react-native';

const { WebRTCModule } = NativeModules;

type NativeConstants = {
    isAudioOnly?: boolean;
    webrtcVersion?: string;
};

/**
 * Reads the native module's constants synchronously. Both architectures serve them from
 * `getConstants()`; the legacy bridge also copies them onto the module object.
 */
function readNativeConstants(): NativeConstants {
    return WebRTCModule?.getConstants?.() ?? WebRTCModule ?? {};
}

const constants = readNativeConstants();

/**
 * `true` in `@stream-io/react-native-webrtc-audio-only`, whose WebRTC binary has no video, screen
 * share, data channels or end-to-end encryption. See Documentation/AudioOnly.md.
 */
export const isAudioOnly: boolean = constants.isAudioOnly === true;

/**
 * The version of the WebRTC binary this package was built against, such as `156.0.10`. Empty when the
 * native module does not report one.
 */
export const webrtcVersion: string = typeof constants.webrtcVersion === 'string' ? constants.webrtcVersion : '';

/**
 * A `DOMException`-shaped error for features the running build does not support, matching what
 * browsers throw for unsupported media. The audio-only package throws or rejects with it for video,
 * screen share, data channels and end-to-end encryption.
 */
export class NotSupportedError extends Error {
    /** `DOMException.NOT_SUPPORTED_ERR`. */
    readonly code = 9;

    constructor(message: string) {
        super(message);
        this.name = 'NotSupportedError';

        // Keeps `instanceof` working where `Error` subclasses are transpiled to ES5.
        Object.setPrototypeOf(this, NotSupportedError.prototype);
    }
}

/**
 * Builds the error for a feature the audio-only package does not have.
 */
export function audioOnlyError(feature: string): NotSupportedError {
    return new NotSupportedError(
        `${feature} is not supported by @stream-io/react-native-webrtc-audio-only, which has no video, ` +
        'screen share, data channels or end-to-end encryption. Use @stream-io/react-native-webrtc instead.'
    );
}

/**
 * Throws a {@link NotSupportedError} for the given feature when running the audio-only package.
 */
export function assertNotAudioOnly(feature: string): void {
    if (isAudioOnly) {
        throw audioOnlyError(feature);
    }
}

/**
 * Stands in for a native view the audio-only package does not have: renders nothing and warns once.
 * Its props type is the one of the view it replaces, so the export keeps its type in both packages.
 */
export function unsupportedView<T>(name: string): T {
    let warned = false;

    function UnsupportedView(): null {
        if (!warned) {
            warned = true;
            console.warn(`${audioOnlyError(name).message} ${name} renders nothing.`);
        }

        return null;
    }

    UnsupportedView.displayName = name;

    return UnsupportedView as unknown as T;
}
