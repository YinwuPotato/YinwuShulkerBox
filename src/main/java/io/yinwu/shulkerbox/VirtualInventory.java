package io.yinwu.shulkerbox;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

final class VirtualInventory<T> {

    private final List<T> shulkerItems;
    private final List<T> playerItems;
    private final StackRules<T> stackRules;
    private final Set<VirtualSlot> lockedSlots;

    VirtualInventory(List<T> shulkerItems, List<T> playerItems, StackRules<T> stackRules,
                     Set<VirtualSlot> lockedSlots) {
        this.shulkerItems = new ArrayList<>(shulkerItems);
        this.playerItems = new ArrayList<>(playerItems);
        this.stackRules = Objects.requireNonNull(stackRules, "stackRules");
        this.lockedSlots = Set.copyOf(lockedSlots);
        validateSlots(this.lockedSlots);
    }

    T itemAt(VirtualSlot slot) {
        return itemsFor(slot).get(slot.index());
    }

    void replaceItem(VirtualSlot slot, T item) {
        if (lockedSlots.contains(slot)) {
            throw new IllegalStateException("Cannot replace a locked virtual slot");
        }
        setItem(slot, item);
    }

    boolean isLocked(VirtualSlot slot) {
        return lockedSlots.contains(slot);
    }

    MoveResult move(VirtualSlot source, VirtualSlot destination, int requestedAmount) {
        if (requestedAmount <= 0 || source.equals(destination) || lockedSlots.contains(source)
                || lockedSlots.contains(destination)) {
            return MoveResult.unchanged();
        }
        T sourceItem = itemAt(source);
        T destinationItem = itemAt(destination);
        if (sourceItem == null) {
            return MoveResult.unchanged();
        }
        int sourceAmount = stackRules.amount(sourceItem);
        if (sourceAmount <= 0) {
            throw new IllegalStateException("Virtual inventory contains a non-positive item amount");
        }
        int movedAmount = Math.min(sourceAmount, requestedAmount);
        if (destinationItem == null) {
            setItem(destination, stackRules.withAmount(sourceItem, movedAmount));
        } else {
            if (!stackRules.canStack(sourceItem, destinationItem)) {
                return MoveResult.unchanged();
            }
            int available = stackRules.maxStackSize(destinationItem) - stackRules.amount(destinationItem);
            if (available <= 0) {
                return MoveResult.unchanged();
            }
            movedAmount = Math.min(movedAmount, available);
            setItem(destination, stackRules.withAmount(destinationItem, stackRules.amount(destinationItem) + movedAmount));
        }
        setItem(source, sourceAmount == movedAmount ? null : stackRules.withAmount(sourceItem, sourceAmount - movedAmount));
        return new MoveResult(true, movedAmount);
    }

    List<T> shulkerSnapshot() {
        return new ArrayList<>(shulkerItems);
    }

    List<T> playerSnapshot() {
        return new ArrayList<>(playerItems);
    }

    private void setItem(VirtualSlot slot, T item) {
        itemsFor(slot).set(slot.index(), item);
    }

    private List<T> itemsFor(VirtualSlot slot) {
        Objects.requireNonNull(slot, "slot");
        return switch (slot.area()) {
            case SHULKER -> shulkerItems;
            case PLAYER -> playerItems;
        };
    }

    private void validateSlots(Set<VirtualSlot> slots) {
        for (VirtualSlot slot : slots) {
            if (slot.index() >= itemsFor(slot).size()) {
                throw new IllegalArgumentException("Locked virtual slot does not exist: " + slot);
            }
        }
    }

    record MoveResult(boolean changed, int movedAmount) {

        static MoveResult unchanged() {
            return new MoveResult(false, 0);
        }
    }
}
