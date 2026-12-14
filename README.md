# DDS Manager

**中文** | [English](README_en_us.md)

面向 Java 正版 Velocity 群组服的管理插件。

## 安装

从 [GitHub Releases](https://github.com/x-oOvOo-x/DDS-Manager/releases) 下载发行文件，将 DM JAR 放入 Velocity 的 `plugins/` 目录。需要管理 MCDR 子服时，再将配套 `.mcdr` 原样放入各 MCDR 实例的 `plugins/` 目录，无需解压。双端 ZIP 提供完整安装包。升级前请备份 `plugins/dds-manager/`，然后重启 Velocity。

## 功能

- UUID 玩家档案、内置管理员、统一 `whitelist.json`、分服/服务器组白名单
- Last Server、Local/Global 聊天（Global 含服务器标签）、跨服 Tab、跨服切换箭头通知、`/seen`
- 原版三维度 Presence；基础功能无需新增后端 Mod，也不使用 RCON
- `/xtp` 跨服传送；目标服支持普通传送或 CDA Camera 传送
- Tab 支持自定义服务器标签、可开关维度状态符号和原版 Ping 信号格
- Xaero/VoxelMap 世界标识同步
- 白名单分页、玩家详情、服务器状态等可点击聊天组件
- Hover 授权来源、点击添加/移除、危险操作单次确认
- JSON 原子写入与备份恢复、异步日志、管理审计
- 九种内置语言、全网 UUID 封禁
- `@` / `@@` 聊天提及与个人提醒设置
- 可选 MCDR 子服状态、启动、关闭、重启及维护保护

## 跨服传送（XTP）

`/xtp <玩家>` 可传送至同一 Velocity 群组中在线的真人玩家。XTP 默认关闭，需要管理员按目标服务器配置传送模式，并在目标 Fabric 子服安装支持 XTP v2 的 Carpet DDS Addition（CDA）。

```text
/dds xtp
/dds xtp creative normal
/dds xtp survival spectator
/dds xtp creative off
```

- `normal`：正常进入目标服后执行普通传送。
- `spectator`：正常进入目标服后使用 CDA Camera 传送；目标服需开启 `commandCamera`，使用 `/c` 按 Camera 规则恢复位置和游戏模式。
- `off`：关闭该目标服的 XTP，不影响普通切服。

管理命令需要 `dds-manager.xtp.manage` 或管理员权限。玩家仍需满足现有白名单和服务器准入条件；目标服未配置、目标玩家离线或传送失败时不会自动降级为其他模式。切服成功但传送失败时，不自动切回来源服。命令补全仅包含符合当前准入及目标策略的在线真人玩家，不包含后端假人。

部署时必须限制后端入口仅可信 Velocity 可访问，并正确配置受保护的玩家身份转发。XTP 不使用独立消息签名。DT 的 Camera 玩家选择器可通过匹配的跨服传送功能联动使用。

更多信息见 [XTP 协议与部署说明](docs/CROSS_SERVER_TELEPORT_CONTRACT.md)。

## 聊天与日志

DM 只额外显示跨服切换箭头通知，不额外发送登录或退出通知；子服原版通知保持不变。聊天和审计日志使用代理本地时间，格式为 `yyyy-MM-dd HH:mm:ss`。

### 聊天提及

`@玩家名` 发送 Action Bar 和经验球提示音；`@@玩家名` 发送屏幕标题及三段升调电子音。仅提醒当前聊天频道可见的在线真人，保留原版聊天，不改变聊天颜色。玩家使用 `/dds mention [on|off]`、`/dds mention sound on|off`、`/dds mention title on|off` 设置个人提醒；管理员可在 `chat` 配置中调整限制并重载。1.19.3 以下客户端仍显示文字提醒，但不播放自定义提醒音，也不提供提及补全。重点提醒受冷却限制时尝试降级为普通提醒，普通提醒仍受自身冷却限制。

## Tab 显示

默认布局：

```text
⁑ [S]PlayerID   + 原版 Ping 信号格
```

维度符号位于头像后的显示名最前方，服务器标签与正版 ID 紧挨显示。维度统一使用一个可自定义符号，默认 `⁑`，不加 `[]`；符号颜色由 DDS 根据真实维度固定决定：主世界绿色、下界红色、末地淡紫色、未知灰色。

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

`dimensionSymbol` 支持 1–4 个可见字符，可改为 `▏`、`│`、`|`、`·` 或资源包字体 Glyph；颜色不可通过配置覆盖。关闭 `showDimensionInTabName` 后只隐藏维度符号，不影响服务器标签或 Ping。

DDS 不提供昵称功能，Tab 始终显示玩家真实 Java 用户名；身份、白名单和权限始终以正版 UUID/用户名为准。

## 服务器名称 / 标签格式

服务器标签有两层配置：

- `serverPrefixes`：简写回退值。例如 `"survival": "S"` 会自动显示为 `[S]`。
- `serverLabels`：完整标签模板。配置后直接替代 `[S]`，括号、符号、颜色和样式都由模板决定。

例如：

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

DDS 使用自己的受限样式解析器，语法为 MiniMessage 风格，但不会加载 MiniMessage 运行库。可用格式：

| 类型 | 写法示例 |
| --- | --- |
| 命名颜色 | `<green>[S]</green>`、`<light_purple>[M]</light_purple>` |
| RGB | `<#55ff88>[S]</#55ff88>` 或 `<color:#55ff88>[S]</color>` |
| 粗体 | `<bold>[S]</bold>` 或 `<b>[S]</b>` |
| 斜体 | `<italic>[S]</italic>`、`<i>[S]</i>`、`<em>[S]</em>` |
| 下划线 | `<underlined>[S]</underlined>` 或 `<u>[S]</u>` |
| 删除线 | `<strikethrough>[S]</strikethrough>` 或 `<st>[S]</st>` |
| 混淆 | `<obfuscated>xx</obfuscated>` 或 `<obf>xx</obf>` |
| 渐变 | `<gradient:#55ffff:#5555ff>Creative</gradient>` |
| 彩虹 | `<rainbow>Mirror</rainbow>`；可写 `<rainbow:0.25>Mirror</rainbow>` 调整相位 |
| 过渡色 | `<transition:#55ff55:#5555ff:0.0>[S]</transition>`，相位范围 `-1`～`1` |
| 自定义字体 | `<font:minecraft:default>[S]</font>`；可配合资源包字体 Glyph |
| 重置 | `<reset>` |

支持的命名颜色：`black`、`dark_blue`、`dark_green`、`dark_aqua`、`dark_red`、`dark_purple`、`gold`、`gray`、`dark_gray`、`blue`、`green`、`aqua`、`red`、`light_purple`、`yellow`、`white`；`grey` / `dark_grey` 也可用。

需要直接显示 `<`、`>` 或 `\` 时可写 `\<`、`\>`、`\\`。标签模板最长 128 个 Unicode 码点。`<click>`、`<hover>`、`<insertion>`、未知标签、闭合错误等会被拒绝，避免通过配置注入交互事件；DDS 自己需要的 Hover/Click 会在组件层单独附加。

资源包自定义图标示例：假设资源包字体将 `\uE001` 映射为服务器图标，可写：

```json
"serverLabels": {
  "survival": "<font:dds:icons></font><#55ff88><bold>S</bold></#55ff88>"
}
```

最终 Tab 可得到类似：

```text
⁑ [S]PlayerID
⁑ ✦C✦PlayerID
⁑ <自定义图标>SPlayerID
```

## 管理员与权限

首次启动生成 `plugins/dds-manager/config.json`。配置文件中的每个设置都有中文和英文两行 `//` 注释（服务器前缀、标签、管理员 UUID 和服务器组条目同样如此）；更新插件并重启 Velocity 后，会保留配置值并重新生成中英双语注释。修改配置前建议备份原文件，`/dds reload` 只读取配置，不会主动重写注释。停止代理后填写正版 UUID：

```json
{
  "administrators": [
    "00000000-0000-0000-0000-000000000000"
  ]
}
```

配置管理员与 `dds-manager.admin` 等价：可管理全部功能并绕过 DDS 白名单。普通玩家默认没有管理权限；`dds-manager.server.<server>` 和 `dds-manager.group.<group>` 只提供进服授权。若要委派管理，必须显式授予细粒度管理节点。

公开玩家命令包括 `/dds channel [local|global]` 和 `/dds seen <player>`。帮助和 Tab 补全会按权限过滤。

## 统一白名单文件

`plugins/dds-manager/whitelist.json` 可像 lls-manager 一样集中编辑全网白名单：

```json
{
  "whitelist": ["Alice", "Bob"]
}
```

首次启动会根据现有全网授权生成该文件。修改后执行 `/dds reload` 并点击一次 `[Confirm]` 即可同步：新增名字会成为 pending，首次正版登录后绑定 UUID；移除名字只撤销全网 scope，玩家的分服/服务器组授权仍保留。文件格式或玩家名无效时整次同步被拒绝，不会按残缺内容部分删除。命令修改全网白名单和快照导入后也会自动回写此文件。

## 多语言支持

DDS Manager 内置九种语言：简体中文 `zh_CN`、繁体中文 `zh_TW`、英语 `en_US`、法语 `fr_FR`、日语 `ja_JP`、韩语 `ko_KR`、俄语 `ru_RU`、德语 `de_DE`、西班牙语（西班牙）`es_ES`。这些是 DDS Manager 自身消息的翻译，不会改变 Minecraft、Velocity 或其他插件的语言。

`config.json` 中的 `language.detectClientLanguage` 默认启用，可按玩家客户端语言选择对应翻译；香港、澳门的中文客户端默认使用 `zh_TW`，新加坡中文客户端使用 `zh_CN`；无匹配语言时回退至配置的 `defaultLocale`，缺失消息键再回退至 `fallbackLocale` / 英语。控制台使用 `consoleLocale`。首次加载会将内置 JSON 文件复制到 `plugins/dds-manager/lang/`，可编辑翻译或添加符合 `<language>_<COUNTRY>.json` 规则的语言文件，再用 `dds reload` 热重载。

启动时不再输出语言包加载列表的 INFO 消息；文件损坏、变量不匹配或加载失败时，仍保留相应警告日志。

## 全网 UUID 封禁

管理员可使用以下命令，权限 `dds-manager.ban.manage` 控制添加/解除封禁，`dds-manager.ban.view` 控制只读查询；`dds-manager.admin` 具备全部管理权限。

```text
/dds ban add <player|uuid> [reason...]
/dds ban remove <player|uuid>
/dds ban list [page]
/dds ban check <player|uuid>
```

封禁以正版 UUID 为唯一身份标识，不因改名失效。已连接玩家封禁后立即断线，重新登录在 Velocity `LoginEvent` 阶段拦截；管理员和白名单放行不绕过封禁。未登录过的玩家可直接输入 UUID。增删操作采用已有的二次确认、权限复查和审计记录。

数据写入 `plugins/dds-manager/bans.json`，与玩家资料和白名单分开持久化；损坏或无效文件导致**拒绝新登录**，不会自动以空封禁表覆盖原文件。修复后使用 `/dds reload` 重新加载。封禁命令的显示语言由客户端语言或控制台语言设置决定；登录尚未确定客户端语言时使用配置默认语言。

## 兼容性

构建矩阵包含 Velocity 3.4.0、3.5.1、4.0.0、4.1.0、4.1.1、4.2.0、4.3.0、4.3.1 及 4.3.2-SNAPSHOT。插件字节码目标为 Java 17；实际运行 Java 版本须满足 Velocity 自身要求。Minecraft 26.4 客户端须使用支持该协议的 Velocity 构建（4.3.2-SNAPSHOT build 54 或后续包含相同支持的版本）。CI 通过不代表所有代理、客户端及后端组合均已实机验证。

## 白名单快照与可靠性

`/dds whitelist export [file]` 生成 UUID 快照，历史同名账号分别保存；导入时已知 UUID 保持当前名字，不将旧账号授权转给同名新账号。未知名字仍作为 pending，兼容旧版按玩家名保存的快照。导入会先校验完整文件，无效 UUID、玩家名、授权或重复身份会拒绝整次导入；磁盘写入失败会单独报告，已成功保存的条目不会回滚。

管理任务执行前再次检查连接与权限，排队期间撤权或退出会取消操作。配置修改写盘成功后才生效；重载配置失败时保留运行配置。启动时无法读取配置则继续使用白名单开启的安全默认值。

## 常用管理命令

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

危险操作统一使用单次确认：游戏内玩家点击 `[Confirm]`；Velocity 后台控制台会显示可手动输入的 `dds confirm <token>`（不加 `/`），确认令牌有效期两分钟且只能使用一次。确认后仍会检查操作权限。审计日志位于 `logs/audit-YYYY-MM-DD.log`。

## MCDR 子服务器生命周期管理

DM 可通过本机 MCDR Bridge 管理由 MCDR 启动的 Velocity 后端：`/dds server start|stop|restart|cancel|status`。桥接插件仅绑定 `127.0.0.1`，由操作系统动态分配端口，并排除全部已注册子服端口（包括离线子服）；再通过系统临时目录中的发现文件让 MCDR 自动连接；按 MCDR 工作目录中的 `server.properties` 自动匹配 Velocity 后端端口。MCDR 2.14.0+ 必须保持运行，才能在 Minecraft 进程停止后继续接收启动请求。安装时将标准 `.mcdr` 桥接插件放入各 MCDR 实例的 `plugins/` 目录，无需解压。默认启用 `serverLifecycle.enabled`，不需要该功能时可关闭（重启 Velocity 生效）。关闭与重启默认倒计时 60 秒，维护期间拒绝新连接，倒计时结束仍有在线玩家时取消操作。MCDR 启动完成且 Velocity Ping 成功后才发送就绪通知。查看权限为 `dds-manager.server.view`，管理权限为 `dds-manager.server.lifecycle.manage`。

详见 [中文安装说明](mcdr/README_zh_CN.md) / [English guide](mcdr/README.md) 和 [部署与验收说明](docs/SERVER_LIFECYCLE_TEST.zh-CN.md)。

## 构建与许可

```bash
./gradlew clean build
```

构建会生成 Java JAR、标准 MCDR 包和双端测试 ZIP；MCDR 包版本由 `gradle.properties` 自动生成。

项目按 GPL-3.0 分发。第三方许可与上游致谢见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

## 重大贡献者

[plusls](https://github.com/plusls) — [lls-manager](https://github.com/plusls/lls-manager) 的作者与 DDS Manager 的贡献者。DDS 的产品方向、跨服管理思路和最初需求源自 lls-manager。
