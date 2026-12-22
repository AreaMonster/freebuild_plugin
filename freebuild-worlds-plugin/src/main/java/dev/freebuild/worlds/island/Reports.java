package dev.freebuild.worlds.island;

import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Players report worlds (inappropriate builds, lag machines...) with /is report; staff with
 * freebuild.admin.reports are told right away and work through the queue in /fbadmin reports.
 * Stored in reports.yml; handled reports are kept for 30 days.
 */
public final class Reports {

    public static final String PERMISSION = "freebuild.admin.reports";
    private static final long KEEP_CLOSED_MS = 30L * 24 * 3600 * 1000;
    private static final long PLAYER_COOLDOWN_MS = 60_000;

    public static final List<String> REASONS = List.of("Inappropriate build", "Offensive signs or text",
            "Lag machine", "Copied / stolen build", "Other");

    public static final class Report {
        public final int id;
        public final UUID owner;
        public final String ownerName, worldName, reporterName, world;
        public final UUID reporter;
        public final String reason;
        public final long time;
        public final double x, y, z;
        public boolean open = true;
        public String handledBy;
        public long handledAt;

        Report(int id, UUID owner, String ownerName, String worldName, UUID reporter, String reporterName,
               String reason, long time, String world, double x, double y, double z) {
            this.id = id; this.owner = owner; this.ownerName = ownerName; this.worldName = worldName;
            this.reporter = reporter; this.reporterName = reporterName; this.reason = reason; this.time = time;
            this.world = world; this.x = x; this.y = y; this.z = z;
        }

        /** True if it was filed in the island's Nether. */
        public boolean nether() { return world != null && world.endsWith("_nether"); }

        /** Key of the reported world, the same for reports from its Nether. */
        public String island() { return world != null ? IslandStore.stripNether(world) : "island_" + owner; }
    }

    public enum Result { OK, OWN_WORLD, NOT_A_WORLD, ALREADY, COOLDOWN }

    private final FreebuildWorlds plugin;
    private final File file;
    private final Map<Integer, Report> reports = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastFiled = new ConcurrentHashMap<>();
    private int nextId = 1;

