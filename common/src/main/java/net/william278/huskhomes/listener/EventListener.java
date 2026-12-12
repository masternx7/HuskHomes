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

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import net.william278.huskhomes.HuskHomes;
import net.william278.huskhomes.command.BackCommand;
import net.william278.huskhomes.config.Settings;
import net.william278.huskhomes.manager.WorldBalanceManager;
import net.william278.huskhomes.network.Broker;
import net.william278.huskhomes.network.Message;
import net.william278.huskhomes.network.Payload;
import net.william278.huskhomes.position.Position;
import net.william278.huskhomes.position.World;
import net.william278.huskhomes.teleport.Teleport;
import net.william278.huskhomes.teleport.TeleportBuilder;
import net.william278.huskhomes.teleport.TeleportationException;
import net.william278.huskhomes.user.OnlineUser;
import net.william278.huskhomes.user.User;
import org.jetbrains.annotations.Blocking;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * A handler for when events take place.
 */
@AllArgsConstructor(access = AccessLevel.PROTECTED)
public abstract class EventListener {

    @NotNull
    private final HuskHomes plugin;

    public abstract void register();

    /**
     * Handle when a {@link OnlineUser} joins the server.
     *
     * @param onlineUser the joining {@link OnlineUser}
     */
    protected final void handlePlayerJoin(@NotNull OnlineUser onlineUser) {
        handlePlayerJoin(onlineUser, true, false);
    }

    protected final void handlePlayerJoin(@NotNull OnlineUser onlineUser, boolean firstJoinEligible,
                                          boolean atBedrockJoinSpawn) {
        plugin.runAsync(() -> {
            // Check whether this is the user's first join before creating their data
            final boolean firstJoin = firstJoinEligible
                    && plugin.getDatabase().getUser(onlineUser.getUuid()).isEmpty();

            // Ensure the user is in the database
            plugin.getDatabase().ensureUser(onlineUser);
            plugin.getCurrentlyOnWarmup().remove(onlineUser.getUuid());

            // Handle cross-server checks
            if (plugin.getSettings().getCrossServer().isEnabled()) {
                this.handleInboundTeleport(onlineUser);

                // Synchronize the global player list
                plugin.runSyncDelayed(() -> this.updateUserList(
                                onlineUser,
                                plugin.getOnlineUsers().stream().map(u -> (User) u).toList()),
                        onlineUser,
                        40L
                );

                // Request updated player lists from other servers
                if (plugin.getOnlineUsers().size() == 1) {
                    plugin.getManager().homes().updatePublicHomeCache();
                    plugin.getManager().warps().updateWarpCache();
                }
            }

            // Cache this user's homes
            plugin.getManager().homes().cacheUserHomes(onlineUser);

            // Set their ignoring requests state
            plugin.getDatabase().getUser(onlineUser.getUuid()).ifPresent(userData -> {
                plugin.getSavedUsers().add(userData);

                // Send a reminder message if they are still ignoring requests
                if (userData.isIgnoringTeleports()) {
                    plugin.getLocales().getRawLocale("tpignore_on_notification", plugin.getLocales()
                            .getRawLocale("tpignore_toggle_button")
                            .orElse("")).ifPresent(locale -> onlineUser.sendMessage(plugin.getLocales().format(locale)));
                }

                // Send a reminder message if they are still not accepting teleports
                if (!userData.isAcceptingTeleports()) {
                    plugin.getLocales().getRawLocale("tptoggle_on_notification", plugin.getLocales()
                            .getRawLocale("tptoggle_toggle_button")
                            .orElse("")).ifPresent(locale -> onlineUser.sendMessage(plugin.getLocales().format(locale)));
                }
            });

            // Send first-time joiners to the first-join spawn; balance other joins
            if (firstJoin && (atBedrockJoinSpawn || this.handleFirstJoinSpawn(onlineUser))) {
                return;
            }
            this.scheduleWorldBalance(onlineUser);
        });
    }

