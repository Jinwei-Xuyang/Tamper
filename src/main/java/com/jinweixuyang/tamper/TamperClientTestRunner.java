package com.jinweixuyang.tamper;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LoadingOverlay;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Tamper 客户端 GUI 自动化测试执行器。
 *
 * 不注册任何事件，由 TamperCommandHandler 调用。
 */
public class TamperClientTestRunner {
    private static final Logger LOGGER = LoggerFactory.getLogger(TamperClientTestRunner.class);
    private static final List<String> RESULTS = new ArrayList<>();

    public enum TestMode { FULL, CREATE, OVERWRITE, RECYCLE }

    public static void runSuite(net.minecraft.commands.CommandSourceStack source, TestMode mode) {
        RESULTS.clear();
        Minecraft mc = Minecraft.getInstance();
        source.sendSuccess(() -> Component.literal("§b[Tamper Test] §f启动测试套件: §e" + mode), false);

        Thread tester = new Thread(() -> {
            try {
                if (mode == TestMode.FULL || mode == TestMode.CREATE) {
                    testCreateItem(source);
                    testCreateBlock(source);
                }
                if (mode == TestMode.FULL || mode == TestMode.OVERWRITE) {
                    testOverwriteTexture(source);
                }
                if (mode == TestMode.FULL || mode == TestMode.RECYCLE) {
                    testRecycle(source);
                }
                cleanupTestData(source);
                mc.execute(() -> reportResults(source));
            } catch (Exception e) {
                LOGGER.error("[Tamper Test] 测试线程异常", e);
                mc.execute(() -> source.sendSuccess(() ->
                        Component.literal("§c[Tamper Test] 异常中断: " + e.getMessage()), false));
            }
        }, "Tamper-GUI-Test");
        tester.setDaemon(true);
        tester.start();
    }

    // ==================== 测试用例 ====================

    private static void testCreateItem(net.minecraft.commands.CommandSourceStack source) {
        String testName = "CreateItem";
        Minecraft mc = Minecraft.getInstance();
        try {
            mc.execute(() -> mc.setScreen(new TamperCodeScreen("minecraft:diamond")));
            sleep(300);

            TamperCodeScreen screen = castScreen(mc.screen, TamperCodeScreen.class);
            if (screen == null) { fail(testName, "Screen open failed"); return; }

            setField(screen, "nameInput", "TestItem_Auto");
            int[][] pixels = getField(screen, "pixels");
            if (pixels != null) pixels[8][8] = 0xFFFF0000;

            mc.execute(() -> invokePrivate(screen, "createFromCanvas", false));
            sleep(200);

            if (!waitForLoadingScreen(15000)) {
                fail(testName, "LoadingScreen timeout"); return;
            }

            boolean found = false;
            for (int i = 64; i < TamperGeneratedPool.POOL_SIZE; i++) {
                if (TamperGeneratedPool.isActivated(i)) {
                    var info = TamperGeneratedPool.getActivatedInfo(i);
                    if (info != null && "TestItem_Auto".equals(info.displayName)) {
                        found = true; break;
                    }
                }
            }
            if (!found) { fail(testName, "Item not found in activated pool"); return; }

            pass(testName);
        } catch (Exception e) {
            fail(testName, e.getMessage());
        }
    }

    private static void testCreateBlock(net.minecraft.commands.CommandSourceStack source) {
        String testName = "CreateBlock";
        Minecraft mc = Minecraft.getInstance();
        try {
            mc.execute(() -> mc.setScreen(new TamperCodeScreen("minecraft:stone")));
            sleep(300);

            TamperCodeScreen screen = castScreen(mc.screen, TamperCodeScreen.class);
            if (screen == null) { fail(testName, "Screen open failed"); return; }

            setField(screen, "nameInput", "TestBlock_Auto");
            int[][] pixels = getField(screen, "pixels");
            if (pixels != null) pixels[8][8] = 0xFF00FF00;

            mc.execute(() -> invokePrivate(screen, "createFromCanvas", true));
            sleep(200);

            if (!waitForLoadingScreen(15000)) {
                fail(testName, "LoadingScreen timeout"); return;
            }

            boolean found = false;
            for (int i = 0; i < TamperGeneratedPool.BLOCK_POOL_SIZE; i++) {
                if (TamperGeneratedPool.isActivated(i)) {
                    var info = TamperGeneratedPool.getActivatedInfo(i);
                    if (info != null && "TestBlock_Auto".equals(info.displayName)) {
                        found = true; break;
                    }
                }
            }
            if (!found) { fail(testName, "Block not found in activated pool"); return; }

            pass(testName);
        } catch (Exception e) {
            fail(testName, e.getMessage());
        }
    }

