package com.jinweixuyang.tamper;

import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.event.ItemAttributeModifierEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.registries.ForgeRegistries;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 属性覆写的全部运行时应用逻辑。
 *
 * 数值语义（v2）：攻击伤害 / 攻击速度 / 攻击距离均为"最终显示值"（与原版 tooltip 一致，
 * 钻石剑 = 8 / 1.6 / 3）。注入时换算为修饰符：修饰符 = 最终值 - 属性默认值（伤害 1、攻速 4、距离 3）。
 *
 * 显示逻辑（与原版完全相同）：
 * - 攻击伤害/攻击速度覆写使用原版自带的 Item.BASE_ATTACK_DAMAGE_UUID /
 *   Item.BASE_ATTACK_SPEED_UUID 注入。原版 tooltip 的 flag 判定
 * （主手修饰符全部为基础 UUID → 深绿色等值显示并叠加玩家基础值）因此自然生效：
 *   钻石剑照旧显示"8 攻击伤害 / 1.6 攻击速度"，未修改的物品更是零干预。
 *   混有其他覆写属性时，原版按既有规则自动切换蓝/红 加/减 风格——与 /give
 *   命令附加修饰符的物品表现逐像素一致。
 * - 盔甲/韧性/击退抗性/攻击距离使用普通修饰符注入，同样交给原版渲染
 * （击退抗性原版自动 ×10 显示，与下界合金套一致）。
 * - 本类不再改写任何原版 tooltip 行，只在末尾"额外追加"原版不显示的覆写信息：
 *   ① 尚未并入 NBT 的覆写附魔（创造栏/JEI/箱子中的物品，仅显示，不改客户端 NBT）
 *   ② 最大耐久 ③ 最大堆叠。
 *
 * 附魔覆写（服务端每秒扫描）：
 * - 首次接管前快照物品原附魔（tamper:ench_orig）；
 * - 每次以快照为基准合并覆写（高等级优先，不降级）；
 * - 覆写移除/清空后自动还原原附魔并清除标记；NBT 变空时置 null，不影响堆叠。
 *
 * 通过 @Mod.EventBusSubscriber 自动注册到 FORGE 总线，无需改动 Tamper 主类。
 */
@Mod.EventBusSubscriber(modid = Tamper.MOD_ID)
public class TamperAttributeEvents {
    private static final Logger LOGGER = LoggerFactory.getLogger(TamperAttributeEvents.class);

    // 原版 Item.BASE_ATTACK_DAMAGE_UUID / BASE_ATTACK_SPEED_UUID 在 1.20.1 中为 protected，
    // 此处使用硬编码常量（原版固定值，跨版本不变）。
    private static final UUID BASE_ATTACK_DAMAGE_UUID =
            UUID.fromString("CB3F55D3-645C-4F38-A497-9C13A33DB5CF");
    private static final UUID BASE_ATTACK_SPEED_UUID =
            UUID.fromString("FA233E1C-4180-4865-B01B-BCCE9785ACA3");

    private static final String NBT_ENCH_MARKED = "tamper:ench_marked";
    private static final String NBT_ENCH_ORIG = "tamper:ench_orig";

    // ==================== 1. 属性修饰符覆写 ====================

    @SubscribeEvent
    public static void onItemAttributeModifiers(ItemAttributeModifierEvent event) {
        ItemStack stack = event.getItemStack();
        TamperAttributeData d = TamperAttributeRegistry.getInstance().get(stack);
        if (d == null) return;

        // 只在物品的"本职槽位"生效：盔甲 → 盔甲槽；其余 → 主手。
        // （武器放副手不再加攻击，与原版语义一致）
        EquipmentSlot expected = stack.getItem() instanceof ArmorItem armor
                ? armor.getEquipmentSlot() : EquipmentSlot.MAINHAND;
        if (event.getSlotType() != expected) return;

        ResourceLocation itemId = ForgeRegistries.ITEMS.getKey(stack.getItem());
        String ns = itemId == null ? "unknown" : itemId.toString();

        // 最终值 → 修饰符（减去属性默认值）。
        // 攻击伤害/攻速使用原版基础 UUID：原版 tooltip 据此走深绿等值分支并叠加玩家基础值，
        // 显示结果 = 最终值，与原版完全一致。
        if (d.attackDamage != null) {
            // 玩家实际基础攻击伤害为 1.0（LivingEntity 中设置）
            replace(event, Attributes.ATTACK_DAMAGE, BASE_ATTACK_DAMAGE_UUID,
                    d.attackDamage - 1.0);
        }
        if (d.attackSpeed != null) {
            replace(event, Attributes.ATTACK_SPEED, BASE_ATTACK_SPEED_UUID,
                    d.attackSpeed - Attributes.ATTACK_SPEED.getDefaultValue());
        }
        if (d.attackReach != null && ForgeMod.ENTITY_REACH.isPresent()) {
            // 原版物品不带距离修饰符，直接追加即可（无需 remove）
            add(event, ForgeMod.ENTITY_REACH.get(), namedUuid(ns, "attack_reach"),
                    d.attackReach - ForgeMod.ENTITY_REACH.get().getDefaultValue());
        }
        if (d.armor != null) {
            replace(event, Attributes.ARMOR, namedUuid(ns, "armor"), d.armor);
        }
        if (d.armorToughness != null) {
            replace(event, Attributes.ARMOR_TOUGHNESS, namedUuid(ns, "armor_toughness"),
                    d.armorToughness);
        }
        if (d.knockbackResistance != null) {
            replace(event, Attributes.KNOCKBACK_RESISTANCE, namedUuid(ns, "knockback_resistance"),
                    Math.min(1.0, Math.max(0.0, d.knockbackResistance)));
        }
    }

