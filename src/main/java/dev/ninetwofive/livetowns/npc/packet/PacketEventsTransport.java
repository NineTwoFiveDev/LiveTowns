package dev.ninetwofive.livetowns.npc.packet;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.manager.player.PlayerManager;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.entity.villager.VillagerData;
import com.github.retrooper.packetevents.protocol.entity.villager.profession.VillagerProfession;
import com.github.retrooper.packetevents.protocol.entity.villager.profession.VillagerProfessions;
import com.github.retrooper.packetevents.protocol.entity.villager.type.VillagerType;
import com.github.retrooper.packetevents.protocol.entity.villager.type.VillagerTypes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.Equipment;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import dev.ninetwofive.livetowns.npc.NpcPacketSink;
import dev.ninetwofive.livetowns.npc.NpcService;
import dev.ninetwofive.livetowns.npc.NpcSpot;
import dev.ninetwofive.livetowns.npc.VillageNpc;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Sends villager NPCs with PacketEvents and turns interact packets aimed at them into clicks.
 *
 * <p>Only {@link dev.ninetwofive.livetowns.LiveTownsPlugin} touches this class, and only once the
 * PacketEvents plugin is known to be enabled, so servers without it never load PacketEvents types.
 *
 * <p>Entity data indexes are those of the 1.21 villager: custom name 2, name visible 3, silent 4,
 * no gravity 5, villager data 18. Clients on other versions are translated by ViaVersion as usual.
 */
public final class PacketEventsTransport implements NpcService.Transport {

    private static final int INDEX_CUSTOM_NAME = 2;
    private static final int INDEX_CUSTOM_NAME_VISIBLE = 3;
    private static final int INDEX_SILENT = 4;
    private static final int INDEX_NO_GRAVITY = 5;
    private static final int INDEX_VILLAGER_DATA = 18;

    private final NpcService service;
    private final Logger logger;
    private final PlayerManager players;
    private final PacketListenerCommon listener;
    private final Map<String, Optional<com.github.retrooper.packetevents.protocol.item.ItemStack>> items =
            new ConcurrentHashMap<>();
    private final Map<String, VillagerType> types = new ConcurrentHashMap<>();
    private final Map<String, VillagerProfession> professions = new ConcurrentHashMap<>();
    private volatile boolean sendFailureLogged;

    private PacketEventsTransport(NpcService service, Logger logger) {
        this.service = service;
        this.logger = logger;
        PacketEventsAPI<?> api = PacketEvents.getAPI();
        this.players = api.getPlayerManager();
        this.listener = api.getEventManager().registerListener(new ClickListener(service.clickHandler()));
    }

    /**
     * @return whether the PacketEvents API is loaded and initialised
     */
    public static boolean available() {
        PacketEventsAPI<?> api = PacketEvents.getAPI();
        return api != null && api.isInitialized();
    }

    /**
     * Registers the click listener and returns the transport.
     *
     * @param service the NPC service clicks are reported to
     * @param logger  logger for send failures
     * @return the transport
     */
    public static @NotNull NpcService.Transport create(@NotNull NpcService service, @NotNull Logger logger) {
        return new PacketEventsTransport(Objects.requireNonNull(service, "service"),
                Objects.requireNonNull(logger, "logger"));
    }

    /**
     * @return client entity ids taken from the server's own entity counter, so no real entity will
     *         ever get one of them; falls back to a range far above anything a server reaches
     */
    public static @NotNull IntSupplier entityIds() {
        AtomicInteger fallback = new AtomicInteger(Integer.MAX_VALUE - 1_000_000);
        return () -> {
            try {
                return SpigotReflectionUtil.generateEntityId();
            } catch (RuntimeException | LinkageError exception) {
                return fallback.getAndIncrement();
            }
        };
    }

    @Override
    public @NotNull NpcPacketSink sink(@NotNull Player player) {
        return new Sink(player);
    }

    @Override
    public void close() {
        PacketEventsAPI<?> api = PacketEvents.getAPI();
        if (api != null) {
            api.getEventManager().unregisterListener(listener);
        }
    }

    private final class Sink implements NpcPacketSink {

        private final Player player;

        Sink(Player player) {
            this.player = player;
        }

