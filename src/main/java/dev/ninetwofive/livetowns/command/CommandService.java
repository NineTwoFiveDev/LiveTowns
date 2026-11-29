package dev.ninetwofive.livetowns.command;

import dev.ninetwofive.livetowns.config.ConfigException;
import dev.ninetwofive.livetowns.config.ConfigManager;
import dev.ninetwofive.livetowns.config.MessageKey;
import dev.ninetwofive.livetowns.config.Messages;
import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.construction.ConstructionManager;
import dev.ninetwofive.livetowns.culture.CultureRegistry;
import dev.ninetwofive.livetowns.domain.BlockPos;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import dev.ninetwofive.livetowns.domain.village.ConstructionTask;
import dev.ninetwofive.livetowns.domain.village.ReputationStanding;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.gui.GuiService;
import dev.ninetwofive.livetowns.scheduler.TaskScheduler;
import dev.ninetwofive.livetowns.storage.StorageService;
import dev.ninetwofive.livetowns.village.FoundingCheck;
import dev.ninetwofive.livetowns.village.VillageFactory;
import dev.ninetwofive.livetowns.village.VillageManager;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * What the {@code /village} and {@code /villageadmin} commands do. The Brigadier tree in
 * {@link LiveTownsCommands} only parses arguments and checks permissions; every action is here.
 *
 * <p>Threads: commands run on the sender's thread (a player's region thread on Folia, the global
 * thread for the console). Actions only read the sender's own location, use thread-safe village
 * state, and hand world access to the owning region through the {@link TaskScheduler}.
 */
public final class CommandService {

    /** Villages per page of {@code /village list}. */
    public static final int LIST_PAGE_SIZE = 8;

    /** Reloads configuration; supplied by the plugin so reload wiring stays in one place. */
    @FunctionalInterface
    public interface Reloader {
        /**
         * @return the configuration load result
         * @throws ConfigException if the new configuration is invalid
         */
        @NotNull ConfigManager.LoadResult reload() throws ConfigException;
    }

    private final Server server;
    private final TaskScheduler scheduler;
    private final ConfigManager config;
    private final CultureRegistry cultures;
    private final VillageManager villages;
    private final VillageFactory factory;
    private final ConstructionManager construction;
    private final StorageService storage;
    private final GuiService guis;
    private final Reloader reloader;
    private final Clock clock;
    private final Logger logger;
    private final String version;

    /**
     * @param server       the server
     * @param scheduler    the scheduler
     * @param config       configuration and messages
     * @param cultures     cultures
     * @param villages     loaded villages
     * @param factory      founds villages
     * @param construction live builders, stopped when a village is deleted
     * @param storage      the database
     * @param guis         village menus
     * @param reloader     reloads the configuration
     * @param clock        clock for reputation changes
     * @param logger       logger
     * @param version      plugin version for {@code /va version}
     */
    public CommandService(@NotNull Server server, @NotNull TaskScheduler scheduler, @NotNull ConfigManager config,
                          @NotNull CultureRegistry cultures, @NotNull VillageManager villages,
                          @NotNull VillageFactory factory, @NotNull ConstructionManager construction,
                          @NotNull StorageService storage, @NotNull GuiService guis, @NotNull Reloader reloader,
                          @NotNull Clock clock, @NotNull Logger logger, @NotNull String version) {
        this.server = Objects.requireNonNull(server, "server");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.config = Objects.requireNonNull(config, "config");
        this.cultures = Objects.requireNonNull(cultures, "cultures");
        this.villages = Objects.requireNonNull(villages, "villages");
        this.factory = Objects.requireNonNull(factory, "factory");
        this.construction = Objects.requireNonNull(construction, "construction");
        this.storage = Objects.requireNonNull(storage, "storage");
        this.guis = Objects.requireNonNull(guis, "guis");
        this.reloader = Objects.requireNonNull(reloader, "reloader");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.version = Objects.requireNonNull(version, "version");
    }

    // ------------------------------------------------------------------ lookups for the tree

