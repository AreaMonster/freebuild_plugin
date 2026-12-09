package dev.freebuild.worlds.world;

import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.util.Msg;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.util.TriState;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Pre-generated world templates, several per dimension. A natural-terrain player world (or a
 * player's Nether) is a copy of one template, so the server generates vanilla terrain once per
 * template instead of once per player.
 * <p>
 * Layout: templates/&lt;overworld|nether&gt;/&lt;id&gt;/ (a world dimension folder + template.yml).
 * Players can walk through a read-only preview of every template before picking one.
 */
public final class TemplateService {

    public enum Dim {
        OVERWORLD("overworld", World.Environment.NORMAL),
        NETHER("nether", World.Environment.NETHER);

        public final String id;
        public final World.Environment environment;

        Dim(String id, World.Environment environment) {
            this.id = id;
            this.environment = environment;
        }

        public static Dim parse(String s) {
            if (s == null) return null;
            for (Dim d : values()) if (d.id.equalsIgnoreCase(s) || d.name().equalsIgnoreCase(s)) return d;
            return null;
        }
    }

    /** A ready template. Spawn has no world. */
    public record Template(Dim dim, String id, String name, String description, Material icon, String biome, Location spawn) {}

    /** The premade set (/fbadmin template presets). biome null = vanilla mixed biomes. */
    public record Preset(Dim dim, String id, String name, Biome biome, Material icon, String description, boolean structures) {}

    public static final List<Preset> PRESETS = List.of(
            new Preset(Dim.OVERWORLD, "classic", "Classic", null, Material.GRASS_BLOCK,
                    "Mixed vanilla terrain: hills, forests, rivers", true),
            new Preset(Dim.OVERWORLD, "plains", "Plains", Biome.PLAINS, Material.SHORT_GRASS,
                    "Wide open meadows, easy to build on", false),
            new Preset(Dim.OVERWORLD, "cherry", "Cherry Grove", Biome.CHERRY_GROVE, Material.CHERRY_SAPLING,
                    "Pink blossom trees on rolling hills", false),
            new Preset(Dim.OVERWORLD, "desert", "Desert", Biome.DESERT, Material.SAND,
                    "Sand dunes and cacti", false),
            new Preset(Dim.OVERWORLD, "winter", "Winter", Biome.SNOWY_TAIGA, Material.SNOW_BLOCK,
                    "Snowy spruce forests", false),
            new Preset(Dim.OVERWORLD, "jungle", "Jungle", Biome.JUNGLE, Material.JUNGLE_SAPLING,
                    "Dense jungle with giant trees", false),
            new Preset(Dim.OVERWORLD, "badlands", "Badlands", Biome.BADLANDS, Material.TERRACOTTA,
                    "Colourful terracotta canyons", false),
            new Preset(Dim.NETHER, "classic", "Classic Nether", null, Material.NETHERRACK,
                    "All Nether biomes mixed", false),
            new Preset(Dim.NETHER, "crimson", "Crimson Forest", Biome.CRIMSON_FOREST, Material.CRIMSON_NYLIUM,
                    "Red fungus forests", false),
            new Preset(Dim.NETHER, "warped", "Warped Forest", Biome.WARPED_FOREST, Material.WARPED_NYLIUM,
                    "Blue-green fungus forests", false),
            new Preset(Dim.NETHER, "soulsand", "Soul Sand Valley", Biome.SOUL_SAND_VALLEY, Material.SOUL_SAND,
                    "Eerie valleys of soul sand and bones", false),
            new Preset(Dim.NETHER, "basalt", "Basalt Deltas", Biome.BASALT_DELTAS, Material.BASALT,
                    "Jagged basalt pillars and lava lakes", false));

    /** Files that must not be copied into a new world (world UUID, lock). */
    private static final Set<String> SKIP = Set.of("session.lock", "metadata.dat", "template.yml", "uid.dat");
    private static final String PREVIEW_PREFIX = "preview_";

    private final FreebuildWorlds plugin;
    private final AtomicBoolean generating = new AtomicBoolean();
    private final Deque<Runnable> queue = new ArrayDeque<>();

    public TemplateService(FreebuildWorlds plugin) {
        this.plugin = plugin;
        migrateOldLayout();
    }

    // ================================================================== listing

    public File root(Dim dim) {
        return new File(plugin.getDataFolder(), "templates/" + dim.id);
    }

    public File dir(Dim dim, String id) {
        return new File(root(dim), id);
    }

    public List<Template> list(Dim dim) {
        List<Template> out = new ArrayList<>();
        File[] dirs = root(dim).listFiles(File::isDirectory);
        if (dirs == null) return out;
        for (File d : dirs) {
            if (!new File(d, "region").isDirectory()) continue;
            Template t = read(dim, d.getName());
            if (t != null) out.add(t);
        }
        // premade order first, then by name
        List<String> order = PRESETS.stream().filter(p -> p.dim() == dim).map(Preset::id).toList();
        out.sort(Comparator.<Template>comparingInt(t -> order.contains(t.id()) ? order.indexOf(t.id()) : 1000)
                .thenComparing(Template::name));
        return out;
    }

    public Template get(Dim dim, String id) {
        if (id == null) return null;
        return list(dim).stream().filter(t -> t.id().equalsIgnoreCase(id)).findFirst().orElse(null);
    }

    public boolean has(Dim dim) {
        return !list(dim).isEmpty();
    }

    /** The template to use when none was picked (config default, else the first one). */
    public Template fallback(Dim dim) {
        Template t = get(dim, plugin.getConfig().getString("templates.default-" + dim.id, "classic"));
        if (t != null) return t;
        List<Template> all = list(dim);
        return all.isEmpty() ? null : all.getFirst();
    }

    private Template read(Dim dim, String id) {
        File f = new File(dir(dim, id), "template.yml");
        YamlConfiguration y = f.isFile() ? YamlConfiguration.loadConfiguration(f) : new YamlConfiguration();
        Material icon = Material.matchMaterial(y.getString("icon", dim == Dim.NETHER ? "NETHERRACK" : "GRASS_BLOCK"));
        Location spawn = new Location(null, y.getDouble("spawn.x", 0.5), y.getDouble("spawn.y", dim == Dim.NETHER ? 64 : 80),
                y.getDouble("spawn.z", 0.5));
        return new Template(dim, id, y.getString("name", id), y.getString("description", ""),
                icon == null || !icon.isItem() ? Material.MAP : icon, y.getString("biome"), spawn);
    }

    /** The single "normal" template of older versions becomes overworld/classic. */
    private void migrateOldLayout() {
        File old = new File(plugin.getDataFolder(), "templates/normal");
        if (!new File(old, "region").isDirectory()) return;
        File target = dir(Dim.OVERWORLD, "classic");
        if (target.exists()) return;
        target.getParentFile().mkdirs();
        if (old.renameTo(target)) {
            File meta = new File(target, "template.yml");
            YamlConfiguration y = YamlConfiguration.loadConfiguration(meta);
            y.set("name", "Classic");
            y.set("description", "Mixed vanilla terrain: hills, forests, rivers");
            y.set("icon", "GRASS_BLOCK");
            try {
                y.save(meta);
            } catch (IOException ignored) {
            }
            plugin.getLogger().info("Moved the old normal template to templates/overworld/classic.");
        }
    }

    // ================================================================== cloning

    /** Copies a template into {@code target}. Safe to call off the main thread. Returns the spawn (world null). */
    public Location cloneInto(Dim dim, String id, File target) {
        Template t = get(dim, id);
        if (t == null) t = fallback(dim);
        if (t == null) throw new IllegalStateException("No " + dim.id + " template yet. An admin has to run /fbadmin template presets");
        try {
            WorldManager.copyRecursively(dir(dim, t.id()).toPath(), target.toPath(), SKIP);
        } catch (IOException e) {
            WorldManager.deleteRecursively(target.toPath());
            throw new IllegalStateException("Could not copy template: " + e.getMessage(), e);
        }
        return t.spawn().clone();
    }

    // ================================================================== previews

    public String previewKey(Dim dim, String id) {
        return PREVIEW_PREFIX + dim.id + "_" + id.toLowerCase(Locale.ROOT);
    }

    public static boolean isPreview(World w) {
        String p = WorldManager.ourPath(w);
        return p != null && p.startsWith(PREVIEW_PREFIX);
    }

    /** Teleports the player into a read-only copy of a template (created on first use). */
    public void preview(Player p, Template t) {
        String key = previewKey(t.dim(), t.id());
        WorldManager worlds = plugin.worlds();
        File dir = worlds.dimensionDir(key);
        CompletableFuture<Void> prepare = dir.isDirectory()
                ? CompletableFuture.completedFuture(null)
                : CompletableFuture.runAsync(() -> cloneInto(t.dim(), t.id(), dir));
        p.sendMessage(Msg.parse("<prefix><gray>Loading the preview of <white>" + Msg.esc(t.name()) + "</white>..."));
        prepare.whenComplete((v, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err != null) {
                p.sendMessage(Msg.parse("<prefix><red>Preview failed: " + Msg.esc(String.valueOf(err.getMessage()))));
                return;
            }
            World w = Bukkit.getWorld(WorldManager.key(key));
            if (w == null) {
                w = new WorldCreator(WorldManager.key(key))
                        .environment(t.dim().environment)
                        .generator(new Generators.Void(t.dim() == Dim.NETHER ? Biome.NETHER_WASTES : Biome.PLAINS, 65))
                        .generateStructures(false)
                        .keepSpawnLoaded(TriState.FALSE)
                        .createWorld();
                if (w == null) return;
                w.getWorldBorder().setCenter(0, 0);
                w.getWorldBorder().setSize(worlds.worldSize());
                w.setGameRule(GameRules.SPAWN_MOBS, false);
                w.setGameRule(GameRules.SPAWN_MONSTERS, false);
                w.setGameRule(GameRules.ADVANCE_TIME, false);
                w.setGameRule(GameRules.ADVANCE_WEATHER, false);
                w.setGameRule(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER, 0);
                if (w.getEnvironment() == World.Environment.NORMAL) w.setTime(6000);
                w.setDifficulty(Difficulty.PEACEFUL);
            }
            worlds.markUsed(w);
            Location s = t.spawn().clone();
            s.setWorld(w);
            p.teleportAsync(s).thenAccept(ok -> {
                if (!ok) return;
                p.showTitle(net.kyori.adventure.title.Title.title(Msg.parse("<gold>Preview · " + Msg.esc(t.name())),
                        Msg.parse("<gray>Look around · <white>/is</white> <gray>to choose · <white>/spawn</white> <gray>to leave")));
            });
        }));
    }

    private void deletePreview(Dim dim, String id) {
        String key = previewKey(dim, id);
        World w = Bukkit.getWorld(WorldManager.key(key));
        if (w != null) plugin.worlds().unload(w, false);
        File dir = plugin.worlds().dimensionDir(key);
        Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, () -> WorldManager.deleteRecursively(dir.toPath()), 40L);
    }

    // ================================================================== generating

    public boolean isGenerating() { return generating.get(); }

    /** Generates every premade template that doesn't exist yet, one after another. */
    public int generatePresets(CommandSender sender) {
        int n = 0;
        for (Preset p : PRESETS) {
            if (get(p.dim(), p.id()) != null) continue;
            n++;
            synchronized (queue) {
                queue.add(() -> generate(sender, p.dim(), p.id(), p.name(), p.biome(), p.icon(), p.description(),
                        p.structures(), new java.util.Random().nextLong()));
            }
        }
        if (n > 0) runNext();
        return n;
    }

    /** Queues one template. */
    public void queue(CommandSender sender, Dim dim, String id, String name, Biome biome, Material icon, String description, long seed) {
        synchronized (queue) {
            queue.add(() -> generate(sender, dim, id, name, biome, icon, description, biome == null, seed));
        }
        runNext();
    }

    private void runNext() {
        if (generating.get()) return;
        Runnable next;
        synchronized (queue) {
            next = queue.poll();
        }
        if (next != null) next.run();
    }

    public void delete(Dim dim, String id) {
        deletePreview(dim, id);
        File d = dir(dim, id);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> WorldManager.deleteRecursively(d.toPath()));
    }

    private void say(CommandSender sender, String text) {
        plugin.getLogger().info("[Templates] " + text);
        if (sender instanceof Player p && p.isOnline()) p.sendMessage(Component.text(text));
    }

    private void generate(CommandSender sender, Dim dim, String id, String name, Biome biome, Material icon,
                          String description, boolean structures, long seed) {
        if (!generating.compareAndSet(false, true)) return;
        String tmp = "template_" + dim.id + "_" + id;
        WorldManager worlds = plugin.worlds();
        File tmpDir = worlds.dimensionDir(tmp);
        WorldManager.deleteRecursively(tmpDir.toPath());

        WorldCreator wc = new WorldCreator(WorldManager.key(tmp))
                .environment(dim.environment)
                .seed(seed)
                .generateStructures(structures)
                .keepSpawnLoaded(TriState.FALSE);
        if (biome != null) wc.biomeProvider(new Generators.SingleBiome(biome));
        World w = wc.createWorld();
        if (w == null) {
            generating.set(false);
            say(sender, "Could not create the template world " + tmp);
            runNext();
            return;
        }
        int size = worlds.worldSize();
        w.getWorldBorder().setCenter(0, 0);
        w.getWorldBorder().setSize(size);

        int r = (int) Math.ceil(size / 2.0 / 16.0);
        int total = (2 * r) * (2 * r);
        say(sender, "Generating " + dim.id + " template '" + name + "' (" + total + " chunks)...");

        AtomicInteger next = new AtomicInteger();
        AtomicInteger done = new AtomicInteger();
        Runnable[] pump = new Runnable[1];
        pump[0] = () -> {
            int i = next.getAndIncrement();
            if (i >= total) return;
            int cx = -r + i % (2 * r);
            int cz = -r + i / (2 * r);
            w.getChunkAtAsync(cx, cz, true).whenComplete((c, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
                int d = done.incrementAndGet();
                if (d % 1024 == 0) say(sender, "  " + name + ": " + d + "/" + total + " chunks");
                if (d == total) finish(sender, w, dim, id, name, biome, icon, description, seed, tmpDir, r);
                else pump[0].run();
            }));
        };
        for (int i = 0; i < 24; i++) pump[0].run();
    }

    private void finish(CommandSender sender, World w, Dim dim, String id, String name, Biome biome, Material icon,
                        String description, long seed, File tmpDir, int r) {
        Location spawn = dim == Dim.NETHER ? findNetherSpawn(w) : findLandSpawn(w);
        w.save();
        if (!Bukkit.unloadWorld(w, true)) {
            generating.set(false);
            say(sender, "Could not unload the template world; try again after a restart.");
            runNext();
            return;
        }
        deletePreview(dim, id);
        File target = dir(dim, id);
        Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, () -> {
            try {
                WorldManager.deleteRecursively(target.toPath());
                WorldManager.copyRecursively(tmpDir.toPath(), target.toPath(), SKIP);
                pruneOutsideRegions(target, r);
                YamlConfiguration meta = new YamlConfiguration();
                meta.set("name", name);
                meta.set("description", description);
                meta.set("icon", icon.name());
                meta.set("biome", biome == null ? null : biome.getKey().getKey());
                meta.set("seed", seed);
                meta.set("spawn.x", spawn.getX());
                meta.set("spawn.y", spawn.getY());
                meta.set("spawn.z", spawn.getZ());
                meta.set("created", System.currentTimeMillis());
                meta.save(new File(target, "template.yml"));
                WorldManager.deleteRecursively(tmpDir.toPath());
                say(sender, "Template '" + name + "' (" + dim.id + "/" + id + ") is ready.");
            } catch (IOException e) {
                say(sender, "Saving the template failed: " + e.getMessage());
            } finally {
                generating.set(false);
                Bukkit.getScheduler().runTask(plugin, this::runNext);
            }
        }, 40L);
    }

    /** Spiral search from 0,0 for a dry, solid surface block. */
    private static Location findLandSpawn(World w) {
        for (int ring = 0; ring <= 200; ring += 4) {
            for (int dx = -ring; dx <= ring; dx += 4) {
                for (int dz = -ring; dz <= ring; dz += 4) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                    Block top = w.getHighestBlockAt(dx, dz);
                    Material m = top.getType();
                    if (top.isLiquid() || m == Material.ICE || !m.isSolid()) continue;
                    if (Tag.LEAVES.isTagged(m) || Tag.LOGS.isTagged(m) || m == Material.CACTUS) continue;
                    return new Location(null, dx + 0.5, top.getY() + 1, dz + 0.5);
                }
            }
        }
        return new Location(null, 0.5, w.getHighestBlockYAt(0, 0) + 1, 0.5);
    }

    /** Spiral search from 0,0 for solid ground with two blocks of air above, away from lava. */
    private static Location findNetherSpawn(World w) {
        for (int ring = 0; ring <= 200; ring += 3) {
            for (int dx = -ring; dx <= ring; dx += 3) {
                for (int dz = -ring; dz <= ring; dz += 3) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                    for (int y = 100; y >= 32; y--) {
                        Block floor = w.getBlockAt(dx, y, dz);
                        if (!floor.getType().isSolid() || floor.getType() == Material.MAGMA_BLOCK) continue;
                        if (!w.getBlockAt(dx, y + 1, dz).getType().isAir() || !w.getBlockAt(dx, y + 2, dz).getType().isAir()) continue;
                        if (w.getBlockAt(dx, y - 1, dz).getType() == Material.LAVA) continue;
                        return new Location(null, dx + 0.5, y + 1, dz + 0.5);
                    }
                }
            }
        }
        return new Location(null, 0.5, 64, 0.5);
    }

    /** Drops region files that only hold half-generated chunks outside the border. */
    private static void pruneOutsideRegions(File dir, int chunkRadius) {
        int min = Math.floorDiv(-chunkRadius, 32), max = Math.floorDiv(chunkRadius - 1, 32);
        for (String sub : new String[]{"region", "entities", "poi"}) {
            File[] files = new File(dir, sub).listFiles((d, n) -> n.endsWith(".mca"));
            if (files == null) continue;
            for (File f : files) {
                String[] parts = f.getName().split("[.]");
                try {
                    int rx = Integer.parseInt(parts[1]), rz = Integer.parseInt(parts[2]);
                    if (rx < min || rx > max || rz < min || rz > max) Files.deleteIfExists(f.toPath());
                } catch (RuntimeException | IOException ignored) {
                }
            }
        }
    }

    /** Resolves a biome name like "cherry_grove" (for /fbadmin template generate). */
    public static Biome biome(String name) {
        if (name == null || name.equalsIgnoreCase("mixed")) return null;
        NamespacedKey key = name.contains(":") ? NamespacedKey.fromString(name.toLowerCase(Locale.ROOT))
                : NamespacedKey.minecraft(name.toLowerCase(Locale.ROOT));
        return key == null ? null : RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME).get(key);
    }
}
