package com.jinweixuyang.tamper;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.registries.ForgeRegistries;
import org.lwjgl.glfw.GLFW;

import com.jinweixuyang.tamper.TamperCommandHandler.FaceInfo;
import com.jinweixuyang.tamper.ItemIdCompleter;
import com.jinweixuyang.tamper.TamperReloadScheduler;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.core.BlockPos;
import java.nio.file.Files;
import java.nio.file.Path;
import com.google.gson.JsonObject;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Base64;


public class TamperCodeScreen extends Screen {

    private static final int CANVAS_SIZE = 16;

    private final int[][] pixels = new int[CANVAS_SIZE][CANVAS_SIZE];
    private int currentColor = 0xFFFFFFFF;
    private final String defaultItemId;

    private EditBox itemIdInput;
    private ItemIdCompleter itemIdCompleter;
    private EditBox nameInput;
    private EditBox hexInput;
    private EditBox rInput, gInput, bInput, aInput;

    private Button detectButton;
    private Button scanHeldButton;
    private Button faceButton;
    private Button createBlockBtn;
    private Button createItemBtn;
    private Button destroyButton;
    private Button saveButton;
    private Button clearButton;
    private Button restoreButton;
    private Button saveVariantButton;

    private boolean syncing = false;

    private List<FaceInfo> detectedFaces = new ArrayList<>();
    private int selectedFaceIndex = 0;

    private static final float MARGIN_X_PCT    = 0.025f;
    private static final float MARGIN_TOP_PCT  = 0.035f;
    private static final float MARGIN_BOT_PCT  = 0.02f;
    private static final int   MARGIN_X_MIN    = 10;
    private static final int   MARGIN_TOP_MIN  = 14;
    private static final int   MARGIN_BOT_MIN  = 8;

    private static final float GAP_PCT         = 0.012f;
    private static final int   GAP_MIN         = 6;

    private static final float LEFT_PANEL_PCT  = 0.08f;
    private static final int   LEFT_PANEL_MIN  = 90;
    private static final int   LEFT_PANEL_ABS_MIN = 80;

    private static final int   RIGHT_PANEL_W   = 86;
    private static final int   RIGHT_PANEL_MAX_W = 120;

    private static final float INFO_SCALE      = 0.75f;
    private static final int   INFO_LINE_H     = 9;

    private static final int   BTN_H           = 16;
    private static final int   BTN_GAP         = 5;
    private static final int   SCAN_BOX_S      = 18;   // 扫描目标小方框（JEI 拖入目标 / 原模型预览）
    private static final int   SCAN_BTN_W      = 56;   // 「扫描手持」按钮宽
    private static final int   SECTION_GAP     = 8;
    private static final int   LABEL_H         = 8;
    private static final int   PREVIEW_SIZE    = 22;
    private static final int   INPUT_H         = 14;

    private int marginX, marginTop, marginBot, gap;
    private int leftPanelW;
    private int rightPanelW = RIGHT_PANEL_W;

    private int rgbBoxW;
    private int rgbGap;
    private int rgbSecondColX;

    private int pixelScale = 12;
    private int canvasScreenSize = 192;

    private int leftPanelX, leftPanelY;
    private int canvasX, canvasY;
    private int rightPanelX, rightPanelY;

    private int titleY;
    private int itemLabelY, itemInputY;
    private int nameLabelY, nameInputY;

    private int faceBtnY, createItemBtnY;
    private int leftBtnBottom;

    private int infoPanelY;

    private int saveBtnY, clearBtnY, restoreBtnY;
    private int colorLabelY, colorPreviewY;
    private int hexLabelY, hexInputY;
    private int rgbLabel1Y, rgbInput1Y, rgbLabel2Y, rgbInput2Y;

    private int faceLabelScreenY = -1;
    private int faceLabelScreenH = 0;
    private int scanBoxX, scanBoxY;
    private String manualRenderType = null;
    private int transparencyLabelScreenY = -1;
    private int transparencyLabelScreenH = 0;

    private static int persistentColor = 0xFFFFFFFF;

    private final List<int[][]> undoStack = new ArrayList<>();
    private final List<int[][]> redoStack = new ArrayList<>();

    private String detectedNbtCondition = null;
    private boolean showVariantButton = false;

    protected TamperCodeScreen(String defaultItemId) {
        super(Component.translatable("gui.tamper.code.title"));
        this.defaultItemId = defaultItemId;
        this.currentColor = persistentColor;
        clearCanvas();
    }

    @Override
    protected void init() {
        recalculateLayout();
        createComponents();
        syncColorToInputs();
        detectFaces();
        updateDestroyButtonText();
        updateRestoreButtonVisibility(); // 初始化还原按钮状态
        detectNbtVariant();
    
        // 草稿恢复检测
        checkAndPromptDraftRestore();}


    private void recalculateLayout() {
        marginX   = Math.max((int)(this.width  * MARGIN_X_PCT),   MARGIN_X_MIN);
        marginTop = Math.max((int)(this.height * MARGIN_TOP_PCT), MARGIN_TOP_MIN);
        marginBot = Math.max((int)(this.height * MARGIN_BOT_PCT), MARGIN_BOT_MIN);
        gap       = Math.max((int)(this.width  * GAP_PCT),        GAP_MIN);

        final int titleH = 20;
        final int labelH = 8;
        final int inputH = 16;
        final int labelToInputGap = 2;
        final int rowGap = 2;
        final int topToCanvasGap = 4;

        titleY = marginTop;
        itemLabelY = titleY + titleH;
        itemInputY = itemLabelY + labelH + labelToInputGap;
        nameLabelY = itemInputY + inputH + rowGap + labelH;
        nameInputY = nameLabelY + labelH + labelToInputGap;

        faceBtnY = itemInputY;
        createItemBtnY = faceBtnY + BTN_H + 2;
        leftBtnBottom = createItemBtnY + BTN_H;

        int mainAreaY = nameInputY + inputH + topToCanvasGap;
        int screenBottom = this.height - marginBot;
        int availableH = screenBottom - mainAreaY;
        int availW = this.width - marginX * 2;
        int colGap = gap;

        int minLeftW = LEFT_PANEL_MIN;
        int minRightW = RIGHT_PANEL_W;
        int minCanvasSize = CANVAS_SIZE * 6;

        int maxCanvasByW = availW - minLeftW - minRightW - colGap * 2;
        int maxCanvasByH = availableH;
        int maxCanvas = Math.min(maxCanvasByW, maxCanvasByH);
        if (maxCanvas < minCanvasSize) maxCanvas = minCanvasSize;

        pixelScale = maxCanvas / CANVAS_SIZE;
        if (pixelScale < 1) pixelScale = 1;
        canvasScreenSize = pixelScale * CANVAS_SIZE;

        int remainingW = availW - canvasScreenSize - colGap * 2;
        leftPanelW = Math.max(minLeftW, remainingW - minRightW);
        rightPanelW = Math.max(minRightW, remainingW - leftPanelW);
        rightPanelW = Math.min(rightPanelW, RIGHT_PANEL_MAX_W);

        int totalContentW = leftPanelW + canvasScreenSize + rightPanelW + colGap * 2;
        int startX = marginX + (availW - totalContentW) / 2;
        if (startX < marginX) startX = marginX;
        if (startX + totalContentW > this.width - marginX) {
            int overflow = (startX + totalContentW) - (this.width - marginX);
            canvasScreenSize = Math.max(minCanvasSize, canvasScreenSize - overflow);
            pixelScale = Math.max(1, canvasScreenSize / CANVAS_SIZE);
            canvasScreenSize = pixelScale * CANVAS_SIZE;
            totalContentW = leftPanelW + canvasScreenSize + rightPanelW + colGap * 2;
            startX = marginX + (availW - totalContentW) / 2;
            if (startX < marginX) startX = marginX;
        }

        leftPanelX  = startX;
        canvasX     = leftPanelX + leftPanelW + colGap;
        rightPanelX = canvasX + canvasScreenSize + colGap;
        leftPanelY  = mainAreaY;
        canvasY     = mainAreaY;

        infoPanelY = Math.max(leftPanelY, leftBtnBottom + 4);

        final int labelBlockH = LABEL_H + labelToInputGap;
        int[][] segments = {
                {BTN_H, BTN_GAP},
                {BTN_H, BTN_GAP},
                {BTN_H, SECTION_GAP},
                {labelBlockH + PREVIEW_SIZE, SECTION_GAP},
                {labelBlockH + INPUT_H, SECTION_GAP},
                {labelBlockH + INPUT_H, 3},
                {labelBlockH + INPUT_H, 0}
        };

        int idealRightH = 0;
        for (int[] seg : segments) idealRightH += seg[0] + seg[1];

        rightPanelY = mainAreaY;
        if (rightPanelY + idealRightH > screenBottom) {
            int overflow = (rightPanelY + idealRightH) - screenBottom;

            int[][] gapCompress = {
                    {2, segments[2][1], 4},
                    {3, segments[3][1], 4},
                    {4, segments[4][1], 4},
                    {0, segments[0][1], 2},
                    {1, segments[1][1], 2},
                    {5, segments[5][1], 1}
            };

            for (int[] gc : gapCompress) {
                if (overflow <= 0) break;
                int idx = gc[0];
                int current = gc[1];
                int min = gc[2];
                int canCompress = Math.min(overflow, current - min);
                segments[idx][1] -= canCompress;
                overflow -= canCompress;
            }

            int rightH = 0;
            for (int[] seg : segments) rightH += seg[0] + seg[1];

            if (rightPanelY + rightH > screenBottom) {
                int stillOverflow = (rightPanelY + rightH) - screenBottom;
                int maxShiftUp = rightPanelY - (marginTop + titleH);
                if (maxShiftUp > 0) {
                    int shift = Math.min(stillOverflow, maxShiftUp);
                    rightPanelY -= shift;
                    stillOverflow -= shift;
                }
            }
        }

        int y = rightPanelY;
        saveBtnY    = y; y += segments[0][0] + segments[0][1];
        clearBtnY   = y; y += segments[1][0] + segments[1][1];
        restoreBtnY = y; y += segments[2][0] + segments[2][1];
        colorLabelY  = y; y += LABEL_H + labelToInputGap;
        colorPreviewY= y; y += PREVIEW_SIZE + segments[3][1];
        hexLabelY    = y; y += LABEL_H + labelToInputGap;
        hexInputY    = y; y += INPUT_H + segments[4][1];
        rgbLabel1Y   = y; y += LABEL_H + labelToInputGap;
        rgbInput1Y   = y; y += INPUT_H + segments[5][1];
        rgbLabel2Y   = y; y += LABEL_H + labelToInputGap;
        rgbInput2Y   = y; y += INPUT_H + segments[6][1];

        rgbBoxW = Math.min(38, (rightPanelW - 6) / 2);
        rgbGap = Math.max(2, rightPanelW - rgbBoxW * 2);
        rgbSecondColX = rightPanelX + rgbBoxW + rgbGap;
    }

