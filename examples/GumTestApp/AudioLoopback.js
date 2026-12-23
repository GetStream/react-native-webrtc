/**
 * Audio-only loopback call: the microphone goes out of one RTCPeerConnection and comes back through
 * a second one in the same app, so the call needs no server. The app shows this screen when it runs
 * on @stream-io/react-native-webrtc-audio-only (see tools/audio-only-package.mjs).
 *
 * "Check refusals" calls what the audio-only package does not support and logs the error each one
 * gives, which should be a NotSupportedError.
 *
 * @format
 */
import React, {useEffect, useRef, useState} from 'react';
import {
  Button,
  SafeAreaView,
  ScrollView,
  StatusBar,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import {
  isAudioOnly,
  mediaDevices,
  RTCEncryptionManager,
  RTCPeerConnection,
  webrtcVersion,
} from '@stream-io/react-native-webrtc';

const log = message => console.log(`GumTestApp ${message}`);

// Sends the first peer connection's ICE candidates to the second one.
const forwardCandidates = (from, to) => {
  from.addEventListener('icecandidate', ({candidate}) => {
    if (candidate) {
      to.addIceCandidate(candidate).catch(e => log(`addIceCandidate failed: ${e}`));
    }
  });
};

const readAudioStats = async (sender, receiver) => {
  let bytesSent = 0;
  let bytesReceived = 0;
  let audioLevel;
  (await sender.getStats()).forEach(report => {
    if (report.type === 'outbound-rtp' && report.kind === 'audio') {
      bytesSent += report.bytesSent ?? 0;
    }
  });
  (await receiver.getStats()).forEach(report => {
    if (report.type === 'inbound-rtp' && report.kind === 'audio') {
      bytesReceived += report.bytesReceived ?? 0;
      audioLevel = report.audioLevel;
    }
  });
  return {bytesSent, bytesReceived, audioLevel};
};

// Each call should fail with a NotSupportedError in the audio-only package.
const refusals = [
  ['getUserMedia with video', () => mediaDevices.getUserMedia({audio: true, video: true})],
  ['getDisplayMedia', () => mediaDevices.getDisplayMedia()],
  [
    'addTransceiver video',
    () => {
      const pc = new RTCPeerConnection();
      try {
        pc.addTransceiver('video');
      } finally {
        pc.close();
      }
    },
  ],
  [
    'createDataChannel',
    () => {
      const pc = new RTCPeerConnection();
      try {
        pc.createDataChannel('chat');
      } finally {
        pc.close();
      }
    },
  ],
  ['RTCEncryptionManager.create', () => RTCEncryptionManager.create('me')],
];

const checkRefusals = async () => {
  const results = [];
  for (const [what, call] of refusals) {
    let result;
    try {
      await call();
      result = 'did not fail';
    } catch (e) {
      result = `${e.name}: ${e.message}`;
    }
    log(`refusal ${what} -> ${result}`);
    results.push(`${what}: ${result.split(':')[0]}`);
  }
  return results;
};

const AudioLoopback = () => {
  const call = useRef(null);
  // The start in progress, from before the microphone is asked for until the call is set up.
  // Stop clears it, which cancels that start.
  const starting = useRef(null);
  const [state, setState] = useState('idle');
  const [stats, setStats] = useState(null);
  const [muted, setMuted] = useState(false);
  const [refusalResults, setRefusalResults] = useState([]);

  const stop = () => {
    starting.current = null;
    const current = call.current;
    call.current = null;
    if (current) {
      clearInterval(current.statsTimer);
      current.sender.close();
      current.receiver.close();
      current.stream.release();
    }
    setState('idle');
    setStats(null);
    setMuted(false);
    log('loopback stopped');
  };

  const start = async () => {
    // One call at a time, including one still waiting for the microphone.
    if (call.current || starting.current) {
      return;
    }
    const attempt = {};
    starting.current = attempt;
    let current = null;
    try {
      const stream = await mediaDevices.getUserMedia({audio: true});
      if (starting.current !== attempt) {
        // Stopped while the microphone was opening: let it go and set nothing up.
        stream.release();
        log('loopback start cancelled');
        return;
      }
      starting.current = null;
      const sender = new RTCPeerConnection();
      const receiver = new RTCPeerConnection();
      current = {stream, sender, receiver};
      call.current = current;

      forwardCandidates(sender, receiver);
      forwardCandidates(receiver, sender);
      receiver.addEventListener('connectionstatechange', () => {
        log(`loopback connectionState=${receiver.connectionState}`);
        // Closing fires one last event after stop() has reset the screen; ignore it.
        if (call.current === current) {
          setState(receiver.connectionState);
        }
      });
      receiver.addEventListener('track', ({track}) =>
        log(`loopback remote ${track.kind} track id=${track.id}`),
      );

      stream.getAudioTracks().forEach(track => sender.addTrack(track, stream));

      const offer = await sender.createOffer();
      await sender.setLocalDescription(offer);
      await receiver.setRemoteDescription(offer);
      const answer = await receiver.createAnswer();
      await receiver.setLocalDescription(answer);
      await sender.setRemoteDescription(answer);
      if (call.current !== current) {
        // Stopped while connecting: stop() has closed everything.
        return;
      }
      setState('connecting');

      current.statsTimer = setInterval(async () => {
        if (call.current !== current) {
          return;
        }
        const s = await readAudioStats(sender, receiver).catch(() => null);
        if (s && call.current === current) {
          log(`loopback bytesSent=${s.bytesSent} bytesReceived=${s.bytesReceived}`);
          setStats(s);
        }
      }, 1000);
    } catch (e) {
      const stopped = current
        ? call.current !== current
        : starting.current !== attempt;
      if (starting.current === attempt) {
        starting.current = null;
      }
      if (stopped) {
        return;
      }
      log(`loopback failed: ${e.name}: ${e.message}`);
      stop();
      setState(`failed: ${e.message}`);
    }
  };

  const toggleMute = () => {
    if (call.current) {
      const enabled = muted;
      call.current.stream.getAudioTracks().forEach(track => {
        track.enabled = enabled;
      });
      setMuted(!enabled);
    }
  };

  // Ends the call when the screen goes away.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => stop, []);

  return (
    <>
      <StatusBar barStyle="dark-content" />
      <SafeAreaView style={styles.body}>
        <ScrollView contentContainerStyle={styles.content}>
          <Text style={styles.title}>Audio loopback</Text>
          <Text>
            {isAudioOnly ? 'Audio-only package' : 'Full package'}, WebRTC{' '}
            {webrtcVersion || 'unknown'}
          </Text>
          <Text style={styles.line}>Call: {state}</Text>
          {stats && (
            <Text>
              Sent {stats.bytesSent} B, received {stats.bytesReceived} B
              {stats.audioLevel !== undefined
                ? `, level ${stats.audioLevel.toFixed(2)}`
                : ''}
            </Text>
          )}
          {refusalResults.map(line => (
            <Text key={line}>{line}</Text>
          ))}
        </ScrollView>
        <View style={styles.footer}>
          <Button title="Start" onPress={start} />
          <Button title={muted ? 'Unmute' : 'Mute'} onPress={toggleMute} />
          <Button title="Stop" onPress={stop} />
          {isAudioOnly && (
            <Button
              title="Check refusals"
              onPress={async () => setRefusalResults(await checkRefusals())}
            />
          )}
        </View>
      </SafeAreaView>
    </>
  );
};

const styles = StyleSheet.create({
  body: {
    backgroundColor: '#fff',
    ...StyleSheet.absoluteFill,
  },
  content: {
    padding: 16,
  },
  title: {
    fontSize: 20,
    fontWeight: '600',
    marginBottom: 8,
  },
  line: {
    marginTop: 8,
  },
  footer: {
    backgroundColor: '#f8f8f8',
    position: 'absolute',
    bottom: 0,
    left: 0,
    right: 0,
  },
});

export default AudioLoopback;