    public Reports(FreebuildWorlds plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "reports.yml");
        load();
    }

    private void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        nextId = y.getInt("next-id", 1);
        ConfigurationSection s = y.getConfigurationSection("reports");
        if (s == null) return;
        long now = System.currentTimeMillis();
        for (String k : s.getKeys(false)) {
            ConfigurationSection r = s.getConfigurationSection(k);
            if (r == null) continue;
            try {
                Report rep = new Report(Integer.parseInt(k), UUID.fromString(r.getString("owner")), r.getString("owner-name"),
                        r.getString("world-name"), UUID.fromString(r.getString("reporter")), r.getString("reporter-name"),
                        r.getString("reason"), r.getLong("time"), r.getString("world"), r.getDouble("x"), r.getDouble("y"), r.getDouble("z"));
                rep.open = r.getBoolean("open", true);
                rep.handledBy = r.getString("handled-by");
                rep.handledAt = r.getLong("handled-at");
                if (!rep.open && now - rep.handledAt > KEEP_CLOSED_MS) continue;
                reports.put(rep.id, rep);
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Skipping unreadable report " + k);
            }
        }
    }

    public synchronized void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("next-id", nextId);
        for (Report r : reports.values()) {
            String k = "reports." + r.id + ".";
            y.set(k + "owner", r.owner.toString());
            y.set(k + "owner-name", r.ownerName);
            y.set(k + "world-name", r.worldName);
            y.set(k + "reporter", r.reporter.toString());
            y.set(k + "reporter-name", r.reporterName);
            y.set(k + "reason", r.reason);
            y.set(k + "time", r.time);
            y.set(k + "world", r.world);
            y.set(k + "x", r.x); y.set(k + "y", r.y); y.set(k + "z", r.z);
            y.set(k + "open", r.open);
            y.set(k + "handled-by", r.handledBy);
            y.set(k + "handled-at", r.handledAt);
        }
        try {
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save reports.yml: " + e.getMessage());
        }
    }

    private void saveLater() {
        if (plugin.isEnabled()) Bukkit.getScheduler().runTaskAsynchronously(plugin, this::save);
        else save();
    }

    /** Files a report about the world the player stands in. */
    public Result file(Player p, String reason) {
        Island is = plugin.store().byWorld(p.getWorld());
        if (is == null) return Result.NOT_A_WORLD;
        if (is.isOwner(p.getUniqueId())) return Result.OWN_WORLD;
        long now = System.currentTimeMillis();
        Long last = lastFiled.get(p.getUniqueId());
        if (last != null && now - last < PLAYER_COOLDOWN_MS) return Result.COOLDOWN;
        boolean already = reports.values().stream().anyMatch(r -> r.open && r.island().equals(is.worldKey()) && r.reporter.equals(p.getUniqueId()));
        if (already) return Result.ALREADY;
        String text = reason == null || reason.isBlank() ? "No reason given" : reason.trim();
        if (text.length() > 120) text = text.substring(0, 120);
        Location l = p.getLocation();
        Report r;
        synchronized (this) {
            r = new Report(nextId++, is.owner(), is.ownerName(), is.name(), p.getUniqueId(), p.getName(), text, now,
                    p.getWorld().getKey().getKey(), l.getX(), l.getY(), l.getZ());
        }
        reports.put(r.id, r);
        lastFiled.put(p.getUniqueId(), now);
        saveLater();
        plugin.getLogger().info("Report #" + r.id + " by " + p.getName() + " about " + is.label() + "'s world: " + text);
        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (staff.hasPermission(PERMISSION)) {
                Msg.send(staff, "report-staff", "id", String.valueOf(r.id), "player", p.getName(), "owner", is.label(), "reason", text);
            }
        }
        return Result.OK;
    }

    public List<Report> open() {
        return reports.values().stream().filter(r -> r.open).sorted(Comparator.comparingLong((Report r) -> r.time)).toList();
    }

    public List<Report> closed() {
        return reports.values().stream().filter(r -> !r.open).sorted(Comparator.comparingLong((Report r) -> r.handledAt).reversed()).toList();
    }

    public Report get(int id) { return reports.get(id); }

    /** Open reports about the same world. */
    public List<Report> about(Report about) {
        return reports.values().stream().filter(r -> r.open && r.island().equals(about.island())).toList();
    }

    public void close(Report r, String by) {
        if (!r.open) return;
        r.open = false;
        r.handledBy = by;
        r.handledAt = System.currentTimeMillis();
        Player reporter = Bukkit.getPlayer(r.reporter);
        if (reporter != null) Msg.send(reporter, "report-handled", "owner", r.ownerName);
        saveLater();
    }

    /** Closes every open report about the same world; returns how many. */
    public int closeAll(Report about, String by) {
        int n = 0;
        for (Report r : new ArrayList<>(about(about))) { close(r, by); n++; }
        return n;
    }

    public void reopen(Report r) {
        r.open = true;
        r.handledBy = null;
        r.handledAt = 0;
        saveLater();
    }

    /** Takes a staff member to where the report was filed. */
    public void teleport(Player staff, Report r) {
        Island is = plugin.store().byWorldName(r.island());
        if (is == null) { Msg.send(staff, "report-world-gone"); return; }
        org.bukkit.World w;
        try {
            w = r.nether() && plugin.worlds().netherExists(is) ? plugin.worlds().loadNether(is) : plugin.worlds().load(is);
        } catch (RuntimeException e) {
            Msg.send(staff, "create-failed", "reason", String.valueOf(e.getMessage()));
            return;
        }
        staff.teleportAsync(new Location(w, r.x, r.y, r.z, staff.getLocation().getYaw(), staff.getLocation().getPitch()));
    }
}