    /**
     * Teleport a first-time joiner to the configured first-join spawn on this server.
     *
     * @param onlineUser the joining {@link OnlineUser}
     * @return {@code true} if a first-join spawn was scheduled
     */
    private boolean handleFirstJoinSpawn(@NotNull OnlineUser onlineUser) {
        final Optional<Position> spawn = plugin.getFirstSpawnPosition(onlineUser.isBedrockPlayer());
        if (spawn.isEmpty()) {
            return false;
        }

        // Don't let the world balancer override the first-join spawn
        plugin.getManager().worldBalance().suppressNextChange(onlineUser);
        plugin.runSyncDelayed(() -> {
            if (plugin.getOnlineUserMap().get(onlineUser.getUuid()) == onlineUser) {
                Teleport.builder(plugin)
                        .teleporter(onlineUser)
                        .target(spawn.get())
                        .updateLastPosition(false)
                        .buildAndComplete(false);
            }
        }, onlineUser, 40L);
        return true;
    }

    /**
     * Schedule a world balance check after a player joins.
     *
     * @param onlineUser the joining {@link OnlineUser}
     */
    private void scheduleWorldBalance(@NotNull OnlineUser onlineUser) {
        plugin.runSyncDelayed(() -> plugin.runAsync(() ->
                plugin.getManager().worldBalance().balance(onlineUser)), onlineUser, 20L);
    }

    /**
     * Handle when an {@link OnlineUser} changes worlds.
     *
     * @param onlineUser the user who changed worlds
     */
    protected final void handlePlayerChangedWorld(@NotNull OnlineUser onlineUser) {
        final WorldBalanceManager manager = plugin.getManager().worldBalance();

        // Skip the world change caused by the plugin's own balance teleport
        if (manager.isBalancing(onlineUser.getUuid())) {
            manager.finishBalance(onlineUser.getUuid());
            return;
        }
        if (!plugin.getWorldBalance().isEnabled()) {
            return;
        }

        final World enteredWorld = onlineUser.getPosition().getWorld();
        plugin.runSyncDelayed(() -> {
            if (onlineUser.isValid() && enteredWorld.equals(onlineUser.getPosition().getWorld())) {
                plugin.runAsync(() -> manager.balance(onlineUser));
            }
        }, onlineUser, 1L);
    }

    /**
     * Handle when a {@link OnlineUser} leaves the server.
     *
     * @param online the leaving {@link OnlineUser}
     */
    protected final void handlePlayerLeave(@NotNull OnlineUser online) {
        plugin.getOnlineUserMap().remove(online.getUuid());
        plugin.getManager().worldBalance().finishBalance(online.getUuid());
        online.removeInvulnerabilityIfPermitted();

        plugin.runAsync(() -> {
            // Set offline position
            plugin.getDatabase().setOfflinePosition(online, online.getPosition());

            // Remove this user's home cache
            plugin.getManager().homes().removeUserHomes(online);

            // Update global lists
            if (plugin.getSettings().getCrossServer().isEnabled()) {
                final List<User> users = plugin.getOnlineUsers().stream().map(u -> (User) u).toList();
                if (plugin.getSettings().getCrossServer().getBrokerType() == Broker.Type.REDIS) {
                    this.updateUserList(online, users);
                    return;
                }

                plugin.getOnlineUsers().stream()
                        .filter(user -> !user.equals(online))
                        .findAny()
                        .ifPresent(player -> this.updateUserList(player, users));
            }
        });
    }

    /**
     * Handle inbound cross-server teleports.
     *
     * @param teleporter user to handle the checks for
     */
    private void handleInboundTeleport(@NotNull OnlineUser teleporter) {
        plugin.getDatabase().getCurrentTeleport(teleporter).ifPresent(teleport -> {
            if (teleport.getType() == Teleport.Type.RESPAWN) {
                handleInboundRespawn(teleporter);
                return;
            }

            try {
                teleporter.teleportLocally(
                        (Position) teleport.getTarget(),
                        plugin.getSettings().getGeneral().isTeleportAsync()
                );
            } catch (TeleportationException e) {
                e.displayMessage(teleporter);
            }
            plugin.getDatabase().clearCurrentTeleport(teleporter);
            teleport.displayTeleportingComplete(teleporter);
            teleporter.handleInvulnerability();
        });
    }

