package com.jinweixuyang.tamper;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public class TamperAsyncPackWriter {
    private static final Logger LOGGER = LoggerFactory.getLogger(TamperAsyncPackWriter.class);
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Tamper-PackWriter");
        t.setDaemon(true);
        return t;
    });

    private final List<WriteOperation> pendingOperations = new ArrayList<>();
    private final List<NativeImage> pendingImages = new ArrayList<>();
    private boolean isBatching = false;

    private static TamperAsyncPackWriter INSTANCE;
    public static synchronized TamperAsyncPackWriter getInstance() {
        if (INSTANCE == null) INSTANCE = new TamperAsyncPackWriter();
        return INSTANCE;
    }

    public void beginBatch() {
        if (isBatching) {
            LOGGER.warn("[Tamper] 嵌套 beginBatch()，忽略");
            return;
        }
        isBatching = true;
        pendingOperations.clear();
        pendingImages.clear();
        LOGGER.info("[Tamper] 开始批量写入会话");
    }

    public void commitBatch(Consumer<String> progressCallback, Runnable onComplete) {
        commitBatch(progressCallback, onComplete, null);
    }

    public void commitBatch(Consumer<String> progressCallback, Runnable onComplete, Runnable preCommitCallback) {
        if (!isBatching) {
            LOGGER.warn("[Tamper] commitBatch() 但没有活动的批处理");
            if (onComplete != null) onComplete.run();
            return;
        }

        List<WriteOperation> ops = new ArrayList<>(pendingOperations);
        List<NativeImage> images = new ArrayList<>(pendingImages);
        isBatching = false;
        pendingOperations.clear();
        pendingImages.clear();

        if (ops.isEmpty()) {
            LOGGER.info("[Tamper] 批处理为空，跳过");
            if (onComplete != null) onComplete.run();
            return;
        }

        // 计算合并后的变更类型（取最严重的一项）
        TamperChangeType changeType = TamperChangeType.NONE;
        for (WriteOperation op : ops) {
            if (op.changeType.ordinal() > changeType.ordinal()) {
                changeType = op.changeType;
            }
            if (changeType == TamperChangeType.FULL) break;
        }

        if (preCommitCallback != null) {
            preCommitCallback.run();
        }

        final TamperChangeType finalChangeType = changeType;

        EXECUTOR.submit(() -> {
            boolean allSuccess = true;
            try {
                int total = ops.size();
                for (int i = 0; i < total; i++) {
                    WriteOperation op = ops.get(i);
                    if (progressCallback != null) {
                        final int idx = i;
                        final String desc = op.description;
                        net.minecraft.client.Minecraft.getInstance().execute(() ->
                                progressCallback.accept(desc + " (" + (idx + 1) + "/" + total + ")")
                        );
                    }
                    try {
                        op.execute();
                    } catch (Exception e) {
                        LOGGER.error("[Tamper] 写入操作失败: {}", op.description, e);
                        allSuccess = false;
                    }
                }

                syncFileSystem();

                LOGGER.info("[Tamper] 批量写入完成: {} 个文件, 成功: {}, 变更类型: {}",
                        total, allSuccess, finalChangeType);

                net.minecraft.client.Minecraft.getInstance().execute(() -> {
                    TamperReloadScheduler.scheduleReload(onComplete, true, finalChangeType);
                });

            } catch (Exception e) {
                LOGGER.error("[Tamper] 批量写入失败", e);
                net.minecraft.client.Minecraft.getInstance().execute(() -> {
                    if (onComplete != null) onComplete.run();
                });
            } finally {
                for (NativeImage img : images) {
                    try { img.close(); } catch (Exception ignored) {}
                }
            }
        });
    }

    public void cancelBatch() {
        if (!isBatching) return;
        isBatching = false;
        pendingOperations.clear();
        for (NativeImage img : pendingImages) {
            try { img.close(); } catch (Exception ignored) {}
        }
        pendingImages.clear();
        LOGGER.info("[Tamper] 批量写入已取消");
    }

    public boolean isBatching() {
        return isBatching;
    }

    // ==================== 写入操作（带变更类型） ====================

    public void writeTexture(ResourceLocation textureLoc, NativeImage image, String description) {
        writeTexture(textureLoc, image, description, TamperChangeType.TEXTURE_ONLY);
    }

    public void writeTexture(ResourceLocation textureLoc, NativeImage image, String description, TamperChangeType changeType) {
        if (isBatching) {
            NativeImage copy = copyImage(image);
            pendingImages.add(copy);
            pendingOperations.add(new WriteOperation(description, () -> {
                TamperPackManager.getInstance().saveTexture(textureLoc, copy);
            }, changeType));
        } else {
            TamperPackManager.getInstance().saveTexture(textureLoc, image);
        }
    }

    public void writeModelFile(Path path, JsonObject content, String description) {
        writeModelFile(path, content, description, TamperChangeType.MODEL);
    }

    public void writeModelFile(Path path, JsonObject content, String description, TamperChangeType changeType) {
        if (isBatching) {
            pendingOperations.add(new WriteOperation(description, () -> {
                writeModelFileSync(path, content);
            }, changeType));
        } else {
            writeModelFileSync(path, content);
        }
    }

    public void writeBlockState(Path path, JsonObject content, String description) {
        writeModelFile(path, content, description, TamperChangeType.MODEL);
    }

    public void updateLangFile(Path path, String key, String value, String description) {
        updateLangFile(path, key, value, description, TamperChangeType.LANG_ONLY);
    }

    public void updateLangFile(Path path, String key, String value, String description, TamperChangeType changeType) {
        if (isBatching) {
            pendingOperations.add(new WriteOperation(description, () -> {
                updateLangFileSync(path, key, value);
            }, changeType));
        } else {
            updateLangFileSync(path, key, value);
        }
    }

    // ==================== 同步写入（保持原有逻辑） ====================

    private void writeModelFileSync(Path path, JsonObject content) {
        try {
            Files.createDirectories(path.getParent());
            try (Writer w = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE,
                    StandardOpenOption.SYNC)) {
                com.google.gson.Gson gson = new com.google.gson.GsonBuilder()
                        .setPrettyPrinting().create();
                gson.toJson(content, w);
            }
        } catch (IOException e) {
            throw new RuntimeException("Failed to write model: " + path, e);
        }
    }

    private void updateLangFileSync(Path path, String key, String value) {
        try {
            JsonObject lang = new JsonObject();
            if (Files.exists(path)) {
                try (java.io.Reader r = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                    com.google.gson.JsonElement parsed = com.google.gson.JsonParser.parseReader(r);
                    if (parsed != null && parsed.isJsonObject()) {
                        lang = parsed.getAsJsonObject();
                    }
                }
            }
            lang.addProperty(key, value);
            Files.createDirectories(path.getParent());
            try (Writer w = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE,
                    StandardOpenOption.SYNC)) {
                com.google.gson.Gson gson = new com.google.gson.GsonBuilder()
                        .setPrettyPrinting().create();
                gson.toJson(lang, w);
            }
        } catch (IOException e) {
            throw new RuntimeException("Failed to update lang: " + path, e);
        }
    }

    private void syncFileSystem() {
        try {
            Path packDir = TamperPackManager.getInstance().getPackDir();
            if (packDir != null && Files.exists(packDir)) {
                try (var stream = Files.newDirectoryStream(packDir)) {
                    // 触发目录同步
                }
            }
        } catch (Exception e) {
            LOGGER.debug("[Tamper] 文件系统同步提示: {}", e.getMessage());
        }
    }

    private NativeImage copyImage(NativeImage src) {
        NativeImage copy = new NativeImage(src.getWidth(), src.getHeight(), src.format().hasAlpha());
        for (int y = 0; y < src.getHeight(); y++) {
            for (int x = 0; x < src.getWidth(); x++) {
                copy.setPixelRGBA(x, y, src.getPixelRGBA(x, y));
            }
        }
        return copy;
    }

    private static class WriteOperation {
        final String description;
        final Runnable action;
        final TamperChangeType changeType;

        WriteOperation(String description, Runnable action, TamperChangeType changeType) {
            this.description = description;
            this.action = action;
            this.changeType = changeType;
        }

        void execute() {
            action.run();
        }
    }
}