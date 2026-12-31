package com.jinweixuyang.tamper;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.JarEntry;
import java.util.jar.JarInputStream;

public class TamperGeneratedPool {
    public static final int BLOCK_POOL_SIZE = 64;
    public static final int ITEM_POOL_SIZE = 64;
    public static final int POOL_SIZE = BLOCK_POOL_SIZE + ITEM_POOL_SIZE;
    private static final Logger LOGGER = LoggerFactory.getLogger(TamperGeneratedPool.class);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static final List<RegistryObject<Block>> BLOCKS = new ArrayList<>();
    public static final List<RegistryObject<Item>> ITEMS = new ArrayList<>();
    public static final List<PoolEntry> ENTRIES = new ArrayList<>();

    private static final Map<Integer, ActivatedInfo> ACTIVATED = new ConcurrentHashMap<>();
    public static java.util.function.Consumer<ItemStack> jeiShowItemCallback = null;
    public static java.util.function.Consumer<ItemStack> jeiHideItemCallback = null;

    private static Path dataFile;
    private static boolean needsRebuild = true;

    public static class PoolEntry {
        public final int index;
        public boolean used = false;
        public boolean archived = false;
        public String displayName = null;

        public PoolEntry(int index) { this.index = index; }
    }

    public static class ActivatedInfo {
        public final int index;
        public String displayName;
        public boolean isBlock;
        public long activatedAt;
        public String renderType; // null = 默认/solid, "cutout", "translucent"

        public ActivatedInfo(int index, String displayName, boolean isBlock) {
            this(index, displayName, isBlock, null);
        }

        public ActivatedInfo(int index, String displayName, boolean isBlock, String renderType) {
            this.index = index;
            this.displayName = displayName;
            this.isBlock = isBlock;
            this.activatedAt = System.currentTimeMillis();
            this.renderType = renderType;
        }
    }

    public static void init(DeferredRegister<Block> blockReg, DeferredRegister<Item> itemReg) {
        for (int i = 0; i < BLOCK_POOL_SIZE; i++) {
            final int idx = i;
            // ===== 新方案：使用 TamperGeneratedBlock（带 BlockState 渲染属性） =====
            RegistryObject<Block> block = blockReg.register("gen_block_" + idx, TamperGeneratedBlock::new);
            BLOCKS.add(block);
            // ===== 新方案：使用 TamperGeneratedBlockItem（NBT 同步 BlockState） =====
            ITEMS.add(itemReg.register("gen_item_" + idx,
                    () -> new TamperGeneratedBlockItem(block.get(), new Item.Properties())));
            ENTRIES.add(new PoolEntry(idx));
        }

        for (int i = 0; i < ITEM_POOL_SIZE; i++) {
            final int idx = BLOCK_POOL_SIZE + i;
            ITEMS.add(itemReg.register("gen_item_" + idx,
                    () -> new Item(new Item.Properties())));
            ENTRIES.add(new PoolEntry(idx));
        }

        dataFile = FMLPaths.GAMEDIR.get().resolve("config/tamper/pool_data.json");
        loadPersistedData();
    }

    public static int allocate(boolean isBlock) {
        if (isBlock) {
            for (int i = 0; i < BLOCK_POOL_SIZE; i++) {
                PoolEntry e = ENTRIES.get(i);
                if (!e.used && !isActivated(e.index) && !e.archived) {
                    e.used = true;
                    return e.index;
                }
            }
        } else {
            for (int i = BLOCK_POOL_SIZE; i < POOL_SIZE; i++) {
                PoolEntry e = ENTRIES.get(i);
                if (!e.used && !isActivated(e.index) && !e.archived) {
                    e.used = true;
                    return e.index;
                }
            }
        }
        return -1;
    }

    public static void release(int index) {
        if (index >= 0 && index < POOL_SIZE) {
            ENTRIES.get(index).used = false;
        }
    }

    public static void activate(int index, String displayName, boolean isBlock) {
        activate(index, displayName, isBlock, null);
    }

