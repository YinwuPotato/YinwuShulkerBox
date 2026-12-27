package io.yinwu.shulkerbox;

import org.bukkit.inventory.ItemStack;

final class BukkitStackRules implements StackRules<ItemStack> {

    @Override
    public boolean canStack(ItemStack first, ItemStack second) {
        return first.isSimilar(second);
    }

    @Override
    public int amount(ItemStack item) {
        return item.getAmount();
    }

    @Override
    public int maxStackSize(ItemStack item) {
        return item.getMaxStackSize();
    }

    @Override
    public ItemStack withAmount(ItemStack item, int amount) {
        ItemStack copy = item.clone();
        copy.setAmount(amount);
        return copy;
    }
}
