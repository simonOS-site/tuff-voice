package xyz.tuffvoice.paper;

import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Initial SVC API integration.
 *
 * This registers correctly with the SVC plugin API and observes Java microphone
 * packets. The gateway transport and reverse audio path are deliberately not
 * enabled until pairing, TLS, codec framing and server-side proximity checks
 * are implemented together.
 */
public final class VoiceBridge implements VoicechatPlugin {
    private final TuffVoicePlugin plugin;
    private final AtomicBoolean active = new AtomicBoolean(true);
    private volatile VoicechatApi api;

    public VoiceBridge(TuffVoicePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getPluginId() {
        return "tuff_voice";
    }

    @Override
    public void initialize(VoicechatApi api) {
        this.api = api;
        plugin.getLogger().info("Simple Voice Chat API initialized.");
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(MicrophonePacketEvent.class, event -> {
            if (!active.get() || event.getSenderConnection() == null) {
                return;
            }

            // The event contains the Java player's Opus frame. Do not forward it
            // until an authenticated gateway session is available.
            byte[] opusFrame = event.getPacket().getOpusEncodedData();
            if (opusFrame == null || opusFrame.length == 0) {
                return;
            }
            // TODO: publish frame to the authenticated gateway with UUID,
            // sequence number, and server-authoritative proximity metadata.
        });
    }

    public void shutdown() {
        active.set(false);
        api = null;
    }
}