# XTP 协议与部署说明

XTP 允许同一 Velocity 群组中的在线真人玩家在现有准入规则下传送。

## 配置与使用

```text
/xtp <player>
/dds xtp
/dds xtp <server> normal|spectator|off
```

XTP 默认关闭；管理员可以按 Velocity 注册的目标服务器名称设置策略。管理命令需要 `dds-manager.xtp.manage` 或管理员权限。

- `normal`：正常进入目标服后执行普通传送。
- `spectator`：正常进入目标服后使用 CDA Camera 传送。目标服必须开启 `commandCamera`，使用 `/c` 按 Camera 原有规则恢复位置和模式。
- `off`：不提供该目标服的 XTP，不影响正常进入服务器。

目标 Fabric 子服需安装支持 XTP v2 的 CDA。XTP 不绕过现有白名单和后端准入限制；玩家已经处于目标服时无需重复切服。DT 的兼容 Camera 玩家选择器也可以使用 XTP。DM 不注册 `/ctp`，不覆盖原版 `/tp`。

## 安全边界

后端端口必须仅允许可信 Velocity 访问，并正确配置受保护的玩家身份转发。XTP 不提供独立消息签名，不应部署在可由客户端直接连接的后端网络。

Velocity 消费 `ddsmanager:xtp` 通道上的客户端消息。传送请求与真实在线玩家、目标服务器、策略和承载连接绑定；切服后再次检查目标在线状态、目标策略和访问权限。CDA 检查连接身份、请求时效及一次性请求 UUID。回执须与原请求类型、请求 UUID 和当前后端连接匹配。

## v2 协议

- 通道：`ddsmanager:xtp`
- NORMAL 请求 type=1，ACK type=2；Camera 请求 type=7，ACK type=8。
- 请求 58 字节：version=2、type、request UUID、actor UUID、target UUID、Unix epoch 毫秒时间戳。
- 回执 19 字节：version=2、type、request UUID、status（0 成功、1 目标不可用、2 拒绝、3 执行失败）。
- DM 请求超时 8 秒，CDA 请求时效 10 秒；未知版本或类型不执行传送。

## 失败行为

目标离线、目标策略关闭、权限不满足或目标服拒绝时，XTP 不执行或不继续传送。Camera 失败不会降级为普通传送。切服成功但传送失败时，玩家留在目标服，不自动切回来源服。命令补全不包含后端假人或其他代理的玩家。
