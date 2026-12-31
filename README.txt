# 篡改者 (Tamper)

游戏内材质编辑与内容生成工具 —— Minecraft 1.20.1 · Forge 47.1+
Tamper Core — in-game texture editor and content generator for Minecraft 1.20.1 (Forge 47.1+).

## 功能 / Features

- **画布绘制**：右键打开画布，绘制纹理覆写既有物品/方块材质；自动识别透明像素，Cutout / Translucent 渲染模式手动切换。
  **Canvas**: right-click to open the editor, paint textures to override existing items/blocks; auto transparent-pixel detection with Cutout / Translucent render modes.
- **内容生成**：从画布生成全新方块与物品，生成池统一管理（激活 / 回收 / 删除）。
  **Generation**: create brand-new blocks & items from the canvas, managed in a generation pool.
- **篡改合成台**：编辑自定义配方并即时生效，随 /reload 同步。
  **Tamper Crafting Table**: edit custom recipes that apply instantly and sync on /reload.
- **导出分发**：生成内容可导出为资源包或 .jar 子模组。
  **Export**: ship your creations as resource packs or .jar sub-addons.

## 命令 / Commands（客户端，需 OP 2 / client-side, OP level 2）

| 命令 | 作用 |
|---|---|
| `/tamper set <item> <imagePath>` | 覆写既有物品纹理 |
| `/tamper create <type> <name> <path>` | 生成并激活新方块/物品 |
| `/tamper export <index>\|all` | 导出为子模组 |
| `/tamper delete <index>` | 删除生成池槽位 |
| `/tamper inspect <item>` | 诊断物品模型/纹理结构 |
| `/tamper list` / `/tamper test` | 列出已激活项 / 运行自动化测试 |

## 多人服务器 / Multiplayer

服务端配置 `permission.required_op_level`（默认 2）控制谁可以执行篡改操作；单人世界不受限。
All client→server packets are permission-gated and length/bounds validated.

## 构建 / Building

```bash
./gradlew build    # 产物在 build/libs/tamper-1.0.0.jar
```

## 许可 / License

[MIT](LICENSE.txt)
