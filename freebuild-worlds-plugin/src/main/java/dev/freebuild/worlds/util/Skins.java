package dev.freebuild.worlds.util;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Player skins for heads, without hammering Mojang:
 * <ul>
 *   <li>skins we already know (saved in skins.yml for a week) and the server's own profile cache first;</li>
 *   <li>otherwise one web lookup per second, one at a time;</li>
 *   <li>Paper answers a rate-limited lookup with a profile without skin (it doesn't fail), so after
 *       a few of those in a row all lookups pause for two minutes.</li>
 * </ul>
 */
public final class Skins {

    private static final long FAIL_RETRY_MS = 30 * 60_000L;
    private static final long PAUSE_MS = 120_000L;
    private static final long KEEP_MS = 7L * 24 * 3600 * 1000;
    private static final int FAILS_BEFORE_PAUSE = 3;

    private record Known(String name, String value, String signature, long fetched) {}

    private static Plugin plugin;
    private static File file;
    private static final Map<UUID, Known> KNOWN = new ConcurrentHashMap<>();
    private static final Map<UUID, PlayerProfile> CACHE = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> FAILED = new ConcurrentHashMap<>();
    private static final Map<UUID, List<Consumer<PlayerProfile>>> WAITING = new ConcurrentHashMap<>();
    private static final Deque<PlayerProfile> QUEUE = new ArrayDeque<>();
    private static volatile long pausedUntil;
    private static volatile boolean busy;
    private static volatile boolean dirty;
    private static int failsInARow;

    private Skins() {}

    public static void init(Plugin p) {
        plugin = p;
        file = new File(p.getDataFolder(), "skins.yml");
        load();
        // 20 ticks = at most one lookup per second
        Bukkit.getScheduler().runTaskTimer(p, Skins::pump, 20L, 20L);
        Bukkit.getScheduler().runTaskTimerAsynchronously(p, () -> { if (dirty) save(); }, 6000L, 6000L);
    }

    /** A profile with textures right now if we have one, else a bare one (Steve/Alex). */
    public static PlayerProfile now(UUID uuid, String name) {
        PlayerProfile cached = CACHE.get(uuid);
        if (cached != null) return cached;
        Known k = KNOWN.get(uuid);
        if (k != null) {
            PlayerProfile p = Bukkit.createProfile(uuid, name != null ? name : k.name());
            p.setProperty(new ProfileProperty("textures", k.value(), k.signature()));
            CACHE.put(uuid, p);
            return p;
        }
        PlayerProfile p = Bukkit.createProfile(uuid, name);
        try {
            if (p.completeFromCache(false, true) && p.hasTextures()) {
                remember(uuid, p);
                return p;
            }
        } catch (RuntimeException ignored) {
        }
        return Bukkit.createProfile(uuid, name);
    }

    /** Calls {@code done} on the main thread once a textured profile is available (never, if it fails). */
    public static void fetch(UUID uuid, String name, Consumer<PlayerProfile> done) {
        PlayerProfile have = now(uuid, name);
        if (have.hasTextures()) {
            done.accept(have);
            return;
        }
        Long failed = FAILED.get(uuid);
        if (failed != null && System.currentTimeMillis() - failed < FAIL_RETRY_MS) return;
        boolean first = !WAITING.containsKey(uuid);
        WAITING.computeIfAbsent(uuid, k -> new ArrayList<>()).add(done);
        if (first) {
            synchronized (QUEUE) {
                QUEUE.add(Bukkit.createProfile(uuid, name));
            }
        }
    }

    private static void remember(UUID uuid, PlayerProfile p) {
        CACHE.put(uuid, p);
        for (ProfileProperty prop : p.getProperties()) {
            if (prop.getName().equals("textures")) {
                KNOWN.put(uuid, new Known(p.getName(), prop.getValue(), prop.getSignature(), System.currentTimeMillis()));
                dirty = true;
            }
        }
    }

    private static void pump() {
        if (busy || System.currentTimeMillis() < pausedUntil) return;
        PlayerProfile next;
        synchronized (QUEUE) {
            next = QUEUE.poll();
        }
        if (next == null) return;
        busy = true;
        UUID id = next.getId();
        next.update().whenComplete((p, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            busy = false;
            List<Consumer<PlayerProfile>> waiting = WAITING.remove(id);
            if (err != null || p == null || !p.hasTextures()) {
                // probably rate-limited: keep this one for later and slow down
                if (++failsInARow >= FAILS_BEFORE_PAUSE) {
                    pausedUntil = System.currentTimeMillis() + PAUSE_MS;
                    failsInARow = 0;
                    if (waiting != null) WAITING.put(id, waiting);
                    synchronized (QUEUE) {
                        QUEUE.addFirst(next);
                    }
                } else {
                    FAILED.put(id, System.currentTimeMillis());
                }
                return;
            }
            failsInARow = 0;
            remember(id, p);
            if (waiting != null) waiting.forEach(c -> c.accept(p));
        }));
    }

    private static void load() {
        if (!file.isFile()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        long now = System.currentTimeMillis();
        for (String k : y.getKeys(false)) {
            ConfigurationSection s = y.getConfigurationSection(k);
            if (s == null) continue;
            try {
                long fetched = s.getLong("fetched");
                if (now - fetched > KEEP_MS) continue;
                KNOWN.put(UUID.fromString(k), new Known(s.getString("name"), s.getString("value"), s.getString("signature"), fetched));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    public static synchronized void save() {
        if (file == null) return;
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, Known> e : KNOWN.entrySet()) {
            String k = e.getKey().toString();
            y.set(k + ".name", e.getValue().name());
            y.set(k + ".value", e.getValue().value());
            y.set(k + ".signature", e.getValue().signature());
            y.set(k + ".fetched", e.getValue().fetched());
        }
        try {
            y.save(file);
            dirty = false;
        } catch (IOException ignored) {
        }
    }
}
