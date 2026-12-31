package com.jinweixuyang.tamper;

import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;

public class TamperRecipe implements CraftingRecipe {

    private final ResourceLocation id;
    private final NonNullList<Ingredient> ingredients;
    private final ItemStack result;
    private final String name;
    private final CraftingBookCategory category;

    public TamperRecipe(ResourceLocation id, NonNullList<Ingredient> ingredients, ItemStack result, String name) {
        this.id = id;
        this.ingredients = ingredients;
        this.result = result;
        this.name = name;
        this.category = CraftingBookCategory.MISC;
    }

    /**
     * 匹配逻辑：逐槽位比对 3x3 网格。
     * 使用 Ingredient.isEmpty()（1.20+ 推荐）作为空槽位判断，
     * 回退到 getItems().length == 0 兼容旧行为。
     */
    @Override
    public boolean matches(CraftingContainer container, Level level) {
        // 必须严格匹配 3x3（原版工作台尺寸）
        if (container.getContainerSize() < 9) return false;

        for (int i = 0; i < 9; i++) {
            ItemStack input = container.getItem(i);
            Ingredient expected = ingredients.get(i);

            boolean isEmptySlot = isIngredientEmpty(expected);
            if (isEmptySlot) {
                if (!input.isEmpty()) return false;
            } else {
                if (!expected.test(input)) return false;
            }
        }
        return true;
    }

    /**
     * 判断 Ingredient 是否代表"空槽位"。
     * 1.20.1 中 Ingredient.EMPTY 是单例，但为防万一做多重检查。
     */
    private boolean isIngredientEmpty(Ingredient ingredient) {
        if (ingredient == Ingredient.EMPTY) return true;
        if (ingredient.isEmpty()) return true;
        return ingredient.getItems().length == 0;
    }

    @Override
    public ItemStack assemble(CraftingContainer container, RegistryAccess access) {
        return result.copy();
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return width >= 3 && height >= 3;
    }

    @Override
    public ItemStack getResultItem(RegistryAccess access) {
        return result.copy();
    }

    ItemStack getResultRaw() {
        return result;
    }

    @Override
    public NonNullList<Ingredient> getIngredients() {
        return ingredients;
    }

    @Override
    public ResourceLocation getId() {
        return id;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return TamperRecipeType.TAMPER_CRAFTING_SERIALIZER.get();
    }

    @Override
    public RecipeType<?> getType() {
        return RecipeType.CRAFTING;
    }

    @Override
    public CraftingBookCategory category() {
        return category;
    }

    public String getName() {
        return name;
    }

    // ========== equals/hashCode 基于 id，确保 Map/Set 中的行为一致 ==========

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof TamperRecipe other)) return false;
        return this.id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }

    @Override
    public String toString() {
        return "TamperRecipe{" + id + ", name=" + name + "}";
    }
}
