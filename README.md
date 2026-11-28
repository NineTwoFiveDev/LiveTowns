# LiveTowns

Living, growing NPC villages for Paper, Purpur and Folia. Server-side only: vanilla Java and
Bedrock (Geyser) clients need no mods.

> Status: **Phase 2, domain models.** Scaffolding (build, config, Paper/Folia scheduler), the
> village/culture domain model, data-driven culture loading and the spatial village index are in
> place. Construction, simulation, storage and gameplay arrive in later phases.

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
├── culture/                      culture YAML parser, registry, block data validation
├── domain/                       positions, bounds, rotation, resources and the resource ledger
│   ├── culture/                  Culture, BuildingBlueprint, VillagerRole, TradeOffer, CurrencySpec
│   └── village/                  Village, ConstructionTask, ReputationStanding, VillagerProfile, PlacedBuilding
├── scheduler/                    TaskScheduler abstraction + Paper and Folia implementations
└── village/                      VillageManager and the lock-free chunk-bucket VillageIndex
src/main/resources/
├── plugin.yml                    folia-supported: true, permissions, soft-dependencies
├── config.yml                    gameplay, performance and storage options
├── messages.yml                  all player-facing text (MiniMessage)
└── cultures/norman.yml           bundled culture: 8 buildings, 6 roles, 8 trades
```

## Testing

```bash
./gradlew test
```

Unit tests cover the domain model, settings parsing, the culture parser and the spatial index without
a server.

## Threading rule

Never call `Bukkit.getScheduler()` or the Folia schedulers directly. All work goes through
`TaskScheduler` (`plugin.scheduler()`), chosen by what the work touches: `runGlobal*`,
`runAtLocation*` / `runAtChunk*`, `runAtEntity*` or `runAsync*`.