    public static void activate(int index, String displayName, boolean isBlock, String renderType) {
        ACTIVATED.put(index, new ActivatedInfo(index, displayName, isBlock, renderType));
        if (index >= 0 && index < POOL_SIZE) {
            ENTRIES.get(index).used = false;
        }
        savePersisted();
        LOGGER.info("[Tamper] 池位 #{} 已激活: {} (isBlock={})", index, displayName, isBlock);

        if (FMLEnvironment.dist == Dist.CLIENT) {
            try {
                Minecraft mc = Minecraft.getInstance();
                if (mc == null) {
                    LOGGER.debug("[Tamper] 客户端尚未就绪，延迟同步池位 #{}", index);
                    return;
                }

                TamperLangHotReload.reloadTamperLang();

                ItemStack stack;
                if (isBlock && index < BLOCK_POOL_SIZE) {
                    stack = new ItemStack(BLOCKS.get(index).get().asItem());
                } else {
                    stack = new ItemStack(ITEMS.get(index).get());
                }
                stack.setHoverName(Component.translatable("chat.tamper.source_prefix", displayName));
                stack.getOrCreateTag().putBoolean("tamper:source", true);
                // ===== 新方案：将渲染模式写入物品 NBT，放置时自动同步到 BlockState =====
                if (renderType != null) {
                    stack.getOrCreateTag().putString("tamper:render_mode", renderType);
                }

                if (jeiShowItemCallback != null) {
                    mc.execute(() -> jeiShowItemCallback.accept(stack));
                }
                mc.execute(() -> addToCreativeTab(index, displayName, isBlock, renderType));
            } catch (Exception e) {
                LOGGER.warn("[Tamper] 客户端同步失败 #{}，将在UI初始化后重试", index);
            }
        }
    }

    public static void deactivate(int index) {
        // 关键修复：回收池位时清除渲染模式批量同步缓存，
        // 否则池位复用后，新区块加载会把新方块强制改回旧模式（常驻渲染异常来源之一）
        Tamper.bulkRenderModeUpdates.remove(index);
        ActivatedInfo info = ACTIVATED.get(index);
        if (info != null) {
            if (FMLEnvironment.dist == Dist.CLIENT) {
                try {
                    ItemStack stack;
                    if (info.isBlock && index < BLOCK_POOL_SIZE) {
                        stack = new ItemStack(BLOCKS.get(index).get().asItem());
                    } else {
                        stack = new ItemStack(ITEMS.get(index).get());
                    }
                    if (jeiHideItemCallback != null) {
                        Minecraft.getInstance().execute(() -> jeiHideItemCallback.accept(stack));
                    }
                    Minecraft.getInstance().execute(() -> removeFromCreativeTab(index, info.isBlock));
                } catch (Exception e) {
                    LOGGER.warn("[Tamper] JEI 移除调度失败 #{}", index, e);
                }
            }
        }
        if (ACTIVATED.remove(index) != null) {
            savePersisted();
            LOGGER.info("[Tamper] 池位 #{} 已取消激活", index);
        }
    }

    /**
     * 更新已激活池位的渲染模式（手动切换透明模式时调用）。
     * 1) 更新持久化数据，重启后保持一致；
     * 2) 同步创造模式标签页中已有物品堆的 NBT，
     *    避免旧 NBT 在下次放置时把 BlockState 改回旧模式。
     */
    public static void updateRenderType(int index, String renderType) {
        ActivatedInfo info = ACTIVATED.get(index);
        if (info == null) return;
        info.renderType = renderType;
        savePersisted();
        LOGGER.info("[Tamper] 池位 #{} 渲染模式已更新: {}", index, renderType);

        if (FMLEnvironment.dist == Dist.CLIENT) {
            try {
                net.minecraft.world.item.CreativeModeTab tab = TamperCreativeTab.TAMPER_TAB.get();
                if (tab != null && info.isBlock && index < BLOCK_POOL_SIZE) {
                    Item targetItem = BLOCKS.get(index).get().asItem();
                    updateTabStackNbt(tab.getDisplayItems(), targetItem, renderType);
                    updateTabStackNbt(tab.getSearchTabDisplayItems(), targetItem, renderType);
                }
            } catch (Exception e) {
                LOGGER.warn("[Tamper] 更新创造标签页 NBT 失败 #{}", index, e);
            }
        }
    }

