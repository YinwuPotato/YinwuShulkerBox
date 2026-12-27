package io.yinwu.shulkerbox;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundSetCursorItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.logging.Logger;

/**
 * 诊断用，默认关闭；启动加 {@code -Dyinwu.shulkerbox.trace=true} 打开。
 * <p>
 * 在玩家连接的 Netty 出站管道上挂一个处理器，把发往该玩家的容器包逐条写进日志。
 * 谁发的都记（包括反作弊等其他插件通过同一连接发的包），用来定位
 * "客户端先被弹回、再被改回"这类闪烁到底是哪一包造成的。
 */
final class PacketTrace {

    private static final String HANDLER = "yinwu-shulkerbox-trace";
    private static Logger logger;

    private PacketTrace() {
    }

    static void init(Logger pluginLogger) {
        logger = pluginLogger;
        if (enabled()) {
            logger.info("包追踪已开启（-Dyinwu.shulkerbox.trace=true）");
        }
    }

    static boolean enabled() {
        return Boolean.getBoolean("yinwu.shulkerbox.trace");
    }

    static void log(String message) {
        if (enabled() && logger != null) {
            logger.info("[trace] " + message);
        }
    }

    static void attach(Player player) {
        if (!enabled()) {
            return;
        }
        Channel channel = channelOf(player);
        if (channel == null || channel.pipeline().get(HANDLER) != null) {
            return;
        }
        try {
            channel.pipeline().addAfter("encoder", HANDLER, new ChannelOutboundHandlerAdapter() {
                @Override
                public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) throws Exception {
                    describe(message);
                    context.write(message, promise);
                }
            });
            log("attached " + player.getName());
        } catch (RuntimeException error) {
            log("attach failed: " + error);
        }
    }

    static void detach(Player player) {
        if (!enabled()) {
            return;
        }
        Channel channel = channelOf(player);
        if (channel != null && channel.pipeline().get(HANDLER) != null) {
            channel.pipeline().remove(HANDLER);
        }
    }

    private static Channel channelOf(Player player) {
        ServerPlayer handle = ((CraftPlayer) player).getHandle();
        return handle.connection.connection.channel;
    }

    private static void describe(Object message) {
        if (message instanceof ClientboundContainerSetSlotPacket packet) {
            log("SET_SLOT    container=" + packet.getContainerId() + " state=" + packet.getStateId()
                    + " slot=" + packet.getSlot() + " item=" + item(packet.getItem()));
            return;
        }
        if (message instanceof ClientboundSetCursorItemPacket packet) {
            log("SET_CURSOR  item=" + item(packet.contents()));
            return;
        }
        if (message instanceof ClientboundContainerSetContentPacket packet) {
            List<ItemStack> items = packet.items();
            StringBuilder text = new StringBuilder();
            for (int index = 0; index < items.size(); index++) {
                if (!items.get(index).isEmpty()) {
                    text.append(' ').append(index).append('=').append(item(items.get(index)));
                }
            }
            log("SET_CONTENT container=" + packet.containerId() + " state=" + packet.stateId()
                    + " carried=" + item(packet.carriedItem()) + " filled:" + text);
        }
    }

    private static String item(ItemStack stack) {
        return stack.isEmpty() ? "empty" : stack.getItem() + "x" + stack.getCount();
    }

    /** 把一格格的虚拟盒内容压成一行，供追踪对照使用。 */
    static String box(org.bukkit.inventory.ItemStack[] contents) {
        StringBuilder text = new StringBuilder();
        for (int index = 0; index < contents.length; index++) {
            if (contents[index] != null) {
                text.append(' ').append(index).append('=').append(contents[index].getType())
                        .append('x').append(contents[index].getAmount());
            }
        }
        return text.length() == 0 ? "empty" : text.toString();
    }
}
