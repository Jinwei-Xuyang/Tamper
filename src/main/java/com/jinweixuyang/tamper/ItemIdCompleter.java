package com.jinweixuyang.tamper;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.registries.ForgeRegistries;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 物品 ID 输入框 Tab 补全辅助类（含候选列表下拉显示）。
 *
 * 设计要点：
 * 1. 静态缓存全部 Forge 注册表物品 ID（懒加载，首次使用时构建）。
 * 2. 前缀匹配：含 ":" 时按完整 ID 匹配；不含 ":" 时按 path 部分匹配，
 *    补全结果自动带命名空间。
 * 3. Tab 键行为：
 *    - 首次按下 → 弹出候选列表并选中第一项；
 *    - 连续按下 → 循环切换选中项；
 *    - 按 Enter 或鼠标点击 → 确认补全；
 *    - 按 Esc 或失去焦点 → 关闭列表。
 * 4. 候选列表渲染：在输入框下方绘制半透明背景 + 文字，支持鼠标点选。
 * 5. 列表高度自适应，最多显示 8 条，超出时内部滚动（通过 selectedIndex 保持可见）。
 */
/**
 * 通用 ID 输入框 Tab 补全辅助类（支持物品、附魔、药水效果等任意注册表）。
 *
 * 通过构造函数传入数据源 Supplier，可复用于任意 Forge 注册表。
 * 默认构造函数使用 ForgeRegistries.ITEMS，保持向后兼容。
 */
public class ItemIdCompleter {

    private List<String> cachedIds = null;
    private final Supplier<Collection<ResourceLocation>> keySupplier;
    private static final int MAX_VISIBLE = 8;
    private static final int ROW_HEIGHT = 12;
    private static final int LIST_BG = 0xF0000000;        // 更高不透明度背景（94%），避免与游戏背景重叠
    private static final int LIST_BORDER = 0xFF888888;    // 更亮的边框，增强边界感
    private static final int INPUT_SHADOW = 0xE0000000;     // 输入框下方阴影遮罩
    private static final int ROW_HOVER_BG = 0xFF336699;
    private static final int ROW_SELECTED_BG = 0xFF225588;
    private static final int TEXT_COLOR = 0xFFE0E0E0;
    private static final int TEXT_DIM = 0xFF999999;

    private final List<String> currentMatches = new ArrayList<>();
    private int selectedIndex = -1;   // -1 = 无选中
    private boolean visible = false;
    private String lastQuery = "";
    private EditBox attachedBox = null;

    // ===== 中文/拼音首字母匹配支持 =====
    /** ID -> 本地化显示名（用于中文全名匹配） */
    private Function<String, String> displayNameProvider = null;
    /** 显示名 -> 拼音首字母（用于拼音首字母匹配） */
    private Function<String, String> pinyinAbbreviationProvider = null;
    /** 确认补全后的回调（如自动触发扫描） */
    private Runnable onConfirm = null;

    /** 默认构造函数：使用 Forge 物品注册表 */
    public ItemIdCompleter() {
        this(() -> ForgeRegistries.ITEMS.getKeys());
    }

    /** 通用构造函数：传入任意注册表的键集合 Supplier */
    public ItemIdCompleter(Supplier<Collection<ResourceLocation>> keySupplier) {
        this.keySupplier = keySupplier;
    }

    /** 懒加载缓存（首次调用时构建，微秒级） */
    private void ensureCache() {
        if (cachedIds != null) return;
        cachedIds = keySupplier.get().stream()
                .map(ResourceLocation::toString)
                .sorted()
                .collect(Collectors.toList());
    }

    /** 将补全器绑定到指定 EditBox */
    public void attach(EditBox box) {
        this.attachedBox = box;
        this.visible = false;
        this.selectedIndex = -1;
        this.currentMatches.clear();
    }

    /** 设置显示名提供者（中文全名匹配） */
    public void setDisplayNameProvider(Function<String, String> provider) {
        this.displayNameProvider = provider;
    }

    /** 设置拼音首字母提供者（拼音缩写匹配） */
    public void setPinyinAbbreviationProvider(Function<String, String> provider) {
        this.pinyinAbbreviationProvider = provider;
    }

    /** 设置确认补全后的回调（如自动触发 detectFaces） */
    public void setOnConfirm(Runnable callback) {
        this.onConfirm = callback;
    }

