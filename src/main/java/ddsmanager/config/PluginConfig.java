package ddsmanager.config;

import java.util.*;
import java.util.concurrent.*;

public final class PluginConfig {
    private static final String GROUP_NAME_PATTERN = "[A-Za-z0-9_.-]{1,32}";
    public int schemaVersion = 2;
    public Features features = new Features(); public Routing routing = new Routing(); public Chat chat = new Chat();
    public Presence presence = new Presence(); public Persistence persistence = new Persistence(); public Language language = new Language();
    public CrossServerTeleport crossServerTeleport = new CrossServerTeleport(); public ServerLifecycle serverLifecycle = new ServerLifecycle();
    public Set<String> administrators = new ConcurrentSkipListSet<>(String.CASE_INSENSITIVE_ORDER);
    public Map<String, Set<String>> serverGroups = new ConcurrentSkipListMap<>(String.CASE_INSENSITIVE_ORDER);

    public void normalize() {
        schemaVersion = 2; features = features == null ? new Features() : features; routing = routing == null ? new Routing() : routing;
        chat = chat == null ? new Chat() : chat; presence = presence == null ? new Presence() : presence; persistence = persistence == null ? new Persistence() : persistence; language = language == null ? new Language() : language;
        crossServerTeleport = crossServerTeleport == null ? new CrossServerTeleport() : crossServerTeleport; crossServerTeleport.normalize();
        serverLifecycle = serverLifecycle == null ? new ServerLifecycle() : serverLifecycle; serverLifecycle.normalize();
        routing.fallbackServer = safe(routing.fallbackServer); chat.defaultChannel = normalizeChannel(chat.defaultChannel); chat.normalize(); presence.normalize(); language.normalize();
        persistence.flushIntervalSeconds = Math.max(1, persistence.flushIntervalSeconds); persistence.cacheMinutes = Math.max(1, persistence.cacheMinutes);
        Set<String> admins = new ConcurrentSkipListSet<>(String.CASE_INSENSITIVE_ORDER);
        if (administrators != null) administrators.stream().filter(Objects::nonNull).map(String::trim).filter(PluginConfig::isValidUuid).map(v -> UUID.fromString(v).toString()).forEach(admins::add);
        administrators = admins;
        Map<String, Set<String>> groups = new ConcurrentSkipListMap<>(String.CASE_INSENSITIVE_ORDER);
        if (serverGroups != null) serverGroups.forEach((name, servers) -> {
            if (!isValidGroupName(name)) return; Set<String> values = new ConcurrentSkipListSet<>(String.CASE_INSENSITIVE_ORDER);
            if (servers != null) servers.stream().filter(Objects::nonNull).map(String::trim).filter(s -> !s.isEmpty()).forEach(values::add);
            groups.computeIfAbsent(name.trim(), ignored -> new ConcurrentSkipListSet<>(String.CASE_INSENSITIVE_ORDER)).addAll(values);
        });
        serverGroups = groups;
    }

    public static String normalizeChannel(String value) { return "global".equalsIgnoreCase(value) ? "global" : "local"; }
    public static boolean isValidGroupName(String value) { return value != null && value.trim().matches(GROUP_NAME_PATTERN); }
    public static boolean isValidUuid(String value) { if (value == null || value.isBlank()) return false; try { return UUID.fromString(value.trim()).toString().equalsIgnoreCase(value.trim()); } catch (IllegalArgumentException ignored) { return false; } }
    public static boolean isValidServerPrefix(String value) {
        if (value == null) return false; String v = value.trim();
        return !v.isEmpty() && v.codePointCount(0, v.length()) <= 12 && v.codePoints().noneMatch(c -> Character.isISOControl(c) || Character.isWhitespace(c) || c == '[' || c == ']');
    }
    public static boolean isValidServerLabelTemplate(String value) { if (value == null) return false; String v = value.trim(); return !v.isEmpty() && v.codePointCount(0, v.length()) <= 128 && v.codePoints().noneMatch(Character::isISOControl); }
    public static boolean isValidDimensionSymbol(String value) { if (value == null) return false; String v = value.trim(); return !v.isEmpty() && v.codePointCount(0, v.length()) <= 4 && v.codePoints().noneMatch(Character::isISOControl); }
    private static String safe(String value) { return value == null ? "" : value.trim(); }

