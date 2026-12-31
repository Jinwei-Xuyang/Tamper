package com.jinweixuyang.tamper.mixin;

import com.jinweixuyang.tamper.TamperReloadScheduler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.LoadingOverlay;
import net.minecraft.client.gui.screens.Overlay;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.resources.ReloadInstance;
import net.minecraft.util.FastColor;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;
import java.util.function.Consumer;

@Mixin(LoadingOverlay.class)
public class MixinLoadingOverlay {

    @Shadow @Final private Minecraft minecraft;
    @Shadow @Final private ReloadInstance reload;
    @Shadow @Final private Consumer<Optional<Throwable>> onFinish;
    @Shadow @Final private long fadeOutStart;
    @Shadow @Final private float currentProgress;

    @Unique
    private boolean tamper$wasTamperReload = false;
    @Unique
    private long tamper$lastRealTimeMs = 0L;
    @Unique
    private float tamper$smoothTime = 0f;
    @Unique
    private long tamper$stallSince = 0L;
    @Unique
    private boolean tamper$isFinalizing = false;
    @Unique
    private float tamper$lastRawProgress = -1f;

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void tamper$onRender(GuiGraphics graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        if (TamperReloadScheduler.isMyReloadActive()) {
            this.tamper$wasTamperReload = true;
        }

        if (!this.tamper$wasTamperReload) {
            return;
        }

        ci.cancel();

        long now = System.currentTimeMillis();
        if (this.tamper$lastRealTimeMs == 0L) this.tamper$lastRealTimeMs = now;
        float realDeltaSec = (now - this.tamper$lastRealTimeMs) / 1000.0f;
        this.tamper$lastRealTimeMs = now;
        this.tamper$smoothTime += realDeltaSec * 0.8f;

        long startTime = TamperReloadScheduler.reloadStartTimeMs;
        long elapsedMs = (startTime > 0) ? (now - startTime) : 0L;

        int width = this.minecraft.getWindow().getGuiScaledWidth();
        int height = this.minecraft.getWindow().getGuiScaledHeight();

        graphics.fillGradient(0, 0, width, height, 0xFF0F172A, 0xFF1E293B);

        int centerX = width / 2;
        int centerY = height / 2;

        String title = "Tamper";
        int titleWidth = this.minecraft.font.width(title);
        graphics.drawString(this.minecraft.font, title, centerX - titleWidth / 2, centerY - 58, 0xFFF1F5F9, true);

        Component status = Component.translatable("gui.tamper.loading.status");
        int statusWidth = this.minecraft.font.width(status);
        graphics.drawString(this.minecraft.font, status, centerX - statusWidth / 2, centerY - 42, 0xFF94A3B8, true);

        float rawProgress = this.reload.getActualProgress();
        this.currentProgress = Mth.clamp(this.currentProgress * 0.95F + rawProgress * 0.05F, 0.0F, 1.0F);

        boolean isStalled = false;
        if (rawProgress != this.tamper$lastRawProgress) {
            this.tamper$lastRawProgress = rawProgress;
            this.tamper$stallSince = 0L;
        } else if (rawProgress >= 0.90f && this.tamper$stallSince == 0L) {
            this.tamper$stallSince = now;
        }
        if (this.tamper$stallSince > 0L && (now - this.tamper$stallSince) > 5000L && rawProgress >= 0.90f) {
            isStalled = true;
        }

        if (rawProgress >= 0.99f && !this.reload.done().isDone()) {
            this.tamper$isFinalizing = true;
        } else if (rawProgress < 0.95f && !isStalled) {
            this.tamper$isFinalizing = false;
        }

        if (this.reload.done().isDone()) {
            this.tamper$isFinalizing = false;
        }

        int barWidth = (int)(width * 0.45f);
        int barHeight = 8;
        int barX = centerX - barWidth / 2;
        int barY = centerY - 14;

        graphics.fill(barX - 1, barY - 1, barX + barWidth + 1, barY + barHeight + 1, 0xFF1E293B);
        graphics.fill(barX, barY, barX + barWidth, barY + barHeight, 0xFF334155);

        if (this.tamper$isFinalizing || isStalled) {
            int almostFull = (int)(barWidth * 0.99f);
            graphics.fill(barX, barY, barX + almostFull, barY + barHeight, 0xFF3B82F6);
            graphics.fill(barX, barY, barX + almostFull, barY + 2, 0xFF60A5FA);

            float pulse = (this.tamper$smoothTime * 1.2f) % 1.0f;
            int pulseWidth = Math.max(24, (int)(barWidth * 0.08f));
            int travelRange = almostFull - pulseWidth;
            int pulseX = barX + (int)(travelRange * pulse);
            int pulseAlpha = (int)(180 + 75 * Math.sin(this.tamper$smoothTime * 6));
            int pulseColor = FastColor.ARGB32.color(pulseAlpha, 96, 165, 250);
            graphics.fill(pulseX, barY - 1, pulseX + pulseWidth, barY + barHeight + 1, pulseColor);

            Component finalizing = isStalled
                    ? Component.translatable("gui.tamper.loading.stalled")
                    : Component.translatable("gui.tamper.loading.finalizing");
            int fw = this.minecraft.font.width(finalizing);
            graphics.drawString(this.minecraft.font, finalizing, centerX - fw / 2, barY + barHeight + 4, 0xFF60A5FA, true);

            // ===== 绗簩琛屾彁绀猴細鏄庣‘鍛婄煡鐢ㄦ埛涓嶈鍏抽棴绐楀彛 =====
            Component hint2 = Component.translatable("gui.tamper.loading.finalizing_hint");
            int hw = this.minecraft.font.width(hint2);
            graphics.drawString(this.minecraft.font, hint2, centerX - hw / 2, barY + barHeight + 16, 0xFFCBD5D1, true);

            // ===== 鏈€缁堥樁娈碉細闅愯棌宸茬敤/鍓╀綑/棰勮鏃堕棿 鍜?搴曢儴寰姩鐢?=====
            // 涓嶇粯鍒舵椂闂寸粍浠讹紝涓嶇粯鍒?miniBar

        } else {
            int fillWidth = (int)(barWidth * this.currentProgress);
            if (fillWidth > 0) {
                graphics.fill(barX, barY, barX + fillWidth, barY + barHeight, 0xFF3B82F6);
                graphics.fill(barX, barY, barX + fillWidth, barY + 2, 0xFF60A5FA);

                int pulseAlpha = (int)(160 + 60 * Math.sin(this.tamper$smoothTime * 10));
                int pulseColor = FastColor.ARGB32.color(pulseAlpha, 96, 165, 250);
                graphics.fill(barX + fillWidth - 2, barY - 1, barX + fillWidth + 2, barY + barHeight + 1, pulseColor);
            }

            String pctStr = String.format("%.0f%%", this.currentProgress * 100);
            int pctWidth = this.minecraft.font.width(pctStr);
            graphics.drawString(this.minecraft.font, pctStr, centerX - pctWidth / 2, barY + barHeight + 4, 0xFF60A5FA, true);

            // ===== 姝ｅ父闃舵锛氭樉绀烘椂闂?=====
            long estimatedTotalMs = TamperReloadScheduler.getDynamicEstimatedTotalMs(this.currentProgress, elapsedMs);
            long remainingMs = Math.max(0, estimatedTotalMs - elapsedMs);

            Component timeComp = Component.translatable("gui.tamper.loading.time_format",
                    TamperReloadScheduler.formatDuration(elapsedMs),
                    TamperReloadScheduler.formatDuration(remainingMs),
                    TamperReloadScheduler.formatDuration(estimatedTotalMs));
            int timeWidth = this.minecraft.font.width(timeComp);
            graphics.drawString(this.minecraft.font, timeComp, centerX - timeWidth / 2, barY + barHeight + 18, 0xFFCBD5D1, true);

            // ===== 姝ｅ父闃舵锛氭樉绀哄簳閮ㄥ井鍔ㄧ敾 =====
            int miniBarWidth = (int)(width * 0.25f);
            int miniBarHeight = 2;
            int miniBarX = centerX - miniBarWidth / 2;
            int miniBarY = barY + barHeight + 34;

            float cycle = (this.tamper$smoothTime * 0.8f) % 1.0f;
            int segmentWidth = Math.max(16, (int)(miniBarWidth * 0.2f));
            int travelRange = miniBarWidth + segmentWidth;
            int offset = (int)(travelRange * cycle) - segmentWidth / 2;
            int miniFillStart = miniBarX + offset;
            int miniFillEnd = miniFillStart + segmentWidth;

            miniFillStart = Math.max(miniBarX, Math.min(miniBarX + miniBarWidth, miniFillStart));
            miniFillEnd = Math.max(miniBarX, Math.min(miniBarX + miniBarWidth, miniFillEnd));

            if (miniFillEnd > miniFillStart) {
                graphics.fill(miniFillStart, miniBarY, miniFillEnd, miniBarY + miniBarHeight, 0xFF64748B);
            }
        }

        // 搴曢儴鎻愮ず鏂囧瓧锛堝缁堟樉绀猴級
        Component hint = Component.translatable("gui.tamper.loading.hint");
        int hintWidth = this.minecraft.font.width(hint);
        graphics.drawString(this.minecraft.font, hint, centerX - hintWidth / 2, centerY + 48, 0xFF94A3B8, true);

        if (this.reload.done().isDone()) {
            if (this.fadeOutStart < 0L) {
                this.fadeOutStart = net.minecraft.Util.getMillis();
            }

            float fadeOut = (float)(net.minecraft.Util.getMillis() - this.fadeOutStart) / 1000.0F;
            if (fadeOut >= 1.0F) {
                this.fadeOutStart = -1L;
                this.tamper$lastRealTimeMs = 0L;
                this.tamper$smoothTime = 0f;
                this.tamper$stallSince = 0L;
                this.tamper$isFinalizing = false;
                this.tamper$wasTamperReload = false;
                this.tamper$lastRawProgress = -1f;
                TamperReloadScheduler.setMyReloadActive(false);
                this.minecraft.setOverlay((Overlay)null);
                this.onFinish.accept(Optional.empty());
            }
        }
    }
}
