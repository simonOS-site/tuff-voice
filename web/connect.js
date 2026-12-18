const GATEWAY = "wss://tuff-voice-gateway.salesian.workers.dev";
const codeInput = document.querySelector("#pairCode");
const connectButton = document.querySelector("#connect");
const muteButton = document.querySelector("#mute");
const disconnectButton = document.querySelector("#disconnect");
const statusNode = document.querySelector("#status");

let socket = null;
let stream = null;
let context = null;
let encoder = null;
let processor = null;
let silentGain = null;
let muted = false;
let timestamp = 0;
let pendingSamples = [];
let nextPlaybackTime = 0;
const decoders = new Map();

function status(message) { statusNode.textContent = message; }

function sendMicStatus(value) {
  if (socket && socket.readyState === WebSocket.OPEN) {
    socket.send(JSON.stringify({ type: "mic-status", status: value }));
  }
}

function setConnected(connected) {
  connectButton.disabled = connected;
  muteButton.disabled = !connected;
  disconnectButton.disabled = !connected;
}

function uuidFromBytes(bytes) {
  const hex = Array.from(bytes, b => b.toString(16).padStart(2, "0")).join("");
  return hex.slice(0,8)+"-"+hex.slice(8,12)+"-"+hex.slice(12,16)+"-"+hex.slice(16,20)+"-"+hex.slice(20);
}

async function start() {
  if (!("AudioEncoder" in window) || !("AudioDecoder" in window)) {
    status("This browser does not support WebCodecs audio. Try a current Chrome or Edge browser.");
    return;
  }
  const code = codeInput.value.trim();
  if (!(code === "32342" || /^\d{6}$/.test(code))) {
    status("Enter the six-digit code from Minecraft.");
    return;
  }
  connectButton.disabled = true;
  muted = false;
  muteButton.textContent = "Mute mic";
  status("Connecting to Tuff Voice…");

  try {
    const support = await AudioEncoder.isConfigSupported({
      codec: "opus", sampleRate: 48000, numberOfChannels: 1, bitrate: 24000
    });
    if (!support.supported) throw new Error("This browser cannot encode Opus audio.");

    socket = new WebSocket(GATEWAY + "/connect?code=" + encodeURIComponent(code));
    socket.binaryType = "arraybuffer";
    socket.onopen = async () => {
      try {
        stream = await navigator.mediaDevices.getUserMedia({ audio: { channelCount: 1, echoCancellation: true, noiseSuppression: true }, video: false });
        context = new AudioContext({ sampleRate: 48000 });
        encoder = new AudioEncoder({
          output: chunk => {
            if (!socket || socket.readyState !== WebSocket.OPEN || muted) return;
            // Never build an audio backlog: stale voice is worse than a dropped frame.
            if (socket.bufferedAmount > 96 * 1024) return;
            const data = new Uint8Array(chunk.byteLength);
            chunk.copyTo(data);
            socket.send(data);
          },
          error: error => status("Audio encoder error: " + error.message)
        });
        encoder.configure({ codec: "opus", sampleRate: 48000, numberOfChannels: 1, bitrate: 24000 });
        const source = context.createMediaStreamSource(stream);
        // 1024 samples is about 21 ms at 48 kHz; 4096 added ~85 ms per capture callback.
        processor = context.createScriptProcessor(1024, 1, 1);
        silentGain = context.createGain();
        silentGain.gain.value = 0;
        source.connect(processor);
        processor.connect(silentGain);
        silentGain.connect(context.destination);
        processor.onaudioprocess = event => {
          if (muted || !encoder || encoder.state !== "configured") return;
          const input = event.inputBuffer.getChannelData(0);
          for (let i = 0; i < input.length; i++) pendingSamples.push(input[i]);
          while (pendingSamples.length >= 960) {
            const frame = new Float32Array(pendingSamples.splice(0, 960));
            const audioData = new AudioData({
              format: "f32", sampleRate: 48000, numberOfFrames: 960,
              numberOfChannels: 1, timestamp, data: frame
            });
            timestamp += 20000;
            encoder.encode(audioData);
            audioData.close();
          }
        };
        setConnected(true);
        sendMicStatus("live");
        status("Connected. Your microphone is live. Use Mute mic whenever you need.");
      } catch (error) {
        status("Microphone setup failed: " + error.message);
        disconnect();
      }
    };
    socket.onmessage = event => {
      if (typeof event.data === "string") {
        const message = JSON.parse(event.data);
        if (message.type === "ready") status("Pairing accepted. Starting microphone…");
        return;
      }
      playFrame(new Uint8Array(event.data));
    };
    socket.onerror = () => status("Voice connection error. Check the code and try again.");
    socket.onclose = event => {
      if (event.code !== 1000) status("Voice connection closed. Run /voice again for a new code.");
      cleanupMedia();
      setConnected(false);
    };
  } catch (error) {
    status(error.message);
    connectButton.disabled = false;
  }
}

