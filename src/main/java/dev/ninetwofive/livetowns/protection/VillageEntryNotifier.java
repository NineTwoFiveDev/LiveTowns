package dev.ninetwofive.livetowns.protection;

import dev.ninetwofive.livetowns.config.ConfigManager;
import dev.ninetwofive.livetowns.config.MessageKey;
import dev.ninetwofive.livetowns.config.Messages;
import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.culture.CultureRegistry;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.village.PlayerPositionTracker;
import dev.ninetwofive.livetowns.village.VillageManager;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Greets players as they walk into a village and says goodbye as they leave.
 *
 * <p>Driven by the {@link PlayerPositionTracker}'s once-a-second sample on each player's own thread,
 * so it adds no move-event handler and nothing runs off that thread. A player is greeted at most
 * once per {@code protection.entry-notifications.cooldown-seconds} for the same village, so walking
 * along a border does not spam titles.</p>
 */
public final class VillageEntryNotifier implements PlayerPositionTracker.PositionListener {

    private record Key(UUID playerId, UUID villageId) {
    }

    private final ConfigManager config;
    private final VillageManager villages;
    private final CultureRegistry cultures;
    private final Map<UUID, UUID> currentVillage = new ConcurrentHashMap<>();
    private final Map<Key, Long> lastGreeting = new ConcurrentHashMap<>();

    /**
     * @param config   configuration and messages
     * @param villages loaded villages
     * @param cultures loaded cultures, for display names
     */
    public VillageEntryNotifier(@NotNull ConfigManager config, @NotNull VillageManager villages,
                                @NotNull CultureRegistry cultures) {
        this.config = Objects.requireNonNull(config, "config");
        this.villages = Objects.requireNonNull(villages, "villages");
        this.cultures = Objects.requireNonNull(cultures, "cultures");
    }

    @Override
    public void sampled(@NotNull Player player, @Nullable PlayerPositionTracker.Position previous,
                        @NotNull PlayerPositionTracker.Position current) {
        Village now = villages.villageAt(current.worldId(), current.x(), current.z());
        UUID nowId = now == null ? null : now.id();
        UUID beforeId = nowId == null ? currentVillage.remove(player.getUniqueId())
                : currentVillage.put(player.getUniqueId(), nowId);
        if (Objects.equals(beforeId, nowId)) {
            return;
        }
        PluginSettings settings = config.settings();
        PluginSettings.EntryNotifications options = settings.protection().entry();
        if (!options.enabled() || options.display() == PluginSettings.NotificationDisplay.NONE) {
            return;
        }
        if (beforeId != null) {
            villages.byId(beforeId).ifPresent(left -> show(player, left, false, options));
        }
        if (now != null) {
            long millis = System.currentTimeMillis();
            Key key = new Key(player.getUniqueId(), now.id());
            Long last = lastGreeting.get(key);
            if (last == null || millis - last >= options.cooldown().toMillis()) {
                lastGreeting.put(key, millis);
                show(player, now, true, options);
            }
        }
    }

    @Override
    public void untracked(@NotNull UUID playerId) {
        currentVillage.remove(playerId);
        lastGreeting.keySet().removeIf(key -> key.playerId().equals(playerId));
    }

    private void show(Player player, Village village, boolean entered, PluginSettings.EntryNotifications options) {
        Messages messages = config.messages();
        PluginSettings settings = config.settings();
        Component culture = cultures.get(village.cultureId()).map(Culture::displayName)
                .map(name -> messages.deserialize(name)).orElse(Component.text(village.cultureId()));
        TagResolver[] placeholders = {
                Placeholder.unparsed("village", village.name()),
                Placeholder.component("culture", culture),
                messages.tierPlaceholder(village.tier(player.getUniqueId(), settings.reputation()).id())
        };
        switch (options.display()) {
            case TITLE -> messages.title(player,
                    entered ? MessageKey.VILLAGE_ENTERED_TITLE : MessageKey.VILLAGE_LEFT_TITLE,
                    entered ? MessageKey.VILLAGE_ENTERED_SUBTITLE : MessageKey.VILLAGE_LEFT_SUBTITLE,
                    options.fadeInTicks(), options.stayTicks(), options.fadeOutTicks(), placeholders);
            case ACTION_BAR -> messages.actionBar(player,
                    entered ? MessageKey.VILLAGE_ENTERED_ACTION_BAR : MessageKey.VILLAGE_LEFT_ACTION_BAR, placeholders);
            case CHAT -> messages.send(player,
                    entered ? MessageKey.VILLAGE_ENTERED_CHAT : MessageKey.VILLAGE_LEFT_CHAT, placeholders);
            case NONE -> {
                // Disabled above.
            }
        }
    }
}
