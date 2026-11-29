# LiveTowns

Living, growing NPC villages for Paper, Purpur and Folia. Server-side only: vanilla Java and
Bedrock (Geyser) clients need no mods.

> Status: **Phase 5, protection and menus.** Scaffolding, the domain model, culture loading, the
> spatial index, the rate-limited builder, the background simulation, async SQLite/MySQL/MariaDB
> storage, village protection, entry titles, trading and the market and village menus are in place.
> NPCs and commands arrive in later phases.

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
├── construction/                 ConstructionManager (in-world builder) and the shared BlockBudget
├── culture/                      culture YAML parser, registry, block data validation
├── domain/                       positions, bounds, rotation, resources and the resource ledger
├── gui/                          read-only chest menus: Gui, GuiListener, TradeGui, VillageInfoGui, GuiService
│   ├── culture/                  Culture, BuildingBlueprint, VillagerRole, TradeOffer, CurrencySpec
│   └── village/                  Village, ConstructionTask, ReputationStanding, VillagerProfile, PlacedBuilding
├── protection/                   ProtectionService, ProtectionListener, VillageEntryNotifier
├── scheduler/                    TaskScheduler abstraction + Paper and Folia implementations
├── simulation/                   VillageSimulation (economy maths), BuildingPlanner, VillageSimulationEngine
├── trade/                        TradeService, Vault or item Currency
├── storage/                      Database (HikariCP), SchemaMigrator, VillageRepository, StorageService
└── village/                      VillageManager, VillageIndex, VillageFactory, PlayerPositionTracker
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

Unit tests cover the domain model, settings parsing, the culture parser, the spatial index, the
simulation and storage without a server. Storage tests always run against SQLite; to also run them
against real servers, set `host:port/database/user/password`:

```bash
LIVETOWNS_TEST_MYSQL=127.0.0.1:3306/livetowns/livetowns/secret \
LIVETOWNS_TEST_MARIADB=127.0.0.1:3307/livetowns/livetowns/secret ./gradlew test
```

Tests use random table prefixes and drop their tables afterwards.

## How villages live

* **Idle** (no player within `simulation.active-radius-chunks`): every `idle-interval-seconds` an
  async task advances the village mathematically: work cycles, population growth, planning and
  construction labour. Nothing is placed and no chunk is loaded.
* **Live** (a player is near): the village first catches up, then a builder on the region owning the
  town hall places the blocks the simulation already paid for at the fast reconcile rate, and new
  labour at `construction.build-speed-blocks-per-minute`. Placement is capped per village, per region
  thread and server-wide, and pauses while the server (or, on Folia, the region) is lagging.

## Protection and trading

* Inside a village, players need `livetowns.admin.bypass` or the `protection.build-min-tier`
  reputation to break, place, use doors and switches, open containers or touch item frames and
  armour stands. Explosions, fire, mob griefing, and liquids, pistons and dispensers reaching in from
  outside are stopped. Each rule has its own switch under `protection`.
* Each check is one O(1) lookup, so frequent events such as liquid flow cost almost nothing outside
  villages. The village's own builder places blocks directly and is never blocked.
* Players see a title (or action bar or chat) when they enter or leave a village.
* The market lists the offers whose villager role lives in the village. Prices follow supply and
  demand and the player's reputation tier; stock refills every `trading.restock-interval-minutes`.
  Villages trade through Vault when an economy is installed, otherwise in their culture's item.
  Goods the village buys go into its stores.

## How villages are saved

* Startup loads every village before the plugin finishes enabling, so villages exist (and, from
  Phase 5, are protected) before anyone can join.
* Changed villages are written every `database.auto-save-interval-seconds` on a background thread,
  new villages right after founding, and everything once more on shutdown.
* Each village is written in one transaction, and writes run one at a time in submission order.
* A crash loses at most the changes since the last auto-save. Blocks placed after that save are
  placed again when the village next goes live; placing the same block twice changes nothing.

## Threading rule

Never call `Bukkit.getScheduler()` or the Folia schedulers directly. All work goes through
`TaskScheduler` (`plugin.scheduler()`), chosen by what the work touches: `runGlobal*`,
`runAtLocation*` / `runAtChunk*`, `runAtEntity*` or `runAsync*`.
