package com.jinweixuyang.tamper;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Generic override registry supporting conditional overrides for derived items.
 *
 * Override tiers (highest to lowest priority):
 * 1. NBT conditional    → itemId + nbtKey=nbtValue
 * 2. Damage conditional → itemId + damageValue
 * 3. Sub-model override → itemId + subModelPath (from Model Overrides)
 * 4. Base override      → itemId only
 */
public class TamperOverrideRegistry {
    private static final Logger LOGGER = LoggerFactory.getLogger(TamperOverrideRegistry.class);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static TamperOverrideRegistry INSTANCE;

    public static class OverrideEntry {
        public final ResourceLocation baseItemId;
        public final ResourceLocation baseTextureLoc;
        public final String conditionType;
        public final String conditionValue;
        public final ResourceLocation overrideTexture;
        public long timestamp;

        public OverrideEntry(ResourceLocation baseItemId, ResourceLocation baseTextureLoc,
                             String conditionType, String conditionValue,
                             ResourceLocation overrideTexture) {
            this.baseItemId = baseItemId;
            this.baseTextureLoc = baseTextureLoc;
            this.conditionType = conditionType;
            this.conditionValue = conditionValue;
            this.overrideTexture = overrideTexture;
            this.timestamp = System.currentTimeMillis();
        }

        public boolean isNbtCondition() {
            return "nbt".equals(conditionType);
        }

        public boolean isDamageCondition() {
            return "damage".equals(conditionType);
        }

        public boolean isSubModelOverride() {
            return "submodel".equals(conditionType);
        }

        public boolean isBaseOverride() {
            return "none".equals(conditionType);
        }
    }

    // Storage: itemId -> conditionType -> conditionValue -> OverrideEntry
    private final Map<ResourceLocation, Map<String, Map<String, OverrideEntry>>> overrides = new ConcurrentHashMap<>();
    // Secondary index: textureLoc -> conditionType -> conditionValue -> OverrideEntry
    // Used when derived items share the same texture but have different item IDs
    private final Map<ResourceLocation, Map<String, Map<String, OverrideEntry>>> textureOverrides = new ConcurrentHashMap<>();
    private Path dataFile;
    private boolean loaded = false;

    public static synchronized TamperOverrideRegistry getInstance() {
        if (INSTANCE == null) INSTANCE = new TamperOverrideRegistry();
        return INSTANCE;
    }

    private void ensureLoaded() {
        if (loaded) return;
        dataFile = TamperPackManager.getInstance().getPackDir().resolve("tamper_overrides.json");
        loadFromDisk();
        loaded = true;
    }

    // ==================== Registration ====================

    public void register(OverrideEntry entry) {
        ensureLoaded();
        overrides.computeIfAbsent(entry.baseItemId, k -> new HashMap<>())
                .computeIfAbsent(entry.conditionType, k -> new HashMap<>())
                .put(entry.conditionValue, entry);
        // Also index by textureLoc for derived items sharing the same texture
        textureOverrides.computeIfAbsent(entry.baseTextureLoc, k -> new HashMap<>())
                .computeIfAbsent(entry.conditionType, k -> new HashMap<>())
                .put(entry.conditionValue, entry);
        saveToDisk();
        LOGGER.info("[Tamper] Registered override: {} / {} [{}={}] -> {}",
                entry.baseItemId, entry.baseTextureLoc, entry.conditionType, entry.conditionValue, entry.overrideTexture);
    }

    public void unregister(ResourceLocation baseItemId, String conditionType, String conditionValue) {
        ensureLoaded();
        var byType = overrides.get(baseItemId);
        OverrideEntry removed = null;
        if (byType != null) {
            var byValue = byType.get(conditionType);
            if (byValue != null) {
                removed = byValue.remove(conditionValue);
                if (byValue.isEmpty()) {
                    byType.remove(conditionType);
                    if (byType.isEmpty()) {
                        overrides.remove(baseItemId);
                    }
                }
            }
        }
        if (removed != null) {
            var texByType = textureOverrides.get(removed.baseTextureLoc);
            if (texByType != null) {
                var texByValue = texByType.get(conditionType);
                if (texByValue != null) {
                    texByValue.remove(conditionValue);
                    if (texByValue.isEmpty()) {
                        texByType.remove(conditionType);
                        if (texByType.isEmpty()) {
                            textureOverrides.remove(removed.baseTextureLoc);
                        }
                    }
                }
            }
        }
        saveToDisk();
    }

