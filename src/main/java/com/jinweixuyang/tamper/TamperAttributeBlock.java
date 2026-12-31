package com.jinweixuyang.tamper;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;

/**
 * 属性篡改体：右键打开属性覆写界面（客户端 Screen，与篡改核心同款交互）。
 * 覆写作用于物品的注册 ID，全游戏生效并随 tamper_attributes.json 持久化。
 */
public class TamperAttributeBlock extends Block {

    public TamperAttributeBlock() {
        super(Properties.of()
                .mapColor(MapColor.METAL)
                .strength(3.5f, 6.0f)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops()
                .lightLevel(state -> 12));
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (level.isClientSide()) {
            // Deferred so the server never resolves Screen / Minecraft while verifying this
            // method; see TamperClientScreens.
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    () -> TamperClientScreens::openAttributes);
        }
        return InteractionResult.sidedSuccess(level.isClientSide());
    }
}
