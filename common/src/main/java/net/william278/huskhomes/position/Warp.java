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

package net.william278.huskhomes.position;

import net.william278.huskhomes.user.CommandUser;
import org.jetbrains.annotations.NotNull;

import java.util.UUID;

/**
 * Represents a server warp.
 */
public class Warp extends SavedPosition {

    private static final String USE_PERMISSION_FORMAT = "huskhomes.warp.%s";
    private static final String USE_PERMISSION_WILDCARD = "huskhomes.warp.*";

    private final boolean bedrock;

    private Warp(double x, double y, double z, float yaw, float pitch, @NotNull World world, @NotNull String server,
                 @NotNull PositionMeta positionMeta, @NotNull UUID uuid, boolean bedrock) {
        super(x, y, z, yaw, pitch, world, server, positionMeta, uuid);
        this.bedrock = bedrock;
    }

    /**
     * Create a new {@link Warp} from a {@link Position} and {@link PositionMeta}.
     *
     * @param position The {@link Position} to save as a warp
     * @param meta     {@link PositionMeta} information about this position
     */
    private Warp(@NotNull Position position, @NotNull PositionMeta meta, boolean bedrock) {
        super(position, meta);
        this.bedrock = bedrock;
    }

    @NotNull
    public static Warp from(double x, double y, double z, float yaw, float pitch, @NotNull World world,
                            @NotNull String server, @NotNull PositionMeta positionMeta, @NotNull UUID uuid) {
        return from(x, y, z, yaw, pitch, world, server, positionMeta, uuid, false);
    }

    @NotNull
    public static Warp from(double x, double y, double z, float yaw, float pitch, @NotNull World world,
                            @NotNull String server, @NotNull PositionMeta positionMeta, @NotNull UUID uuid,
                            boolean bedrock) {
        return new Warp(x, y, z, yaw, pitch, world, server, positionMeta, uuid, bedrock);
    }

    @NotNull
    public static Warp from(@NotNull Position position, @NotNull PositionMeta meta) {
        return from(position, meta, false);
    }

    @NotNull
    public static Warp from(@NotNull Position position, @NotNull PositionMeta meta, boolean bedrock) {
        return new Warp(position, meta, bedrock);
    }

    /**
     * Whether this warp is a Bedrock (Geyser/Floodgate) player-specific warp.
     *
     * @return {@code true} if this warp should only be used by Bedrock players
     */
    public boolean isBedrock() {
        return bedrock;
    }

    @NotNull
    public Warp copy() {
        return new Warp(
                getX(), getY(), getZ(), getYaw(), getPitch(),
                getWorld(), getServer(), getMeta().copy(),
                getUuid(), isBedrock()
        );
    }

    @NotNull
    public static String getPermission(@NotNull String warpName) {
        return USE_PERMISSION_FORMAT.formatted(warpName);
    }

    public boolean hasPermission(@NotNull CommandUser user) {
        return Warp.hasPermission(user, getName());
    }

    public static boolean hasPermission(@NotNull CommandUser user, @NotNull String warpName) {
        final String warpPermission = getPermission(warpName);
        if (user.isPermissionSet(warpPermission)) {
            return user.hasPermission(warpPermission);
        }
        return user.hasPermission(USE_PERMISSION_WILDCARD);
    }

}
