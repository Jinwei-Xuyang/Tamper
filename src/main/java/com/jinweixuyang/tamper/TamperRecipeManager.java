package com.jinweixuyang.tamper;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.minecraft.core.NonNullList;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.ServerRecipeBook;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.server.ServerLifecycleHooks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

public class TamperRecipeManager {
    private static final Logger LOGGER = LoggerFactory.getLogger(TamperRecipeManager.class);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public static final List<RecipeEntry> RECIPES = new CopyOnWriteArrayList<>();
    public static java.util.function.Consumer<TamperRecipe> jeiAddRecipeCallback = null;
    public static java.util.function.Consumer<TamperRecipe> jeiRemoveRecipeCallback = null;

    // 配方缓存：避免重复构建 TamperRecipe（主要优化 refreshClientRecipeBook 等遍历场景）
    private static volatile List<TamperRecipe> cachedRecipeList = null;
    private static final Object recipeCacheLock = new Object();
    private static volatile int cachedRecipeVersion = 0;
    private static int recipeVersion = 0;

    private static final Map<ResourceLocation, TamperRecipe> RECIPE_CACHE = new ConcurrentHashMap<>();

    private static Path recipeFile;

    /**
     * 配方表变更通知：其他模组（如 Essence）依赖这里的 revision 判断自己缓存的
     * 配方索引是否过期。监听器只能读取数据，禁止在回调里改 RECIPES。
     */
    private static final CopyOnWriteArrayList<Runnable> RECIPE_LISTENERS = new CopyOnWriteArrayList<>();
    private static final java.util.concurrent.atomic.AtomicLong RECIPE_REVISION =
            new java.util.concurrent.atomic.AtomicLong();

    private static final Field RECIPES_FIELD;
    private static final Field BY_NAME_FIELD;

    static {
        RECIPES_FIELD = findField(RecipeManager.class, RecipeType.class, Map.class);
        RECIPES_FIELD.setAccessible(true);
        LOGGER.info("[Tamper] RecipeManager.recipes field: {}", RECIPES_FIELD.getName());

        BY_NAME_FIELD = findField(RecipeManager.class, ResourceLocation.class, Recipe.class);
        BY_NAME_FIELD.setAccessible(true);
        LOGGER.info("[Tamper] RecipeManager.byName field: {}", BY_NAME_FIELD.getName());
    }

    private static Field findField(Class<?> clazz, Class<?> expectedKey, Class<?> expectedVal) {
        for (Field f : clazz.getDeclaredFields()) {
            Type generic = f.getGenericType();
            if (!(generic instanceof ParameterizedType pt)) continue;
            if (!Map.class.isAssignableFrom((Class<?>) pt.getRawType())) continue;
            Type[] args = pt.getActualTypeArguments();
            if (args.length != 2) continue;
            Class<?> keyClass = getRawClass(args[0]);
            Class<?> valClass = getRawClass(args[1]);
            if (keyClass == expectedKey && valClass == expectedVal) return f;
        }
        throw new RuntimeException("Cannot find Map<" + expectedKey.getSimpleName() + ", " + expectedVal.getSimpleName() + "> in " + clazz.getName());
    }

    private static Class<?> getRawClass(Type type) {
        if (type instanceof Class<?> c) return c;
        if (type instanceof ParameterizedType pt) {
            Type raw = pt.getRawType();
            if (raw instanceof Class<?> c) return c;
        }
        return null;
    }

    public static class RecipeEntry {
        public String[] inputs = new String[9];
        public String outputId;
        public int outputCount;
        public String name;
        public String uuid = UUID.randomUUID().toString();

        public RecipeEntry() {}

        String buildFingerprint() {
            StringBuilder sb = new StringBuilder();
            sb.append(name != null ? name : "unnamed").append('|')
                    .append(outputId != null ? outputId : "null").append('|')
                    .append(outputCount).append('|');
            for (String input : inputs) {
                sb.append(input != null ? input : "_").append(',');
            }
            return sb.toString();
        }
    }

    /** 当前配方表的修订号；每次表内容变化后自增。 */
    public static long recipeRevision() {
        return RECIPE_REVISION.get();
    }

    /** 注册配方表变更监听器（主线程回调，异常被隔离）。 */
    public static void addRecipeListener(Runnable listener) {
        if (listener != null && !RECIPE_LISTENERS.contains(listener)) {
            RECIPE_LISTENERS.add(listener);
        }
    }

    public static void removeRecipeListener(Runnable listener) {
        if (listener != null) {
            RECIPE_LISTENERS.remove(listener);
        }
    }

