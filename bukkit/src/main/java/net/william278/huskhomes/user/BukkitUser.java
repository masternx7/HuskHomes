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

package net.william278.huskhomes.user;

import net.luckperms.api.LuckPerms;
import net.william278.huskhomes.BukkitHuskHomes;
import net.william278.huskhomes.network.PluginMessageBroker;
import net.william278.huskhomes.position.Location;
import net.william278.huskhomes.position.Position;
import net.william278.huskhomes.teleport.TeleportationException;
import net.william278.huskhomes.util.BukkitPaperCompat;
import org.bukkit.NamespacedKey;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.permissions.PermissionAttachmentInfo;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.stream.Collectors;

/**
 * Bukkit's implementation of an {@link OnlineUser}.
 */
public class BukkitUser extends OnlineUser {

    private static final String VANISHED_META_KEY = "vanished";
    private final NamespacedKey INVULNERABLE_KEY = new NamespacedKey((BukkitHuskHomes) plugin, "invulnerable");
    private final Player bukkitPlayer;
    private final AtomicReference<CompletableFuture<Boolean>> pendingTeleport = new AtomicReference<>();

    private BukkitUser(@NotNull Player bukkitPlayer, @NotNull BukkitHuskHomes plugin) {
        super(bukkitPlayer.getUniqueId(), bukkitPlayer.getName(), plugin);
        this.bukkitPlayer = bukkitPlayer;
    }

    @NotNull
    @ApiStatus.Internal
    public static BukkitUser adapt(@NotNull Player player, @NotNull BukkitHuskHomes plugin) {
        return new BukkitUser(player, plugin);
    }

    @NotNull
    public Player getPlayer() {
        return bukkitPlayer;
    }

    @Override
    public Position getPosition() {
        return BukkitHuskHomes.Adapter.adapt(bukkitPlayer.getLocation(), plugin.getServerName());
    }

    @Override
    public Optional<Position> getBedSpawnPosition() {
        return Optional.ofNullable(bukkitPlayer.getBedSpawnLocation())
                .map(loc -> BukkitHuskHomes.Adapter.adapt(loc, plugin.getServerName()));
    }

    @Override
    public CompletableFuture<Optional<Position>> getBedSpawnPositionAsync() {
        return BukkitPaperCompat.getRespawnLocation(bukkitPlayer)
                .thenApply(location -> location.map(loc -> BukkitHuskHomes.Adapter.adapt(loc, plugin.getServerName())));
    }

    @Override
    public double getHealth() {
        return bukkitPlayer.getHealth();
    }

    @Override
    public boolean isPermissionSet(@NotNull String node) {
        return bukkitPlayer.isPermissionSet(node);
    }

    @Override
    public boolean isOperator() {
        return bukkitPlayer.isOp();
    }

    @Override
    public boolean hasPermission(@NotNull String node) {
        if (!node.startsWith("huskhomes.command.") || node.equals("huskhomes.command.back.previous")) {
            return bukkitPlayer.hasPermission(node);
        }
        return hasCommandPermission(bukkitPlayer, node);
    }

    public static boolean hasCommandPermission(@NotNull CommandSender sender, @NotNull String node) {

        if (sender.isOp()) {
            return true;
        }
        if (!sender.hasPermission(node)) {
            return false;
        }
        if (!(sender instanceof Player player)) {
            return true;
        }
        if (player.getServer().getPluginManager().isPluginEnabled("LuckPerms")) {
            return hasLuckPermsGrant(player, node);
        }
        // Bukkit adds default permissions to this list without an attachment.
        return player.getEffectivePermissions().stream().anyMatch(permission ->
                permission.getAttachment() != null && permission.getValue() && permission.getPermission().equals(node));
    }

    private static boolean hasLuckPermsGrant(@NotNull Player player, @NotNull String node) {
        final LuckPerms luckPerms = player.getServer().getServicesManager().load(LuckPerms.class);
        if (luckPerms == null) {
            return false;
        }
        final var user = luckPerms.getUserManager().getUser(player.getUniqueId());
        if (user == null) {
            return false;
        }
        final var queryOptions = luckPerms.getContextManager().getQueryOptions(player);
        final var result = user.getCachedData().getPermissionData(queryOptions).queryPermission(node);
        return result.result().asBoolean() && result.node() != null;
    }

    @Override
    @NotNull
    public Map<String, Boolean> getPermissions() {
        return bukkitPlayer.getEffectivePermissions().stream()
                .collect(Collectors.toMap(
                        PermissionAttachmentInfo::getPermission,
                        PermissionAttachmentInfo::getValue, (a, b) -> b
                ));
    }

    @Override
    public CompletableFuture<Void> dismount() {
        final CompletableFuture<Void> future = new CompletableFuture<>();
        plugin.runSync(() -> {
            bukkitPlayer.leaveVehicle();
            bukkitPlayer.eject();
            future.complete(null);
        }, this);
        return future;
    }

    @Override
    public void teleportLocally(@NotNull Location target, boolean async) throws TeleportationException {
        teleportLocallyAsync(target, async).whenComplete((success, error) -> {
            if (error != null) {
                plugin.log(Level.WARNING, "Teleport failed for " + getName(), error);
            }
        });
    }

    @Override
    public boolean isTeleporting() {
        return pendingTeleport.get() != null;
    }

    @Override
    @NotNull
    public CompletableFuture<Boolean> teleportLocallyAsync(@NotNull Location target, boolean async)
            throws TeleportationException {
        return teleportLocallyAsync(target, async, () -> {});
    }

