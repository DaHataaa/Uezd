package uezd.core.params;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import uezd.core.Params;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Loads Params from defaults + optional JSON file + CLI overrides (dot paths, e.g. "utility.wEat=2.0").
 * Unknown keys are rejected: a typo in a parameter name must fail loudly, not silently do nothing.
 * Old parameter names (from before the regrouping into kinds / market / fiscal) are still accepted as aliases.
 */
public final class ParamLoader {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** Former parameter paths → their current place. Keeps old --set / --sweep / JSON files working. */
    private static final Map<String, String> LEGACY = Map.ofEntries(
            // public institutions → one row per kind
            entry("economy.wageFarmPerHour", "kinds.farm.wagePerHour"),
            entry("economy.farmSlotsPerFarm", "kinds.farm.slots"),
            entry("economy.farmSkillFactorBase", "kinds.farm.skillBase"),
            entry("economy.farmSkillFactorSlope", "kinds.farm.skillSlope"),
            entry("economy.farmYieldPerWorkerHour", "kinds.farm.yieldPerWorkerHour"),
            entry("economy.farmSpoilagePerDay", "kinds.farm.spoilagePerDay"),
            entry("economy.farmCount", "kinds.farm.initialCount"),
            entry("economy.farmInitialCash", "kinds.farm.initialCash"),
            entry("sim.farmOpenHour", "kinds.farm.openHour"),
            entry("sim.farmCloseHour", "kinds.farm.closeHour"),
            entry("economy.shopCount", "kinds.shop.initialCount"),
            entry("economy.shopCashierSlots", "kinds.shop.slots"),
            entry("economy.wageShopPerHour", "kinds.shop.wagePerHour"),
            entry("economy.serviceSkillBase", "kinds.shop.skillBase"),
            entry("economy.serviceSkillSlope", "kinds.shop.skillSlope"),
            entry("economy.serviceMinutesPerCustomer", "kinds.shop.serviceMinutes"),
            entry("economy.shopInitialCash", "kinds.shop.initialCash"),
            entry("economy.initialShopStock", "kinds.shop.initialStock"),
            entry("sim.shopOpenHour", "kinds.shop.openHour"),
            entry("sim.shopCloseHour", "kinds.shop.closeHour"),
            entry("construction.shopWorkHours", "kinds.shop.workHours"),
            entry("economy.schoolCount", "kinds.school.initialCount"),
            entry("economy.schoolSlots", "kinds.school.slots"),
            entry("economy.wageTeacherPerHour", "kinds.school.wagePerHour"),
            entry("economy.schoolOpenHour", "kinds.school.openHour"),
            entry("economy.schoolCloseHour", "kinds.school.closeHour"),
            entry("construction.schoolWorkHours", "kinds.school.workHours"),
            entry("economy.townHallCount", "kinds.hall.initialCount"),
            entry("economy.clerkSlots", "kinds.hall.slots"),
            entry("economy.wageClerkPerHour", "kinds.hall.wagePerHour"),
            entry("economy.adminOpenHour", "kinds.hall.openHour"),
            entry("economy.adminCloseHour", "kinds.hall.closeHour"),
            entry("economy.hospitalCount", "kinds.hospital.initialCount"),
            entry("economy.healerSlots", "kinds.hospital.slots"),
            entry("economy.wageHealerPerHour", "kinds.hospital.wagePerHour"),
            entry("economy.hospitalOpenHour", "kinds.hospital.openHour"),
            entry("economy.hospitalCloseHour", "kinds.hospital.closeHour"),
            entry("economy.treatmentFee", "kinds.hospital.fee"),
            entry("economy.treatmentTicks", "kinds.hospital.serviceTicks"),
            entry("economy.healRestore", "kinds.hospital.restore"),
            entry("construction.hospitalWorkHours", "kinds.hospital.workHours"),
            entry("construction.wagePerHour", "kinds.builders.wagePerHour"),
            entry("construction.builderSlots", "kinds.builders.slots"),
            entry("construction.openHour", "kinds.builders.openHour"),
            entry("construction.closeHour", "kinds.builders.closeHour"),
            entry("construction.skillSpeedBase", "kinds.builders.skillBase"),
            entry("construction.skillSpeedSlope", "kinds.builders.skillSlope"),
            entry("construction.houseCost", "kinds.house.cost"),
            entry("construction.houseWorkHours", "kinds.house.workHours"),
            entry("construction.maxSites", "kinds.house.maxSites"),
            entry("construction.lampWorkHours", "kinds.lamp.workHours"),
            entry("construction.treeWorkHours", "kinds.tree.workHours"),
            // market
            entry("economy.foodPriceStart", "market.foodPriceStart"),
            entry("economy.foodPriceMin", "market.foodPriceMin"),
            entry("economy.foodPriceMax", "market.foodPriceMax"),
            entry("economy.wholesalePrice", "market.wholesalePrice"),
            entry("economy.restockHigh", "market.restockHigh"),
            entry("economy.priceAdjustIntervalTicks", "market.priceAdjustIntervalTicks"),
            entry("economy.priceTargetDaysOfStock", "market.priceTargetDaysOfStock"),
            entry("economy.priceAdjustRate", "market.priceAdjustRate"),
            entry("economy.queuePatienceTicks", "market.queuePatienceTicks"),
            entry("economy.skillGainPerHour", "market.skillGainPerHour"),
            entry("economy.vacancyWageGrowth", "market.vacancyWageGrowth"),
            entry("economy.vacancyWageCapMultiplier", "market.vacancyWageCapMultiplier"),
            // fiscal
            entry("economy.taxRate", "fiscal.taxRate"),
            entry("economy.treasuryInitial", "fiscal.treasuryInitial"),
            entry("economy.childAllowancePerDay", "fiscal.childAllowancePerDay"),
            entry("economy.housingTaxPerDay", "fiscal.housingTaxPerDay"),
            entry("economy.evictionArrears", "fiscal.evictionArrears"),
            entry("economy.homelessDeposit", "fiscal.homelessDeposit"),
            // population and nature
            entry("economy.initialHouseholdMoney", "population.initialMoney"),
            entry("economy.initialHouseholdMoneySd", "population.initialMoneySd"),
            entry("economy.initialHouseholdFood", "population.initialFood"),
            entry("economy.harvestShockSd", "nature.harvestShockSd"),
            entry("economy.seasonalAmplitude", "nature.seasonAmplitude"),
            entry("economy.seasonPeakDay", "nature.seasonPeakDay")
    );

