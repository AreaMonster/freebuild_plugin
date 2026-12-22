package dev.freebuild.worlds.listener;

import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.island.Island;
import dev.freebuild.worlds.island.IslandService;
import dev.freebuild.worlds.util.Msg;
import io.papermc.paper.event.player.AsyncPlayerSpawnLocationEvent;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.io.File;
import java.io.IOException;
import java.util.UUID;

/**
 * Join/quit handling. Player worlds are unloaded while their players are offline, so we remember
 * where everyone logged out ourselves and put them back after login.
 */
public final class PlayerListener implements Listener {

    private final FreebuildWorlds plugin;
    private final File file;
    private final YamlConfiguration data;

    public PlayerListener(FreebuildWorlds plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "players.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
    }

    public void save() {
        synchronized (data) {
            try {
                data.save(file);
            } catch (IOException e) {
                plugin.getLogger().warning("Could not save players.yml: " + e.getMessage());
            }
        }
    }

    private void remember(Player p) {
        Location l = p.getLocation();
        String k = p.getUniqueId().toString();
        synchronized (data) {
            data.set(k + ".world", l.getWorld().getKey().asString());
            data.set(k + ".x", l.getX());
            data.set(k + ".y", l.getY());
            data.set(k + ".z", l.getZ());
            data.set(k + ".yaw", l.getYaw());
            data.set(k + ".pitch", l.getPitch());
        }
    }

    private String lastWorld(UUID u) {
        synchronized (data) {
            return data.getString(u + ".world");
        }
    }

