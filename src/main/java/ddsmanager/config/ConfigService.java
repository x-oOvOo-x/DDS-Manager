package ddsmanager.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import ddsmanager.data.AtomicJsonStore;
import ddsmanager.util.ServerLabelFormatter;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

public final class ConfigService {
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();
    private final Path path; private final AtomicJsonStore store; private final Logger logger;
    private volatile List<String> validationWarnings = List.of();
    public ConfigService(Path dataDirectory, AtomicJsonStore store, Logger logger) { path = dataDirectory.resolve("config.json"); this.store = store; this.logger = logger; }

    public PluginConfig load() {
        try { return read(true); }
        catch (IOException e) {
            validationWarnings = List.of("$: " + errorDetail(e)); logger.error("Failed to load config {}, using safe defaults", path, e);
            PluginConfig fallback = new PluginConfig(); fallback.features.whitelist = true; fallback.normalize(); return fallback;
        }
    }
    public PluginConfig loadForReload() throws IOException { return read(false); }
    private PluginConfig read(boolean initialize) throws IOException {
        try {
            PluginConfig config = store.read(path, PluginConfig.class, ConfigService::stripComments).orElseGet(() -> initialize ? new PluginConfig() : null);
            if (config == null) throw new IOException("Config file not found; keeping current configuration");
            List<String> warnings = validate(config); config.normalize(); if (initialize) save(config);
            validationWarnings = List.copyOf(warnings); warnings.forEach(w -> logger.warn("DDS Manager config: {}", w)); return config;
        } catch (RuntimeException e) { throw new IOException("Invalid configuration: " + errorDetail(e), e); }
    }
    public void save(PluginConfig config) throws IOException { store.writeText(path, render(config)); }
    public List<String> validationWarnings() { return validationWarnings; }

