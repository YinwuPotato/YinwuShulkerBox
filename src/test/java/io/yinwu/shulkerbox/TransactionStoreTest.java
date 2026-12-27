package io.yinwu.shulkerbox;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

final class TransactionStoreTest {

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
