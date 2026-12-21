/**
 * Expo config plugin. The Android WebRTC artifact this package depends on
 * (io.getstream:stream-video-webrtc-android, or its -audioonly build) is on Stream's Maven repository,
 * not Maven Central.
 *
 * android/build.gradle adds that repository to every project when this library is configured. That
 * is too late when Gradle runs with --configure-on-demand, which `expo run:android` passes: the app
 * resolves its dependencies before this library is configured, and the build fails with
 * "Could not find io.getstream:stream-video-webrtc-android...".
 *
 * This plugin adds the repository to `android.extraMavenRepos` in android/gradle.properties. Expo
 * autolinking adds those repositories to every project from the settings script, before any project
 * is configured. Repositories already in the property are kept, so the entry the Stream Video React
 * Native SDK's plugin adds is not added twice.
 *
 * Usage, in app.json: "plugins": ["@stream-io/react-native-webrtc"], or
 * "@stream-io/react-native-webrtc-audio-only".
 */
const { WarningAggregator, withGradleProperties } = require('expo/config-plugins');

const EXTRA_MAVEN_REPOS_PROPERTY = 'android.extraMavenRepos';
const STREAM_MAVEN_REPO_URL = 'https://stream-io-repo.com';

const repoUrl = repo => (typeof repo === 'string' ? repo : repo?.url);

const parseRepos = value => {
    try {
        const parsed = JSON.parse(value);

        return Array.isArray(parsed) ? parsed : undefined;
    } catch {
        return undefined;
    }
};

/**
 * Adds Stream's Maven repository to `android.extraMavenRepos` in the gradle.properties items given,
 * unless it is listed already.
 */
const addStreamMavenRepo = properties => {
    const property = properties.find(item => item.type === 'property' && item.key === EXTRA_MAVEN_REPOS_PROPERTY);
    const streamRepo = { url: STREAM_MAVEN_REPO_URL };

    if (!property) {
        properties.push({ type: 'property', key: EXTRA_MAVEN_REPOS_PROPERTY, value: JSON.stringify([ streamRepo ]) });

        return properties;
    }

    const repos = parseRepos(property.value);

    if (!repos) {
        WarningAggregator.addWarningAndroid(
            EXTRA_MAVEN_REPOS_PROPERTY,
            `Could not parse ${EXTRA_MAVEN_REPOS_PROPERTY} in gradle.properties as a JSON array, ` +
                `replacing it with [{"url":"${STREAM_MAVEN_REPO_URL}"}].`
        );
        property.value = JSON.stringify([ streamRepo ]);

        return properties;
    }

    if (!repos.some(repo => repoUrl(repo) === STREAM_MAVEN_REPO_URL)) {
        property.value = JSON.stringify([ ...repos, streamRepo ]);
    }

    return properties;
};

const withStreamWebRTC = config =>
    withGradleProperties(config, modConfig => {
        modConfig.modResults = addStreamMavenRepo(modConfig.modResults);

        return modConfig;
    });

module.exports = withStreamWebRTC;
module.exports.addStreamMavenRepo = addStreamMavenRepo;
module.exports.STREAM_MAVEN_REPO_URL = STREAM_MAVEN_REPO_URL;
