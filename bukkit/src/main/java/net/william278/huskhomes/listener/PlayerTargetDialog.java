package net.william278.huskhomes.listener;

import ai.resourcepack.dialogs.api.ClickContext;
import ai.resourcepack.dialogs.api.DialogEngine;
import ai.resourcepack.dialogs.api.DialogEngineAPI;
import ai.resourcepack.dialogs.api.event.DialogCloseEvent;
import ai.resourcepack.dialogs.api.event.DialogOpenEvent;
import net.william278.huskhomes.BukkitHuskHomes;
import net.william278.huskhomes.user.BukkitUser;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.io.File;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

public final class PlayerTargetDialog implements Listener {
    private static final String STUDIO = "menu2:player-target";
    private static final String DEFAULT = "huskhomes:player-target";
    private static final String READY = "huskhomes:player-target-ready";
    private static final String TICKET = "hh_target_ticket";
    private static final String RESOURCE = "player-target-dialogs/player-target.yml";
    private static final int PAGE_SIZE = 8;
    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9_.+!-]{1,32}");

    private final BukkitHuskHomes plugin;
    private final DialogEngineAPI dialogs;
    private final Map<UUID, Selection> selections = new ConcurrentHashMap<>();

    public PlayerTargetDialog(BukkitHuskHomes plugin) {
        this.plugin = plugin;
        this.dialogs = DialogEngine.api();
        if (!new File(plugin.getDataFolder(), RESOURCE).isFile()) {
            plugin.saveResource(RESOURCE, false);
        }
        dialogs.registerFolder(plugin, "huskhomes", new File(plugin.getDataFolder(), "player-target-dialogs"));
        dialogs.registerList(plugin, "hh_target_online", (viewer, context) -> {
            Selection selection = selection(viewer, context.get(TICKET));
            return selection == null ? List.of() : selection.targets.stream()
                    .map(target -> Map.of("name", target.name())).toList();
        });
        dialogs.registerAction(plugin, "huskhomes:player-target", this::click);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        TargetCommand command = TargetCommand.parse(event.getMessage());
        if (command == null) {
            return;
        }
        Player viewer = event.getPlayer();
        UUID owner = viewer.getUniqueId();
        Selection selection = new Selection(command);
        Selection previous = selections.put(owner, selection);
        Map<String, String> values = Map.of(TICKET, selection.ticket);
        if ((dialogs.hasPage(STUDIO, "main") && dialogs.openPage(viewer, STUDIO, "main", values))
                || dialogs.open(viewer, DEFAULT, values)) {
            event.setCancelled(true);
        } else if (previous == null) {
            selections.remove(owner, selection);
        } else {
            selections.replace(owner, selection, previous);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onOpen(DialogOpenEvent event) {
        String id = event.getDialogId();
        if (!isPicker(id)) {
            return;
        }
        Player viewer = event.getPlayer();
        Map<String, String> values = event.values();
        Selection selection = selection(viewer, values.get(TICKET));
        if (selection == null) {
            event.setCancelled(true);
            return;
        }

        TargetCommand command = selection.command;
        values.put("hh_target_command", command.command);
        values.put("hh_target_title", command.title);
        values.put("hh_target_suffix", command.suffix);
        if (id.equals(READY)) {
            if (selection.selected == null || !stillAvailable(viewer, selection.selected)) {
                event.setCancelled(true);
                return;
            }
            values.put("hh_target_selected", selection.selected.name());
            values.put("hh_target_suggestion", command.suggestion(selection.selected.name()));
            return;
        }

        selection.targets = available(viewer);
        int pages = Math.max(1, (selection.targets.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        selection.page = Math.min(selection.page, pages - 1);
        int start = selection.page * PAGE_SIZE;
        selection.visible = selection.targets.subList(start, Math.min(start + PAGE_SIZE, selection.targets.size()));
        values.put("hh_target_count", Integer.toString(selection.targets.size()));
        values.put("hh_target_page", (selection.page + 1) + " / " + pages);
        values.put("hh_target_previous", Boolean.toString(selection.page > 0));
        values.put("hh_target_next", Boolean.toString(selection.page + 1 < pages));
        values.put("hh_target_state", selection.targets.isEmpty() ? "EMPTY" : "PLAYERS");
        for (int i = 0; i < PAGE_SIZE; i++) {
            boolean present = i < selection.visible.size();
            values.put("hh_target_present_" + i, Boolean.toString(present));
            values.put("hh_target_name_" + i, present ? selection.visible.get(i).name() : "");
        }
    }

    private void click(ClickContext context, String action) {
        Player viewer = context.viewer();
        Selection selection = selection(viewer, context.get(TICKET));
        if (!context.dialogId().equals(STUDIO) || selection == null) {
            return;
        }
        switch (action) {
            case "previous" -> selection.page = Math.max(0, selection.page - 1);
            case "next" -> selection.page++;
            case "refresh" -> { }
            default -> {
                if (action.matches("select [0-7]")) {
                    int index = action.charAt(action.length() - 1) - '0';
                    if (index < selection.visible.size()) {
                        Target candidate = selection.visible.get(index);
                        if (stillAvailable(viewer, candidate)) {
                            selection.selected = candidate;
                            context.open(READY, Map.of());
                            return;
                        }
                    }
                }
            }
        }
        context.refresh();
    }

    @EventHandler
    public void onClose(DialogCloseEvent event) {
        if (!isPicker(event.getDialogId()) || isPicker(event.getNextDialogId())) {
            return;
        }
        UUID owner = event.getPlayer().getUniqueId();
        Selection current = selections.get(owner);
        if (current != null && current.ticket.equals(event.getValues().get(TICKET))) {
            selections.remove(owner, current);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        selections.remove(event.getPlayer().getUniqueId());
    }

    private List<Target> available(Player viewer) {
        return plugin.getServer().getOnlinePlayers().stream()
                .filter(candidate -> visible(viewer, candidate))
                .map(candidate -> new Target(candidate.getUniqueId(), candidate.getName()))
                .sorted(Comparator.comparing(Target::name, String.CASE_INSENSITIVE_ORDER).thenComparing(Target::name))
                .toList();
    }

    private boolean stillAvailable(Player viewer, Target target) {
        Player candidate = plugin.getServer().getPlayer(target.uuid());
        return candidate != null && candidate.getName().equals(target.name()) && visible(viewer, candidate);
    }

    private boolean visible(Player viewer, Player candidate) {
        return candidate.isOnline() && !viewer.getUniqueId().equals(candidate.getUniqueId())
                && viewer.canSee(candidate) && !BukkitUser.adapt(candidate, plugin).isVanished()
                && USERNAME.matcher(candidate.getName()).matches();
    }

    private Selection selection(Player viewer, String ticket) {
        Selection current = selections.get(viewer.getUniqueId());
        return current != null && current.ticket.equals(ticket) ? current : null;
    }

    private static boolean isPicker(String id) {
        return STUDIO.equals(id) || DEFAULT.equals(id) || READY.equals(id);
    }

    enum TargetCommand {
        TPA("tpa", "Teleport Request", ""), TRADE("trade", "Trade", ""),
        MSG("msg", "Private Message", " "), PAY("pay", "Send Money", " "),
        POINTS_PAY("points pay", "Send Points", " ");

        private static final Pattern BARE_POINTS_PAY = Pattern.compile("/points\\s+pay");
        private final String command;
        private final String title;
        private final String suffix;

        TargetCommand(String command, String title, String suffix) {
            this.command = command;
            this.title = title;
            this.suffix = suffix;
        }

        static TargetCommand parse(String message) {
            String command = message.strip().toLowerCase(Locale.ROOT);
            return switch (command) {
                case "/tpa" -> TPA;
                case "/trade" -> TRADE;
                case "/msg" -> MSG;
                case "/pay" -> PAY;
                default -> BARE_POINTS_PAY.matcher(command).matches() ? POINTS_PAY : null;
            };
        }

        String suggestion(String player) {
            return "/" + command + " " + player + suffix;
        }
    }

    private record Target(UUID uuid, String name) { }

    private static final class Selection {
        private final String ticket = UUID.randomUUID().toString();
        private final TargetCommand command;
        private List<Target> targets = List.of();
        private List<Target> visible = List.of();
        private int page;
        private Target selected;

        private Selection(TargetCommand command) {
            this.command = command;
        }
    }
}
