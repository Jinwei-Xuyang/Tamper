package com.jinweixuyang.tamper;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Overlay;
import net.minecraft.util.FastColor;

import java.util.concurrent.CompletableFuture;

/**
 * Tamper 自定义加载 Overlay。
 *
 * 完全替换 Mojang / Forge 的加载画面，仅在 TamperReloadScheduler 触发的重载时显示。
 * 完成检测：通过外部传入的 CompletableFuture<Void> 判断资源重载是否完成。
 * 超时兜底：约 60 秒超时，强制结束，防止卡死。
 */
public class TamperLoadingOverlay extends Overlay {

    private static final int BG_TOP          = 0xFF0F172A;
    private static final int BG_BOTTOM       = 0xFF1E293B;
    private static final int TEXT_PRIMARY    = 0xFFF1F5F9;
    private static final int TEXT_SECONDARY  = 0xFF94A3B8;
    private static final int PROGRESS_BG     = 0xFF334155;
    private static final int PROGRESS_FILL   = 0xFF3B82F6;
    private static final int PROGRESS_GLOW   = 0xFF60A5FA;

    private final Minecraft minecraft;
    private final CompletableFuture<Void> reloadFuture;
    private final Runnable onComplete;

    private float time = 0f;
    private volatile boolean finished = false;
    private int frameCount = 0;
    private static final int MAX_FRAMES = 1200; // 约 60 秒超时

    public TamperLoadingOverlay(Minecraft mc, CompletableFuture<Void> reloadFuture, Runnable onComplete) {
        this.minecraft = mc;
        this.reloadFuture = reloadFuture;
        this.onComplete = onComplete;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        time += partialTick * 0.05f;
        frameCount++;

        int width = this.minecraft.getWindow().getGuiScaledWidth();
        int height = this.minecraft.getWindow().getGuiScaledHeight();

        // 绘制渐变背景
        graphics.fillGradient(0, 0, width, height, BG_TOP, BG_BOTTOM);

        int centerX = width / 2;
        int centerY = height / 2;

        // 标题
        String title = "Tamper";
        int titleWidth = this.minecraft.font.width(title);
        graphics.drawString(this.minecraft.font, title, centerX - titleWidth / 2, centerY - 45, TEXT_PRIMARY, true);

        // 状态文字
        String status = "\u00A7b正在重载资源包...";
        int statusWidth = this.minecraft.font.width(status);
        graphics.drawString(this.minecraft.font, status, centerX - statusWidth / 2, centerY - 25, TEXT_SECONDARY, true);

        // 进度条背景
        int barWidth = (int)(width * 0.40f);
        int barHeight = 6;
        int barX = centerX - barWidth / 2;
        int barY = centerY - 5;
        graphics.fill(barX, barY, barX + barWidth, barY + barHeight, PROGRESS_BG);

        // 动画进度条
        float cycle = (time * 0.8f) % 1.0f;
        int segmentWidth = Math.max(24, (int)(barWidth * 0.28f));
        int travelRange = barWidth + segmentWidth * 2;
        int offset = (int)(travelRange * cycle) - segmentWidth;
        int fillStart = barX + offset;
        int fillEnd = fillStart + segmentWidth;

        fillStart = Math.max(barX, Math.min(barX + barWidth, fillStart));
        fillEnd = Math.max(barX, Math.min(barX + barWidth, fillEnd));

        if (fillEnd > fillStart) {
            graphics.fill(fillStart, barY, fillEnd, barY + barHeight, PROGRESS_FILL);
            graphics.fill(fillStart, barY, fillEnd, barY + 1, PROGRESS_GLOW);
            int pulseAlpha = (int)(160 + 60 * Math.sin(time * 10));
            int pulseColor = FastColor.ARGB32.color(pulseAlpha, 96, 165, 250);
            graphics.fill(fillEnd - 2, barY - 1, fillEnd + 2, barY + barHeight + 1, pulseColor);
        }

        // 提示文字
        String hint = "\u00A77资源文件更新中，请稍候...";
        int hintWidth = this.minecraft.font.width(hint);
        graphics.drawString(this.minecraft.font, hint, centerX - hintWidth / 2, centerY + 15, TEXT_SECONDARY, true);

        // ===== 完成检测 =====
        if (!finished) {
            // 路径 1：资源重载完成
            if (reloadFuture != null && reloadFuture.isDone()) {
                finished = true;
                LOGGER.info("[Tamper] LoadingOverlay 完成检测触发，资源重载已结束");
                minecraft.execute(() -> {
                    if (onComplete != null) {
                        try {
                            onComplete.run();
                        } catch (Exception e) {
                            LOGGER.error("[Tamper] LoadingOverlay onComplete 回调异常", e);
                        }
                    }
                    minecraft.setOverlay(null);
                });
                return;
            }

            // 路径 2：超时兜底
            if (frameCount >= MAX_FRAMES) {
                finished = true;
                LOGGER.warn("[Tamper] LoadingOverlay 超时 ({} frames)，强制结束", MAX_FRAMES);
                minecraft.execute(() -> {
                    if (onComplete != null) {
                        try {
                            onComplete.run();
                        } catch (Exception e) {
                            LOGGER.error("[Tamper] LoadingOverlay 超时 onComplete 异常", e);
                        }
                    }
                    minecraft.setOverlay(null);
                });
            }
        }
    }

    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger(TamperLoadingOverlay.class);
}
