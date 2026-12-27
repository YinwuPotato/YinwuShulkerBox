package io.yinwu.shulkerbox;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

final class ShulkerAdminCommand implements CommandExecutor, TabCompleter {

    private static final String PERMISSION = "yinwu.shulkerbox.admin.recovery";
    private static final int PAGE_SIZE = 5;

    private final JavaPlugin plugin;
    private final TransactionCoordinator coordinator;
    private final DateTimeFormatter formatter;

    ShulkerAdminCommand(JavaPlugin plugin, TransactionCoordinator coordinator, ZoneId zoneId) {
        this.plugin = plugin;
        this.coordinator = coordinator;
        formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(zoneId);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission(PERMISSION)) {
            send(sender, ChatColor.RED + "你没有权限执行此命令。");
            return true;
        }
        if (args.length < 2 || !args[0].equalsIgnoreCase("recovery")) {
            send(sender, ChatColor.YELLOW + "/" + label + " recovery <list|inspect|complete|abort>");
            return true;
        }
        return switch (args[1].toLowerCase()) {
            case "list" -> list(sender, args);
            case "inspect" -> inspect(sender, args);
            case "complete" -> resolve(sender, args, true);
            case "abort" -> resolve(sender, args, false);
            default -> {
                send(sender, ChatColor.YELLOW + "未知恢复操作。");
                yield true;
            }
        };
    }

    private boolean list(CommandSender sender, String[] args) {
        int page = parsePage(args);
        coordinator.listTransactions(PAGE_SIZE, (page - 1) * PAGE_SIZE, records -> {
            send(sender, Component.text("未完成事务（第 " + page + " 页）", NamedTextColor.GOLD),
                    "未完成事务（第 " + page + " 页）");
            if (records.isEmpty()) {
                send(sender, "暂无记录。");
                return;
            }
            for (PersistedTransaction record : records) {
                String summary = record.id() + " | " + record.playerName() + " | " + record.phase().name()
                        + " | " + formatter.format(Instant.ofEpochMilli(record.updatedAt()));
                Component id = Component.text(record.id(), NamedTextColor.AQUA)
                        .clickEvent(ClickEvent.suggestCommand("/shulkerbox recovery inspect " + record.id()))
                        .hoverEvent(HoverEvent.showText(Component.text(details(record), NamedTextColor.GRAY)));
                send(sender, Component.text("- ", NamedTextColor.DARK_GRAY).append(id)
                                .append(Component.text(" | " + record.playerName() + " | " + record.phase().name()
                                        + " | " + formatter.format(Instant.ofEpochMilli(record.updatedAt())), NamedTextColor.GRAY)),
                        summary);
            }
        }, failure -> send(sender, ChatColor.RED + "读取事务列表失败: " + rootMessage(failure)));
        return true;
    }

    private boolean inspect(CommandSender sender, String[] args) {
        if (args.length < 3) {
            send(sender, ChatColor.YELLOW + "用法: /shulkerbox recovery inspect <ID>");
            return true;
        }
        coordinator.findTransaction(args[2], record -> {
            if (record == null) {
                send(sender, ChatColor.RED + "找不到事务记录。");
            } else {
                send(sender, Component.text(details(record), NamedTextColor.GRAY), details(record));
            }
        }, failure -> send(sender, ChatColor.RED + "读取事务失败: " + rootMessage(failure)));
        return true;
    }

    private boolean resolve(CommandSender sender, String[] args, boolean complete) {
        if (args.length < 4 || !args[3].equalsIgnoreCase("confirm")) {
            send(sender, ChatColor.YELLOW + "此操作会写入玩家完整背包状态；确认请追加 confirm。");
            return true;
        }
        if (args.length < 3) {
            send(sender, ChatColor.YELLOW + "用法: /shulkerbox recovery "
                    + (complete ? "complete" : "abort") + " <ID> confirm");
            return true;
        }
        coordinator.resolveAdmin(args[2], complete, message -> send(sender, ChatColor.GREEN + message),
                message -> send(sender, ChatColor.RED + message));
        return true;
    }

    private String details(PersistedTransaction record) {
        return "ID: " + record.id() + "\n"
                + "玩家: " + record.playerName() + "\n"
                + "UUID: " + record.playerId() + "\n"
                + "世界: " + record.worldName() + "\n"
                + "打开时间: " + formatter.format(Instant.ofEpochMilli(record.openedAt())) + "\n"
                + "更新时间: " + formatter.format(Instant.ofEpochMilli(record.updatedAt())) + "\n"
                + "状态: " + record.phase() + "\n"
                + "原因: " + (record.reason() == null ? "无" : record.reason());
    }

    private int parsePage(String[] args) {
        if (args.length < 3) {
            return 1;
        }
        try {
            return Math.max(1, Integer.parseInt(args[2]));
        } catch (NumberFormatException ignored) {
            return 1;
        }
    }

    private void send(CommandSender sender, String message) {
        if (sender instanceof Player player) {
            player.getScheduler().run(plugin, task -> player.sendMessage(message), null);
        } else {
            sender.sendMessage(message);
        }
    }

    private void send(CommandSender sender, Component component, String plain) {
        if (sender instanceof Player player) {
            player.getScheduler().run(plugin, task -> player.sendMessage(component), null);
        } else {
            sender.sendMessage(plain);
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission(PERMISSION)) {
            return List.of();
        }
        if (args.length == 1) {
            return suggestions(args[0], List.of("recovery"));
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("recovery")) {
            return suggestions(args[1], List.of("list", "inspect", "complete", "abort"));
        }
        return List.of();
    }

    private List<String> suggestions(String input, List<String> values) {
        List<String> result = new ArrayList<>();
        for (String value : values) {
            if (value.startsWith(input.toLowerCase())) {
                result.add(value);
            }
        }
        return result;
    }

    private String rootMessage(Throwable failure) {
        Throwable current = failure;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }
}
