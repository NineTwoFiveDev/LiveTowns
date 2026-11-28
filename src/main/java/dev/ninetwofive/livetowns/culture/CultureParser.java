package dev.ninetwofive.livetowns.culture;

import dev.dejvokep.boostedyaml.block.implementation.Section;
import dev.ninetwofive.livetowns.domain.ResourceStack;
import dev.ninetwofive.livetowns.domain.culture.BlueprintBlock;
import dev.ninetwofive.livetowns.domain.culture.BuildingBlueprint;
import dev.ninetwofive.livetowns.domain.culture.BuildingCategory;
import dev.ninetwofive.livetowns.domain.culture.Culture;
import dev.ninetwofive.livetowns.domain.culture.CurrencySpec;
import dev.ninetwofive.livetowns.domain.culture.SettlementRules;
import dev.ninetwofive.livetowns.domain.culture.TradeOffer;
import dev.ninetwofive.livetowns.domain.culture.VillagerRole;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.bukkit.Material;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Turns one culture YAML document into a {@link Culture}.
 *
 * <p>Invalid entries (an unknown material, a malformed blueprint) are skipped and reported, so one
 * typo does not take the whole culture down. Problems that make the culture unusable (missing town
 * hall, broken references) fail the culture with a {@link CultureParseException}.</p>
 *
 * <h2>Blueprint format</h2>
 * <pre>{@code
 * palette:            # one character -> block data
 *   C: "minecraft:cobblestone"
 *   _: "minecraft:air"  # explicit air clears the space
 * layers:             # bottom to top; each layer is a list of rows along Z, characters along X
 *   - ["CCC", "C_C", "CCC"]
 * }</pre>
 * <p>Space and {@code .} mean "leave the existing block". Blocks are ordered for construction:
 * layer by layer from the bottom, clearing before solid blocks before attachments (torches, doors,
 * lanterns) so attachments always have support.</p>
 */
public final class CultureParser {

    private static final Pattern ID = Pattern.compile("[a-z0-9_]{1,48}");

    /** Block id fragments of blocks that need a supporting neighbour and are placed last per layer. */
    private static final List<String> ATTACHMENT_HINTS = List.of("torch", "door", "ladder", "sign", "lantern",
            "button", "lever", "carpet", "banner", "bed", "pressure_plate", "rail", "flower_pot", "vine",
            "chain", "bell", "candle", "skull", "head");

    private final BlockDataResolver resolver;

    /**
     * @param resolver block data validator
     */
    public CultureParser(@NotNull BlockDataResolver resolver) {
        this.resolver = Objects.requireNonNull(resolver, "resolver");
    }

    /**
     * Thrown when a culture cannot be used at all.
     */
    public static final class CultureParseException extends Exception {

        private static final long serialVersionUID = 1L;

        /**
         * @param message description
         */
        public CultureParseException(String message) {
            super(message);
        }
    }

