package com.jinweixuyang.tamper;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;

public class TamperGeneratedBlockItem extends BlockItem {
    public TamperGeneratedBlockItem(Block block, Properties props) {
        super(block, props);
    }

    @Override
    protected BlockState getPlacementState(BlockPlaceContext ctx) {
        BlockState state = super.getPlacementState(ctx);
        if (state == null) return null;

        ItemStack stack = ctx.getItemInHand();
        String modeStr = null;
        if (stack.hasTag() && stack.getTag().contains("tamper:render_mode")) {
            modeStr = stack.getTag().getString("tamper:render_mode");
        } else {
            // 关键修复：物品没有 NBT 时回退读池位当前 renderType。
            // 此前切换渲染模式只更新了客户端本地 NBT 与客户端池，服务端权威副本
            // 仍是旧值 —— 放置判定在服务端执行（服务端栈无 NBT）→ 默认 SOLID，
            // 表现为「切换后新放的方块不透明，而已放置的恢复透明」。
            ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
            if (id != null && Tamper.MOD_ID.equals(id.getNamespace())
                    && id.getPath().startsWith("gen_block_")) {
                try {
                    int idx = Integer.parseInt(id.getPath().substring("gen_block_".length()));
                    TamperGeneratedPool.ActivatedInfo info = TamperGeneratedPool.getActivatedInfo(idx);
                    if (info != null) {
                        modeStr = info.renderType;
                    }
                } catch (NumberFormatException ignored) {}
            }
        }

        if (modeStr != null) {
            RenderMode mode = RenderMode.byName(modeStr);
            if (mode != null && state.hasProperty(TamperGeneratedBlock.RENDER_MODE)) {
                state = state.setValue(TamperGeneratedBlock.RENDER_MODE, mode);
            }
        }
        return state;
    }
}