    private static void updateTabStackNbt(java.util.Collection<ItemStack> stacks, Item targetItem, String renderType) {
        for (ItemStack s : stacks) {
            if (s.getItem() != targetItem) continue;
            if (renderType == null || renderType.isEmpty()) {
                if (s.hasTag()) s.getOrCreateTag().remove("tamper:render_mode");
            } else {
                s.getOrCreateTag().putString("tamper:render_mode", renderType);
            }
        }
    }

    public static boolean isActivated(int index) {
        return ACTIVATED.containsKey(index);
    }

    public static ActivatedInfo getActivatedInfo(int index) {
        return ACTIVATED.get(index);
    }

    /**
     * 解析生成方块/物品的有效渲染模式（单一事实来源 = 池位 renderType）。
     *
     * 背景：世界渲染读 BlockState 的 RENDER_MODE 属性（随区块存档持久化），
     * 物品渲染读 ItemStack NBT —— 二者都可能在切换渲染模式时未被批量更新
     * （批量更新只覆盖玩家周围区块 / 仅当时的物品），导致「刚进世界时
     * 部分方块/物品与池配置不匹配」。池数据两端共享且随切换持久化，
     * 故池优先：id 形如 tamper:gen_block_N / gen_item_N 且池位有记录时
     * 返回池 renderType；否则回退调用方传入的值。
     */
    public static RenderMode resolveRenderMode(ResourceLocation id, RenderMode fallback) {
        if (id == null) return fallback;
        String path = id.getPath();
        if (!Tamper.MOD_ID.equals(id.getNamespace()) || !path.startsWith("gen_")) {
            return fallback;
        }
        int idx;
        try {
            idx = Integer.parseInt(path.substring(path.lastIndexOf('_') + 1));
        } catch (NumberFormatException e) {
            return fallback;
        }
        ActivatedInfo info = ACTIVATED.get(idx);
        if (info == null) return fallback;
        String rt = info.renderType;
        if (rt == null || rt.isEmpty()) return fallback;
        return RenderMode.byName(rt);
    }

    public static Map<Integer, ActivatedInfo> getAllActivated() {
        return Collections.unmodifiableMap(ACTIVATED);
    }

    public static void archive(int index, String name) {
        PoolEntry e = ENTRIES.get(index);
        e.archived = true;
        e.used = false;
        e.displayName = name;
        savePersisted();
    }

    /** 检查 addon jar 是否为独立子模组（含独立标记条目）。读取失败按非独立（保守占用池位）处理。 */
    private static boolean jarIsIndependent(Path jarPath) {
        try (JarInputStream jis = new JarInputStream(Files.newInputStream(jarPath))) {
            JarEntry entry;
            while ((entry = jis.getNextJarEntry()) != null) {
                if (TamperAddonGenerator.INDEPENDENT_MARKER.equals(entry.getName())) {
                    return true;
                }
            }
        } catch (IOException ignored) {}
        return false;
    }

    public static boolean isArchived(int index) {
        return ENTRIES.get(index).archived;
    }

