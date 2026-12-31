package com.jinweixuyang.tamper.integration.jei;

import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import net.minecraft.resources.ResourceLocation;

import com.jinweixuyang.tamper.TamperCodeScreen;

/**
 * Tamper 的 JEI 插件入口（@JeiPlugin 由 JEI 在其启动时扫描并实例化）。
 *
 * 关键约束：本类及同包内 import 了 JEI API 的类【只允许被 JEI 加载】——
 * 未安装 JEI 时 JEI 不会扫描本注解，类永远不会被类加载器触碰，
 * 因此主模组其余代码严禁直接引用本包中的类（与 JeiIntegration 的
 * 纯反射设计互补：反射入口负责无 JEI 兜底，本入口负责有 JEI 时的
 * 官方 API 能力，如幽灵拖放）。
 */
@JeiPlugin
public class TamperJeiPlugin implements IModPlugin {

    @Override
    public ResourceLocation getPluginUid() {
        return new ResourceLocation("tamper", "core");
    }

    @Override
    public void registerGuiHandlers(IGuiHandlerRegistration registration) {
        // 篡改核心画布：扫描目标小方框支持从 JEI 直接拖入方块/物品
        registration.addGhostIngredientHandler(TamperCodeScreen.class, new ScanBoxGhostHandler());
    }
}
