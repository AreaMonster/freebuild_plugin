package dev.freebuild.worlds.island;

import dev.freebuild.worlds.FreebuildWorlds;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.UUID;

/**
 * Settings (flags, time, weather) for the spawn and the museum. They are stored like a player world
 * (an {@link Island} record with a fixed fake owner) so the same menus and checks work for them, but
 * they live in special/*.yml and are never listed, visited or unloaded like player worlds.
 */
public final class SpecialWorlds {

    public static final UUID SPAWN_ID = new UUID(0L, 1L);
    public static final UUID MUSEUM_ID = new UUID(0L, 2L);

    private final FreebuildWorlds plugin;
    private final File dir;
    private Island spawn;
    private Island museum;

    public SpecialWorlds(FreebuildWorlds plugin) {
        this.plugin = plugin;
        this.dir = new File(plugin.getDataFolder(), "special");
        spawn = load("spawn", SPAWN_ID, "Spawn");
        museum = load("museum", MUSEUM_ID, "Museum");
    }

    private Island load(String file, UUID id, String name) {
        File f = new File(dir, file + ".yml");
        Island is;
        if (f.isFile()) {
            is = Island.fromYaml(YamlConfiguration.loadConfiguration(f));
        } else {
            is = new Island(id, name, IslandType.FLAT);
            is.time(plugin.getConfig().getLong("spawn.time", 6000));
            is.weather(Island.Weather.CLEAR);
        }
        is.name(name);
        is.ownerName(name);
        return is;
    }

    public Island spawn() { return spawn; }
    public Island museum() { return museum; }

    /** The settings record for spawn or museum, or null for any other world. */
    public Island of(World w) {
        if (w == null) return null;
        if (w.equals(plugin.worlds().spawnWorld())) return spawn;
        if (plugin.worlds().isMuseum(w)) return museum;
        return null;
    }

    public boolean isSpecial(Island is) {
        return is != null && (is.owner().equals(SPAWN_ID) || is.owner().equals(MUSEUM_ID));
    }

    /** The loaded world these settings belong to, or null. */
    public World world(Island is) {
        if (is == spawn) return plugin.worlds().spawnWorld();
        if (is == museum) return org.bukkit.Bukkit.getWorld(dev.freebuild.worlds.world.WorldManager.key(plugin.worlds().museumDimension()));
        return null;
    }

    /** Permission needed to change these settings. */
    public String permission(Island is) {
        return is == museum ? "freebuild.admin.museum" : "freebuild.admin.spawn";
    }

    public void save(Island is) {
        try {
            dir.mkdirs();
            is.toYaml().save(new File(dir, (is == museum ? "museum" : "spawn") + ".yml"));
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save " + is.name() + " settings: " + e.getMessage());
        }
    }
}
