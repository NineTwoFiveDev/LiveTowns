package dev.ninetwofive.livetowns.config;

import dev.dejvokep.boostedyaml.YamlDocument;
import dev.dejvokep.boostedyaml.block.implementation.Section;
import dev.dejvokep.boostedyaml.dvs.versioning.BasicVersioning;
import dev.dejvokep.boostedyaml.settings.dumper.DumperSettings;
import dev.dejvokep.boostedyaml.settings.general.GeneralSettings;
import dev.dejvokep.boostedyaml.settings.loader.LoaderSettings;
import dev.dejvokep.boostedyaml.settings.updater.UpdaterSettings;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

/**
 * Loads one comment-preserving YAML file from the plugin data folder with BoostedYAML.
 *
 * <p>The bundled resource of the same name is used as the defaults document. On every load the user
 * file is created if missing and automatically updated: new keys from the bundled defaults are added
 * with their comments, while the user's values and comments are kept. Migration is driven by the
 * integer {@value #VERSION_KEY} key in each file.</p>
 *
 * <p>Sections listed as {@code userManagedSections} are treated as user-owned collections (for
 * example a map of reputation tiers): if the section already exists in the user's file, default
 * entries are never merged into it, so entries a server owner deletes stay deleted. A missing
 * section is restored from the defaults as a whole.</p>
 */
public final class YamlConfigFile {

    /** Key holding the file's schema version. */
    public static final String VERSION_KEY = "config-version";

    private final Plugin plugin;
    private final String resourcePath;
    private final List<String> userManagedSections;

    /**
     * @param plugin              the owning plugin
     * @param resourcePath        path of the bundled default resource, also used as the path inside
     *                            the data folder (for example {@code "messages.yml"})
     * @param userManagedSections dotted routes of sections that must not receive default entries
     *                            during updates
     */
    public YamlConfigFile(@NotNull Plugin plugin, @NotNull String resourcePath,
                          @NotNull List<String> userManagedSections) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.resourcePath = Objects.requireNonNull(resourcePath, "resourcePath");
        this.userManagedSections = List.copyOf(userManagedSections);
    }

    /**
     * @return the path of this file relative to the plugin data folder
     */
    public @NotNull String resourcePath() {
        return resourcePath;
    }

    /**
     * @return the file on disk
     */
    public @NotNull File file() {
        return new File(plugin.getDataFolder(), resourcePath);
    }

    /**
     * Reads (creating and updating as needed) the file and returns a fresh document. The previous
     * document, if any, is untouched, so a failed reload never leaves a half-loaded state.
     *
     * @return the loaded document
     * @throws ConfigException if the bundled defaults are missing or the file cannot be read, parsed
     *                         or saved
     */
    public @NotNull YamlDocument load() throws ConfigException {
        try (InputStream defaults = plugin.getResource(resourcePath)) {
            if (defaults == null) {
                throw new ConfigException("Bundled default resource '" + resourcePath + "' is missing from the jar");
            }
            YamlDocument document = YamlDocument.create(
                    file(),
                    defaults,
                    GeneralSettings.builder().setUseDefaults(false).build(),
                    LoaderSettings.builder().setAutoUpdate(false).build(),
                    DumperSettings.DEFAULT,
                    UpdaterSettings.builder()
                            .setVersioning(new BasicVersioning(VERSION_KEY))
                            .setEnableDowngrading(true)
                            .setKeepAll(true)
                            .setAutoSave(false)
                            .build());
            Map<String, Set<String>> userKeys = snapshotUserManagedSections(document);

            // Pass 1: version-driven migration (relocations/mappings registered per schema version).
            document.update();
            // Pass 2: BoostedYAML skips merging when the file is already on the current version, so
            // options a server owner deleted would never come back. Merge missing defaults explicitly.
            document.update(UpdaterSettings.builder().setKeepAll(true).setAutoSave(false).build());

            restoreUserManagedSections(document, userKeys);
            document.save();
            return document;
        } catch (IOException | RuntimeException exception) {
            throw new ConfigException("Could not load " + resourcePath + ": " + exception.getMessage(), exception);
        }
    }

    /**
     * Records the keys of every user-managed section that exists in the user's file before updating.
     * Sections that do not exist yet are not recorded and are filled from the defaults.
     */
    private Map<String, Set<String>> snapshotUserManagedSections(YamlDocument document) {
        Map<String, Set<String>> snapshot = new HashMap<>();
        for (String route : userManagedSections) {
            Section section = document.getSection(route, null);
            if (section != null) {
                Set<String> keys = new HashSet<>();
                for (Object key : section.getKeys()) {
                    keys.add(key.toString());
                }
                snapshot.put(route, keys);
            }
        }
        return snapshot;
    }

    /**
     * Removes entries the updater merged into user-managed sections, so entries a server owner
     * deleted (for example a reputation tier) stay deleted.
     */
    private static void restoreUserManagedSections(YamlDocument document, Map<String, Set<String>> snapshot) {
        for (Map.Entry<String, Set<String>> entry : snapshot.entrySet()) {
            Section section = document.getSection(entry.getKey(), null);
            if (section == null) {
                continue;
            }
            for (Object key : new ArrayList<>(section.getKeys())) {
                if (!entry.getValue().contains(key.toString())) {
                    section.remove(key.toString());
                }
            }
        }
    }
}
