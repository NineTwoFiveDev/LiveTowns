package dev.ninetwofive.livetowns.domain.culture;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import org.jetbrains.annotations.NotNull;

/**
 * Immutable, data-driven definition of a civilisation: its buildings, professions, trades and
 * village names. Loaded from {@code plugins/LiveTowns/cultures/<id>.yml}.
 */
public final class Culture {

    private final String id;
    private final String displayName;
    private final String description;
    private final CurrencySpec currency;
    private final List<String> villageNames;
    private final Map<String, BuildingBlueprint> buildings;
    private final Map<String, VillagerRole> roles;
    private final Map<String, TradeOffer> trades;
    private final String townHallId;
    private final List<String> startingBuildings;
    private final SettlementRules settlement;

    /**
     * @param id                culture id (lower-case)
     * @param displayName       MiniMessage display name
     * @param description       MiniMessage description
     * @param currency          trade currency
     * @param villageNames      pool of names for new villages; never empty
     * @param buildings         blueprints in declaration order
     * @param roles             villager roles in declaration order
     * @param trades            trade offers in declaration order
     * @param townHallId        id of the tier-1 town hall blueprint
     * @param startingBuildings blueprint ids queued when a village is founded, after the town hall
     * @param settlement        starting resources, villagers and growth rules
     * @throws IllegalArgumentException if the definition is internally inconsistent
     */
    public Culture(@NotNull String id, @NotNull String displayName, @NotNull String description,
                   @NotNull CurrencySpec currency, @NotNull List<String> villageNames,
                   @NotNull Collection<BuildingBlueprint> buildings, @NotNull Collection<VillagerRole> roles,
                   @NotNull Collection<TradeOffer> trades, @NotNull String townHallId,
                   @NotNull List<String> startingBuildings, @NotNull SettlementRules settlement) {
        this.id = Objects.requireNonNull(id, "id");
        this.displayName = Objects.requireNonNull(displayName, "displayName");
        this.description = Objects.requireNonNull(description, "description");
        this.currency = Objects.requireNonNull(currency, "currency");
        this.villageNames = List.copyOf(villageNames);
        this.buildings = index(buildings, BuildingBlueprint::id, "building");
        this.roles = index(roles, VillagerRole::id, "role");
        this.trades = index(trades, TradeOffer::id, "trade");
        this.townHallId = Objects.requireNonNull(townHallId, "townHallId");
        this.startingBuildings = List.copyOf(startingBuildings);
        this.settlement = Objects.requireNonNull(settlement, "settlement");
        validate();
    }

    private void validate() {
        if (villageNames.isEmpty()) {
            throw new IllegalArgumentException("culture '" + id + "' needs at least one village name");
        }
        BuildingBlueprint townHall = buildings.get(townHallId);
        if (townHall == null) {
            throw new IllegalArgumentException("town hall blueprint '" + townHallId + "' is not defined");
        }
        if (townHall.category() != BuildingCategory.TOWN_HALL) {
            throw new IllegalArgumentException("town hall blueprint '" + townHallId + "' must have category TOWN_HALL");
        }
        for (String starting : startingBuildings) {
            if (!buildings.containsKey(starting)) {
                throw new IllegalArgumentException("starting building '" + starting + "' is not defined");
            }
        }
        for (BuildingBlueprint blueprint : buildings.values()) {
            if (blueprint.upgradesFrom() != null && !buildings.containsKey(blueprint.upgradesFrom())) {
                throw new IllegalArgumentException("building '" + blueprint.id() + "' upgrades from unknown '"
                        + blueprint.upgradesFrom() + "'");
            }
            for (String required : blueprint.requiredBuildings()) {
                if (!buildings.containsKey(required)) {
                    throw new IllegalArgumentException("building '" + blueprint.id() + "' requires unknown '"
                            + required + "'");
                }
            }
            for (String role : blueprint.roles()) {
                if (!roles.containsKey(role)) {
                    throw new IllegalArgumentException("building '" + blueprint.id() + "' hosts unknown role '"
                            + role + "'");
                }
            }
        }
        for (TradeOffer trade : trades.values()) {
            if (trade.role() != null && !roles.containsKey(trade.role())) {
                throw new IllegalArgumentException("trade '" + trade.id() + "' references unknown role '"
                        + trade.role() + "'");
            }
        }
        for (String role : settlement.startingVillagers().keySet()) {
            if (!roles.containsKey(role)) {
                throw new IllegalArgumentException("starting villager role '" + role + "' is not defined");
            }
        }
        detectUpgradeCycles();
    }

