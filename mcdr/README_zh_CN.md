# DDS Manager Bridge

DDS Manager（Velocity）的可选 MCDR 桥接插件，要求 MCDReforged 2.14.0 或更新版本。

## 安装

1. 将 DDS Manager JAR 安装到 Velocity 的 `plugins/` 目录。
2. 将 `DDS-Manager-Bridge-<版本>.mcdr` 放到每个需要管理的 MCDR 实例的 `plugins/` 目录，无需解压。
3. 重启 Velocity，加载或重载 MCDR 插件（也可重启 MCDR），执行 `/dds server` 查看连接情况。

Velocity 和 MCDR 应运行在同一台机器上，默认使用同一系统账号及临时目录。桥接仅通过本机回环地址自动发现动态端口，根据子服端口匹配后端。Minecraft 进程停止后 MCDR 仍须保持运行。无需额外 Python 依赖、固定端口、RCON 或逐服插件配置。

## 构建

在仓库根目录运行 `./gradlew mcdrPackage verifyMcdrDistribution`（Windows：`gradlew.bat mcdrPackage verifyMcdrDistribution`）。构建从 `gradle.properties` 读取版本并展开 `mcdr/mcdreforged.plugin.json` 中的版本占位符，在 `build/distributions/` 生成标准 MCDR 包并附带根目录许可证。源码元数据是构建模板，请安装生成的归档而非源码目录。插件 ID 保持 `dds_manager_bridge`，通信协议版本仍为 1。