    /** 移除该属性全部原修饰符后写入覆写值 */
    private static void replace(ItemAttributeModifierEvent event, Attribute attr,
                                UUID uuid, double value) {
        event.removeAttribute(attr);
        add(event, attr, uuid, value);
    }

    private static void add(ItemAttributeModifierEvent event, Attribute attr,
                            UUID uuid, double value) {
        event.addModifier(attr, new AttributeModifier(uuid, "Tamper override",
                value, AttributeModifier.Operation.ADDITION));
    }

    private static UUID namedUuid(String itemNs, String key) {
        return UUID.nameUUIDFromBytes(("tamper_attr:" + itemNs + ":" + key)
                .getBytes(StandardCharsets.UTF_8));
    }

    // ==================== 2. tooltip：额外追加原版不显示的覆写信息 ====================

    /**
     * 属性行本身完全交给原版渲染（见类注释），这里只补充原版 tooltip 从不显示的内容：
     * - 覆写附魔中尚未并入物品 NBT 的条目（仅显示，不动客户端 NBT，避免不同步）；
     * - 最大耐久、最大堆叠覆写值（灰色信息行）。
     */
    @SubscribeEvent
    public static void onTooltip(ItemTooltipEvent event) {
        ItemStack stack = event.getItemStack();
        TamperAttributeData d = TamperAttributeRegistry.getInstance().get(stack);
        if (d == null) return;

        var tooltip = event.getToolTip();

        // 修复攻击伤害显示：将 "+X 攻击伤害" 改为 "X 攻击伤害"（等值形式，与攻击速度一致）
        // 同时确保顺序（攻击伤害在攻击速度之前）和缩进（保留前导空格）与原版一致
        if (d.attackDamage != null) {
            int attackDamageIndex = -1;
            for (int i = 0; i < tooltip.size(); i++) {
                if (isAttackDamageLine(tooltip.get(i))) {
                    attackDamageIndex = i;
                    break;
                }
            }
            if (attackDamageIndex >= 0) {
                tooltip.remove(attackDamageIndex);
                // 在 "在主手时：" / "When in Main Hand:" 之后插入，确保攻击伤害在攻击速度之前
                int insertIndex = attackDamageIndex;
                for (int i = 0; i < tooltip.size(); i++) {
                    String s = tooltip.get(i).getString().toLowerCase();
                    if (s.contains("在主手时") || s.contains("when in main hand") || s.contains("main hand:")) {
                        insertIndex = i + 1;
                        break;
                    }
                }
                // 前导空格 " " 保持与原版属性行一致的缩进
                tooltip.add(insertIndex, Component.literal(" " + formatDouble(d.attackDamage) + " ")
                        .append(Component.translatable(Attributes.ATTACK_DAMAGE.getDescriptionId()))
                        .withStyle(ChatFormatting.DARK_GREEN));
            }
        }

        if (!d.enchantments.isEmpty()) {
            Map<Enchantment, Integer> current = EnchantmentHelper.getEnchantments(stack);
            for (var e : d.enchantments.entrySet()) {
                Enchantment ench = ForgeRegistries.ENCHANTMENTS.getValue(
                        ResourceLocation.tryParse(e.getKey()));
                if (ench == null) continue;
                // 已并入 NBT 的由原版自己渲染，避免重复行
                if (current.containsKey(ench)) continue;
                int lvl = Math.min(255, Math.max(1, e.getValue()));
                // Enchantment#getFullname 即原版附魔行格式（灰色，诅咒红色）
                tooltip.add(ench.getFullname(lvl));
            }
        }

        if (d.maxDurability != null) {
            tooltip.add(Component.translatable("tooltip.tamper.attr.max_durability",
                    d.maxDurability).withStyle(ChatFormatting.GRAY));
        }
        if (d.maxStackSize != null) {
            tooltip.add(Component.translatable("tooltip.tamper.attr.max_stack",
                    d.maxStackSize).withStyle(ChatFormatting.GRAY));
        }
    }

