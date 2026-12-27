package io.yinwu.shulkerbox;

import net.kyori.adventure.text.Component;
import net.minecraft.network.protocol.game.ClientboundSetCursorItemPacket;
import net.minecraft.server.level.ServerPlayer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

final class TransactionCoordinator {

    private static final int SHULKER_SIZE = 27;
    private final JavaPlugin plugin;
    private final TransactionStore store;
    private final NamespacedKey sessionKey;
    private final Messages messages;
    private final ZoneId zoneId;
    private final Duration idleTimeout;
    private final int maxPersistenceRetries;
    // 不同玩家可在不同 Folia 区域同时操作，每个会话本身仍只在所属玩家的线程上修改。
    private final Map<UUID, VirtualSession> sessions = new ConcurrentHashMap<>();
    private final Map<UUID, String> pendingOpenRecords = new ConcurrentHashMap<>();
    private final Map<UUID, Object> recovering = new ConcurrentHashMap<>();

    TransactionCoordinator(JavaPlugin plugin, TransactionStore store, NamespacedKey sessionKey, Messages messages,
                           ZoneId zoneId, Duration idleTimeout, int maxPersistenceRetries) {
        this.plugin = plugin;
        this.store = store;
        this.sessionKey = sessionKey;
        this.messages = messages;
        this.zoneId = zoneId;
        this.idleTimeout = idleTimeout;
        this.maxPersistenceRetries = maxPersistenceRetries;
    }

    boolean hasSession(Player player) { return sessions.containsKey(player.getUniqueId()); }

    boolean hasAnySessionToken(ItemStack item) { return ShulkerItemAccess.token(item, sessionKey) != null; }

    boolean ownsInventory(Inventory inventory) { return inventory.getHolder() instanceof VirtualGuiHolder; }

    void listTransactions(int limit, int offset, Consumer<List<PersistedTransaction>> success,
                          Consumer<Throwable> failure) { store.list(limit, offset).whenComplete((value, error) -> {
        if (error == null) success.accept(value); else failure.accept(error);
    }); }

    void findTransaction(String id, Consumer<PersistedTransaction> success, Consumer<Throwable> failure) {
        store.find(id).whenComplete((value, error) -> { if (error == null) success.accept(value); else failure.accept(error); });
    }

    void resolveAdmin(String id, boolean complete, Consumer<String> success, Consumer<String> failure) {
        store.find(id).whenComplete((record, error) -> {
            if (error != null) { failure.accept("读取事务失败: " + rootMessage(error)); return; }
            if (record == null) { failure.accept("找不到事务记录。"); return; }
            Bukkit.getGlobalRegionScheduler().run(plugin, task -> {
                Player player = Bukkit.getPlayer(record.playerId());
                if (player == null) { failure.accept("玩家必须在线才能安全处理该事务。"); return; }
                schedule(player, () -> resolveAdminOnPlayer(player, record, complete, success, failure));
            });
        });
    }

    void open(Player player, EquipmentSlot hand, ItemStack clickedItem) {
        if (isRecovering(player) || hasSession(player) || pendingOpenRecords.containsKey(player.getUniqueId())) {
            player.sendMessage(messages.text("already-open"));
            return;
        }
        if (clickedItem == null || clickedItem.getAmount() != 1) { player.sendMessage(messages.text("stacked")); return; }
        ItemStack[] contents = ShulkerItemAccess.contents(clickedItem);
        if (contents == null) return;
        if (ShulkerItemAccess.containsShulker(contents)) { player.sendMessage(messages.text("nested")); return; }
        int sourceSlot = hand == EquipmentSlot.OFF_HAND ? PlayerInventorySnapshot.OFFHAND_SLOT : player.getInventory().getHeldItemSlot();
        PlayerInventorySnapshot original = PlayerInventorySnapshot.capture(player);
        ItemStack source = original.itemAt(sourceSlot);
        if (source == null || !source.isSimilar(clickedItem)) return;
        String id = RecoveryIds.create(zoneId);
        String token = UUID.randomUUID().toString();
        ItemStack marked = source.clone();
        ShulkerItemAccess.writeToken(marked, sessionKey, token);
        PlayerInventorySnapshot safe = original.withInventoryItem(sourceSlot, marked);
        try {
            byte[] snapshot = safe.encode();
            PersistedTransaction record = new PersistedTransaction(id, player.getUniqueId(), player.getName(), worldName(player), token,
                    sourceSlot, TransactionStore.snapshotFingerprint(snapshot), TransactionPhase.OPEN, snapshot, null,
                    System.currentTimeMillis(), System.currentTimeMillis(), null);
            pendingOpenRecords.put(player.getUniqueId(), id);
            store.create(record).whenComplete((unused, error) -> schedule(player,
                    () -> finishOpen(player, original, safe, contents, record, error)));
        } catch (IOException error) { player.sendMessage(messages.text("open-error")); }
    }

