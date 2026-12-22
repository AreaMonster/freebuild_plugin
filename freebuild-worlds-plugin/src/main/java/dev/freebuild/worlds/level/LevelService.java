package dev.freebuild.worlds.level;

import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.island.Island;
import dev.freebuild.worlds.util.Msg;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Builder levels, tiers and achievements.
 * <p>
 * XP can't be farmed by placing and breaking one block. It comes from minutes spent building (by
 * hand, WorldEdit or Axiom), active minutes, a daily bonus that grows with your login streak,
 * exploring other players' worlds (capped per day), likes and visits other players give your world,
 * and one-time achievements.
 * <p>
 * Stored in levels.yml (format version 2; older files are ignored, which resets everyone). If the
 * LevelPlaceholders plugin is installed (network MySQL table) it is kept in step via /levelsync.
 */
public final class LevelService implements Listener {

    private static final int DATA_VERSION = 2;

    public static final class Data {
        int level = 1;
        long xp;
        long total;
        String lastDaily;
        int streak;
        int bestStreak;
        int buildMinutes;
        int likesGiven;
        boolean usedTools;
        boolean museum;
        String exploreDay;
        int exploredToday;
        final Set<String> worldsVisited = new HashSet<>();
        final Set<String> achievements = new HashSet<>();
        final Set<String> rewarded = new HashSet<>();
        boolean dirty;

        public int level() { return level; }
        public long xp() { return xp; }
        public long total() { return total; }
        public int streak() { return streak; }
        public int buildMinutes() { return buildMinutes; }
        public int worldsVisited() { return worldsVisited.size(); }
        public boolean has(Achievement a) { return achievements.contains(a.name()); }
    }

    private final FreebuildWorlds plugin;
    private final File file;
    private final Map<UUID, Data> data = new ConcurrentHashMap<>();
    private final Set<UUID> builtThisMinute = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Integer> placedThisMinute = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastActivity = new ConcurrentHashMap<>();

