package io.yinwu.shulkerbox;

import net.md_5.bungee.api.ChatColor;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.Map;

final class Messages {

    private static final Map<String, String> DEFAULTS = Map.of(
            "commit-error", "&c提交尚未持久化，虚拟界面已保留，请稍后关闭重试。",
            "external-change", "&e检测到真实背包被外部修改，虚拟编辑已放弃，外部状态保留。",
            "timeout", "&e虚拟潜影盒已因闲置超时关闭，编辑未提交。",
            "recovery-aborted", "&a检测到未完成的潜影盒事务，已恢复打开前状态。",
            "recovery-committed", "&a检测到已持久化提交，已完成目标状态恢复。",
            "stale-token", "&e这个潜影盒带有一个失效的会话标记，已自动清理，现在可以正常打开了。",
            "recovery-pending", "&e检测到未完成的潜影盒会话，请联系管理员处理。");

    private final FileConfiguration configuration;

    Messages(JavaPlugin plugin) {
        File file = new File(plugin.getDataFolder(), "messages.yml");
        if (!file.exists()) {                       // 已存在就别 saveResource：Bukkit 会打 "already exists" 警告
            plugin.saveResource("messages.yml", false);
        }
        configuration = YamlConfiguration.loadConfiguration(file);
    }

    String text(String key) {
        String value = configuration.getString("messages." + key, DEFAULTS.getOrDefault(key, "&c消息配置缺失: " + key));
        return ChatColor.translateAlternateColorCodes('&', value);
    }
}
