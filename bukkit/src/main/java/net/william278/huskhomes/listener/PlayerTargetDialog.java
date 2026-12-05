package net.william278.huskhomes.listener;

import ai.resourcepack.dialogs.api.ClickContext;
import ai.resourcepack.dialogs.api.DialogEngine;
import ai.resourcepack.dialogs.api.DialogEngineAPI;
import ai.resourcepack.dialogs.api.event.DialogCloseEvent;
import ai.resourcepack.dialogs.api.event.DialogOpenEvent;
import net.william278.huskhomes.BukkitHuskHomes;
import net.william278.huskhomes.command.BukkitCommand;
import net.william278.huskhomes.config.PlayerTargetCommands.Entry;
import net.william278.huskhomes.config.PlayerTargetCommands.Mode;
import net.william278.huskhomes.user.BukkitUser;
import net.william278.huskhomes.user.User;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

public final class PlayerTargetDialog implements Listener {
    private static final String STUDIO = "menu2:player_target";
    private static final String DEFAULT = "huskhomes:player_target_v2";
    private static final String FORM = "huskhomes:player_target_input";
    private static final String SEARCH = "huskhomes:player_target_search";
    private static final String SUGGEST = "huskhomes:player_target_suggest";
    private static final String TICKET = "hh_target_ticket";
    private static final String RESOURCE = "player-target-dialogs/player-target-flow.yml";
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
            return selection == null ? List.of() : selection.visible.stream()
                    .map(name -> Map.of("name", name)).toList();
        });
        dialogs.registerAction(plugin, "huskhomes:player-target", this::click);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        new TradeRequestDialogs(plugin, dialogs);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Entry command = plugin.getPlayerTargetCommands().match(event.getMessage());
        if (command == null) {
            return;
        }
        Player viewer = event.getPlayer();
        String label = command.command().split(" ", 2)[0];
        var registered = plugin.getMorePaperLib().commandRegistration().getServerCommandMap().getCommand(label);
        if (registered instanceof BukkitCommand huskCommand && !huskCommand.testPermissionSilent(viewer)) {
            return;
        }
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

        Entry command = selection.command;
        values.put("hh_target_command", command.command());
        values.put("hh_target_title", command.title());
        values.put("hh_target_error", selection.error);
        values.put("hh_target_query", selection.query);
        values.put("hh_target_argument", selection.argument);

        if (id.equals(FORM) || id.equals(SUGGEST)) {
            if (selection.selected == null) {
                event.setCancelled(true);
                return;
            }
            values.put("hh_target_selected", selection.selected);
            values.put("hh_target_suggestion", command.suggestion(selection.selected));
            values.put("hh_target_input_label", command.mode() == Mode.MESSAGE ? "Message" : "Amount");
            values.put("hh_target_input_hint", switch (command.mode()) {
                case MONEY -> "Enter a positive amount of money.";
                case POINTS -> "Enter a positive whole number of points.";
                default -> "Enter the message you want to send.";
            });
            return;
        }
        if (id.equals(SEARCH)) {
            return;
        }

        String query = selection.query.toLowerCase(Locale.ROOT);
        List<String> targets = available(viewer, selection).stream()
                .filter(name -> name.toLowerCase(Locale.ROOT).contains(query)).toList();
        int pages = Math.max(1, (targets.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        selection.page = Math.min(selection.page, pages - 1);
        int start = selection.page * PAGE_SIZE;
        selection.visible = targets.subList(start, Math.min(start + PAGE_SIZE, targets.size()));
        values.put("hh_target_count", Integer.toString(targets.size()));
        values.put("hh_target_page", (selection.page + 1) + " / " + pages);
        values.put("hh_target_previous", Boolean.toString(selection.page > 0));
        values.put("hh_target_next", Boolean.toString(selection.page + 1 < pages));
        values.put("hh_target_state", targets.isEmpty() ? "EMPTY" : "PLAYERS");
        for (int i = 0; i < PAGE_SIZE; i++) {
            boolean present = i < selection.visible.size();
            values.put("hh_target_present_" + i, Boolean.toString(present));
            values.put("hh_target_name_" + i, present ? selection.visible.get(i) : "");
        }
    }

    private void click(ClickContext context, String action) {
        Player viewer = context.viewer();
        Selection selection = selection(viewer, context.get(TICKET));
        if (selection == null || !isPicker(context.dialogId())) {
            return;
        }
        if (context.dialogId().equals(FORM) && action.equals("submit")) {
            submit(context, selection);
            return;
        }
        if (context.dialogId().equals(SEARCH) && action.equals("apply-search")) {
            String input = context.inputs().getOrDefault("hh_target_search_input", "").strip();
            if (!input.isEmpty() && !USERNAME.matcher(input).matches()) {
                selection.error = "Enter a valid player name or part of a name.";
                context.refresh();
                return;
            }
            selection.query = input;
            selection.error = "";
            selection.page = 0;
            context.back();
            return;
        }
        if (!context.dialogId().equals(STUDIO) && !context.dialogId().equals(DEFAULT)) {
            return;
        }

        selection.error = "";
        switch (action) {
            case "previous" -> selection.page = Math.max(0, selection.page - 1);
            case "next" -> selection.page++;
            case "refresh" -> { }
            case "search" -> {
                context.open(SEARCH, Map.of());
                return;
            }
            case "clear-search" -> {
                selection.query = "";
                selection.page = 0;
            }
            case "choose" -> {
                String name = context.row().get("name");
                if (name != null && selection.visible.contains(name)) {
                    choose(context, selection, name);
                    return;
                }
            }
            default -> {
                if (action.matches("select [0-7]")) {
                    int index = action.charAt(action.length() - 1) - '0';
                    if (index < selection.visible.size()) {
                        choose(context, selection, selection.visible.get(index));
                        return;
                    }
                }
            }
        }
        context.refresh();
    }

    private void choose(ClickContext context, Selection selection, String candidate) {
        if (!available(context.viewer(), selection).contains(candidate)) {
            selection.error = "This player is no longer available.";
            context.refresh();
            return;
        }
        selection.selected = candidate;
        switch (selection.command.mode()) {
            case EXECUTE -> execute(context, selection, null);
            case SUGGEST -> context.open(SUGGEST, Map.of());
            default -> context.open(FORM, Map.of());
        }
    }

    private void submit(ClickContext context, Selection selection) {
        if (selection.selected == null || !available(context.viewer(), selection).contains(selection.selected)) {
            selection.error = "This player is no longer available.";
            context.refresh();
            return;
        }
        selection.argument = context.inputs().getOrDefault("hh_target_input", "");
        String argument = selection.command.mode().argument(selection.argument);
        if (argument == null) {
            selection.error = switch (selection.command.mode()) {
                case MONEY -> "Enter a positive amount of money.";
                case POINTS -> "Enter a positive whole number of points.";
                default -> "Enter a message before sending.";
            };
            context.refresh();
            return;
        }
        execute(context, selection, argument);
    }

    private void execute(ClickContext context, Selection selection, String argument) {
        String command = selection.command.commandFor(selection.selected, argument);
        Player viewer = context.viewer();
        selection.error = "";
        context.close();
        dispatch(plugin, viewer, command);
    }

    static void dispatch(BukkitHuskHomes plugin, Player viewer, String command) {
        PlayerCommandPreprocessEvent event = new PlayerCommandPreprocessEvent(viewer, "/" + command);
        plugin.getServer().getPluginManager().callEvent(event);
        if (!event.isCancelled() && event.getMessage().startsWith("/")) {
            viewer.performCommand(event.getMessage().substring(1));
        }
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

    private List<String> available(Player viewer, Selection selection) {
        boolean nearbyOnly = selection.command.command().equals("trade");
        Map<String, String> names = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Set<String> local = new HashSet<>();
        Location origin = nearbyOnly ? viewer.getLocation() : null;
        for (Player candidate : plugin.getServer().getOnlinePlayers()) {
            String name = candidate.getName();
            local.add(name.toLowerCase(Locale.ROOT));
            if (!candidate.isOnline() || viewer.getUniqueId().equals(candidate.getUniqueId())
                    || !viewer.canSee(candidate) || BukkitUser.adapt(candidate, plugin).isVanished()
                    || candidate.hasMetadata("NPC") || !USERNAME.matcher(name).matches()) {
                continue;
            }
            if (nearbyOnly) {
                Location position = candidate.getLocation();
                if (origin.getWorld() != position.getWorld() || origin.distanceSquared(position) > 100) {
                    continue;
                }
            }
            names.put(name, name);
        }
        if (!nearbyOnly) {
            local.add(viewer.getName().toLowerCase(Locale.ROOT));
            for (List<User> server : plugin.getGlobalUserList().values()) {
                for (User user : new ArrayList<>(server)) {
                    if (user != null) {
                        addRemote(names, local, user.getName());
                    }
                }
            }
            for (Object name : networkTabList()) {
                if (name instanceof String username) {
                    addRemote(names, local, username);
                }
            }
        }
        return List.copyOf(names.values());
    }

    private static void addRemote(Map<String, String> names, Set<String> local, String name) {
        if (name != null && USERNAME.matcher(name).matches() && !local.contains(name.toLowerCase(Locale.ROOT))) {
            names.putIfAbsent(name, name);
        }
    }

    private Collection<?> networkTabList() {
        Plugin economy = plugin.getServer().getPluginManager().getPlugin("XConomy");
        if (economy != null && economy.isEnabled()) {
            try {
                Class<?> tabList = Class.forName("me.yic.xconomy.utils.TabListCon", true, economy.getClass().getClassLoader());
                Object result = tabList.getMethod("get_Tab_PlayerList").invoke(null);
                if (result instanceof Collection<?> players) {
                    return new ArrayList<>(players);
                }
            } catch (ReflectiveOperationException | LinkageError ignored) {
                // HuskHomes' own network list remains available.
            }
        }
        return List.of();
    }

    private Selection selection(Player viewer, String ticket) {
        Selection current = selections.get(viewer.getUniqueId());
        return current != null && current.ticket.equals(ticket) ? current : null;
    }

    private static boolean isPicker(String id) {
        return STUDIO.equals(id) || DEFAULT.equals(id) || FORM.equals(id) || SEARCH.equals(id) || SUGGEST.equals(id);
    }

    private static final class Selection {
        private final String ticket = UUID.randomUUID().toString();
        private final Entry command;
        private List<String> visible = List.of();
        private int page;
        private String query = "";
        private String argument = "";
        private String error = "";
        private String selected;

        private Selection(Entry command) {
            this.command = command;
        }
    }
}
