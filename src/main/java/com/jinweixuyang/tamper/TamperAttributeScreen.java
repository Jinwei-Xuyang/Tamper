package com.jinweixuyang.tamper;

import com.google.common.collect.Multimap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.registries.ForgeRegistries;
import com.jinweixuyang.tamper.ItemIdCompleter;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * 属性篡改体界面：对任意物品（按注册 ID）做全局属性覆写。
 * 纯客户端 Screen（与篡改核心一致），保存/移除通过网络包提交服务端。
 *
 * 数值语义（v2，与原版 tooltip 显示完全一致）：
 * 攻击力 / 攻速 / 攻击距离 = 最终显示值（钻石剑 = 8 / 1.6 / 3）；
 * 盔甲 / 韧性 / 击退抗性 = 修饰符值（无基础值）；耐久 / 堆叠 = 绝对值。
 * 留空 = 不修改。保存时与原版默认值相同的字段会被自动丢弃（不产生覆写），
 * 保证"未修改的物品显示与原版完全同步"。
 *
 * 布局按可用高度自适应（参考篡改核心的百分比边距思路）：
 * 窗口较矮时进入紧凑模式——行距收紧、提示语合并为一行，保证不超出屏幕。
 */
public class TamperAttributeScreen extends Screen {

    private static final int GUI_W = 320;

    private EditBox itemIdBox;
    private ItemIdCompleter itemIdCompleter;
    private final List<EditBox> numBoxes = new ArrayList<>();
    private final List<EditBox> enchIdBoxes = new ArrayList<>();
    private final List<EditBox> enchLvlBoxes = new ArrayList<>();
    private final List<ItemIdCompleter> enchCompleters = new ArrayList<>();

    private Component status = Component.empty();

    private static final int NUM_FIELDS = 8;
    private static final String[] NUM_LABEL_KEYS = {
            "gui.tamper.attr.attack_damage", "gui.tamper.attr.attack_speed",
            "gui.tamper.attr.reach", "gui.tamper.attr.armor",
            "gui.tamper.attr.toughness", "gui.tamper.attr.knockback",
            "gui.tamper.attr.durability", "gui.tamper.attr.stack"
    };
    private static final int ENCH_ROWS = 4;

    // ===== 自适应布局参数（init 时按窗口高度计算） =====
    private int guiH;
    private int targetY, hintY, numericStartY, enchLabelY, enchStartY, statusY, buttonY;
    private int rowGap, enchGap;
    private boolean compact;
    private static final int BOX_H = 16;
    private static final int BTN_H = 16;

    public TamperAttributeScreen() {
        super(Component.translatable("gui.tamper.attr.title"));
    }

    private int left() { return Math.max(2, (this.width - GUI_W) / 2); }
    private int top() { return Math.max(2, (this.height - guiH) / 2); }

    /** 参考篡改核心的自适应思路：可用高度不足时收紧行距、合并提示行 */
    private void computeLayout() {
        // 先按标准模式试排，超出则切紧凑模式
        compact = this.height < 300;
        rowGap = compact ? 18 : 20;
        enchGap = compact ? 16 : 18;
        int hintLines = compact ? 1 : 2;

        int y = 6;                       // 标题
        targetY = y + 12;                // 目标物品行
        hintY = targetY + BOX_H + 3;     // 提示语
        numericStartY = hintY + hintLines * 9 + 4;
        int numericEndY = numericStartY + 3 * rowGap + BOX_H;
        enchLabelY = numericEndY + 5;
        enchStartY = enchLabelY + 11;
        int enchEndY = enchStartY + (ENCH_ROWS - 1) * enchGap + BOX_H;
        statusY = enchEndY + 4;
        buttonY = statusY + 12;
        guiH = buttonY + BTN_H + 4;
    }

