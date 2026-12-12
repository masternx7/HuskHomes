/*
 * This file is part of HuskHomes, licensed under the Apache License 2.0.
 *
 *  Copyright (c) William278 <will27528@gmail.com>
 *  Copyright (c) contributors
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */

package net.william278.huskhomes.listener;

import com.destroystokyo.paper.event.player.PlayerSetSpawnEvent;
import com.destroystokyo.paper.profile.PlayerProfile;
import net.william278.huskhomes.BukkitHuskHomes;
import net.william278.huskhomes.PaperHuskHomes;
import net.william278.huskhomes.config.Settings;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.logging.Level;

public class PaperEventListener extends BukkitEventListener implements Listener {

    private boolean canvasRespawnEvents;
    private boolean canvasTeleportEvents;

    public PaperEventListener(@NotNull PaperHuskHomes plugin) {
        super(plugin);
        this.usePaperEvents = true;
    }

    @Override
    public void register() {
        // Canvas publishes separate completion events for region-threaded respawns and teleports.
        canvasRespawnEvents = registerCanvasEvent("PlayerPostRespawnAsyncEvent", PlayerEvent.class,
                "getRespawnReason", this::onCanvasRespawn);
        canvasTeleportEvents = registerCanvasEvent("EntityPostTeleportAsyncEvent", EntityEvent.class,
                "getFrom", this::onCanvasTeleport);
        super.register();
    }

    @Override
    protected void registerInitialSpawnEvent() {
        // Older Paper versions only expose the Spigot event.
        try {
            final Class<? extends Event> type = Class.forName(
                    "io.papermc.paper.event.player.AsyncPlayerSpawnLocationEvent",
                    false, Player.class.getClassLoader()).asSubclass(Event.class);
            final var isNewPlayer = type.getMethod("isNewPlayer");
            final var getConnection = type.getMethod("getConnection");
            final var getProfile = getConnection.getReturnType().getMethod("getProfile");
            final var setSpawnLocation = type.getMethod("setSpawnLocation", Location.class);
            getPlugin().getServer().getPluginManager().registerEvent(type, this, EventPriority.HIGHEST,
                    (listener, event) -> {
                        try {
                            if (!(boolean) isNewPlayer.invoke(event)) {
                                return;
                            }
                            final var profile = (PlayerProfile) getProfile.invoke(getConnection.invoke(event));
                            if (profile.getId() != null) {
                                final var spawn = getInitialBedrockSpawn(profile.getId());
                                if (spawn.isPresent()) {
                                    setSpawnLocation.invoke(event, spawn.get());
                                }
                            }
                        } catch (ReflectiveOperationException e) {
                            getPlugin().log(Level.WARNING, "Could not set the Bedrock initial spawn", e);
                        }
                    }, getPlugin());
        } catch (ClassNotFoundException e) {
            super.registerInitialSpawnEvent();
        } catch (ReflectiveOperationException | ClassCastException e) {
            getPlugin().log(Level.WARNING, "Could not register the Paper initial spawn event", e);
            super.registerInitialSpawnEvent();
        }
    }

    private <T extends Event> boolean registerCanvasEvent(@NotNull String name, @NotNull Class<T> base,
                                                         @NotNull String accessor,
                                                         @NotNull BiConsumer<T, Object> handler) {
        try {
            final Class<? extends T> type = Class.forName("io.canvasmc.canvas.event." + name,
                    false, Player.class.getClassLoader()).asSubclass(base);
            final var method = type.getMethod(accessor);
            getPlugin().getServer().getPluginManager().registerEvent(type, this, EventPriority.MONITOR,
                    (listener, event) -> {
                        try {
                            handler.accept(type.cast(event), method.invoke(event));
                        } catch (ReflectiveOperationException e) {
                            getPlugin().log(Level.WARNING, "Could not read Canvas event " + name, e);
                        }
                    }, getPlugin(), true);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        } catch (ReflectiveOperationException | ClassCastException e) {
            getPlugin().log(Level.WARNING, "Could not register Canvas event " + name, e);
            return false;
        }
    }

    private void onCanvasRespawn(@NotNull PlayerEvent event, @NotNull Object reason) {
        handleRespawn(event.getPlayer(), (PlayerRespawnEvent.RespawnReason) reason);
    }

    private void onCanvasTeleport(@NotNull EntityEvent event, @NotNull Object from) {
        if (event.getEntity() instanceof Player player && !player.hasMetadata("NPC")
                && !Objects.equals(((Location) from).getWorld(), player.getWorld())) {
            super.handlePlayerChangedWorld(getPlugin().getOnlineUser(player));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    @Override
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        if (!canvasTeleportEvents) {
            super.onPlayerChangedWorld(event);
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onPlayerUpdateRespawnLocation(PlayerSetSpawnEvent event) {
        final Settings.CrossServerSettings crossServer = getPlugin().getSettings().getCrossServer();
        if (!(crossServer.isEnabled() && crossServer.isGlobalRespawning())) {
            return;
        }

        // Ensure the updated location is correct
        final Location location = event.getLocation();
        if (location == null) {
            return;
        }

        // Update the player's respawn location
        this.handlePlayerUpdateSpawnPoint(
                getPlugin().getOnlineUser(event.getPlayer()),
                BukkitHuskHomes.Adapter.adapt(location, getPlugin().getServerName())
        );
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    @Override
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        if (!canvasRespawnEvents) {
            handleRespawn(event.getPlayer(), event.getRespawnReason());
        }
    }

    private void handleRespawn(@NotNull Player player, @NotNull PlayerRespawnEvent.RespawnReason reason) {
        final var user = getPlugin().getOnlineUser(player);
        if (reason == PlayerRespawnEvent.RespawnReason.DEATH) {
            super.handlePlayerRespawn(user);
        }
    }

    @NotNull
    @Override
    public PaperHuskHomes getPlugin() {
        return (PaperHuskHomes) super.getPlugin();
    }

}