    public void unregisterAll(ResourceLocation baseItemId) {
        ensureLoaded();
        var removedMap = overrides.remove(baseItemId);
        if (removedMap != null) {
            for (var byType : removedMap.values()) {
                for (var entry : byType.values()) {
                    var texByType = textureOverrides.get(entry.baseTextureLoc);
                    if (texByType != null) {
                        var texByValue = texByType.get(entry.conditionType);
                        if (texByValue != null) {
                            texByValue.remove(entry.conditionValue);
                            if (texByValue.isEmpty()) {
                                texByType.remove(entry.conditionType);
                                if (texByType.isEmpty()) {
                                    textureOverrides.remove(entry.baseTextureLoc);
                                }
                            }
                        }
                    }
                }
            }
        }
        saveToDisk();
    }

    // ==================== Query ====================

    /**
     * Find the best matching override for an ItemStack.
     * Priority: NBT > Damage > Sub-model > Base
     */
    public OverrideEntry findBestMatch(ItemStack stack) {
        ensureLoaded();
        if (stack == null || stack.isEmpty()) return null;

        ResourceLocation itemId = net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (itemId == null) return null;

        return findBestMatch(itemId, stack.getTag(), stack.getDamageValue());
    }

    public OverrideEntry findBestMatch(ResourceLocation itemId, CompoundTag tag, int damage) {
        return findBestMatch(itemId, null, tag, damage);
    }

    public OverrideEntry findBestMatch(ResourceLocation itemId, ResourceLocation textureLoc, CompoundTag tag, int damage) {
        ensureLoaded();

        // Try itemId first
        OverrideEntry result = findInMap(overrides.get(itemId), tag, damage);
        if (result != null) return result;

        // Fallback: try textureLoc for derived items sharing the same texture
        if (textureLoc != null) {
            result = findInMap(textureOverrides.get(textureLoc), tag, damage);
            if (result != null) return result;
        }

        return null;
    }

    private OverrideEntry findInMap(Map<String, Map<String, OverrideEntry>> byType, CompoundTag tag, int damage) {
        if (byType == null) return null;

        // Priority 1: NBT condition
        var nbtMap = byType.get("nbt");
        if (nbtMap != null && tag != null && !tag.isEmpty()) {
            for (var e : nbtMap.entrySet()) {
                if (matchesNbtCondition(tag, e.getKey())) {
                    return e.getValue();
                }
            }
        }

        // Priority 2: Damage condition
        var dmgMap = byType.get("damage");
        if (dmgMap != null) {
            String dmgStr = String.valueOf(damage);
            if (dmgMap.containsKey(dmgStr)) {
                return dmgMap.get(dmgStr);
            }
        }

        // Priority 3: Sub-model override
        var subMap = byType.get("submodel");
        if (subMap != null && subMap.containsKey("_active")) {
            return subMap.get("_active");
        }

        // Priority 4: Base override
        var baseMap = byType.get("none");
        if (baseMap != null && baseMap.containsKey("_base")) {
            return baseMap.get("_base");
        }

        return null;
    }

    public List<OverrideEntry> getAllForItem(ResourceLocation itemId) {
        ensureLoaded();
        List<OverrideEntry> result = new ArrayList<>();
        var byType = overrides.get(itemId);
        if (byType == null) return result;
        for (var byValue : byType.values()) {
            result.addAll(byValue.values());
        }
        return result;
    }

    public Set<ResourceLocation> getAllItemIds() {
        ensureLoaded();
        return new HashSet<>(overrides.keySet());
    }

    public boolean hasOverrides(ResourceLocation itemId) {
        ensureLoaded();
        return overrides.containsKey(itemId);
    }

    // ==================== NBT Helpers ====================

    /**
     * Match NBT condition against actual NBT tag.
     * Supports string, int, byte, short, long NBT types.
     */
    private boolean matchesNbtCondition(CompoundTag tag, String condition) {
        if (condition == null || condition.isEmpty()) return false;
        if (condition.contains("=")) {
            String[] parts = condition.split("=", 2);
            String key = parts[0];
            String expected = parts[1];
            if (!tag.contains(key)) return false;

            byte type = tag.getTagType(key);
            switch (type) {
                case 1: // Byte
                case 2: // Short
                case 3: // Int
                    try {
                        return tag.getInt(key) == Integer.parseInt(expected);
                    } catch (NumberFormatException e) {
                        return expected.equals(String.valueOf(tag.getInt(key)));
                    }
                case 4: // Long
                    try {
                        return tag.getLong(key) == Long.parseLong(expected);
                    } catch (NumberFormatException e) {
                        return expected.equals(String.valueOf(tag.getLong(key)));
                    }
                case 8: // String
                    return expected.equals(tag.getString(key));
                default:
                    // Fallback: convert NBT value to string
                    return expected.equals(String.valueOf(tag.get(key)));
            }
        }
        // Simple key existence check
        return tag.contains(condition);
    }

    /**
     * Extract a distinguishing NBT fingerprint from an ItemStack.
     * Filters out runtime-dynamic tags.
     */
    public static String extractNbtFingerprint(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return "";
        CompoundTag copy = tag.copy();
        copy.remove("RepairCost");
        copy.remove("Damage");
        copy.remove("Unbreakable");
        copy.remove("Enchantments");
        copy.remove("StoredEnchantments");
        copy.remove("HideFlags");
        copy.remove("display");
        if (copy.isEmpty()) return "";
        return copy.toString();
    }

