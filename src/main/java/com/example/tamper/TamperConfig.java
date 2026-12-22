package com.example.tamper;

import net.minecraftforge.common.ForgeConfigSpec;

public class TamperConfig {
    private static final ForgeConfigSpec.Builder BUILDER = new ForgeConfigSpec.Builder();
    public static final ForgeConfigSpec SPEC;

    public static final ForgeConfigSpec.ConfigValue<String> PACK_NAME;

    static {
        BUILDER.push("general");
        PACK_NAME = BUILDER.comment("Folder name in resourcepacks/ where Tamper saves textures")
                .define("pack_name", "TamperOverrides");
        BUILDER.pop();
        SPEC = BUILDER.build();
    }
}