    static String stripComments(String text) {
        StringBuilder out = new StringBuilder(text.length()); boolean string = false, escaped = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (string) { out.append(c); if (escaped) escaped = false; else if (c == '\\') escaped = true; else if (c == '"') string = false; continue; }
            if (c == '"') { string = true; out.append(c); continue; }
            if (c == '/' && i + 1 < text.length() && text.charAt(i + 1) == '/') { i += 2; while (i < text.length() && text.charAt(i) != '\n' && text.charAt(i) != '\r') i++; i--; continue; }
            if (c == '/' && i + 1 < text.length() && text.charAt(i + 1) == '*') { i += 2; while (i + 1 < text.length() && (text.charAt(i) != '*' || text.charAt(i + 1) != '/')) { if (text.charAt(i) == '\n' || text.charAt(i) == '\r') out.append(text.charAt(i)); i++; } i++; continue; }
            out.append(c);
        }
        return out.toString();
    }

    static String render(PluginConfig c) {
        StringBuilder s = new StringBuilder("{\n");
        comment(s, 1, "配置格式版本，由 DDS 自动维护，请勿手动降低", "Configuration schema version, managed by DDS. Do not decrease it manually."); value(s, 1, "schemaVersion", c.schemaVersion, true);
        comment(s, 1, "功能总开关", "Feature toggles"); line(s, 1, "\"features\": {");
        comment(s, 2, "是否启用 DDS 统一白名单", "Enable the DDS unified whitelist"); value(s, 2, "whitelist", c.features.whitelist, true);
        comment(s, 2, "是否记住玩家最后所在服务器并在下次连接时优先返回", "Remember a player's last server and prefer it on reconnect"); value(s, 2, "rememberLastServer", c.features.rememberLastServer, true);
        comment(s, 2, "是否启用 DDS Local/Global 跨服聊天桥接", "Enable DDS Local/Global cross-server chat bridging"); value(s, 2, "bridgeChat", c.features.bridgeChat, true);
        comment(s, 2, "是否记录聊天日志", "Record chat logs"); value(s, 2, "chatLog", c.features.chatLog, true);
        comment(s, 2, "是否同步跨服 Tab 列表与 Presence 信息", "Synchronize cross-server tab lists and presence information"); value(s, 2, "syncTabList", c.features.syncTabList, true);
        comment(s, 2, "是否启用 DM 跨服切换箭头通知（兼容旧配置键 bridgeJoinLeave）", "Enable DM server-switch arrow notifications (legacy config key: bridgeJoinLeave)"); value(s, 2, "bridgeJoinLeave", c.features.bridgeJoinLeave, true);
        comment(s, 2, "是否同步 Xaero/VoxelMap 使用的世界标识", "Synchronize world identifiers used by Xaero/VoxelMap"); value(s, 2, "minimapWorldSync", c.features.minimapWorldSync, true);
        comment(s, 2, "是否允许通过 Velocity 权限节点授予服务器访问权限", "Allow Velocity permission nodes to grant server access"); value(s, 2, "permissionBasedAccess", c.features.permissionBasedAccess, false); line(s, 1, "},");

        comment(s, 1, "玩家和控制台语言设置", "Player and console language settings"); line(s, 1, "\"language\": {");
        comment(s, 2, "玩家默认语言（语言文件代码）", "Default player language (locale file code)"); value(s, 2, "defaultLocale", c.language.defaultLocale, true);
        comment(s, 2, "当前语言缺少文本时使用的回退语言", "Fallback language when a message key is missing"); value(s, 2, "fallbackLocale", c.language.fallbackLocale, true);
        comment(s, 2, "控制台输出语言", "Language used for console messages"); value(s, 2, "consoleLocale", c.language.consoleLocale, true);
        comment(s, 2, "是否根据玩家客户端语言自动选择翻译", "Automatically choose translations based on player client language"); value(s, 2, "detectClientLanguage", c.language.detectClientLanguage, false); line(s, 1, "},");

        comment(s, 1, "连接路由设置", "Connection routing settings"); line(s, 1, "\"routing\": {");
        comment(s, 2, "是否尊重 Velocity 首次选出的初始服务器", "Respect the initial server selected by Velocity"); value(s, 2, "respectInitialServer", c.routing.respectInitialServer, true);
        comment(s, 2, "无可用目标时使用的回退服务器名；留空表示不指定", "Fallback server name when no preferred target is available; empty means unset"); value(s, 2, "fallbackServer", c.routing.fallbackServer, false); line(s, 1, "},");

        comment(s, 1, "跨服目标策略；可使用 /dds xtp <server> normal|spectator|off 设置", "Destination policy; use /dds xtp <server> normal|spectator|off"); line(s, 1, "\"crossServerTeleport\": {");
        comment(s, 2, "跨服传送总开关；默认拒绝", "Master toggle for cross-server teleport; deny by default"); value(s, 2, "enabled", c.crossServerTeleport.enabled, true);
        Map<String, String> policies = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        c.crossServerTeleport.destinations.forEach((name, policy) -> policies.put(name, policy.name()));
        comment(s, 2, "目标服务器传送策略：NORMAL 普通 TP，SPECTATOR Camera TP；未配置不提供跨服传送", "NORMAL: regular TP; SPECTATOR: Camera TP; unlisted targets unavailable for XTP"); stringMap(s, 2, "destinations", policies, "服务器 %s 的传送策略", "Teleport policy for server %s", false);
        line(s, 1, "},");

        comment(s, 1, "MCDR 子服务器生命周期管理；仅监听本机回环地址", "MCDR backend lifecycle management; loopback only"); line(s, 1, "\"serverLifecycle\": {");
        comment(s, 2, "是否启用本机 MCDR 管理桥接", "Enable the local MCDR management bridge"); value(s, 2, "enabled", c.serverLifecycle.enabled, true);
        comment(s, 2, "服务端启动超时，单位秒", "Backend startup timeout in seconds"); value(s, 2, "startupTimeoutSeconds", c.serverLifecycle.startupTimeoutSeconds, true);
        comment(s, 2, "关闭/重启默认倒计时，单位秒；0 表示立即执行", "Default stop/restart countdown in seconds; 0 means immediate"); value(s, 2, "defaultCountdownSeconds", c.serverLifecycle.defaultCountdownSeconds, false);
        line(s, 1, "},");

        comment(s, 1, "聊天设置；同服原生聊天保持子服原样，DDS 不追加服务器标签", "Chat settings; native same-server chat stays unchanged without DDS server labels"); line(s, 1, "\"chat\": {");
        comment(s, 2, "新玩家默认聊天频道，可选 local 或 global", "Default chat channel for new players: local or global"); value(s, 2, "defaultChannel", c.chat.defaultChannel, true);
        comment(s, 2, "启用聊天 @ 和 @@ 提醒", "Enable chat @ and @@ mentions"); value(s, 2, "mentionEnabled", c.chat.mentionEnabled, true);
        comment(s, 2, "启用提及提示音", "Enable mention sounds"); value(s, 2, "mentionSound", c.chat.mentionSound, true);
        comment(s, 2, "重点提及使用屏幕标题", "Use screen titles for urgent mentions"); value(s, 2, "mentionTitle", c.chat.mentionTitle, true);
        comment(s, 2, "普通提及音效资源位置", "Regular mention sound resource location"); value(s, 2, "mentionSoundId", c.chat.mentionSoundId, true);
        comment(s, 2, "重点提及音效资源位置", "Urgent mention sound resource location"); value(s, 2, "urgentSoundId", c.chat.urgentSoundId, true);
        comment(s, 2, "普通提示音音量", "Regular mention sound volume"); value(s, 2, "mentionVolume", c.chat.mentionVolume, true);
        comment(s, 2, "重点提示音音量", "Urgent mention sound volume"); value(s, 2, "urgentVolume", c.chat.urgentVolume, true);
        comment(s, 2, "普通提示音音调", "Regular mention sound pitch"); value(s, 2, "mentionPitch", c.chat.mentionPitch, true);
        comment(s, 2, "重点提示音初始音调", "Initial urgent mention pitch"); value(s, 2, "urgentPitchStart", c.chat.urgentPitchStart, true);
        comment(s, 2, "重点提示音每次增加音调", "Urgent mention pitch increment"); value(s, 2, "urgentPitchStep", c.chat.urgentPitchStep, true);
        comment(s, 2, "普通提及冷却（秒）", "Regular mention cooldown in seconds"); value(s, 2, "mentionCooldownSeconds", c.chat.mentionCooldownSeconds, true);
        comment(s, 2, "重点提及同一发送者冷却（秒）", "Urgent mention cooldown per sender in seconds"); value(s, 2, "urgentCooldownSeconds", c.chat.urgentCooldownSeconds, true);
        comment(s, 2, "接收者重点提及全局冷却（秒）", "Urgent mention cooldown per recipient in seconds"); value(s, 2, "urgentRecipientCooldownSeconds", c.chat.urgentRecipientCooldownSeconds, true);
        comment(s, 2, "每条消息最多提醒人数", "Maximum recipients per message"); value(s, 2, "maxMentions", c.chat.maxMentions, true);
        comment(s, 2, "每条消息最多重点提醒人数", "Maximum urgent recipients per message"); value(s, 2, "maxUrgentMentions", c.chat.maxUrgentMentions, true);
        comment(s, 2, "重点标题停留毫秒数", "Urgent title stay duration in milliseconds"); value(s, 2, "urgentTitleMillis", c.chat.urgentTitleMillis, true);
        comment(s, 2, "重点电子音间隔毫秒数", "Urgent sound interval in milliseconds"); value(s, 2, "urgentSoundIntervalMillis", c.chat.urgentSoundIntervalMillis, false); line(s, 1, "},");

        comment(s, 1, "跨服显示与服务器标签设置", "Cross-server display and server label settings"); line(s, 1, "\"presence\": {");
        comment(s, 2, "是否显示玩家切换服务器的提示", "Show notifications when players switch servers"); value(s, 2, "showServerSwitches", c.presence.showServerSwitches, true);
        comment(s, 2, "是否在 Tab 玩家名中显示服务器标签", "Show server labels next to player names in the tab list"); value(s, 2, "showServerInTabName", c.presence.showServerInTabName, true);
        comment(s, 2, "是否在 Tab 玩家名中显示维度状态符号", "Show dimension status symbols in the tab list"); value(s, 2, "showDimensionInTabName", c.presence.showDimensionInTabName, true);
        comment(s, 2, "服务器名到简写的映射；未配置完整标签时显示为 [简写]", "Map server names to abbreviations; display [abbreviation] if no full label is set"); stringMap(s, 2, "serverPrefixes", c.presence.serverPrefixes, "服务器 %s 的简写", "Abbreviation for server %s", true);
        comment(s, 2, "服务器名到完整标签模板的映射；支持 DDS 受限 MiniMessage 风格，留空则使用 serverPrefixes", "Map server names to full label templates; supports DDS restricted MiniMessage styling. Empty entries use serverPrefixes"); stringMap(s, 2, "serverLabels", c.presence.serverLabels, "服务器 %s 的完整标签模板", "Full label template for server %s", true);
        comment(s, 2, "Tab 中统一使用的维度符号，颜色由主世界/下界/末地状态决定", "Shared tab-list dimension symbol; color depends on Overworld, Nether or End"); value(s, 2, "dimensionSymbol", c.presence.dimensionSymbol, false); line(s, 1, "},");

        comment(s, 1, "数据持久化设置", "Data persistence settings"); line(s, 1, "\"persistence\": {");
        comment(s, 2, "脏数据定期写盘间隔，单位为秒，最小值 1", "Interval for flushing dirty data to disk, in seconds (minimum 1)"); value(s, 2, "flushIntervalSeconds", c.persistence.flushIntervalSeconds, true);
        comment(s, 2, "离线玩家缓存保留时间，单位为分钟，最小值 1", "Offline player cache retention time, in minutes (minimum 1)"); value(s, 2, "cacheMinutes", c.persistence.cacheMinutes, false); line(s, 1, "},");

        comment(s, 1, "DDS 内置管理员的正版玩家 UUID 列表；管理员拥有全部管理权限并绕过 DDS 白名单", "Online-mode player UUIDs of built-in DDS administrators; they can manage everything and bypass the DDS whitelist"); stringList(s, 1, "administrators", c.administrators, "管理员 UUID", "Administrator UUID", true);
        comment(s, 1, "服务器组配置；键为组名，值为该组包含的 Velocity 服务器名", "Server groups: keys are group names; values list the Velocity servers in each group"); groupMap(s, 1, "serverGroups", c.serverGroups, false);
        return s.append("}\n").toString();
    }

    private static void stringMap(StringBuilder s, int d, String key, Map<String, String> map, String zhNote, String enNote, boolean comma) {
        line(s, d, JSON.toJson(key) + ": {"); int i = 0, n = map == null ? 0 : map.size();
        if (map != null) for (var e : map.entrySet()) {
            comment(s, d + 1, zhNote.formatted(e.getKey()), enNote.formatted(e.getKey()));
            value(s, d + 1, e.getKey(), e.getValue(), ++i < n);
        }
        line(s, d, "}" + (comma ? "," : ""));
    }
    private static void stringList(StringBuilder s, int d, String key, Collection<String> values, String zhNote, String enNote, boolean comma) {
        line(s, d, JSON.toJson(key) + ": ["); int i = 0, n = values == null ? 0 : values.size();
        if (values != null) for (String v : values) {
            comment(s, d + 1, zhNote + "：" + v, enNote + ": " + v);
            line(s, d + 1, JSON.toJson(v) + (++i < n ? "," : ""));
        }
        line(s, d, "]" + (comma ? "," : ""));
    }
    private static void groupMap(StringBuilder s, int d, String key, Map<String, Set<String>> groups, boolean comma) {
        line(s, d, JSON.toJson(key) + ": {"); int gi = 0, gn = groups == null ? 0 : groups.size();
        if (groups != null) for (var e : groups.entrySet()) {
            comment(s, d + 1, "服务器组 " + e.getKey(), "Server group " + e.getKey());
            line(s, d + 1, JSON.toJson(e.getKey()) + ": [");
            int i = 0, n = e.getValue() == null ? 0 : e.getValue().size();
            if (e.getValue() != null) for (String v : e.getValue()) {
                comment(s, d + 2, "该组包含服务器 " + v, "Server in this group: " + v);
                line(s, d + 2, JSON.toJson(v) + (++i < n ? "," : ""));
            }
            line(s, d + 1, "]" + (++gi < gn ? "," : ""));
        }
        line(s, d, "}" + (comma ? "," : ""));
    }
    private static void value(StringBuilder s, int d, String key, Object value, boolean comma) { line(s, d, JSON.toJson(key) + ": " + JSON.toJson(value) + (comma ? "," : "")); }
    private static void comment(StringBuilder s, int d, String chinese, String english) {
        line(s, d, "// " + chinese);
        line(s, d, "// " + english);
    }
    private static void line(StringBuilder s, int d, String text) { s.append("  ".repeat(d)).append(text).append('\n'); }

    private static List<String> validate(PluginConfig c) {
        List<String> w = new ArrayList<>();
        if (c.schemaVersion != 2) w.add("$.schemaVersion: 仅支持 2，已升级");
        if (c.features == null) w.add("$.features: 缺失或为 null，已恢复默认值");
        if (c.language == null) w.add("$.language: 缺失或为 null，已恢复默认值");
        if (c.routing == null) w.add("$.routing: 缺失或为 null，已恢复默认值");
        if (c.serverLifecycle == null) w.add("$.serverLifecycle: 缺失或为 null，已恢复默认值");
        else {
            if (c.serverLifecycle.startupTimeoutSeconds < 30 || c.serverLifecycle.startupTimeoutSeconds > 1800) w.add("$.serverLifecycle.startupTimeoutSeconds: 必须在 30-1800 之间，已修正");
            if (c.serverLifecycle.defaultCountdownSeconds < 0 || c.serverLifecycle.defaultCountdownSeconds > 3600) w.add("$.serverLifecycle.defaultCountdownSeconds: 必须在 0-3600 之间，已修正");
        }
        if (c.crossServerTeleport == null) w.add("$.crossServerTeleport: 缺失或为 null，已恢复安全默认值");
        else if (c.crossServerTeleport.destinations != null)
            c.crossServerTeleport.destinations.forEach((name, policy) -> {
                if (name == null || name.isBlank() || !name.equals(name.trim()) || name.length() > 64 || policy == null)
                    w.add("$.crossServerTeleport.destinations: 存在非法或未知的目标服策略，已忽略");
            });
        if (c.chat == null) w.add("$.chat: 缺失或为 null，已恢复默认值");
        else if (!"local".equalsIgnoreCase(c.chat.defaultChannel) && !"global".equalsIgnoreCase(c.chat.defaultChannel)) w.add("$.chat.defaultChannel: 只能是 local/global，已回退为 local");
        if (c.presence == null) w.add("$.presence: 缺失或为 null，已恢复默认值"); else validatePresence(c.presence, w);
        if (c.persistence == null) w.add("$.persistence: 缺失或为 null，已恢复默认值"); else {
            if (c.persistence.flushIntervalSeconds < 1) w.add("$.persistence.flushIntervalSeconds: 必须 >= 1，已修正为 1");
            if (c.persistence.cacheMinutes < 1) w.add("$.persistence.cacheMinutes: 必须 >= 1，已修正为 1");
        }
        if (c.administrators == null) w.add("$.administrators: 缺失或为 null，已恢复为空列表"); else {
            int i = 0; for (String admin : c.administrators) { if (!PluginConfig.isValidUuid(admin)) w.add("$.administrators[" + i + "]: 必须是正版玩家 UUID，该项会被忽略"); i++; }
        }
        if (c.serverGroups == null) w.add("$.serverGroups: 缺失或为 null，已恢复为空对象"); else for (var e : c.serverGroups.entrySet()) {
            String name = e.getKey(), base = "$.serverGroups." + (name == null ? "<null>" : name);
            if (!PluginConfig.isValidGroupName(name)) w.add(base + ": 组名只能包含字母、数字、_、-、.，长度 1-32，该项会被忽略");
            if (e.getValue() == null) w.add(base + ": 服务器列表为 null，已恢复为空列表");
            else if (e.getValue().stream().anyMatch(v -> v == null || v.isBlank())) w.add(base + ": 含空服务器名，空值会被忽略");
        }
        return w;
    }

    private static void validatePresence(PluginConfig.Presence p, List<String> w) {
        if (p.serverPrefixes == null) w.add("$.presence.serverPrefixes: 缺失或为 null，已恢复默认值"); else {
            Set<String> prefixes = new HashSet<>();
            for (var e : p.serverPrefixes.entrySet()) {
                String server = e.getKey(), prefix = e.getValue(), base = "$.presence.serverPrefixes." + (server == null ? "<null>" : server);
                if (server == null || server.isBlank()) w.add(base + ": 服务器名不能为空，该项会被忽略");
                if (!PluginConfig.isValidServerPrefix(prefix)) w.add(base + ": 前缀须为 1-12 个非空白字符且不能包含 []，该项会被忽略");
                else if (!prefixes.add(prefix.trim().toLowerCase(Locale.ROOT))) w.add(base + ": 前缀 " + prefix.trim() + " 与其他服务器重复，Hover 会显示真实服务器名");
            }
        }
        if (p.serverLabels == null) w.add("$.presence.serverLabels: 缺失或为 null，已恢复为空对象并沿用 [serverPrefix]"); else for (var e : p.serverLabels.entrySet()) {
            String server = e.getKey(), label = e.getValue(), base = "$.presence.serverLabels." + (server == null ? "<null>" : server);
            if (server == null || server.isBlank()) w.add(base + ": 服务器名不能为空，该项会被忽略");
            if (!PluginConfig.isValidServerLabelTemplate(label)) w.add(base + ": 标签须为 1-128 个字符且不能包含控制字符，该项会被忽略");
            else if (!ServerLabelFormatter.isValid(label)) w.add(base + ": MiniMessage 样式无效，将按纯文本显示");
        }
        if (!PluginConfig.isValidDimensionSymbol(p.dimensionSymbol)) w.add("$.presence.dimensionSymbol: 维度符号须为 1-4 个可见字符，已恢复为 ⁑");
    }

    private static String errorDetail(Throwable error) {
        String detail = error.getClass().getSimpleName();
        for (Throwable t = error; t != null; t = t.getCause()) if (t.getMessage() != null && !t.getMessage().isBlank()) detail = t.getMessage();
        return detail.replace('\n', ' ').replace('\r', ' ');
    }
}
