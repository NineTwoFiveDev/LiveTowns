package dev.ninetwofive.livetowns.hook;

import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.village.PlayerPositionTracker;
import dev.ninetwofive.livetowns.village.VillageManager;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Resolves LiveTowns placeholders, independent of PlaceholderAPI so it can be tested without it.
 *
 * <p>PlaceholderAPI may ask from any thread (scoreboard and tab plugins often run async), so the
 * player's village comes from the position the tracker sampled on the player's own thread, never
 * from {@code Player#getLocation()}.
 *
 * <table>
 *   <caption>Placeholders, without the {@code livetowns_} prefix</caption>
 *   <tr><td>{@code village}</td><td>name of the village the player is in, or empty</td></tr>
 *   <tr><td>{@code in_village}</td><td>{@code true} or {@code false}</td></tr>
 *   <tr><td>{@code village_culture}</td><td>its culture's name</td></tr>
 *   <tr><td>{@code village_population}</td><td>its number of villagers</td></tr>
 *   <tr><td>{@code village_buildings}</td><td>its number of finished buildings</td></tr>
 *   <tr><td>{@code village_radius}</td><td>its radius in blocks</td></tr>
 *   <tr><td>{@code reputation}, {@code tier}</td><td>the player's standing there</td></tr>
 *   <tr><td>{@code reputation_<village>}, {@code tier_<village>}</td><td>standing with a named village;
 *       underscores in the name may stand for spaces</td></tr>
 *   <tr><td>{@code villages}</td><td>number of villages on the server</td></tr>
 * </table>
 */
public final class Placeholders {

    private final VillageManager villages;
    private final Function<UUID, Optional<PlayerPositionTracker.Position>> positions;
    private final Supplier<PluginSettings> settings;
    private final Function<String, Optional<Culture>> cultures;
    private final Function<String, String> plainTier;
    private final Function<String, String> plainText;

    /**
     * @param villages  loaded villages
     * @param positions a player's last sampled position (see {@link PlayerPositionTracker#position})
     * @param settings  current settings
     * @param cultures  culture lookup
     * @param plainTier tier id to its display name as plain text
     * @param plainText MiniMessage to plain text, for culture names
     */
    public Placeholders(@NotNull VillageManager villages,
                        @NotNull Function<UUID, Optional<PlayerPositionTracker.Position>> positions,
                        @NotNull Supplier<PluginSettings> settings, @NotNull Function<String, Optional<Culture>> cultures,
                        @NotNull Function<String, String> plainTier, @NotNull Function<String, String> plainText) {
        this.villages = Objects.requireNonNull(villages, "villages");
        this.positions = Objects.requireNonNull(positions, "positions");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.cultures = Objects.requireNonNull(cultures, "cultures");
        this.plainTier = Objects.requireNonNull(plainTier, "plainTier");
        this.plainText = Objects.requireNonNull(plainText, "plainText");
    }

    /**
     * @param playerId the player the placeholder is for, or {@code null} without one
     * @param params   the placeholder without the {@code livetowns_} prefix
     * @return its value, or {@code null} for an unknown placeholder (PlaceholderAPI then leaves it as
     *         typed)
     */
    public @Nullable String resolve(@Nullable UUID playerId, @NotNull String params) {
        String key = params.toLowerCase(Locale.ROOT);
        if (key.equals("villages")) {
            return Integer.toString(villages.size());
        }
        if (playerId == null) {
            return null;
        }
        PluginSettings.Reputation reputation = settings.get().reputation();
        if (key.startsWith("reputation_") || key.startsWith("tier_")) {
            int split = params.indexOf('_');
            Village named = named(params.substring(split + 1));
            if (named == null) {
                return "";
            }
            return key.startsWith("tier_") ? tier(named, playerId, reputation) : reputation(named, playerId, reputation);
        }
        Village here = current(playerId);
        return switch (key) {
            case "in_village" -> Boolean.toString(here != null);
            case "village" -> here == null ? "" : here.name();
            case "village_culture" -> here == null ? ""
                    : cultures.apply(here.cultureId()).map(c -> plainText.apply(c.displayName())).orElse(here.cultureId());
            case "village_population" -> here == null ? "" : Integer.toString(here.population());
            case "village_buildings" -> here == null ? "" : Integer.toString(here.buildings().size());
            case "village_radius" -> here == null ? "" : Integer.toString(here.bounds().radius());
            case "reputation" -> here == null ? "" : reputation(here, playerId, reputation);
            case "tier" -> here == null ? "" : tier(here, playerId, reputation);
            default -> null;
        };
    }

    private @Nullable Village current(UUID playerId) {
        return positions.apply(playerId)
                .map(position -> villages.villageAt(position.worldId(), position.x(), position.z()))
                .orElse(null);
    }

    private @Nullable Village named(String name) {
        return villages.byName(name).or(() -> villages.byName(name.replace('_', ' '))).orElse(null);
    }

    private static String reputation(Village village, UUID playerId, PluginSettings.Reputation settings) {
        return Integer.toString(village.reputation(playerId, settings));
    }

    private String tier(Village village, UUID playerId, PluginSettings.Reputation settings) {
        return plainTier.apply(village.tier(playerId, settings).id());
    }
}
