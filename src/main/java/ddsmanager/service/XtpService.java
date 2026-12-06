package ddsmanager.service;

import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.ServerConnection;
import ddsmanager.DdsManagerPlugin;
import ddsmanager.config.PluginConfig;
import ddsmanager.data.PlayerProfile;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * XTP uses ordinary server access, then performs the configured teleport on the destination.
 * 先按原有准入规则切服，再由目标服执行普通 TP 或 Camera TP。
 * 代理独占通道、目标授权与请求回执；仅限仅代理可连接的后端网络。
 */
public final class XtpService {
    public static final MinecraftChannelIdentifier CHANNEL = MinecraftChannelIdentifier.create("ddsmanager", "xtp");
    private final DdsManagerPlugin plugin;
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> busyActors = new ConcurrentHashMap<>();

    public XtpService(DdsManagerPlugin plugin) { this.plugin = plugin; }

    public void register() { plugin.proxy().getChannelRegistrar().register(CHANNEL); }

    public void request(Player actor, String playerName) {
        if (!plugin.config().crossServerTeleport.enabled) {
            feedback(actor, "跨服 TP 未启用 | XTP is disabled", true);
            return;
        }
        if (playerName == null || !playerName.matches("[A-Za-z0-9_]{3,16}")) {
            feedback(actor, "用法：/xtp <玩家> | Usage: /xtp <player>", true);
            return;
        }
        Player target = plugin.proxy().getAllPlayers().stream()
                .filter(p -> p.getUsername().equalsIgnoreCase(playerName)).findFirst().orElse(null);
        if (target == null) {
            feedback(actor, "当前 Velocity 未找到在线真人 " + playerName
                    + "（不含后端假人或其他代理的玩家） | Player not connected to this proxy", true);
            return;
        }
        if (target == actor) {
            feedback(actor, "不能传送到自己 | Cannot teleport to yourself", true);
            return;
        }
        RegisteredServer destination = target.getCurrentServer().map(ServerConnection::getServer).orElse(null);
        if (destination == null) {
            feedback(actor, "目标玩家正在切服，请稍后重试 | Target is switching servers", true);
            return;
        }
        String serverName = destination.getServerInfo().getName();
        PluginConfig.CrossServerTeleport config = plugin.config().crossServerTeleport;
        PluginConfig.CrossServerTeleport.Policy policy = config.policyFor(serverName);
        if (policy == PluginConfig.CrossServerTeleport.Policy.DENY) {
            feedback(actor, "目标服未开放跨服 TP | XTP is disabled on destination", true);
            return;
        }
        PlayerProfile profile = plugin.sessions().get(actor).orElse(null);
        if (!plugin.access().canAccess(actor, profile, serverName)) {
            feedback(actor, "无权进入目标服务器 | Destination access denied", true);
            return;
        }
        UUID actorId = actor.getUniqueId();
        UUID requestId = UUID.randomUUID();
        if (busyActors.putIfAbsent(actorId, requestId) != null) {
            feedback(actor, "已有跨服 TP 请求正在进行 | XTP already in progress", true);
            return;
        }
        Pending item = new Pending(requestId, actor, target.getUniqueId(), serverName, policy);
        pending.put(requestId, item);
        plugin.proxy().getScheduler().buildTask(plugin, () -> finish(item, false, "跨服 TP 未获目标服确认 | XTP timed out"))
                .delay(8, TimeUnit.SECONDS).schedule();

        ServerConnection current = actor.getCurrentServer().orElse(null);
        if (current != null && current.getServer().equals(destination)) {
            transmit(item);
            return;
        }
        actor.createConnectionRequest(destination).connect().whenComplete((result, error) -> {
            if (!pending.containsKey(requestId)) return;
            if (error != null || result == null || !result.isSuccessful()) {
                finish(item, false, "切换目标服务器失败 | Cannot connect to destination");
                return;
            }
            transmit(item);
        });
    }