    public static void scanAndActivateAddonJars() {
        try {
            Path modsDir = FMLPaths.GAMEDIR.get().resolve("mods");
            if (!Files.exists(modsDir)) return;

            int activatedCount = 0;
            int failedCount = 0;
            boolean needsSave = false;

            try (DirectoryStream<Path> stream = Files.newDirectoryStream(modsDir, "tamper_addon_*.jar")) {
                for (Path jarPath : stream) {
                    String fileName = jarPath.getFileName().toString();
                    int index = extractAddonIndex(fileName);
                    if (index < 0 || index >= POOL_SIZE) continue;
                    if (isActivated(index)) continue;

                    boolean isBlock = false;
                    String displayName = null;
                    boolean independent = false;

                    boolean readOk = false;
                    IOException lastEx = null;
                    for (int attempt = 0; attempt < 3; attempt++) {
                        if (attempt > 0) {
                            try { Thread.sleep(50); } catch (InterruptedException ignored) {}
                        }
                        try (JarInputStream jis = new JarInputStream(Files.newInputStream(jarPath))) {
                            JarEntry entry;
                            while ((entry = jis.getNextJarEntry()) != null) {
                                String entryName = entry.getName();
                                // 独立子模组自注册内容，池位不再恢复激活（避免物品双份）
                                if (TamperAddonGenerator.INDEPENDENT_MARKER.equals(entryName)) {
                                    independent = true;
                                    break;
                                }
                                if (entryName.contains("blockstates/") || entryName.contains("models/block/")) {
                                    isBlock = true;
                                }
                                if (displayName == null && (entryName.endsWith("lang/zh_cn.json") || entryName.endsWith("lang/en_us.json"))) {
                                    try {
                                        String content = new String(jis.readAllBytes(), StandardCharsets.UTF_8);
                                        JsonObject json = JsonParser.parseString(content).getAsJsonObject();
                                        for (Map.Entry<String, com.google.gson.JsonElement> e : json.entrySet()) {
                                            String key = e.getKey();
                                            if (key.startsWith("block.tamper.gen_block_") || key.startsWith("item.tamper.gen_item_")) {
                                                displayName = e.getValue().getAsString();
                                                break;
                                            }
                                        }
                                    } catch (Exception ignored) {}
                                }
                            }
                            readOk = true;
                            break;
                        } catch (IOException e) {
                            lastEx = e;
                        }
                    }

                    if (independent) {
                        LOGGER.info("[Tamper] 跳过独立子模组（自注册内容）: {}", fileName);
                        continue;
                    }

                    if (!readOk) {
                        LOGGER.warn("[Tamper] 无法读取 addon jar（可能已被 JVM 锁定）: {} - {}", fileName,
                                lastEx != null ? lastEx.getMessage() : "unknown");
                        failedCount++;
                        if (ENTRIES.get(index).archived && ENTRIES.get(index).displayName != null) {
                            displayName = ENTRIES.get(index).displayName;
                            LOGGER.info("[Tamper] 使用持久化数据回退激活 addon 池位 #{}", index);
                        } else {
                            continue;
                        }
                    }

                    if (displayName == null) displayName = "Addon #" + index;

                    ACTIVATED.put(index, new ActivatedInfo(index, displayName, isBlock, null));
                    ENTRIES.get(index).used = false;
                    ENTRIES.get(index).archived = true;
                    needsSave = true;
                    activatedCount++;
                    LOGGER.info("[Tamper] 子模组池位 #{} 已激活: {} (isBlock={})", index, displayName, isBlock);
                }
            }

            if (needsSave) {
                savePersisted();
            }
            if (activatedCount > 0 || failedCount > 0) {
                LOGGER.info("[Tamper] 子模组扫描完成: {} 成功激活, {} 失败 (已在 mods/ 目录)", activatedCount, failedCount);
            }
        } catch (Exception e) {
            LOGGER.error("[Tamper] 扫描子模组 jar 失败", e);
        }
    }

