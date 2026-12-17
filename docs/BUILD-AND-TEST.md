# Tuff Voice build and test status

## Current design

- Java clients continue using Simple Voice Chat.
- Bedrock clients use the secure browser page at `/connect`.
- The Paper plugin uses the Simple Voice Chat API's `AudioSender` to inject browser microphone Opus frames as the paired player.
- The plugin uses `PlayerAudioListener` to capture the packets that the paired Bedrock player would hear. Simple Voice Chat therefore remains responsible for world and distance filtering.
- A Cloudflare Worker + Durable Object relays binary frames over WSS. It does not store voice audio.

## Build

The Paper plugin targets Paper 26.3, Java 25, and Simple Voice Chat API 2.6.27. Run the GitHub Actions workflow named **Build Tuff Voice Paper plugin**. The built JAR is published as the workflow artifact.

## Gateway setup still required

1. Deploy `gateway/worker.js` as a Cloudflare Worker.
2. Create/bind the Durable Object class `VoiceRoom` using the migration in `gateway/wrangler.toml`.
3. Set the Worker secret `SERVER_SECRET`.
4. Put the Worker WSS URL and the same secret in the Paper plugin's private `config.yml`.
5. Replace the placeholder `GATEWAY` URL in `web/connect.js` with the deployed Worker URL.
6. Verify `/health`, then connect a test Bedrock account and a Java account in the same world.

Do not commit the server secret. Do not put it in the website JavaScript, a public config file, or a Discord message.

## Install test (not production approval)

- Build and inspect the JAR first.
- Back up the server before installing.
- Keep Simple Voice Chat installed for Java players.
- Do not install BedrockSimpleVoice at the same time as this prototype.
- Test with one Bedrock account and one Java account in a separate test world.
- Confirm that moving out of range stops audio, changing worlds stops audio, mute works, and disconnect releases the microphone.
- Remove the plugin immediately if the server console reports API incompatibility or repeated gateway errors.

## Prototype limitations

This is not yet certified for the live Tuff SMP server. The repository changes have not been tested on the MineKeep runtime. The browser client relies on browser WebCodecs Opus support. Gateway deployment, actual build results, and end-to-end voice tests are still outstanding.
