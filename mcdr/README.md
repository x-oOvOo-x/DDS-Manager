# DDS Manager Bridge

Optional companion plugin for DDS Manager (Velocity). Requires MCDReforged 2.14.0+.

## Installation

1. Install the DDS Manager JAR into Velocity's `plugins/` directory.
2. Copy `DDS-Manager-Bridge-<version>.mcdr` into each managed MCDR instance's `plugins/` directory. Keep the archive intact.
3. Restart Velocity and load/reload the MCDR plugin (or restart MCDR). Run `/dds server` to check the connection.

Velocity and MCDR must run on the same machine; by default use the same OS account and temporary directory. The loopback bridge discovers its dynamic port automatically and matches the backend by its configured server port. Keep MCDR running when Minecraft is stopped. No extra Python dependency, fixed port, RCON, or per-backend plugin configuration is required.

## Build

From the repository root, run `./gradlew mcdrPackage verifyMcdrDistribution` (Windows: `gradlew.bat mcdrPackage verifyMcdrDistribution`). The build expands the version in `mcdr/mcdreforged.plugin.json` from `gradle.properties`, produces a standard MCDR archive in `build/distributions/`, and embeds the repository license. The source metadata is a build template; install the generated archive, not the source directory. The plugin ID is unchanged (`dds_manager_bridge`); wire protocol version remains 1.
