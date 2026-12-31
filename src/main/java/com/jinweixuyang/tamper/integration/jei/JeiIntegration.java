package com.jinweixuyang.tamper.integration.jei;


import com.jinweixuyang.tamper.TamperGeneratedPool;
import com.jinweixuyang.tamper.TamperRecipe;
import com.jinweixuyang.tamper.TamperRecipeManager;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * JEI 纯反射集成 — 运行时动态添加/隐藏物品和配方。
 *
 * 不依赖任何 JEI API 类（编译期零 import），完全通过反射操作。
 * 避免 mezz.jei.api 包冲突导致的 ResolutionException。
 *
 * 关键设计：
 * 1. JEI 每次进入世界 / /reload 都会重建 IJeiRuntime——本类每 40 tick 检测
 *    runtime 引用是否变化，变化则重新初始化并全量重同步（否则 add/remove
 *    会打进已废弃的旧 runtime，表现为"JEI 不同步"）。
 * 2. 所有 JEI 操作都切到客户端线程执行（JEI 对象是客户端状态）。
 * 3. JEI 15.x 的 hiddenRecipes 是 Collections.newSetFromMap(new IdentityHashMap<>())
 *    ——【按实例身份匹配，完全无视 equals/hashCode】。因此：
 *    a) 隐藏目标必须用 addByIdentity 收集，绝不能用 List.contains（equals）去重。
 *       TamperRecipe 按 id 重写了 equals，contains 会把 JEI 实际显示的实例误判为
 *       "已存在"而跳过，导致 hidden 集合只收到 JEI 从未持有的实例 —— 删除后
 *       JEI 依旧显示（"删除配方 JEI 不同步"的根因）；
 *    b) 隐藏/恢复一律用 createRecipeLookup 按配方 id 解析 JEI 实际持有的实例。
 * 4. JEI 未就绪时的同步请求不再静默丢弃：记录 pendingFullSync，待 runtime
 *    就绪/重建后补一次全量差量同步（删除类操作由此保证最终一致）。
 */
