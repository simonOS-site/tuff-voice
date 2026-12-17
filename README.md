# Tuff Voice

Cross-platform proximity voice companion for Tuff SMP Season 1. Java players keep Simple Voice Chat; Bedrock players use a browser microphone client paired to their Minecraft identity.

> **Status: unverified prototype.** The Pages site is published. The Worker gateway deployment has not been independently verified, and the Paper plugin has not yet passed a confirmed build or an end-to-end test on MineKeep. Do not install it on the live SMP yet.

## Components

- `web/` — Cloudflare Pages website and browser voice client.
- `gateway/` — Cloudflare Worker + SQLite Durable Object WebSocket relay.
- `paper-plugin/` — Paper plugin using the Simple Voice Chat API.
- `protocol/` — packet framing notes.
- `docs/` — build, deployment and test instructions.

## Architecture

1. Java players continue using the Simple Voice Chat mod.
2. A Bedrock player runs `/voice` and receives a one-use six-digit code.
3. The Bedrock player opens the browser page and grants microphone permission.
4. The Paper plugin registers an `AudioSender` and a `PlayerAudioListener` for that player.
5. The Cloudflare Worker relays Opus frames over authenticated WSS.
6. Simple Voice Chat applies its normal proximity and world filtering to the browser player's audio.

The website is hosted at [tuff-voice.pages.dev](https://tuff-voice.pages.dev). The configured gateway hostname is `tuff-voice-gateway.salesian.workers.dev`; deployment and secret configuration still need verification. The Pages site does not relay audio; the Worker and Durable Object do.

## Build target

- Paper 26.3
- Java 25
- Simple Voice Chat API 2.6.27

The GitHub Actions workflow `.github/workflows/paper-build.yml` builds the plugin and publishes a JAR artifact when the workflow runs.

## Secrets

The gateway uses the Cloudflare Worker secret `SERVER_SECRET`. The matching value belongs only in the Paper plugin's private `plugins/TuffVoice/config.yml`. Never commit it, put it in browser JavaScript, or post it in Discord.

## Privacy and safety

- Voice audio is relayed live and is not intentionally stored.
- Pairing codes expire after five minutes and are consumed once.
- Browser microphone access requires explicit browser permission.
- The browser client has mute and disconnect controls.
- The Paper plugin removes the audio sender when the browser disconnects or the pairing expires.
- Proximity filtering is delegated to Simple Voice Chat on the server.

## Current remaining work

- [ ] Confirm the Paper plugin builds successfully.
- [ ] Verify the gateway health endpoint from an external client.
- [ ] Configure the private gateway secret in MineKeep.
- [ ] Test Java-to-Bedrock and Bedrock-to-Java audio with two test accounts.
- [ ] Test mute, disconnect, reconnect, distance boundaries and world changes.
- [ ] Only then consider installing it on the live SMP.
