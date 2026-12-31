package com.jinweixuyang.tamper;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarInputStream;
import java.util.jar.JarOutputStream;

/**
 * 独立子模组生成器（多条目 + 配方版）。
 *
 * 生成的 jar 是真正的 javafml mod：内嵌一份预编译的通用入口类
 * （占位 modid / 占位包名已按字节替换为真实值），按 jar 内配置自注册
 * 任意数量的方块/物品，并附带数据包形式的合成配方，不依赖 Tamper 即可独立使用。
 *
 * 前置条件：主模组 resources 中必须存在 tamper_addon_template(_srg).jar
 * （由 addonTemplate sourceSet 构建，见 build.gradle 片段说明）。
 */
public class TamperAddonGenerator {
    private static final Logger LOGGER = LoggerFactory.getLogger(TamperAddonGenerator.class);

    /** 模板 jar 在主模组 jar 内的资源路径（优先 SRG，详见方法注释） */
    private static final String TEMPLATE_JAR_RESOURCE = resolveTemplateResource();
    /** 模板入口类在模板 jar 内的路径 */
    private static final String TEMPLATE_CLASS_ENTRY = "tamperaddon/AddonEntrypoint.class";
    /** 模板中的占位 modid（16 字符；真实 id 用 3 位补零池位号，保证等长替换） */
    private static final String PLACEHOLDER_MODID = "tamper_addon_000";
    /** 模板入口类的占位包名（11 字符；JPMS 禁止两个模块导出同一包，必须逐 jar 唯一） */
    private static final String PLACEHOLDER_PACKAGE = "tamperaddon";
    /** 独立子模组标记条目：池位扫描遇到此条目的 jar 时跳过恢复激活 */
    public static final String INDEPENDENT_MARKER = "tamper/independent.marker";

    // modid / 包名按"内容哈希"生成（见 contentHash）：
    //   modid  = "tamper" + 哈希前 10 位（16 字符，与占位符等长）
    //   包名   = "tad"    + 哈希 10~18 位（11 字符，与占位符等长）
    // 同内容重导出 → 同名 jar 直接覆盖；不同内容 → 不同 id，
    // 不同存档/来源的子模组可共存，天然避免命名冲突。

    // ==================== 对外数据结构 ====================

    /** 待导出条目（合并导出用） */
    public static class ExportEntry {
        public final int index;
        public final String displayName;
        public final boolean isBlock;
        public final String renderMode;
        public final NativeImage image;

        public ExportEntry(int index, String displayName, boolean isBlock, String renderMode, NativeImage image) {
            this.index = index;
            this.displayName = displayName;
            this.isBlock = isBlock;
            this.renderMode = renderMode;
            this.image = image;
        }
    }

    /** 待导出配方（已从 TamperRecipeManager.RecipeEntry 转换的中立形式） */
    public static class RecipeSpec {
        public String name;
        public String outputId;
        public int outputCount = 1;
        public String[] inputs = new String[9];
    }

    // ==================== 模板选择 ====================

    /**
     * 导出的子模组是生产构件（目标是无 Tamper 的生产实例），因此优先内嵌 SRG 模板。
     * 即使当前在 dev 环境导出，也应使用 SRG 模板——否则子模组在生产端
     * 会因 MC 方法名（mojmap vs SRG）不匹配而 NoSuchMethodError 崩溃。
     * 调试用途可用 -Dtamper.addonDevTemplate=true 强制使用 dev（mojmap）模板。
     */
    private static String resolveTemplateResource() {
        if (Boolean.getBoolean("tamper.addonDevTemplate")) {
            return "/tamper_addon_template.jar";
        }
        try {
            if (TamperAddonGenerator.class.getResource("/tamper_addon_template_srg.jar") != null) {
                return "/tamper_addon_template_srg.jar";
            }
        } catch (Throwable ignored) {}
        return "/tamper_addon_template.jar";
    }

    // ==================== 单物品导出 ====================

    public static void generate(int index, String name, boolean isBlock, NativeImage image) throws Exception {
        generate(index, name, isBlock, null, image, List.of());
    }