    void handleClick(Player player, InventoryClickEvent event) {
        VirtualSession session = sessions.get(player.getUniqueId());
        if (session == null || session.view != event.getView().getTopInventory()) return;
        // 上一次"交还原版执行"的结果还没读回（下一 tick 才读）：这期间一律不受理，
        // 否则新点击会拿还没更新的 session.contents 去 render，把原版刚改好的视图覆盖掉。
        if (session.syncPending) { event.setCancelled(true); return; }
        boolean alreadyCancelled = event.isCancelled();
        event.setCancelled(true);
        PacketTrace.log(player.getName() + " click type=" + event.getClick() + " raw=" + event.getRawSlot()
                + " slot=" + event.getSlot() + " saving=" + session.saving
                + " cursor=" + (session.cursor == null ? "empty" : session.cursor.getType() + "x" + session.cursor.getAmount()));
        session.lastActivityMillis = System.currentTimeMillis();
        if (event.getRawSlot() < 0) return;

        boolean top = event.getRawSlot() < SHULKER_SIZE;
        int bottomSlot = event.getRawSlot() - SHULKER_SIZE;
        boolean storageBottom = !top && bottomSlot >= 0 && bottomSlot < PlayerInventorySnapshot.STORAGE_SIZE;
        boolean ours = event.getClick() == ClickType.LEFT || event.getClick() == ClickType.RIGHT
                || event.getClick() == ClickType.SHIFT_LEFT || event.getClick() == ClickType.SHIFT_RIGHT;
        if (ours && (top || storageBottom)) {
            if (top) handleTopClick(player, session, event);
            else handleBottomClick(player, session, event);
            return;
        }
        // Q / Ctrl+Q（丢物品）：上半区是虚拟容器，原版会把“菜单第 N 格”当成真容器格去丢（丢错/丢空），
        // 所以上半区由插件按模型丢到地上；下半区（自己的背包）落到下面的 vanillaSafe → 交还原版。
        if (event.getClick() == ClickType.DROP || event.getClick() == ClickType.CONTROL_DROP) {
            if (top) {
                dropTopSlot(player, session, event);
                return;
            }
        }

        // 其余一律交给原版执行：数字键整堆交换、F 键换副手、双击收集、护甲/副手槽的装备与交换 —— 规则细节
        // 全部跟原版（包括护甲只收对应部位这类判断，API 里没有就得自己写），下一 tick 再把真实结果读回模型。
        if (alreadyCancelled || !vanillaSafe(player, event, top, bottomSlot, session)) {
            event.setCancelled(true);
            if (ShulkerItemAccess.isShulker(event.getCursor())) player.sendMessage(messages.text("nested"));
            return;
        }
        // 关键：把开头那一下 setCancelled(true) 还原，否则 CraftBukkit 会跳过原版点击（它只看 Result 是不是 DENY），
        // 原版什么都不会做、客户端预测随即被修正包弹回 —— 数字键/双击"回弹"就是这么来的。
        event.setCancelled(alreadyCancelled);
        session.syncPending = true;
        player.getScheduler().runDelayed(plugin, task -> syncFromView(player, session), null, 1L);
    }

    /**
     * 在原版交换前保护来源槽，并检查即将换进上半区的物品。交换后只重绘上半区无法还原另一端。
     * 其余不交给原版的类型（Q 丢弃、创造复制、窗口外点击）必须拦下 —— 它们和"放弃会话时整包回滚"
     * 叠加会变成复制（物品已丢到地上、快照里却还在）。
     */
    private boolean vanillaSafe(Player player, InventoryClickEvent event, boolean top, int bottomSlot, VirtualSession session) {
        int source = session.sourceSlot;
        // 菜单槽号 → 玩家背包索引：27..53（主背包）→ 9..35，54..62（快捷栏）→ 0..8。
        // 之前直接拿 bottomSlot 和 source 比，两者不是一个坐标系：盒子在主背包时判断会落在错格。
        int playerSlot = top || bottomSlot < 0 ? -1 : (bottomSlot < 27 ? bottomSlot + 9 : bottomSlot - 27);
        int hotbar = event.getHotbarButton();
        return switch (event.getClick()) {
            case NUMBER_KEY -> hotbar >= 0 && hotbar < PlayerInventorySnapshot.HOTBAR_SIZE
                    && hotbar != source && playerSlot != source
                    && (!top || !ShulkerItemAccess.isShulker(player.getInventory().getItem(hotbar)));
            case SWAP_OFFHAND -> source != PlayerInventorySnapshot.OFFHAND_SLOT && playerSlot != source
                    && (!top || !ShulkerItemAccess.isShulker(player.getInventory().getItemInOffHand()));
            case DOUBLE_CLICK -> !ShulkerItemAccess.isShulker(event.getCursor());
            // Q / Ctrl+Q 丢背包里的东西：只禁止丢“正在用的那个潜影盒”本身，其余交还原版
            case DROP, CONTROL_DROP -> source < 0 || playerSlot != source;
            case LEFT, RIGHT, SHIFT_LEFT, SHIFT_RIGHT -> false;   // 这三类由插件自己处理，走不到这里
            default -> false;
        };
    }

    /**
     * 拖拽（按住左/右键扫过多格，逐格放 1 个 / 均分）。
     * 不去重写原版那套分配算法：**放行让原版照常落地**，下一 tick 再把服务端真实结果
     * （顶格内容 + 玩家背包 + 光标）读回我们的模型并落库。
     * 之前这里直接 setCancelled(true)，客户端的拖拽预测被整个回退 —— 就是"均分会被退回"。
     */
    void handleDrag(Player player, InventoryDragEvent event) {
        VirtualSession session = sessions.get(player.getUniqueId());
        if (session == null || session.view != event.getView().getTopInventory()) return;
        if (session.syncPending) { event.setCancelled(true); return; }
        // 创造模式的拖拽是"克隆"，本插件不支持；光标拿着潜影盒时也不允许拖进盒子（禁止嵌套）
        if (player.getGameMode() == org.bukkit.GameMode.CREATIVE
                || ShulkerItemAccess.isShulker(event.getOldCursor()) || ShulkerItemAccess.isShulker(event.getCursor())) {
            event.setCancelled(true);
            if (ShulkerItemAccess.isShulker(event.getOldCursor())) player.sendMessage(messages.text("nested"));
            return;
        }
        session.syncPending = true;
        player.getScheduler().runDelayed(plugin, task -> syncFromView(player, session), null, 1L);
    }

