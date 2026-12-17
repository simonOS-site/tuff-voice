package xyz.tuffvoice.paper;

import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.audiolistener.PlayerAudioListener;
import de.maxhenkel.voicechat.api.audiosender.AudioSender;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.PlayerDisconnectedEvent;
import de.maxhenkel.voicechat.api.packets.SoundPacket;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

public final class VoiceBridge implements VoicechatPlugin {
    private final TuffVoicePlugin plugin;
    private final AtomicBoolean active = new AtomicBoolean(true);
    private final SecureRandom random = new SecureRandom();
    private final Map<UUID, AudioSender> senders = new ConcurrentHashMap<>();
    private final Map<UUID, PlayerAudioListener> listeners = new ConcurrentHashMap<>();
    private final Map<UUID, BukkitTask> pairingTimeouts = new ConcurrentHashMap<>();
    private volatile VoicechatServerApi api;
    private final VoiceGateway gateway;

    public VoiceBridge(TuffVoicePlugin plugin) {
        this.plugin = plugin;
        this.gateway = new VoiceGateway(plugin, this);
        this.gateway.connect();
    }

    @Override
    public String getPluginId() { return "tuff_voice"; }

    @Override
    public void initialize(VoicechatApi voicechatApi) {
        if (!(voicechatApi instanceof VoicechatServerApi serverApi)) {
            plugin.getLogger().severe("Simple Voice Chat server API unavailable.");
            return;
        }
        this.api = serverApi;
        plugin.getLogger().info("Simple Voice Chat API initialized.");
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(PlayerDisconnectedEvent.class, event -> removePlayer(event.getPlayerUuid()));
    }

    public CompletableFuture<String> createPairing(Player player) {
        VoicechatServerApi serverApi = api;
        if (serverApi == null) throw new IllegalStateException("Simple Voice Chat is not ready.");
        if (!gateway.isConnected()) throw new IllegalStateException("Tuff Voice gateway is not connected.");

        UUID uuid = player.getUniqueId();
        removePlayer(uuid);

        VoicechatConnection connection = serverApi.getConnectionOf(uuid);
        if (connection == null) throw new IllegalStateException("No Simple Voice Chat connection exists for this player yet.");
        if (connection.isInstalled()) throw new IllegalStateException("Java players should use the Simple Voice Chat mod. Tuff Voice browser pairing is for Bedrock players.");
        connection.setConnected(true);

        AudioSender sender = serverApi.createAudioSender(connection);
        if (!serverApi.registerAudioSender(sender)) {
            connection.setConnected(false);
            throw new IllegalStateException("Could not register browser microphone. This player may already have a voice client connected.");
        }

        PlayerAudioListener listener = serverApi.playerAudioListenerBuilder()
                .setPlayer(uuid)
                .setPacketListener(packet -> forwardToBrowser(uuid, packet))
                .build();

        if (!serverApi.registerAudioListener(listener)) {
            serverApi.unregisterAudioSender(sender);
            connection.setConnected(false);
            throw new IllegalStateException("Could not register the browser audio listener.");
        }

        senders.put(uuid, sender);
        listeners.put(uuid, listener);

        String code = String.format("%06d", random.nextInt(1_000_000));
        CompletableFuture<String> result = new CompletableFuture<>();
        gateway.registerPair(code, uuid).whenComplete((ignored, error) ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (error != null) {
                        removePlayer(uuid);
                        result.completeExceptionally(new IllegalStateException(
                                "The gateway could not register your code. Please run /voice again."));
                        return;
                    }
                    pairingTimeouts.put(uuid, Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (pairingTimeouts.remove(uuid) != null) {
                            removePlayer(uuid);
                            Player online = Bukkit.getPlayer(uuid);
                            if (online != null) online.sendMessage("§cTuff Voice pairing expired. Run /voice for a new code.");
                        }
                    }, 20L * 300));
                    result.complete(code);
                }));
        return result;
    }

    private void forwardToBrowser(UUID targetPlayer, SoundPacket packet) {
        if (!active.get() || packet == null) return;
        byte[] opus = packet.getOpusEncodedData();
        if (opus == null || opus.length == 0 || opus.length > 4096) return;
        ByteBuffer buffer = ByteBuffer.allocate(32 + opus.length);
        putUuid(buffer, targetPlayer);
        putUuid(buffer, packet.getSender());
        buffer.put(opus);
        gateway.sendBinary(buffer.array());
    }

    public void acceptBrowserFrame(byte[] frame) {
        if (!active.get() || frame == null || frame.length < 17 || frame.length > 4112) return;
        ByteBuffer buffer = ByteBuffer.wrap(frame);
        UUID target = getUuid(buffer);
        byte[] opus = new byte[buffer.remaining()];
        buffer.get(opus);
        AudioSender sender = senders.get(target);
        if (sender != null && sender.canSend()) sender.send(opus);
    }

    public void onBrowserConnected(UUID uuid) {
        BukkitTask timeout = pairingTimeouts.remove(uuid);
        if (timeout != null) timeout.cancel();
    }

    public void onBrowserDisconnected(UUID uuid) {
        Bukkit.getScheduler().runTask(plugin, () -> removePlayer(uuid));
    }

    public void gatewayDisconnected() {
        Bukkit.getScheduler().runTask(plugin, () -> {
            for (UUID uuid : senders.keySet()) removePlayer(uuid);
        });
    }

    public void removePlayer(UUID uuid) {
        BukkitTask timeout = pairingTimeouts.remove(uuid);
        if (timeout != null) timeout.cancel();
        VoicechatServerApi serverApi = api;
        AudioSender sender = senders.remove(uuid);
        PlayerAudioListener listener = listeners.remove(uuid);
        if (serverApi != null) {
            if (sender != null) serverApi.unregisterAudioSender(sender);
            if (listener != null) serverApi.unregisterAudioListener(listener);
            var connection = serverApi.getConnectionOf(uuid);
            if (connection != null && !connection.isInstalled()) connection.setConnected(false);
        }
    }

    public void shutdown() {
        active.set(false);
        for (UUID uuid : senders.keySet()) removePlayer(uuid);
        gateway.close();
        api = null;
    }

    static void putUuid(ByteBuffer buffer, UUID uuid) {
        buffer.putLong(uuid.getMostSignificantBits());
        buffer.putLong(uuid.getLeastSignificantBits());
    }

    static UUID getUuid(ByteBuffer buffer) {
        return new UUID(buffer.getLong(), buffer.getLong());
    }
}
