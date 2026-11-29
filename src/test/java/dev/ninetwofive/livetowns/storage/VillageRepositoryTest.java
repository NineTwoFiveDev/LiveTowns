package dev.ninetwofive.livetowns.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.dejvokep.boostedyaml.YamlDocument;
import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.config.TestSettings;
import dev.ninetwofive.livetowns.culture.CultureParser;
import dev.ninetwofive.livetowns.culture.FakeBlockDataResolver;
import dev.ninetwofive.livetowns.domain.BlockPos;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.simulation.VillageSimulation;
import dev.ninetwofive.livetowns.village.VillageFactory;
import dev.ninetwofive.livetowns.village.VillageManager;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.stream.Stream;
import org.bukkit.Material;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Runs against SQLite always, and against MySQL and MariaDB when
 * {@code LIVETOWNS_TEST_MYSQL} / {@code LIVETOWNS_TEST_MARIADB} are set to
 * {@code host:port/database/user/password}.
 */
class VillageRepositoryTest {

    private static final UUID WORLD = UUID.randomUUID();
    private static final Instant T0 = Instant.parse("2026-03-01T12:00:00Z");
    private static final Logger LOGGER = Logger.getLogger("LiveTownsTest");
    private static Culture culture;

    private final PluginSettings settings = TestSettings.defaults();
    private final VillageSimulation simulation = new VillageSimulation();
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final ExecutorService workers = Executors.newFixedThreadPool(8);
    private final List<Database> opened = new ArrayList<>();
    private final List<String> prefixes = new ArrayList<>();

    @BeforeAll
    static void loadCulture() throws Exception {
        try (InputStream in = VillageRepositoryTest.class.getClassLoader().getResourceAsStream("cultures/norman.yml")) {
            assertNotNull(in);
            culture = new CultureParser(new FakeBlockDataResolver()).parse(YamlDocument.create(in), "norman",
                    new ArrayList<>());
        }
    }

    static Stream<String> backends() {
        List<String> result = new ArrayList<>(List.of("SQLITE"));
        if (System.getenv("LIVETOWNS_TEST_MYSQL") != null) {
            result.add("MYSQL");
        }
        if (System.getenv("LIVETOWNS_TEST_MARIADB") != null) {
            result.add("MARIADB");
        }
        return result.stream();
    }

    @AfterEach
    void tearDown() throws Exception {
        for (Database database : opened) {
            if (!database.isClosed()) {
                dropTables(database);
                database.close();
            }
        }
        workers.shutdownNow();
        pool.shutdownNow();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
    }

    // ------------------------------------------------------------------ tests

    @ParameterizedTest
    @MethodSource("backends")
    void everyPartOfAVillageSurvivesARoundTrip(String backend) throws Exception {
        Database database = open(backend);
        Village village = developedVillage(new VillageManager());
        VillageSnapshot before = VillageSnapshot.capture(village);

        SqlVillageRepository repository = repository(database);
        VillageRepository.SaveResult saved = repository.saveDirty(List.of(village)).get(10, TimeUnit.SECONDS);
        assertEquals(1, saved.saved());
        assertFalse(village.isDirty());

        VillageRepository.LoadResult loaded = repository.loadAll().get(10, TimeUnit.SECONDS);
        assertTrue(loaded.problems().isEmpty(), loaded.problems()::toString);
        assertEquals(1, loaded.villages().size());
        VillageSnapshot after = loaded.villages().getFirst();
        assertEquals(normalise(before), normalise(after));

        List<String> problems = new ArrayList<>();
        Village restored = after.restore(Material::getMaterial, problems::add);
        assertTrue(problems.isEmpty());
        assertFalse(restored.isDirty());
        assertEquals(normalise(before), normalise(VillageSnapshot.capture(restored)));
        // The restored village keeps simulating exactly like the original.
        Instant later = T0.plus(Duration.ofHours(5));
        advance(village, later);
        advance(restored, later);
        assertEquals(normalise(VillageSnapshot.capture(village)).withoutIds(),
                normalise(VillageSnapshot.capture(restored)).withoutIds());
    }

