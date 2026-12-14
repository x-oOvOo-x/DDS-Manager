package ddsmanager.service;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.scheduler.ScheduledTask;
import ddsmanager.DdsManagerPlugin;
import ddsmanager.config.PluginConfig;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Proxy-only mention notifications; never rewrites backend chat. */
public final class ChatMentionService implements AutoCloseable {
    private static final Pattern MENTION = Pattern.compile("(?<![A-Za-z0-9_@])(@{1,2})([A-Za-z0-9_]{1,16})(?![A-Za-z0-9_@])");
    private final DdsManagerPlugin plugin;
    private final Map<Pair, Long> normalUntil = new HashMap<>(), urgentUntil = new HashMap<>();
    private final Map<UUID, Long> recipientUntil = new HashMap<>();
    private final Map<Player, Set<String>> completions = new IdentityHashMap<>();
    private final Map<Player, ServerConnection> completionConnections = new IdentityHashMap<>();
    private List<Presence> previousPresence = List.of();
    private boolean previousEnabled, previousBridge, closed;
    private ScheduledTask refreshTask;

    public ChatMentionService(DdsManagerPlugin plugin) { this.plugin = plugin; }

    public synchronized void start() {
        refreshTask = plugin.proxy().getScheduler().buildTask(plugin, this::refresh)
                .repeat(1, TimeUnit.SECONDS).schedule();
    }

    static Map<String, Boolean> parse(String message) {
        Map<String, Boolean> names = new LinkedHashMap<>();
        var matcher = MENTION.matcher(message);
        while (matcher.find()) {
            String name = matcher.group(2).toLowerCase(Locale.ROOT);
            if (name.equals("all") || name.equals("everyone")) continue;
            names.merge(name, matcher.group(1).length() == 2, (a, b) -> a || b);
        }
        return names;
    }

    static boolean visible(String senderServer, String recipientServer, String senderChannel, String recipientChannel, boolean bridge) {
        return senderServer != null && recipientServer != null && (senderServer.equalsIgnoreCase(recipientServer)
                || bridge && "global".equalsIgnoreCase(senderChannel) && "global".equalsIgnoreCase(recipientChannel));
    }

    private static String server(Player player) {
        return player.getCurrentServer().map(c -> c.getServerInfo().getName()).orElse(null);
    }

    private boolean visible(Player sender, Player recipient) {
        if (sender == recipient || sender.getUniqueId().equals(recipient.getUniqueId())) return false;
        var a = plugin.sessions().get(sender).orElse(null);
        var b = plugin.sessions().get(recipient).orElse(null);
        return a != null && b != null && visible(server(sender), server(recipient), a.channel, b.channel, plugin.config().features.bridgeChat);
    }

    public synchronized void notify(Player sender, String message) {
        PluginConfig.Chat settings = plugin.config().chat;
        if (closed || !settings.mentionEnabled || !message.contains("@")) return;
        int total = 0, urgentCount = 0;
        long now = System.nanoTime();
        for (var entry : parse(message).entrySet()) {
            if (total >= settings.maxMentions) break;
            Player target = plugin.proxy().getPlayer(entry.getKey()).orElse(null);
            if (target == null || !target.isActive() || !visible(sender, target)) continue;
            var profile = plugin.sessions().get(target).orElse(null);
            if (profile == null || !profile.mentionEnabled) continue;
            Pair pair = new Pair(sender.getUniqueId(), target.getUniqueId());
            boolean urgent = entry.getValue() && urgentCount < settings.maxUrgentMentions
                    && available(urgentUntil, pair, now) && available(recipientUntil, target.getUniqueId(), now);
            if (!urgent && !available(normalUntil, pair, now)) continue;
            normalUntil.put(pair, deadline(now, settings.mentionCooldownSeconds));
            if (urgent) {
                urgentUntil.put(pair, deadline(now, settings.urgentCooldownSeconds));
                recipientUntil.put(target.getUniqueId(), deadline(now, settings.urgentRecipientCooldownSeconds));
                urgentCount++;
            }
            total++;
            deliver(sender, target, message, urgent, settings);
        }
    }

    private static <K> boolean available(Map<K, Long> map, K key, long now) {
        Long until = map.get(key);
        return until == null || now - until >= 0;
    }
    private static long deadline(long now, int seconds) { return now + TimeUnit.SECONDS.toNanos(seconds); }

    private void deliver(Player sender, Player target, String message, boolean urgent, PluginConfig.Chat settings) {
        var profile = plugin.sessions().get(target).orElse(null);
        ServerConnection connection = target.getCurrentServer().orElse(null);
        if (profile == null || connection == null) return;
        String server = server(sender);
        Component badge = plugin.presence().switchBadge(target, server);
        String name = sender.getUsername();
        Component notice = Component.text(plugin.language().format(target, "mention.notice", "player", name), NamedTextColor.YELLOW);
        if (urgent && settings.mentionTitle && profile.mentionTitle) {
            Component title = Component.text(plugin.language().format(target, "mention.notice", "player", name), NamedTextColor.GOLD);
            Component subtitle = badge.append(Component.space()).append(Component.text(preview(message, target.getUsername()), NamedTextColor.YELLOW));
            target.showTitle(Title.title(title, subtitle, Title.Times.times(Duration.ZERO, Duration.ofMillis(settings.urgentTitleMillis), Duration.ofMillis(300))));
        } else {
            target.sendActionBar(badge.append(Component.space()).append(notice));
        }
        if (!settings.mentionSound || !profile.mentionSound || !supportsSound(target)) return;
        if (!urgent) {
            play(target, Key.key(settings.mentionSoundId), settings.mentionVolume, settings.mentionPitch);
            return;
        }
        Key key = Key.key(settings.urgentSoundId);
        play(target, key, settings.urgentVolume, settings.urgentPitchStart);
        for (int i = 1; i <= 2; i++) {
            float pitch = settings.urgentPitchStart + i * settings.urgentPitchStep;
            plugin.proxy().getScheduler().buildTask(plugin, () -> delayedSound(sender, target, connection, settings, key, pitch))
                    .delay((long) i * settings.urgentSoundIntervalMillis, TimeUnit.MILLISECONDS).schedule();
        }
    }

