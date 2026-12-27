package io.yinwu.shulkerbox;

enum VirtualPage {
    BACKPACK,
    QUICKBAR_AND_EQUIPMENT;

    VirtualPage next() {
        return this == BACKPACK ? QUICKBAR_AND_EQUIPMENT : BACKPACK;
    }
}
