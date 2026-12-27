package io.yinwu.shulkerbox;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

final class ShulkerTransaction<T> {

    private final String id;
    private final UUID playerId;
    private final String token;
    private final VirtualSlot sourceSlot;
    private final List<T> originalPlayerItems;
    private final List<T> originalShulkerItems;
    private final String expectedFingerprint;
    private final Duration idleTimeout;
    private Instant lastActivity;
    private TransactionPhase phase = TransactionPhase.OPEN;
    private List<T> targetPlayerItems;
    private List<T> targetShulkerItems;

    ShulkerTransaction(String id, UUID playerId, String token, VirtualSlot sourceSlot, List<T> originalPlayerItems,
                       List<T> originalShulkerItems, String expectedFingerprint, Instant openedAt,
                       Duration idleTimeout) {
        this.id = Objects.requireNonNull(id, "id");
        this.playerId = Objects.requireNonNull(playerId, "playerId");
        this.token = Objects.requireNonNull(token, "token");
        this.sourceSlot = Objects.requireNonNull(sourceSlot, "sourceSlot");
        this.originalPlayerItems = copyItems(originalPlayerItems);
        this.originalShulkerItems = copyItems(originalShulkerItems);
        this.expectedFingerprint = Objects.requireNonNull(expectedFingerprint, "expectedFingerprint");
        this.lastActivity = Objects.requireNonNull(openedAt, "openedAt");
        this.idleTimeout = Objects.requireNonNull(idleTimeout, "idleTimeout");
    }

    String id() {
        return id;
    }

    UUID playerId() {
        return playerId;
    }

    String token() {
        return token;
    }

    VirtualSlot sourceSlot() {
        return sourceSlot;
    }

    String expectedFingerprint() {
        return expectedFingerprint;
    }

    TransactionPhase phase() {
        return phase;
    }

    List<T> originalPlayerItems() {
        return copyItems(originalPlayerItems);
    }

    List<T> originalShulkerItems() {
        return copyItems(originalShulkerItems);
    }

    List<T> targetPlayerItems() {
        return targetPlayerItems == null ? null : copyItems(targetPlayerItems);
    }

    List<T> targetShulkerItems() {
        return targetShulkerItems == null ? null : copyItems(targetShulkerItems);
    }

    void recordActivity(Instant now) {
        requirePhase(TransactionPhase.OPEN);
        lastActivity = Objects.requireNonNull(now, "now");
    }

    boolean abortIfTimedOut(Instant now) {
        requirePhase(TransactionPhase.OPEN);
        if (Duration.between(lastActivity, now).compareTo(idleTimeout) < 0) {
            return false;
        }
        phase = TransactionPhase.ABORTED;
        return true;
    }

    void beginCommit(List<T> targetPlayerItems, List<T> targetShulkerItems, Instant now) {
        requirePhase(TransactionPhase.OPEN);
        this.targetPlayerItems = copyItems(targetPlayerItems);
        this.targetShulkerItems = copyItems(targetShulkerItems);
        this.lastActivity = Objects.requireNonNull(now, "now");
        phase = TransactionPhase.COMMITTING;
    }

    void abort() {
        if (phase != TransactionPhase.OPEN && phase != TransactionPhase.COMMITTING) {
            throw new IllegalStateException("Cannot abort transaction in phase " + phase);
        }
        phase = TransactionPhase.ABORTED;
    }

    void markPending() {
        if (phase != TransactionPhase.OPEN && phase != TransactionPhase.COMMITTING) {
            throw new IllegalStateException("Cannot mark transaction pending in phase " + phase);
        }
        phase = TransactionPhase.PENDING;
    }

    void complete() {
        requirePhase(TransactionPhase.COMMITTING);
        phase = TransactionPhase.COMPLETED;
    }

    private void requirePhase(TransactionPhase expected) {
        if (phase != expected) {
            throw new IllegalStateException("Expected transaction phase " + expected + " but was " + phase);
        }
    }

    private List<T> copyItems(List<T> items) {
        return new ArrayList<>(Objects.requireNonNull(items, "items"));
    }
}
