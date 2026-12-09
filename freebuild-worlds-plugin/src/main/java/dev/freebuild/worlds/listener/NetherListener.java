package dev.freebuild.worlds.listener;

import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.island.Island;
import dev.freebuild.worlds.island.IslandService;
import dev.freebuild.worlds.util.Msg;
import dev.freebuild.worlds.world.WorldManager;
import org.bukkit.Axis;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Orientable;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPortalEnterEvent;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.player.PlayerPortalEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Nether portals inside player worlds lead to that world's own Nether (1:1 coordinates, same
 * border), and back. The server has no vanilla Nether, so travel is done here: an existing portal
 * near the target is reused, otherwise one is built (only in the Nether, never into builds).
 */
public final class NetherListener implements Listener {

    private static final int SEARCH_RADIUS = 16;
    private static final long REARM_MS = 2000;

    private final FreebuildWorlds plugin;
    /** last tick a player was inside a portal after arriving; they must step out before travelling again */
    private final Map<UUID, Long> inPortalSince = new ConcurrentHashMap<>();

    public NetherListener(FreebuildWorlds plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onEnter(EntityPortalEnterEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        Block b = e.getLocation().getBlock();
        if (b.getType() != Material.NETHER_PORTAL) return;
        World from = p.getWorld();
        Island is = plugin.store().byWorld(from);
        if (is == null) return;

        long now = System.currentTimeMillis();
        Long last = inPortalSince.get(p.getUniqueId());
        inPortalSince.put(p.getUniqueId(), now);
        if (last != null && now - last < REARM_MS) return; // still standing in the portal we arrived in

        WorldManager worlds = plugin.worlds();
        boolean inNether = WorldManager.isNether(from);
        if (!inNether) {
            if (!worlds.netherExists(is)) {
                if (is.isOwner(p.getUniqueId())) plugin.islands().nether(p); // template picker or create
                else Msg.send(p, "no-nether-yet", "owner", is.ownerName());
                return;
            }
            if (plugin.islands().entry(p, is) != IslandService.Entry.ALLOWED) return;
            World nether;
            try {
                nether = worlds.loadNether(is);
            } catch (RuntimeException ex) {
                Msg.send(p, "create-failed", "reason", String.valueOf(ex.getMessage()));
                return;
            }
            travel(p, is, nether, true);
        } else {
            World over = worlds.load(is);
            travel(p, is, over, false);
        }
    }

    private void travel(Player p, Island is, World target, boolean intoNether) {
        int half = plugin.worlds().worldSize() / 2 - 8;
        Location here = p.getLocation();
        int x = Math.clamp(here.getBlockX(), -half, half);
        int z = Math.clamp(here.getBlockZ(), -half, half);
        int maxY = intoNether ? 118 : target.getMaxHeight() - 4;
        int y = Math.clamp(here.getBlockY(), target.getMinHeight() + 2, maxY);

        Location dest = findPortal(target, x, y, z);
        if (dest == null) {
            if (intoNether) {
                dest = buildPortal(target, x, Math.max(y, 40), z);
            } else {
                // don't carve a portal into someone's builds: go to the world spawn instead
                dest = is.spawn(target);
                Msg.send(p, "portal-no-return");
            }
        }
        dest.setYaw(here.getYaw());
        dest.setPitch(here.getPitch());
        inPortalSince.put(p.getUniqueId(), System.currentTimeMillis());
        p.teleportAsync(dest).thenAccept(ok -> {
            if (ok) {
                inPortalSince.put(p.getUniqueId(), System.currentTimeMillis());
                p.playSound(p.getLocation(), Sound.BLOCK_PORTAL_TRAVEL, 0.25f, 1.2f);
            }
        });
    }

    /** The nearest portal block within the search radius (feet position on the lowest portal block). */
    private static Location findPortal(World w, int x, int y, int z) {
        int minY = Math.max(w.getMinHeight(), y - 48), maxY = Math.min(w.getMaxHeight() - 1, y + 48);
        Block best = null;
        double bestDist = Double.MAX_VALUE;
        for (int dx = -SEARCH_RADIUS; dx <= SEARCH_RADIUS; dx++) {
            for (int dz = -SEARCH_RADIUS; dz <= SEARCH_RADIUS; dz++) {
                for (int yy = minY; yy <= maxY; yy++) {
                    Block b = w.getBlockAt(x + dx, yy, z + dz);
                    if (b.getType() != Material.NETHER_PORTAL) continue;
                    if (b.getRelative(0, -1, 0).getType() == Material.NETHER_PORTAL) continue; // want the bottom one
                    double d = dx * dx + dz * dz + (yy - y) * (yy - y);
                    if (d < bestDist) { bestDist = d; best = b; }
                }
            }
        }
        return best == null ? null : best.getLocation().add(0.5, 0, 0.5);
    }

    /** An obsidian portal (inner 2x3) with a small platform and air around it. Returns where to stand. */
    private static Location buildPortal(World w, int x, int y, int z) {
        // room to stand on both sides, a platform below
        for (int dx = -1; dx <= 2; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                w.getBlockAt(x + dx, y - 1, z + dz).setType(Material.OBSIDIAN, false);
                for (int dy = 0; dy <= 2; dy++) w.getBlockAt(x + dx, y + dy, z + dz).setType(Material.AIR, false);
            }
        }
        // frame in the plane z
        for (int dx = -1; dx <= 2; dx++) {
            w.getBlockAt(x + dx, y - 1, z).setType(Material.OBSIDIAN, false);
            w.getBlockAt(x + dx, y + 3, z).setType(Material.OBSIDIAN, false);
        }
        for (int dy = 0; dy <= 2; dy++) {
            w.getBlockAt(x - 1, y + dy, z).setType(Material.OBSIDIAN, false);
            w.getBlockAt(x + 2, y + dy, z).setType(Material.OBSIDIAN, false);
        }
        Orientable portal = (Orientable) Material.NETHER_PORTAL.createBlockData();
        portal.setAxis(Axis.X);
        for (int dx = 0; dx <= 1; dx++) {
            for (int dy = 0; dy <= 2; dy++) w.getBlockAt(x + dx, y + dy, z).setBlockData(portal, false);
        }
        return new Location(w, x + 0.5, y, z + 0.5);
    }

    /** No vanilla portal travel out of player worlds (mobs, items, end portals). */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityPortal(EntityPortalEvent e) {
        if (plugin.store().byWorld(e.getFrom().getWorld()) != null) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerPortal(PlayerPortalEvent e) {
        if (plugin.store().byWorld(e.getFrom().getWorld()) != null) e.setCancelled(true);
    }
}
