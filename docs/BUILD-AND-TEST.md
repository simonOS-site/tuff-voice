# Tuff Voice build and test status

## Current design

- Java clients continue using Simple Voice Chat.
- Bedrock clients use the browser page at `/connect`.
- The Paper plugin uses the Simple Voice Chat API's `AudioSender` to inject browser microphone Opus frames as the paired player.
- The plugin uses `PlayerAudioListener` to capture the packets that the paired Bedrock player would hear. Simple Voice Chat handles normal proximity and world filtering.
- The Cloudflare Worker + SQLite Durable Object relays binary frames over WSS. It does not intentionally store voice audio.

## Deployed services

- Pages: `https://tuff-voice.pages.dev`
- Gateway: `wss://tuff-voice-gateway.salesian.workers.dev`
- Worker secret binding: `SERVER_SECRET` is configured in Cloudflare.

The browser client's gateway URL and the plugin's default gateway URL are already set in the repository.

## Build

The Paper plugin targets Paper 26.3, Java 25, and Simple Voice Chat API 2.6.27. The GitHub Actions workflow is named **Build Tuff Voice Paper plugin** and uploads the built JAR as an artifact. A successful workflow run still needs to be confirmed before installation.

## MineKeep configuration

After a successful build, install the JAR only on a test copy/server first. On first startup, the plugin creates `plugins/TuffVoice/config.yml`. Set:

```yaml
gateway:
  url: "wss://tuff-voice-gateway.salesian.workers.dev"
  server-secret: "PASTE_THE_PRIVATE_SERVER_SECRET_HERE"
  enabled: true
```

The secret must match Cloudflare's `SERVER_SECRET` Worker secret. Do not commit the filled config or share the secret in Discord.

## Test plan

1. Confirm the server logs show the SVC API initialized and gateway connected.
2. Join with one Bedrock player and one Java player.
3. As the Bedrock player, run `/tuffvoice`.
4. Open `https://tuff-voice.pages.dev/connect`, enter the one-use code and allow microphone access.
5. Confirm Bedrock-to-Java and Java-to-Bedrock audio.
6. Test mute, disconnect, reconnect, distance boundaries and world changes.
7. Confirm that closing the browser releases the voice sender.

Do not install BedrockSimpleVoice at the same time as this prototype. Back up the server before testing. Remove the plugin if the console reports API incompatibility or repeated gateway errors.

## Prototype limitations

This is not yet certified for the live Tuff SMP server. The Paper plugin has not been confirmed to compile or run on MineKeep. The browser client relies on WebCodecs Opus support. The gateway deployment was accepted by Cloudflare, but the health endpoint and full voice path still need external testing.
