package net.william278.huskhomes.listener;

import ai.resourcepack.dialogs.api.ClickContext;
import ai.resourcepack.dialogs.api.DialogEngineAPI;
import ai.resourcepack.dialogs.api.event.DialogCloseEvent;
import ai.resourcepack.dialogs.api.event.DialogOpenEvent;
import net.william278.huskhomes.BukkitHuskHomes;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventException;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

final class TradeRequestDialogs implements Listener {
    static final String ID = "huskhomes:player_target_trade";
    private static final String TICKET = "hh_trade_ticket";
    private final BukkitHuskHomes plugin;
    private final DialogEngineAPI dialogs;
    private final Map<UUID, Request> requests = new ConcurrentHashMap<>();

    TradeRequestDialogs(BukkitHuskHomes plugin, DialogEngineAPI dialogs) {
        this.plugin = plugin;
        this.dialogs = dialogs;
        Plugin axTrade = plugin.getServer().getPluginManager().getPlugin("AxTrade");
        if (axTrade == null || !axTrade.isEnabled()) {
            return;
        }
        try {
            Class<? extends Event> eventType = Class.forName("com.artillexstudios.axtrade.api.events.AxTradeRequestEvent",
                    true, axTrade.getClass().getClassLoader()).asSubclass(Event.class);
            Method sender = eventType.getMethod("getSender");
            Method receiver = eventType.getMethod("getReceiver");
            plugin.getServer().getPluginManager().registerEvent(eventType, this, EventPriority.HIGHEST,
                    (listener, event) -> {
                        try {
                            request((Cancellable) event, (Player) sender.invoke(event), (Player) receiver.invoke(event));
                        } catch (ReflectiveOperationException exception) {
                            throw new EventException(exception);
                        }
                    }, plugin, true);
            plugin.getServer().getPluginManager().registerEvents(this, plugin);
            dialogs.registerAction(plugin, "huskhomes:trade-request", this::click);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException exception) {
            plugin.log(Level.WARNING, "Could not enable AxTrade request dialogs", exception);
        }
    }

    private void request(Cancellable event, Player sender, Player receiver) {
        if (event.isCancelled()) {
            return;
        }
        if (blacklisted(sender) || blacklisted(receiver)) {
            event.setCancelled(true);
            sender.sendMessage(blacklisted(sender)
                    ? "§cคุณถูกระงับการใช้งานระบบแลกเปลี่ยน"
                    : "§cผู้เล่นคนนี้ถูกระงับการใช้งานระบบแลกเปลี่ยน");
            return;
        }
        plugin.runSyncDelayed(() -> {
            if (event.isCancelled() || !sender.isOnline() || !receiver.isOnline()) {
                return;
            }
            Request request = new Request(UUID.randomUUID().toString(), sender.getUniqueId(), sender.getName());
            UUID owner = receiver.getUniqueId();
            Request previous = requests.put(owner, request);
            if (!dialogs.open(receiver, ID, Map.of(TICKET, request.ticket()))) {
                if (previous == null) {
                    requests.remove(owner, request);
                } else {
                    requests.replace(owner, request, previous);
                }
            }
        }, plugin.getOnlineUser(receiver), 1);
    }

    @EventHandler(ignoreCancelled = true)
    public void onOpen(DialogOpenEvent event) {
        if (!ID.equals(event.getDialogId())) {
            return;
        }
        Request request = requests.get(event.getPlayer().getUniqueId());
        if (request == null || !request.ticket().equals(event.values().get(TICKET))) {
            event.setCancelled(true);
            return;
        }
        event.values().put("hh_trade_sender", dialogs.escape(request.senderName()));
    }

    private void click(ClickContext context, String action) {
        if (!ID.equals(context.dialogId()) || (!action.equals("accept") && !action.equals("deny"))) {
            return;
        }
        Player receiver = context.viewer();
        UUID owner = receiver.getUniqueId();
        Request request = requests.get(owner);
        if (request == null || !request.ticket().equals(context.get(TICKET)) || !requests.remove(owner, request)) {
            return;
        }
        context.close();
        Player sender = plugin.getServer().getPlayer(request.sender());
        if (sender == null || !sender.isOnline() || !sender.getName().equals(request.senderName())) {
            receiver.sendMessage("§cผู้ส่งคำขอแลกเปลี่ยนไม่ได้ออนไลน์แล้ว");
            return;
        }
        if (action.equals("accept") && (blacklisted(sender) || blacklisted(receiver))) {
            receiver.sendMessage("§cคำขอแลกเปลี่ยนนี้ถูกระงับ");
            return;
        }
        PlayerTargetDialog.dispatch(plugin, receiver, "trade " + action + " " + request.senderName());
    }

    @EventHandler
    public void onClose(DialogCloseEvent event) {
        if (!ID.equals(event.getDialogId())) {
            return;
        }
        UUID owner = event.getPlayer().getUniqueId();
        Request request = requests.get(owner);
        if (request != null && request.ticket().equals(event.getValues().get(TICKET))) {
            requests.remove(owner, request);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        requests.remove(event.getPlayer().getUniqueId());
    }

    private static boolean blacklisted(Player player) {
        return !player.isOp() && player.hasPermission("trade.blacklist");
    }

    private record Request(String ticket, UUID sender, String senderName) { }
}
