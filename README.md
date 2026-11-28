# LiveTowns

Living, growing NPC villages for Paper, Purpur and Folia. Server-side only: vanilla Java and
Bedrock (Geyser) clients need no mods.

> Status: **Phase 1, project scaffolding.** The build, plugin descriptor, configuration layer and
> the Paper/Folia scheduler abstraction are in place. Gameplay systems arrive in later phases.

## Requirements

| | |
|---|---|
| Server | Paper / Purpur / Folia 1.21.11+ |
| Java | 21+ |
| Optional | PacketEvents, Vault, PlaceholderAPI, WorldEdit / FAWE |

## Building

```bash
./gradlew build
```

The plugin jar is `build/libs/LiveTowns-<version>.jar`. BoostedYAML, HikariCP and the MariaDB driver
are shaded and relocated under `dev.ninetwofive.livetowns.libs`; SQLite uses the driver bundled with
Paper.

## Layout

```
src/main/java/dev/ninetwofive/livetowns/
├── LiveTownsPlugin.java          entry point, lifecycle wiring
├── config/                       BoostedYAML loading, validated settings snapshot, MiniMessage messages
└── scheduler/                    TaskScheduler abstraction + Paper and Folia implementations
src/main/resources/
├── plugin.yml                    folia-supported: true, permissions, soft-dependencies
├── config.yml                    gameplay, performance and storage options
└── messages.yml                  all player-facing text (MiniMessage)
```

## Threading rule

Never call `Bukkit.getScheduler()` or the Folia schedulers directly. All work goes through
`TaskScheduler` (`plugin.scheduler()`), chosen by what the work touches: `runGlobal*`,
`runAtLocation*` / `runAtChunk*`, `runAtEntity*` or `runAsync*`.