    /**
     * 广播一次配方表变更。所有修改 RECIPES 的路径（增删、加载、重注入）都必须调用，
     * 否则外部模组缓存的配方索引会一直停留在旧状态。
     *
     * <p>回调在主线程同步执行；任何监听器抛异常只记录日志，不会影响其他监听器。
     * 监听器内不得修改 RECIPES。</p>
     */
    private static void notifyRecipesChanged() {
        long revision = RECIPE_REVISION.incrementAndGet();
        for (Runnable listener : RECIPE_LISTENERS) {
            try {
                listener.run();
            } catch (Throwable throwable) {
                LOGGER.error("[Tamper] 配方监听器 {} 在 revision {} 执行失败",
                        listener, revision, throwable);
            }
        }
    }

    public static void init() {
        recipeFile = FMLPaths.GAMEDIR.get().resolve("config/tamper/recipes.json");
        load();
    }

    public static void load() {
        try {
            if (!Files.exists(recipeFile)) {
                LOGGER.info("[Tamper] 配方文件不存在，将创建新的");
                return;
            }
            try (Reader r = Files.newBufferedReader(recipeFile, StandardCharsets.UTF_8)) {
                List<RecipeEntry> loaded = GSON.fromJson(r, new TypeToken<List<RecipeEntry>>(){}.getType());
                if (loaded != null) {
                    for (RecipeEntry entry : loaded) {
                        if (entry.uuid == null || entry.uuid.isEmpty()) {
                            entry.uuid = UUID.randomUUID().toString();
                        }
                    }
                    RECIPES.clear();
                    RECIPES.addAll(loaded);
                    invalidateCache();
                    notifyRecipesChanged();
                    LOGGER.info("[Tamper] 从文件加载了 {} 条配方", RECIPES.size());
                } else {
                    LOGGER.info("[Tamper] 配方文件为空");
                }
            }
        } catch (Exception e) {
            LOGGER.error("[Tamper] 加载配方失败", e);
        }
    }

    private static void save() {
        if (recipeFile == null) {
            LOGGER.error("[Tamper] recipeFile 未初始化，无法保存配方。请确认 init() 已被调用");
            return;
        }
        try {
            Path parent = recipeFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tempFile = recipeFile.resolveSibling(recipeFile.getFileName() + ".tmp");
            try (Writer w = Files.newBufferedWriter(tempFile, StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.TRUNCATE_EXISTING)) {
                GSON.toJson(RECIPES, w);
                w.flush();
            }
            Files.move(tempFile, recipeFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            LOGGER.info("[Tamper] 配方已保存到 {}，共 {} 条", recipeFile.toAbsolutePath(), RECIPES.size());
        } catch (Exception e) {
            LOGGER.error("[Tamper] 保存配方失败: {}", e.getMessage(), e);
        }
    }

    public static void forceSave() {
        save();
    }

    public static ResourceLocation buildRecipeId(RecipeEntry entry) {
        String safeName = entry.name != null ? entry.name.replaceAll("[^a-zA-Z0-9_]", "_").toLowerCase() : "unnamed";
        long fingerprint = entry.buildFingerprint().hashCode() & 0xFFFFFFFFL;
        return new ResourceLocation(Tamper.MOD_ID, "recipe_" + safeName + "_" + fingerprint);
    }

    public static TamperRecipe getCachedRecipeSafe(RecipeEntry entry) {
        try {
            return getCachedRecipe(entry);
        } catch (Exception e) {
            LOGGER.error("[Tamper] 配方缓存构建失败，已跳过: {}", entry.name, e);
            return null;
        }
    }

    public static TamperRecipe getCachedRecipe(RecipeEntry entry) {
        ResourceLocation id = buildRecipeId(entry);
        TamperRecipe cached = RECIPE_CACHE.get(id);
        if (cached != null) return cached;

        TamperRecipe recipe = buildRecipeFromEntry(entry, id);
        RECIPE_CACHE.put(id, recipe);
        return recipe;
    }

    private static TamperRecipe buildRecipeFromEntry(RecipeEntry entry, ResourceLocation id) {
        NonNullList<Ingredient> ingredients = NonNullList.withSize(9, Ingredient.EMPTY);
        for (int i = 0; i < 9; i++) {
            if (entry.inputs[i] != null && !entry.inputs[i].isEmpty()) {
                ResourceLocation inputId = ResourceLocation.tryParse(entry.inputs[i]);
                if (inputId != null) {
                    var item = ForgeRegistries.ITEMS.getValue(inputId);
                    if (item != null) {
                        ingredients.set(i, Ingredient.of(item));
                    }
                }
            }
        }

        ItemStack result = ItemStack.EMPTY;
        if (entry.outputId != null && !entry.outputId.isEmpty()) {
            ResourceLocation outId = ResourceLocation.tryParse(entry.outputId);
            if (outId != null) {
                var resultItem = ForgeRegistries.ITEMS.getValue(outId);
                if (resultItem != null) {
                    result = new ItemStack(resultItem, Math.max(1, entry.outputCount));
                }
            }
        }

        return new TamperRecipe(id, ingredients, result, entry.name != null ? entry.name : "unnamed");
    }

    /**
     * 使配方缓存失效。在 RECIPES 发生任何修改后必须调用。
     */
    public static void invalidateCache() {
        synchronized (recipeCacheLock) {
            cachedRecipeList = null;
            recipeVersion++;
        }
    }

    public static List<TamperRecipe> getAllCachedRecipes() {
        List<TamperRecipe> cached = cachedRecipeList;
        if (cached != null && cachedRecipeVersion == recipeVersion) {
            return cached;
        }
        synchronized (recipeCacheLock) {
            cached = cachedRecipeList;
            if (cached != null && cachedRecipeVersion == recipeVersion) {
                return cached;
            }
            List<TamperRecipe> list = new ArrayList<>();
            for (RecipeEntry entry : RECIPES) {
                TamperRecipe r = getCachedRecipeSafe(entry);
                if (r != null) list.add(r);
            }
            cachedRecipeList = Collections.unmodifiableList(list);
            cachedRecipeVersion = recipeVersion;
            return cachedRecipeList;
        }
    }

    public static void addRecipe(String name, Container inputs, ItemStack output) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        RecipeManager rm = server != null ? server.getRecipeManager() : null;
        addRecipe(name, inputs, output, rm, server);
    }

