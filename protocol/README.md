# Tuff Voice gateway protocol

This folder documents the planned bridge protocol. It is not yet a deployed service.

## Requirements

- WSS only.
- Server-issued, short-lived pairing tokens; one use per token.
- A player identity is a UUID verified by the Paper plugin, never a client-supplied username alone.
- Position updates include world key and server tick.
- Voice frames must be bounded in size and rate-limited.
- The gateway must reject frames from disconnected, muted, or unpaired sessions.
- Proximity is checked against authoritative Paper positions. Clients cannot choose their own location or recipients.

## Planned message envelope

Control messages are JSON:
- `hello`: gateway protocol version and authentication token.
- `paired`: verified UUID and display name.
- `presence`: server-authenticated world and position.
- `mute`: microphone state.
- `error`: stable error code and safe display message.

Audio frames use a versioned binary envelope. The exact framing and codec path must be finalized alongside the WebRTC gateway so that raw Opus frames are never incorrectly treated as WebRTC RTP.
