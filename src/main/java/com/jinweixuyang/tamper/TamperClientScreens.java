package com.jinweixuyang.tamper;

import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

/**
 * 客户端唯一的界面打开入口。
 *
 * <p>拆分原因：方块类的 {@code use} 方法如果直接写 {@code new TamperCodeScreen(...)}，
 * JVM 在校验该方法时会加载 {@code Screen}（客户端专属类），专用服务器上的
 * {@code RuntimeDistCleaner} 会直接抛 "invalid dist DEDICATED_SERVER"，导致模组构造失败
 * （{@code TamperBlocks.<clinit>} 就崩）。把客户端代码集中到这个 {@link OnlyIn @OnlyIn(CLIENT)}
 * 类，并通过 {@code DistExecutor.unsafeRunWhenOn} 间接调用，服务端就不会解析这些类型。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class TamperClientScreens {

    private TamperClientScreens() {
    }

    public static void openCode(String itemId) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> minecraft.setScreen(new TamperCodeScreen(itemId)));
    }

    public static void openAttributes() {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> minecraft.setScreen(new TamperAttributeScreen()));
    }
}
