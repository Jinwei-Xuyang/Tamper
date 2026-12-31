package com.jinweixuyang.tamper;

import net.minecraft.world.Container;
import net.minecraft.world.ContainerListener;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

public class TamperCraftingMenu extends AbstractContainerMenu implements ContainerListener {

    private final SimpleContainer craftingSlots = new SimpleContainer(9);
    private final SimpleContainer resultSlot = new SimpleContainer(1);
    private boolean isResultPreview = false;
    private final DataSlot previewDataSlot = DataSlot.standalone();
    private boolean checkingRecipe = false;

    /**
     * 关键修复：标记当前进行中的"取走"动作取走的是【定义参照物】（玩家手动放入
     * 结果槽的物品，非配方预览）。
     *
     * 原 BUG 链路（参照输入被消耗的真正原因）：
     * clicked() 的取走流程是「先 slot.remove() 后 slot.onTake()」：
     * 1. remove() 清空结果槽 → SimpleContainer.setChanged() → containerChanged → checkRecipe；
     * 2. 此时输入网格恰好匹配"刚创建的配方" → 结果槽被抢先填入预览、isResultPreview 置 true；
     * 3. 随后才执行的 onTake() 看到 isResultPreview == true → consumeCraftingInputs()
     *    把参照输入吃掉 —— 即第一次取走就已经消耗。
     *
     * 修复：在 remove() 清空发生【之前】立此标记，onTake 据此区分两种取走：
     * - 取走预览产物 → 正常消耗输入（合成语义）；
     * - 取走定义参照物 → 不消耗输入；取走后由 checkRecipe 正常生成预览，
     *   玩家可立刻看到并继续"真正"的合成（下一次取走才消耗）。
     */
    private boolean definitionTakeInProgress = false;

