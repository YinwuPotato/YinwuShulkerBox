package io.yinwu.shulkerbox;

import org.bukkit.block.ShulkerBox;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.persistence.PersistentDataType;

final class ShulkerItemAccess {

    private ShulkerItemAccess() {
    }

    static boolean isShulker(ItemStack item) {
        return item != null && item.getType().name().endsWith("SHULKER_BOX");
    }

    static ItemStack[] contents(ItemStack item) {
        if (!isShulker(item) || !(item.getItemMeta() instanceof BlockStateMeta meta)
                || !(meta.getBlockState() instanceof ShulkerBox shulkerBox)) {
            return null;
        }
        return copy(shulkerBox.getInventory().getContents());
    }

    static boolean replaceContents(ItemStack item, ItemStack[] contents) {
        if (!isShulker(item) || contents.length != 27 || containsShulker(contents)
                || !(item.getItemMeta() instanceof BlockStateMeta meta)
                || !(meta.getBlockState() instanceof ShulkerBox shulkerBox)) {
            return false;
        }
        shulkerBox.getInventory().setContents(copy(contents));
        meta.setBlockState(shulkerBox);
        item.setItemMeta(meta);
        return true;
    }

    static String token(ItemStack item, org.bukkit.NamespacedKey key) {
        if (item == null || !(item.getItemMeta() instanceof BlockStateMeta meta)) {
            return null;
        }
        return meta.getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    static void writeToken(ItemStack item, org.bukkit.NamespacedKey key, String token) {
        BlockStateMeta meta = (BlockStateMeta) item.getItemMeta();
        meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, token);
        item.setItemMeta(meta);
    }

    static void clearToken(ItemStack item, org.bukkit.NamespacedKey key) {
        if (item == null || !(item.getItemMeta() instanceof BlockStateMeta meta)) {
            return;
        }
        meta.getPersistentDataContainer().remove(key);
        item.setItemMeta(meta);
    }

    static boolean containsShulker(ItemStack[] items) {
        for (ItemStack item : items) {
            if (isShulker(item)) {
                return true;
            }
        }
        return false;
    }

    /** 复制并把"空"归一化成 null：Bukkit 有些取物品的接口空手/空格给的是 AIR、数量 0 的 ItemStack。 */
    private static ItemStack[] copy(ItemStack[] items) {
        ItemStack[] copy = new ItemStack[items.length];
        for (int index = 0; index < items.length; index++) {
            ItemStack item = items[index];
            copy[index] = (item == null || item.getType().isAir() || item.getAmount() <= 0) ? null : item.clone();
        }
        return copy;
    }
}
