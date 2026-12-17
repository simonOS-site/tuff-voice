package xyz.tuffvoice.paper;

import org.bukkit.configuration.file.FileConfiguration;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;

final class VoiceGateway implements WebSocket.Listener {
    private final TuffVoicePlugin plugin;
    private final VoiceBridge bridge;
    private final AtomicBoolean connected = new AtomicBoolean(false);
    private volatile WebSocket socket;

    VoiceGateway(TuffVoicePlugin plugin, VoiceBridge bridge) {
        this.plugin = plugin;
        this.bridge = bridge;
    }

    void connect() {
        FileConfiguration config = plugin.getConfig();
        if (!config.getBoolean("gateway.enabled", false)) {
            plugin.getLogger().info("Tuff Voice gateway disabled in config.");
            return;
        }
        String endpoint = config.getString("gateway.url", "");
        String secret = config.getString("gateway.server-secret", "");
        if (endpoint.isBlank() || secret.isBlank() || endpoint.contains("example.invalid") || endpoint.contains("REPLACE_WITH")) {
            plugin.getLogger().warning("Tuff Voice gateway is not configured. Set gateway.url and gateway.server-secret.");
            return;
        }
        try {
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
                    .newWebSocketBuilder()
                    .connectTimeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + secret)
                    .buildAsync(URI.create(endpoint + "/server"), this)
                    .whenComplete((ws, error) -> {
                        if (error != null) plugin.getLogger().severe("Could not connect to Tuff Voice gateway: " + error.getMessage());
                        else socket = ws;
                    });
        } catch (Exception e) {
            plugin.getLogger().severe("Invalid Tuff Voice gateway configuration: " + e.getMessage());
        }
    }

    boolean isConnected() { return connected.get(); }

    void registerPair(String code, UUID uuid) {
        WebSocket ws = socket;
        if (ws == null || !connected.get()) throw new IllegalStateException("Gateway is not connected.");
        String json = "{\"type\":\"pair\",\"code\":\"" + code + "\",\"uuid\":\"" + uuid + "\",\"ttlSeconds\":300}";
        ws.sendText(json, true);
    }

    void sendBinary(byte[] data) {
        WebSocket ws = socket;
        if (ws != null && connected.get()) ws.sendBinary(ByteBuffer.wrap(data), true);
    }

    @Override
    public void onOpen(WebSocket webSocket) {
        socket = webSocket;
        connected.set(true);
        plugin.getLogger().info("Connected to Tuff Voice gateway.");
        webSocket.request(1);
    }

    @Override
    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
        String message = data.toString();
        if (message.contains("\"type\":\"ready\"")) plugin.getLogger().info("Tuff Voice gateway session ready.");
        if (message.contains("\"type\":\"pair-registered\"")) plugin.getLogger().info("Tuff Voice pairing code registered.");
        if (message.contains("\"type\":\"client-connected\"")) {
            String value = extractUuid(message);
            if (value != null) bridge.onBrowserConnected(UUID.fromString(value));
        }
        if (message.contains("\"type\":\"client-disconnected\"")) {
            String value = extractUuid(message);
            if (value != null) bridge.onBrowserDisconnected(UUID.fromString(value));
        }
        webSocket.request(1);
        return null;
    }

    private String extractUuid(String message) {
        String key = "\"uuid\":\"";
        int start = message.indexOf(key);
        if (start < 0) return null;
        start += key.length();
        int end = message.indexOf('"', start);
        if (end < 0) return null;
        String value = message.substring(start, end);
        return value.matches("[0-9a-fA-F-]{36}") ? value : null;
    }

    @Override
    public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
        byte[] bytes = new byte[data.remaining()];
        data.get(bytes);
        bridge.acceptBrowserFrame(bytes);
        webSocket.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
        connected.set(false);
        socket = null;
        plugin.getLogger().warning("Tuff Voice gateway disconnected: " + reason);
        bridge.gatewayDisconnected();
        return null;
    }

    @Override
    public void onError(WebSocket webSocket, Throwable error) {
        connected.set(false);
        plugin.getLogger().severe("Tuff Voice gateway error: " + error.getMessage());
        bridge.gatewayDisconnected();
    }

    void close() {
        connected.set(false);
        WebSocket ws = socket;
        socket = null;
        if (ws != null) ws.sendClose(WebSocket.NORMAL_CLOSURE, "Plugin disabled");
    }
}
