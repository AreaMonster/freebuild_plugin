package dev.freebuild.worlds.island;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import org.bukkit.Material;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** One player-owned world. Pure data; persisted by {@link IslandStore}. */
public final class Island {

    /** Fixed time of day, or {@link #TIME_CYCLE} for a normal day/night cycle. */
    public static final long TIME_CYCLE = -1;

    public enum Weather { CLEAR, RAIN, CYCLE }

    private final UUID owner;
    /** 1 for a player's first world, 2 for their second... Never changes. */
    private final int number;
    private String ownerName;
    private String name;
    private IslandType type;
    private boolean privateIsland;
    private long created;
    private long lastActive;
    private int visits;
    private final Set<UUID> members = new LinkedHashSet<>();
    private final Set<UUID> banned = new LinkedHashSet<>();

    private double spawnX = 0.5, spawnY = 64, spawnZ = 0.5;
    private float spawnYaw, spawnPitch;

    private final Map<Flag, Boolean> flags = new EnumMap<>(Flag.class);
    private long time = 6000;
    private Weather weather = Weather.CLEAR;

    private String description;
    private String greeting;
    private Material icon;
    private boolean featured;
    private final Set<UUID> likes = new LinkedHashSet<>();
    private final java.util.LinkedList<Long> recentVisits = new java.util.LinkedList<>();

    private boolean generated;
    private String template;          // overworld template of a NORMAL world
    private String netherTemplate;    // chosen Nether template (null = not chosen yet)
    private boolean netherGenerated;
    private double netherX = 0.5, netherY = 64, netherZ = 0.5;
    private float netherYaw, netherPitch;
    private boolean migrated;
    private final List<String> migratedPlots = new ArrayList<>();

    /** When each like was given (likes from before this was tracked have no entry). */
    private final Map<UUID, Long> likeTimes = new java.util.HashMap<>();
    /** End of the current weekly spotlight; 0 = not in the spotlight. */
    private long spotlightUntil;
    /** Last time the owner or a member was online (for "active worlds"); 0 = unknown. */
    private long activeSeen;
    /** Named teleport points, in the order they were made. */
    private final Map<String, Warp> warps = new java.util.LinkedHashMap<>();

    /** A named teleport point inside the world or its Nether. */
    public record Warp(String name, boolean nether, double x, double y, double z, float yaw, float pitch, Material icon) {
        public Location location(World w) { return new Location(w, x, y, z, yaw, pitch); }
        public static Warp at(String name, Location l, boolean nether, Material icon) {
            return new Warp(name, nether, l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch(), icon);
        }
    }

    public Island(UUID owner, String ownerName, IslandType type) {
        this(owner, ownerName, type, 1);
    }

    public Island(UUID owner, String ownerName, IslandType type, int number) {
        this.owner = owner;
        this.number = Math.max(1, number);
        this.ownerName = ownerName;
        this.type = type;
        this.created = System.currentTimeMillis();
        this.lastActive = created;
    }

    public int number() { return number; }

    /** Unique per world: the owner's UUID, for further worlds followed by _2, _3... */
    public String id() {
        return owner.toString().toLowerCase() + (number > 1 ? "_" + number : "");
    }

    /** How staff commands and lists name this world: "Steve", for further worlds "Steve:2". */
    public String label() {
        return ownerName() + (number > 1 ? ":" + number : "");
    }

    /** Path part of the world key, e.g. island_0f6c... ; also used as the Bukkit world name. */
    public String worldKey() {
        return "island_" + id();
    }

    /** Key path of this island's Nether. */
    public String netherKey() {
        return worldKey() + "_nether";
    }

    public UUID owner() { return owner; }
    public String ownerName() { return ownerName == null ? owner.toString().substring(0, 8) : ownerName; }
    public void ownerName(String n) { this.ownerName = n; }
    public String name() { return name == null || name.isBlank() ? ownerName() + "'s World" + (number > 1 ? " " + number : "") : name; }
    public String rawName() { return name; }
    public void name(String n) { this.name = n; }
    public IslandType type() { return type; }
    public void type(IslandType t) { this.type = t; }
    public boolean isPrivate() { return privateIsland; }
    public void setPrivate(boolean p) { this.privateIsland = p; }
    public long created() { return created; }
    public void created(long c) { this.created = c; }
    public long lastActive() { return lastActive; }
    public void touch() { this.lastActive = System.currentTimeMillis(); }
    public int visits() { return visits; }
    public void addVisit() {
        visits++;
        long now = System.currentTimeMillis();
        recentVisits.add(now);
        // keep 30 days, at most 500 entries
        recentVisits.removeIf(t -> now - t > 30L * 24 * 3600 * 1000);
        while (recentVisits.size() > 500) recentVisits.removeFirst();
    }

    /** Visits within the last {@code ms} milliseconds (for "trending"). */
    public int visitsSince(long ms) {
        long from = System.currentTimeMillis() - ms;
        int n = 0;
        for (long t : recentVisits) if (t >= from) n++;
        return n;
    }