    private static int extractAddonIndex(String fileName) {
        if (!fileName.startsWith("tamper_addon_") || !fileName.endsWith(".jar")) return -1;
        try {
            String num = fileName.substring("tamper_addon_".length(), fileName.length() - ".jar".length());
            return Integer.parseInt(num);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static void syncActivatedToClient() {
        if (FMLEnvironment.dist != Dist.CLIENT) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;

        for (var entry : ACTIVATED.entrySet()) {
            int index = entry.getKey();
            var info = entry.getValue();
            try {
                addToCreativeTab(index, info.displayName, info.isBlock, info.renderType);

                ItemStack stack;
                if (info.isBlock && index < BLOCK_POOL_SIZE) {
                    stack = new ItemStack(BLOCKS.get(index).get().asItem());
                } else {
                    stack = new ItemStack(ITEMS.get(index).get());
                }
                stack.setHoverName(Component.translatable("chat.tamper.source_prefix", info.displayName));
                stack.getOrCreateTag().putBoolean("tamper:source", true);
                if (info.renderType != null) {
                    stack.getOrCreateTag().putString("tamper:render_mode", info.renderType);
                }

                if (jeiShowItemCallback != null) {
                    jeiShowItemCallback.accept(stack);
                }
            } catch (Exception e) {
                LOGGER.warn("[Tamper] 客户端同步池位 #{} 失败", index, e);
            }
        }
    }

    private static void addToCreativeTab(int index, String displayName, boolean isBlock) {
        addToCreativeTab(index, displayName, isBlock, null);
    }

    private static void addToCreativeTab(int index, String displayName, boolean isBlock, String renderType) {
        try {
            net.minecraft.world.item.CreativeModeTab tab = TamperCreativeTab.TAMPER_TAB.get();
            if (tab == null) return;

            ItemStack stack;
            if (isBlock && index < BLOCK_POOL_SIZE) {
                stack = new ItemStack(BLOCKS.get(index).get().asItem());
            } else {
                stack = new ItemStack(ITEMS.get(index).get());
            }
            stack.setHoverName(Component.translatable("chat.tamper.source_prefix", displayName));
            stack.getOrCreateTag().putBoolean("tamper:source", true);
            if (renderType != null) {
                stack.getOrCreateTag().putString("tamper:render_mode", renderType);
            }

            tab.getDisplayItems().add(stack);
            tab.getSearchTabDisplayItems().add(stack);
            LOGGER.debug("[Tamper] 已添加到创造模式标签页: #{}", index);
        } catch (Exception e) {
            LOGGER.warn("[Tamper] 添加到创造模式标签页失败 #{}", index, e);
        }
    }

    private static void removeFromCreativeTab(int index, boolean isBlock) {
        try {
            net.minecraft.world.item.CreativeModeTab tab = TamperCreativeTab.TAMPER_TAB.get();
            if (tab == null) return;

            Item targetItem;
            if (isBlock && index < BLOCK_POOL_SIZE) {
                targetItem = BLOCKS.get(index).get().asItem();
            } else {
                targetItem = ITEMS.get(index).get();
            }

            tab.getDisplayItems().removeIf(stack -> stack.getItem() == targetItem);
            tab.getSearchTabDisplayItems().removeIf(stack -> stack.getItem() == targetItem);
            LOGGER.debug("[Tamper] 已从创造模式标签页移除池位 #{}", index);
        } catch (Exception e) {
            LOGGER.warn("[Tamper] 从创造模式标签页移除失败 #{}", index, e);
        }
    }

    private static void loadPersistedData() {
        try {
            if (!Files.exists(dataFile)) return;
            try (Reader r = Files.newBufferedReader(dataFile, StandardCharsets.UTF_8)) {
                JsonObject json = GSON.fromJson(r, JsonObject.class);
                if (json == null) return;

                if (json.has("activated")) {
                    JsonObject activated = json.getAsJsonObject("activated");
                    for (String key : activated.keySet()) {
                        try {
                            int idx = Integer.parseInt(key);
                            JsonObject info = activated.getAsJsonObject(key);
                            String name = info.has("name") ? info.get("name").getAsString() : "Unknown";
                            boolean isBlock = info.has("isBlock") && info.get("isBlock").getAsBoolean();
                            String renderType = info.has("renderType") ? info.get("renderType").getAsString() : null;
                            ACTIVATED.put(idx, new ActivatedInfo(idx, name, isBlock, renderType));
                        } catch (Exception ignored) {}
                    }
                }

                if (json.has("archived")) {
                    JsonObject archived = json.getAsJsonObject("archived");
                    for (String key : archived.keySet()) {
                        try {
                            int idx = Integer.parseInt(key);
                            if (idx >= 0 && idx < POOL_SIZE) {
                                PoolEntry e = ENTRIES.get(idx);
                                e.archived = true;
                                e.used = false;
                                JsonObject info = archived.getAsJsonObject(key);
                                if (info != null && info.has("name")) {
                                    e.displayName = info.get("name").getAsString();
                                }
                            }
                        } catch (Exception ignored) {}
                    }
                }
            }
            LOGGER.info("[Tamper] 从持久化文件加载了 {} 个已激活池位", ACTIVATED.size());
        } catch (Exception e) {
            LOGGER.warn("[Tamper] 加载持久化数据失败，将视为首次启动", e);
        }
    }

    private static void savePersisted() {
        try {
            Files.createDirectories(dataFile.getParent());
            JsonObject root = new JsonObject();

            JsonObject activated = new JsonObject();
            for (Map.Entry<Integer, ActivatedInfo> entry : ACTIVATED.entrySet()) {
                JsonObject info = new JsonObject();
                info.addProperty("name", entry.getValue().displayName);
                info.addProperty("isBlock", entry.getValue().isBlock);
                info.addProperty("renderType", entry.getValue().renderType);
                info.addProperty("activatedAt", entry.getValue().activatedAt);
                activated.add(String.valueOf(entry.getKey()), info);
            }
            root.add("activated", activated);

            JsonObject archived = new JsonObject();
            for (PoolEntry e : ENTRIES) {
                if (e.archived) {
                    JsonObject info = new JsonObject();
                    info.addProperty("name", e.displayName);
                    archived.add(String.valueOf(e.index), info);
                }
            }
            root.add("archived", archived);

            try (Writer w = Files.newBufferedWriter(dataFile, StandardCharsets.UTF_8)) {
                GSON.toJson(root, w);
            }
        } catch (IOException e) {
            LOGGER.error("[Tamper] 保存持久化数据失败", e);
        }
    }

    public static void rebuildResourcePackForActivated() {
        if (!needsRebuild) return;
        needsRebuild = false;

        TamperPackManager mgr = TamperPackManager.getInstance();

        mgr.ensureAllPlaceholderResources();

        for (ActivatedInfo info : ACTIVATED.values()) {
            try {
                // ===== 新方案：不再为透明方块覆写模型文件，BlockState 属性已接管 =====
                mgr.ensureGenLang(info.index, info.displayName, info.isBlock);
            } catch (Exception e) {
                LOGGER.error("[Tamper] 重建池位 #{} 资源文件失败", info.index, e);
            }
        }

        LOGGER.info("[Tamper] 资源包重建完成: {} 已激活", ACTIVATED.size());
    }

    public static void scanExistingAddons() {
        try {
            Path modsDir = FMLPaths.GAMEDIR.get().resolve("mods");
            for (PoolEntry e : ENTRIES) {
                String jarName = "tamper_addon_" + e.index + ".jar";
                String paddedJarName = String.format("tamper_addon_%03d.jar", e.index);
                Path jar = modsDir.resolve(jarName);
                Path paddedJar = modsDir.resolve(paddedJarName);
                // 关键修复：独立子模组（含独立标记）不占用池位——
                // 导出时已 deactivate 释放池位，若此处仍标记 archived，
                // allocate() 会永久排除该池位，导致池位随导出逐渐耗尽
                boolean legacyArchived = (Files.exists(jar) && !jarIsIndependent(jar))
                        || (Files.exists(paddedJar) && !jarIsIndependent(paddedJar));
                if (legacyArchived) {
                    e.archived = true;
                    e.used = false;
                }
            }
            LOGGER.info("[Tamper] 扫描到 {} 个已归档的子模组",
                    ENTRIES.stream().filter(e -> e.archived).count());
        } catch (Exception ignored) {}
    }

    public static void markNeedsRebuild() {
        needsRebuild = true;
    }
}
