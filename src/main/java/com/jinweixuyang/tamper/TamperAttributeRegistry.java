package com.jinweixuyang.tamper;

import com.jinweixuyang.tamper.mixin.ItemAccessor;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;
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
 * 属性覆写注册表：itemId -> TamperAttributeData，全局生效（与材质覆写同语义）。
 *
 * 持久化：资源包目录下 tamper_attributes.json（与 tamper_overrides.json 并列）。
 * 单人存档两端共享同一 JVM/同一文件；联机时客户端通过 SyncAttributesPacket 获得副本。
 *
 * 存档版本：
 * - v1（无 "v" 字段）：攻击伤害/攻速为"修饰符"语义（木剑 = 3 / -2.4）；
 * - v2：攻击伤害/攻速为"最终显示值"语义（钻石剑 = 8 / 1.6），与原版 tooltip 一致。
 *   读取 v1 时自动换算（+ 属性默认值 1 / 4），保存时一律写 v2。
 *
 * 静态覆写（耐久/堆叠）通过 ItemAccessor 直接修改 Item 字段：
 * - 首次修改前记录原值 originals；
 * - 覆写移除/字段置空时还原原值；
 * - 进程内生效，重启后由磁盘数据重新应用。
 */
public class TamperAttributeRegistry {
    private static final Logger LOGGER = LoggerFactory.getLogger(TamperAttributeRegistry.class);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int SAVE_VERSION = 2;
    private static TamperAttributeRegistry INSTANCE;

    private final Map<ResourceLocation, TamperAttributeData> data = new ConcurrentHashMap<>();
    /** Item -> [原始maxDamage, 原始maxStackSize]，仅本进程内存 */
    private final Map<Item, int[]> originals = new IdentityHashMap<>();

    private Path dataFile;
    private boolean loaded = false;

    public static synchronized TamperAttributeRegistry getInstance() {
        if (INSTANCE == null) INSTANCE = new TamperAttributeRegistry();
        return INSTANCE;
    }

    private void ensureLoaded() {
        if (loaded) return;
        dataFile = TamperPackManager.getInstance().getPackDir().resolve("tamper_attributes.json");
        loadFromDisk();
        loaded = true;
    }

    // ==================== 查询 ====================

    public TamperAttributeData get(ResourceLocation itemId) {
        ensureLoaded();
        return data.get(itemId);
    }

    public TamperAttributeData get(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        return id == null ? null : get(id);
    }

    public Map<ResourceLocation, TamperAttributeData> getAll() {
        ensureLoaded();
        return Collections.unmodifiableMap(data);
    }

    /** 物品的"原始"最大耐久（若被静态覆写过则返回覆写前的值，否则即当前值） */
    public int getOriginalMaxDamage(Item item) {
        ensureLoaded();
        int[] o = originals.get(item);
        return o != null ? o[0] : item.getMaxDamage();
    }

    /** 物品的"原始"最大堆叠（同上） */
    public int getOriginalMaxStackSize(Item item) {
        ensureLoaded();
        int[] o = originals.get(item);
        return o != null ? o[1] : item.getMaxStackSize();
    }

    // ==================== 修改（服务端） ====================

    /** 写入/覆盖一条覆写。data 为空（全字段 null）时等价于移除。 */
    public void set(ResourceLocation itemId, TamperAttributeData entry) {
        ensureLoaded();
        if (entry == null || entry.isEmpty()) {
            remove(itemId);
            return;
        }
        data.put(itemId, entry.copy());
        saveToDisk();
        applyStaticOverrides();
        LOGGER.info("[Tamper] 属性覆写已保存: {}", itemId);
    }

    public void remove(ResourceLocation itemId) {
        ensureLoaded();
        if (data.remove(itemId) != null) {
            saveToDisk();
            applyStaticOverrides();
            LOGGER.info("[Tamper] 属性覆写已移除: {}", itemId);
        }
    }

    /** 客户端：用服务端同步内容整体替换本地副本（不写磁盘） */
    public void applySync(Map<ResourceLocation, TamperAttributeData> synced) {
        ensureLoaded();
        data.clear();
        for (var e : synced.entrySet()) {
            data.put(e.getKey(), e.getValue().copy());
        }
        applyStaticOverrides();
        LOGGER.info("[Tamper] 客户端已同步 {} 条属性覆写", data.size());
    }

    // ==================== 静态覆写（耐久 / 堆叠） ====================

