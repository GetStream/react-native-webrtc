import { HostComponent, requireNativeComponent } from 'react-native';

import { isAudioOnly, unsupportedView } from './AudioOnly';

// The audio-only package has no screen share picker view manager, so it must not look one up.
export default isAudioOnly ?
    unsupportedView<HostComponent<unknown>>('ScreenCapturePickerView') :
    requireNativeComponent('ScreenCapturePickerView');