        @Override
        public void spawn(@NotNull VillageNpc npc, @NotNull NpcSpot spot, float yaw, float pitch) {
            send(new WrapperPlayServerSpawnEntity(npc.entityId(), Optional.of(npc.villagerId()), EntityTypes.VILLAGER,
                    new Vector3d(spot.x(), spot.y(), spot.z()), pitch, yaw, yaw, 0, Optional.empty()));
            List<EntityData<?>> data = new ArrayList<>(5);
            data.add(new EntityData<>(INDEX_CUSTOM_NAME, EntityDataTypes.OPTIONAL_ADV_COMPONENT,
                    Optional.of(service.name(npc))));
            data.add(new EntityData<>(INDEX_CUSTOM_NAME_VISIBLE, EntityDataTypes.BOOLEAN, service.alwaysShowNames()));
            data.add(new EntityData<>(INDEX_SILENT, EntityDataTypes.BOOLEAN, true));
            data.add(new EntityData<>(INDEX_NO_GRAVITY, EntityDataTypes.BOOLEAN, true));
            data.add(new EntityData<>(INDEX_VILLAGER_DATA, EntityDataTypes.VILLAGER_DATA,
                    new VillagerData(type(npc.type()), profession(npc.profession()), 1)));
            send(new WrapperPlayServerEntityMetadata(npc.entityId(), data));
            item(npc.heldItem()).ifPresent(item -> send(new WrapperPlayServerEntityEquipment(npc.entityId(),
                    List.of(new Equipment(EquipmentSlot.MAIN_HAND, item)))));
        }

        @Override
        public void destroy(int @NotNull [] entityIds) {
            send(new WrapperPlayServerDestroyEntities(entityIds));
        }

        @Override
        public void rotate(int entityId, float yaw, float pitch) {
            send(new WrapperPlayServerEntityRotation(entityId, yaw, pitch, true));
            send(new WrapperPlayServerEntityHeadLook(entityId, yaw));
        }

        private void send(PacketWrapper<?> packet) {
            try {
                players.sendPacket(player, packet);
            } catch (RuntimeException exception) {
                // A player mid-disconnect has no channel; anything else is worth one log line.
                if (player.isOnline() && !sendFailureLogged) {
                    sendFailureLogged = true;
                    logger.log(Level.WARNING, "Could not send a villager NPC packet to " + player.getName(),
                            exception);
                }
            }
        }
    }

    private VillagerType type(String key) {
        return types.computeIfAbsent(key, k -> {
            VillagerType type = VillagerTypes.getByName(namespaced(k));
            return type != null ? type : VillagerTypes.PLAINS;
        });
    }

    private VillagerProfession profession(String key) {
        return professions.computeIfAbsent(key, k -> {
            VillagerProfession profession = VillagerProfessions.getByName(namespaced(k));
            return profession != null ? profession : VillagerProfessions.NONE;
        });
    }

    private Optional<com.github.retrooper.packetevents.protocol.item.ItemStack> item(@Nullable String key) {
        if (key == null) {
            return Optional.empty();
        }
        return items.computeIfAbsent(key, k -> {
            Material material = Material.matchMaterial(k);
            if (material == null || material.isAir() || !material.isItem()) {
                return Optional.empty();
            }
            return Optional.of(SpigotConversionUtil.fromBukkitItemStack(new ItemStack(material)));
        });
    }

    private static String namespaced(String key) {
        String lower = key.trim().toLowerCase(Locale.ROOT);
        return lower.indexOf(':') >= 0 ? lower : "minecraft:" + lower;
    }

    /** Drops interact packets aimed at NPCs and reports right clicks. Runs on network threads. */
    private static final class ClickListener extends PacketListenerAbstract {

        private final NpcService.ClickHandler handler;

        ClickListener(NpcService.ClickHandler handler) {
            super(PacketListenerPriority.NORMAL);
            this.handler = handler;
        }

        @Override
        public void onPacketReceive(PacketReceiveEvent event) {
            if (event.getPacketType() != PacketType.Play.Client.INTERACT_ENTITY) {
                return;
            }
            WrapperPlayClientInteractEntity packet = new WrapperPlayClientInteractEntity(event);
            int entityId = packet.getEntityId();
            if (!handler.isNpc(entityId)) {
                return;
            }
            event.setCancelled(true);
            if (packet.getAction() != WrapperPlayClientInteractEntity.InteractAction.INTERACT
                    || packet.getHand() != InteractionHand.MAIN_HAND) {
                return;
            }
            Object player = event.getPlayer();
            if (player instanceof Player bukkitPlayer) {
                handler.used(bukkitPlayer, entityId);
            }
        }
    }
}
