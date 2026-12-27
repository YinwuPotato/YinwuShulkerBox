package io.yinwu.shulkerbox;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.EquipmentSlot;

final class SessionListener implements Listener {

    private final TransactionCoordinator coordinator;

    SessionListener(TransactionCoordinator coordinator) {
        this.coordinator = coordinator;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR) {
            return;
        }
        if (coordinator.hasSession(event.getPlayer())) {
            event.setCancelled(true);
            return;
        }
        EquipmentSlot hand = event.getHand() == EquipmentSlot.OFF_HAND ? EquipmentSlot.OFF_HAND : EquipmentSlot.HAND;
        ItemStack item = hand == EquipmentSlot.OFF_HAND
                ? event.getPlayer().getInventory().getItemInOffHand()
                : event.getPlayer().getInventory().getItemInMainHand();
        if (item == null) {
            return;
        }
        if (ShulkerItemAccess.isShulker(item) && coordinator.isRecovering(event.getPlayer())) {
            event.setCancelled(true);
            return;
        }
        if (coordinator.hasAnySessionToken(item)) {
            // 走到这里玩家一定没有活跃会话（上面已判），所以物品上的令牌是孤儿：清掉并提示，
            // 否则那个潜影盒会被永久锁死（右键永远被静默取消）。
            event.setCancelled(true);
            coordinator.clearStaleToken(event.getPlayer(), hand);
            return;
        }
        if (!ShulkerItemAccess.isShulker(item)) {
            return;
        }
        event.setCancelled(true);
        coordinator.open(event.getPlayer(), hand, item);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClose(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player) {
            coordinator.handleClose(player, event.getInventory());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        coordinator.handleClick(player, event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        coordinator.handleDrag(player, event);
    }

    /**
     * Q 丢物品时**不要**取消、也不要中止会话。
     *
     * <p>旧实现是 cancel + {@code abortForExternalEffect}（关闭界面 + 整包回滚）：玩家在界面上按 Q，
     * 物品被丢出后立刻回滚 → 表现为"UI 关闭、物品又回到背包"。现在直接放行，丢的是玩家真实背包里的东西，
     * 会话模型里的潜影盒内容不受影响（每次落库都会重新 capture 玩家背包）。
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        // 只记录，不拦截（真正把物品丢到地上的是原版）
        coordinator.onPlayerDrop(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent event) {
        if (coordinator.hasSession(event.getPlayer())) {
            event.setCancelled(true);
            coordinator.abortForExternalEffect(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(org.bukkit.event.entity.PlayerDeathEvent event) {
        coordinator.discardForDeath(event.getEntity());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuit(PlayerQuitEvent event) {
        PacketTrace.detach(event.getPlayer());
        coordinator.abortForExternalEffect(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        coordinator.abortForExternalEffect(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        coordinator.abortForExternalEffect(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        PacketTrace.attach(player);
        coordinator.recoverForPlayer(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onOpenInventory(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player && coordinator.hasSession(player)
                && !coordinator.ownsInventory(event.getInventory())) {
            coordinator.abortForExternalEffect(player);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        coordinator.abortForExternalEffect(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && coordinator.hasSession(player)) {
            coordinator.abortForExternalEffect(player);
        }
    }
}
