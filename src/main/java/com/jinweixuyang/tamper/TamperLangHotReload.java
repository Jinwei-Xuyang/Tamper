package com.jinweixuyang.tamper;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.LanguageManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Reader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

public class TamperLangHotReload {
    private static final Logger LOGGER = LoggerFactory.getLogger(TamperLangHotReload.class);

    /**
     * 热更新 Tamper 语言文件，无需触发全量资源重载。
     * 反射注入到当前 ClientLanguage 的 storage Map 中。
     */
    public static void reloadTamperLang() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;

        LanguageManager langMgr = mc.getLanguageManager();
        if (langMgr == null) return;

        // Forge 1.20.1: getSelected() 直接返回 String 语言代码
        String currentCode = langMgr.getSelected();
        if (currentCode == null || currentCode.isEmpty()) {
            currentCode = "zh_cn";
        }

        Path langFile = TamperPackManager.getInstance().getPackDir()
                .resolve("assets/tamper/lang/" + currentCode + ".json");

        if (!Files.exists(langFile)) {
            LOGGER.debug("[Tamper] 语言文件不存在，跳过热更新: {}", langFile);
            return;
        }

        try {
            JsonObject json;
            try (Reader r = Files.newBufferedReader(langFile, StandardCharsets.UTF_8)) {
                json = JsonParser.parseReader(r).getAsJsonObject();
            }

            // 获取当前语言实例（ClientLanguage 继承 Language）
            Object selected = langMgr.getLanguage(currentCode);
            if (selected == null) {
                LOGGER.warn("[Tamper] 未找到当前语言实例，热更新失败");
                return;
            }

            Field storageField = findStorageField(selected.getClass());
            if (storageField == null) {
                LOGGER.warn("[Tamper] 未找到 Language storage 字段，语言热更新失败");
                return;
            }

            storageField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<String, String> storage = (Map<String, String>) storageField.get(selected);

            int count = 0;
            for (Map.Entry<String, JsonElement> entry : json.entrySet()) {
                if (entry.getValue().isJsonPrimitive()) {
                    storage.put(entry.getKey(), entry.getValue().getAsString());
                    count++;
                }
            }

            LOGGER.info("[Tamper] 语言热更新完成: {} 条 ({}), 无需重载", count, currentCode);
        } catch (Exception e) {
            LOGGER.error("[Tamper] 语言热更新失败", e);
        }
    }

    private static Field findStorageField(Class<?> clazz) {
        Class<?> current = clazz;
        while (current != null && current != Object.class) {
            for (Field f : current.getDeclaredFields()) {
                if (f.getType() == Map.class) {
                    String generic = f.getGenericType().getTypeName();
                    if (generic.contains("String") && generic.contains("java.util.Map")) {
                        return f;
                    }
                }
            }
            current = current.getSuperclass();
        }
        return null;
    }
}