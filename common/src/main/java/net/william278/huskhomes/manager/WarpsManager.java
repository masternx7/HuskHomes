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
import net.william278.huskhomes.command.ListCommand;
import net.william278.huskhomes.network.Message;
import net.william278.huskhomes.network.Payload;
import net.william278.huskhomes.position.Position;
import net.william278.huskhomes.position.PositionMeta;
import net.william278.huskhomes.position.Warp;
import net.william278.huskhomes.user.CommandUser;
import net.william278.huskhomes.user.User;
import net.william278.huskhomes.util.ValidationException;
import org.jetbrains.annotations.NotNull;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

public class WarpsManager {
    private final HuskHomes plugin;
    private final ConcurrentLinkedQueue<Warp> warps;

    protected WarpsManager(@NotNull HuskHomes plugin) {
        this.plugin = plugin;
        this.warps = new ConcurrentLinkedQueue<>(plugin.getDatabase().getWarps());
    }

    public void cacheWarp(@NotNull Warp warp, boolean propagate) {
        warps.remove(warp);
        warps.add(warp);
        if (!warp.isBedrock()) {
            plugin.addMappedWarp(warp);
        }

        plugin.getCommands().stream()
                .filter(command -> command instanceof ListCommand)
                .map(command -> (ListCommand) command)
                .forEach(ListCommand::invalidateCaches);
        if (propagate) {
            this.propagateCacheUpdate(warp.getUuid());
        }
    }

    public void unCacheWarp(@NotNull UUID warpId, boolean propagate) {
        warps.removeIf(warp -> {
            if (warp.getUuid().equals(warpId)) {
                if (!warp.isBedrock()) {
                    plugin.removeMappedWarp(warp);
                }
                return true;
            }
            return false;
        });

        plugin.getCommands().stream()
                .filter(command -> command instanceof ListCommand)
                .map(command -> (ListCommand) command)
                .forEach(ListCommand::invalidateCaches);
        if (propagate) {
            this.propagateCacheUpdate(warpId);
        }
    }

    private void propagateCacheUpdate(@NotNull UUID warpId) {
        plugin.getOnlineUsers().stream().findAny().ifPresent(user -> plugin.getBroker()
                .ifPresent(b -> Message.builder()
                        .type(Message.MessageType.UPDATE_WARP)
                        .target(Message.TARGET_ALL, Message.TargetType.SERVER)
                        .payload(Payload.string(warpId.toString()))
                        .build().send(b, user)));
    }

    public void updateWarpCache() {
        plugin.getDatabase().getWarps().forEach(warp -> cacheWarp(warp, false));
    }

    /**
     * Cached warp names.
     */
    @NotNull
    public List<String> getWarps() {
        return warps.stream().map(Warp::getName).toList();
    }

    /**
     * Get warps visible to the given user, taking their platform into account.
     *
     * <p>Bedrock (Geyser/Floodgate) players may see both Bedrock and Java warps, with the
     * Bedrock variant taking precedence when both share a name. Java players only see Java warps.
     *
     * @param user the user to get visible warps for
     * @return the visible warps, deduplicated by name
     */
    @NotNull
    public List<Warp> getVisibleWarps(@NotNull CommandUser user) {
        return getVisibleWarps(user, user instanceof User player && player.isBedrockPlayer());
    }

    /**
     * Get warps visible for a specific player platform, taking permissions into account.
     *
     * @param user    the user to get visible warps for
     * @param bedrock whether to include Bedrock-only warps (and prefer them by name)
     * @return the visible warps, deduplicated by name
     */
    @NotNull
    public List<Warp> getVisibleWarps(@NotNull CommandUser user, boolean bedrock) {
        final boolean caseInsensitive = plugin.getSettings().getGeneral().getNames().isCaseInsensitive();
        final Map<String, Warp> byName = new LinkedHashMap<>();
        warps.stream()
                .filter(warp -> !warp.isBedrock() || bedrock)
                .filter(warp -> !plugin.getSettings().getGeneral().isPermissionRestrictWarps()
                        || warp.hasPermission(user))
                .forEach(warp -> byName.merge(caseInsensitive
                                ? warp.getName().toLowerCase(Locale.ENGLISH) : warp.getName(), warp,
                        (existing, replacement) -> replacement.isBedrock() ? replacement : existing));
        return List.copyOf(byName.values());
    }

    @NotNull
    public List<String> getUsableWarps(@NotNull CommandUser user) {
        return getUsableWarps(user, user instanceof User player && player.isBedrockPlayer());
    }

    @NotNull
    public List<String> getUsableWarps(@NotNull CommandUser user, boolean bedrock) {
        return getVisibleWarps(user, bedrock).stream().map(Warp::getName).toList();
    }

    @NotNull
    public Warp createWarp(@NotNull String name, @NotNull Position position,
                           boolean bedrock, boolean overwrite) throws ValidationException {
        final Optional<Warp> existingWarp = plugin.getDatabase().getWarpForPlatform(name, bedrock);
        if (existingWarp.isPresent() && !overwrite) {
            throw new ValidationException(ValidationException.Type.NAME_TAKEN);
        }

        // Validate the home name; throw an exception if invalid
        plugin.validateName(name);

        final Warp warp = existingWarp
                .map(existing -> {
                    existing.getMeta().setName(name);
                    existing.update(position);
                    return existing;
                })
                .orElse(Warp.from(position, PositionMeta.create(name, ""), bedrock));
        plugin.getDatabase().saveWarp(warp);
        this.cacheWarp(warp, true);
        return warp;
    }

