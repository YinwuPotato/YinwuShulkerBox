package io.yinwu.shulkerbox;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

final class TransactionStore implements AutoCloseable {

    private final Path database;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "yinwu-shulkerbox-sqlite");
        thread.setDaemon(true);
        return thread;
    });
    private Connection connection;

    TransactionStore(Path database) {
        this.database = database;
    }

    void initialize() throws SQLException, IOException {
        try {
            run(() -> {
                Files.createDirectories(database.getParent());
                connection = DriverManager.getConnection("jdbc:sqlite:" + database);
                try (Statement statement = connection.createStatement()) {
                    statement.execute("PRAGMA journal_mode=WAL");
                    statement.execute("PRAGMA synchronous=FULL");
                    statement.execute("PRAGMA busy_timeout=5000");
                    statement.execute("CREATE TABLE IF NOT EXISTS shulker_transactions ("
                            + "id TEXT PRIMARY KEY, player_uuid TEXT NOT NULL, player_name TEXT NOT NULL,"
                            + "world_name TEXT NOT NULL, token TEXT NOT NULL, source_slot INTEGER NOT NULL,"
                            + "expected_fingerprint TEXT NOT NULL, phase TEXT NOT NULL, original_snapshot BLOB NOT NULL,"
                            + "target_snapshot BLOB, opened_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, reason TEXT)");
                    statement.execute("CREATE INDEX IF NOT EXISTS idx_shulker_transactions_player "
                            + "ON shulker_transactions(player_uuid, phase)");
                }
                return null;
            }).get(10, TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException exception) {
            throw new SQLException("Timed out while initializing transaction database", exception);
        } catch (java.util.concurrent.ExecutionException exception) {
            throw unwrap(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new SQLException("Interrupted while initializing transaction database", exception);
        }
    }

    CompletableFuture<Void> create(PersistedTransaction transaction) {
        return run(() -> {
            try (PreparedStatement statement = connection.prepareStatement("INSERT INTO shulker_transactions "
                    + "(id, player_uuid, player_name, world_name, token, source_slot, expected_fingerprint, phase,"
                    + " original_snapshot, target_snapshot, opened_at, updated_at, reason) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                bindTransaction(statement, transaction);
                statement.executeUpdate();
            }
            return null;
        });
    }

    CompletableFuture<Void> beginCommit(String id, byte[] targetSnapshot, String playerName, String worldName,
                                        long now) {
        return run(() -> {
            try (PreparedStatement statement = connection.prepareStatement("UPDATE shulker_transactions SET phase = ?,"
                    + " target_snapshot = ?, player_name = ?, world_name = ?, updated_at = ?, reason = NULL WHERE id = ? AND phase = ?")) {
                statement.setString(1, TransactionPhase.COMMITTING.name());
                statement.setBytes(2, targetSnapshot);
                statement.setString(3, playerName);
                statement.setString(4, worldName);
                statement.setLong(5, now);
                statement.setString(6, id);
                statement.setString(7, TransactionPhase.OPEN.name());
                if (statement.executeUpdate() != 1) {
                    throw new SQLException("Transaction is no longer OPEN: " + id);
                }
            }
            return null;
        });
    }

    static String snapshotFingerprint(byte[] bytes) {
        try {
            return "full:" + java.util.HexFormat.of().formatHex(
                    java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    CompletableFuture<Void> updateOpenSnapshot(String id, byte[] snapshot, String playerName, String worldName,
                                               long now) {
        return run(() -> {
            try (PreparedStatement statement = connection.prepareStatement("UPDATE shulker_transactions SET "
                    + "original_snapshot = ?, player_name = ?, world_name = ?, updated_at = ?, expected_fingerprint = ? WHERE id = ? AND phase = ?")) {
                statement.setBytes(1, snapshot);
                statement.setString(2, playerName);
                statement.setString(3, worldName);
                statement.setLong(4, now);
                statement.setString(5, snapshotFingerprint(snapshot));
                statement.setString(6, id);
                statement.setString(7, TransactionPhase.OPEN.name());
                if (statement.executeUpdate() != 1) {
                    throw new SQLException("Transaction is no longer OPEN: " + id);
                }
            }
            return null;
        });
    }

    CompletableFuture<Void> markPending(String id, String reason, long now) {
        return run(() -> {
            try (PreparedStatement statement = connection.prepareStatement("UPDATE shulker_transactions SET phase = ?,"
                    + " reason = ?, updated_at = ? WHERE id = ?")) {
                statement.setString(1, TransactionPhase.PENDING.name());
                statement.setString(2, reason);
                statement.setLong(3, now);
                statement.setString(4, id);
                statement.executeUpdate();
            }
            return null;
        });
    }

    CompletableFuture<Void> delete(String id) {
        return run(() -> {
            try (PreparedStatement statement = connection.prepareStatement("DELETE FROM shulker_transactions WHERE id = ?")) {
                statement.setString(1, id);
                statement.executeUpdate();
            }
            return null;
        });
    }

    CompletableFuture<List<PersistedTransaction>> findForPlayer(UUID playerId) {
        return run(() -> select("SELECT * FROM shulker_transactions WHERE player_uuid = ? ORDER BY opened_at", statement -> {
            statement.setString(1, playerId.toString());
        }));
    }

    CompletableFuture<List<PersistedTransaction>> list(int limit, int offset) {
        return run(() -> select("SELECT * FROM shulker_transactions ORDER BY updated_at DESC LIMIT ? OFFSET ?", statement -> {
            statement.setInt(1, limit);
            statement.setInt(2, offset);
        }));
    }

    CompletableFuture<PersistedTransaction> find(String id) {
        return run(() -> {
            List<PersistedTransaction> transactions = select("SELECT * FROM shulker_transactions WHERE id = ?", statement -> {
                statement.setString(1, id);
            });
            return transactions.isEmpty() ? null : transactions.getFirst();
        });
    }

    private List<PersistedTransaction> select(String sql, StatementBinder binder) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            binder.bind(statement);
            try (ResultSet resultSet = statement.executeQuery()) {
                List<PersistedTransaction> transactions = new ArrayList<>();
                while (resultSet.next()) {
                    transactions.add(new PersistedTransaction(resultSet.getString("id"),
                            UUID.fromString(resultSet.getString("player_uuid")), resultSet.getString("player_name"),
                            resultSet.getString("world_name"), resultSet.getString("token"),
                            resultSet.getInt("source_slot"), resultSet.getString("expected_fingerprint"),
                            TransactionPhase.valueOf(resultSet.getString("phase")), resultSet.getBytes("original_snapshot"),
                            resultSet.getBytes("target_snapshot"), resultSet.getLong("opened_at"),
                            resultSet.getLong("updated_at"), resultSet.getString("reason")));
                }
                return transactions;
            }
        }
    }

    private void bindTransaction(PreparedStatement statement, PersistedTransaction transaction) throws SQLException {
        statement.setString(1, transaction.id());
        statement.setString(2, transaction.playerId().toString());
        statement.setString(3, transaction.playerName());
        statement.setString(4, transaction.worldName());
        statement.setString(5, transaction.token());
        statement.setInt(6, transaction.sourceSlot());
        statement.setString(7, transaction.expectedFingerprint());
        statement.setString(8, transaction.phase().name());
        statement.setBytes(9, transaction.originalSnapshot());
        statement.setBytes(10, transaction.targetSnapshot());
        statement.setLong(11, transaction.openedAt());
        statement.setLong(12, transaction.updatedAt());
        statement.setString(13, transaction.reason());
    }

    private <T> CompletableFuture<T> run(SqlOperation<T> operation) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return operation.run();
            } catch (Exception exception) {
                throw new TransactionStoreException(exception);
            }
        }, writer);
    }

    private SQLException unwrap(java.util.concurrent.ExecutionException exception) throws SQLException, IOException {
        Throwable cause = exception.getCause();
        if (cause instanceof TransactionStoreException storeException && storeException.getCause() instanceof IOException ioException) {
            throw ioException;
        }
        if (cause instanceof TransactionStoreException storeException && storeException.getCause() instanceof SQLException sqlException) {
            throw sqlException;
        }
        return new SQLException("Failed to initialize transaction database", cause);
    }

    @Override
    public void close() throws SQLException {
        writer.shutdown();
        try {
            if (!writer.awaitTermination(5, TimeUnit.SECONDS)) {
                writer.shutdownNow();
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            writer.shutdownNow();
        }
        if (connection != null) {
            connection.close();
        }
    }

    @FunctionalInterface
    private interface SqlOperation<T> {

        T run() throws Exception;
    }

    @FunctionalInterface
    private interface StatementBinder {

        void bind(PreparedStatement statement) throws SQLException;
    }

    private static final class TransactionStoreException extends RuntimeException {

        private TransactionStoreException(Exception cause) {
            super(cause);
        }
    }
}
