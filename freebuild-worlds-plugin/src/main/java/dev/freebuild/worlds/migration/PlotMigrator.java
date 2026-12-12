package dev.freebuild.worlds.migration;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.function.operation.ForwardExtentCopy;
import com.sk89q.worldedit.function.operation.Operation;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.extent.clipboard.BlockArrayClipboard;
import com.sk89q.worldedit.session.ClipboardHolder;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.CuboidRegion;
import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.island.Flag;
import dev.freebuild.worlds.island.Island;
import dev.freebuild.worlds.island.IslandType;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Moves every PlotSquared plot into its owner's new world.
 * <p>
 * Reads plots from the PlotSquared SQLite database, groups merged plots, then for each owner:
 * creates a FLAT world, copies each plot (blocks, biomes, entities) from the museum world with FAWE
 * and lays several plots out side by side. Owners that already have a migrated world are skipped,
 * so the command can be re-run after an interruption.
 */
public final class PlotMigrator {

    /** PlotSquared stores the merge directions as bits; worked out from the existing 2x2 merges. */
    private static final int MERGED_MINUS_X = 1, MERGED_PLUS_Z = 2, MERGED_PLUS_X = 4, MERGED_MINUS_Z = 8;
    /** PlotSquared's "everyone" placeholder in member lists. */
    private static final UUID EVERYONE = UUID.fromString("1-1-3-3-7");

    record Plot(int id, int x, int z, UUID owner, long timestamp, int merged, String alias) {}

    /** One rectangle to copy: a single plot or a merged group. */
    record Unit(List<Plot> plots, int minX, int minZ, int maxX, int maxZ) {
        int width() { return maxX - minX + 1; }
        int depth() { return maxZ - minZ + 1; }
        String label() {
            return plots.stream().map(p -> p.x() + ";" + p.z()).reduce((a, b) -> a + "+" + b).orElse("?");
        }
    }

    record Placement(Unit unit, int destMinX, int destMinZ) {}

    private final FreebuildWorlds plugin;
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile boolean stopRequested;
    private volatile int lastEntityCount;
    private volatile long lastBlockCount;

    public PlotMigrator(FreebuildWorlds plugin) {
        this.plugin = plugin;
    }

    public boolean isRunning() { return running.get(); }

    public void stop() { stopRequested = true; }

    private ConfigurationSection cfg() {
        return plugin.getConfig().getConfigurationSection("migration");
    }

    // ------------------------------------------------------------------ reading the database

