package com.jinweixuyang.tamper;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

public class TamperGeneratedBlockItem extends BlockItem {
    public TamperGeneratedBlockItem(Block block, Properties props) {
        super(block, props);
    }

    @Override
    protected BlockState getPlacementState(BlockPlaceContext ctx) {
        BlockState state = super.getPlacementState(ctx);
        if (state == null) return null;

        ItemStack stack = ctx.getItemInHand();
        if (stack.hasTag() && stack.getTag().contains("tamper:render_mode")) {
            String modeStr = stack.getTag().getString("tamper:render_mode");
            RenderMode mode = RenderMode.byName(modeStr);
            if (mode != null && state.hasProperty(TamperGeneratedBlock.RENDER_MODE)) {
                state = state.setValue(TamperGeneratedBlock.RENDER_MODE, mode);
            }
        }
        return state;
    }
}