    private void transmit(Pending item) {
        if (pending.get(item.id) != item || !item.actor.isActive()) {
            finish(item, false, "玩家已断线或请求失效 | Player disconnected");
            return;
        }
        ServerConnection connection = item.actor.getCurrentServer().orElse(null);
        Player target = plugin.proxy().getPlayer(item.target).orElse(null);
        if (connection == null || !connection.getServerInfo().getName().equalsIgnoreCase(item.server)
                || target == null || target.getCurrentServer().isEmpty()
                || !target.getCurrentServer().get().getServerInfo().getName().equalsIgnoreCase(item.server)
                || !plugin.config().crossServerTeleport.enabled
                || plugin.config().crossServerTeleport.policyFor(item.server) != item.policy
                || !plugin.access().canAccess(item.actor, plugin.sessions().get(item.actor).orElse(null), item.server)) {
            finish(item, false, "目标玩家状态已变化或权限失效 | Target or access changed");
            return;
        }
        item.connection = connection;
        long now = System.currentTimeMillis();
        byte[] packet = item.policy == PluginConfig.CrossServerTeleport.Policy.SPECTATOR
                ? XtpWire.cameraRequest(item.id, item.actor.getUniqueId(), item.target, now)
                : XtpWire.request(item.id, item.actor.getUniqueId(), item.target, now);
        if (!connection.sendPluginMessage(CHANNEL, packet))
            finish(item, false, "目标服未接收跨服 TP 请求 | Backend did not accept XTP packet");
    }

    /** All traffic on this channel is consumed, including client forgeries. */
    public void handle(PluginMessageEvent event) {
        if (!CHANNEL.equals(event.getIdentifier())) return;
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        if (!(event.getSource() instanceof ServerConnection server)) return;
        XtpWire.Ack normal = XtpWire.readAck(event.getData());
        XtpWire.Ack camera = XtpWire.readCameraAck(event.getData());
        XtpWire.Ack ack = normal != null ? normal : camera;
        if (ack == null) return;
        Pending item = pending.get(ack.requestId());
        if (item == null || item.connection != server
                || item.actor.getCurrentServer().orElse(null) != server
                || (camera != null) != (item.policy == PluginConfig.CrossServerTeleport.Policy.SPECTATOR)) return;
        String message = switch (ack.status()) {
            case 0 -> camera != null
                    ? "已通过 Camera 传送至目标玩家；/c 返回原位置 | Camera TP complete; /c to return"
                    : "已传送至目标玩家 | Teleported to player";
            case 1 -> "目标玩家已离线 | Target unavailable";
            case 2 -> camera != null
                    ? "目标服拒绝 Camera TP 或未启用 commandCamera | Camera request rejected"
                    : "目标服拒绝请求 | Backend authorization rejected";
            default -> "目标服无法完成传送 | Backend teleport failed";
        };
        finish(item, ack.succeeded(), message);
    }

    public void disconnect(Player actor) {
        UUID id = busyActors.get(actor.getUniqueId());
        if (id != null) {
            Pending item = pending.get(id);
            if (item != null && item.actor == actor) finish(item, false, null);
        }
    }
    public void close() {
        for (Pending item : pending.values()) finish(item, false, null);
    }

    private void finish(Pending item, boolean success, String message) {
        if (!pending.remove(item.id, item)) return;
        busyActors.remove(item.actor.getUniqueId(), item.id);
        if (message != null && item.actor.isActive()) feedback(item.actor, message, !success);
    }
    private static void feedback(Player actor, String text, boolean failure) {
        actor.sendMessage(Component.text(text, failure ? NamedTextColor.RED : NamedTextColor.GREEN));
    }

    private static final class Pending {
        private final UUID id, target;
        private final Player actor;
        private final String server;
        private final PluginConfig.CrossServerTeleport.Policy policy;
        private volatile ServerConnection connection;
        private Pending(UUID id, Player actor, UUID target, String server, PluginConfig.CrossServerTeleport.Policy policy) {
            this.id = id; this.actor = actor; this.target = target; this.server = server; this.policy = policy;
        }
    }
}
