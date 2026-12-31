package com.jinweixuyang.tamper;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LoadingOverlay;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

public class TamperReloadScheduler {
    private static final Logger LOGGER = LoggerFactory.getLogger(TamperReloadScheduler.class);

    private static final AtomicBoolean pendingReload = new AtomicBoolean(false);
    private static final AtomicBoolean reloadInProgress = new AtomicBoolean(false);
    private static final AtomicBoolean myReloadActive = new AtomicBoolean(false);
    private static final AtomicReference<Runnable> postReloadCallback = new AtomicReference<>();

    // ===== 全局操作锁：防止生成/回收并发导致 Atlas 损坏 =====
    private static final ReentrantLock OPERATION_LOCK = new ReentrantLock();

    // ===== 公开静态字段：供 Mixin 直接读取 =====
    public static volatile long reloadStartTimeMs = 0L;

    // ===== 重载历史与预估 =====
    private static final List<Long> reloadHistory = new ArrayList<>();
    private static final int MAX_HISTORY = 5;
    private static long estimatedReloadTime = 30000L;
    private static final long ABSOLUTE_TIMEOUT_MS = 300000L;

    public static boolean isMyReloadActive() {
        return myReloadActive.get();
    }

    public static void setMyReloadActive(boolean active) {
        myReloadActive.set(active);
    }

    // ===== 操作锁 API =====
    public static boolean tryLockOperation() {
        return OPERATION_LOCK.tryLock();
    }

    public static void unlockOperation() {
        // 防御：对未持有的 ReentrantLock 解锁会抛 IllegalMonitorStateException
        // 直接崩溃游戏（曾因 saveRenderTypeOnly/handleTamperBlockRenderMode
        // 双重 endOperation 触发）。降级为 WARN 日志。
        if (OPERATION_LOCK.isHeldByCurrentThread()) {
            OPERATION_LOCK.unlock();
        } else {
            LOGGER.warn("[Tamper] unlockOperation: 当前线程未持有操作锁（重复解锁？）",
                    new IllegalStateException("stack trace"));
        }
    }

    public static boolean isOperationLocked() {
        return OPERATION_LOCK.isHeldByCurrentThread();
    }

    // ===== 时间 API =====

    public static long getCurrentReloadElapsedMs() {
        if (reloadStartTimeMs <= 0) return 0;
        return System.currentTimeMillis() - reloadStartTimeMs;
    }

    public static long getEstimatedReloadTimeMs() {
        return estimatedReloadTime;
    }

    public static long getDynamicEstimatedTotalMs(float currentProgress, long elapsedMs) {
        if (elapsedMs < 0) elapsedMs = 0;
        long historical = estimatedReloadTime;

        if (currentProgress < 0.05f || elapsedMs < 1500) {
            return Math.max(historical, elapsedMs + 10000);
        }

        long linear = (long) (elapsedMs / Math.max(currentProgress, 0.01f));
        long minLinear = (long) (historical * 0.5);
        long maxLinear = (long) (historical * 2.0);
        long clampedLinear = Math.max(minLinear, Math.min(maxLinear, linear));

        long blended = (long) (historical * 0.8 + clampedLinear * 0.2);

        if (currentProgress > 0.95f) {
            if (elapsedMs > historical) {
                return elapsedMs + 8000;
            } else {
                return historical;
            }
        }

        return Math.max(blended, elapsedMs + 3000);
    }

    public static String formatDuration(long ms) {
        if (ms < 0) ms = 0;
        if (ms > 3600000L) {
            long hours = ms / 3600000L;
            long minutes = (ms % 3600000L) / 60000L;
            return String.format("%dh%02dm", hours, minutes);
        }
        long totalSeconds = ms / 1000;
        long minutes = totalSeconds / 60;
        long seconds = totalSeconds % 60;
        long tenths = (ms % 1000) / 100;
        if (minutes > 0) {
            return String.format("%d:%02d.%d", minutes, seconds, tenths);
        }
        return String.format("%d.%ds", seconds, tenths);
    }

    public static boolean isReloadPending() {
        return pendingReload.get() || reloadInProgress.get();
    }

    public static boolean isReloadInProgress() {
        return reloadInProgress.get();
    }

    // ===== 调度入口 =====

    public static void scheduleReload() {
        scheduleReload(null, true, true);
    }

    public static void scheduleReload(Runnable onComplete) {
        scheduleReload(onComplete, true, true);
    }