    /** 把原版落地后的真实状态读回虚拟模型并落库（拖拽用）。 */
    private void syncFromView(Player player, VirtualSession session) {
        if (sessions.get(player.getUniqueId()) != session || session.view == null) { session.syncPending = false; return; }
        try {
            ItemStack[] fromView = normalizeContents(session.view.getContents());
            if (ShulkerItemAccess.containsShulker(fromView)) { render(session); syncCursor(player, session); return; }
            PlayerInventorySnapshot current = PlayerInventorySnapshot.capture(player);
            persistTransfer(player, session, current, fromView, current.cursor());
        } finally {
            session.syncPending = false;   // 读回结束（无论成功失败）都要解锁，否则会话会被永久卡住
        }
    }

    /** 复制并把"空"归一化成 null（Bukkit 的 getContents() 可能给 AIR 物品而不是 null）。 */
    private static ItemStack[] normalizeContents(ItemStack[] items) {
        ItemStack[] copy = new ItemStack[items.length];
        for (int index = 0; index < items.length; index++) {
            ItemStack item = items[index];
            copy[index] = (item == null || item.getType().isAir() || item.getAmount() <= 0) ? null : item;
        }
        return copy;
    }

    void handleClose(Player player, Inventory inventory) {
        VirtualSession session = sessions.get(player.getUniqueId());
        if (session == null || session.view != inventory || session.ignoreClose) return;
        // 有写入在飞或还有未落库的改动时不丢关闭：等写入落地后由 updateOpen 接着提交
        if (session.saving || session.dirty || session.syncPending) { session.closeRequested = true; return; }
        session.saving = true;
        PlayerInventorySnapshot target = targetSnapshot(player, session);
        beginClose(player, session, target, 0);
    }

    void abortForExternalEffect(Player player) {
        VirtualSession session = sessions.get(player.getUniqueId());
        if (session == null) {
            String pending = pendingOpenRecords.remove(player.getUniqueId());
            if (pending != null) deleteRecord(pending);
            return;
        }
        session.ignoreClose = true;
        if (session.view != null && player.getOpenInventory().getTopInventory() == session.view) player.closeInventory();
        PlayerInventorySnapshot safe = session.safeSnapshot;
        safe.apply(player);
        clearToken(player, session.token);
        deleteRecord(session.id);
        sessions.remove(player.getUniqueId(), session);
    }

    void closeAllForDisable() {
        for (String id : pendingOpenRecords.values()) deleteRecord(id);
        pendingOpenRecords.clear();
        recovering.clear();
        // 这里**不能**再遍历在线玩家做 abort：onDisable 跑在主线程，而 Player/Inventory 只能在各自区域线程访问
        // （Folia 系属违规）。未关闭的会话保留 OPEN 记录即可 —— 玩家下次进服时 recoverRecord 会恢复打开前状态
        // 并清掉令牌，语义与"关服时内存回滚"一致，且线程安全。
    }

    /**
     * 死亡：只放弃会话（清令牌 + 删记录 + 移除内存会话），**不**回写整份背包。
     * 掉落/重生由原版接管，此时回写会和原版的死亡结算抢同一份背包，可能多出一份带令牌的潜影盒。
     */
    void discardForDeath(Player player) {
        VirtualSession session = sessions.remove(player.getUniqueId());
        if (session == null) {
            String pending = pendingOpenRecords.remove(player.getUniqueId());
            if (pending != null) deleteRecord(pending);
            return;
        }
        session.ignoreClose = true;
        clearToken(player, session.token);
        deleteRecord(session.id);
    }

    /** 清掉物品上的孤儿令牌（没有活跃会话却还带着令牌的潜影盒），让它可以重新打开。 */
    void clearStaleToken(Player player, org.bukkit.inventory.EquipmentSlot hand) {
        int slot = hand == org.bukkit.inventory.EquipmentSlot.OFF_HAND ? PlayerInventorySnapshot.OFFHAND_SLOT : player.getInventory().getHeldItemSlot();
        ItemStack item = PlayerInventorySnapshot.capture(player).itemAt(slot);
        if (!hasAnySessionToken(item)) return;
        ShulkerItemAccess.clearToken(item, sessionKey);
        writePhysicalItem(player, slot, item);
        player.sendMessage(messages.text("stale-token"));
    }

    boolean isRecovering(Player player) {
        return recovering.containsKey(player.getUniqueId());
    }

    void recoverForPlayer(Player player) {
        UUID id = player.getUniqueId();
        Object request = new Object();
        recovering.put(id, request);
        Runnable release = () -> recovering.remove(id, request);
        try {
            store.findForPlayer(id).whenComplete((records, error) -> {
                if (error != null) {
                    release.run();
                    plugin.getLogger().warning("读取潜影盒事务失败 " + rootMessage(error));
                    return;
                }
                // 玩家退出、调度拒绝或重新登录时只释放当前请求，不能解锁下一次查询。
                boolean queued = player.getScheduler().execute(plugin, () -> {
                    if (recovering.get(id) != request) return;
                    try {
                        if (!player.isOnline()) return;
                        for (PersistedTransaction record : records) recoverRecord(player, record, false);
                    } finally {
                        release.run();
                    }
                }, release, 1L);
                if (!queued) release.run();
            }).exceptionally(error -> {
                release.run();
                plugin.getLogger().warning("调度潜影盒恢复失败 " + rootMessage(error));
                return null;
            });
        } catch (RuntimeException error) {
            release.run();
            throw error;
        }
    }

