package dev.ninetwofive.livetowns.gui;

import dev.ninetwofive.livetowns.config.MessageKey;
import dev.ninetwofive.livetowns.config.Messages;
import dev.ninetwofive.livetowns.config.PluginSettings;
import dev.ninetwofive.livetowns.domain.culture.BuildingBlueprint;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import dev.ninetwofive.livetowns.domain.culture.VillagerRole;
import dev.ninetwofive.livetowns.domain.village.ConstructionTask;
import dev.ninetwofive.livetowns.domain.village.PlacedBuilding;
import dev.ninetwofive.livetowns.domain.village.Village;
import dev.ninetwofive.livetowns.domain.village.VillagerProfile;
import dev.ninetwofive.livetowns.simulation.VillageSimulation;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * A village at a glance: overview, the viewer's standing, buildings, current construction,
 * villagers and stores, with a button to the market.
 *
 * <pre>
 * row 0   . . . . . . . . .
 * row 1   . [overview] [standing] [buildings] [construction] [villagers] [storage] [market] .
 * row 2   . . . . [close] . . . .
 * </pre>
 *
 * <p>Everything is read from one consistent copy of the village taken when the menu renders.</p>
 */
final class VillageInfoGui extends Gui {

    /** Storage lines shown before "and N more". */
    static final int STORAGE_LINES = 12;

    private final GuiService service;
    private final Village village;
    private final Culture culture;

    VillageInfoGui(@NotNull GuiService service, @NotNull Player viewer, @NotNull Village village,
                   @NotNull Culture culture) {
        super(viewer, 3, service.config().messages().render(MessageKey.GUI_INFO_TITLE,
                Placeholder.unparsed("village", village.name())));
        this.service = Objects.requireNonNull(service, "service");
        this.village = Objects.requireNonNull(village, "village");
        this.culture = Objects.requireNonNull(culture, "culture");
    }

    /** Everything the menu shows, copied under the village lock. */
    private record View(int population, int housing, int radius, List<PlacedBuilding> buildings,
                        Optional<ConstructionTask> current, int currentProgress, List<VillagerProfile> villagers,
                        Map<Material, Long> storage, int reputation) {
    }

    @Override
    protected void render() {
        Messages messages = service.config().messages();
        PluginSettings settings = service.config().settings();
        Player player = viewer();
        View view = village.withLock(() -> {
            Optional<ConstructionTask> task = village.nextToSimulate().or(village::nextToPlace);
            return new View(village.population(), VillageSimulation.housingCapacity(village, culture),
                    village.bounds().radius(), village.buildings(), task,
                    task.map(ConstructionTask::simulatedProgress).orElse(0), village.villagers(),
                    village.ledgerSnapshot(), village.reputation(player.getUniqueId(), settings.reputation()));
        });

        for (int slot = 0; slot < size(); slot++) {
            set(slot, Icons.filler(), null);
        }

        long days = Math.max(0, Duration.between(village.foundedAt(), service.clock().instant()).toDays());
        set(10, Icons.icon(Material.BELL, messages.render(MessageKey.GUI_INFO_OVERVIEW_NAME,
                        Placeholder.unparsed("village", village.name())),
                messages.renderLines(MessageKey.GUI_INFO_OVERVIEW_LORE,
                        Placeholder.component("culture", messages.deserialize(culture.displayName())),
                        Placeholder.unparsed("population", Integer.toString(view.population())),
                        Placeholder.unparsed("housing", Integer.toString(view.housing())),
                        Placeholder.unparsed("radius", Integer.toString(view.radius())),
                        Placeholder.unparsed("age", Long.toString(days)))), null);

        String tier = settings.reputation().tierFor(view.reputation()).id();
        set(11, Icons.icon(Material.NAME_TAG, messages.render(MessageKey.GUI_INFO_REPUTATION_NAME),
                messages.renderLines(MessageKey.GUI_INFO_REPUTATION_LORE,
                        Placeholder.unparsed("reputation", Integer.toString(view.reputation())),
                        messages.tierPlaceholder(tier))), null);

        set(12, buildingsIcon(messages, view), null);
        set(13, constructionIcon(messages, view), null);
        set(14, villagersIcon(messages, view), null);
        set(15, storageIcon(messages, view), null);

        set(16, Icons.icon(Material.EMERALD, messages.render(MessageKey.GUI_INFO_MARKET_NAME),
                messages.renderLines(MessageKey.GUI_INFO_MARKET_LORE)), click -> {
                    Optional<Village> current = service.village(village.id());
                    if (current.isPresent()) {
                        service.openTrade(player, current.get(), this);
                    } else {
                        player.closeInventory();
                    }
                });
        set(22, Icons.icon(Material.BARRIER, messages.render(MessageKey.GUI_CLOSE), List.of()),
                click -> player.closeInventory());
    }