    static String preview(String message, String username) {
        String clean = MENTION.matcher(message).replaceAll(match -> match.group(2).equalsIgnoreCase(username) ? "" : java.util.regex.Matcher.quoteReplacement(match.group()));
        clean = clean.strip().replaceAll("\\s+", " ");
        int length = clean.codePointCount(0, clean.length());
        return length <= 32 ? clean : clean.substring(0, clean.offsetByCodePoints(0, 32)) + "…";
    }

    private synchronized void delayedSound(Player sender, Player target, ServerConnection connection, PluginConfig.Chat settings, Key key, float pitch) {
        if (closed || !target.isActive() || target.getCurrentServer().orElse(null) != connection
                || plugin.config().chat != settings || !settings.mentionEnabled || !settings.mentionSound || !visible(sender, target)) return;
        var profile = plugin.sessions().get(target).orElse(null);
        if (profile != null && profile.mentionEnabled && profile.mentionSound) play(target, key, settings.urgentVolume, pitch);
    }

    private static boolean supportsSound(Player player) { return player.getProtocolVersion().getProtocol() >= 761; } // 1.19.3
    private static void play(Player player, Key key, float volume, float pitch) {
        player.playSound(Sound.sound(key, Sound.Source.MASTER, volume, pitch), Sound.Emitter.self());
    }

    private synchronized void refresh() {
        if (closed) return;
        long now = System.nanoTime();
        normalUntil.values().removeIf(until -> now - until >= 0);
        urgentUntil.values().removeIf(until -> now - until >= 0);
        recipientUntil.values().removeIf(until -> now - until >= 0);
        var config = plugin.config();
        List<Presence> current = plugin.proxy().getAllPlayers().stream().filter(Player::isActive)
                .map(p -> new Presence(p, p.getCurrentServer().orElse(null), server(p), plugin.sessions().get(p).map(profile -> profile.channel).orElse(null)))
                .filter(p -> p.server() != null && p.channel() != null)
                .sorted(Comparator.comparing(p -> p.player().getUniqueId())).toList();
        if (current.equals(previousPresence) && config.chat.mentionEnabled == previousEnabled && config.features.bridgeChat == previousBridge) return;
        previousPresence = current;
        previousEnabled = config.chat.mentionEnabled;
        previousBridge = config.features.bridgeChat;
        completions.keySet().removeIf(p -> !p.isActive());
        completionConnections.keySet().removeIf(p -> !p.isActive());
        Set<Player> viewers = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Presence viewer : current) {
            Player p = viewer.player();
            if (p.getProtocolVersion().getProtocol() < 761) continue;
            viewers.add(p);
            Set<String> next = new TreeSet<>();
            if (previousEnabled) for (Presence target : current) {
                if (p.getUniqueId().equals(target.player().getUniqueId())
                        || !visible(viewer.server(), target.server(), viewer.channel(), target.channel(), previousBridge)) continue;
                String name = target.player().getUsername();
                if (name.equalsIgnoreCase("all") || name.equalsIgnoreCase("everyone")) continue;
                next.add("@" + name); next.add("@@" + name);
            }
            updateCompletions(p, next, completionConnections.put(p, viewer.connection()) != viewer.connection());
        }
        for (Player stale : List.copyOf(completions.keySet())) if (!viewers.contains(stale)) updateCompletions(stale, Set.of(), false);
        completionConnections.keySet().removeIf(p -> !viewers.contains(p));
    }

    private void updateCompletions(Player player, Set<String> next, boolean resend) {
        Set<String> old = completions.getOrDefault(player, Set.of());
        Set<String> removed = new HashSet<>(old); removed.removeAll(next);
        Set<String> added = new HashSet<>(next); if (!resend) added.removeAll(old);
        if (!removed.isEmpty()) player.removeCustomChatCompletions(removed);
        if (!added.isEmpty()) player.addCustomChatCompletions(added);
        if (next.isEmpty()) completions.remove(player); else completions.put(player, next);
    }

    @Override public synchronized void close() {
        closed = true;
        if (refreshTask != null) refreshTask.cancel();
        for (Player player : List.copyOf(completions.keySet())) if (player.isActive()) updateCompletions(player, Set.of(), false);
        completions.clear(); completionConnections.clear(); normalUntil.clear(); urgentUntil.clear(); recipientUntil.clear(); previousPresence = List.of();
    }

    private record Pair(UUID sender, UUID recipient) {}
    private record Presence(Player player, ServerConnection connection, String server, String channel) {}
}
