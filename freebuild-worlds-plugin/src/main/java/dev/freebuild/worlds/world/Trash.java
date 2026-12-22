package dev.freebuild.worlds.world;

import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.island.Island;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Recycle bin for player worlds. Resetting or deleting a world moves its folders here instead of
 * deleting them, so staff can restore it for {@code trash.keep-days} days.
 * <p>
 * Layout: {@code plugins/FreebuildWorlds/trash/<owner-uuid>/<millis>/} with
 * {@code world/} (main world), {@code nether/} (its Nether), {@code island.yml} (the world's
 * settings at that moment) and {@code info.yml} (what happened, who did it).
 */
public final class Trash {

    /** What an entry holds: the whole world (main + Nether) or only a Nether. */
    public enum Kind { WORLD, NETHER }

    public record Entry(File dir, UUID owner, String ownerName, int number, long time, Kind kind, String reason, String by,
                        boolean hasWorld, boolean hasNether) {
        public String id() { return dir.getName(); }
        /** "Steve", or "Steve:2" for further worlds, like Island#label. */
        public String label() { return ownerName + (number > 1 ? ":" + number : ""); }
    }

    private final FreebuildWorlds plugin;
    private final File root;
    private long lastId;

    public Trash(FreebuildWorlds plugin) {
        this.plugin = plugin;
        this.root = new File(plugin.getDataFolder(), "trash");
        long hour = 20L * 3600;
        Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, () -> purge(), 20L * 60, hour);
    }

    public int keepDays() {
        return Math.max(0, plugin.getConfig().getInt("trash.keep-days", 14));
    }

    public boolean enabled() {
        return plugin.getConfig().getBoolean("trash.enabled", true) && keepDays() > 0;
    }

    // ------------------------------------------------------------------ throwing away

    /**
     * Unloads the island's world(s) and moves them into the bin (or deletes them if the bin is off).
     * {@code kind} WORLD takes the main world and the Nether, NETHER only the Nether. Main thread.
     */
    public CompletableFuture<Void> discard(Island is, Kind kind, String reason, String by) {
        WorldManager wm = plugin.worlds();
        World main = kind == Kind.WORLD ? wm.loaded(is) : null;
        World nether = wm.loadedNether(is);
        if (main != null && !wm.unload(main, true)) return CompletableFuture.failedFuture(new IllegalStateException("world could not be unloaded"));
        if (nether != null && !wm.unload(nether, true)) return CompletableFuture.failedFuture(new IllegalStateException("nether could not be unloaded"));
        File worldDir = kind == Kind.WORLD ? wm.dimensionDir(is.worldKey()) : null;
        File netherDir = wm.dimensionDir(is.netherKey());
        YamlConfiguration snapshot = is.toYaml();
        is.netherGenerated(false);
        if (!enabled()) {
            return CompletableFuture.runAsync(() -> {
                if (worldDir != null) WorldManager.deleteRecursively(worldDir.toPath());
                WorldManager.deleteRecursively(netherDir.toPath());
            });
        }
        lastId = Math.max(lastId + 1, System.currentTimeMillis()); // never the same folder twice
        File dir = new File(new File(root, is.owner().toString()), String.valueOf(lastId));
        return CompletableFuture.runAsync(() -> {
            try {
                Files.createDirectories(dir.toPath());
                boolean any = false;
                if (worldDir != null && worldDir.isDirectory()) { move(worldDir.toPath(), new File(dir, "world").toPath()); any = true; }
                if (netherDir.isDirectory()) { move(netherDir.toPath(), new File(dir, "nether").toPath()); any = true; }
                if (!any) {
                    WorldManager.deleteRecursively(dir.toPath());
                    return;
                }
                snapshot.save(new File(dir, "island.yml"));
                YamlConfiguration info = new YamlConfiguration();
                info.set("owner", is.owner().toString());
                info.set("owner-name", is.ownerName());
                info.set("number", is.number());
                info.set("time", Long.parseLong(dir.getName()));
                info.set("kind", kind.name());
                info.set("reason", reason);
                info.set("by", by);
                info.save(new File(dir, "info.yml"));
                plugin.getLogger().info("Moved " + (kind == Kind.WORLD ? "the world" : "the Nether") + " of " + is.label()
                        + " to the recycle bin (" + reason + ", by " + by + ").");
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
    }

    /** Rename when possible (same drive, instant), otherwise copy and delete. */
    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            WorldManager.copyRecursively(from, to, null);
            WorldManager.deleteRecursively(from);
        }
    }

    // ------------------------------------------------------------------ listing

    public List<Entry> list(UUID owner) {
        List<Entry> out = new ArrayList<>();
        File[] dirs = new File(root, owner.toString()).listFiles(File::isDirectory);
        if (dirs != null) for (File d : dirs) {
            Entry e = read(d);
            if (e != null) out.add(e);
        }
        out.sort(Comparator.comparingLong(Entry::time).reversed());
        return out;
    }

    public List<Entry> all() {
        List<Entry> out = new ArrayList<>();
        File[] owners = root.listFiles(File::isDirectory);
        if (owners != null) for (File o : owners) {
            try { out.addAll(list(UUID.fromString(o.getName()))); } catch (IllegalArgumentException ignored) { }
        }
        out.sort(Comparator.comparingLong(Entry::time).reversed());
        return out;
    }

    private Entry read(File d) {
        File infoFile = new File(d, "info.yml");
        if (!infoFile.isFile()) return null;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(infoFile);
        try {
            return new Entry(d, UUID.fromString(y.getString("owner", "")), y.getString("owner-name", "?"), y.getInt("number", 1),
                    y.getLong("time"), Kind.valueOf(y.getString("kind", "WORLD")), y.getString("reason", ""), y.getString("by", ""),
                    new File(d, "world").isDirectory(), new File(d, "nether").isDirectory());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** What a player had in one of their worlds, newest first. */
    public List<Entry> list(UUID owner, int number) {
        return list(owner).stream().filter(e -> e.number() == number).toList();
    }

    /** Days left before an entry is deleted for good. */
    public long daysLeft(Entry e) {
        long end = e.time() + keepDays() * 24L * 3600 * 1000;
        return Math.max(0, (end - System.currentTimeMillis() + 24L * 3600 * 1000 - 1) / (24L * 3600 * 1000));
    }

    // ------------------------------------------------------------------ restoring

    /**
     * Puts an entry back as the world number it was. What is there now (world and/or Nether) goes into the bin first,
     * so a restore can itself be undone. Main thread; the future completes on the main thread.
     */
    public CompletableFuture<Island> restore(Entry e, String by) {
        YamlConfiguration snap = YamlConfiguration.loadConfiguration(new File(e.dir(), "island.yml"));
        Island saved;
        try {
            saved = Island.fromYaml(snap);
        } catch (RuntimeException ex) {
            return CompletableFuture.failedFuture(new IllegalStateException("the saved world settings are unreadable"));
        }
        if (saved.number() != e.number() || !saved.owner().equals(e.owner())) {
            return CompletableFuture.failedFuture(new IllegalStateException("the saved settings belong to another world"));
        }
        Island current = plugin.store().get(e.owner(), e.number());
        boolean whole = e.kind() == Kind.WORLD;
        CompletableFuture<Void> clear = current == null ? CompletableFuture.completedFuture(null)
                : discard(current, whole ? Kind.WORLD : Kind.NETHER, "replaced by a restore", by);
        CompletableFuture<Island> result = new CompletableFuture<>();
        WorldManager wm = plugin.worlds();
        clear.thenRunAsync(() -> {
            try {
                if (whole && e.hasWorld()) move(new File(e.dir(), "world").toPath(), wm.dimensionDir(saved.worldKey()).toPath());
                if (e.hasNether()) move(new File(e.dir(), "nether").toPath(), wm.dimensionDir(saved.netherKey()).toPath());
                WorldManager.deleteRecursively(e.dir().toPath());
            } catch (IOException ex) {
                throw new java.io.UncheckedIOException(ex);
            }
        }).whenComplete((v, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err != null) { result.completeExceptionally(err.getCause() != null ? err.getCause() : err); return; }
            Island target;
            if (whole || current == null) {
                // keep what happened since (likes, visits, members) when the player still has a world
                if (current != null) {
                    saved.likes().addAll(current.likes());
                    saved.members().addAll(current.members());
                    saved.banned().addAll(current.banned());
                    saved.activeSeen(current.activeSeen());
                    saved.featured(saved.featured() || current.featured());
                }
                if (!e.hasNether()) saved.netherGenerated(false);
                plugin.store().add(saved);
                target = saved;
            } else {
                current.netherTemplate(saved.netherTemplate());
                current.netherSpawn(saved.netherSpawn((org.bukkit.World) null));
                current.netherGenerated(true);
                plugin.store().save(current);
                target = current;
            }
            plugin.getLogger().info(by + " restored " + (whole ? "the world" : "the Nether") + " of " + e.label()
                    + " from " + new java.util.Date(e.time()));
            result.complete(target);
        }));
        return result;
    }

    /** Deletes an entry for good. */
    public CompletableFuture<Void> purge(Entry e) {
        return CompletableFuture.runAsync(() -> WorldManager.deleteRecursively(e.dir().toPath()));
    }

    /** Deletes everything older than keep-days. Runs async every hour. */
    public void purge() {
        long cutoff = System.currentTimeMillis() - keepDays() * 24L * 3600 * 1000;
        int n = 0;
        for (Entry e : all()) {
            if (e.time() < cutoff) {
                WorldManager.deleteRecursively(e.dir().toPath());
                n++;
            }
        }
        File[] owners = root.listFiles(File::isDirectory);
        if (owners != null) for (File o : owners) {
            String[] left = o.list();
            if (left != null && left.length == 0) o.delete();
        }
        if (n > 0) plugin.getLogger().info("Recycle bin: deleted " + n + " world(s) older than " + keepDays() + " days.");
    }
}
