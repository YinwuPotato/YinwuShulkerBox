package io.yinwu.shulkerbox;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class VirtualInventoryTest {

    private static final StackRules<TestStack> STACK_RULES = new StackRules<>() {
        @Override
        public boolean canStack(TestStack first, TestStack second) {
            return first.type().equals(second.type());
        }

        @Override
        public int amount(TestStack item) {
            return item.amount();
        }

        @Override
        public int maxStackSize(TestStack item) {
            return 64;
        }

        @Override
        public TestStack withAmount(TestStack item, int amount) {
            return new TestStack(item.type(), amount);
        }
    };

    @Test
    void mergesCompatibleStacksWithoutLosingTheRemainder() {
        VirtualInventory<TestStack> inventory = new VirtualInventory<>(
                List.of(new TestStack("stone", 40)), List.of(new TestStack("stone", 32)), STACK_RULES, Set.of());

        VirtualInventory.MoveResult result = inventory.move(new VirtualSlot(VirtualArea.SHULKER, 0),
                new VirtualSlot(VirtualArea.PLAYER, 0), 40);

        assertTrue(result.changed());
        assertEquals(new TestStack("stone", 8), inventory.itemAt(new VirtualSlot(VirtualArea.SHULKER, 0)));
        assertEquals(new TestStack("stone", 64), inventory.itemAt(new VirtualSlot(VirtualArea.PLAYER, 0)));
    }

    @Test
    void refusesToMoveTheLockedSourceShulker() {
        VirtualSlot sourceSlot = new VirtualSlot(VirtualArea.PLAYER, 0);
        VirtualInventory<TestStack> inventory = new VirtualInventory<>(
                List.of(), Arrays.asList(new TestStack("shulker", 1), null), STACK_RULES, Set.of(sourceSlot));

        VirtualInventory.MoveResult result = inventory.move(sourceSlot, new VirtualSlot(VirtualArea.PLAYER, 1), 1);

        assertFalse(result.changed());
        assertEquals(new TestStack("shulker", 1), inventory.itemAt(sourceSlot));
        assertEquals(null, inventory.itemAt(new VirtualSlot(VirtualArea.PLAYER, 1)));
    }

    private record TestStack(String type, int amount) {
    }
}
