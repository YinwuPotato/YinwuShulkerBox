package io.yinwu.shulkerbox;

record VirtualSlot(VirtualArea area, int index) {

    VirtualSlot {
        if (index < 0) {
            throw new IllegalArgumentException("Virtual slot index cannot be negative");
        }
    }
}
