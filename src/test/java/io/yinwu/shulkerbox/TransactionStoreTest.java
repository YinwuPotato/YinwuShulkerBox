package io.yinwu.shulkerbox;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

final class TransactionStoreTest {
    @Test
    void keepsLatestSnapshotAndFingerprintTogether(@TempDir Path directory) throws Exception {
        byte[] first = {1, 2};
        byte[] latest = {3, 4, 5};
        PersistedTransaction open = new PersistedTransaction("R-save", UUID.randomUUID(), "Player", "world", "token",
                0, TransactionStore.snapshotFingerprint(first), TransactionPhase.OPEN, first, null, 10L, 10L, null);
        try (TransactionStore store = new TransactionStore(directory.resolve("snapshot.db"))) {
            store.initialize();
            store.create(open).join();
            store.updateOpenSnapshot(open.id(), latest, "Player", "world", 15L).join();
            store.beginCommit(open.id(), new byte[]{6}, "Player", "world", 20L).join();
            PersistedTransaction record = store.find(open.id()).join();
            assertArrayEquals(latest, record.originalSnapshot());
            assertEquals(TransactionStore.snapshotFingerprint(latest), record.expectedFingerprint());
            assertArrayEquals(new byte[]{6}, record.targetSnapshot());
        }
    }


    @Test
    void persistsOpenThenCommittingState(@TempDir Path directory) throws Exception {
        Path database = directory.resolve("transactions.db");
        UUID playerId = UUID.randomUUID();
        PersistedTransaction original = new PersistedTransaction("R-test", playerId, "Player", "world", "token",
                0, "expected", TransactionPhase.OPEN, new byte[]{1, 2}, null, 10L, 10L, null);
        try (TransactionStore store = new TransactionStore(database)) {
            store.initialize();
            store.create(original).join();
            store.beginCommit(original.id(), new byte[]{3, 4}, "Player", "world", 20L).join();

            PersistedTransaction persisted = store.find(original.id()).join();
            assertEquals(TransactionPhase.COMMITTING, persisted.phase());
            assertArrayEquals(original.originalSnapshot(), persisted.originalSnapshot());
            assertArrayEquals(new byte[]{3, 4}, persisted.targetSnapshot());
        }
    }
}
