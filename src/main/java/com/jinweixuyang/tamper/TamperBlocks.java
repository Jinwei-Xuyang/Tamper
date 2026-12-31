package com.jinweixuyang.tamper;

import net.minecraft.world.level.block.Block;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public class TamperBlocks {
    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(ForgeRegistries.BLOCKS, Tamper.MOD_ID);

    public static final RegistryObject<Block> TAMPER_CODE = BLOCKS.register("tamper_code",
            TamperCodeBlock::new);

    public static final RegistryObject<Block> TAMPER_CRAFTING_TABLE = BLOCKS.register("tamper_crafting_table",
            TamperCraftingBlock::new);

    public static final RegistryObject<Block> TAMPER_ATTRIBUTE = BLOCKS.register("tamper_attribute",
            TamperAttributeBlock::new);
}