package com.jinweixuyang.tamper.mixin;

import com.jinweixuyang.tamper.RenderMode;
import com.jinweixuyang.tamper.TamperGeneratedBlock;
import com.jinweixuyang.tamper.TamperGeneratedPool;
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
        // 关键修复：池 renderType 优先（单一事实来源）—— BlockState 属性随区块
        // 存档持久化，批量更新只覆盖切换时玩家周围的区块，旧存档/远距区块
        // 属性可能是旧值，导致「刚进世界时遮挡/透明与池配置不匹配」。
        if (id.getNamespace().equals("tamper") && id.getPath().startsWith("gen_block_")) {
            RenderMode fromState = state.hasProperty(TamperGeneratedBlock.RENDER_MODE)
                    ? state.getValue(TamperGeneratedBlock.RENDER_MODE) : null;
            RenderMode mode = TamperGeneratedPool.resolveRenderMode(id, fromState);
            if (mode != null && mode != RenderMode.SOLID) {
                cir.setReturnValue(false);
            }
            return;
        }

        // 原版方块：由 TamperPackManager 的透明标记控制
        if (TamperPackManager.getInstance().isBlockTransparent(id)) {
            cir.setReturnValue(false);
        }
    }
}
