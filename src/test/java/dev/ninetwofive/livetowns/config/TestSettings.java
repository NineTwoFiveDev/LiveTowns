package dev.ninetwofive.livetowns.config;

import dev.dejvokep.boostedyaml.YamlDocument;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;

/**
 * Builds {@link PluginSettings} from the bundled {@code config.yml} for tests.
 */
public final class TestSettings {

    private TestSettings() {
    }

    /**
     * @return settings parsed from the bundled defaults
     */
    public static PluginSettings defaults() {
        return parse(load()).settings;
    }

    static Parsed parse(YamlDocument document) {
        SettingsReader reader = new SettingsReader(document, "config.yml");
        return new Parsed(PluginSettings.parse(reader), reader.warnings());
    }

    static YamlDocument load() {
        try (InputStream in = TestSettings.class.getClassLoader().getResourceAsStream("config.yml")) {
            return YamlDocument.create(in);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    record Parsed(PluginSettings settings, List<String> warnings) {
    }
}