    private static void testOverwriteTexture(net.minecraft.commands.CommandSourceStack source) {
        String testName = "OverwriteTexture";
        Minecraft mc = Minecraft.getInstance();
        try {
            mc.execute(() -> mc.setScreen(new TamperCodeScreen("minecraft:diamond")));
            sleep(300);

            TamperCodeScreen screen = castScreen(mc.screen, TamperCodeScreen.class);
            if (screen == null) { fail(testName, "Screen open failed"); return; }

            mc.execute(() -> invokePrivate(screen, "detectFaces"));
            sleep(500);

            int[][] pixels = getField(screen, "pixels");
            if (pixels != null) pixels[8][8] = 0xFF0000FF;

            mc.execute(() -> invokePrivate(screen, "saveTexture"));
            sleep(200);

            if (!waitForLoadingScreen(15000)) {
                fail(testName, "LoadingScreen timeout"); return;
            }

            var packMgr = TamperPackManager.getInstance();
            var file = packMgr.getPackDir()
                    .resolve("assets/minecraft/textures/item/diamond.png");
            if (!Files.exists(file)) {
                fail(testName, "Overwrite texture file not found"); return;
            }

            pass(testName);
        } catch (Exception e) {
            fail(testName, e.getMessage());
        }
    }

    private static void testRecycle(net.minecraft.commands.CommandSourceStack source) {
        String testName = "RecycleItem";
        Minecraft mc = Minecraft.getInstance();
        try {
            int targetIndex = -1;
            for (int i = 64; i < TamperGeneratedPool.POOL_SIZE; i++) {
                if (TamperGeneratedPool.isActivated(i)) {
                    var info = TamperGeneratedPool.getActivatedInfo(i);
                    if (info != null && info.displayName.contains("TestItem_Auto")) {
                        targetIndex = i; break;
                    }
                }
            }

            if (targetIndex < 0) {
                testCreateItem(source);
                for (int i = 64; i < TamperGeneratedPool.POOL_SIZE; i++) {
                    if (TamperGeneratedPool.isActivated(i)) {
                        var info = TamperGeneratedPool.getActivatedInfo(i);
                        if (info != null && info.displayName.contains("TestItem_Auto")) {
                            targetIndex = i; break;
                        }
                    }
                }
            }

            if (targetIndex < 0) { fail(testName, "No test item to recycle"); return; }

            mc.execute(() -> mc.setScreen(new TamperCodeScreen("minecraft:diamond")));
            sleep(300);

            TamperCodeScreen screen = castScreen(mc.screen, TamperCodeScreen.class);
            if (screen == null) { fail(testName, "Screen open failed"); return; }

            String recycleId = "tamper:gen_item_" + targetIndex;
            setField(screen, "itemIdInput", recycleId);

            mc.execute(() -> invokePrivate(screen, "destroyGenerated"));
            sleep(200);

            if (!waitForLoadingScreen(15000)) {
                fail(testName, "LoadingScreen timeout"); return;
            }

            if (TamperGeneratedPool.isActivated(targetIndex)) {
                fail(testName, "Pool slot still activated after recycle"); return;
            }

            pass(testName);
        } catch (Exception e) {
            fail(testName, e.getMessage());
        }
    }

