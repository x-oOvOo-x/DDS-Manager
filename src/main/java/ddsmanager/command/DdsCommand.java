package ddsmanager.command;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import ddsmanager.DdsManagerPlugin;
import ddsmanager.data.BanEntry;
import ddsmanager.data.BanRepository;
import ddsmanager.data.PlayerProfile;
import ddsmanager.data.PlayerRepository;
import ddsmanager.service.AccessScopes;
import ddsmanager.util.Messages;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.CompletableFuture;

public final class DdsCommand implements SimpleCommand {
    private static final String GROUP_NAME_PATTERN = "[A-Za-z0-9_.-]{1,32}";
    private static final int WHITELIST_PAGE_SIZE = 10, BAN_PAGE_SIZE = 10;
    private final DdsManagerPlugin plugin;

    public DdsCommand(DdsManagerPlugin plugin) { this.plugin = plugin; }

    private Component i(CommandSource source, String key, Object... pairs) { return plugin.language().info(source, key, ddsmanager.i18n.LanguageService.vars(pairs)); }
    private Component ok(CommandSource source, String key, Object... pairs) { return plugin.language().success(source, key, ddsmanager.i18n.LanguageService.vars(pairs)); }
    private Component err(CommandSource source, String key, Object... pairs) { return plugin.language().error(source, key, ddsmanager.i18n.LanguageService.vars(pairs)); }
    private String tr(CommandSource source, String key, Object... pairs) { return plugin.language().format(source, key, pairs); }


