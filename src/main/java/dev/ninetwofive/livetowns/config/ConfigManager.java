package dev.ninetwofive.livetowns.config;

import dev.dejvokep.boostedyaml.YamlDocument;
import dev.dejvokep.boostedyaml.block.implementation.Section;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Logger;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

/**
 * Owns {@code config.yml} and {@code messages.yml}.
 *
 * <p>Loading is all-or-nothing: both files are read, migrated, saved and parsed into fresh
 * immutable snapshots, and only then published. If anything fails, a {@link ConfigException} is
 * thrown and the previous snapshots stay active. Snapshots are published through volatile fields,
 * so {@link #settings()} and {@link #messages()} are safe to call from any thread (region threads,
 * async simulation workers) without locking.</p>
 *
 * <p>Recoverable problems (out-of-range numbers, unknown tier references, typos in enum values) do
 * not fail the load; they are replaced with defaults and returned as warnings.</p>
 */
public final class ConfigManager {

    private static final String CONFIG_FILE = "config.yml";
    private static final String MESSAGES_FILE = "messages.yml";

    private final Logger logger;
    private final YamlConfigFile configFile;
    private final YamlConfigFile messagesFile;
    private final Object loadLock = new Object();

    private volatile PluginSettings settings;
    private volatile Messages messages;

    /**
     * @param plugin the owning plugin
     */
    public ConfigManager(@NotNull Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        this.logger = plugin.getLogger();
        this.configFile = new YamlConfigFile(plugin, CONFIG_FILE,
                List.of("reputation.tiers", "trading.tier-price-modifiers"));
        this.messagesFile = new YamlConfigFile(plugin, MESSAGES_FILE, List.of(MessageKey.TIER_SECTION));
    }

    /**
     * Outcome of a successful load.
     *
     * @param warnings  problems that were corrected with defaults, already logged
     * @param elapsedMs time taken in milliseconds
     */
    public record LoadResult(@NotNull List<String> warnings, long elapsedMs) {

        /** Canonical constructor; defensively copies. */
        public LoadResult {
            warnings = List.copyOf(warnings);
        }
    }

    /**
     * Loads (or reloads) both files. Thread-safe; concurrent calls are serialised.
     *
     * @return the warnings produced while parsing
     * @throws ConfigException if a file cannot be read, parsed or written; the previous
     *                         configuration remains active
     */
    public @NotNull LoadResult load() throws ConfigException {
        synchronized (loadLock) {
            long start = System.nanoTime();

            YamlDocument configDocument = configFile.load();
            YamlDocument messagesDocument = messagesFile.load();

            SettingsReader configReader = new SettingsReader(configDocument, CONFIG_FILE);
            PluginSettings newSettings = PluginSettings.parse(configReader);

            List<String> warnings = new ArrayList<>(configReader.warnings());
            Messages newMessages = parseMessages(messagesDocument, newSettings, warnings);

            this.settings = newSettings;
            this.messages = newMessages;

            for (String warning : warnings) {
                logger.warning(warning);
            }
            long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
            return new LoadResult(warnings, elapsedMs);
        }
    }

    /**
     * @return the active settings snapshot
     * @throws IllegalStateException if {@link #load()} has never succeeded
     */
    public @NotNull PluginSettings settings() {
        PluginSettings current = settings;
        if (current == null) {
            throw new IllegalStateException("Configuration has not been loaded");
        }
        return current;
    }

    /**
     * @return the active messages snapshot
     * @throws IllegalStateException if {@link #load()} has never succeeded
     */
    public @NotNull Messages messages() {
        Messages current = messages;
        if (current == null) {
            throw new IllegalStateException("Messages have not been loaded");
        }
        return current;
    }

    /**
     * @return {@code true} once a load has succeeded
     */
    public boolean isLoaded() {
        return settings != null && messages != null;
    }

    private static Messages parseMessages(YamlDocument document, PluginSettings settings, List<String> warnings) {
        Map<MessageKey, String> raw = new EnumMap<>(MessageKey.class);
        for (MessageKey key : MessageKey.values()) {
            Object value = document.get(key.path(), null);
            if (value == null || value instanceof Section) {
                warnings.add(MESSAGES_FILE + " -> '" + key.path() + "': missing or not a text value");
                continue;
            }
            raw.put(key, value.toString());
        }

        Map<String, String> tierNames = new LinkedHashMap<>();
        Section tiers = document.getSection(MessageKey.TIER_SECTION, null);
        if (tiers != null) {
            for (Object tierKey : tiers.getKeys()) {
                Object value = tiers.get(tierKey.toString(), null);
                if (value != null && !(value instanceof Section)) {
                    tierNames.put(tierKey.toString().toUpperCase(Locale.ROOT), value.toString());
                }
            }
        }
        for (PluginSettings.ReputationTier tier : settings.reputation().tiers()) {
            if (!tierNames.containsKey(tier.id())) {
                warnings.add(MESSAGES_FILE + " -> '" + MessageKey.TIER_SECTION + '.' + tier.id()
                        + "': no display name for reputation tier; using the id");
            }
        }
        return new Messages(raw, tierNames);
    }
}