    /**
     * Build a short NBT condition string from the most distinguishing tag.
     * Supports both string and numeric NBT values.
     */
    public static String buildNbtCondition(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return "";

        // Prefer specific known variant keys (string or numeric)
        String[] variantKeys = {"PokeBallID", "pokeballid", "type", "variant", "Variant",
                "Type", "ItemType", "itemType", "mode", "Mode", "style", "Style",
                "color", "Color", "tier", "Tier"};
        for (String key : variantKeys) {
            if (!tag.contains(key)) continue;
            byte typeId = tag.getTagType(key);
            if (typeId == 8) { // String
                return key + "=" + tag.getString(key);
            } else if (typeId == 1 || typeId == 2 || typeId == 3) { // Byte/Short/Int
                return key + "=" + tag.getInt(key);
            } else if (typeId == 4) { // Long
                return key + "=" + tag.getLong(key);
            }
        }

        // Fall back to first non-trivial tag (numeric or string)
        for (String key : tag.getAllKeys()) {
            byte typeId = tag.getTagType(key);
            if (typeId == 8) { // String
                String val = tag.getString(key);
                if (!val.isEmpty() && val.length() < 50) {
                    return key + "=" + val;
                }
            } else if (typeId == 1 || typeId == 2 || typeId == 3) { // Byte/Short/Int
                return key + "=" + tag.getInt(key);
            }
        }
        return "";
    }

    // ==================== Persistence ====================

    private void saveToDisk() {
        try {
            JsonObject root = new JsonObject();
            for (var itemE : overrides.entrySet()) {
                JsonObject itemJ = new JsonObject();
                for (var typeE : itemE.getValue().entrySet()) {
                    JsonObject typeJ = new JsonObject();
                    for (var valE : typeE.getValue().entrySet()) {
                        OverrideEntry oe = valE.getValue();
                        JsonObject eJ = new JsonObject();
                        eJ.addProperty("baseTexture", oe.baseTextureLoc.toString());
                        eJ.addProperty("overrideTexture", oe.overrideTexture.toString());
                        eJ.addProperty("timestamp", oe.timestamp);
                        typeJ.add(valE.getKey(), eJ);
                    }
                    itemJ.add(typeE.getKey(), typeJ);
                }
                root.add(itemE.getKey().toString(), itemJ);
            }
            Files.createDirectories(dataFile.getParent());
            try (Writer w = Files.newBufferedWriter(dataFile, StandardCharsets.UTF_8)) {
                GSON.toJson(root, w);
            }
        } catch (Exception e) {
            LOGGER.error("[Tamper] Failed to save override registry", e);
        }
    }

    private void loadFromDisk() {
        if (!Files.exists(dataFile)) return;
        try (Reader r = Files.newBufferedReader(dataFile, StandardCharsets.UTF_8)) {
            JsonObject root = JsonParser.parseReader(r).getAsJsonObject();
            for (var itemE : root.entrySet()) {
                ResourceLocation itemId = ResourceLocation.tryParse(itemE.getKey());
                if (itemId == null) continue;
                JsonObject itemJ = itemE.getValue().getAsJsonObject();
                for (var typeE : itemJ.entrySet()) {
                    String cType = typeE.getKey();
                    JsonObject typeJ = typeE.getValue().getAsJsonObject();
                    for (var valE : typeJ.entrySet()) {
                        String cVal = valE.getKey();
                        JsonObject eJ = valE.getValue().getAsJsonObject();
                        ResourceLocation baseTex = ResourceLocation.tryParse(
                                eJ.get("baseTexture").getAsString());
                        ResourceLocation ovrTex = ResourceLocation.tryParse(
                                eJ.get("overrideTexture").getAsString());
                        if (baseTex == null || ovrTex == null) continue;
                        OverrideEntry oe = new OverrideEntry(itemId, baseTex, cType, cVal, ovrTex);
                        oe.timestamp = eJ.get("timestamp").getAsLong();
                        overrides.computeIfAbsent(itemId, k -> new HashMap<>())
                                .computeIfAbsent(cType, k -> new HashMap<>())
                                .put(cVal, oe);
                        // Rebuild texture index
                        textureOverrides.computeIfAbsent(baseTex, k -> new HashMap<>())
                                .computeIfAbsent(cType, k -> new HashMap<>())
                                .put(cVal, oe);
                    }
                }
            }
            LOGGER.info("[Tamper] Loaded overrides for {} items ({} texture indices)",
                    overrides.size(), textureOverrides.size());
        } catch (Exception e) {
            LOGGER.error("[Tamper] Failed to load override registry", e);
        }
    }
}