    public static void generate(int index, String name, boolean isBlock, String renderMode,
                                NativeImage image) throws Exception {
        generate(index, name, isBlock, renderMode, image, List.of());
    }

    /**
     * 单物品导出，附带仅与该物品相关的配方。
     */
    public static void generate(int index, String name, boolean isBlock, String renderMode,
                                NativeImage image, List<RecipeSpec> recipes) throws Exception {
        // 注册名：显示名净化；为空则回退 generated_*
        Set<String> used = new LinkedHashSet<>();
        String registryName = uniqueRegistryName(name, index,
                isBlock ? "generated_block" : "generated_item", used);

        List<ExportEntry> entries = List.of(new ExportEntry(index, name, isBlock, renderMode, image));
        List<String> registryNames = List.of(registryName);

        Path modsDir = FMLPaths.GAMEDIR.get().resolve("mods");
        Files.createDirectories(modsDir);
        // 清理旧命名方案（按池位号）的 jar
        deleteQuietly(modsDir.resolve("tamper_addon_" + index + ".jar"));
        deleteQuietly(modsDir.resolve(String.format("tamper_addon_%03d.jar", index)));

        String addonId = buildJar("pool_" + index, name, entries, registryNames, recipes);

        // 释放池位：独立子模组重启后自注册内容；池位纹理保留，已放置方块不受影响
        TamperGeneratedPool.deactivate(index);
        // 移除该物品的自定义配方（已随子模组导出，避免残留配方继续可用）
        TamperRecipeManager.removeByItem(new net.minecraft.resources.ResourceLocation(
                Tamper.MOD_ID, "gen_item_" + index));

        LOGGER.info("[Tamper] 独立子模组已导出: {}.jar -> {} (自注册 {}, 配方 {} 个, 重启后生效)",
                addonId, name, isBlock ? "block" : "item", recipes.size());
    }

    // ==================== 合并导出（全部） ====================

    /**
     * 合并导出：所有激活条目打进一个 jar（tamper_merged_addons.jar），
     * 附带全部引用关系完整的自定义配方。
     */
    public static void generateMerged(List<ExportEntry> entries, List<RecipeSpec> recipes) throws Exception {
        if (entries.isEmpty()) {
            throw new IllegalStateException("没有可导出的激活条目");
        }

        // 注册名分配（含哈希碰撞处理）
        Set<String> used = new LinkedHashSet<>();
        List<String> registryNames = new ArrayList<>();
        for (ExportEntry e : entries) {
            registryNames.add(uniqueRegistryName(e.displayName, e.index,
                    e.isBlock ? "generated_block" : "generated_item", used));
        }

        Path modsDir = FMLPaths.GAMEDIR.get().resolve("mods");
        Files.createDirectories(modsDir);
        // 清理被合并条目对应的旧单物品 jar（补零与未补零两种命名），避免内容重复
        for (ExportEntry e : entries) {
            deleteQuietly(modsDir.resolve(String.format("tamper_addon_%03d.jar", e.index)));
            deleteQuietly(modsDir.resolve("tamper_addon_" + e.index + ".jar"));
        }

        String modid = buildJar("merged", "Tamper Merged Addons", entries, registryNames, recipes);

        // 释放全部已导出池位（纹理保留，已放置方块不受影响）
        // 同时移除各自的自定义配方（已随子模组导出）
        for (ExportEntry e : entries) {
            TamperGeneratedPool.deactivate(e.index);
            TamperRecipeManager.removeByItem(new net.minecraft.resources.ResourceLocation(
                    Tamper.MOD_ID, "gen_item_" + e.index));
        }

        LOGGER.info("[Tamper] 合并子模组已导出: {}.jar (条目 {}, 配方 {} 个, 重启后生效)",
                modid, entries.size(), recipes.size());
    }

    // ==================== 配方收集 ====================

