package dev.ninetwofive.livetowns.gui;

import dev.ninetwofive.livetowns.config.ConfigManager;
import dev.ninetwofive.livetowns.config.MessageKey;
import dev.ninetwofive.livetowns.culture.CultureRegistry;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.scheduler.TaskScheduler;
import dev.ninetwofive.livetowns.trade.TradeService;
import dev.ninetwofive.livetowns.village.VillageManager;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Opens the village menus. Safe to call from any thread: the menu is built and shown on the
 * player's own thread.
 */
public final class GuiService {

    /** Needed to open the village information menu. */
    public static final String INFO_PERMISSION = "livetowns.village.info";
    /** Needed to open the market. */
    public static final String TRADE_PERMISSION = "livetowns.village.trade";

    private final Server server;
    private final TaskScheduler scheduler;
    private final ConfigManager config;
    private final CultureRegistry cultures;
    private final VillageManager villages;
    private final TradeService trades;
    private final Clock clock;

    /**
     * @param server    the server
     * @param scheduler scheduler
     * @param config    configuration and messages
     * @param cultures  loaded cultures
     * @param villages  loaded villages
     * @param trades    trading
     * @param clock     time source
     */
    public GuiService(@NotNull Server server, @NotNull TaskScheduler scheduler, @NotNull ConfigManager config,
                      @NotNull CultureRegistry cultures, @NotNull VillageManager villages,
                      @NotNull TradeService trades, @NotNull Clock clock) {
        this.server = Objects.requireNonNull(server, "server");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.config = Objects.requireNonNull(config, "config");
        this.cultures = Objects.requireNonNull(cultures, "cultures");
        this.villages = Objects.requireNonNull(villages, "villages");
        this.trades = Objects.requireNonNull(trades, "trades");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Opens a village's information menu.
     *
     * @param player  the player
     * @param village the village
     */
    public void openInfo(@NotNull Player player, @NotNull Village village) {
        open(player, INFO_PERMISSION, () -> culture(village).map(culture -> new VillageInfoGui(this, player, village, culture)));
    }

    /**
     * Opens a village's market.
     *
     * @param player  the player
     * @param village the village
     */
    public void openTrade(@NotNull Player player, @NotNull Village village) {
        openTrade(player, village, null);
    }

    void openTrade(@NotNull Player player, @NotNull Village village, @Nullable Gui back) {
        open(player, TRADE_PERMISSION, () -> {
            if (!config.settings().trading().enabled()) {
                config.messages().send(player, MessageKey.TRADE_DISABLED);
                return Optional.empty();
            }
            return culture(village).map(culture -> new TradeGui(this, player, village, culture, back));
        });
    }

    /**
     * Closes every open LiveTowns menu when the plugin disables. On Paper this runs on the main
     * thread, which owns every player. Folia cannot schedule anything for a disabling plugin and
     * only disables plugins while stopping, when every player is disconnected anyway, so there it
     * does nothing; the menus stay inert because their clicks are always cancelled.
     */
    public void closeAll() {
        if (scheduler.isFolia()) {
            return;
        }
        for (Player player : server.getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder(false) instanceof Gui) {
                player.closeInventory();
            }
        }
    }

    // ------------------------------------------------------------------ shared with the menus

    @NotNull ConfigManager config() {
        return config;
    }

    @NotNull TradeService trades() {
        return trades;
    }

    @NotNull Clock clock() {
        return clock;
    }

    /**
     * @param villageId a village
     * @return the village if it still exists (it may have been deleted while a menu was open)
     */
    @NotNull Optional<Village> village(@NotNull UUID villageId) {
        return villages.byId(villageId);
    }

    private Optional<Culture> culture(Village village) {
        return cultures.get(village.cultureId());
    }

    private interface MenuFactory {
        Optional<? extends Gui> create();
    }

    private void open(Player player, String permission, MenuFactory factory) {
        scheduler.executeAtEntity(player, () -> {
            if (!player.hasPermission(permission)) {
                config.messages().send(player, MessageKey.GENERAL_NO_PERMISSION);
                return;
            }
            factory.create().ifPresent(Gui::open);
        }, null);
    }
}
