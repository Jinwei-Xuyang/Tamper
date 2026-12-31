package com.jinweixuyang.tamper;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

@Mod.EventBusSubscriber(modid = Tamper.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD)
public class TamperCreativeTab {

    // 注册表
    public static final DeferredRegister<CreativeModeTab> CREATIVE_TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, Tamper.MOD_ID);

    // 自定义标签页：图标为篡改核心，标题在 lang 文件中定义
    public static final RegistryObject<CreativeModeTab> TAMPER_TAB = CREATIVE_TABS.register("tamper_tab",
            () -> CreativeModeTab.builder()
                    .icon(() -> new ItemStack(TamperItems.TAMPER_CODE.get()))
                    .title(Component.translatable("itemGroup.tamper"))
                    .build());

    @SubscribeEvent
    public static void onCreativeModeTabRegister(BuildCreativeModeTabContentsEvent event) {
        // 只处理我们自己的标签页
        if (!event.getTabKey().equals(TAMPER_TAB.getKey())) return;

        // 固定物品
        event.accept(TamperItems.TAMPER_CODE);
        event.accept(TamperItems.TAMPER_CRAFTING_TABLE);
        event.accept(TamperItems.TAMPER_ATTRIBUTE);

        // 动态：已激活的池位
        for (var entry : TamperGeneratedPool.getAllActivated().entrySet()) {
            int index = entry.getKey();
            var info = entry.getValue();
            try {
                ItemStack stack;
                if (info.isBlock && index < TamperGeneratedPool.BLOCK_POOL_SIZE) {
                    stack = new ItemStack(TamperGeneratedPool.BLOCKS.get(index).get().asItem());
                } else {
                    stack = new ItemStack(TamperGeneratedPool.ITEMS.get(index).get());
                }
                stack.setHoverName(Component.translatable("chat.tamper.source_prefix", info.displayName));
                stack.getOrCreateTag().putBoolean("tamper:source", true);
                event.accept(stack);
            } catch (Exception ignored) {}
        }
    }
}