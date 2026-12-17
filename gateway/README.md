# Tuff Voice Gateway

Cloudflare Worker + Durable Object relay. The Minecraft server makes one outbound WSS connection; browser clients connect over WSS. No inbound port on MineKeep is required.

## Deploy prerequisites

1. Create a Durable Object namespace for class \`VoiceRoom\` and bind it as \`VOICE_ROOM\`.
2. Deploy \`worker.js\` with the migration in \`wrangler.toml\`.
3. Set Worker secret \`SERVER_SECRET\`. Use the exact same random value in the Paper plugin's \`gateway.server-secret\` setting. Never commit the value or paste it into chat.
4. Set the final Worker URL in the plugin config and in \`web/connect.js\`.

The first deployment must include the \`v1\` SQLite Durable Object migration. The Worker endpoint \`/health\` should return JSON with \`ok: true\`.

## Protocol

- Paper connects to \`/server\` with \`Authorization: Bearer <SERVER_SECRET>\`.
- Paper registers a one-use six-digit pairing code with a player UUID and TTL.
- Browser connects to \`/connect?code=123456\`; the code is consumed once.
- Browser binary frames contain Opus audio. The relay prefixes the paired player UUID before forwarding to Paper.
- Paper-to-browser frames are \`target UUID (16 bytes) + speaker UUID (16 bytes) + Opus frame\`. The relay strips the target UUID and sends the rest only to that player's browser session.

The relay does not persist audio. Pairing codes are stored temporarily in Durable Object storage and deleted when consumed or expired.

## Important limits

This is an early prototype. It needs integration testing against the exact Paper, Java and Simple Voice Chat API versions before use on the live SMP. Keep the old voice plugin disabled while testing Tuff Voice because Simple Voice Chat allows only one registered AudioSender per player.