    private ParamLoader() {
    }

    public static Params load(Path jsonFile, List<String> overrides) {
        Params base = new Params();
        JsonObject root = GSON.toJsonTree(base).getAsJsonObject();
        if (jsonFile != null) {
            applyPatch(root, readFile(jsonFile), "");
        }
        if (overrides != null) {
            for (String kv : overrides) {
                int eq = kv.indexOf('=');
                if (eq <= 0) throw new IllegalArgumentException("Expected key=value, got: " + kv);
                set(root, canonical(kv.substring(0, eq).trim()), kv.substring(eq + 1).trim());
            }
        }
        return GSON.fromJson(root, Params.class);
    }

    public static JsonObject toJson(Params params) {
        return GSON.toJsonTree(params).getAsJsonObject();
    }

    public static String dump(Params params) {
        return GSON.toJson(params);
    }

    public static void dumpTo(Params params, Path file) throws IOException {
        if (file.getParent() != null) Files.createDirectories(file.getParent());
        Files.writeString(file, dump(params) + "\n", StandardCharsets.UTF_8);
    }

    public static JsonObject readFile(Path file) {
        try {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            // tolerate BOM
            if (!text.isEmpty() && text.charAt(0) == '\uFEFF') text = text.substring(1);
            JsonElement el = JsonParser.parseString(text);
            if (!el.isJsonObject()) throw new IllegalArgumentException("Parameters JSON must be an object: " + file);
            return el.getAsJsonObject();
        } catch (IOException e) {
            throw new IllegalArgumentException("Cannot read parameters file: " + file, e);
        }
    }

