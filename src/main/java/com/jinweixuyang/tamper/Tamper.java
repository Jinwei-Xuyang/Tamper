package com.jinweixuyang.tamper;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RecipesUpdatedEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.AddReloadListenerEvent;
import net.minecraftforge.event.OnDatapackSyncEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.server.ServerLifecycleHooks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

import net.minecraftforge.fml.ModLoadingContext;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.registries.ForgeRegistries;

@Mod(Tamper.MOD_ID)
public class Tamper {
    public static final String MOD_ID = "tamper";
    private static final Logger LOGGER = LoggerFactory.getLogger(Tamper.class);

    static boolean pendingRecipeSync = false;
    static List<TamperRecipeManager.RecipeEntry> pendingRecipes = null;

    // 服务端缓存：池位索引 -> 当前渲染模式（用于新加载区块同步）
    public static final java.util.Map<Integer, RenderMode> bulkRenderModeUpdates = new java.util.concurrent.ConcurrentHashMap<>();

    public Tamper() {
        FMLJavaModLoadingContext context = FMLJavaModLoadingContext.get();

        ModLoadingContext.get().registerConfig(ModConfig.Type.CLIENT, TamperConfig.SPEC);
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, TamperConfig.COMMON_SPEC);

        var bus = context.getModEventBus();
        TamperBlocks.BLOCKS.register(bus);
        TamperCreativeTab.CREATIVE_TABS.register(bus);
        TamperItems.ITEMS.register(bus);
        TamperMenuTypes.MENUS.register(bus);
        TamperRecipeType.RECIPE_SERIALIZERS.register(bus);

        TamperGeneratedPool.init(TamperBlocks.BLOCKS, TamperItems.ITEMS);

        bus.addListener(this::setup);

        if (FMLEnvironment.dist == Dist.CLIENT) {
            bus.addListener(this::clientSetup);
            // ===== 核心修复：ModelEvent.ModifyBakingResult 是 IModBusEvent，只在 MOD 事件总线触发。
            // TamperClientEvents 的 @Mod.EventBusSubscriber 未指定 bus，默认注册到 FORGE 总线，
            // 导致 TamperBakedModel 从未包装任何模型——整个 BlockState 动态渲染层方案从未生效，
            // 所有自定义方块实际都在 solid 层渲染（透明像素显示为黑色）。
            bus.addListener(TamperClientEvents::onModifyBakingResult);
        }

        MinecraftForge.EVENT_BUS.addListener(this::onServerStarting);
        MinecraftForge.EVENT_BUS.addListener(this::onDatapackSync);
        MinecraftForge.EVENT_BUS.addListener(this::onServerStopping);
        MinecraftForge.EVENT_BUS.addListener(this::onAddReloadListeners);
        MinecraftForge.EVENT_BUS.addListener(this::onPlayerLoggedIn);
        MinecraftForge.EVENT_BUS.addListener(this::onChunkLoad);
        if (FMLEnvironment.dist == Dist.CLIENT) {
            MinecraftForge.EVENT_BUS.addListener(this::onRecipesUpdated);
            MinecraftForge.EVENT_BUS.addListener(Tamper::onClientTick);
        }

