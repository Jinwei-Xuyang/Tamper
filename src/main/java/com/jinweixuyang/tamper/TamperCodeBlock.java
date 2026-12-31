package com.jinweixuyang.tamper;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.registries.ForgeRegistries;

public class TamperCodeBlock extends Block {

    public TamperCodeBlock() {
        super(BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(3.0f, 6.0f)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops()
                .lightLevel(state -> 10));
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        if (level.isClientSide()) {
            String defaultItemId = "minecraft:diamond";

            // 优先取主手，若为空则尝试副手
            ItemStack held = player.getMainHandItem();
            if (held.isEmpty()) {
                held = player.getOffhandItem();
            }

            if (!held.isEmpty()) {
                ResourceLocation id = ForgeRegistries.ITEMS.getKey(held.getItem());
                if (id != null) {
                    defaultItemId = id.toString();
                }
            }

            final String finalId = defaultItemId;
            // Client-only class, reached through a deferred supplier: the server must never
            // resolve Screen / Minecraft when verifying this method.
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    () -> () -> TamperClientScreens.openCode(finalId));
        }
        return InteractionResult.sidedSuccess(level.isClientSide());
    }
}