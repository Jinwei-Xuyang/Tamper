package com.jinweixuyang.tamper;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;
import net.minecraftforge.registries.ForgeRegistries;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

public class TamperNetwork {
    private static final Logger LOGGER = LoggerFactory.getLogger(TamperNetwork.class);
    private static final String PROTOCOL_VERSION = "1";
    /** 网络字符串统一长度上限：防恶意客户端发送超长字符串占内存/卡主线程 */
    private static final int MAX_STRING_LENGTH = 256;
    /** 短字符串（名称/渲染模式等）上限 */
    private static final int MAX_SHORT_STRING = 128;
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(Tamper.MOD_ID, "main"),
            () -> PROTOCOL_VERSION,
            PROTOCOL_VERSION::equals,
            PROTOCOL_VERSION::equals
    );

    public static void register() {
        CHANNEL.registerMessage(0, GiveItemPacket.class,
                GiveItemPacket::encode,
                GiveItemPacket::decode,
                GiveItemPacket::handle);

        CHANNEL.registerMessage(1, SaveRecipePacket.class,
                SaveRecipePacket::encode,
                SaveRecipePacket::decode,
                SaveRecipePacket::handle);

        CHANNEL.registerMessage(2, RemoveItemPacket.class,
                RemoveItemPacket::encode,
                RemoveItemPacket::decode,
                RemoveItemPacket::handle);

        CHANNEL.registerMessage(3, SyncRecipesPacket.class,
                SyncRecipesPacket::encode,
                SyncRecipesPacket::decode,
                SyncRecipesPacket::handle);

        CHANNEL.registerMessage(4, DeactivatePoolPacket.class,
                DeactivatePoolPacket::encode,
                DeactivatePoolPacket::decode,
                DeactivatePoolPacket::handle);

        CHANNEL.registerMessage(5, DeleteRecipePacket.class,
                DeleteRecipePacket::encode,
                DeleteRecipePacket::decode,
                DeleteRecipePacket::handle);

        CHANNEL.registerMessage(6, SetBlockRenderModePacket.class,
                SetBlockRenderModePacket::encode,
                SetBlockRenderModePacket::decode,
                SetBlockRenderModePacket::handle);

        CHANNEL.registerMessage(7, SetBulkBlockRenderModePacket.class,
                SetBulkBlockRenderModePacket::encode,
                SetBulkBlockRenderModePacket::decode,
                SetBulkBlockRenderModePacket::handle);

        // ===== 属性篡改体 =====
        CHANNEL.registerMessage(8, SaveAttributePacket.class,
                SaveAttributePacket::encode,
                SaveAttributePacket::decode,
                SaveAttributePacket::handle);

        CHANNEL.registerMessage(9, ResetAttributePacket.class,
                ResetAttributePacket::encode,
                ResetAttributePacket::decode,
                ResetAttributePacket::handle);

        CHANNEL.registerMessage(10, SyncAttributesPacket.class,
                SyncAttributesPacket::encode,
                SyncAttributesPacket::decode,
                SyncAttributesPacket::handle);
    }

    public static class GiveItemPacket {
        public final int index;
        public final boolean isBlock;
        public final String name;
        public final String renderMode; // 新增：渲染模式

        public GiveItemPacket(int index, boolean isBlock, String name) {
            this(index, isBlock, name, "");
        }

        public GiveItemPacket(int index, boolean isBlock, String name, String renderMode) {
            this.index = index;
            this.isBlock = isBlock;
            this.name = name;
            this.renderMode = renderMode != null ? renderMode : "";
        }

        public static void encode(GiveItemPacket msg, FriendlyByteBuf buf) {
            buf.writeInt(msg.index);
            buf.writeBoolean(msg.isBlock);
            buf.writeUtf(msg.name);
            buf.writeUtf(msg.renderMode);
        }

        public static GiveItemPacket decode(FriendlyByteBuf buf) {
            return new GiveItemPacket(buf.readInt(), buf.readBoolean(),
                    buf.readUtf(MAX_SHORT_STRING), buf.readUtf(32));
        }

        public static void handle(GiveItemPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> {
                ServerPlayer player = ctx.get().getSender();
                if (player == null || !checkPermission(player)) return;

                // 池位越界防护：decode 侧不校验数值范围，恶意包会触发 IndexOutOfBounds
                if (msg.index < 0
                        || (msg.isBlock && msg.index >= TamperGeneratedPool.BLOCK_POOL_SIZE)
                        || (!msg.isBlock && msg.index >= TamperGeneratedPool.ITEM_POOL_SIZE)) {
                    LOGGER.warn("[Tamper] GiveItemPacket 池位越界: index={}, isBlock={}", msg.index, msg.isBlock);
                    return;
                }

                ItemStack stack;
                if (msg.isBlock && msg.index < TamperGeneratedPool.BLOCK_POOL_SIZE) {
                    stack = new ItemStack(TamperGeneratedPool.BLOCKS.get(msg.index).get().asItem());
                } else {
                    stack = new ItemStack(TamperGeneratedPool.ITEMS.get(msg.index).get());
                }

                stack.setHoverName(Component.translatable("chat.tamper.source_prefix", msg.name));
                stack.getOrCreateTag().putBoolean("tamper:source", true);
                if (!msg.renderMode.isEmpty()) {
                    stack.getOrCreateTag().putString("tamper:render_mode", msg.renderMode);
                }

                if (!player.addItem(stack)) {
                    player.drop(stack, false);
                }
            });
            ctx.get().setPacketHandled(true);
        }
    }

    public static class SaveRecipePacket {
        public final String name;
        public final ItemStack[] inputs;
        public final ItemStack output;
        public final ItemStack target;
        public final String uuid;

        public SaveRecipePacket(String name, ItemStack[] inputs, ItemStack output, ItemStack target, String uuid) {
            this.name = name;
            this.inputs = inputs;
            this.output = output;
            this.target = target;
            this.uuid = uuid != null ? uuid : "";
        }

        public static void encode(SaveRecipePacket msg, FriendlyByteBuf buf) {
            buf.writeUtf(msg.name);
            for (int i = 0; i < 9; i++) {
                buf.writeItem(msg.inputs[i]);
            }
            buf.writeItem(msg.output);
            buf.writeItem(msg.target);
            buf.writeUtf(msg.uuid);
        }

        public static SaveRecipePacket decode(FriendlyByteBuf buf) {
            String name = buf.readUtf(MAX_STRING_LENGTH);
            ItemStack[] inputs = new ItemStack[9];
            for (int i = 0; i < 9; i++) {
                inputs[i] = buf.readItem();
            }
            ItemStack output = buf.readItem();
            ItemStack target = buf.readItem();
            String uuid = buf.readUtf(64);
            return new SaveRecipePacket(name, inputs, output, target, uuid);
        }

        public static void handle(SaveRecipePacket msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> {
                ServerPlayer player = ctx.get().getSender();
                // 安全修复：此前漏检，多人服任意玩家可注入服务端配方表
                if (player == null || !checkPermission(player)) return;

                if (msg.output.isEmpty()) {
                    player.sendSystemMessage(Component.translatable("chat.tamper.error.output_empty"));
                    return;
                }

                boolean hasInput = false;
                for (ItemStack input : msg.inputs) {
                    if (!input.isEmpty()) {
                        hasInput = true;
                        break;
                    }
                }
                if (!hasInput) {
                    player.sendSystemMessage(Component.translatable("chat.tamper.error.input_empty"));
                    return;
                }

                net.minecraft.world.SimpleContainer tempInputs = new net.minecraft.world.SimpleContainer(9);
                for (int i = 0; i < 9; i++) {
                    tempInputs.setItem(i, msg.inputs[i]);
                }

                // 关键修复：覆盖语义改为"同名优先"。原逻辑按选中的 uuid 删除，
                // 会在选中着配方B而保存配方A时误删B（日志实锤）。
                // 1) 已有同名条目 → 按名覆盖（无论选中了什么）；
                // 2) 选中条目仍存在且名字不同 → 视为"对选中条目改名"，按 uuid 移除。
                if (TamperRecipeManager.RECIPES.stream().anyMatch(e -> msg.name.equals(e.name))) {
                    TamperRecipeManager.removeByName(msg.name, player.getServer());
                } else if (msg.uuid != null && !msg.uuid.isEmpty()
                        && TamperRecipeManager.RECIPES.stream().anyMatch(e -> msg.uuid.equals(e.uuid))) {
                    TamperRecipeManager.removeByUuid(msg.uuid, player.getServer());
                }

                ItemStack existing = TamperRecipeManager.findMatch(tempInputs);
                if (!existing.isEmpty()) {
                    player.sendSystemMessage(Component.translatable("chat.tamper.error.recipe_exists"));
                    return;
                }

                var server = player.getServer();
                if (server != null) {
                    TamperRecipeManager.addRecipe(msg.name, tempInputs, msg.output, server.getRecipeManager(), server);
                } else {
                    // 静默降级路径移除：无 server 时注入无法被 /reload 兜底重建，
                    // "带伤写入"会造成配方表与 RecipeManager 脱节，直接拒绝。
                    LOGGER.warn("[Tamper] SaveRecipePacket: player.getServer() 为 null，拒绝保存配方 '{}'", msg.name);
                    return;
                }
                player.sendSystemMessage(Component.translatable("chat.tamper.success.recipe_saved", msg.name));
            });
            ctx.get().setPacketHandled(true);
        }
    }

    public static class RemoveItemPacket {
        public final ResourceLocation itemId;

        public RemoveItemPacket(ResourceLocation itemId) {
            this.itemId = itemId;
        }

        public static void encode(RemoveItemPacket msg, FriendlyByteBuf buf) {
            buf.writeResourceLocation(msg.itemId);
        }

        public static RemoveItemPacket decode(FriendlyByteBuf buf) {
            return new RemoveItemPacket(buf.readResourceLocation());
        }

        public static void handle(RemoveItemPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> {
                ServerPlayer player = ctx.get().getSender();
                // 与其它 C2S 包一致的门禁：操作本身只影响发送者背包，但入口统一收口
                if (player == null || !checkPermission(player)) return;

                var item = ForgeRegistries.ITEMS.getValue(msg.itemId);
                if (item == null) return;

                net.minecraft.world.entity.player.Inventory inv = player.getInventory();
                for (int i = 0; i < inv.getContainerSize(); i++) {
                    if (inv.getItem(i).getItem() == item) {
                        inv.setItem(i, ItemStack.EMPTY);
                    }
                }
            });
            ctx.get().setPacketHandled(true);
        }
    }

    public static class SyncRecipesPacket {
        public final List<TamperRecipeManager.RecipeEntry> recipes;

        public SyncRecipesPacket(List<TamperRecipeManager.RecipeEntry> recipes) {
            this.recipes = recipes;
        }

        public static void encode(SyncRecipesPacket msg, FriendlyByteBuf buf) {
            buf.writeInt(msg.recipes.size());
            for (TamperRecipeManager.RecipeEntry entry : msg.recipes) {
                buf.writeUtf(entry.name);
                buf.writeUtf(entry.outputId != null ? entry.outputId : "");
                buf.writeInt(entry.outputCount);
                buf.writeUtf(entry.uuid != null ? entry.uuid : "");
                for (int i = 0; i < 9; i++) {
                    buf.writeUtf(entry.inputs[i] != null ? entry.inputs[i] : "");
                }
            }
        }

        public static SyncRecipesPacket decode(FriendlyByteBuf buf) {
            int count = Math.min(buf.readInt(), 4096); // 上限防恶意超大包
            List<TamperRecipeManager.RecipeEntry> list = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                TamperRecipeManager.RecipeEntry entry = new TamperRecipeManager.RecipeEntry();
                entry.name = buf.readUtf(MAX_SHORT_STRING);
                entry.outputId = buf.readUtf(MAX_STRING_LENGTH);
                entry.outputCount = buf.readInt();
                entry.uuid = buf.readUtf(64);
                for (int j = 0; j < 9; j++) {
                    String s = buf.readUtf(MAX_STRING_LENGTH);
                    entry.inputs[j] = s.isEmpty() ? null : s;
                }
                list.add(entry);
            }
            return new SyncRecipesPacket(list);
        }

        public static void handle(SyncRecipesPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> {
                TamperRecipeManager.RECIPES.clear();
                TamperRecipeManager.RECIPES.addAll(msg.recipes);
                LOGGER.debug("[Tamper] 客户端收到 {} 条配方同步", msg.recipes.size());

                Minecraft mc = Minecraft.getInstance();
                if (mc.level != null) {
                    var recipeManager = mc.level.getRecipeManager();
                    TamperRecipeManager.rebuildRecipeManager(recipeManager);
                    Tamper.refreshClientRecipeBook();
                    LOGGER.debug("[Tamper] 客户端已同步 {} 条配方", msg.recipes.size());
                } else {
                    LOGGER.warn("[Tamper] 客户端配方同步时 mc.level 为 null，延迟到世界加载后");
                    Tamper.pendingRecipeSync = true;
                    Tamper.pendingRecipes = new ArrayList<>(msg.recipes);
                }
                try {
                    // 注意包路径：JeiIntegration 在 integration.jei 子包下
                    // （此前写成 com.jinweixuyang.tamper.JeiIntegration，ClassNotFoundException
                    // 被静默吞掉，导致客户端收到配方广播后从未真正同步 JEI）
                    Class<?> jeiClass = Class.forName("com.jinweixuyang.tamper.integration.jei.JeiIntegration");
                    java.lang.reflect.Method syncMethod = jeiClass.getMethod("syncAllRecipes");
                    syncMethod.invoke(null);
                } catch (ClassNotFoundException e) {
                    // JEI 集成类不存在（未安装 JEI），忽略
                } catch (Exception e) {
                    LOGGER.warn("[Tamper] JEI 配方同步调用失败: {}", e.toString());
                }
            });
            ctx.get().setPacketHandled(true);
        }
    }

    static class DeactivatePoolPacket {
        public final int index;

        public DeactivatePoolPacket(int index) {
            this.index = index;
        }

        public static void encode(DeactivatePoolPacket msg, FriendlyByteBuf buf) {
            buf.writeInt(msg.index);
        }

        public static DeactivatePoolPacket decode(FriendlyByteBuf buf) {
            return new DeactivatePoolPacket(buf.readInt());
        }

        public static void handle(DeactivatePoolPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> {
                ServerPlayer player = ctx.get().getSender();
                if (player == null || !checkPermission(player)) return;

                var info = TamperGeneratedPool.getActivatedInfo(msg.index);
                if (info == null) return;

                ResourceLocation poolItemId = new ResourceLocation(
                        Tamper.MOD_ID, info.isBlock ? "gen_block_" + msg.index : "gen_item_" + msg.index);

                var server = player.getServer();
                if (server != null) {
                    TamperRecipeManager.removeByItem(poolItemId, server);
                } else {
                    TamperRecipeManager.removeByItem(poolItemId);
                }
                TamperGeneratedPool.deactivate(msg.index);
            });
            ctx.get().setPacketHandled(true);
        }
    }

    public static class DeleteRecipePacket {
        // 语义：携带配方名（而非 uuid）。
        // 原因：重存（同名覆盖）会使服务端条目更换新 uuid，界面缓存的 uuid 随之过期，
        // 按 uuid 删除会静默失败；配方名在覆盖时保持不变，按名删除才可靠。
        public final String recipeName;

        public DeleteRecipePacket(String recipeName) {
            this.recipeName = recipeName;
        }

        public static void encode(DeleteRecipePacket msg, FriendlyByteBuf buf) {
            buf.writeUtf(msg.recipeName);
        }

        public static DeleteRecipePacket decode(FriendlyByteBuf buf) {
            return new DeleteRecipePacket(buf.readUtf(MAX_SHORT_STRING));
        }

        public static void handle(DeleteRecipePacket msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> {
                ServerPlayer player = ctx.get().getSender();
                if (player == null || !checkPermission(player)) return;
                var server = player.getServer();
                int before = TamperRecipeManager.RECIPES.size();
                if (server != null) {
                    TamperRecipeManager.removeByName(msg.recipeName, server);
                } else {
                    TamperRecipeManager.removeByName(msg.recipeName);
                }
                // 仅真正删除时才提示成功，避免 uuid 失配类静默失败被乐观提示掩盖
                if (TamperRecipeManager.RECIPES.size() < before) {
                    player.sendSystemMessage(Component.translatable("chat.tamper.success.recipe_deleted"));
                } else {
                    LOGGER.warn("[Tamper] 删除配方未命中: '{}'（不存在或已被覆盖移除）", msg.recipeName);
                }
            });
            ctx.get().setPacketHandled(true);
        }
    }

    /** 权限校验：单人存档放行（与作弊开关无关）；多人服务器按配置的 OP 等级门禁
     *  （config/tamper-common.toml 的 permission.required_op_level，默认 2；
     *  设为 0 时所有人可用）。防止伪造客户端直接发包刷物品/改全服方块/删全局配方。 */
    private static boolean checkPermission(ServerPlayer player) {
        var server = player.getServer();
        if (server == null) return false;
        if (server.isSingleplayer()) return true;
        int requiredLevel = TamperConfig.requiredPermissionLevel();
        if (requiredLevel <= 0) return true; // 服务器显式放行所有人
        if (player.hasPermissions(requiredLevel)) return true;
        LOGGER.warn("[Tamper] 玩家 {} 无权限执行 Tamper 操作，已拒绝（要求 OP {} 级）",
                player.getGameProfile().getName(), requiredLevel);
        return false;
    }

    // ===== 新增：服务端同步 BlockState 渲染模式 =====
    public static class SetBlockRenderModePacket {
        public final BlockPos pos;
        public final String renderMode;

        public SetBlockRenderModePacket(BlockPos pos, String renderMode) {
            this.pos = pos;
            this.renderMode = renderMode;
        }

        public static void encode(SetBlockRenderModePacket msg, FriendlyByteBuf buf) {
            buf.writeBlockPos(msg.pos);
            buf.writeUtf(msg.renderMode);
        }

        public static SetBlockRenderModePacket decode(FriendlyByteBuf buf) {
            return new SetBlockRenderModePacket(buf.readBlockPos(), buf.readUtf(32));
        }

        public static void handle(SetBlockRenderModePacket msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> {
                ServerPlayer player = ctx.get().getSender();
                if (player == null || !checkPermission(player)) return;

                var level = player.level();
                BlockState state = level.getBlockState(msg.pos);
                if (state.hasProperty(TamperGeneratedBlock.RENDER_MODE)) {
                    RenderMode mode = RenderMode.byName(msg.renderMode);
                    if (mode != null) {
                        level.setBlock(msg.pos, state.setValue(TamperGeneratedBlock.RENDER_MODE, mode), 3);
                    }
                }
            });
            ctx.get().setPacketHandled(true);
        }
    }


    // ===== Bulk update: update placed blocks' BlockState (for canOcclude sync) =====
    public static class SetBulkBlockRenderModePacket {
        public final int poolIndex;
        public final String renderMode;

        public SetBulkBlockRenderModePacket(int poolIndex, String renderMode) {
            this.poolIndex = poolIndex;
            this.renderMode = renderMode;
        }

        public static void encode(SetBulkBlockRenderModePacket msg, FriendlyByteBuf buf) {
            buf.writeInt(msg.poolIndex);
            buf.writeUtf(msg.renderMode);
        }

        public static SetBulkBlockRenderModePacket decode(FriendlyByteBuf buf) {
            return new SetBulkBlockRenderModePacket(buf.readInt(), buf.readUtf(32));
        }

        public static void handle(SetBulkBlockRenderModePacket msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> {
                ServerPlayer player = ctx.get().getSender();
                if (player == null || !checkPermission(player)) return;

                // 池位越界防护
                if (msg.poolIndex < 0 || msg.poolIndex >= TamperGeneratedPool.BLOCK_POOL_SIZE) {
                    LOGGER.warn("[Tamper] SetBulkBlockRenderModePacket 池位越界: {}", msg.poolIndex);
                    return;
                }

                var level = player.level();
                if (level == null) return;

                ResourceLocation targetBlockId = new ResourceLocation(
                        Tamper.MOD_ID, "gen_block_" + msg.poolIndex);
                var targetBlock = ForgeRegistries.BLOCKS.getValue(targetBlockId);
                if (targetBlock == null) return;

                RenderMode mode = RenderMode.byName(msg.renderMode);
                if (mode == null) return;

                int updated = 0;
                int maxUpdates = 10000;

                // 仅更新玩家当前维度（跨维度同步无意义且浪费性能）
                var serverLevel = (net.minecraft.server.level.ServerLevel) player.level();
                int playerChunkX = player.getBlockX() >> 4;
                int playerChunkZ = player.getBlockZ() >> 4;
                int range = 16; // 256 blocks

                for (int cx = playerChunkX - range; cx <= playerChunkX + range && updated < maxUpdates; cx++) {
                    for (int cz = playerChunkZ - range; cz <= playerChunkZ + range && updated < maxUpdates; cz++) {
                        if (!serverLevel.hasChunk(cx, cz)) continue;
                        var levelChunk = serverLevel.getChunk(cx, cz);

                        int chunkBaseX = cx << 4;
                        int chunkBaseZ = cz << 4;
                        var sections = levelChunk.getSections();

                        for (int secIdx = 0; secIdx < sections.length; secIdx++) {
                            var section = sections[secIdx];
                            if (section == null || section.hasOnlyAir()) continue;

                            // 关键优化：palette 中不含目标方块则跳过整段
                            if (!section.getStates().maybeHas(state -> state.getBlock() == targetBlock)) {
                                continue;
                            }

                            int sectionBaseY = levelChunk.getMinBuildHeight() + (secIdx << 4);

                            for (int y = 0; y < 16 && updated < maxUpdates; y++) {
                                for (int z = 0; z < 16 && updated < maxUpdates; z++) {
                                    for (int x = 0; x < 16 && updated < maxUpdates; x++) {
                                        BlockState state = section.getBlockState(x, y, z);
                                        if (state.getBlock() == targetBlock) {
                                            if (state.hasProperty(TamperGeneratedBlock.RENDER_MODE)) {
                                                BlockPos pos = new BlockPos(chunkBaseX + x, sectionBaseY + y, chunkBaseZ + z);
                                                level.setBlock(pos, state.setValue(TamperGeneratedBlock.RENDER_MODE, mode), 3);
                                                updated++;
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                LOGGER.info("[Tamper] Bulk BlockState update: pool #{} -> {}, updated {} blocks",
                        msg.poolIndex, msg.renderMode, updated);

                // 关键修复：服务端同步池 renderType（持久化到 pool_data.json）与
                // 在线玩家物品 NBT。此前只有客户端更新本地副本，服务端权威池
                // 仍是旧值 —— 放置判定走服务端 getPlacementState（物品无 NBT
                // → 默认 SOLID），导致「切换后新放的方块不透明」。
                TamperGeneratedPool.updateRenderType(msg.poolIndex, msg.renderMode);

                var server = player.getServer();
                if (server != null) {
                    for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                        applyRenderModeNbt(p.getInventory().items, targetBlock, mode);
                        applyRenderModeNbt(p.getInventory().armor, targetBlock, mode);
                        applyRenderModeNbt(p.getInventory().offhand, targetBlock, mode);
                        applyRenderModeNbt(java.util.List.of(p.containerMenu.getCarried()), targetBlock, mode);
                    }
                }

                if (updated > 0) {
                    Tamper.bulkRenderModeUpdates.put(msg.poolIndex, mode);
                }
            });
            ctx.get().setPacketHandled(true);
        }
    }

    /** 服务端侧把渲染模式写入匹配的生成方块物品 NBT（与客户端 handleTamperBlockRenderMode 行为对齐） */
    private static void applyRenderModeNbt(Iterable<ItemStack> stacks, Block targetBlock, RenderMode mode) {
        for (ItemStack s : stacks) {
            if (s.isEmpty()) continue;
            if (s.getItem() instanceof TamperGeneratedBlockItem
                    && s.getItem() == targetBlock.asItem()) {
                s.getOrCreateTag().putString("tamper:render_mode", mode.getSerializedName());
            }
        }
    }

    // ==================== 属性篡改体 ====================

    /** 客户端 -> 服务端：保存某物品的属性覆写 */
    public static class SaveAttributePacket {
        public final String itemId;
        public final TamperAttributeData data;

        public SaveAttributePacket(String itemId, TamperAttributeData data) {
            this.itemId = itemId;
            this.data = data;
        }

        public static void encode(SaveAttributePacket msg, FriendlyByteBuf buf) {
            buf.writeUtf(msg.itemId);
            TamperAttributeData.write(buf, msg.data);
        }

        public static SaveAttributePacket decode(FriendlyByteBuf buf) {
            return new SaveAttributePacket(buf.readUtf(MAX_STRING_LENGTH), TamperAttributeData.read(buf));
        }

        public static void handle(SaveAttributePacket msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> {
                ServerPlayer player = ctx.get().getSender();
                if (player == null || !checkPermission(player)) return;

                ResourceLocation id = ResourceLocation.tryParse(msg.itemId);
                if (id == null || !ForgeRegistries.ITEMS.containsKey(id)) {
                    player.sendSystemMessage(Component.translatable(
                            "chat.tamper.error.attr_invalid_target"));
                    return;
                }

                TamperAttributeRegistry.getInstance().set(id, msg.data);
                broadcastAttributes(player.getServer());
                player.sendSystemMessage(Component.translatable(
                        "chat.tamper.success.attr_saved", id.toString()));
            });
            ctx.get().setPacketHandled(true);
        }
    }

    /** 客户端 -> 服务端：移除某物品的属性覆写（还原默认） */
    public static class ResetAttributePacket {
        public final String itemId;

        public ResetAttributePacket(String itemId) {
            this.itemId = itemId;
        }

        public static void encode(ResetAttributePacket msg, FriendlyByteBuf buf) {
            buf.writeUtf(msg.itemId);
        }

        public static ResetAttributePacket decode(FriendlyByteBuf buf) {
            return new ResetAttributePacket(buf.readUtf(MAX_STRING_LENGTH));
        }

        public static void handle(ResetAttributePacket msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> {
                ServerPlayer player = ctx.get().getSender();
                if (player == null || !checkPermission(player)) return;

                ResourceLocation id = ResourceLocation.tryParse(msg.itemId);
                if (id == null) return;

                TamperAttributeRegistry.getInstance().remove(id);
                broadcastAttributes(player.getServer());
                player.sendSystemMessage(Component.translatable(
                        "chat.tamper.success.attr_removed", id.toString()));
            });
            ctx.get().setPacketHandled(true);
        }
    }

    /** 服务端 -> 客户端：全量属性覆写表（登录同步 / 变更广播） */
    public static class SyncAttributesPacket {
        public final java.util.Map<ResourceLocation, TamperAttributeData> entries;

        public SyncAttributesPacket(java.util.Map<ResourceLocation, TamperAttributeData> entries) {
            this.entries = entries;
        }

        public static void encode(SyncAttributesPacket msg, FriendlyByteBuf buf) {
            buf.writeVarInt(msg.entries.size());
            for (var e : msg.entries.entrySet()) {
                buf.writeUtf(e.getKey().toString());
                TamperAttributeData.write(buf, e.getValue());
            }
        }

        public static SyncAttributesPacket decode(FriendlyByteBuf buf) {
            int size = Math.min(buf.readVarInt(), 65536); // 上限防恶意超大包
            java.util.Map<ResourceLocation, TamperAttributeData> map = new java.util.HashMap<>();
            for (int i = 0; i < size; i++) {
                String id = buf.readUtf(MAX_STRING_LENGTH);
                TamperAttributeData d = TamperAttributeData.read(buf);
                ResourceLocation rl = ResourceLocation.tryParse(id);
                if (rl != null) map.put(rl, d);
            }
            return new SyncAttributesPacket(map);
        }

        public static void handle(SyncAttributesPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() ->
                    TamperAttributeRegistry.getInstance().applySync(msg.entries));
            ctx.get().setPacketHandled(true);
        }
    }

    /** 服务端工具：向全服广播属性覆写表 */
    private static void broadcastAttributes(net.minecraft.server.MinecraftServer server) {
        if (server == null) return;
        SyncAttributesPacket packet = new SyncAttributesPacket(
                TamperAttributeRegistry.getInstance().getAll());
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            CHANNEL.sendTo(packet, p.connection.connection,
                    net.minecraftforge.network.NetworkDirection.PLAY_TO_CLIENT);
        }
    }
}
