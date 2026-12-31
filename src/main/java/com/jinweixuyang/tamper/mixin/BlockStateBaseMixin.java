package com.jinweixuyang.tamper.mixin;

import com.jinweixuyang.tamper.RenderMode;
import com.jinweixuyang.tamper.TamperGeneratedBlock;
import com.jinweixuyang.tamper.TamperPackManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockBehaviour.BlockStateBase.class)
public class BlockStateBaseMixin {

    @Inject(
            method = "canOcclude",
            at = @At("HEAD"),
            cancellable = true,
            remap = true
    )
    private void tamperCanOcclude(CallbackInfoReturnable<Boolean> cir) {
        BlockState state = (BlockState) (Object) this;
        Block block = state.getBlock();
        ResourceLocation id = ForgeRegistries.BLOCKS.getKey(block);

        if (id == null) return;

        // ===== 新方案：Tamper 自定义方块由 BlockState 的 RENDER_MODE 属性动态控制 =====
        if (id.getNamespace().equals("tamper") && id.getPath().startsWith("gen_block_")) {
            if (state.hasProperty(TamperGeneratedBlock.RENDER_MODE)) {
                RenderMode mode = state.getValue(TamperGeneratedBlock.RENDER_MODE);
                if (mode != RenderMode.SOLID) {
                    cir.setReturnValue(false);
                }
            }
            return;
        }

        // 原版方块：由 TamperPackManager 的透明标记控制
        if (TamperPackManager.getInstance().isBlockTransparent(id)) {
            cir.setReturnValue(false);
        }
    }
}
