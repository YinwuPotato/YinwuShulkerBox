package io.yinwu.shulkerbox;

import java.util.UUID;

record PersistedTransaction(String id, UUID playerId, String playerName, String worldName, String token,
                            int sourceSlot, String expectedFingerprint, TransactionPhase phase,
                            byte[] originalSnapshot, byte[] targetSnapshot, long openedAt, long updatedAt,
                            String reason) {
}