    /**
     * 收集单个物品导出应附带的配方：
     * 必须涉及该池位（作为产物或材料），且不引用任何其他自定义物品
     * （即材料仅允许"它本身 + 原版/其他 mod 物品"）。
     */
    public static List<RecipeSpec> collectRelatedRecipes(int index) {
        return collectRecipesForExport(Set.of(index), true);
    }

    /**
     * 收集合并导出应附带的配方：
     * 所有引用到的自定义物品都必须在导出集合内（否则子模组内引用悬空）。
     *
     * @param requireInvolvement true 时要求配方至少涉及集合内一个池位（单物品导出）
     */
    public static List<RecipeSpec> collectRecipesForExport(Set<Integer> indices, boolean requireInvolvement) {
        List<RecipeSpec> out = new ArrayList<>();
        for (TamperRecipeManager.RecipeEntry r : TamperRecipeManager.getRecipes()) {
            if (r == null) continue;
            boolean involves = false;
            boolean valid = true;

            // 检查产物
            if (r.outputId != null && !r.outputId.isEmpty()) {
                Integer idx = poolIndexOf(r.outputId);
                if (idx != null) {
                    if (indices.contains(idx)) involves = true;
                    else { valid = false; }
                }
            }
            // 检查材料
            if (valid && r.inputs != null) {
                for (String in : r.inputs) {
                    if (in == null || in.isEmpty()) continue;
                    Integer idx = poolIndexOf(in);
                    if (idx != null) {
                        if (indices.contains(idx)) involves = true;
                        else { valid = false; break; }
                    }
                }
            }

            if (!valid || (requireInvolvement && !involves)) continue;

            RecipeSpec spec = new RecipeSpec();
            spec.name = (r.name != null && !r.name.isEmpty()) ? r.name : "recipe";
            spec.outputId = r.outputId;
            spec.outputCount = Math.max(1, r.outputCount);
            if (r.inputs != null) {
                spec.inputs = r.inputs.clone();
            }
            out.add(spec);
        }
        return out;
    }

