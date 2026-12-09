package dev.freebuild.worlds.island;

import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Keeps all islands in memory; one YAML file per island under islands/. */
public final class IslandStore {

    private final File dir;
    private final Logger log;
    private final Map<UUID, Island> byOwner = new ConcurrentHashMap<>();
    private final Map<String, Island> byWorld = new ConcurrentHashMap<>();

    public IslandStore(File dataFolder, Logger log) {
        this.dir = new File(dataFolder, "islands");
        this.log = log;
    }

    public void loadAll() {
        byOwner.clear();
        byWorld.clear();
        dir.mkdirs();
        File[] files = dir.listFiles((d, n) -> n.endsWith(".yml"));
        if (files == null) return;
        for (File f : files) {
            try {
                Island is = Island.fromYaml(YamlConfiguration.loadConfiguration(f));
                index(is);
            } catch (Exception e) {
                log.log(Level.WARNING, "Could not load island file " + f.getName(), e);
            }
        }
        log.info("Loaded " + byOwner.size() + " player worlds.");
    }

    private void index(Island is) {
        byOwner.put(is.owner(), is);
        byWorld.put(is.worldKey(), is);
    }

    public Island get(UUID owner) { return byOwner.get(owner); }

    /** The island a world belongs to: its main world or its Nether. */
    public Island byWorld(World w) {
        if (w == null || !"freebuild".equals(w.getKey().getNamespace())) return null;
        return byWorld.get(stripNether(w.getKey().getKey()));
    }

    private static String stripNether(String path) {
        return path.endsWith("_nether") ? path.substring(0, path.length() - "_nether".length()) : path;
    }

    /** Accepts a key path (island_...), a full key (freebuild:island_...) or a world name (freebuild_island_...). */
    public Island byWorldName(String name) {
        if (name == null) return null;
        if (name.startsWith("freebuild:")) name = name.substring("freebuild:".length());
        else if (name.startsWith("freebuild_")) name = name.substring("freebuild_".length());
        return byWorld.get(stripNether(name));
    }

    public Collection<Island> all() { return Collections.unmodifiableCollection(byOwner.values()); }

    /** Islands the given player is a member (not owner) of. */
    public List<Island> memberOf(UUID player) {
        return byOwner.values().stream().filter(i -> i.isMember(player)).toList();
    }

    public void add(Island is) {
        index(is);
        save(is);
    }

    public void save(Island is) {
        try {
            dir.mkdirs();
            is.toYaml().save(new File(dir, is.owner() + ".yml"));
        } catch (IOException e) {
            log.log(Level.SEVERE, "Could not save island of " + is.owner(), e);
        }
    }

    public void remove(Island is) {
        byOwner.remove(is.owner());
        byWorld.remove(is.worldKey());
        new File(dir, is.owner() + ".yml").delete();
    }

    public void saveAll() {
        byOwner.values().forEach(this::save);
    }
}
