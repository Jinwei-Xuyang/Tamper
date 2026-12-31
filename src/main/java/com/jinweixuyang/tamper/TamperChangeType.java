package com.jinweixuyang.tamper;

public enum TamperChangeType {
    NONE,           // 无变更
    RECIPE_ONLY,    // 仅配方变更：已实时注入 RecipeManager，无需重载
    LANG_ONLY,      // 仅语言变更：可热更新，无需重载
    TEXTURE_ONLY,   // 仅纹理变更：Atlas 直传即可，无需重载
    MODEL,          // 模型/BlockState/ItemModel 变更：必须重载
    FULL            // 未知或混合变更：保守触发全量重载
}