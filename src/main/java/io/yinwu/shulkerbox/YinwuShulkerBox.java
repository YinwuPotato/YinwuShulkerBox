package io.yinwu.shulkerbox;

import org.bukkit.NamespacedKey;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.ZoneId;
import java.time.DateTimeException;
import java.time.Duration;

public final class YinwuShulkerBox extends JavaPlugin {

    private TransactionStore transactionStore;
    private TransactionCoordinator coordinator;
    private ZoneId zoneId;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!Files.exists(getDataFolder().toPath().resolve("messages.yml"))) {
            saveResource("messages.yml", false);
        }
        PacketTrace.init(getLogger());
        zoneId = loadZoneId();
        try {
            configureSqliteNativeDirectory();
            transactionStore = new TransactionStore(resolveDatabase());
            transactionStore.initialize();
            long timeoutMinutes = Math.max(1, getConfig().getLong("session.idle-timeout-minutes", 10));
            int persistenceRetries = Math.max(1, getConfig().getInt("session.persistence-retries", 3));
            coordinator = new TransactionCoordinator(this, transactionStore, new NamespacedKey(this, "session_id"),
                    new Messages(this), zoneId, Duration.ofMinutes(timeoutMinutes), persistenceRetries);
            getServer().getPluginManager().registerEvents(new SessionListener(coordinator), this);
            ShulkerAdminCommand command = new ShulkerAdminCommand(this, coordinator, zoneId);
            if (getCommand("shulkerbox") != null) {
                getCommand("shulkerbox").setExecutor(command);
                getCommand("shulkerbox").setTabCompleter(command);
            }
            getLogger().info("YinwuShulkerBox 已启用（Canvas 26.3 / Folia 系）。");
        } catch (SQLException | IOException exception) {
            getLogger().severe("无法初始化恢复数据库: " + exception.getMessage());
            getServer().getPluginManager().disablePlugin(this);
        }
    }

    @Override
    public void onDisable() {
        if (coordinator != null) {
            coordinator.closeAllForDisable();
        }
        if (transactionStore != null) {
            try {
                transactionStore.close();
            } catch (SQLException exception) {
                getLogger().severe("关闭恢复数据库失败: " + exception.getMessage());
            }
        }
    }

    /**
     * sqlite-jdbc 默认把本地库解压到 java.io.tmpdir，并在加载时清理该目录下旧的 sqlite-*.dll。
     * Windows 上同一台机器的多个服务端共用临时目录时，别的进程正在使用的 DLL 无法删除，
     * 会反复输出 "Failed to delete old native lib / AccessDeniedException"。
     * 把本插件的解压目录固定到自己的数据目录，避免与其他服务端互相清理。
     */
    private void configureSqliteNativeDirectory() throws IOException {
        String configured = System.getProperty("org.sqlite.tmpdir");
        if (configured != null && !configured.isBlank()) {
            return;
        }
        Path nativeDirectory = getDataFolder().toPath().toAbsolutePath().normalize().resolve(".native");
        Files.createDirectories(nativeDirectory);
        System.setProperty("org.sqlite.tmpdir", nativeDirectory.toString());
    }

    private ZoneId loadZoneId() {
        String configured = getConfig().getString("recovery.timezone", "Asia/Shanghai");
        try {
            return ZoneId.of(configured);
        } catch (DateTimeException exception) {
            getLogger().warning("无效的时区配置 " + configured + "，改用 Asia/Shanghai。");
            return ZoneId.of("Asia/Shanghai");
        }
    }

    private Path resolveDatabase() throws IOException {
        Path dataFolder = getDataFolder().toPath().toAbsolutePath().normalize();
        String configured = getConfig().getString("database", "transactions.db");
        Path database = dataFolder.resolve(configured).normalize();
        if (!database.startsWith(dataFolder)) {
            throw new IOException("恢复数据库路径必须位于插件数据目录内");
        }
        return database;
    }
}
