package dev.ninetwofive.livetowns.config;

import dev.dejvokep.boostedyaml.YamlDocument;
import dev.dejvokep.boostedyaml.block.implementation.Section;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;

/**
 * Typed, validating reader over a {@link YamlDocument}.
 *
 * <p>Every getter takes a default and a valid range. Missing, mistyped or out-of-range values never
 * abort loading: the reader falls back to the default (or clamps), and records a human-readable
 * warning that the {@link ConfigManager} logs once per load.</p>
 */
final class SettingsReader {

    private final YamlDocument document;
    private final String fileName;
    private final List<String> warnings = new ArrayList<>();

    SettingsReader(@NotNull YamlDocument document, @NotNull String fileName) {
        this.document = Objects.requireNonNull(document, "document");
        this.fileName = Objects.requireNonNull(fileName, "fileName");
    }

    /**
     * @return warnings collected so far, in encounter order
     */
    @NotNull List<String> warnings() {
        return Collections.unmodifiableList(warnings);
    }

    boolean getBoolean(@NotNull String path, boolean def) {
        Object raw = document.get(path, null);
        if (raw == null) {
            return missing(path, def);
        }
        if (raw instanceof Boolean value) {
            return value;
        }
        String text = raw.toString().trim().toLowerCase(Locale.ROOT);
        return switch (text) {
            case "true", "yes", "on" -> true;
            case "false", "no", "off" -> false;
            default -> invalid(path, raw, "a boolean", def);
        };
    }

    int getInt(@NotNull String path, int def, int min, int max) {
        return (int) getLong(path, def, min, max);
    }

    long getLong(@NotNull String path, long def, long min, long max) {
        Object raw = document.get(path, null);
        if (raw == null) {
            return missing(path, def);
        }
        long value;
        if (raw instanceof Number number) {
            value = number.longValue();
        } else {
            try {
                value = Long.parseLong(raw.toString().trim());
            } catch (NumberFormatException exception) {
                return invalid(path, raw, "a whole number", def);
            }
        }
        return clamp(path, value, min, max);
    }

    double getDouble(@NotNull String path, double def, double min, double max) {
        Object raw = document.get(path, null);
        if (raw == null) {
            return missing(path, def);
        }
        double value;
        if (raw instanceof Number number) {
            value = number.doubleValue();
        } else {
            try {
                value = Double.parseDouble(raw.toString().trim());
            } catch (NumberFormatException exception) {
                return invalid(path, raw, "a number", def);
            }
        }
        if (!Double.isFinite(value)) {
            return invalid(path, raw, "a finite number", def);
        }
        if (value < min || value > max) {
            double clamped = Math.max(min, Math.min(max, value));
            warn(path, "value " + value + " is outside [" + min + ", " + max + "]; using " + clamped);
            return clamped;
        }
        return value;
    }

    @NotNull String getString(@NotNull String path, @NotNull String def) {
        Object raw = document.get(path, null);
        if (raw == null) {
            return missing(path, def);
        }
        if (raw instanceof Section) {
            return invalid(path, "a section", "a text value", def);
        }
        return raw.toString();
    }

    <E extends Enum<E>> @NotNull E getEnum(@NotNull String path, @NotNull Class<E> type, @NotNull E def) {
        Object raw = document.get(path, null);
        if (raw == null) {
            return missing(path, def);
        }
        String name = raw.toString().trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException exception) {
            List<String> allowed = new ArrayList<>();
            for (E constant : type.getEnumConstants()) {
                allowed.add(constant.name());
            }
            return invalid(path, raw, "one of " + allowed, def);
        }
    }

    @NotNull List<String> getStringList(@NotNull String path, @NotNull List<String> def) {
        Object raw = document.get(path, null);
        if (raw == null) {
            return missing(path, List.copyOf(def));
        }
        if (!(raw instanceof List<?> list)) {
            return invalid(path, raw, "a list", List.copyOf(def));
        }
        List<String> result = new ArrayList<>(list.size());
        for (Object element : list) {
            if (element != null) {
                result.add(element.toString());
            }
        }
        return List.copyOf(result);
    }

    /**
     * Reads a section whose keys are arbitrary user-defined ids mapping to scalar values.
     *
     * @return an insertion-ordered, unmodifiable map of key to raw string value; empty if missing
     */
    @NotNull Map<String, String> getStringMap(@NotNull String path) {
        Section section = document.getSection(path, null);
        if (section == null) {
            if (document.contains(path)) {
                warn(path, "expected a section; ignoring");
            }
            return Map.of();
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Object key : section.getKeys()) {
            Object value = section.get(key.toString(), null);
            if (value == null || value instanceof Section) {
                warn(path + '.' + key, "expected a single value; ignoring entry");
                continue;
            }
            result.put(key.toString(), value.toString());
        }
        return Collections.unmodifiableMap(result);
    }

    /**
     * Records a validation warning for a value that was read successfully but is semantically
     * invalid (cross-field checks performed by the caller).
     */
    void warn(@NotNull String path, @NotNull String message) {
        warnings.add(fileName + " -> '" + path + "': " + message);
    }

    private long clamp(String path, long value, long min, long max) {
        if (value < min || value > max) {
            long clamped = Math.max(min, Math.min(max, value));
            warn(path, "value " + value + " is outside [" + min + ", " + max + "]; using " + clamped);
            return clamped;
        }
        return value;
    }

    private <T> T missing(String path, T def) {
        warn(path, "missing; using default " + def);
        return def;
    }

    private <T> T invalid(String path, Object raw, String expected, T def) {
        warn(path, "'" + raw + "' is not " + expected + "; using default " + def);
        return def;
    }
}