    // ==================== 3. 附魔覆写（服务端，快照 + 合并 + 可还原） ====================

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Player player = event.player;
        if (player.level().isClientSide()) return;
        if (player.tickCount % 20 != 0) return; // 每秒扫描一次

        var inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty()) continue;
            TamperAttributeData d = TamperAttributeRegistry.getInstance().get(stack);
            boolean marked = stack.hasTag() && stack.getTag().contains(NBT_ENCH_MARKED);
            // 无覆写且无历史标记 → 跳过；有标记但覆写已消失 → 走还原
            if ((d == null || d.enchantments.isEmpty()) && !marked) continue;
            syncEnchantOverrides(stack, d);
        }
    }

    /**
     * 使物品实际附魔 = 原附魔快照 ∪ 当前覆写（高等级优先，不降级）。
     * 覆写消失（或清空）时还原快照并清除标记；NBT 整体变空时置 null 保持可堆叠性。
     */
    private static void syncEnchantOverrides(ItemStack stack, TamperAttributeData d) {
        CompoundTag tag = stack.getOrCreateTag();
        boolean marked = tag.contains(NBT_ENCH_MARKED);
        Map<Enchantment, Integer> current = EnchantmentHelper.getEnchantments(stack);
        Map<Enchantment, Integer> desired = new LinkedHashMap<>();

        if (!marked) {
            // 首次接管：快照覆写前的原附魔，供日后还原
            tag.putByte(NBT_ENCH_MARKED, (byte) 1);
            if (!current.isEmpty()) {
                ListTag orig = new ListTag();
                for (var e : current.entrySet()) {
                    ResourceLocation id = ForgeRegistries.ENCHANTMENTS.getKey(e.getKey());
                    if (id == null) continue;
                    CompoundTag c = new CompoundTag();
                    c.putString("id", id.toString());
                    c.putInt("lvl", e.getValue());
                    orig.add(c);
                }
                if (!orig.isEmpty()) tag.put(NBT_ENCH_ORIG, orig);
            }
            desired.putAll(current);
        } else {
            // 以快照为基准重建，保证被移除的覆写附魔能还原
            ListTag orig = tag.getList(NBT_ENCH_ORIG, Tag.TAG_COMPOUND);
            for (int i = 0; i < orig.size(); i++) {
                CompoundTag c = orig.getCompound(i);
                Enchantment ench = ForgeRegistries.ENCHANTMENTS.getValue(
                        ResourceLocation.tryParse(c.getString("id")));
                if (ench != null) desired.put(ench, c.getInt("lvl"));
            }
        }

        if (d != null) {
            for (var e : d.enchantments.entrySet()) {
                Enchantment ench = ForgeRegistries.ENCHANTMENTS.getValue(
                        ResourceLocation.tryParse(e.getKey()));
                if (ench == null) continue;
                int lvl = Math.min(255, Math.max(1, e.getValue()));
                Integer cur = desired.get(ench);
                if (cur == null || cur < lvl) desired.put(ench, lvl);
            }
        }

        boolean noLongerOverridden = (d == null || d.enchantments.isEmpty());
        if (noLongerOverridden) {
            tag.remove(NBT_ENCH_MARKED);
            tag.remove(NBT_ENCH_ORIG);
        }

        if (desired.isEmpty()) {
            tag.remove("ench");
        } else if (!desired.equals(current)) {
            EnchantmentHelper.setEnchantments(desired, stack);
        }

        // 标记与附魔都清掉后若 NBT 已空，置 null（否则该物品无法与全新物品堆叠）
        if (tag.isEmpty()) stack.setTag(null);
    }

    // ==================== 4. 启动重放静态覆写 ====================

    @SubscribeEvent
    public static void onServerStarting(ServerStartingEvent event) {
        TamperAttributeRegistry.getInstance().applyStaticOverrides();
    }

    // ==================== 5. 登录同步 ====================

    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        TamperNetwork.CHANNEL.sendTo(
                new TamperNetwork.SyncAttributesPacket(TamperAttributeRegistry.getInstance().getAll()),
                player.connection.connection, NetworkDirection.PLAY_TO_CLIENT);
        LOGGER.debug("[Tamper] 已向 {} 同步 {} 条属性覆写",
                player.getGameProfile().getName(), TamperAttributeRegistry.getInstance().getAll().size());
    }

    // ===== Tooltip 辅助方法 =====

    /** 判断 tooltip 行是否为攻击伤害行（跨语言兼容） */
    private static boolean isAttackDamageLine(Component line) {
        String s = line.getString().toLowerCase();
        return (s.contains("攻击伤害") || s.contains("attack damage")) && s.contains("+");
    }

    /** 数值格式化：整数不带小数点，浮点数保留必要精度 */
    private static String formatDouble(double v) {
        double r = Math.round(v * 10000.0) / 10000.0;
        return r == Math.floor(r) ? String.valueOf((long) r) : String.valueOf(r);
    }
}