    /** Sets a dotted path (e.g. "market.foodPriceStart") inside the root object. Path must already exist. */
    public static void set(JsonObject root, String dottedKey, String rawValue) {
        String[] parts = dottedKey.split("\\.");
        JsonObject cur = root;
        for (int i = 0; i < parts.length - 1; i++) {
            JsonElement next = cur.get(parts[i]);
            if (next == null || !next.isJsonObject()) {
                throw new IllegalArgumentException("Unknown parameter group: " + join(parts, i + 1));
            }
            cur = next.getAsJsonObject();
        }
        String leaf = parts[parts.length - 1];
        JsonElement existing = cur.get(leaf);
        if (existing == null) {
            throw new IllegalArgumentException("Unknown parameter: " + dottedKey);
        }
        if (!existing.isJsonPrimitive()) {
            throw new IllegalArgumentException("Parameter " + dottedKey + " is a list/array; override it in a JSON file (--params)");
        }
        JsonPrimitive oldValue = existing.getAsJsonPrimitive();
        cur.add(leaf, parseValue(dottedKey, rawValue, oldValue));
    }

    /** Former parameter names are translated to their current paths; unknown names pass through untouched. */
    public static String canonical(String dottedKey) {
        return LEGACY.getOrDefault(dottedKey, dottedKey);
    }

    private static Map.Entry<String, String> entry(String from, String to) {
        return Map.entry(from, to);
    }

    private static JsonPrimitive parseValue(String key, String raw, JsonPrimitive oldValue) {
        if (oldValue.isBoolean()) {
            if (raw.equalsIgnoreCase("true") || raw.equalsIgnoreCase("false")) {
                return new JsonPrimitive(Boolean.parseBoolean(raw));
            }
            throw new IllegalArgumentException("Parameter " + key + " expects boolean, got: " + raw);
        }
        if (oldValue.isNumber()) {
            try {
                if (oldValue.getAsString().contains(".") || raw.contains(".") || raw.contains("e") || raw.contains("E")) {
                    return new JsonPrimitive(Double.parseDouble(raw));
                }
                return new JsonPrimitive(Long.parseLong(raw));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Parameter " + key + " expects a number, got: " + raw);
            }
        }
        return new JsonPrimitive(raw);
    }

    /** Applies a JSON patch (old names allowed) leaf by leaf onto the root parameter tree. */
    private static void applyPatch(JsonObject root, JsonObject patch, String prefix) {
        for (Map.Entry<String, JsonElement> e : patch.entrySet()) {
            String key = canonical(prefix.isEmpty() ? e.getKey() : prefix + "." + e.getKey());
            if (e.getValue().isJsonObject()) {
                applyPatch(root, e.getValue().getAsJsonObject(), key);
            } else {
                addLeaf(root, key, e.getValue());
            }
        }
    }

    private static void addLeaf(JsonObject root, String dottedKey, JsonElement value) {
        String[] parts = dottedKey.split("\\.");
        JsonObject cur = root;
        for (int i = 0; i < parts.length - 1; i++) {
            JsonElement next = cur.get(parts[i]);
            if (next == null || !next.isJsonObject()) {
                throw new IllegalArgumentException("Unknown parameter group in file: " + join(parts, i + 1));
            }
            cur = next.getAsJsonObject();
        }
        String leaf = parts[parts.length - 1];
        JsonElement existing = cur.get(leaf);
        if (existing == null) throw new IllegalArgumentException("Unknown parameter in file: " + dottedKey);
        if (existing.isJsonObject()) throw new IllegalArgumentException("Parameter is not a group: " + dottedKey);
        if (value instanceof JsonArray || existing instanceof JsonArray) {
            cur.add(leaf, value.deepCopy());
        } else if (existing.isJsonPrimitive() && value.isJsonPrimitive()) {
            cur.add(leaf, value.deepCopy());
        } else {
            throw new IllegalArgumentException("Unsupported value for parameter in file: " + dottedKey);
        }
    }

    private static String join(String[] parts, int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (i > 0) sb.append('.');
            sb.append(parts[i]);
        }
        return sb.toString();
    }
}
