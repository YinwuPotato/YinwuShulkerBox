package io.yinwu.shulkerbox;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

final class VirtualSession {

    final String id;
    final String token;
    final int sourceSlot;
    final String shulkerName;
    final PlayerInventorySnapshot originalSnapshot;
    ItemStack[] contents;
    ItemStack cursor;
    PlayerInventorySnapshot safeSnapshot;
    Inventory view;
    boolean saving;
    /** 有比正在写入的那笔更新的状态待写（写合并用，点击永不因 saving 被丢弃）。 */
    boolean dirty;
    /** 最新待写入的 OPEN 快照。 */
    byte[] pendingEncoded;
    /** 这批未落库改动之前的快照，供持久化彻底失败时回滚。 */
    PlayerInventorySnapshot pendingPrevious;
    /** 有一次"交还原版执行"的结果还没读回模型（这期间的点击/拖拽必须拒掉，否则会拿旧内容覆盖视图）。 */
    boolean syncPending;
    /** 写入落地后要执行的关闭提交。 */
    boolean closeRequested;
    boolean ignoreClose;
    long lastActivityMillis;

    VirtualSession(String id, String token, int sourceSlot, String shulkerName,
                   PlayerInventorySnapshot originalSnapshot, ItemStack[] contents,
                   PlayerInventorySnapshot safeSnapshot) {
        this.id = id;
        this.token = token;
        this.sourceSlot = sourceSlot;
        this.shulkerName = shulkerName;
        this.originalSnapshot = originalSnapshot;
        this.contents = copy(contents);
        this.cursor = safeSnapshot.cursor();
        this.safeSnapshot = safeSnapshot;
        this.lastActivityMillis = System.currentTimeMillis();
    }

    private static ItemStack[] copy(ItemStack[] items) {
        ItemStack[] copied = new ItemStack[items.length];
        for (int index = 0; index < items.length; index++) {
            copied[index] = items[index] == null ? null : items[index].clone();
        }
        return copied;
    }
}
