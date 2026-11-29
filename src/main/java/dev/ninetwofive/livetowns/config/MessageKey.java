package dev.ninetwofive.livetowns.config;

import org.jetbrains.annotations.NotNull;

/**
 * Every fixed message path in {@code messages.yml}. Using constants instead of string paths means a
 * typo is a compile error, and lets the loader report missing keys up front.
 *
 * <p>Reputation tier display names are dynamic (one per configured tier) and are resolved through
 * {@link Messages#tierName(String)} instead.</p>
 */
public enum MessageKey {

    /** Prefix inserted wherever a message uses {@code <prefix>}. */
    PREFIX("prefix"),

    GENERAL_NO_PERMISSION("general.no-permission"),
    GENERAL_PLAYER_ONLY("general.player-only"),
    GENERAL_PLUGIN_INFO("general.plugin-info"),
    GENERAL_RELOAD_SUCCESS("general.reload-success"),
    GENERAL_RELOAD_WARNINGS("general.reload-warnings"),
    GENERAL_RELOAD_FAILED("general.reload-failed"),

    VILLAGE_ENTERED_TITLE("village.entered.title"),
    VILLAGE_ENTERED_SUBTITLE("village.entered.subtitle"),
    VILLAGE_ENTERED_ACTION_BAR("village.entered.action-bar"),
    VILLAGE_ENTERED_CHAT("village.entered.chat"),
    VILLAGE_LEFT_TITLE("village.left.title"),
    VILLAGE_LEFT_SUBTITLE("village.left.subtitle"),
    VILLAGE_LEFT_ACTION_BAR("village.left.action-bar"),
    VILLAGE_LEFT_CHAT("village.left.chat"),

    PROTECTION_CANNOT_BREAK("protection.cannot-break"),
    PROTECTION_CANNOT_PLACE("protection.cannot-place"),
    PROTECTION_CANNOT_OPEN_CONTAINER("protection.cannot-open-container"),
    PROTECTION_CANNOT_USE("protection.cannot-use"),

    REPUTATION_CHANGED("reputation.changed"),
    REPUTATION_TIER_UP("reputation.tier-up"),
    REPUTATION_TIER_DOWN("reputation.tier-down"),
    REPUTATION_STATUS("reputation.status"),

    TRADE_NOT_ENOUGH_REPUTATION("trade.not-enough-reputation"),
    TRADE_DISABLED("trade.disabled"),
    TRADE_PURCHASED("trade.purchased"),
    TRADE_SOLD("trade.sold"),
    TRADE_INSUFFICIENT_FUNDS("trade.insufficient-funds"),
    TRADE_OUT_OF_STOCK("trade.out-of-stock"),
    TRADE_NO_DEMAND("trade.no-demand"),
    TRADE_MISSING_ITEMS("trade.missing-items"),
    TRADE_INVENTORY_FULL("trade.inventory-full"),
    TRADE_FAILED("trade.failed"),

    CONSTRUCTION_STARTED("construction.started"),
    CONSTRUCTION_COMPLETED("construction.completed"),
    CONSTRUCTION_PAUSED_LAG("construction.paused-lag"),
    CONSTRUCTION_RESUMED("construction.resumed"),

    GUI_PREVIOUS_PAGE("gui.previous-page"),
    GUI_NEXT_PAGE("gui.next-page"),
    GUI_CLOSE("gui.close"),
    GUI_BACK("gui.back"),
    GUI_PROGRESS_BAR_FILLED("gui.progress-bar.filled"),
    GUI_PROGRESS_BAR_EMPTY("gui.progress-bar.empty"),

    GUI_TRADE_TITLE("gui.trade.title"),
    GUI_TRADE_HEADER_NAME("gui.trade.header.name"),
    GUI_TRADE_HEADER_LORE("gui.trade.header.lore"),
    GUI_TRADE_OFFER_NAME("gui.trade.offer.name"),
    GUI_TRADE_OFFER_BUY_PRICE("gui.trade.offer.buy-price"),
    GUI_TRADE_OFFER_SELL_PRICE("gui.trade.offer.sell-price"),
    GUI_TRADE_OFFER_STOCK("gui.trade.offer.stock"),
    GUI_TRADE_OFFER_DEMAND("gui.trade.offer.demand"),
    GUI_TRADE_OFFER_SOLD_OUT("gui.trade.offer.sold-out"),
    GUI_TRADE_OFFER_LOCKED("gui.trade.offer.locked"),
    GUI_TRADE_OFFER_CLICK_BUY("gui.trade.offer.click-buy"),
    GUI_TRADE_OFFER_CLICK_SELL("gui.trade.offer.click-sell"),
    GUI_TRADE_EMPTY_NAME("gui.trade.empty.name"),
    GUI_TRADE_EMPTY_LORE("gui.trade.empty.lore"),

