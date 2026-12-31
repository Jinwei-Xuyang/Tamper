package com.jinweixuyang.tamper.api;

import com.jinweixuyang.tamper.Tamper;
import com.jinweixuyang.tamper.TamperGeneratedPool;
import com.jinweixuyang.tamper.TamperRecipeManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 篡改者（Tamper）对外稳定接口。
 *
 * <p>这个类是给其他模组用的薄门面，只暴露“读”能力和变更通知，不暴露任何内部结构。
 * 设计约束：</p>
 * <ul>
 *     <li>所有方法的参数与返回值都只用 JDK 类型（{@code int}/{@code long}/{@code String}/
 *     {@code List}/{@code Runnable}），这样别的模组可以用纯反射调用，不需要编译期依赖；</li>
 *     <li>只读：调用者不能通过本 API 修改配方表或生成池；</li>
 *     <li>变更通知 {@link #addRecipeListener(Runnable)} 在主线程同步触发，异常被隔离。</li>
 * </ul>
 *
 * <p>兼容约定：{@link #API_VERSION} 只在出现不兼容改动时递增；1.x 内已有方法签名保持不变。</p>
 */
public final class TamperApi {

    /** 本 API 的版本号。调用方应先读取它再决定是否使用后续字段。 */
    public static final int API_VERSION = 1;

    /** 配方快照中空槽位的占位值。 */
    public static final String EMPTY_SLOT = "";

    private TamperApi() {
    }

    /**
     * 一条自定义配方的只读快照。
     *
     * @param id          配方 id（{@code tamper:recipe_<name>_<hash>}）
     * @param name        作者填写的配方名
     * @param inputs      固定 9 项的物品 id 列表（3x3 逐槽位），空槽位为 {@link #EMPTY_SLOT}
     * @param outputId    产物物品 id；配方无效时为空字符串
     * @param outputCount 产物数量，至少 1
     */
    public record RecipeView(String id, String name, List<String> inputs,
                             String outputId, int outputCount) {
        public RecipeView {
            inputs = List.copyOf(inputs);
        }
    }

    public static int apiVersion() {
        return API_VERSION;
    }

    /**
     * 配方表的修订号。任何增删、加载或重注入都会使它自增；调用方缓存了派生数据时，
     * 用“修订号是否变化”即可判断是否需要重建。
     */
    public static long recipeRevision() {
        return TamperRecipeManager.recipeRevision();
    }

    /** 注册变更监听器。重复注册同一个实例不会产生两条通知。 */
    public static void addRecipeListener(Runnable listener) {
        TamperRecipeManager.addRecipeListener(listener);
    }

    public static void removeRecipeListener(Runnable listener) {
        TamperRecipeManager.removeRecipeListener(listener);
    }

    /** 全部自定义配方的快照，按配方表顺序返回。 */
    public static List<RecipeView> recipes() {
        List<TamperRecipeManager.RecipeEntry> entries = TamperRecipeManager.getRecipes();
        List<RecipeView> views = new ArrayList<>(entries.size());
        for (TamperRecipeManager.RecipeEntry entry : entries) {
            views.add(view(entry));
        }
        return List.copyOf(views);
    }

    private static RecipeView view(TamperRecipeManager.RecipeEntry entry) {
        List<String> inputs = new ArrayList<>(9);
        for (int i = 0; i < 9; i++) {
            String input = entry.inputs != null && entry.inputs.length > i ? entry.inputs[i] : null;
            inputs.add(input == null ? EMPTY_SLOT : input);
        }
        String outputId = entry.outputId == null ? "" : entry.outputId;
        int count = Math.max(1, entry.outputCount);
        return new RecipeView(TamperRecipeManager.buildRecipeId(entry).toString(),
                entry.name == null ? "" : entry.name, inputs, outputId, count);
    }

    /**
     * 被任一配方引用到的物品 id（既包含输入也包含产物）。
     *
     * <p>用于判断“某个生成物是否已经接入配方体系”：没有配方引用的生成物在精华侧
     * 只是一件自成一类的终端材料。</p>
     */
    public static List<String> referencedItemIds() {
        Set<String> ids = new LinkedHashSet<>();
        for (TamperRecipeManager.RecipeEntry entry : TamperRecipeManager.getRecipes()) {
            if (entry.outputId != null && !entry.outputId.isEmpty()) {
                ids.add(entry.outputId);
            }
            if (entry.inputs == null) {
                continue;
            }
            for (String input : entry.inputs) {
                if (input != null && !input.isEmpty()) {
                    ids.add(input);
                }
            }
        }
        return List.copyOf(ids);
    }

    /** 生成池中全部物品 id（{@code tamper:gen_item_0..127}），与是否已激活无关。 */
    public static List<String> poolItemIds() {
        if (TamperGeneratedPool.ITEMS == null) {
            // 模组构造器还没跑完（例如别的模组在构造期调用本 API）。
            return List.of();
        }
        List<String> ids = new ArrayList<>();
        for (RegistryObject<Item> object : TamperGeneratedPool.ITEMS) {
            Item item = object.get();
            ResourceLocation key = ForgeRegistries.ITEMS.getKey(item);
            if (key != null) {
                ids.add(key.toString());
            }
        }
        return List.copyOf(ids);
    }

    /** 已激活池位对应的物品 id；服务端没有读取过 pool_data.json 时返回空列表。 */
    public static List<String> activatedPoolItemIds() {
        List<String> ids = new ArrayList<>();
        TamperGeneratedPool.getAllActivated().keySet().stream()
                .sorted()
                .forEach(index -> ids.add(
                        new ResourceLocation(Tamper.MOD_ID, "gen_item_" + index).toString()));
        return List.copyOf(ids);
    }
}
