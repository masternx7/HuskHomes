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

package net.william278.huskhomes.manager;

import net.william278.huskhomes.HuskHomes;
import net.william278.huskhomes.config.WorldBalance;
import net.william278.huskhomes.position.Position;
import net.william278.huskhomes.position.World;
import net.william278.huskhomes.teleport.Teleport;
import net.william278.huskhomes.user.OnlineUser;
import org.jetbrains.annotations.NotNull;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Balances players between configured groups of worlds.
 */
public class WorldBalanceManager {

    private final HuskHomes plugin;
    private final Set<UUID> balancing;

    protected WorldBalanceManager(@NotNull HuskHomes plugin) {
        this.plugin = plugin;
        this.balancing = ConcurrentHashMap.newKeySet();
    }

    /**
     * Balance a player between the worlds in their current world's group.
     *
     * <p>If the player's current world is in a configured group, and another world in that group
     * has fewer players, the player will be teleported to that world at the same coordinates.
     *
     * @param user the player to balance
     */
    public void balance(@NotNull OnlineUser user) {
        final WorldBalance settings = plugin.getWorldBalance();
        if (!settings.isEnabled() || settings.getGroups().isEmpty()) {
            return;
        }

        final String currentWorldName = user.getPosition().getWorld().getName();
        final Optional<Map.Entry<String, List<String>>> optionalGroup = settings.getGroups().entrySet().stream()
                .filter(entry -> entry.getValue().stream()
                        .anyMatch(world -> world.equalsIgnoreCase(currentWorldName)))
                .findFirst();
        if (optionalGroup.isEmpty()) {
            return;
        }

        // Only consider worlds loaded on this server
        final Map<String, String> localWorlds = new LinkedHashMap<>();
        plugin.getWorlds().forEach(world -> localWorlds.put(
                world.getName().toLowerCase(Locale.ENGLISH), world.getName()));
        final List<String> worlds = optionalGroup.get().getValue().stream()
                .filter(world -> localWorlds.containsKey(world.toLowerCase(Locale.ENGLISH)))
                .toList();
        if (worlds.size() < 2) {
            return;
        }
        final String current = worlds.stream()
                .filter(world -> world.equalsIgnoreCase(currentWorldName))
                .findFirst()
                .orElse(null);
        if (current == null) {
            return;
        }

        // Count players in each world of the group
        final Map<String, Integer> counts = new LinkedHashMap<>();
        worlds.forEach(world -> counts.put(world, 0));
        for (OnlineUser online : plugin.getOnlineUsers()) {
            final String worldName = online.getPosition().getWorld().getName();
            worlds.stream()
                    .filter(world -> world.equalsIgnoreCase(worldName))
                    .findFirst()
                    .ifPresent(world -> counts.merge(world, 1, Integer::sum));
        }

        // If the current world isn't sufficiently more crowded than the least crowded, don't move the player
        final int least = counts.values().stream().mapToInt(Integer::intValue).min().orElse(0);
        final int minimumDifference = Math.max(1, settings.getMinimumDifference());
        if (counts.get(current) - least < minimumDifference) {
            return;
        }

        final String target = counts.entrySet().stream()
                .filter(entry -> entry.getValue() == least)
                .map(Map.Entry::getKey)
                .findFirst()
                .orElse(null);
        if (target == null || target.equalsIgnoreCase(current)) {
            return;
        }

        final Optional<World> targetWorld = plugin.getWorlds().stream()
                .filter(world -> world.getName().equalsIgnoreCase(target))
                .findFirst();
        if (targetWorld.isEmpty()) {
            return;
        }

        // Keep the player at the same coordinates in the target world
        final Position position = user.getPosition();
        final Position destination = Position.at(
                position.getX(), position.getY(), position.getZ(), position.getYaw(), position.getPitch(),
                targetWorld.get(), plugin.getServerName()
        );

        // Prevent the resulting world change from being balanced again
        if (!this.balancing.add(user.getUuid())) {
            return;
        }
        this.scheduleGuardRemoval(user);

        plugin.getLocales().getLocale("world_balance_teleported", targetWorld.get().getName())
                .ifPresent(user::sendMessage);
        Teleport.builder(plugin)
                .teleporter(user)
                .target(destination)
                .updateLastPosition(false)
                .buildAndComplete(false);
    }

    /**
     * Suppress the next world change made by a player from being balanced.
     *
     * <p>Used for teleports initiated by the plugin (e.g. first-join spawns) that should not be
     * overridden by the world balancer.
     *
     * @param user the player whose next world change should be suppressed
     */
    public void suppressNextChange(@NotNull OnlineUser user) {
        if (this.balancing.add(user.getUuid())) {
            this.scheduleGuardRemoval(user);
        }
    }

    /**
     * Return whether the player is currently being balanced (or has a pending balance).
     *
     * @param uuid the player's UUID
     * @return {@code true} if the player is being balanced
     */
    public boolean isBalancing(@NotNull UUID uuid) {
        return this.balancing.contains(uuid);
    }

    /**
     * Clear the balance guard for a player (e.g. after their balance teleport completes).
     *
     * @param uuid the player's UUID
     */
    public void finishBalance(@NotNull UUID uuid) {
        this.balancing.remove(uuid);
    }

    private void scheduleGuardRemoval(@NotNull OnlineUser user) {
        // Safety net in case the teleport is cancelled or otherwise does not trigger a world change
        plugin.runSyncDelayed(() -> this.balancing.remove(user.getUuid()), user, 100L);
    }
}
