package dev.freebuild.worlds.island;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Keeps all islands in memory; one YAML file per island: islands/&lt;owner&gt;.yml for first worlds and
 * islands/extra/&lt;owner&gt;_2.yml for further ones. They are in their own folder so that a plugin
 * version that only knows one world per player skips them instead of mixing them up.
 */
public final class IslandStore {

    private static final Pattern NUMBERED = Pattern.compile("(.+):([1-9][0-9]?)");

    private final File dir;
    private final File extraDir;
    private final Logger log;
    private final Map<UUID, NavigableMap<Integer, Island>> byOwner = new ConcurrentHashMap<>();
    private final Map<String, Island> byWorld = new ConcurrentHashMap<>();

    public IslandStore(File dataFolder, Logger log) {
        this.dir = new File(dataFolder, "islands");
        this.extraDir = new File(dir, "extra");
        this.log = log;
    }

    public void loadAll() {
        byOwner.clear();
        byWorld.clear();
        dir.mkdirs();
        loadFrom(dir);
        loadFrom(extraDir);
        log.info("Loaded " + byWorld.size() + " player worlds.");
    }

    private void loadFrom(File folder) {
        File[] files = folder.listFiles((d, n) -> n.endsWith(".yml"));
        if (files == null) return;
        for (File f : files) {
            try {
                Island is = Island.fromYaml(YamlConfiguration.loadConfiguration(f));
                if (!file(is).getParentFile().equals(folder)) {
                    log.warning("Skipping island file " + f.getPath() + ": it says it is world number " + is.number());
                    continue;
                }
                index(is);
            } catch (Exception e) {
                log.log(Level.WARNING, "Could not load island file " + f.getName(), e);
            }
        }
    }

    private File file(Island is) {
        return new File(is.number() == 1 ? dir : extraDir, is.id() + ".yml");
    }

    private void index(Island is) {
        byOwner.computeIfAbsent(is.owner(), u -> new ConcurrentSkipListMap<>()).put(is.number(), is);
        byWorld.put(is.worldKey(), is);
    }

    /** The player's first world, or null if they have none. */
    public Island get(UUID owner) {
        List<Island> all = owned(owner);
        return all.isEmpty() ? null : all.getFirst();
    }

    /** The player's world with exactly this number, or null. */
    public Island get(UUID owner, int number) {
        NavigableMap<Integer, Island> m = byOwner.get(owner);
        return m == null ? null : m.get(number);
    }

    /** All worlds a player owns, first one first. */
    public List<Island> owned(UUID owner) {
        NavigableMap<Integer, Island> m = byOwner.get(owner);
        return m == null ? List.of() : List.copyOf(m.values());
    }

    /** The lowest number the player has no world for. */
    public int nextNumber(UUID owner) {
        int n = 1;
        while (get(owner, n) != null) n++;
        return n;
    }

    /** True while this exact record is in use (not deleted, not replaced by a restore). */
    public boolean isCurrent(Island is) {
        return is != null && byWorld.get(is.worldKey()) == is;
    }

    // ------------------------------------------------------------------ names

    /** A player name with an optional world number, as typed in commands: "Steve" or "Steve:2". */
    public record Ref(String player, int number, boolean explicit) {
        public static Ref parse(String text) {
            Matcher m = NUMBERED.matcher(text);
            return m.matches() ? new Ref(m.group(1), Integer.parseInt(m.group(2)), true) : new Ref(text, 1, false);
        }
    }

    /** Finds a world by "Steve" or "Steve:2". Without a number only the player's world 1 counts. */
    public Island byLabel(String text) {
        Ref ref = Ref.parse(text);
        for (Island is : all()) {
            if (is.number() == ref.number() && is.ownerName().equalsIgnoreCase(ref.player())) return is;
        }
        OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(ref.player());
        return op == null ? null : get(op.getUniqueId(), ref.number());
    }

    /** The island a world belongs to: its main world or its Nether. */
    public Island byWorld(World w) {
        if (w == null || !"freebuild".equals(w.getKey().getNamespace())) return null;
        return byWorld.get(stripNether(w.getKey().getKey()));
    }

    static String stripNether(String path) {
        return path.endsWith("_nether") ? path.substring(0, path.length() - "_nether".length()) : path;
    }

    /** Accepts a key path (island_...), a full key (freebuild:island_...) or a world name (freebuild_island_...). */
    public Island byWorldName(String name) {
        if (name == null) return null;
        if (name.startsWith("freebuild:")) name = name.substring("freebuild:".length());
        else if (name.startsWith("freebuild_")) name = name.substring("freebuild_".length());
        return byWorld.get(stripNether(name));
    }

    public Collection<Island> all() { return Collections.unmodifiableCollection(byWorld.values()); }

    /** Islands the given player is a member (not owner) of. */
    public List<Island> memberOf(UUID player) {
        return byWorld.values().stream().filter(i -> i.isMember(player)).toList();
    }

    // ------------------------------------------------------------------ saving

    public void add(Island is) {
        index(is);
        save(is);
    }

    public void save(Island is) {
        try {
            File f = file(is);
            f.getParentFile().mkdirs();
            is.toYaml().save(f);
        } catch (IOException e) {
            log.log(Level.SEVERE, "Could not save island " + is.id(), e);
        }
    }

    public void remove(Island is) {
        NavigableMap<Integer, Island> m = byOwner.get(is.owner());
        if (m != null) m.remove(is.number());
        byWorld.remove(is.worldKey());
        file(is).delete();
    }

    public void saveAll() {
        byWorld.values().forEach(this::save);
    }
}
