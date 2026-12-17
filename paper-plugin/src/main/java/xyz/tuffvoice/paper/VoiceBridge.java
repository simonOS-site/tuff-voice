package xyz.tuffvoice.paper;

import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.Group;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.audiosender.AudioSender;
import de.maxhenkel.voicechat.api.audiochannel.EntityAudioChannel;
import de.maxhenkel.voicechat.api.audiolistener.PlayerAudioListener;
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
    // Entity channels are retained only as a fallback for the Java-only dev simulator.
    private final Map<UUID, EntityAudioChannel> devFallbackChannels = new ConcurrentHashMap<>();
    private final Map<UUID, AudioSender> audioSenders = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> groupOwners = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> pendingInvites = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> pendingJoinRequests = new ConcurrentHashMap<>();
    private final java.util.Set<UUID> mutedBrowserMics = ConcurrentHashMap.newKeySet();
    private final Map<UUID, PlayerAudioListener> listeners = new ConcurrentHashMap<>();
    private final Map<UUID, BukkitTask> pairingTimeouts = new ConcurrentHashMap<>();
    private final java.util.Set<UUID> devPairings = ConcurrentHashMap.newKeySet();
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
        return createPairing(player, String.format("%06d", random.nextInt(1_000_000)), false);
    }

    public CompletableFuture<String> createDevPairing(Player player) {
        return createPairing(player, "32342", true);
    }

    private CompletableFuture<String> createPairing(Player player, String code, boolean dev) {
        VoicechatServerApi serverApi = api;
        if (serverApi == null) throw new IllegalStateException("Simple Voice Chat is not ready.");
        if (!gateway.isConnected()) throw new IllegalStateException("Tuff Voice gateway is not connected.");

        UUID uuid = player.getUniqueId();
        removePlayer(uuid);
        if (dev) devPairings.add(uuid);

        // Real Bedrock players are represented by their actual Paper/Geyser player UUID.
        // AudioSender makes the browser microphone behave like that player's SVC microphone,
        // so SVC can apply normal proximity, world, mute and group rules.
        if (dev) {
            EntityAudioChannel fallback = serverApi.createEntityAudioChannel(
                    UUID.randomUUID(), serverApi.fromServerPlayer(player));
            if (fallback == null) {
                throw new IllegalStateException("Simple Voice Chat could not create the development audio channel.");
            }
            fallback.setDistance((float) serverApi.getVoiceChatDistance());
            devFallbackChannels.put(uuid, fallback);
        }

        PlayerAudioListener listener = serverApi.playerAudioListenerBuilder()
                .setPlayer(uuid)
                .setPacketListener(packet -> forwardToBrowser(uuid, packet))
                .build();

        if (!serverApi.registerAudioListener(listener)) {
            EntityAudioChannel fallback = devFallbackChannels.remove(uuid);
            if (fallback != null) fallback.flush();
            devPairings.remove(uuid);
            throw new IllegalStateException("Could not register the voice audio listener.");
        }
        listeners.put(uuid, listener);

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
        if (mutedBrowserMics.contains(target)) return;
        byte[] opus = new byte[buffer.remaining()];
        buffer.get(opus);

        AudioSender sender = audioSenders.get(target);
        if (sender != null && sender.canSend()) {
            sender.send(opus);
            return;
        }

        // The dev command is run by a Java player who already has the SVC mod.
        // SVC's AudioSender deliberately refuses players with the mod installed,
        // so the dev-only fallback tests the browser-to-server audio transport.
        EntityAudioChannel fallback = devFallbackChannels.get(target);
        if (fallback != null && !fallback.isClosed()) fallback.send(opus);
    }

    public void onBrowserConnected(UUID uuid) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            VoicechatServerApi serverApi = api;
            if (serverApi == null) return;
            VoicechatConnection connection = serverApi.getConnectionOf(uuid);
            if (connection == null) {
                plugin.getLogger().warning("No Simple Voice Chat connection exists for paired player " + uuid);
                plugin.updateMicStatus(uuid, "offline");
                return;
            }
            BukkitTask timeout = pairingTimeouts.remove(uuid);
            if (timeout != null) timeout.cancel();

            // This is supported for players without the SVC client mod (including Geyser
            // Bedrock players). It makes them visible to SVC's player and group systems.
            if (!connection.isInstalled()) {
                connection.setConnected(true);
                AudioSender sender = serverApi.createAudioSender(connection);
                if (serverApi.registerAudioSender(sender)) {
                    audioSenders.put(uuid, sender);
                    plugin.getLogger().info("Registered browser microphone as native SVC audio sender for " + uuid);
                } else {
                    connection.setConnected(false);
                    plugin.getLogger().warning("Could not register SVC AudioSender for " + uuid);
                }
            } else if (!devPairings.contains(uuid)) {
                plugin.getLogger().warning("Paired player already has the SVC client mod; native browser sender is not available.");
            }
            plugin.updateMicStatus(uuid, "connecting");
        });
    }

    public Group createGroup(Player owner, String groupName) {
        VoicechatServerApi serverApi = api;
        if (serverApi == null || groupName == null || groupName.isBlank() || groupName.length() > 32) return null;
        if (findGroup(groupName.trim()) != null) return null;
        VoicechatConnection connection = serverApi.getConnectionOf(owner.getUniqueId());
        if (connection == null || !connection.isInstalled()) return null;
        try {
            Group group = serverApi.groupBuilder()
                    .setName(groupName.trim())
                    .setType(Group.Type.NORMAL)
                    .setPersistent(false)
                    .setHidden(false)
                    .build();
            connection.setGroup(group);
            groupOwners.put(group.getId(), owner.getUniqueId());
            return group;
        } catch (IllegalStateException exception) {
            plugin.getLogger().warning("Could not create voice group: " + exception.getMessage());
            return null;
        }
    }

    public java.util.List<Group> listGroups() {
        VoicechatServerApi serverApi = api;
        if (serverApi == null) return java.util.List.of();

        // Include groups created by native Simple Voice Chat as well as Tuff Voice.
        // SVC owns the full registry, so this stays in sync with its group browser.
        return serverApi.getGroups().stream()
                .sorted(java.util.Comparator.comparing(Group::getName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    public Group findGroup(String name) {
        if (name == null) return null;
        return listGroups().stream().filter(group -> group.getName().equalsIgnoreCase(name)).findFirst().orElse(null);
    }

    public boolean invite(Player owner, Player target, String groupName) {
        VoicechatServerApi serverApi = api;
        if (serverApi == null || target == null) return false;
        Group group = findGroup(groupName);
        if (group == null || !owner.getUniqueId().equals(groupOwners.get(group.getId()))) return false;
        VoicechatConnection targetConnection = serverApi.getConnectionOf(target.getUniqueId());
        if (targetConnection == null) return false;
        pendingInvites.put(target.getUniqueId(), group.getId());
        return true;
    }

    public Group pendingInvite(Player player) {
        VoicechatServerApi serverApi = api;
        if (serverApi == null) return null;
        UUID groupId = pendingInvites.get(player.getUniqueId());
        return groupId == null ? null : serverApi.getGroup(groupId);
    }

    public boolean acceptInvite(Player player) {
        VoicechatServerApi serverApi = api;
        Group group = pendingInvite(player);
        if (serverApi == null || group == null) return false;
        VoicechatConnection connection = serverApi.getConnectionOf(player.getUniqueId());
        if (connection == null) return false;
        connection.setGroup(group);
        pendingInvites.remove(player.getUniqueId());
        return true;
    }

    public boolean declineInvite(Player player) {
        return pendingInvites.remove(player.getUniqueId()) != null;
    }

    public boolean joinGroup(Player player, String groupName) {
        VoicechatServerApi serverApi = api;
        Group group = findGroup(groupName);
        if (serverApi == null || group == null) return false;
        VoicechatConnection connection = serverApi.getConnectionOf(player.getUniqueId());
        if (connection == null) return false;
        connection.setGroup(group);
        return true;
    }

    public boolean requestJoin(Player player, String groupName) {
        VoicechatServerApi serverApi = api;
        Group group = findGroup(groupName);
        if (serverApi == null || group == null || serverApi.getConnectionOf(player.getUniqueId()) == null) return false;
        pendingJoinRequests.put(player.getUniqueId(), group.getId());
        Player owner = Bukkit.getPlayer(groupOwners.get(group.getId()));
        if (owner != null) {
            owner.sendMessage("§e" + player.getName() + " requested to join " + group.getName() + ".");
            owner.sendMessage("§7Use /voice group approve " + player.getName() + " " + group.getName()
                    + " or /voice group reject " + player.getName() + ".");
        }
        return true;
    }

    public boolean reviewJoinRequest(Player owner, Player target, String groupName, boolean approve) {
        VoicechatServerApi serverApi = api;
        Group group = findGroup(groupName);
        if (serverApi == null || group == null || target == null
                || !owner.getUniqueId().equals(groupOwners.get(group.getId()))
                || !group.getId().equals(pendingJoinRequests.get(target.getUniqueId()))) return false;
        if (!approve) {
            pendingJoinRequests.remove(target.getUniqueId());
            return true;
        }
        VoicechatConnection connection = serverApi.getConnectionOf(target.getUniqueId());
        if (connection == null) return false;
        connection.setGroup(group);
        pendingJoinRequests.remove(target.getUniqueId());
        target.sendMessage("§aYour request to join " + group.getName() + " was approved.");
        return true;
    }

    public boolean leaveGroup(Player player) {
        VoicechatServerApi serverApi = api;
        if (serverApi == null) return false;
        VoicechatConnection connection = serverApi.getConnectionOf(player.getUniqueId());
        if (connection == null || !connection.isInGroup()) return false;
        connection.setGroup(null);
        return true;
    }

    public boolean kickMember(Player owner, Player target, String groupName) {
        VoicechatServerApi serverApi = api;
        Group group = findGroup(groupName);
        if (serverApi == null || group == null || !owner.getUniqueId().equals(groupOwners.get(group.getId()))) return false;
        VoicechatConnection targetConnection = serverApi.getConnectionOf(target.getUniqueId());
        if (targetConnection == null || !targetConnection.isInGroup()
                || !group.getId().equals(targetConnection.getGroup().getId())) return false;
        targetConnection.setGroup(null);
        return true;
    }

    public boolean disbandGroup(Player owner, String groupName) {
        VoicechatServerApi serverApi = api;
        Group group = findGroup(groupName);
        if (serverApi == null || group == null || !owner.getUniqueId().equals(groupOwners.get(group.getId()))) return false;
        for (Player online : Bukkit.getOnlinePlayers()) {
            VoicechatConnection connection = serverApi.getConnectionOf(online.getUniqueId());
            if (connection != null && connection.isInGroup() && group.getId().equals(connection.getGroup().getId())) {
                connection.setGroup(null);
            }
        }
        groupOwners.remove(group.getId());
        pendingInvites.entrySet().removeIf(entry -> group.getId().equals(entry.getValue()));
        pendingJoinRequests.entrySet().removeIf(entry -> group.getId().equals(entry.getValue()));
        return true;
    }

    public void onBrowserMicStatus(UUID uuid, String status) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            VoicechatServerApi serverApi = api;
            if ("muted".equals(status)) mutedBrowserMics.add(uuid);
            else if ("live".equals(status)) mutedBrowserMics.remove(uuid);
            plugin.updateMicStatus(uuid, status);
        });
    }

    public void onBrowserDisconnected(UUID uuid) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            plugin.updateMicStatus(uuid, "offline");
            removePlayer(uuid);
        });
    }

    public void gatewayDisconnected() {
        Bukkit.getScheduler().runTask(plugin, () -> {
            for (UUID uuid : listeners.keySet()) {
                plugin.updateMicStatus(uuid, "offline");
                removePlayer(uuid);
            }
        });
    }

    public void removePlayer(UUID uuid) {
        BukkitTask timeout = pairingTimeouts.remove(uuid);
        if (timeout != null) timeout.cancel();

        VoicechatServerApi serverApi = api;
        AudioSender sender = audioSenders.remove(uuid);
        if (serverApi != null && sender != null) {
            sender.reset();
            serverApi.unregisterAudioSender(sender);
        }
        if (serverApi != null) {
            // Fetch a fresh handle: SVC connection objects are short-lived API views.
            VoicechatConnection connection = serverApi.getConnectionOf(uuid);
            if (connection != null && !connection.isInstalled()) connection.setConnected(false);
        }
        mutedBrowserMics.remove(uuid);

        EntityAudioChannel fallback = devFallbackChannels.remove(uuid);
        if (fallback != null) fallback.flush();
        PlayerAudioListener listener = listeners.remove(uuid);
        if (serverApi != null && listener != null) serverApi.unregisterAudioListener(listener);
        devPairings.remove(uuid);
    }

    public void shutdown() {
        active.set(false);
        for (UUID uuid : listeners.keySet()) removePlayer(uuid);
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
