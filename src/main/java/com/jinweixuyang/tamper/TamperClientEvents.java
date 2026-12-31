package com.jinweixuyang.tamper;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ModelEvent;
import net.minecraftforge.client.event.TextureStitchEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

@Mod.EventBusSubscriber(modid = Tamper.MOD_ID, value = Dist.CLIENT)
public class TamperClientEvents {
    private static final Logger LOGGER = LoggerFactory.getLogger(TamperClientEvents.class);

    private static final Map<ResourceLocation, Path> backupCache = new HashMap<>();
    private static final Set<ResourceLocation> missingOverrideCache = java.util.concurrent.ConcurrentHashMap.newKeySet();

    @SubscribeEvent
    public static void onTextureStitchPost(TextureStitchEvent.Post event) {
        TextureAtlas atlas = event.getAtlas();
        if (!atlas.location().equals(InventoryMenu.BLOCK_ATLAS)) return;

        missingOverrideCache.clear();
        LOGGER.info("[Tamper] Atlas rebuilt, restoring {} conditional overrides...",
                countTotalOverrides());

        TamperOverrideRegistry registry = TamperOverrideRegistry.getInstance();
        int restored = 0;

        for (ResourceLocation itemId : registry.getAllItemIds()) {
            for (TamperOverrideRegistry.OverrideEntry entry : registry.getAllForItem(itemId)) {
                if (entry.isNbtCondition() || entry.isDamageCondition()) {
                    if (restoreOverrideToAtlas(atlas, entry)) {
                        restored++;
                    }
                }
            }
        }

        LOGGER.info("[Tamper] Restored {}/{} conditional overrides to Atlas",
                restored, countTotalOverrides());
    }

    private static boolean restoreOverrideToAtlas(TextureAtlas atlas, TamperOverrideRegistry.OverrideEntry entry) {
        if (missingOverrideCache.contains(entry.overrideTexture)) {
            return false;
        }
        try {
            NativeImage overrideImg = TamperPackManager.getInstance()
                    .loadOverrideTexture(entry.overrideTexture);
            if (overrideImg == null) {
                missingOverrideCache.add(entry.overrideTexture);
                LOGGER.warn("Override texture not found: {}", entry.overrideTexture);
                return false;
            }

            TextureAtlasSprite sprite = atlas.getSprite(entry.baseTextureLoc);
            if (sprite == null || sprite.contents() == null ||
                    MissingTextureAtlasSprite.getLocation().equals(sprite.contents().name())) {
                LOGGER.debug("Sprite missing for override: {}", entry.baseTextureLoc);
                overrideImg.close();
                return false;
            }

            int w = sprite.contents().width();
            int h = sprite.contents().height();
            int ax = sprite.getX();
            int ay = sprite.getY();

            NativeImage scaled = scaleImage(overrideImg, w, h);
            RenderSystem.bindTexture(atlas.getId());
            scaled.upload(0, ax, ay, false);
            RenderSystem.bindTexture(0);
            regenerateAtlasMipmaps(atlas);
            scaled.close();
            overrideImg.close();

            LOGGER.debug("Restored override: {} -> Atlas({},{})",
                    entry.baseTextureLoc, ax, ay);
            return true;
        } catch (Exception e) {
            missingOverrideCache.add(entry.overrideTexture);
            LOGGER.error("Failed to restore override for {}", entry.baseTextureLoc, e);
            return false;
        }
    }

    private static NativeImage scaleImage(NativeImage src, int targetW, int targetH) {
        if (src.getWidth() == targetW && src.getHeight() == targetH) {
            NativeImage copy = new NativeImage(targetW, targetH, src.format().hasAlpha());
            for (int y = 0; y < targetH; y++) {
                for (int x = 0; x < targetW; x++) {
                    copy.setPixelRGBA(x, y, src.getPixelRGBA(x, y));
                }
            }
            return copy;
        }
        NativeImage scaled = new NativeImage(targetW, targetH, src.format().hasAlpha());
        int srcW = src.getWidth();
        int srcH = src.getHeight();
        for (int y = 0; y < targetH; y++) {
            for (int x = 0; x < targetW; x++) {
                int srcX = x * srcW / targetW;
                int srcY = y * srcH / targetH;
                scaled.setPixelRGBA(x, y, src.getPixelRGBA(srcX, srcY));
            }
        }
        return scaled;
    }