    /**
     * @return every village name, sorted, for suggestions
     */
    public @NotNull List<String> villageNames() {
        return villages.all().stream().map(Village::name).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    /**
     * @return every culture id, sorted, for suggestions
     */
    public @NotNull List<String> cultureIds() {
        return cultures.all().stream().map(Culture::id).sorted().toList();
    }

    // ------------------------------------------------------------------ player commands

    /**
     * {@code /village}: opens the overview of the village the player stands in, or names the
     * nearest one.
     *
     * @param player the player
     */
    public void here(@NotNull Player player) {
        Village village = villages.villageAt(player.getLocation());
        if (village != null) {
            guis.openInfo(player, village);
            return;
        }
        messages().send(player, MessageKey.COMMAND_NOT_IN_VILLAGE);
        Location location = player.getLocation();
        villages.nearest(location.getWorld().getUID(), location.getBlockX(), location.getBlockZ())
                .ifPresent(nearest -> {
                    BlockPos center = nearest.bounds().center();
                    long distance = Math.round(Math.sqrt(center.horizontalDistanceSquared(
                            new BlockPos(location.getBlockX(), location.getBlockY(), location.getBlockZ()))));
                    messages().send(player, MessageKey.COMMAND_NEAREST, village(nearest),
                            Placeholder.unparsed("distance", Long.toString(distance)));
                });
    }

    /**
     * {@code /village info <village>}.
     *
     * @param player the player
     * @param name   village name
     */
    public void info(@NotNull Player player, @NotNull String name) {
        find(player, name).ifPresent(village -> guis.openInfo(player, village));
    }

    /**
     * {@code /village market}: the market of the village the player stands in. Trading by name
     * from afar is deliberately not offered.
     *
     * @param player the player
     */
    public void market(@NotNull Player player) {
        Village village = villages.villageAt(player.getLocation());
        if (village == null) {
            messages().send(player, MessageKey.COMMAND_NOT_IN_VILLAGE);
            return;
        }
        guis.openTrade(player, village);
    }

    /**
     * {@code /village reputation [village]}: one village, the current one, or every village the
     * player has met.
     *
     * @param player the player
     * @param name   village name, or {@code null}
     */
    public void reputation(@NotNull Player player, @Nullable String name) {
        PluginSettings.Reputation settings = config.settings().reputation();
        if (name != null) {
            find(player, name).ifPresent(village -> sendStanding(player, village, settings));
            return;
        }
        Village here = villages.villageAt(player.getLocation());
        if (here != null) {
            sendStanding(player, here, settings);
            return;
        }
        UUID id = player.getUniqueId();
        List<Village> met = new ArrayList<>();
        for (Village village : villages.all()) {
            for (ReputationStanding standing : village.reputationStandings()) {
                if (standing.playerId().equals(id)) {
                    met.add(village);
                    break;
                }
            }
        }
        if (met.isEmpty()) {
            messages().send(player, MessageKey.COMMAND_REPUTATION_NONE);
            return;
        }
        met.sort(Comparator.comparing(Village::name, String.CASE_INSENSITIVE_ORDER));
        met.forEach(village -> sendStanding(player, village, settings));
    }

    /**
     * {@code /village list [page]}.
     *
     * @param sender the sender
     * @param page   1-based page
     */
    public void list(@NotNull CommandSender sender, int page) {
        List<Village> all = new ArrayList<>(villages.all());
        if (all.isEmpty()) {
            messages().send(sender, MessageKey.COMMAND_LIST_NONE);
            return;
        }
        all.sort(Comparator.comparing(Village::name, String.CASE_INSENSITIVE_ORDER));
        int pages = (all.size() + LIST_PAGE_SIZE - 1) / LIST_PAGE_SIZE;
        int shown = Math.max(1, Math.min(page, pages));
        messages().send(sender, MessageKey.COMMAND_LIST_HEADER, number("count", all.size()),
                number("page", shown), number("pages", pages));
        for (Village village : all.subList((shown - 1) * LIST_PAGE_SIZE,
                Math.min(all.size(), shown * LIST_PAGE_SIZE))) {
            World world = server.getWorld(village.bounds().worldId());
            BlockPos center = village.bounds().center();
            messages().send(sender, MessageKey.COMMAND_LIST_LINE, village(village), culture(village),
                    number("population", village.population()),
                    Placeholder.unparsed("world", world == null ? "?" : world.getName()),
                    number("x", center.x()), number("z", center.z()));
        }
    }

    /**
     * @param sender the sender
     * @param admin  whether to show the admin help
     */
    public void help(@NotNull CommandSender sender, boolean admin) {
        messages().send(sender, admin ? MessageKey.COMMAND_HELP_ADMIN : MessageKey.COMMAND_HELP_PLAYER);
    }

    // ------------------------------------------------------------------ admin commands

    /**
     * {@code /va found <culture> [name]}: founds a village centred on the player's feet.
     *
     * @param player    the player
     * @param cultureId culture id
     * @param name      name, or {@code null} for one picked from the culture
     */
    public void found(@NotNull Player player, @NotNull String cultureId, @Nullable String name) {
        Optional<Culture> culture = cultures.get(cultureId.toLowerCase(Locale.ROOT));
        if (culture.isEmpty()) {
            messages().send(player, MessageKey.COMMAND_FOUND_UNKNOWN_CULTURE,
                    Placeholder.unparsed("culture", cultureId),
                    Placeholder.unparsed("cultures", String.join(", ", cultureIds())));
            return;
        }
        if (name != null && !validName(name)) {
            messages().send(player, MessageKey.COMMAND_RENAME_INVALID);
            return;
        }
        Location location = player.getLocation();
        World world = location.getWorld();
        VillageFactory.Result result = factory.found(culture.get(), name, world.getUID(), world.getName(),
                new BlockPos(location.getBlockX(), location.getBlockY(), location.getBlockZ()), config.settings(),
                clock.instant());
        if (result.success()) {
            Village village = Objects.requireNonNull(result.village());
            messages().send(player, MessageKey.COMMAND_FOUND_SUCCESS, village(village), culture(village),
                    number("radius", village.bounds().radius()));
            return;
        }
        FoundingCheck check = result.check();
        TagResolver conflict = check.conflict() == null
                ? Placeholder.unparsed("village", "?") : village(check.conflict());
        switch (check.result()) {
            case WORLD_DISABLED -> messages().send(player, MessageKey.COMMAND_FOUND_WORLD_DISABLED);
            case WORLD_LIMIT_REACHED -> messages().send(player, MessageKey.COMMAND_FOUND_WORLD_LIMIT);
            case TOO_CLOSE -> messages().send(player, MessageKey.COMMAND_FOUND_TOO_CLOSE, conflict);
            case OVERLAPS -> messages().send(player, MessageKey.COMMAND_FOUND_OVERLAPS, conflict);
            case NAME_TAKEN -> messages().send(player, MessageKey.COMMAND_FOUND_NAME_TAKEN,
                    Placeholder.unparsed("name", name == null ? "?" : name));
            case ALLOWED -> throw new IllegalStateException("an allowed founding returned no village");
        }
    }

    /**
     * {@code /va delete <village> [confirm]}.
     *
     * @param sender  the sender
     * @param name    village name
     * @param confirm whether the sender confirmed
     */
    public void delete(@NotNull CommandSender sender, @NotNull String name, boolean confirm) {
        Optional<Village> found = find(sender, name);
        if (found.isEmpty()) {
            return;
        }
        Village village = found.get();
        if (!confirm) {
            messages().send(sender, MessageKey.COMMAND_DELETE_CONFIRM, village(village));
            return;
        }
        if (villages.unregister(village.id()).isEmpty()) {
            messages().send(sender, MessageKey.COMMAND_UNKNOWN_VILLAGE, Placeholder.unparsed("name", name));
            return;
        }
        construction.stop(village.id());
        TagResolver placeholder = village(village);
        storage.delete(village.id()).whenComplete((deleted, error) -> {
            if (error != null) {
                logger.log(Level.SEVERE, "Could not delete village " + village.name() + " from the database", error);
                messages().send(sender, MessageKey.COMMAND_DELETE_FAILED, placeholder);
            } else {
                messages().send(sender, MessageKey.COMMAND_DELETE_SUCCESS, placeholder);
            }
        });
    }

    /**
     * {@code /va rename <village> <name>}.
     *
     * @param sender  the sender
     * @param name    current name
     * @param newName new name
     */
    public void rename(@NotNull CommandSender sender, @NotNull String name, @NotNull String newName) {
        Optional<Village> found = find(sender, name);
        if (found.isEmpty()) {
            return;
        }
        if (!validName(newName)) {
            messages().send(sender, MessageKey.COMMAND_RENAME_INVALID);
            return;
        }
        Village village = found.get();
        String old = village.name();
        if (!villages.rename(village, newName.strip())) {
            messages().send(sender, MessageKey.COMMAND_FOUND_NAME_TAKEN, Placeholder.unparsed("name", newName));
            return;
        }
        messages().send(sender, MessageKey.COMMAND_RENAME_SUCCESS, Placeholder.unparsed("old", old),
                village(village));
    }

    /**
     * {@code /va resize <village> <radius> [force]}.
     *
     * @param sender the sender
     * @param name   village name
     * @param radius new radius
     * @param force  allow overlapping another village
     */
    public void resize(@NotNull CommandSender sender, @NotNull String name, int radius, boolean force) {
        Optional<Village> found = find(sender, name);
        if (found.isEmpty()) {
            return;
        }
        Village village = found.get();
        int min = minRadius();
        int max = config.settings().villages().maxRadius();
        if (radius < min || radius > max) {
            messages().send(sender, MessageKey.COMMAND_RESIZE_OUT_OF_RANGE, village(village), number("radius", radius),
                    number("min", min), number("max", max));
            return;
        }
        Optional<Village> conflict = villages.resize(village, radius, force);
        if (conflict.isPresent()) {
            messages().send(sender, MessageKey.COMMAND_RESIZE_OVERLAPS, village(village), number("radius", radius),
                    Placeholder.unparsed("other", conflict.get().name()));
            return;
        }
        messages().send(sender, MessageKey.COMMAND_RESIZE_SUCCESS, village(village), number("radius", radius));
    }

    /**
     * @return the smallest radius {@code /va resize} accepts
     */
    public static int minRadius() {
        return 8;
    }

    /**
     * {@code /va tp <village>}: teleports to the highest block at the village centre. The height
     * is read on the region that owns the centre once its chunk is loaded.
     *
     * @param player the player
     * @param name   village name
     */
    public void teleport(@NotNull Player player, @NotNull String name) {
        Optional<Village> found = find(player, name);
        if (found.isEmpty()) {
            return;
        }
        Village village = found.get();
        World world = server.getWorld(village.bounds().worldId());
        if (world == null) {
            messages().send(player, MessageKey.COMMAND_UNKNOWN_VILLAGE, Placeholder.unparsed("name", name));
            return;
        }
        BlockPos center = village.bounds().center();
        world.getChunkAtAsync(center.x() >> 4, center.z() >> 4).thenAccept(chunk ->
                scheduler.runAtLocation(new Location(world, center.x(), center.y(), center.z()), () -> {
                    int y = world.getHighestBlockYAt(center.x(), center.z()) + 1;
                    Location target = new Location(world, center.x() + 0.5, y, center.z() + 0.5,
                            player.getLocation().getYaw(), player.getLocation().getPitch());
                    player.teleportAsync(target, PlayerTeleportEvent.TeleportCause.COMMAND).thenAccept(done -> {
                        if (done) {
                            messages().send(player, MessageKey.COMMAND_TELEPORTED, village(village));
                        }
                    });
                }));
    }

    /**
     * {@code /va construction <village> [pause|resume]}.
     *
     * @param sender the sender
     * @param name   village name
     * @param paused {@code null} to show the status, otherwise the new state
     */
    public void construction(@NotNull CommandSender sender, @NotNull String name, @Nullable Boolean paused) {
        Optional<Village> found = find(sender, name);
        if (found.isEmpty()) {
            return;
        }
        Village village = found.get();
        if (paused != null) {
            village.setConstructionPaused(paused);
            messages().send(sender, paused ? MessageKey.COMMAND_CONSTRUCTION_PAUSED
                    : MessageKey.COMMAND_CONSTRUCTION_RESUMED, village(village));
            return;
        }
        List<ConstructionTask> queue = village.constructionQueue();
        Messages messages = messages();
        messages.send(sender, MessageKey.COMMAND_CONSTRUCTION_HEADER, village(village),
                Placeholder.component("state", messages.render(village.constructionPaused()
                        ? MessageKey.COMMAND_CONSTRUCTION_PAUSED_STATE : MessageKey.COMMAND_CONSTRUCTION_RUNNING)),
                number("count", queue.size()));
        Optional<Culture> culture = cultures.get(village.cultureId());
        for (ConstructionTask task : queue) {
            String building = culture.flatMap(c -> c.building(task.blueprintId()))
                    .map(blueprint -> blueprint.displayName()).orElse(task.blueprintId());
            messages.send(sender, MessageKey.COMMAND_CONSTRUCTION_LINE, Placeholder.parsed("building", building),
                    number("placed", task.placedProgress()), number("simulated", task.simulatedProgress()),
                    number("total", task.totalBlocks()));
        }
    }

    /**
     * {@code /va reputation <village> <player> <set|add> <amount>}.
     *
     * @param sender     the sender
     * @param name       village name
     * @param playerName player name (online, or seen before)
     * @param set        {@code true} to set, {@code false} to add
     * @param amount     the value or delta
     */
    public void setReputation(@NotNull CommandSender sender, @NotNull String name, @NotNull String playerName,
                              boolean set, int amount) {
        Optional<Village> found = find(sender, name);
        if (found.isEmpty()) {
            return;
        }
        Village village = found.get();
        OfflinePlayer target = server.getPlayerExact(playerName);
        if (target == null) {
            target = server.getOfflinePlayerIfCached(playerName);
        }
        if (target == null) {
            messages().send(sender, MessageKey.COMMAND_UNKNOWN_PLAYER, Placeholder.unparsed("name", playerName));
            return;
        }
        PluginSettings.Reputation settings = config.settings().reputation();
        int current = village.reputation(target.getUniqueId(), settings);
        int delta = set ? amount - current : amount;
        ReputationStanding.Change change = village.adjustReputation(target.getUniqueId(), delta, settings,
                clock.instant());
        String shownName = target.getName() == null ? playerName : target.getName();
        messages().send(sender, MessageKey.COMMAND_REPUTATION_SET, village(village),
                Placeholder.unparsed("player", shownName), number("reputation", change.newValue()),
                messages().tierPlaceholder(change.newTierId()));
    }

    /**
     * {@code /va save}: writes every changed village now.
     *
     * @param sender the sender
     */
    public void save(@NotNull CommandSender sender) {
        messages().send(sender, MessageKey.COMMAND_SAVE_STARTED);
        storage.saveDirty().whenComplete((result, error) -> {
            if (error != null || result.failed() > 0) {
                if (error != null) {
                    logger.log(Level.SEVERE, "Manual save failed", error);
                }
                messages().send(sender, MessageKey.COMMAND_SAVE_FAILED);
            } else {
                messages().send(sender, MessageKey.COMMAND_SAVE_DONE, number("count", result.saved()),
                        number("duration", result.elapsedMs()));
            }
        });
    }

    /**
     * {@code /va reload}.
     *
     * @param sender the sender
     */
    public void reload(@NotNull CommandSender sender) {
        try {
            ConfigManager.LoadResult result = reloader.reload();
            messages().send(sender, MessageKey.GENERAL_RELOAD_SUCCESS, number("duration", result.elapsedMs()));
            if (!result.warnings().isEmpty()) {
                result.warnings().forEach(warning -> logger.warning("Configuration: " + warning));
                messages().send(sender, MessageKey.GENERAL_RELOAD_WARNINGS, number("warnings", result.warnings().size()));
            }
        } catch (ConfigException | RuntimeException exception) {
            logger.log(Level.SEVERE, "Reload failed; the previous configuration is still active", exception);
            messages().send(sender, MessageKey.GENERAL_RELOAD_FAILED);
        }
    }

    /**
     * {@code /va version}.
     *
     * @param sender the sender
     */
    public void version(@NotNull CommandSender sender) {
        messages().send(sender, MessageKey.GENERAL_PLUGIN_INFO, Placeholder.unparsed("version", version),
                Placeholder.unparsed("platform", server.getName() + " " + server.getMinecraftVersion()
                        + " (" + scheduler.platform() + ")"));
    }

    // ------------------------------------------------------------------ helpers

    /**
     * @param name a proposed village name
     * @return whether it is 1-32 characters after trimming
     */
    public static boolean validName(@NotNull String name) {
        String trimmed = name.strip();
        return !trimmed.isEmpty() && trimmed.length() <= 32;
    }

    private Optional<Village> find(CommandSender sender, String name) {
        Optional<Village> village = villages.byName(name);
        if (village.isEmpty()) {
            messages().send(sender, MessageKey.COMMAND_UNKNOWN_VILLAGE, Placeholder.unparsed("name", name));
        }
        return village;
    }

    private void sendStanding(Player player, Village village, PluginSettings.Reputation settings) {
        int value = village.reputation(player.getUniqueId(), settings);
        messages().send(player, MessageKey.REPUTATION_STATUS, village(village),
                number("reputation", value), messages().tierPlaceholder(settings.tierFor(value).id()));
    }

    private Messages messages() {
        return config.messages();
    }

    private static TagResolver village(Village village) {
        return Placeholder.unparsed("village", village.name());
    }

    private TagResolver culture(Village village) {
        String display = cultures.get(village.cultureId()).map(Culture::displayName).orElse(village.cultureId());
        return Placeholder.parsed("culture", display);
    }

    private static TagResolver number(String key, long value) {
        return Placeholder.unparsed(key, Long.toString(value));
    }
}
