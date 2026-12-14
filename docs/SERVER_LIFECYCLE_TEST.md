# DM Server Lifecycle / MCDR bridge test

Acceptance guide for DDS Manager and the optional packed MCDR bridge. Use matching artifacts from the same build.

## Installation

1. Install `DDS-Manager-<version>.jar` into Velocity `plugins/`.
2. Copy `DDS-Manager-Bridge-<version>.mcdr` into each MCDR instance's `plugins/` directory. Do not extract the archive.
3. Restart Velocity and MCDR, or reload the MCDR plugin.
4. No RCON, SSH, MCSManager, public management port, or per-server plugin configuration is required.

The bridge asks the operating system to assign an available TCP port and binds only to `127.0.0.1`; it does not reserve or depend on any fixed port. The allocator also excludes every port configured for a registered Velocity backend, including offline backends, before publishing the selected port. Velocity publishes the selected port and a random authentication token in `dds-manager-mcdr-bridge.json` under the operating-system temporary directory. MCDR reads this file automatically and connects outbound. The file is removed when Velocity shuts down normally; after a crash, MCDR retries until a new discovery file appears. The bridge reads `working_directory/server.properties` and matches `server-port` to a unique Velocity backend port. Ambiguous matches are rejected rather than attached to the wrong backend.

MCDR 2.14.0 or newer is required. MCDR must remain running when the Minecraft process is stopped. By default, Velocity and MCDR should run under the same operating-system account so they share the temporary directory and its protected discovery file.

## Commands

- `/dds server` — list backends and MCDR lifecycle status
- `/dds server status [server]` — show lifecycle status
- `/dds server start <server>` — start a stopped backend
- `/dds server stop <server> [seconds]` — safe stop; default countdown is 60 seconds
- `/dds server restart <server> [seconds]` — safe restart; default countdown is 60 seconds
- `/dds server cancel <server>` — cancel a pending countdown

Stop/restart is refused if players remain connected when the countdown ends. Move them to another backend first. New connections to the target are denied while the operation is pending. Stop and restart use the existing DDS confirmation flow. Grant `dds-manager.server.view` to users who should inspect status and `dds-manager.server.lifecycle.manage` to users who may start, stop, restart, or cancel operations. Built-in DDS administrators retain the existing admin bypass.

## Acceptance tests

1. Verify the bridge's dynamically assigned port differs from every registered Velocity backend port, including at least one stopped backend.
2. Verify each MCDR instance registers under the correct Velocity backend name and `/dds server` shows the agent connected.
3. Stop one Minecraft backend through MCDR; verify it becomes offline while MCDR remains connected.
4. Run `/dds server start <server>`; verify the server starts and readiness is announced only after the MCDR startup event and a successful Velocity ping.
5. Run `/dds server restart <server>`; verify countdown, maintenance blocking, safe stop, restart, and ready notification.
6. Try connecting to the target during countdown; verify the connection is denied.
7. Keep a player on the target until countdown ends; verify the operation aborts instead of disconnecting the player.
8. Cancel a countdown and verify maintenance mode is removed.
9. Stop MCDR; verify DM marks the agent unknown/disconnected and refuses lifecycle commands.
10. Restart Velocity while MCDR remains running; verify automatic reconnection and state recovery.

## Security and limits

The listener binds exclusively to loopback, uses a random per-start authentication token, and accepts only fixed `START`, `STOP`, and `RESTART` actions. It does not accept arbitrary commands or shell text. The discovery file is restricted to its owner where POSIX permissions are supported; on Windows it inherits the temporary directory ACL. Processes running under the same operating-system account are treated as trusted. If MCDR itself exits, a system service manager is required to restart MCDR.

Changing the `serverLifecycle.enabled` flag requires a Velocity restart. Use the following regression checks when deploying or upgrading.

## Status and notification regression

- The server list shows one line per backend (name | state | player count). Hover or click for addresses, groups, fallback and MCDR connection information. An unconnected bridge does not imply an offline backend.
- Check start, stop, restart and cancel notifications for the operator and other players; duplicate state events should not repeat announcements.
- Check console confirmations, cancellation and rescheduling, permission revocation, online-player protection, and visibility of failure details.
- Existing custom language files remain supported; check the nine built-in translations and new lifecycle message keys.

## Packed bridge migration

Confirm that the loaded plugin ID is `dds_manager_bridge` and its reported version matches the JAR. Verify reload, automatic reconnect after restarting Velocity, and stop/start/restart with the packed plugin.