    public static void addRecipe(String name, Container inputs, ItemStack output, RecipeManager recipeManager, MinecraftServer server) {
        RecipeEntry entry = new RecipeEntry();
        entry.name = name;

        ResourceLocation outKey = ForgeRegistries.ITEMS.getKey(output.getItem());
        if (outKey == null) {
            LOGGER.error("[Tamper] 输出物品 {} 未在 Forge 注册表中找到，无法创建配方", output.getItem());
            return;
        }
        entry.outputId = outKey.toString();
        entry.outputCount = Math.max(1, Math.min(output.getCount(), output.getMaxStackSize()));

        for (int i = 0; i < 9; i++) {
            ItemStack item = inputs.getItem(i);
            if (item.isEmpty()) {
                entry.inputs[i] = null;
            } else {
                ResourceLocation key = ForgeRegistries.ITEMS.getKey(item.getItem());
                entry.inputs[i] = key != null ? key.toString() : null;
            }
        }
        RECIPES.add(entry);
        invalidateCache();
        LOGGER.info("[Tamper] 新增配方条目: {} (RECIPES 现有 {} 条)", name, RECIPES.size());

        try {
            getCachedRecipe(entry);

            if (recipeManager != null) {
                LOGGER.info("[Tamper] 开始重建 RecipeManager...");
                rebuildRecipeManager(recipeManager);
                LOGGER.info("[Tamper] RecipeManager 重建完成");
            } else {
                LOGGER.warn("[Tamper] RecipeManager 为 null，跳过实时重建，依赖下次加载");
            }

            if (server != null) {
                if (jeiAddRecipeCallback != null) {
                    TamperRecipe recipe = getCachedRecipeSafe(entry);
                    if (recipe != null) jeiAddRecipeCallback.accept(recipe);
                }
                syncRecipeBook(server);
                broadcastRecipes(server);
                LOGGER.info("[Tamper] 配方书同步与广播完成");
            } else {
                LOGGER.warn("[Tamper] MinecraftServer 为 null，跳过配方书同步与广播");
            }
        } catch (Exception e) {
            LOGGER.error("[Tamper] 添加配方后处理异常: {}", e.getMessage(), e);
        } finally {
            save();
        }
    }