    public static void scheduleReload(Runnable onComplete, boolean showOverlay) {
        scheduleReload(onComplete, showOverlay, true);
    }

    /**
     * @param hasChanges 是否有实际文件变更。false 时直接执行回调并跳过重载。
     */
    public static void scheduleReload(Runnable onComplete, boolean showOverlay, boolean hasChanges) {
        if (!hasChanges) {
            LOGGER.info("[Tamper] 无资源变更，跳过重载");
            if (onComplete != null) {
                try { onComplete.run(); } catch (Exception e) {
                    LOGGER.warn("[Tamper] 完成回调异常", e);
                }
            }
            return;
        }

        if (onComplete != null) {
            Runnable existing = postReloadCallback.getAndSet(null);
            postReloadCallback.set(() -> {
                if (existing != null) {
                    try { existing.run(); } catch (Exception e) {
                        LOGGER.warn("[Tamper] 前置回调异常", e);
                    }
                }
                try { onComplete.run(); } catch (Exception e) {
                    LOGGER.warn("[Tamper] 完成回调异常", e);
                }
            });
        }

        if (reloadInProgress.get()) {
            LOGGER.debug("[Tamper] 重载进行中，请求已排队");
            pendingReload.set(true);
            return;
        }

        if (!pendingReload.compareAndSet(false, true)) {
            LOGGER.debug("[Tamper] 重载已调度，跳过重复请求");
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            LOGGER.error("[Tamper] Minecraft 实例为 null，无法调度重载");
            pendingReload.set(false);
            return;
        }

        LOGGER.info("[Tamper] 资源包重载已调度 (showOverlay={}, 历史平均={}s)",
                showOverlay, estimatedReloadTime / 1000);

        mc.tell(() -> mc.tell(() -> {
            try {
                executeReload(showOverlay);
            } catch (Exception e) {
                LOGGER.error("[Tamper] 执行重载失败", e);
                finishReload(mc, e);
            }
        }));
    }

    // ===== 执行重载 =====

    private static void executeReload(boolean showOverlay) {
        if (reloadInProgress.get()) return;

        reloadInProgress.set(true);
        pendingReload.set(false);
        myReloadActive.set(showOverlay);
        reloadStartTimeMs = System.currentTimeMillis();

        Minecraft mc = Minecraft.getInstance();
        try {
            // 播放提示音，确认操作已触发
            playReloadSound(mc);

            if (isLoadingOverlayActive(mc)) {
                mc.setOverlay(null);
                LOGGER.debug("[Tamper] 已清除旧 LoadingOverlay");
            }

            TamperGeneratedPool.rebuildResourcePackForActivated();
            TamperPackManager packMgr = TamperPackManager.getInstance();
            packMgr.ensureLoaded();

            LOGGER.info("[Tamper] 开始执行资源包重载... (历史平均耗时: {}s)",
                    estimatedReloadTime / 1000);

            CompletableFuture<Void> future = mc.reloadResourcePacks();
            future.whenComplete((v, ex) -> {
                mc.execute(() -> finishReload(mc, ex));
            });

            startTimeoutGuard(mc);

        } catch (Exception e) {
            LOGGER.error("[Tamper] 启动重载失败", e);
            finishReload(mc, e);
        }
    }

    private static void playReloadSound(Minecraft mc) {
        try {
            if (mc.getSoundManager() == null) return;

            Object rawSound = SoundEvents.NOTE_BLOCK_PLING;
            SoundEvent sound;
            if (rawSound instanceof SoundEvent) {
                sound = (SoundEvent) rawSound;
            } else {
                sound = ((net.minecraft.core.Holder<SoundEvent>) rawSound).value();
            }

            final SoundEvent finalSound = sound;
            // pitch=1.5f 更尖锐醒目，volume=1.0f 最大音量
            mc.execute(() -> mc.getSoundManager().play(
                    SimpleSoundInstance.forUI(finalSound, 1.5f, 1.0f)
            ));
        } catch (Exception e) {
            LOGGER.debug("[Tamper] 播放重载提示音失败: {}", e.getMessage());
        }
    }

    private static void startTimeoutGuard(Minecraft mc) {
        Thread guard = new Thread(() -> {
            try {
                Thread.sleep(ABSOLUTE_TIMEOUT_MS);
                if (reloadInProgress.get()) {
                    LOGGER.error("[Tamper] 资源包重载绝对超时 ({}ms)，强制结束", ABSOLUTE_TIMEOUT_MS);
                    mc.execute(() -> finishReload(mc,
                            new RuntimeException("Reload timeout after " + ABSOLUTE_TIMEOUT_MS + "ms")));
                }
            } catch (InterruptedException ignored) {}
        }, "Tamper-ReloadTimeoutGuard");
        guard.setDaemon(true);
        guard.start();
    }

