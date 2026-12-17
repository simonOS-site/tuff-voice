package xyz.tuffvoice.paper;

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
            if (args.length > 0 && args[0].equalsIgnoreCase("group")) {
                if (voiceBridge == null) {
                    player.sendMessage(ChatColor.RED + "Tuff Voice is not ready.");
                    return true;
                }
                if (args.length >= 2 && args[1].equalsIgnoreCase("create")) {
                    if (args.length < 3) {
                        player.sendMessage(ChatColor.YELLOW + "Usage: /voice group create <name>");
                        return true;
                    }
                    String groupName = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length));
                    if (voiceBridge.createGroup(player, groupName)) {
                        player.sendMessage(ChatColor.GREEN + "Voice group created. Invite paired Bedrock players with /voice group invite <player>.");
                    } else {
                        player.sendMessage(ChatColor.RED + "Could not create a group. Make sure Simple Voice Chat is connected and you do not already own an active group.");
                    }
                    return true;
                }
                if (args.length == 3 && args[1].equalsIgnoreCase("invite")) {
                    Player target = getServer().getPlayerExact(args[2]);
                    if (target == null) {
                        player.sendMessage(ChatColor.RED + "That player is not online.");
                    } else if (voiceBridge.inviteBedrock(player, target)) {
                        player.sendMessage(ChatColor.GREEN + "Invited " + target.getName() + " to your voice group.");
                        target.sendMessage(ChatColor.GREEN + "You were added to " + player.getName() + "'s voice group.");
                    } else {
                        player.sendMessage(ChatColor.RED + "Could not invite them. They must be paired with Tuff Voice, and you must own an active group.");
                    }
                    return true;
                }
                if (args.length == 2 && args[1].equalsIgnoreCase("leave")) {
                    player.sendMessage(voiceBridge.leaveGroup(player)
                            ? ChatColor.GREEN + "You left your voice group."
                            : ChatColor.RED + "You are not currently in a voice group.");
                    return true;
                }
                player.sendMessage(ChatColor.YELLOW + "Voice group commands:");
                player.sendMessage(ChatColor.WHITE + "/voice group create <name>");
                player.sendMessage(ChatColor.WHITE + "/voice group invite <player>");
                player.sendMessage(ChatColor.WHITE + "/voice group leave");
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
        sender.sendMessage(ChatColor.GRAY + "Voice groups: /voice group create <name>, /voice group invite <player>, /voice group leave");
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
