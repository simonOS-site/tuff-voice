package xyz.tuffvoice.paper;

import de.maxhenkel.voicechat.api.BukkitVoicechatService;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class TuffVoicePlugin extends JavaPlugin {
    private VoiceBridge voiceBridge;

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
        getLogger().info("Registered with Simple Voice Chat. Run /tuffvoice in-game to pair a browser client.");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("tuffvoice")) return false;
        if (!(sender instanceof Player player)) {
            sender.sendMessage("This command must be run in-game.");
            return true;
        }
        if (!player.hasPermission("tuffvoice.use")) {
            player.sendMessage(ChatColor.RED + "You don't have permission to use Tuff Voice.");
            return true;
        }
        if (voiceBridge == null) {
            player.sendMessage(ChatColor.RED + "Tuff Voice is not ready.");
            return true;
        }
        try {
            String code = voiceBridge.createPairing(player);
            player.sendMessage(ChatColor.GREEN + "Tuff Voice pairing code: " + ChatColor.WHITE + ChatColor.BOLD + code);
            player.sendMessage(ChatColor.GRAY + "Open https://tuff-voice.pages.dev/connect and enter this code within 5 minutes.");
        } catch (IllegalStateException e) {
            player.sendMessage(ChatColor.RED + e.getMessage());
        }
        return true;
    }

    @Override
    public void onDisable() {
        if (voiceBridge != null) voiceBridge.shutdown();
    }
}
