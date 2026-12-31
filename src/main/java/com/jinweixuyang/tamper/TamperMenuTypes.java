package com.jinweixuyang.tamper;

import net.minecraft.world.inventory.MenuType;
import net.minecraftforge.common.extensions.IForgeMenuType;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public class TamperMenuTypes {
    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(ForgeRegistries.MENU_TYPES, Tamper.MOD_ID);

    public static final RegistryObject<MenuType<TamperCraftingMenu>> TAMPER_CRAFTING =
            MENUS.register("tamper_crafting",
                    () -> IForgeMenuType.create((windowId, inv, data) -> new TamperCraftingMenu(windowId, inv)));
}