    /**
     * Parses a culture.
     *
     * @param root     the document root
     * @param fallbackId id to use if the document has no {@code id} key (usually the file name)
     * @param problems receives non-fatal problems
     * @return the culture
     * @throws CultureParseException if the culture is unusable
     */
    public @NotNull Culture parse(@NotNull Section root, @NotNull String fallbackId, @NotNull List<String> problems)
            throws CultureParseException {
        String id = root.getString("id", fallbackId).trim().toLowerCase(Locale.ROOT);
        if (!ID.matcher(id).matches()) {
            throw new CultureParseException("culture id '" + id + "' may only contain a-z, 0-9 and '_'");
        }
        String displayName = root.getString("name", id);
        String description = root.getString("description", "");
        CurrencySpec currency = parseCurrency(root.getSection("currency", null), problems);

        List<String> names = new ArrayList<>();
        for (Object value : root.getList("village-names", List.of())) {
            if (value != null && !value.toString().isBlank() && value.toString().strip().length() <= 32) {
                names.add(value.toString().strip());
            } else {
                problems.add("village-names: skipping invalid name '" + value + "' (1-32 characters)");
            }
        }

        List<VillagerRole> roles = new ArrayList<>();
        Section rolesSection = root.getSection("roles", null);
        if (rolesSection != null) {
            for (Object key : rolesSection.getKeys()) {
                String roleId = key.toString();
                try {
                    roles.add(parseRole(roleId, rolesSection.getSection(roleId), problems));
                } catch (IllegalArgumentException | NullPointerException exception) {
                    problems.add("roles." + roleId + ": " + message(exception) + "; skipping role");
                }
            }
        }
        Set<String> roleIds = new LinkedHashSet<>();
        roles.forEach(role -> roleIds.add(role.id()));

        List<BuildingBlueprint> buildings = new ArrayList<>();
        Section buildingsSection = root.getSection("buildings", null);
        if (buildingsSection == null) {
            throw new CultureParseException("no 'buildings' section");
        }
        for (Object key : buildingsSection.getKeys()) {
            String buildingId = key.toString();
            try {
                buildings.add(parseBuilding(buildingId, buildingsSection.getSection(buildingId), roleIds, problems));
            } catch (IllegalArgumentException | NullPointerException exception) {
                problems.add("buildings." + buildingId + ": " + message(exception) + "; skipping building");
            }
        }

        List<TradeOffer> trades = new ArrayList<>();
        Section tradesSection = root.getSection("trades", null);
        if (tradesSection != null) {
            for (Object key : tradesSection.getKeys()) {
                String tradeId = key.toString();
                try {
                    TradeOffer offer = parseTrade(tradeId, tradesSection.getSection(tradeId));
                    if (offer.role() != null && !roleIds.contains(offer.role())) {
                        problems.add("trades." + tradeId + ": unknown role '" + offer.role() + "'; skipping trade");
                        continue;
                    }
                    trades.add(offer);
                } catch (IllegalArgumentException | NullPointerException exception) {
                    problems.add("trades." + tradeId + ": " + message(exception) + "; skipping trade");
                }
            }
        }

        SettlementRules settlement = parseSettlement(root, roleIds, problems);
        try {
            return new Culture(id, displayName, description, currency, names, buildings, roles, trades,
                    root.getString("town-hall", "town_hall"), stringList(root.getList("starting-buildings",
                            List.of())), settlement);
        } catch (IllegalArgumentException exception) {
            throw new CultureParseException(exception.getMessage());
        }
    }

    // ------------------------------------------------------------------ sections

