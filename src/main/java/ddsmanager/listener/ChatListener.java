package ddsmanager.listener;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.player.PlayerChatEvent;
import ddsmanager.DdsManagerPlugin;

public final class ChatListener {
    private final DdsManagerPlugin plugin;
    public ChatListener(DdsManagerPlugin plugin) { this.plugin = plugin; }

    @Subscribe(priority = Short.MIN_VALUE)
    public void onChat(PlayerChatEvent event) {
        if (!event.getResult().isAllowed()) return;
        var player = event.getPlayer();
        var profile = plugin.sessions().get(player).orElse(null);
        if (profile == null) return;
        String server = player.getCurrentServer().map(c -> c.getServerInfo().getName()).orElse("proxy");
        if (plugin.config().features.chatLog) {
            plugin.chatLog().append(server, player.getUsername(), profile.channel, event.getMessage());
        }
        String message = event.getResult().getMessage().orElse(event.getMessage());
        plugin.chatBridge().bridge(player, message);
        plugin.mentions().notify(player, message);
        // Do not cancel or rewrite the original PlayerChatEvent; preserve signed chat on the backend.
    }
}