    @Override public void execute(Invocation invocation) {
        String[] args = invocation.arguments();
        if (args.length == 0) { help(invocation.source()); return; }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "status" -> status(invocation.source());
            case "server" -> server(invocation.source(), args);
            case "xtp" -> xtp(invocation.source(), args);
            case "reload" -> reload(invocation.source());
            case "channel" -> channel(invocation.source(), args);
            case "mention" -> mention(invocation.source(), args);
            case "seen" -> seen(invocation.source(), args);
            case "player" -> player(invocation.source(), args);
            case "alert" -> alert(invocation.source(), args);
            case "ban" -> ban(invocation.source(), args);
            case "whitelist" -> whitelist(invocation.source(), args);
            case "group" -> group(invocation.source(), args);
            case "prepare", "confirm" -> confirm(invocation.source(), args);
            default -> help(invocation.source());
        }
    }

    private void status(CommandSource source) {
        if (!require(source, "dds-manager.status")) return;
        var f = plugin.config().features;
        source.sendMessage(i(source, "status.summary", "whitelist", f.whitelist, "lastServer", f.rememberLastServer,
                "chat", f.bridgeChat, "tab", f.syncTabList, "minimap", f.minimapWorldSync,
                "admins", plugin.config().administrators.size(), "groups", plugin.config().serverGroups.size(),
                "tasks", plugin.managementTasks().queuedTasks(), "logQueue", plugin.chatLog().queuedEntries(),
                "logDropped", plugin.chatLog().droppedEntries(), "auditDropped", plugin.audit().droppedEntries()));
        source.sendMessage(i(source, "ban.status", "count", plugin.bans().size(), "healthy", plugin.bans().healthy()));
    }

    /** Proxy server names are authoritative; unlisted targets stay denied. */
    private void xtp(CommandSource source, String[] args) {
        if (!require(source, "dds-manager.xtp.manage")) return;
        if (args.length == 1) {
            source.sendMessage(Messages.info("/dds xtp <server> normal|spectator|off"));
            for (String name : serverNames()) {
                var policy = plugin.config().crossServerTeleport.policyFor(name);
                source.sendMessage(Messages.info(name + ": " + (policy == ddsmanager.config.PluginConfig.CrossServerTeleport.Policy.DENY
                        ? "off" : policy.name().toLowerCase(Locale.ROOT))));
            }
            return;
        }
        if (args.length != 3) {
            source.sendMessage(Messages.info("Usage: /dds xtp <server> normal|spectator|off"));
            return;
        }
        String server = findRegisteredServerName(args[1]);
        if (server == null) {
            source.sendMessage(Messages.error("Unknown Velocity server: " + args[1]));
            return;
        }
        ddsmanager.config.PluginConfig.CrossServerTeleport.Policy policy;
        try {
            policy = "off".equalsIgnoreCase(args[2])
                    ? ddsmanager.config.PluginConfig.CrossServerTeleport.Policy.DENY
                    : ddsmanager.config.PluginConfig.CrossServerTeleport.Policy.valueOf(args[2].toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            source.sendMessage(Messages.error("Choose normal, spectator or off"));
            return;
        }
        plugin.updateConfig(config -> {
            if (policy == ddsmanager.config.PluginConfig.CrossServerTeleport.Policy.DENY)
                config.crossServerTeleport.destinations.remove(server);
            else config.crossServerTeleport.destinations.put(server, policy);
            config.crossServerTeleport.enabled = !config.crossServerTeleport.destinations.isEmpty();
        });
        plugin.audit().record(source, "XTP_POLICY_SET", server + "=" + policy.name());
        source.sendMessage(Messages.info("XTP " + server + ": "
                + (policy == ddsmanager.config.PluginConfig.CrossServerTeleport.Policy.DENY ? "off"
                   : policy.name().toLowerCase(Locale.ROOT))
                + (policy == ddsmanager.config.PluginConfig.CrossServerTeleport.Policy.SPECTATOR
                   ? " (Camera TP; normal server access required)" : "")));
    }

    private void server(CommandSource source, String[] args) {
        if (args.length >= 2 && Set.of("start", "stop", "restart", "cancel", "status", "list").contains(args[1].toLowerCase(Locale.ROOT))) {
            lifecycleServer(source, args);
            return;
        }
        if (!require(source, "dds-manager.server.view")) return;
        if (args.length >= 2) {
            var server = plugin.proxy().getAllServers().stream().filter(s -> s.getServerInfo().getName().equalsIgnoreCase(args[1])).findFirst().orElse(null);
            if (server == null) { source.sendMessage(err(source, "common.server-missing", "server", args[1])); return; }
            String name = server.getServerInfo().getName();
            source.sendMessage(serverRow(source, server));
            source.sendMessage(Component.text(tr(source, "lifecycle.ui.metadata",
                    "address", server.getServerInfo().getAddress(), "groups", groupsForServer(name),
                    "fallback", tr(source, name.equalsIgnoreCase(plugin.config().routing.fallbackServer) ? "common.yes" : "common.no")), NamedTextColor.GRAY)
                    .append(Component.text(" | ", NamedTextColor.DARK_GRAY)).append(bridgeDetail(source, name)));
            if (!server.getPlayersConnected().isEmpty()) {
                Component line = plugin.language().styled(source, "server.players");
                for (Player player : server.getPlayersConnected()) line = line.append(link(player.getUsername(), "/dds player " + player.getUsername(), tr(source, "common.player-detail-hover"))).append(Component.space());
                source.sendMessage(line);
            }
            return;
        }
        var servers = plugin.proxy().getAllServers().stream().sorted(Comparator.comparing(s -> s.getServerInfo().getName(), String.CASE_INSENSITIVE_ORDER)).toList();
        source.sendMessage(i(source, "server.summary", "count", servers.size(), "players", plugin.proxy().getPlayerCount()));
        for (var server : servers) source.sendMessage(serverRow(source, server));
    }

    private Component serverRow(CommandSource source, com.velocitypowered.api.proxy.server.RegisteredServer server) {
        String name = server.getServerInfo().getName();
        int count = server.getPlayersConnected().size();
        Component detail = Component.text(tr(source, "server.details", "server", name, "count", count,
                "address", server.getServerInfo().getAddress(), "groups", groupsForServer(name),
                "fallback", tr(source, name.equalsIgnoreCase(plugin.config().routing.fallbackServer) ? "common.yes" : "common.no")), NamedTextColor.GRAY)
                .append(Component.newline()).append(bridgeDetail(source, name));
        Component separator = Component.text(" | ", NamedTextColor.DARK_GRAY);
        return Component.empty().append(plugin.lifecycle().serverName(name).clickEvent(ClickEvent.runCommand("/dds server " + name))
                .hoverEvent(HoverEvent.showText(detail))).append(separator)
                .append(plugin.lifecycle().statusComponent(source, name)).append(separator)
                .append(Component.text(tr(source, "lifecycle.ui.players", "players", count),
                        count == 0 ? NamedTextColor.GRAY : NamedTextColor.WHITE));
    }

    private Component bridgeDetail(CommandSource source, String name) {
        return Component.text(tr(source, "lifecycle.ui.bridge", "agent",
                tr(source, plugin.lifecycle().isAgentConnected(name) ? "lifecycle.agent-connected" : "lifecycle.agent-disconnected")), NamedTextColor.GRAY);
    }

    private void lifecycleServer(CommandSource source, String[] args) {
        String action = args[1].toLowerCase(Locale.ROOT);
        if (action.equals("list")) {
            if (require(source, "dds-manager.server.view")) server(source, new String[]{"server"});
            return;
        }
        if (action.equals("status")) {
            if (!require(source, "dds-manager.server.view")) return;
            if (args.length == 2) { server(source, new String[]{"server"}); return; }
            if (args.length != 3) { source.sendMessage(i(source, "lifecycle.usage-status")); return; }
            String name = findRegisteredServerName(args[2]);
            if (name == null) { source.sendMessage(err(source, "common.server-missing", "server", args[2])); return; }
            var registered = plugin.proxy().getServer(name).orElseThrow();
            source.sendMessage(serverRow(source, registered));
            return;
        }
        if (!require(source, "dds-manager.server.lifecycle.manage")) return;
        if (action.equals("start")) {
            if (args.length != 3) { source.sendMessage(i(source, "lifecycle.usage-start")); return; }
            String name = findRegisteredServerName(args[2]);
            if (name == null) { source.sendMessage(err(source, "common.server-missing", "server", args[2])); return; }
            plugin.lifecycle().requestStart(source, name);
            return;
        }
        if (action.equals("cancel")) {
            if (args.length != 3) { source.sendMessage(i(source, "lifecycle.usage-cancel")); return; }
            String name = findRegisteredServerName(args[2]);
            if (name == null) { source.sendMessage(err(source, "common.server-missing", "server", args[2])); return; }
            plugin.lifecycle().cancel(source, name);
            return;
        }
        if (action.equals("stop") || action.equals("restart")) {
            if (args.length < 3 || args.length > 4) {
                source.sendMessage(i(source, action.equals("stop") ? "lifecycle.usage-stop" : "lifecycle.usage-restart"));
                return;
            }
            String name = findRegisteredServerName(args[2]);
            if (name == null) { source.sendMessage(err(source, "common.server-missing", "server", args[2])); return; }
            int seconds = plugin.config().serverLifecycle.defaultCountdownSeconds;
            if (args.length == 4) {
                try { seconds = Integer.parseInt(args[3]); }
                catch (NumberFormatException e) { source.sendMessage(i(source, "lifecycle.invalid-countdown")); return; }
            }
            if (seconds < 0 || seconds > 3600) { source.sendMessage(i(source, "lifecycle.invalid-countdown")); return; }
            String description = tr(source, action.equals("stop") ? "lifecycle.stop-prompt" : "lifecycle.restart-prompt", "server", name);
            if (!confirmDangerous(source, args, description,
                    plugin.lifecycle().notice(source, name, action.equals("stop") ? "confirm-stop" : "confirm-restart"))) return;
            plugin.lifecycle().requestStopOrRestart(source, name, action.equals("restart"), seconds);
        }
    }

    private List<String> groupsForServer(String serverName) {
        return plugin.config().serverGroups.entrySet().stream().filter(e -> e.getValue().stream().anyMatch(s -> s.equalsIgnoreCase(serverName)))
                .map(Map.Entry::getKey).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    private void reload(CommandSource source) {
        if (!require(source, "dds-manager.reload") || !confirmDangerous(source, new String[]{"reload"}, tr(source, "reload.prompt"))) return;
        queue(source, "reload", () -> {
            int disconnected = plugin.reload(); List<String> warnings = plugin.configWarnings();
            String audit = "Unified whitelist: " + plugin.unifiedWhitelistStatus() + "; warnings=" + warnings.size() + "; disconnected=" + disconnected;
            source.sendMessage(plugin.unifiedWhitelistHealthy() ? ok(source, "reload.ok") : err(source, "reload.warn"));
            plugin.audit().record(source, "RELOAD", audit);
        });
    }

    private void mention(CommandSource source, String[] args) {
        if (!(source instanceof Player player)) { source.sendMessage(plugin.language().error(source, "channel.players-only")); return; }
        var profile = plugin.sessions().get(player).orElse(null); if (profile == null) return;
        if (args.length > 1) {
            String value = args[args.length - 1];
            if ((!value.equalsIgnoreCase("on") && !value.equalsIgnoreCase("off")) || args.length > 3
                    || (args.length == 3 && !args[1].equalsIgnoreCase("sound") && !args[1].equalsIgnoreCase("title"))) {
                source.sendMessage(plugin.language().error(source, "mention.usage")); return;
            }
            boolean enabled = value.equalsIgnoreCase("on");
            if (args.length == 2) profile.mentionEnabled = enabled;
            else if (args[1].equalsIgnoreCase("sound")) profile.mentionSound = enabled;
            else profile.mentionTitle = enabled;
            plugin.players().markDirty(profile);
        }
        source.sendMessage(plugin.language().info(source, "mention.settings", Map.of("enabled", tr(source, profile.mentionEnabled ? "common.yes" : "common.no"),
                "sound", tr(source, profile.mentionSound ? "common.yes" : "common.no"),
                "title", tr(source, profile.mentionTitle ? "common.yes" : "common.no"))));
    }

    private void channel(CommandSource source, String[] args) {
        if (!(source instanceof Player p)) { source.sendMessage(plugin.language().error(source, "channel.players-only")); return; }
        var profile = plugin.sessions().get(p).orElse(null); if (profile == null) return;
        if (args.length == 1) { source.sendMessage(plugin.language().info(source, "channel.current", "channel", profile.channel)); return; }
        if (!args[1].equalsIgnoreCase("local") && !args[1].equalsIgnoreCase("global")) { source.sendMessage(plugin.language().error(source, "channel.invalid")); return; }
        profile.channel = args[1].toLowerCase(Locale.ROOT); plugin.players().markDirty(profile); source.sendMessage(plugin.language().success(source, "channel.changed", "channel", profile.channel));
    }

    private void seen(CommandSource source, String[] args) {
        if (args.length < 2) { source.sendMessage(i(source, "usage.seen")); return; }
        if (!validateUsername(source, args[1])) return;
        plugin.players().findByUsername(args[1], plugin.config().chat.defaultChannel).ifPresentOrElse(profile -> {
            var online = onlinePlayer(profile);
            if (online.isPresent()) source.sendMessage(i(source, "seen.online", "player", profile.username, "server", online.get().getCurrentServer().map(c -> c.getServerInfo().getName()).orElse("proxy")));
            else {
                String t = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(profile.lastSeenEpochMs));
                source.sendMessage(i(source, "seen.offline", "player", profile.username, "date", t, "server", profile.lastServer.isBlank() ? "" : tr(source, "seen.last-server", "server", profile.lastServer)));
            }
        }, () -> source.sendMessage(err(source, "common.player-missing", "player", args[1])));
    }

    private void player(CommandSource source, String[] args) {
        if (!require(source, "dds-manager.player.view")) return;
        if (args.length < 2) { source.sendMessage(i(source, "usage.player")); return; }
        if (!validateUsername(source, args[1])) return;
        plugin.players().findByUsername(args[1], plugin.config().chat.defaultChannel).ifPresentOrElse(p -> showPlayer(source, p), () -> source.sendMessage(err(source, "common.player-missing", "player", args[1])));
    }

    private void alert(CommandSource source, String[] args) {
        if (!require(source, "dds-manager.broadcast")) return;
        if (args.length < 2) { source.sendMessage(i(source, "usage.alert")); return; }
        String text = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
        plugin.proxy().getAllPlayers().forEach(p -> p.sendMessage(plugin.language().styled(p, "alert.header")
                .append(Component.text(text, NamedTextColor.YELLOW)))); source.sendMessage(ok(source, "alert.sent"));
        plugin.audit().record(source, "ALERT", "recipients=" + plugin.proxy().getPlayerCount() + "; message=" + text);
    }

    private void ban(CommandSource source, String[] args) {
        if (args.length < 2) { banHelp(source); return; }
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "add" -> addBan(source, args);
            case "remove" -> removeBan(source, args);
            case "list" -> { if (requireAny(source, "dds-manager.ban.view", "dds-manager.ban.manage")) listBans(source, args); }
            case "check" -> { if (requireAny(source, "dds-manager.ban.view", "dds-manager.ban.manage")) checkBan(source, args); }
            default -> banHelp(source);
        }
    }

    private void addBan(CommandSource source, String[] args) {
        if (!require(source, "dds-manager.ban.manage")) return;
        if (args.length < 3) { source.sendMessage(i(source, "ban.usage-add")); return; }
        BanTarget target = resolveBanTarget(source, args[2], false); if (target == null) return;
        if (plugin.bans().find(target.uuid()).isPresent()) { source.sendMessage(err(source, "ban.already", "player", target.display())); return; }
        String reason;
        try {
            reason = BanRepository.normalizeReason(args.length > 3
                    ? String.join(" ", Arrays.copyOfRange(args, 3, args.length))
                    : tr(source, "ban.reason-unspecified"));
        } catch (IllegalArgumentException e) { source.sendMessage(err(source, "ban.reason-invalid", "max", BanRepository.MAX_REASON_CODEPOINTS)); return; }
        if (!confirmDangerous(source, args, tr(source, "ban.add-prompt", "player", target.display(), "uuid", target.uuid()))) return;
        queue(source, "ban-add", () -> {
            try {
                Optional<BanEntry> created = plugin.bans().add(target.uuid(), target.name(), reason, actor(source));
                if (created.isEmpty()) { source.sendMessage(err(source, "ban.already", "player", target.display())); return; }
                plugin.proxy().getPlayer(target.uuid()).ifPresent(player ->
                        player.disconnect(plugin.language().error(player, "ban.denied", "reason", created.get().reason)));
                source.sendMessage(ok(source, "ban.added", "player", target.display(), "uuid", target.uuid()));
                plugin.audit().record(source, "BAN_ADD", "uuid=" + target.uuid() + "; name=" + target.name() + "; reason=" + created.get().reason);
            } catch (Exception e) { throw new IllegalStateException("UUID ban write failed: " + safeError(e), e); }
        });
    }

    private void removeBan(CommandSource source, String[] args) {
        if (!require(source, "dds-manager.ban.manage")) return;
        if (args.length != 3) { source.sendMessage(i(source, "ban.usage-remove")); return; }
        BanTarget target = resolveBanTarget(source, args[2], true); if (target == null) return;
        if (plugin.bans().find(target.uuid()).isEmpty()) { source.sendMessage(err(source, "ban.not-banned", "player", target.display())); return; }
        if (!confirmDangerous(source, args, tr(source, "ban.remove-prompt", "player", target.display(), "uuid", target.uuid()))) return;
        queue(source, "ban-remove", () -> {
            try {
                Optional<BanEntry> removed = plugin.bans().remove(target.uuid());
                if (removed.isEmpty()) { source.sendMessage(err(source, "ban.not-banned", "player", target.display())); return; }
                source.sendMessage(ok(source, "ban.removed", "player", target.display(), "uuid", target.uuid()));
                plugin.audit().record(source, "BAN_REMOVE", "uuid=" + target.uuid() + "; name=" + removed.get().lastKnownName + "; oldReason=" + removed.get().reason);
            } catch (Exception e) { throw new IllegalStateException("UUID unban write failed: " + safeError(e), e); }
        });
    }

    private void listBans(CommandSource source, String[] args) {
        int page = 1;
        if (args.length >= 3) {
            try { page = Integer.parseInt(args[2]); }
            catch (NumberFormatException e) { source.sendMessage(err(source, "ban.page-invalid")); return; }
        }
        List<BanEntry> entries = plugin.bans().all();
        if (entries.isEmpty()) { source.sendMessage(i(source, "ban.empty")); return; }
        int pages = (entries.size() + BAN_PAGE_SIZE - 1) / BAN_PAGE_SIZE;
        if (page < 1 || page > pages) { source.sendMessage(err(source, "ban.page-range", "pages", pages)); return; }
        int from = (page - 1) * BAN_PAGE_SIZE, to = Math.min(from + BAN_PAGE_SIZE, entries.size());
        Component navigation = plugin.language().styled(source, "ban.list-title", "page", page, "pages", pages, "count", entries.size());
        if (page > 1) navigation = navigation.append(Component.space()).append(
                link(tr(source, "ban.previous"), "/dds ban list " + (page - 1), tr(source, "ban.page", "page", page - 1)));
        if (page < pages) navigation = navigation.append(Component.space()).append(
                link(tr(source, "ban.next"), "/dds ban list " + (page + 1), tr(source, "ban.page", "page", page + 1)));
        source.sendMessage(navigation);
        for (BanEntry entry : entries.subList(from, to)) {
            String name = entry.lastKnownName.isBlank() ? entry.uuid : entry.lastKnownName;
            source.sendMessage(Component.text("- ").append(
                    link(name, "/dds ban check " + entry.uuid, tr(source, "ban.entry-hover", "uuid", entry.uuid, "reason", entry.reason)))
                    .append(Component.space()).append(plugin.language().styled(source, "ban.entry", "uuid", entry.uuid, "reason", entry.reason)));
        }
    }

    private void checkBan(CommandSource source, String[] args) {
        if (args.length != 3) { source.sendMessage(i(source, "ban.usage-check")); return; }
        BanTarget target = resolveBanTarget(source, args[2], true); if (target == null) return;
        plugin.bans().find(target.uuid()).ifPresentOrElse(entry -> {
            String created = entry.createdAtEpochMs <= 0 ? tr(source, "ban.unknown-time") :
                    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())
                            .format(Instant.ofEpochMilli(entry.createdAtEpochMs));
            source.sendMessage(i(source, "ban.check-banned", "player",
                    entry.lastKnownName.isBlank() ? target.display() : entry.lastKnownName, "uuid", entry.uuid,
                    "reason", entry.reason, "created", created, "by", entry.createdBy));
        }, () -> source.sendMessage(i(source, "ban.check-clear", "player", target.display(), "uuid", target.uuid())));
    }

    private BanTarget resolveBanTarget(CommandSource source, String input, boolean preferExistingBan) {
        Optional<UUID> direct = PlayerRepository.parseUuid(input);
        if (direct.isPresent()) return targetForUuid(direct.get());

        if (!validateUsername(source, input)) return null;
        if (preferExistingBan) {
            List<BanEntry> matches = plugin.bans().findByLastKnownName(input);
            if (matches.size() == 1) return new BanTarget(matches.get(0).uniqueId(), matches.get(0).lastKnownName);
            if (matches.size() > 1) { source.sendMessage(err(source, "ban.ambiguous-name", "player", input)); return null; }
        }

        Optional<Player> online = plugin.proxy().getPlayer(input);
        if (online.isPresent()) return new BanTarget(online.get().getUniqueId(), online.get().getUsername());

        Optional<PlayerProfile> profile = plugin.players().findByUsername(input, plugin.config().chat.defaultChannel);
        if (profile.isPresent()) {
            Optional<UUID> uuid = PlayerRepository.parseUuid(profile.get().uuid);
            if (uuid.isPresent()) return new BanTarget(uuid.get(), profile.get().username);
        }

        if (!preferExistingBan) {
            List<BanEntry> matches = plugin.bans().findByLastKnownName(input);
            if (matches.size() == 1) return new BanTarget(matches.get(0).uniqueId(), matches.get(0).lastKnownName);
        }
        source.sendMessage(err(source, "ban.player-unknown", "player", input));
        return null;
    }

    private BanTarget targetForUuid(UUID uuid) {
        Optional<Player> online = plugin.proxy().getPlayer(uuid);
        if (online.isPresent()) return new BanTarget(uuid, online.get().getUsername());
        String name = plugin.players().findByUuid(uuid, plugin.config().chat.defaultChannel).map(profile -> profile.username)
                .filter(PlayerRepository::isValidUsername).orElseGet(() -> plugin.bans().find(uuid).map(entry -> entry.lastKnownName).orElse(""));
        return new BanTarget(uuid, name);
    }

    private void banHelp(CommandSource source) {
        List<String> actions = banActions(source);
        if (actions.isEmpty()) { requireAny(source, "dds-manager.ban.view", "dds-manager.ban.manage"); return; }
        source.sendMessage(i(source, "ban.help", "actions", String.join("|", actions)));
        if (has(source, "dds-manager.ban.manage")) {
            source.sendMessage(i(source, "ban.usage-add"));
            source.sendMessage(i(source, "ban.usage-remove"));
        }
    }

    private static String actor(CommandSource source) {
        return source instanceof Player player ? player.getUsername() + "/" + player.getUniqueId() : "CONSOLE";
    }

    private record BanTarget(UUID uuid, String name) {
        String display() { return name == null || name.isBlank() ? uuid.toString() : name; }
    }

    private void whitelist(CommandSource source, String[] args) {
        if (args.length < 2) { whitelistHelp(source); return; }
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "status" -> { if (requireAny(source, "dds-manager.whitelist.view", "dds-manager.whitelist.manage")) source.sendMessage(i(source, "whitelist.status", "status", tr(source, plugin.config().features.whitelist ? "common.yes" : "common.no"), "permissions", plugin.config().features.permissionBasedAccess, "file", plugin.localizedUnifiedWhitelistStatus(source))); }
            case "on" -> {
                if (!require(source, "dds-manager.whitelist.manage") || !confirmDangerous(source, args, tr(source, "whitelist.enable-prompt"))) return;
                queue(source, "whitelist-on", () -> {
                    plugin.updateConfig(c -> c.features.whitelist = true); int disconnected = enforceOnlineAccess();
                    String result = "Network whitelist enabled; disconnected=" + disconnected;
                    source.sendMessage(ok(source, "whitelist.enabled", "disconnected", disconnected)); plugin.audit().record(source, "WHITELIST_ON", result);
                });
            }
            case "off" -> {
                if (!require(source, "dds-manager.whitelist.manage") || !confirmDangerous(source, args, tr(source, "whitelist.disable-prompt"))) return;
                queue(source, "whitelist-off", () -> { plugin.updateConfig(c -> c.features.whitelist = false); source.sendMessage(ok(source, "whitelist.disabled")); plugin.audit().record(source, "WHITELIST_OFF", "success"); });
            }
            case "add" -> { if (require(source, "dds-manager.whitelist.manage")) { String[] copy = args.clone(); queue(source, "whitelist-add", () -> mutateWhitelist(source, copy, true)); } }
            case "remove" -> {
                if (!require(source, "dds-manager.whitelist.manage") || !confirmDangerous(source, args, tr(source, "whitelist.remove-prompt"))) return;
                String[] copy = args.clone(); queue(source, "whitelist-remove", () -> mutateWhitelist(source, copy, false));
            }
            case "list" -> { if (requireAny(source, "dds-manager.whitelist.view", "dds-manager.whitelist.manage")) listWhitelist(source, args); }
            case "check" -> { if (requireAny(source, "dds-manager.whitelist.view", "dds-manager.whitelist.manage")) checkWhitelist(source, args); }
            case "export" -> { if (requireAny(source, "dds-manager.whitelist.export", "dds-manager.whitelist.manage")) { String[] copy = args.clone(); queue(source, "whitelist-export", () -> exportWhitelist(source, copy)); } }
            case "import" -> {
                if (!requireAny(source, "dds-manager.whitelist.import", "dds-manager.whitelist.manage") || !confirmDangerous(source, args, tr(source, "whitelist.import-prompt"))) return;
                String[] copy = args.clone(); queue(source, "whitelist-import", () -> importWhitelist(source, copy));
            }
            default -> whitelistHelp(source);
        }
    }

    private void mutateWhitelist(CommandSource source, String[] args, boolean add) {
        if (args.length < 4) { whitelistMutationHelp(source, add); return; }
        String type = args[2].toLowerCase(Locale.ROOT); if (!add && type.equals("all")) { purgeWhitelist(source, args, 3); return; }
        String scope, legacyValue = null; int playerStart;
        switch (type) {
            case "all" -> { scope = AccessScopes.ALL; playerStart = 3; }
            case "server" -> {
                if (args.length < 5) { whitelistMutationHelp(source, add); return; }
                String target = add ? findRegisteredServerName(args[3]) : args[3]; if (target == null) { source.sendMessage(err(source, "common.server-missing", "server", args[3])); return; }
                scope = AccessScopes.server(target); legacyValue = target; playerStart = 4;
            }
            case "group" -> {
                if (args.length < 5) { whitelistMutationHelp(source, add); return; }
                String target = add ? findGroupName(args[3]) : args[3]; if (target == null) { source.sendMessage(err(source, "common.group-missing", "group", args[3])); return; }
                scope = AccessScopes.group(target); legacyValue = target; playerStart = 4;
            }
            default -> { whitelistMutationHelp(source, add); return; }
        }
        if (args.length <= playerStart) { whitelistMutationHelp(source, add); return; }
        int changed = 0, invalid = 0, missing = 0, failed = 0, disconnected = 0;
        for (int i = playerStart; i < args.length; i++) {
            String username = args[i]; if (!PlayerRepository.isValidUsername(username)) { invalid++; source.sendMessage(err(source, "common.username-invalid", "player", username)); continue; }
            PlayerProfile profile = add ? plugin.players().getOrCreateByUsername(username, plugin.config().chat.defaultChannel) : plugin.players().findByUsername(username, plugin.config().chat.defaultChannel).orElse(null);
            if (profile == null) { missing++; continue; }
            boolean modified = add ? profile.accessScopes.add(scope) : removeScope(profile, scope); if (!add && legacyValue != null) modified |= removeScope(profile, legacyValue); if (!modified) continue;
            try {
                if (!add && profile.accessScopes.isEmpty()) { if (plugin.players().purgeByUsername(profile.username)) { changed++; disconnected += disconnectPurged(profile.username); } else failed++; }
                else if (plugin.players().saveNow(profile)) { changed++; onlinePlayer(profile).ifPresent(p -> plugin.sessions().put(p, profile)); }
                else failed++;
            } catch (Exception e) { failed++; plugin.logger().error("Unable to update whitelist for {}", username, e); }
        }
        if (!add) disconnected += enforceOnlineAccess(); boolean fileSaved = !type.equals("all") || writeUnifiedWhitelist(source);
        String result = "Whitelist " + (add ? "add" : "remove") + ": changed=" + changed + "; missing=" + missing + "; invalid=" + invalid + "; failed=" + failed + "; disconnected=" + disconnected + "; fileSaved=" + fileSaved;
        var variables = ddsmanager.i18n.LanguageService.vars("action", tr(source, add ? "whitelist.action-add" : "whitelist.action-remove"), "changed", changed,
                "missing", missing, "invalid", invalid, "failed", failed, "disconnected", disconnected, "file", fileSaved ? "" : tr(source, "whitelist.file-failed"));
        source.sendMessage(fileSaved && failed == 0 ? plugin.language().success(source, "whitelist.mutation", variables) : plugin.language().error(source, "whitelist.mutation", variables)); plugin.audit().record(source, add ? "WHITELIST_ADD" : "WHITELIST_REMOVE", result);
    }

    private void purgeWhitelist(CommandSource source, String[] args, int start) {
        int removed = 0, missing = 0, invalid = 0, failed = 0, disconnected = 0;
        for (int i = start; i < args.length; i++) {
            String username = args[i]; if (!PlayerRepository.isValidUsername(username)) { invalid++; source.sendMessage(err(source, "common.username-invalid", "player", username)); continue; }
            try { if (plugin.players().purgeByUsername(username)) { removed++; disconnected += disconnectPurged(username); } else missing++; } catch (Exception e) { failed++; plugin.logger().error("Unable to purge whitelist profile {}", username, e); }
        }
        boolean fileSaved = writeUnifiedWhitelist(source); String result = "Whitelist purge: removed=" + removed + "; missing=" + missing + "; invalid=" + invalid + "; failed=" + failed + "; disconnected=" + disconnected + "; fileSaved=" + fileSaved;
        var variables = ddsmanager.i18n.LanguageService.vars("removed", removed, "missing", missing, "invalid", invalid, "failed", failed, "disconnected", disconnected, "file", fileSaved ? "" : tr(source, "whitelist.file-failed"));
        source.sendMessage(fileSaved && failed == 0 ? plugin.language().success(source, "whitelist.purge", variables) : plugin.language().error(source, "whitelist.purge", variables)); plugin.audit().record(source, "WHITELIST_PURGE", result);
    }

    private int disconnectPurged(String username) {
        Player player = plugin.proxy().getPlayer(username).orElse(null); if (player == null) return 0;
        plugin.sessions().remove(player); plugin.presence().clear(player); plugin.switcher().clear(player); player.disconnect(plugin.language().error(player, "whitelist.purged-kick")); return 1;
    }

    private void listWhitelist(CommandSource source, String[] args) {
        int page = 1;
        if (args.length >= 3) {
            try { page = Integer.parseInt(args[2]); }
            catch (NumberFormatException ignored) { if (!validateUsername(source, args[2])) return; plugin.players().findByUsername(args[2], plugin.config().chat.defaultChannel).ifPresentOrElse(p -> showPlayer(source, p), () -> source.sendMessage(err(source, "common.player-missing", "player", args[2]))); return; }
        }
        List<PlayerProfile> profiles = plugin.players().knownUsernames().stream().map(name -> plugin.players().findByUsername(name, plugin.config().chat.defaultChannel).orElse(null)).filter(Objects::nonNull).filter(p -> p.accessScopes != null && !p.accessScopes.isEmpty()).sorted(Comparator.comparing(p -> p.username, String.CASE_INSENSITIVE_ORDER)).toList();
        if (profiles.isEmpty()) { source.sendMessage(i(source, "whitelist.no-grants")); return; }
        int pages = (profiles.size() + WHITELIST_PAGE_SIZE - 1) / WHITELIST_PAGE_SIZE; if (page < 1 || page > pages) { source.sendMessage(err(source, "whitelist.page-range", "pages", pages)); return; }
        int from = (page - 1) * WHITELIST_PAGE_SIZE, to = Math.min(from + WHITELIST_PAGE_SIZE, profiles.size());
        Component navigation = i(source, "whitelist.page", "page", page, "pages", pages, "players", profiles.size());
        if (page > 1) navigation = navigation.append(Component.space()).append(link(tr(source, "common.previous"), "/dds whitelist list " + (page - 1), tr(source, "whitelist.page", "page", page - 1, "pages", pages, "players", profiles.size())));
        if (page < pages) navigation = navigation.append(Component.space()).append(link(tr(source, "common.more"), "/dds whitelist list " + (page + 1), tr(source, "whitelist.page", "page", page + 1, "pages", pages, "players", profiles.size()))); source.sendMessage(navigation);
        for (PlayerProfile profile : profiles.subList(from, to)) source.sendMessage(Component.text("- ").append(link(profile.username, "/dds whitelist list " + profile.username, tr(source, "whitelist.detail-hover", "scopes", displayScopes(profile)))).append(Component.text(": " + displayScopes(profile))));
    }

    private void exportWhitelist(CommandSource source, String[] args) {
        String file = args.length >= 3 ? args[2] : "whitelist.json";
        try { var r = plugin.whitelistTransfer().exportSnapshot(file, plugin.config().chat.defaultChannel); source.sendMessage(ok(source, "whitelist.exported", "players", r.players(), "file", r.file())); plugin.audit().record(source, "WHITELIST_EXPORT", "file=" + r.file() + "; players=" + r.players()); }
        catch (Exception e) { source.sendMessage(err(source, "whitelist.export-error", "error", safeError(e))); plugin.audit().record(source, "WHITELIST_EXPORT_FAILED", "file=" + file + "; error=" + safeError(e)); }
    }

    private void importWhitelist(CommandSource source, String[] args) {
        String file = args.length >= 3 ? args[2] : "whitelist.json";
        try {
            var r = plugin.whitelistTransfer().importSnapshot(file, plugin.config().chat.defaultChannel); boolean fileSaved = writeUnifiedWhitelist(source);
            String result = "Whitelist import: changed=" + r.playersChanged() + "; scopes=" + r.scopesAdded() + "; failed=" + r.failedSaves() + "; centralFile=" + fileSaved;
            var variables = ddsmanager.i18n.LanguageService.vars("changed", r.playersChanged(), "added", r.scopesAdded(), "invalidPlayers", r.invalidPlayers(), "invalidScopes", r.invalidScopes(), "failed", r.failedSaves(), "file", fileSaved ? "" : tr(source, "whitelist.file-failed"));
            source.sendMessage(fileSaved && r.failedSaves() == 0 ? plugin.language().success(source, "whitelist.imported", variables) : plugin.language().error(source, "whitelist.imported", variables)); plugin.audit().record(source, "WHITELIST_IMPORT", "file=" + r.file() + "; players=" + r.playersChanged() + "; scopes=" + r.scopesAdded() + "; failed=" + r.failedSaves() + "; centralFile=" + fileSaved);
        } catch (Exception e) { source.sendMessage(err(source, "whitelist.import-error", "error", safeError(e))); plugin.audit().record(source, "WHITELIST_IMPORT_FAILED", "file=" + file + "; error=" + safeError(e)); }
    }

    private boolean writeUnifiedWhitelist(CommandSource source) {
        try { int count = plugin.writeUnifiedWhitelist(); plugin.audit().record(source, "UNIFIED_WHITELIST_WRITE", "players=" + count); return true; }
        catch (Exception e) { plugin.logger().error("Unable to update unified whitelist", e); plugin.audit().record(source, "UNIFIED_WHITELIST_WRITE_FAILED", safeError(e)); return false; }
    }
    private static String safeError(Exception e) { return e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName() : e.getMessage(); }

    private void checkWhitelist(CommandSource source, String[] args) {
        if (args.length < 4) { source.sendMessage(i(source, "whitelist.check-usage")); return; }
        if (!validateUsername(source, args[2])) return; String serverName = findRegisteredServerName(args[3]); if (serverName == null) { source.sendMessage(err(source, "common.server-missing", "server", args[3])); return; }
        plugin.players().findByUsername(args[2], plugin.config().chat.defaultChannel).ifPresentOrElse(profile -> {
            var online = onlinePlayer(profile); var decision = online.map(player -> plugin.access().evaluate(player, profile, serverName)).orElseGet(() -> plugin.access().evaluateStored(profile, serverName));
            String suffix = online.isPresent() ? "" : tr(source, "whitelist.check-offline");
            source.sendMessage(i(source, "whitelist.check", "player", profile.username, "server", serverName, "result", tr(source, decision.allowed() ? "common.allowed" : "common.denied"), "reason", tr(source, decision.reasonKey(), "value", decision.reasonValue()), "suffix", suffix));
        }, () -> source.sendMessage(err(source, "common.player-missing", "player", args[2])));
    }

    private void group(CommandSource source, String[] args) {
        if (args.length < 2) { groupHelp(source); return; } String action = args[1].toLowerCase(Locale.ROOT);
        if (action.equals("list")) { if (requireAny(source, "dds-manager.group.view", "dds-manager.group.manage")) listGroups(source, args); return; }
        if (!require(source, "dds-manager.group.manage")) return;
        if ((action.equals("delete") || action.equals("remove")) && !confirmDangerous(source, args, tr(source, action.equals("delete") ? "group.delete-prompt" : "group.remove-prompt"))) return;
        String[] copy = args.clone();
        switch (action) {
            case "create" -> queue(source, "group-create", () -> createGroup(source, copy));
            case "delete" -> queue(source, "group-delete", () -> deleteGroup(source, copy));
            case "add" -> queue(source, "group-add", () -> addGroupServers(source, copy));
            case "remove" -> queue(source, "group-remove", () -> removeGroupServers(source, copy));
            default -> groupHelp(source);
        }
    }

    private void createGroup(CommandSource source, String[] args) {
        if (args.length < 3) { source.sendMessage(i(source, "group.usage-create")); return; }
        String name = args[2]; if (!validateGroupName(source, name)) return; if (findGroupName(name) != null) { source.sendMessage(err(source, "group.exists", "group", name)); return; }
        plugin.updateConfig(c -> c.serverGroups.put(name, new java.util.concurrent.ConcurrentSkipListSet<>(String.CASE_INSENSITIVE_ORDER))); source.sendMessage(ok(source, "group.created", "group", name)); plugin.audit().record(source, "GROUP_CREATE", "group=" + name);
    }

    private void deleteGroup(CommandSource source, String[] args) {
        if (args.length < 3) { source.sendMessage(i(source, "group.usage-delete")); return; }
        String name = findGroupName(args[2]); if (name == null) { source.sendMessage(err(source, "common.group-missing", "group", args[2])); return; }
        plugin.updateConfig(c -> c.serverGroups.remove(name)); int cleaned = plugin.players().removeScopesFromAll(List.of(AccessScopes.group(name), name), plugin.config().chat.defaultChannel); int disconnected = plugin.config().features.whitelist ? enforceOnlineAccess() : 0;
        String result = "group=" + name + "; cleaned=" + cleaned + "; disconnected=" + disconnected; source.sendMessage(ok(source, "group.deleted", "group", name, "cleaned", cleaned, "disconnected", disconnected)); plugin.audit().record(source, "GROUP_DELETE", result);
    }

    private void addGroupServers(CommandSource source, String[] args) {
        if (args.length < 4) { source.sendMessage(i(source, "group.usage-add")); return; }
        String groupName = findGroupName(args[2]); if (groupName == null) { source.sendMessage(err(source, "group.create-first", "group", args[2])); return; }
        List<String> servers = new ArrayList<>(); for (int i = 3; i < args.length; i++) { String server = findRegisteredServerName(args[i]); if (server == null) { source.sendMessage(err(source, "group.server-notfound", "server", args[i])); return; } servers.add(server); }
        Set<String> group = plugin.config().serverGroups.get(groupName); long changed = servers.stream().distinct().filter(server -> !group.contains(server)).count();
        plugin.updateConfig(c -> c.serverGroups.get(groupName).addAll(servers)); source.sendMessage(ok(source, "group.added", "group", groupName, "changed", changed)); plugin.audit().record(source, "GROUP_ADD_SERVERS", "group=" + groupName + "; changed=" + changed + "; servers=" + servers);
    }

    private void removeGroupServers(CommandSource source, String[] args) {
        if (args.length < 4) { source.sendMessage(i(source, "group.usage-remove")); return; }
        String groupName = findGroupName(args[2]); if (groupName == null) { source.sendMessage(err(source, "common.group-missing", "group", args[2])); return; }
        Set<String> targets = new TreeSet<>(String.CASE_INSENSITIVE_ORDER); targets.addAll(Arrays.asList(Arrays.copyOfRange(args, 3, args.length)));
        long changed = plugin.config().serverGroups.get(groupName).stream().filter(targets::contains).count();
        plugin.updateConfig(c -> c.serverGroups.get(groupName).removeIf(targets::contains)); int disconnected = plugin.config().features.whitelist ? enforceOnlineAccess() : 0; source.sendMessage(ok(source, "group.removed", "group", groupName, "changed", changed, "disconnected", disconnected)); plugin.audit().record(source, "GROUP_REMOVE_SERVERS", "group=" + groupName + "; changed=" + changed + "; disconnected=" + disconnected);
    }

    private void listGroups(CommandSource source, String[] args) {
        if (args.length >= 3) { String groupName = findGroupName(args[2]); if (groupName == null) { source.sendMessage(err(source, "common.group-missing", "group", args[2])); return; } source.sendMessage(i(source, "group.details", "group", groupName, "servers", plugin.config().serverGroups.get(groupName))); return; }
        if (plugin.config().serverGroups.isEmpty()) { source.sendMessage(i(source, "group.empty")); return; }
        plugin.config().serverGroups.forEach((g, s) -> source.sendMessage(link(g, "/dds group list " + g, tr(source, "group.hover", "servers", s)).append(Component.text(": " + s))));
    }

    private int enforceOnlineAccess() {
        int disconnected = 0;
        for (Player player : List.copyOf(plugin.proxy().getAllPlayers())) {
            PlayerProfile profile = plugin.players().findByUuid(player.getUniqueId(), plugin.config().chat.defaultChannel).orElse(null);
            if (profile == null) { if (plugin.sessions().get(player).isPresent()) { plugin.sessions().remove(player); plugin.presence().clear(player); plugin.switcher().clear(player); player.disconnect(plugin.language().error(player, "whitelist.record-removed")); disconnected++; } continue; }
            plugin.sessions().put(player, profile); var current = player.getCurrentServer().orElse(null); if (current == null) continue;
            if (!plugin.access().canAccess(player, profile, current.getServerInfo().getName())) { player.disconnect(plugin.language().error(player, "whitelist.access-revoked")); disconnected++; }
        }
        return disconnected;
    }

    private Optional<Player> onlinePlayer(PlayerProfile profile) { return PlayerRepository.parseUuid(profile.uuid).flatMap(plugin.proxy()::getPlayer); }

    private void showPlayer(CommandSource source, PlayerProfile profile) {
        Optional<Player> online = onlinePlayer(profile);
        source.sendMessage(i(source, "player.detail", "player", profile.username, "uuid", profile.uuid.isBlank() ? "pending" : profile.uuid, "channel", profile.channel, "lastServer", profile.lastServer));
        source.sendMessage(plugin.language().styled(source, "player.grants", "scopes", displayScopes(profile)).hoverEvent(HoverEvent.showText(plugin.language().styled(source, "player.grant-origin", "scopes", displayScopes(profile)))));
        boolean manage = has(source, "dds-manager.whitelist.manage"), all = hasScope(profile, AccessScopes.ALL);
        if (manage) source.sendMessage(plugin.language().styled(source, "player.global-grant", "status", tr(source, all ? "player.granted" : "player.not-granted")).append(all ? danger(source, tr(source, "player.remove-profile"), "dds whitelist remove all " + profile.username, tr(source, "player.remove-profile-hover", "player", profile.username)) : link(tr(source, "common.add"), "/dds whitelist add all " + profile.username, tr(source, "player.add-global-hover"))));
        source.sendMessage(plugin.language().styled(source, "player.server-access"));
        for (var server : plugin.proxy().getAllServers().stream().sorted(Comparator.comparing(s -> s.getServerInfo().getName(), String.CASE_INSENSITIVE_ORDER)).toList()) {
            String name = server.getServerInfo().getName(); var decision = online.map(p -> plugin.access().evaluate(p, profile, name)).orElseGet(() -> plugin.access().evaluateStored(profile, name)); boolean direct = hasScope(profile, AccessScopes.server(name)) || hasScope(profile, name);
            Component line = Component.text("- ").append(Component.text(name, decision.allowed() ? NamedTextColor.GREEN : NamedTextColor.RED).clickEvent(ClickEvent.runCommand("/dds server " + name)).hoverEvent(HoverEvent.showText(plugin.language().styled(source, "player.allowed-origin", "state", tr(source, decision.allowed() ? "common.allowed" : "common.denied"), "reason", tr(source, decision.reasonKey(), "value", decision.reasonValue())))));
            if (manage) line = line.append(Component.space()).append(direct ? danger(source, tr(source, "common.remove"), "dds whitelist remove server " + name + " " + profile.username, tr(source, "player.server-remove-hover", "player", profile.username, "server", name)) : link(tr(source, "common.add"), "/dds whitelist add server " + name + " " + profile.username, tr(source, "player.server-add-hover"))); source.sendMessage(line);
        }
        if (!plugin.config().serverGroups.isEmpty()) {
            source.sendMessage(plugin.language().styled(source, "player.group-access"));
            plugin.config().serverGroups.forEach((group, servers) -> {
                boolean direct = hasScope(profile, AccessScopes.group(group)) || hasScope(profile, group); Component line = Component.text("- " + group + " " + servers, direct ? NamedTextColor.GREEN : NamedTextColor.GRAY).hoverEvent(HoverEvent.showText(plugin.language().styled(source, "player.group-member-hover", "servers", servers)));
                if (manage) line = line.append(Component.space()).append(direct ? danger(source, tr(source, "common.remove"), "dds whitelist remove group " + group + " " + profile.username, tr(source, "player.group-remove-hover", "player", profile.username, "group", group)) : link(tr(source, "common.add"), "/dds whitelist add group " + group + " " + profile.username, tr(source, "player.group-add-hover"))); source.sendMessage(line);
            });
        }
    }

    private void confirm(CommandSource source, String[] args) {
        if (args.length != 2) { source.sendMessage(err(source, "confirm.invalid")); return; }
        plugin.confirmations().confirm(source, args[1]).ifPresentOrElse(action -> {
            plugin.audit().record(source, "CONFIRM_EXECUTED", action.description()); plugin.proxy().getCommandManager().executeAsync(source, action.command());
        }, () -> source.sendMessage(err(source, "confirm.invalid")));
    }

    private void queue(CommandSource source, String name, Runnable task) {
        String[] permissions = managementPermissions(name);
        boolean accepted = plugin.managementTasks().submit(name,
                () -> (!(source instanceof Player p) || plugin.proxy().getPlayer(p.getUniqueId()).orElse(null) == p) && hasAny(source, permissions), () -> {
            try { task.run(); }
            catch (RuntimeException e) { source.sendMessage(err(source, "task.failed", "error", safeError(e))); plugin.audit().record(source, "TASK_FAILED", "task=" + name + "; error=" + safeError(e)); throw e; }
        }, () -> { source.sendMessage(err(source, "task.denied")); plugin.audit().record(source, "TASK_DENIED", name); });
        if (!accepted) source.sendMessage(err(source, "task.queue-full"));
    }

    private static String[] managementPermissions(String task) {
        return switch (task) {
            case "reload" -> new String[]{"dds-manager.reload"};
            case "ban-add", "ban-remove" -> new String[]{"dds-manager.ban.manage"};
            case "whitelist-on", "whitelist-off", "whitelist-add", "whitelist-remove" -> new String[]{"dds-manager.whitelist.manage"};
            case "whitelist-export" -> new String[]{"dds-manager.whitelist.export", "dds-manager.whitelist.manage"};
            case "whitelist-import" -> new String[]{"dds-manager.whitelist.import", "dds-manager.whitelist.manage"};
            case "group-create", "group-delete", "group-add", "group-remove" -> new String[]{"dds-manager.group.manage"};
            default -> throw new IllegalArgumentException("Unknown management task: " + task);
        };
    }

    /** Console output cannot activate click events; print an executable command instead. */
    static Component confirmationAction(CommandSource source, String token, Component playerButton) {
        return source instanceof Player
                ? playerButton.clickEvent(ClickEvent.runCommand("/dds confirm " + token))
                : Component.text("dds confirm " + token, NamedTextColor.YELLOW);
    }

    private Component danger(CommandSource source, String label, String command, String description) {
        String token = plugin.confirmations().create(source, command, description);
        Component button = confirmationAction(source, token, Component.text(label, NamedTextColor.RED)
                .hoverEvent(HoverEvent.showText(plugin.language().styled(source, "confirm.danger", "description", description)
                        .append(Component.newline()).append(plugin.language().styled(source, "confirm.click")))));
        return source instanceof Player ? button : Component.text(label + ": ", NamedTextColor.RED).append(button);
    }

    private boolean confirmDangerous(CommandSource source, String[] args, String description) {
        return confirmDangerous(source, args, description, null);
    }

    private boolean confirmDangerous(CommandSource source, String[] args, String description, Component display) {
        String command = "dds " + String.join(" ", args); if (plugin.confirmations().consumeApproval(source, command)) return true;
        String token = plugin.confirmations().create(source, command, description);
        Component button = display == null ? plugin.language().styled(source, "confirm.button")
                : Component.text(tr(source, "confirm.button"), NamedTextColor.RED);
        Component prompt = (display == null ? err(source, "confirm.danger", "description", description) : display)
                .append(Component.space())
                .append(confirmationAction(source, token, button
                        .hoverEvent(HoverEvent.showText(plugin.language().styled(source, "confirm.click")))));
        source.sendMessage(prompt);
        plugin.audit().record(source, "CONFIRM_REQUESTED", description); return false;
    }

    private static Component link(String label, String command, String hover) { return Component.text(label, NamedTextColor.AQUA).clickEvent(ClickEvent.runCommand(command)).hoverEvent(HoverEvent.showText(Component.text(hover))); }
    private static boolean hasScope(PlayerProfile profile, String scope) { return profile.accessScopes != null && profile.accessScopes.stream().anyMatch(value -> AccessScopes.equalsScope(value, scope)); }
    private boolean removeScope(PlayerProfile profile, String scope) { return profile.accessScopes.removeIf(value -> AccessScopes.equalsScope(value, scope)); }
    private String findRegisteredServerName(String input) { return plugin.proxy().getAllServers().stream().map(s -> s.getServerInfo().getName()).filter(n -> n.equalsIgnoreCase(input)).findFirst().orElse(null); }
    private String findGroupName(String input) { return plugin.config().serverGroups.keySet().stream().filter(n -> n.equalsIgnoreCase(input)).findFirst().orElse(null); }
    private boolean validateUsername(CommandSource source, String username) { if (PlayerRepository.isValidUsername(username)) return true; source.sendMessage(err(source, "common.username-invalid", "player", username)); return false; }
    private boolean validateGroupName(CommandSource source, String groupName) { if (groupName != null && groupName.matches(GROUP_NAME_PATTERN)) return true; source.sendMessage(err(source, "validation.group")); return false; }
    private String displayScopes(PlayerProfile profile) { return profile.accessScopes == null || profile.accessScopes.isEmpty() ? "[]" : profile.accessScopes.stream().map(AccessScopes::display).sorted(String.CASE_INSENSITIVE_ORDER).toList().toString(); }
    private boolean has(CommandSource source, String permission) { return plugin.access().canManage(source, permission); }
    private boolean hasAny(CommandSource source, String... permissions) { for (String permission : permissions) if (plugin.access().canManage(source, permission)) return true; return false; }
    private boolean require(CommandSource source, String permission) { if (has(source, permission)) return true; source.sendMessage(err(source, "common.permission-missing", "permission", permission)); plugin.audit().record(source, "PERMISSION_DENIED", permission); return false; }
    private boolean requireAny(CommandSource source, String... permissions) { if (hasAny(source, permissions)) return true; String required = String.join(" / ", permissions); source.sendMessage(err(source, "common.permission-missing", "permission", required)); plugin.audit().record(source, "PERMISSION_DENIED", required); return false; }

    private void whitelistHelp(CommandSource source) {
        List<String> actions = whitelistActions(source); if (actions.isEmpty()) { requireAny(source, "dds-manager.whitelist.view", "dds-manager.whitelist.manage", "dds-manager.whitelist.export", "dds-manager.whitelist.import"); return; }
        source.sendMessage(Messages.info("/dds whitelist " + String.join("|", actions)));
        if (has(source, "dds-manager.whitelist.manage")) { source.sendMessage(Messages.info("/dds whitelist add|remove all <player...>")); source.sendMessage(Messages.info("/dds whitelist add|remove server <server> <player...>")); source.sendMessage(Messages.info("/dds whitelist add|remove group <group> <player...>")); }
    }
    private void whitelistMutationHelp(CommandSource source, boolean add) { String action = add ? "add" : "remove"; source.sendMessage(Messages.info("/dds whitelist " + action + " all <player...>")); source.sendMessage(Messages.info("/dds whitelist " + action + " server <server> <player...>")); source.sendMessage(Messages.info("/dds whitelist " + action + " group <group> <player...>")); }
    private void groupHelp(CommandSource source) { if (!hasAny(source, "dds-manager.group.view", "dds-manager.group.manage")) { requireAny(source, "dds-manager.group.view", "dds-manager.group.manage"); return; } source.sendMessage(Messages.info(has(source, "dds-manager.group.manage") ? "/dds group create|delete|add|remove|list" : "/dds group list [group]")); }
    private void help(CommandSource source) { source.sendMessage(Messages.info("/dds " + String.join(" | ", rootSuggestions(source)))); }
    @Override public boolean hasPermission(Invocation invocation) { return true; }

    @Override public CompletableFuture<List<String>> suggestAsync(Invocation invocation) {
        CommandSource source = invocation.source(); String[] args = invocation.arguments();
        if (args.length <= 1) return completed(filter(rootSuggestions(source), args.length == 0 ? "" : args[0]));
        if (args[0].equalsIgnoreCase("xtp") && has(source, "dds-manager.xtp.manage")) {
            if (args.length == 2) return completed(filter(serverNames(), args[1]));
            if (args.length == 3) return completed(filter(List.of("normal", "spectator", "off"), args[2]));
            return completed(List.of());
        }
        if (args[0].equalsIgnoreCase("mention") && source instanceof Player) {
            if (args.length == 2) return completed(filter(List.of("on", "off", "sound", "title"), args[1]));
            if (args.length == 3 && (args[1].equalsIgnoreCase("sound") || args[1].equalsIgnoreCase("title"))) return completed(filter(List.of("on", "off"), args[2]));
            return completed(List.of());
        }
        if (args[0].equalsIgnoreCase("channel") && args.length == 2) return completed(filter(List.of("local", "global"), args[1]));
        if (args[0].equalsIgnoreCase("seen") && args.length == 2) return completed(filter(visibleSeenPlayers(source), args[1]));
        if (args[0].equalsIgnoreCase("player") && args.length == 2 && has(source, "dds-manager.player.view")) return completed(filter(knownPlayers(), args[1]));
        if (args[0].equalsIgnoreCase("server")) {
            if (args.length == 2) {
                List<String> options = new ArrayList<>();
                if (has(source, "dds-manager.server.view")) options.addAll(serverNames());
                if (has(source, "dds-manager.server.lifecycle.manage")) options.addAll(List.of("start", "stop", "restart", "cancel"));
                if (has(source, "dds-manager.server.view")) options.addAll(List.of("status", "list"));
                return completed(filter(options.stream().distinct().toList(), args[1]));
            }
            if (args.length == 3 && Set.of("start", "stop", "restart", "cancel", "status").contains(args[1].toLowerCase(Locale.ROOT))) {
                if (args[1].equalsIgnoreCase("status") && !has(source, "dds-manager.server.view")) return completed(List.of());
                if (!args[1].equalsIgnoreCase("status") && !has(source, "dds-manager.server.lifecycle.manage")) return completed(List.of());
                return completed(filter(serverNames(), args[2]));
            }
            if (args.length == 4 && (args[1].equalsIgnoreCase("stop") || args[1].equalsIgnoreCase("restart"))
                    && has(source, "dds-manager.server.lifecycle.manage")) return completed(filter(List.of("0", "30", "60", "120", "300"), args[3]));
            return completed(List.of());
        }
        if (args[0].equalsIgnoreCase("ban")) return suggestBan(source, args);
        if (args[0].equalsIgnoreCase("whitelist")) return suggestWhitelist(source, args); if (args[0].equalsIgnoreCase("group")) return suggestGroup(source, args); return completed(List.of());
    }

    private CompletableFuture<List<String>> suggestBan(CommandSource source, String[] args) {
        if (args.length == 2) return completed(filter(banActions(source), args[1]));
        String action = args[1].toLowerCase(Locale.ROOT);
        if ((action.equals("add") || action.equals("remove")) && !has(source, "dds-manager.ban.manage")) return completed(List.of());
        if ((action.equals("list") || action.equals("check")) && !hasAny(source, "dds-manager.ban.view", "dds-manager.ban.manage")) return completed(List.of());
        if (args.length == 3 && action.equals("add")) return completed(filter(knownPlayers(), args[2]));
        if (args.length == 3 && (action.equals("remove") || action.equals("check"))) return completed(filter(bannedNames(), args[2]));
        return completed(List.of());
    }

    private CompletableFuture<List<String>> suggestWhitelist(CommandSource source, String[] args) {
        if (args.length == 2) return completed(filter(whitelistActions(source), args[1])); String action = args[1].toLowerCase(Locale.ROOT);
        if ((action.equals("add") || action.equals("remove")) && has(source, "dds-manager.whitelist.manage")) {
            if (args.length == 3) return completed(filter(List.of("all", "server", "group"), args[2])); String type = args[2].toLowerCase(Locale.ROOT);
            if (type.equals("all")) return completed(filter(knownPlayers(), args[args.length - 1])); if (args.length == 4 && type.equals("server")) return completed(filter(serverNames(), args[3])); if (args.length == 4 && type.equals("group")) return completed(filter(groupNames(), args[3])); if (args.length >= 5 && (type.equals("server") || type.equals("group"))) return completed(filter(knownPlayers(), args[args.length - 1]));
        }
        if (action.equals("list") && args.length == 3 && hasAny(source, "dds-manager.whitelist.view", "dds-manager.whitelist.manage")) return completed(filter(knownPlayers(), args[2]));
        if (action.equals("check") && hasAny(source, "dds-manager.whitelist.view", "dds-manager.whitelist.manage")) { if (args.length == 3) return completed(filter(knownPlayers(), args[2])); if (args.length == 4) return completed(filter(serverNames(), args[3])); }
        if (action.equals("export") && args.length == 3 && hasAny(source, "dds-manager.whitelist.export", "dds-manager.whitelist.manage")) return completed(filter(plugin.whitelistTransfer().files(), args[2]));
        if (action.equals("import") && args.length == 3 && hasAny(source, "dds-manager.whitelist.import", "dds-manager.whitelist.manage")) return completed(filter(plugin.whitelistTransfer().files(), args[2])); return completed(List.of());
    }

    private CompletableFuture<List<String>> suggestGroup(CommandSource source, String[] args) {
        if (!hasAny(source, "dds-manager.group.view", "dds-manager.group.manage")) return completed(List.of());
        if (args.length == 2) return completed(filter(has(source, "dds-manager.group.manage") ? List.of("create", "delete", "add", "remove", "list") : List.of("list"), args[1]));
        String action = args[1].toLowerCase(Locale.ROOT); if (action.equals("list") && args.length == 3) return completed(filter(groupNames(), args[2])); if (!has(source, "dds-manager.group.manage")) return completed(List.of());
        if ((action.equals("delete") || action.equals("add") || action.equals("remove")) && args.length == 3) return completed(filter(groupNames(), args[2])); if ((action.equals("add") || action.equals("remove")) && args.length >= 4) return completed(filter(serverNames(), args[args.length - 1])); return completed(List.of());
    }

    private List<String> rootSuggestions(CommandSource source) {
        List<String> values = new ArrayList<>(); if (has(source, "dds-manager.status")) values.add("status"); if (has(source, "dds-manager.server.view") || has(source, "dds-manager.server.lifecycle.manage")) values.add("server"); if (has(source, "dds-manager.xtp.manage")) values.add("xtp"); if (has(source, "dds-manager.reload")) values.add("reload"); values.add("channel"); if (source instanceof Player) values.add("mention"); values.add("seen"); if (has(source, "dds-manager.player.view")) values.add("player"); if (has(source, "dds-manager.broadcast")) values.add("alert"); if (!banActions(source).isEmpty()) values.add("ban"); if (!whitelistActions(source).isEmpty()) values.add("whitelist"); if (hasAny(source, "dds-manager.group.view", "dds-manager.group.manage")) values.add("group");  return values;
    }
    private List<String> banActions(CommandSource source) {
        List<String> values = new ArrayList<>(); if (hasAny(source, "dds-manager.ban.view", "dds-manager.ban.manage")) { values.add("list"); values.add("check"); } if (has(source, "dds-manager.ban.manage")) { values.add("add"); values.add("remove"); } return values;
    }
    private List<String> whitelistActions(CommandSource source) {
        List<String> values = new ArrayList<>(); if (hasAny(source, "dds-manager.whitelist.view", "dds-manager.whitelist.manage")) { values.add("status"); values.add("list"); values.add("check"); } if (has(source, "dds-manager.whitelist.manage")) { values.add("on"); values.add("off"); values.add("add"); values.add("remove"); } if (hasAny(source, "dds-manager.whitelist.export", "dds-manager.whitelist.manage")) values.add("export"); if (hasAny(source, "dds-manager.whitelist.import", "dds-manager.whitelist.manage")) values.add("import"); return values;
    }
    private List<String> visibleSeenPlayers(CommandSource source) { if (has(source, "dds-manager.player.view")) return knownPlayers(); return plugin.proxy().getAllPlayers().stream().map(Player::getUsername).sorted(String.CASE_INSENSITIVE_ORDER).toList(); }
    private List<String> serverNames() { return plugin.proxy().getAllServers().stream().map(value -> value.getServerInfo().getName()).sorted(String.CASE_INSENSITIVE_ORDER).toList(); }
    private List<String> groupNames() { return plugin.config().serverGroups.keySet().stream().sorted(String.CASE_INSENSITIVE_ORDER).toList(); }
    private List<String> bannedNames() { return plugin.bans().all().stream().map(entry -> entry.lastKnownName).filter(PlayerRepository::isValidUsername).distinct().sorted(String.CASE_INSENSITIVE_ORDER).toList(); }
    private List<String> knownPlayers() { return plugin.players().knownUsernames().stream().toList(); }
    private static CompletableFuture<List<String>> completed(List<String> values) { return CompletableFuture.completedFuture(values); }
    private static List<String> filter(List<String> values, String remaining) { String lower = remaining.toLowerCase(Locale.ROOT); return values.stream().filter(value -> value.toLowerCase(Locale.ROOT).startsWith(lower)).toList(); }
}
