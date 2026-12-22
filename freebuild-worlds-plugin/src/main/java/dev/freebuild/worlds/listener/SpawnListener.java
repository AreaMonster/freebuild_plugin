package dev.freebuild.worlds.listener;

import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.gui.Menus;
import dev.freebuild.worlds.island.Island;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.util.Vector;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/** Walk-through portals in the spawn world (configured in spawn-portals.yml) and their particles. */
public final class SpawnListener implements Listener {

    private record Portal(String action, int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
                          Color color, double[] curtain) {
        boolean contains(Location l) {
            return l.getX() >= minX && l.getX() < maxX + 1 && l.getY() >= minY - 1 && l.getY() < maxY + 1
                    && l.getZ() >= minZ && l.getZ() < maxZ + 1;
        }
    }

    private final FreebuildWorlds plugin;
    private final List<Portal> portals = new ArrayList<>();
    private final Map<UUID, Long> cooldown = new ConcurrentHashMap<>();

    public SpawnListener(FreebuildWorlds plugin) {
        this.plugin = plugin;
        reload();
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::particles, 40L, 4L);
    }

    public void reload() {
        portals.clear();
        File f = new File(plugin.getDataFolder(), "spawn-portals.yml");
        if (!f.isFile()) return;
        ConfigurationSection s = YamlConfiguration.loadConfiguration(f).getConfigurationSection("portals");
        if (s == null) return;
        for (String k : s.getKeys(false)) {
            ConfigurationSection p = s.getConfigurationSection(k);
            if (p == null) continue;
            List<Integer> min = p.getIntegerList("min"), max = p.getIntegerList("max");
            if (min.size() < 3 || max.size() < 3) continue;
            Color c;
            try {
                c = Color.fromRGB(Integer.parseInt(p.getString("color", "#FFFFFF").substring(1), 16));
            } catch (RuntimeException e) {
                c = Color.WHITE;
            }
            List<Integer> cur = p.getIntegerList("curtain");
            double[] curtain = cur.size() == 4 ? new double[]{cur.get(0), cur.get(1), cur.get(2), cur.get(3)} : null;
            portals.add(new Portal(p.getString("action", k), min.get(0), min.get(1), min.get(2), max.get(0), max.get(1), max.get(2), c, curtain));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (portals.isEmpty()) return;
        Location to = e.getTo();
        if (to.getBlockX() == e.getFrom().getBlockX() && to.getBlockZ() == e.getFrom().getBlockZ()
                && to.getBlockY() == e.getFrom().getBlockY()) return;
        if (!to.getWorld().equals(plugin.worlds().spawnWorld())) return;
        for (Portal p : portals) {
            if (!p.contains(to)) continue;
            Player pl = e.getPlayer();
            long now = System.currentTimeMillis();
            Long last = cooldown.get(pl.getUniqueId());
            if (last != null && now - last < 2500) return;
            cooldown.put(pl.getUniqueId(), now);
            pl.playSound(pl.getLocation(), Sound.BLOCK_PORTAL_TRAVEL, 0.25f, 1.8f);
            // nudge back towards the plaza so walking back out doesn't re-trigger
            Vector back = new Vector(-to.getX(), 0, -to.getZ()).normalize().multiply(0.9).setY(0.25);
            pl.setVelocity(back);
            plugin.getServer().getScheduler().runTask(plugin, () -> run(pl, p.action()));
            return;
        }
    }

    private void run(Player p, String action) {
        switch (action) {
            case "home" -> {
                Island is = plugin.store().get(p.getUniqueId());
                if (is == null) plugin.menus().create(p);
                else if (plugin.store().owned(p.getUniqueId()).size() > 1) plugin.menus().worlds(p); // pick one
                else plugin.islands().teleport(p, is);
            }
            case "browse" -> plugin.menus().browse(p, 0, Menus.Sort.POPULAR, Menus.Filter.ACTIVE);
            case "featured" -> plugin.menus().browse(p, 0, Menus.Sort.LIKES, Menus.Filter.FEATURED);
            case "random" -> plugin.islands().visitRandom(p);
            case "museum" -> plugin.islands().museum(p);
            case "menu" -> plugin.menus().main(p);
            default -> p.performCommand(action);
        }
    }

    private void particles() {
        World w = plugin.worlds().spawnWorld();
        if (w.getPlayers().isEmpty()) return;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (Portal p : portals) {
            if (p.curtain() == null) continue;
            double[] c = p.curtain();
            Particle.DustOptions dust = new Particle.DustOptions(p.color(), 1.3f);
            for (int i = 0; i < 14; i++) {
                double t = r.nextDouble();
                double x = c[0] + (c[2] - c[0]) * t + 0.5 + (c[0] == c[2] ? r.nextDouble() * 0.2 - 0.1 : 0);
                double z = c[1] + (c[3] - c[1]) * t + 0.5 + (c[1] == c[3] ? r.nextDouble() * 0.2 - 0.1 : 0);
                if (c[0] != c[2]) x = Math.min(c[0], c[2]) + r.nextDouble() * (Math.abs(c[2] - c[0]) + 1);
                if (c[1] != c[3]) z = Math.min(c[1], c[3]) + r.nextDouble() * (Math.abs(c[3] - c[1]) + 1);
                double y = p.minY() + r.nextDouble() * (p.maxY() - p.minY() + 1);
                w.spawnParticle(Particle.DUST, x, y, z, 1, 0, 0, 0, 0, dust);
            }
            if (r.nextInt(3) == 0) {
                double x = (c[0] + c[2]) / 2.0 + 0.5, z = (c[1] + c[3]) / 2.0 + 0.5;
                w.spawnParticle(Particle.END_ROD, x, p.minY() + r.nextDouble() * 6, z, 1, 1.2, 0.3, 1.2, 0.01);
            }
        }
        if (portals.isEmpty() || !plugin.getConfig().getBoolean("spawn.ambient-particles", true)) return;
        // ambient: cherry petals drifting over the island, sparkles rising along the fountain beam
        Location sp = w.getSpawnLocation();
        for (int i = 0; i < 3; i++) {
            double a = r.nextDouble() * Math.PI * 2, d = 6 + r.nextDouble() * 30;
            w.spawnParticle(Particle.CHERRY_LEAVES, Math.cos(a) * d, sp.getY() + 4 + r.nextDouble() * 6, Math.sin(a) * d, 1, 0.5, 0.5, 0.5, 0);
        }
        if (r.nextBoolean()) {
            w.spawnParticle(Particle.END_ROD, 0.5 + r.nextDouble() - 0.5, sp.getY() + r.nextDouble() * 8, 0.5 + r.nextDouble() - 0.5, 1, 0.1, 0.4, 0.1, 0.02);
        }
    }
}
