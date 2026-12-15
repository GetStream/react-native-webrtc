const path = require('path');
const pkg = require('../../package.json');

module.exports = {
  project: {
    ios: {
      // `tools/ios-spm-build.sh` sets GUMTESTAPP_SPM=1 to build a copy of this app with Swift Package Manager.
      automaticPodsInstallation: process.env.GUMTESTAPP_SPM !== '1',
    },
  },
  dependencies: {
    [pkg.name]: {
      root: path.join(__dirname, '../..'),
      platforms: {
        // Codegen script incorrectly fails without this
        // So we explicitly specify the platforms with empty object
        ios: {},
        android: {},
      },
    },
  },
};
