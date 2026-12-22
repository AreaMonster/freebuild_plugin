package dev.freebuild.worlds.island;

import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The weekly spotlight: every few days the best recently liked/visited public worlds are put on the
 * spawn podium and at the top of the browser automatically, so staff don't have to pick them.
 * Worlds the team featured by hand stay featured and come first.
 * <p>
 * Score = likes in the last 14 days × like-weight + visits in the last 7 days, plus a little for all
 * likes ever. A world can't be picked again for cooldown-rounds rounds. State in spotlight.yml.
 */
public final class Spotlight {

    private static final long DAY = 24L * 3600 * 1000;

    private final FreebuildWorlds plugin;
    private final File file;
    private long nextRotation;
    private final Map<UUID, Long> lastPicked = new HashMap<>();

    public Spotlight(FreebuildWorlds plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "spotlight.yml");
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        nextRotation = y.getLong("next-rotation");
        ConfigurationSection h = y.getConfigurationSection("history");
        if (h != null) for (String k : h.getKeys(false)) {
            try { lastPicked.put(UUID.fromString(k), h.getLong(k)); } catch (IllegalArgumentException ignored) { }
        }
        // check every 10 minutes
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L * 30, 20L * 600);
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("spotlight");
        return c != null ? c : new YamlConfiguration();
    }

    public boolean enabled() { return cfg().getBoolean("enabled", true); }
    public long nextRotation() { return nextRotation; }

    private void tick() {
        if (!enabled()) return;
        if (System.currentTimeMillis() >= nextRotation) rotate(true);
    }

    /** Worlds that could be picked now, best first, with their score. */
    public List<Map.Entry<Island, Double>> candidates() {
        ConfigurationSection c = cfg();
        long now = System.currentTimeMillis();
        long cooldown = c.getInt("cooldown-rounds", 4) * intervalMs();
        double likeWeight = c.getDouble("like-weight", 5);
        List<Map.Entry<Island, Double>> out = new ArrayList<>();
        for (Island is : plugin.store().all()) {
            if (is.isPrivate() || is.featured()) continue;
            if (!plugin.islands().isActive(is)) continue;
            Long last = lastPicked.get(is.owner());
            if (last != null && now - last < cooldown) continue;
            double score = is.likesSince(14 * DAY) * likeWeight + is.visitsSince(7 * DAY) + is.likes().size() * 0.5;
            if (score < c.getDouble("min-score", 3)) continue;
            out.add(Map.entry(is, score + ThreadLocalRandom.current().nextDouble(0.1)));
        }
        out.sort(Map.Entry.<Island, Double>comparingByValue(Comparator.reverseOrder()));
        return out;
    }

    private long intervalMs() {
        return Math.max(1, cfg().getInt("interval-days", 7)) * DAY;
    }

    /** Picks new spotlight worlds now. Returns the picked worlds. */
    public List<Island> rotate(boolean announce) {
        long now = System.currentTimeMillis();
        nextRotation = now + intervalMs();
        for (Island is : plugin.store().all()) {
            if (is.spotlightUntil() != 0) {
                is.spotlightUntil(0);
                plugin.store().save(is);
            }
        }
        int slots = Math.max(0, cfg().getInt("slots", 3));
        List<Island> picked = new ArrayList<>();
        for (var e : candidates()) {
            if (picked.size() >= slots) break;
            Island is = e.getKey();
            if (picked.stream().anyMatch(i -> i.owner().equals(is.owner()))) continue; // one world per player
            is.spotlightUntil(nextRotation);
            lastPicked.put(is.owner(), now);
            plugin.store().save(is);
            picked.add(is);
        }
        // nothing good enough yet (e.g. a fresh server): try again tomorrow instead of in a week
        if (picked.isEmpty()) nextRotation = now + DAY;
        save();
        plugin.getLogger().info("Spotlight: " + (picked.isEmpty() ? "no world qualified this round, trying again in a day"
                : String.join(", ", picked.stream().map(Island::label).toList())));
        if (announce && !picked.isEmpty()) {
            String names = String.join(", ", picked.stream().map(Island::name).toList());
            for (Player p : Bukkit.getOnlinePlayers()) Msg.send(p, "spotlight-announce", "names", names);
            for (Island is : picked) {
                Player owner = Bukkit.getPlayer(is.owner());
                if (owner != null) Msg.send(owner, "spotlight-you", "days", String.valueOf(cfg().getInt("interval-days", 7)));
            }
        }
        for (Island is : picked) {
            Player owner = Bukkit.getPlayer(is.owner());
            if (owner != null) plugin.levels().check(owner);
        }
        return picked;
    }

    public List<Island> current() {
        return plugin.store().all().stream().filter(Island::spotlight).toList();
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("next-rotation", nextRotation);
        long cutoff = System.currentTimeMillis() - 120 * DAY;
        lastPicked.entrySet().removeIf(e -> e.getValue() < cutoff);
        for (var e : lastPicked.entrySet()) y.set("history." + e.getKey(), e.getValue());
        try {
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save spotlight.yml: " + e.getMessage());
        }
    }
}
