package dev.ninetwofive.livetowns.protection;

import dev.ninetwofive.livetowns.config.ConfigManager;
import dev.ninetwofive.livetowns.config.MessageKey;
import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.village.VillageManager;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Decides who may change what inside a village.
 *
 * <p>A player may build in a village when they hold {@value #BYPASS_PERMISSION} or their reputation
 * with it has reached {@code protection.build-min-tier}. Lookups use the lock-free spatial index,
 * so every check is a hash lookup plus, inside a village, one short reputation read.</p>
 *
 * <p>Thread-safe: event handlers on any region thread may call it.</p>
 */
public final class ProtectionService {

    /** Lets a player ignore village protection. */
    public static final String BYPASS_PERMISSION = "livetowns.admin.bypass";

    /** Minimum time between two denial messages to the same player. */
    static final long MESSAGE_COOLDOWN_MILLIS = 1_500L;

    private final ConfigManager config;
    private final VillageManager villages;
    private final Map<UUID, Long> lastMessage = new ConcurrentHashMap<>();

    /**
     * @param config   configuration
     * @param villages loaded villages
     */
    public ProtectionService(@NotNull ConfigManager config, @NotNull VillageManager villages) {
        this.config = Objects.requireNonNull(config, "config");
        this.villages = Objects.requireNonNull(villages, "villages");
    }

    /** @return current protection settings */
    public @NotNull PluginSettings.Protection settings() {
        return config.settings().protection();
    }

    /**
     * @param block a block
     * @return the village protecting it, or {@code null}; always {@code null} while protection is off
     */
    public @Nullable Village villageAt(@NotNull Block block) {
        if (!settings().enabled()) {
            return null;
        }
        return villages.villageAt(block.getWorld().getUID(), block.getX(), block.getZ());
    }

    /**
     * @param player  a player
     * @param village a village
     * @return {@code true} if the player may build there
     */
    public boolean mayBuild(@NotNull Player player, @NotNull Village village) {
        if (player.hasPermission(BYPASS_PERMISSION)) {
            return true;
        }
        PluginSettings settings = config.settings();
        int threshold = settings.reputation().tier(settings.protection().buildMinTier())
                .map(PluginSettings.ReputationTier::threshold)
                .orElse(Integer.MAX_VALUE);
        return village.reputation(player.getUniqueId(), settings.reputation()) >= threshold;
    }

    /**
     * @param player a player
     * @param block  the block they are changing
     * @return the village that forbids it, or {@code null} if allowed
     */
    public @Nullable Village denyingVillage(@NotNull Player player, @NotNull Block block) {
        Village village = villageAt(block);
        return village == null || mayBuild(player, village) ? null : village;
    }

    /**
     * @param from a source block (liquid, piston, dispenser, tree)
     * @param to   the block it would change
     * @return {@code true} if {@code to} is in a village that {@code from} is not part of
     */
    public boolean crossesInto(@NotNull Block from, @NotNull Block to) {
        Village target = villageAt(to);
        return target != null && target != villageAt(from);
    }

    /**
     * Tells a player why they were stopped, at most once per {@value #MESSAGE_COOLDOWN_MILLIS} ms.
     *
     * @param player  the player
     * @param village the village
     * @param key     the message
     */
    public void deny(@NotNull Player player, @NotNull Village village, @NotNull MessageKey key) {
        long now = System.currentTimeMillis();
        Long previous = lastMessage.get(player.getUniqueId());
        if (previous != null && now - previous < MESSAGE_COOLDOWN_MILLIS) {
            return;
        }
        lastMessage.put(player.getUniqueId(), now);
        config.messages().send(player, key, Placeholder.unparsed("village", village.name()));
    }

    /**
     * Forgets a player's message cooldown (on quit).
     *
     * @param playerId the player
     */
    public void forget(@NotNull UUID playerId) {
        lastMessage.remove(playerId);
    }
}
