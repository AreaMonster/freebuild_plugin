package dev.freebuild.worlds.guard;

import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.island.Island;
import dev.freebuild.worlds.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Vehicle;
import org.bukkit.entity.minecart.ExplosiveMinecart;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.bukkit.event.world.WorldUnloadEvent;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Keeps one player (or one world) from lagging the whole server.
 * <ul>
 *   <li>Hard caps: live primed TNT, explosions per second, falling blocks, entities per chunk/world.</li>
 *   <li>Overheat: chunks with too many redstone / piston / liquid updates per second are paused.</li>
 *   <li>Emergency brake: when the server stays slow, the world causing it is cleaned up and frozen.</li>
 * </ul>
 * All worlds share one main thread, so this applies to every world, not only player worlds.
 */
public final class LagGuard implements Listener {

    private enum Kind { REDSTONE, PISTON, LIQUID }

    /** Per-world live counters. */
    private static final class Stats {
        int tnt, falling, mobs;
        int explosionsThisSecond, explosionsLastSecond;
        int redstoneThisSecond, redstoneLastSecond;
        int pistonsThisSecond, pistonsLastSecond;
        int flowsThisSecond, flowsLastSecond;
        int blockedThisSecond, blockedLastSecond;
        long frozenUntil;
    }

    private final FreebuildWorlds plugin;
    private final Map<UUID, Stats> stats = new HashMap<>();
    /** per chunk & kind: updates this second */
    private final Map<Long, int[]> chunkCounters = new HashMap<>();
    /** per chunk & kind: paused until (ms) */
    private final Map<Long, long[]> overheated = new HashMap<>();
    private final Set<EntityType> blocked = EnumSet.noneOf(EntityType.class);

    private int slowSeconds;
    private long brakeCooldownUntil;
    private double lastMspt;

    public LagGuard(FreebuildWorlds plugin) {
        this.plugin = plugin;
        reload();
        Bukkit.getScheduler().runTaskTimer(plugin, this::everySecond, 20L, 20L);
        Bukkit.getScheduler().runTaskTimer(plugin, this::recount, 40L, 100L);
    }

