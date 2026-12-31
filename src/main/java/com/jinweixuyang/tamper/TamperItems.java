package com.jinweixuyang.tamper;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public class TamperItems {
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, Tamper.MOD_ID);

    public static final RegistryObject<Item> TAMPER_CODE = ITEMS.register("tamper_code",
            () -> new BlockItem(TamperBlocks.TAMPER_CODE.get(), new Item.Properties()));

    public static final RegistryObject<Item> TAMPER_CRAFTING_TABLE = ITEMS.register("tamper_crafting_table",
            () -> new BlockItem(TamperBlocks.TAMPER_CRAFTING_TABLE.get(), new Item.Properties()));

    public static final RegistryObject<Item> TAMPER_ATTRIBUTE = ITEMS.register("tamper_attribute",
            () -> new BlockItem(TamperBlocks.TAMPER_ATTRIBUTE.get(), new Item.Properties()));

}