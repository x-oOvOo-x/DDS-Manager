package ddsmanager.service;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import ddsmanager.DdsManagerPlugin;
import ddsmanager.util.ServerLabelFormatter;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Local-only MCDR control channel. Only fixed lifecycle actions are accepted. */
public final class ServerLifecycleService implements AutoCloseable {
    private static final int PROTOCOL = 1;
    private static final String DISCOVERY_FILE_NAME = "dds-manager-mcdr-bridge.json";
    private static final long HEARTBEAT_TIMEOUT_MS = 30_000L;

    private final DdsManagerPlugin plugin;
    private final Gson gson = new Gson();
    private final Map<String, Agent> agents = new ConcurrentHashMap<>();
    private final Map<String, State> states = new ConcurrentHashMap<>();
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();
    private final Map<String, Operation> active = new ConcurrentHashMap<>();
    private final Map<String, ScheduledTask> startupTimeouts = new ConcurrentHashMap<>();
    private final java.util.Set<String> maintenance = ConcurrentHashMap.newKeySet();
    private final java.util.Set<String> verifying = ConcurrentHashMap.newKeySet();
    private final java.util.Set<String> notifyReady = ConcurrentHashMap.newKeySet();
    private final ExecutorService clients = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "dds-manager-mcdr-client");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean closed = new AtomicBoolean();
    private final String authToken = createAuthToken();
    private volatile ServerSocket listener;
    private volatile Path discoveryFile;

    public ServerLifecycleService(DdsManagerPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        if (!plugin.config().serverLifecycle.enabled) return;
        ServerSocket socket = null;
        try {
            socket = bindBridgeSocket();
            listener = socket;
            publishDiscoveryFile(socket.getLocalPort());
            Thread thread = new Thread(this::acceptLoop, "dds-manager-mcdr-accept");
            thread.setDaemon(true);
            thread.start();
            plugin.logger().info("DDS MCDR bridge listening on 127.0.0.1:{} (dynamically assigned)", socket.getLocalPort());
        } catch (IOException e) {
            if (socket != null) {
                try { socket.close(); } catch (IOException ignored) {}
            }
            listener = null;
            deleteDiscoveryFile();
            plugin.logger().error("Unable to start the local DDS MCDR bridge", e);
        }
    }

    public boolean isMaintenance(String name) { return name != null && maintenance.contains(key(name)); }
    public boolean isAgentConnected(String name) { return name != null && agents.containsKey(key(name)); }

    public Component serverName(String name) {
        String label = plugin.config().presence.serverLabels.get(name);
        TextColor color = label == null ? NamedTextColor.AQUA : ServerLabelFormatter.render(label, NamedTextColor.AQUA)
                .children().stream().map(Component::color).filter(c -> c != null && !c.equals(NamedTextColor.WHITE)
                        && !c.equals(NamedTextColor.GRAY) && !c.equals(NamedTextColor.DARK_GRAY)).findFirst().orElse(NamedTextColor.AQUA);
        return Component.text(name, color);
    }

    public Component statusComponent(CommandSource source, String name) {
        String key = key(name);
        Pending item = pending.get(key);
        State state = states.getOrDefault(key, State.UNKNOWN);
        String status = !isAgentConnected(name) ? "unmanaged" : item != null
                ? (item.operation() == Operation.RESTART ? "pending-restart" : "pending-stop")
                : active.get(key) == Operation.RESTART && state != State.FAILED && state != State.ONLINE ? "restarting"
                : state.name().toLowerCase(Locale.ROOT);
        return Component.text(plugin.language().format(source, "lifecycle.ui.status." + status), statusColor(status));
    }

    static NamedTextColor statusColor(String status) {
        return switch (status) {
            case "online" -> NamedTextColor.GREEN;
            case "starting", "restarting", "pending-restart", "pending-stop" -> NamedTextColor.YELLOW;
            case "stopping" -> NamedTextColor.GOLD;
            case "failed" -> NamedTextColor.RED;
            default -> NamedTextColor.GRAY;
        };
    }

    public Component notice(CommandSource source, String name, String event, Object... pairs) {
        return Component.text("[DDS] ", NamedTextColor.AQUA).append(serverName(name)).append(Component.space())
                .append(plugin.language().styled(source, "lifecycle.ui." + event, pairs));
    }

    private Component failure(CommandSource source, String name, String reason) {
        Component message = notice(source, name, "failed");
        if (plugin.access().canManage(source, "dds-manager.server.lifecycle.manage")) {
            Component detail = source instanceof Player
                    ? Component.text(plugin.language().format(source, "lifecycle.ui.details"), NamedTextColor.GRAY)
                        .hoverEvent(HoverEvent.showText(Component.text(reason, NamedTextColor.GRAY)))
                    : Component.text(reason, NamedTextColor.GRAY);
            message = message.append(Component.space()).append(detail);
        }
        return message;
    }

    private void reportFailure(CommandSource source, String name, String reason) {
        plugin.logger().warn("MCDR operation failed for {}: {}", name, reason);
        if (!(source instanceof Player player) || plugin.proxy().getPlayer(player.getUniqueId()).orElse(null) == player)
            source.sendMessage(failure(source, name, reason));
        broadcast(name, "failed", false, source, false);
    }

    public synchronized void requestStart(CommandSource source, String name) {
        String key = key(name);
        Agent agent = agents.get(key);
        if (agent == null) {
            source.sendMessage(plugin.language().error(source, "lifecycle.agent-offline", "server", name));
            return;
        }
        State state = states.getOrDefault(key, State.UNKNOWN);
        if (state == State.ONLINE || state == State.STARTING || state == State.STOPPING) {
            source.sendMessage(plugin.language().error(source, "lifecycle.invalid-start", "server", name));
            return;
        }
        states.put(key, State.STARTING);
        active.put(key, Operation.START);
        scheduleStartupTimeout(name);
        notifyReady.add(key);
        broadcast(name, "starting", false, source, true);
        sendCommand(agent, "START").whenComplete((result, error) -> {
            if (error != null || result == null || !result.accepted()) {
                cancelStartupTimeout(key);
                states.put(key, State.OFFLINE);
                active.remove(key);
                notifyReady.remove(key);
                reportFailure(source, name, error == null ? result == null ? "No MCDR response" : result.message() : safeError(error));
            } else {
                plugin.audit().record(source, "SERVER_START", name);
            }
        });
    }

    public synchronized void requestStopOrRestart(CommandSource source, String name, boolean restart, int seconds) {
        String key = key(name);
        if (!agents.containsKey(key)) {
            source.sendMessage(plugin.language().error(source, "lifecycle.agent-offline", "server", name));
            return;
        }
        if (states.getOrDefault(key, State.UNKNOWN) != State.ONLINE) {
            source.sendMessage(plugin.language().error(source, "lifecycle.not-online", "server", name));
            return;
        }
        if (pending.containsKey(key) || maintenance.contains(key) || active.containsKey(key)) {
            source.sendMessage(plugin.language().error(source, "lifecycle.operation-pending", "server", name));
            return;
        }

        Operation operation = restart ? Operation.RESTART : Operation.STOP;
        UUID ticket = UUID.randomUUID();
        maintenance.add(key);
        if (seconds == 0) {
            pending.put(key, new Pending(operation, source, ticket, null));
            executePending(name, ticket);
        } else {
            ScheduledTask task = plugin.proxy().getScheduler().buildTask(plugin, () -> executePending(name, ticket))
                    .delay(seconds, TimeUnit.SECONDS).schedule();
            pending.put(key, new Pending(operation, source, ticket, task));
            broadcast(name, restart ? "restart-countdown" : "stop-countdown", true, source, true,
                    "seconds", Integer.toString(seconds));
        }
        plugin.audit().record(source, restart ? "SERVER_RESTART_SCHEDULED" : "SERVER_STOP_SCHEDULED",
                name + "; seconds=" + seconds);
    }

    public synchronized void cancel(CommandSource source, String name) {
        String key = key(name);
        Pending item = pending.remove(key);
        if (item == null) {
            source.sendMessage(plugin.language().error(source, "lifecycle.no-pending", "server", name));
            return;
        }
        if (item.task() != null) item.task().cancel();
        maintenance.remove(key);
        broadcast(name, "cancelled", true, source, true);
        plugin.audit().record(source, "SERVER_OPERATION_CANCELLED", name);
    }

    private synchronized void executePending(String name, UUID ticket) {
        String key = key(name);
        Pending item = pending.get(key);
        if (item == null || !item.ticket().equals(ticket)) return;
        pending.remove(key);
        CommandSource source = item.source();
        if (!plugin.access().canManage(source, "dds-manager.server.lifecycle.manage")
                || source instanceof Player player && plugin.proxy().getPlayer(player.getUniqueId()).orElse(null) != player) {
            maintenance.remove(key);
            plugin.audit().record(source, "SERVER_OPERATION_DENIED", name + "; permission or session changed");
            broadcastOther(name, "cancelled");
            return;
        }
        Agent agent = agents.get(key);
        RegisteredServer server = plugin.proxy().getServer(name).orElse(null);
        if (agent == null || server == null) {
            maintenance.remove(key);
            reportFailure(source, name, "MCDR or registered backend unavailable");
            return;
        }
        if (!server.getPlayersConnected().isEmpty()) {
            maintenance.remove(key);
            broadcast(name, "players-present", true, source, true, "players", server.getPlayersConnected().size());
            return;
        }

        active.put(key, item.operation());
        states.put(key, State.STOPPING);
        if (item.operation() == Operation.RESTART) notifyReady.add(key);
        if (item.task() == null) broadcast(name, "stopping", true, source, true);
        String action = item.operation() == Operation.RESTART ? "RESTART" : "STOP";
        sendCommand(agent, action).whenComplete((result, error) -> {
            if (error != null || result == null || !result.accepted()) {
                active.remove(key);
                maintenance.remove(key);
                states.put(key, State.ONLINE);
                notifyReady.remove(key);
                reportFailure(source, name, error == null ? result == null ? "No MCDR response" : result.message() : safeError(error));
            } else if (item.operation() == Operation.RESTART) {
                scheduleStartupTimeout(name);
            }
        });
    }

    private void acceptLoop() {
        while (!closed.get()) {
            try {
                Socket socket = listener.accept();
                clients.execute(() -> handleClient(socket));
            } catch (IOException e) {
                if (!closed.get()) plugin.logger().warn("MCDR bridge accept failed: {}", e.getMessage());
            }
        }
    }

    private void handleClient(Socket socket) {
        Agent agent = null;
        try (socket) {
            socket.setKeepAlive(true);
            socket.setSoTimeout(15_000);
            BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
            String line = reader.readLine();
            if (line == null) return;
            JsonObject hello = JsonParser.parseString(line).getAsJsonObject();
            if (!"hello".equals(string(hello, "type")) || integer(hello, "protocol", -1) != PROTOCOL) {
                send(writer, packet("type", "reject", "reason", "Unsupported bridge protocol"));
                return;
            }
            if (!MessageDigest.isEqual(authToken.getBytes(StandardCharsets.UTF_8),
                    string(hello, "token").getBytes(StandardCharsets.UTF_8))) {
                send(writer, packet("type", "reject", "reason", "Invalid bridge authentication token"));
                return;
            }

            int port = integer(hello, "serverPort", 0);
            String name = resolveServer(port, string(hello, "serverIp"));
            if (name == null) {
                send(writer, packet("type", "reject", "reason",
                        "Could not uniquely match server.properties port " + port + " to a Velocity backend"));
                return;
            }

            agent = new Agent(name, socket, writer);
            Agent old = agents.put(key(name), agent);
            if (old != null) old.close();
            send(writer, packet("type", "welcome", "server", name));
            updateInitialState(name, agent, bool(hello, "running"), bool(hello, "startup"));
            plugin.logger().info("MCDR bridge connected: {} (port {})", name, port);

            while (!closed.get() && !socket.isClosed()) {
                try {
                    line = reader.readLine();
                } catch (SocketTimeoutException timeout) {
                    if (System.currentTimeMillis() - agent.lastHeartbeat > HEARTBEAT_TIMEOUT_MS) break;
                    continue;
                }
                if (line == null) break;
                agent.handle(JsonParser.parseString(line).getAsJsonObject());
            }
        } catch (Exception e) {
            if (!closed.get()) plugin.logger().debug("MCDR bridge client disconnected: {}", e.getMessage());
        } finally {
            if (agent != null) disconnect(agent);
        }
    }

    private String resolveServer(int port, String serverIp) {
        if (port < 1 || port > 65535) return null;
        List<RegisteredServer> candidates = plugin.proxy().getAllServers().stream()
                .filter(s -> s.getServerInfo().getAddress().getPort() == port).toList();
        if (serverIp != null && !serverIp.isBlank() && !wildcard(serverIp)) {
            String expected = normalizeHost(serverIp);
            List<RegisteredServer> exact = candidates.stream().filter(s -> {
                String actual = normalizeHost(s.getServerInfo().getAddress().getHostString());
                return actual.equals(expected) || loopback(actual) && loopback(expected);
            }).toList();
            if (exact.size() == 1) return exact.get(0).getServerInfo().getName();
            if (exact.size() > 1) return null;
        }
        return candidates.size() == 1 ? candidates.get(0).getServerInfo().getName() : null;
    }

    private void updateInitialState(String name, Agent agent, boolean running, boolean startup) {
        if (!current(name, agent)) return;
        if (!running) states.put(key(name), State.OFFLINE);
        else if (!startup) states.put(key(name), State.STARTING);
        else {
            states.put(key(name), State.STARTING);
            verifyOnline(name, agent, false, 0);
        }
    }

    private synchronized void disconnect(Agent agent) {
        String key = key(agent.name);
        if (!agents.remove(key, agent)) return;
        agent.failPending("MCDR bridge disconnected");
        states.put(key, State.UNKNOWN);
        maintenance.remove(key);
        Pending pendingOperation = pending.remove(key);
        if (pendingOperation != null && pendingOperation.task() != null) pendingOperation.task().cancel();
        active.remove(key);
        cancelStartupTimeout(key);
        verifying.remove(key);
        notifyReady.remove(key);
        plugin.logger().warn("MCDR bridge disconnected: {}", agent.name);
    }

    private void heartbeat(Agent agent, boolean running, boolean startup) {
        String key = key(agent.name);
        if (!current(agent.name, agent)) return;
        State state = states.getOrDefault(key, State.UNKNOWN);
        if (!running) {
            // A heartbeat queued before a START command can still report the old stopped process.
            if (state == State.STARTING && active.get(key) == Operation.START) return;
            if (state == State.ONLINE || state == State.STOPPING || state == State.STARTING) {
                transitionOffline(agent.name);
            }
        } else if (state == State.STOPPING) {
            // Do not let an old running heartbeat announce readiness during shutdown.
            return;
        } else if (!startup) {
            if (states.put(key, State.STARTING) == State.OFFLINE) notifyReady.add(key);
        } else if (states.getOrDefault(key, State.UNKNOWN) != State.ONLINE) {
            verifyOnline(agent.name, agent, false, 0);
        }
    }

    private void event(Agent agent, JsonObject packet) {
        if (!current(agent.name, agent)) return;
        String key = key(agent.name);
        switch (string(packet, "event").toUpperCase(Locale.ROOT)) {
            case "STARTING" -> {
                states.put(key, State.STARTING);
                notifyReady.add(key);
                scheduleStartupTimeout(agent.name);
            }
            case "STOPPING" -> states.put(key, State.STOPPING);
            case "OFFLINE" -> {
                int returnCode = integer(packet, "returnCode", 0);
                if (returnCode != 0) {
                    plugin.logger().warn("MCDR backend {} exited with code {}", agent.name, returnCode);
                    startupFailed(agent.name);
                } else {
                    transitionOffline(agent.name);
                }
            }
            case "FAILED" -> {
                plugin.logger().warn("MCDR backend {} reported a failure: {}", agent.name, string(packet, "message"));
                startupFailed(agent.name);
            }
            case "ONLINE" -> verifyOnline(agent.name, agent, true, 0);
            default -> plugin.logger().debug("Ignoring unknown MCDR lifecycle event from {}", agent.name);
        }
    }

    static boolean transition(Map<String, State> states, String key, State next) {
        return states.put(key, next) != next;
    }

    private void transitionOffline(String name) {
        if (transition(states, key(name), State.OFFLINE)) offline(name);
    }

    private void offline(String name) {
        String key = key(name);
        cancelStartupTimeout(key);
        if (active.get(key) == Operation.RESTART) {
            notifyReady.add(key);
            broadcastOther(name, "restarting");
            return;
        }
        active.remove(key);
        maintenance.remove(key);
        notifyReady.remove(key);
        broadcastOther(name, "stopped");
    }

    private void verifyOnline(String name, Agent agent, boolean notify, int attempt) {
        String key = key(name);
        if (!current(name, agent) || states.get(key) == State.ONLINE || states.get(key) == State.STOPPING) return;
        if (notify) notifyReady.add(key);
        if (!verifying.add(key)) return;
        RegisteredServer server = plugin.proxy().getServer(name).orElse(null);
        if (server == null) {
            verifying.remove(key);
            startupFailed(name);
            return;
        }
        server.ping().orTimeout(5, TimeUnit.SECONDS).whenComplete((ping, error) -> {
            if (!current(name, agent)) {
                verifying.remove(key);
                return;
            }
            if (error == null) {
                if (states.get(key) == State.STOPPING) {
                    verifying.remove(key);
                    return;
                }
                boolean changed = transition(states, key, State.ONLINE);
                verifying.remove(key);
                cancelStartupTimeout(key);
                maintenance.remove(key);
                active.remove(key);
                if (notifyReady.remove(key) && changed) broadcastReady(name);
            } else if (attempt < 9) {
                verifying.remove(key);
                plugin.proxy().getScheduler().buildTask(plugin,
                        () -> verifyOnline(name, agent, false, attempt + 1)).delay(2, TimeUnit.SECONDS).schedule();
            } else {
                verifying.remove(key);
                startupFailed(name);
            }
        });
    }

    private void scheduleStartupTimeout(String name) {
        String key = key(name);
        cancelStartupTimeout(key);
        ScheduledTask task = plugin.proxy().getScheduler().buildTask(plugin, () -> {
            if (states.getOrDefault(key, State.UNKNOWN) != State.ONLINE) startupFailed(name);
        }).delay(plugin.config().serverLifecycle.startupTimeoutSeconds, TimeUnit.SECONDS).schedule();
        startupTimeouts.put(key, task);
    }

    private void cancelStartupTimeout(String key) {
        ScheduledTask task = startupTimeouts.remove(key);
        if (task != null) task.cancel();
    }

    private void startupFailed(String name) {
        String key = key(name);
        boolean changed = transition(states, key, State.FAILED);
        maintenance.remove(key);
        active.remove(key);
        notifyReady.remove(key);
        cancelStartupTimeout(key);
        if (changed) broadcastOther(name, "failed");
    }

    private CompletableFuture<CommandResult> sendCommand(Agent agent, String action) {
        String id = UUID.randomUUID().toString();
        CompletableFuture<CommandResult> result = new CompletableFuture<>();
        agent.pending.put(id, result);
        try {
            agent.send(packet("type", "command", "id", id, "action", action));
        } catch (IOException e) {
            agent.pending.remove(id);
            result.completeExceptionally(e);
            return result;
        }
        result.orTimeout(10, TimeUnit.SECONDS).whenComplete((value, error) -> agent.pending.remove(id));
        return result;
    }

    private void broadcastOther(String target, String event, Object... pairs) {
        broadcast(target, event, false, null, false, pairs);
    }

    private void broadcast(String target, String event, boolean includeTarget, CommandSource source, boolean includeSource, Object... pairs) {
        plugin.proxy().getScheduler().buildTask(plugin, () -> {
            if (includeSource && source != null && !(source instanceof Player))
                source.sendMessage(notice(source, target, event, pairs));
            for (Player player : plugin.proxy().getAllPlayers()) {
                boolean initiator = source instanceof Player initiatorPlayer && initiatorPlayer.getUniqueId().equals(player.getUniqueId());
                String current = player.getCurrentServer().map(c -> c.getServerInfo().getName()).orElse("");
                if (shouldNotify(initiator, includeSource, current.equalsIgnoreCase(target), includeTarget))
                    player.sendMessage(notice(player, target, event, pairs));
            }
        }).schedule();
    }

    static boolean shouldNotify(boolean initiator, boolean includeSource, boolean onTarget, boolean includeTarget) {
        return initiator ? includeSource : includeTarget || !onTarget;
    }

    private void broadcastReady(String name) {
        plugin.proxy().getScheduler().buildTask(plugin, () -> {
            for (Player player : plugin.proxy().getAllPlayers()) {
                String current = player.getCurrentServer().map(c -> c.getServerInfo().getName()).orElse("");
                if (current.equalsIgnoreCase(name)) continue;
                Component message = notice(player, name, "ready");
                var profile = plugin.sessions().get(player).orElse(null);
                boolean allowed = !plugin.config().features.whitelist || profile != null && plugin.access().canAccess(player, profile, name);
                if (allowed) {
                    Component button = Component.text(plugin.language().format(player, "lifecycle.ui.join"), NamedTextColor.AQUA)
                            .clickEvent(ClickEvent.runCommand("/server " + name));
                    message = message.append(Component.space()).append(button);
                }
                player.sendMessage(message);
            }
        }).schedule();
    }

    private boolean current(String name, Agent agent) { return agents.get(key(name)) == agent; }

    private static String key(String name) { return name == null ? "" : name.trim().toLowerCase(Locale.ROOT); }
    private static String normalizeHost(String host) {
        String value = host == null ? "" : host.trim().toLowerCase(Locale.ROOT);
        if (value.startsWith("[") && value.endsWith("]")) value = value.substring(1, value.length() - 1);
        return loopback(value) ? "loopback" : value;
    }
    private static boolean loopback(String host) {
        return host.equals("localhost") || host.equals("127.0.0.1") || host.equals("::1") || host.equals("loopback");
    }
    private static boolean wildcard(String host) {
        return host.isBlank() || host.equals("0.0.0.0") || host.equals("::");
    }
    private static String string(JsonObject object, String name) {
        return object.has(name) && !object.get(name).isJsonNull() ? object.get(name).getAsString() : "";
    }
    private static int integer(JsonObject object, String name, int fallback) {
        try { return object.has(name) ? object.get(name).getAsInt() : fallback; }
        catch (RuntimeException ignored) { return fallback; }
    }
    private static boolean bool(JsonObject object, String name) {
        try { return object.has(name) && object.get(name).getAsBoolean(); }
        catch (RuntimeException ignored) { return false; }
    }
    private static JsonObject packet(String... values) {
        JsonObject object = new JsonObject();
        for (int i = 0; i + 1 < values.length; i += 2) object.addProperty(values[i], values[i + 1]);
        return object;
    }
    private void send(BufferedWriter writer, JsonObject object) throws IOException {
        writer.write(gson.toJson(object));
        writer.newLine();
        writer.flush();
    }
    private static String safeError(Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null) cause = cause.getCause();
        return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
    }

    private ServerSocket bindBridgeSocket() throws IOException {
        java.util.Set<Integer> backendPorts = plugin.proxy().getAllServers().stream()
                .map(server -> server.getServerInfo().getAddress().getPort())
                .collect(java.util.stream.Collectors.toSet());

        for (int attempt = 0; attempt < 32; attempt++) {
            ServerSocket socket = new ServerSocket();
            try {
                socket.setReuseAddress(false);
                socket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
                if (!backendPorts.contains(socket.getLocalPort())) return socket;
            } catch (IOException e) {
                try { socket.close(); } catch (IOException ignored) {}
                throw e;
            }
            socket.close();
        }
        throw new IOException("Unable to allocate a local bridge port outside the configured Velocity backend ports");
    }

    private void publishDiscoveryFile(int port) throws IOException {
        Path directory = Path.of(System.getProperty("java.io.tmpdir"));
        Path target = directory.resolve(DISCOVERY_FILE_NAME);
        Path temporary = Files.createTempFile(directory, "dds-manager-mcdr-", ".tmp");
        JsonObject discovery = new JsonObject();
        discovery.addProperty("protocol", PROTOCOL);
        discovery.addProperty("host", "127.0.0.1");
        discovery.addProperty("port", port);
        discovery.addProperty("token", authToken);
        try {
            Files.writeString(temporary, gson.toJson(discovery), StandardCharsets.UTF_8);
            try {
                Files.setPosixFilePermissions(temporary, java.util.Set.of(
                        java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                        java.nio.file.attribute.PosixFilePermission.OWNER_WRITE));
            } catch (UnsupportedOperationException ignored) {
                // Windows ACLs inherit from the user's temporary directory.
            } catch (IOException ignored) {
                // Keep the OS-created temporary-file permissions if POSIX chmod is unavailable.
            }
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException | FileAlreadyExistsException ignored) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
            discoveryFile = target;
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private void deleteDiscoveryFile() {
        Path file = discoveryFile;
        if (file == null) return;
        try {
            if (Files.exists(file)) {
                JsonObject current = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
                if (MessageDigest.isEqual(authToken.getBytes(StandardCharsets.UTF_8),
                        string(current, "token").getBytes(StandardCharsets.UTF_8))) {
                    Files.deleteIfExists(file);
                }
            }
        } catch (Exception e) {
            plugin.logger().debug("Unable to clean up DDS MCDR discovery file: {}", e.getMessage());
        } finally {
            discoveryFile = null;
        }
    }

    private static String createAuthToken() {
        byte[] token = new byte[32];
        new SecureRandom().nextBytes(token);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(token);
    }

    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        try { if (listener != null) listener.close(); } catch (IOException ignored) {}
        deleteDiscoveryFile();
        agents.values().forEach(Agent::close);
        agents.clear();
        pending.values().forEach(p -> { if (p.task() != null) p.task().cancel(); });
        pending.clear();
        startupTimeouts.values().forEach(ScheduledTask::cancel);
        startupTimeouts.clear();
        clients.shutdownNow();
    }

    enum State { UNKNOWN, OFFLINE, STARTING, ONLINE, STOPPING, FAILED }
    private enum Operation { START, STOP, RESTART }
    private record Pending(Operation operation, CommandSource source, UUID ticket, ScheduledTask task) {}
    private record CommandResult(boolean accepted, String message) {}

    private final class Agent {
        private final String name;
        private final Socket socket;
        private final BufferedWriter writer;
        private final Map<String, CompletableFuture<CommandResult>> pending = new ConcurrentHashMap<>();
        private volatile long lastHeartbeat = System.currentTimeMillis();

        private Agent(String name, Socket socket, BufferedWriter writer) {
            this.name = name;
            this.socket = socket;
            this.writer = writer;
        }

        private void handle(JsonObject packet) {
            switch (string(packet, "type")) {
                case "heartbeat" -> {
                    lastHeartbeat = System.currentTimeMillis();
                    heartbeat(this, bool(packet, "running"), bool(packet, "startup"));
                }
                case "event" -> event(this, packet);
                case "result" -> {
                    CompletableFuture<CommandResult> future = pending.remove(string(packet, "id"));
                    if (future != null) future.complete(new CommandResult(bool(packet, "accepted"), string(packet, "message")));
                }
                default -> plugin.logger().debug("Ignoring unknown MCDR bridge packet from {}", name);
            }
        }

        private synchronized void send(JsonObject packet) throws IOException {
            writer.write(gson.toJson(packet));
            writer.newLine();
            writer.flush();
        }

        private void failPending(String reason) {
            pending.values().forEach(future -> future.completeExceptionally(new IOException(reason)));
            pending.clear();
        }

        private void close() {
            failPending("MCDR bridge connection closed");
            try { socket.close(); } catch (IOException ignored) {}
        }
    }
}