    public void reload() {
        blocked.clear();
        for (String s : cfg().getStringList("blocked-entities")) {
            try {
                blocked.add(EntityType.valueOf(s.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("lag-guard.blocked-entities: unknown entity " + s);
            }
        }
    }

    private ConfigurationSection cfg() {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("lag-guard");
        return s != null ? s : plugin.getConfig().createSection("lag-guard");
    }

    private boolean enabled() { return cfg().getBoolean("enabled", true); }

    private int limit(String key, int def) { return cfg().getInt(key, def); }

    private Stats stats(World w) { return stats.computeIfAbsent(w.getUID(), k -> new Stats()); }

    public boolean frozen(World w) {
        Stats s = stats.get(w.getUID());
        return s != null && s.frozenUntil > System.currentTimeMillis();
    }

    // ================================================================== bookkeeping

    private void everySecond() {
        for (Stats s : stats.values()) {
            s.explosionsLastSecond = s.explosionsThisSecond; s.explosionsThisSecond = 0;
            s.redstoneLastSecond = s.redstoneThisSecond; s.redstoneThisSecond = 0;
            s.pistonsLastSecond = s.pistonsThisSecond; s.pistonsThisSecond = 0;
            s.flowsLastSecond = s.flowsThisSecond; s.flowsThisSecond = 0;
            s.blockedLastSecond = s.blockedThisSecond; s.blockedThisSecond = 0;
        }
        chunkCounters.clear();
        long now = System.currentTimeMillis();
        overheated.values().removeIf(arr -> arr[0] < now && arr[1] < now && arr[2] < now);
        if (enabled()) emergencyCheck();
    }

    /** Corrects the incremental counters (entities can vanish without events, e.g. chunk unloads). */
    private void recount() {
        for (World w : Bukkit.getWorlds()) {
            Stats s = stats(w);
            int tnt = 0, falling = 0, mobs = 0;
            for (Entity e : w.getEntities()) {
                if (e instanceof TNTPrimed) tnt++;
                else if (e instanceof FallingBlock) falling++;
                else if (isMob(e)) mobs++;
            }
            s.tnt = tnt;
            s.falling = falling;
            s.mobs = mobs;
        }
    }

    @EventHandler
    public void onWorldUnload(WorldUnloadEvent e) {
        stats.remove(e.getWorld().getUID());
    }

    private static boolean isMob(Entity e) {
        return e instanceof LivingEntity && !(e instanceof Player) && !(e instanceof ArmorStand);
    }

    private static long chunkKey(World w, int cx, int cz) {
        return (w.getUID().getLeastSignificantBits() * 31) ^ (((long) cx << 32) | (cz & 0xffffffffL));
    }

    // ================================================================== entity caps

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCreatureSpawn(CreatureSpawnEvent e) {
        if (!enabled()) return;
        if (blocked.contains(e.getEntityType())) {
            CreatureSpawnEvent.SpawnReason r = e.getSpawnReason();
            if (r != CreatureSpawnEvent.SpawnReason.COMMAND && r != CreatureSpawnEvent.SpawnReason.CUSTOM) {
                e.setCancelled(true);
                notifyNear(e.getLocation().getWorld(), e.getLocation().getBlock(),
                        "<red>⚠ " + e.getEntityType().name().toLowerCase(Locale.ROOT).replace('_', ' ') + "s are disabled on this server.");
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSpawn(EntitySpawnEvent e) {
        if (!enabled()) return;
        Entity ent = e.getEntity();
        World w = ent.getWorld();
        Stats s = stats(w);
        if (frozen(w) && !(ent instanceof Player)) {
            if (ent instanceof TNTPrimed || ent instanceof FallingBlock || ent instanceof Item
                    || ent instanceof ExperienceOrb || isMob(ent) || ent instanceof Projectile) {
                e.setCancelled(true);
                return;
            }
        }
        if (ent instanceof TNTPrimed) {
            if (s.tnt >= limit("max-primed-tnt-per-world", 48)) { e.setCancelled(true); s.blockedThisSecond++; return; }
            s.tnt++;
            return;
        }
        if (ent instanceof FallingBlock) {
            if (s.falling >= limit("max-falling-blocks-per-world", 150)) { e.setCancelled(true); s.blockedThisSecond++; return; }
            s.falling++;
            return;
        }
        if (isMob(ent) && s.mobs >= limit("max-mobs-per-world", 300) && !(ent instanceof Tameable t && t.isTamed())) {
            e.setCancelled(true);
            s.blockedThisSecond++;
            return;
        }
        String capKey;
        if (isMob(ent)) capKey = "max-mobs-per-chunk";
        else if (ent instanceof Item || ent instanceof ExperienceOrb) capKey = "max-items-per-chunk";
        else if (ent instanceof Projectile) capKey = "max-projectiles-per-chunk";
        else if (ent instanceof ArmorStand) capKey = "max-armor-stands-per-chunk";
        else if (ent instanceof Vehicle) capKey = "max-vehicles-per-chunk";
        else return;
        int cap = limit(capKey, 64);
        if (cap < 0) return;
        Chunk c = e.getLocation().getChunk();
        int n = 0;
        for (Entity other : c.getEntities()) {
            if (sameCategory(capKey, other) && ++n >= cap) {
                e.setCancelled(true);
                s.blockedThisSecond++;
                if (ent instanceof Item || ent instanceof ExperienceOrb) return; // silent for drops
                notifyNear(w, e.getLocation().getBlock(), "<red>⚠ This chunk has too many " + capKey.substring(4, capKey.indexOf("-per")) + ".");
                return;
            }
        }
        if (isMob(ent)) s.mobs++;
    }

    private static boolean sameCategory(String capKey, Entity e) {
        return switch (capKey) {
            case "max-mobs-per-chunk" -> isMob(e);
            case "max-items-per-chunk" -> e instanceof Item || e instanceof ExperienceOrb;
            case "max-projectiles-per-chunk" -> e instanceof Projectile;
            case "max-armor-stands-per-chunk" -> e instanceof ArmorStand;
            case "max-vehicles-per-chunk" -> e instanceof Vehicle && !(e instanceof LivingEntity);
            default -> false;
        };
    }

    @EventHandler
    public void onRemove(EntityRemoveFromWorldEvent e) {
        Stats s = stats.get(e.getEntity().getWorld().getUID());
        if (s == null) return;
        Entity ent = e.getEntity();
        if (ent instanceof TNTPrimed) s.tnt = Math.max(0, s.tnt - 1);
        else if (ent instanceof FallingBlock) s.falling = Math.max(0, s.falling - 1);
        else if (isMob(ent)) s.mobs = Math.max(0, s.mobs - 1);
    }

    /** A sand/gravel block starting to fall while the world already has too many falling blocks stays put. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onStartFalling(EntityChangeBlockEvent e) {
        if (!enabled() || !(e.getEntity() instanceof FallingBlock) || !e.getTo().isAir()) return;
        World w = e.getBlock().getWorld();
        Stats s = stats(w);
        if (frozen(w) || s.falling >= limit("max-falling-blocks-per-world", 150)) {
            e.setCancelled(true);
            s.blockedThisSecond++;
        }
    }

    // ================================================================== explosions

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPrime(ExplosionPrimeEvent e) {
        if (!enabled()) return;
        World w = e.getEntity().getWorld();
        if (frozen(w) || stats(w).explosionsThisSecond >= limit("max-explosions-per-second-per-world", 40)) {
            e.setCancelled(true);
            e.getEntity().remove();
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        if (!enabled()) return;
        explosion(e.getEntity().getWorld(), e.blockList());
        if (frozen(e.getEntity().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        if (!enabled()) return;
        explosion(e.getBlock().getWorld(), e.blockList());
        if (frozen(e.getBlock().getWorld())) e.setCancelled(true);
    }

    private void explosion(World w, List<Block> blocks) {
        Stats s = stats(w);
        s.explosionsThisSecond++;
        int maxBlocks = limit("max-blocks-per-explosion", 300);
        if (blocks.size() > maxBlocks) blocks.subList(maxBlocks, blocks.size()).clear();
    }

    // ================================================================== redstone, pistons, liquids

    /** Counts an update; returns true if this chunk is (now) overheated for that kind. */
    private boolean overheat(Block b, Kind kind, String limitKey, int def) {
        World w = b.getWorld();
        long key = chunkKey(w, b.getX() >> 4, b.getZ() >> 4);
        long now = System.currentTimeMillis();
        long[] until = overheated.get(key);
        if (until != null && until[kind.ordinal()] > now) return true;
        int[] counts = chunkCounters.computeIfAbsent(key, k -> new int[3]);
        if (++counts[kind.ordinal()] > limit(limitKey, def)) {
            if (until == null) overheated.put(key, until = new long[3]);
            until[kind.ordinal()] = now + cfg().getLong("overheat-seconds", 20) * 1000L;
            String what = switch (kind) { case REDSTONE -> "Redstone"; case PISTON -> "Pistons"; case LIQUID -> "Water/lava flow"; };
            notifyWorld(w, "<gold>⚠ " + what + " in chunk " + (b.getX() >> 4) + ", " + (b.getZ() >> 4)
                    + " is too fast and was paused for " + cfg().getLong("overheat-seconds", 20) + "s.");
            plugin.getLogger().info("[LagGuard] " + what + " overheated in " + label(w) + " chunk " + (b.getX() >> 4) + "," + (b.getZ() >> 4));
            return true;
        }
        return false;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRedstone(BlockRedstoneEvent e) {
        if (!enabled() || e.getNewCurrent() == e.getOldCurrent()) return;
        World w = e.getBlock().getWorld();
        stats(w).redstoneThisSecond++;
        if (frozen(w) || overheat(e.getBlock(), Kind.REDSTONE, "redstone-updates-per-chunk-per-second", 2500)) e.setNewCurrent(0);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) { piston(e.getBlock(), e); }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) { piston(e.getBlock(), e); }

    private void piston(Block b, org.bukkit.event.Cancellable e) {
        if (!enabled()) return;
        World w = b.getWorld();
        stats(w).pistonsThisSecond++;
        if (frozen(w) || overheat(b, Kind.PISTON, "piston-moves-per-chunk-per-second", 200)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        if (!enabled() || !e.getBlock().isLiquid()) return;
        World w = e.getBlock().getWorld();
        stats(w).flowsThisSecond++;
        if (frozen(w) || overheat(e.getBlock(), Kind.LIQUID, "liquid-flows-per-chunk-per-second", 1500)) e.setCancelled(true);
    }

    // ================================================================== emergency brake

    private double mspt() {
        long[] times = Bukkit.getTickTimes();
        int n = Math.min(20, times.length);
        if (n == 0) return 0;
        long sum = 0;
        for (int i = 0; i < n; i++) sum += times[i];
        return sum / (double) n / 1_000_000.0;
    }

    public double lastMspt() { return lastMspt; }

    private void emergencyCheck() {
        ConfigurationSection em = cfg().getConfigurationSection("emergency");
        double threshold = em == null ? 45 : em.getDouble("mspt-threshold", 45);
        int seconds = em == null ? 3 : em.getInt("seconds", 3);
        lastMspt = mspt();
        if (lastMspt < threshold) {
            slowSeconds = 0;
            return;
        }
        if (++slowSeconds < seconds || System.currentTimeMillis() < brakeCooldownUntil) return;
        slowSeconds = 0;
        brakeCooldownUntil = System.currentTimeMillis() + 15_000;
        World worst = null;
        double worstScore = 0;
        for (World w : Bukkit.getWorlds()) {
            double sc = score(w);
            if (sc > worstScore) { worstScore = sc; worst = w; }
        }
        if (worst == null || worstScore < (em == null ? 150 : em.getDouble("min-score", 150))) {
            plugin.getLogger().warning(String.format("[LagGuard] Server is slow (%.1f ms/tick) but no world stands out. Top: %s", lastMspt, top(3)));
            return;
        }
        freeze(worst, em == null ? 60 : em.getInt("freeze-seconds", 60), String.format("%.0f ms/tick", lastMspt));
    }

    /** How much a world is probably contributing to lag right now. */
    public double score(World w) {
        Stats s = stats(w);
        int entities = w.getEntityCount();
        return entities * 0.5 + s.tnt * 20 + s.falling * 3 + s.mobs * 1.5
                + s.explosionsLastSecond * 25 + s.redstoneLastSecond / 40.0 + s.pistonsLastSecond * 0.5
                + s.flowsLastSecond / 30.0 + s.blockedLastSecond * 0.5;
    }

    public String top(int n) {
        List<World> ws = new ArrayList<>(Bukkit.getWorlds());
        ws.sort((a, b) -> Double.compare(score(b), score(a)));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(n, ws.size()); i++) {
            if (i > 0) sb.append(", ");
            sb.append(label(ws.get(i))).append('=').append((int) score(ws.get(i)));
        }
        return sb.toString();
    }

    public String describe(World w) {
        Stats s = stats(w);
        return String.format("%s: score %d, %d entities (%d mobs, %d tnt, %d falling), last second: %d explosions, %d redstone, %d pistons, %d flows, %d blocked%s",
                label(w), (int) score(w), w.getEntityCount(), s.mobs, s.tnt, s.falling, s.explosionsLastSecond, s.redstoneLastSecond,
                s.pistonsLastSecond, s.flowsLastSecond, s.blockedLastSecond, frozen(w) ? ", FROZEN" : "");
    }

    private String label(World w) {
        Island is = plugin.store().byWorld(w);
        return is != null ? is.ownerName() + "'s world" : w.getName();
    }

    /** Removes the usual lag sources and pauses redstone, pistons, liquids, explosions and spawns. */
    public int freeze(World w, int seconds, String reason) {
        int removed = 0;
        for (Entity e : w.getEntities()) {
            if (e instanceof TNTPrimed || e instanceof FallingBlock || e instanceof Item || e instanceof ExperienceOrb
                    || e instanceof ExplosiveMinecart || (e instanceof Projectile && !(e instanceof org.bukkit.entity.Trident))) {
                e.remove();
                removed++;
            }
        }
        int mobCap = limit("max-mobs-per-world", 300);
        List<LivingEntity> mobs = new ArrayList<>();
        for (LivingEntity le : w.getLivingEntities()) {
            if (isMob(le) && le.customName() == null && !(le instanceof Tameable t && t.isTamed())) mobs.add(le);
        }
        for (int i = mobCap; i < mobs.size(); i++) { mobs.get(i).remove(); removed++; }
        Stats s = stats(w);
        s.frozenUntil = System.currentTimeMillis() + seconds * 1000L;
        s.tnt = 0;
        s.falling = 0;
        plugin.getLogger().warning("[LagGuard] " + reason + ": froze " + describe(w) + ", removed " + removed + " entities for " + seconds + "s.");
        notifyWorld(w, "<red><bold>⚠ Lag guard</bold></red> <gray>This world was slowing down the whole server, so redstone, pistons, "
                + "liquids, explosions and mob spawning are paused for <white>" + seconds + "s</white> and TNT/items/falling blocks were cleared.");
        Island is = plugin.store().byWorld(w);
        if (is != null) {
            Player owner = Bukkit.getPlayer(is.owner());
            if (owner != null && !owner.getWorld().equals(w)) {
                owner.sendMessage(Msg.parse("<prefix><red>⚠</red> <gray>Lag guard paused activity in your world for " + seconds + "s (it was lagging the server)."));
            }
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.hasPermission("freebuild.admin")) {
                p.sendMessage(Msg.parse("<prefix><gray>[LagGuard] <white>" + Msg.esc(label(w)) + "</white> frozen " + seconds + "s (" + reason + ")."));
            }
        }
        return removed;
    }

    public void unfreeze(World w) {
        stats(w).frozenUntil = 0;
        notifyWorld(w, "<green>Lag guard: activity in this world is running again.");
    }

    // ================================================================== messages

    private final Map<UUID, Long> lastNotice = new HashMap<>();

    private void notifyWorld(World w, String mini) {
        long now = System.currentTimeMillis();
        Long last = lastNotice.get(w.getUID());
        if (last != null && now - last < 5000) return;
        lastNotice.put(w.getUID(), now);
        for (Player p : w.getPlayers()) p.sendMessage(Msg.parse("<prefix>" + mini));
    }

    private void notifyNear(World w, Block b, String mini) {
        long now = System.currentTimeMillis();
        Long last = lastNotice.get(w.getUID());
        if (last != null && now - last < 3000) return;
        lastNotice.put(w.getUID(), now);
        for (Player p : w.getPlayers()) {
            if (p.getLocation().distanceSquared(b.getLocation()) < 64 * 64) p.sendActionBar(Msg.parse(mini));
        }
    }
}
