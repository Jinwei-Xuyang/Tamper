package com.jinweixuyang.tamper.mixin;

import net.minecraft.world.item.Item;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * 打开 Item 的两个 final 字段，用于"属性篡改体"的全局耐久/堆叠覆写。
 * 原始值由 TamperAttributeRegistry 在首次修改前记录，可随时还原。
 */
@Mixin(Item.class)
public interface ItemAccessor {

    @Accessor("maxDamage")
    @Mutable
    void tamper$setMaxDamage(int value);

    @Accessor("maxStackSize")
    @Mutable
    void tamper$setMaxStackSize(int value);
}
