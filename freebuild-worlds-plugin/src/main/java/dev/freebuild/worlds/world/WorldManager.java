package dev.freebuild.worlds.world;

import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.island.Flag;
import dev.freebuild.worlds.island.Island;
import dev.freebuild.worlds.island.IslandType;
import net.kyori.adventure.util.TriState;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameRule;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.WorldCreator;
import org.bukkit.block.Biome;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.generator.ChunkGenerator;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.stream.Stream;

/**
 * Loads player worlds on demand and unloads them again once they have been empty for a while.
 * <p>
 * Paper 26 stores every extra world as a dimension inside the main level folder, so a player world
 * lives in {@code <level>/dimensions/freebuild/island_<uuid>/} (second worlds: {@code island_<uuid>_2}).
 */
public final class WorldManager {

    public static final String NAMESPACE = "freebuild";
    public static final String MUSEUM_NAME = "museum";

    private final FreebuildWorlds plugin;
    private final Map<String, Long> emptySince = new ConcurrentHashMap<>();
    private final Set<String> pinned = ConcurrentHashMap.newKeySet();

    public WorldManager(FreebuildWorlds plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ paths

    /** The main level folder (the one named by level-name in server.properties). */
    public File levelRoot() {
        // main overworld folder is <level>/dimensions/minecraft/overworld
        return Bukkit.getWorlds().getFirst().getWorldFolder().toPath().normalize()
                .getParent().getParent().getParent().toFile();
    }

    public File dimensionDir(String path) {
        return new File(levelRoot(), "dimensions/" + NAMESPACE + "/" + path);
    }

    public static NamespacedKey key(String path) {
        return new NamespacedKey(NAMESPACE, path);
    }

    /** Path of a world's key if it is one of ours (freebuild:...), else null. */
    public static String ourPath(World w) {
        return w != null && NAMESPACE.equals(w.getKey().getNamespace()) ? w.getKey().getKey() : null;
    }

    public World spawnWorld() {
        return Bukkit.getWorlds().getFirst();
    }

    public int worldSize() {
        return plugin.getConfig().getInt("world-size", 1000);
    }

    // ------------------------------------------------------------------ islands

    public World loaded(Island is) {
        return Bukkit.getWorld(key(is.worldKey()));
    }

    public boolean exists(Island is) {
        return dimensionDir(is.worldKey()).isDirectory();
    }

    public ChunkGenerator generatorFor(IslandType type) {
        return switch (type) {
            case FLAT -> new Generators.Flat(plugin.getConfig().getInt("flat-surface-y", 62), worldSize() / 2);
            // NORMAL worlds are copied from a fully pre-generated template; everything outside the
            // border stays empty instead of generating fresh terrain.
            case VOID, NORMAL -> new Generators.Void(Biome.PLAINS, 65);
        };
    }

    /** Loads (and if needed creates) the world of an island. Must run on the main thread. */
    public World load(Island is) {
        World w = loaded(is);
        if (w != null) {
            markUsed(w);
            return w;
        }
        boolean fresh = !exists(is);
        if (fresh && is.type() == IslandType.NORMAL) {
            // normally done off-thread by IslandService before calling load()
            plugin.templates().cloneInto(TemplateService.Dim.OVERWORLD, is.template(), dimensionDir(is.worldKey()));
        }
        long start = System.nanoTime();
        w = new WorldCreator(key(is.worldKey()))
                .generator(generatorFor(is.type()))
                .generateStructures(false)
                .keepSpawnLoaded(TriState.FALSE)
                .createWorld();
        if (w == null) throw new IllegalStateException("Paper refused to load world " + is.worldKey());
        applySettings(w, is);
        if (!is.generated()) {
            initialiseNew(w, is);
        }
        markUsed(w);
        plugin.getLogger().info("Loaded world of " + is.label() + " in "
                + (System.nanoTime() - start) / 1_000_000 + " ms" + (fresh ? " (new)" : ""));
        return w;
    }

    private void initialiseNew(World w, Island is) {
        switch (is.type()) {
            case FLAT -> is.spawn(new Location(w, 0.5, plugin.getConfig().getInt("flat-surface-y", 62) + 1, 0.5));
            case VOID -> {
                buildStarterIsland(w, 0, 63, 0);
                is.spawn(new Location(w, 0.5, 64, 0.5));
            }
            case NORMAL -> {
                TemplateService.Template t = plugin.templates().get(TemplateService.Dim.OVERWORLD, is.template());
                if (t == null) t = plugin.templates().fallback(TemplateService.Dim.OVERWORLD);
                is.spawn(t != null ? t.spawn().clone() : new Location(w, 0.5, w.getHighestBlockYAt(0, 0) + 1, 0.5));
            }
        }
        is.generated(true);
        plugin.store().save(is);
    }

    /** A small round grass island so void worlds have something to stand on. */
    public static void buildStarterIsland(World w, int cx, int topY, int cz) {
        int r = 4;
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > r + 0.3) continue;
                int depth = (int) Math.round((r + 0.5 - d) * 0.9) + 1;
                for (int dy = 0; dy < depth; dy++) {
                    Material m = dy == 0 ? Material.GRASS_BLOCK : dy < 3 ? Material.DIRT : Material.STONE;
                    w.getBlockAt(cx + dx, topY - dy, cz + dz).setType(m, false);
                }
            }
        }
    }

    public void applySettings(World w, Island is) {
        applySettings(w, is, true);
    }

    /** Applies flags/time/weather as gamerules. {@code withBorder}: also set the 1000x1000 border. */
    public void applySettings(World w, Island is, boolean withBorder) {
        if (withBorder) {
            WorldBorder border = w.getWorldBorder();
            border.setCenter(0, 0);
            border.setSize(worldSize());
            border.setWarningDistance(0);
        }

        boolean animals = is.flag(Flag.ANIMALS), monsters = is.flag(Flag.MONSTERS);
        rule(w, GameRules.SPAWN_MOBS, animals || monsters);
        rule(w, GameRules.SPAWN_MONSTERS, monsters);
        rule(w, GameRules.PVP, is.flag(Flag.PVP));
        rule(w, GameRules.TNT_EXPLODES, is.flag(Flag.EXPLOSIONS));
        rule(w, GameRules.MOB_GRIEFING, is.flag(Flag.EXPLOSIONS));
        rule(w, GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER,
                is.flag(Flag.FIRE_SPREAD) ? w.getGameRuleDefault(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER) : 0);
        rule(w, GameRules.FALL_DAMAGE, is.flag(Flag.VISITOR_DAMAGE));
        rule(w, GameRules.FIRE_DAMAGE, is.flag(Flag.VISITOR_DAMAGE));
        rule(w, GameRules.DROWNING_DAMAGE, is.flag(Flag.VISITOR_DAMAGE));
        rule(w, GameRules.WATER_SOURCE_CONVERSION, is.flag(Flag.LIQUID_FLOW));
        rule(w, GameRules.LAVA_SOURCE_CONVERSION, false);
        quietWorld(w);

        // time and weather only exist in the Overworld (a Nether has no world clock)
        if (w.getEnvironment() == World.Environment.NORMAL) {
            if (is.time() == Island.TIME_CYCLE) {
                rule(w, GameRules.ADVANCE_TIME, true);
            } else {
                rule(w, GameRules.ADVANCE_TIME, false);
                w.setTime(is.time());
            }
            switch (is.weather()) {
                case CLEAR -> { rule(w, GameRules.ADVANCE_WEATHER, false); w.setStorm(false); w.setThundering(false); }
                case RAIN -> { rule(w, GameRules.ADVANCE_WEATHER, false); w.setStorm(true); w.setThundering(false); }
                case CYCLE -> rule(w, GameRules.ADVANCE_WEATHER, true);
            }
        }
        w.setDifficulty(monsters ? Difficulty.EASY : Difficulty.PEACEFUL);
        w.setAutoSave(true);
    }

    /** Gamerules every managed world gets regardless of settings. */
    private void quietWorld(World w) {
        rule(w, GameRules.SPAWN_PHANTOMS, false);
        rule(w, GameRules.SPAWN_PATROLS, false);
        rule(w, GameRules.SPAWN_WANDERING_TRADERS, false);
        rule(w, GameRules.SPAWN_WARDENS, false);
        rule(w, GameRules.RAIDS, false);
    }

    private static <T> void rule(World w, GameRule<T> rule, T value) {
        try {
            w.setGameRule(rule, value);
        } catch (RuntimeException ignored) {
            // rule not present in this version
        }
    }

    // ------------------------------------------------------------------ museum

    public boolean museumEnabled() {
        return plugin.getConfig().getBoolean("museum.enabled", false);
    }

    public String museumDimension() {
        return plugin.getConfig().getString("museum.dimension", MUSEUM_NAME);
    }

    public boolean isMuseum(World w) {
        return w != null && w.getKey().equals(key(museumDimension()));
    }

    public World loadMuseum() {
        if (!museumEnabled()) return null;
        World w = Bukkit.getWorld(key(museumDimension()));
        if (w == null) {
            if (!dimensionDir(museumDimension()).isDirectory()) {
                plugin.getLogger().warning("Museum is enabled but " + dimensionDir(museumDimension()) + " does not exist.");
                return null;
            }
            w = new WorldCreator(key(museumDimension()))
                    .generator(new Generators.Void(Biome.FOREST, 65))
                    .generateStructures(false)
                    .keepSpawnLoaded(TriState.FALSE)
                    .createWorld();
            if (w == null) return null;
            rule(w, GameRules.SPAWN_MOBS, false);
            rule(w, GameRules.SPAWN_MONSTERS, false);
            rule(w, GameRules.ADVANCE_TIME, false);
            rule(w, GameRules.ADVANCE_WEATHER, false);
            rule(w, GameRules.TNT_EXPLODES, false);
            rule(w, GameRules.MOB_GRIEFING, false);
            rule(w, GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER, 0);
            quietWorld(w);
            w.setTime(6000);
            w.setStorm(false);
            w.setDifficulty(Difficulty.PEACEFUL);
            // admins can change these in-game (freebuild.admin.museum), stored in special/museum.yml
            applySettings(w, plugin.special().museum(), false);
        }
        markUsed(w);
        return w;
    }

    public Location museumSpawn(World w) {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("museum.spawn");
        if (s == null) return w.getSpawnLocation();
        return new Location(w, s.getDouble("x"), s.getDouble("y"), s.getDouble("z"),
                (float) s.getDouble("yaw"), (float) s.getDouble("pitch"));
    }

    // ------------------------------------------------------------------ unloading

    public boolean isManaged(World w) {
        return plugin.store().byWorld(w) != null || isMuseum(w) || TemplateService.isPreview(w);
    }

    // ------------------------------------------------------------------ nether

    public static boolean isNether(World w) {
        String p = ourPath(w);
        return p != null && p.startsWith("island_") && p.endsWith("_nether");
    }

    public World loadedNether(Island is) {
        return Bukkit.getWorld(key(is.netherKey()));
    }

    public boolean netherExists(Island is) {
        return dimensionDir(is.netherKey()).isDirectory();
    }

    /** Where to put a player arriving in this island world (main world or Nether). */
    public Location spawnFor(Island is, World w) {
        return isNether(w) ? is.netherSpawn(w) : is.spawn(w);
    }

    /**
     * Loads (and if needed creates from the island's Nether template) the Nether of an island.
     * The template copy is normally done off-thread by IslandService first. Main thread only.
     */
    public World loadNether(Island is) {
        World w = loadedNether(is);
        if (w != null) {
            markUsed(w);
            return w;
        }
        boolean fresh = !netherExists(is);
        if (fresh) plugin.templates().cloneInto(TemplateService.Dim.NETHER, is.netherTemplate(), dimensionDir(is.netherKey()));
        w = new WorldCreator(key(is.netherKey()))
                .environment(World.Environment.NETHER)
                .generator(new Generators.Void(Biome.NETHER_WASTES, 65))
                .generateStructures(false)
                .keepSpawnLoaded(TriState.FALSE)
                .createWorld();
        if (w == null) throw new IllegalStateException("Paper refused to load world " + is.netherKey());
        applySettings(w, is);
        if (!is.netherGenerated()) {
            TemplateService.Template t = plugin.templates().get(TemplateService.Dim.NETHER, is.netherTemplate());
            if (t == null) t = plugin.templates().fallback(TemplateService.Dim.NETHER);
            is.netherSpawn(t != null ? t.spawn().clone() : new Location(w, 0.5, 64, 0.5));
            is.netherGenerated(true);
            plugin.store().save(is);
        }
        markUsed(w);
        plugin.getLogger().info("Loaded the Nether of " + is.label() + (fresh ? " (new)" : ""));
        return w;
    }

    /** Unloads and deletes an island's Nether (the island keeps its main world). */
    public CompletableFuture<Void> deleteNether(Island is) {
        World w = loadedNether(is);
        if (w != null && !unload(w, false)) {
            return CompletableFuture.failedFuture(new IllegalStateException("nether could not be unloaded"));
        }
        is.netherGenerated(false);
        File dir = dimensionDir(is.netherKey());
        return CompletableFuture.runAsync(() -> deleteRecursively(dir.toPath()));
    }

    public void markUsed(World w) {
        emptySince.put(w.getName(), System.currentTimeMillis());
    }

    /** Keeps a world loaded until {@link #unpin} (used while migrating into it). */
    public void pin(World w) { pinned.add(w.getName()); }

    public void unpin(World w) {
        pinned.remove(w.getName());
        markUsed(w);
    }

    public void tickUnloads() {
        long now = System.currentTimeMillis();
        long after = plugin.getConfig().getLong("unload-after-seconds", 120) * 1000L;
        for (World w : Set.copyOf(Bukkit.getWorlds())) {
            if (!isManaged(w) || pinned.contains(w.getName())) continue;
            if (!w.getPlayers().isEmpty()) {
                emptySince.remove(w.getName());
                continue;
            }
            long since = emptySince.computeIfAbsent(w.getName(), k -> now);
            if (now - since >= after) unload(w, true);
        }
    }

    public boolean unload(World w, boolean save) {
        for (Player p : w.getPlayers()) {
            p.teleport(spawnWorld().getSpawnLocation());
        }
        Island is = plugin.store().byWorld(w);
        if (is != null) plugin.store().save(is);
        String name = w.getName();
        boolean ok = Bukkit.unloadWorld(w, save);
        emptySince.remove(name);
        if (ok) plugin.getLogger().info("Unloaded world " + name);
        else plugin.getLogger().warning("Could not unload world " + name);
        return ok;
    }

    public int unloadAll() {
        int n = 0;
        for (World w : Set.copyOf(Bukkit.getWorlds())) {
            if (isManaged(w) && !pinned.contains(w.getName()) && unload(w, true)) n++;
        }
        return n;
    }

    public long loadedCount() {
        return Bukkit.getWorlds().stream().filter(this::isManaged).count();
    }

    // ------------------------------------------------------------------ deletion

    /** Unloads the island world and deletes its folder. The island record itself is kept. */
    /** Unloads and deletes an island's main world and its Nether. */
    public CompletableFuture<Void> deleteWorld(Island is) {
        World w = loaded(is);
        if (w != null && !unload(w, false)) {
            return CompletableFuture.failedFuture(new IllegalStateException("world could not be unloaded"));
        }
        File dir = dimensionDir(is.worldKey());
        return deleteNether(is).thenRun(() -> deleteRecursively(dir.toPath()));
    }

    public static void deleteRecursively(Path root) {
        if (!Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        } catch (IOException e) {
            Bukkit.getLogger().log(Level.SEVERE, "Could not delete " + root, e);
        }
    }

    public static void copyRecursively(Path from, Path to, Set<String> skipFileNames) throws IOException {
        Set<String> skip = skipFileNames == null ? new HashSet<>() : skipFileNames;
        try (Stream<Path> walk = Files.walk(from)) {
            for (Path src : walk.toList()) {
                if (skip.contains(src.getFileName().toString())) continue;
                Path dst = to.resolve(from.relativize(src).toString());
                if (Files.isDirectory(src)) Files.createDirectories(dst);
                else {
                    Files.createDirectories(dst.getParent());
                    Files.copy(src, dst);
                }
            }
        }
    }
}
