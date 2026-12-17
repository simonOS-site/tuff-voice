package xyz.tuffvoice.paper;

import de.maxhenkel.voicechat.api.Group;
import de.maxhenkel.voicechat.api.BukkitVoicechatService;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class TuffVoicePlugin extends JavaPlugin {
    private VoiceBridge voiceBridge;
    private final Map<UUID, String> originalTabNames = new ConcurrentHashMap<>();
    private final java.util.Set<UUID> devTestPlayers = ConcurrentHashMap.newKeySet();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getLogger().info("Tuff Voice loading.");
        BukkitVoicechatService service = getServer().getServicesManager().load(BukkitVoicechatService.class);
        if (service == null) {
            getLogger().severe("Simple Voice Chat API not found. Install the matching Simple Voice Chat Paper plugin.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        voiceBridge = new VoiceBridge(this);
        service.registerPlugin(voiceBridge);
        getLogger().info("Registered with Simple Voice Chat. Players can use /voice to pair a browser client.");
    }

    public void updateMicStatus(UUID uuid, String status) {
        Player player = getServer().getPlayer(uuid);
        if (player == null) return;

        if ("offline".equals(status)) {
            String original = originalTabNames.remove(uuid);
            if (original != null) player.setPlayerListName(original);
            return;
        }

        originalTabNames.putIfAbsent(uuid, player.getPlayerListName() == null
                ? player.getName() : player.getPlayerListName());

        String icon = switch (status) {
            case "live" -> ChatColor.GREEN + " 🎙";
            case "muted" -> ChatColor.YELLOW + " 🔇";
            case "connecting" -> ChatColor.GRAY + " …";
            default -> "";
        };
        String base = originalTabNames.getOrDefault(uuid, player.getName());
        String testTag = devTestPlayers.contains(uuid) ? ChatColor.LIGHT_PURPLE + " [BEDROCK TEST]" : "";
        player.setPlayerListName(base + testTag + icon);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String name = command.getName().toLowerCase();

        if (name.equals("bsv")) {
            if (!sender.hasPermission("tuffvoice.use")) {
                sender.sendMessage(ChatColor.RED + "You don't have permission to use Tuff Voice.");
                return true;
            }
            if (args.length == 1 && args[0].equalsIgnoreCase("help")) {
                sendHelp(sender);
            } else {
                sender.sendMessage(ChatColor.YELLOW + "Usage: " + ChatColor.WHITE + "/bsv help");
                sender.sendMessage(ChatColor.GRAY + "Use /bsv help for Bedrock voice chat instructions.");
            }
            return true;
        }

        if (name.equals("voice")) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage("This command must be run in-game.");
                return true;
            }
            if (!player.hasPermission("tuffvoice.use")) {
                player.sendMessage(ChatColor.RED + "You don't have permission to use Tuff Voice.");
                return true;
            }
            if (args.length > 0 && (args[0].equalsIgnoreCase("group") || args[0].equalsIgnoreCase("groups"))) {
                if (voiceBridge == null) { player.sendMessage(ChatColor.RED + "Tuff Voice is not ready."); return true; }
                if (args.length == 1 || args[1].equalsIgnoreCase("list")) {
                    java.util.List<Group> groups = voiceBridge.listGroups();
                    player.sendMessage(ChatColor.GOLD + "Available Tuff Voice groups (" + groups.size() + "):");
                    if (groups.isEmpty()) player.sendMessage(ChatColor.GRAY + "No groups exist yet.");
                    for (Group group : groups) player.sendMessage(ChatColor.YELLOW + "- " + group.getName());
                    return true;
                }
                if (args[1].equalsIgnoreCase("create") && args.length >= 3) {
                    Group group = voiceBridge.createGroup(player, String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)));
                    player.sendMessage(group != null ? ChatColor.GREEN + "Created and joined group: " + group.getName() : ChatColor.RED + "Could not create group. Check the name (1-32 characters) and SVC connection.");
                    return true;
                }
                if (args[1].equalsIgnoreCase("join") && args.length >= 3) {
                    String groupName = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length));
                    player.sendMessage(voiceBridge.joinGroup(player, groupName) ? ChatColor.GREEN + "Joined " + groupName + "." : ChatColor.RED + "Group not found or voice connection unavailable. Use /voice group list.");
                    return true;
                }
                if (args[1].equalsIgnoreCase("request") && args.length >= 3) {
                    String groupName = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length));
                    player.sendMessage(voiceBridge.requestJoin(player, groupName) ? ChatColor.GREEN + "Join request sent to the group owner." : ChatColor.RED + "Could not request to join that group.");
                    return true;
                }
                if ((args[1].equalsIgnoreCase("approve") || args[1].equalsIgnoreCase("reject")) && args.length >= 4) {
                    Player target = getServer().getPlayerExact(args[2]);
                    String groupName = String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length));
                    boolean approve = args[1].equalsIgnoreCase("approve");
                    boolean done = target != null && voiceBridge.reviewJoinRequest(player, target, groupName, approve);
                    player.sendMessage(done ? ChatColor.GREEN + (approve ? "Join request approved." : "Join request rejected.") : ChatColor.RED + "Could not process that request.");
                    if (done && !approve) target.sendMessage(ChatColor.RED + "Your request to join " + groupName + " was declined.");
                    return true;
                }
                if (args[1].equalsIgnoreCase("invite") && args.length >= 4) {
                    Player target = getServer().getPlayerExact(args[2]);
                    String groupName = String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length));
                    if (target == null) player.sendMessage(ChatColor.RED + "That player is not online.");
                    else if (voiceBridge.invite(player, target, groupName)) {
                        player.sendMessage(ChatColor.GREEN + "Invitation sent to " + target.getName() + ".");
                        target.sendMessage(ChatColor.GOLD + player.getName() + " invited you to voice group " + groupName + ".");
                        target.sendMessage(ChatColor.YELLOW + "Use /voice group accept or /voice group decline.");
                    } else player.sendMessage(ChatColor.RED + "Could not invite them. You must own that group.");
                    return true;
                }
                if (args.length == 2 && args[1].equalsIgnoreCase("accept")) {
                    player.sendMessage(voiceBridge.acceptInvite(player) ? ChatColor.GREEN + "Invitation accepted." : ChatColor.RED + "You have no valid pending invitation.");
                    return true;
                }
                if (args.length == 2 && args[1].equalsIgnoreCase("decline")) {
                    player.sendMessage(voiceBridge.declineInvite(player) ? ChatColor.YELLOW + "Invitation declined." : ChatColor.RED + "You have no pending invitation.");
                    return true;
                }
                if (args.length >= 3 && args[1].equalsIgnoreCase("kick")) {
                    Player target = getServer().getPlayerExact(args[2]);
                    String groupName = String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length));
                    player.sendMessage(target != null && voiceBridge.kickMember(player, target, groupName) ? ChatColor.GREEN + "Removed " + target.getName() + " from the group." : ChatColor.RED + "Could not remove that player. Check group ownership and membership.");
                    return true;
                }
                if (args.length >= 3 && args[1].equalsIgnoreCase("disband")) {
                    String groupName = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length));
                    player.sendMessage(voiceBridge.disbandGroup(player, groupName) ? ChatColor.GREEN + "Group disbanded." : ChatColor.RED + "Could not disband group. You must own it.");
                    return true;
                }
                if (args.length == 2 && args[1].equalsIgnoreCase("leave")) {
                    player.sendMessage(voiceBridge.leaveGroup(player) ? ChatColor.GREEN + "You left your group." : ChatColor.RED + "You are not in a group.");
                    return true;
                }
                player.sendMessage(ChatColor.YELLOW + "Voice group commands:");
                player.sendMessage(ChatColor.WHITE + "/voice group list");
                player.sendMessage(ChatColor.WHITE + "/voice group create <name>");
                player.sendMessage(ChatColor.WHITE + "/voice group join <name>");
                player.sendMessage(ChatColor.WHITE + "/voice group invite <player> <group>");
                player.sendMessage(ChatColor.WHITE + "/voice group request <group>");
                player.sendMessage(ChatColor.WHITE + "/voice group approve | reject <player> <group>");
                player.sendMessage(ChatColor.WHITE + "/voice group accept | decline");
                player.sendMessage(ChatColor.WHITE + "/voice group leave");
                player.sendMessage(ChatColor.WHITE + "/voice group kick <player> <group>");
                player.sendMessage(ChatColor.WHITE + "/voice group disband <group>");
                return true;
            }
            if (args.length > 0 && args[0].equalsIgnoreCase("dev")) {
                if (!getConfig().getBoolean("dev-mode.enabled", true) || !player.isOp()) {
                    player.sendMessage(ChatColor.RED + "Development pairing is disabled or you are not an operator.");
                    return true;
                }
                if (args.length != 2 || !args[1].equals("32342")) {
                    player.sendMessage(ChatColor.YELLOW + "Usage: /voice dev 32342");
                    return true;
                }
                if (voiceBridge == null) {
                    player.sendMessage(ChatColor.RED + "Tuff Voice is not ready.");
                    return true;
                }
                devTestPlayers.add(player.getUniqueId());
                player.sendMessage(ChatColor.LIGHT_PURPLE + "Starting simulated Bedrock client pairing...");
                voiceBridge.createDevPairing(player).whenComplete((code, error) ->
                        getServer().getScheduler().runTask(this, () -> {
                            if (!player.isOnline()) return;
                            if (error != null) {
                                devTestPlayers.remove(player.getUniqueId());
                                Throwable cause = error.getCause() == null ? error : error.getCause();
                                player.sendMessage(ChatColor.RED + cause.getMessage());
                                return;
                            }
                            player.sendMessage(ChatColor.LIGHT_PURPLE + "DEV CODE: " + ChatColor.WHITE + ChatColor.BOLD + "32342");
                            player.sendMessage(ChatColor.GRAY + "Open https://tuff-voice.pages.dev/connect and enter 32342.");
                            player.sendMessage(ChatColor.GRAY + "Your tab-list name will be marked [BEDROCK TEST]. Use another Java player nearby to test incoming audio.");
                        }));
                return true;
            }
            if (args.length > 0 && args[0].equalsIgnoreCase("help")) {
                sendHelp(player);
                return true;
            }
            if (voiceBridge == null) {
                player.sendMessage(ChatColor.RED + "Tuff Voice is not ready.");
                return true;
            }
            try {
                player.sendMessage(ChatColor.GRAY + "Registering a secure pairing code...");
                voiceBridge.createPairing(player).whenComplete((code, error) ->
                        getServer().getScheduler().runTask(this, () -> {
                            if (!player.isOnline()) return;
                            if (error != null) {
                                Throwable cause = error.getCause() == null ? error : error.getCause();
                                player.sendMessage(ChatColor.RED + cause.getMessage());
                                return;
                            }
                            player.sendMessage(ChatColor.GREEN + "Tuff Voice pairing code: " + ChatColor.WHITE + ChatColor.BOLD + code);
                            player.sendMessage(ChatColor.GRAY + "Open https://tuff-voice.pages.dev/connect and enter this code within 5 minutes.");
                        }));
            } catch (IllegalStateException e) {
                player.sendMessage(ChatColor.RED + e.getMessage());
            }
            return true;
        }
        return false;
    }

    private void sendHelp(CommandSender sender) {
        sender.sendMessage(ChatColor.GREEN + "" + ChatColor.BOLD + "--- TUFF VOICE HELP ---");
        sender.sendMessage(ChatColor.GOLD + "Bedrock players:");
        sender.sendMessage(ChatColor.WHITE + "1. Join Tuff SMP on Bedrock.");
        sender.sendMessage(ChatColor.WHITE + "2. Run " + ChatColor.GREEN + "/voice" + ChatColor.WHITE + " in-game to get a one-time code.");
        sender.sendMessage(ChatColor.WHITE + "3. Open " + ChatColor.AQUA + "https://tuff-voice.pages.dev/connect");
        sender.sendMessage(ChatColor.WHITE + "4. Enter the code and allow microphone access.");
        sender.sendMessage(ChatColor.WHITE + "5. Use the website controls to mute or disconnect.");
        sender.sendMessage(ChatColor.GOLD + "Java players:");
        sender.sendMessage(ChatColor.WHITE + "Use the Simple Voice Chat mod as usual.");
        sender.sendMessage(ChatColor.GRAY + "Bedrock microphone status appears beside their name in the player list.");
        sender.sendMessage(ChatColor.GRAY + "Pairing codes expire after 5 minutes and can only be used once.");
        sender.sendMessage(ChatColor.GRAY + "Commands: /bsv help | /voice");
        sender.sendMessage(ChatColor.GRAY + "Voice groups: /voice group list | create | join | invite | accept | decline | leave | kick | disband");
        sender.sendMessage(ChatColor.DARK_PURPLE + "Operators: /voice dev 32342 (test browser as Bedrock)");
    }

    @Override
    public void onDisable() {
        if (voiceBridge != null) voiceBridge.shutdown();
        for (Map.Entry<UUID, String> entry : originalTabNames.entrySet()) {
            Player player = getServer().getPlayer(entry.getKey());
            if (player != null) player.setPlayerListName(entry.getValue());
        }
        originalTabNames.clear();
    }
}