    /** 从 "tamper:gen_item_64" / "tamper:gen_block_64" 解析池位号；非池位 id 返回 null。 */
    private static Integer poolIndexOf(String id) {
        if (id == null || !id.startsWith("tamper:gen_")) return null;
        String path = id.substring("tamper:".length());
        int us = path.lastIndexOf('_');
        if (us < 0 || us == path.length() - 1) return null;
        try {
            return Integer.parseInt(path.substring(us + 1));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ==================== jar 构建（单物品与合并共用） ====================

    /**
     * 构建子模组 jar。
     *
     * @param manifestKey 导出清单键（"pool_N" / "merged"），用于清理上次导出的旧哈希 jar
     * @param registryNames 与 entries 一一对应的注册名
     * @return 实际使用的 modid（内容哈希生成）
     */
    private static String buildJar(String manifestKey, String displayName,
                                   List<ExportEntry> entries, List<String> registryNames,
                                   List<RecipeSpec> recipes) throws Exception {
        Path modsDir = FMLPaths.GAMEDIR.get().resolve("mods");
        Files.createDirectories(modsDir);

        // 纹理字节（先算出来，内容哈希需要）
        List<byte[]> pngBytesList = new ArrayList<>();
        for (ExportEntry e : entries) {
            pngBytesList.add(toPngBytes(e.image));
        }

        // 内容哈希 → modid / 包名（同内容同 id；不同内容不同 id，可共存）
        String hash = contentHash(entries, registryNames, pngBytesList, recipes);
        String modid = "tamper" + hash.substring(0, 10);
        String pkg = "tad" + hash.substring(10, 18);

        // 清理该清单键上次导出的旧哈希 jar，并记录新 modid
        cleanupPreviousExport(manifestKey, modid, modsDir);

        Path jarPath = modsDir.resolve(modid + ".jar");

        // id 映射：池位物品 id → 子模组新 id（用于配方改写）
        Map<String, String> idMap = new HashMap<>();
        for (int i = 0; i < entries.size(); i++) {
            idMap.put("tamper:gen_item_" + entries.get(i).index, modid + ":" + registryNames.get(i));
            idMap.put("tamper:gen_block_" + entries.get(i).index, modid + ":" + registryNames.get(i));
        }

        // 安全处理已存在的 jar（Windows 文件锁兼容）
        if (Files.exists(jarPath)) {
            Path backup = modsDir.resolve(jarPath.getFileName() + ".tmp.old");
            try {
                Files.move(jarPath, backup, StandardCopyOption.REPLACE_EXISTING);
                Files.deleteIfExists(backup);
            } catch (IOException e) {
                LOGGER.warn("[Tamper] 旧 addon jar 可能被锁定，尝试直接覆盖: {}", e.getMessage());
            }
        }

        Path tempJar = modsDir.resolve(jarPath.getFileName() + ".tmp");
        Files.deleteIfExists(tempJar);

        // 入口类字节码（modid 与包名已替换）；含全部内部类
        // （模板中的 EntryDef 等内部类是独立 class 文件，缺一即 NoClassDefFoundError）
        Map<String, byte[]> classFiles = loadPatchedEntrypointClasses(modid, pkg);

        String tomlName = tomlEscape(displayName.replace("\n", " ").replace("\r", ""));

        try (JarOutputStream jos = new JarOutputStream(
                new BufferedOutputStream(Files.newOutputStream(tempJar)))) {

            putEntry(jos, "META-INF/MANIFEST.MF",
                    "Manifest-Version: 1.0\n\n".getBytes(StandardCharsets.UTF_8));

            putEntry(jos, "pack.mcmeta", String.format(
                    "{\"pack\":{\"pack_format\":%d,\"description\":\"Tamper Addon: %s\"}}",
                    15, jsonEscape(displayName)).getBytes(StandardCharsets.UTF_8));

            putEntry(jos, "META-INF/mods.toml", buildModsToml(modid, tomlName)
                    .getBytes(StandardCharsets.UTF_8));

            // 入口类及其内部类（jar 内路径必须与新包名一致）
            for (Map.Entry<String, byte[]> cf : classFiles.entrySet()) {
                putEntry(jos, cf.getKey(), cf.getValue());
            }

            // 独立标记（池位扫描跳过）
            putEntry(jos, INDEPENDENT_MARKER, new byte[0]);

            // 入口类运行时配置（entries 数组）
            JsonObject cfg = new JsonObject();
            cfg.addProperty("name", displayName);
            JsonArray entriesArr = new JsonArray();
            for (int i = 0; i < entries.size(); i++) {
                ExportEntry e = entries.get(i);
                JsonObject o = new JsonObject();
                o.addProperty("name", registryNames.get(i));
                o.addProperty("isBlock", e.isBlock);
                o.addProperty("renderMode",
                        (e.renderMode == null || e.renderMode.isEmpty()) ? "solid" : e.renderMode);
                entriesArr.add(o);
            }
            cfg.add("entries", entriesArr);
            putEntry(jos, "tamper_addon_config.json",
                    cfg.toString().getBytes(StandardCharsets.UTF_8));

            // 资源：全部在子模组自己的命名空间下
            JsonObject lang = new JsonObject();
            for (int i = 0; i < entries.size(); i++) {
                ExportEntry e = entries.get(i);
                String rn = registryNames.get(i);
                byte[] png = pngBytesList.get(i);

                if (e.isBlock) {
                    putEntry(jos, "assets/" + modid + "/blockstates/" + rn + ".json",
                            ("{\"variants\":{\"\":{\"model\":\"" + modid + ":block/" + rn + "\"}}}")
                                    .getBytes(StandardCharsets.UTF_8));
                    // 根据渲染模式生成带 render_type 的模型 JSON（1.20.1 推荐方式，替代 setRenderLayer）
                    String renderType = (e.renderMode == null || e.renderMode.isEmpty()) ? "solid" : e.renderMode;
                    String blockModelJson;
                    if ("solid".equals(renderType)) {
                        blockModelJson = "{\"parent\":\"minecraft:block/cube_all\",\"textures\":{\"all\":\""
                                + modid + ":block/" + rn + "\"}}";
                    } else {
                        blockModelJson = "{\"parent\":\"minecraft:block/cube_all\",\"render_type\":\"minecraft:"
                                + renderType + "\",\"textures\":{\"all\":\""
                                + modid + ":block/" + rn + "\"}}";
                    }
                    putEntry(jos, "assets/" + modid + "/models/block/" + rn + ".json",
                            blockModelJson.getBytes(StandardCharsets.UTF_8));
                    putEntry(jos, "assets/" + modid + "/models/item/" + rn + ".json",
                            ("{\"parent\":\"" + modid + ":block/" + rn + "\"}")
                                    .getBytes(StandardCharsets.UTF_8));
                    putEntry(jos, "assets/" + modid + "/textures/block/" + rn + ".png", png);
                    lang.addProperty("block." + modid + "." + rn, e.displayName);
                } else {
                    putEntry(jos, "assets/" + modid + "/models/item/" + rn + ".json",
                            ("{\"parent\":\"minecraft:item/generated\",\"textures\":{\"layer0\":\""
                                    + modid + ":item/" + rn + "\"}}").getBytes(StandardCharsets.UTF_8));
                    putEntry(jos, "assets/" + modid + "/textures/item/" + rn + ".png", png);
                    lang.addProperty("item." + modid + "." + rn, e.displayName);
                }
            }

            putEntry(jos, "assets/" + modid + "/lang/zh_cn.json",
                    lang.toString().getBytes(StandardCharsets.UTF_8));
            putEntry(jos, "assets/" + modid + "/lang/en_us.json",
                    lang.toString().getBytes(StandardCharsets.UTF_8));

            // 配方（数据包 JSON，3x3 有序，与 TamperRecipe 的严格槽位匹配语义一致）
            Set<String> usedRecipeNames = new LinkedHashSet<>();
            int written = 0;
            for (RecipeSpec r : recipes) {
                JsonObject recipeJson = buildRecipeJson(r, idMap);
                if (recipeJson == null) {
                    LOGGER.warn("[Tamper] 配方 '{}' 引用了未导出的自定义物品，已跳过", r.name);
                    continue;
                }
                String fileName = uniqueRecipeFileName(r.name, usedRecipeNames);
                putEntry(jos, "data/" + modid + "/recipes/" + fileName + ".json",
                        recipeJson.toString().getBytes(StandardCharsets.UTF_8));
                written++;
            }
            LOGGER.info("[Tamper] 已写入配方 {}/{} 个", written, recipes.size());
        }

        // 原子移动到最终位置
        try {
            Files.move(tempJar, jarPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            LOGGER.warn("[Tamper] 原子移动失败，回退到复制: {}", e.getMessage());
            Files.copy(tempJar, jarPath, StandardCopyOption.REPLACE_EXISTING);
            Files.deleteIfExists(tempJar);
        }
        return modid;
    }

    // ==================== 内容哈希与导出清单 ====================

    /** 对导出内容（注册名/类型/渲染模式/纹理/配方）计算 SHA-256，取 hex 字符串。 */
    private static String contentHash(List<ExportEntry> entries, List<String> registryNames,
                                      List<byte[]> pngBytesList, List<RecipeSpec> recipes) throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        for (int i = 0; i < entries.size(); i++) {
            ExportEntry e = entries.get(i);
            md.update(registryNames.get(i).getBytes(StandardCharsets.UTF_8));
            md.update((byte) (e.isBlock ? 1 : 0));
            md.update((e.renderMode == null ? "solid" : e.renderMode).getBytes(StandardCharsets.UTF_8));
            md.update(pngBytesList.get(i));
        }
        for (RecipeSpec r : recipes) {
            md.update(String.valueOf(r.name).getBytes(StandardCharsets.UTF_8));
            md.update(String.valueOf(r.outputId).getBytes(StandardCharsets.UTF_8));
            md.update((byte) Math.max(1, r.outputCount));
            if (r.inputs != null) {
                for (String in : r.inputs) {
                    if (in != null) md.update(in.getBytes(StandardCharsets.UTF_8));
                    md.update((byte) 0);
                }
            }
        }
        byte[] digest = md.digest();
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    /** 清单文件：记录每个导出键上次使用的 modid，用于重导出时清理旧 jar。 */
    private static Path manifestPath() {
        return FMLPaths.CONFIGDIR.get().resolve("tamper/exported_addons.json");
    }

    private static void cleanupPreviousExport(String key, String newModid, Path modsDir) {
        try {
            Map<String, String> manifest = loadManifest();
            String old = manifest.get(key);
            if (old != null && !old.equals(newModid)) {
                Path oldJar = modsDir.resolve(old + ".jar");
                if (Files.exists(oldJar)) {
                    deleteQuietly(oldJar);
                    LOGGER.info("[Tamper] 已清理上次导出的旧子模组: {}", oldJar.getFileName());
                }
            }
            manifest.put(key, newModid);
            saveManifest(manifest);
        } catch (Exception e) {
            LOGGER.warn("[Tamper] 更新导出清单失败: {}", e.getMessage());
        }
    }

    private static Map<String, String> loadManifest() {
        Map<String, String> map = new HashMap<>();
        Path p = manifestPath();
        if (!Files.exists(p)) return map;
        try (var r = Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
            JsonObject json = JsonParser.parseReader(r).getAsJsonObject();
            for (String k : json.keySet()) {
                map.put(k, json.get(k).getAsString());
            }
        } catch (Exception ignored) {}
        return map;
    }

    private static void saveManifest(Map<String, String> map) {
        try {
            Path p = manifestPath();
            Files.createDirectories(p.getParent());
            JsonObject json = new JsonObject();
            for (var e : map.entrySet()) {
                json.addProperty(e.getKey(), e.getValue());
            }
            Files.writeString(p, json.toString(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("[Tamper] 保存导出清单失败: {}", e.getMessage());
        }
    }

    // ==================== 配方 JSON ====================

    /**
     * TamperRecipe（严格 3x3 逐槽匹配）→ 原版 crafting_shaped JSON。
     * 池位物品 id 经 idMap 改写；遇到未导出的自定义引用返回 null（跳过该配方）。
     */
    private static JsonObject buildRecipeJson(RecipeSpec r, Map<String, String> idMap) {
        String output = mapId(r.outputId, idMap);
        if (output == null) return null;

        JsonObject key = new JsonObject();
        Map<String, Character> assigned = new LinkedHashMap<>();
        char[] chars = "ABCDEFGHI".toCharArray();
        int next = 0;

        JsonArray pattern = new JsonArray();
        for (int row = 0; row < 3; row++) {
            StringBuilder sb = new StringBuilder(3);
            for (int col = 0; col < 3; col++) {
                String id = r.inputs != null && r.inputs.length == 9 ? r.inputs[row * 3 + col] : null;
                if (id == null || id.isEmpty()) {
                    sb.append(' ');
                    continue;
                }
                String mapped = mapId(id, idMap);
                if (mapped == null) return null;
                Character c = assigned.get(mapped);
                if (c == null) {
                    if (next >= chars.length) return null; // 不会发生（最多 9 槽）
                    c = chars[next++];
                    assigned.put(mapped, c);
                    JsonObject item = new JsonObject();
                    item.addProperty("item", mapped);
                    key.add(String.valueOf(c), item);
                }
                sb.append(c.charValue());
            }
            pattern.add(sb.toString());
        }

        JsonObject json = new JsonObject();
        json.addProperty("type", "minecraft:crafting_shaped");
        json.addProperty("category", "misc");
        json.add("pattern", pattern);
        json.add("key", key);
        JsonObject result = new JsonObject();
        result.addProperty("item", output);
        result.addProperty("count", Math.max(1, r.outputCount));
        json.add("result", result);
        return json;
    }

    /** 池位物品 id → 子模组新 id；原版/其他 mod id 原样保留；未导出的池位引用返回 null。 */
    private static String mapId(String id, Map<String, String> idMap) {
        if (id == null || id.isEmpty()) return null;
        if (id.startsWith("tamper:gen_")) return idMap.get(id);
        return id;
    }

    // ==================== 命名（含哈希碰撞处理） ====================

    /**
     * 生成唯一注册名：
     * 1) 显示名净化（小写字母/数字/下划线）；
     * 2) 冲突时追加内容短哈希（"名称#池位号" 的 31 位十六进制）——处理同名条目的碰撞；
     * 3) 哈希仍冲突（理论上极小概率）时追加池位号，再冲突则递增序号兜底。
     */
    private static String uniqueRegistryName(String displayName, int index, String fallback, Set<String> used) {
        String base = sanitizeName(displayName);
        if (base.isEmpty()) base = sanitizeName(fallback);
        if (base.isEmpty()) base = "entry_" + index;

        String candidate = base;
        if (used.contains(candidate)) {
            // 哈希碰撞处理：同名条目用短哈希区分
            String hash = Integer.toHexString((base + "#" + index).hashCode() & 0x7fffffff);
            candidate = base + "_" + hash;
            if (used.contains(candidate)) {
                candidate = base + "_" + index;
                String c0 = candidate;
                int n = 1;
                while (used.contains(candidate)) {
                    candidate = c0 + "_" + (n++);
                }
            }
        }
        used.add(candidate);
        return candidate;
    }

    /** 配方文件名唯一化（与注册名同一碰撞策略）。 */
    private static String uniqueRecipeFileName(String name, Set<String> used) {
        String base = sanitizeName(name);
        if (base.isEmpty()) base = "recipe";
        String candidate = base;
        if (used.contains(candidate)) {
            String hash = Integer.toHexString((base + "#" + used.size()).hashCode() & 0x7fffffff);
            candidate = base + "_" + hash;
            String c0 = candidate;
            int n = 1;
            while (used.contains(candidate)) {
                candidate = c0 + "_" + (n++);
            }
        }
        used.add(candidate);
        return candidate;
    }

    /** 净化为合法注册路径字符（[a-z0-9_]），其余字符折叠为下划线。 */
    private static String sanitizeName(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        boolean lastUnderscore = false;
        for (char c : s.toLowerCase().toCharArray()) {
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                sb.append(c);
                lastUnderscore = false;
            } else if (!lastUnderscore && sb.length() > 0) {
                sb.append('_');
                lastUnderscore = true;
            }
        }
        // 去掉尾部下划线
        while (sb.length() > 0 && sb.charAt(sb.length() - 1) == '_') {
            sb.deleteCharAt(sb.length() - 1);
        }
        return sb.toString();
    }

    // ==================== 模板类加载与字节替换 ====================

    /**
     * 加载模板入口类及其全部内部类（AddonEntrypoint*.class），完成字节替换。
     * 内部类是独立 class 文件（如 EntryDef），必须一并写入子模组 jar，
     * 否则运行到引用处即 NoClassDefFoundError。
     *
     * @return jar 内条目路径 → 已替换的字节码
     */
    private static Map<String, byte[]> loadPatchedEntrypointClasses(String addonId, String addonPackage) throws IOException {
        Map<String, byte[]> classes = new LinkedHashMap<>();
        try (InputStream is = TamperAddonGenerator.class.getResourceAsStream(TEMPLATE_JAR_RESOURCE)) {
            if (is == null) {
                throw new IOException("模板 jar 未找到: " + TEMPLATE_JAR_RESOURCE
                        + "（需先构建 addonTemplate sourceSet 生成模板，见 build.gradle 片段说明）");
            }
            try (JarInputStream jis = new JarInputStream(is)) {
                JarEntry e;
                while ((e = jis.getNextJarEntry()) != null) {
                    String name = e.getName();
                    // 主类与全部内部类（AddonEntrypoint.class / AddonEntrypoint$Xxx.class）
                    if (!name.startsWith("tamperaddon/AddonEntrypoint") || !name.endsWith(".class")) {
                        continue;
                    }
                    byte[] bytes = jis.readAllBytes();
                    if (TEMPLATE_CLASS_ENTRY.equals(name)) {
                        // modid 占位符只存在于主类的 @Mod 注解中
                        bytes = patchBytes(bytes, PLACEHOLDER_MODID, addonId, "modid");
                    }
                    bytes = patchBytes(bytes, PLACEHOLDER_PACKAGE, addonPackage, "包名");
                    classes.put(addonPackage + "/" + name.substring("tamperaddon/".length()), bytes);
                }
            }
        }
        if (!classes.containsKey(addonPackage + "/AddonEntrypoint.class")) {
            throw new IOException("模板 jar 中未找到入口类: " + TEMPLATE_CLASS_ENTRY);
        }
        LOGGER.debug("[Tamper] 模板来源: {}（类文件 {} 个）", TEMPLATE_JAR_RESOURCE, classes.size());
        return classes;
    }

    /**
     * class 常量池中 CONSTANT_Utf8 的等长字节替换。
     * 占位符与真实值长度一致（modid 16 字符 / 包名 11 字符），
     * 无需改写常量池长度前缀，直接覆盖字节即可。
     */
    private static byte[] patchBytes(byte[] classBytes, String placeholder, String real, String what) {
        byte[] from = placeholder.getBytes(StandardCharsets.UTF_8);
        byte[] to = real.getBytes(StandardCharsets.UTF_8);
        if (from.length != to.length) {
            throw new IllegalStateException(
                    what + "长度必须为 " + from.length + " 字符（等长替换前提）: " + real);
        }
        int found = 0;
        outer:
        for (int i = 0; i <= classBytes.length - from.length; i++) {
            for (int j = 0; j < from.length; j++) {
                if (classBytes[i + j] != from[j]) continue outer;
            }
            System.arraycopy(to, 0, classBytes, i, to.length);
            found++;
        }
        if (found == 0) {
            throw new IllegalStateException("模板类中未找到占位" + what + "，无法替换（模板构建有误？）");
        }
        LOGGER.debug("[Tamper] 模板类{}已替换 {} 处 -> {}", what, found, real);
        return classBytes;
    }

    // ==================== 工具 ====================

    private static byte[] toPngBytes(NativeImage image) throws IOException {
        Path tmpPng = Files.createTempFile("tamper_gen_", ".png");
        try {
            image.writeToFile(tmpPng.toFile());
            return Files.readAllBytes(tmpPng);
        } finally {
            Files.deleteIfExists(tmpPng);
        }
    }

    private static String buildModsToml(String addonId, String safeName) {
        return "modLoader=\"javafml\"\n" +
                "loaderVersion=\"[47,)\"\n" +
                "license=\"MIT\"\n\n" +
                "[[mods]]\n" +
                "modId=\"" + addonId + "\"\n" +
                "version=\"1.0.0\"\n" +
                "displayName=\"Tamper: " + safeName + "\"\n" +
                "description=\"Auto-generated standalone content mod by Tamper\"\n\n" +
                "[[dependencies." + addonId + "]]\n" +
                "modId=\"forge\"\n" +
                "mandatory=true\n" +
                "versionRange=\"[47,)\"\n" +
                "ordering=\"NONE\"\n" +
                "side=\"BOTH\"\n\n" +
                "[[dependencies." + addonId + "]]\n" +
                "modId=\"minecraft\"\n" +
                "mandatory=true\n" +
                "versionRange=\"[1.20.1,1.21)\"\n" +
                "ordering=\"NONE\"\n" +
                "side=\"BOTH\"\n";
    }

    private static void putEntry(JarOutputStream jos, String name, byte[] content) throws IOException {
        jos.putNextEntry(new JarEntry(name));
        jos.write(content);
        jos.closeEntry();
    }

    private static void deleteQuietly(Path p) {
        try {
            Files.deleteIfExists(p);
        } catch (IOException e) {
            LOGGER.warn("[Tamper] 无法删除旧 addon jar（可能被锁定）: {}", p.getFileName());
        }
    }

    private static String tomlEscape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String jsonEscape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