    /** Puts every flag back to its default. */
    public void resetFlags() { flags.clear(); }
    public Set<UUID> members() { return members; }
    public Set<UUID> banned() { return banned; }
    public boolean isOwner(UUID u) { return owner.equals(u); }
    public boolean isMember(UUID u) { return members.contains(u); }
    public boolean canBuild(UUID u) { return isOwner(u) || isMember(u); }
    public boolean isBanned(UUID u) { return banned.contains(u); }

    public boolean flag(Flag f) { return flags.getOrDefault(f, f.def); }
    public void flag(Flag f, boolean v) { flags.put(f, v); }

    public String description() { return description; }
    public void description(String d) { description = d == null || d.isBlank() ? null : d; }
    /** Shown as a subtitle when someone arrives; null = none. */
    public String greeting() { return greeting; }
    public void greeting(String g) { greeting = g == null || g.isBlank() ? null : g; }
    /** Item shown in the world browser instead of the owner's head; null = head. */
    public Material icon() { return icon; }
    public void icon(Material m) { icon = m; }
    public boolean featured() { return featured; }
    public void featured(boolean f) { featured = f; }
    public Set<UUID> likes() { return likes; }
    public void likedAt(UUID u, long t) { if (t <= 0) likeTimes.remove(u); else likeTimes.put(u, t); }
    /** Likes given within the last {@code ms} milliseconds. */
    public int likesSince(long ms) {
        long from = System.currentTimeMillis() - ms;
        int n = 0;
        for (var e : likeTimes.entrySet()) if (e.getValue() >= from && likes.contains(e.getKey())) n++;
        return n;
    }
    public long spotlightUntil() { return spotlightUntil; }
    public void spotlightUntil(long t) { spotlightUntil = t; }
    /** In this week's spotlight (picked automatically, see Spotlight). */
    public boolean spotlight() { return spotlightUntil > System.currentTimeMillis(); }
    /** Featured by the team or in the weekly spotlight. */
    public boolean highlighted() { return featured || spotlight(); }
    public long activeSeen() { return activeSeen; }
    public void activeSeen(long t) { activeSeen = Math.max(activeSeen, t); }
    public Map<String, Warp> warps() { return warps; }
    public Warp warp(String name) {
        for (Warp w : warps.values()) if (w.name().equalsIgnoreCase(name)) return w;
        return null;
    }
    public long time() { return time; }
    public void time(long t) { time = t; }
    public Weather weather() { return weather; }
    public void weather(Weather w) { weather = w; }
    public String template() { return template; }
    public void template(String t) { template = t; }
    public String netherTemplate() { return netherTemplate; }
    public void netherTemplate(String t) { netherTemplate = t; }
    public boolean netherGenerated() { return netherGenerated; }
    public void netherGenerated(boolean g) { netherGenerated = g; }

    public Location netherSpawn(World world) {
        return new Location(world, netherX, netherY, netherZ, netherYaw, netherPitch);
    }

    public void netherSpawn(Location l) {
        netherX = l.getX(); netherY = l.getY(); netherZ = l.getZ();
        netherYaw = l.getYaw(); netherPitch = l.getPitch();
    }

    /** True once the world was created and its spawn set up. */
    public boolean generated() { return generated; }
    public void generated(boolean g) { generated = g; }
    public boolean migrated() { return migrated; }
    public void migrated(boolean m) { migrated = m; }
    public List<String> migratedPlots() { return migratedPlots; }

    public Location spawn(World world) {
        return new Location(world, spawnX, spawnY, spawnZ, spawnYaw, spawnPitch);
    }

    public void spawn(Location l) {
        spawnX = l.getX(); spawnY = l.getY(); spawnZ = l.getZ();
        spawnYaw = l.getYaw(); spawnPitch = l.getPitch();
    }

    // ---------------------------------------------------------------- persistence