    @Override
    protected void init() {
        super.init();
        computeLayout();
        int l = left(), t = top();

        // ===== 目标物品行 =====
        itemIdBox = new EditBox(this.font, l + 64, t + targetY, 150, BOX_H,
                Component.translatable("gui.tamper.attr.target"));
        itemIdBox.setMaxLength(100);
        this.addRenderableWidget(itemIdBox);

        itemIdCompleter = new ItemIdCompleter();
        itemIdCompleter.attach(itemIdBox);
        // 中文全名 + 拼音首字母/全拼匹配支持
        itemIdCompleter.setDisplayNameProvider(id -> {
            try {
                ResourceLocation rl = ResourceLocation.tryParse(id);
                if (rl == null) return null;
                Item item = ForgeRegistries.ITEMS.getValue(rl);
                if (item == null) return null;
                return I18n.get(item.getDescriptionId());
            } catch (Exception e) { return null; }
        });
        itemIdCompleter.setPinyinAbbreviationProvider(PinyinHelper::getFirstLetters);
        itemIdBox.setResponder(s -> {
            itemIdCompleter.onTextChanged(s);
            loadExisting();
        });

        ItemStack held = Minecraft.getInstance().player != null
                ? Minecraft.getInstance().player.getMainHandItem() : ItemStack.EMPTY;
        if (held.isEmpty() && Minecraft.getInstance().player != null) {
            held = Minecraft.getInstance().player.getOffhandItem();
        }
        if (!held.isEmpty()) {
            ResourceLocation id = ForgeRegistries.ITEMS.getKey(held.getItem());
            if (id != null) itemIdBox.setValue(id.toString());
        } else {
            itemIdBox.setValue("minecraft:diamond_sword");
        }

        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.tamper.attr.use_held"), b -> fillFromHeld())
                .pos(l + 218, t + targetY).size(56, BOX_H).build());

        // ===== 数值属性（2 列 x 4 行） =====
        numBoxes.clear();
        for (int i = 0; i < NUM_FIELDS; i++) {
            int col = i % 2, row = i / 2;
            int bx = (col == 0) ? l + 82 : l + 232;
            int by = t + numericStartY + row * rowGap;
            EditBox box = new EditBox(this.font, bx, by, 66, BOX_H,
                    Component.translatable(NUM_LABEL_KEYS[i]));
            box.setMaxLength(10);
            numBoxes.add(box);
            this.addRenderableWidget(box);
        }

        // ===== 附魔行 =====
        enchIdBoxes.clear();
        enchLvlBoxes.clear();
        enchCompleters.clear();
        for (int i = 0; i < ENCH_ROWS; i++) {
            int y = t + enchStartY + i * enchGap;
            EditBox idBox = new EditBox(this.font, l + 14, y, 196, BOX_H,
                    Component.translatable("gui.tamper.attr.enchant_id"));
            idBox.setMaxLength(100);
            EditBox lvlBox = new EditBox(this.font, l + 216, y, 36, BOX_H,
                    Component.translatable("gui.tamper.attr.enchant_lvl"));
            lvlBox.setMaxLength(3);
            enchIdBoxes.add(idBox);
            enchLvlBoxes.add(lvlBox);
            this.addRenderableWidget(idBox);
            this.addRenderableWidget(lvlBox);

            // 附魔 ID Tab 补全（通用化复用 ItemIdCompleter）
            ItemIdCompleter enchComp = new ItemIdCompleter(() -> ForgeRegistries.ENCHANTMENTS.getKeys());
            enchComp.attach(idBox);
            // 附魔中文显示名支持（输入"锋利"匹配 sharpness）
            enchComp.setDisplayNameProvider(id -> {
                try {
                    ResourceLocation rl = ResourceLocation.tryParse(id);
                    if (rl == null) return null;
                    net.minecraft.world.item.enchantment.Enchantment ench = ForgeRegistries.ENCHANTMENTS.getValue(rl);
                    if (ench == null) return null;
                    return ench.getFullname(1).getString();
                } catch (Exception e) { return null; }
            });
            enchComp.setPinyinAbbreviationProvider(PinyinHelper::getFirstLetters);
            enchCompleters.add(enchComp);
        }

