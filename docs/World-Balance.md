# World Balance

HuskHomes can balance players between groups of worlds. When a player enters a world that is part of a group, they will be moved to the world in that group with the fewest players.

## Configuration

This feature is configured in `plugins/HuskHomes/world-balance.yml`:

```yaml
# Whether world balancing is enabled.
enabled: true

# The minimum player count difference required before a player is balanced.
# 1 = move whenever another world has fewer players.
# 2 = only move if the current world has at least 2 more players than the least crowded world.
minimum_difference: 1

# Groups of worlds to balance players between.
# When a player enters a world in a group, they will be teleported to the
# world in that group with the fewest players (using the same coordinates).
groups:
  survival:
    - world
    - world2
  skyblock:
    - skyblock
    - skyblock2
```

- `minimum_difference` controls how much more crowded the current world must be before the player is moved. The default is `1` (any difference).
- Worlds in a group must be loaded on the same server.
- Balancing is performed when a player joins the server or changes into a world in a group.
- The player is teleported to the **same coordinates** in the target world. Make sure the worlds in a group have compatible terrain at those coordinates (e.g. world copies).
- If the player's current world already has the fewest players (including ties), they will not be moved.
- Player counts are calculated per-server.
- If a [first-join spawn](Commands) is configured with `/setfirstspawn`, it takes precedence over balancing for that first join.

After editing the file, run `/huskhomes reload` (or restart the server) to apply the changes.

## Using a different warp point in each world

To share one `/warp dungeon` command across three worlds, stand at the intended arrival point in each world and save it:

| World | Command |
| --- | --- |
| `dungeon1` | `/setwarp dungeon` |
| `dungeon2` | `/setwarp dungeon-2-entry` |
| `dungeon3` | `/setwarp dungeon-3-entry` |

Add the group and the alternate warp names to `world-balance.yml`:

```yaml
enabled: true
minimum_difference: 1
groups:
  dungeon:
    - dungeon1
    - dungeon2
    - dungeon3
warp_destinations:
  dungeon:
    - dungeon-2-entry
    - dungeon-3-entry
```

After `/huskhomes reload`, `/warp dungeon` compares the number of other players at each eligible world when the teleport runs, including after any warmup. It uses the saved point in the least crowded world if the difference meets `minimum_difference`. A tie with the primary world keeps the primary warp. Ties between eligible alternatives follow their configured order.

Alternate warps must be loaded on the same server and be in the primary warp's group. The primary warp's permission governs access to this route, so only list destinations that players using the primary warp should be able to enter. Use `/setwarppe` with the same names to provide separate points for Bedrock players if needed.
