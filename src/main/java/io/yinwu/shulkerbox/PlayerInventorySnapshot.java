package io.yinwu.shulkerbox;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

final class PlayerInventorySnapshot {

    static final int STORAGE_SIZE = 36;
    static final int HOTBAR_SIZE = 9;
    static final int ARMOR_START = 36;
    static final int OFFHAND_SLOT = 40;
    static final int INVENTORY_SIZE = 41;

    private final ItemStack[] inventoryItems;
    private final ItemStack cursor;

    PlayerInventorySnapshot(ItemStack[] inventoryItems, ItemStack cursor) {
        if (inventoryItems.length != INVENTORY_SIZE) {
            throw new IllegalArgumentException("Expected " + INVENTORY_SIZE + " player inventory items");
        }
        this.inventoryItems = copyItems(inventoryItems);
        this.cursor = copyItem(cursor);
    }

    static PlayerInventorySnapshot capture(Player player) {
        ItemStack[] items = new ItemStack[INVENTORY_SIZE];
        System.arraycopy(player.getInventory().getStorageContents(), 0, items, 0, STORAGE_SIZE);
        System.arraycopy(player.getInventory().getArmorContents(), 0, items, ARMOR_START, 4);
        items[OFFHAND_SLOT] = player.getInventory().getItemInOffHand();
        return new PlayerInventorySnapshot(items, player.getItemOnCursor());
    }

    static PlayerInventorySnapshot decode(byte[] bytes) throws IOException, ClassNotFoundException {
        ItemStack[] allItems = ItemStackCodec.decode(bytes);
        if (allItems.length != INVENTORY_SIZE + 1) {
            throw new IOException("Invalid player transaction snapshot length: " + allItems.length);
        }
        return new PlayerInventorySnapshot(Arrays.copyOf(allItems, INVENTORY_SIZE), allItems[INVENTORY_SIZE]);
    }

    byte[] encode() throws IOException {
        ItemStack[] allItems = Arrays.copyOf(inventoryItems, INVENTORY_SIZE + 1);
        allItems[INVENTORY_SIZE] = cursor;
        return ItemStackCodec.encode(allItems);
    }

    String inventoryFingerprint() throws IOException {
        byte[] encoded = ItemStackCodec.encode(inventoryItems);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(encoded);
            StringBuilder text = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                text.append(String.format("%02x", value));
            }
            return text.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime", exception);
        }
    }

    PlayerInventorySnapshot withInventoryItem(int index, ItemStack item) {
        ItemStack[] copy = inventoryItems();
        copy[index] = copyItem(item);
        return new PlayerInventorySnapshot(copy, cursor);
    }

    PlayerInventorySnapshot withCursor(ItemStack item) {
        return new PlayerInventorySnapshot(inventoryItems, item);
    }

    ItemStack itemAt(int index) {
        return copyItem(inventoryItems[index]);
    }

    ItemStack cursor() {
        return copyItem(cursor);
    }

    ItemStack[] inventoryItems() {
        return copyItems(inventoryItems);
    }

    void apply(Player player) {
        ItemStack[] items = inventoryItems();
        player.getInventory().setStorageContents(Arrays.copyOfRange(items, 0, STORAGE_SIZE));
        player.getInventory().setArmorContents(Arrays.copyOfRange(items, ARMOR_START, OFFHAND_SLOT));
        player.getInventory().setItemInOffHand(items[OFFHAND_SLOT]);
        player.setItemOnCursor(cursor());
        player.updateInventory();
    }

    private static ItemStack[] copyItems(ItemStack[] items) {
        ItemStack[] copied = new ItemStack[items.length];
        for (int index = 0; index < items.length; index++) {
            copied[index] = copyItem(items[index]);
        }
        return copied;
    }

        /**
     * 复制物品，并把"空"统一归一化成 null。
     * Paper 的 Player#getItemOnCursor() 空手时返回的是 Material.AIR、数量 0 的 ItemStack 而不是 null，
     * 而判断全程写的是 cursor == null —— 于是"右键拿一半"永远进不去，落进"与光标物品不相似->什么都不做"，
     * 表现就是右键被无视；左键还会把 AIR 物品塞进格子。
     */
    private static ItemStack copyItem(ItemStack item) {
        if (item == null || item.getType().isAir() || item.getAmount() <= 0) {
            return null;
        }
        return item.clone();
    }
}