@Mod.EventBusSubscriber(modid = "tamper", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public class JeiIntegration {
    private static final Logger LOGGER = LoggerFactory.getLogger(JeiIntegration.class);

    // === 可能存在的 JEI Internal 类路径（按优先级尝试）===
    private static final String[] INTERNAL_CLASSES = {
            "mezz.jei.common.Internal",
            "mezz.jei.forge.Internal",
            "mezz.jei.Internal"
    };

    // === 缓存的反射成员 ===
    private static boolean initialized = false;
    private static boolean jeiAvailable = false;
    private static int retryCount = 0;
    private static int retryInterval = 20;      // 初始检测间隔：20 ticks (1秒)
    private static final int MAX_INTERVAL = 600; // 最大间隔：600 ticks (30秒)
    private static final int MAX_RETRIES = 12000;
    private static int tickCounter = 0;

    /**
     * 关键修复：JEI 未就绪时被丢弃的同步请求标记。
     * 原实现中 syncAllRecipes / removeRecipe / addRecipe 在 JEI 未就绪时直接
     * return —— 删除配方的隐藏请求被静默丢弃且永不重试，JEI 中残留已删除配方。
     * 现在置此标记，在 runtime 就绪 / 重建后补一次全量差量同步。
     */
    private static volatile boolean pendingFullSync = false;

    private static Object runtime; // IJeiRuntime
    private static Method showIngredientMethod;
    private static Method hideIngredientMethod;
    private static Method addIngredientsAtRuntimeMethod; // IIngredientManager
    private static Method removeIngredientsAtRuntimeMethod; // IIngredientManager
    private static Method addRecipesMethod;
    private static Method hideRecipesMethod;
    private static Method unhideRecipesMethod; // JEI 15.x 存在；旧版本可能为 null
    private static Method getIngredientVisibilityMethod;
    private static Method getRecipeManagerMethod;
    private static Method getIngredientManagerMethod; // IJeiRuntime.getIngredientManager()
    private static Object recipeTypeCrafting;
    private static Object ingredientTypeItemStack;

    /** 当前在 JEI 中可见的配方（id → 实例）。注意：实例仅作记录，JEI 实际显示
     *  的可能是另一个对象（见下），一切显示/隐藏操作以按 id 查到的真实实例为准。 */
    private static final Map<String, CraftingRecipe> jeiKnownRecipes = new ConcurrentHashMap<>();
    /** 我们主动隐藏的配方（id → 被隐藏的实例列表）。
     *  JEI 15.x 的 hiddenRecipes 基于 IdentityHashMap（按实例身份匹配），
     *  JEI 进世界时自行从客户端 RecipeManager 加载的实例与我们手中的实例不是
     *  同一对象，只隐藏我方实例 = 无效隐藏（日志成功但界面还在）。
     *  因此删除时必须用 createRecipeLookup 按 id 查出 JEI 实际显示的实例一并隐藏，
     *  并记录全部实例供 unhideRecipes 精确恢复。 */
    private static final Map<String, List<CraftingRecipe>> jeiHiddenRecipes = new ConcurrentHashMap<>();

    // === 反射缓存：避免每次 tick 都进行 Class.forName 和 Method/Field 查找 ===
    private static final Map<String, Class<?>> CLASS_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, Method> METHOD_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, Field> FIELD_CACHE = new ConcurrentHashMap<>();

    // ========== 检测与初始化 ==========

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.START) return;

        if (initialized) {
            // 关键修复：JEI runtime 在进世界 / /reload 后会重建，
            // 定期检测引用是否失效，否则后续 add/remove 全部无效
            if (++tickCounter % 40 != 0) return;
            Object current = probeRuntime();
            if (current == null) {
                // 已退出世界：回到待检测状态，等待下次进入
                initialized = false;
                jeiAvailable = false;
                runtime = null;
                jeiKnownRecipes.clear();
                jeiHiddenRecipes.clear();
                retryCount = 0;
                retryInterval = 20;
                LOGGER.info("[Tamper] JEI runtime 已失效，等待重新检测");
            } else if (current != runtime) {
                LOGGER.info("[Tamper] 检测到 JEI runtime 已重建，重新初始化");
                runtime = current;
                try {
                    initReflection();
                } catch (Exception e) {
                    LOGGER.warn("[Tamper] JEI 反射重新初始化失败: {}", e.toString());
                }
                // JEI 重建时会自动从客户端 RecipeManager 加载配方，但存在时序竞争
                // （JEI 加载可能先于客户端注入）——用 JEI 自身查询校准，漏的补添加
                reconcileKnownRecipes();
                syncAllActivatedItems();
                flushPendingFullSync("runtime 重建");
            }
            return;
        }

        retryCount++;
        if (retryCount > MAX_RETRIES) {
            initialized = true;
            jeiAvailable = false;
            LOGGER.info("[Tamper] JEI 检测超时（{} 次重试），跳过集成", MAX_RETRIES);
            return;
        }

        // 指数退避：首次 20 ticks，之后翻倍，最大 600 ticks (30秒)
        if (retryCount % retryInterval != 1) return;

        try {
            Object rt = probeRuntime();
            if (rt != null) {
                runtime = rt;
                initReflection();
                initialized = true;
                jeiAvailable = true;
                // 主动注入回调到主逻辑，避免 Tamper 主类直接引用 JeiIntegration
                TamperRecipeManager.jeiAddRecipeCallback = JeiIntegration::addRecipe;
                TamperRecipeManager.jeiRemoveRecipeCallback = JeiIntegration::removeRecipe;
                TamperGeneratedPool.jeiShowItemCallback = JeiIntegration::showItem;
                TamperGeneratedPool.jeiHideItemCallback = JeiIntegration::hideItem;
                // 同 runtime 重建：校准可见集合，漏加载的补添加（不盲目标记，
                // 否则会出现"已存在，跳过添加"但 JEI 里其实没有的情况）
                reconcileKnownRecipes();
                syncAllActivatedItems();
                flushPendingFullSync("初始化就绪");
                LOGGER.info("[Tamper] JEI 集成已就绪！（可见配方 {} 条）", jeiKnownRecipes.size());
            } else {
                retryInterval = Math.min(MAX_INTERVAL, retryInterval * 2);
                LOGGER.debug("[Tamper] JEI 未就绪，下次检测间隔: {} ticks", retryInterval);
            }
        } catch (Exception e) {
            LOGGER.warn("[Tamper] JEI 检测异常: {}", e.toString());
            retryInterval = Math.min(MAX_INTERVAL, retryInterval * 2);
        }
    }

    /** 补执行 JEI 未就绪期间被暂存的全量同步（删除/新增的最终一致性保证）。 */
    private static void flushPendingFullSync(String reason) {
        if (pendingFullSync) {
            pendingFullSync = false;
            LOGGER.info("[Tamper] JEI {}，补执行暂存的配方全量同步", reason);
            syncAllRecipes();
        }
    }

    /** 探测当前 JEI runtime（结果可能为 null）。缓存命中后开销极小，可用于定期轮询。 */
    private static Object probeRuntime() {
        for (String className : INTERNAL_CLASSES) {
            Class<?> internalClass = getCachedClass(className);
            if (internalClass == null) continue;

            Method getRuntimeMethod = getCachedMethod(internalClass, "getRuntime");
            if (getRuntimeMethod != null) {
                try {
                    getRuntimeMethod.setAccessible(true);
                    Object rt = getRuntimeMethod.invoke(null);
                    if (rt != null) return rt;
                } catch (Exception ignored) {}
            }

            Field runtimeField = getCachedField(internalClass, "runtime");
            if (runtimeField != null) {
                try {
                    runtimeField.setAccessible(true);
                    Object rt = runtimeField.get(null);
                    if (rt != null) return rt;
                } catch (Exception ignored) {}
            }

            Field jeiRuntimeField = getCachedField(internalClass, "jeiRuntime");
            if (jeiRuntimeField != null) {
                try {
                    jeiRuntimeField.setAccessible(true);
                    Object rt = jeiRuntimeField.get(null);
                    if (rt != null) return rt;
                } catch (Exception ignored) {}
            }
        }
        return null;
    }

    // ========== 反射缓存辅助方法 ==========

    private static Class<?> getCachedClass(String className) {
        return CLASS_CACHE.computeIfAbsent(className, k -> {
            try {
                return Class.forName(k);
            } catch (ClassNotFoundException e) {
                return null;
            }
        });
    }

    private static Method getCachedMethod(Class<?> clazz, String methodName) {
        String key = clazz.getName() + "#" + methodName;
        return METHOD_CACHE.computeIfAbsent(key, k -> {
            for (Method m : clazz.getMethods()) {
                if (m.getName().equals(methodName)) {
                    m.setAccessible(true);
                    return m;
                }
            }
            for (Method m : clazz.getDeclaredMethods()) {
                if (m.getName().equals(methodName)) {
                    m.setAccessible(true);
                    return m;
                }
            }
            return null;
        });
    }

    private static Field getCachedField(Class<?> clazz, String fieldName) {
        String key = clazz.getName() + "." + fieldName;
        return FIELD_CACHE.computeIfAbsent(key, k -> {
            try {
                Field f = clazz.getDeclaredField(fieldName);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException e) {
                return null;
            }
        });
    }

    private static void initReflection() throws Exception {
        Class<?> runtimeClass = runtime.getClass();

        // IJeiRuntime.getIngredientVisibility()
        getIngredientVisibilityMethod = getCachedMethod(runtimeClass, "getIngredientVisibility");
        Object ingredientVisibility = getIngredientVisibilityMethod.invoke(runtime);
        Class<?> ivClass = ingredientVisibility.getClass();
        showIngredientMethod = getCachedMethod(ivClass, "showIngredient");
        hideIngredientMethod = getCachedMethod(ivClass, "hideIngredient");

        // IJeiRuntime.getIngredientManager() — 关键：用于运行时添加/移除物品
        try {
            getIngredientManagerMethod = getCachedMethod(runtimeClass, "getIngredientManager");
            Object ingredientManager = getIngredientManagerMethod.invoke(runtime);
            Class<?> imClass = ingredientManager.getClass();
            addIngredientsAtRuntimeMethod = getCachedMethod(imClass, "addIngredientsAtRuntime");
            removeIngredientsAtRuntimeMethod = getCachedMethod(imClass, "removeIngredientsAtRuntime");
            LOGGER.info("[Tamper] IIngredientManager 方法已缓存");
        } catch (Exception e) {
            LOGGER.warn("[Tamper] IJeiRuntime.getIngredientManager() 不存在，无法运行时添加物品");
        }

        // IJeiRuntime.getRecipeManager()
        getRecipeManagerMethod = getCachedMethod(runtimeClass, "getRecipeManager");
        Object recipeManager = getRecipeManagerMethod.invoke(runtime);
        Class<?> rmClass = recipeManager.getClass();
        addRecipesMethod = getCachedMethod(rmClass, "addRecipes");
        hideRecipesMethod = getCachedMethod(rmClass, "hideRecipes");
        unhideRecipesMethod = getCachedMethod(rmClass, "unhideRecipes");
        if (unhideRecipesMethod == null) {
            LOGGER.warn("[Tamper] JEI 无 unhideRecipes 方法（版本过旧？），配方删除后本次会话内无法恢复显示");
        }

        // RecipeType.CRAFTING
        Class<?> recipeTypeClass = getCachedClass("mezz.jei.api.recipe.RecipeType");
        recipeTypeCrafting = findRecipeTypeCrafting(recipeTypeClass);

        // VanillaTypes.ITEM_STACK
        Class<?> vanillaTypesClass = getCachedClass("mezz.jei.api.constants.VanillaTypes");
        Field itemStackField = getCachedField(vanillaTypesClass, "ITEM_STACK");
        ingredientTypeItemStack = itemStackField.get(null);

        LOGGER.info("[Tamper] JEI 反射初始化完成");
    }

    /** 多路径获取 RecipeType.CRAFTING */
    private static Object findRecipeTypeCrafting(Class<?> recipeTypeClass) throws Exception {
        Field f = getCachedField(recipeTypeClass, "CRAFTING");
        if (f != null) {
            Object rt = f.get(null);
            if (rt != null) {
                LOGGER.info("[Tamper] 通过 RecipeType.CRAFTING 字段获取");
                return rt;
            }
        }

        Method createMethod = getCachedMethod(recipeTypeClass, "create");
        if (createMethod != null) {
            Object rt = createMethod.invoke(null, "minecraft", "crafting", CraftingRecipe.class);
            if (rt != null) {
                LOGGER.info("[Tamper] 通过 RecipeType.create() 创建 CRAFTING");
                return rt;
            }
        }

        throw new RuntimeException("无法获取 RecipeType.CRAFTING");
    }

    /**
     * 关键修复：按【实例身份】向隐藏目标列表添加元素。
     * JEI 的 hiddenRecipes 是 IdentityHashMap 驱动的 Set —— 按 == 匹配。
     * 原先使用的 List.contains 走的是 equals，而 TamperRecipe 按 id 重写了 equals：
     * JEI 实际显示的实例（id 相同但非同一对象）被 contains 误判为"已存在"而跳过，
     * 结果 hidden 集合只收到 JEI 从未持有的实例，界面上的配方安然无恙 ——
     * 这正是"删除配方后 JEI 不同步"的根因。此处必须以 == 去重，宁多勿漏。
     */
    private static void addByIdentity(List<CraftingRecipe> list, CraftingRecipe r) {
        if (r == null) return;
        for (CraftingRecipe e : list) {
            if (e == r) return;
        }
        list.add(r);
    }

    // ========== 公共 API ==========

    public static boolean isAvailable() {
        return jeiAvailable;
    }

    /** 在 JEI 中添加物品（使用 IIngredientManager.addIngredientsAtRuntime） */
    public static void showItem(ItemStack stack) {
        if (!jeiAvailable) return;
        try {
            if (addIngredientsAtRuntimeMethod != null && getIngredientManagerMethod != null) {
                Object ingredientManager = getIngredientManagerMethod.invoke(runtime);
                addIngredientsAtRuntimeMethod.invoke(
                        ingredientManager,
                        ingredientTypeItemStack,
                        Collections.singletonList(stack.copy())
                );
                LOGGER.info("[Tamper] JEI addIngredientsAtRuntime: {}", stack.getItem());
            }
            if (showIngredientMethod != null) {
                showIngredientMethod.invoke(
                        getIngredientVisibilityMethod.invoke(runtime),
                        ingredientTypeItemStack,
                        stack.copy()
                );
            }
        } catch (Exception e) {
            LOGGER.debug("[Tamper] JEI showItem 失败: {}", e.getMessage());
        }
    }

    /** 在 JEI 中移除物品（使用 IIngredientManager.removeIngredientsAtRuntime） */
    public static void hideItem(ItemStack stack) {
        if (!jeiAvailable) return;
        try {
            if (removeIngredientsAtRuntimeMethod != null && getIngredientManagerMethod != null) {
                Object ingredientManager = getIngredientManagerMethod.invoke(runtime);
                removeIngredientsAtRuntimeMethod.invoke(
                        ingredientManager,
                        ingredientTypeItemStack,
                        Collections.singletonList(stack.copy())
                );
                LOGGER.info("[Tamper] JEI removeIngredientsAtRuntime: {}", stack.getItem());
            }

            if (hideIngredientMethod != null && getIngredientVisibilityMethod != null) {
                hideIngredientMethod.invoke(
                        getIngredientVisibilityMethod.invoke(runtime),
                        ingredientTypeItemStack,
                        stack.copy()
                );
                LOGGER.info("[Tamper] JEI hideIngredient: {}", stack.getItem());
            }
        } catch (Exception e) {
            LOGGER.warn("[Tamper] JEI hideItem 失败: {} | {}", e.getClass().getName(), e.getMessage(), e);
        }
    }

    /** 在 JEI 中添加配方（切到客户端线程执行）。
     *  曾被隐藏的配方必须按隐藏时的真实实例 unhide——addRecipes 会拒绝黑名单中的实例，
     *  且隐藏按实例身份匹配，unhide 新实例并不能解除旧实例的黑名单。 */
    public static void addRecipe(TamperRecipe recipe) {
        if (recipe == null) return;
        if (!jeiAvailable || addRecipesMethod == null) {
            // 关键修复：不再静默丢弃，待 JEI 就绪后由差量全量同步补添加
            pendingFullSync = true;
            return;
        }
        Minecraft.getInstance().execute(() -> {
            if (!jeiAvailable || runtime == null) {
                pendingFullSync = true;
                return;
            }
            String idStr = recipe.getId().toString();
            try {
                Object rm = getRecipeManagerMethod.invoke(runtime);
                // 1) 有我方隐藏记录 → 按真实实例全部 unhide
                List<CraftingRecipe> hidden = jeiHiddenRecipes.remove(idStr);
                if (hidden != null && !hidden.isEmpty() && unhideRecipesMethod != null) {
                    unhideRecipesMethod.invoke(rm, recipeTypeCrafting, hidden);
                }
                // 2) 以 JEI 实际可见性为准：已可见则跳过（避免重复条目），
                //    仍不可见才 addRecipes
                if (isRecipeVisible(rm, idStr)) {
                    jeiKnownRecipes.put(idStr, recipe);
                    LOGGER.info("[Tamper] JEI 配方已可见（恢复/已存在）: {}", recipe.getId());
                    return;
                }
                addRecipesMethod.invoke(rm, recipeTypeCrafting, List.of(recipe));
                jeiKnownRecipes.put(idStr, recipe);
                LOGGER.info("[Tamper] JEI 已添加配方: {}", recipe.getId());
            } catch (Exception e) {
                LOGGER.warn("[Tamper] JEI addRecipe 失败: {}", e.toString());
            }
        });
    }

    /** 在 JEI 中隐藏配方（切到客户端线程执行）。
     *  关键：JEI 的 hideRecipes 按实例身份匹配（IdentityHashMap），必须隐藏
     *  JEI 实际持有的实例——它可能是 JEI 自行从客户端 RecipeManager 加载的
     *  （进世界 / /reload 时），也可能是本次会话 addRecipes 的我方实例，
     *  用 addByIdentity 全部收入，绝不因 equals 去重而漏掉真实显示实例。 */
    public static void removeRecipe(TamperRecipe recipe) {
        if (recipe == null) return;
        if (!jeiAvailable || hideRecipesMethod == null) {
            // 关键修复：不再静默丢弃，待 JEI 就绪后由差量全量同步补隐藏
            pendingFullSync = true;
            return;
        }
        Minecraft.getInstance().execute(() -> {
            if (!jeiAvailable || runtime == null) {
                pendingFullSync = true;
                return;
            }
            String idStr = recipe.getId().toString();
            CraftingRecipe known = jeiKnownRecipes.remove(idStr);
            try {
                Object rm = getRecipeManagerMethod.invoke(runtime);
                List<CraftingRecipe> targets = new ArrayList<>();
                addByIdentity(targets, recipe); // 调用方实例（动态添加场景下可能就是它）
                addByIdentity(targets, known);  // 我方记录的实例
                for (CraftingRecipe displayed : fetchDisplayedInstances(rm, Collections.singleton(idStr))
                        .getOrDefault(idStr, Collections.emptyList())) {
                    // 关键修复：按身份添加。JEI 实际显示的实例必须进入隐藏集合
                    addByIdentity(targets, displayed);
                }
                hideRecipesMethod.invoke(rm, recipeTypeCrafting, targets);
                jeiHiddenRecipes.put(idStr, targets);
                // 校验：隐藏后仍可见则告警（诊断用）
                if (isRecipeVisible(rm, idStr)) {
                    LOGGER.warn("[Tamper] JEI 隐藏后配方仍可见: {}（隐藏目标 {} 个实例）", idStr, targets.size());
                } else {
                    LOGGER.info("[Tamper] JEI 已隐藏配方: {}（{} 个实例）", recipe.getId(), targets.size());
                }
            } catch (Exception e) {
                LOGGER.warn("[Tamper] JEI removeRecipe 失败: {}", e.toString());
            }
        });
    }

    // ========== 批量同步 ==========

    private static void syncAllActivatedItems() {
        for (var entry : TamperGeneratedPool.getAllActivated().entrySet()) {
            int idx = entry.getKey();
            var info = entry.getValue();
            ItemStack stack = makeStack(idx, info.isBlock);
            if (!stack.isEmpty()) showItem(stack);
        }
    }

    /**
     * 全量刷新 JEI 配方（差量语义，切到客户端线程）：
     *  - 已不在当前列表的 → 按 id 解析 JEI 实际显示实例并 hideRecipes；
     *  - 隐藏集合中重新出现的 → 按记录实例 unhideRecipes；
     *  - 当前列表中 JEI 实际不可见的 → addRecipes；
     * 已可见且仍在列表中的不动（避免重复条目与黑名单陷阱）。
     * 收到服务端配方广播时调用。
     */
    public static void syncAllRecipes() {
        if (!jeiAvailable || runtime == null) {
            // 关键修复：不再静默丢弃——记录待同步，待 runtime 就绪/重建后补执行
            pendingFullSync = true;
            LOGGER.info("[Tamper] JEI 尚未就绪，配方同步已暂存（pendingFullSync）");
            return;
        }
        Minecraft.getInstance().execute(() -> {
            if (!jeiAvailable || runtime == null) {
                pendingFullSync = true;
                return;
            }
            try {
                Object rm = getRecipeManagerMethod.invoke(runtime);
                List<TamperRecipe> current = TamperRecipeManager.getAllCachedRecipes();
                Map<String, TamperRecipe> currentById = new LinkedHashMap<>();
                for (TamperRecipe r : current) {
                    currentById.put(r.getId().toString(), r);
                }

                // 一次性查出相关 id 在 JEI 中实际可见的实例（本次操作前的快照）
                java.util.Set<String> interested = new java.util.HashSet<>(currentById.keySet());
                interested.addAll(jeiKnownRecipes.keySet());
                interested.addAll(jeiHiddenRecipes.keySet());
                Map<String, List<CraftingRecipe>> displayed = interested.isEmpty()
                        ? Collections.emptyMap()
                        : fetchDisplayedInstances(rm, interested);

                int hideCount = 0, unhideCount = 0, addCount = 0;

                // 1) 隐藏：已知可见但已不在当前列表中的（隐藏 JEI 实际显示实例）
                var it = jeiKnownRecipes.entrySet().iterator();
                while (it.hasNext()) {
                    var e = it.next();
                    String id = e.getKey();
                    if (currentById.containsKey(id)) continue;
                    it.remove();
                    List<CraftingRecipe> targets = new ArrayList<>();
                    // 关键修复：按实例身份收集，绝不因 equals 去重漏掉真实显示实例
                    addByIdentity(targets, e.getValue());
                    for (CraftingRecipe d : displayed.getOrDefault(id, Collections.emptyList())) {
                        addByIdentity(targets, d);
                    }
                    if (hideRecipesMethod != null) {
                        hideRecipesMethod.invoke(rm, recipeTypeCrafting, targets);
                    }
                    jeiHiddenRecipes.put(id, targets);
                    hideCount++;
                }

                // 1b) 兜底：JEI 中仍可见、但既不在当前列表也不在已知/隐藏集合中的孤儿
                for (var e : displayed.entrySet()) {
                    String id = e.getKey();
                    if (currentById.containsKey(id) || jeiHiddenRecipes.containsKey(id)) continue;
                    if (hideRecipesMethod != null) {
                        hideRecipesMethod.invoke(rm, recipeTypeCrafting, e.getValue());
                    }
                    jeiHiddenRecipes.put(id, new ArrayList<>(e.getValue()));
                    hideCount++;
                }

                // 2) 恢复：隐藏集合中重新出现的（按记录的真实实例 unhide）
                var hit = jeiHiddenRecipes.entrySet().iterator();
                while (hit.hasNext()) {
                    var e = hit.next();
                    if (!currentById.containsKey(e.getKey())) continue;
                    hit.remove();
                    if (unhideRecipesMethod != null && !e.getValue().isEmpty()) {
                        unhideRecipesMethod.invoke(rm, recipeTypeCrafting, e.getValue());
                    }
                    jeiKnownRecipes.put(e.getKey(), currentById.get(e.getKey()));
                    unhideCount++;
                }

                // 3) 新增：当前列表中仍不可见的（unhide 过的已在上面标记，快照中
                //    已可见的说明 JEI 自行加载过，均跳过；真正缺失的才 addRecipes）
                List<CraftingRecipe> toAdd = new ArrayList<>();
                for (var e : currentById.entrySet()) {
                    String id = e.getKey();
                    if (jeiKnownRecipes.containsKey(id)) continue;
                    jeiKnownRecipes.put(id, e.getValue());
                    if (!displayed.getOrDefault(id, Collections.emptyList()).isEmpty()) continue;
                    toAdd.add(e.getValue());
                }
                if (!toAdd.isEmpty() && addRecipesMethod != null) {
                    addRecipesMethod.invoke(rm, recipeTypeCrafting, toAdd);
                    addCount = toAdd.size();
                }

                LOGGER.info("[Tamper] JEI 配方差量同步完成: 可见 {} 条（隐藏 {} / 恢复 {} / 新增 {}）",
                        jeiKnownRecipes.size(), hideCount, unhideCount, addCount);
            } catch (Exception e) {
                LOGGER.warn("[Tamper] JEI 配方全量刷新失败: {}", e.toString());
            }
        });
    }

    /**
     * 从 JEI 当前可见列表中，按配方 id 找出 JEI 实际显示的实例。
     * JEI 的隐藏/显示按实例身份匹配，只有这些实例才是 hideRecipes 的有效目标。
     * 返回 id → 实例列表（同一 id 理论上可能注册多个实例）。
     */
    private static Map<String, List<CraftingRecipe>> fetchDisplayedInstances(Object rm, java.util.Set<String> ids) throws Exception {
        Method createLookup = getCachedMethod(rm.getClass(), "createRecipeLookup");
        if (createLookup == null) return Collections.emptyMap();
        Object lookup = createLookup.invoke(rm, recipeTypeCrafting);
        Method getMethod = getCachedMethod(lookup.getClass(), "get");
        if (getMethod == null) return Collections.emptyMap();
        Object stream = getMethod.invoke(lookup);
        Map<String, List<CraftingRecipe>> result = new LinkedHashMap<>();
        ((java.util.stream.Stream<?>) stream).forEach(r -> {
            if (r instanceof CraftingRecipe cr) {
                String rid = cr.getId().toString();
                if (ids.contains(rid)) {
                    result.computeIfAbsent(rid, k -> new ArrayList<>()).add(cr);
                }
            }
        });
        return result;
    }

    /** 查询指定 id 当前在 JEI 中是否实际可见（以 JEI 自己的 lookup 为准）。 */
    private static boolean isRecipeVisible(Object rm, String idStr) {
        try {
            return !fetchDisplayedInstances(rm, Collections.singleton(idStr)).isEmpty();
        } catch (Exception e) {
            LOGGER.debug("[Tamper] JEI 可见性查询失败: {}", e.toString());
            return false;
        }
    }

    /**
     * 通过 JEI 自己的 createRecipeLookup 查询当前实际可见的配方 id 集合。
     * 返回 null 表示该 API 不可用（回退为盲目标记）。
     */
    private static java.util.Set<String> fetchVisibleRecipeIds() {
        try {
            Object rm = getRecipeManagerMethod.invoke(runtime);
            Method createLookup = getCachedMethod(rm.getClass(), "createRecipeLookup");
            if (createLookup == null) return null;
            Object lookup = createLookup.invoke(rm, recipeTypeCrafting);
            Method getMethod = getCachedMethod(lookup.getClass(), "get");
            if (getMethod == null) return null;
            Object stream = getMethod.invoke(lookup);
            java.util.Set<String> ids = new java.util.HashSet<>();
            ((java.util.stream.Stream<?>) stream).forEach(r -> {
                if (r instanceof CraftingRecipe cr) {
                    ids.add(cr.getId().toString());
                }
            });
            return ids;
        } catch (Exception e) {
            LOGGER.debug("[Tamper] JEI createRecipeLookup 不可用: {}", e.toString());
            return null;
        }
    }

    /**
     * 初始化 / runtime 重建后的可见性校准：
     * 以 JEI 实际可见列表为准填充可见集合；当前列表中未被 JEI 加载到的
     * （时序竞争）立即补 addRecipes。避免盲目标记导致的"已存在跳过"假同步。
     */
    private static void reconcileKnownRecipes() {
        try {
            List<TamperRecipe> current = TamperRecipeManager.getAllCachedRecipes();
            java.util.Set<String> visible = fetchVisibleRecipeIds();
            jeiKnownRecipes.clear();
            jeiHiddenRecipes.clear();
            List<CraftingRecipe> missing = new ArrayList<>();
            for (TamperRecipe r : current) {
                String id = r.getId().toString();
                if (visible != null && !visible.contains(id)) {
                    missing.add(r);
                } else {
                    jeiKnownRecipes.put(id, r);
                }
            }
            if (!missing.isEmpty() && addRecipesMethod != null) {
                Object rm = getRecipeManagerMethod.invoke(runtime);
                addRecipesMethod.invoke(rm, recipeTypeCrafting, missing);
                for (CraftingRecipe r : missing) {
                    jeiKnownRecipes.put(r.getId().toString(), r);
                }
                LOGGER.info("[Tamper] JEI 漏加载配方已补添加: {} 条", missing.size());
            }
        } catch (Exception e) {
            LOGGER.warn("[Tamper] JEI 配方可见性校准失败: {}", e.toString());
        }
    }

    private static ItemStack makeStack(int index, boolean isBlock) {
        try {
            if (isBlock && index < TamperGeneratedPool.BLOCK_POOL_SIZE) {
                return new ItemStack(TamperGeneratedPool.BLOCKS.get(index).get().asItem());
            } else {
                return new ItemStack(TamperGeneratedPool.ITEMS.get(index).get());
            }
        } catch (Exception e) {
            return ItemStack.EMPTY;
        }
    }
}
