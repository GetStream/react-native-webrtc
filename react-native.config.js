'use strict';

const macSwitch = '--use-react-native-macos';

if (process.argv.includes(macSwitch)) {
    process.argv = process.argv.filter(arg => arg !== macSwitch);
    process.argv.push('--config=metro.config.macos.js');
    module.exports = {
        reactNativePath: 'node_modules/react-native-macos'
    };
} else {
    module.exports = {
        dependency: {
            platforms: {
                // Must be present (even empty): RN's SwiftPM autolinking (react-native/scripts/spm/
                // expand-spm-dependencies.js) reads this file raw and skips a transitive dependency
                // (e.g. declared by Stream's libs in `swiftpmConfig.dependencies`) without `platforms.ios`.
                ios: {},
                android: {
                    // No Fabric components. Skips the CLI's default `**/*.{js,ts}` scan of the whole package,
                    // which in this repo would also loop through the SwiftPM autolinking symlink of
                    // examples/GumTestApp-spm (tools/ios-spm-build.sh) back to the repo root.
                    componentDescriptors: []
                }
            }
        }
    };
}
