package com.jinweixuyang.tamper;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class TamperCraftingScreen extends AbstractContainerScreen<TamperCraftingMenu> {

    private static final ResourceLocation BG =
            new ResourceLocation("minecraft", "textures/gui/container/crafting_table.png");

    private EditBox recipeNameInput;
    private Button saveButton;
    private Button deleteButton;

    private Button prevPageButton;
    private Button nextPageButton;
    private final List<Button> recipeButtons = new ArrayList<>();
    private int recipePage = 0;
    private static final int RECIPES_PER_PAGE = 4;
    private static final int LIST_W = 86;
    private static final int BTN_H = 14;
    private static final int CELL_SIZE = 16;
    private static final int CELL_GAP = 2;
    private static final int PANEL_H = 90;

    private String selectedRecipeUuid = "";
    private int selectedRecipeIndex = -1;

    private final List<ItemStack> selectedInputs = new ArrayList<>();
    private ItemStack selectedOutput = ItemStack.EMPTY;

    private int listX, listY, detailPanelY;

    public TamperCraftingScreen(TamperCraftingMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        this.imageWidth = 176;
        this.imageHeight = 166;
    }

    @Override
    protected void init() {
        super.init();
        int left = this.leftPos;
        int top = this.topPos;

        listX = left - LIST_W - 4;
        listY = top - 2;

        recipeNameInput = new EditBox(this.font, left + 8, top - 18, 90, 12,
                Component.translatable("gui.tamper.craft.recipe_name"));
        recipeNameInput.setMaxLength(50);
        recipeNameInput.setValue(generateDefaultName());
        this.addRenderableWidget(recipeNameInput);

        saveButton = Button.builder(Component.translatable("gui.tamper.craft.save"), this::onSaveClicked)
                .pos(left + 120, top - 20).size(48, 16).build();
        saveButton.active = false;
        this.addRenderableWidget(saveButton);

        prevPageButton = Button.builder(Component.literal("<"), b -> changePage(-1))
                .pos(listX, listY).size(20, BTN_H).build();
        this.addRenderableWidget(prevPageButton);

        nextPageButton = Button.builder(Component.literal(">"), b -> changePage(1))
                .pos(listX + LIST_W - 20, listY).size(20, BTN_H).build();
        this.addRenderableWidget(nextPageButton);

        recipeButtons.clear();
        for (int i = 0; i < RECIPES_PER_PAGE; i++) {
            final int idx = i;
            Button btn = Button.builder(Component.literal("-"), b -> selectRecipe(idx))
                    .pos(listX, listY + 16 + i * (BTN_H + 1)).size(LIST_W, BTN_H).build();
            btn.visible = false;
            recipeButtons.add(btn);
            this.addRenderableWidget(btn);
        }

        detailPanelY = listY + 16 + RECIPES_PER_PAGE * (BTN_H + 1) + 4;

        deleteButton = Button.builder(Component.translatable("gui.tamper.craft.delete"), this::onDeleteClicked)
                .pos(listX + 4, detailPanelY + 74).size(LIST_W - 8, 14).build();
        deleteButton.active = false;
        this.addRenderableWidget(deleteButton);

        updateRecipeList();
    }

    private static String generateDefaultName() {
        String prefix = I18n.get("gui.tamper.craft.default_name_prefix");
        int i = 1;
        while (true) {
            String candidate = prefix + i;
            boolean exists = false;
            for (TamperRecipeManager.RecipeEntry entry : TamperRecipeManager.RECIPES) {
                if (candidate.equals(entry.name)) {
                    exists = true;
                    break;
                }
            }
            if (!exists) return candidate;
            i++;
        }
    }

    private void deselect() {
        clearSelection();
        recipeNameInput.setValue(generateDefaultName());
        this.setFocused(recipeNameInput);
        updateRecipeList();
    }

    private void changePage(int delta) {
        int maxPage = Math.max(0, (TamperRecipeManager.RECIPES.size() - 1) / RECIPES_PER_PAGE);
        recipePage = Math.max(0, Math.min(maxPage, recipePage + delta));
        deselect();
    }

    private void clearSelection() {
        selectedRecipeIndex = -1;
        selectedRecipeUuid = "";
        selectedOutput = ItemStack.EMPTY;
        selectedInputs.clear();
        deleteButton.active = false;
    }

    private void updateRecipeList() {
        int start = recipePage * RECIPES_PER_PAGE;
        for (int i = 0; i < RECIPES_PER_PAGE; i++) {
            int idx = start + i;
            Button btn = recipeButtons.get(i);
            if (idx < TamperRecipeManager.RECIPES.size()) {
                TamperRecipeManager.RecipeEntry entry = TamperRecipeManager.RECIPES.get(idx);
                String name = entry.name;
                if (name.length() > 10) name = name.substring(0, 9) + "…";
                Component msg = (idx == selectedRecipeIndex)
                        ? Component.literal("▸ " + name)
                        : Component.literal(name);
                btn.setMessage(msg);
                btn.visible = true;
                btn.active = true;
            } else {
                btn.visible = false;
                btn.active = false;
            }
        }
        prevPageButton.active = recipePage > 0;
        int maxPage = Math.max(0, (TamperRecipeManager.RECIPES.size() - 1) / RECIPES_PER_PAGE);
        nextPageButton.active = recipePage < maxPage;
    }

    private void selectRecipe(int listIdx) {
        int idx = recipePage * RECIPES_PER_PAGE + listIdx;
        if (idx < 0 || idx >= TamperRecipeManager.RECIPES.size()) return;

        if (selectedRecipeIndex == idx) {
            deselect();
            return;
        }

        TamperRecipeManager.RecipeEntry entry = TamperRecipeManager.RECIPES.get(idx);
        selectedRecipeIndex = idx;
        selectedRecipeUuid = entry.uuid;
        recipeNameInput.setValue(entry.name);
        deleteButton.active = true;
        rebuildSelectedDetail();
        updateRecipeList();
    }

    private void rebuildSelectedDetail() {
        selectedInputs.clear();
        selectedOutput = ItemStack.EMPTY;
        if (selectedRecipeIndex < 0 || selectedRecipeIndex >= TamperRecipeManager.RECIPES.size()) return;

        TamperRecipeManager.RecipeEntry entry = TamperRecipeManager.RECIPES.get(selectedRecipeIndex);
        for (int i = 0; i < 9; i++) {
            if (entry.inputs[i] != null && !entry.inputs[i].isEmpty()) {
                var loc = ResourceLocation.tryParse(entry.inputs[i]);
                var item = loc != null ? ForgeRegistries.ITEMS.getValue(loc) : null;
                selectedInputs.add(item != null ? new ItemStack(item) : ItemStack.EMPTY);
            } else {
                selectedInputs.add(ItemStack.EMPTY);
            }
        }
        // ===== 防御 null outputId =====
        if (entry.outputId != null && !entry.outputId.isEmpty()) {
            var outLoc = ResourceLocation.tryParse(entry.outputId);
            var outItem = outLoc != null ? ForgeRegistries.ITEMS.getValue(outLoc) : null;
            selectedOutput = outItem != null ? new ItemStack(outItem, entry.outputCount) : ItemStack.EMPTY;
        }
    }

    private void onDeleteClicked(Button btn) {
        if (selectedRecipeUuid.isEmpty()) return;
        // 关键修复：同名覆盖重存后服务端条目 uuid 已更换，界面缓存的 uuid 过期，
        // 按 uuid 删除会静默失败（JEI 中残留）。改为按配方名删除——名字在覆盖时不变。
        String name = null;
        for (var e : TamperRecipeManager.RECIPES) {
            if (selectedRecipeUuid.equals(e.uuid)) {
                name = e.name;
                break;
            }
        }
        if (name == null || name.isEmpty()) return;
        // 关键修复：不要客户端预移除 RECIPES——单人模式下该静态列表是客户端/服务端
        // 共享的，预移除会导致服务端 removeByName 匹配为零，从而跳过 JEI 回调、
        // RecipeManager 重建、广播与存档（配方"删不掉"）。一切由服务端处理，
        // 列表经广播刷新。
        TamperNetwork.CHANNEL.sendToServer(new TamperNetwork.DeleteRecipePacket(name));
        deselect();
        updateRecipeList();
    }

    @Override
    public void containerTick() {
        recipeNameInput.tick();
        boolean hasInput = false;
        for (int i = 0; i < 9; i++) {
            if (!this.menu.getCraftingSlots().getItem(i).isEmpty()) {
                hasInput = true;
                break;
            }
        }
        boolean hasOutput = !this.menu.getResultSlot().getItem(0).isEmpty();
        boolean isPreview = this.menu.isResultPreviewClient();

        saveButton.active = !isPreview && hasInput && hasOutput;
        deleteButton.active = !selectedRecipeUuid.isEmpty();

        saveButton.setMessage(selectedRecipeUuid.isEmpty()
                ? Component.translatable("gui.tamper.craft.save")
                : Component.translatable("gui.tamper.craft.overwrite"));

        updateRecipeList();
    }

    private void onSaveClicked(Button btn) {
        ItemStack[] inputs = new ItemStack[9];
        for (int i = 0; i < 9; i++) {
            inputs[i] = this.menu.getCraftingSlots().getItem(i);
        }
        ItemStack output = this.menu.getResultSlot().getItem(0);
        String name = recipeNameInput.getValue().trim();

        if (name.isEmpty()) {
            if (this.minecraft != null && this.minecraft.player != null) {
                this.minecraft.player.sendSystemMessage(Component.translatable("chat.tamper.error.recipe_name_empty"));
            }
            return;
        }

        String uuid = selectedRecipeUuid;
        if (uuid.isEmpty()) {
            for (TamperRecipeManager.RecipeEntry entry : TamperRecipeManager.RECIPES) {
                if (name.equals(entry.name)) {
                    uuid = entry.uuid;
                    break;
                }
            }
        }

        TamperNetwork.CHANNEL.sendToServer(
                new TamperNetwork.SaveRecipePacket(name, inputs, output, ItemStack.EMPTY, uuid)
        );

        // 现完全依赖服务器处理并广播 SyncRecipesPacket
        if (this.minecraft != null && this.minecraft.player != null) {
            this.minecraft.player.sendSystemMessage(
                    uuid.isEmpty() 
                    ? Component.translatable("chat.tamper.success.recipe_saved", name)
                    : Component.translatable("chat.tamper.success.recipe_overwritten", name));
        }

        clearSelection();
        recipeNameInput.setValue(generateDefaultName());
        updateRecipeList();
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        graphics.blit(BG, this.leftPos, this.topPos, 0, 0, this.imageWidth, this.imageHeight);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        this.renderTooltip(graphics, mouseX, mouseY);

        graphics.drawString(this.font, Component.translatable("gui.tamper.craft.title"), listX + 22, listY + 2, 0xFFFFFF, false);

        if (!selectedOutput.isEmpty() && selectedRecipeIndex >= 0
                && selectedRecipeIndex < TamperRecipeManager.RECIPES.size()) {
            int dpX = listX;
            int dpY = detailPanelY;

            graphics.fill(dpX, dpY, dpX + LIST_W, dpY + PANEL_H, 0x88000000);

            int outX = dpX + 4;
            int outY = dpY + 4;
            graphics.renderItem(selectedOutput, outX, outY);
            graphics.renderItemDecorations(this.font, selectedOutput, outX, outY);

            int gridX = dpX + 28;
            int gridY = dpY + 4;
            for (int i = 0; i < 9; i++) {
                int row = i / 3;
                int col = i % 3;
                int sx = gridX + col * (CELL_SIZE + CELL_GAP);
                int sy = gridY + row * (CELL_SIZE + CELL_GAP);
                graphics.fill(sx, sy, sx + CELL_SIZE, sy + CELL_SIZE, 0xFF222222);
                if (i < selectedInputs.size() && !selectedInputs.get(i).isEmpty()) {
                    graphics.renderItem(selectedInputs.get(i), sx, sy);
                }
            }

            String name = TamperRecipeManager.RECIPES.get(selectedRecipeIndex).name;
            String trimmed = this.font.plainSubstrByWidth(name, LIST_W - 8);
            if (!trimmed.equals(name)) trimmed += "..";
            graphics.drawString(this.font, trimmed, dpX + 4, dpY + 58, 0xFFFFFF, false);

            if (mouseX >= outX && mouseX < outX + CELL_SIZE && mouseY >= outY && mouseY < outY + CELL_SIZE) {
                graphics.renderTooltip(this.font, selectedOutput, mouseX, mouseY);
            }
            for (int i = 0; i < 9; i++) {
                int row = i / 3;
                int col = i % 3;
                int sx = gridX + col * (CELL_SIZE + CELL_GAP);
                int sy = gridY + row * (CELL_SIZE + CELL_GAP);
                if (mouseX >= sx && mouseX < sx + CELL_SIZE && mouseY >= sy && mouseY < sy + CELL_SIZE) {
                    if (i < selectedInputs.size() && !selectedInputs.get(i).isEmpty()) {
                        graphics.renderTooltip(this.font, selectedInputs.get(i), mouseX, mouseY);
                    }
                }
            }
        }

        // ===== 配方按钮悬停 tooltip：防御 outputId 为 null =====
        for (int i = 0; i < RECIPES_PER_PAGE; i++) {
            int idx = recipePage * RECIPES_PER_PAGE + i;
            if (idx >= TamperRecipeManager.RECIPES.size()) break;
            Button btn = recipeButtons.get(i);
            if (btn.isMouseOver(mouseX, mouseY)) {
                TamperRecipeManager.RecipeEntry entry = TamperRecipeManager.RECIPES.get(idx);
                if (entry.outputId == null || entry.outputId.isEmpty()) continue;
                var outLoc = ResourceLocation.tryParse(entry.outputId);
                var outItem = outLoc != null ? ForgeRegistries.ITEMS.getValue(outLoc) : null;
                if (outItem != null) {
                    ItemStack stack = new ItemStack(outItem, Math.max(1, entry.outputCount));
                    graphics.renderTooltip(this.font, stack, mouseX, mouseY);
                }
            }
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (recipeNameInput.isMouseOver(mouseX, mouseY)) {
            if (button == 1) {
                recipeNameInput.setValue("");
            }
            this.setFocused(recipeNameInput);
            recipeNameInput.mouseClicked(mouseX, mouseY, button);
            return true;
        }
        if (this.getFocused() == recipeNameInput) {
            this.setFocused(null);
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (recipeNameInput.isFocused()) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                this.setFocused(null);
                return true;
            }
            return recipeNameInput.keyPressed(keyCode, scanCode, modifiers);
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (recipeNameInput.isFocused()) {
            return recipeNameInput.charTyped(codePoint, modifiers);
        }
        return super.charTyped(codePoint, modifiers);
    }
}