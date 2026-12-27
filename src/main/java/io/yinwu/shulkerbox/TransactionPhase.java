package io.yinwu.shulkerbox;

enum TransactionPhase {
    OPEN,
    COMMITTING,
    ABORTED,
    COMPLETED,
    PENDING
}