    private org.bukkit.inventory.ItemStack buildingsIcon(Messages messages, View view) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (PlacedBuilding building : view.buildings()) {
            counts.merge(building.blueprintId(), 1, Integer::sum);
        }
        List<Component> lore = new ArrayList<>();
        if (counts.isEmpty()) {
            lore.addAll(messages.renderLines(MessageKey.GUI_INFO_BUILDINGS_NONE));
        }
        counts.forEach((blueprintId, count) -> lore.addAll(messages.renderLines(MessageKey.GUI_INFO_BUILDINGS_LINE,
                Placeholder.component("building", buildingName(messages, blueprintId)),
                Placeholder.unparsed("count", Integer.toString(count)))));
        return Icons.icon(Material.BRICKS, messages.render(MessageKey.GUI_INFO_BUILDINGS_NAME,
                Placeholder.unparsed("count", Integer.toString(view.buildings().size()))), lore);
    }

    private org.bukkit.inventory.ItemStack constructionIcon(Messages messages, View view) {
        List<Component> lore = new ArrayList<>();
        if (view.current().isEmpty()) {
            lore.addAll(messages.renderLines(MessageKey.GUI_INFO_CONSTRUCTION_NONE));
        } else {
            ConstructionTask task = view.current().get();
            int percent = (int) Math.floor(100.0D * view.currentProgress() / task.totalBlocks());
            lore.addAll(messages.renderLines(MessageKey.GUI_INFO_CONSTRUCTION_LINE,
                    Placeholder.component("building", buildingName(messages, task.blueprintId())),
                    Placeholder.component("bar", progressBar(messages, percent)),
                    Placeholder.unparsed("percent", Integer.toString(percent)),
                    Placeholder.unparsed("placed", Integer.toString(view.currentProgress())),
                    Placeholder.unparsed("total", Integer.toString(task.totalBlocks()))));
        }
        return Icons.icon(Material.SCAFFOLDING, messages.render(MessageKey.GUI_INFO_CONSTRUCTION_NAME), lore);
    }

    private org.bukkit.inventory.ItemStack villagersIcon(Messages messages, View view) {
        Map<String, Integer> roles = new LinkedHashMap<>();
        for (VillagerRole role : culture.roles().values()) {
            roles.put(role.id(), 0);
        }
        for (VillagerProfile villager : view.villagers()) {
            roles.merge(villager.roleId(), 1, Integer::sum);
        }
        List<Component> lore = new ArrayList<>();
        roles.forEach((roleId, count) -> {
            if (count > 0) {
                Component name = culture.role(roleId).map(role -> messages.deserialize(role.displayName()))
                        .orElse(Component.text(roleId));
                lore.addAll(messages.renderLines(MessageKey.GUI_INFO_VILLAGERS_LINE,
                        Placeholder.component("role", name), Placeholder.unparsed("count", Integer.toString(count))));
            }
        });
        return Icons.icon(Material.PLAYER_HEAD, messages.render(MessageKey.GUI_INFO_VILLAGERS_NAME,
                Placeholder.unparsed("count", Integer.toString(view.villagers().size()))), lore);
    }

    private org.bukkit.inventory.ItemStack storageIcon(Messages messages, View view) {
        List<Map.Entry<Material, Long>> entries = new ArrayList<>(view.storage().entrySet());
        entries.sort(Map.Entry.<Material, Long>comparingByValue(Comparator.reverseOrder())
                .thenComparing(entry -> entry.getKey().name()));
        List<Component> lore = new ArrayList<>();
        if (entries.isEmpty()) {
            lore.addAll(messages.renderLines(MessageKey.GUI_INFO_STORAGE_NONE));
        }
        for (int i = 0; i < Math.min(STORAGE_LINES, entries.size()); i++) {
            Map.Entry<Material, Long> entry = entries.get(i);
            lore.addAll(messages.renderLines(MessageKey.GUI_INFO_STORAGE_LINE,
                    Placeholder.component("item", Component.translatable(entry.getKey())),
                    Placeholder.unparsed("amount", Long.toString(entry.getValue()))));
        }
        if (entries.size() > STORAGE_LINES) {
            lore.addAll(messages.renderLines(MessageKey.GUI_INFO_STORAGE_MORE,
                    Placeholder.unparsed("count", Integer.toString(entries.size() - STORAGE_LINES))));
        }
        return Icons.icon(Material.CHEST, messages.render(MessageKey.GUI_INFO_STORAGE_NAME), lore);
    }

    private Component buildingName(Messages messages, String blueprintId) {
        return culture.building(blueprintId).map(BuildingBlueprint::displayName).map(name -> messages.deserialize(name))
                .orElse(Component.text(blueprintId));
    }

    /**
     * @param messages messages
     * @param percent  0 to 100
     * @return a 10-cell bar
     */
    static Component progressBar(Messages messages, int percent) {
        int filled = Math.max(0, Math.min(10, (percent + 5) / 10));
        String full = messages.raw(MessageKey.GUI_PROGRESS_BAR_FILLED);
        String empty = messages.raw(MessageKey.GUI_PROGRESS_BAR_EMPTY);
        return messages.deserialize(full.repeat(filled) + empty.repeat(10 - filled));
    }
}
