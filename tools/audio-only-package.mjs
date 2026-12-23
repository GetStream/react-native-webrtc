#!/usr/bin/env node

/**
 * Turns this package into @stream-io/react-native-webrtc-audio-only: renames it and sets the
 * `"streamWebRTC": { "audioOnly": true }` marker that the podspec and android/build.gradle read to
 * pick the audio-only WebRTC binaries. Both packages come from this one source; see
 * Documentation/AudioOnly.md.
 *
 *   node tools/audio-only-package.mjs apply
 *     Rewrites package.json in place. For CI builds of the audio-only variant.
 *
 *   node tools/audio-only-package.mjs run -- <command> [args...]
 *     Runs the command with the audio-only package.json, then restores package.json byte for byte,
 *     even when the command fails. `run -- npm pack --dry-run` shows what would be published.
 *
 *   node tools/audio-only-package.mjs verify
 *     Fails unless the Android WebRTC artifacts android/build.gradle names for both packages are on
 *     Stream's Maven repositories. Run before anything is published, so a release never ships a
 *     package whose Android build can't resolve its WebRTC.
 *
 *   node tools/audio-only-package.mjs publish [channel]
 *     `run -- npm publish` with the dist-tag @semantic-release/npm gives the full package for that
 *     release channel. semantic-release calls it through @semantic-release/exec right after it has
 *     published the full package, so both go out with the same version. Auth is the same as for the
 *     full package: npm Trusted Publishing (OIDC) in the Release workflow.
 *
 *   node tools/audio-only-package.mjs add-channel <version> [channel]
 *     `npm dist-tag add` for the audio-only package, with the dist-tag that channel maps to. When
 *     semantic-release adds an already released version to another channel, such as a maintenance
 *     branch cut from a release tag, it calls `addChannel` instead of `publish`; @semantic-release/npm
 *     then moves the full package's dist-tag, and @semantic-release/exec calls this for the
 *     audio-only one. The version is already on npm, so it is tagged, not published again.
 */

import { spawnSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import process from 'node:process';

const FULL_NAME = '@stream-io/react-native-webrtc';
const AUDIO_ONLY_NAME = '@stream-io/react-native-webrtc-audio-only';

// Maintenance branches, as .releaserc.json matches them: 1.x, 1.2.x, 1.x.x.
const MAINTENANCE_CHANNEL = /^\d+(\.(\d+|x))?\.x$/;

const packageJsonPath = path.resolve(import.meta.dirname, '..', 'package.json');
const buildGradlePath = path.resolve(import.meta.dirname, '..', 'android', 'build.gradle');

// The repositories android/build.gradle resolves the WebRTC artifact from.
const MAVEN_REPOSITORIES = [ 'https://stream-io-repo.com', 'https://snapshots.stream-io-repo.com' ];
const MAVEN_GROUP = 'io/getstream';

function toAudioOnly(original) {
    const pkg = JSON.parse(original);

    if (pkg.name !== FULL_NAME) {
        throw new Error(`Expected package.json to be ${FULL_NAME}, found ${pkg.name}.`);
    }

    // Rebuilt so that the name stays the first key and the marker follows the version.
    const { name: _name, version, description, keywords, streamWebRTC, ...rest } = pkg;

    const audioOnly = {
        name: AUDIO_ONLY_NAME,
        version,
        streamWebRTC: { ...streamWebRTC, audioOnly: true },
        ...rest,
        description: `${description} (audio only: no video, screen share, data channels or end-to-end encryption)`,
        keywords: [ ...(keywords ?? []), 'audio' ],
    };

    const indent = original.match(/^[ \t]+(?=")/m)?.[0] ?? '  ';

    return `${JSON.stringify(audioOnly, null, indent)}\n`;
}

/**
 * The dist-tag @semantic-release/npm publishes to for a release channel.
 */
function distTag(channel) {
    if (!channel) {
        return 'latest';
    }

    return MAINTENANCE_CHANNEL.test(channel) ? `release-${channel}` : channel;
}

function runAsAudioOnly(original, args) {
    let status = 1;

    try {
        fs.writeFileSync(packageJsonPath, toAudioOnly(original));
        console.info(`Running "${args.join(' ')}" as ${AUDIO_ONLY_NAME}.`);

        const result = spawnSync(args[0], args.slice(1), { stdio: 'inherit' });

        if (result.error) {
            throw result.error;
        }

        status = result.status ?? 1;
    } finally {
        fs.writeFileSync(packageJsonPath, original);
        console.info('package.json restored.');
    }

    return status;
}

/**
 * The WebRTC artifact and version android/build.gradle gives each package.
 */
function androidWebRTCArtifacts() {
    const gradle = fs.readFileSync(buildGradlePath, 'utf8');
    const value = name => {
        const found = gradle.match(new RegExp(`^def ${name} = '([^']+)'`, 'm'))?.[1];

        if (!found) {
            throw new Error(`android/build.gradle no longer defines ${name}.`);
        }

        return found;
    };

    return [
        { pkg: FULL_NAME, artifact: value('fullWebRTCArtifact'), version: value('fullWebRTCVersion') },
        { pkg: AUDIO_ONLY_NAME, artifact: value('audioOnlyWebRTCArtifact'), version: value('audioOnlyWebRTCVersion') }
    ];
}

async function isPublished({ artifact, version }) {
    for (const repository of MAVEN_REPOSITORIES) {
        const url = `${repository}/${MAVEN_GROUP}/${artifact}/${version}/${artifact}-${version}.pom`;
        const response = await fetch(url, { method: 'HEAD' }).catch(() => undefined);

        if (response?.ok) {
            return true;
        }
    }

    return false;
}

async function verifyAndroidArtifacts() {
    const missing = [];

    for (const each of androidWebRTCArtifacts()) {
        if (await isPublished(each)) {
            console.info(`${each.pkg}: io.getstream:${each.artifact}:${each.version} is published.`);
        } else {
            missing.push(each);
        }
    }

    for (const each of missing) {
        console.error(
            `${each.pkg}: io.getstream:${each.artifact}:${each.version} is not on ${MAVEN_REPOSITORIES.join(' or ')}, ` +
                'so its Android build would fail. Publish it, or pin a published version in android/build.gradle.'
        );
    }

    return missing.length === 0 ? 0 : 1;
}

const [ command, ...args ] = process.argv.slice(2);
const original = fs.readFileSync(packageJsonPath, 'utf8');

if (command === 'apply' && args.length === 0) {
    fs.writeFileSync(packageJsonPath, toAudioOnly(original));
    console.info(`package.json is now ${AUDIO_ONLY_NAME}.`);
} else if (command === 'run' && args[0] === '--' && args.length > 1) {
    process.exit(runAsAudioOnly(original, args.slice(1)));
} else if (command === 'verify' && args.length === 0) {
    process.exit(await verifyAndroidArtifacts());
} else if (command === 'publish' && args.length <= 1) {
    // A new scoped package is private unless published with --access public.
    process.exit(runAsAudioOnly(original, [ 'npm', 'publish', '--access', 'public', '--tag', distTag(args[0]) ]));
} else if (command === 'add-channel' && args.length >= 1 && args.length <= 2 && args[0]) {
    const [ version, channel ] = args;
    const tag = distTag(channel);
    console.info(`Tagging ${AUDIO_ONLY_NAME}@${version} as ${tag}.`);
    const result = spawnSync('npm', [ 'dist-tag', 'add', `${AUDIO_ONLY_NAME}@${version}`, tag ], { stdio: 'inherit' });
    if (result.error) {
        throw result.error;
    }
    process.exit(result.status ?? 1);
} else {
    console.error('Usage: node tools/audio-only-package.mjs apply');
    console.error('       node tools/audio-only-package.mjs run -- <command> [args...]');
    console.error('       node tools/audio-only-package.mjs verify');
    console.error('       node tools/audio-only-package.mjs publish [channel]');
    console.error('       node tools/audio-only-package.mjs add-channel <version> [channel]');
    process.exit(2);
}