    public LevelService(FreebuildWorlds plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "levels.yml");
        load();
        Bukkit.getScheduler().runTaskTimer(plugin, this::everyMinute, 1200L, 1200L);
        Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::saveIfDirty, 6000L, 6000L);
    }

    private ConfigurationSection cfg() {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("levels");
        return s != null ? s : plugin.getConfig().createSection("levels");
    }

    public long xpFor(String key, long def) { return cfg().getLong("xp." + key, def); }

    public int config(String key, int def) { return cfg().getInt(key, def); }

    public boolean enabled() { return cfg().getBoolean("enabled", true); }

    // ================================================================== maths & display

    /** XP needed to go from {@code level} to {@code level + 1}: base + a·(L-1) + b·(L-1)². */
    public long needed(int level) {
        long n = level - 1L;
        return cfg().getLong("base-xp", 100) + n * cfg().getLong("xp-per-level", 40) + n * n * cfg().getLong("xp-per-level-squared", 2);
    }

    public Data get(UUID u) { return data.computeIfAbsent(u, k -> new Data()); }
    public int level(UUID u) { return get(u).level; }
    public long xp(UUID u) { return get(u).xp; }
    public Tier tier(UUID u) { return Tier.of(level(u)); }

    public double progress(UUID u) {
        Data d = get(u);
        return Math.min(1.0, d.xp / (double) needed(d.level));
    }

    public static String roman(int n) {
        int[] v = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        String[] s = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < v.length; i++) while (n >= v[i]) { sb.append(s[i]); n -= v[i]; }
        return sb.toString();
    }

    /** 10 squares, filled part in the tier colour. Legacy (§) for TAB/scoreboards, else MiniMessage. */
    public String bar(UUID u, boolean legacy) {
        int filled = (int) Math.round(progress(u) * 10);
        Tier t = tier(u);
        StringBuilder sb = new StringBuilder(legacy ? "§" + t.legacy : "<" + t.color + ">");
        for (int i = 0; i < 10; i++) {
            if (i == filled) sb.append(legacy ? "§8" : "<dark_gray>");
            sb.append('■');
        }
        return sb.toString();
    }

    /** "[XII]" in the tier colour (Mythic gets a star). */
    public String badge(UUID u, boolean legacy) {
        int lv = level(u);
        Tier t = Tier.of(lv);
        String star = t == Tier.MYTHIC ? "★" : "";
        return legacy
                ? "§8[§" + t.legacy + "§l" + star + roman(lv) + "§8]"
                : "<dark_gray>[<" + t.color + "><bold>" + star + roman(lv) + "</bold></" + t.color + ">]</dark_gray>";
    }

    /** Players sorted by level, then XP. */
    public List<Map.Entry<UUID, Data>> top(int n) {
        return data.entrySet().stream()
                .filter(e -> e.getValue().total > 0)
                .sorted(Comparator.<Map.Entry<UUID, Data>>comparingInt(e -> e.getValue().level).reversed()
                        .thenComparing(Comparator.<Map.Entry<UUID, Data>>comparingLong(e -> e.getValue().xp).reversed()))
                .limit(n).toList();
    }

    // ================================================================== earning

    public int give(Player p, long amount, String reason) {
        if (!enabled() || amount <= 0) return 0;
        Data d = get(p.getUniqueId());
        int before = d.level;
        add(d, amount);
        if (d.level > before) levelUp(p, before, d.level);
        if (cfg().getBoolean("show-xp-gains", true) && reason != null) {
            p.sendActionBar(Msg.parse("<green>+" + amount + " XP</green> <gray>" + Msg.esc(reason) + " <dark_gray>· " + bar(p.getUniqueId(), false)));
        }
        return d.level - before;
    }

    private void add(Data d, long amount) {
        d.xp += amount;
        d.total += amount;
        d.dirty = true;
        while (d.xp >= needed(d.level)) {
            d.xp -= needed(d.level);
            d.level++;
        }
    }

    private void levelUp(Player p, int from, int to) {
        Tier oldTier = Tier.of(from), newTier = Tier.of(to);
        p.showTitle(Title.title(Msg.parse("<green><bold>▲ LEVEL UP ▲"),
                Msg.parse("<gray>You are now level " + badge(p.getUniqueId(), false)),
                Title.Times.times(Duration.ofMillis(300), Duration.ofMillis(2500), Duration.ofMillis(700))));
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
        p.sendMessage(Msg.parse("<prefix><green>▲ Level up!</green> <gray>You are now level " + badge(p.getUniqueId(), false)
                + " <gray>(" + to + ")"));
        if (newTier != oldTier) {
            Bukkit.broadcast(Msg.parse("<prefix><" + newTier.color + ">★</" + newTier.color + "> <white>" + Msg.esc(p.getName())
                    + "</white> <gray>is now a <" + newTier.color + "><bold>" + newTier.label + "</bold></" + newTier.color + "><gray>!"));
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1f);
        } else {
            int every = cfg().getInt("announce-every", 10);
            if (every > 0 && to % every == 0) {
                Bukkit.broadcast(Msg.parse("<prefix><gold>★</gold> <white>" + Msg.esc(p.getName()) + "</white> <gray>reached level "
                        + badge(p.getUniqueId(), false) + "<gray>!"));
            }
        }
        sync(p.getUniqueId());
    }

    private boolean canBuildHere(Player p) {
        return plugin.store().byWorld(p.getWorld()) != null && plugin.islands().canBuild(p, p.getWorld());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!canBuildHere(e.getPlayer())) return;
        int n = placedThisMinute.merge(e.getPlayer().getUniqueId(), 1, Integer::sum);
        if (n >= cfg().getInt("blocks-for-build-minute", 8)) builtThisMinute.add(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (e.getMessage().startsWith("//") && canBuildHere(e.getPlayer())) tools(e.getPlayer());
    }

    /** Axiom edit in a world the player may build in. */
    public void axiomEdit(Player p) {
        if (canBuildHere(p)) tools(p);
    }

    private void tools(Player p) {
        builtThisMinute.add(p.getUniqueId());
        Data d = get(p.getUniqueId());
        if (!d.usedTools) {
            d.usedTools = true;
            d.dirty = true;
            check(p);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (e.getFrom().getYaw() != e.getTo().getYaw() || e.getFrom().getPitch() != e.getTo().getPitch()
                || e.getFrom().getBlockX() != e.getTo().getBlockX() || e.getFrom().getBlockZ() != e.getTo().getBlockZ()) {
            lastActivity.put(e.getPlayer().getUniqueId(), System.currentTimeMillis());
        }
    }

    private void everyMinute() {
        if (!enabled()) return;
        long now = System.currentTimeMillis();
        long afterMs = cfg().getLong("afk-after-seconds", 180) * 1000L;
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID u = p.getUniqueId();
            boolean built = builtThisMinute.contains(u);
            boolean active = now - lastActivity.getOrDefault(u, 0L) < afterMs;
            if (built) {
                Data d = get(u);
                d.buildMinutes++;
                d.dirty = true;
                give(p, xpFor("build-minute", 5), "building");
            } else if (active) {
                give(p, xpFor("active-minute", 1), null);
            }
            check(p);
        }
        builtThisMinute.clear();
        placedThisMinute.clear();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        lastActivity.put(p.getUniqueId(), System.currentTimeMillis());
        Data d = get(p.getUniqueId());
        LocalDate today = LocalDate.now();
        if (!today.toString().equals(d.lastDaily)) {
            d.streak = today.minusDays(1).toString().equals(d.lastDaily) ? d.streak + 1 : 1;
            d.bestStreak = Math.max(d.bestStreak, d.streak);
            d.lastDaily = today.toString();
            d.dirty = true;
            long bonus = dailyBonus(d.streak);
            int streak = d.streak;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!p.isOnline()) return;
                give(p, bonus, streak > 1 ? "daily bonus · " + streak + " day streak" : "daily bonus");
                check(p);
            }, 100L);
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) check(p); }, 200L);
        sync(p.getUniqueId());
    }

    /** Daily login XP: grows with the streak up to streak-max-days. */
    public long dailyBonus(int streak) {
        return xpFor("daily-login", 20) + xpFor("streak-bonus", 10) * (Math.min(Math.max(streak, 1), cfg().getInt("streak-max-days", 7)) - 1);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        lastActivity.remove(u);
        sync(u);
    }

    /** Someone liked a world: the liker counts it, the owner gets XP once per liker. */
    public void liked(Island is, Player liker) {
        Data l = get(liker.getUniqueId());
        if (l.rewarded.add("liked:" + is.owner())) {
            l.likesGiven++;
            l.dirty = true;
            check(liker);
        }
        Data d = get(is.owner());
        if (!d.rewarded.add("like:" + liker.getUniqueId())) return;
        d.dirty = true;
        reward(is.owner(), xpFor("like-received", 25), "your world got a like");
    }

    /** Someone visited a world: owner gets XP once per visitor per day, the visitor explores. */
    public void visited(Island is, Player visitor) {
        String today = LocalDate.now().toString();
        Data d = get(is.owner());
        if (d.rewarded.add("visit:" + visitor.getUniqueId() + ":" + today)) {
            d.dirty = true;
            reward(is.owner(), xpFor("visit-received", 5), visitor.getName() + " visited your world");
        }
        Data v = get(visitor.getUniqueId());
        v.worldsVisited.add(is.id());
        if (!today.equals(v.exploreDay)) {
            v.exploreDay = today;
            v.exploredToday = 0;
        }
        if (v.rewarded.add("explore:" + is.id() + ":" + today) && v.exploredToday < cfg().getInt("explore-per-day", 15)) {
            v.exploredToday++;
            give(visitor, xpFor("explore", 3), "exploring " + is.ownerName() + "'s world");
        }
        v.dirty = true;
        check(visitor);
    }

    public void museumVisited(Player p) {
        Data d = get(p.getUniqueId());
        if (!d.museum) {
            d.museum = true;
            d.dirty = true;
            check(p);
        }
    }

    private void reward(UUID owner, long xp, String reason) {
        Player p = Bukkit.getPlayer(owner);
        if (p != null) {
            give(p, xp, reason);
            check(p);
        } else {
            add(get(owner), xp);
        }
    }

    // ================================================================== achievements

    /** Current progress of an achievement for a player (0..target). */
    public long progress(UUID u, Achievement a) {
        Data d = get(u);
        // with several worlds the best one counts
        java.util.List<Island> own = plugin.store().owned(u);
        long v = switch (a) {
            case HOME_SWEET_HOME -> own.isEmpty() ? 0 : 1;
            case MAKE_IT_YOURS -> own.stream().anyMatch(i -> i.rawName() != null || i.description() != null
                    || i.greeting() != null || i.icon() != null) ? 1 : 0;
            case TEAMWORK, COMMUNITY_PILLAR -> best(own, i -> i.members().size());
            case POWER_TOOLS -> d.usedTools ? 1 : 0;
            case HISTORY_BUFF -> d.museum ? 1 : 0;
            case EXPLORER, GLOBETROTTER -> d.worldsVisited.size();
            case APPRECIATOR -> d.likesGiven;
            case CROWD_FAVOURITE, SUPERSTAR -> best(own, i -> i.likes().size());
            case OPEN_HOUSE, LANDMARK -> best(own, Island::visits);
            case GETTING_STARTED, DEDICATED, MASTER_CRAFTSMAN -> d.buildMinutes;
            case REGULAR, DEVOTED -> d.bestStreak;
            case IN_THE_SPOTLIGHT -> own.stream().anyMatch(Island::highlighted) ? 1 : 0;
        };
        return Math.min(v, a.target);
    }

    private static long best(java.util.List<Island> worlds, java.util.function.ToIntFunction<Island> value) {
        return worlds.stream().mapToInt(value).max().orElse(0);
    }

    /** Unlocks every achievement the player has reached. */
    public void check(Player p) {
        if (!enabled()) return;
        Data d = get(p.getUniqueId());
        for (Achievement a : Achievement.values()) {
            if (d.has(a) || progress(p.getUniqueId(), a) < a.target) continue;
            d.achievements.add(a.name());
            d.dirty = true;
            p.sendMessage(Msg.parse("<prefix><gold>✦ Achievement unlocked:</gold> <white><bold>" + a.title
                    + "</bold></white> <gray>(" + a.description + ") <green>+" + a.xp + " XP"));
            p.showTitle(Title.title(Msg.parse("<gold>✦ " + a.title), Msg.parse("<gray>" + a.description + " <green>+" + a.xp + " XP"),
                    Title.Times.times(Duration.ofMillis(200), Duration.ofMillis(2200), Duration.ofMillis(600))));
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.6f, 1.3f);
            give(p, a.xp, null);
        }
    }

    // ================================================================== admin

    public void reset(UUID u) {
        data.remove(u);
        save();
        sync(u);
    }

    public int resetAll() {
        int n = data.size();
        data.clear();
        save();
        for (Player p : Bukkit.getOnlinePlayers()) sync(p.getUniqueId());
        return n;
    }

    public void setLevel(UUID u, int level) {
        Data d = get(u);
        d.level = Math.max(1, level);
        d.xp = 0;
        d.dirty = true;
    }

    // ================================================================== network sync

    public void sync(UUID u) {
        if (!cfg().getBoolean("sync-levelplaceholders", true)) return;
        if (Bukkit.getCommandMap().getCommand("levelsync") == null) return;
        Data d = get(u);
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "levelsync " + u + " " + d.level + " " + d.xp);
    }

    // ================================================================== persistence

    private void load() {
        if (!file.isFile()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        if (y.getInt("version") != DATA_VERSION) {
            plugin.getLogger().info("levels.yml is from the old level system; everyone starts at level 1.");
            return;
        }
        String today = LocalDate.now().toString();
        ConfigurationSection players = y.getConfigurationSection("players");
        if (players == null) return;
        for (String k : players.getKeys(false)) {
            try {
                UUID u = UUID.fromString(k);
                ConfigurationSection s = players.getConfigurationSection(k);
                Data d = new Data();
                d.level = Math.max(1, s.getInt("level", 1));
                d.xp = s.getLong("xp");
                d.total = s.getLong("total");
                d.lastDaily = s.getString("last-daily");
                d.streak = s.getInt("streak");
                d.bestStreak = s.getInt("best-streak");
                d.buildMinutes = s.getInt("build-minutes");
                d.likesGiven = s.getInt("likes-given");
                d.usedTools = s.getBoolean("used-tools");
                d.museum = s.getBoolean("museum");
                d.exploreDay = s.getString("explore-day");
                d.exploredToday = s.getInt("explored-today");
                d.worldsVisited.addAll(s.getStringList("worlds-visited"));
                d.achievements.addAll(s.getStringList("achievements"));
                for (String r : s.getStringList("rewarded")) {
                    // likes forever, daily things only for today
                    if (r.startsWith("like:") || r.startsWith("liked:") || r.endsWith(today)) d.rewarded.add(r);
                }
                data.put(u, d);
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void saveIfDirty() {
        if (data.values().stream().anyMatch(d -> d.dirty)) save();
    }

    public synchronized void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("version", DATA_VERSION);
        for (Map.Entry<UUID, Data> e : data.entrySet()) {
            Data d = e.getValue();
            if (d.total == 0 && d.achievements.isEmpty() && d.lastDaily == null && d.rewarded.isEmpty() && d.worldsVisited.isEmpty()) continue;
            String k = "players." + e.getKey();
            y.set(k + ".level", d.level);
            y.set(k + ".xp", d.xp);
            y.set(k + ".total", d.total);
            y.set(k + ".last-daily", d.lastDaily);
            y.set(k + ".streak", d.streak);
            y.set(k + ".best-streak", d.bestStreak);
            y.set(k + ".build-minutes", d.buildMinutes);
            y.set(k + ".likes-given", d.likesGiven);
            y.set(k + ".used-tools", d.usedTools);
            y.set(k + ".museum", d.museum);
            y.set(k + ".explore-day", d.exploreDay);
            y.set(k + ".explored-today", d.exploredToday);
            y.set(k + ".worlds-visited", new ArrayList<>(d.worldsVisited));
            y.set(k + ".achievements", new ArrayList<>(d.achievements));
            y.set(k + ".rewarded", new ArrayList<>(d.rewarded));
            d.dirty = false;
        }
        try {
            y.save(file);
        } catch (IOException ex) {
            plugin.getLogger().warning("Could not save levels.yml: " + ex.getMessage());
        }
    }

    /** Chat profile (for /level <other player> and the console). */
    public void showProfile(org.bukkit.command.CommandSender to, UUID u, String name) {
        Data d = get(u);
        Tier t = Tier.of(d.level);
        long unlocked = java.util.Arrays.stream(Achievement.values()).filter(d::has).count();
        String text = """

                 <aqua><bold>✦ LEVEL · <name> ✦</bold></aqua>
                   <gray>Level: BADGE <gray>(<level>) · TCOPEN<tier>TCCLOSE
                   <gray>Progress: <yellow><xp></yellow><dark_gray>/</dark_gray><gold><need> XP</gold> <dark_gray>[</dark_gray>BAR<dark_gray>]
                   <gray>Achievements: <white><ach></white><dark_gray>/</dark_gray><white><achmax></white> · Streak: <white><streak></white> day(s)
                   <gray>Total earned: <white><total> XP</white> · Built: <white><hours>h</white>
                """.replace("BADGE", badge(u, false)).replace("BAR", bar(u, false))
                .replace("TCOPEN", "<" + t.color + ">").replace("TCCLOSE", "</" + t.color + ">");
        to.sendMessage(Msg.parse(text, "name", name, "level", String.valueOf(d.level), "tier", t.label,
                "xp", String.valueOf(d.xp), "need", String.valueOf(needed(d.level)), "ach", String.valueOf(unlocked),
                "achmax", String.valueOf(Achievement.values().length), "streak", String.valueOf(d.streak),
                "total", String.valueOf(d.total), "hours", String.format(java.util.Locale.ROOT, "%.1f", d.buildMinutes / 60.0)));
    }
}