    private static boolean isLoadingOverlayActive(Minecraft mc) {
        try {
            Field overlayField = Minecraft.class.getDeclaredField("overlay");
            overlayField.setAccessible(true);
            Object overlay = overlayField.get(mc);
            return overlay instanceof LoadingOverlay;
        } catch (Exception e) {
            LOGGER.debug("[Tamper] 反射检查 overlay 失败: {}", e.getMessage());
            return false;
        }
    }

    private static void finishReload(Minecraft mc, Throwable error) {
        if (!reloadInProgress.get()) return;
        reloadInProgress.set(false);

        long duration = System.currentTimeMillis() - reloadStartTimeMs;
        reloadStartTimeMs = 0L;
        if (error != null) {
            LOGGER.error("[Tamper] 资源包重载失败 (耗时 {}ms): {}", duration, error.getMessage());
        } else {
            LOGGER.info("[Tamper] 资源包重载完成，耗时 {}ms", duration);
            recordReloadDuration(duration);
        }

        Runnable callback = postReloadCallback.getAndSet(null);
        if (callback != null) {
            try {
                callback.run();
            } catch (Exception e) {
                LOGGER.warn("[Tamper] 重载后回调异常", e);
            }
        }

        checkPendingReload();
    }

    private static void recordReloadDuration(long duration) {
        reloadHistory.add(duration);
        if (reloadHistory.size() > MAX_HISTORY) reloadHistory.remove(0);
        long sum = 0;
        for (long t : reloadHistory) sum += t;
        estimatedReloadTime = sum / reloadHistory.size();
        LOGGER.info("[Tamper] 更新重载预估时间: {}ms (基于最近 {} 次)", estimatedReloadTime, reloadHistory.size());
    }

    private static void checkPendingReload() {
        if (pendingReload.compareAndSet(true, false)) {
            LOGGER.info("[Tamper] 执行排队的重载请求");
            Minecraft mc = Minecraft.getInstance();
            if (mc != null) {
                mc.tell(() -> mc.tell(() -> executeReload(true)));
            }
        }
    }

    // ===== 按变更类型调度的入口 =====

    public static void scheduleReload(TamperChangeType changeType) {
        scheduleReload(null, true, changeType);
    }

    public static void scheduleReload(Runnable onComplete, TamperChangeType changeType) {
        scheduleReload(onComplete, true, changeType);
    }

    /**
     * 根据变更类型智能决定是否触发全量资源重载。
     * TEXTURE_ONLY / RECIPE_ONLY / LANG_ONLY / NONE 完全绕过 reloadResourcePacks()。
     */
    public static void scheduleReload(Runnable onComplete, boolean showOverlay, TamperChangeType changeType) {
        switch (changeType) {
            case NONE -> {
                LOGGER.info("[Tamper] 无资源变更，跳过重载");
                if (onComplete != null) {
                    try { onComplete.run(); } catch (Exception e) {
                        LOGGER.warn("[Tamper] 完成回调异常", e);
                    }
                }
            }
            case TEXTURE_ONLY -> {
                LOGGER.info("[Tamper] 仅纹理变更，Atlas 已直传，跳过全量重载");
                if (onComplete != null) {
                    try { onComplete.run(); } catch (Exception e) {
                        LOGGER.warn("[Tamper] 完成回调异常", e);
                    }
                }
            }
            case RECIPE_ONLY -> {
                LOGGER.info("[Tamper] 仅配方变更，已实时注入，跳过全量重载");
                if (onComplete != null) {
                    try { onComplete.run(); } catch (Exception e) {
                        LOGGER.warn("[Tamper] 完成回调异常", e);
                    }
                }
            }
            case LANG_ONLY -> {
                LOGGER.info("[Tamper] 仅语言变更，执行热更新");
                TamperLangHotReload.reloadTamperLang();
                if (onComplete != null) {
                    try { onComplete.run(); } catch (Exception e) {
                        LOGGER.warn("[Tamper] 完成回调异常", e);
                    }
                }
            }
            case MODEL, FULL -> {
                // 必须全量重载
                scheduleReload(onComplete, showOverlay);
            }
            default -> scheduleReload(onComplete, showOverlay);
        }
    }

}