    public YamlConfiguration toYaml() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("owner", owner.toString());
        y.set("owner-name", ownerName);
        if (number > 1) y.set("number", number);
        y.set("name", name);
        y.set("type", type.name());
        y.set("private", privateIsland);
        y.set("created", created);
        y.set("last-active", lastActive);
        y.set("visits", visits);
        y.set("members", members.stream().map(UUID::toString).toList());
        y.set("banned", banned.stream().map(UUID::toString).toList());
        y.set("spawn.x", spawnX); y.set("spawn.y", spawnY); y.set("spawn.z", spawnZ);
        y.set("spawn.yaw", spawnYaw); y.set("spawn.pitch", spawnPitch);
        for (Flag f : Flag.values()) y.set("settings." + f.key, flag(f));
        y.set("description", description);
        y.set("greeting", greeting);
        y.set("icon", icon == null ? null : icon.name());
        y.set("featured", featured);
        y.set("likes", likes.stream().map(UUID::toString).toList());
        y.set("recent-visits", new ArrayList<>(recentVisits));
        y.set("settings.time", time);
        y.set("settings.weather", weather.name());
        y.set("generated", generated);
        y.set("template", template);
        y.set("nether.template", netherTemplate);
        y.set("nether.generated", netherGenerated);
        y.set("nether.spawn.x", netherX); y.set("nether.spawn.y", netherY); y.set("nether.spawn.z", netherZ);
        y.set("nether.spawn.yaw", netherYaw); y.set("nether.spawn.pitch", netherPitch);
        y.set("migration.migrated", migrated);
        y.set("migration.plots", migratedPlots);
        for (var e : likeTimes.entrySet()) y.set("like-times." + e.getKey(), e.getValue());
        y.set("spotlight-until", spotlightUntil);
        y.set("active-seen", activeSeen);
        for (Warp w : warps.values()) {
            String k = "warps." + w.name();
            y.set(k + ".nether", w.nether());
            y.set(k + ".x", w.x()); y.set(k + ".y", w.y()); y.set(k + ".z", w.z());
            y.set(k + ".yaw", (double) w.yaw()); y.set(k + ".pitch", (double) w.pitch());
            y.set(k + ".icon", w.icon() == null ? null : w.icon().name());
        }
        return y;
    }

    public static Island fromYaml(YamlConfiguration y) {
        UUID owner = UUID.fromString(y.getString("owner"));
        IslandType type = IslandType.parse(y.getString("type", "FLAT"));
        Island is = new Island(owner, y.getString("owner-name"), type == null ? IslandType.FLAT : type, y.getInt("number", 1));
        is.name = y.getString("name");
        is.privateIsland = y.getBoolean("private");
        is.created = y.getLong("created", System.currentTimeMillis());
        is.lastActive = y.getLong("last-active", is.created);
        is.visits = y.getInt("visits");
        for (String s : y.getStringList("members")) is.members.add(UUID.fromString(s));
        for (String s : y.getStringList("banned")) is.banned.add(UUID.fromString(s));
        ConfigurationSection sp = y.getConfigurationSection("spawn");
        if (sp != null) {
            is.spawnX = sp.getDouble("x", 0.5); is.spawnY = sp.getDouble("y", 64); is.spawnZ = sp.getDouble("z", 0.5);
            is.spawnYaw = (float) sp.getDouble("yaw"); is.spawnPitch = (float) sp.getDouble("pitch");
        }
        for (Flag f : Flag.values()) {
            if (y.isSet("settings." + f.key)) is.flags.put(f, y.getBoolean("settings." + f.key));
        }
        // files written before the flags were split up
        if (y.isSet("settings.mob-spawning")) {
            boolean mobs = y.getBoolean("settings.mob-spawning");
            is.flags.putIfAbsent(Flag.ANIMALS, mobs);
            is.flags.putIfAbsent(Flag.MONSTERS, mobs);
        }
        if (y.isSet("settings.visitor-interact") && y.getBoolean("settings.visitor-interact")) {
            is.flags.putIfAbsent(Flag.VISITOR_CONTAINERS, true);
        }
        is.description = y.getString("description");
        is.greeting = y.getString("greeting");
        String icon = y.getString("icon");
        is.icon = icon == null ? null : Material.matchMaterial(icon);
        is.featured = y.getBoolean("featured");
        for (String s : y.getStringList("likes")) is.likes.add(UUID.fromString(s));
        for (Long t : y.getLongList("recent-visits")) is.recentVisits.add(t);
        is.time = y.getLong("settings.time", 6000);
        try {
            is.weather = Weather.valueOf(y.getString("settings.weather", "CLEAR"));
        } catch (IllegalArgumentException e) {
            is.weather = Weather.CLEAR;
        }
        is.generated = y.getBoolean("generated");
        is.template = y.getString("template", is.type == IslandType.NORMAL ? "classic" : null);
        is.netherTemplate = y.getString("nether.template");
        is.netherGenerated = y.getBoolean("nether.generated");
        is.netherX = y.getDouble("nether.spawn.x", 0.5); is.netherY = y.getDouble("nether.spawn.y", 64);
        is.netherZ = y.getDouble("nether.spawn.z", 0.5);
        is.netherYaw = (float) y.getDouble("nether.spawn.yaw"); is.netherPitch = (float) y.getDouble("nether.spawn.pitch");
        is.migrated = y.getBoolean("migration.migrated");
        is.migratedPlots.addAll(y.getStringList("migration.plots"));
        ConfigurationSection lt = y.getConfigurationSection("like-times");
        if (lt != null) {
            for (String k : lt.getKeys(false)) {
                try { is.likeTimes.put(UUID.fromString(k), lt.getLong(k)); } catch (IllegalArgumentException ignored) { }
            }
        }
        is.spotlightUntil = y.getLong("spotlight-until");
        is.activeSeen = y.getLong("active-seen");
        ConfigurationSection ws = y.getConfigurationSection("warps");
        if (ws != null) {
            for (String k : ws.getKeys(false)) {
                ConfigurationSection w = ws.getConfigurationSection(k);
                if (w == null) continue;
                String wIcon = w.getString("icon");
                is.warps.put(k.toLowerCase(java.util.Locale.ROOT), new Warp(k, w.getBoolean("nether"), w.getDouble("x"), w.getDouble("y"), w.getDouble("z"),
                        (float) w.getDouble("yaw"), (float) w.getDouble("pitch"), wIcon == null ? null : Material.matchMaterial(wIcon)));
            }
        }
        return is;
    }
}
