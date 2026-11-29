package dev.ninetwofive.livetowns.protection;

import dev.ninetwofive.livetowns.config.MessageKey;
import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.domain.village.Village;
import java.util.List;
import java.util.Objects;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.type.Comparator;
import org.bukkit.block.data.type.DaylightDetector;
import org.bukkit.block.data.type.NoteBlock;
import org.bukkit.block.data.type.Repeater;
import org.bukkit.block.data.type.Switch;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFertilizeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityInteractEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Applies village protection to world events.
 *
 * <p>Runs at {@link EventPriority#LOW} and skips events another plugin already cancelled, so
 * region and claim plugins that run later can still override the result. Every handler first does
 * the O(1) "is this inside a village?" lookup and returns at once when it is not, which keeps
 * frequent events such as liquid flow cheap. On Folia each event already runs on the thread that
 * owns the block, and the handlers only read village data, so no scheduling is needed.</p>
 *
 * <p>The village's own builder places blocks directly and never fires these events, so protection
 * never blocks construction.</p>
 */
public final class ProtectionListener implements Listener {

    private final ProtectionService protection;

    /**
     * @param protection protection rules
     */
    public ProtectionListener(@NotNull ProtectionService protection) {
        this.protection = Objects.requireNonNull(protection, "protection");
    }

    private PluginSettings.Protection settings() {
        return protection.settings();
    }

    // ------------------------------------------------------------------ players building

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onBreak(BlockBreakEvent event) {
        if (settings().blockBreak() && denied(event.getPlayer(), event.getBlock(), MessageKey.PROTECTION_CANNOT_BREAK)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onPlace(BlockPlaceEvent event) {
        if (!settings().blockPlace()) {
            return;
        }
        boolean deny = denied(event.getPlayer(), event.getBlock(), MessageKey.PROTECTION_CANNOT_PLACE);
        if (!deny && event instanceof BlockMultiPlaceEvent multi) {
            // Beds and doors span two blocks; the second may sit across the border.
            for (BlockState state : multi.getReplacedBlockStates()) {
                if (denied(event.getPlayer(), state.getBlock(), MessageKey.PROTECTION_CANNOT_PLACE)) {
                    deny = true;
                    break;
                }
            }
        }
        if (deny) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (settings().blockPlace() && denied(event.getPlayer(), event.getBlock(), MessageKey.PROTECTION_CANNOT_PLACE)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onBucketFill(PlayerBucketFillEvent event) {
        if (settings().blockBreak() && denied(event.getPlayer(), event.getBlock(), MessageKey.PROTECTION_CANNOT_BREAK)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onFertilize(BlockFertilizeEvent event) {
        Player player = event.getPlayer();
        if (player != null && settings().blockPlace()
                && denied(player, event.getBlock(), MessageKey.PROTECTION_CANNOT_USE)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onEntityPlace(EntityPlaceEvent event) {
        Player player = event.getPlayer();
        if (player != null && settings().blockPlace()
                && denied(player, event.getBlock(), MessageKey.PROTECTION_CANNOT_PLACE)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onHangingPlace(HangingPlaceEvent event) {
        Player player = event.getPlayer();
        if (player != null && settings().blockPlace()
                && denied(player, event.getBlock(), MessageKey.PROTECTION_CANNOT_PLACE)) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ players using things

    @EventHandler(priority = EventPriority.LOW)
    void onInteract(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (block == null || event.useInteractedBlock() == Event.Result.DENY) {
            return;
        }
        PluginSettings.Protection settings = settings();
        if (event.getAction() == Action.PHYSICAL) {
            // Trampling farmland or turtle eggs.
            Material type = block.getType();
            if (settings.blockBreak() && (type == Material.FARMLAND || type == Material.TURTLE_EGG)
                    && protection.denyingVillage(event.getPlayer(), block) != null) {
                event.setUseInteractedBlock(Event.Result.DENY);
                event.setCancelled(true);
            }
            return;
        }
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Village village = protection.villageAt(block);
        if (village == null) {
            return;
        }
        MessageKey denial = null;
        BlockData data = block.getBlockData();
        if (settings.doorsAndSwitches() && isSwitchLike(data)) {
            denial = MessageKey.PROTECTION_CANNOT_USE;
        } else if (settings.containers() && block.getState(false) instanceof InventoryHolder) {
            denial = MessageKey.PROTECTION_CANNOT_OPEN_CONTAINER;
        }
        if (denial != null && !protection.mayBuild(event.getPlayer(), village)) {
            event.setUseInteractedBlock(Event.Result.DENY);
            protection.deny(event.getPlayer(), village, denial);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onInteractEntity(PlayerInteractEntityEvent event) {
        Entity entity = event.getRightClicked();
        if (settings().containers() && entity instanceof ItemFrame
                && denied(event.getPlayer(), entity.getLocation().getBlock(), MessageKey.PROTECTION_CANNOT_USE)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onArmorStand(PlayerArmorStandManipulateEvent event) {
        if (settings().containers()
                && denied(event.getPlayer(), event.getRightClicked().getLocation().getBlock(),
                MessageKey.PROTECTION_CANNOT_USE)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onDamageDecoration(EntityDamageByEntityEvent event) {
        Entity target = event.getEntity();
        if (!(target instanceof ItemFrame || target instanceof ArmorStand) || !settings().blockBreak()) {
            return;
        }
        Player player = responsiblePlayer(event.getDamager());
        if (player != null) {
            if (denied(player, target.getLocation().getBlock(), MessageKey.PROTECTION_CANNOT_BREAK)) {
                event.setCancelled(true);
            }
        } else if (settings().mobGriefing() && protection.villageAt(target.getLocation().getBlock()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onHangingBreak(HangingBreakEvent event) {
        Hanging hanging = event.getEntity();
        Block block = hanging.getLocation().getBlock();
        if (event instanceof HangingBreakByEntityEvent byEntity) {
            Player player = responsiblePlayer(byEntity.getRemover());
            if (player != null) {
                if (settings().blockBreak() && denied(player, block, MessageKey.PROTECTION_CANNOT_BREAK)) {
                    event.setCancelled(true);
                }
                return;
            }
        }
        boolean guarded = switch (event.getCause()) {
            case EXPLOSION -> settings().explosions();
            case ENTITY -> settings().mobGriefing();
            default -> false;
        };
        if (guarded && protection.villageAt(block) != null) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ fire

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onIgnite(BlockIgniteEvent event) {
        Player player = event.getPlayer();
        if (player != null) {
            if (settings().blockPlace() && denied(player, event.getBlock(), MessageKey.PROTECTION_CANNOT_PLACE)) {
                event.setCancelled(true);
            }
            return;
        }
        if (settings().fireSpread() && protection.villageAt(event.getBlock()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onBurn(BlockBurnEvent event) {
        if (settings().fireSpread() && protection.villageAt(event.getBlock()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onSpread(BlockSpreadEvent event) {
        if (event.getSource().getType() == Material.FIRE && settings().fireSpread()
                && protection.villageAt(event.getBlock()) != null) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ explosions and mobs

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onEntityExplode(EntityExplodeEvent event) {
        if (settings().explosions()) {
            event.blockList().removeIf(block -> protection.villageAt(block) != null);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onBlockExplode(BlockExplodeEvent event) {
        if (settings().explosions()) {
            event.blockList().removeIf(block -> protection.villageAt(block) != null);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onEntityChangeBlock(EntityChangeBlockEvent event) {
        Entity entity = event.getEntity();
        if (entity instanceof Player player) {
            // Players changing blocks this way: e.g. trampling, harvesting cave vines.
            if (settings().blockBreak() && denied(player, event.getBlock(), MessageKey.PROTECTION_CANNOT_BREAK)) {
                event.setCancelled(true);
            }
            return;
        }
        if (entity instanceof FallingBlock) {
            // Sand and gravel settling is natural.
            return;
        }
        if (settings().mobGriefing() && protection.villageAt(event.getBlock()) != null) {
            Player shooter = responsiblePlayer(entity);
            if (shooter == null || !protection.mayBuild(shooter, protection.villageAt(event.getBlock()))) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onEntityInteract(EntityInteractEvent event) {
        Material type = event.getBlock().getType();
        if (settings().mobGriefing() && (type == Material.FARMLAND || type == Material.TURTLE_EGG)
                && protection.villageAt(event.getBlock()) != null) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ things reaching in from outside

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onFlow(BlockFromToEvent event) {
        if (settings().borderCrossing() && protection.crossesInto(event.getBlock(), event.getToBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onPistonExtend(BlockPistonExtendEvent event) {
        if (settings().borderCrossing() && pistonCrosses(event.getBlock(), event.getBlocks(), event.getDirection(), true)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onPistonRetract(BlockPistonRetractEvent event) {
        if (settings().borderCrossing() && pistonCrosses(event.getBlock(), event.getBlocks(), event.getDirection(), false)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onDispense(BlockDispenseEvent event) {
        if (!settings().borderCrossing()) {
            return;
        }
        Block dispenser = event.getBlock();
        if (!(dispenser.getBlockData() instanceof Directional directional)) {
            return;
        }
        Material item = event.getItem().getType();
        // Items a dispenser uses to change the block in front of it (buckets of any kind, fire, TNT).
        boolean worldChanging = item == Material.BUCKET || item.name().endsWith("_BUCKET")
                || item == Material.FLINT_AND_STEEL || item == Material.FIRE_CHARGE
                || item == Material.BONE_MEAL || item == Material.TNT || item == Material.SHEARS;
        if (worldChanging && protection.crossesInto(dispenser, dispenser.getRelative(directional.getFacing()))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onGrow(StructureGrowEvent event) {
        if (!settings().borderCrossing()) {
            return;
        }
        Block origin = event.getLocation().getBlock();
        Village own = protection.villageAt(origin);
        Player player = event.getPlayer();
        // Natural growth may fill its own village; bone-mealed growth needs build rights where it lands.
        event.getBlocks().removeIf(state -> {
            Village target = protection.villageAt(state.getBlock());
            if (target == null) {
                return false;
            }
            return player == null ? target != own : !protection.mayBuild(player, target);
        });
    }

    // ------------------------------------------------------------------ housekeeping

    @EventHandler(priority = EventPriority.MONITOR)
    void onQuit(PlayerQuitEvent event) {
        protection.forget(event.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ helpers

    private boolean denied(Player player, Block block, MessageKey message) {
        Village village = protection.denyingVillage(player, block);
        if (village == null) {
            return false;
        }
        protection.deny(player, village, message);
        return true;
    }

    private boolean pistonCrosses(Block piston, List<Block> moved, BlockFace direction, boolean extending) {
        if (extending && protection.crossesInto(piston, piston.getRelative(direction))) {
            return true;
        }
        for (Block block : moved) {
            // A moved block leaves its spot and lands one step along the direction.
            if (protection.crossesInto(piston, block) || protection.crossesInto(piston, block.getRelative(direction))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSwitchLike(BlockData data) {
        return data instanceof Openable || data instanceof Switch || data instanceof Repeater
                || data instanceof Comparator || data instanceof NoteBlock || data instanceof DaylightDetector;
    }

    private static @Nullable Player responsiblePlayer(@Nullable Entity entity) {
        if (entity instanceof Player player) {
            return player;
        }
        if (entity instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) {
            return shooter;
        }
        return null;
    }
}