    private void finishOpen(Player player, PlayerInventorySnapshot original, PlayerInventorySnapshot safe,
                            ItemStack[] contents, PersistedTransaction record, Throwable error) {
        // 旧请求可能已中止，不能移除随后发起的请求或重新打开已取消的盒子。
        if (!pendingOpenRecords.remove(player.getUniqueId(), record.id())) return;
        if (error != null || hasSession(player) || !PlayerInventorySnapshot.capture(player).sameContents(original)) { deleteRecord(record.id()); return; }
        writePhysicalItem(player, record.sourceSlot(), safe.itemAt(record.sourceSlot()));
        VirtualSession session = new VirtualSession(record.id(), record.token(), record.sourceSlot(),
                displayName(safe.itemAt(record.sourceSlot())), original, contents, safe);
        sessions.put(player.getUniqueId(), session);
        openView(player, session);
        scheduleTimeout(player, session);
    }

    /**
     * 潜影盒那一侧按 Q 丢物品：从**会话模型**里扣掉，再在玩家位置生成掉落物。
     *
     * <p>为什么不能交还原版：上半区是虚拟容器（{@code VirtualInventory}），原版会把"菜单第 N 格"
     * 当成真的容器格去丢，丢出来的是别的东西甚至什么都没有。
     *
     * <p>Q = 1 个；Ctrl+Q 或右键 THROW = 整堆。Folia 下当前就在玩家自己的区域线程上，可以直接丢。
     */
    private void dropTopSlot(Player player, VirtualSession session, InventoryClickEvent event) {
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= SHULKER_SIZE) {
            return;
        }
        ItemStack item = session.contents[slot];
        if (item == null) {
            return;
        }
        boolean wholeStack = event.isRightClick() || event.getClick() == ClickType.CONTROL_DROP;
        int amount = wholeStack ? item.getAmount() : Math.min(1, item.getAmount());
        ItemStack dropped = withAmount(item, amount);
        if (dropped == null) {
            return;
        }
        session.contents[slot] = withRemaining(item, item.getAmount() - amount);
        try {
            var droppedEntity = player.getWorld().dropItem(player.getEyeLocation(), dropped.clone());
            droppedEntity.setVelocity(player.getLocation().getDirection().multiply(0.3D));
        } catch (Throwable throwable) {
            PacketTrace.log("丢出潜影盒物品失败: " + throwable);
        }
        persistTransfer(player, session, PlayerInventorySnapshot.capture(player), session.contents, session.cursor);
        render(session);
    }

    /** 玩家按 Q 丢了东西：会话还在就把界面内容重绘一次，保证模型/视图一致（不做回滚）。 */
    void onPlayerDrop(Player player) {
        VirtualSession session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        session.lastActivityMillis = System.currentTimeMillis();
        render(session);
    }

    private void handleTopClick(Player player, VirtualSession session, InventoryClickEvent event) {
        int slot = event.getRawSlot();
        if (event.getClick() == ClickType.SHIFT_LEFT || event.getClick() == ClickType.SHIFT_RIGHT) { transferToFirstPlayerSlot(player, session, slot); return; }
        if (event.getClick() == ClickType.LEFT) clickTop(session, slot, false);
        else if (event.getClick() == ClickType.RIGHT) clickTop(session, slot, true);
        else return;
        render(session); syncCursor(player, session);
    }

    private void handleBottomClick(Player player, VirtualSession session, InventoryClickEvent event) {
        int slot = event.getSlot();
        if (slot < 0 || slot >= PlayerInventorySnapshot.STORAGE_SIZE || slot == session.sourceSlot) return;
        if (event.getClick() == ClickType.SHIFT_LEFT || event.getClick() == ClickType.SHIFT_RIGHT) { transferToShulker(player, session, slot); return; }
        if (event.getClick() != ClickType.LEFT && event.getClick() != ClickType.RIGHT) return;
        ItemStack[] contents = copy(session.contents);
        PlayerInventorySnapshot current = PlayerInventorySnapshot.capture(player);
        ItemStack physical = current.itemAt(slot);
        ItemStack cursor = session.cursor;
        ItemStack nextSlot = physical;
        ItemStack nextCursor = cursor;
        if (event.getClick() == ClickType.LEFT) {
            if (cursor == null) { nextCursor = physical; nextSlot = null; }
            else if (physical == null) { nextSlot = cursor; nextCursor = null; }
            else if (physical.isSimilar(cursor) && physical.getAmount() < physical.getMaxStackSize()) {
                int amount = Math.min(cursor.getAmount(), physical.getMaxStackSize() - physical.getAmount());
                nextSlot = withAmount(physical, physical.getAmount() + amount); nextCursor = withRemaining(cursor, cursor.getAmount() - amount);
            } else { nextSlot = cursor; nextCursor = physical; }
        } else {
            if (cursor == null && physical != null) { int amount = (physical.getAmount() + 1) / 2; nextCursor = withAmount(physical, amount); nextSlot = withRemaining(physical, physical.getAmount() - amount); }
            else if (cursor != null && (physical == null || physical.isSimilar(cursor))) { int amount = physical == null ? 0 : physical.getAmount(); if (amount < cursor.getMaxStackSize()) { nextSlot = withAmount(cursor, amount + 1); nextCursor = withRemaining(cursor, cursor.getAmount() - 1); } }
        }
        PlayerInventorySnapshot target = current.withInventoryItem(slot, nextSlot).withCursor(nextCursor);
        persistTransfer(player, session, target, contents, nextCursor);
    }

    private void clickTop(VirtualSession session, int slot, boolean right) {
        ItemStack item = session.contents[slot];
        PacketTrace.log("  clickTop slot=" + slot + " right=" + right + " slotItem=" + (item == null ? "empty" : item.getType() + "x" + item.getAmount())
                + " cursor=" + (session.cursor == null ? "empty" : session.cursor.getType() + "x" + session.cursor.getAmount()));
        if (session.cursor == null) { if (item == null) { PacketTrace.log("  -> 分支:光标空且该格空，什么都不做"); return; } int amount = right ? (item.getAmount() + 1) / 2 : item.getAmount(); session.cursor = withAmount(item, amount); session.contents[slot] = withRemaining(item, item.getAmount() - amount); PacketTrace.log("  -> 分支:光标空，拿起 " + amount + " 个"); return; }
        if (ShulkerItemAccess.isShulker(session.cursor)) { PacketTrace.log("  -> 分支:光标是潜影盒，拒绝"); return; }
        if (item == null) { session.contents[slot] = right ? withAmount(session.cursor, 1) : session.cursor; session.cursor = right ? withRemaining(session.cursor, session.cursor.getAmount() - 1) : null; PacketTrace.log("  -> 分支:该格空，放下物品"); return; }
        if (!item.isSimilar(session.cursor) || item.getAmount() >= item.getMaxStackSize()) { if (!right) { session.contents[slot] = session.cursor; session.cursor = item; } PacketTrace.log("  -> 分支:光标物品与该格不相似或该格已满，"
                + (right ? "右键不处理（原版行为）" : "左键交换")); return; }
        int amount = right ? 1 : Math.min(session.cursor.getAmount(), item.getMaxStackSize() - item.getAmount());
        session.contents[slot] = withAmount(item, item.getAmount() + amount); session.cursor = withRemaining(session.cursor, session.cursor.getAmount() - amount);
        PacketTrace.log("  -> 分支:并入同类堆 " + amount + " 个");
    }

    private void transferToPlayer(Player player, VirtualSession session, int topSlot, int playerSlot) {
        if (playerSlot < 0 || playerSlot >= PlayerInventorySnapshot.INVENTORY_SIZE || playerSlot == session.sourceSlot) return;
        ItemStack top = session.contents[topSlot];
        PlayerInventorySnapshot current = PlayerInventorySnapshot.capture(player);
        ItemStack destination = current.itemAt(playerSlot);
        if (top == null || (destination != null && (!destination.isSimilar(top) || destination.getAmount() >= destination.getMaxStackSize()))) return;
        int amount = destination == null ? top.getAmount() : Math.min(top.getAmount(), destination.getMaxStackSize() - destination.getAmount());
        ItemStack[] contents = copy(session.contents);
        contents[topSlot] = withRemaining(top, top.getAmount() - amount);
        persistTransfer(player, session, current.withInventoryItem(playerSlot, destination == null ? withAmount(top, amount) : withAmount(destination, destination.getAmount() + amount)), contents, session.cursor);
    }

    /**
     * 潜影盒 → 背包（Shift 左/右键）：顺序必须与原版一致，否则客户端会先把物品画在它预测的格子、
     * 再被服务端挪到另一个格子（表现为"闪一下才落位"）。原版对 3 行箱子走的是
     * moveItemStackTo(27, 63, reverse=true)：快捷栏倒序（9→1）再主背包倒序（36→10），
     * 每一段都是"先并入同类未满堆，再找空位"；护甲与副手不参与。
     */
    private void transferToFirstPlayerSlot(Player player, VirtualSession session, int topSlot) {
        ItemStack top = session.contents[topSlot];
        if (top == null) return;
        PlayerInventorySnapshot current = PlayerInventorySnapshot.capture(player);
        ItemStack[] contents = copy(session.contents);
        PlayerInventorySnapshot updated = current;
        int remaining = top.getAmount();

        // 与原版 moveItemStackTo(27, 63, reverse=true) 一致：先并入所有同类未满堆（快捷栏倒序 → 主背包倒序），
        // 再把剩余放进第一个空位。以前只挑一个目标格，导致"背包里已有 32 个时只搬 32 个"。
        for (int pass = 0; pass < 2 && remaining > 0; pass++) {
            for (int index : playerSlotOrder()) {
                if (remaining <= 0) break;
                if (index == session.sourceSlot) continue;
                ItemStack existing = updated.itemAt(index);
                if (pass == 0) {
                    if (!canMerge(existing, top)) continue;
                    int moved = Math.min(remaining, existing.getMaxStackSize() - existing.getAmount());
                    updated = updated.withInventoryItem(index, withAmount(existing, existing.getAmount() + moved));
                    remaining -= moved;
                } else {
                    if (existing != null) continue;
                    int moved = Math.min(top.getMaxStackSize(), remaining);
                    updated = updated.withInventoryItem(index, withAmount(top, moved));
                    remaining -= moved;
                }
            }
        }
        if (remaining == top.getAmount()) return;
        contents[topSlot] = withRemaining(top, remaining);
        persistTransfer(player, session, updated, contents, session.cursor);
    }

    /** 与原版箱子 shift 转移一致的分销顺序：快捷栏倒序（8→0）再主背包倒序（35→9）。 */
    private static int[] playerSlotOrder() {
        int[] order = new int[PlayerInventorySnapshot.STORAGE_SIZE];
        int cursor = 0;
        for (int index = PlayerInventorySnapshot.HOTBAR_SIZE - 1; index >= 0; index--) order[cursor++] = index;
        for (int index = PlayerInventorySnapshot.STORAGE_SIZE - 1; index >= PlayerInventorySnapshot.HOTBAR_SIZE; index--) order[cursor++] = index;
        return order;
    }
    private int quickMoveTarget(PlayerInventorySnapshot snapshot, ItemStack item, int sourceSlot) {
        for (int index = PlayerInventorySnapshot.HOTBAR_SIZE - 1; index >= 0; index--) {
            if (index != sourceSlot && canMerge(snapshot.itemAt(index), item)) return index;
        }
        for (int index = PlayerInventorySnapshot.STORAGE_SIZE - 1; index >= PlayerInventorySnapshot.HOTBAR_SIZE; index--) {
            if (index != sourceSlot && canMerge(snapshot.itemAt(index), item)) return index;
        }
        for (int index = PlayerInventorySnapshot.HOTBAR_SIZE - 1; index >= 0; index--) {
            if (index != sourceSlot && snapshot.itemAt(index) == null) return index;
        }
        for (int index = PlayerInventorySnapshot.STORAGE_SIZE - 1; index >= PlayerInventorySnapshot.HOTBAR_SIZE; index--) {
            if (index != sourceSlot && snapshot.itemAt(index) == null) return index;
        }
        return -1;
    }

    private static boolean canMerge(ItemStack destination, ItemStack item) {
        return destination != null && destination.isSimilar(item) && destination.getAmount() < destination.getMaxStackSize();
    }

    /**
     * 背包 → 潜影盒（Shift 左/右键）：原版对 3 行箱子走 moveItemStackTo(0, 27, false)，
     * 正序先并入同类未满堆、再找空位。潜影盒本身不能塞进潜影盒。
     */
    private void transferToShulker(Player player, VirtualSession session, int playerSlot) {
        PlayerInventorySnapshot current = PlayerInventorySnapshot.capture(player);
        ItemStack source = current.itemAt(playerSlot);
        if (source == null) return;
        if (ShulkerItemAccess.isShulker(source)) { player.sendMessage(messages.text("nested")); return; }
        ItemStack[] contents = copy(session.contents);
        int remaining = source.getAmount();
        for (int index = 0; index < SHULKER_SIZE && remaining > 0; index++) {
            ItemStack target = contents[index];
            if (target == null || !target.isSimilar(source)) continue;
            int space = target.getMaxStackSize() - target.getAmount();
            if (space <= 0) continue;
            int moved = Math.min(space, remaining);
            contents[index] = withAmount(target, target.getAmount() + moved);
            remaining -= moved;
        }
        for (int index = 0; index < SHULKER_SIZE && remaining > 0; index++) {
            if (contents[index] != null) continue;
            int moved = Math.min(source.getMaxStackSize(), remaining);
            contents[index] = withAmount(source, moved);
            remaining -= moved;
        }
        if (remaining == source.getAmount()) return;
        persistTransfer(player, session, current.withInventoryItem(playerSlot, withRemaining(source, remaining)), contents, session.cursor);
    }

    private void persistTransfer(Player player, VirtualSession session, PlayerInventorySnapshot playerState, ItemStack[] contents, ItemStack cursor) {
        try {
            PlayerInventorySnapshot safe = withShulkerContents(playerState, session.sourceSlot, contents, session.token, true, cursor);
            byte[] encoded = safe.encode();
            PacketTrace.log("persist box:" + PacketTrace.box(contents) + " cursor=" + (cursor == null ? "empty" : cursor.getType()));
            if (!session.dirty) session.pendingPrevious = session.safeSnapshot;
            session.safeSnapshot = safe;
            session.contents = copy(contents);
            session.cursor = copy(cursor);
            session.pendingEncoded = encoded;
            session.dirty = true;
            // 顺序要紧：render 只改服务端、不发包；而 safe.apply 里的 Player.updateInventory() 是
            // containerMenu.sendAllDataToRemote()，会把当前打开的界面整包重发。必须先让虚拟盒到位再 apply，
            // 这一包才携带完整最终状态；否则客户端会先看到"物品同时在盒子和背包里"（搬一次闪一次）。
            render(session);
            safe.apply(player);
            // 点击绝不丢弃：数据库写入在飞时只置脏标记，写完由 updateOpen 补写最新状态（写合并）。
            if (!session.saving) {
                session.saving = true;
                updateOpen(player, session, 0);
            }
        } catch (IOException | IllegalStateException error) { player.sendMessage(messages.text("commit-error")); }
    }

    private void updateOpen(Player player, VirtualSession session, int attempt) {
        if (sessions.get(player.getUniqueId()) != session || session.ignoreClose) return;
        byte[] encoded = session.pendingEncoded;
        session.dirty = false;
        store.updateOpenSnapshot(session.id, encoded, player.getName(), worldName(player), System.currentTimeMillis()).whenComplete((unused, error) -> schedule(player, () -> {
            if (error != null) {
                if (sessions.get(player.getUniqueId()) != session) { session.saving = false; return; }
                if (attempt + 1 < maxPersistenceRetries) { player.getScheduler().runDelayed(plugin, task -> updateOpen(player, session, attempt + 1), null, 10L); return; }
                session.saving = false;
                session.dirty = false;
                if (sessions.get(player.getUniqueId()) != session) return;
                PlayerInventorySnapshot previous = session.pendingPrevious;
                if (previous == null) { player.sendMessage(messages.text("commit-error")); return; }
                // 持久化彻底失败：运行态回滚到这批改动之前已持久化的状态，避免与崩溃恢复结果不一致
                session.safeSnapshot = previous;
                session.contents = boxContents(previous, session.sourceSlot);
                session.cursor = previous.cursor();
                render(session);
                previous.apply(player);
                player.sendMessage(messages.text("commit-error"));
                return;
            }
            session.saving = false;
            if (sessions.get(player.getUniqueId()) != session) return;
            if (session.dirty) { session.saving = true; updateOpen(player, session, 0); return; }
            if (session.closeRequested) { session.closeRequested = false; handleClose(player, session.view); }
        }));
    }

    private void deleteRecord(String id) {
        store.delete(id).whenComplete((unused, error) -> {
            if (error != null) plugin.getLogger().warning("删除事务记录失败 " + id + ": " + rootMessage(error));
        });
    }

    private ItemStack[] boxContents(PlayerInventorySnapshot snapshot, int sourceSlot) {
        ItemStack[] restored = ShulkerItemAccess.contents(snapshot.itemAt(sourceSlot));
        return restored == null ? new ItemStack[SHULKER_SIZE] : restored;
    }

    private void beginClose(Player player, VirtualSession session, PlayerInventorySnapshot target, int attempt) {
        if (sessions.get(player.getUniqueId()) != session || session.ignoreClose) return;
        try {
            byte[] encoded = target.encode();
            store.beginCommit(session.id, encoded, player.getName(), worldName(player), System.currentTimeMillis()).whenComplete((unused, error) -> schedule(player, () -> {
                // 提交期间可能已拾取、传送、死亡或开始了新会话，不能用旧快照覆盖当前背包。
                if (sessions.get(player.getUniqueId()) != session || session.ignoreClose) return;
                if (error != null) {
                    if (attempt + 1 < maxPersistenceRetries) { player.getScheduler().runDelayed(plugin, task -> beginClose(player, session, target, attempt + 1), null, 10L); return; }
                    session.saving = false; reopen(player, session); player.sendMessage(messages.text("commit-error")); return;
                }
                target.apply(player);
                deleteRecord(session.id);
                session.ignoreClose = true;
                sessions.remove(player.getUniqueId(), session);
                if (player.getOpenInventory().getTopInventory() == session.view) player.closeInventory();
            }));
        } catch (IOException | IllegalStateException error) { session.saving = false; reopen(player, session); player.sendMessage(messages.text("commit-error")); }
    }

    private PlayerInventorySnapshot targetSnapshot(Player player, VirtualSession session) { return withShulkerContents(PlayerInventorySnapshot.capture(player), session.sourceSlot, session.contents, session.token, false, session.cursor); }

    private PlayerInventorySnapshot withShulkerContents(PlayerInventorySnapshot snapshot, int sourceSlot, ItemStack[] contents, String token, boolean keepToken, ItemStack cursor) {
        ItemStack source = snapshot.itemAt(sourceSlot);
        if (source == null || !ShulkerItemAccess.replaceContents(source, copy(contents))) throw new IllegalStateException("源潜影盒不可用");
        if (keepToken) ShulkerItemAccess.writeToken(source, sessionKey, token); else ShulkerItemAccess.clearToken(source, sessionKey);
        return snapshot.withInventoryItem(sourceSlot, source).withCursor(cursor);
    }

    private void openView(Player player, VirtualSession session) { session.view = Bukkit.createInventory(new VirtualGuiHolder(player.getUniqueId()), SHULKER_SIZE, Component.text(session.shulkerName)); render(session); player.openInventory(session.view); syncCursor(player, session); }
    private void reopen(Player player, VirtualSession session) { openView(player, session); }
    private void render(VirtualSession session) { session.view.setContents(copy(session.contents)); }
    /**
     * 同步鼠标光标到客户端。{@code Player#setItemOnCursor} 只改服务端、不发包，而客户端的光标完全靠它自己的
     * 预测显示；一旦有分歧就永远掰不回来（之后右键取一半会因为"服务端光标里还攥着别的东西"被判为不相似而
     * 什么都不做，看起来就是"被拒绝"）。所以这里按原版 {@code ContainerSynchronizer} 的做法补发 carried 包
     * （26.3 的专用包 `ClientboundSetCursorItemPacket`；用老式 `ContainerSetSlot(-1, …)` 会把客户端打成"网络协议错误"直接踢下线）。
     */
    private void syncCursor(Player player, VirtualSession session) {
        ItemStack cursor = copy(session.cursor);
        player.setItemOnCursor(cursor);
        ServerPlayer handle = ((CraftPlayer) player).getHandle();
        handle.connection.send(new ClientboundSetCursorItemPacket(CraftItemStack.asNMSCopy(cursor)));
    }
    private void scheduleTimeout(Player player, VirtualSession session) { player.getScheduler().runDelayed(plugin, task -> { if (sessions.get(player.getUniqueId()) != session) return; if (!session.saving && System.currentTimeMillis() - session.lastActivityMillis >= idleTimeout.toMillis()) { abortForExternalEffect(player); player.sendMessage(messages.text("timeout")); return; } scheduleTimeout(player, session); }, null, 200L); }

    // 即使旧版本记录的指纹仍指向最初的背包，也只和最近一次已落盘快照逐槽比较。
    private boolean recoverRecord(Player player, PersistedTransaction record, boolean abort) {
        if (record.phase() == TransactionPhase.PENDING) {
            player.sendMessage(messages.text("recovery-pending"));
            return false;
        }
        try {
            boolean committing = record.phase() == TransactionPhase.COMMITTING;
            if (!committing && record.phase() != TransactionPhase.OPEN) return false;
            byte[] bytes = record.originalSnapshot();
            if (bytes == null || (record.expectedFingerprint().startsWith("full:")
                    && !record.expectedFingerprint().equals(TransactionStore.snapshotFingerprint(bytes)))) {
                return deferRecovery(player, record, "已保存的快照与指纹不符");
            }
            PlayerInventorySnapshot saved = PlayerInventorySnapshot.decode(bytes);
            PlayerInventorySnapshot current = PlayerInventorySnapshot.capture(player);
            PlayerInventorySnapshot target = null;
            if (committing) {
                if (record.targetSnapshot() == null) return deferRecovery(player, record, "缺少提交快照");
                target = PlayerInventorySnapshot.decode(record.targetSnapshot());
                if (current.sameContents(target)) {
                    deleteRecord(record.id()); // 已经完成，绝不再发一次物品。
                    return true;
                }
            }
            List<Integer> slots = tokenSlots(player, record.token());
            if (!committing && slots.isEmpty()) {
                // 可能在写入令牌前断线。玩家背包保持原样。
                deleteRecord(record.id());
                return true;
            }
            if (slots.size() != 1 || slots.getFirst() != record.sourceSlot() || !current.sameContents(saved)) {
                return deferRecovery(player, record, "来源槽、背包或光标已变化，需人工核对");
            }
            if (committing && !abort) {
                target.apply(player);
                player.sendMessage(messages.text("recovery-committed"));
            } else {
                // 背包已与安全快照一致，仅解除令牌。管理员 abort 不得执行提交。
                clearToken(player, record.token());
                player.sendMessage(messages.text("recovery-aborted"));
            }
            deleteRecord(record.id());
            return true;
        } catch (IOException | ClassNotFoundException | IllegalArgumentException error) {
            return deferRecovery(player, record, "无法读取恢复数据");
        }
    }

    private boolean deferRecovery(Player player, PersistedTransaction record, String reason) {
        store.markPending(record.id(), reason, System.currentTimeMillis()).whenComplete((unused, error) -> {
            if (error != null) plugin.getLogger().warning("标记待核对事务失败 " + record.id() + " " + rootMessage(error));
        });
        player.sendMessage(messages.text("recovery-pending"));
        return false;
    }

    private void resolveAdminOnPlayer(Player player, PersistedTransaction record, boolean complete, Consumer<String> success, Consumer<String> failure) {
        if (isRecovering(player) || hasSession(player) || pendingOpenRecords.containsKey(player.getUniqueId())) {
            failure.accept("玩家正在使用潜影盒，请关闭后重试。");
            return;
        }
        if (record.phase() == TransactionPhase.PENDING) {
            if (complete) { failure.accept("PENDING 记录无法 complete（已无法确定目标状态），请用 abort 解除锁定。"); return; }
            clearToken(player, record.token());
            deleteRecord(record.id());
            success.accept("已清除 PENDING 记录与令牌（物品保持原样，请人工核对）: " + record.id());
            return;
        }
        if (complete && record.phase() != TransactionPhase.COMMITTING) { failure.accept("仅 COMMITTING 可 complete。"); return; }
        if (recoverRecord(player, record, !complete)) success.accept("事务已处理: " + record.id());
        else failure.accept("未改写背包，请核对事务: " + record.id());
    }
    /**
     * 清掉会话令牌。不只看预期槽位，而是全背包找同一令牌：潜影盒若被外部挪到别的槽位，
     * 只清原槽位会留下"令牌还在、记录已删"的孤儿状态，那个盒子就再也打不开了（永久锁死）。
     */
    private void clearToken(Player player, String token) {
        for (int index : tokenSlots(player, token)) {
            ItemStack item = PlayerInventorySnapshot.capture(player).itemAt(index);
            if (item == null) continue;
            ShulkerItemAccess.clearToken(item, sessionKey);
            writePhysicalItem(player, index, item);
        }
    }
    private List<Integer> tokenSlots(Player player, String token) { PlayerInventorySnapshot state = PlayerInventorySnapshot.capture(player); List<Integer> slots = new ArrayList<>(); for (int index = 0; index < PlayerInventorySnapshot.INVENTORY_SIZE; index++) if (token.equals(ShulkerItemAccess.token(state.itemAt(index), sessionKey))) slots.add(index); return slots; }

    private void writePhysicalItem(Player player, int slot, ItemStack item) { if (slot < PlayerInventorySnapshot.STORAGE_SIZE) player.getInventory().setItem(slot, item); else if (slot == PlayerInventorySnapshot.OFFHAND_SLOT) player.getInventory().setItemInOffHand(item); else { ItemStack[] armor = player.getInventory().getArmorContents(); armor[slot - PlayerInventorySnapshot.ARMOR_START] = item; player.getInventory().setArmorContents(armor); } }
    private String worldName(Player player) { return player.getWorld().getName(); }
    private String displayName(ItemStack item) { ItemMeta meta = item.getItemMeta(); return meta.hasDisplayName() ? meta.getDisplayName() : "潜影盒"; }
    private void schedule(Player player, Runnable action) { player.getScheduler().run(plugin, task -> action.run(), null); }
    private static ItemStack copy(ItemStack item) { return item == null ? null : item.clone(); }
    private static ItemStack[] copy(ItemStack[] items) { ItemStack[] copied = new ItemStack[items.length]; for (int index = 0; index < items.length; index++) copied[index] = copy(items[index]); return copied; }
    private static ItemStack withAmount(ItemStack item, int amount) { if (item == null || amount <= 0) return null; ItemStack result = item.clone(); result.setAmount(amount); return result; }
    private static ItemStack withRemaining(ItemStack item, int amount) { return withAmount(item, amount); }
    private static String rootMessage(Throwable error) { Throwable current = error; while (current.getCause() != null) current = current.getCause(); return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage(); }
}