    /**
     * 关键修复：Atlas 直传后重建 mipmap。
     * 方块 Atlas 默认开启 4 级 mipmap，而池位占位纹理是全透明的，
     * stitch 之后 mip 1-4 全部为透明。直传只写 mip 0 时，
     * 玩家远离数个区块后 GPU 采样到透明的 mip 级别，
     * 方块表现为"常驻性消失/透明异常"。
     * 自动适配渲染线程：非渲染线程调用时调度到渲染线程执行。
     */
    /** mipmap 重建合并标记：同一 tick 内多次纹理修改只重建一次 */
    private static final java.util.concurrent.atomic.AtomicBoolean MIPMAP_PENDING =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    public static void regenerateAtlasMipmaps(TextureAtlas atlas) {
        // 合并策略：若本 tick 已有待执行的重建，直接跳过（重建是整张 Atlas 级别的，
        // 一次即可覆盖期间所有修改，大整合包下显著降低连续修改时的卡顿）
        if (!MIPMAP_PENDING.compareAndSet(false, true)) {
            return;
        }
        Runnable task = () -> {
            try {
                RenderSystem.bindTexture(atlas.getId());
                org.lwjgl.opengl.GL30C.glGenerateMipmap(org.lwjgl.opengl.GL11C.GL_TEXTURE_2D);
                RenderSystem.bindTexture(0);
            } catch (Throwable t) {
                LOGGER.warn("[Tamper] 重建 Atlas mipmap 失败: {}", t.toString());
            } finally {
                MIPMAP_PENDING.set(false);
            }
        };
        // 统一延迟到下一 tick 执行：纹理上传已同步完成，mipmap 只影响远处 LOD，
        // 延迟一个 tick 无感知，且能把同一 tick 内的连续修改合并为一次重建
        Minecraft.getInstance().execute(task);
    }

    private static int countTotalOverrides() {
        TamperOverrideRegistry registry = TamperOverrideRegistry.getInstance();
        int count = 0;
        for (ResourceLocation itemId : registry.getAllItemIds()) {
            count += registry.getAllForItem(itemId).size();
        }
        return count;
    }

    // ==================== 关键：模型烘焙完成后替换 Tamper 模型 ====================
    // Forge 1.20.1 中 ModifyBakingResult 的模型键 path 为 gen_block_X / gen_item_X（无 block/ 前缀）

    @SubscribeEvent
    public static void onModifyBakingResult(ModelEvent.ModifyBakingResult event) {
        Map<ResourceLocation, BakedModel> models = event.getModels();
        int replaced = 0;

        for (Map.Entry<ResourceLocation, BakedModel> entry : models.entrySet()) {
            ResourceLocation key = entry.getKey();
            if (!"tamper".equals(key.getNamespace())) continue;
            String path = key.getPath();
            // 兼容多种模型键格式：gen_block_X / block/gen_block_X / item/gen_item_X
            boolean isTamperGen = path.startsWith("gen_block_") || path.startsWith("gen_item_")
                    || path.startsWith("block/gen_block_") || path.startsWith("block/gen_item_")
                    || path.startsWith("item/gen_block_") || path.startsWith("item/gen_item_");
            if (!isTamperGen) continue;

            BakedModel original = entry.getValue();
            if (original == null || original instanceof TamperBakedModel) continue;

            entry.setValue(new TamperBakedModel(original));
            replaced++;
        }

        if (replaced > 0) {
            LOGGER.info("[Tamper] ModifyBakingResult: replaced {} models with TamperBakedModel", replaced);
        } else {
            // 诊断：若此日志反复出现且 replaced 恒为 0，说明事件未正确注册或模型键不匹配
            long tamperKeys = models.keySet().stream()
                    .filter(k -> "tamper".equals(k.getNamespace())).count();
            LOGGER.info("[Tamper] ModifyBakingResult: replaced 0 models (tamper keys in map: {})", tamperKeys);
        }
    }
}