    @NotNull
    public Warp createWarp(@NotNull String name, @NotNull Position position,
                           boolean overwrite) throws ValidationException {
        return this.createWarp(name, position, false, overwrite);
    }

    @NotNull
    public Warp createWarp(@NotNull String name, @NotNull Position position) throws ValidationException {
        return this.createWarp(name, position, false,
                plugin.getSettings().getGeneral().getNames().isOverwriteExisting());
    }

    @NotNull
    public Warp createBedrockWarp(@NotNull String name, @NotNull Position position) throws ValidationException {
        return this.createWarp(name, position, true,
                plugin.getSettings().getGeneral().getNames().isOverwriteExisting());
    }

    public void deleteWarp(@NotNull String name) throws ValidationException {
        this.deleteWarp(name, false);
    }

    public void deleteWarp(@NotNull String name, boolean bedrock) throws ValidationException {
        final Optional<Warp> warp = plugin.getDatabase().getWarpForPlatform(name, bedrock);
        if (warp.isEmpty()) {
            throw new ValidationException(ValidationException.Type.NOT_FOUND);
        }

        this.deleteWarp(warp.get());
    }

    public void deleteWarp(@NotNull Warp warp) {
        plugin.getDatabase().deleteWarp(warp.getUuid());
        this.unCacheWarp(warp.getUuid(), true);
    }

    public int deleteAllWarps() {
        final int deleted = plugin.getDatabase().deleteAllWarps();
        warps.clear();
        plugin.removeAllMappedWarps();
        plugin.getCommands().stream()
                .filter(command -> command instanceof ListCommand)
                .map(command -> (ListCommand) command)
                .forEach(ListCommand::invalidateCaches);
        plugin.getManager().propagateCacheUpdate();
        return deleted;
    }

    public int deleteAllWarps(@NotNull String worldName, @NotNull String serverName) {
        final int deleted = plugin.getDatabase().deleteAllWarps(worldName, serverName);
        warps.removeIf(warp -> warp.getServer().equals(serverName) && warp.getWorld().getName().equals(worldName));
        if (plugin.getSettings().getCrossServer().isEnabled() && plugin.getServerName().equals(serverName)) {
            plugin.removeAllMappedWarps(worldName);
        }
        plugin.getCommands().stream()
                .filter(command -> command instanceof ListCommand)
                .map(command -> (ListCommand) command)
                .forEach(ListCommand::invalidateCaches);
        plugin.getManager().propagateCacheUpdate();
        return deleted;
    }

    public void setWarpPosition(@NotNull String name, @NotNull Position position) throws ValidationException {
        final Optional<Warp> optionalWarp = plugin.getDatabase().getWarp(name);
        if (optionalWarp.isEmpty()) {
            throw new ValidationException(ValidationException.Type.NOT_FOUND);
        }

        this.setWarpPosition(optionalWarp.get(), position);
    }

    public void setWarpPosition(@NotNull Warp warp, @NotNull Position position) {
        warp.update(position);
        plugin.getDatabase().saveWarp(warp);
        this.cacheWarp(warp, true);
    }

    public void setWarpName(@NotNull String name, @NotNull String newName) throws ValidationException {
        final Optional<Warp> optionalWarp = plugin.getDatabase().getWarp(name);
        if (optionalWarp.isEmpty()) {
            throw new ValidationException(ValidationException.Type.NOT_FOUND);
        }

        this.setWarpName(optionalWarp.get(), newName);
    }

    public void setWarpName(@NotNull Warp warp, @NotNull String newName) throws ValidationException {
        if (plugin.getDatabase().getWarpForPlatform(newName, warp.isBedrock()).isPresent()) {
            throw new ValidationException(ValidationException.Type.NAME_TAKEN);
        }
        plugin.validateName(newName);
        warp.getMeta().setName(newName);
        plugin.getDatabase().saveWarp(warp);
        this.cacheWarp(warp, true);
    }

    public void setWarpDescription(@NotNull String name, @NotNull String description) throws ValidationException {
        this.setWarpDescription(name, false, description);
    }

    public void setWarpDescription(@NotNull String name, boolean bedrock,
                                   @NotNull String description) throws ValidationException {
        final Optional<Warp> optionalWarp = plugin.getDatabase().getWarpForPlatform(name, bedrock);
        if (optionalWarp.isEmpty()) {
            throw new ValidationException(ValidationException.Type.NOT_FOUND);
        }

        this.setWarpDescription(optionalWarp.get(), description);
    }

    public void setWarpDescription(@NotNull Warp warp, @NotNull String description) {
        plugin.validateDescription(description);
        warp.getMeta().setDescription(description);
        plugin.getDatabase().saveWarp(warp);
        this.cacheWarp(warp, true);
    }

    public void setWarpMetaTags(@NotNull String name, @NotNull Map<String, String> tags) throws ValidationException {
        final Optional<Warp> optionalWarp = plugin.getDatabase().getWarp(name);
        if (optionalWarp.isEmpty()) {
            throw new ValidationException(ValidationException.Type.NOT_FOUND);
        }

        this.setWarpMetaTags(optionalWarp.get(), tags);
    }

    public void setWarpMetaTags(@NotNull Warp warp, @NotNull Map<String, String> tags) {
        warp.getMeta().setTags(tags);
        plugin.getDatabase().saveWarp(warp);
        this.cacheWarp(warp, true);
    }

}
