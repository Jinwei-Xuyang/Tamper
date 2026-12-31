package com.jinweixuyang.tamper.integration.jei;

import com.jinweixuyang.tamper.TamperCodeScreen;
import mezz.jei.api.gui.handlers.IGhostIngredientHandler;
import mezz.jei.api.ingredients.ITypedIngredient;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.Collections;
import java.util.List;

/**
 * 篡改核心画布的幽灵拖放目标：把 JEI 列表里的方块/物品拖到
 * 「扫描目标小方框」上，即设为画布的扫描目标（等效于手动输入 ID）。
 *
 * JEI 15.74 API：getTargetsTyped 直接携带当前 Screen 实例（泛型参数 T）
 * 与 doEffects 标记，无需再从 Minecraft 取 screen。
 */
public class ScanBoxGhostHandler implements IGhostIngredientHandler<TamperCodeScreen> {

    @Override
    public <I> List<Target<I>> getTargetsTyped(TamperCodeScreen screen,
                                               ITypedIngredient<I> ingredient,
                                               boolean doEffects) {
        // 只对物品类原料生效（其它类型如流体直接返回空）
        if (!(ingredient.getIngredient() instanceof ItemStack)) {
            return Collections.emptyList();
        }
        Rect2i area = screen.getScanBoxRect();
        if (area.getWidth() <= 0) {
            return Collections.emptyList();
        }

        return List.of(new Target<I>() {
            @Override
            public Rect2i getArea() {
                // 现取而非闭包捕获，避免拖拽期间窗口缩放导致区域过期
                return screen.getScanBoxRect();
            }

            @Override
            public void accept(I ing) {
                if (ing instanceof ItemStack stack && !stack.isEmpty()) {
                    ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
                    if (id != null) {
                        screen.setScanTarget(id.toString());
                    }
                }
            }
        });
    }

    @Override
    public void onComplete() {
        // 拖放结束无需清理
    }
}
