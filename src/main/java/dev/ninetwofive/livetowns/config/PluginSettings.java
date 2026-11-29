package dev.ninetwofive.livetowns.config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jetbrains.annotations.NotNull;

/**
 * Immutable, validated snapshot of {@code config.yml}. A new snapshot is built on every (re)load and
 * swapped in atomically, so it can be read from any thread without locking.
 *
 * @param general      general options
 * @param database     storage backend options
 * @param villages     village founding and size limits
 * @param simulation   live/idle simulation options
 * @param construction rate-limited builder options
 * @param protection   village protection options
 * @param npcs         packet NPC options
 * @param reputation   reputation range and tiers
 * @param trading      trading and pricing options
 * @param hooks        soft-dependency toggles
 */
public record PluginSettings(
        @NotNull General general,
        @NotNull Database database,
        @NotNull Villages villages,
        @NotNull Simulation simulation,
        @NotNull Construction construction,
        @NotNull Protection protection,
        @NotNull Npcs npcs,
        @NotNull Reputation reputation,
        @NotNull Trading trading,
        @NotNull Hooks hooks) {

    /**
     * Canonical constructor; rejects {@code null} sections.
     */
    public PluginSettings {
        Objects.requireNonNull(general, "general");
        Objects.requireNonNull(database, "database");
        Objects.requireNonNull(villages, "villages");
        Objects.requireNonNull(simulation, "simulation");
        Objects.requireNonNull(construction, "construction");
        Objects.requireNonNull(protection, "protection");
        Objects.requireNonNull(npcs, "npcs");
        Objects.requireNonNull(reputation, "reputation");
        Objects.requireNonNull(trading, "trading");
        Objects.requireNonNull(hooks, "hooks");
    }

    /**
     * @param debug          verbose diagnostics
     * @param disabledWorlds lower-cased names of worlds where villages are disabled
     */
    public record General(boolean debug, @NotNull Set<String> disabledWorlds) {

        /** Canonical constructor; defensively copies. */
        public General {
            disabledWorlds = Set.copyOf(disabledWorlds);
        }

        /**
         * @param worldName a world name
         * @return {@code true} if villages are disabled in that world (case-insensitive)
         */
        public boolean isWorldDisabled(@NotNull String worldName) {
            return disabledWorlds.contains(worldName.toLowerCase(Locale.ROOT));
        }
    }

    /** Supported storage backends. */
    public enum DatabaseType {
        /** Local SQLite file. */
        SQLITE,
        /** MySQL server. */
        MYSQL,
        /** MariaDB server. */
        MARIADB
    }

    /**
     * @param type             backend
     * @param tablePrefix      prefix for all table names (validated to {@code [A-Za-z0-9_]*})
     * @param sqliteFile       SQLite file path relative to the plugin data folder
     * @param host             MySQL/MariaDB host
     * @param port             MySQL/MariaDB port
     * @param databaseName     MySQL/MariaDB schema
     * @param username         MySQL/MariaDB user
     * @param password         MySQL/MariaDB password
     * @param useSsl           whether to require TLS for MySQL/MariaDB
     * @param pool             connection pool options
     * @param autoSaveInterval interval between background saves
     */
    public record Database(
            @NotNull DatabaseType type,
            @NotNull String tablePrefix,
            @NotNull String sqliteFile,
            @NotNull String host,
            int port,
            @NotNull String databaseName,
            @NotNull String username,
            @NotNull String password,
            boolean useSsl,
            @NotNull Pool pool,
            @NotNull Duration autoSaveInterval) {

        /** Hides the password from logs. */
        @Override
        public String toString() {
            return "Database[type=" + type + ", tablePrefix=" + tablePrefix + ", sqliteFile=" + sqliteFile
                    + ", host=" + host + ", port=" + port + ", database=" + databaseName + ", username=" + username
                    + ", password=" + (password.isEmpty() ? "<empty>" : "<hidden>") + ", useSsl=" + useSsl
                    + ", pool=" + pool + ", autoSaveInterval=" + autoSaveInterval + ']';
        }
    }

    /**
     * @param maximumPoolSize     maximum open connections
     * @param minimumIdle         minimum idle connections
     * @param connectionTimeoutMs connection acquisition timeout
     * @param idleTimeoutMs       idle connection eviction timeout
     * @param maxLifetimeMs       maximum connection lifetime
     */
    public record Pool(int maximumPoolSize, int minimumIdle, long connectionTimeoutMs, long idleTimeoutMs,
                       long maxLifetimeMs) {
    }

    /**
     * @param maxPerWorld       maximum villages per world, {@code 0} for unlimited
     * @param minDistance       minimum distance between village centres in blocks
     * @param defaultRadius     protected radius of a new village in blocks
     * @param maxRadius         largest radius a village may grow to
     * @param maxPopulation     maximum villagers per village
     */
    public record Villages(int maxPerWorld, int minDistance, int defaultRadius, int maxRadius, int maxPopulation) {
    }

    /**
     * @param activeRadiusChunks       distance in chunks at which a village becomes live
     * @param activeTickIntervalTicks  live village tick interval
     * @param idleInterval             background simulation interval for idle villages
     * @param maxCatchUp               cap on simulated offline time
     * @param idleProductionMultiplier production multiplier while idle
     */
    public record Simulation(int activeRadiusChunks, int activeTickIntervalTicks, @NotNull Duration idleInterval,
                             @NotNull Duration maxCatchUp, double idleProductionMultiplier) {
    }

    /**
     * @param enabled                 whether builders run at all
     * @param buildSpeedPerMinute     village construction pace in blocks per minute
     * @param intervalTicks           builder cycle interval
     * @param blocksPerVillage        per-village cap per cycle
     * @param maxBlocksPerRegion      per-region-thread cap per cycle
     * @param maxBlocksPerServer      server-wide cap per cycle
     * @param pauseAboveMspt          pause threshold in milliseconds per tick, {@code 0} disables
     * @param requireResources        whether placement consumes ledger resources
     * @param effects                 whether to play placement particles and sounds
     * @param reconcileBlocksPerTick  blocks per tick when materialising simulated progress
     */
    public record Construction(boolean enabled, int buildSpeedPerMinute, int intervalTicks, int blocksPerVillage, int maxBlocksPerRegion,
                               int maxBlocksPerServer, double pauseAboveMspt, boolean requireResources,
                               boolean effects, int reconcileBlocksPerTick) {

        /**
         * @return {@code true} if the MSPT-based pause is active
         */
        public boolean msptGuardEnabled() {
            return pauseAboveMspt > 0.0D;
        }
    }

    /** How village entry/exit notifications are shown. */
    public enum NotificationDisplay {
        /** Title and subtitle. */
        TITLE,
        /** Action bar. */
        ACTION_BAR,
        /** Chat message. */
        CHAT,
        /** Not shown. */
        NONE
    }

    /**
     * @param enabled          protection master switch
     * @param blockBreak       protect against breaking blocks
     * @param blockPlace       protect against placing blocks
     * @param containers       protect container access
     * @param doorsAndSwitches protect doors, trapdoors, gates, buttons and levers
     * @param explosions       protect against explosions
     * @param fireSpread       protect against fire spread and burning
     * @param mobGriefing      protect against mob block changes
     * @param borderCrossing   stop liquids, pistons and dispensers outside a village from changing it
     * @param buildMinTier     tier id needed to build inside a village
     * @param entry            entry/exit notification options
     */
    public record Protection(boolean enabled, boolean blockBreak, boolean blockPlace, boolean containers,
                             boolean doorsAndSwitches, boolean explosions, boolean fireSpread, boolean mobGriefing,
                             boolean borderCrossing, @NotNull String buildMinTier, @NotNull EntryNotifications entry) {
    }

    /**
     * @param enabled       whether notifications are shown
     * @param display       display mode
     * @param cooldown      minimum time between notifications per player and village
     * @param fadeInTicks   title fade-in
     * @param stayTicks     title stay
     * @param fadeOutTicks  title fade-out
     */
    public record EntryNotifications(boolean enabled, @NotNull NotificationDisplay display, @NotNull Duration cooldown,
                                     int fadeInTicks, int stayTicks, int fadeOutTicks) {
    }

    /**
     * @param enabled             whether packet NPCs are rendered
     * @param renderDistance      maximum distance in blocks
     * @param maxVisiblePerPlayer per-player cap
     * @param updateIntervalTicks refresh interval
     * @param lookAtPlayers       whether NPCs turn their heads towards nearby players
     * @param lookDistance        how close, in blocks, a player must be for an NPC to look at them
     * @param alwaysShowNames     show name tags at all times rather than only when looked at
     * @param interactDistance    how close, in blocks, a player must be to use an NPC
     */
    public record Npcs(boolean enabled, int renderDistance, int maxVisiblePerPlayer, int updateIntervalTicks,
                       boolean lookAtPlayers, int lookDistance, boolean alwaysShowNames, int interactDistance) {
    }

    /**
     * A named reputation band.
     *
     * @param id        upper-case tier id
     * @param threshold minimum reputation for this tier
     */
    public record ReputationTier(@NotNull String id, int threshold) {
    }

    /**
     * @param min         lowest reputation
     * @param max         highest reputation
     * @param defaultValue starting reputation
     * @param decayPerDay daily drift towards the default
     * @param tiers       tiers sorted by ascending threshold; never empty
     */
    public record Reputation(int min, int max, int defaultValue, int decayPerDay, @NotNull List<ReputationTier> tiers) {

        /** Canonical constructor; defensively copies. */
        public Reputation {
            tiers = List.copyOf(tiers);
            if (tiers.isEmpty()) {
                throw new IllegalArgumentException("At least one reputation tier is required");
            }
        }

        /**
         * @param value a reputation value
         * @return the highest tier whose threshold is {@code <= value}; the lowest tier if none
         */
        public @NotNull ReputationTier tierFor(int value) {
            ReputationTier result = tiers.getFirst();
            for (ReputationTier tier : tiers) {
                if (value >= tier.threshold()) {
                    result = tier;
                } else {
                    break;
                }
            }
            return result;
        }

        /**
         * @param id a tier id (case-insensitive)
         * @return the tier, if defined
         */
        public @NotNull Optional<ReputationTier> tier(@NotNull String id) {
            String key = id.toUpperCase(Locale.ROOT);
            for (ReputationTier tier : tiers) {
                if (tier.id().equals(key)) {
                    return Optional.of(tier);
                }
            }
            return Optional.empty();
        }

        /**
         * @param value  a reputation value
         * @param tierId a tier id
         * @return {@code true} if {@code value} reaches the threshold of {@code tierId}; unknown tiers
         *         are never reached
         */
        public boolean reaches(int value, @NotNull String tierId) {
            return tier(tierId).map(tier -> value >= tier.threshold()).orElse(false);
        }

        /**
         * @param value a raw value
         * @return {@code value} clamped to {@code [min, max]}
         */
        public int clamp(int value) {
            return Math.max(min, Math.min(max, value));
        }
    }

    /**
     * @param enabled            trading master switch
     * @param minTier            tier id needed to trade
     * @param restockInterval    restock interval
     * @param priceElasticity    supply/demand sensitivity
     * @param minPriceMultiplier lower price bound relative to base
     * @param maxPriceMultiplier upper price bound relative to base
     * @param tierPriceModifiers tier id to buy-price multiplier
     * @param reputationPerTrade reputation gained with the village per completed trade
     */
    public record Trading(boolean enabled, @NotNull String minTier, @NotNull Duration restockInterval,
                          double priceElasticity, double minPriceMultiplier, double maxPriceMultiplier,
                          @NotNull Map<String, Double> tierPriceModifiers, int reputationPerTrade) {

        /** Canonical constructor; defensively copies. */
        public Trading {
            tierPriceModifiers = Map.copyOf(tierPriceModifiers);
        }

        /**
         * @param tierId a tier id
         * @return the buy-price multiplier for that tier, {@code 1.0} if not configured
         */
        public double priceModifier(@NotNull String tierId) {
            return tierPriceModifiers.getOrDefault(tierId.toUpperCase(Locale.ROOT), 1.0D);
        }
    }

    /**
     * @param vault          enable the Vault economy hook when Vault is installed
     * @param placeholderApi enable PlaceholderAPI expansion when installed
     * @param worldEdit      enable WorldEdit/FAWE schematic import/export when installed
     */
    public record Hooks(boolean vault, boolean placeholderApi, boolean worldEdit) {
    }

    // ------------------------------------------------------------------------------------------
    // Parsing
    // ------------------------------------------------------------------------------------------

    /** Default tiers used when the configured tier map is empty or entirely invalid. */
    private static final List<ReputationTier> DEFAULT_TIERS = List.of(
            new ReputationTier("HOSTILE", -1000),
            new ReputationTier("UNFRIENDLY", -300),
            new ReputationTier("NEUTRAL", -50),
            new ReputationTier("FRIENDLY", 150),
            new ReputationTier("TRUSTED", 450),
            new ReputationTier("HONORED", 800));

    /**
     * Builds a snapshot from a loaded document, recording problems on the reader.
     */
    static @NotNull PluginSettings parse(@NotNull SettingsReader in) {
        General general = new General(
                in.getBoolean("general.debug", false),
                lowerCased(in.getStringList("general.disabled-worlds", List.of())));

        Database database = parseDatabase(in);

        int defaultRadius = in.getInt("villages.default-radius", 64, 8, 1024);
        int maxRadius = in.getInt("villages.max-radius", 160, 8, 2048);
        if (maxRadius < defaultRadius) {
            in.warn("villages.max-radius", "is smaller than default-radius; using " + defaultRadius);
            maxRadius = defaultRadius;
        }
        Villages villages = new Villages(
                in.getInt("villages.max-per-world", 32, 0, 100_000),
                in.getInt("villages.min-distance-between", 256, 0, 100_000),
                defaultRadius,
                maxRadius,
                in.getInt("villages.max-population", 40, 1, 1000));

        Simulation simulation = new Simulation(
                in.getInt("simulation.active-radius-chunks", 8, 1, 64),
                in.getInt("simulation.active-tick-interval-ticks", 20, 1, 1200),
                Duration.ofSeconds(in.getLong("simulation.idle-interval-seconds", 60, 5, 86_400)),
                Duration.ofHours(in.getLong("simulation.max-catch-up-hours", 72, 0, 24 * 365)),
                in.getDouble("simulation.idle-production-multiplier", 1.0D, 0.0D, 100.0D));

        int perVillage = in.getInt("construction.blocks-per-village", 4, 1, 1024);
        int perRegion = in.getInt("construction.max-blocks-per-region", 48, 1, 16_384);
        int perServer = in.getInt("construction.max-blocks-per-server", 256, 1, 65_536);
        if (perRegion > perServer) {
            in.warn("construction.max-blocks-per-region", "exceeds max-blocks-per-server; using " + perServer);
            perRegion = perServer;
        }
        Construction construction = new Construction(
                in.getBoolean("construction.enabled", true),
                in.getInt("construction.build-speed-blocks-per-minute", 60, 1, 100_000),
                in.getInt("construction.interval-ticks", 2, 1, 200),
                perVillage,
                perRegion,
                perServer,
                in.getDouble("construction.pause-above-mspt", 45.0D, 0.0D, 1000.0D),
                in.getBoolean("construction.require-resources", true),
                in.getBoolean("construction.effects", true),
                in.getInt("construction.reconcile-blocks-per-tick", 64, 1, 16_384));

        Reputation reputation = parseReputation(in);

        Protection protection = new Protection(
                in.getBoolean("protection.enabled", true),
                in.getBoolean("protection.block-break", true),
                in.getBoolean("protection.block-place", true),
                in.getBoolean("protection.containers", true),
                in.getBoolean("protection.doors-and-switches", true),
                in.getBoolean("protection.explosions", true),
                in.getBoolean("protection.fire-spread", true),
                in.getBoolean("protection.mob-griefing", true),
                in.getBoolean("protection.border-crossing", true),
                tierRef(in, reputation, "protection.build-min-tier", "HONORED", true),
                new EntryNotifications(
                        in.getBoolean("protection.entry-notifications.enabled", true),
                        in.getEnum("protection.entry-notifications.display", NotificationDisplay.class,
                                NotificationDisplay.TITLE),
                        Duration.ofSeconds(in.getLong("protection.entry-notifications.cooldown-seconds", 10, 0, 3600)),
                        in.getInt("protection.entry-notifications.fade-in-ticks", 10, 0, 200),
                        in.getInt("protection.entry-notifications.stay-ticks", 50, 1, 400),
                        in.getInt("protection.entry-notifications.fade-out-ticks", 15, 0, 200)));

        Npcs npcs = new Npcs(
                in.getBoolean("npcs.enabled", true),
                in.getInt("npcs.render-distance", 48, 8, 160),
                in.getInt("npcs.max-visible-per-player", 40, 1, 500),
                in.getInt("npcs.update-interval-ticks", 4, 1, 100),
                in.getBoolean("npcs.look-at-players", true),
                in.getInt("npcs.look-distance", 8, 1, 32),
                in.getBoolean("npcs.always-show-names", false),
                in.getInt("npcs.interact-distance", 6, 2, 8));

        Trading trading = parseTrading(in, reputation);

        Hooks hooks = new Hooks(
                in.getBoolean("hooks.vault", true),
                in.getBoolean("hooks.placeholderapi", true),
                in.getBoolean("hooks.worldedit", true));

        return new PluginSettings(general, database, villages, simulation, construction, protection, npcs,
                reputation, trading, hooks);
    }

    private static Database parseDatabase(SettingsReader in) {
        String prefix = in.getString("database.table-prefix", "livetowns_");
        if (!prefix.matches("[A-Za-z0-9_]{0,32}")) {
            in.warn("database.table-prefix", "may only contain letters, digits and '_' (max 32); using 'livetowns_'");
            prefix = "livetowns_";
        }
        int maxPool = in.getInt("database.pool.maximum-pool-size", 8, 1, 100);
        int minIdle = in.getInt("database.pool.minimum-idle", 2, 0, 100);
        if (minIdle > maxPool) {
            in.warn("database.pool.minimum-idle", "exceeds maximum-pool-size; using " + maxPool);
            minIdle = maxPool;
        }
        String sqliteFile = in.getString("database.sqlite.file", "data/livetowns.db").trim();
        if (sqliteFile.isEmpty()) {
            in.warn("database.sqlite.file", "is empty; using 'data/livetowns.db'");
            sqliteFile = "data/livetowns.db";
        }
        return new Database(
                in.getEnum("database.type", DatabaseType.class, DatabaseType.SQLITE),
                prefix,
                sqliteFile,
                in.getString("database.mysql.host", "localhost").trim(),
                in.getInt("database.mysql.port", 3306, 1, 65_535),
                in.getString("database.mysql.database", "livetowns").trim(),
                in.getString("database.mysql.username", "livetowns"),
                in.getString("database.mysql.password", ""),
                in.getBoolean("database.mysql.use-ssl", false),
                new Pool(
                        maxPool,
                        minIdle,
                        in.getLong("database.pool.connection-timeout-ms", 10_000, 250, 600_000),
                        in.getLong("database.pool.idle-timeout-ms", 600_000, 10_000, 86_400_000),
                        in.getLong("database.pool.max-lifetime-ms", 1_800_000, 30_000, 86_400_000)),
                Duration.ofSeconds(in.getLong("database.auto-save-interval-seconds", 300, 10, 86_400)));
    }

    private static Reputation parseReputation(SettingsReader in) {
        int min = in.getInt("reputation.min", -1000, -1_000_000, 0);
        int max = in.getInt("reputation.max", 1000, 0, 1_000_000);
        int def = in.getInt("reputation.default", 0, min, max);
        int decay = in.getInt("reputation.decay-per-day", 5, 0, 1_000_000);

        List<ReputationTier> tiers = new ArrayList<>();
        for (Map.Entry<String, String> entry : in.getStringMap("reputation.tiers").entrySet()) {
            String id = entry.getKey().trim().toUpperCase(Locale.ROOT);
            if (!id.matches("[A-Z0-9_]{1,32}")) {
                in.warn("reputation.tiers." + entry.getKey(), "tier ids may only contain A-Z, 0-9 and '_'; ignoring");
                continue;
            }
            try {
                int threshold = Integer.parseInt(entry.getValue().trim());
                tiers.add(new ReputationTier(id, Math.max(min, Math.min(max, threshold))));
            } catch (NumberFormatException exception) {
                in.warn("reputation.tiers." + entry.getKey(), "'" + entry.getValue() + "' is not a whole number; ignoring");
            }
        }
        if (tiers.isEmpty()) {
            in.warn("reputation.tiers", "no valid tiers defined; using built-in defaults");
            tiers.addAll(DEFAULT_TIERS);
        }
        tiers.sort(Comparator.comparingInt(ReputationTier::threshold));
        return new Reputation(min, max, def, decay, tiers);
    }

    private static Trading parseTrading(SettingsReader in, Reputation reputation) {
        double minMul = in.getDouble("trading.min-price-multiplier", 0.5D, 0.01D, 1.0D);
        double maxMul = in.getDouble("trading.max-price-multiplier", 3.0D, 1.0D, 100.0D);
        Map<String, Double> modifiers = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : in.getStringMap("trading.tier-price-modifiers").entrySet()) {
            String id = entry.getKey().trim().toUpperCase(Locale.ROOT);
            String path = "trading.tier-price-modifiers." + entry.getKey();
            if (reputation.tier(id).isEmpty()) {
                in.warn(path, "unknown reputation tier; ignoring");
                continue;
            }
            try {
                double value = Double.parseDouble(entry.getValue().trim());
                if (!Double.isFinite(value) || value <= 0.0D) {
                    in.warn(path, "must be a positive number; ignoring");
                    continue;
                }
                modifiers.put(id, value);
            } catch (NumberFormatException exception) {
                in.warn(path, "'" + entry.getValue() + "' is not a number; ignoring");
            }
        }
        return new Trading(
                in.getBoolean("trading.enabled", true),
                tierRef(in, reputation, "trading.min-tier", "UNFRIENDLY", false),
                Duration.ofMinutes(in.getLong("trading.restock-interval-minutes", 20, 1, 10_080)),
                in.getDouble("trading.price-elasticity", 0.15D, 0.0D, 10.0D),
                minMul,
                maxMul,
                modifiers,
                in.getInt("trading.reputation-per-trade", 2, 0, 1000));
    }

    /**
     * Reads a tier reference and checks that the tier exists. If it does not, falls back to
     * {@code def}, and if that tier was removed as well, to the highest tier (when the reference
     * guards a privilege, so a typo never opens protection up) or the lowest tier.
     */
    private static String tierRef(SettingsReader in, Reputation reputation, String path, String def,
                                  boolean restrictive) {
        String id = in.getString(path, def).trim().toUpperCase(Locale.ROOT);
        if (reputation.tier(id).isPresent()) {
            return id;
        }
        List<ReputationTier> tiers = reputation.tiers();
        String fallback = reputation.tier(def)
                .map(ReputationTier::id)
                .orElse((restrictive ? tiers.getLast() : tiers.getFirst()).id());
        in.warn(path, "unknown reputation tier '" + id + "'; using " + fallback);
        return fallback;
    }

    private static Set<String> lowerCased(List<String> values) {
        List<String> result = new ArrayList<>(values.size());
        for (String value : values) {
            String trimmed = value.trim();
            if (!trimmed.isEmpty()) {
                result.add(trimmed.toLowerCase(Locale.ROOT));
            }
        }
        return Set.copyOf(result);
    }
}
