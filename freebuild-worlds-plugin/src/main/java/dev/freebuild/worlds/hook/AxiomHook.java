package dev.freebuild.worlds.hook;

import com.moulberry.axiom.event.AxiomManipulateEntityEvent;
import com.moulberry.axiom.event.AxiomModifyWorldEvent;
import com.moulberry.axiom.event.AxiomRemoveEntityEvent;
import com.moulberry.axiom.event.AxiomSpawnEntityEvent;
import com.moulberry.axiom.event.AxiomTeleportEvent;
import com.moulberry.axiom.event.AxiomTimeChangeEvent;
import com.moulberry.axiom.event.AxiomUnknownTeleportEvent;
import dev.freebuild.worlds.world.WorldManager;
import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.island.Island;
import dev.freebuild.worlds.island.IslandService;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/** Axiom edits are only allowed where the player could also build by hand. */
public final class AxiomHook implements Listener {

    private final FreebuildWorlds plugin;

    private AxiomHook(FreebuildWorlds plugin) {
        this.plugin = plugin;
    }

    public static void register(FreebuildWorlds plugin) {
        plugin.getServer().getPluginManager().registerEvents(new AxiomHook(plugin), plugin);
        plugin.getLogger().info("Hooked into Axiom.");
    }

    /**
     * Axiom always gives operators (and axiom.all) full rights on the client, so their client sends
     * edits everywhere. Refusing those makes AxiomPaper stop reading the packet half way and kick the
     * player ("Failed to fully read ... packet"), so ops are not restricted here. Everyone else is
     * restricted by permissions (PermissionSync), which Axiom passes on to the client, so their client
     * never sends edits for worlds they can't build in; the checks below only stop modified clients.
     */
    private boolean denied(Player p, World w) {
        if (p.isOp() || p.hasPermission("axiom.all")) return false;
        return !plugin.islands().canBuild(p, w);
    }

    /** Makes Axiom re-read a player's permissions now instead of on its next check. */
    public static void permissionsChanged(Player p) {
        com.moulberry.axiom.AxiomPaper axiom = com.moulberry.axiom.AxiomPaper.PLUGIN;
        if (axiom != null) axiom.clearCachedPermissionsFor(p.getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onModify(AxiomModifyWorldEvent e) {
        if (denied(e.getPlayer(), e.getWorld())) e.setCancelled(true);
        else plugin.levels().axiomEdit(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSpawn(AxiomSpawnEntityEvent e) {
        if (denied(e.getPlayer(), e.getEntity().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onManipulate(AxiomManipulateEntityEvent e) {
        if (denied(e.getPlayer(), e.getEntity().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onRemove(AxiomRemoveEntityEvent e) {
        if (denied(e.getPlayer(), e.getEntity().getWorld())) e.setCancelled(true);
    }

    /** Axiom's time slider changes the world's time for everyone, so only builders may use it. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onTime(AxiomTimeChangeEvent e) {
        if (denied(e.getPlayer(), e.getPlayer().getWorld())) e.setCancelled(true);
    }

    /** Axiom "views" can teleport across worlds; respect privacy and bans. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onTeleport(AxiomTeleportEvent e) {
        World to = e.getLocation().getWorld();
        Island is = plugin.store().byWorld(to);
        if (is != null && plugin.islands().entry(e.getPlayer(), is) != IslandService.Entry.ALLOWED) {
            e.setCancelled(true);
        }
    }

    /** Views pointing at an unloaded player world: load it through the normal (access-checked) path. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onUnknownTeleport(AxiomUnknownTeleportEvent e) {
        if (!WorldManager.NAMESPACE.equals(e.getWorld().getNamespace())) return;
        e.setCancelled(true);
        Island is = plugin.store().byWorldName(e.getWorld().getKey());
        if (is != null) plugin.islands().teleport(e.getPlayer(), is);
    }
}