    private void createComponents() {
        int detectBtnW = 50;
        // 顶部一行：[目标ID输入框][扫描][扫描手持][小方框]
        // 输入框宽度 = 行宽 - 扫描(50) - 间距(6+4+4) - 手持按钮 - 小方框
        int rowExtras = detectBtnW + SCAN_BTN_W + SCAN_BOX_S + 14;
        int inputW = Math.max(80, rightPanelX - gap - canvasX - rowExtras);

        itemIdInput = new EditBox(this.font, canvasX, itemInputY, inputW, 16,
                Component.translatable("gui.tamper.code.target_id"));
        itemIdInput.setValue(defaultItemId);
        itemIdInput.setMaxLength(100);
        itemIdInput.setResponder(s -> {
            updateDestroyButtonText();
            updateRestoreButtonVisibility(); // 随目标ID动态切换
            detectNbtVariant();
        });
        this.addWidget(itemIdInput);

        itemIdCompleter = new ItemIdCompleter();
        itemIdCompleter.attach(itemIdInput);
        // Tab 补全确认后自动扫描目标物品
        itemIdCompleter.setOnConfirm(this::detectFaces);
        // 中文全名匹配 + 拼音首字母匹配支持
        itemIdCompleter.setDisplayNameProvider(id -> {
            try {
                ResourceLocation rl = ResourceLocation.tryParse(id);
                if (rl == null) return null;
                Item item = ForgeRegistries.ITEMS.getValue(rl);
                if (item == null) return null;
                return net.minecraft.client.resources.language.I18n.get(item.getDescriptionId());
            } catch (Exception e) { return null; }
        });
        itemIdCompleter.setPinyinAbbreviationProvider(PinyinHelper::getAbbreviation);
        itemIdInput.setResponder(s -> {
            updateDestroyButtonText();
            updateRestoreButtonVisibility();
            detectNbtVariant();
            itemIdCompleter.onTextChanged(s);
        });

        nameInput = new EditBox(this.font, canvasX, nameInputY, inputW, 16,
                Component.translatable("gui.tamper.code.name"));
        nameInput.setMaxLength(50);
        nameInput.setHint(Component.translatable("gui.tamper.code.name_hint"));
        try {
            ResourceLocation rl = ResourceLocation.tryParse(defaultItemId);
            if (rl != null) nameInput.setValue(capitalize(rl.getPath().replace('_', ' ')));
        } catch (Exception ignored) {}
        this.addWidget(nameInput);

        detectButton = Button.builder(Component.translatable("gui.tamper.code.scan"), btn -> {
                    detectFaces();
                    detectNbtVariant();
                })
                .pos(canvasX + inputW + 6, itemInputY).size(detectBtnW, 16).build();
        this.addRenderableWidget(detectButton);

        // 「扫描手持」：把主手/副手拿着的物品（方块优先）设为扫描目标
        scanHeldButton = Button.builder(Component.translatable("gui.tamper.code.scan_held"), btn -> scanHeld())
                .pos(canvasX + inputW + 6 + detectBtnW + 4, itemInputY).size(SCAN_BTN_W, 16).build();
        scanHeldButton.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                Component.translatable("gui.tamper.code.scan_held_tooltip")));
        this.addRenderableWidget(scanHeldButton);

        // 扫描目标小方框：展示目标原模型，可作为 JEI 幽灵拖放目标
        scanBoxX = canvasX + inputW + 6 + detectBtnW + 4 + SCAN_BTN_W + 4;
        scanBoxY = itemInputY - 1;

        int colGap = 2;
        int colW = Math.max(36, (leftPanelW - colGap) / 2);
        int leftColX = leftPanelX;
        int rightColX = leftPanelX + colW + colGap;

        faceButton = Button.builder(Component.translatable("gui.tamper.code.face.auto"), btn -> cycleFace())
                .pos(leftColX, faceBtnY).size(colW, BTN_H).build();
        faceButton.active = false;
        this.addRenderableWidget(faceButton);

        createBlockBtn = Button.builder(Component.translatable("gui.tamper.code.create_block"), btn -> createFromCanvas(true))
                .pos(rightColX, faceBtnY).size(colW, BTN_H).build();
        this.addRenderableWidget(createBlockBtn);

        createItemBtn = Button.builder(Component.translatable("gui.tamper.code.create_item"), btn -> createFromCanvas(false))
                .pos(leftColX, createItemBtnY).size(colW, BTN_H).build();
        this.addRenderableWidget(createItemBtn);

        destroyButton = Button.builder(Component.translatable("gui.tamper.code.destroy"), btn -> destroyGenerated())
                .pos(rightColX, createItemBtnY).size(colW, BTN_H).build();
        this.addRenderableWidget(destroyButton);

        int variantBtnY = createItemBtnY + BTN_H + 2;
        saveVariantButton = Button.builder(Component.translatable("gui.tamper.code.save_variant"), btn -> saveAsNbtVariant())
                .pos(leftColX, variantBtnY).size(leftPanelW, BTN_H).build();
        saveVariantButton.visible = false;
        this.addRenderableWidget(saveVariantButton);

        saveButton = Button.builder(Component.translatable("gui.tamper.code.save"), btn -> saveTexture())
                .pos(rightPanelX, saveBtnY).size(rightPanelW, BTN_H).build();
        this.addRenderableWidget(saveButton);
        clearButton = Button.builder(Component.translatable("gui.tamper.code.clear"), btn -> { saveToUndo(); clearCanvas(); })
                .pos(rightPanelX, clearBtnY).size(rightPanelW, BTN_H).build();
        this.addRenderableWidget(clearButton);
        restoreButton = Button.builder(Component.translatable("gui.tamper.code.restore"), btn -> restoreOriginal())
                .pos(rightPanelX, restoreBtnY).size(rightPanelW, BTN_H).build();
        this.addRenderableWidget(restoreButton);

        hexInput = new EditBox(this.font, rightPanelX, hexInputY, rightPanelW, INPUT_H,
                Component.literal("HEX"));
        hexInput.setMaxLength(9);
        hexInput.setResponder(s -> syncHexToColor());
        this.addWidget(hexInput);

        rInput = new EditBox(this.font, rightPanelX, rgbInput1Y, rgbBoxW, INPUT_H, Component.literal("R"));
        gInput = new EditBox(this.font, rgbSecondColX, rgbInput1Y, rgbBoxW, INPUT_H, Component.literal("G"));
        bInput = new EditBox(this.font, rightPanelX, rgbInput2Y, rgbBoxW, INPUT_H, Component.literal("B"));
        aInput = new EditBox(this.font, rgbSecondColX, rgbInput2Y, rgbBoxW, INPUT_H, Component.literal("A"));

        for (EditBox box : new EditBox[]{rInput, gInput, bInput, aInput}) {
            box.setMaxLength(3);
            box.setFilter(s -> s.matches("\\d*"));
            box.setResponder(s -> syncRgbToColor());
            this.addWidget(box);
        }

    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) return s;
        StringBuilder sb = new StringBuilder();
        boolean up = true;
        for (char c : s.toCharArray()) {
            sb.append(up ? Character.toUpperCase(c) : c);
            up = (c == ' ');
        }
        return sb.toString();
    }

    private void detectNbtVariant() {
        detectedNbtCondition = null;
        showVariantButton = false;

        String itemIdStr = itemIdInput.getValue().trim();
        if (itemIdStr.isEmpty()) {
            updateVariantButton();
            return;
        }

        ResourceLocation itemId = ResourceLocation.tryParse(itemIdStr);
        if (itemId == null) {
            updateVariantButton();
            return;
        }

        Item item = ForgeRegistries.ITEMS.getValue(itemId);
        if (item == null) {
            updateVariantButton();
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            updateVariantButton();
            return;
        }

        ItemStack mainHand = mc.player.getMainHandItem();
        if (mainHand.isEmpty() || mainHand.getItem() != item) {
            mainHand = mc.player.getOffhandItem();
            if (mainHand.isEmpty() || mainHand.getItem() != item) {
                updateVariantButton();
                return;
            }
        }

        CompoundTag tag = mainHand.getTag();
        if (tag == null || tag.isEmpty()) {
            updateVariantButton();
            return;
        }

        String condition = TamperOverrideRegistry.buildNbtCondition(tag);
        if (!condition.isEmpty()) {
            detectedNbtCondition = condition;
            showVariantButton = true;
        }

        updateVariantButton();
    }

    private void updateVariantButton() {
        if (saveVariantButton != null) {
            saveVariantButton.visible = showVariantButton;
            saveVariantButton.active = showVariantButton && !detectedFaces.isEmpty();
        }
    }

    // ==================== 扫描手持 + 目标小方框 ====================

    /**
     * 「扫描手持」按钮：读主手（为空时副手）的物品设为扫描目标。
     * 方块最理想（小方框渲染原模型），普通物品也接受（画布同样支持编辑物品纹理）。
     */
    private void scanHeld() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        ItemStack held = mc.player.getMainHandItem();
        if (held.isEmpty()) held = mc.player.getOffhandItem();
        if (held.isEmpty()) {
            mc.player.sendSystemMessage(Component.translatable("chat.tamper.error.held_empty"));
            return;
        }
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(held.getItem());
        if (id != null) setScanTarget(id.toString());
    }

    /** 设定扫描目标（输入框联动 + 立即重新扫描纹理面） */
    public void setScanTarget(String itemId) {
        if (itemIdInput != null) {
            itemIdInput.setValue(itemId);
        }
        detectFaces();
        detectNbtVariant();
    }

    /** JEI 幽灵拖放目标区域（现取，窗口缩放后仍是最新位置） */
    public net.minecraft.client.renderer.Rect2i getScanBoxRect() {
        return new net.minecraft.client.renderer.Rect2i(scanBoxX, scanBoxY, SCAN_BOX_S, SCAN_BOX_S);
    }

    private void saveAsNbtVariant() {
        if (detectedNbtCondition == null || detectedNbtCondition.isEmpty()) return;
        if (detectedFaces.isEmpty() || selectedFaceIndex < 0 || selectedFaceIndex >= detectedFaces.size()) return;
        if (!beginOperation()) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            endOperation();
            return;
        }

        NativeImage image = canvasToImage();
        if (image == null) {
            mc.player.sendSystemMessage(Component.translatable("chat.tamper.error.canvas_empty_overwrite"));
            endOperation();
            return;
        }

        TamperLoadingScreen loadingScreen = new TamperLoadingScreen(
                Component.translatable("gui.tamper.loading.title_variant", detectedNbtCondition));
        loadingScreen.setReturnScreen(this);
        mc.setScreen(loadingScreen);

        final NativeImage finalImage = image;
        final FaceInfo finalFace = detectedFaces.get(selectedFaceIndex);
        final String finalItemIdStr = itemIdInput.getValue().trim();
        final String finalCondition = detectedNbtCondition;

        loadingScreen.addTask(Component.translatable("gui.tamper.loading.task.save_variant_texture").getString(), 0.5f, () -> {
            try {
                ResourceLocation itemId = ResourceLocation.tryParse(finalItemIdStr);
                if (itemId == null) throw new IllegalStateException("Invalid item ID");

                TamperPackManager packManager = TamperPackManager.getInstance();
                ResourceLocation variantTexLoc = packManager.saveConditionalTexture(
                        itemId, finalFace.textureLoc, "nbt", finalCondition, finalImage);

                TamperOverrideRegistry.OverrideEntry entry = new TamperOverrideRegistry.OverrideEntry(
                        itemId, finalFace.textureLoc, "nbt", finalCondition, variantTexLoc);
                TamperOverrideRegistry.getInstance().register(entry);

                try {
                    packManager.saveTexture(finalFace.textureLoc, finalImage);
                } catch (Exception e) {
                    LOGGER.warn("[Tamper] Could not persist base texture override: {}", finalFace.textureLoc);
                }
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });

        loadingScreen.addTask(Component.translatable("gui.tamper.loading.task.upload_atlas").getString(), 0.5f, () -> {
            mc.execute(() -> {
                for (FaceInfo f : detectedFaces) {
                    applyToAtlas(f.textureLoc, finalImage);
                }
                ResourceLocation directItemTex = new ResourceLocation(
                        ResourceLocation.tryParse(finalItemIdStr).getNamespace(),
                        "item/" + ResourceLocation.tryParse(finalItemIdStr).getPath());
                applyToAtlas(directItemTex, finalImage);
            });
        });

        loadingScreen.setOnComplete(() -> {
            mc.execute(() -> {
                finalImage.close();
                // 变体保存仅涉及纹理覆写，Atlas 已更新，无需全量重载
                TamperReloadScheduler.scheduleReload(() -> {
                    if (mc.player != null) {
                        mc.player.sendSystemMessage(Component.translatable("chat.tamper.success.variant_saved",
                                finalCondition, finalFace.textureLoc));
                    }
                    endOperation();
                }, true, TamperChangeType.TEXTURE_ONLY);
            });
        });

        loadingScreen.start();
    }

    // ===== 修复：创建方块时根据 translucent 需求更新模型 JSON，并正确决定 changeType =====
    private void createFromCanvas(boolean isBlock) {
        if (!beginOperation()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            endOperation();
            return;
        }

        String name = nameInput.getValue().trim();
        if (name.isEmpty()) {
            mc.player.sendSystemMessage(Component.translatable("chat.tamper.error.name_empty"));
            endOperation();
            return;
        }
        NativeImage image = canvasToImage();
        if (image == null) {
            mc.player.sendSystemMessage(Component.translatable("chat.tamper.error.canvas_empty"));
            endOperation();
            return;
        }
        int index = TamperGeneratedPool.allocate(isBlock);
        if (index < 0) {
            mc.player.sendSystemMessage(Component.translatable("chat.tamper.error.pool_full"));
            image.close();
            endOperation();
            return;
        }

        String preferredRT = null;
        if (isBlock) {
            String canvasTrans = detectCanvasTransparency();
            preferredRT = manualRenderType != null ? manualRenderType : canvasTrans;
        }

        TamperLoadingScreen loadingScreen = new TamperLoadingScreen(
                Component.translatable("gui.tamper.loading.title", name));
        loadingScreen.setReturnScreen(this);
        mc.setScreen(loadingScreen);

        final int finalIndex = index;
        final NativeImage finalImage = image;
        final String finalName = name;
        final boolean finalIsBlock = isBlock;
        final String finalPreferredRT = preferredRT;
        final AtomicBoolean modelChanged = new AtomicBoolean(false);

        image = null;

        loadingScreen.addTask(Component.translatable("gui.tamper.loading.task.save_texture").getString(), 0.25f, () -> {
            try {
                ResourceLocation texLoc = new ResourceLocation(
                        Tamper.MOD_ID, (finalIsBlock ? "block/gen_" : "item/gen_") + finalIndex);
                TamperPackManager.getInstance().saveTexture(texLoc, finalImage);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });

        loadingScreen.addTask(Component.translatable("gui.tamper.loading.task.generate_models").getString(), 0.25f, () -> {
            try {
                TamperPackManager packMgr = TamperPackManager.getInstance();
                packMgr.ensureGenLang(finalIndex, finalName, finalIsBlock);
                // 完美热重载方案：渲染层由 TamperBakedModel 根据 BlockState 动态控制，
                // 创建时无需修改模型文件，避免触发全量重载
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });

        loadingScreen.addTask(Component.translatable("gui.tamper.loading.task.register_item").getString(), 0.2f, () -> {
            TamperGeneratedPool.activate(finalIndex, finalName, finalIsBlock, finalPreferredRT);
        });

        loadingScreen.addTask(Component.translatable("gui.tamper.loading.task.sync_resources").getString(), 0.3f, () -> {
            // 占位模型已预生成，无需额外同步
        });

        loadingScreen.setOnComplete(() -> {
            mc.execute(() -> {
                // 完美热重载方案：渲染层由 TamperBakedModel 动态控制，创建时无需修改模型文件
                TamperChangeType changeType = TamperChangeType.TEXTURE_ONLY;

                if (changeType == TamperChangeType.TEXTURE_ONLY) {
                    TamperLangHotReload.reloadTamperLang();
                    ResourceLocation texLoc = new ResourceLocation(Tamper.MOD_ID,
                            finalIsBlock ? "block/gen_" + finalIndex : "item/gen_" + finalIndex);
                    boolean atlasOk = applyToAtlas(texLoc, finalImage);

                    if (!atlasOk && !finalIsBlock) {
                        LOGGER.warn("[Tamper] Atlas 直传失败（物品），降级为全量重载");
                        changeType = TamperChangeType.MODEL;
                    } else if (!atlasOk) {
                        LOGGER.warn("[Tamper] Atlas 直传失败（方块 #{}），占位模型已就绪，不强制全量重载", finalIndex);
                    }
                }

                // 关键修复：Atlas 直传完成后再关闭 image
                finalImage.close();

                TamperReloadScheduler.scheduleReload(() -> {
                    TamperNetwork.CHANNEL.sendToServer(
                            new TamperNetwork.GiveItemPacket(finalIndex, finalIsBlock, finalName, finalPreferredRT));
                    mc.player.sendSystemMessage(Component.translatable(
                            "chat.tamper.success.created", finalName, finalIndex,
                            Component.translatable(finalIsBlock ? "gui.tamper.code.type.block" : "gui.tamper.code.type.item")));
                    clearDraft();
                            endOperation();
                }, true, changeType);
            });
        });

        loadingScreen.start();
    }

    private NativeImage canvasToImage() {
        boolean hasContent = false;
        for (int y = 0; y < CANVAS_SIZE; y++) {
            for (int x = 0; x < CANVAS_SIZE; x++) {
                if (pixels[y][x] != 0) { hasContent = true; break; }
            }
            if (hasContent) break;
        }
        if (!hasContent) return null;
        NativeImage image = new NativeImage(NativeImage.Format.RGBA, CANVAS_SIZE, CANVAS_SIZE, false);
        for (int y = 0; y < CANVAS_SIZE; y++) {
            for (int x = 0; x < CANVAS_SIZE; x++) {
                int c = pixels[y][x];
                image.setPixelRGBA(x, y,
                        ((c >> 24) & 0xFF) << 24 | ((c >> 0) & 0xFF) << 16 | ((c >> 8) & 0xFF) << 8 | ((c >> 16) & 0xFF));
            }
        }
        return image;
    }

    private void detectFaces() {
        String itemIdStr = itemIdInput.getValue().trim();
        if (itemIdStr.isEmpty()) {
            detectedFaces.clear(); faceButton.active = false;
            faceButton.setMessage(Component.translatable("gui.tamper.code.face.none")); loadCurrentTexture(); return;
        }
        ResourceLocation itemId = ResourceLocation.tryParse(itemIdStr);
        if (itemId == null) {
            detectedFaces.clear(); faceButton.active = false;
            faceButton.setMessage(Component.translatable("gui.tamper.code.face.invalid")); loadCurrentTexture(); return;
        }
        detectedFaces = TamperCommandHandler.detectFaces(itemId);
        if (detectedFaces.isEmpty()) {
            faceButton.active = false; faceButton.setMessage(Component.translatable("gui.tamper.code.face.not_found"));
        } else if (detectedFaces.size() == 1) {
            selectedFaceIndex = 0; faceButton.active = false;
            faceButton.setMessage(Component.translatable("gui.tamper.code.face.prefix", Component.translatable(detectedFaces.get(0).displayName)));
        } else {
            selectedFaceIndex = 0; faceButton.active = true; updateFaceButtonText();
        }
        loadCurrentTexture();
        updateVariantButton();
    }

    private void cycleFace() {
        if (detectedFaces.isEmpty() || !faceButton.active) return;
        selectedFaceIndex = (selectedFaceIndex + 1) % detectedFaces.size();
        updateFaceButtonText(); loadCurrentTexture();
    }

    private void updateFaceButtonText() {
        if (detectedFaces.isEmpty()) return;
        FaceInfo face = detectedFaces.get(selectedFaceIndex);
        Component faceName = Component.translatable(face.displayName);
        if (face.isVariant()) {
            faceName = Component.literal("\u00A7e").append(faceName);
        }
        faceButton.setMessage(Component.translatable("gui.tamper.code.face.prefix", faceName));
    }

    private void updateDestroyButtonText() {
        String val = itemIdInput.getValue().trim();
        if (val.startsWith("tamper:gen_block_")) {
            destroyButton.setMessage(Component.translatable("gui.tamper.code.recycle_block"));
        } else if (val.startsWith("tamper:gen_item_")) {
            destroyButton.setMessage(Component.translatable("gui.tamper.code.recycle_item"));
        } else {
            destroyButton.setMessage(Component.translatable("gui.tamper.code.recycle"));
        }
    }

    // ===== 修复：回收时恢复占位模型，避免下次创建时模型文件状态混乱 =====
    private void destroyGenerated() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;

        String itemIdStr = itemIdInput.getValue().trim();
        if (itemIdStr.isEmpty()) {
            mc.player.sendSystemMessage(Component.translatable("chat.tamper.error.target_id_empty"));
            return;
        }

        ResourceLocation rl = ResourceLocation.tryParse(itemIdStr);
        if (rl == null || !rl.getNamespace().equals(Tamper.MOD_ID)) {
            mc.player.sendSystemMessage(Component.translatable("chat.tamper.error.only_pool_id"));
            return;
        }

        String path = rl.getPath();
        boolean isBlock = path.startsWith("gen_block_");
        boolean isItem = path.startsWith("gen_item_");
        if (!isBlock && !isItem) {
            mc.player.sendSystemMessage(Component.translatable("chat.tamper.error.invalid_pool_id"));
            return;
        }

        int index;
        try {
            index = Integer.parseInt(path.substring(path.lastIndexOf('_') + 1));
        } catch (NumberFormatException e) {
            mc.player.sendSystemMessage(Component.translatable("chat.tamper.error.index_format"));
            return;
        }

        if (index < 0 || index >= TamperGeneratedPool.POOL_SIZE) {
            mc.player.sendSystemMessage(Component.translatable("chat.tamper.error.index_out_of_bounds"));
            return;
        }

        if (!TamperGeneratedPool.isActivated(index)) {
            mc.player.sendSystemMessage(Component.translatable("chat.tamper.error.pool_free", index));
            return;
        }

        var info = TamperGeneratedPool.getActivatedInfo(index);
        if (info == null) {
            mc.player.sendSystemMessage(Component.translatable("chat.tamper.error.pool_data_error"));
            return;
        }

        final int finalIndex = index;
        final boolean finalIsBlock = info.isBlock;
        final String finalRenderType = info.renderType; // null = 不透明/物品

        TamperLoadingScreen loadingScreen = new TamperLoadingScreen(
                Component.translatable("gui.tamper.loading.title_recycle", index));
        loadingScreen.setReturnScreen(this);
        mc.setScreen(loadingScreen);

        loadingScreen.addTask(Component.translatable("gui.tamper.loading.task.delete_resources").getString(), 0.4f, () -> {
            TamperPackManager packMgr = TamperPackManager.getInstance();
            packMgr.deleteTexture(finalIndex, finalIsBlock);
            // 修复：恢复占位模型，确保下次创建时模型文件为默认 cutout
            try {
                packMgr.ensurePlaceholderBlockModel(finalIndex);
                packMgr.ensurePlaceholderItemModel(finalIndex, finalIsBlock);
            } catch (IOException e) {
                LOGGER.warn("[Tamper] 恢复占位模型失败 #{}", finalIndex, e);
            }
            TamperGeneratedPool.markNeedsRebuild();
        });

        loadingScreen.addTask(Component.translatable("gui.tamper.loading.task.remove_item").getString(), 0.3f, () -> {
            Item targetItem;
            if (finalIsBlock && finalIndex < TamperGeneratedPool.BLOCK_POOL_SIZE) {
                targetItem = TamperGeneratedPool.BLOCKS.get(finalIndex).get().asItem();
            } else {
                targetItem = TamperGeneratedPool.ITEMS.get(finalIndex).get();
            }

            ResourceLocation itemId = ForgeRegistries.ITEMS.getKey(targetItem);
            if (itemId != null) {
                TamperNetwork.CHANNEL.sendToServer(new TamperNetwork.RemoveItemPacket(itemId));
            }

            mc.execute(() -> {
                net.minecraft.world.entity.player.Inventory inv = mc.player.getInventory();
                for (int i = 0; i < inv.getContainerSize(); i++) {
                    ItemStack stack = inv.getItem(i);
                    if (stack.getItem() == targetItem) {
                        inv.setItem(i, ItemStack.EMPTY);
                    }
                }
            });
        });

        loadingScreen.addTask(Component.translatable("gui.tamper.loading.task.release_pool").getString(), 0.3f, () -> {
            TamperNetwork.CHANNEL.sendToServer(new TamperNetwork.DeactivatePoolPacket(finalIndex));
            TamperGeneratedPool.deactivate(finalIndex);
        });

        loadingScreen.setOnComplete(() -> {
            mc.execute(() -> {
                // 物品/不透明方块 = TEXTURE_ONLY（无 30 秒重载）

                TamperChangeType changeType = TamperChangeType.TEXTURE_ONLY;
                // 模型文件已恢复为占位，无需 MODEL 重载

                if (changeType == TamperChangeType.TEXTURE_ONLY) {
                    TamperLangHotReload.reloadTamperLang();
                }

                TamperReloadScheduler.scheduleReload(() -> {
                    // 轻量回调：无额外操作
                }, true, changeType);
                mc.player.sendSystemMessage(Component.translatable("chat.tamper.success.recycled", finalIndex));
                        clearDraft();
            });
        });

        loadingScreen.start();
    }

    private String detectCanvasTransparency() {
        boolean hasCutout = false, hasTranslucent = false;
        for (int y = 0; y < CANVAS_SIZE; y++)
            for (int x = 0; x < CANVAS_SIZE; x++) {
                int a = (pixels[y][x] >> 24) & 0xFF;
                if (a == 0) hasCutout = true; else if (a < 255) hasTranslucent = true;
            }
        if (hasTranslucent) return "translucent";
        if (hasCutout) return "cutout";
        return null;
    }

    private void loadCurrentTexture() {
        if (detectedFaces.isEmpty() || selectedFaceIndex < 0 || selectedFaceIndex >= detectedFaces.size()) {
            clearCanvas();
            manualRenderType = null;
            return;
        }
        ResourceLocation texLoc = detectedFaces.get(selectedFaceIndex).textureLoc;
        NativeImage image = TamperPackManager.getInstance().loadOverrideTexture(texLoc);
        if (image == null) image = loadVanillaTexture(texLoc);
        if (image == null) {
            clearCanvas();
            manualRenderType = null;
            return;
        }
        int srcW = image.getWidth(), srcH = image.getHeight();
        for (int y = 0; y < CANVAS_SIZE; y++)
            for (int x = 0; x < CANVAS_SIZE; x++) {
                int abgr = image.getPixelRGBA(x * srcW / CANVAS_SIZE, y * srcH / CANVAS_SIZE);
                pixels[y][x] = ((abgr >> 24) & 0xFF) << 24 | (abgr & 0xFF) << 16 | ((abgr >> 8) & 0xFF) << 8 | ((abgr >> 16) & 0xFF);
            }
        image.close();

        String itemIdStr = itemIdInput.getValue().trim();
        if (!itemIdStr.isEmpty()) {
            ResourceLocation itemId = ResourceLocation.tryParse(itemIdStr);
            if (itemId != null) {
                Item item = ForgeRegistries.ITEMS.getValue(itemId);
                if (item instanceof BlockItem bi) {
                    ResourceLocation blockId = ForgeRegistries.BLOCKS.getKey(bi.getBlock());
                    if (blockId != null) {
                        if (Tamper.MOD_ID.equals(blockId.getNamespace()) && blockId.getPath().startsWith("gen_block_")) {
                            // Tamper 自定义方块：模型 JSON 已不含 render_type，
                            // 当前模式必须从池位信息（ActivatedInfo）读取，
                            // 否则界面显示与实际 BlockState 完全脱节
                            manualRenderType = null;
                            try {
                                int poolIndex = Integer.parseInt(blockId.getPath().substring("gen_block_".length()));
                                TamperGeneratedPool.ActivatedInfo info = TamperGeneratedPool.getActivatedInfo(poolIndex);
                                if (info != null && info.renderType != null && !info.renderType.isEmpty()) {
                                    manualRenderType = info.renderType;
                                }
                            } catch (NumberFormatException ignored) {}
                        } else {
                            String savedRT = TamperPackManager.getInstance().getSavedRenderType(blockId);
                            if (savedRT != null) {
                                if (savedRT.equals("minecraft:cutout")) manualRenderType = "cutout";
                                else if (savedRT.equals("minecraft:translucent")) manualRenderType = "translucent";
                                else manualRenderType = null;
                            } else {
                                manualRenderType = null;
                            }
                        }
                    } else {
                        manualRenderType = null;
                    }
                } else {
                    manualRenderType = null;
                }
            } else {
                manualRenderType = null;
            }
        } else {
            manualRenderType = null;
        }
    }

    private NativeImage loadVanillaTexture(ResourceLocation textureLoc) {
        try {
            Minecraft mc = Minecraft.getInstance();
            ResourceLocation resLoc = new ResourceLocation(textureLoc.getNamespace(),
                    "textures/" + textureLoc.getPath() + ".png");
            Optional<net.minecraft.server.packs.resources.Resource> opt = mc.getResourceManager().getResource(resLoc);
            if (opt.isPresent()) try (InputStream is = opt.get().open()) { return NativeImage.read(is); }
        } catch (Exception ignored) {}
        return null;
    }



    private void syncColorToInputs() {
        if (syncing) return;
        syncing = true;
        try {
            int a = (currentColor >> 24) & 0xFF, r = (currentColor >> 16) & 0xFF;
            int g = (currentColor >> 8) & 0xFF, b = currentColor & 0xFF;
            hexInput.setValue(String.format("#%02X%02X%02X%02X", a, r, g, b));
            rInput.setValue(String.valueOf(r)); gInput.setValue(String.valueOf(g));
            bInput.setValue(String.valueOf(b)); aInput.setValue(String.valueOf(a));
        } finally { syncing = false; }
    }

    private void syncHexToColor() {
        if (syncing) return;
        syncing = true;
        try {
            String hex = hexInput.getValue().trim();
            if (hex.startsWith("#")) {
                if (hex.length() == 7) currentColor = 0xFF000000 | Integer.parseInt(hex.substring(1), 16);
                else if (hex.length() == 9) currentColor = (int) Long.parseLong(hex.substring(1), 16);
                syncColorToInputs(); persistentColor = currentColor;
            }
        } catch (NumberFormatException ignored) {} finally { syncing = false; }
    }

    private void syncRgbToColor() {
        if (syncing) return;
        syncing = true;
        try {
            int r = parseInput(rInput, 255), g = parseInput(gInput, 255);
            int b = parseInput(bInput, 255), a = parseInput(aInput, 255);
            currentColor = (a << 24) | (r << 16) | (g << 8) | b;
            hexInput.setValue(String.format("#%02X%02X%02X%02X", a, r, g, b));
            persistentColor = currentColor;
        } catch (Exception ignored) {} finally { syncing = false; }
    }

    private int parseInput(EditBox box, int def) {
        try { return Math.max(0, Math.min(255, Integer.parseInt(box.getValue()))); }
        catch (NumberFormatException e) { return def; }
    }

    private int blendColors(int dst, int src) {
        int srcA = (src >> 24) & 0xFF;
        if (srcA == 255) return src;
        if (srcA == 0) return dst;
        float s = srcA / 255.0f, d = ((dst >> 24) & 0xFF) / 255.0f;
        float o = s + d * (1 - s);
        if (o < 0.001f) return 0;
        int r = (int)(((src >> 16) & 0xFF) * s + ((dst >> 16) & 0xFF) * d * (1 - s) / o);
        int g = (int)(((src >> 8) & 0xFF) * s + ((dst >> 8) & 0xFF) * d * (1 - s) / o);
        int b = (int)((src & 0xFF) * s + (dst & 0xFF) * d * (1 - s) / o);
        return ((int)(o * 255) << 24) | (r << 16) | (g << 8) | b;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics);

        int titleW = this.font.width(this.title);
        graphics.drawString(this.font, this.title, (this.width - titleW) / 2, titleY, 0xFFFFFF, false);

        graphics.drawString(this.font, Component.translatable("gui.tamper.code.target_id"), canvasX, itemLabelY, 0xAAAAAA, false);
        itemIdInput.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawString(this.font, Component.translatable("gui.tamper.code.name"), canvasX, nameLabelY, 0xAAAAAA, false);
        nameInput.render(graphics, mouseX, mouseY, partialTick);

        renderInfoPanel(graphics);

        graphics.fill(canvasX - 1, canvasY - 1, canvasX + canvasScreenSize + 1, canvasY + canvasScreenSize + 1, 0xFF666666);
        graphics.fill(canvasX, canvasY, canvasX + canvasScreenSize, canvasY + canvasScreenSize, 0xFF222222);
        for (int y = 0; y < CANVAS_SIZE; y++)
            for (int x = 0; x < CANVAS_SIZE; x++) {
                int color = pixels[y][x];
                int px = canvasX + x * pixelScale, py = canvasY + y * pixelScale;
                if (color == 0) {
                    boolean check = (x + y) % 2 == 0;
                    graphics.fill(px, py, px + pixelScale, py + pixelScale, check ? 0xFF444444 : 0xFF555555);
                } else graphics.fill(px, py, px + pixelScale, py + pixelScale, color);
            }
        for (int i = 0; i <= CANVAS_SIZE; i++) {
            int p = canvasY + i * pixelScale;
            graphics.fill(canvasX, p, canvasX + canvasScreenSize, p + 1, 0xFF333333);
            p = canvasX + i * pixelScale;
            graphics.fill(p, canvasY, p + 1, canvasY + canvasScreenSize, 0xFF333333);
        }

        renderScanBox(graphics, mouseX, mouseY, partialTick);

        graphics.drawString(this.font, Component.translatable("gui.tamper.code.color"), rightPanelX, colorLabelY, 0xFFFFFF, false);
        graphics.fill(rightPanelX - 1, colorPreviewY - 1, rightPanelX + PREVIEW_SIZE + 1, colorPreviewY + PREVIEW_SIZE + 1, 0xFFFFFFFF);
        graphics.fill(rightPanelX, colorPreviewY, rightPanelX + PREVIEW_SIZE, colorPreviewY + PREVIEW_SIZE, currentColor);
        graphics.drawString(this.font, "HEX", rightPanelX, hexLabelY, 0xFFFFFF, false);
        hexInput.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawString(this.font, "R", rightPanelX, rgbLabel1Y, 0xFFAAAA, false);
        graphics.drawString(this.font, "G", rgbSecondColX, rgbLabel1Y, 0xAAFFAA, false);
        graphics.drawString(this.font, "B", rightPanelX, rgbLabel2Y, 0xAAAAFF, false);
        graphics.drawString(this.font, "A", rgbSecondColX, rgbLabel2Y, 0xFFFFFF, false);
        rInput.render(graphics, mouseX, mouseY, partialTick);
        gInput.render(graphics, mouseX, mouseY, partialTick);
        bInput.render(graphics, mouseX, mouseY, partialTick);
        aInput.render(graphics, mouseX, mouseY, partialTick);

        super.render(graphics, mouseX, mouseY, partialTick);

        itemIdCompleter.updateMousePos(mouseX, mouseY);
        itemIdCompleter.render(graphics, this.font);
    }

    private void renderInfoPanel(GuiGraphics graphics) {
        String itemIdStr = itemIdInput.getValue().trim();
        String dispName = "Unknown", idShort = "-", renderHint = "-";
        boolean isBlock = false;
        float hardness = -1, blastResist = 0, friction = 0.6f, jumpFactor = 1.0f, speedFactor = 1.0f;
        int lightLevel = 0;
        double attackDamage = 0;
        double attackSpeed = 0;
        int maxStack = 0;
        int maxDamage = 0;
        boolean isEdible = false;
        float saturation = 0;
        int nutrition = 0;

        int variantCount = 0;
        boolean hasOverrideVariants = false;
        for (FaceInfo f : detectedFaces) {
            if (f.isVariant()) variantCount++;
            if (f.isOverrideVariant()) hasOverrideVariants = true;
        }

        if (!itemIdStr.isEmpty()) {
            ResourceLocation rl = ResourceLocation.tryParse(itemIdStr);
            if (rl != null) {
                Item item = ForgeRegistries.ITEMS.getValue(rl);
                if (item != null) {
                    dispName = item.getDescription().getString();
                    idShort = rl.getPath();
                    maxStack = item.getMaxStackSize();
                    maxDamage = item.getMaxDamage();
                    FoodProperties food = item.getFoodProperties();
                    isEdible = food != null;
                    if (isEdible) {
                        nutrition = food.getNutrition();
                        saturation = food.getSaturationModifier();
                    }
                    try {
                        var attrs = item.getDefaultAttributeModifiers(EquipmentSlot.MAINHAND);
                        for (var entry : attrs.entries()) {
                            if (entry.getKey() == Attributes.ATTACK_DAMAGE) attackDamage = entry.getValue().getAmount();
                            if (entry.getKey() == Attributes.ATTACK_SPEED) attackSpeed = entry.getValue().getAmount();
                        }
                    } catch (Exception ignored) {}
                    if (item instanceof BlockItem blockItem) {
                        isBlock = true; Block block = blockItem.getBlock();
                        try { lightLevel = block.defaultBlockState().getLightEmission(); } catch (Exception ignored) {}
                        try { blastResist = block.getExplosionResistance(); } catch (Exception ignored) {}
                        try { friction = block.getFriction(); } catch (Exception ignored) {}
                        try { jumpFactor = block.getJumpFactor(); } catch (Exception ignored) {}
                        try { speedFactor = block.getSpeedFactor(); } catch (Exception ignored) {}
                        try { hardness = block.defaultBlockState().getDestroySpeed(null, null); } catch (Exception ignored) {}
                        ResourceLocation blockId = ForgeRegistries.BLOCKS.getKey(block);
                        String blockName = blockId != null ? blockId.toString() : "";
                        if (blockName.contains("glass") || blockName.contains("ice") ||
                                blockName.contains("water") || blockName.contains("slime") ||
                                blockName.contains("honey") || blockName.contains("tinted") ||
                                blockName.contains("stained")) renderHint = "translucent";
                        else if (blockName.contains("leaves") || blockName.contains("sapling") ||
                                blockName.contains("flower") || blockName.contains("grass") ||
                                blockName.contains("tall_grass") || blockName.contains("vine") ||
                                blockName.contains("ladder") || blockName.contains("rail") ||
                                blockName.contains("torch") || blockName.contains("rod") ||
                                blockName.contains("bars") || blockName.contains("chain")) renderHint = "cutout";
                        else renderHint = "solid";
                    }
                }
            }
        }

        int lineCount = 0;
        lineCount++; lineCount++;
        lineCount++; lineCount++; lineCount++; lineCount++; lineCount++;
        if (isBlock) { lineCount++; lineCount++; }
        if (hardness >= 0) lineCount++;
        if (lightLevel > 0) lineCount++;
        if (blastResist > 0) lineCount++;
        if (friction != 0.6f) lineCount++;
        if (jumpFactor != 1.0f) lineCount++;
        if (speedFactor != 1.0f) lineCount++;
        if (attackDamage > 0) lineCount++;
        if (attackSpeed != 0) lineCount++;
        if (maxStack > 0) lineCount++;
        if (maxDamage > 0) lineCount++;
        if (isEdible) { lineCount++; lineCount++; }
        lineCount++;
        lineCount++; lineCount++; lineCount++;
        if (variantCount > 0) { lineCount++; }
        if (hasOverrideVariants) { lineCount++; }
        if (detectedNbtCondition != null) { lineCount++; }
        if (!detectedFaces.isEmpty() && selectedFaceIndex >= 0 && selectedFaceIndex < detectedFaces.size()) {
            lineCount++; lineCount++; lineCount++;
        }
        if (isBlock && renderHint.equals("solid")) { lineCount++; lineCount++; lineCount++; lineCount++; }

        int panelH = lineCount * INFO_LINE_H + 6;
        int panelScreenH = (int)(panelH * INFO_SCALE);

        int maxAllowedScreenH = this.height - marginBot - infoPanelY;
        if (panelScreenH > maxAllowedScreenH) {
            panelScreenH = maxAllowedScreenH;
        }

        int drawY = infoPanelY;
        if (drawY + panelScreenH > this.height - marginBot) {
            drawY = this.height - marginBot - panelScreenH;
            if (drawY < marginTop) drawY = marginTop;
        }

        graphics.pose().pushPose();
        graphics.pose().translate(leftPanelX, drawY, 0);
        graphics.pose().scale(INFO_SCALE, INFO_SCALE, 1.0f);

        int infoDrawW = Math.max(100, (int)(leftPanelW / INFO_SCALE));
        graphics.fill(-2, -2, infoDrawW, panelH, 0x88000000);

        int charPerLine = Math.max(8, (infoDrawW - 10) / 6);

        int line = 0;
        drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties"), 0, line++);
        line++;
        drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.name", truncate(dispName, charPerLine - 5)), 0, line++);
        drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.id", truncate(idShort, charPerLine - 4)), 0, line++);
        drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.type", Component.translatable(isBlock ? "gui.tamper.code.type.yes" : "gui.tamper.code.type.no")), 0, line++);
        drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.stack", maxStack), 0, line++);
        if (maxDamage > 0) drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.durability", maxDamage), 0, line++);
        if (isEdible) {
            drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.food", nutrition, String.format("%.1f", saturation)), 0, line++);
        }
        if (isBlock) {
            drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.render", renderHint), 0, line++);
            String canvasTrans = detectCanvasTransparency();
            String effective = manualRenderType != null ? manualRenderType : canvasTrans;
            Component alphaLabel;
            if (effective == null) alphaLabel = Component.translatable("gui.tamper.code.properties.alpha.unsupported");
            else if (effective.equals("solid")) alphaLabel = Component.translatable("gui.tamper.code.properties.alpha.solid");
            else if (effective.equals("cutout")) alphaLabel = Component.translatable("gui.tamper.code.properties.alpha.cutout");
            else alphaLabel = Component.translatable("gui.tamper.code.properties.alpha.translucent");
            transparencyLabelScreenY = drawY + (int)((line * INFO_LINE_H) * INFO_SCALE);
            transparencyLabelScreenH = Math.max(10, (int)(INFO_LINE_H * INFO_SCALE) + 4);
            drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.alpha", alphaLabel), 0, line++);
        } else transparencyLabelScreenY = -1;
        if (hardness >= 0) drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.hardness", String.format("%.1f", hardness)), 0, line++);
        if (lightLevel > 0) drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.light", lightLevel), 0, line++);
        if (blastResist > 0) drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.blast_res", String.format("%.1f", blastResist)), 0, line++);
        if (friction != 0.6f) drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.friction", String.format("%.2f", friction)), 0, line++);
        if (jumpFactor != 1.0f) drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.jump", String.format("%.2f", jumpFactor)), 0, line++);
        if (speedFactor != 1.0f) drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.speed", String.format("%.2f", speedFactor)), 0, line++);
        if (attackDamage > 0) drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.attack", String.format("%.1f", attackDamage)), 0, line++);
        if (attackSpeed != 0) drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.attack_speed", String.format("%.1f", attackSpeed)), 0, line++);
        line++;
        drawInfoLine(graphics, Component.translatable("gui.tamper.code.texture"), 0, line++);
        line++;
        drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.faces", detectedFaces.size()), 0, line++);

        if (variantCount > 0) {
            drawInfoLine(graphics, Component.literal("\u00A7e变体: " + variantCount + " 衍生物品纹理"), 0, line++);
        }
        if (hasOverrideVariants) {
            drawInfoLine(graphics, Component.literal("\u00A7d模型分支已解析"), 0, line++);
        }
        if (detectedNbtCondition != null) {
            drawInfoLine(graphics, Component.literal("\u00A7bNBT: " + truncate(detectedNbtCondition, charPerLine - 5)), 0, line++);
        }

        if (!detectedFaces.isEmpty() && selectedFaceIndex >= 0 && selectedFaceIndex < detectedFaces.size()) {
            faceLabelScreenY = drawY + (int)((line * INFO_LINE_H) * INFO_SCALE);
            faceLabelScreenH = Math.max(10, (int)(INFO_LINE_H * INFO_SCALE) + 4);
            FaceInfo face = detectedFaces.get(selectedFaceIndex);
            Component faceDisp = Component.translatable(face.displayName);
            if (face.isVariant()) {
                faceDisp = Component.literal("\u00A7e").append(faceDisp);
            }
            drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.current", faceDisp), 0, line++);
            drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.path"), 0, line++);
            drawInfoLine(graphics, Component.literal("\u00A78" + truncate(face.textureLoc.getPath(), charPerLine - 2)), 0, line++);
        } else faceLabelScreenY = -1;
        if (isBlock && renderHint.equals("solid")) {
            line++;
            drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.note"), 0, line++);
            drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.opaque_default"), 0, line++);
            drawInfoLine(graphics, Component.translatable("gui.tamper.code.properties.auto_switch"), 0, line++);
        }

        graphics.pose().popPose();
    }

    /** 渲染「扫描目标」小方框：JEI 拖放目标 + 选中目标的原模型展示 */
    private void renderScanBox(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int x = scanBoxX, y = scanBoxY, s = SCAN_BOX_S;
        graphics.fill(x - 1, y - 1, x + s + 1, y + s + 1, 0xFF8B8B8B);
        graphics.fill(x, y, x + s, y + s, 0xFF222222);

        String itemIdStr = itemIdInput.getValue().trim();
        boolean drew = false;
        if (!itemIdStr.isEmpty()) {
            ResourceLocation rl = ResourceLocation.tryParse(itemIdStr);
            Item item = rl != null ? ForgeRegistries.ITEMS.getValue(rl) : null;
            if (item instanceof BlockItem blockItem) {
                BlockState state = blockItem.getBlock().defaultBlockState();
                // 有方块实体（箱子等）的方块由 BER 渲染，renderSingleBlock 画不出来，回退物品图标
                if (!state.hasBlockEntity()) {
                    drew = renderBlockModel(graphics, state, x, y, s);
                }
            }
            if (!drew && item != null) {
                graphics.renderItem(new ItemStack(item), x + 1, y + 1);
                drew = true;
            }
        }
        if (!drew) {
            graphics.drawString(this.font, "+", x + s / 2 - 3, y + s / 2 - 4, 0xFF666666, false);
        }

        if (mouseX >= x && mouseX < x + s && mouseY >= y && mouseY < y + s) {
            java.util.List<Component> tips = new ArrayList<>();
            tips.add(Component.translatable("gui.tamper.code.scan_box_hint"));
            graphics.renderComponentTooltip(this.font, tips, mouseX, mouseY);
        }
    }

    /**
     * 用原版方块模型渲染器展示目标的 3D 原模型（inventory 等距视角）。
     * 失败（模型缺失等）返回 false，由调用方回退物品图标。
     */
    private boolean renderBlockModel(GuiGraphics graphics, BlockState state, int boxX, int boxY, int boxS) {
        try {
            Minecraft mc = Minecraft.getInstance();
            var buffers = mc.renderBuffers().bufferSource();
            com.mojang.blaze3d.vertex.PoseStack pose = graphics.pose();
            pose.pushPose();
            pose.translate(boxX + boxS / 2.0, boxY + boxS / 2.0, 100);
            float sc = boxS * 0.5f;
            pose.scale(sc, -sc, sc);
            // Y 轴翻转后旋转角取负，等价于原版物品栏方块的 [30, 225] 展示视角
            pose.mulPose(com.mojang.math.Axis.XP.rotationDegrees(-30.0F));
            pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(-225.0F));
            pose.translate(-0.5, -0.5, -0.5);
            com.mojang.blaze3d.platform.Lighting.setupFor3DItems();
            mc.getBlockRenderer().renderSingleBlock(state, pose, buffers,
                    net.minecraft.client.renderer.LightTexture.FULL_BRIGHT,
                    net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY);
            buffers.endBatch();
            com.mojang.blaze3d.platform.Lighting.setupForFlatItems();
            pose.popPose();
            return true;
        } catch (Exception e) {
            LOGGER.warn("[Tamper] 方块原模型预览失败: {}", state, e);
            return false;
        }
    }

    private void drawInfoLine(GuiGraphics graphics, Component text, int xBase, int lineIndex) {
        graphics.drawString(this.font, text, xBase, lineIndex * INFO_LINE_H, 0xFFFFFF, false);
    }

    private String truncate(String s, int max) {
        if (s == null) return "";
        if (s.length() <= max) return s;
        return s.substring(0, max - 1) + "\u2026";
    }

    private void saveToUndo() {
        int[][] copy = new int[CANVAS_SIZE][CANVAS_SIZE];
        for (int y = 0; y < CANVAS_SIZE; y++) System.arraycopy(pixels[y], 0, copy[y], 0, CANVAS_SIZE);
        undoStack.add(copy);
        if (undoStack.size() > 50) undoStack.remove(0);
        redoStack.clear();
    
        // 自动保存草稿
        saveDraft();}

    private void undo() {
        if (undoStack.isEmpty()) return;
        int[][] current = new int[CANVAS_SIZE][CANVAS_SIZE];
        for (int y = 0; y < CANVAS_SIZE; y++) System.arraycopy(pixels[y], 0, current[y], 0, CANVAS_SIZE);
        redoStack.add(current);
        if (redoStack.size() > 50) redoStack.remove(0);
        int[][] prev = undoStack.remove(undoStack.size() - 1);
        for (int y = 0; y < CANVAS_SIZE; y++) System.arraycopy(prev[y], 0, pixels[y], 0, CANVAS_SIZE);
    }

    private void redo() {
        if (redoStack.isEmpty()) return;
        int[][] current = new int[CANVAS_SIZE][CANVAS_SIZE];
        for (int y = 0; y < CANVAS_SIZE; y++) System.arraycopy(pixels[y], 0, current[y], 0, CANVAS_SIZE);
        undoStack.add(current);
        if (undoStack.size() > 50) undoStack.remove(0);
        int[][] next = redoStack.remove(redoStack.size() - 1);
        for (int y = 0; y < CANVAS_SIZE; y++) System.arraycopy(next[y], 0, pixels[y], 0, CANVAS_SIZE);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (itemIdCompleter.mouseClicked(mouseX, mouseY, button)) return true;

        if (button == 0 && transparencyLabelScreenY > 0 &&
                mouseX >= leftPanelX && mouseX <= leftPanelX + leftPanelW &&
                mouseY >= transparencyLabelScreenY && mouseY <= transparencyLabelScreenY + transparencyLabelScreenH) {
            String canvasTrans = detectCanvasTransparency();
            if (canvasTrans != null) {
                // 三态循环：translucent -> cutout -> solid -> translucent
                if (manualRenderType == null) manualRenderType = "translucent";
                else if ("translucent".equals(manualRenderType)) manualRenderType = "cutout";
                else if ("cutout".equals(manualRenderType)) manualRenderType = "solid";
                else manualRenderType = "translucent";
                saveRenderTypeOnly();
            }
            return true;
        }
        if (button == 0 && faceLabelScreenY > 0 &&
                mouseX >= leftPanelX && mouseX <= leftPanelX + leftPanelW &&
                mouseY >= faceLabelScreenY && mouseY <= faceLabelScreenY + faceLabelScreenH) {
            cycleFace(); return true;
        }
        if (mouseX >= canvasX && mouseX < canvasX + canvasScreenSize &&
                mouseY >= canvasY && mouseY < canvasY + canvasScreenSize) {
            int px = (int) ((mouseX - canvasX) / pixelScale);
            int py = (int) ((mouseY - canvasY) / pixelScale);
            px = Math.max(0, Math.min(CANVAS_SIZE - 1, px));
            py = Math.max(0, Math.min(CANVAS_SIZE - 1, py));
            if (button == 0) { saveToUndo(); pixels[py][px] = blendColors(pixels[py][px], currentColor); }
            else if (button == 1) { saveToUndo(); pixels[py][px] = 0; }
            else if (button == 2) {
                int color = pixels[py][px];
                if (color != 0) { currentColor = color; persistentColor = currentColor; syncColorToInputs(); }
                return true;
            }
            return true;
        }

        EditBox[] allInputs = {itemIdInput, nameInput, hexInput, rInput, gInput, bInput, aInput};
        boolean clickedAnyInput = false;
        for (EditBox box : allInputs) {
            if (box.isMouseOver(mouseX, mouseY)) {
                if (button == 1) {
                    box.setValue("");
                }
                this.setFocused(box);
                box.mouseClicked(mouseX, mouseY, button);
                clickedAnyInput = true;
                return true;
            }
        }
        if (!clickedAnyInput && this.getFocused() instanceof EditBox) {
            this.setFocused(null);
        }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (mouseX >= canvasX && mouseX < canvasX + canvasScreenSize &&
                mouseY >= canvasY && mouseY < canvasY + canvasScreenSize) {
            int px = (int) ((mouseX - canvasX) / pixelScale);
            int py = (int) ((mouseY - canvasY) / pixelScale);
            px = Math.max(0, Math.min(CANVAS_SIZE - 1, px));
            py = Math.max(0, Math.min(CANVAS_SIZE - 1, py));
            if (button == 0) pixels[py][px] = blendColors(pixels[py][px], currentColor);
            else if (button == 1) pixels[py][px] = 0;
            else if (button == 2) return true;
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (Screen.hasControlDown()) {
            if (keyCode == InputConstants.KEY_Z) { undo(); return true; }
            if (keyCode == InputConstants.KEY_Y) { redo(); return true; }
        }

        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (this.getFocused() instanceof EditBox) {
                this.setFocused(null);
                return true;
            }
        }

        // Tab 补全（物品 ID 输入框）
        if (itemIdCompleter.onKeyPressed(keyCode, scanCode, modifiers)) return true;

        // 未聚焦输入框时：E 键（背包键）关闭面板，行为与篡改工作台一致
        // （篡改工作台继承 AbstractContainerScreen 自带该逻辑，本 Screen 需手动实现）
        if (!(this.getFocused() instanceof EditBox)) {
            InputConstants.Key invKey = InputConstants.getKey(keyCode, scanCode);
            if (this.minecraft.options.keyInventory.isActiveAndMatches(invKey)) {
                this.onClose();
                return true;
            }
        }

        if (itemIdInput.isFocused()) return itemIdInput.keyPressed(keyCode, scanCode, modifiers);
        if (nameInput.isFocused()) return nameInput.keyPressed(keyCode, scanCode, modifiers);
        if (hexInput.isFocused()) return hexInput.keyPressed(keyCode, scanCode, modifiers);
        if (rInput.isFocused()) return rInput.keyPressed(keyCode, scanCode, modifiers);
        if (gInput.isFocused()) return gInput.keyPressed(keyCode, scanCode, modifiers);
        if (bInput.isFocused()) return bInput.keyPressed(keyCode, scanCode, modifiers);
        if (aInput.isFocused()) return aInput.keyPressed(keyCode, scanCode, modifiers);
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (itemIdInput.isFocused()) return itemIdInput.charTyped(codePoint, modifiers);
        if (nameInput.isFocused()) return nameInput.charTyped(codePoint, modifiers);
        if (hexInput.isFocused()) return hexInput.charTyped(codePoint, modifiers);
        if (rInput.isFocused()) return rInput.charTyped(codePoint, modifiers);
        if (gInput.isFocused()) return gInput.charTyped(codePoint, modifiers);
        if (bInput.isFocused()) return bInput.charTyped(codePoint, modifiers);
        if (aInput.isFocused()) return aInput.charTyped(codePoint, modifiers);
        return super.charTyped(codePoint, modifiers);
    }

    private void clearCanvas() {
        for (int y = 0; y < CANVAS_SIZE; y++) for (int x = 0; x < CANVAS_SIZE; x++) pixels[y][x] = 0;
        manualRenderType = null;
    }


    private void saveRenderTypeOnly() {
        if (!beginOperation()) return;
        try {
            if (detectedFaces.isEmpty() || selectedFaceIndex < 0 || selectedFaceIndex >= detectedFaces.size()) {
                return;
            }

            String itemIdStr = itemIdInput.getValue().trim();
            if (itemIdStr.isEmpty()) {
                return;
            }
            ResourceLocation itemId = ResourceLocation.tryParse(itemIdStr);
            if (itemId == null) {
                return;
            }

            Item item = ForgeRegistries.ITEMS.getValue(itemId);
            if (!(item instanceof BlockItem bi)) {
                return;
            }

            ResourceLocation blockId = ForgeRegistries.BLOCKS.getKey(bi.getBlock());
            if (blockId == null) {
                return;
            }

            FaceInfo face = detectedFaces.get(selectedFaceIndex);

            // ===== 新方案：Tamper 自定义方块走 BlockState 零文件路径 =====
            if (Tamper.MOD_ID.equals(blockId.getNamespace()) && blockId.getPath().startsWith("gen_block_")) {
                handleTamperBlockRenderMode(blockId);
                return;
            }

            // ===== 原版方块走旧模型覆写路径（保留） =====
            NativeImage image = canvasToImage();
            if (image == null) {
                image = TamperPackManager.getInstance().loadOverrideTexture(face.textureLoc);
            }
            if (image == null) {
                image = loadVanillaTexture(face.textureLoc);
            }
            if (image == null) {
                return;
            }

            try {
                String preferredRT = manualRenderType != null ? "minecraft:" + manualRenderType : null;
                TamperPackManager packManager = TamperPackManager.getInstance();
                boolean changed = packManager.ensureTransparentModel(blockId, face.textureLoc, image, preferredRT);
                if (changed) {
                    TamperReloadScheduler.scheduleReload(() -> {
                        if (Minecraft.getInstance().level != null) {
                            Minecraft.getInstance().levelRenderer.allChanged();
                        }
                    }, true, TamperChangeType.MODEL);
                } else {
                    if (Minecraft.getInstance().level != null) {
                        Minecraft.getInstance().levelRenderer.allChanged();
                    }
                }

                if (Minecraft.getInstance().player != null) {
                    Minecraft.getInstance().player.sendSystemMessage(Component.translatable("chat.tamper.success.transparency_switched",
                            manualRenderType != null ? manualRenderType : Component.translatable("chat.tamper.default")
                    ));
                }
            } finally {
                image.close();
            }
        } finally {
            endOperation();
        }
    }

    private void handleTamperBlockRenderMode(ResourceLocation blockId) {
        // 关键修复：锁由唯一调用方 saveRenderTypeOnly 的 beginOperation/endOperation 统一持有。
        // 此前本方法自带 finally { endOperation(); }，而 saveRenderTypeOnly 的 finally
        // 也会 endOperation —— 走 gen_block 路径 return 后外层再次 unlock，
        // 对未持有的 ReentrantLock 解锁触发 IllegalMonitorStateException 崩溃。
        Minecraft mc = Minecraft.getInstance();
        {
            RenderMode mode = manualRenderType != null ? RenderMode.fromLegacy(manualRenderType) : RenderMode.SOLID;
            String modeName = mode.getSerializedName();

            // 1. Update NBT in all matching items in player inventory
            if (mc.player != null) {
                net.minecraft.world.entity.player.Inventory inv = mc.player.getInventory();
                for (int i = 0; i < inv.getContainerSize(); i++) {
                    ItemStack stack = inv.getItem(i);
                    if (stack.getItem() instanceof TamperGeneratedBlockItem) {
                        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
                        if (blockId.equals(id)) {
                            stack.getOrCreateTag().putString("tamper:render_mode", modeName);
                        }
                    }
                }
            }

            // 2. Client-side: update placed blocks' BlockState in loaded chunks
            // 完美热重载方案：渲染层由 TamperBakedModel 动态控制，无需修改模型文件
            int poolIndex = -1;
            String path = blockId.getPath();
            if (path.startsWith("gen_block_")) {
                try {
                    poolIndex = Integer.parseInt(path.substring("gen_block_".length()));
                } catch (NumberFormatException ignored) {}
            }

            if (poolIndex >= 0 && mc.level != null) {
                var targetBlock = ForgeRegistries.BLOCKS.getValue(blockId);
                if (targetBlock != null) {
                    int clientUpdated = 0;
                    int maxClient = 1000;

                    int playerChunkX = mc.player.getBlockX() >> 4;
                    int playerChunkZ = mc.player.getBlockZ() >> 4;
                    int range = 8; // 128 blocks

                    for (int cx = playerChunkX - range; cx <= playerChunkX + range && clientUpdated < maxClient; cx++) {
                        for (int cz = playerChunkZ - range; cz <= playerChunkZ + range && clientUpdated < maxClient; cz++) {
                            if (!mc.level.hasChunk(cx, cz)) continue;
                            var levelChunk = mc.level.getChunk(cx, cz);

                            int chunkBaseX = cx << 4;
                            int chunkBaseZ = cz << 4;
                            var sections = levelChunk.getSections();

                            for (int secIdx = 0; secIdx < sections.length; secIdx++) {
                                var section = sections[secIdx];
                                if (section == null || section.hasOnlyAir()) continue;

                                // 关键优化：palette 中不含目标方块则跳过整段
                                if (!section.getStates().maybeHas(state -> state.getBlock() == targetBlock)) {
                                    continue;
                                }

                                int sectionBaseY = levelChunk.getMinBuildHeight() + (secIdx << 4);

                                for (int y = 0; y < 16 && clientUpdated < maxClient; y++) {
                                    for (int z = 0; z < 16 && clientUpdated < maxClient; z++) {
                                        for (int x = 0; x < 16 && clientUpdated < maxClient; x++) {
                                            BlockState state = section.getBlockState(x, y, z);
                                            if (state.getBlock() == targetBlock) {
                                                if (state.hasProperty(TamperGeneratedBlock.RENDER_MODE)) {
                                                    BlockPos pos = new BlockPos(chunkBaseX + x, sectionBaseY + y, chunkBaseZ + z);
                                                    mc.level.setBlock(pos, state.setValue(TamperGeneratedBlock.RENDER_MODE, mode), 3);
                                                    // 标记区块渲染数据脏，确保渲染层变化立即生效
                                                    mc.levelRenderer.setSectionDirty(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
                                                    clientUpdated++;
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    LOGGER.info("[Tamper] Client predictive update: {} blocks", clientUpdated);

                    // 关键修复：把新模式持久化到池位信息，
                    // 否则创造栏物品/新放置方块/重启后全部回退到旧模式
                    TamperGeneratedPool.updateRenderType(poolIndex, modeName);

                    // Send bulk update to server
                    TamperNetwork.CHANNEL.sendToServer(
                            new TamperNetwork.SetBulkBlockRenderModePacket(poolIndex, modeName)
                    );
                }
            }

            // 3. If crosshair points at this block, update its BlockState too
            if (mc.hitResult instanceof BlockHitResult blockHit && mc.level != null) {
                BlockPos pos = blockHit.getBlockPos();
                BlockState state = mc.level.getBlockState(pos);
                if (state.hasProperty(TamperGeneratedBlock.RENDER_MODE)) {
                    mc.level.setBlock(pos, state.setValue(TamperGeneratedBlock.RENDER_MODE, mode), 3);
                    mc.levelRenderer.setSectionDirty(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
                }
            }

            // 完美热重载方案：无需重载，渲染层变化即时生效
            // 强制刷新所有区块渲染数据，确保渲染层切换立即可见
            if (mc.levelRenderer != null) {
                mc.levelRenderer.allChanged();
            }

            if (mc.player != null) {
                mc.player.sendSystemMessage(Component.translatable("chat.tamper.success.transparency_switched", modeName));
            }
        }
    }

    private void saveTexture() {
        if (!beginOperation()) return;
        NativeImage image = null;
        try {
            String itemIdStr = itemIdInput.getValue().trim();
            if (itemIdStr.isEmpty()) {
                if (Minecraft.getInstance().player != null)
                    Minecraft.getInstance().player.sendSystemMessage(
                            Component.translatable("chat.tamper.error.target_id_empty"));
                endOperation();
                return;
            }
            ResourceLocation itemId = ResourceLocation.tryParse(itemIdStr);
            if (itemId == null) {
                if (Minecraft.getInstance().player != null)
                    Minecraft.getInstance().player.sendSystemMessage(
                            Component.translatable("chat.tamper.error.invalid_id"));
                endOperation();
                return;
            }
            if (detectedFaces.isEmpty() || selectedFaceIndex < 0 || selectedFaceIndex >= detectedFaces.size()) {
                if (Minecraft.getInstance().player != null)
                    Minecraft.getInstance().player.sendSystemMessage(
                            Component.translatable("chat.tamper.error.no_face"));
                endOperation();
                return;
            }
            FaceInfo face = detectedFaces.get(selectedFaceIndex);
            image = canvasToImage();
            if (image == null) {
                if (Minecraft.getInstance().player != null)
                    Minecraft.getInstance().player.sendSystemMessage(
                            Component.translatable("chat.tamper.error.canvas_empty_overwrite"));
                endOperation();
                return;
            }

            Minecraft mc = Minecraft.getInstance();
            final ResourceLocation finalFaceLoc = face.textureLoc;
            final ResourceLocation finalItemId = itemId;

            // Pre-determine change type to avoid unnecessary LoadingScreen for TEXTURE_ONLY
            TamperPackManager packManager = TamperPackManager.getInstance();
            packManager.saveTexture(finalFaceLoc, image);

            boolean modelChanged = false;
            Item item = ForgeRegistries.ITEMS.getValue(finalItemId);
            if (item instanceof BlockItem) {
                String preferredRT = manualRenderType != null ? "minecraft:" + manualRenderType : null;
                modelChanged = packManager.ensureTransparentModel(finalItemId, finalFaceLoc, image, preferredRT);
            }

            TamperChangeType changeType = modelChanged ? TamperChangeType.MODEL : TamperChangeType.TEXTURE_ONLY;

            if (changeType == TamperChangeType.TEXTURE_ONLY) {
                // Fast path: no loading screen needed
                applyToAtlas(finalFaceLoc, image);
                image.close();
                image = null; // prevent double-close in finally
                if (mc.player != null) {
                    mc.player.sendSystemMessage(Component.translatable("chat.tamper.success.overwrite", finalFaceLoc));
                }
                clearDraft();
                endOperation();
                return;
            }

            // MODEL path: use loading screen (work already done, screen covers upcoming reload)
            final NativeImage finalImage = image;
            image = null;

            TamperLoadingScreen loadingScreen = new TamperLoadingScreen(
                    Component.translatable("gui.tamper.loading.title_overwrite", finalFaceLoc.getPath()));
            loadingScreen.setReturnScreen(this);
            mc.setScreen(loadingScreen);

            loadingScreen.addTask(Component.translatable("gui.tamper.loading.task.save_texture").getString(), 0.4f, () -> {
                // Already saved above
            });

            loadingScreen.addTask(Component.translatable("gui.tamper.loading.task.update_model").getString(), 0.3f, () -> {
                // Already updated above
            });

            loadingScreen.addTask(Component.translatable("gui.tamper.loading.task.upload_atlas").getString(), 0.3f, () -> {
                mc.execute(() -> applyToAtlas(finalFaceLoc, finalImage));
            });

            loadingScreen.setOnComplete(() -> {
                mc.execute(() -> {
                    finalImage.close();
                    TamperReloadScheduler.scheduleReload(() -> {
                        if (mc.player != null)
                            mc.player.sendSystemMessage(Component.translatable("chat.tamper.success.overwrite", finalFaceLoc));
                        clearDraft();
                        endOperation();
                    }, true, TamperChangeType.MODEL);
                });
            });

            loadingScreen.start();

        } catch (Exception e) {
            if (Minecraft.getInstance().player != null)
                Minecraft.getInstance().player.sendSystemMessage(
                        Component.translatable("chat.tamper.error.overwrite_failed", e.getMessage()));
            e.printStackTrace();
            endOperation();
        } finally {
            if (image != null) image.close();
        }
    }

    private static boolean beginOperation() {
        if (TamperReloadScheduler.tryLockOperation()) return true;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.sendSystemMessage(Component.translatable("chat.tamper.error.operation_in_progress"));
        }
        return false;
    }

    private static void endOperation() {
        TamperReloadScheduler.unlockOperation();
    }


    /**
     * 新增：根据目标ID动态控制还原按钮可见性。
     * Tamper 自定义物块（gen_block_/gen_item_）没有原版状态，还原会导致马赛克。
     */
    private void updateRestoreButtonVisibility() {
        String val = itemIdInput.getValue().trim();
        ResourceLocation rl = ResourceLocation.tryParse(val);
        boolean isCustom = rl != null && Tamper.MOD_ID.equals(rl.getNamespace())
                && (rl.getPath().startsWith("gen_block_") || rl.getPath().startsWith("gen_item_"));
        restoreButton.visible = !isCustom;
        restoreButton.active = !isCustom && !detectedFaces.isEmpty();
    }

    private void restoreOriginal() {
        if (!beginOperation()) return;
        if (detectedFaces.isEmpty() || selectedFaceIndex < 0 || selectedFaceIndex >= detectedFaces.size()) {
            endOperation();
            return;
        }

        String itemIdStr = itemIdInput.getValue().trim();
        ResourceLocation itemId = ResourceLocation.tryParse(itemIdStr);

        // ===== 防御：禁止还原 Tamper 自定义物块 =====
        if (itemId != null && Tamper.MOD_ID.equals(itemId.getNamespace())
                && (itemId.getPath().startsWith("gen_block_") || itemId.getPath().startsWith("gen_item_"))) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) {
                mc.player.sendSystemMessage(Component.translatable("chat.tamper.error.restore_custom_block"));
            }
            endOperation();
            return;
        }

        ResourceLocation textureLoc = detectedFaces.get(selectedFaceIndex).textureLoc;
        TamperPackManager packManager = TamperPackManager.getInstance();
        boolean textureDeleted = packManager.deleteOverrideTexture(textureLoc);

        loadCurrentTexture();

        // Atlas 恢复：只有确实删除了覆盖文件时才需要
        if (textureDeleted) {
            Minecraft mc = Minecraft.getInstance();
            TextureAtlas atlas = (TextureAtlas) mc.getTextureManager().getTexture(InventoryMenu.BLOCK_ATLAS);
            TextureAtlasSprite sprite = atlas.getSprite(textureLoc);
            if (!TamperCommandHandler.isMissingSprite(sprite)) {
                NativeImage vanilla = loadVanillaTexture(textureLoc);
                if (vanilla != null) {
                    int w = sprite.contents().width(), h = sprite.contents().height();
                    int ax = sprite.getX(), ay = sprite.getY();
                    NativeImage s = new NativeImage(w, h, false);
                    int sw = vanilla.getWidth(), sh = vanilla.getHeight();
                    for (int y = 0; y < h; y++) for (int x = 0; x < w; x++)
                        s.setPixelRGBA(x, y, vanilla.getPixelRGBA(x * sw / w, y * sh / h));
                    RenderSystem.bindTexture(atlas.getId()); s.upload(0, ax, ay, false); RenderSystem.bindTexture(0);
                    TamperClientEvents.regenerateAtlasMipmaps(atlas);
                    s.close(); vanilla.close();
                }
            }
        }

        // 判断是否有模型层面的变更（透明模式/BlockState 覆写）
        boolean modelDeleted = false;
        boolean isBlockItem = false;
        if (itemId != null) {
            Item item = ForgeRegistries.ITEMS.getValue(itemId);
            if (item instanceof BlockItem bi) {
                isBlockItem = true;
                ResourceLocation blockId = ForgeRegistries.BLOCKS.getKey(bi.getBlock());
                if (blockId != null) {
                    // 只删除 Tamper 为该方块添加的模型覆盖
                    modelDeleted = packManager.deleteBlockStateModels(blockId);
                }
            }
        }

        try {
            // ===== 关键优化：只有确实有文件变更时才触发后续处理 =====
            if (textureDeleted || modelDeleted) {
                // 若仅纹理被还原且未涉及模型变更 → TEXTURE_ONLY（跳过 30s 重载）
                // 若模型文件也被删除 → MODEL（需要重载恢复默认渲染）
                TamperChangeType changeType = modelDeleted ? TamperChangeType.MODEL : TamperChangeType.TEXTURE_ONLY;
                final boolean finalIsBlockItem = isBlockItem;
                TamperReloadScheduler.scheduleReload(() -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.level != null && finalIsBlockItem) mc.levelRenderer.allChanged();
                    clearDraft();
                    endOperation();
                }, true, changeType);
            } else {
                endOperation();
            }

            if (Minecraft.getInstance().player != null)
                Minecraft.getInstance().player.sendSystemMessage(
                        Component.translatable("chat.tamper.success.restored", textureLoc));
        } catch (Exception e) {
            endOperation();
            throw e;
        }
    }

    private boolean applyToAtlas(ResourceLocation textureLoc, NativeImage image) {
        // 增强1: 如果重载进行中或待处理，跳过直传避免竞争
        if (TamperReloadScheduler.isReloadInProgress() || TamperReloadScheduler.isReloadPending()) {
            LOGGER.warn("[Tamper] Atlas直传被拒绝：重载进行中或待处理");
            return false;
        }

        try {
            Minecraft mc = Minecraft.getInstance();
            TextureAtlas atlas = (TextureAtlas) mc.getTextureManager().getTexture(InventoryMenu.BLOCK_ATLAS);
            TextureAtlasSprite sprite = atlas.getSprite(textureLoc);
            if (TamperCommandHandler.isMissingSprite(sprite)) {
                LOGGER.debug("[Tamper] Atlas slot missing for {}, skipping upload", textureLoc);
                return false;
            }

            // 增强2: 验证纹理文件已落盘（仅Tamper生成的纹理）
            if (Tamper.MOD_ID.equals(textureLoc.getNamespace())) {
                try {
                    Path texFile = TamperPackManager.getInstance().getPackDir()
                            .resolve("assets/" + textureLoc.getNamespace() + "/textures/" + textureLoc.getPath() + ".png");
                    if (!Files.exists(texFile)) {
                        LOGGER.warn("[Tamper] 纹理文件尚未落盘，跳过Atlas直传: {}", textureLoc);
                        return false;
                    }
                } catch (Exception e) {
                    LOGGER.warn("[Tamper] 检查纹理文件失败: {}", textureLoc, e);
                    return false;
                }
            }

            int w = sprite.contents().width();
            int h = sprite.contents().height();
            int ax = sprite.getX();
            int ay = sprite.getY();

            LOGGER.info("[Tamper] Uploading to Atlas: {} at ({},{}), size {}x{}", textureLoc, ax, ay, w, h);

            NativeImage s = new NativeImage(w, h, false);
            int sw = image.getWidth(), sh = image.getHeight();
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    s.setPixelRGBA(x, y, image.getPixelRGBA(x * sw / w, y * sh / h));
                }
            }
            RenderSystem.bindTexture(atlas.getId());
            s.upload(0, ax, ay, false);
            RenderSystem.bindTexture(0);
            TamperClientEvents.regenerateAtlasMipmaps(atlas);
            s.close();
            return true;
        } catch (Exception e) {
            LOGGER.error("[Tamper] Failed to apply to atlas: {}", textureLoc, e);
            return false;
        }
    }

        @Override
    public void tick() {
        long now = System.currentTimeMillis();
        if (now - lastDraftSaveTime >= DRAFT_SAVE_INTERVAL) {
            lastDraftSaveTime = now;
            saveDraft();
        }
    }

    @Override
    public void onClose() {
        saveDraft();
        super.onClose();
    }

    private static final Path DRAFT_FILE = net.minecraftforge.fml.loading.FMLPaths.CONFIGDIR.get().resolve("tamper/draft.dat");
private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger(TamperCodeScreen.class);

    // ==================== 草稿自动保存与恢复 ====================

    /** 自动保存当前画布、目标ID和名称到草稿文件 */
    private void saveDraft() {
        try {
            int[] flatPixels = new int[CANVAS_SIZE * CANVAS_SIZE];
            for (int y = 0; y < CANVAS_SIZE; y++) {
                System.arraycopy(pixels[y], 0, flatPixels, y * CANVAS_SIZE, CANVAS_SIZE);
            }
            ByteBuffer byteBuffer = ByteBuffer.allocate(flatPixels.length * 4);
            byteBuffer.asIntBuffer().put(flatPixels);
            String pixelsBase64 = Base64.getEncoder().encodeToString(byteBuffer.array());

            JsonObject draft = new JsonObject();
            draft.addProperty("targetId", itemIdInput != null ? itemIdInput.getValue() : defaultItemId);
            draft.addProperty("name", nameInput != null ? nameInput.getValue() : "");
            draft.addProperty("color", currentColor);
            draft.addProperty("timestamp", System.currentTimeMillis());
            draft.addProperty("pixels", pixelsBase64);

            Files.createDirectories(DRAFT_FILE.getParent());
            Path temp = DRAFT_FILE.resolveSibling(DRAFT_FILE.getFileName() + ".tmp");
            try (java.io.Writer w = Files.newBufferedWriter(temp, java.nio.charset.StandardCharsets.UTF_8)) {
                new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(draft, w);
            }
            Files.move(temp, DRAFT_FILE, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            LOGGER.debug("[Tamper] 草稿保存失败: {}", e.getMessage());
        }
    }

    /** 从草稿文件恢复画布数据 */
    private boolean loadDraft() {
        if (!Files.exists(DRAFT_FILE)) return false;
        try (java.io.Reader r = Files.newBufferedReader(DRAFT_FILE, java.nio.charset.StandardCharsets.UTF_8)) {
            JsonObject draft = JsonParser.parseReader(r).getAsJsonObject();
            if (draft.has("targetId") && itemIdInput != null) {
                itemIdInput.setValue(draft.get("targetId").getAsString());
            }
            if (draft.has("name") && nameInput != null) {
                nameInput.setValue(draft.get("name").getAsString());
            }
            if (draft.has("color")) {
                currentColor = draft.get("color").getAsInt();
                persistentColor = currentColor;
                syncColorToInputs();
            }
            if (draft.has("pixels")) {
                String pixelsBase64 = draft.get("pixels").getAsString();
                byte[] bytes = Base64.getDecoder().decode(pixelsBase64);
                IntBuffer intBuffer = ByteBuffer.wrap(bytes).asIntBuffer();
                int[] flatPixels = new int[CANVAS_SIZE * CANVAS_SIZE];
                intBuffer.get(flatPixels);
                for (int y = 0; y < CANVAS_SIZE; y++) {
                    System.arraycopy(flatPixels, y * CANVAS_SIZE, pixels[y], 0, CANVAS_SIZE);
                }
            }
            return true;
        } catch (Exception e) {
            LOGGER.warn("[Tamper] 草稿加载失败: {}", e.getMessage());
            return false;
        }
    }

    /** 清除草稿文件（操作成功完成后调用） */
    private void clearDraft() {
        try {
            Files.deleteIfExists(DRAFT_FILE);
            LOGGER.debug("[Tamper] 草稿已清除");
        } catch (Exception e) {
            LOGGER.debug("[Tamper] 草稿清除失败: {}", e.getMessage());
        }
    }

    /** 在界面打开时检测是否存在草稿，若存在则提示恢复 */
        /** 草稿恢复标志：防止 init() 多次调用时重复恢复（如窗口大小变化） */
    private boolean draftChecked = false;

    /** 自动保存草稿的时间戳 */
    private long lastDraftSaveTime = 0;
    private static final long DRAFT_SAVE_INTERVAL = 30 * 1000L; // 30 秒

    /** 静默恢复草稿：打开界面时自动检测并恢复，不弹窗打断流程 */
        /** 静默恢复草稿：打开界面时自动检测并恢复，不弹窗打断流程 */
    private void checkAndPromptDraftRestore() {
        if (draftChecked) return;
        draftChecked = true;
        if (!Files.exists(DRAFT_FILE)) return;

        try {
            long age = System.currentTimeMillis() - Files.getLastModifiedTime(DRAFT_FILE).toMillis();
            if (age > 7 * 24 * 60 * 60 * 1000L) { // 超过7天视为过期
                Files.deleteIfExists(DRAFT_FILE);
                return;
            }
        } catch (Exception ignored) {}

        boolean loaded = loadDraft();
        if (loaded) {
            // loadDraft() 已恢复 pixels，但 detectFaces() 会调用 loadCurrentTexture() 覆盖它们
            // 先保存草稿像素，更新面列表后再恢复
            int[][] savedPixels = new int[CANVAS_SIZE][CANVAS_SIZE];
            for (int y = 0; y < CANVAS_SIZE; y++) {
                System.arraycopy(pixels[y], 0, savedPixels[y], 0, CANVAS_SIZE);
            }
            detectFaces();
            detectNbtVariant();
            for (int y = 0; y < CANVAS_SIZE; y++) {
                System.arraycopy(savedPixels[y], 0, pixels[y], 0, CANVAS_SIZE);
            }
            // 草稿已静默恢复，不发送提示消息
        }
    }
}