    GUI_INFO_TITLE("gui.info.title"),
    GUI_INFO_OVERVIEW_NAME("gui.info.overview.name"),
    GUI_INFO_OVERVIEW_LORE("gui.info.overview.lore"),
    GUI_INFO_REPUTATION_NAME("gui.info.reputation.name"),
    GUI_INFO_REPUTATION_LORE("gui.info.reputation.lore"),
    GUI_INFO_BUILDINGS_NAME("gui.info.buildings.name"),
    GUI_INFO_BUILDINGS_LINE("gui.info.buildings.line"),
    GUI_INFO_BUILDINGS_NONE("gui.info.buildings.none"),
    GUI_INFO_CONSTRUCTION_NAME("gui.info.construction.name"),
    GUI_INFO_CONSTRUCTION_LINE("gui.info.construction.line"),
    GUI_INFO_CONSTRUCTION_NONE("gui.info.construction.none"),
    GUI_INFO_VILLAGERS_NAME("gui.info.villagers.name"),
    GUI_INFO_VILLAGERS_LINE("gui.info.villagers.line"),
    GUI_INFO_STORAGE_NAME("gui.info.storage.name"),
    GUI_INFO_STORAGE_LINE("gui.info.storage.line"),
    GUI_INFO_STORAGE_NONE("gui.info.storage.none"),
    GUI_INFO_STORAGE_MORE("gui.info.storage.more"),
    GUI_INFO_MARKET_NAME("gui.info.market.name"),
    GUI_INFO_MARKET_LORE("gui.info.market.lore"),

    NPC_NAME("npc.name"),

    COMMAND_HELP_PLAYER("command.help-player"),
    COMMAND_HELP_ADMIN("command.help-admin"),
    COMMAND_NOT_IN_VILLAGE("command.not-in-village"),
    COMMAND_NEAREST("command.nearest"),
    COMMAND_UNKNOWN_VILLAGE("command.unknown-village"),
    COMMAND_UNKNOWN_PLAYER("command.unknown-player"),
    COMMAND_LIST_HEADER("command.list.header"),
    COMMAND_LIST_LINE("command.list.line"),
    COMMAND_LIST_NONE("command.list.none"),
    COMMAND_REPUTATION_NONE("command.reputation.none"),
    COMMAND_REPUTATION_SET("command.reputation.set"),
    COMMAND_FOUND_SUCCESS("command.found.success"),
    COMMAND_FOUND_UNKNOWN_CULTURE("command.found.unknown-culture"),
    COMMAND_FOUND_WORLD_DISABLED("command.found.world-disabled"),
    COMMAND_FOUND_WORLD_LIMIT("command.found.world-limit"),
    COMMAND_FOUND_TOO_CLOSE("command.found.too-close"),
    COMMAND_FOUND_OVERLAPS("command.found.overlaps"),
    COMMAND_FOUND_NAME_TAKEN("command.found.name-taken"),
    COMMAND_DELETE_CONFIRM("command.delete.confirm"),
    COMMAND_DELETE_SUCCESS("command.delete.success"),
    COMMAND_DELETE_FAILED("command.delete.failed"),
    COMMAND_RENAME_SUCCESS("command.rename.success"),
    COMMAND_RENAME_INVALID("command.rename.invalid"),
    COMMAND_RESIZE_SUCCESS("command.resize.success"),
    COMMAND_RESIZE_OUT_OF_RANGE("command.resize.out-of-range"),
    COMMAND_RESIZE_OVERLAPS("command.resize.overlaps"),
    COMMAND_TELEPORTED("command.teleported"),
    COMMAND_CONSTRUCTION_HEADER("command.construction.header"),
    COMMAND_CONSTRUCTION_RUNNING("command.construction.running"),
    COMMAND_CONSTRUCTION_PAUSED_STATE("command.construction.paused-state"),
    COMMAND_CONSTRUCTION_LINE("command.construction.line"),
    COMMAND_CONSTRUCTION_PAUSED("command.construction.paused"),
    COMMAND_CONSTRUCTION_RESUMED("command.construction.resumed"),
    COMMAND_SAVE_STARTED("command.save.started"),
    COMMAND_SAVE_DONE("command.save.done"),
    COMMAND_SAVE_FAILED("command.save.failed");

    /** Section holding tier display names, keyed by tier id. */
    public static final String TIER_SECTION = "reputation.tiers";

    private final String path;

    MessageKey(String path) {
        this.path = path;
    }

    /**
     * @return the dotted path of this message in {@code messages.yml}
     */
    public @NotNull String path() {
        return path;
    }
}
