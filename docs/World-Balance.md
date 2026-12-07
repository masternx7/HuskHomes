# World Balance

HuskHomes can balance players between groups of worlds. When a player enters a world that is part of a group, they will be moved to the world in that group with the fewest players.

## Configuration

This feature is configured in `plugins/HuskHomes/world-balance.yml`:

```yaml
# Whether world balancing is enabled.
enabled: true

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

- Worlds in a group must be loaded on the same server.
- Balancing is performed when a player joins the server or changes into a world in a group.
- The player is teleported to the **same coordinates** in the target world. Make sure the worlds in a group have compatible terrain at those coordinates (e.g. world copies).
- If the player's current world already has the fewest players (including ties), they will not be moved.
- Player counts are calculated per-server.
- If a [first-join spawn](Commands) is configured with `/setfirstspawn`, it takes precedence over balancing for that first join.

After editing the file, run `/huskhomes reload` (or restart the server) to apply the changes.
