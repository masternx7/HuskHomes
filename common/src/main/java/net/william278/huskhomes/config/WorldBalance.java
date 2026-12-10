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

package net.william278.huskhomes.config;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Configuration for balancing players between worlds.
 */
@Getter
@Configuration
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class WorldBalance {

    static final String CONFIG_HEADER = """
            ┏━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━┓
            ┃   HuskHomes - World Balance  ┃
            ┃    Developed by William278   ┃
            ┣━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━┛
            ┣╸ Balance players between worlds when they enter a world in a group.
            ┗╸ All worlds in a group must be loaded on the same server.""";

    @Comment("Whether world balancing is enabled.")
    private boolean enabled = false;

    @Comment({"The minimum player count difference required before a player is balanced.",
            "For example, a value of 2 means a player will only be moved if their current",
            "world has at least 2 more players than the least crowded world in the group.",
            "Set to 1 to balance whenever another world has fewer players."})
    private int minimumDifference = 1;

    @Comment({"Groups of worlds to balance players between.",
            "When a player enters a world in a group, they will be teleported to the",
            "world in that group with the fewest players (using the same coordinates).",
            "Example:",
            "groups:",
            "  survival:",
            "    - world",
            "    - world2"})
    private Map<String, List<String>> groups = new LinkedHashMap<>();

    @Comment({"Alternate saved warp names for a primary /warp destination.",
            "Each alternate must be in the same group and on the same server as the primary warp.",
            "Example: dungeon: [dungeon-2-entry, dungeon-3-entry]"})
    private Map<String, List<String>> warpDestinations = new LinkedHashMap<>();
}
