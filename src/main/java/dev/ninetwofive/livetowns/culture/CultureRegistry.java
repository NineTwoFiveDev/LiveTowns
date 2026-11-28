package dev.ninetwofive.livetowns.culture;

import dev.dejvokep.boostedyaml.YamlDocument;
import dev.dejvokep.boostedyaml.settings.general.GeneralSettings;
import dev.dejvokep.boostedyaml.settings.loader.LoaderSettings;
import dev.ninetwofive.livetowns.config.ConfigException;
import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import dev.ninetwofive.livetowns.domain.culture.TradeOffer;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.logging.Logger;
import java.util.stream.Stream;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

/**
 * Loads every culture from {@code plugins/LiveTowns/cultures/*.yml} and holds them as an immutable
 * snapshot that is safe to read from any thread.
 *
 * <p>The bundled cultures are copied into the folder only when the folder does not exist yet, so a
 * server owner can delete or replace them permanently. Culture files are never rewritten by the
 * plugin.</p>
 */
public final class CultureRegistry {

    /** Folder inside the plugin data folder holding culture files. */
    public static final String FOLDER = "cultures";

    /** Culture files shipped in the jar under {@code cultures/}. */
    private static final List<String> BUNDLED = List.of("norman.yml");

    private final Plugin plugin;
    private final Logger logger;
    private final CultureParser parser;
    private final Object loadLock = new Object();
    private volatile Map<String, Culture> cultures = Map.of();

    /**
     * Outcome of a load.
     *
     * @param loaded   ids of loaded cultures
     * @param problems problems found (already logged)
     */
    public record LoadReport(@NotNull List<String> loaded, @NotNull List<String> problems) {

        /** Canonical constructor; defensively copies. */
        public LoadReport {
            loaded = List.copyOf(loaded);
            problems = List.copyOf(problems);
        }
    }

    /**
     * @param plugin   owning plugin
     * @param resolver block data validator
     */
    public CultureRegistry(@NotNull Plugin plugin, @NotNull BlockDataResolver resolver) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.logger = plugin.getLogger();
        this.parser = new CultureParser(resolver);
    }

    /**
     * (Re)loads every culture file. Cultures that fail to parse are skipped; the previous snapshot
     * is replaced only after all files have been read.
     *
     * @param settings current settings, used to check reputation tier references
     * @return what was loaded and what went wrong
     * @throws ConfigException if the cultures folder cannot be created or listed, or no culture at
     *                         all could be loaded
     */
    public @NotNull LoadReport load(@NotNull PluginSettings settings) throws ConfigException {
        synchronized (loadLock) {
            Path folder = plugin.getDataFolder().toPath().resolve(FOLDER);
            installBundledIfMissing(folder);

            List<Path> files;
            try (Stream<Path> stream = Files.list(folder)) {
                files = stream
                        .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".yml"))
                        .sorted()
                        .toList();
            } catch (IOException exception) {
                throw new ConfigException("Could not list " + folder + ": " + exception.getMessage(), exception);
            }

            Map<String, Culture> loaded = new LinkedHashMap<>();
            List<String> problems = new ArrayList<>();
            for (Path file : files) {
                String fileName = file.getFileName().toString();
                String fallbackId = fileName.substring(0, fileName.length() - ".yml".length()).toLowerCase(Locale.ROOT);
                List<String> fileProblems = new ArrayList<>();
                try {
                    YamlDocument document = YamlDocument.create(file.toFile(),
                            GeneralSettings.builder().setUseDefaults(false).build(),
                            LoaderSettings.DEFAULT);
                    Culture culture = parser.parse(document, fallbackId, fileProblems);
                    checkTiers(culture, settings, fileProblems);
                    if (loaded.putIfAbsent(culture.id(), culture) != null) {
                        fileProblems.add("duplicate culture id '" + culture.id() + "'; skipping this file");
                    }
                } catch (IOException | RuntimeException exception) {
                    fileProblems.add("could not read: " + exception.getMessage() + "; skipping culture");
                } catch (CultureParser.CultureParseException exception) {
                    fileProblems.add(exception.getMessage() + "; skipping culture");
                }
                for (String problem : fileProblems) {
                    problems.add(FOLDER + "/" + fileName + " -> " + problem);
                }
            }
            for (String problem : problems) {
                logger.warning(problem);
            }
            if (loaded.isEmpty()) {
                throw new ConfigException("No usable culture in " + folder + " (" + problems.size() + " problem(s))");
            }
            cultures = Map.copyOf(loaded);
            return new LoadReport(List.copyOf(loaded.keySet()), problems);
        }
    }

    /**
     * @param id a culture id (case-insensitive)
     * @return the culture, if loaded
     */
    public @NotNull Optional<Culture> get(@NotNull String id) {
        return Optional.ofNullable(cultures.get(id.toLowerCase(Locale.ROOT)));
    }

    /**
     * @return all loaded cultures
     */
    public @NotNull Collection<Culture> all() {
        return cultures.values();
    }

    private void installBundledIfMissing(Path folder) throws ConfigException {
        if (Files.isDirectory(folder)) {
            return;
        }
        try {
            Files.createDirectories(folder);
            for (String name : BUNDLED) {
                try (InputStream in = plugin.getResource(FOLDER + "/" + name)) {
                    if (in == null) {
                        throw new ConfigException("Bundled culture '" + name + "' is missing from the jar");
                    }
                    Files.copy(in, folder.resolve(name), StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (IOException exception) {
            throw new ConfigException("Could not create " + folder + ": " + exception.getMessage(), exception);
        }
    }

    private static void checkTiers(Culture culture, PluginSettings settings, List<String> problems) {
        for (TradeOffer offer : culture.trades().values()) {
            if (offer.minTier() != null && settings.reputation().tier(offer.minTier()).isEmpty()) {
                problems.add("trades." + offer.id() + ".min-tier: unknown reputation tier '" + offer.minTier()
                        + "'; the global trading minimum applies");
            }
        }
    }

    /**
     * @return the cultures folder
     */
    public @NotNull File folder() {
        return new File(plugin.getDataFolder(), FOLDER);
    }
}
