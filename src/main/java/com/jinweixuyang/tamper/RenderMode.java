package com.jinweixuyang.tamper;

import net.minecraft.util.StringRepresentable;

public enum RenderMode implements StringRepresentable {
    SOLID("solid"),
    CUTOUT("cutout"),
    TRANSLUCENT("translucent");

    private final String name;

    RenderMode(String name) { this.name = name; }

    @Override
    public String getSerializedName() { return name; }

    public static RenderMode byName(String name) {
        for (RenderMode m : values()) {
            if (m.name.equals(name)) return m;
        }
        return SOLID;
    }

    public static RenderMode fromLegacy(String legacy) {
        if (legacy == null) return SOLID;
        return switch (legacy) {
            case "cutout" -> CUTOUT;
            case "translucent" -> TRANSLUCENT;
            default -> SOLID;
        };
    }
}
