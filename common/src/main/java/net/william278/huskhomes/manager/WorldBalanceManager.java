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
import net.william278.huskhomes.position.Warp;
import net.william278.huskhomes.position.World;
import net.william278.huskhomes.teleport.Teleport;
import net.william278.huskhomes.user.OnlineUser;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Balances players between configured groups of worlds.
 */
public class WorldBalanceManager {

    private final HuskHomes plugin;
    private final Map<UUID, Object> balancing = new ConcurrentHashMap<>();

    protected WorldBalanceManager(@NotNull HuskHomes plugin) {
        this.plugin = plugin;
    }

    /**
     * Resolve the configured route for a local /warp, retaining the primary warp on ties.
     * An empty result leaves the usual world-change balancing in effect.
     */
    public Optional<Warp> routeWarp(@NotNull Warp primary, @NotNull OnlineUser user) {
        final WorldBalance settings = plugin.getWorldBalance();
        if (!settings.isEnabled() || user.isOperator() || !primary.getServer().equals(plugin.getServerName())) {
            return Optional.empty();
        }

        final List<String> alternates = settings.getWarpDestinations().entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase(primary.getName()))
                .findFirst().map(Map.Entry::getValue).orElse(List.of());
        if (alternates.isEmpty()) {
            return Optional.empty();
        }

        final String primaryWorld = worldKey(primary.getWorld().getName());
        final Map<String, World> worlds = loadedGroup(settings, primaryWorld);
        if (!worlds.containsKey(primaryWorld)) {
            return Optional.empty();
        }

        final Map<String, Integer> counts = countPlayers(worlds, user.getUuid());
        final int primaryCount = counts.get(primaryWorld);
        final int minimumDifference = Math.max(1, settings.getMinimumDifference());
        int bestCount = primaryCount;
        Warp destination = primary;
        final boolean bedrock = user.isBedrockPlayer();
        for (String name : alternates) {
            final Optional<Warp> alternate = plugin.getDatabase().getWarpForPlatform(name, bedrock)
                    .or(() -> bedrock ? plugin.getDatabase().getWarp(name) : Optional.empty());
            if (alternate.isEmpty() || !alternate.get().getServer().equals(primary.getServer())) {
                continue;
            }
            final Warp warp = alternate.get();
            final Integer count = counts.get(worldKey(warp.getWorld().getName()));
            if (count != null && count < bestCount && primaryCount - count >= minimumDifference) {
                destination = warp;
                bestCount = count;
            }
        }
        return Optional.of(destination);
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
        if (!settings.isEnabled() || user.isOperator() || settings.getGroups().isEmpty()
                || plugin.getOnlineUserMap().get(user.getUuid()) != user || !user.isValid()
                || isBalancing(user.getUuid())) {
            return;
        }

        final Position position = user.getPosition();
        final String current = worldKey(position.getWorld().getName());
        final Map<String, World> worlds = loadedGroup(settings, current);
        if (worlds.size() < 2 || !worlds.containsKey(current)) {
            return;
        }

        // Count players in each world of the group
        final Map<String, Integer> counts = countPlayers(worlds, null);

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

        final World targetWorld = worlds.get(target);

        // Keep the player at the same coordinates in the target world
        final Position destination = Position.at(
                position.getX(), position.getY(), position.getZ(), position.getYaw(), position.getPitch(),
                targetWorld, plugin.getServerName()
        );

        // Prevent the resulting world change from being balanced again
        if (!startGuard(user.getUuid())) {
            return;
        }

        plugin.getLocales().getLocale("world_balance_teleported", targetWorld.getName())
                .ifPresent(user::sendMessage);
        Teleport.builder(plugin)
                .teleporter(user)
                .target(destination)
                .updateLastPosition(false)
                .buildAndComplete(false);
    }

    private Map<String, World> loadedGroup(@NotNull WorldBalance settings, @NotNull String member) {
        final List<String> group = settings.getGroups().values().stream()
                .map(worlds -> worlds.stream().map(WorldBalanceManager::worldKey).toList())
                .filter(worlds -> worlds.contains(member))
                .findFirst().orElse(List.of());
        if (group.isEmpty()) {
            return Map.of();
        }

        final Map<String, World> loaded = new LinkedHashMap<>();
        plugin.getWorlds().forEach(world -> loaded.put(worldKey(world.getName()), world));
        final Map<String, World> worlds = new LinkedHashMap<>();
        group.forEach(name -> {
            if (loaded.containsKey(name)) {
                worlds.put(name, loaded.get(name));
            }
        });
        return worlds;
    }

    private Map<String, Integer> countPlayers(@NotNull Map<String, World> worlds, @Nullable UUID excluded) {
        final Map<String, Integer> counts = new LinkedHashMap<>();
        worlds.keySet().forEach(world -> counts.put(world, 0));
        for (OnlineUser user : plugin.getOnlineUsers()) {
            if (!user.getUuid().equals(excluded)) {
                counts.computeIfPresent(worldKey(user.getPosition().getWorld().getName()), (world, count) -> count + 1);
            }
        }
        return counts;
    }

    private static String worldKey(@NotNull String name) {
        return name.toLowerCase(Locale.ROOT);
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
        startGuard(user.getUuid());
    }

    /**
     * Return whether the player is currently being balanced (or has a pending balance).
     *
     * @param uuid the player's UUID
     * @return {@code true} if the player is being balanced
     */
    public boolean isBalancing(@NotNull UUID uuid) {
        return this.balancing.containsKey(uuid);
    }

    /**
     * Clear the balance guard for a player (e.g. after their balance teleport completes).
     *
     * @param uuid the player's UUID
     */
    public void finishBalance(@NotNull UUID uuid) {
        this.balancing.remove(uuid);
    }

    private boolean startGuard(@NotNull UUID uuid) {
        final Object guard = new Object();
        if (balancing.putIfAbsent(uuid, guard) != null) {
            return false;
        }
        // Expire this guard even if the player disconnects before the teleport goes through.
        plugin.runSyncDelayed(() -> balancing.remove(uuid, guard), null, 100L);
        return true;
    }
}
