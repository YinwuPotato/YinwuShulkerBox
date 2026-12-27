package io.yinwu.shulkerbox;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.UUID;

final class VirtualGuiHolder implements InventoryHolder {

    private final UUID playerId;

    VirtualGuiHolder(UUID playerId) {
        this.playerId = playerId;
    }

    UUID playerId() {
        return playerId;
    }

    @Override
    public Inventory getInventory() {
        return null;
    }
}
