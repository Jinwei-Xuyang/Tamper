package com.jinweixuyang.tamper;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.NonNullList;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapedRecipe;

public class TamperRecipeSerializer implements RecipeSerializer<TamperRecipe> {

    @Override
    public TamperRecipe fromJson(ResourceLocation id, JsonObject json) {
        String name = GsonHelper.getAsString(json, "name", "");
        JsonArray inputArray = GsonHelper.getAsJsonArray(json, "ingredients");
        NonNullList<Ingredient> ingredients = NonNullList.withSize(9, Ingredient.EMPTY);
        for (int i = 0; i < Math.min(inputArray.size(), 9); i++) {
            ingredients.set(i, Ingredient.fromJson(inputArray.get(i)));
        }
        ItemStack result = ShapedRecipe.itemStackFromJson(GsonHelper.getAsJsonObject(json, "result"));
        return new TamperRecipe(id, ingredients, result, name);
    }

    @Override
    public TamperRecipe fromNetwork(ResourceLocation id, FriendlyByteBuf buf) {
        String name = buf.readUtf();
        NonNullList<Ingredient> ingredients = NonNullList.withSize(9, Ingredient.EMPTY);
        for (int i = 0; i < 9; i++) {
            ingredients.set(i, Ingredient.fromNetwork(buf));
        }
        ItemStack result = buf.readItem();
        return new TamperRecipe(id, ingredients, result, name);
    }

    @Override
    public void toNetwork(FriendlyByteBuf buf, TamperRecipe recipe) {
        buf.writeUtf(recipe.getName());
        for (int i = 0; i < 9; i++) {
            recipe.getIngredients().get(i).toNetwork(buf);
        }
        buf.writeItem(recipe.getResultRaw());
    }
}