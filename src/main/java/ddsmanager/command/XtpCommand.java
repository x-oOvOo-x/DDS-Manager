package ddsmanager.command;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import ddsmanager.config.PluginConfig;
import ddsmanager.data.PlayerProfile;
import java.util.List;
import java.util.Locale;
import ddsmanager.DdsManagerPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/** Cross-server teleport using ordinary access and the destination's configured TP mode. */
public final class XtpCommand implements SimpleCommand {
    private final DdsManagerPlugin plugin;
    public XtpCommand(DdsManagerPlugin plugin) { this.plugin = plugin; }

    @Override public void execute(Invocation invocation) {
        if (!(invocation.source() instanceof Player actor)) {
            invocation.source().sendMessage(Component.text("仅玩家可执行 /xtp | Players only", NamedTextColor.RED));
            return;
        }
        String[] args = invocation.arguments();
        if (args.length != 1) {
            actor.sendMessage(Component.text("用法：/xtp <玩家> | Usage: /xtp <player>", NamedTextColor.YELLOW));
            return;
        }
        plugin.xtp().request(actor, args[0]);
    }

    /** Show only currently reachable real Velocity players on enabled NORMAL or SPECTATOR destinations. */
    @Override public java.util.concurrent.CompletableFuture<List<String>> suggestAsync(Invocation invocation) {
        if (!(invocation.source() instanceof Player actor)
                || !plugin.config().crossServerTeleport.enabled) return java.util.concurrent.CompletableFuture.completedFuture(List.of());
        String[] args = invocation.arguments();
        if (args.length > 1) return java.util.concurrent.CompletableFuture.completedFuture(List.of());
        PlayerProfile profile = plugin.sessions().get(actor).orElse(null);
        String prefix = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        PluginConfig.CrossServerTeleport config = plugin.config().crossServerTeleport;
        return java.util.concurrent.CompletableFuture.completedFuture(plugin.proxy().getAllPlayers().stream()
                .filter(target -> target != actor)
                .filter(target -> target.getCurrentServer().map(connection -> {
                    String server = connection.getServerInfo().getName();
                    return config.policyFor(server) != PluginConfig.CrossServerTeleport.Policy.DENY
                            && plugin.access().canAccess(actor, profile, server);
                }).orElse(false))
                .map(Player::getUsername)
                .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .limit(100)
                .toList());
    }
}