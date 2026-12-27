package io.yinwu.shulkerbox;

interface StackRules<T> {

    boolean canStack(T first, T second);

    int amount(T item);

    int maxStackSize(T item);

    T withAmount(T item, int amount);
}