    public static void removeByUuid(String uuid) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        removeByUuid(uuid, server);
    }

    public static void removeByUuid(String uuid, MinecraftServer server) {
        if (uuid == null || uuid.isEmpty()) return;
        int before = RECIPES.size();
        List<RecipeEntry> toRemove = new ArrayList<>();
        for (RecipeEntry e : RECIPES) {
            if (uuid.equals(e.uuid)) {
                toRemove.add(e);
            }
        }
        for (RecipeEntry e : toRemove) {
            TamperRecipe cached = getCachedRecipeSafe(e);
            if (cached != null) {
                if (jeiRemoveRecipeCallback != null) jeiRemoveRecipeCallback.accept(cached);
                RECIPE_CACHE.remove(cached.getId());
            } else {
                try { RECIPE_CACHE.remove(buildRecipeId(e)); } catch (Exception ignored) {}
            }
            RECIPES.remove(e);
            LOGGER.info("[Tamper] 删除配方: {} (uuid: {})", e.name, uuid);
        }
        if (RECIPES.size() < before) {
            invalidateCache();
            save();
            if (server != null) {
                rebuildRecipeManager(server.getRecipeManager());
                broadcastRecipes(server);
            } else {
                rebuildRecipeManager();
                broadcastRecipes();
            }
        }
    }

    public static void removeByName(String name) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        removeByName(name, server);
    }

    public static void removeByName(String name, MinecraftServer server) {
        if (name == null || name.isEmpty()) return;
        int before = RECIPES.size();
        List<RecipeEntry> toRemove = new ArrayList<>();
        for (RecipeEntry e : RECIPES) {
            if (name.equals(e.name)) {
                toRemove.add(e);
            }
        }
        for (RecipeEntry e : toRemove) {
            TamperRecipe cached = getCachedRecipeSafe(e);
            if (cached != null) {
                if (jeiRemoveRecipeCallback != null) jeiRemoveRecipeCallback.accept(cached);
                RECIPE_CACHE.remove(cached.getId());
            } else {
                try { RECIPE_CACHE.remove(buildRecipeId(e)); } catch (Exception ignored) {}
            }
            RECIPES.remove(e);
            LOGGER.info("[Tamper] 删除配方: {} (同名覆盖)", e.name);
        }
        if (RECIPES.size() < before) {
            invalidateCache();
            save();
            if (server != null) {
                rebuildRecipeManager(server.getRecipeManager());
                broadcastRecipes(server);
            } else {
                rebuildRecipeManager();
                broadcastRecipes();
            }
        }
    }

    public static void removeByOutput(ResourceLocation outputId) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        removeByOutput(outputId, server);
    }

    public static void removeByOutput(ResourceLocation outputId, MinecraftServer server) {
        if (outputId == null) return;
        String idStr = outputId.toString();
        int before = RECIPES.size();

        List<RecipeEntry> toRemove = new ArrayList<>();
        for (RecipeEntry entry : RECIPES) {
            if (idStr.equals(entry.outputId)) {
                toRemove.add(entry);
            }
        }

        for (RecipeEntry entry : toRemove) {
            TamperRecipe cached = getCachedRecipeSafe(entry);
            if (cached != null) {
                if (jeiRemoveRecipeCallback != null) jeiRemoveRecipeCallback.accept(cached);
                RECIPE_CACHE.remove(cached.getId());
            } else {
                try { RECIPE_CACHE.remove(buildRecipeId(entry)); } catch (Exception ignored) {}
            }
            RECIPES.remove(entry);
            LOGGER.info("[Tamper] 删除配方: {} (产物: {})", entry.name, idStr);
        }

        if (RECIPES.size() < before) {
            invalidateCache();
            save();
            if (server != null) {
                rebuildRecipeManager(server.getRecipeManager());
                broadcastRecipes(server);
            } else {
                rebuildRecipeManager();
                broadcastRecipes();
            }
        }
    }

    public static void removeByOutput(String outputId) {
        if (outputId == null || outputId.isEmpty()) return;
        ResourceLocation id = ResourceLocation.tryParse(outputId);
        if (id != null) removeByOutput(id);
    }

    public static void removeByItem(ResourceLocation itemId) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        removeByItem(itemId, server);
    }

    public static void removeByItem(ResourceLocation itemId, MinecraftServer server) {
        if (itemId == null) return;
        String idStr = itemId.toString();
        String altIdStr = null;
        if (idStr.startsWith("tamper:gen_block_")) {
            altIdStr = idStr.replace("gen_block_", "gen_item_");
        } else if (idStr.startsWith("tamper:gen_item_")) {
            altIdStr = idStr.replace("gen_item_", "gen_block_");
        }
        int before = RECIPES.size();

        List<RecipeEntry> toRemove = new ArrayList<>();
        for (RecipeEntry entry : RECIPES) {
            boolean shouldRemove = false;
            if (idStr.equals(entry.outputId) || (altIdStr != null && altIdStr.equals(entry.outputId))) {
                shouldRemove = true;
            } else {
                for (String input : entry.inputs) {
                    if (idStr.equals(input) || (altIdStr != null && altIdStr.equals(input))) {
                        shouldRemove = true;
                        break;
                    }
                }
            }
            if (shouldRemove) {
                toRemove.add(entry);
            }
        }

        for (RecipeEntry entry : toRemove) {
            TamperRecipe cached = getCachedRecipeSafe(entry);
            if (cached != null) {
                if (jeiRemoveRecipeCallback != null) jeiRemoveRecipeCallback.accept(cached);
                RECIPE_CACHE.remove(cached.getId());
            } else {
                try { RECIPE_CACHE.remove(buildRecipeId(entry)); } catch (Exception ignored) {}
            }
            RECIPES.remove(entry);
            LOGGER.info("[Tamper] 删除配方: {} (涉及物品: {})", entry.name, idStr);
        }

        if (RECIPES.size() < before) {
            invalidateCache();
            save();
            if (server != null) {
                rebuildRecipeManager(server.getRecipeManager());
                broadcastRecipes(server);
            } else {
                rebuildRecipeManager();
                broadcastRecipes();
            }
        }
    }

    public static void rebuildRecipeManager() {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) return;
        rebuildRecipeManager(server.getRecipeManager());
    }

    @SuppressWarnings("unchecked")
    public static void rebuildRecipeManager(RecipeManager recipeManager) {
        if (recipeManager == null) return;
        try {
            RECIPE_CACHE.clear();

            Map<RecipeType<?>, Map<ResourceLocation, Recipe<?>>> recipes =
                    (Map<RecipeType<?>, Map<ResourceLocation, Recipe<?>>>) RECIPES_FIELD.get(recipeManager);

            if (recipes == null || !isMutableMap(recipes)) {
                recipes = new HashMap<>(recipes != null ? recipes : Map.of());
                for (Map.Entry<RecipeType<?>, Map<ResourceLocation, Recipe<?>>> e : recipes.entrySet()) {
                    e.setValue(new HashMap<>(e.getValue()));
                }
                RECIPES_FIELD.set(recipeManager, recipes);
            }

            Map<ResourceLocation, Recipe<?>> craftingMap = recipes.get(RecipeType.CRAFTING);
            if (craftingMap == null || !isMutableMap(craftingMap)) {
                craftingMap = new HashMap<>(craftingMap != null ? craftingMap : Map.of());
                recipes.put(RecipeType.CRAFTING, craftingMap);
            }
            // 关键修复：只移除 Tamper 动态注入的配方（id 以 recipe_ 开头）。
            // 绝不能按整个命名空间清除——tamper:tamper_code / tamper_crafting_table
            // 等数据包配方同处该命名空间，会被一并抹除（JEI 不可见且无法合成）
            craftingMap.entrySet().removeIf(e -> e.getKey().getNamespace().equals(Tamper.MOD_ID)
                    && e.getKey().getPath().startsWith("recipe_"));

            Map<ResourceLocation, Recipe<?>> byName =
                    (Map<ResourceLocation, Recipe<?>>) BY_NAME_FIELD.get(recipeManager);

            if (byName == null || !isMutableMap(byName)) {
                byName = new HashMap<>(byName != null ? byName : Map.of());
                BY_NAME_FIELD.set(recipeManager, byName);
            }
            byName.entrySet().removeIf(e -> e.getKey().getNamespace().equals(Tamper.MOD_ID)
                    && e.getKey().getPath().startsWith("recipe_"));

            for (RecipeEntry entry : RECIPES) {
                TamperRecipe recipe = getCachedRecipeSafe(entry);
                if (recipe == null) continue;
                craftingMap.put(recipe.getId(), recipe);
                byName.put(recipe.getId(), recipe);
            }

            LOGGER.info("[Tamper] RecipeManager 已重建: {} 条有效配方", RECIPES.size());
            // 注入改变了活动配方表，外部模组（Essence 等）必须重建它们的索引。
            notifyRecipesChanged();
        } catch (Exception e) {
            LOGGER.error("[Tamper] 重建 RecipeManager 失败", e);
        }
    }

    public static void injectAllToRecipeManager() {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) return;
        injectAllToRecipeManager(server.getRecipeManager());
    }

    public static void injectAllToRecipeManager(RecipeManager recipeManager) {
        if (recipeManager == null) return;
        rebuildRecipeManager(recipeManager);
        LOGGER.info("[Tamper] 已向 RecipeManager 注入 {} 条配方", RECIPES.size());
    }

    @Deprecated
    public static TamperRecipe entryToRecipe(RecipeEntry entry) {
        return getCachedRecipe(entry);
    }

    public static ItemStack findMatch(Container inputs) {
        outer:
        for (RecipeEntry recipe : RECIPES) {
            for (int i = 0; i < 9; i++) {
                ItemStack input = inputs.getItem(i);
                String expected = recipe.inputs[i];

                if (expected == null || expected.isEmpty()) {
                    if (!input.isEmpty()) continue outer;
                } else {
                    if (input.isEmpty()) continue outer;
                    ResourceLocation id = ForgeRegistries.ITEMS.getKey(input.getItem());
                    if (id == null || !id.toString().equals(expected)) continue outer;
                }
            }
            if (recipe.outputId == null || recipe.outputId.isEmpty()) continue;
            ResourceLocation outId = ResourceLocation.tryParse(recipe.outputId);
            if (outId == null) continue;
            var item = ForgeRegistries.ITEMS.getValue(outId);
            if (item == null) continue;
            return new ItemStack(item, Math.max(1, recipe.outputCount));
        }
        return ItemStack.EMPTY;
    }

    public static List<RecipeEntry> getRecipes() {
        return new ArrayList<>(RECIPES);
    }

    public static List<ResourceLocation> getRecipeIds() {
        List<ResourceLocation> ids = new ArrayList<>();
        for (RecipeEntry entry : RECIPES) {
            ids.add(buildRecipeId(entry));
        }
        return ids;
    }

    private static void broadcastRecipes() {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null || server.getPlayerList() == null) {
            LOGGER.warn("[Tamper] broadcastRecipes: server 或 playerList 为 null");
            return;
        }
        broadcastRecipes(server);
    }

    public static void broadcastRecipes(MinecraftServer server) {
        if (server == null || server.getPlayerList() == null) {
            LOGGER.warn("[Tamper] broadcastRecipes: server 或 playerList 为 null");
            return;
        }
        List<RecipeEntry> snapshot = new ArrayList<>(RECIPES);
        LOGGER.info("[Tamper] 广播配方同步包: {} 条配方", snapshot.size());
        TamperNetwork.SyncRecipesPacket packet = new TamperNetwork.SyncRecipesPacket(snapshot);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.connection == null || player.connection.connection == null) continue;
            TamperNetwork.CHANNEL.sendTo(packet, player.connection.connection, net.minecraftforge.network.NetworkDirection.PLAY_TO_CLIENT);
        }
    }

    public static void syncRecipeBookForPlayer(ServerPlayer player) {
        if (player == null) return;
        ServerRecipeBook book = player.getRecipeBook();
        int added = 0;
        for (RecipeEntry entry : RECIPES) {
            TamperRecipe recipe = getCachedRecipeSafe(entry);
            if (recipe == null) continue;
            try {
                book.remove(recipe);
            } catch (Exception e) {
                LOGGER.debug("[Tamper] RecipeBook.remove 失败: {}", e.getMessage());
            }
        }
        for (RecipeEntry entry : RECIPES) {
            TamperRecipe recipe = getCachedRecipeSafe(entry);
            if (recipe == null) continue;
            try {
                book.add(recipe);
                added++;
            } catch (Exception e) {
                LOGGER.debug("[Tamper] RecipeBook.add 失败: {}", e.getMessage());
            }
        }
        LOGGER.info("[Tamper] 已向玩家 {} 的 RecipeBook 添加 {} 条配方", player.getName().getString(), added);
        try {
            book.sendInitialRecipeBook(player);
            LOGGER.info("[Tamper] 已发送 InitialRecipeBook 到玩家 {}", player.getName().getString());
        } catch (Exception e) {
            LOGGER.error("[Tamper] 发送配方初始状态失败: {}", e.getMessage());
        }
    }

    public static void syncRecipeBook(MinecraftServer server) {
        if (server == null) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            syncRecipeBookForPlayer(player);
        }
    }

    private static boolean isMutableMap(Map<?, ?> map) {
        if (map == null) return true;
        String name = map.getClass().getName();
        return !name.contains("Immutable")
                && !name.contains("Unmodifiable")
                && !name.startsWith("java.util.Collections$")
                && !name.startsWith("java.util.ImmutableCollections");
    }
}