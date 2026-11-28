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

    CONSTRUCTION_STARTED("construction.started"),
    CONSTRUCTION_COMPLETED("construction.completed"),
    CONSTRUCTION_PAUSED_LAG("construction.paused-lag"),
    CONSTRUCTION_RESUMED("construction.resumed");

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
