package xyz.tuffvoice.paper;

import org.bukkit.configuration.file.FileConfiguration;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

final class VoiceGateway implements WebSocket.Listener {
    private final TuffVoicePlugin plugin;
    private final VoiceBridge bridge;
    private final AtomicBoolean connected = new AtomicBoolean(false);
    private volatile WebSocket socket;
    private final Map<String, CompletableFuture<Void>> pendingPairs = new ConcurrentHashMap<>();
    private final StringBuilder textFragments = new StringBuilder();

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

    CompletableFuture<Void> registerPair(String code, UUID uuid) {
        WebSocket ws = socket;
        if (ws == null || !connected.get()) {
            return CompletableFuture.failedFuture(new IllegalStateException("Gateway is not connected."));
        }
        CompletableFuture<Void> confirmation = new CompletableFuture<>();
        pendingPairs.put(code, confirmation);
        String json = "{\"type\":\"pair\",\"code\":\"" + code + "\",\"uuid\":\"" + uuid + "\",\"ttlSeconds\":300}";
        ws.sendText(json, true).whenComplete((ignored, error) -> {
            if (error != null) {
                pendingPairs.remove(code, confirmation);
                confirmation.completeExceptionally(error);
            }
        });
        confirmation.orTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                .whenComplete((ignored, error) -> pendingPairs.remove(code, confirmation));
        return confirmation;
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
        textFragments.append(data);
        if (!last) {
            webSocket.request(1);
            return null;
        }
        String message = textFragments.toString();
        textFragments.setLength(0);

        if (message.contains("\"type\":\"ready\"")) plugin.getLogger().info("Tuff Voice gateway session ready.");
        if (message.contains("\"type\":\"pair-registered\"")) {
            String code = extractValue(message, "code");
            if (code != null && (code.equals("32342") || code.matches("\\d{6}"))) {
                CompletableFuture<Void> pending = pendingPairs.remove(code);
                if (pending != null) pending.complete(null);
            }
        }
        if (message.contains("\"type\":\"client-connected\"")) {
            String value = extractValue(message, "uuid");
            if (isUuid(value)) bridge.onBrowserConnected(UUID.fromString(value));
        }
        if (message.contains("\"type\":\"client-disconnected\"")) {
            String value = extractValue(message, "uuid");
            if (isUuid(value)) bridge.onBrowserDisconnected(UUID.fromString(value));
        }
        if (message.contains("\"type\":\"mic-status\"")) {
            String value = extractValue(message, "uuid");
            String status = extractValue(message, "status");
            if (isUuid(value) && ("live".equals(status) || "muted".equals(status))) {
                bridge.onBrowserMicStatus(UUID.fromString(value), status);
            }
        }
        webSocket.request(1);
        return null;
    }

    private String extractValue(String message, String field) {
        String key = "\"" + field + "\":\"";
        int start = message.indexOf(key);
        if (start < 0) return null;
        start += key.length();
        int end = message.indexOf('"', start);
        return end < 0 ? null : message.substring(start, end);
    }

    private boolean isUuid(String value) {
        return value != null && value.matches("[0-9a-fA-F-]{36}");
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
        pendingPairs.values().forEach(future -> future.completeExceptionally(new IllegalStateException("Gateway disconnected.")));
        pendingPairs.clear();
        plugin.getLogger().warning("Tuff Voice gateway disconnected: " + reason);
        bridge.gatewayDisconnected();
        return null;
    }

    @Override
    public void onError(WebSocket webSocket, Throwable error) {
        connected.set(false);
        pendingPairs.values().forEach(future -> future.completeExceptionally(error));
        pendingPairs.clear();
        plugin.getLogger().severe("Tuff Voice gateway error: " + error.getMessage());
        bridge.gatewayDisconnected();
    }

    void close() {
        connected.set(false);
        pendingPairs.values().forEach(future -> future.completeExceptionally(new IllegalStateException("Plugin disabled.")));
        pendingPairs.clear();
        WebSocket ws = socket;
        socket = null;
        if (ws != null) ws.sendClose(WebSocket.NORMAL_CLOSURE, "Plugin disabled");
    }
}