    /**
     * Handle an inbound global respawn.
     *
     * @param teleporter the user to handle the checks for
     */
    private void handleInboundRespawn(@NotNull OnlineUser teleporter) {
        withBedSpawn(teleporter, bedPosition -> completeInboundRespawn(teleporter, bedPosition));
    }

    private void completeInboundRespawn(@NotNull OnlineUser teleporter, @NotNull Optional<Position> bedPosition) {
        if (bedPosition.isEmpty()) {
            plugin.getSpawn(teleporter.isBedrockPlayer()).ifPresent(spawn -> {
                if (plugin.getSettings().getCrossServer().isEnabled()
                        && !spawn.getServer().equals(plugin.getServerName())) {
                    plugin.runSyncDelayed(() -> Teleport.builder(plugin)
                            .teleporter(teleporter)
                            .target(spawn)
                            .updateLastPosition(false)
                            .buildAndComplete(false), teleporter, 40L);
                } else {
                    try {
                        teleporter.teleportLocally(spawn, plugin.getSettings().getGeneral().isTeleportAsync());
                    } catch (TeleportationException e) {
                        e.displayMessage(teleporter);
                    }
                }
                teleporter.sendTranslatableMessage("block.minecraft.spawn.not_valid");
            });
        } else {
            try {
                teleporter.teleportLocally(bedPosition.get(), plugin.getSettings().getGeneral().isTeleportAsync());
            } catch (TeleportationException e) {
                e.displayMessage(teleporter);
            }
        }
        plugin.getDatabase().clearCurrentTeleport(teleporter);
        plugin.getDatabase().setRespawnPosition(teleporter, bedPosition.orElse(null));
    }

    // Synchronize the global player list
    private void updateUserList(@NotNull OnlineUser user, @NotNull List<User> localPlayerList) {
        plugin.getBroker().ifPresent(broker -> {
            // Send this server's player list to all servers
            Message.builder()
                    .type(Message.MessageType.UPDATE_USER_LIST)
                    .target(Message.TARGET_ALL, Message.TargetType.SERVER)
                    .payload(Payload.userList(localPlayerList))
                    .build().send(broker, user);

            // Clear cached global player lists and request updated lists from all servers
            if (plugin.getOnlineUsers().size() == 1) {
                plugin.getGlobalUserList().clear();
                Message.builder()
                        .type(Message.MessageType.REQUEST_USER_LIST)
                        .target(Message.TARGET_ALL, Message.TargetType.SERVER)
                        .build().send(broker, user);
            }
        });
    }

    /**
     * Handle when a {@link OnlineUser} dies.
     *
     * @param onlineUser the {@link OnlineUser} who died
     */
    protected final void handlePlayerDeath(@NotNull OnlineUser onlineUser) {
        final Position lastPosition = onlineUser.getPosition();
        final World lastWorld = lastPosition.getWorld();

        // Check the user can use /back to return here
        final BackCommand command = plugin.getCommand(BackCommand.class).orElse(null);
        if (command == null || !onlineUser.hasPermission(command.getPermission()) ||
                !onlineUser.hasPermission(command.getPermission("death"))) {
            return;
        }
        final Settings.GeneralSettings.BackCommandSettings back = plugin.getSettings().getGeneral().getBackCommand();
        if (!back.isReturnByDeath() || !back.canReturnToWorld(lastWorld)) {
            return;
        }

        // Update the player's last position
        plugin.runAsync(() -> {
            plugin.getDatabase().setLastPosition(onlineUser, lastPosition);
            plugin.getLocales().getLocale("return_by_death_notification")
                    .ifPresent(onlineUser::sendMessage);
        });
    }

