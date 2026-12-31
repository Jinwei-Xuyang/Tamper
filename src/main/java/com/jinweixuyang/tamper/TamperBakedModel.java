package com.jinweixuyang.tamper;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.client.ChunkRenderTypeSet;
import net.minecraftforge.client.extensions.IForgeBakedModel;
import net.minecraftforge.client.model.data.ModelData;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Tamper 自定义 BakedModel 包装器。
 *
 * 核心功能：根据 BlockState 的 RENDER_MODE 属性（或 ItemStack NBT）动态返回渲染层，
 * 完全绕过模型 JSON 中的 render_type 字段。
 *
 * 必须同时实现 BakedModel 和 IForgeBakedModel，否则 Forge 渲染系统无法识别
 * getRenderTypes 等扩展方法（会导致 ClassCastException，渲染层控制完全失效）。
 */
public class TamperBakedModel implements BakedModel, IForgeBakedModel {
    private final BakedModel delegate;

    public TamperBakedModel(BakedModel delegate) {
        this.delegate = delegate;
    }

    // ========== 核心：动态渲染层（方块） ==========
    // 池 renderType 优先（单一事实来源，跨会话/跨区块一致），
    // BlockState 属性仅作池位未激活时的回退。
    @Override
    public ChunkRenderTypeSet getRenderTypes(@NotNull BlockState state, @NotNull RandomSource rand, @NotNull ModelData data) {
        RenderMode mode = state.hasProperty(TamperGeneratedBlock.RENDER_MODE)
                ? state.getValue(TamperGeneratedBlock.RENDER_MODE) : null;
        mode = TamperGeneratedPool.resolveRenderMode(
                net.minecraftforge.registries.ForgeRegistries.BLOCKS.getKey(state.getBlock()), mode);
        if (mode != null) {
            return switch (mode) {
                case SOLID -> ChunkRenderTypeSet.of(net.minecraft.client.renderer.RenderType.solid());
                case CUTOUT -> ChunkRenderTypeSet.of(net.minecraft.client.renderer.RenderType.cutout());
                case TRANSLUCENT -> ChunkRenderTypeSet.of(net.minecraft.client.renderer.RenderType.translucent());
            };
        }
        return ((IForgeBakedModel) delegate).getRenderTypes(state, rand, data);
    }

    // ========== 核心：动态渲染层（物品） ==========
    // 关键修复：物品渲染（物品栏/手持/GUI）必须使用 entity 系列 RenderType。
    // 直接返回 chunk 系列（solid/cutout/translucent）不在物品渲染缓冲集中，
    // 尤其 RenderType.translucent() 会带区块专用的输出/排序状态，
    // 导致半透明方块在物品栏与手中渲染异常（发黑/不显示）。
    @Override
    public List<net.minecraft.client.renderer.RenderType> getRenderTypes(@NotNull ItemStack stack, boolean fabulous) {
        RenderMode mode = null;
        if (stack.hasTag() && stack.getTag().contains("tamper:render_mode")) {
            mode = RenderMode.byName(stack.getTag().getString("tamper:render_mode"));
        }
        // 池 renderType 优先：修复前获取的旧物品栈（无 NBT）进世界也能正确显示
        mode = TamperGeneratedPool.resolveRenderMode(
                net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(stack.getItem()), mode);
        if (mode != null) {
            return switch (mode) {
                case SOLID -> List.of(net.minecraft.client.renderer.RenderType.entitySolid(
                        net.minecraft.world.inventory.InventoryMenu.BLOCK_ATLAS));
                case CUTOUT -> List.of(net.minecraft.client.renderer.RenderType.entityCutout(
                        net.minecraft.world.inventory.InventoryMenu.BLOCK_ATLAS));
                case TRANSLUCENT -> List.of(fabulous
                        ? net.minecraft.client.renderer.RenderType.entityTranslucent(
                                net.minecraft.world.inventory.InventoryMenu.BLOCK_ATLAS)
                        : net.minecraft.client.renderer.RenderType.entityTranslucentCull(
                                net.minecraft.world.inventory.InventoryMenu.BLOCK_ATLAS));
            };
        }
        return ((IForgeBakedModel) delegate).getRenderTypes(stack, fabulous);
    }

    // ========== BakedModel 委托 ==========
    @Override
    public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction direction, RandomSource random) {
        return delegate.getQuads(state, direction, random);
    }

    @Override
    public boolean useAmbientOcclusion() {
        return delegate.useAmbientOcclusion();
    }

    @Override
    public boolean isGui3d() {
        return delegate.isGui3d();
    }

    @Override
    public boolean usesBlockLight() {
        return delegate.usesBlockLight();
    }

    @Override
    public boolean isCustomRenderer() {
        return delegate.isCustomRenderer();
    }

    @Override
    public TextureAtlasSprite getParticleIcon() {
        return delegate.getParticleIcon();
    }

    @Override
    public ItemTransforms getTransforms() {
        return delegate.getTransforms();
    }

    @Override
    public ItemOverrides getOverrides() {
        return delegate.getOverrides();
    }

    // ========== IForgeBakedModel 其他委托 ==========
    @Override
    public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, @NotNull RandomSource rand,
                                    @NotNull ModelData data, @Nullable net.minecraft.client.renderer.RenderType renderType) {
        return ((IForgeBakedModel) delegate).getQuads(state, side, rand, data, renderType);
    }

    @Override
    public TextureAtlasSprite getParticleIcon(@NotNull ModelData data) {
        return ((IForgeBakedModel) delegate).getParticleIcon(data);
    }

    @Override
    public boolean useAmbientOcclusion(BlockState state) {
        // 非 solid 模式关闭 AO，避免透明/半透明方块出现暗边与阴影异常（与原版玻璃一致）
        // 池 renderType 优先（与 getRenderTypes 同一判定，保证 AO 与渲染层一致）
        if (state != null) {
            RenderMode mode = state.hasProperty(TamperGeneratedBlock.RENDER_MODE)
                    ? state.getValue(TamperGeneratedBlock.RENDER_MODE) : null;
            mode = TamperGeneratedPool.resolveRenderMode(
                    net.minecraftforge.registries.ForgeRegistries.BLOCKS.getKey(state.getBlock()), mode);
            if (mode != null && mode != RenderMode.SOLID) {
                return false;
            }
        }
        return ((IForgeBakedModel) delegate).useAmbientOcclusion(state);
    }
}