    @ParameterizedTest
    @MethodSource("backends")
    void onlyDirtyVillagesAreWrittenAndSavesReplaceOldRows(String backend) throws Exception {
        Database database = open(backend);
        VillageManager manager = new VillageManager();
        Village first = developedVillage(manager);
        Village second = found(manager, 4000);
        SqlVillageRepository repository = repository(database);

        assertEquals(2, repository.saveDirty(manager.all()).get(10, TimeUnit.SECONDS).saved());
        assertEquals(0, repository.saveDirty(manager.all()).get(10, TimeUnit.SECONDS).saved());

        int buildingsBefore = count(database, database.schema().buildings());
        first.removeBuilding(first.buildings().getFirst().id());
        first.withLedger(ledger -> ledger.add(Material.EMERALD, 7));
        assertEquals(1, repository.saveDirty(manager.all()).get(10, TimeUnit.SECONDS).saved());
        assertEquals(buildingsBefore - 1, count(database, database.schema().buildings()));

        VillageSnapshot reloaded = byId(repository.loadAll().get(10, TimeUnit.SECONDS), first.id());
        assertEquals(7L, reloaded.resources().get("EMERALD"));
        assertEquals(first.buildings().size(), reloaded.buildings().size());
        assertEquals(second.name(), byId(repository.loadAll().get(10, TimeUnit.SECONDS), second.id()).name());
    }

    @ParameterizedTest
    @MethodSource("backends")
    void aFailedSaveKeepsTheVillageDirtyAndRollsBack(String backend) throws Exception {
        Database database = open(backend);
        Village village = developedVillage(new VillageManager());
        SqlVillageRepository repository = repository(database);
        execute(database, "DROP TABLE " + database.schema().villagers());

        VillageRepository.SaveResult result = repository.saveDirty(List.of(village)).get(10, TimeUnit.SECONDS);
        assertEquals(0, result.saved());
        assertEquals(1, result.failed());
        assertTrue(village.isDirty());
        // The transaction was rolled back: no half-written village.
        assertEquals(0, count(database, database.schema().villages()));
        assertEquals(0, count(database, database.schema().buildings()));
    }

    @ParameterizedTest
    @MethodSource("backends")
    void deleteRemovesEveryRowAndRunsInOrder(String backend) throws Exception {
        Database database = open(backend);
        VillageManager manager = new VillageManager();
        Village village = developedVillage(manager);
        SqlVillageRepository repository = repository(database);

        // Queued back to back: the delete must land after the save.
        CompletableFuture<VillageRepository.SaveResult> save = repository.save(village);
        CompletableFuture<Boolean> delete = repository.delete(village.id());
        assertEquals(1, save.get(10, TimeUnit.SECONDS).saved());
        assertTrue(delete.get(10, TimeUnit.SECONDS));
        assertFalse(repository.delete(village.id()).get(10, TimeUnit.SECONDS));

        assertEquals(0, count(database, database.schema().villages()));
        for (String table : database.schema().childTables()) {
            assertEquals(0, count(database, table), table);
        }
    }