    private void detectUpgradeCycles() {
        for (BuildingBlueprint start : buildings.values()) {
            BuildingBlueprint current = start;
            int steps = 0;
            while (current.upgradesFrom() != null) {
                current = buildings.get(current.upgradesFrom());
                if (++steps > buildings.size()) {
                    throw new IllegalArgumentException("upgrade chain of '" + start.id() + "' contains a cycle");
                }
            }
        }
    }

    private static <T> Map<String, T> index(Collection<T> values, Function<T, String> key,
                                            String kind) {
        Map<String, T> result = new LinkedHashMap<>();
        for (T value : values) {
            String id = key.apply(value);
            if (result.putIfAbsent(id, value) != null) {
                throw new IllegalArgumentException("duplicate " + kind + " id '" + id + "'");
            }
        }
        return Collections.unmodifiableMap(result);
    }

    /** @return culture id */
    public @NotNull String id() {
        return id;
    }

    /** @return MiniMessage display name */
    public @NotNull String displayName() {
        return displayName;
    }

    /** @return MiniMessage description */
    public @NotNull String description() {
        return description;
    }

    /** @return trade currency */
    public @NotNull CurrencySpec currency() {
        return currency;
    }

    /** @return pool of village names */
    public @NotNull List<String> villageNames() {
        return villageNames;
    }

    /** @return blueprints by id, in declaration order */
    public @NotNull Map<String, BuildingBlueprint> buildings() {
        return buildings;
    }

    /** @return roles by id, in declaration order */
    public @NotNull Map<String, VillagerRole> roles() {
        return roles;
    }

    /** @return trade offers by id, in declaration order */
    public @NotNull Map<String, TradeOffer> trades() {
        return trades;
    }

    /** @return the tier-1 town hall blueprint */
    public @NotNull BuildingBlueprint townHall() {
        return buildings.get(townHallId);
    }

    /** @return blueprint ids queued after the town hall when a village is founded */
    public @NotNull List<String> startingBuildings() {
        return startingBuildings;
    }

    /** @return starting resources, villagers and growth rules */
    public @NotNull SettlementRules settlement() {
        return settlement;
    }

    /**
     * @param blueprintId a blueprint id
     * @return the blueprint, if defined
     */
    public @NotNull Optional<BuildingBlueprint> building(@NotNull String blueprintId) {
        return Optional.ofNullable(buildings.get(blueprintId));
    }

    /**
     * @param roleId a role id
     * @return the role, if defined
     */
    public @NotNull Optional<VillagerRole> role(@NotNull String roleId) {
        return Optional.ofNullable(roles.get(roleId));
    }

    /**
     * @param blueprintId a blueprint id
     * @return blueprints that directly upgrade {@code blueprintId}
     */
    public @NotNull List<BuildingBlueprint> upgradesOf(@NotNull String blueprintId) {
        List<BuildingBlueprint> result = new ArrayList<>();
        for (BuildingBlueprint blueprint : buildings.values()) {
            if (blueprintId.equals(blueprint.upgradesFrom())) {
                result.add(blueprint);
            }
        }
        return result;
    }

    @Override
    public String toString() {
        return "Culture[" + id + ", buildings=" + buildings.size() + ", roles=" + roles.size()
                + ", trades=" + trades.size() + ']';
    }
}
