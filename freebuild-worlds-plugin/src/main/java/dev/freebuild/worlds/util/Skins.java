package dev.freebuild.worlds.util;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Player skins for the heads at spawn, without hammering Mojang (heads in menus use a skin from here
 * if we have it, otherwise the viewer's game loads it, see Menu#head):
 * <ul>
 *   <li>skins we already know (saved in skins.yml for a week) and the server's own profile cache first;</li>
 *   <li>skins of everyone who joins are remembered, that costs nothing;</li>
 *   <li>otherwise one web lookup per second, one at a time. We ask Mojang ourselves instead of using
 *       Paper's PlayerProfile#update, which prints a stack trace for every refused lookup and hides
 *       the reason from us;</li>
 *   <li>when Mojang says "too many requests" all lookups pause, longer each time;</li>
 *   <li>Bedrock players have no Mojang profile, so they are never looked up.</li>
 * </ul>
 */
public final class Skins {

    private static final long FAIL_RETRY_MS = 30 * 60_000L;
    private static final long PAUSE_MS = 60_000L, MAX_PAUSE_MS = 15 * 60_000L;
    private static final long KEEP_MS = 7L * 24 * 3600 * 1000;
    private static final String LOOKUP = "https://sessionserver.mojang.com/session/minecraft/profile/%s?unsigned=false";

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
    private static long pause = PAUSE_MS;
    private static HttpClient http;

    private Skins() {}

    public static void init(Plugin p) {
        plugin = p;
        file = new File(p.getDataFolder(), "skins.yml");
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        load();
        // 20 ticks = at most one lookup per second
        Bukkit.getScheduler().runTaskTimer(p, Skins::pump, 20L, 20L);
        Bukkit.getScheduler().runTaskTimerAsynchronously(p, () -> { if (dirty) save(); }, 6000L, 6000L);
    }

    /** Floodgate gives Bedrock players ids that start with zeros; Mojang doesn't know them. */
    public static boolean isBedrock(UUID uuid) { return uuid.getMostSignificantBits() == 0; }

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

    /** Remembers the skin of a player who is online (Java players bring it along when they log in). */
    public static void learn(Player p) {
        PlayerProfile profile = p.getPlayerProfile();
        if (!profile.hasTextures()) return;
        remember(p.getUniqueId(), profile);
        FAILED.remove(p.getUniqueId());
        List<Consumer<PlayerProfile>> waiting = WAITING.remove(p.getUniqueId());
        if (waiting != null) waiting.forEach(c -> c.accept(profile));
    }

    /** Calls {@code done} on the main thread once a textured profile is available (never, if it fails). */
    public static void fetch(UUID uuid, String name, Consumer<PlayerProfile> done) {
        PlayerProfile have = now(uuid, name);
        if (have.hasTextures()) {
            done.accept(have);
            return;
        }
        if (isBedrock(uuid)) return;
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
            do next = QUEUE.poll(); while (next != null && !WAITING.containsKey(next.getId())); // learned meanwhile
        }
        if (next == null) return;
        busy = true;
        PlayerProfile wanted = next;
        HttpRequest request = HttpRequest.newBuilder(URI.create(String.format(LOOKUP, wanted.getId().toString().replace("-", ""))))
                .timeout(Duration.ofSeconds(15)).build();
        http.sendAsync(request, HttpResponse.BodyHandlers.ofString()).whenComplete((answer, err) -> {
            if (!plugin.isEnabled()) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
                busy = false;
                answered(wanted, err == null ? answer.statusCode() : -1, err == null ? answer.body() : null);
            });
        });
    }

    private static void answered(PlayerProfile wanted, int status, String body) {
        UUID id = wanted.getId();
        if (status == 429 || status == -1 || status >= 500) {
            // too many requests or Mojang is down: ask for the same one again after a break
            synchronized (QUEUE) {
                QUEUE.addFirst(wanted);
            }
            pausedUntil = System.currentTimeMillis() + pause;
            if (pause == PAUSE_MS) {
                plugin.getLogger().info("Mojang is limiting skin lookups right now, player heads load later.");
            }
            pause = Math.min(MAX_PAUSE_MS, pause * 2);
            return;
        }
        pause = PAUSE_MS;
        List<Consumer<PlayerProfile>> waiting = WAITING.remove(id);
        ProfileProperty textures = status == 200 ? textures(body) : null;
        if (textures == null) { // no such account
            FAILED.put(id, System.currentTimeMillis());
            return;
        }
        PlayerProfile p = Bukkit.createProfile(id, wanted.getName());
        p.setProperty(textures);
        remember(id, p);
        if (waiting != null) waiting.forEach(c -> c.accept(p));
    }

    private static ProfileProperty textures(String body) {
        try {
            for (JsonElement e : JsonParser.parseString(body).getAsJsonObject().getAsJsonArray("properties")) {
                JsonObject o = e.getAsJsonObject();
                if (!o.get("name").getAsString().equals("textures")) continue;
                return new ProfileProperty("textures", o.get("value").getAsString(), o.has("signature") ? o.get("signature").getAsString() : null);
            }
        } catch (RuntimeException ignored) {
            // not the answer we expected: treat it like an unknown account
        }
        return null;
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
