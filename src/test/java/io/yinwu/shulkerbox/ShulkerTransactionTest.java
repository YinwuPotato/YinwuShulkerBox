package io.yinwu.shulkerbox;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class ShulkerTransactionTest {

    @Test
    void onlyAnOpenTransactionCanEnterCommittingAndThenComplete() {
        Instant openedAt = Instant.parse("2026-08-05T00:00:00Z");
        ShulkerTransaction<String> transaction = new ShulkerTransaction<>("R-test", UUID.randomUUID(), "token",
                new VirtualSlot(VirtualArea.PLAYER, 0), List.of("source"), List.of("box"), "fingerprint", openedAt,
                Duration.ofMinutes(10));

        transaction.beginCommit(List.of("target"), List.of("updated-box"), openedAt.plusSeconds(30));
        transaction.complete();

        assertEquals(TransactionPhase.COMPLETED, transaction.phase());
        assertThrows(IllegalStateException.class,
                () -> transaction.beginCommit(List.of("second"), List.of("box"), openedAt.plusSeconds(31)));
    }

    @Test
    void idleOpenTransactionAbortsWithoutEverCommitting() {
        Instant openedAt = Instant.parse("2026-08-05T00:00:00Z");
        ShulkerTransaction<String> transaction = new ShulkerTransaction<>("R-test", UUID.randomUUID(), "token",
                new VirtualSlot(VirtualArea.PLAYER, 0), List.of("source"), List.of("box"), "fingerprint", openedAt,
                Duration.ofMinutes(10));

        assertTrue(transaction.abortIfTimedOut(openedAt.plus(Duration.ofMinutes(10))));

        assertEquals(TransactionPhase.ABORTED, transaction.phase());
        assertThrows(IllegalStateException.class,
                () -> transaction.beginCommit(List.of("target"), List.of("box"), openedAt.plus(Duration.ofMinutes(10))));
    }
}