    /**
     * 应用所有耐久/堆叠覆写。两端均可调用（改的是本端 JVM 的 Item 实例）。
     * 时机：服务器启动、客户端收到同步包、保存/移除覆写后。
     */
    public synchronized void applyStaticOverrides() {
        ensureLoaded();
        // 并集：当前有覆写的物品 + 曾被改动过的物品（可能需还原）
        Set<Item> items = Collections.newSetFromMap(new IdentityHashMap<>());
        items.addAll(originals.keySet());
        for (ResourceLocation id : data.keySet()) {
            Item item = ForgeRegistries.ITEMS.getValue(id);
            if (item != null) items.add(item);
        }

        for (Item item : items) {
            ResourceLocation id = ForgeRegistries.ITEMS.getKey(item);
            TamperAttributeData d = id == null ? null : data.get(id);
            ItemAccessor acc = (ItemAccessor) item;

            int[] orig = originals.get(item);
            if (orig == null) {
                // 首次改动前记录原值
                orig = new int[]{item.getMaxDamage(), item.getMaxStackSize()};
                originals.put(item, orig);
            }

            int newDamage = (d != null && d.maxDurability != null) ? Math.max(1, d.maxDurability) : orig[0];
            int newStack = (d != null && d.maxStackSize != null)
                    ? Math.min(64, Math.max(1, d.maxStackSize)) : orig[1];

            try {
                acc.tamper$setMaxDamage(newDamage);
                acc.tamper$setMaxStackSize(newStack);
            } catch (Throwable t) {
                LOGGER.warn("[Tamper] 静态属性覆写失败 {}: {}", id, t.toString());
            }
        }
    }

    // ==================== 持久化 ====================

    private void saveToDisk() {
        try {
            JsonObject root = new JsonObject();
            for (var e : data.entrySet()) {
                root.add(e.getKey().toString(), toJson(e.getValue()));
            }
            Files.createDirectories(dataFile.getParent());
            try (Writer w = Files.newBufferedWriter(dataFile, StandardCharsets.UTF_8)) {
                GSON.toJson(root, w);
            }
        } catch (Exception ex) {
            LOGGER.error("[Tamper] 属性覆写保存失败", ex);
        }
    }

    private void loadFromDisk() {
        if (dataFile == null || !Files.exists(dataFile)) return;
        try (Reader r = Files.newBufferedReader(dataFile, StandardCharsets.UTF_8)) {
            JsonObject root = JsonParser.parseReader(r).getAsJsonObject();
            for (var e : root.entrySet()) {
                ResourceLocation id = ResourceLocation.tryParse(e.getKey());
                if (id == null) continue;
                try {
                    data.put(id, fromJson(e.getValue().getAsJsonObject()));
                } catch (Exception ex) {
                    LOGGER.warn("[Tamper] 跳过损坏的属性覆写条目 {}: {}", id, ex.toString());
                }
            }
            LOGGER.info("[Tamper] 已加载 {} 条属性覆写", data.size());
        } catch (Exception ex) {
            LOGGER.error("[Tamper] 属性覆写加载失败", ex);
        }
    }

    private static JsonObject toJson(TamperAttributeData d) {
        JsonObject j = new JsonObject();
        j.addProperty("v", SAVE_VERSION);
        if (d.attackDamage != null) j.addProperty("attackDamage", d.attackDamage);
        if (d.attackSpeed != null) j.addProperty("attackSpeed", d.attackSpeed);
        if (d.attackReach != null) j.addProperty("attackReach", d.attackReach);
        if (d.armor != null) j.addProperty("armor", d.armor);
        if (d.armorToughness != null) j.addProperty("armorToughness", d.armorToughness);
        if (d.knockbackResistance != null) j.addProperty("knockbackResistance", d.knockbackResistance);
        if (d.maxDurability != null) j.addProperty("maxDurability", d.maxDurability);
        if (d.maxStackSize != null) j.addProperty("maxStackSize", d.maxStackSize);
        if (!d.enchantments.isEmpty()) {
            JsonObject ench = new JsonObject();
            for (var e : d.enchantments.entrySet()) ench.addProperty(e.getKey(), e.getValue());
            j.add("enchantments", ench);
        }
        return j;
    }

    private static TamperAttributeData fromJson(JsonObject j) {
        int version = j.has("v") ? j.get("v").getAsInt() : 1;

        TamperAttributeData d = new TamperAttributeData();
        if (j.has("attackDamage")) d.attackDamage = j.get("attackDamage").getAsDouble();
        if (j.has("attackSpeed")) d.attackSpeed = j.get("attackSpeed").getAsDouble();
        if (j.has("attackReach")) d.attackReach = j.get("attackReach").getAsDouble();
        if (j.has("armor")) d.armor = j.get("armor").getAsDouble();
        if (j.has("armorToughness")) d.armorToughness = j.get("armorToughness").getAsDouble();
        if (j.has("knockbackResistance")) d.knockbackResistance = j.get("knockbackResistance").getAsDouble();
        if (j.has("maxDurability")) d.maxDurability = j.get("maxDurability").getAsInt();
        if (j.has("maxStackSize")) d.maxStackSize = j.get("maxStackSize").getAsInt();
        if (j.has("enchantments")) {
            for (var e : j.getAsJsonObject("enchantments").entrySet()) {
                d.enchantments.put(e.getKey(), e.getValue().getAsInt());
            }
        }

        // v1（修饰符语义）→ v2（最终值语义）：攻击伤害 +1，攻速 +4（属性默认值）
        if (version < 2) {
            if (d.attackDamage != null) {
                d.attackDamage += Attributes.ATTACK_DAMAGE.getDefaultValue();
            }
            if (d.attackSpeed != null) {
                d.attackSpeed += Attributes.ATTACK_SPEED.getDefaultValue();
            }
        }
        return d;
    }
}
