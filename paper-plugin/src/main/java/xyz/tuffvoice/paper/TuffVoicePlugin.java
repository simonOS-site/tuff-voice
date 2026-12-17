package xyz.tuffvoice.paper;

import de.maxhenkel.voicechat.api.BukkitVoicechatService;
import org.bukkit.plugin.java.JavaPlugin;

public final class TuffVoicePlugin extends JavaPlugin {
    private VoiceBridge voiceBridge;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getLogger().info("Tuff Voice foundation loaded.");

        BukkitVoicechatService service = getServer().getServicesManager()
                .load(BukkitVoicechatService.class);

        if (service == null) {
            getLogger().warning("Simple Voice Chat API not found. Java voice bridge is inactive.");
            getLogger().warning("Install and enable the Simple Voice Chat Paper plugin.");
            return;
        }

        voiceBridge = new VoiceBridge(this);
        service.registerPlugin(voiceBridge);
        getLogger().info("Registered with the Simple Voice Chat API.");
    }

    @Override
    public void onDisable() {
        if (voiceBridge != null) {
            voiceBridge.shutdown();
        }
    }
}