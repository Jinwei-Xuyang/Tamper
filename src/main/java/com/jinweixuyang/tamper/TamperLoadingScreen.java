package com.jinweixuyang.tamper;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FastColor;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public class TamperLoadingScreen extends Screen {

    private static final int BRAND_PRIMARY   = 0xFF3B82F6;
    private static final int BRAND_SECONDARY = 0xFF1E40AF;
    private static final int ACCENT_COLOR    = 0xFF60A5FA;
    private static final int BG_TOP          = 0xFF0F172A;
    private static final int BG_BOTTOM       = 0xFF1E293B;
    private static final int TEXT_PRIMARY    = 0xFFF1F5F9;
    private static final int TEXT_SECONDARY  = 0xFF94A3B8;
    private static final int PROGRESS_BG     = 0xFF334155;
    private static final int PROGRESS_FILL   = 0xFF3B82F6;
    private static final int PROGRESS_GLOW   = 0xFF60A5FA;

    private float progress = 0f;
    private float visualProgress = 0f;
    private float time = 0f;
    private final List<Particle> particles = new ArrayList<>();

    private final List<Task> tasks = new ArrayList<>();
    private final AtomicInteger currentTask = new AtomicInteger(0);
    public final AtomicReference<Component> statusMessage = new AtomicReference<>(
            Component.translatable("gui.tamper.loading.preparing"));
    private volatile boolean cancelled = false;
    private volatile boolean completed = false;
    private Screen returnScreen;
    private Runnable onComplete;

    private static final float BAR_WIDTH_PCT = 0.55f;
    private static final int BAR_HEIGHT = 6;

    public TamperLoadingScreen(Component title) {
        super(title);
        initParticles();
    }

    public void setReturnScreen(Screen screen) {
        this.returnScreen = screen;
    }

    public void setOnComplete(Runnable runnable) {
        this.onComplete = runnable;
    }

    public void addTask(String name, float weight, Runnable task) {
        tasks.add(new Task(name, weight, task));
    }

    public void start() {
        if (tasks.isEmpty()) {
            complete();
            return;
        }

        Thread worker = new Thread(() -> {
            float totalWeight = 0f;
            for (Task t : tasks) totalWeight += t.weight;

            for (int i = 0; i < tasks.size() && !cancelled; i++) {
                Task task = tasks.get(i);
                currentTask.set(i);
                statusMessage.set(Component.literal(task.name));

                try {
                    task.runnable.run();
                } catch (Exception e) {
                    statusMessage.set(Component.translatable("gui.tamper.loading.error", e.getMessage()));
                    LOGGER.error("[Tamper] 加载任务失败: {}", task.name, e);
                    try { Thread.sleep(2000); } catch (InterruptedException ignored) {}
                }

                float completedWeight = 0f;
                for (int j = 0; j <= i; j++) completedWeight += tasks.get(j).weight;
                progress = completedWeight / totalWeight;
            }

            if (!cancelled) {
                progress = 1f;
                statusMessage.set(Component.translatable("gui.tamper.loading.completed"));
                try { Thread.sleep(300); } catch (InterruptedException ignored) {}
                complete();
            }
        }, "Tamper-Loading-Worker");
        worker.setDaemon(true);
        worker.start();
    }

    private void complete() {
        completed = true;
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (onComplete != null) onComplete.run();
            if (returnScreen != null) {
                mc.setScreen(returnScreen);
            } else {
                mc.setScreen(null);
            }
        });
    }

    public void cancel() {
        cancelled = true;
        statusMessage.set(Component.translatable("gui.tamper.loading.cancelled"));
    }

    public boolean isCompleted() {
        return completed;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        time += partialTick * 0.05f;

        float delta = (progress - visualProgress) * 0.15f;
        visualProgress += delta;

        renderGradientBackground(graphics);
        renderParticles(graphics, partialTick);

        int centerX = this.width / 2;
        int centerY = this.height / 2;

        // 标题
        String title = this.title.getString();
        int titleWidth = this.font.width(title);
        graphics.drawString(this.font, title, centerX - titleWidth / 2, centerY - 50, TEXT_PRIMARY, true);

        // 状态
        Component status = statusMessage.get();
        int statusWidth = this.font.width(status);
        graphics.drawString(this.font, status, centerX - statusWidth / 2, centerY - 30, TEXT_SECONDARY, true);

        // 进度条
        int barWidth = (int)(this.width * BAR_WIDTH_PCT);
        int barX = centerX - barWidth / 2;
        int barY = centerY - 10;

        renderProgressBar(graphics, barX, barY, barWidth, BAR_HEIGHT, visualProgress);

        // 百分比
        int pct = (int)(visualProgress * 100);
        String pctStr = pct + "%";
        int pctWidth = this.font.width(pctStr);
        graphics.drawString(this.font, pctStr, centerX - pctWidth / 2, barY + 12, ACCENT_COLOR, true);

        // 任务列表
        renderTaskList(graphics, centerX, barY + 28);

        // 底部提示
        Component hint = Component.translatable("gui.tamper.loading.footer");
        int hintWidth = this.font.width(hint);
        graphics.drawString(this.font, hint, centerX - hintWidth / 2, this.height - 30, TEXT_SECONDARY, true);
    }

    private void renderGradientBackground(GuiGraphics graphics) {
        graphics.fillGradient(0, 0, this.width, this.height, BG_TOP, BG_BOTTOM);
    }

    private void renderProgressBar(GuiGraphics graphics, int x, int y, int width, int height, float progress) {
        graphics.fill(x, y, x + width, y + height, PROGRESS_BG);

        int fillWidth = (int)(width * Math.min(1f, Math.max(0f, progress)));
        if (fillWidth > 0) {
            graphics.fill(x, y, x + fillWidth, y + height, PROGRESS_FILL);
            graphics.fill(x, y, x + fillWidth, y + 1, PROGRESS_GLOW);

            if (fillWidth < width) {
                int pulseX = x + fillWidth - 2;
                int pulseAlpha = (int)(128 + 64 * Math.sin(time * 8));
                int pulseColor = FastColor.ARGB32.color(pulseAlpha, 96, 165, 250);
                graphics.fill(pulseX, y - 1, pulseX + 4, y + height + 1, pulseColor);
            }
        }
    }

    private void renderTaskList(GuiGraphics graphics, int centerX, int y) {
        int current = currentTask.get();
        int start = Math.max(0, current - 1);
        int end = Math.min(tasks.size(), start + 3);

        int lineY = y;
        for (int i = start; i < end; i++) {
            Task task = tasks.get(i);
            String prefix;
            int color;
            if (i < current) {
                prefix = "\u00A7a\u2713 ";
                color = 0xFF4ADE80;
            } else if (i == current) {
                prefix = "\u00A7b\u25B8 ";
                color = ACCENT_COLOR;
            } else {
                prefix = "\u00A77  ";
                color = TEXT_SECONDARY;
            }

            String text = prefix + task.name;
            int textWidth = this.font.width(text);
            graphics.drawString(this.font, text, centerX - textWidth / 2, lineY, color, true);
            lineY += 10;
        }
    }

    private void renderParticles(GuiGraphics graphics, float partialTick) {
        for (Particle p : particles) {
            p.update(partialTick);
            int alpha = (int)(p.alpha * 255);
            int color = FastColor.ARGB32.color(alpha, 96, 165, 250);
            graphics.fill((int)p.x, (int)p.y, (int)p.x + p.size, (int)p.y + p.size, color);
        }
    }

    private void initParticles() {
        particles.clear();
        for (int i = 0; i < 30; i++) {
            particles.add(new Particle());
        }
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    public void onClose() {
        cancel();
        super.onClose();
    }

    private static class Task {
        final String name;
        final float weight;
        final Runnable runnable;

        Task(String name, float weight, Runnable runnable) {
            this.name = name;
            this.weight = weight;
            this.runnable = runnable;
        }
    }

    private class Particle {
        float x, y;
        float vx, vy;
        float alpha;
        int size;

        Particle() {
            reset();
        }

        void reset() {
            x = (float)(Math.random() * width);
            y = (float)(Math.random() * height);
            vx = (float)(Math.random() - 0.5) * 0.5f;
            vy = (float)(Math.random() - 0.5) * 0.5f - 0.3f;
            alpha = (float)(0.2 + Math.random() * 0.5);
            size = 1 + (int)(Math.random() * 2);
        }

        void update(float partialTick) {
            x += vx * partialTick;
            y += vy * partialTick;
            alpha -= 0.005f * partialTick;
            if (alpha <= 0 || y < 0 || x < 0 || x > width || y > height) {
                reset();
                y = height + 5;
                alpha = 0;
                vy = -(float)(Math.random() * 0.5 + 0.2);
            }
        }
    }

    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger(TamperLoadingScreen.class);
}