    /** 在 Screen.keyPressed 中调用：若返回 true 表示已消费事件 */
    public boolean onKeyPressed(int keyCode, int scanCode, int modifiers) {
        if (attachedBox == null || !attachedBox.isFocused()) return false;

        if (keyCode == GLFW.GLFW_KEY_TAB) {
            ensureCache();
            String query = attachedBox.getValue().toLowerCase();

            // 查询变化或首次打开 → 重新计算匹配
            if (!query.equals(lastQuery) || currentMatches.isEmpty()) {
                updateMatches(query);
                lastQuery = query;
            }

            if (currentMatches.isEmpty()) return true; // 消费事件但无匹配

            if (!visible) {
                visible = true;
                selectedIndex = 0;
            } else {
                // 再次按 Tab：确认当前高亮选项（而非循环切换）
                if (selectedIndex >= 0 && selectedIndex < currentMatches.size()) {
                    confirmSelection();
                } else {
                    hide();
                }
            }
            return true;
        }

        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            if (visible && selectedIndex >= 0 && selectedIndex < currentMatches.size()) {
                confirmSelection();
                return true;
            }
            hide();
            return false;
        }

        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (visible) {
                hide();
                return true;
            }
        }

        // 上下箭头在列表可见时用于切换
        if (visible) {
            if (keyCode == GLFW.GLFW_KEY_UP) {
                selectedIndex--;
                if (selectedIndex < 0) selectedIndex = currentMatches.size() - 1;
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_DOWN) {
                selectedIndex++;
                if (selectedIndex >= currentMatches.size()) selectedIndex = 0;
                return true;
            }
        }

        // 其它按键：若列表可见且输入内容变化，则刷新匹配
        if (visible) {
            hide();
        }
        return false;
    }

    /** 文本变化时调用（可在 EditBox responder 中调用） */
    public void onTextChanged(String newText) {
        if (!visible) return;
        String lower = newText.toLowerCase();
        if (!lower.equals(lastQuery)) {
            updateMatches(lower);
            lastQuery = lower;
            if (currentMatches.isEmpty()) {
                hide();
            } else {
                selectedIndex = Math.min(selectedIndex, currentMatches.size() - 1);
                if (selectedIndex < 0) selectedIndex = 0;
            }
        }
    }

    /** 鼠标点击时调用；若返回 true 表示已消费事件（选中某候选） */
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!visible || attachedBox == null || button != 0) return false;

        int boxX = attachedBox.getX();
        int boxY = attachedBox.getY();
        int boxW = attachedBox.getWidth();
        int listH = Math.min(currentMatches.size(), MAX_VISIBLE) * ROW_HEIGHT;

        if (mouseX >= boxX && mouseX < boxX + boxW
                && mouseY >= boxY + attachedBox.getHeight()
                && mouseY < boxY + attachedBox.getHeight() + listH) {
            int row = (int) ((mouseY - (boxY + attachedBox.getHeight())) / ROW_HEIGHT);
            int scrollOffset = computeScrollOffset();
            int actualIndex = row + scrollOffset;
            if (actualIndex >= 0 && actualIndex < currentMatches.size()) {
                selectedIndex = actualIndex;
                confirmSelection();
                return true;
            }
        }

        // 点击列表外部 → 关闭
        hide();
        return false;
    }

    /** 在 Screen.render 中调用，绘制候选列表 */
    public void render(GuiGraphics graphics, Font font) {
        if (!visible || attachedBox == null || currentMatches.isEmpty()) return;

        int boxX = attachedBox.getX();
        int boxY = attachedBox.getY();
        int boxW = attachedBox.getWidth();
        int listY = boxY + attachedBox.getHeight();
        int visibleCount = Math.min(currentMatches.size(), MAX_VISIBLE);
        int listH = visibleCount * ROW_HEIGHT;

        // 输入框下方阴影遮罩（防止列表顶部与输入框/背景文字重叠）
        graphics.fill(boxX, boxY + attachedBox.getHeight() - 2, boxX + boxW, listY + 2, INPUT_SHADOW);
        // 背景 + 边框
        graphics.fill(boxX - 1, listY - 1, boxX + boxW + 1, listY + listH + 1, LIST_BORDER);
        graphics.fill(boxX, listY, boxX + boxW, listY + listH, LIST_BG);

        int scrollOffset = computeScrollOffset();

        for (int i = 0; i < visibleCount; i++) {
            int idx = scrollOffset + i;
            if (idx >= currentMatches.size()) break;
            int rowY = listY + i * ROW_HEIGHT;
            String id = currentMatches.get(idx);

            // 高亮背景
            if (idx == selectedIndex) {
                graphics.fill(boxX, rowY, boxX + boxW, rowY + ROW_HEIGHT, ROW_SELECTED_BG);
            } else if (isMouseOverRow(mouseX, mouseY, boxX, rowY, boxW, ROW_HEIGHT)) {
                graphics.fill(boxX, rowY, boxX + boxW, rowY + ROW_HEIGHT, ROW_HOVER_BG);
            }

            // 文字：匹配部分高亮（白色），其余灰色
            String lowerId = id.toLowerCase();
            String lowerQuery = lastQuery;
            int matchLen = lowerQuery.length();
            if (lowerId.startsWith(lowerQuery)) {
                // 完整前缀匹配高亮
                String matched = id.substring(0, matchLen);
                String rest = id.substring(matchLen);
                int mx = boxX + 4;
                graphics.drawString(font, matched, mx, rowY + 2, 0xFFFFFFFF, false);
                mx += font.width(matched);
                graphics.drawString(font, rest, mx, rowY + 2, TEXT_DIM, false);
            } else {
                graphics.drawString(font, id, boxX + 4, rowY + 2, TEXT_COLOR, false);
            }
        }
    }

    // 由 Screen 每帧传入鼠标坐标，用于 hover 高亮
    private double mouseX, mouseY;
    public void updateMousePos(double mx, double my) {
        this.mouseX = mx;
        this.mouseY = my;
    }

    private boolean isMouseOverRow(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private int computeScrollOffset() {
        if (currentMatches.size() <= MAX_VISIBLE) return 0;
        int off = selectedIndex - MAX_VISIBLE / 2;
        return Math.max(0, Math.min(off, currentMatches.size() - MAX_VISIBLE));
    }

    private void updateMatches(String query) {
        currentMatches.clear();
        selectedIndex = 0; // 匹配列表更新时重置选中项到首位
        if (query == null) query = "";
        boolean hasNamespace = query.contains(":");
        String lowerQuery = query.toLowerCase();
        // 纯字母查询时同时启用拼音匹配（首字母 + 全拼）
        boolean isPinyinQuery = !hasNamespace && lowerQuery.matches("[a-z]+");

        for (String id : cachedIds) {
            String lowerId = id.toLowerCase();
            boolean matched = false;

            // 1) ID 匹配（原有逻辑）
            if (hasNamespace) {
                if (lowerId.startsWith(lowerQuery)) matched = true;
            } else {
                int colon = lowerId.indexOf(':');
                String path = colon >= 0 ? lowerId.substring(colon + 1) : lowerId;
                if (path.startsWith(lowerQuery)) matched = true;
            }

            // 2) 始终获取显示名（供中文匹配和拼音匹配独立使用）
            String displayName = null;
            if (displayNameProvider != null) {
                try {
                    displayName = displayNameProvider.apply(id);
                } catch (Exception ignored) {}
            }

            // 3) 中文全名匹配
            if (!matched && displayName != null && displayName.toLowerCase().contains(lowerQuery)) {
                matched = true;
            }

            // 4) 拼音首字母匹配
            if (!matched && isPinyinQuery && displayName != null) {
                if (pinyinAbbreviationProvider != null) {
                    try {
                        String abbrev = pinyinAbbreviationProvider.apply(displayName);
                        if (abbrev != null && abbrev.toLowerCase().startsWith(lowerQuery)) {
                            matched = true;
                        }
                    } catch (Exception ignored) {}
                }
            }

            // 5) 拼音全拼匹配
            if (!matched && isPinyinQuery && displayName != null) {
                try {
                    String fullPinyin = PinyinHelper.getFullPinyin(displayName);
                    if (fullPinyin != null && fullPinyin.toLowerCase().startsWith(lowerQuery)) {
                        matched = true;
                    }
                } catch (Exception ignored) {}
            }

            if (matched) {
                currentMatches.add(id);
            }
            if (currentMatches.size() >= 200) break; // 上限，避免过多
        }

        // 排序：minecraft: 前缀优先，其次按字母序
        currentMatches.sort((a, b) -> {
            boolean aMc = a.startsWith("minecraft:");
            boolean bMc = b.startsWith("minecraft:");
            if (aMc && !bMc) return -1;
            if (!aMc && bMc) return 1;
            return a.compareToIgnoreCase(b);
        });
    }

    private void confirmSelection() {
        if (selectedIndex >= 0 && selectedIndex < currentMatches.size()) {
            attachedBox.setValue(currentMatches.get(selectedIndex));
            // 移动光标到末尾
            attachedBox.setCursorPosition(attachedBox.getValue().length());
        }
        hide();
        // 触发确认回调（如自动扫描目标物品）
        if (onConfirm != null) {
            onConfirm.run();
        }
    }

    public void hide() {
        visible = false;
        selectedIndex = -1;
    }

    public boolean isVisible() {
        return visible;
    }
}
