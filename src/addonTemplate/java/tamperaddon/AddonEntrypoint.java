package tamperaddon;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Tamper 独立子模组模板入口类（多条目版）。
 *
 * 重要：本类不编译进 Tamper 主 jar！
 * 它放在独立 sourceSet（src/addonTemplate/java）中编译，打包为
 * tamper_addon_template.jar / tamper_addon_template_srg.jar 嵌入主模组 resources。
 * 导出子模组时，TamperAddonGenerator 取出本类字节码，将占位 modid
 * "tamper_addon_000" 与占位包名 "tamperaddon" 等长替换为真实值后写入子模组 jar。
 *
 * 本类按 jar 根目录 tamper_addon_config.json 中的 entries 数组注册任意数量的
 * 方块/物品（命名空间 = 各子模组自己的 modid），因此一份字节码同时通用于
 * 单物品导出与合并导出。
 */
@Mod(AddonEntrypoint.MOD_ID)
public class AddonEntrypoint {

    /** 占位 modid。导出时被等长字节替换，长度必须保持 16 字符。 */
    public static final String MOD_ID = "tamper_addon_000";

    public AddonEntrypoint() {
        // MOD_ID 已被 TamperAddonGenerator 字节替换为真实 modid
        String ns = MOD_ID;

        List<EntryDef> defs = readEntries();
        IEventBus bus = FMLJavaModLoadingContext.get().getModEventBus();

        DeferredRegister<Block> blocks = DeferredRegister.create(ForgeRegistries.BLOCKS, ns);
        DeferredRegister<Item> items = DeferredRegister.create(ForgeRegistries.ITEMS, ns);

        List<RegistryObject<Block>> registeredBlocks = new ArrayList<>();
        List<String> registeredModes = new ArrayList<>();
        List<RegistryObject<Item>> registeredItems = new ArrayList<>();

        for (EntryDef def : defs) {
            final EntryDef d = def;
            if (d.isBlock) {
                RegistryObject<Block> block = blocks.register(d.name, () -> {
                    BlockBehaviour.Properties props = BlockBehaviour.Properties.of()
                            .mapColor(MapColor.STONE)
                            .strength(2.0f, 3.0f);
                    // 非 solid 模式不遮挡（与原版玻璃一致）
                    if (!"solid".equals(d.renderMode)) {
                        props = props.noOcclusion();
                    }
                    return new Block(props);
                });
                items.register(d.name, () -> new BlockItem(block.get(), new Item.Properties()));
                registeredBlocks.add(block);
                registeredModes.add(d.renderMode);
            } else {
                registeredItems.add(items.register(d.name, () -> new Item(new Item.Properties())));
            }
        }

        bus.addListener((BuildCreativeModeTabContentsEvent e) -> {
            if (e.getTabKey() == CreativeModeTabs.BUILDING_BLOCKS) {
                for (RegistryObject<Block> b : registeredBlocks) {
                    e.getEntries().put(new ItemStack(b.get()),
                            CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS);
                }
            }
            if (e.getTabKey() == CreativeModeTabs.INGREDIENTS) {
                for (RegistryObject<Item> it : registeredItems) {
                    e.getEntries().put(new ItemStack(it.get()),
                            CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS);
                }
            }
        });

        blocks.register(bus);
        items.register(bus);
    }

    // ==================== 配置读取 ====================

    private static class EntryDef {
        String name;
        boolean isBlock;
        String renderMode = "solid";
    }

    /**
     * 读取导出时写入 jar 根目录的配置。
     * 新格式：{"name": ..., "entries": [{"name","isBlock","renderMode"}, ...]}
     * 兼容旧格式：{"name","isBlock","renderMode"}（单条目，注册名回退 generated_*）。
     */
    private static List<EntryDef> readEntries() {
        List<EntryDef> defs = new ArrayList<>();
        try (InputStream is = AddonEntrypoint.class.getResourceAsStream("/tamper_addon_config.json")) {
            if (is == null) return defs;
            JsonObject cfg = JsonParser.parseReader(
                    new InputStreamReader(is, StandardCharsets.UTF_8)).getAsJsonObject();

            if (cfg.has("entries") && cfg.get("entries").isJsonArray()) {
                JsonArray arr = cfg.getAsJsonArray("entries");
                for (JsonElement el : arr) {
                    if (!el.isJsonObject()) continue;
                    JsonObject o = el.getAsJsonObject();
                    EntryDef d = new EntryDef();
                    d.name = o.has("name") ? o.get("name").getAsString() : null;
                    d.isBlock = o.has("isBlock") && o.get("isBlock").getAsBoolean();
                    d.renderMode = o.has("renderMode") ? o.get("renderMode").getAsString() : "solid";
                    if (d.name != null && !d.name.isEmpty()) {
                        defs.add(d);
                    }
                }
            } else if (cfg.has("isBlock")) {
                // 旧格式回退
                EntryDef d = new EntryDef();
                d.isBlock = cfg.get("isBlock").getAsBoolean();
                d.renderMode = cfg.has("renderMode") ? cfg.get("renderMode").getAsString() : "solid";
                d.name = d.isBlock ? "generated_block" : "generated_item";
                defs.add(d);
            }
        } catch (Exception ignored) {}
        return defs;
    }
}