    public static final class Features {
        public boolean whitelist = false, rememberLastServer = true, bridgeChat = true, chatLog = false, syncTabList = true,
                bridgeJoinLeave = true, minimapWorldSync = true, permissionBasedAccess = true;
    }
    /** Locale settings for player-facing and console messages. */
    public static final class Language {
        public String defaultLocale = "en_US", fallbackLocale = "en_US", consoleLocale = "en_US";
        public boolean detectClientLanguage = true;
        private void normalize() {
            defaultLocale = normalizeLocale(defaultLocale, "en_US");
            fallbackLocale = normalizeLocale(fallbackLocale, "en_US");
            consoleLocale = normalizeLocale(consoleLocale, "en_US");
        }
        private static String normalizeLocale(String code, String fallback) {
            if (code == null || !code.matches("(?i)[a-z]{2,3}[_-][a-z]{2}")) return fallback;
            String[] parts = code.replace('-', '_').split("_");
            return parts[0].toLowerCase(Locale.ROOT) + "_" + parts[1].toUpperCase(Locale.ROOT);
        }
    }
    public static final class Routing { public boolean respectInitialServer = true; public String fallbackServer = ""; }
    public static final class Chat {
        public String defaultChannel = "global";
        public boolean mentionEnabled = true, mentionSound = true, mentionTitle = true;
        public String mentionSoundId = "minecraft:entity.experience_orb.pickup", urgentSoundId = "minecraft:block.note_block.bit";
        public float mentionVolume = 1f, urgentVolume = 1f, mentionPitch = 1f, urgentPitchStart = 1f, urgentPitchStep = .25f;
        public int mentionCooldownSeconds = 3, urgentCooldownSeconds = 15, urgentRecipientCooldownSeconds = 5;
        public int maxMentions = 5, maxUrgentMentions = 2, urgentTitleMillis = 2500, urgentSoundIntervalMillis = 150;
        private void normalize() {
            mentionSoundId = soundKey(mentionSoundId, "minecraft:entity.experience_orb.pickup");
            urgentSoundId = soundKey(urgentSoundId, "minecraft:block.note_block.bit");
            mentionVolume = clampFloat(mentionVolume, 0f, 1f, 1f);
            urgentVolume = clampFloat(urgentVolume, 0f, 1f, 1f);
            mentionPitch = clampFloat(mentionPitch, .5f, 2f, 1f);
            urgentPitchStart = clampFloat(urgentPitchStart, .5f, 2f, 1f);
            urgentPitchStep = clampFloat(urgentPitchStep, 0f, (2f - urgentPitchStart) / 2f, .25f);
            mentionCooldownSeconds = clamp(mentionCooldownSeconds, 1, 300);
            urgentCooldownSeconds = clamp(urgentCooldownSeconds, 1, 300);
            urgentRecipientCooldownSeconds = clamp(urgentRecipientCooldownSeconds, 1, 300);
            maxMentions = clamp(maxMentions, 1, 20);
            maxUrgentMentions = clamp(maxUrgentMentions, 1, maxMentions);
            urgentTitleMillis = clamp(urgentTitleMillis, 500, 5000);
            urgentSoundIntervalMillis = clamp(urgentSoundIntervalMillis, 50, 1000);
        }
        private static String soundKey(String value, String fallback) {
            return value != null && value.matches("[a-z0-9_.-]+:[a-z0-9/._-]+") ? value : fallback;
        }
        private static float clampFloat(float value, float min, float max, float fallback) {
            return Math.max(min, Math.min(max, Float.isFinite(value) ? value : fallback));
        }
        private static int clamp(int value, int min, int max) { return Math.max(min, Math.min(max, value)); }
    }

    public static final class Presence {
        public boolean showServerSwitches = true, showServerInTabName = true, showDimensionInTabName = true;
        public Map<String, String> serverPrefixes = defaultPrefixes();
        public Map<String, String> serverLabels = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        public String dimensionSymbol = "⁑";

        public String serverPrefix(String server) { if (server != null) for (var e : serverPrefixes.entrySet()) if (e.getKey().equalsIgnoreCase(server)) return e.getValue(); return server == null || server.isBlank() ? "?" : server; }
        public String serverLabel(String server) { if (server != null) for (var e : serverLabels.entrySet()) if (e.getKey().equalsIgnoreCase(server)) return e.getValue(); return "[" + serverPrefix(server) + "]"; }
        private void normalize() {
            if (serverPrefixes == null) serverPrefixes = defaultPrefixes(); else {
                Map<String, String> values = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
                serverPrefixes.forEach((server, prefix) -> { if (server != null && !server.isBlank() && isValidServerPrefix(prefix)) values.put(server.trim(), prefix.trim()); }); serverPrefixes = values;
            }
            Map<String, String> labels = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            if (serverLabels != null) serverLabels.forEach((server, label) -> { if (server != null && !server.isBlank() && isValidServerLabelTemplate(label)) labels.put(server.trim(), label.trim()); }); serverLabels = labels;
            dimensionSymbol = isValidDimensionSymbol(dimensionSymbol) ? dimensionSymbol.trim() : "⁑";
        }
        private static Map<String, String> defaultPrefixes() { Map<String, String> map = new TreeMap<>(String.CASE_INSENSITIVE_ORDER); map.put("survival", "S"); map.put("creative", "C"); map.put("mirror", "M"); return map; }
    }

    /**
     * Explicit destination-server policy for future trusted /xtp handoffs.
     * 跨服目标服策略为显式白名单，未知目标默认拒绝。
     */
    public static final class CrossServerTeleport {
        public enum Policy { DENY, NORMAL, SPECTATOR }
        public boolean enabled = false;
        public Map<String, Policy> destinations = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

        public Policy policyFor(String serverName) {
            return serverName == null ? Policy.DENY : destinations.getOrDefault(serverName, Policy.DENY);
        }

        private void normalize() {
            Map<String, Policy> clean = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            if (destinations != null) destinations.forEach((server, policy) -> {
                if (server != null && !server.isBlank() && server.equals(server.trim())
                        && server.length() <= 64 && policy != null) clean.put(server, policy);
            });
            destinations = clean;
        }
    }

    public static final class ServerLifecycle { public boolean enabled = true; public int startupTimeoutSeconds = 300, defaultCountdownSeconds = 60; private void normalize() { startupTimeoutSeconds = Math.max(30, Math.min(1800, startupTimeoutSeconds)); defaultCountdownSeconds = Math.max(0, Math.min(3600, defaultCountdownSeconds)); } }
    public static final class Persistence { public int flushIntervalSeconds = 5, cacheMinutes = 15; }
}
