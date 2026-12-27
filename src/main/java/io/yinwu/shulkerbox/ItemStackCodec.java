package io.yinwu.shulkerbox;

import org.bukkit.inventory.ItemStack;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

final class ItemStackCodec {

    private ItemStackCodec() {
    }

    static byte[] encode(ItemStack[] items) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (BukkitObjectOutputStream output = new BukkitObjectOutputStream(bytes)) {
            output.writeInt(items.length);
            for (ItemStack item : items) {
                output.writeObject(item);
            }
        }
        return bytes.toByteArray();
    }

    static ItemStack[] decode(byte[] bytes) throws IOException, ClassNotFoundException {
        try (BukkitObjectInputStream input = new BukkitObjectInputStream(new ByteArrayInputStream(bytes))) {
            int length = input.readInt();
            if (length < 0 || length > 54) {
                throw new IOException("Invalid inventory length: " + length);
            }
            ItemStack[] items = new ItemStack[length];
            for (int index = 0; index < length; index++) {
                Object value = input.readObject();
                if (value != null && !(value instanceof ItemStack)) {
                    throw new IOException("Invalid inventory item type: " + value.getClass().getName());
                }
                items[index] = (ItemStack) value;
            }
            return items;
        }
    }
}