        // ===== 底部按钮 =====
        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.tamper.attr.save"), b -> onSave())
                .pos(l + 14, t + buttonY).size(84, BTN_H).build());
        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.tamper.attr.reset"), b -> onReset())
                .pos(l + 106, t + buttonY).size(84, BTN_H).build());
        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.tamper.attr.close"), b -> this.onClose())
                .pos(l + 252, t + buttonY).size(54, BTN_H).build());

        loadExisting();
    }

    private void fillFromHeld() {
        if (Minecraft.getInstance().player == null) return;
        ItemStack held = Minecraft.getInstance().player.getMainHandItem();
        if (held.isEmpty()) held = Minecraft.getInstance().player.getOffhandItem();
        if (held.isEmpty()) {
            status = Component.translatable("gui.tamper.attr.status.no_held");
            return;
        }
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(held.getItem());
        if (id != null) {
            itemIdBox.setValue(id.toString());
            loadExisting();
        }
    }

    /** 该物品已有覆写 → 回填覆写值；没有覆写 → 填入物品的原属性 */
    private void loadExisting() {
        // 关键修复：init() 中 setValue 触发 responder 时 numBoxes 尚未初始化，
        // 直接访问会导致 IndexOutOfBoundsException。此处加 guard 跳过过早调用。
        if (numBoxes.isEmpty()) return;
        ResourceLocation id = ResourceLocation.tryParse(itemIdBox.getValue().trim());
        if (id == null || !ForgeRegistries.ITEMS.containsKey(id)) return;
        TamperAttributeData d = TamperAttributeRegistry.getInstance().get(id);
        clearFields();
        if (d != null) {
            fillFromOverride(d);
        } else {
            fillFromVanillaDefaults(ForgeRegistries.ITEMS.getValue(id));
        }
    }

    private void fillFromOverride(TamperAttributeData d) {
        if (d.attackDamage != null) numBoxes.get(0).setValue(trimNum(d.attackDamage));
        if (d.attackSpeed != null) numBoxes.get(1).setValue(trimNum(d.attackSpeed));
        if (d.attackReach != null) numBoxes.get(2).setValue(trimNum(d.attackReach));
        if (d.armor != null) numBoxes.get(3).setValue(trimNum(d.armor));
        if (d.armorToughness != null) numBoxes.get(4).setValue(trimNum(d.armorToughness));
        if (d.knockbackResistance != null) numBoxes.get(5).setValue(trimNum(d.knockbackResistance));
        if (d.maxDurability != null) numBoxes.get(6).setValue(String.valueOf(d.maxDurability));
        if (d.maxStackSize != null) numBoxes.get(7).setValue(String.valueOf(d.maxStackSize));
        int i = 0;
        for (var e : d.enchantments.entrySet()) {
            if (i >= ENCH_ROWS) break;
            enchIdBoxes.get(i).setValue(e.getKey());
            enchLvlBoxes.get(i).setValue(String.valueOf(e.getValue()));
            i++;
        }
        // 关键修复：覆写条目只包含修改过的字段，未覆写的字段仍需填入原版默认值
        ResourceLocation id = ResourceLocation.tryParse(itemIdBox.getValue().trim());
        if (id != null) {
            Item item = ForgeRegistries.ITEMS.getValue(id);
            if (item != null) {
                double[] def = vanillaDefaults(item);
                for (int j = 0; j < 6; j++) {
                    if (numBoxes.get(j).getValue().isEmpty() && !Double.isNaN(def[j])) {
                        numBoxes.get(j).setValue(trimNum(def[j]));
                    }
                }
                if (numBoxes.get(6).getValue().isEmpty() && def[6] > 0) {
                    numBoxes.get(6).setValue(String.valueOf((int) def[6]));
                }
                if (numBoxes.get(7).getValue().isEmpty()) {
                    numBoxes.get(7).setValue(String.valueOf((int) def[7]));
                }
            }
        }
    }

    /**
     * 物品的原版默认属性（v2 最终值语义，与 tooltip 显示一致）。
     * 返回 double[8]：0 攻击 1 攻速 2 距离 3 盔甲 4 韧性 5 击退抗性 6 耐久 7 堆叠；
     * 物品本身没有该修饰符时为 NaN（距离必有值：默认 3；耐久/堆叠必有值）。
     *
     * 攻击伤害默认 = 属性默认值(1) + 修饰符和（钻石剑 = 1+7 = 8）；
     * 攻击速度默认 = 属性默认值(4) + 修饰符和（钻石剑 = 4-2.4 = 1.6）；
     * 攻击距离默认 = 属性默认值(3) + 修饰符和（原版物品几乎都不带，恒为 3）。
     */
    private static double[] vanillaDefaults(Item item) {
        double[] out = new double[8];
        java.util.Arrays.fill(out, Double.NaN);

        EquipmentSlot slot = item instanceof ArmorItem armor
                ? armor.getEquipmentSlot() : EquipmentSlot.MAINHAND;
        Multimap<Attribute, AttributeModifier> mods = item.getDefaultAttributeModifiers(slot);

        if (mods.containsKey(Attributes.ATTACK_DAMAGE)) {
            // 玩家实际基础攻击伤害为 1.0（LivingEntity 中设置），
            // Attributes.ATTACK_DAMAGE.getDefaultValue() 返回 2.0 是属性注册默认值，非实际基础值
            out[0] = 1.0 + sumModifiers(mods, Attributes.ATTACK_DAMAGE);
        }
        if (mods.containsKey(Attributes.ATTACK_SPEED)) {
            out[1] = Attributes.ATTACK_SPEED.getDefaultValue()
                    + sumModifiers(mods, Attributes.ATTACK_SPEED);
        }
        if (ForgeMod.ENTITY_REACH.isPresent()) {
            out[2] = ForgeMod.ENTITY_REACH.get().getDefaultValue()
                    + sumModifiers(mods, ForgeMod.ENTITY_REACH.get());
        } else {
            out[2] = 3.0;
        }
        if (mods.containsKey(Attributes.ARMOR)) {
            out[3] = sumModifiers(mods, Attributes.ARMOR);
        }
        if (mods.containsKey(Attributes.ARMOR_TOUGHNESS)) {
            out[4] = sumModifiers(mods, Attributes.ARMOR_TOUGHNESS);
        }
        if (mods.containsKey(Attributes.KNOCKBACK_RESISTANCE)) {
            out[5] = sumModifiers(mods, Attributes.KNOCKBACK_RESISTANCE);
        }

        // 耐久/堆叠：取覆写前的原值
        var registry = TamperAttributeRegistry.getInstance();
        out[6] = registry.getOriginalMaxDamage(item);
        out[7] = registry.getOriginalMaxStackSize(item);
        return out;
    }

    /** 用原版默认属性预填输入框 */
    private void fillFromVanillaDefaults(Item item) {
        double[] def = vanillaDefaults(item);
        for (int i = 0; i < 6; i++) {
            if (!Double.isNaN(def[i])) numBoxes.get(i).setValue(trimNum(def[i]));
        }
        if (def[6] > 0) numBoxes.get(6).setValue(String.valueOf((int) def[6]));
        numBoxes.get(7).setValue(String.valueOf((int) def[7]));
    }

    /** 累加某属性的全部 ADDITION 修饰符 */
    private static double sumModifiers(Multimap<Attribute, AttributeModifier> mods, Attribute attr) {
        double sum = 0;
        for (AttributeModifier m : mods.get(attr)) {
            if (m.getOperation() == AttributeModifier.Operation.ADDITION) {
                sum += m.getAmount();
            }
        }
        return sum;
    }

    private void clearFields() {
        for (EditBox b : numBoxes) b.setValue("");
        for (EditBox b : enchIdBoxes) b.setValue("");
        for (EditBox b : enchLvlBoxes) b.setValue("");
    }

    /** 数值显示：先修掉浮点误差（1.599999... → 1.6），整数不带小数点 */
    private static String trimNum(double v) {
        double r = Math.round(v * 10000.0) / 10000.0;
        return r == Math.floor(r) ? String.valueOf((long) r) : String.valueOf(r);
    }

    // ==================== 保存 / 移除 ====================

    private void onSave() {
        String idStr = itemIdBox.getValue().trim();
        ResourceLocation id = ResourceLocation.tryParse(idStr);
        if (id == null || !ForgeRegistries.ITEMS.containsKey(id)) {
            status = Component.translatable("gui.tamper.attr.status.bad_id");
            return;
        }

        TamperAttributeData d = new TamperAttributeData();
        for (int i = 0; i < NUM_FIELDS; i++) {
            String s = numBoxes.get(i).getValue().trim();
            if (s.isEmpty()) continue;
            try {
                if (i == 6 || i == 7) {
                    int v = Integer.parseInt(s);
                    if (i == 6) {
                        if (v < 1) throw new NumberFormatException();
                        d.maxDurability = v;
                    } else {
                        if (v < 1 || v > 64) throw new NumberFormatException();
                        d.maxStackSize = v;
                    }
                } else {
                    double v = Double.parseDouble(s);
                    switch (i) {
                        case 0 -> { if (Math.abs(v) > 1024) throw new NumberFormatException(); d.attackDamage = v; }
                        case 1 -> { if (Math.abs(v) > 1024) throw new NumberFormatException(); d.attackSpeed = v; }
                        case 2 -> { if (v < 0 || v > 1024) throw new NumberFormatException(); d.attackReach = v; }
                        case 3 -> { if (v < 0 || v > 30) throw new NumberFormatException(); d.armor = v; }
                        case 4 -> { if (v < 0 || v > 20) throw new NumberFormatException(); d.armorToughness = v; }
                        case 5 -> { if (v < 0 || v > 1) throw new NumberFormatException(); d.knockbackResistance = v; }
                    }
                }
            } catch (NumberFormatException ex) {
                status = Component.translatable("gui.tamper.attr.status.bad_number",
                        I18n.get(NUM_LABEL_KEYS[i]));
                return;
            }
        }

        for (int i = 0; i < ENCH_ROWS; i++) {
            String enchId = enchIdBoxes.get(i).getValue().trim();
            String lvlStr = enchLvlBoxes.get(i).getValue().trim();
            if (enchId.isEmpty()) continue;
            ResourceLocation eid = ResourceLocation.tryParse(enchId);
            if (eid == null || !ForgeRegistries.ENCHANTMENTS.containsKey(eid)) {
                status = Component.translatable("gui.tamper.attr.status.bad_ench", enchId);
                return;
            }
            int lvl;
            try {
                lvl = Integer.parseInt(lvlStr.isEmpty() ? "1" : lvlStr);
                if (lvl < 1 || lvl > 255) throw new NumberFormatException();
            } catch (NumberFormatException ex) {
                status = Component.translatable("gui.tamper.attr.status.bad_lvl", enchId);
                return;
            }
            d.enchantments.put(eid.toString(), lvl);
        }

        // ===== 关键：与原版默认值相同的字段直接丢弃，不产生覆写 =====
        // 这样"预填了原值但没动"的物品不会被写入覆写表，
        // tooltip 保持原版显示（未修改物品零干预）。
        pruneVanillaFields(ForgeRegistries.ITEMS.getValue(id), d);

        if (d.isEmpty()) {
            status = Component.translatable("gui.tamper.attr.status.vanilla");
            return;
        }

        TamperNetwork.CHANNEL.sendToServer(new TamperNetwork.SaveAttributePacket(id.toString(), d));
        status = Component.translatable("gui.tamper.attr.status.saved", idStr);
    }

    /** 把与原版默认值一致的字段置空（视为未修改） */
    private static void pruneVanillaFields(Item item, TamperAttributeData d) {
        double[] def = vanillaDefaults(item);
        final double EPS = 1e-4;
        if (d.attackDamage != null && !Double.isNaN(def[0])
                && Math.abs(d.attackDamage - def[0]) < EPS) d.attackDamage = null;
        if (d.attackSpeed != null && !Double.isNaN(def[1])
                && Math.abs(d.attackSpeed - def[1]) < EPS) d.attackSpeed = null;
        if (d.attackReach != null && Math.abs(d.attackReach - def[2]) < EPS) d.attackReach = null;
        if (d.armor != null && !Double.isNaN(def[3])
                && Math.abs(d.armor - def[3]) < EPS) d.armor = null;
        if (d.armorToughness != null && !Double.isNaN(def[4])
                && Math.abs(d.armorToughness - def[4]) < EPS) d.armorToughness = null;
        if (d.knockbackResistance != null && !Double.isNaN(def[5])
                && Math.abs(d.knockbackResistance - def[5]) < EPS) d.knockbackResistance = null;
        if (d.maxDurability != null && d.maxDurability == (int) def[6]) d.maxDurability = null;
        if (d.maxStackSize != null && d.maxStackSize == (int) def[7]) d.maxStackSize = null;
    }

    private void onReset() {
        String idStr = itemIdBox.getValue().trim();
        ResourceLocation id = ResourceLocation.tryParse(idStr);
        if (id == null) {
            status = Component.translatable("gui.tamper.attr.status.bad_id");
            return;
        }
        TamperNetwork.CHANNEL.sendToServer(new TamperNetwork.ResetAttributePacket(id.toString()));
        clearFields();
        status = Component.translatable("gui.tamper.attr.status.removed", idStr);
    }

    // ==================== 按键 / 渲染 ====================

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (itemIdCompleter.mouseClicked(mouseX, mouseY, button)) return true;
        for (ItemIdCompleter c : enchCompleters) {
            if (c.mouseClicked(mouseX, mouseY, button)) return true;
        }

        List<EditBox> allBoxes = new ArrayList<>();
        allBoxes.add(itemIdBox);
        allBoxes.addAll(numBoxes);
        allBoxes.addAll(enchIdBoxes);
        allBoxes.addAll(enchLvlBoxes);

        boolean clickedAny = false;
        for (EditBox box : allBoxes) {
            if (box.isMouseOver(mouseX, mouseY)) {
                if (button == 1) {
                    box.setValue("");
                }
                this.setFocused(box);
                box.mouseClicked(mouseX, mouseY, button);
                clickedAny = true;
                return true;
            }
        }
        if (!clickedAny && this.getFocused() instanceof EditBox) {
            this.setFocused(null);
        }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (itemIdCompleter.onKeyPressed(keyCode, scanCode, modifiers)) return true;
        for (ItemIdCompleter c : enchCompleters) {
            if (c.onKeyPressed(keyCode, scanCode, modifiers)) return true;
        }

        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (this.getFocused() instanceof EditBox) {
                this.setFocused(null);
                return true;
            }
        }

        // 与篡改工作台一致：未聚焦输入框时按 E 关闭
        if (keyCode == GLFW.GLFW_KEY_E && !(this.getFocused() instanceof EditBox)) {
            this.onClose();
            return true;
        }

        List<EditBox> allBoxes = new ArrayList<>();
        allBoxes.add(itemIdBox);
        allBoxes.addAll(numBoxes);
        allBoxes.addAll(enchIdBoxes);
        allBoxes.addAll(enchLvlBoxes);
        for (EditBox box : allBoxes) {
            if (box.isFocused()) {
                return box.keyPressed(keyCode, scanCode, modifiers);
            }
        }

        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        List<EditBox> allBoxes = new ArrayList<>();
        allBoxes.add(itemIdBox);
        allBoxes.addAll(numBoxes);
        allBoxes.addAll(enchIdBoxes);
        allBoxes.addAll(enchLvlBoxes);
        for (EditBox box : allBoxes) {
            if (box.isFocused()) {
                return box.charTyped(codePoint, modifiers);
            }
        }
        return super.charTyped(codePoint, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(g);
        int l = left(), t = top();

        // 面板
        g.fill(l - 2, t - 2, l + GUI_W + 2, t + guiH + 2, 0xFFC6C6C6);
        g.fill(l, t, l + GUI_W, t + guiH, 0xFF2B2B2B);

        g.drawCenteredString(this.font, this.title, l + GUI_W / 2, t + 6, 0x55FFFF);

        // 标签
        g.drawString(this.font, Component.translatable("gui.tamper.attr.target"),
                l + 14, t + targetY + 4, 0xA0A0A0, false);
        if (compact) {
            g.drawString(this.font, Component.translatable("gui.tamper.attr.hint_compact"),
                    l + 14, t + hintY, 0x707070, false);
        } else {
            g.drawString(this.font, Component.translatable("gui.tamper.attr.hint_1"),
                    l + 14, t + hintY, 0x707070, false);
            g.drawString(this.font, Component.translatable("gui.tamper.attr.hint_2"),
                    l + 14, t + hintY + 9, 0x707070, false);
        }
        for (int i = 0; i < NUM_FIELDS; i++) {
            int col = i % 2, row = i / 2;
            int lx = (col == 0) ? l + 14 : l + 164;
            g.drawString(this.font, Component.translatable(NUM_LABEL_KEYS[i]),
                    lx, t + numericStartY + row * rowGap + 4, 0xA0A0A0, false);
        }
        g.drawString(this.font, Component.translatable("gui.tamper.attr.enchantments"),
                l + 14, t + enchLabelY, 0x55FFFF, false);

        // 目标物品图标 + 悬停 tooltip
        ResourceLocation id = ResourceLocation.tryParse(itemIdBox.getValue().trim());
        if (id != null && ForgeRegistries.ITEMS.containsKey(id)) {
            Item item = ForgeRegistries.ITEMS.getValue(id);
            ItemStack icon = new ItemStack(item);
            g.renderItem(icon, l + 282, t + targetY);
            if (mouseX >= l + 282 && mouseX < l + 298
                    && mouseY >= t + targetY && mouseY < t + targetY + 16) {
                g.renderTooltip(this.font, icon, mouseX, mouseY);
            }
        }

        // 状态行：超宽自动截断，防止画出面板
        String statusText = this.status.getString();
        if (this.font.width(statusText) > GUI_W - 28) {
            statusText = this.font.plainSubstrByWidth(statusText, GUI_W - 40) + "...";
        }
        g.drawString(this.font, Component.literal(statusText), l + 14, t + statusY, 0xFFDD55, false);

        super.render(g, mouseX, mouseY, partialTick);

        itemIdCompleter.updateMousePos(mouseX, mouseY);
        itemIdCompleter.render(g, this.font);
        for (ItemIdCompleter c : enchCompleters) {
            c.updateMousePos(mouseX, mouseY);
            c.render(g, this.font);
        }
    }
}