    private static CurrencySpec parseCurrency(@Nullable Section section, List<String> problems) {
        if (section == null) {
            return new CurrencySpec(CurrencySpec.Type.ECONOMY, Material.EMERALD);
        }
        CurrencySpec.Type type;
        try {
            type = CurrencySpec.Type.valueOf(section.getString("type", "ECONOMY").trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            problems.add("currency.type: expected ECONOMY or ITEM; using ECONOMY");
            type = CurrencySpec.Type.ECONOMY;
        }
        Material item = material(section.getString("item", "EMERALD"));
        if (item == null) {
            problems.add("currency.item: unknown material; using EMERALD");
            item = Material.EMERALD;
        }
        return new CurrencySpec(type, item);
    }

    private static SettlementRules parseSettlement(Section root, Set<String> roleIds, List<String> problems) {
        List<String> villagerNames = new ArrayList<>();
        for (String name : stringList(root.getList("villager-names", List.of()))) {
            if (name.length() <= 24) {
                villagerNames.add(name);
            } else {
                problems.add("villager-names: '" + name + "' is longer than 24 characters; ignoring");
            }
        }
        Map<String, Integer> villagers = new LinkedHashMap<>();
        Section startingVillagers = root.getSection("starting-villagers", null);
        if (startingVillagers != null) {
            for (Object key : startingVillagers.getKeys()) {
                String role = key.toString();
                int count = startingVillagers.getInt(role, 0);
                if (!roleIds.contains(role)) {
                    problems.add("starting-villagers." + role + ": unknown role; ignoring");
                } else if (count < 1) {
                    problems.add("starting-villagers." + role + ": must be at least 1; ignoring");
                } else {
                    villagers.put(role, count);
                }
            }
        }
        Section growth = root.getSection("growth", null);
        long minutes = growth == null ? 10 : growth.getLong("interval-minutes", 10L);
        if (minutes < 1) {
            problems.add("growth.interval-minutes: must be at least 1; using 10");
            minutes = 10;
        }
        return new SettlementRules(
                villagerNames,
                resources(root.getSection("starting-resources", null), "starting-resources", problems),
                villagers,
                Duration.ofMinutes(minutes),
                resources(growth == null ? null : growth.getSection("food", null), "growth.food", problems));
    }

    private static VillagerRole parseRole(String roleId, Section section, List<String> problems) {
        requireId(roleId);
        Objects.requireNonNull(section, "expected a section");
        String workplaceText = section.getString("workplace", null);
        BuildingCategory workplace = workplaceText == null || workplaceText.isBlank()
                ? null
                : BuildingCategory.valueOf(workplaceText.trim().toUpperCase(Locale.ROOT));
        Section appearance = section.getSection("appearance", null);
        VillagerRole.Appearance look = appearance == null
                ? new VillagerRole.Appearance("minecraft:none", "minecraft:plains", null)
                : new VillagerRole.Appearance(
                        appearance.getString("profession", "minecraft:none"),
                        appearance.getString("type", "minecraft:plains"),
                        appearance.getString("held-item", null));
        return new VillagerRole(
                roleId,
                section.getString("name", roleId),
                workplace,
                resources(section.getSection("produces", null), "roles." + roleId + ".produces", problems),
                resources(section.getSection("consumes", null), "roles." + roleId + ".consumes", problems),
                section.getInt("cycle-seconds", 120),
                section.getInt("max-per-village", 4),
                look);
    }

    private BuildingBlueprint parseBuilding(String buildingId, Section section, Set<String> roleIds,
                                            List<String> problems) {
        requireId(buildingId);
        Objects.requireNonNull(section, "expected a section");
        String path = "buildings." + buildingId;

        Map<Character, String> palette = new HashMap<>();
        Section paletteSection = Objects.requireNonNull(section.getSection("palette", null), "missing palette");
        for (Object key : paletteSection.getKeys()) {
            String symbol = key.toString();
            if (symbol.length() != 1 || symbol.equals(" ") || symbol.equals(".")) {
                throw new IllegalArgumentException("palette key '" + symbol + "' must be one character other than"
                        + " space and '.'");
            }
            String data = normaliseBlockData(Objects.requireNonNull(paletteSection.getString(symbol, null),
                    "palette entry '" + symbol + "' is empty"));
            if (!resolver.isValid(data)) {
                throw new IllegalArgumentException("palette entry '" + symbol + "' has invalid block data '" + data + "'");
            }
            palette.put(symbol.charAt(0), data);
        }

        List<?> layers = section.getList("layers", null);
        if (layers == null || layers.isEmpty()) {
            throw new IllegalArgumentException("missing layers");
        }
        int sizeY = layers.size();
        int sizeX = 0;
        int sizeZ = 0;
        List<List<BlueprintBlock>> perLayer = new ArrayList<>(sizeY);
        for (int y = 0; y < sizeY; y++) {
            if (!(layers.get(y) instanceof List<?> rows)) {
                throw new IllegalArgumentException("layer " + y + " must be a list of rows");
            }
            sizeZ = Math.max(sizeZ, rows.size());
            List<BlueprintBlock> layerBlocks = new ArrayList<>();
            for (int z = 0; z < rows.size(); z++) {
                String row = String.valueOf(rows.get(z));
                sizeX = Math.max(sizeX, row.length());
                for (int x = 0; x < row.length(); x++) {
                    char symbol = row.charAt(x);
                    if (symbol == ' ' || symbol == '.') {
                        continue;
                    }
                    String data = palette.get(symbol);
                    if (data == null) {
                        throw new IllegalArgumentException("layer " + y + " row " + z + " uses undefined symbol '"
                                + symbol + "'");
                    }
                    layerBlocks.add(new BlueprintBlock(x, y, z, data));
                }
            }
            layerBlocks.sort(Comparator.comparingInt(CultureParser::buildPriority));
            perLayer.add(layerBlocks);
        }
        List<BlueprintBlock> blocks = new ArrayList<>();
        perLayer.forEach(blocks::addAll);

        List<ResourceStack> cost;
        Section costSection = section.getSection("cost", null);
        if (costSection != null) {
            cost = resources(costSection, path + ".cost", problems);
        } else {
            cost = deriveCost(blocks);
        }

        List<String> roles = stringList(section.getList("roles", List.of()));
        for (String role : roles) {
            if (!roleIds.contains(role)) {
                throw new IllegalArgumentException("hosts unknown role '" + role + "'");
            }
        }
        return new BuildingBlueprint(
                buildingId,
                section.getString("name", buildingId),
                BuildingCategory.valueOf(section.getString("category", "HOUSE").trim().toUpperCase(Locale.ROOT)),
                section.getInt("tier", 1),
                blankToNull(section.getString("upgrades-from", null)),
                new LinkedHashSet<>(stringList(section.getList("requires", List.of()))),
                Math.max(0, section.getInt("min-population", 0)),
                Math.max(0, section.getInt("housing", 0)),
                Math.max(0, section.getInt("storage", 0)),
                roles,
                section.getInt("max-per-village", 1),
                sizeX,
                sizeY,
                sizeZ,
                blocks,
                cost);
    }

    private static TradeOffer parseTrade(String tradeId, Section section) {
        requireId(tradeId);
        Objects.requireNonNull(section, "expected a section");
        Material item = material(section.getString("item", ""));
        if (item == null) {
            throw new IllegalArgumentException("unknown item '" + section.getString("item", "") + "'");
        }
        return new TradeOffer(
                tradeId,
                TradeOffer.Direction.valueOf(section.getString("direction", "SELL").trim().toUpperCase(Locale.ROOT)),
                new ResourceStack(item, section.getInt("amount", 1)),
                section.getDouble("price", 0.0D),
                section.getInt("stock", 16),
                upperOrNull(section.getString("min-tier", null)),
                blankToNull(section.getString("role", null)));
    }

    // ------------------------------------------------------------------ helpers

    private List<ResourceStack> deriveCost(List<BlueprintBlock> blocks) {
        EnumMap<Material, Integer> counts = new EnumMap<>(Material.class);
        for (BlueprintBlock block : blocks) {
            if (block.isAir()) {
                continue;
            }
            Optional<Material> item = resolver.costItem(block.blockData());
            item.ifPresent(material -> counts.merge(material, 1, Integer::sum));
        }
        List<ResourceStack> cost = new ArrayList<>(counts.size());
        counts.forEach((material, amount) -> cost.add(new ResourceStack(material, amount)));
        return cost;
    }

    private static List<ResourceStack> resources(@Nullable Section section, String path, List<String> problems) {
        if (section == null) {
            return List.of();
        }
        List<ResourceStack> result = new ArrayList<>();
        for (Object key : section.getKeys()) {
            Material material = material(key.toString());
            int amount = section.getInt(key.toString(), 0);
            if (material == null) {
                problems.add(path + "." + key + ": unknown material; ignoring");
            } else if (amount < 1) {
                problems.add(path + "." + key + ": amount must be at least 1; ignoring");
            } else {
                result.add(new ResourceStack(material, amount));
            }
        }
        return result;
    }

    private static int buildPriority(BlueprintBlock block) {
        if (block.isAir()) {
            return 0;
        }
        String id = block.blockData();
        int bracket = id.indexOf('[');
        String name = bracket >= 0 ? id.substring(0, bracket) : id;
        for (String hint : ATTACHMENT_HINTS) {
            if (name.contains(hint)) {
                return 2;
            }
        }
        return 1;
    }

    private static @Nullable Material material(@Nullable String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        Material material = Material.matchMaterial(name.trim());
        return material == null || material.isLegacy() ? null : material;
    }

    private static String normaliseBlockData(String data) {
        String trimmed = data.trim().toLowerCase(Locale.ROOT);
        return trimmed.contains(":") ? trimmed : "minecraft:" + trimmed;
    }

    private static void requireId(String id) {
        if (!ID.matcher(id).matches()) {
            throw new IllegalArgumentException("id '" + id + "' may only contain a-z, 0-9 and '_'");
        }
    }

    private static List<String> stringList(List<?> values) {
        List<String> result = new ArrayList<>(values.size());
        for (Object value : values) {
            if (value != null && !value.toString().isBlank()) {
                result.add(value.toString().trim());
            }
        }
        return result;
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static @Nullable String upperOrNull(@Nullable String value) {
        String trimmed = blankToNull(value);
        return trimmed == null ? null : trimmed.toUpperCase(Locale.ROOT);
    }

    private static String message(RuntimeException exception) {
        return exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
    }
}