function playFrame(frame) {
  if (frame.length < 17 || !context) return;
  const speaker = uuidFromBytes(frame.slice(0, 16));
  let state = decoders.get(speaker);
  if (!state) {
    const decoder = new AudioDecoder({
      output: audioData => {
        const buffer = context.createBuffer(audioData.numberOfChannels, audioData.numberOfFrames, audioData.sampleRate);
        for (let c = 0; c < audioData.numberOfChannels; c++) {
          const channel = new Float32Array(audioData.numberOfFrames);
          audioData.copyTo(channel, { planeIndex: c });
          buffer.copyToChannel(channel, c);
        }
        const source = context.createBufferSource();
        source.buffer = buffer;
        source.connect(context.destination);
        // Schedule packets in order with a tiny jitter cushion, never replay a stale backlog.
        const now = context.currentTime;
        if (nextPlaybackTime < now) nextPlaybackTime = now + 0.04;
        source.start(nextPlaybackTime);
        nextPlaybackTime += buffer.duration;
        audioData.close();
      },
      error: () => status("Incoming audio decode failed.")
    });
    decoder.configure({ codec: "opus", sampleRate: 48000, numberOfChannels: 1 });
    state = { decoder, timestamp: 0 };
    decoders.set(speaker, state);
  }
  const opus = frame.slice(16);
  state.decoder.decode(new EncodedAudioChunk({ type: "key", timestamp: state.timestamp, data: opus }));
  state.timestamp += 20000;
}

function cleanupMedia() {
  if (processor) { processor.disconnect(); processor = null; }
  if (silentGain) { silentGain.disconnect(); silentGain = null; }
  if (encoder) { try { encoder.close(); } catch {} encoder = null; }
  if (stream) { stream.getTracks().forEach(track => track.stop()); stream = null; }
  if (context) { context.close(); context = null; }
  for (const state of decoders.values()) { try { state.decoder.close(); } catch {} }
  decoders.clear();
  pendingSamples = [];
  nextPlaybackTime = 0;
  timestamp = 0;
}

function disconnect() {
  sendMicStatus("offline");
  if (socket && socket.readyState < WebSocket.CLOSING) socket.close(1000, "User disconnected");
  socket = null;
  cleanupMedia();
  setConnected(false);
  status("Disconnected.");
}

connectButton.addEventListener("click", start);
muteButton.addEventListener("click", () => {
  muted = !muted;
  if (muted) { pendingSamples = []; }
  sendMicStatus(muted ? "muted" : "live");
  muteButton.textContent = muted ? "Unmute mic" : "Mute mic";
  status(muted ? "Microphone muted." : "Microphone live.");
});
disconnectButton.addEventListener("click", disconnect);
window.addEventListener("pagehide", disconnect);
const initialCode = new URLSearchParams(location.search).get("code");
if (initialCode) codeInput.value = initialCode;
