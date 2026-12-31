package com.jinweixuyang.tamper;

import net.minecraftforge.common.ForgeConfigSpec;

public class TamperConfig {
    private static final ForgeConfigSpec.Builder BUILDER = new ForgeConfigSpec.Builder();
    public static final ForgeConfigSpec SPEC;

    /** 服务端侧权限配置（COMMON：客户端与专用服都会加载同一份逻辑） */
    public static final ForgeConfigSpec COMMON_SPEC;

    /** 多人服务器执行篡改操作所需的最低 OP 等级；0 = 所有人可用 */
    public static final ForgeConfigSpec.IntValue PERMISSION_LEVEL;

    public static final ForgeConfigSpec.ConfigValue<String> PACK_NAME;

    static {
        BUILDER.push("general");
        PACK_NAME = BUILDER.comment("Folder name in resourcepacks/ where Tamper saves textures")
                .define("pack_name", "TamperOverrides");
        BUILDER.pop();
        SPEC = BUILDER.build();

        ForgeConfigSpec.Builder common = new ForgeConfigSpec.Builder();
        common.push("permission");
        PERMISSION_LEVEL = common.comment(
                "Minimum OP level required to perform Tamper actions on a multiplayer server.",
                "0 = allow everyone (not recommended), 1 = ops only when cheats off, 2 = default",
                "Single-player worlds are always allowed regardless of this value.")
                .defineInRange("required_op_level", 2, 0, 4);
        common.pop();
        COMMON_SPEC = common.build();
    }

    /** 便捷读取：配置未加载时回退默认 2（与历史行为一致） */
    public static int requiredPermissionLevel() {
        try {
            if (COMMON_SPEC.isLoaded()) {
                return PERMISSION_LEVEL.get();
            }
        } catch (Exception ignored) {
        }
        return 2;
    }
}