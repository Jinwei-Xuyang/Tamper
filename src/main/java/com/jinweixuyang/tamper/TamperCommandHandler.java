package com.jinweixuyang.tamper;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Client command handler.
 *
 * Commands:
 * - /tamper set <item> <imagePath>           Overwrite existing item texture
 * - /tamper create <type> <name> <imagePath>  Activate a new block/item in pool
 * - /tamper export <index>                    Export activated item as .jar sub-mod
 * - /tamper export all                        Export all activated items
 * - /tamper delete <index>                    Deactivate specified pool slot
 * - /tamper inspect <item>                    Diagnose item model/texture/NBT structure
 */
@Mod.EventBusSubscriber(modid = Tamper.MOD_ID, value = Dist.CLIENT)
public class TamperCommandHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger(TamperCommandHandler.class);

    /**
     * Extended FaceInfo supporting derived item variants.
     *
     * variantType:
     *   "base"      - Base item texture (standard path)
     *   "model"     - Texture found via model parsing
     *   "override"  - Texture from a model override (sub-item variant)
     *   "atlas"     - Texture found via atlas scan
     *   "submodel"  - Specific sub-model target path for override-based variants
     */
    public static class FaceInfo {
        public final String displayName;
        public final ResourceLocation textureLoc;
        public final String variantType;
        public final String variantInfo;      // e.g., override predicate, sub-model path
        public final ResourceLocation subModelPath; // For override variants: the target model path

        public FaceInfo(String displayName, ResourceLocation textureLoc) {
            this(displayName, textureLoc, "base", "", null);
        }

        public FaceInfo(String displayName, ResourceLocation textureLoc,
                        String variantType, String variantInfo) {
            this(displayName, textureLoc, variantType, variantInfo, null);
        }

        public FaceInfo(String displayName, ResourceLocation textureLoc,
                        String variantType, String variantInfo,
                        ResourceLocation subModelPath) {
            this.displayName = displayName;
            this.textureLoc = textureLoc;
            this.variantType = variantType;
            this.variantInfo = variantInfo;
            this.subModelPath = subModelPath;
        }

        public boolean isVariant() {
            return !"base".equals(variantType);
        }

        public boolean isOverrideVariant() {
            return "override".equals(variantType);
        }
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(
            Commands.literal("tamper")
                .requires(source -> source.hasPermission(2))
                // ===== Overwrite existing texture =====
                .then(Commands.literal("set")
                    .then(Commands.argument("item", ResourceLocationArgument.id())
                        .then(Commands.argument("imagePath", StringArgumentType.greedyString())
                            .executes(ctx -> {
                                ResourceLocation itemId = ResourceLocationArgument.getId(ctx, "item");
                                String path = StringArgumentType.getString(ctx, "imagePath");
                                try {
                                    List<FaceInfo> faces = detectFaces(itemId);
                                    if (faces.isEmpty()) {
                                        ctx.getSource().sendFailure(
                                            Component.translatable("chat.tamper.error.texture_not_found", itemId)
                                        );
                                        return 0;
                                    }
                                    ResourceLocation textureLoc = faces.get(0).textureLoc;
                                    updateTexture(itemId, textureLoc, new File(path));
                                    ctx.getSource().sendSuccess(
                                        () -> Component.translatable("chat.tamper.success.overwrite_cmd", itemId, textureLoc),
                                        false
                                    );
                                    return 1;
                                } catch (Exception e) {
                                    ctx.getSource().sendFailure(Component.literal("\u00A7b[Tamper] \u00A7c" + e.getMessage()));
                                    e.printStackTrace();
                                    return 0;
                                }
                            })
                        )
                    )
                )

                // ===== Activate pool item/block =====
                .then(Commands.literal("create")
                    .then(Commands.argument("type", StringArgumentType.word())
                        .then(Commands.argument("name", StringArgumentType.string())
                            .then(Commands.argument("imagePath", StringArgumentType.greedyString())
                                .executes(ctx -> {
                                    String type = StringArgumentType.getString(ctx, "type");
                                    String name = StringArgumentType.getString(ctx, "name");
                                    String path = StringArgumentType.getString(ctx, "imagePath");
                                    boolean isBlock = type.equalsIgnoreCase("block");

                                    int index = TamperGeneratedPool.allocate(isBlock);
                                    if (index < 0) {
                                        ctx.getSource().sendFailure(
                                            Component.translatable("chat.tamper.error.pool_full")
                                        );
                                        return 0;
                                    }

                                    // ===== create 命令 =====
                                    try (NativeImage img = NativeImage.read(new FileInputStream(new File(path)))) {
                                        TamperPackManager packMgr = TamperPackManager.getInstance();

                                        ResourceLocation texLoc = new ResourceLocation(
                                                Tamper.MOD_ID,
                                                (isBlock ? "block/gen_" : "item/gen_") + index
                                        );
                                        packMgr.saveTexture(texLoc, img);

                                        // 占位模型已预生成，无需再创建
                                        packMgr.ensureGenLang(index, name, isBlock);

                                        TamperGeneratedPool.activate(index, name, isBlock, null);

                                        packMgr.ensureLoaded();
                                        // 命令行无法 Atlas 直传，保守触发重载
                                        TamperReloadScheduler.scheduleReload(TamperChangeType.MODEL);

                                        ItemStack stack = new ItemStack(
                                                isBlock ? TamperGeneratedPool.BLOCKS.get(index).get().asItem()
                                                        : TamperGeneratedPool.ITEMS.get(index).get()
                                        );
                                        stack.setHoverName(Component.translatable("chat.tamper.source_prefix", name));
                                        stack.getOrCreateTag().putBoolean("tamper:source", true);

                                        ctx.getSource().getPlayerOrException().addItem(stack);

                                        ctx.getSource().sendSuccess(
                                            () -> Component.translatable("chat.tamper.success.created", name, index, Component.translatable(isBlock ? "gui.tamper.code.type.block" : "gui.tamper.code.type.item")),
                                            false
                                        );
                                        return 1;
                                    } catch (Exception e) {
                                        TamperGeneratedPool.release(index);
                                        ctx.getSource().sendFailure(Component.literal("\u00A7b[Tamper] \u00A7c" + e.getMessage()));
                                        e.printStackTrace();
                                        return 0;
                                    }
                                })
                            )
                        )
                    )
                )

                // ===== Export as .jar sub-mod =====
                .then(Commands.literal("export")
                    .then(Commands.argument("index", StringArgumentType.word())
                        .executes(ctx -> {
                            String indexStr = StringArgumentType.getString(ctx, "index");
                            if (indexStr.equalsIgnoreCase("all")) {
                                return exportAll(ctx.getSource());
                            }
                            try {
                                int index = Integer.parseInt(indexStr);
                                return exportOne(index, ctx.getSource());
                            } catch (NumberFormatException e) {
                                ctx.getSource().sendFailure(Component.translatable("chat.tamper.error.invalid_index", indexStr));
                                return 0;
                            }
                        })
                    )
                )

                    // ===== Delete (deactivate) =====
                    .then(Commands.literal("delete")
                            .then(Commands.argument("index", IntegerArgumentType.integer())
                                    .executes(ctx -> {
                                        int index = IntegerArgumentType.getInteger(ctx, "index");
                                        if (!TamperGeneratedPool.isActivated(index)) {
                                            ctx.getSource().sendFailure(Component.translatable("chat.tamper.error.pool_inactive", index));
                                            return 0;
                                        }
                                        var info = TamperGeneratedPool.getActivatedInfo(index);
                                        if (info == null) {
                                            ctx.getSource().sendFailure(Component.translatable("chat.tamper.error.pool_data_error"));
                                            return 0;
                                        }
                                        TamperPackManager packMgr = TamperPackManager.getInstance();
                                        packMgr.deleteTexture(index, info.isBlock);
                                        if (info.isBlock && info.renderType != null) {
                                            try {
                                                packMgr.restorePlaceholderBlockModel(index);
                                            } catch (IOException e) {
                                                LOGGER.error("[Tamper] 恢复占位模型失败 #{}", index, e);
                                                ctx.getSource().sendFailure(
                                                        Component.translatable("chat.tamper.error.restore_model_failed", index, e.getMessage())
                                                );
                                                return 0;
                                            }
                                        }
                                        TamperNetwork.CHANNEL.sendToServer(new TamperNetwork.DeactivatePoolPacket(index));
                                        TamperGeneratedPool.deactivate(index);
                                        TamperReloadScheduler.scheduleReload(TamperChangeType.MODEL);
                                        ctx.getSource().sendSuccess(
                                                () -> Component.translatable("chat.tamper.success.deleted", index),
                                                false
                                        );
                                        return 1;
                                    })
                            )
                    )
                // ===== Inspect / Diagnose =====
                .then(Commands.literal("inspect")
                    .then(Commands.argument("item", ResourceLocationArgument.id())
                        .executes(ctx -> {
                            ResourceLocation itemId = ResourceLocationArgument.getId(ctx, "item");
                            return runInspect(itemId, ctx.getSource());
                        })
                    )
                )

                // ===== List activated =====
                .then(Commands.literal("list")
                    .executes(ctx -> {
                        var activated = TamperGeneratedPool.getAllActivated();
                        if (activated.isEmpty()) {
                            ctx.getSource().sendSuccess(() -> Component.translatable("chat.tamper.info.no_activated"), false);
                            return 1;
                        }
                        ctx.getSource().sendSuccess(() -> Component.translatable("chat.tamper.info.activated_items", activated.size()), false);
                        for (var entry : activated.entrySet()) {
                            int idx = entry.getKey();
                            var info = entry.getValue();
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                Component.translatable("chat.tamper.info.activated_entry", idx, info.displayName, Component.translatable(info.isBlock ? "gui.tamper.code.type.block" : "gui.tamper.code.type.item")).getString()
                            ), false);
                        }
                        return 1;
                    })
                )
                    // ===== 自动化测试（新增）=====
                    .then(Commands.literal("test")
                            .executes(ctx -> {
                                TamperClientTestRunner.runSuite(ctx.getSource(), TamperClientTestRunner.TestMode.FULL);
                                return 1;
                            })
                            .then(Commands.literal("create")
                                    .executes(ctx -> {
                                        TamperClientTestRunner.runSuite(ctx.getSource(), TamperClientTestRunner.TestMode.CREATE);
                                        return 1;
                                    }))
                            .then(Commands.literal("overwrite")
                                    .executes(ctx -> {
                                        TamperClientTestRunner.runSuite(ctx.getSource(), TamperClientTestRunner.TestMode.OVERWRITE);
                                        return 1;
                                    }))
                            .then(Commands.literal("recycle")
                                    .executes(ctx -> {
                                        TamperClientTestRunner.runSuite(ctx.getSource(), TamperClientTestRunner.TestMode.RECYCLE);
                                        return 1;
                                    }))
                    )
        );
    }

    // ========== Inspect / Diagnose Command ==========

    private static int runInspect(ResourceLocation itemId, net.minecraft.commands.CommandSourceStack source) {
        source.sendSuccess(() -> Component.literal("\u00A7b=== Tamper Inspect: \u00A7f" + itemId + " \u00A7b==="), false);

        Minecraft mc = Minecraft.getInstance();
        Item item = ForgeRegistries.ITEMS.getValue(itemId);

        // 1. Basic info
        if (item == null || item == net.minecraft.world.item.Items.AIR) {
            source.sendFailure(Component.literal("\u00A7cItem not registered"));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("\u00A77Class: \u00A7f" + item.getClass().getName()), false);

        // 2. Detect all faces (including variants)
        List<FaceInfo> faces = detectFaces(itemId);
        int[] counts = {0, 0};
        for (FaceInfo f : faces) {
            if (f.isVariant()) counts[1]++; else counts[0]++;
        }
        final int finalBaseCount = counts[0];
        final int finalVariantCount = counts[1];
        source.sendSuccess(() -> Component.literal(
            "\u00A7eDetected \u00A7f" + faces.size() + "\u00A7e textures (" +
            finalBaseCount + " base + " + finalVariantCount + " variants)"
        ), false);

        for (int i = 0; i < faces.size(); i++) {
            final int idx = i;
            final FaceInfo face = faces.get(i);
            final String typeColor = face.isOverrideVariant() ? "\u00A7d" : (face.isVariant() ? "\u00A7e" : "\u00A7f");
            source.sendSuccess(() -> Component.literal(
                "  " + typeColor + "[" + idx + "] \u00A77" + face.textureLoc +
                (face.variantInfo.isEmpty() ? "" : " \u00A78(" + face.variantInfo + ")")
            ), false);
        }

        // 3. Check for NBT differentiation
        detectNbtVariants(itemId, source);

        // 4. Check override registry
        var registryOverrides = TamperOverrideRegistry.getInstance().getAllForItem(itemId);
        if (!registryOverrides.isEmpty()) {
            source.sendSuccess(() -> Component.literal("\u00A7eRegistered conditional overrides: \u00A7f" + registryOverrides.size()), false);
            for (var oe : registryOverrides) {
                source.sendSuccess(() -> Component.literal(
                    "  \u00A77[" + oe.conditionType + "=" + oe.conditionValue + "] -> " + oe.overrideTexture
                ), false);
            }
        }

        return 1;
    }

    // ========== NBT Variant Detection ==========

    private static void detectNbtVariants(ResourceLocation itemId, net.minecraft.commands.CommandSourceStack source) {
        try {
            // Try to detect if this item class has NBT-based differentiation
            // by checking known NBT tag names via reflection on item class
            Item item = ForgeRegistries.ITEMS.getValue(itemId);
            if (item == null) return;

            Class<?> clazz = item.getClass();
            boolean foundVariantField = false;

            // Check for common variant-related fields
            for (Field f : clazz.getDeclaredFields()) {
                String name = f.getName().toLowerCase();
                if (name.contains("type") || name.contains("variant") || name.contains("color") ||
                    name.contains("style") || name.contains("mode") || name.contains("tier")) {
                    source.sendSuccess(() -> Component.literal(
                        "\u00A7e[Potential variant field] \u00A7f" + f.getName() + " \u00A77(" + f.getType().getSimpleName() + ")"
                    ), false);
                    foundVariantField = true;
                }
            }

            // Check parent classes
            Class<?> superClass = clazz.getSuperclass();
            while (superClass != null && superClass != Object.class) {
                final Class<?> currentSuper = superClass;
                for (Field fld : currentSuper.getDeclaredFields()) {
                    String name = fld.getName().toLowerCase();
                    if (name.contains("type") || name.contains("variant") || name.contains("color")) {
                        final String fldName = fld.getName();
                        source.sendSuccess(() -> Component.literal(
                            "\u00A7e[Inherited field] \u00A7f" + currentSuper.getSimpleName() + "." + fldName
                        ), false);
                        foundVariantField = true;
                    }
                }
                superClass = superClass.getSuperclass();
            }

            if (!foundVariantField) {
                source.sendSuccess(() -> Component.literal("\u00A77No obvious NBT variant fields detected"), false);
            }
        } catch (Exception e) {
            source.sendSuccess(() -> Component.literal("\u00A77NBT inspection skipped"), false);
        }
    }

    // ========== Export ==========

    private static int exportOne(int index, net.minecraft.commands.CommandSourceStack source) {
        var info = TamperGeneratedPool.getActivatedInfo(index);
        if (info == null) {
            source.sendFailure(Component.translatable("chat.tamper.error.pool_inactive_export", index));
            return 0;
        }

        try {
            ResourceLocation texLoc = new ResourceLocation(
                    Tamper.MOD_ID,
                    (info.isBlock ? "block/gen_" : "item/gen_") + index
            );
            NativeImage image = TamperPackManager.getInstance().loadOverrideTexture(texLoc);
            if (image == null) {
                source.sendFailure(Component.translatable("chat.tamper.error.texture_missing", index));
                return 0;
            }

            // 附带仅与该物品相关的配方（材料仅允许"它本身 + 原版/其他 mod 物品"）
            var relatedRecipes = TamperAddonGenerator.collectRelatedRecipes(index);
            TamperAddonGenerator.generate(index, info.displayName, info.isBlock, info.renderType, image, relatedRecipes);
            image.close();

            source.sendSuccess(
                    () -> Component.translatable("chat.tamper.success.exported", info.displayName, index)
                            .append(Component.literal("\n"))
                            .append(Component.translatable("chat.tamper.info.restart_required")),
                    false
            );
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.translatable("chat.tamper.error.export_failed", e.getMessage()));
            e.printStackTrace();
            return 0;
        }
    }

    private static int exportAll(net.minecraft.commands.CommandSourceStack source) {
        var activated = TamperGeneratedPool.getAllActivated();
        if (activated.isEmpty()) {
            source.sendFailure(Component.translatable("chat.tamper.error.no_activated"));
            return 0;
        }

        // 合并导出：所有激活条目打进一个独立子模组 jar，附带全部自定义配方
        try {
            List<TamperAddonGenerator.ExportEntry> entries = new ArrayList<>();
            int skipped = 0;
            for (var e : activated.entrySet()) {
                int index = e.getKey();
                var info = e.getValue();
                ResourceLocation texLoc = new ResourceLocation(
                        Tamper.MOD_ID,
                        (info.isBlock ? "block/gen_" : "item/gen_") + index
                );
                NativeImage image = TamperPackManager.getInstance().loadOverrideTexture(texLoc);
                if (image == null) {
                    LOGGER.warn("[Tamper] 合并导出跳过池位 #{}（纹理缺失）", index);
                    skipped++;
                    continue;
                }
                entries.add(new TamperAddonGenerator.ExportEntry(
                        index, info.displayName, info.isBlock, info.renderType, image));
            }

            if (entries.isEmpty()) {
                source.sendFailure(Component.translatable("chat.tamper.error.texture_missing", -1));
                return 0;
            }

            // 收集引用关系完整的全部配方（只含已导出自定义物品与原版/其他 mod 材料）
            var recipes = TamperAddonGenerator.collectRecipesForExport(
                    new HashSet<>(activated.keySet()), false);

            TamperAddonGenerator.generateMerged(entries, recipes);
            for (var en : entries) {
                try { en.image.close(); } catch (Exception ignored) {}
            }

            final int count = entries.size();
            final int total = activated.size();
            final int recipeCount = recipes.size();
            final int skip = skipped;
            source.sendSuccess(
                () -> Component.translatable("chat.tamper.success.export_complete", count, total)
                        .append(Component.literal(" (merged, recipes: " + recipeCount
                                + (skip > 0 ? ", skipped: " + skip : "") + ")"))
                        .append(Component.literal("\n"))
                        .append(Component.translatable("chat.tamper.info.restart_required")),
                false
            );
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.translatable("chat.tamper.error.export_failed", e.getMessage()));
            e.printStackTrace();
            return 0;
        }
    }

    // ========== Texture Overwrite (Existing Functionality) ==========

    public static void updateTexture(ResourceLocation itemId, ResourceLocation textureLoc, File imageFile) throws Exception {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            throw new IllegalStateException(Component.translatable("chat.tamper.error.need_world").getString());
        }

        TamperPackManager packManager = TamperPackManager.getInstance();
        TextureAtlas atlas = (TextureAtlas) mc.getTextureManager()
                .getTexture(InventoryMenu.BLOCK_ATLAS);

        TextureAtlasSprite sprite = atlas.getSprite(textureLoc);

        if (isMissingSprite(sprite)) {
            String path = textureLoc.getPath();
            if (path.startsWith("item/")) {
                String blockPath = "block/" + path.substring(5);
                ResourceLocation blockLoc = new ResourceLocation(
                        textureLoc.getNamespace(), blockPath);
                LOGGER.warn("[Tamper] item/ not found, trying: {}", blockLoc);
                sprite = atlas.getSprite(blockLoc);
                if (!isMissingSprite(sprite)) {
                    textureLoc = blockLoc;
                } else {
                    LOGGER.warn("[Tamper]  -> block/ also not found, trying fuzzy search");
                    String keyword = path.substring(5);
                    List<FaceInfo> matches = findMatchingFaces(atlas, textureLoc.getNamespace(), keyword);
                    if (!matches.isEmpty()) {
                        applyToMultipleFaces(itemId, atlas, matches, imageFile, packManager);
                        return;
                    }
                    throw new RuntimeException(Component.translatable("chat.tamper.error.texture_not_found", textureLoc).getString());
                }
            } else {
                throw new RuntimeException(Component.translatable("chat.tamper.error.texture_not_found", textureLoc).getString());
            }
        }

        applySingleFace(itemId, atlas, sprite, textureLoc, imageFile, packManager);
    }

    private static void applySingleFace(ResourceLocation itemId, TextureAtlas atlas, TextureAtlasSprite sprite,
                                        ResourceLocation textureLoc, File imageFile,
                                        TamperPackManager packManager) throws Exception {
        int w = sprite.contents().width();
        int h = sprite.contents().height();
        int atlasX = sprite.getX();
        int atlasY = sprite.getY();

        NativeImage scaledImage;
        try (InputStream is = new FileInputStream(imageFile);
             NativeImage src = NativeImage.read(is)) {
            scaledImage = new NativeImage(w, h, false);
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int srcX = x * src.getWidth() / w;
                    int srcY = y * src.getHeight() / h;
                    scaledImage.setPixelRGBA(x, y, src.getPixelRGBA(srcX, srcY));
                }
            }
        }

        packManager.saveTexture(textureLoc, scaledImage);
        boolean needsReload = packManager.ensureTransparentModel(itemId, textureLoc, scaledImage, null);

        RenderSystem.bindTexture(atlas.getId());
        scaledImage.upload(0, atlasX, atlasY, false);
        RenderSystem.bindTexture(0);

        scaledImage.close();

        // 只有实际写入了模型文件（render_type 变更）时才触发重载
        if (needsReload) {
            TamperReloadScheduler.scheduleReload(() -> {
                Minecraft mc = Minecraft.getInstance();
                if (mc.level != null) {
                    mc.levelRenderer.allChanged();
                }
            }, true, TamperChangeType.MODEL);
        }
        // 否则：Atlas 已更新，无需任何操作
    }

    private static void applyToMultipleFaces(ResourceLocation itemId, TextureAtlas atlas, List<FaceInfo> faces,
                                             File imageFile, TamperPackManager packManager) throws Exception {
        if (faces.isEmpty()) return;

        TextureAtlasSprite first = atlas.getSprite(faces.get(0).textureLoc);
        int w = first.contents().width();
        int h = first.contents().height();

        NativeImage scaledImage;
        try (InputStream is = new FileInputStream(imageFile);
             NativeImage src = NativeImage.read(is)) {
            scaledImage = new NativeImage(w, h, false);
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int srcX = x * src.getWidth() / w;
                    int srcY = y * src.getHeight() / h;
                    scaledImage.setPixelRGBA(x, y, src.getPixelRGBA(srcX, srcY));
                }
            }
        }

        boolean needsReload = false;

        for (FaceInfo face : faces) {
            TextureAtlasSprite sprite = atlas.getSprite(face.textureLoc);
            if (isMissingSprite(sprite)) continue;

            int tw = sprite.contents().width();
            int th = sprite.contents().height();
            int atlasX = sprite.getX();
            int atlasY = sprite.getY();

            NativeImage finalImage = scaledImage;
            if (tw != w || th != h) {
                finalImage = new NativeImage(tw, th, false);
                for (int y = 0; y < th; y++) {
                    for (int x = 0; x < tw; x++) {
                        int srcX = x * w / tw;
                        int srcY = y * h / th;
                        finalImage.setPixelRGBA(x, y, scaledImage.getPixelRGBA(srcX, srcY));
                    }
                }
            }



            packManager.saveTexture(face.textureLoc, finalImage);
            if (packManager.ensureTransparentModel(itemId, face.textureLoc, finalImage, null)) {
                needsReload = true;
            }

            RenderSystem.bindTexture(atlas.getId());
            finalImage.upload(0, atlasX, atlasY, false);
            RenderSystem.bindTexture(0);

            if (finalImage != scaledImage) finalImage.close();
        }

        scaledImage.close();
        packManager.ensureLoaded();

        // 仅当至少一个面触发了模型更新时才重载
        if (needsReload) {
            TamperReloadScheduler.scheduleReload(() -> {
                Minecraft mc = Minecraft.getInstance();
                if (mc.level != null) {
                    mc.levelRenderer.allChanged();
                }
            }, true, TamperChangeType.MODEL);
        }
        // 否则：所有纹理已通过 Atlas 直传生效，无需重载
    }

    // ========== Enhanced Face Detection with Override Parsing ==========

    /**
     * Main face detection entry point.
     * Returns all textures associated with an item, including variant textures
     * discovered via model overrides.
     */
    public static List<FaceInfo> detectFaces(ResourceLocation itemId) {
        List<FaceInfo> faces = new ArrayList<>();
        Minecraft mc = Minecraft.getInstance();
        TextureAtlas atlas = (TextureAtlas) mc.getTextureManager()
                .getTexture(InventoryMenu.BLOCK_ATLAS);

        // 1. Standard paths
        ResourceLocation itemLoc = new ResourceLocation(
                itemId.getNamespace(), "item/" + itemId.getPath());
        if (!isMissingSprite(atlas.getSprite(itemLoc))) {
            faces.add(new FaceInfo("gui.tamper.face.item", itemLoc, "base", ""));
        }

        ResourceLocation blockLoc = new ResourceLocation(
                itemId.getNamespace(), "block/" + itemId.getPath());
        if (!isMissingSprite(atlas.getSprite(blockLoc))) {
            faces.add(new FaceInfo("gui.tamper.face.block", blockLoc, "base", ""));
        }

        // 2. Model-based detection (includes override parsing)
        List<ResourceLocation> modelTextures = resolveModelTextures(
                itemId.getNamespace(), itemId.getPath(), true);
        for (ResourceLocation tex : modelTextures) {
            if (!isMissingSprite(atlas.getSprite(tex))) {
                String display;
                if (tex.getPath().startsWith("item/")) {
                    display = "gui.tamper.face.item_model";
                } else if (tex.getPath().startsWith("block/")) {
                    display = "gui.tamper.face.block_model";
                } else {
                    display = "gui.tamper.face.custom";
                }
                boolean exists = false;
                for (FaceInfo f : faces) {
                    if (f.textureLoc.equals(tex)) { exists = true; break; }
                }
                if (!exists) {
                    faces.add(new FaceInfo(display, tex, "model", "from_model"));
                }
            }
        }

        // 3. Fuzzy prefix matching (block variants)
        List<FaceInfo> fuzzyMatches = findMatchingFaces(atlas, itemId.getNamespace(), itemId.getPath());
        for (FaceInfo fm : fuzzyMatches) {
            boolean exists = false;
            for (FaceInfo f : faces) {
                if (f.textureLoc.equals(fm.textureLoc)) { exists = true; break; }
            }
            if (!exists) faces.add(fm);
        }

        // 4. Global atlas scan for non-standard paths
        if (faces.isEmpty()) {
            List<FaceInfo> globalMatches = findGlobalAtlasMatches(atlas, itemId.getNamespace(), itemId.getPath());
            for (FaceInfo gm : globalMatches) {
                boolean exists = false;
                for (FaceInfo f : faces) {
                    if (f.textureLoc.equals(gm.textureLoc)) { exists = true; break; }
                }
                if (!exists) faces.add(gm);
            }
        }

        return faces;
    }

    // ========== Model Override Parsing ==========

    /**
     * Resolve all textures from a model, including those from override sub-models.
     */
    private static List<ResourceLocation> resolveModelTextures(
            String namespace, String path, boolean isItem) {
        Set<ResourceLocation> result = new LinkedHashSet<>();
        Set<String> visited = new HashSet<>();
        resolveModelTexturesRecursive(namespace, path, isItem, result, visited);
        return new ArrayList<>(result);
    }

    private static void resolveModelTexturesRecursive(String namespace, String path, boolean isItem,
                                                      Set<ResourceLocation> out, Set<String> visited) {
        String key = namespace + ":" + path + (isItem ? "_item" : "_block");
        if (visited.contains(key)) return;
        visited.add(key);

        String prefix = isItem ? "models/item/" : "models/block/";
        try {
            Optional<Resource> opt = Minecraft.getInstance().getResourceManager()
                    .getResource(new ResourceLocation(namespace, prefix + path + ".json"));
            if (!opt.isPresent()) return;

            JsonObject json;
            try (Reader r = new InputStreamReader(opt.get().open(), StandardCharsets.UTF_8)) {
                json = JsonParser.parseReader(r).getAsJsonObject();
            }

            // Parse textures
            if (json.has("textures")) {
                JsonObject tex = json.getAsJsonObject("textures");
                for (Map.Entry<String, JsonElement> entry : tex.entrySet()) {
                    if (!entry.getValue().isJsonPrimitive()) continue;
                    String texPath = entry.getValue().getAsString();
                    if (texPath.startsWith("#")) continue;
                    ResourceLocation texLoc;
                    if (texPath.contains(":")) {
                        String[] parts = texPath.split(":", 2);
                        texLoc = new ResourceLocation(parts[0], parts[1]);
                    } else {
                        texLoc = new ResourceLocation(namespace, texPath);
                    }
                    out.add(texLoc);
                }
            }

            // Parse model overrides (key addition!)
            if (json.has("overrides")) {
                JsonArray overrides = json.getAsJsonArray("overrides");
                for (JsonElement e : overrides) {
                    JsonObject o = e.getAsJsonObject();
                    if (o.has("model") && o.get("model").isJsonPrimitive()) {
                        String modelRef = o.get("model").getAsString();
                        String predicate = o.has("predicate") ? o.get("predicate").toString() : "{}";

                        // Resolve the override model's textures
                        String oNs = namespace;
                        String oPath = modelRef;
                        if (modelRef.contains(":")) {
                            String[] parts = modelRef.split(":", 2);
                            oNs = parts[0];
                            oPath = parts[1];
                        }
                        boolean oIsItem = isItem;
                        if (oPath.startsWith("item/")) {
                            oIsItem = true;
                            oPath = oPath.substring(5);
                        } else if (oPath.startsWith("block/")) {
                            oIsItem = false;
                            oPath = oPath.substring(6);
                        }
                        // Remove .json extension if present
                        if (oPath.endsWith(".json")) {
                            oPath = oPath.substring(0, oPath.length() - 5);
                        }
                        // Add to a separate tracking for variant faces
                        resolveModelTexturesRecursive(oNs, oPath, oIsItem, out, visited);
                    }
                }
            }

            // Parse parent
            if (json.has("parent")) {
                String parent = json.get("parent").getAsString();
                String parentNs = namespace;
                String parentPath = parent;
                boolean parentIsItem = isItem;

                if (parent.contains(":")) {
                    String[] parts = parent.split(":", 2);
                    parentNs = parts[0];
                    parentPath = parts[1];
                }

                if (parentPath.startsWith("item/")) {
                    parentIsItem = true;
                    parentPath = parentPath.substring(5);
                } else if (parentPath.startsWith("block/")) {
                    parentIsItem = false;
                    parentPath = parentPath.substring(6);
                }

                if (parentPath.endsWith(".json")) {
                    parentPath = parentPath.substring(0, parentPath.length() - 5);
                }

                resolveModelTexturesRecursive(parentNs, parentPath, parentIsItem, out, visited);
            }
        } catch (Exception e) {
            LOGGER.error("[Tamper] Failed to parse model: {} {}", namespace, path, e);
        }
    }

    // ========== Atlas Searching ==========

    private static List<FaceInfo> findMatchingFaces(TextureAtlas atlas, String namespace, String keyword) {
        List<FaceInfo> matches = new ArrayList<>();
        try {
            Field field = findSpriteMapField(atlas);
            if (field == null) return matches;
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<ResourceLocation, TextureAtlasSprite> map =
                    (Map<ResourceLocation, TextureAtlasSprite>) field.get(atlas);

            String prefix = "block/" + keyword + "_";
            for (ResourceLocation key : map.keySet()) {
                String path = key.getPath();
                if (path.startsWith(prefix)) {
                    String faceName = path.substring(prefix.length());
                    matches.add(new FaceInfo(faceName, key, "atlas", "prefix_match"));
                }
            }
        } catch (Exception e) {
            LOGGER.error("[Tamper] Fuzzy search failed", e);
        }
        return matches;
    }

    /**
     * Global atlas keyword search for non-standard texture paths.
     */
    private static List<FaceInfo> findGlobalAtlasMatches(TextureAtlas atlas, String namespace, String keyword) {
        List<FaceInfo> matches = new ArrayList<>();
        try {
            Field field = findSpriteMapField(atlas);
            if (field == null) return matches;
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<ResourceLocation, TextureAtlasSprite> map =
                    (Map<ResourceLocation, TextureAtlasSprite>) field.get(atlas);

            String lowerKeyword = keyword.toLowerCase();

            for (ResourceLocation key : map.keySet()) {
                if (!key.getNamespace().equals(namespace)) continue;
                String path = key.getPath().toLowerCase();

                // Skip already-checked standard paths
                if (path.equals("item/" + lowerKeyword) || path.equals("block/" + lowerKeyword)) continue;
                if (path.startsWith("item/" + lowerKeyword + "_") || path.startsWith("block/" + lowerKeyword + "_")) continue;

                // Match: path contains keyword
                if (path.contains(lowerKeyword)) {
                    matches.add(new FaceInfo("gui.tamper.face.custom", key, "atlas", "global_scan"));
                }
            }
        } catch (Exception e) {
            LOGGER.error("[Tamper] Global atlas search failed", e);
        }
        return matches;
    }

    private static Field findSpriteMapField(TextureAtlas atlas) {
        for (Field f : TextureAtlas.class.getDeclaredFields()) {
            if (f.getType() == Map.class) {
                Type generic = f.getGenericType();
                if (generic instanceof ParameterizedType pt) {
                    Type[] args = pt.getActualTypeArguments();
                    if (args.length == 2
                            && args[0].getTypeName().equals(ResourceLocation.class.getName())
                            && args[1].getTypeName().contains("TextureAtlasSprite")) {
                        return f;
                    }
                }
            }
        }
        LOGGER.error("[Tamper] Could not find TextureAtlas sprite map field");
        return null;
    }

    public static boolean isMissingSprite(TextureAtlasSprite sprite) {
        return sprite == null
                || sprite.contents() == null
                || sprite.contents().name().equals(MissingTextureAtlasSprite.getLocation());
    }
}
