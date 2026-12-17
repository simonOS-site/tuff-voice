# Tuff Voice

Cross-platform proximity voice companion for Tuff SMP. The goal is to keep Simple Voice Chat for Java players and provide a browser client for Bedrock players, with a server-side bridge between them.

> **Status: foundation / development.** The website and project structure are initialized. Cross-platform audio is not yet production-ready and must not be advertised as working until the relay, authentication, and Paper/Simple Voice Chat bridge have been implemented and tested.

## Project layout

- `web/` — Cloudflare Pages static website.
- `paper-plugin/` — Paper plugin and Simple Voice Chat API integration.
- `protocol/` — shared message protocol notes.
- `docs/` — deployment and testing notes.

## Planned architecture

1. Java players continue using the Simple Voice Chat mod.
2. Bedrock players open the Tuff Voice website.
3. The Paper plugin publishes authenticated player presence and Java microphone frames to a voice gateway.
4. A voice gateway handles browser signalling and audio transport.
5. The bridge routes audio in both directions while enforcing world and proximity checks.

Cloudflare Pages hosts only the website. It is **not** the audio relay. A separate persistent gateway/media service is required for live audio; a static Pages deployment cannot relay real-time voice by itself.

## Development requirements

- Java 21
- Gradle 8+
- Paper API matching the server version
- Simple Voice Chat server plugin and API
- A separately hosted voice gateway with TLS/WSS and WebRTC media support

## Current deployment

The Pages project is intended to be `tuff-voice.pages.dev`. The website currently provides project status and connection guidance only. Do not enter passwords or sensitive account information into this development site.

## Safety and privacy

- Never expose a player's IP address or voice session token in the browser UI.
- Use short-lived pairing tokens; never trust a Minecraft username as proof of identity.
- Require explicit microphone permission and a visible mute/disconnect control.
- Do not record or store voice audio.
- Enforce proximity and same-world checks on the server, not only in the browser.
- Use TLS/WSS and validate every gateway message.

## Next milestones

- [ ] Confirm the MineKeep server can make outbound secure WebSocket connections.
- [ ] Implement short-lived, one-time pairing authenticated by the Paper plugin.
- [ ] Complete Java-to-browser and browser-to-Java Opus/PCM routing.
- [ ] Add a persistent gateway and WebRTC media transport.
- [ ] Test with Java and Bedrock clients in separate worlds, at range boundaries, and after reconnects.
- [ ] Publish a tested plugin JAR and deployment guide.