    private static void cleanupTestData(net.minecraft.commands.CommandSourceStack source) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            var activated = new java.util.ArrayList<>(TamperGeneratedPool.getAllActivated().entrySet());
            for (var entry : activated) {
                String name = entry.getValue().displayName;
                if (name != null && name.contains("_Auto")) {
                    TamperGeneratedPool.deactivate(entry.getKey());
                }
            }
            if (mc.screen != null) mc.setScreen(null);
        });
        sleep(500);
    }

    // ==================== 辅助工具 ====================

    private static void pass(String testName) {
        RESULTS.add("§aPASS§f: " + testName);
        LOGGER.info("[Tamper Test] PASS: {}", testName);
    }

    private static void fail(String testName, String reason) {
        RESULTS.add("§cFAIL§f: " + testName + " §7(" + reason + ")");
        LOGGER.error("[Tamper Test] FAIL: {} - {}", testName, reason);
    }

    private static void reportResults(net.minecraft.commands.CommandSourceStack source) {
        int passed = 0, failed = 0;
        for (String r : RESULTS) {
            if (r.contains("PASS")) passed++; else failed++;
            source.sendSuccess(() -> Component.literal("  " + r), false);
        }
        int total = passed + failed;
        Component summary = Component.literal(
                String.format("§b[Tamper Test] §f结果: §a%d§f passed, §c%d§f failed, §f%d§f total",
                        passed, failed, total)
        );
        source.sendSuccess(() -> summary, false);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Screen> T castScreen(Screen screen, Class<T> clazz) {
        if (screen == null || !clazz.isInstance(screen)) {
            LOGGER.error("[Tamper Test] Screen cast failed: expected {}, got {}",
                    clazz.getSimpleName(), screen != null ? screen.getClass().getSimpleName() : "null");
            return null;
        }
        return (T) screen;
    }

    @SuppressWarnings("unchecked")
    private static <T> T getField(Object obj, String fieldName) {
        try {
            Field f = obj.getClass().getDeclaredField(fieldName);
            f.setAccessible(true);
            return (T) f.get(obj);
        } catch (Exception e) {
            LOGGER.error("[Tamper Test] getField failed: {}.{}", obj.getClass().getSimpleName(), fieldName);
            return null;
        }
    }

    private static void setField(Object obj, String fieldName, Object value) {
        try {
            Field f = obj.getClass().getDeclaredField(fieldName);
            f.setAccessible(true);
            Object fieldObj = f.get(obj);
            if (fieldObj instanceof net.minecraft.client.gui.components.EditBox editBox) {
                editBox.setValue(value.toString());
            } else {
                f.set(obj, value);
            }
        } catch (Exception e) {
            LOGGER.error("[Tamper Test] setField failed: {}.{} = {}", obj.getClass().getSimpleName(), fieldName, value);
        }
    }

    private static void invokePrivate(Object obj, String methodName, Object... args) {
        try {
            Class<?>[] paramTypes = new Class[args.length];
            for (int i = 0; i < args.length; i++) {
                paramTypes[i] = args[i].getClass();
                if (paramTypes[i] == Boolean.class) paramTypes[i] = boolean.class;
            }
            Method m = obj.getClass().getDeclaredMethod(methodName, paramTypes);
            m.setAccessible(true);
            m.invoke(obj, args);
        } catch (Exception e) {
            LOGGER.error("[Tamper Test] invokePrivate failed: {}.{}", obj.getClass().getSimpleName(), methodName, e);
        }
    }

    private static boolean isLoadingOverlayActive(Minecraft mc) {
        try {
            Field overlayField = Minecraft.class.getDeclaredField("overlay");
            overlayField.setAccessible(true);
            Object overlay = overlayField.get(mc);
            return overlay instanceof LoadingOverlay;
        } catch (Exception e) {
            LOGGER.debug("[Tamper Test] 反射检查 overlay 失败: {}", e.getMessage());
            return false;
        }
    }

    private static boolean waitForLoadingScreen(int timeoutMs) {
        long start = System.currentTimeMillis();
        while (System.currentTimeMillis() - start < timeoutMs) {
            Minecraft mc = Minecraft.getInstance();

            if (mc.screen instanceof TamperLoadingScreen) {
                while (System.currentTimeMillis() - start < timeoutMs) {
                    if (!(Minecraft.getInstance().screen instanceof TamperLoadingScreen)) {
                        sleep(200);
                        return true;
                    }
                    sleep(100);
                }
                return false;
            }

            if (isLoadingOverlayActive(mc)) {
                while (System.currentTimeMillis() - start < timeoutMs) {
                    if (!isLoadingOverlayActive(Minecraft.getInstance())) {
                        sleep(200);
                        return true;
                    }
                    sleep(100);
                }
                return false;
            }

            sleep(100);
        }
        return false;
    }

    private static void sleep(int ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}