    @Override
    @NotNull
    public CompletableFuture<Boolean> teleportLocallyAsync(@NotNull Location target, boolean async,
                                                            @NotNull Runnable beforeTeleport)
            throws TeleportationException {
        // Ensure the location is valid (world exists, coordinates are within the world border)
        final org.bukkit.Location location = BukkitHuskHomes.Adapter.adapt(target);
        if (location.getWorld() == null) {
            throw new TeleportationException(TeleportationException.Type.WORLD_NOT_FOUND, plugin);
        }
        if (!location.getWorld().getWorldBorder().isInside(location)) {
            throw new TeleportationException(TeleportationException.Type.ILLEGAL_TARGET_COORDINATES, plugin);
        }

        final CompletableFuture<Boolean> result = new CompletableFuture<>();
        if (!pendingTeleport.compareAndSet(null, result)) {
            throw new TeleportationException(TeleportationException.Type.ALREADY_WARMING_UP, plugin);
        }

        try {
            beforeTeleport.run();
        } catch (RuntimeException e) {
            finishTeleport(result, false, e);
            throw e;
        }

        final BukkitHuskHomes bukkitPlugin = (BukkitHuskHomes) plugin;
        final Runnable retired = () -> finishTeleport(result, false, null);
        try {
            final boolean folia = bukkitPlugin.getScheduler().isUsingFolia();
            final var scheduler = bukkitPlugin.getUserSyncScheduler(this);
            scheduler.run(() -> {
                if (!bukkitPlayer.isOnline() || !isValid()) {
                    retired.run();
                    return;
                }
                try {
                    if (bukkitPlayer.isInsideVehicle()) {
                        bukkitPlayer.leaveVehicle();
                    }
                    if (!bukkitPlayer.isEmpty()) {
                        bukkitPlayer.eject();
                    }
                    bukkitPlayer.setFallDistance(0f);
                    final CompletableFuture<Boolean> teleport = async || folia
                            ? BukkitPaperCompat.teleportAsync(bukkitPlayer, location, folia)
                            : CompletableFuture.completedFuture(
                                    bukkitPlayer.teleport(location, PlayerTeleportEvent.TeleportCause.PLUGIN));
                    teleport.whenComplete((success, error) -> {
                        if (error != null || !Boolean.TRUE.equals(success)) {
                            finishTeleport(result, false, error);
                            return;
                        }
                        // The server has confirmed the move. Callers schedule any player-side
                        // completion effects on the destination entity scheduler.
                        finishTeleport(result, true, null);
                    });
                } catch (RuntimeException e) {
                    finishTeleport(result, false, e);
                }
            }, retired);
        } catch (RuntimeException e) {
            finishTeleport(result, false, e);
        }

        // A stalled server future is not proof of failure. Diagnose it without starting a
        // competing teleport, cancelling the server's work or blocking a region thread.
        plugin.runAsyncDelayed(() -> {
            if (!result.isDone() && pendingTeleport.get() == result
                    && plugin.getOnlineUserMap().get(getUuid()) == this) {
                plugin.log(Level.WARNING, "Teleport still pending after 15s for " + getName()
                        + " to " + target.getWorld().getName() + " ("
                        + target.getX() + ", " + target.getY() + ", " + target.getZ() + ")");
            }
        }, 300L);
        return result;
    }

    private void finishTeleport(@NotNull CompletableFuture<Boolean> result, boolean success, Throwable error) {
        if (!pendingTeleport.compareAndSet(result, null)) {
            return;
        }
        if (error != null) {
            result.completeExceptionally(error);
        } else {
            result.complete(success);
        }
    }

    @Override
    public boolean isMoving() {
        return bukkitPlayer.getVelocity().length() >= 0.1;
    }

    @Override
    public void sendPluginMessage(byte[] message) {
        bukkitPlayer.sendPluginMessage((BukkitHuskHomes) plugin, PluginMessageBroker.BUNGEE_CHANNEL_ID, message);
    }

    @Override
    public boolean isVanished() {
        return bukkitPlayer.hasMetadata(VANISHED_META_KEY) && bukkitPlayer.getMetadata(VANISHED_META_KEY).stream()
                .map(MetadataValue::asBoolean).findFirst().orElse(false);
    }

    @Override
    public boolean hasInvulnerability() {
        return markedAsInvulnerable || bukkitPlayer.getPersistentDataContainer()
                .has(INVULNERABLE_KEY, PersistentDataType.INTEGER);
    }

    @Override
    public void handleInvulnerability() {
        final long invulnerableTicks = 20L * plugin.getSettings().getGeneral().getTeleportInvulnerabilityTime();
        if (invulnerableTicks <= 0) {
            return;
        }
        markedAsInvulnerable = true;
        bukkitPlayer.getPersistentDataContainer().set(INVULNERABLE_KEY, PersistentDataType.INTEGER, 1);
        bukkitPlayer.setInvulnerable(true);
        plugin.runSyncDelayed(this::removeInvulnerabilityIfPermitted, this, invulnerableTicks);
    }

    @Override
    public void removeInvulnerabilityIfPermitted() {
        if (this.hasInvulnerability()) {
            bukkitPlayer.setInvulnerable(false);
        }
        bukkitPlayer.getPersistentDataContainer().remove(INVULNERABLE_KEY);
        markedAsInvulnerable = false;
    }

    /**
     * Check if the teleporter can teleport.
     *
     * @return true if the teleport may complete.
     */
    @Override
    public boolean isValid() {
        return getHealth() > 0;
    }
}