    /**
     * Runs before the player is placed in a world. Anyone whose last world is not the spawn world
     * (including everyone from the old plot server, whose coordinates now point into the void) starts
     * at spawn; the join handler then takes them back to their player world.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSpawnLocation(AsyncPlayerSpawnLocationEvent e) {
        UUID u = e.getConnection().getProfile().getId();
        World spawn = plugin.worlds().spawnWorld();
        String last = u == null ? null : lastWorld(u);
        if (e.isNewPlayer() || last == null || !last.equals(spawn.getKey().asString())) {
            e.setSpawnLocation(spawn.getSpawnLocation());
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        dev.freebuild.worlds.util.Skins.learn(p);
        Island own = plugin.store().get(p.getUniqueId());
        for (Island is : plugin.store().owned(p.getUniqueId())) {
            if (p.getName().equals(is.ownerName())) continue;
            is.ownerName(p.getName());
            plugin.store().save(is);
        }
        plugin.islands().onEnterWorld(p, null);
        plugin.islands().markActive(p.getUniqueId());
        if (p.hasPermission(dev.freebuild.worlds.island.Reports.PERMISSION)) {
            int open = plugin.reports().open().size();
            if (open > 0) Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline()) Msg.send(p, "reports-waiting", "count", String.valueOf(open));
            }, 60L);
        }
        if (own == null) Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) Msg.send(p, "welcome-new"); }, 40L);
        // a welcome title for players who arrive at spawn (not for those put back into their world)
        boolean firstTime = !p.hasPlayedBefore();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline() || !p.getWorld().equals(plugin.worlds().spawnWorld())) return;
            net.kyori.adventure.text.Component title, sub;
            if (firstTime || own == null) {
                title = Msg.parse("<bold><gradient:#5ee7a0:#3fb8ff>FREEBUILD</gradient></bold>");
                sub = Msg.parse("<gray>Walk through the <#5ee7a0>green gate</#5ee7a0> to get your own world");
            } else {
                title = Msg.parse("<gray>Welcome back, <white><name>", "name", p.getName());
                sub = Msg.parse("<gray><world> · <white><visits></white> visits · <red>❤</red> <white><likes>",
                        "world", own.name(), "visits", String.valueOf(own.visits()), "likes", String.valueOf(own.likes().size()));
            }
            p.showTitle(net.kyori.adventure.title.Title.title(title, sub, net.kyori.adventure.title.Title.Times.times(
                    java.time.Duration.ofMillis(400), java.time.Duration.ofMillis(3200), java.time.Duration.ofMillis(800))));
            p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.8f, 1.2f);
        }, 30L);
        if (!plugin.getConfig().getBoolean("rejoin-last-location", true)) return;

        String k = p.getUniqueId().toString();
        String last;
        double x, y, z;
        float yaw, pitch;
        synchronized (data) {
            last = data.getString(k + ".world");
            x = data.getDouble(k + ".x"); y = data.getDouble(k + ".y"); z = data.getDouble(k + ".z");
            yaw = (float) data.getDouble(k + ".yaw"); pitch = (float) data.getDouble(k + ".pitch");
        }
        if (last == null) return;
        Island is = plugin.store().byWorldName(last);
        if (is == null) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!p.isOnline() || plugin.islands().entry(p, is) != IslandService.Entry.ALLOWED) return;
            World w;
            try {
                w = last.endsWith("_nether") ? plugin.worlds().loadNether(is) : plugin.worlds().load(is);
            } catch (RuntimeException ex) {
                return;
            }
            p.teleportAsync(new Location(w, x, y, z, yaw, pitch));
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        remember(e.getPlayer());
        plugin.islands().markActive(e.getPlayer().getUniqueId());
        plugin.permissions().forget(e.getPlayer());
        // can't schedule tasks while the plugin is shutting down
        if (plugin.isEnabled()) Bukkit.getScheduler().runTaskAsynchronously(plugin, this::save);
        else save();
    }

    @EventHandler
    public void onChangedWorld(PlayerChangedWorldEvent e) {
        plugin.islands().onEnterWorld(e.getPlayer(), e.getFrom());
        Island arrived = plugin.store().byWorld(e.getPlayer().getWorld());
        if (arrived != null) plugin.islands().welcome(e.getPlayer(), arrived);
        plugin.worlds().markUsed(e.getFrom());
    }

    /** Players may pick their own mode, but not where the owner wants visitors in adventure mode. Staff can. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onGameMode(PlayerGameModeChangeEvent e) {
        if (e.getNewGameMode() != GameMode.CREATIVE && e.getNewGameMode() != GameMode.SURVIVAL) return;
        Player p = e.getPlayer();
        if (p.hasPermission("essentials.gamemode.others") || !plugin.islands().mustPlayAdventure(p)) return;
        e.setCancelled(true);
        // a tick later, so it comes after Essentials' own "set game mode" line
        Bukkit.getScheduler().runTask(plugin, () -> { if (p.isOnline()) Msg.send(p, "adventure-only"); });
    }

    /** Privacy and bans also apply to /tp, /tpa, /back, Essentials homes and so on. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        if (e.getTo().getWorld() == null || e.getTo().getWorld().equals(e.getFrom().getWorld())) return;
        Island is = plugin.store().byWorld(e.getTo().getWorld());
        if (is == null) return;
        Player p = e.getPlayer();
        switch (plugin.islands().entry(p, is)) {
            case BANNED -> { e.setCancelled(true); Msg.send(p, "is-banned", "owner", is.ownerName()); }
            case PRIVATE -> { e.setCancelled(true); Msg.send(p, "is-private", "owner", is.ownerName()); }
            default -> { }
        }
    }

    /** Falling out of a void world (or the void spawn) brings you back to its spawn. */
    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (e.getTo().getBlockY() == e.getFrom().getBlockY()) return;
        World w = e.getTo().getWorld();
        if (e.getTo().getY() > w.getMinHeight() - 20) return;
        Island is = plugin.store().byWorld(w);
        Location target = is != null ? plugin.worlds().spawnFor(is, w)
                : plugin.worlds().isMuseum(w) ? plugin.worlds().museumSpawn(w)
                : w.equals(plugin.worlds().spawnWorld()) ? w.getSpawnLocation() : null;
        if (target != null) {
            e.getPlayer().setFallDistance(0);
            e.getPlayer().teleportAsync(target);
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        World w = e.getPlayer().getWorld();
        Island is = plugin.store().byWorld(w);
        if (is != null && !e.isBedSpawn() && !e.isAnchorSpawn()) e.setRespawnLocation(plugin.worlds().spawnFor(is, w));
    }
}