        TamperNetwork.register();
    }


    private void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof net.minecraft.server.level.ServerLevel)) return;
        if (bulkRenderModeUpdates.isEmpty()) return;

        var chunk = event.getChunk();
        if (!(chunk instanceof LevelChunk levelChunk)) return;

        for (var entry : bulkRenderModeUpdates.entrySet()) {
            int poolIndex = entry.getKey();
            RenderMode mode = entry.getValue();

            ResourceLocation targetBlockId = new ResourceLocation(MOD_ID, "gen_block_" + poolIndex);
            var targetBlock = ForgeRegistries.BLOCKS.getValue(targetBlockId);
            if (targetBlock == null) continue;

            int updated = 0;
            LevelChunkSection[] sections = levelChunk.getSections();
            int chunkBaseX = levelChunk.getPos().x << 4;
            int chunkBaseZ = levelChunk.getPos().z << 4;

            for (int secIdx = 0; secIdx < sections.length; secIdx++) {
                LevelChunkSection section = sections[secIdx];
                if (section == null || section.hasOnlyAir()) continue;

                // 关键优化：若本区块段 palette 中不含目标方块，直接跳过整段（避免遍历 4096 个位置）
                if (!section.getStates().maybeHas(state -> state.getBlock() == targetBlock)) {
                    continue;
                }

                int sectionBaseY = levelChunk.getMinBuildHeight() + (secIdx << 4);

                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            BlockState state = section.getBlockState(x, y, z);
                            if (state.getBlock() == targetBlock) {
                                if (state.hasProperty(TamperGeneratedBlock.RENDER_MODE)) {
                                    BlockPos pos = new BlockPos(chunkBaseX + x, sectionBaseY + y, chunkBaseZ + z);
                                    BlockState newState = state.setValue(TamperGeneratedBlock.RENDER_MODE, mode);
                                    if (newState != state) {
                                        event.getLevel().setBlock(pos, newState, 3);
                                        updated++;
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (updated > 0) {
                LOGGER.debug("[Tamper] Chunk load sync: pool #{}, updated {} blocks", poolIndex, updated);
            }
        }
    }

    private void setup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            TamperRecipeManager.init();
            TamperGeneratedPool.scanAndActivateAddonJars();
            TamperGeneratedPool.scanExistingAddons();
            LOGGER.info("[Tamper] 通用设置完成，池大小: {}", TamperGeneratedPool.POOL_SIZE);
        });
    }

    private void clientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            MenuScreens.register(TamperMenuTypes.TAMPER_CRAFTING.get(), TamperCraftingScreen::new);

            TamperPackManager packMgr = TamperPackManager.getInstance();
            packMgr.ensureAllPlaceholderResources();
            TamperGeneratedPool.rebuildResourcePackForActivated();
            packMgr.ensureLoaded();

            TamperGeneratedPool.syncActivatedToClient();

            LOGGER.info("[Tamper] 客户端设置完成，已激活池位数: {}",
                    TamperGeneratedPool.getAllActivated().size());
        });
    }

    private void onServerStarting(ServerStartingEvent event) {
        TamperRecipeManager.injectAllToRecipeManager(event.getServer().getRecipeManager());
        TamperRecipeManager.syncRecipeBook(event.getServer());
        LOGGER.info("[Tamper] 服务器启动：已注入 {} 条配方", TamperRecipeManager.RECIPES.size());
    }

    /**
     * /reload 兜底：数据包同步给客户端之前再次注入自定义配方并广播。
     * reload 监听器的执行顺序不受控（RecipeManager.apply 可能在其后重建配方表），
     * 仅靠 AddReloadListenerEvent 无法保证注入存活，这里做最终保障。
     */
    private void onDatapackSync(OnDatapackSyncEvent event) {
        if (event.getPlayer() != null) return; // 只在全量同步（/reload 等）时处理，玩家登录走登录流程
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) return;
        TamperRecipeManager.injectAllToRecipeManager(server.getRecipeManager());
        TamperRecipeManager.broadcastRecipes(server);
        LOGGER.info("[Tamper] 数据包同步：已重新注入并广播 {} 条配方", TamperRecipeManager.RECIPES.size());
    }

    private void onServerStopping(net.minecraftforge.event.server.ServerStoppingEvent event) {
        TamperRecipeManager.forceSave();
        LOGGER.info("[Tamper] 服务器关闭，强制保存 {} 条配方", TamperRecipeManager.RECIPES.size());
    }

    private void onAddReloadListeners(AddReloadListenerEvent event) {
        event.addListener(new SimplePreparableReloadListener<Void>() {
            @Override
            protected Void prepare(ResourceManager rm, ProfilerFiller profiler) {
                return null;
            }

            @Override
            protected void apply(Void prepared, ResourceManager rm, ProfilerFiller profiler) {
                // Re-read config/tamper/recipes.json first: a pack author can edit the table by
                // hand and run /reload instead of restarting the server. In-memory edits are
                // already persisted on every change, so this never loses work.
                TamperRecipeManager.load();

                MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
                if (server != null) {
                    TamperRecipeManager.rebuildRecipeManager(server.getRecipeManager());
                    LOGGER.info("[Tamper] 资源重载后已重建配方管理器（{} 条配方）",
                            TamperRecipeManager.RECIPES.size());
                }
            }
        });
    }

    private void onRecipesUpdated(RecipesUpdatedEvent event) {
        TamperRecipeManager.injectAllToRecipeManager(event.getRecipeManager());
        LOGGER.debug("[Tamper] 客户端配方已更新并注入");
        refreshClientRecipeBook();
    }

    private void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            TamperNetwork.SyncRecipesPacket packet =
                    new TamperNetwork.SyncRecipesPacket(new ArrayList<>(TamperRecipeManager.RECIPES));
            TamperNetwork.CHANNEL.sendTo(packet, player.connection.connection,
                    net.minecraftforge.network.NetworkDirection.PLAY_TO_CLIENT);

            TamperRecipeManager.syncRecipeBookForPlayer(player);

            LOGGER.debug("[Tamper] 已向玩家 {} 同步 {} 条配方", player.getName().getString(),
                    TamperRecipeManager.RECIPES.size());
        }
    }

    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.START) return;

        if (!pendingRecipeSync) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        pendingRecipeSync = false;

        if (pendingRecipes != null) {
            TamperRecipeManager.RECIPES.clear();
            TamperRecipeManager.RECIPES.addAll(pendingRecipes);
            TamperRecipeManager.invalidateCache();
            pendingRecipes = null;
            LOGGER.debug("[Tamper] 使用缓存配方列表补注入: {} 条", TamperRecipeManager.RECIPES.size());
        }

        var recipeManager = mc.level.getRecipeManager();
        TamperRecipeManager.rebuildRecipeManager(recipeManager);
        refreshClientRecipeBook();
        LOGGER.debug("[Tamper] 延迟配方同步已补执行");
    }

    public static void refreshClientRecipeBook() {
        if (FMLEnvironment.dist != Dist.CLIENT) return;
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null && mc.level != null) {
                var recipeManager = mc.level.getRecipeManager();
                int added = 0;
                for (TamperRecipe recipe : TamperRecipeManager.getAllCachedRecipes()) {
                    mc.player.getRecipeBook().add(recipe);
                    added++;
                }
                mc.player.getRecipeBook().setupCollections(
                        recipeManager.getRecipes(), mc.level.registryAccess());
                LOGGER.debug("[Tamper] 客户端配方书已刷新: {} 条配方 (added {} 到 known)",
                        TamperRecipeManager.RECIPES.size(), added);
            }
        } catch (Exception e) {
            LOGGER.debug("[Tamper] 客户端配方书刷新失败: {}", e.getMessage());
        }
    }
}
