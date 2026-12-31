package com.jinweixuyang.tamper;

/**
 * Tamper 核心逻辑自测类（1.0.0 发布前基础覆盖）。
 *
 * 不依赖任何外部测试框架（JUnit 4/5），纯 Java 内置断言。
 * 运行方式：在任意主类中调用 TamperUnitTests.runAll()，
 * 或作为独立程序运行（java com.jinweixuyang.tamper.TamperUnitTests）。
 *
 * 本类仅覆盖不依赖 Minecraft 运行时的纯工具逻辑。
 */
public class TamperUnitTests {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        runAll();
    }

    public static void runAll() {
        passed = 0;
        failed = 0;
        System.out.println("=== Tamper Unit Tests ===");

        testPinyinFirstLetters();
        testPinyinFullPinyin();
        testPinyinPhraseOverride();
        testPinyinEmptyAndNonChinese();
        testPinyinDictionaryPatch();
        testIsChinese();

        testRenderModeByName();
        testRenderModeFromLegacy();
        testRenderModeSerializedName();

        testChangeTypeOrdinalOrder();

        testFormatDuration();

        testPermissionLevelFallback();

        System.out.println("=========================");
        System.out.println("Results: " + passed + " passed, " + failed + " failed");
        if (failed > 0) {
            throw new AssertionError(failed + " test(s) failed");
        }
    }

    // ==================== PinyinHelper ====================

    private static void testPinyinFirstLetters() {
        assertEq("zsj", PinyinHelper.getFirstLetters("钻石剑"), "Pinyin first letters: 钻石剑");
        assertEq("hyd", PinyinHelper.getFirstLetters("火焰弹"), "Pinyin first letters: 火焰弹");
        assertEq("yycp", PinyinHelper.getFirstLetters("音乐唱片"), "Pinyin first letters: 音乐唱片");
        assertEq("kl", PinyinHelper.getFirstLetters("快乐"), "Pinyin first letters: 快乐");
    }

    private static void testPinyinFullPinyin() {
        assertEq("zuanshijian", PinyinHelper.getFullPinyin("钻石剑"), "Pinyin full: 钻石剑");
        assertEq("huoyandan", PinyinHelper.getFullPinyin("火焰弹"), "Pinyin full: 火焰弹");
        assertEq("yinyuechangpian", PinyinHelper.getFullPinyin("音乐唱片"), "Pinyin full: 音乐唱片");
    }

    private static void testPinyinPhraseOverride() {
        // 多音字短语级覆写：音乐 -> yinyue (非 le)
        assertTrue(PinyinHelper.getFullPinyin("音乐唱片").startsWith("yinyue"),
                "Phrase override: 音乐 -> yinyue");
        assertTrue(PinyinHelper.getFirstLetters("音乐唱片").startsWith("yy"),
                "Phrase override first letters: 音乐 -> yy");
    }

    private static void testPinyinEmptyAndNonChinese() {
        assertEq("", PinyinHelper.getFirstLetters(""), "Empty string");
        assertEq("abc123", PinyinHelper.getFirstLetters("ABC123"), "Non-Chinese");
    }

    private static void testPinyinDictionaryPatch() {
        // 2026-12 补丁：整合包 zh_cn 语言文件里出现但原字典缺失的汉字
        assertEq("youding", PinyinHelper.getFullPinyin("铀锭"), "Patched pinyin: 铀锭");
        assertEq("yd", PinyinHelper.getFirstLetters("铀锭"), "Patched initials: 铀锭");
        assertEq("taiding", PinyinHelper.getFullPinyin("钛锭"), "Patched pinyin: 钛锭");
        assertEq("wugang", PinyinHelper.getFullPinyin("钨钢"), "Patched pinyin: 钨钢");
        assertEq("lv", PinyinHelper.getFullPinyin("氯"), "Patched pinyin: 氯 (u-umlaut -> v)");
        assertEq("lvding", PinyinHelper.getFullPinyin("铝锭"), "Patched pinyin: 铝锭 (lv)");
        assertEq("kangxingtisheng", PinyinHelper.getFullPinyin("抗性提升"), "Patched typo fix: 抗 -> kang");
        assertEq("nei", PinyinHelper.getFullPinyin("内"), "Patched typo fix: 内 -> nei");
        assertEq("jin", PinyinHelper.getFullPinyin("尽"), "Patched typo fix: 尽 -> jin");
    }

    private static void testIsChinese() {
        assertTrue(PinyinHelper.isChinese('中'), "isChinese: 中");
        assertTrue(PinyinHelper.isChinese('国'), "isChinese: 国");
        assertFalse(PinyinHelper.isChinese('A'), "isChinese: A");
        assertFalse(PinyinHelper.isChinese('1'), "isChinese: 1");
    }

    // ==================== RenderMode ====================

    private static void testRenderModeByName() {
        assertEq(RenderMode.SOLID, RenderMode.byName("solid"), "RenderMode.byName solid");
        assertEq(RenderMode.CUTOUT, RenderMode.byName("cutout"), "RenderMode.byName cutout");
        assertEq(RenderMode.TRANSLUCENT, RenderMode.byName("translucent"), "RenderMode.byName translucent");
        assertEq(RenderMode.SOLID, RenderMode.byName("unknown"), "RenderMode.byName unknown fallback");
    }

    private static void testRenderModeFromLegacy() {
        assertEq(RenderMode.SOLID, RenderMode.fromLegacy(null), "RenderMode.fromLegacy null");
        assertEq(RenderMode.CUTOUT, RenderMode.fromLegacy("cutout"), "RenderMode.fromLegacy cutout");
        assertEq(RenderMode.TRANSLUCENT, RenderMode.fromLegacy("translucent"), "RenderMode.fromLegacy translucent");
        assertEq(RenderMode.SOLID, RenderMode.fromLegacy("anything"), "RenderMode.fromLegacy fallback");
    }

    private static void testRenderModeSerializedName() {
        assertEq("solid", RenderMode.SOLID.getSerializedName(), "SerializedName solid");
        assertEq("cutout", RenderMode.CUTOUT.getSerializedName(), "SerializedName cutout");
        assertEq("translucent", RenderMode.TRANSLUCENT.getSerializedName(), "SerializedName translucent");
    }

    // ==================== TamperChangeType ====================

    private static void testChangeTypeOrdinalOrder() {
        assertTrue(TamperChangeType.RECIPE_ONLY.ordinal() < TamperChangeType.MODEL.ordinal(),
                "Ordinal: RECIPE_ONLY < MODEL");
        assertTrue(TamperChangeType.TEXTURE_ONLY.ordinal() < TamperChangeType.MODEL.ordinal(),
                "Ordinal: TEXTURE_ONLY < MODEL");
        assertTrue(TamperChangeType.MODEL.ordinal() < TamperChangeType.FULL.ordinal(),
                "Ordinal: MODEL < FULL");
    }

    // ==================== TamperReloadScheduler time format ====================

    private static void testFormatDuration() {
        assertEq("0.0s", TamperReloadScheduler.formatDuration(0), "Format 0ms");
        assertEq("5.0s", TamperReloadScheduler.formatDuration(5000), "Format 5s");
        assertEq("1:05.0", TamperReloadScheduler.formatDuration(65000), "Format 65s");
        assertEq("1h00m", TamperReloadScheduler.formatDuration(3600000), "Format 1h");
    }

    // ==================== TamperConfig permission ====================

    private static void testPermissionLevelFallback() {
        // 配置未加载时（本测试无 FML 引导）必须回退默认 2，保持与历史行为一致
        assertEq(2, TamperConfig.requiredPermissionLevel(),
                "Permission level fallback before config load");
    }

    // ==================== Assertion helpers ====================

    private static void assertEq(Object expected, Object actual, String msg) {
        if (expected == null ? actual == null : expected.equals(actual)) {
            passed++;
        } else {
            failed++;
            System.err.println("[FAIL] " + msg + " | expected: " + expected + ", actual: " + actual);
        }
    }

    private static void assertTrue(boolean condition, String msg) {
        if (condition) {
            passed++;
        } else {
            failed++;
            System.err.println("[FAIL] " + msg + " | expected true, got false");
        }
    }

    private static void assertFalse(boolean condition, String msg) {
        if (!condition) {
            passed++;
        } else {
            failed++;
            System.err.println("[FAIL] " + msg + " | expected false, got true");
        }
    }
}
