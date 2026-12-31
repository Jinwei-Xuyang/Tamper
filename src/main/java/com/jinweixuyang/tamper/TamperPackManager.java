package com.jinweixuyang.tamper;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.Resource;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.*;

public class TamperPackManager {
    private static final Logger LOGGER = LoggerFactory.getLogger(TamperPackManager.class);
    private static TamperPackManager INSTANCE;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private Path packDir;
    private int packFormat;
    private boolean initialized = false;

    private final Set<ResourceLocation> transparentBlocks = new HashSet<>();

    private TamperPackManager() {
        this.packFormat = SharedConstants.getCurrentVersion().getPackVersion(PackType.CLIENT_RESOURCES);
    }

    public static synchronized TamperPackManager getInstance() {
        if (INSTANCE == null) INSTANCE = new TamperPackManager();
        return INSTANCE;
    }

    private void ensureInit() {
        if (initialized) return;
        this.packDir = FMLPaths.GAMEDIR.get()
                .resolve("resourcepacks")
                .resolve(TamperConfig.PACK_NAME.get());
        initPack();
        scanTransparentBlocks();
        initialized = true;
    }

    private void initPack() {
        try {
            Files.createDirectories(packDir.resolve("assets/minecraft/textures/item"));
            Path mcmeta = packDir.resolve("pack.mcmeta");
            if (!Files.exists(mcmeta)) {
                String content = String.format(
                        "{\"pack\":{\"pack_format\":%d,\"description\":\"\u00A7bTamper\u00A7r\n\u00A77In-game texture overrides\"}}",
                        packFormat
                );
                Files.writeString(mcmeta, content);
            }
        } catch (IOException e) {
            throw new RuntimeException("Failed to initialize Tamper pack", e);
        }
    }

    private void scanTransparentBlocks() {
        try {
            Path assetsDir = packDir.resolve("assets");
            if (!Files.exists(assetsDir)) return;

            try (var stream = Files.walk(assetsDir)) {
                stream.forEach(path -> {
                    String pathStr = path.toString().replace('\\', '/');
                    if (!pathStr.endsWith(".json") || !pathStr.contains("/models/block/")) return;
                    try (Reader r = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                        JsonObject json = JsonParser.parseReader(r).getAsJsonObject();
                        if (!json.has("render_type")) return;

                        String rel = assetsDir.relativize(path).toString().replace('\\', '/');
                        if (!rel.endsWith(".json")) return;
                        String noExt = rel.substring(0, rel.length() - 5);
                        int idx = noExt.indexOf("/models/block/");
                        if (idx <= 0) return;
                        String ns = noExt.substring(0, idx);
                        String blockPath = noExt.substring(idx + "/models/block/".length());
                        ResourceLocation id = new ResourceLocation(ns, blockPath);
                        transparentBlocks.add(id);
                        LOGGER.info("[Tamper] Restored transparent block: {}", id);
                    } catch (Exception ignored) {}
                });
            }
        } catch (Exception e) {
            LOGGER.error("[Tamper] Scan transparent blocks failed", e);
        }
    }

    public Path getPackDir() {
        ensureInit();
        return packDir;
    }

    private Path resolveTexturePath(ResourceLocation textureLoc) {
        String path = textureLoc.getPath();
        String ns = textureLoc.getNamespace();

        if (path.startsWith("item/")) {
            return packDir.resolve("assets/" + ns + "/textures/item/" + path.substring(5) + ".png");
        } else if (path.startsWith("block/")) {
            return packDir.resolve("assets/" + ns + "/textures/block/" + path.substring(6) + ".png");
        } else {
            return packDir.resolve("assets/" + ns + "/textures/" + path + ".png");
        }
    }

    private Path resolveTextureDir(ResourceLocation textureLoc) {
        String path = textureLoc.getPath();
        String ns = textureLoc.getNamespace();

        if (path.startsWith("item/")) {
            return packDir.resolve("assets/" + ns + "/textures/item");
        } else if (path.startsWith("block/")) {
            return packDir.resolve("assets/" + ns + "/textures/block");
        } else {
            int lastSlash = path.lastIndexOf('/');
            if (lastSlash >= 0) {
                return packDir.resolve("assets/" + ns + "/textures/" + path.substring(0, lastSlash));
            }
            return packDir.resolve("assets/" + ns + "/textures");
        }
    }

    private String resolveTextureFileName(ResourceLocation textureLoc) {
        String path = textureLoc.getPath();

        if (path.startsWith("item/")) {
            return path.substring(5) + ".png";
        } else if (path.startsWith("block/")) {
            return path.substring(6) + ".png";
        } else {
            int lastSlash = path.lastIndexOf('/');
            if (lastSlash >= 0) {
                return path.substring(lastSlash + 1) + ".png";
            }
            return path + ".png";
        }
    }

