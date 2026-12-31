package com.jinweixuyang.tamper.mixin;

import org.spongepowered.asm.mixin.Mixin;
import net.minecraft.client.renderer.entity.ItemRenderer;

/**
 * @deprecated 手持物品纹理覆写由 TextureAtlas 更新自动处理。
 * 条件变体（NBT/Damage 区分）的模型级别覆写需要 TamperModelManager 支持，
 * 当前版本暂不提供。保留此文件作为未来扩展的占位。
 *
 * 当前所有纹理覆写逻辑通过 TamperCodeScreen.applyToAtlas() 操作 TextureAtlas
 * 实现，已覆盖地面掉落物、方块放置、物品栏等场景。手持物品渲染与 Atlas
 * 共享同一套纹理坐标，因此无需 ItemRenderer 级别注入即可正确显示。
 */
@Deprecated
@Mixin(ItemRenderer.class)
public class ItemRendererMixin {
    // No-op: 纹理覆写通过 TamperCodeScreen.applyToAtlas 处理 TextureAtlas 实现
    // 模型级别覆写（不同形状变体）需要 TamperModelManager 支持，当前版本未实现
}
