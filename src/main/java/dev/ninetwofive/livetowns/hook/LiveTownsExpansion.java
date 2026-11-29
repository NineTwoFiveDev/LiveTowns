package dev.ninetwofive.livetowns.hook;

import java.util.List;
import java.util.Objects;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The {@code %livetowns_...%} PlaceholderAPI expansion. Only loaded once PlaceholderAPI is known to
 * be enabled; the placeholders themselves are in {@link Placeholders}.
 */
public final class LiveTownsExpansion extends PlaceholderExpansion {

    private final Placeholders placeholders;
    private final String version;
    private final String author;

    /**
     * @param placeholders the resolver
     * @param version      plugin version
     * @param author       plugin author
     */
    public LiveTownsExpansion(@NotNull Placeholders placeholders, @NotNull String version, @NotNull String author) {
        this.placeholders = Objects.requireNonNull(placeholders, "placeholders");
        this.version = Objects.requireNonNull(version, "version");
        this.author = Objects.requireNonNull(author, "author");
    }

    @Override
    public @NotNull String getIdentifier() {
        return "livetowns";
    }

    @Override
    public @NotNull String getAuthor() {
        return author;
    }

    @Override
    public @NotNull String getVersion() {
        return version;
    }

    /** Survives {@code /papi reload}: the expansion belongs to LiveTowns, not to a downloaded jar. */
    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public @NotNull List<String> getPlaceholders() {
        return List.of("%livetowns_village%", "%livetowns_in_village%", "%livetowns_village_culture%",
                "%livetowns_village_population%", "%livetowns_village_buildings%", "%livetowns_village_radius%",
                "%livetowns_reputation%", "%livetowns_tier%", "%livetowns_reputation_<village>%",
                "%livetowns_tier_<village>%", "%livetowns_villages%");
    }

    @Override
    public @Nullable String onRequest(@Nullable OfflinePlayer player, @NotNull String params) {
        return placeholders.resolve(player == null ? null : player.getUniqueId(), params);
    }

    /**
     * Registers the expansion with PlaceholderAPI.
     *
     * @param placeholders the resolver
     * @param version      plugin version
     * @param author       plugin author
     * @return the registered expansion, or {@code null} if PlaceholderAPI refused it
     */
    public static @Nullable LiveTownsExpansion install(@NotNull Placeholders placeholders, @NotNull String version,
                                                       @NotNull String author) {
        LiveTownsExpansion expansion = new LiveTownsExpansion(placeholders, version, author);
        return expansion.register() ? expansion : null;
    }
}