    public TamperCraftingMenu(int id, Inventory playerInv) {
        super(TamperMenuTypes.TAMPER_CRAFTING.get(), id);

        // 注册为 SimpleContainer 的监听器，容器变化时触发 containerChanged
        craftingSlots.addListener(this);
        resultSlot.addListener(this);

        // 3x3 输入槽
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                addSlot(new Slot(craftingSlots, row * 3 + col,
                        30 + col * 18, 17 + row * 18));
            }
        }

        // 结果槽 —— 允许玩家放入物品以定义配方输出，但配方预览时禁止覆盖
        addSlot(new ResultSlot(resultSlot, 0, 124, 35));

        // 玩家背包
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                addSlot(new Slot(playerInv, col + row * 9 + 9,
                        8 + col * 18, 84 + row * 18));
            }
        }
        // 快捷栏
        for (int col = 0; col < 9; col++) {
            addSlot(new Slot(playerInv, col, 8 + col * 18, 142));
        }

        addDataSlot(previewDataSlot);
    }

    // ===== ContainerListener 回调：SimpleContainer 内任意槽位变化时触发 =====
    @Override
    public void containerChanged(Container container) {
        checkRecipe();
    }

    // ===== AbstractContainerMenu 自身的回调（备用） =====
    @Override
    public void slotsChanged(Container container) {
        super.slotsChanged(container);
        checkRecipe();
    }

    private void checkRecipe() {
        if (checkingRecipe) return;
        checkingRecipe = true;
        try {
            // 如果结果槽是玩家手动放入的定义产物，保留它，不做配方匹配
            if (!isResultPreview && !resultSlot.getItem(0).isEmpty()) {
                previewDataSlot.set(0);
                broadcastChanges();
                return;
            }

            ItemStack output = TamperRecipeManager.findMatch(craftingSlots);
            if (!output.isEmpty()) {
                resultSlot.setItem(0, output.copy());
                isResultPreview = true;
            } else {
                resultSlot.setItem(0, ItemStack.EMPTY);
                isResultPreview = false;
            }
            previewDataSlot.set(isResultPreview ? 1 : 0);
            broadcastChanges();
        } finally {
            checkingRecipe = false;
        }
    }

    public boolean isResultPreview() {
        return isResultPreview;
    }

    public boolean isResultPreviewClient() {
        return previewDataSlot.get() != 0;
    }

    public boolean canWriteRecipe() {
        if (isResultPreview) return false;
        if (resultSlot.getItem(0).isEmpty()) return false;
        for (int i = 0; i < 9; i++) {
            if (!craftingSlots.getItem(i).isEmpty()) return true;
        }
        return false;
    }

    public SimpleContainer getCraftingSlots() { return craftingSlots; }
    public SimpleContainer getResultSlot() { return resultSlot; }

    /**
     * 关键修复：关闭界面时归还编辑物品。
     * 原实现未重写 removed()，而 craftingSlots / resultSlot 是每次打开界面新建的
     * SimpleContainer —— 关闭界面时网格与结果槽中的物品会被直接吞掉
     * （不掉落、不还背包）。此处与原版 CraftingMenu 对齐：
     * - 输入网格：全部归还玩家；
     * - 结果槽：仅归还玩家手动放入的"定义参照物"；配方预览产物是虚拟的
     *   （由配方即时生成、并未消耗材料），归还会变成刷物品，直接清空。
     */
    @Override
    public void removed(Player player) {
        super.removed(player);
        this.clearContainer(player, this.craftingSlots);
        if (!isResultPreview) {
            this.clearContainer(player, this.resultSlot);
        } else {
            this.resultSlot.clearContent();
        }
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        Slot slot = this.slots.get(index);
        if (slot == null || !slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        ItemStack copy = stack.copy();

        // 0-8: 输入槽  9: 结果槽  10-36: 背包  37-45: 快捷栏
        if (index == 9) {
            if (!moveItemStackTo(stack, 10, 46, true)) return ItemStack.EMPTY;
            slot.onTake(player, stack);
        } else if (index < 9) {
            if (!moveItemStackTo(stack, 10, 46, false)) return ItemStack.EMPTY;
        } else {
            if (!moveItemStackTo(stack, 0, 10, false)) return ItemStack.EMPTY;
        }

        if (stack.isEmpty()) slot.set(ItemStack.EMPTY);
        else slot.setChanged();

        return copy;
    }

    private void consumeCraftingInputs() {
        for (int i = 0; i < 9; i++) {
            ItemStack item = craftingSlots.getItem(i);
            if (!item.isEmpty()) {
                item.shrink(1);
                if (item.isEmpty()) {
                    craftingSlots.setItem(i, ItemStack.EMPTY);
                } else {
                    craftingSlots.setItem(i, item);
                }
            }
        }
    }

    @Override
    public boolean stillValid(Player player) {
        return true;
    }

    private class ResultSlot extends Slot {
        public ResultSlot(SimpleContainer container, int index, int x, int y) {
            super(container, index, x, y);
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            // 仅当结果槽显示配方预览产物时禁止放入，防止覆盖预览
            // 非预览状态（玩家手动定义配方输出）时允许放入
            return !isResultPreview;
        }

        /**
         * 关键修复：clicked() 的取走流程是「先 remove() 后 onTake()」。
         * remove() 清空槽位会立刻触发 containerChanged → checkRecipe，
         * 若不在清空发生之前立标，checkRecipe 会抢先把结果槽填成新配方预览
         * 并将 isResultPreview 置 true，导致随后的 onTake 误判为
         * "取走预览产物"而消耗参照输入。
         */
        @Override
        public ItemStack remove(int amount) {
            if (!isResultPreview && !this.getItem().isEmpty()) {
                definitionTakeInProgress = true;
            }
            return super.remove(amount);
        }

        @Override
        public void onTake(Player player, ItemStack stack) {
            // 仅当取出的是【配方预览产物】且非"定义参照物取走"时才消耗输入材料。
            // 取走定义参照物后不清空结果槽：checkRecipe() 会立即按当前网格
            // 重新匹配并生成预览（满足"取出参照产物时更新一次，以便预览生成"），
            // 玩家下一次取走预览即为正常合成、正常消耗。
            if (isResultPreview && !definitionTakeInProgress) {
                consumeCraftingInputs();
            }
            definitionTakeInProgress = false;
            super.onTake(player, stack);
            checkRecipe();
        }
    }
}
