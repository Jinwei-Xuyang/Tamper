package com.jinweixuyang.tamper;

import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public class TamperRecipeType {
    public static final DeferredRegister<RecipeSerializer<?>> RECIPE_SERIALIZERS =
            DeferredRegister.create(ForgeRegistries.RECIPE_SERIALIZERS, Tamper.MOD_ID);

    public static final RegistryObject<RecipeSerializer<TamperRecipe>> TAMPER_CRAFTING_SERIALIZER =
            RECIPE_SERIALIZERS.register("tamper_crafting", TamperRecipeSerializer::new);
}