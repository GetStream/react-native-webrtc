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
 *   node tools/audio-only-package.mjs publish [channel]
 *     `run -- npm publish` with the dist-tag @semantic-release/npm gives the full package for that
 *     release channel. semantic-release calls it through @semantic-release/exec right after it has
 *     published the full package, so both go out with the same version. Auth is the same as for the
 *     full package: npm Trusted Publishing (OIDC) in the Release workflow.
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

const [ command, ...args ] = process.argv.slice(2);
const original = fs.readFileSync(packageJsonPath, 'utf8');

if (command === 'apply' && args.length === 0) {
    fs.writeFileSync(packageJsonPath, toAudioOnly(original));
    console.info(`package.json is now ${AUDIO_ONLY_NAME}.`);
} else if (command === 'run' && args[0] === '--' && args.length > 1) {
    process.exit(runAsAudioOnly(original, args.slice(1)));
} else if (command === 'publish' && args.length <= 1) {
    // A new scoped package is private unless published with --access public.
    process.exit(runAsAudioOnly(original, [ 'npm', 'publish', '--access', 'public', '--tag', distTag(args[0]) ]));
} else {
    console.error('Usage: node tools/audio-only-package.mjs apply');
    console.error('       node tools/audio-only-package.mjs run -- <command> [args...]');
    console.error('       node tools/audio-only-package.mjs publish [channel]');
    process.exit(2);
}
