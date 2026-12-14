# DDS Manager

[中文](README.md) | **English**

A management plugin for authenticated Java Edition Velocity networks.

## Installation

Download the release files from [GitHub Releases](https://github.com/x-oOvOo-x/DDS-Manager/releases) and place the DM JAR in Velocity's `plugins/` directory. To manage MCDR backends, also place the matching `.mcdr` archive unchanged in each relevant MCDR instance's `plugins/` directory. The complete ZIP contains both plugins and installation guides. Back up `plugins/dds-manager/` before upgrading, then restart Velocity.

## Features

- UUID-based player profiles, built-in administrators, centralized `whitelist.json`, and per-server / server-group whitelists
- Last Server, Local/Global chat (Global includes server tags), cross-server Tab, cross-server switch arrow notifications, and `/seen`
- Vanilla three-dimension presence without additional backend mods or RCON for core features
- `/xtp` cross-server teleport with regular and CDA Camera destination policies
- Customizable server tags in Tab, optional dimension indicators, and vanilla-style ping bars
- Xaero/VoxelMap world identity synchronization
- Clickable chat components for whitelist pages, player details, server status, and more
- Hover authorization sources, click-to-add/remove actions, and one-step confirmation for dangerous operations
- Atomic JSON writes with backup recovery, asynchronous logging, and administrative auditing
- Nine built-in languages with customizable translations; network-wide UUID bans with login enforcement
- `@` / `@@` chat mentions with personal notification settings
- Optional MCDR backend status, start, stop, restart, and maintenance protection

## Cross-server Teleport (XTP)

Use `/xtp <player>` to teleport to a real online player on the same Velocity network. XTP is disabled by default. Administrators configure a policy for each destination server. Install Carpet DDS Addition (CDA) with XTP v2 support on the destination Fabric server.

```text
/dds xtp
/dds xtp creative normal
/dds xtp survival spectator
/dds xtp creative off
```

- `normal`: join the destination normally and perform a regular teleport.
- `spectator`: join normally and use CDA Camera teleport; the destination must enable `commandCamera`. Use `/c` to restore position and game mode according to Camera behavior.
- `off`: disable XTP to that destination without affecting ordinary server switching.

Managing XTP requires `dds-manager.xtp.manage` or administrator access. Existing whitelist and server admission checks still apply. Unconfigured destinations are denied; failures never fall back to another teleport mode. If switching succeeds but teleporting fails, the player is not automatically returned to the source server. Suggestions contain eligible real online players, not backend fake players.

Restrict backend access to the trusted Velocity proxy and configure protected player identity forwarding. XTP has no independent message signature. Compatible DDS Tweak Camera player selection can also use cross-server teleport.

See the [XTP protocol and deployment notes](docs/CROSS_SERVER_TELEPORT_CONTRACT.md) (Chinese).

## Chat and Logs

DM adds only cross-server switch arrow notifications, without extra join or leave notices. Native backend notices are unaffected. Chat and audit logs use the proxy's local time in `yyyy-MM-dd HH:mm:ss` format.

### Chat mentions

`@player` sends an action bar and experience pickup sound; `@@player` sends a title and three ascending electronic notes. Mentions respect chat visibility, target online real players only, and never rewrite native chat. Use `/dds mention [on|off]`, `/dds mention sound on|off`, or `/dds mention title on|off`. Administrators can adjust limits in the `chat` configuration and reload. Clients below 1.19.3 still receive text notifications, but not custom mention sounds or completions. Rate-limited urgent mentions may fall back to regular mentions, subject to the regular cooldown.

## Tab Display

Default layout:

```text
⁑ [S]PlayerID   + vanilla ping bars
```

The dimension symbol appears at the beginning of the display name after the player head, followed immediately by the server tag and authenticated Java username. All dimensions use one configurable symbol, `⁑` by default, without `[]`. DDS assigns the symbol color from the player's actual dimension: green for Overworld, red for Nether, light purple for End, and gray when unknown.

```json
"presence": {
  "showServerInTabName": true,
  "showDimensionInTabName": true,
  "dimensionSymbol": "⁑",
  "serverPrefixes": {
    "survival": "S",
    "creative": "C",
    "mirror": "M"
  },
  "serverLabels": {
    "survival": "<gradient:#55ff55:#00ffaa><bold>[S]</bold></gradient>"
  }
}
```

`dimensionSymbol` supports 1–4 visible characters and may be changed to `▏`, `│`, `|`, `·`, or a resource-pack font glyph. Its color cannot be overridden by configuration. Disabling `showDimensionInTabName` hides only the dimension symbol and does not affect the server tag or ping display.

DDS does not provide nicknames. Tab always shows the player's real Java username, and identity, whitelist entries, and permissions always use authenticated UUIDs/usernames.

## Server Name / Tag Formatting

Server tags have two configuration layers:

- `serverPrefixes`: short fallback values. For example, `"survival": "S"` is automatically displayed as `[S]`.
- `serverLabels`: complete tag templates. When configured, these replace `[S]` directly, including brackets, symbols, colors, and styles.

Example:

```json
"serverPrefixes": {
  "survival": "S",
  "creative": "C",
  "mirror": "M"
},
"serverLabels": {
  "survival": "<#55ff88><bold>[S]</bold></#55ff88>",
  "creative": "<gradient:#55ffff:#5555ff><bold>✦C✦</bold></gradient>",
  "mirror": "<light_purple><obfuscated>xx</obfuscated>M<obfuscated>xx</obfuscated></light_purple>"
}
```

DDS uses its own restricted style parser with MiniMessage-like syntax, without loading the MiniMessage runtime. Supported formats:

| Type | Example |
| --- | --- |
| Named color | `<green>[S]</green>`, `<light_purple>[M]</light_purple>` |
| RGB | `<#55ff88>[S]</#55ff88>` or `<color:#55ff88>[S]</color>` |
| Bold | `<bold>[S]</bold>` or `<b>[S]</b>` |
| Italic | `<italic>[S]</italic>`, `<i>[S]</i>`, `<em>[S]</em>` |
| Underline | `<underlined>[S]</underlined>` or `<u>[S]</u>` |
| Strikethrough | `<strikethrough>[S]</strikethrough>` or `<st>[S]</st>` |
| Obfuscated | `<obfuscated>xx</obfuscated>` or `<obf>xx</obf>` |
| Gradient | `<gradient:#55ffff:#5555ff>Creative</gradient>` |
| Rainbow | `<rainbow>Mirror</rainbow>`; use `<rainbow:0.25>Mirror</rainbow>` to adjust phase |
| Transition | `<transition:#55ff55:#5555ff:0.0>[S]</transition>`, phase range `-1` to `1` |
| Custom font | `<font:minecraft:default>[S]</font>`; may be combined with resource-pack font glyphs |
| Reset | `<reset>` |

Supported named colors: `black`, `dark_blue`, `dark_green`, `dark_aqua`, `dark_red`, `dark_purple`, `gold`, `gray`, `dark_gray`, `blue`, `green`, `aqua`, `red`, `light_purple`, `yellow`, and `white`. `grey` / `dark_grey` are also accepted.

To display `<`, `>`, or `\` literally, use `\<`, `\>`, or `\\`. Tag templates are limited to 128 Unicode code points. `<click>`, `<hover>`, `<insertion>`, unknown tags, malformed closing tags, and similar input are rejected to prevent interaction-event injection through configuration. DDS attaches its own required Hover/Click events separately at the component layer.

Resource-pack icon example: if a custom font maps `\uE001` to a server icon, you can use:

```json
"serverLabels": {
  "survival": "<font:dds:icons></font><#55ff88><bold>S</bold></#55ff88>"
}
```

The resulting Tab entries may look like:

```text
⁑ [S]PlayerID
⁑ ✦C✦PlayerID
⁑ <custom icon>SPlayerID
```

## Administrators and Permissions

On first startup, DDS generates `plugins/dds-manager/config.json`. Each configuration setting is annotated in Chinese and English with `//` comments, including server prefixes, labels, administrator UUIDs, and server group entries. After upgrading and restarting Velocity, DDS preserves the configuration values while regenerating bilingual comments. Back up the configuration before editing it; `/dds reload` only reads configuration and does not rewrite comments. Stop the proxy and add authenticated UUIDs:

```json
{
  "administrators": [
    "00000000-0000-0000-0000-000000000000"
  ]
}
```

Configured administrators are equivalent to `dds-manager.admin`: they can manage all DDS features and bypass the DDS whitelist. Regular players have no management permissions by default. `dds-manager.server.<server>` and `dds-manager.group.<group>` grant only server-entry authorization. Delegated management requires explicit fine-grained management permissions.

Public player commands include `/dds channel [local|global]` and `/dds seen <player>`. Help output and Tab completion are filtered by permission.

## Centralized Whitelist File

`plugins/dds-manager/whitelist.json` provides a centralized network whitelist similar to lls-manager:

```json
{
  "whitelist": ["Alice", "Bob"]
}
```

On first startup, DDS generates the file from existing network-wide authorization data. After editing it, run `/dds reload` and click `[Confirm]` once to synchronize. New names become pending entries and are bound to authenticated UUIDs on first login. Removing a name revokes only the network-wide scope; per-server and server-group authorization remains intact. If the file contains an invalid format or player name, the entire synchronization is rejected instead of partially deleting entries from incomplete data. Network-wide whitelist commands and snapshot imports also write back to this file automatically.

## Multilingual Support

DDS Manager includes nine built-in languages: Simplified Chinese `zh_CN`, Traditional Chinese `zh_TW`, English `en_US`, French `fr_FR`, Japanese `ja_JP`, Korean `ko_KR`, Russian `ru_RU`, German `de_DE`, and Spanish (Spain) `es_ES`. These translations apply to DDS Manager messages only; they do not change the language of Minecraft, Velocity, or other plugins.

`language.detectClientLanguage` in `config.json` is enabled by default and selects messages according to a player's client locale. Chinese clients in Hong Kong or Macau use `zh_TW` by default; Singapore Chinese clients use `zh_CN`. Unmatched locales fall back to `defaultLocale`, then missing message keys fall back to `fallbackLocale` / English. The Velocity console uses `consoleLocale`.

On first startup, bundled JSON language files are copied into `plugins/dds-manager/lang/`. Administrators can edit them or add language files following the `<language>_<COUNTRY>.json` naming pattern, then run `dds reload` to reload translations.

Routine INFO logs listing language packs are suppressed; invalid files, mismatched placeholders, and loading failures continue to produce warnings.

## Network-wide UUID Bans

Use the following commands to manage network-wide bans. The `dds-manager.ban.manage` permission grants add/remove access, while `dds-manager.ban.view` permits read-only queries; `dds-manager.admin` grants full administration.

```text
/dds ban add <player|uuid> [reason...]
/dds ban remove <player|uuid>
/dds ban list [page]
/dds ban check <player|uuid>
```

Bans use the authenticated UUID as the unique identifier and remain in effect when the player changes their name. Banning a connected player disconnects them immediately; subsequent logins are blocked during Velocity's `LoginEvent`. Administrator and whitelist-bypass privileges do not override bans. For players who have never joined this proxy, enter their authenticated UUID directly. Add/remove actions use the existing single-use confirmation, permission recheck, and audit logging.

Bans are stored separately from profiles and the whitelist in `plugins/dds-manager/bans.json`. A malformed or invalid file **blocks new logins** instead of being silently replaced with an empty ban list. After repairing the file, run `/dds reload`. Ban command messages follow the player's client language or the console locale; login-time messages use the configured default language if the client locale is not yet known.

## Compatibility

The build matrix covers Velocity 3.4.0, 3.5.1, 4.0.0, 4.1.0, 4.1.1, 4.2.0, 4.3.0, 4.3.1, and 4.3.2-SNAPSHOT. The plugin targets Java 17 bytecode; run Velocity with its required Java version. Minecraft 26.4 clients require a proxy build supporting that protocol (4.3.2-SNAPSHOT build 54 or a subsequent build containing the same support). CI does not establish runtime validation of every proxy, client, and backend combination.

## Whitelist Snapshots and Reliability

`/dds whitelist export [file]` creates UUID-based snapshots, preserving separate historical accounts even if they shared the same username. During import, known UUIDs retain their current names, preventing authorization from being transferred from an old account to a newer account with the same name. Unknown names remain pending for compatibility with older name-based snapshots. Imports validate the entire file first; invalid UUIDs, player names, authorization entries, or duplicate identities reject the whole import. Disk-write failures are reported separately, and successfully persisted entries are not rolled back.

Administrative tasks re-check player connection and permissions immediately before execution; queued actions are cancelled if permission is revoked or the player disconnects. Configuration changes take effect only after a successful disk write. Failed reloads retain the current runtime configuration. If the configuration cannot be read at startup, DDS continues with a safe default that keeps the whitelist enabled.

## Common Administrative Commands

```text
/dds status
/dds server [server]
/dds player <player>
/dds reload
/dds alert <message...>
/dds ban add|remove|list|check <player|uuid> [reason...]
/dds whitelist status|on|off
/dds whitelist add|remove all <player...>
/dds whitelist add|remove server <server> <player...>
/dds whitelist add|remove group <group> <player...>
/dds whitelist list [page|player]
/dds whitelist check <player> <server>
/dds whitelist export|import [file]
/dds group create|delete <group>
/dds group add|remove <group> <server...>
/dds group list [group]
```

Dangerous operations require a single-use confirmation. Players click `[Confirm]` in-game; the Velocity proxy console displays a command that can be typed as `dds confirm <token>` (without `/`). Tokens expire after two minutes and can be used only once. Permissions are rechecked at confirmation time. Audit logs are stored in `logs/audit-YYYY-MM-DD.log`.

## MCDR Backend Lifecycle

Manage local MCDReforged backends with `/dds server start|stop|restart|cancel|status`. Install the optional packed `.mcdr` in each MCDR instance; keep the archive intact. MCDReforged 2.14.0+ and Velocity must run on the same host, normally under the same OS account. The bridge uses loopback only, discovers its dynamic port automatically, and matches the backend by its registered port. MCDR must remain running when Minecraft stops.

The bridge is enabled by default via `serverLifecycle.enabled`; changing the flag requires a Velocity restart. Stop/restart defaults to a 60-second countdown, denies new connections during maintenance, and aborts if players remain when the countdown ends. Readiness requires the MCDR startup event and a successful Velocity ping. Status access requires `dds-manager.server.view`; lifecycle management requires `dds-manager.server.lifecycle.manage`.

See the [installation guide](mcdr/README.md) and [deployment and acceptance guide](docs/SERVER_LIFECYCLE_TEST.md).

## Build and License

```bash
./gradlew clean build
```

The build produces the Java JAR, the packed MCDR plugin and a complete test ZIP. The bridge version is generated from `gradle.properties`.

DDS Manager is distributed under GPL-3.0. Third-party licenses and upstream acknowledgements are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## Major Contributor

[plusls](https://github.com/plusls) — author of [lls-manager](https://github.com/plusls/lls-manager) and a contributor to DDS Manager. DDS's product direction, cross-server management concept, and original requirements were inspired by lls-manager.
