# EasyServers

**Minecraft Velocity plugin** · Java 21 · v1.1.0 · [nob_boy](https://github.com/nobboym)

[Download the latest JAR](https://github.com/nobboym/EasyServers/releases/latest) · [Commands, permissions and API](REFERENCE.md) · [All plugins](https://github.com/nobboym)

**Server switching, queue priorities and direct routing.** Route players to backend servers and manage queues at the proxy. Each server ID becomes a command. Its aliases share the same queue, so players keep their place when they use another alias.

## Using EasyServers

Use `/smp` or `/lobby` with the sample routes. `/queue status` checks a position and `/leavequeue` cancels a wait.

`/easyservers status` lists queues. Staff with `easyservers.admin` can run `/easyservers pause smp`, `/easyservers resume smp` and `/easyservers reload`.

## Configuration

List public backend IDs from `velocity.toml` in `config.properties`. Use `OFF` for direct connections, `FULL` to wait on unavailable servers or `ALWAYS` for batched transfers.

[config.properties](src/main/resources/config.properties)

## Build and install

Install on a Velocity proxy. The Gradle check task runs the included queue and settings tests.

1. Install JDK 21 and Gradle 8.12.
2. Run `gradle build` from the repository root.
3. Copy the JAR from `build/libs/` to the Velocity `plugins/` directory and restart the proxy.