    private Map<UUID, List<Plot>> readPlots(Map<Integer, List<UUID>> members, Map<Integer, List<UUID>> denied,
                                            Map<Integer, Map<String, String>> flags) throws SQLException {
        File db = new File(cfg().getString("plotsquared-db"));
        if (!db.isFile()) throw new SQLException("PlotSquared database not found at " + db.getAbsolutePath());
        String world = cfg().getString("plotsquared-world", "Freebuild");
        Map<UUID, List<Plot>> byOwner = new LinkedHashMap<>();
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException ignored) {
            // Paper ships the driver; DriverManager may still find it via ServiceLoader
        }
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db.getAbsolutePath());
             Statement st = c.createStatement()) {
            try (ResultSet rs = st.executeQuery("""
                    SELECT p.id, p.plot_id_x, p.plot_id_z, p.owner, p.timestamp, s.merged, s.alias
                    FROM plot p LEFT JOIN plot_settings s ON s.plot_plot_id = p.id
                    WHERE p.world = '%s' ORDER BY p.timestamp""".formatted(world.replace("'", "''")))) {
                while (rs.next()) {
                    UUID owner;
                    try {
                        owner = UUID.fromString(rs.getString(4));
                    } catch (IllegalArgumentException e) {
                        continue;
                    }
                    Plot p = new Plot(rs.getInt(1), rs.getInt(2), rs.getInt(3), owner, rs.getLong(5), rs.getInt(6), rs.getString(7));
                    byOwner.computeIfAbsent(owner, k -> new ArrayList<>()).add(p);
                }
            }
            for (String table : List.of("plot_helpers", "plot_trusted")) readUsers(st, table, members);
            readUsers(st, "plot_denied", denied);
            try (ResultSet rs = st.executeQuery("SELECT plot_id, flag, value FROM plot_flags")) {
                while (rs.next()) {
                    flags.computeIfAbsent(rs.getInt(1), k -> new HashMap<>()).put(rs.getString(2), rs.getString(3));
                }
            }
        }
        return byOwner;
    }

    private static void readUsers(Statement st, String table, Map<Integer, List<UUID>> into) throws SQLException {
        try (ResultSet rs = st.executeQuery("SELECT plot_plot_id, user_uuid FROM " + table)) {
            while (rs.next()) {
                try {
                    UUID u = UUID.fromString(rs.getString(2));
                    if (!u.equals(EVERYONE)) into.computeIfAbsent(rs.getInt(1), k -> new ArrayList<>()).add(u);
                } catch (IllegalArgumentException ignored) {
                    // "*" (everyone) or garbage
                }
            }
        }
    }

    // ------------------------------------------------------------------ geometry

    private int pitch() { return cfg().getInt("plot-size", 100) + cfg().getInt("road-width", 7); }

    /** Lowest block coordinate of plot column/row {@code id} (PlotSquared's SquarePlotManager formula). */
    int plotMin(int id, boolean xAxis) {
        int offset = cfg().getInt(xAxis ? "road-offset-x" : "road-offset-z", 0);
        int size = cfg().getInt("plot-size", 100);
        int road = cfg().getInt("road-width", 7);
        return offset + id * pitch() - size - (int) Math.floor(road / 2.0);
    }

    int plotMax(int id, boolean xAxis) {
        return plotMin(id, xAxis) + cfg().getInt("plot-size", 100) - 1;
    }

    /** Groups an owner's plots into merged rectangles. */
    List<Unit> units(List<Plot> plots) {
        Map<Long, Plot> byPos = new HashMap<>();
        for (Plot p : plots) byPos.put(pos(p.x(), p.z()), p);
        Map<Plot, Plot> parent = new HashMap<>();
        for (Plot p : plots) parent.put(p, p);
        for (Plot p : plots) {
            int m = p.merged();
            if (m <= 0) continue;
            if ((m & MERGED_MINUS_X) != 0) union(parent, p, byPos.get(pos(p.x() - 1, p.z())));
            if ((m & MERGED_PLUS_X) != 0) union(parent, p, byPos.get(pos(p.x() + 1, p.z())));
            if ((m & MERGED_MINUS_Z) != 0) union(parent, p, byPos.get(pos(p.x(), p.z() - 1)));
            if ((m & MERGED_PLUS_Z) != 0) union(parent, p, byPos.get(pos(p.x(), p.z() + 1)));
        }
        Map<Plot, List<Plot>> groups = new LinkedHashMap<>();
        for (Plot p : plots) groups.computeIfAbsent(find(parent, p), k -> new ArrayList<>()).add(p);
        List<Unit> units = new ArrayList<>();
        for (List<Plot> g : groups.values()) {
            int minPx = g.stream().mapToInt(Plot::x).min().orElseThrow();
            int maxPx = g.stream().mapToInt(Plot::x).max().orElseThrow();
            int minPz = g.stream().mapToInt(Plot::z).min().orElseThrow();
            int maxPz = g.stream().mapToInt(Plot::z).max().orElseThrow();
            // includes the roads between merged plots, which PlotSquared turned into plot area
            units.add(new Unit(g, plotMin(minPx, true), plotMin(minPz, false), plotMax(maxPx, true), plotMax(maxPz, false)));
        }
        units.sort(Comparator.comparingLong(u -> u.plots().stream().mapToLong(Plot::timestamp).min().orElse(0)));
        return units;
    }

    private static long pos(int x, int z) { return ((long) x << 32) ^ (z & 0xffffffffL); }

    private static Plot find(Map<Plot, Plot> parent, Plot p) {
        while (parent.get(p) != p) p = parent.get(p);
        return p;
    }

    private static void union(Map<Plot, Plot> parent, Plot a, Plot b) {
        if (b == null) return;
        Plot ra = find(parent, a), rb = find(parent, b);
        if (ra != rb) parent.put(rb, ra);
    }

    /** Lays units out in rows, centred on 0,0, with the oldest plot first. */
    List<Placement> layout(List<Unit> units) {
        int gap = cfg().getInt("gap", 24);
        int maxRow = plugin.worlds().worldSize() - 2 * gap;
        List<List<Unit>> rows = new ArrayList<>();
        List<Unit> row = new ArrayList<>();
        int rowWidth = 0;
        for (Unit u : units) {
            int add = (row.isEmpty() ? 0 : gap) + u.width();
            if (!row.isEmpty() && rowWidth + add > maxRow) {
                rows.add(row);
                row = new ArrayList<>();
                rowWidth = 0;
                add = u.width();
            }
            row.add(u);
            rowWidth += add;
        }
        if (!row.isEmpty()) rows.add(row);

        int totalDepth = rows.stream().mapToInt(r -> r.stream().mapToInt(Unit::depth).max().orElse(0)).sum() + gap * (rows.size() - 1);
        int z = -totalDepth / 2;
        List<Placement> out = new ArrayList<>();
        for (List<Unit> r : rows) {
            int width = r.stream().mapToInt(Unit::width).sum() + gap * (r.size() - 1);
            int depth = r.stream().mapToInt(Unit::depth).max().orElse(0);
            int x = -width / 2;
            for (Unit u : r) {
                out.add(new Placement(u, x, z + (depth - u.depth()) / 2));
                x += u.width() + gap;
            }
            z += depth + gap;
        }
        return out;
    }

    // ------------------------------------------------------------------ running

    public void run(CommandSender sender, boolean dryRun, int limit) {
        if (!running.compareAndSet(false, true)) {
            sender.sendMessage(Component.text("Migration is already running."));
            return;
        }
        stopRequested = false;
        Map<Integer, List<UUID>> members = new HashMap<>();
        Map<Integer, List<UUID>> denied = new HashMap<>();
        Map<Integer, Map<String, String>> flags = new HashMap<>();
        Map<UUID, List<Plot>> byOwner;
        try {
            byOwner = readPlots(members, denied, flags);
        } catch (SQLException e) {
            running.set(false);
            sender.sendMessage(Component.text("Could not read PlotSquared database: " + e.getMessage()));
            return;
        }
        int plots = byOwner.values().stream().mapToInt(List::size).sum();
        sender.sendMessage(Component.text("Found " + plots + " plots of " + byOwner.size() + " owners."));

        Deque<Job> queue = new ArrayDeque<>();
        int skipped = 0;
        for (Map.Entry<UUID, List<Plot>> e : byOwner.entrySet()) {
            Island existing = plugin.store().get(e.getKey());
            if (existing != null) {
                skipped++;
                continue;
            }
            List<Placement> placements = layout(units(e.getValue()));
            queue.add(new Job(e.getKey(), e.getValue(), placements));
        }
        if (skipped > 0) sender.sendMessage(Component.text("Skipping " + skipped + " owners that already have a world."));

        if (dryRun) {
            for (Job j : queue) {
                if (j.placements.size() > 1 || j.placements.getFirst().unit().plots().size() > 1) {
                    StringBuilder sb = new StringBuilder(name(j.owner)).append(":");
                    for (Placement pl : j.placements) {
                        sb.append(" [").append(pl.unit().label()).append(" ").append(pl.unit().minX()).append(",").append(pl.unit().minZ())
                                .append(" -> ").append(pl.destMinX()).append(",").append(pl.destMinZ()).append("]");
                    }
                    sender.sendMessage(Component.text(sb.toString()));
                }
            }
            Job first = queue.peek();
            if (first != null) {
                Placement pl = first.placements.getFirst();
                sender.sendMessage(Component.text("Example: " + name(first.owner) + " plot " + pl.unit().label() + " = blocks "
                        + pl.unit().minX() + "," + pl.unit().minZ() + " to " + pl.unit().maxX() + "," + pl.unit().maxZ()));
            }
            sender.sendMessage(Component.text("Dry run: " + queue.size() + " worlds would be created. Nothing was changed."));
            running.set(false);
            return;
        }

        World source = plugin.worlds().loadMuseum();
        if (source == null) {
            running.set(false);
            sender.sendMessage(Component.text("The museum (old plot world) must be enabled and present to migrate."));
            return;
        }
        plugin.worlds().pin(source);
        while (limit > 0 && queue.size() > limit) queue.removeLast();
        Report report = new Report(new File(plugin.getDataFolder(), "migration/report.txt"));
        report.line("Migration started " + new java.util.Date() + ", " + queue.size() + " owners");
        sender.sendMessage(Component.text("Migrating " + queue.size() + " owners. This runs in the background; /fbadmin migrate stop to pause."));
        next(sender, source, queue, members, denied, flags, report, queue.size(), System.currentTimeMillis());
    }

    record Job(UUID owner, List<Plot> plots, List<Placement> placements) {}

    private void next(CommandSender sender, World source, Deque<Job> queue, Map<Integer, List<UUID>> members,
                      Map<Integer, List<UUID>> denied, Map<Integer, Map<String, String>> flags,
                      Report report, int total, long startedAt) {
        Job job = queue.poll();
        if (job == null || stopRequested) {
            plugin.worlds().unpin(source);
            running.set(false);
            String msg = (job == null ? "Migration finished" : "Migration paused") + " after "
                    + (System.currentTimeMillis() - startedAt) / 1000 + "s. Report: " + report.file.getPath();
            report.line(msg);
            report.close();
            sender.sendMessage(Component.text(msg));
            return;
        }
        int done = total - queue.size();
        migrateOwner(source, job, members, denied, flags).whenComplete((island, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err != null) {
                Throwable cause = err.getCause() != null ? err.getCause() : err;
                report.line("FAILED " + job.owner + " (" + name(job.owner) + "): " + cause);
                plugin.getLogger().warning("Migration of " + job.owner + " failed: " + cause);
                // remove a half-created world so a re-run starts clean
                Island half = plugin.store().get(job.owner);
                if (half != null && half.migrated()) {
                    plugin.worlds().deleteWorld(half);
                    plugin.store().remove(half);
                }
            } else {
                report.line("OK " + job.owner + " (" + island.ownerName() + "): " + island.migratedPlots() + ", " + lastBlockCount + " blocks, " + lastEntityCount + " entities");
            }
            if (done % 10 == 0 || queue.isEmpty()) {
                sender.sendMessage(Component.text("Migrated " + done + "/" + total + " owners"));
            }
            next(sender, source, queue, members, denied, flags, report, total, startedAt);
        }));
    }

    private CompletableFuture<Island> migrateOwner(World source, Job job, Map<Integer, List<UUID>> members,
                                                   Map<Integer, List<UUID>> denied, Map<Integer, Map<String, String>> flags) {
        // ---- main thread: create island + world, load source chunks
        Island is = new Island(job.owner, name(job.owner), IslandType.FLAT);
        is.migrated(true);
        is.setPrivate(false);
        is.created(job.plots.stream().mapToLong(Plot::timestamp).min().orElse(System.currentTimeMillis()));
        for (Plot p : job.plots) {
            is.migratedPlots().add(p.x() + ";" + p.z());
            for (UUID u : members.getOrDefault(p.id(), List.of())) if (!u.equals(job.owner)) is.members().add(u);
            for (UUID u : denied.getOrDefault(p.id(), List.of())) if (!u.equals(job.owner)) is.banned().add(u);
            if (p.alias() != null && !p.alias().isBlank() && is.rawName() == null) is.name(p.alias());
            Map<String, String> f = flags.getOrDefault(p.id(), Map.of());
            if ("true".equalsIgnoreCase(f.get("pvp"))) is.flag(Flag.PVP, true);
            if ("true".equalsIgnoreCase(f.get("explosion"))) is.flag(Flag.EXPLOSIONS, true);
            if ("true".equalsIgnoreCase(f.get("redstone"))) is.flag(Flag.REDSTONE, true);
            if ("false".equalsIgnoreCase(f.get("redstone"))) is.flag(Flag.REDSTONE, false);
            if ("false".equalsIgnoreCase(f.get("vine-grow"))) is.flag(Flag.PLANT_SPREAD, false);
            if ("false".equalsIgnoreCase(f.get("kelp-grow"))) is.flag(Flag.CROP_GROWTH, false);
            if ("true".equalsIgnoreCase(f.get("disable-physics"))) {
                is.flag(Flag.FALLING_BLOCKS, false);
                is.flag(Flag.LIQUID_FLOW, false);
            }
            if (f.containsKey("description") && is.description() == null) is.description(f.get("description"));
            if (f.containsKey("time")) {
                try { is.time(Long.parseLong(f.get("time").trim())); } catch (NumberFormatException ignored) { }
            }
            if ("RAIN".equalsIgnoreCase(f.get("weather"))) is.weather(Island.Weather.RAIN);
        }
        is.members().removeAll(is.banned());
        plugin.store().add(is);

        World dest;
        try {
            dest = plugin.worlds().load(is);
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
        plugin.worlds().pin(dest);

        List<CompletableFuture<Chunk>> loads = new ArrayList<>();
        for (Placement pl : job.placements) {
            Unit u = pl.unit();
            for (int cx = u.minX() >> 4; cx <= u.maxX() >> 4; cx++) {
                for (int cz = u.minZ() >> 4; cz <= u.maxZ() >> 4; cz++) {
                    loads.add(source.getChunkAtAsync(cx, cz, false).thenApply(c -> {
                        if (c != null) c.addPluginChunkTicket(plugin);
                        return c;
                    }));
                }
            }
        }
        int minY = Math.max(cfg().getInt("min-y", 1), source.getMinHeight());
        int maxY = Math.min(cfg().getInt("max-y", 319), source.getMaxHeight() - 1);

        int[] entityCount = {0};
        List<CompletableFuture<Chunk>> destLoads = new ArrayList<>();
        return CompletableFuture.allOf(loads.toArray(CompletableFuture[]::new))
                // entities load separately from block data; wait for them
                .thenCompose(v -> waitForEntities(loads, 200))
                // ---- async: FAWE copies blocks and biomes
                .thenApplyAsync(v -> {
                    long blocks = 0;
                    for (Placement pl : job.placements) blocks += copy(source, dest, pl, minY, maxY);
                    lastBlockCount = blocks;
                    return null;
                })
                // ---- main thread: hold the destination chunks (with their entity data) loaded
                .thenCompose(v -> onMain(() -> {
                    for (Placement pl : job.placements) {
                        Unit u = pl.unit();
                        for (int cx = pl.destMinX() >> 4; cx <= (pl.destMinX() + u.width() - 1) >> 4; cx++) {
                            for (int cz = pl.destMinZ() >> 4; cz <= (pl.destMinZ() + u.depth() - 1) >> 4; cz++) {
                                destLoads.add(dest.getChunkAtAsync(cx, cz, true).thenApply(c -> {
                                    if (c != null) c.addPluginChunkTicket(plugin);
                                    return c;
                                }));
                            }
                        }
                    }
                    return null;
                }))
                .thenCompose(v -> CompletableFuture.allOf(destLoads.toArray(CompletableFuture[]::new)))
                .thenCompose(v -> waitForEntities(destLoads, 200))
                // FAWE applies its queue asynchronously; give hanging entities blocks to hang on
                .thenCompose(v -> delay(20))
                // ---- main thread: entities (item frames, armor stands...), spawn point
                .thenCompose(v -> onMain(() -> {
                    for (Placement pl : job.placements) entityCount[0] += copyEntities(source, dest, pl, minY, maxY);
                    Placement first = job.placements.getFirst();
                    int cx = first.destMinX() + first.unit().width() / 2;
                    int cz = first.destMinZ() + first.unit().depth() / 2;
                    if (cfg().getBoolean("debug", false)) {
                        StringBuilder sb = new StringBuilder("DEBUG dest column at " + cx + "," + cz + ":");
                        for (int yy = 60; yy < 70; yy++) sb.append(' ').append(dest.getBlockAt(cx, yy, cz).getType());
                        int sx = first.unit().minX() + first.unit().width() / 2, sz = first.unit().minZ() + first.unit().depth() / 2;
                        sb.append(" | source " + sx + "," + sz + ":");
                        for (int yy = 60; yy < 70; yy++) sb.append(' ').append(source.getBlockAt(sx, yy, sz).getType());
                        plugin.getLogger().info(sb.toString());
                    }
                    int y = dest.getHighestBlockYAt(cx, cz) + 1;
                    is.spawn(new Location(dest, cx + 0.5, y, cz + 0.5));
                    is.generated(true);
                    plugin.store().save(is);
                    return null;
                }))
                // let FAWE finish relighting before the world goes away
                .thenCompose(v -> delay(40))
                .thenCompose(v -> onMain(() -> {
                    if (cfg().getBoolean("debug", false)) {
                        int n = 0;
                        for (CompletableFuture<Chunk> f : destLoads) {
                            Chunk c = f.getNow(null);
                            if (c != null) n += c.getEntities().length;
                        }
                        plugin.getLogger().info("DEBUG entities in destination chunks before unload: " + n);
                    }
                    for (CompletableFuture<Chunk> f : loads) {
                        Chunk c = f.getNow(null);
                        if (c != null) c.removePluginChunkTicket(plugin);
                    }
                    for (CompletableFuture<Chunk> f : destLoads) {
                        Chunk c = f.getNow(null);
                        if (c != null) c.removePluginChunkTicket(plugin);
                    }
                    plugin.worlds().unpin(dest);
                    plugin.worlds().unload(dest, true);
                    lastEntityCount = entityCount[0];
                    return is;
                }))
                .whenComplete((r, err) -> {
                    if (err != null) Bukkit.getScheduler().runTask(plugin, () -> {
                        for (CompletableFuture<Chunk> f : loads) {
                            Chunk c = f.getNow(null);
                            if (c != null) c.removePluginChunkTicket(plugin);
                        }
                        if (Bukkit.getWorld(dest.getName()) != null) {
                            plugin.worlds().unpin(dest);
                            plugin.worlds().unload(dest, false);
                        }
                    });
                });
    }

    private long copy(World source, World dest, Placement pl, int minY, int maxY) {
        Unit u = pl.unit();
        com.sk89q.worldedit.world.World weSrc = BukkitAdapter.adapt(source);
        com.sk89q.worldedit.world.World weDst = BukkitAdapter.adapt(dest);
        CuboidRegion region = new CuboidRegion(weSrc, BlockVector3.at(u.minX(), minY, u.minZ()), BlockVector3.at(u.maxX(), maxY, u.maxZ()));
        try (EditSession from = WorldEdit.getInstance().newEditSessionBuilder().world(weSrc)
                .limitUnlimited().changeSetNull().allowedRegionsEverywhere().build()) {
            BlockArrayClipboard clipboard = new BlockArrayClipboard(region);
            clipboard.setOrigin(region.getMinimumPoint());
            ForwardExtentCopy read = new ForwardExtentCopy(from, region, clipboard, region.getMinimumPoint());
            read.setCopyingEntities(false); // done with the Bukkit API in copyEntities()
            read.setCopyingBiomes(true);
            Operations.complete(read);
            try (EditSession to = WorldEdit.getInstance().newEditSessionBuilder().world(weDst)
                    .limitUnlimited().changeSetNull().allowedRegionsEverywhere().build()) {
                Operation paste = new ClipboardHolder(clipboard).createPaste(to)
                        .to(BlockVector3.at(pl.destMinX(), minY, pl.destMinZ()))
                        .copyBiomes(true)
                        .copyEntities(false)
                        .ignoreAirBlocks(false)
                        .build();
                Operations.complete(paste);
            }
            return read.getAffected();
        } catch (Exception e) {
            throw new IllegalStateException("FAWE copy of plot " + u.label() + " failed: " + e.getMessage(), e);
        }
    }

    /** Copies every non-player entity inside the unit to the matching spot in the new world. */
    private int copyEntities(World source, World dest, Placement pl, int minY, int maxY) {
        Unit u = pl.unit();
        int dx = pl.destMinX() - u.minX();
        int dz = pl.destMinZ() - u.minZ();
        int n = 0;
        for (int cx = u.minX() >> 4; cx <= u.maxX() >> 4; cx++) {
            for (int cz = u.minZ() >> 4; cz <= u.maxZ() >> 4; cz++) {
                if (!source.isChunkLoaded(cx, cz)) continue;
                for (org.bukkit.entity.Entity e : source.getChunkAt(cx, cz).getEntities()) {
                    if (e instanceof org.bukkit.entity.Player) continue;
                    Location l = e.getLocation();
                    int bx = l.getBlockX(), by = l.getBlockY(), bz = l.getBlockZ();
                    if (bx < u.minX() || bx > u.maxX() || bz < u.minZ() || bz > u.maxZ() || by < minY || by > maxY) continue;
                    Location to = new Location(dest, l.getX() + dx, l.getY(), l.getZ() + dz, l.getYaw(), l.getPitch());
                    try {
                        boolean ok = e instanceof org.bukkit.entity.Hanging h ? copyHanging(h, dest, dx, dz) : e.copy(to) != null;
                        if (ok) n++;
                    } catch (RuntimeException ex) {
                        plugin.getLogger().warning("Could not copy " + e.getType() + " at " + bx + "," + by + "," + bz + ": " + ex.getMessage());
                    }
                }
            }
        }
        return n;
    }

    /**
     * Item frames and paintings. Entity#copy leaves out everything about them: direction, item and picture,
     * so they end up empty, facing down, and fall off. They are rebuilt from their full save data instead.
     */
    private static boolean copyHanging(org.bukkit.entity.Hanging h, World dest, int dx, int dz) {
        Location l = h.getLocation();
        double ax = l.getX(), ay = l.getY(), az = l.getZ();
        if (h instanceof org.bukkit.entity.Painting p) {
            // the entity sits in the centre of the picture; step back to its anchor block for even sizes
            org.bukkit.util.Vector f = p.getFacing().getDirection();
            if (p.getArt().getBlockWidth() % 2 == 0) {
                ax -= f.getZ() * 0.5; // counter-clockwise of the direction it faces
                az += f.getX() * 0.5;
            }
            if (p.getArt().getBlockHeight() % 2 == 0) ay -= 0.5;
        }
        // the full save data, unlike Entity#copy, createSnapshot and getAsString
        byte[] data = Bukkit.getUnsafe().serializeEntity(h, io.papermc.paper.entity.EntitySerializationFlag.FORCE);
        org.bukkit.entity.Entity copy = Bukkit.getUnsafe().deserializeEntity(data, dest);
        return copy.spawnAt(new Location(dest, ax + dx, ay, az + dz, l.getYaw(), l.getPitch()));
    }

    private CompletableFuture<Void> waitForEntities(List<CompletableFuture<Chunk>> loads, int maxTicks) {
        CompletableFuture<Void> f = new CompletableFuture<>();
        int[] waited = {0};
        Runnable[] check = new Runnable[1];
        check[0] = () -> {
            boolean all = true;
            for (CompletableFuture<Chunk> l : loads) {
                Chunk c = l.getNow(null);
                if (c != null && !c.isEntitiesLoaded()) { all = false; break; }
            }
            if (all || waited[0]++ >= maxTicks) f.complete(null);
            else Bukkit.getScheduler().runTaskLater(plugin, check[0], 1L);
        };
        Bukkit.getScheduler().runTask(plugin, check[0]);
        return f;
    }

    private CompletableFuture<Void> delay(long ticks) {
        CompletableFuture<Void> f = new CompletableFuture<>();
        Bukkit.getScheduler().runTaskLater(plugin, () -> f.complete(null), ticks);
        return f;
    }

    private <T> CompletableFuture<T> onMain(java.util.function.Supplier<T> s) {
        CompletableFuture<T> f = new CompletableFuture<>();
        Bukkit.getScheduler().runTask(plugin, () -> {
            try {
                f.complete(s.get());
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        return f;
    }

    private static String name(UUID u) {
        OfflinePlayer op = Bukkit.getOfflinePlayer(u);
        return op.getName() != null ? op.getName() : u.toString().substring(0, 8);
    }

    private static final class Report {
        final File file;
        private PrintWriter out;

        Report(File file) {
            this.file = file;
            try {
                file.getParentFile().mkdirs();
                out = new PrintWriter(Files.newBufferedWriter(file.toPath(), StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND));
            } catch (IOException e) {
                out = null;
            }
        }

        synchronized void line(String s) {
            if (out != null) { out.println(s); out.flush(); }
        }

        synchronized void close() {
            if (out != null) out.close();
        }
    }
}
