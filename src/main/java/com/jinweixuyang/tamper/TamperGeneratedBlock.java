package com.jinweixuyang.tamper;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.MapColor;

public class TamperGeneratedBlock extends Block {
    public static final EnumProperty<RenderMode> RENDER_MODE =
            EnumProperty.create("render_mode", RenderMode.class);

    public TamperGeneratedBlock() {
        super(Properties.of()
                .mapColor(MapColor.STONE)
                .strength(2.0f, 3.0f)
                .requiresCorrectToolForDrops());
        // 移除 .noOcclusion()，canOcclude 完全由 BlockStateBaseMixin 根据 RENDER_MODE 动态控制
        registerDefaultState(stateDefinition.any().setValue(RENDER_MODE, RenderMode.SOLID));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(RENDER_MODE);
    }
}