    @ParameterizedTest
    @MethodSource("backends")
    void manySavesFromManyThreadsCommitTheNewestState(String backend) throws Exception {
        Database database = open(backend);
        Village village = found(new VillageManager(), 0);
        SqlVillageRepository repository = repository(database);
        List<CompletableFuture<?>> futures = new ArrayList<>();
        for (int i = 1; i <= 40; i++) {
            futures.add(CompletableFuture.runAsync(() -> {
                village.withLedger(ledger -> ledger.add(Material.EMERALD, 1));
                repository.saveDirty(List.of(village)).join();
            }, workers));
        }
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).get(30, TimeUnit.SECONDS);
        repository.saveDirty(List.of(village)).get(10, TimeUnit.SECONDS);
        VillageSnapshot stored = repository.loadAll().get(10, TimeUnit.SECONDS).villages().getFirst();
        assertEquals(40L, stored.resources().get("EMERALD"));
    }

    @ParameterizedTest
    @MethodSource("backends")
    void shutdownFinishesQueuedWorkWritesDirtyVillagesAndCloses(String backend) throws Exception {
        Database database = open(backend);
        VillageManager manager = new VillageManager();
        Village keep = developedVillage(manager);
        Village gone = found(manager, 4000);
        // A lane whose background threads never start: everything stays queued until shutdown.
        List<Runnable> parked = new ArrayList<>();
        SqlVillageRepository repository = new SqlVillageRepository(database, parked::add, Clock.fixed(T0, ZoneOffset.UTC));
        CompletableFuture<VillageRepository.SaveResult> early = repository.saveDirty(List.of(gone));
        manager.unregister(gone.id());
        CompletableFuture<Boolean> delete = repository.delete(gone.id());
        assertFalse(early.isDone());

        keep.withLedger(ledger -> ledger.add(Material.DIAMOND, 3));
        VillageRepository.SaveResult result = repository.shutdown(manager.all());
        assertEquals(1, result.saved());
        assertTrue(early.isDone());
        assertTrue(delete.get());
        assertTrue(database.isClosed());
        assertTrue(repository.saveDirty(manager.all()).isCompletedExceptionally());

        Database reopened = open(backend, prefixes.getLast());
        VillageRepository.LoadResult loaded = repository(reopened).loadAll().get(10, TimeUnit.SECONDS);
        assertEquals(1, loaded.villages().size());
        assertEquals(3L, loaded.villages().getFirst().resources().get("DIAMOND"));
    }

    @ParameterizedTest
    @MethodSource("backends")
    void unknownMaterialsAndBadRowsAreReportedNotFatal(String backend) throws Exception {
        Database database = open(backend);
        VillageManager manager = new VillageManager();
        Village good = developedVillage(manager);
        Village damaged = found(manager, 4000);
        SqlVillageRepository repository = repository(database);
        repository.saveDirty(manager.all()).get(10, TimeUnit.SECONDS);
        Schema schema = database.schema();
        execute(database, "INSERT INTO " + schema.resources() + " (village_id, material, amount) VALUES ('"
                + good.id() + "', 'REMOVED_IN_1_99', 5)");
        execute(database, "UPDATE " + schema.construction() + " SET state = 'NONSENSE' WHERE village_id = '"
                + damaged.id() + "'");
        execute(database, "UPDATE " + schema.villages() + " SET world = 'not-a-uuid' WHERE id = '"
                + UUID.randomUUID() + "'");

        VillageRepository.LoadResult loaded = repository.loadAll().get(10, TimeUnit.SECONDS);
        assertEquals(2, loaded.villages().size());
        assertEquals(1, loaded.problems().size(), loaded.problems()::toString);
        assertTrue(byId(loaded, damaged.id()).construction().isEmpty());

        List<String> problems = new ArrayList<>();
        Village restored = byId(loaded, good.id()).restore(Material::getMaterial, problems::add);
        assertEquals(1, problems.size(), problems::toString);
        assertEquals(good.ledgerSnapshot(), restored.ledgerSnapshot());
    }

    @ParameterizedTest
    @MethodSource("backends")
    void migrationIsIdempotentAndRefusesNewerSchemas(String backend) throws Exception {
        Database database = open(backend);
        assertEquals(SchemaMigrator.latestVersion(), new SchemaMigrator(database, LOGGER).migrate());
        execute(database, "UPDATE " + database.schema().meta() + " SET meta_value = '"
                + (SchemaMigrator.latestVersion() + 1) + "' WHERE meta_key = '" + SchemaMigrator.VERSION_KEY + "'");
        StorageException refused = assertThrows(StorageException.class,
                () -> new SchemaMigrator(database, LOGGER).migrate());
        assertTrue(refused.getMessage().contains("downgrading"), refused.getMessage());
    }

    @ParameterizedTest
    @MethodSource("backends")
    void aVersion1DatabaseIsUpgradedInPlace(String backend) throws Exception {
        String prefix = "t" + UUID.randomUUID().toString().replace("-", "").substring(0, 10) + "_";
        prefixes.add(prefix);
        Database database = openUnmigrated(backend, prefix);
        Schema schema = database.schema();
        try (Connection connection = database.connection()) {
            for (String sql : database.dialect().createTable(schema.metaTable())) {
                connection.createStatement().execute(sql);
            }
            SchemaMigrator.MIGRATIONS.getFirst().step().apply(connection, database.dialect(), schema);
        }
        execute(database, "INSERT INTO " + schema.meta() + " (meta_key, meta_value) VALUES ('"
                + SchemaMigrator.VERSION_KEY + "', '1')");
        execute(database, "INSERT INTO " + schema.villages() + " (id, name, culture, world, center_x, center_y, "
                + "center_z, radius, founded_at, last_simulated, ledger_capacity, carry_construction, carry_growth, "
                + "saved_at) VALUES ('" + UUID.randomUUID() + "', 'Old Town', 'norman', '" + WORLD
                + "', 0, 64, 0, 48, 0, 0, 256, 0, 0, 0)");

        assertEquals(1, new SchemaMigrator(database, LOGGER).migrate());
        // Running it again changes nothing.
        assertEquals(SchemaMigrator.latestVersion(), new SchemaMigrator(database, LOGGER).migrate());
        VillageRepository.LoadResult loaded = repository(database).loadAll().get(10, TimeUnit.SECONDS);
        assertEquals(1, loaded.villages().size(), loaded.problems()::toString);
        assertEquals(0L, loaded.villages().getFirst().carryRestock());
        assertFalse(loaded.villages().getFirst().constructionPaused());
    }

    // ------------------------------------------------------------------ helpers

    private Database open(String backend) throws Exception {
        String prefix = "t" + UUID.randomUUID().toString().replace("-", "").substring(0, 10) + "_";
        prefixes.add(prefix);
        return open(backend, prefix);
    }

    private Database open(String backend, String prefix) throws Exception {
        PluginSettings.Pool poolSettings = new PluginSettings.Pool(4, 1, 10_000, 600_000, 1_800_000);
        PluginSettings.Database config;
        Path folder = Path.of("build", "test-db");
        Files.createDirectories(folder);
        if (backend.equals("SQLITE")) {
            config = new PluginSettings.Database(PluginSettings.DatabaseType.SQLITE, prefix, prefix + ".db", "", 0, "",
                    "", "", false, poolSettings, Duration.ofMinutes(5));
        } else {
            String[] parts = System.getenv("LIVETOWNS_TEST_" + backend).split("[:/]", 5);
            config = new PluginSettings.Database(PluginSettings.DatabaseType.valueOf(backend), prefix, "", parts[0],
                    Integer.parseInt(parts[1]), parts[2], parts[3], parts[4], false, poolSettings, Duration.ofMinutes(5));
        }
        Database database = Database.open(config, folder);
        opened.add(database);
        new SchemaMigrator(database, LOGGER).migrate();
        return database;
    }

    private Database openUnmigrated(String backend, String prefix) throws Exception {
        Database migrated = open(backend, prefix);
        // open() migrates; start again from an empty schema for this prefix.
        dropTables(migrated);
        return migrated;
    }

    private SqlVillageRepository repository(Database database) {
        return new SqlVillageRepository(database, task -> {
            pool.execute(task);
            return true;
        }, Clock.fixed(T0, ZoneOffset.UTC));
    }

    private Village found(VillageManager manager, int x) {
        VillageFactory.Result result = new VillageFactory(manager, simulation)
                .found(culture, null, WORLD, "world", new BlockPos(x, 64, 0), settings, T0);
        assertTrue(result.success(), () -> "founding failed: " + result.check());
        return result.village();
    }

    /** A village two simulated hours in, with stock, reputation and partial progress everywhere. */
    private Village developedVillage(VillageManager manager) {
        Village village = found(manager, 0);
        advance(village, T0.plus(Duration.ofHours(2)).plusSeconds(97));
        // Stand in for the in-world builder: place the finished town hall, leave the rest pending.
        village.runLocked(() -> {
            var hall = village.nextToPlace().orElseThrow();
            hall.advancePlaced(hall.totalBlocks());
            village.completeTask(hall.id(), T0.plus(Duration.ofHours(1)));
            village.nextToPlace().ifPresent(next -> next.advancePlaced(next.simulatedProgress() / 2));
        });
        village.setStock("bread", 12);
        village.setStock("tools", 0);
        village.setConstructionPaused(true);
        village.adjustReputation(UUID.randomUUID(), 40, settings.reputation(), T0.plus(Duration.ofHours(1)));
        village.adjustReputation(UUID.randomUUID(), -25, settings.reputation(), T0.plus(Duration.ofMinutes(30)));
        village.rename("Bayeux-sur-Mer «test» ü");
        assertFalse(village.buildings().isEmpty(), "expected completed buildings");
        assertFalse(village.constructionQueue().isEmpty(), "expected queued construction");
        return village;
    }

    private void advance(Village village, Instant until) {
        simulation.advance(village, culture, settings, until, VillageSimulation.Mode.IDLE, radius -> true, radius -> true);
    }

    private static VillageSnapshot byId(VillageRepository.LoadResult result, UUID id) {
        return result.villages().stream().filter(snapshot -> snapshot.id().equals(id)).findFirst().orElseThrow();
    }

    /** Compares by content: maps as sorted text, times at the stored millisecond precision. */
    private static Normalised normalise(VillageSnapshot snapshot) {
        return new Normalised(snapshot);
    }

    private record Normalised(String text, String withoutIdsText) {

        Normalised(VillageSnapshot s) {
            this(render(s, true), render(s, false));
        }

        Normalised withoutIds() {
            return new Normalised(withoutIdsText, withoutIdsText);
        }

        private static String render(VillageSnapshot s, boolean ids) {
            StringBuilder out = new StringBuilder();
            out.append(ids ? s.id() : "").append('|').append(s.name()).append('|').append(s.cultureId()).append('|')
                    .append(s.bounds()).append('|').append(s.foundedAt().toEpochMilli()).append('|')
                    .append(s.lastSimulated().toEpochMilli()).append('|').append(s.ledgerCapacity()).append('|')
                    .append(new java.util.TreeMap<>(s.resources())).append('|')
                    .append(s.carryConstruction()).append('|').append(s.carryGrowth()).append('|')
                    .append(s.carryRestock()).append('|').append(s.constructionPaused()).append('|')
                    .append(new java.util.TreeMap<>(s.roleCarry())).append('|')
                    .append(new java.util.TreeMap<>(s.stock())).append('\n');
            s.buildings().forEach(b -> out.append(ids ? b.id() : "").append(' ').append(b.blueprintId()).append(' ')
                    .append(b.origin()).append(' ').append(b.rotation()).append(' ')
                    .append(b.completedAt().toEpochMilli()).append('\n'));
            s.construction().forEach(t -> out.append(ids ? t.id() + " " + t.replacesBuilding() : "").append(' ')
                    .append(t.blueprintId()).append(' ').append(t.origin()).append(' ').append(t.rotation()).append(' ')
                    .append(t.totalBlocks()).append(' ').append(t.createdAt().toEpochMilli()).append(' ')
                    .append(t.state()).append(' ').append(t.simulatedProgress()).append(' ')
                    .append(t.placedProgress()).append(' ').append(t.resourcesPaid()).append('\n'));
            s.villagers().forEach(v -> out.append(ids ? v.id() + " " + v.homeBuilding() + " " + v.workBuilding() : "")
                    .append(' ').append(v.name()).append(' ').append(v.roleId()).append('\n'));
            s.reputations().stream()
                    .map(r -> (ids ? r.playerId().toString() : "") + ' ' + r.value() + ' '
                            + r.lastInteraction().toEpochMilli() + ' ' + r.lastDecay().toEpochMilli())
                    .sorted().forEach(line -> out.append(line).append('\n'));
            return out.toString();
        }
    }

    private static int count(Database database, String table) throws SQLException {
        try (Connection connection = database.connection(); Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static void execute(Database database, String sql) throws SQLException {
        try (Connection connection = database.connection(); Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static void dropTables(Database database) throws SQLException {
        List<String> tables = new ArrayList<>(database.schema().childTables());
        tables.add(database.schema().villages());
        tables.add(database.schema().meta());
        for (String table : tables) {
            execute(database, "DROP TABLE IF EXISTS " + table.toLowerCase(Locale.ROOT));
        }
    }
}
