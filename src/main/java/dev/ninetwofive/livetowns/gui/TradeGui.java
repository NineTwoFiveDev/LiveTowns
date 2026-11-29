package dev.ninetwofive.livetowns.gui;

import dev.ninetwofive.livetowns.config.MessageKey;
import dev.ninetwofive.livetowns.config.Messages;
import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import dev.ninetwofive.livetowns.domain.culture.TradeOffer;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.trade.TradeService;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A village's market: one icon per offer with the player's price, the stock left and whether
 * their reputation is high enough. Click trades once, shift-click up to {@value #BULK} times.
 *
 * <pre>
 * row 0   [back]  .  .  .  [standing]  .  .  .  [close]
 * rows 1-4  offers, 36 per page
 * row 5   [prev]  .  .  .     .        .  .  .  [next]
 * </pre>
 */
final class TradeGui extends Gui {

    /** Trades made by one shift-click. */
    static final int BULK = 5;
    private static final int FIRST_OFFER = 9;
    private static final int OFFERS_PER_PAGE = 36;

    private final GuiService service;
    private final Village village;
    private final Culture culture;
    private final @Nullable Gui back;
    private int page;

    TradeGui(@NotNull GuiService service, @NotNull Player viewer, @NotNull Village village, @NotNull Culture culture,
             @Nullable Gui back) {
        super(viewer, 6, service.config().messages().render(MessageKey.GUI_TRADE_TITLE,
                Placeholder.unparsed("village", village.name())));
        this.service = Objects.requireNonNull(service, "service");
        this.village = Objects.requireNonNull(village, "village");
        this.culture = Objects.requireNonNull(culture, "culture");
        this.back = back;
    }

    @Override
    protected void render() {
        Messages messages = service.config().messages();
        PluginSettings settings = service.config().settings();
        Player player = viewer();
        for (int slot : new int[] {1, 2, 3, 5, 6, 7, 46, 47, 48, 49, 50, 51, 52}) {
            set(slot, Icons.filler(), null);
        }
        if (back != null) {
            set(0, Icons.icon(Material.ARROW, messages.render(MessageKey.GUI_BACK), List.of()), click -> back.open());
        } else {
            set(0, Icons.filler(), null);
        }
        set(8, Icons.icon(Material.BARRIER, messages.render(MessageKey.GUI_CLOSE), List.of()),
                click -> player.closeInventory());

        int reputation = village.reputation(player.getUniqueId(), settings.reputation());
        String tier = settings.reputation().tierFor(reputation).id();
        set(4, Icons.icon(Material.EMERALD, messages.render(MessageKey.GUI_TRADE_HEADER_NAME,
                        Placeholder.unparsed("village", village.name())),
                messages.renderLines(MessageKey.GUI_TRADE_HEADER_LORE,
                        Placeholder.unparsed("reputation", Integer.toString(reputation)),
                        messages.tierPlaceholder(tier))), null);

        List<TradeService.Quote> quotes = service.trades().quotes(player.getUniqueId(), village, culture);
        int pages = Math.max(1, (quotes.size() + OFFERS_PER_PAGE - 1) / OFFERS_PER_PAGE);
        page = Math.min(page, pages - 1);
        if (quotes.isEmpty()) {
            set(22, Icons.icon(Material.BARRIER, messages.render(MessageKey.GUI_TRADE_EMPTY_NAME),
                    messages.renderLines(MessageKey.GUI_TRADE_EMPTY_LORE)), null);
        }
        int start = page * OFFERS_PER_PAGE;
        for (int i = 0; i < OFFERS_PER_PAGE && start + i < quotes.size(); i++) {
            TradeService.Quote quote = quotes.get(start + i);
            String offerId = quote.offer().id();
            set(FIRST_OFFER + i, offerIcon(messages, quote), click -> trade(offerId, click));
        }
        if (page > 0) {
            set(45, Icons.icon(Material.ARROW, messages.render(MessageKey.GUI_PREVIOUS_PAGE), List.of()), click -> {
                page--;
                refresh();
            });
        } else {
            set(45, Icons.filler(), null);
        }
        if (page < pages - 1) {
            set(53, Icons.icon(Material.ARROW, messages.render(MessageKey.GUI_NEXT_PAGE), List.of()), click -> {
                page++;
                refresh();
            });
        } else {
            set(53, Icons.filler(), null);
        }
    }

    private org.bukkit.inventory.ItemStack offerIcon(Messages messages, TradeService.Quote quote) {
        TradeOffer offer = quote.offer();
        boolean selling = offer.direction() == TradeOffer.Direction.SELL;
        List<Component> lore = new ArrayList<>();
        lore.addAll(messages.renderLines(selling ? MessageKey.GUI_TRADE_OFFER_BUY_PRICE
                : MessageKey.GUI_TRADE_OFFER_SELL_PRICE, Placeholder.component("price", quote.priceText())));
        if (quote.stock() > 0) {
            lore.addAll(messages.renderLines(selling ? MessageKey.GUI_TRADE_OFFER_STOCK : MessageKey.GUI_TRADE_OFFER_DEMAND,
                    Placeholder.unparsed("stock", Integer.toString(quote.stock()))));
        } else {
            lore.addAll(messages.renderLines(MessageKey.GUI_TRADE_OFFER_SOLD_OUT));
        }
        if (!quote.unlocked()) {
            lore.addAll(messages.renderLines(MessageKey.GUI_TRADE_OFFER_LOCKED,
                    messages.tierPlaceholder(quote.requiredTier())));
        } else if (quote.stock() > 0) {
            lore.addAll(messages.renderLines(selling ? MessageKey.GUI_TRADE_OFFER_CLICK_BUY
                    : MessageKey.GUI_TRADE_OFFER_CLICK_SELL));
        }
        Component name = messages.render(MessageKey.GUI_TRADE_OFFER_NAME,
                Placeholder.unparsed("amount", Integer.toString(offer.item().amount())),
                Placeholder.component("item", Component.translatable(offer.item().material())));
        return Icons.icon(offer.item().material(), offer.item().amount(), name, lore);
    }

    private void trade(String offerId, ClickType click) {
        if (service.village(village.id()).isEmpty()) {
            viewer().closeInventory();
            return;
        }
        service.trades().tradeRepeatedly(viewer(), village, culture, offerId, click.isShiftClick() ? BULK : 1);
        refresh();
    }
}