    private void atomicWriteJson(Path file, JsonObject json) throws IOException {
        Files.createDirectories(file.getParent());
        Path tempFile = file.resolveSibling(file.getFileName() + ".tmp");

        try (Writer w = Files.newBufferedWriter(tempFile, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE)) {
            GSON.toJson(json, w);
            w.flush();
        }

        Files.move(tempFile, file, StandardCopyOption.REPLACE_EXISTING);

        if (!Files.exists(file)) {
            LOGGER.error("[Tamper] 文件写入后验证失败: {}，尝试重试", file);
            try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE)) {
                GSON.toJson(json, w);
                w.flush();
            }
            if (!Files.exists(file)) {
                throw new IOException("文件写入失败（两次尝试）: " + file);
            }
        }
        LOGGER.debug("[Tamper] 文件已写入: {}", file);
    }

    private void atomicWriteString(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Path tempFile = file.resolveSibling(file.getFileName() + ".tmp");

        try (Writer w = Files.newBufferedWriter(tempFile, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE,
                StandardOpenOption.SYNC)) {
            w.write(content);
            w.flush();
        }

        Files.move(tempFile, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    // ==================== 纹理操作 ====================

    public void saveTexture(ResourceLocation textureLoc, NativeImage image) {
        ensureInit();
        try {
            Path target = resolveTexturePath(textureLoc);
            Path targetDir = target.getParent();
            Files.createDirectories(targetDir);

            Path tempFile = target.resolveSibling(target.getFileName() + ".tmp");
            image.writeToFile(tempFile.toFile());

            try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(tempFile.toFile(), "rws")) {
                raf.getChannel().force(true);
            }

            Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);

        } catch (IOException e) {
            throw new RuntimeException("Failed to save texture to pack: " + textureLoc + " -> " + e.getMessage(), e);
        }
    }

    public ResourceLocation saveConditionalTexture(ResourceLocation baseItemId, ResourceLocation baseTextureLoc,
                                                   String conditionType, String conditionValue,
                                                   NativeImage image) {
        ensureInit();
        String safeCondition = conditionValue.toLowerCase()
                .replaceAll("[^a-z0-9/._-]", "_");
        String suffix = "_" + conditionType + "_" + safeCondition;

        String basePath = baseTextureLoc.getPath();
        String variantPath = "overrides/" + baseTextureLoc.getNamespace() + "/" + basePath + suffix;
        ResourceLocation variantTexLoc = new ResourceLocation(Tamper.MOD_ID, variantPath);

        try {
            Path target = packDir.resolve("assets/tamper/textures/" + variantPath + ".png");
            Files.createDirectories(target.getParent());

            Path tempFile = target.resolveSibling(target.getFileName() + ".tmp");
            image.writeToFile(tempFile.toFile());
            try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(tempFile.toFile(), "rws")) {
                raf.getChannel().force(true);
            }
            Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);

            return variantTexLoc;
        } catch (IOException e) {
            throw new RuntimeException("Failed to save conditional texture: " + variantTexLoc, e);
        }
    }

    public NativeImage loadOverrideTexture(ResourceLocation textureLoc) {
        ensureInit();
        try {
            Path target = resolveTexturePath(textureLoc);
            if (!Files.exists(target)) {
                if (textureLoc.getNamespace().equals(Tamper.MOD_ID) &&
                        textureLoc.getPath().startsWith("overrides/")) {
                    target = packDir.resolve("assets/tamper/textures/" + textureLoc.getPath() + ".png");
                }
            }
            if (!Files.exists(target)) return null;
            try (InputStream is = Files.newInputStream(target)) {
                return NativeImage.read(is);
            }
        } catch (IOException e) {
            return null;
        }
    }

    public NativeImage loadVanillaTexture(ResourceLocation textureLoc) {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc.getResourceManager() == null) return null;
            ResourceLocation resLoc = new ResourceLocation(
                    textureLoc.getNamespace(),
                    "textures/" + textureLoc.getPath() + ".png"
            );
            Optional<Resource> opt = mc.getResourceManager().getResource(resLoc);
            if (opt.isPresent()) {
                try (InputStream is = opt.get().open()) {
                    return NativeImage.read(is);
                }
            }
        } catch (Exception e) {
            LOGGER.debug("[Tamper] Failed to load vanilla texture: {}", textureLoc);
        }
        return null;
    }

    public boolean deleteOverrideTexture(ResourceLocation textureLoc) {
        ensureInit();
        try {
            Path target = resolveTexturePath(textureLoc);
            if (Files.exists(target)) {
                Files.delete(target);
                return true;
            }
            if (textureLoc.getNamespace().equals(Tamper.MOD_ID) &&
                    textureLoc.getPath().startsWith("overrides/")) {
                target = packDir.resolve("assets/tamper/textures/" + textureLoc.getPath() + ".png");
                if (Files.exists(target)) {
                    Files.delete(target);
                    return true;
                }
            }
        } catch (IOException e) {
            LOGGER.error("[Tamper] Failed to delete override texture: {}", textureLoc, e);
        }
        return false;
    }

    // ==================== 模型文件生成（使用原子写入） ====================

    public void ensureGenBlockState(int index) throws IOException {
        ensureInit();
        Path dir = packDir.resolve("assets/tamper/blockstates");
        Path file = dir.resolve("gen_block_" + index + ".json");

        JsonObject variant = new JsonObject();
        variant.addProperty("model", "tamper:block/gen_block_" + index);
        JsonObject variants = new JsonObject();
        variants.add("", variant);
        JsonObject root = new JsonObject();
        root.add("variants", variants);

        atomicWriteJson(file, root);
    }

    public void ensurePlaceholderBlockState(int index) throws IOException {
        ensureInit();
        Path dir = packDir.resolve("assets/tamper/blockstates");
        Files.createDirectories(dir);
        Path file = dir.resolve("gen_block_" + index + ".json");

        if (Files.exists(file)) {
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                JsonObject existing = JsonParser.parseReader(r).getAsJsonObject();
                if (existing.has("variants")) {
                    JsonObject variant = existing.getAsJsonObject("variants").getAsJsonObject("");
                    if (variant.has("model")) {
                        String model = variant.get("model").getAsString();
                        if (!model.contains("placeholder")) {
                            LOGGER.debug("[Tamper] BlockState #{} 已有实际模型，跳过占位", index);
                            return;
                        }
                    }
                }
            } catch (Exception e) {
                LOGGER.warn("[Tamper] 解析现有 BlockState #{} 失败，将覆盖为占位", index);
            }
        }

        JsonObject variant = new JsonObject();
        variant.addProperty("model", "tamper:block/gen_block_" + index);
        JsonObject variants = new JsonObject();
        variants.add("", variant);
        JsonObject root = new JsonObject();
        root.add("variants", variants);

        atomicWriteJson(file, root);
        LOGGER.info("[Tamper] 占位 blockstate 已生成: gen_block_{}", index);
    }

    public void ensureGenItemModel(int index, boolean isBlock) throws IOException {
        ensureInit();
        Path dir = packDir.resolve("assets/tamper/models/item");
        Files.createDirectories(dir);

        JsonObject root = new JsonObject();
        if (isBlock) {
            root.addProperty("parent", "tamper:block/gen_block_" + index);
            Path file = dir.resolve("gen_item_" + index + ".json");
            atomicWriteJson(file, root);
        } else {
            root.addProperty("parent", "minecraft:item/generated");
            JsonObject textures = new JsonObject();
            textures.addProperty("layer0", "tamper:item/gen_" + index);
            root.add("textures", textures);
            Path file = dir.resolve("gen_item_" + index + ".json");
            atomicWriteJson(file, root);
        }
    }

    public void ensureGenLang(int index, String displayName, boolean isBlock) throws IOException {
        ensureInit();
        Path langDir = packDir.resolve("assets/tamper/lang");
        Files.createDirectories(langDir);

        String key = isBlock
                ? "block.tamper.gen_block_" + index
                : "item.tamper.gen_item_" + index;

        updateLangFile(langDir.resolve("zh_cn.json"), key, displayName);
        updateLangFile(langDir.resolve("en_us.json"), key, displayName);
    }

    private void updateLangFile(Path file, String key, String value) throws IOException {
        JsonObject lang = new JsonObject();
        if (Files.exists(file)) {
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                JsonElement parsed = JsonParser.parseReader(r);
                if (parsed != null && parsed.isJsonObject()) {
                    lang = parsed.getAsJsonObject();
                }
            } catch (Exception ignored) {}
        }
        lang.addProperty(key, value);
        atomicWriteJson(file, lang);
    }

    public void deleteGeneratedResources(int index, boolean isBlock) {
        ensureInit();
        try {
            String ns = Tamper.MOD_ID;
            if (isBlock) {
                Files.deleteIfExists(packDir.resolve("assets/" + ns + "/blockstates/gen_block_" + index + ".json"));
                Files.deleteIfExists(packDir.resolve("assets/" + ns + "/models/block/gen_block_" + index + ".json"));
                Files.deleteIfExists(packDir.resolve("assets/" + ns + "/models/item/gen_item_" + index + ".json"));
                Files.deleteIfExists(packDir.resolve("assets/" + ns + "/textures/block/gen_" + index + ".png"));
            } else {
                Files.deleteIfExists(packDir.resolve("assets/" + ns + "/models/item/gen_item_" + index + ".json"));
                Files.deleteIfExists(packDir.resolve("assets/" + ns + "/textures/item/gen_" + index + ".png"));
            }
            removeFromLang(packDir.resolve("assets/" + ns + "/lang/zh_cn.json"), index, isBlock);
            removeFromLang(packDir.resolve("assets/" + ns + "/lang/en_us.json"), index, isBlock);

            TamperGeneratedPool.markNeedsRebuild();
            LOGGER.info("[Tamper] 池位 #{} 资源已删除，已标记重建占位模型", index);

        } catch (IOException e) {
            LOGGER.error("[Tamper] Failed to delete generated resources #{}", index, e);
        }
    }

    private void removeFromLang(Path file, int index, boolean isBlock) {
        try {
            if (!Files.exists(file)) return;
            JsonObject lang;
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                JsonElement parsed = JsonParser.parseReader(r);
                if (parsed == null || !parsed.isJsonObject()) return;
                lang = parsed.getAsJsonObject();
            }
            String key = isBlock
                    ? "block.tamper.gen_block_" + index
                    : "item.tamper.gen_item_" + index;
            if (lang.has(key)) {
                lang.remove(key);
                atomicWriteJson(file, lang);
            }
        } catch (IOException e) {
            LOGGER.error("[Tamper] Failed to remove lang entry", e);
        }
    }

    public boolean isBlockTransparent(ResourceLocation blockId) {
        return transparentBlocks.contains(blockId);
    }

    // ==================== 透明模型处理（关键重构：Tamper 自定义方块走 BlockState，原版走模型覆写） ====================

    // ===== 修复：对 Tamper 自定义方块也处理 translucent，确保半透明像素正确渲染 =====
    public boolean ensureTransparentModel(ResourceLocation blockId, ResourceLocation textureLoc, NativeImage image, String preferredRenderType) {
        if (blockId == null) return false;

        boolean hasCutout = false;
        boolean hasTranslucent = false;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int a = (image.getPixelRGBA(x, y) >> 24) & 0xFF;
                if (a == 0) hasCutout = true;
                else if (a < 255) hasTranslucent = true;
            }
        }

        if (!hasCutout && !hasTranslucent) {
            transparentBlocks.remove(blockId);
            return false;
        }

        String renderType = hasTranslucent ? "minecraft:translucent" : "minecraft:cutout";
        if (preferredRenderType != null) {
            renderType = preferredRenderType;
        }

        // ===== Tamper 自定义方块：渲染层完全由 TamperBakedModel + BlockState 动态控制，无需修改模型文件 =====
        if (blockId.getNamespace().equals(Tamper.MOD_ID) && blockId.getPath().startsWith("gen_block_")) {
            transparentBlocks.add(blockId);
            LOGGER.info("[Tamper] Tamper 方块 {} 标记为透明，由 TamperBakedModel + BlockState 动态控制", blockId);
            return false; // 无文件变更，无需重载
        }

        // 原版方块：保持旧逻辑，写入模型文件
        String ns = blockId.getNamespace();
        String blockPath = blockId.getPath();

        boolean changed = false;

        try {
            if (writeModelRenderType(ns, "models/block/" + blockPath + ".json", renderType)) {
                changed = true;
            }

            if (processBlockStateModels(ns, blockPath, renderType)) {
                changed = true;
            }
        } catch (Exception e) {
            LOGGER.warn("[Tamper] Compatibility issue processing transparent model for {} (may use custom model loader), texture saved only.", blockId);
        }

        if (changed) {
            transparentBlocks.add(blockId);
            LOGGER.info("[Tamper] Written render_type={} for {}", renderType, blockId);
        }

        return changed;
    }

    private boolean processBlockStateModels(String namespace, String blockPath, String renderType) {
        boolean anyChanged = false;
        try {
            ResourceLocation blockStateId = new ResourceLocation(namespace, "blockstates/" + blockPath + ".json");
            Optional<Resource> opt = Minecraft.getInstance().getResourceManager().getResource(blockStateId);
            if (!opt.isPresent()) return false;

            JsonObject json;
            try (Reader r = new InputStreamReader(opt.get().open(), StandardCharsets.UTF_8)) {
                json = JsonParser.parseReader(r).getAsJsonObject();
            }

            Set<String> modelPaths = new HashSet<>();
            collectModels(json, modelPaths);

            for (String modelPath : modelPaths) {
                if (modelPath.contains(":")) {
                    String[] parts = modelPath.split(":", 2);
                    String modelNs = parts[0];
                    String modelPathNoNs = parts[1];
                    if (writeModelRenderType(modelNs, "models/" + modelPathNoNs + ".json", renderType)) {
                        anyChanged = true;
                    }
                } else {
                    if (writeModelRenderType(namespace, "models/" + modelPath + ".json", renderType)) {
                        anyChanged = true;
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.error("[Tamper] Failed to process blockstate models: {}:{}", namespace, blockPath, e);
        }
        return anyChanged;
    }

    private void collectModels(JsonElement element, Set<String> out) {
        if (element == null || element.isJsonNull()) return;

        if (element.isJsonObject()) {
            JsonObject obj = element.getAsJsonObject();
            if (obj.has("model") && obj.get("model").isJsonPrimitive()) {
                out.add(obj.get("model").getAsString());
            }
            for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
                collectModels(entry.getValue(), out);
            }
        } else if (element.isJsonArray()) {
            JsonArray arr = element.getAsJsonArray();
            for (JsonElement e : arr) {
                collectModels(e, out);
            }
        }
    }

    private boolean writeModelRenderType(String namespace, String modelFilePath, String renderType) {
        try {
            Path modelDir = packDir.resolve("assets/" + namespace + "/models/block");
            String fileName = modelFilePath.substring(modelFilePath.lastIndexOf('/') + 1);
            Path modelFile = modelDir.resolve(fileName);

            JsonObject json;
            if (Files.exists(modelFile)) {
                try (Reader r = Files.newBufferedReader(modelFile, StandardCharsets.UTF_8)) {
                    json = JsonParser.parseReader(r).getAsJsonObject();
                }
            } else {
                Optional<Resource> opt = Minecraft.getInstance().getResourceManager().getResource(
                        new ResourceLocation(namespace, modelFilePath)
                );
                if (!opt.isPresent()) return false;
                try (Reader r = new InputStreamReader(opt.get().open(), StandardCharsets.UTF_8)) {
                    json = JsonParser.parseReader(r).getAsJsonObject();
                }
            }

            if (json.has("render_type") && json.get("render_type").getAsString().equals(renderType)) {
                return false;
            }

            json.addProperty("render_type", renderType);
            atomicWriteJson(modelFile, json);
            return true;
        } catch (Exception e) {
            LOGGER.error("[Tamper] Failed to write render_type: {} {}", namespace, modelFilePath, e);
            return false;
        }
    }

    public boolean deleteBlockStateModels(ResourceLocation blockId) {
        if (blockId == null) return false;
        transparentBlocks.remove(blockId);
        String ns = blockId.getNamespace();
        String blockPath = blockId.getPath();
        boolean anyDeleted = false;

        try {
            Path baseModel = packDir.resolve("assets/" + ns + "/models/block/" + blockPath + ".json");
            if (Files.exists(baseModel)) {
                Files.delete(baseModel);
                anyDeleted = true;
            }

            ResourceLocation blockStateId = new ResourceLocation(ns, "blockstates/" + blockPath + ".json");
            Optional<Resource> opt = Minecraft.getInstance().getResourceManager().getResource(blockStateId);
            if (opt.isPresent()) {
                JsonObject json;
                try (Reader r = new InputStreamReader(opt.get().open(), StandardCharsets.UTF_8)) {
                    json = JsonParser.parseReader(r).getAsJsonObject();
                }
                Set<String> modelPaths = new HashSet<>();
                collectModels(json, modelPaths);
                for (String modelPath : modelPaths) {
                    String fileName;
                    if (modelPath.contains(":")) {
                        String[] parts = modelPath.split(":", 2);
                        fileName = parts[1].substring(parts[1].lastIndexOf('/') + 1) + ".json";
                    } else {
                        fileName = modelPath.substring(modelPath.lastIndexOf('/') + 1) + ".json";
                    }
                    Path variantModel = packDir.resolve("assets/" + ns + "/models/block/" + fileName);
                    if (Files.exists(variantModel)) {
                        Files.delete(variantModel);
                        anyDeleted = true;
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.error("[Tamper] Failed to delete blockstate models", e);
        }
        return anyDeleted;
    }

    public String getSavedRenderType(ResourceLocation blockId) {
        ensureInit();
        String ns = blockId.getNamespace();
        String blockPath = blockId.getPath();
        Path modelFile = packDir.resolve("assets/" + ns + "/models/block/" + blockPath + ".json");
        if (!Files.exists(modelFile)) return null;
        try (Reader r = Files.newBufferedReader(modelFile, StandardCharsets.UTF_8)) {
            JsonObject json = JsonParser.parseReader(r).getAsJsonObject();
            if (json.has("render_type")) {
                return json.get("render_type").getAsString();
            }
        } catch (Exception e) {
            LOGGER.error("[Tamper] Failed to read render_type", e);
        }
        return null;
    }

    public void ensureLoaded() {
        ensureInit();
        Minecraft mc = Minecraft.getInstance();
        if (mc.options == null) return;

        List<String> selectedPacks = mc.options.resourcePacks;
        String packId = "file/" + TamperConfig.PACK_NAME.get();
        boolean changed = false;

        if (!selectedPacks.contains(packId)) {
            selectedPacks.add(packId);
            changed = true;
            LOGGER.info("[Tamper] Resource pack first enabled: {}", packId);
        } else {
            int lastIndex = selectedPacks.size() - 1;
            int currentIndex = selectedPacks.indexOf(packId);
            if (currentIndex != lastIndex) {
                selectedPacks.remove(packId);
                selectedPacks.add(packId);
                changed = true;
                LOGGER.info("[Tamper] Resource pack priority raised: {}", packId);
            }
        }

        if (changed) {
            mc.options.save();
            var repo = mc.getResourcePackRepository();
            repo.reload();
            repo.setSelected(new ArrayList<>(selectedPacks));
        }
    }

    // ==================== 占位资源预生成（关键：永存，创建/回收无需重载） ====================

    /** 清理旧版 render_type 方案遗留的模型/方块状态文件（如 gen_block_0_cutout.json），
     *  避免被 scanTransparentBlocks 误恢复为不存在的"透明方块"。 */
    public void cleanupLegacyRenderTypeFiles() {
        ensureInit();
        try {
            java.util.regex.Pattern legacy = java.util.regex.Pattern
                    .compile("gen_block_\\d+_(cutout|translucent)\\.json");
            Path[] dirs = {
                    packDir.resolve("assets/tamper/models/block"),
                    packDir.resolve("assets/tamper/blockstates")
            };
            for (Path dir : dirs) {
                if (!Files.exists(dir)) continue;
                try (var stream = Files.list(dir)) {
                    for (Path p : stream.toList()) {
                        if (legacy.matcher(p.getFileName().toString()).matches()) {
                            Files.deleteIfExists(p);
                            LOGGER.info("[Tamper] 已清理旧版渲染层文件: {}", p.getFileName());
                        }
                    }
                }
            }
            transparentBlocks.removeIf(id -> Tamper.MOD_ID.equals(id.getNamespace())
                    && id.getPath().matches("gen_block_\\d+_(cutout|translucent)"));
        } catch (Exception e) {
            LOGGER.warn("[Tamper] 清理旧版渲染层文件失败: {}", e.getMessage());
        }
    }

    public void ensureAllPlaceholderResources() {
        ensureInit();
        cleanupLegacyRenderTypeFiles();
        for (int i = 0; i < TamperGeneratedPool.BLOCK_POOL_SIZE; i++) {
            try {
                ensurePlaceholderBlockState(i);
                ensurePlaceholderBlockModel(i);
                ensurePlaceholderItemModel(i, true);
                ensurePlaceholderTexture("block/gen_" + i);
            } catch (IOException e) {
                LOGGER.error("[Tamper] 预生成占位资源失败 #{}", i, e);
            }
        }
        for (int i = TamperGeneratedPool.BLOCK_POOL_SIZE; i < TamperGeneratedPool.POOL_SIZE; i++) {
            try {
                ensurePlaceholderItemModel(i, false);
                ensurePlaceholderTexture("item/gen_" + i);
            } catch (IOException e) {
                LOGGER.error("[Tamper] 预生成占位物品资源失败 #{}", i, e);
            }
        }
        try {
            ensureAtlasConfig(); // 生成 atlases/blocks.json
        } catch (IOException e) {
            LOGGER.error("[Tamper] 生成 Atlas 配置失败", e);
        }
        LOGGER.info("[Tamper] 所有占位资源预生成完成");
    }

    /** 生成 assets/minecraft/atlases/blocks.json，预注册所有池位纹理到 Atlas */
    private void ensureAtlasConfig() throws IOException {
        Path atlasDir = packDir.resolve("assets/minecraft/atlases");
        Files.createDirectories(atlasDir);
        Path file = atlasDir.resolve("blocks.json");

        // 如果已存在且大小合理，跳过
        if (Files.exists(file)) {
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                JsonObject existing = JsonParser.parseReader(r).getAsJsonObject();
                if (existing.has("sources")) {
                    JsonArray arr = existing.getAsJsonArray("sources");
                    if (arr != null && arr.size() >= TamperGeneratedPool.POOL_SIZE) {
                        LOGGER.debug("[Tamper] Atlas 配置已存在且完整，跳过");
                        return;
                    }
                }
            } catch (Exception ignored) {}
        }

        JsonObject root = new JsonObject();
        JsonArray sources = new JsonArray();

        for (int i = 0; i < TamperGeneratedPool.BLOCK_POOL_SIZE; i++) {
            JsonObject source = new JsonObject();
            source.addProperty("type", "single");
            source.addProperty("resource", "tamper:block/gen_" + i);
            sources.add(source);
        }
        for (int i = TamperGeneratedPool.BLOCK_POOL_SIZE; i < TamperGeneratedPool.POOL_SIZE; i++) {
            JsonObject source = new JsonObject();
            source.addProperty("type", "single");
            source.addProperty("resource", "tamper:item/gen_" + i);
            sources.add(source);
        }

        root.add("sources", sources);
        atomicWriteJson(file, root);
        LOGGER.info("[Tamper] Atlas 配置已生成: {} 个纹理条目", sources.size());
    }

    /** 预生成 16×16 全透明占位 PNG，确保 Atlas 始终有 sprite */
    private void ensurePlaceholderTexture(String path) throws IOException {
        Path texFile = packDir.resolve("assets/tamper/textures/" + path + ".png");
        if (Files.exists(texFile)) return;

        Files.createDirectories(texFile.getParent());
        NativeImage placeholder = new NativeImage(NativeImage.Format.RGBA, 16, 16, true);
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                placeholder.setPixelRGBA(x, y, 0); // 全透明
            }
        }
        placeholder.writeToFile(texFile.toFile());
        placeholder.close();
        LOGGER.debug("[Tamper] 占位纹理已生成: {}", path);
    }

    public void ensurePlaceholderBlockModel(int index) throws IOException {
        ensureInit();
        Path dir = packDir.resolve("assets/tamper/models/block");
        Files.createDirectories(dir);
        Path file = dir.resolve("gen_block_" + index + ".json");

        // 完美热重载方案：模型 JSON 不再包含 render_type，渲染层完全由 TamperBakedModel 动态控制
        JsonObject expected = new JsonObject();
        expected.addProperty("parent", "minecraft:block/cube_all");
        JsonObject textures = new JsonObject();
        textures.addProperty("all", "tamper:block/gen_" + index);
        expected.add("textures", textures);

        if (Files.exists(file)) {
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                JsonObject existing = JsonParser.parseReader(r).getAsJsonObject();
                // 检查是否已是无 render_type 的占位模型
                if (!existing.has("render_type") && existing.has("parent") && existing.has("textures")) {
                    JsonObject existingTex = existing.getAsJsonObject("textures");
                    if (existingTex != null && existingTex.has("all")
                            && existingTex.get("all").getAsString().equals("tamper:block/gen_" + index)) {
                        return; // 已有正确的占位，跳过
                    }
                }
                LOGGER.warn("[Tamper] BlockModel #{} 内容不匹配（可能残留 render_type），将覆盖为无 render_type 占位", index);
            } catch (Exception e) {
                LOGGER.warn("[Tamper] BlockModel #{} 解析失败，将覆盖为占位", index);
            }
        }

        atomicWriteJson(file, expected);
        LOGGER.info("[Tamper] 占位方块模型已生成/修复: gen_block_{} (无 render_type，由 TamperBakedModel 动态控制)", index);
    }

    public void ensurePlaceholderItemModel(int index, boolean isBlock) throws IOException {
        ensureInit();
        Path dir = packDir.resolve("assets/tamper/models/item");
        Files.createDirectories(dir);
        Path file = dir.resolve("gen_item_" + index + ".json");

        JsonObject expected = new JsonObject();
        if (isBlock) {
            expected.addProperty("parent", "tamper:block/gen_block_" + index);
        } else {
            expected.addProperty("parent", "minecraft:item/generated");
            JsonObject textures = new JsonObject();
            textures.addProperty("layer0", "tamper:item/gen_" + index);
            expected.add("textures", textures);
        }

        if (Files.exists(file)) {
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                JsonObject existing = JsonParser.parseReader(r).getAsJsonObject();
                // 占位模型不应包含 render_type（渲染层由 TamperBakedModel 动态控制）
                if (!existing.has("render_type") && existing.has("parent") && existing.has("textures")) {
                    JsonObject existingTex = existing.getAsJsonObject("textures");
                    if (existingTex != null && existingTex.has("layer0")
                            && existingTex.get("layer0").getAsString().equals("tamper:item/gen_" + index)) {
                        return; // 已有正确的占位，跳过
                    }
                    if (existingTex != null && existingTex.has("all")
                            && existingTex.get("all").getAsString().equals("tamper:block/gen_" + index)) {
                        return; // block-item 占位，跳过
                    }
                }
                LOGGER.warn("[Tamper] ItemModel #{} 内容不匹配（可能残留 render_type 或路径错误），将覆盖为占位", index);
            } catch (Exception e) {
                LOGGER.warn("[Tamper] ItemModel #{} 解析失败，将覆盖为占位", index);
            }
        }

        atomicWriteJson(file, expected);
        LOGGER.info("[Tamper] 占位方块模型已生成/修复: gen_block_{}", index);
    }

    public void restorePlaceholderBlockState(int index) throws IOException {
        ensureInit();
        Path dir = packDir.resolve("assets/tamper/blockstates");
        Files.createDirectories(dir);
        Path file = dir.resolve("gen_block_" + index + ".json");

        JsonObject variant = new JsonObject();
        variant.addProperty("model", "tamper:block/gen_block_" + index);
        JsonObject variants = new JsonObject();
        variants.add("", variant);
        JsonObject root = new JsonObject();
        root.add("variants", variants);

        atomicWriteJson(file, root);
        LOGGER.info("[Tamper] 占位 blockstate 已恢复: gen_block_{}", index);
    }

    // ==================== 透明模型覆盖（新方案：不再写入 render_type，仅保留空实现兼容旧调用） ====================

    public void ensureGenBlockModel(int index, String renderType) throws IOException {
        ensureInit();
        Path dir = packDir.resolve("assets/tamper/models/block");
        Files.createDirectories(dir);
        Path file = dir.resolve("gen_block_" + index + ".json");

        // 完美热重载方案：模型 JSON 不再包含 render_type
        JsonObject textures = new JsonObject();
        textures.addProperty("all", "tamper:block/gen_" + index);
        JsonObject root = new JsonObject();
        root.addProperty("parent", "minecraft:block/cube_all");
        root.add("textures", textures);

        atomicWriteJson(file, root);
    }

    public void ensureGenBlockModel(int index) throws IOException {
        ensureGenBlockModel(index, null);
    }

    // ===== 修复：恢复实际功能，回收时调用以确保模型文件状态正确 =====
    public void restorePlaceholderBlockModel(int index) throws IOException {
        ensureInit();
        Path dir = packDir.resolve("assets/tamper/models/block");
        Files.createDirectories(dir);
        Path file = dir.resolve("gen_block_" + index + ".json");

        // 完美热重载方案：恢复为无 render_type 的占位模型
        JsonObject expected = new JsonObject();
        expected.addProperty("parent", "minecraft:block/cube_all");
        JsonObject textures = new JsonObject();
        textures.addProperty("all", "tamper:block/gen_" + index);
        expected.add("textures", textures);

        atomicWriteJson(file, expected);
        LOGGER.info("[Tamper] 占位方块模型已恢复: gen_block_{} (无 render_type)", index);
    }

    // ==================== 回收专用：轻量删除 ====================

    /**
     * 【已废弃】渲染层现由 TamperBakedModel 根据 BlockState 的 RENDER_MODE 属性动态控制，
     * 无需修改模型 JSON 文件。保留此方法作为兼容层，始终返回 false（无文件变更）。
     */
    @Deprecated
    public boolean setBlockRenderType(int index, String renderType) {
        LOGGER.debug("[Tamper] setBlockRenderType({}) 已废弃，渲染层由 TamperBakedModel 动态控制", index);
        return false;
    }

    public void deleteTexture(int index, boolean isBlock) {
        ensureInit();
        try {
            String ns = Tamper.MOD_ID;
            if (isBlock) {
                Files.deleteIfExists(packDir.resolve("assets/" + ns + "/textures/block/gen_" + index + ".png"));
            } else {
                Files.deleteIfExists(packDir.resolve("assets/" + ns + "/textures/item/gen_" + index + ".png"));
            }
        } catch (IOException e) {
            LOGGER.error("[Tamper] 删除纹理失败 #{}", index, e);
        }
    }

    /**
     * 清理池位资源：保留占位模型，只删纹理和语言。
     * 新方案：不再恢复占位模型，因为模型文件从未被修改。
     */
    public void deleteGeneratedResources(int index, boolean isBlock, String renderType) {
        ensureInit();
        try {
            deleteTexture(index, isBlock);
            ensurePlaceholderItemModel(index, isBlock);
            String ns = Tamper.MOD_ID;
            removeFromLang(packDir.resolve("assets/" + ns + "/lang/zh_cn.json"), index, isBlock);
            removeFromLang(packDir.resolve("assets/" + ns + "/lang/en_us.json"), index, isBlock);
            LOGGER.info("[Tamper] 池位 #{} 资源已清理", index);
        } catch (Exception e) {
            LOGGER.error("[Tamper] 清理资源失败 #{}", index, e);
        }
    }
}