    /**
     * Handle when a {@link OnlineUser} respawns after dying.
     *
     * @param onlineUser the respawning {@link OnlineUser}
     */
    protected final void handlePlayerRespawn(@NotNull OnlineUser onlineUser) {
        final Settings.CrossServerSettings crossServer = plugin.getSettings().getCrossServer();
        if (!crossServer.isEnabled() || !crossServer.isGlobalRespawning()) {
            return;
        }
        plugin.runSyncDelayed(() -> {
            if (onlineUser.isValid() && plugin.getOnlineUserMap().get(onlineUser.getUuid()) == onlineUser) {
                plugin.runAsync(() -> this.respawnGlobally(onlineUser));
            }
        }, onlineUser, 1L);
    }

    // Respawn a player to where they should be
    @Blocking
    private void respawnGlobally(@NotNull OnlineUser onlineUser) {
        final Optional<Position> respawn = plugin.getDatabase().getRespawnPosition(onlineUser);
        if (respawn.isPresent() && respawn.get().getServer().equals(plugin.getServerName())) {
            withBedSpawn(onlineUser, bed -> completeGlobalRespawn(onlineUser,
                    bed.isPresent() ? respawn : Optional.empty()));
            return;
        }
        completeGlobalRespawn(onlineUser, respawn);
    }

    private void withBedSpawn(@NotNull OnlineUser user, @NotNull Consumer<Optional<Position>> complete) {
        plugin.runSync(() -> user.getBedSpawnPositionAsync().whenComplete((position, error) -> {
            if (error != null) {
                plugin.log(Level.WARNING, "Could not resolve respawn position for " + user.getName(), error);
                return;
            }
            plugin.runAsync(() -> {
                if (plugin.getOnlineUserMap().get(user.getUuid()) == user) {
                    complete.accept(position);
                }
            });
        }), user);
    }

    private void completeGlobalRespawn(@NotNull OnlineUser onlineUser, @NotNull Optional<Position> respawn) {
        final TeleportBuilder builder = Teleport.builder(plugin)
                .teleporter(onlineUser)
                .type(Teleport.Type.RESPAWN)
                .updateLastPosition(false);

        respawn
                .or(() -> {
                    builder.type(Teleport.Type.TELEPORT);
                    return plugin.getSpawn(onlineUser.isBedrockPlayer());
                })
                .ifPresent(pos -> {
                    builder.target(pos);
                    try {
                        builder.toTeleport().execute();
                    } catch (TeleportationException e) {
                        e.displayMessage(onlineUser);
                    }
                });
    }

    /**
     * Handle when a player teleports.
     * When save_on_teleport_event in config is true and the world can be return, set user's last position.
     *
     * @param onlineUser     the {@link OnlineUser} who teleported
     * @param sourcePosition the source {@link Position} they came from
     */
    protected final void handlePlayerTeleport(@NotNull OnlineUser onlineUser, @NotNull Position sourcePosition) {
        final Settings.GeneralSettings.BackCommandSettings back = plugin.getSettings().getGeneral().getBackCommand();
        if (back.isSaveOnTeleportEvent() && back.canReturnToWorld(sourcePosition.getWorld())) {
        // Set the player's last position
        plugin.runAsync(() -> plugin.getDatabase().setLastPosition(onlineUser, sourcePosition));
        }

    }

    /**
     * Handle when an {@link OnlineUser}'s spawn point is updated.
     *
     * @param onlineUser the {@link OnlineUser} whose spawn point was updated
     * @param position   the new spawn point
     */
    protected final void handlePlayerUpdateSpawnPoint(@NotNull OnlineUser onlineUser, @NotNull Position position) {
        if (!plugin.getSettings().getGeneral().isAlwaysRespawnAtSpawn()
                && plugin.getSettings().getCrossServer().isEnabled()
                && plugin.getSettings().getCrossServer().isGlobalRespawning()) {
            plugin.runAsync(() -> plugin.getDatabase().setRespawnPosition(onlineUser, position));
        }
    }

    @NotNull
    protected HuskHomes getPlugin() {
        return plugin;
    }

}
