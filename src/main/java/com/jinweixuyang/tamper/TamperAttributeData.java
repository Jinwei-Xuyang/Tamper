package com.jinweixuyang.tamper;

import net.minecraft.network.FriendlyByteBuf;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 单个物品的属性覆写数据。
 * 所有字段为 null 表示"不修改该属性"（留空语义）。
 *
 * 语义约定（v2：与原版 tooltip 显示值一致）：
 * - attackDamage / attackSpeed / attackReach：最终显示值。
 *   例：钻石剑填 8 显示"8 攻击伤害"；攻速填 1.6 显示"1.6 攻击速度"；
 *   距离填 3 = 原版默认（注入时由 TamperAttributeEvents 减去属性默认值 1 / 4 / 3
 *   换算为修饰符，攻击伤害/攻速使用原版基础 UUID 注入以保证原版显示风格）。
 * - armor / armorToughness / knockbackResistance：修饰符直接值（无基础值，
 *   击退抗性 0~1，原版 tooltip 自动 ×10 显示）。
 * - maxDurability：最大耐久（>0）
 * - maxStackSize：最大堆叠（1~64）
 * - enchantments：附魔ID -> 等级，合并进物品 NBT（已存在更高等级时不降级；
 *   覆写移除后由 TamperAttributeEvents 按快照自动还原）
 */
public class TamperAttributeData {

    public Double attackDamage;
    public Double attackSpeed;
    public Double attackReach;
    public Double armor;
    public Double armorToughness;
    public Double knockbackResistance;
    public Integer maxDurability;
    public Integer maxStackSize;
    public Map<String, Integer> enchantments = new LinkedHashMap<>();

    public boolean isEmpty() {
        return attackDamage == null && attackSpeed == null && attackReach == null
                && armor == null && armorToughness == null && knockbackResistance == null
                && maxDurability == null && maxStackSize == null
                && enchantments.isEmpty();
    }

    public TamperAttributeData copy() {
        TamperAttributeData d = new TamperAttributeData();
        d.attackDamage = this.attackDamage;
        d.attackSpeed = this.attackSpeed;
        d.attackReach = this.attackReach;
        d.armor = this.armor;
        d.armorToughness = this.armorToughness;
        d.knockbackResistance = this.knockbackResistance;
        d.maxDurability = this.maxDurability;
        d.maxStackSize = this.maxStackSize;
        d.enchantments = new LinkedHashMap<>(this.enchantments);
        return d;
    }

    // ==================== 网络序列化 ====================

    public static void write(FriendlyByteBuf buf, TamperAttributeData d) {
        writeNullableDouble(buf, d.attackDamage);
        writeNullableDouble(buf, d.attackSpeed);
        writeNullableDouble(buf, d.attackReach);
        writeNullableDouble(buf, d.armor);
        writeNullableDouble(buf, d.armorToughness);
        writeNullableDouble(buf, d.knockbackResistance);
        writeNullableInt(buf, d.maxDurability);
        writeNullableInt(buf, d.maxStackSize);
        buf.writeVarInt(d.enchantments.size());
        for (var e : d.enchantments.entrySet()) {
            buf.writeUtf(e.getKey());
            buf.writeVarInt(e.getValue());
        }
    }

    public static TamperAttributeData read(FriendlyByteBuf buf) {
        TamperAttributeData d = new TamperAttributeData();
        d.attackDamage = readNullableDouble(buf);
        d.attackSpeed = readNullableDouble(buf);
        d.attackReach = readNullableDouble(buf);
        d.armor = readNullableDouble(buf);
        d.armorToughness = readNullableDouble(buf);
        d.knockbackResistance = readNullableDouble(buf);
        d.maxDurability = readNullableInt(buf);
        d.maxStackSize = readNullableInt(buf);
        int size = buf.readVarInt();
        for (int i = 0; i < size; i++) {
            d.enchantments.put(buf.readUtf(), buf.readVarInt());
        }
        return d;
    }

    private static void writeNullableDouble(FriendlyByteBuf buf, Double v) {
        buf.writeBoolean(v != null);
        if (v != null) buf.writeDouble(v);
    }

    private static Double readNullableDouble(FriendlyByteBuf buf) {
        return buf.readBoolean() ? buf.readDouble() : null;
    }

    private static void writeNullableInt(FriendlyByteBuf buf, Integer v) {
        buf.writeBoolean(v != null);
        if (v != null) buf.writeInt(v);
    }

    private static Integer readNullableInt(FriendlyByteBuf buf) {
        return buf.readBoolean() ? buf.readInt() : null;
    }
}
