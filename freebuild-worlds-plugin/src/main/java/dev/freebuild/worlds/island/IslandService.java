package dev.freebuild.worlds.island;

import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.util.Msg;
import dev.freebuild.worlds.world.WorldManager;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/** Everything players can do with worlds: create, enter, manage. Main thread unless noted. */
public final class IslandService {

    public enum Entry { ALLOWED, PRIVATE, BANNED }

    private final FreebuildWorlds plugin;
    private final Set<UUID> bypass = ConcurrentHashMap.newKeySet();
    /** Players who are in adventure mode because of the world's setting, not by their own choice. */
    private final Set<UUID> forcedAdventure = ConcurrentHashMap.newKeySet();
    private final Set<UUID> busy = ConcurrentHashMap.newKeySet();

    public IslandService(FreebuildWorlds plugin) {
        this.plugin = plugin;
    }

    private IslandStore store() { return plugin.store(); }
    private WorldManager worlds() { return plugin.worlds(); }

    // ------------------------------------------------------------------ access rules

    public boolean isAdmin(Player p) { return p.hasPermission("freebuild.admin"); }

    /** Entering worlds you are banned from is its own permission: being staff alone is not enough. */
    public boolean bypassesBans(Player p) { return p.hasPermission("freebuild.admin.banbypass"); }

    public boolean bypassing(Player p) { return bypass.contains(p.getUniqueId()); }

    public boolean toggleBypass(Player p) {
        boolean on = bypass.add(p.getUniqueId());
        if (!on) bypass.remove(p.getUniqueId());
        plugin.permissions().refresh(p);
        return on;
    }

    public boolean isProtectedWorld(World w) {
        return plugin.getConfig().getStringList("protected-worlds").contains(w.getName())
                || w.equals(worlds().spawnWorld()) && plugin.getConfig().getStringList("protected-worlds").contains("spawn")
                || worlds().isMuseum(w)
                || (WorldManager.ourPath(w) != null && WorldManager.ourPath(w).startsWith("template_"))
                || dev.freebuild.worlds.world.TemplateService.isPreview(w);
    }

    /** May this player change blocks/entities in this world? */
    public boolean canBuild(Player p, World w) {
        if (bypassing(p)) return true;
        Island is = store().byWorld(w);
        if (is != null) return is.canBuild(p.getUniqueId());
        return !isProtectedWorld(w);
    }

    /**
     * The effective value of a flag in a world: the island's setting in player worlds, the default in
     * spawn/museum, and null (= don't interfere, vanilla behaviour) everywhere else.
     */
    public Boolean flagAt(World w, Flag f) {
        Island is = store().byWorld(w);
        if (is != null) return is.flag(f);
        Island special = plugin.special().of(w);
        if (special != null) return special.flag(f);
        if (isProtectedWorld(w)) return f.def;
        return null;
    }

    // ------------------------------------------------------------------ managing (owners and admins)

    /** May this player change the settings of this world (own world, or admin with the right permission)? */
    public boolean canManage(Player p, Island is) {
        if (is == null) return false;
        if (plugin.special().isSpecial(is)) return p.hasPermission(plugin.special().permission(is));
        return is.isOwner(p.getUniqueId()) || p.hasPermission("freebuild.admin.worlds");
    }

    /** The world the player stands in, if it is one they may manage but do not own (admin use). */
    public Island manageableHere(Player p) {
        Island here = store().byWorld(p.getWorld());
        if (here == null) here = plugin.special().of(p.getWorld());
        if (here == null || here.isOwner(p.getUniqueId())) return null;
        return canManage(p, here) ? here : null;
    }

    /** True when the flag is explicitly turned off in that world. */
    public boolean off(World w, Flag f) {
        return Boolean.FALSE.equals(flagAt(w, f));
    }

    /** What kind of right-click target a block is, for the visitor flags. */
    public enum Use { DOOR, BUTTON, CONTAINER, WORKSTATION, OTHER }

    public static Use classify(org.bukkit.block.Block b) {
        org.bukkit.Material m = b.getType();
        if (org.bukkit.Tag.DOORS.isTagged(m) || org.bukkit.Tag.TRAPDOORS.isTagged(m) || org.bukkit.Tag.FENCE_GATES.isTagged(m)) return Use.DOOR;
        if (org.bukkit.Tag.BUTTONS.isTagged(m) || org.bukkit.Tag.PRESSURE_PLATES.isTagged(m) || m == org.bukkit.Material.LEVER
                || m == org.bukkit.Material.TRIPWIRE || m == org.bukkit.Material.BELL) return Use.BUTTON;
        switch (m) {
            case CRAFTING_TABLE, ENDER_CHEST, ENCHANTING_TABLE, STONECUTTER, LOOM, CARTOGRAPHY_TABLE,
                 SMITHING_TABLE, GRINDSTONE -> { return Use.WORKSTATION; }
            default -> { }
        }
        if (b.getState(false) instanceof org.bukkit.inventory.InventoryHolder) return Use.CONTAINER;
        return Use.OTHER;
    }

    /** May this player right-click / step on this block? */
    public boolean canUse(Player p, org.bukkit.block.Block b) {
        World w = b.getWorld();
        if (canBuild(p, w)) return true;
        return switch (classify(b)) {
            case DOOR -> !off(w, Flag.VISITOR_DOORS);
            case BUTTON -> !off(w, Flag.VISITOR_BUTTONS);
            case CONTAINER -> !off(w, Flag.VISITOR_CONTAINERS);
            case WORKSTATION -> true;
            case OTHER -> false;
        };
    }

    public Entry entry(Player p, Island is) {
        UUID u = p.getUniqueId();
        if (is.canBuild(u)) return Entry.ALLOWED;
        if (is.isBanned(u) && !bypassesBans(p)) return Entry.BANNED;
        if (isAdmin(p) || p.hasPermission(Reports.PERMISSION)) return Entry.ALLOWED;
        if (is.isPrivate()) return Entry.PRIVATE;
        return Entry.ALLOWED;
    }

    /** Islands a player may see in the browser. */
    public boolean listedFor(Player p, Island is) {
        return entry(p, is) == Entry.ALLOWED;
    }

    // ------------------------------------------------------------------ several worlds per player

    /**
     * How many worlds a player may create: 1, or n with freebuild.worlds.&lt;n&gt;. The config sets the
     * upper limit, so that "*" in a permission plugin doesn't mean dozens of worlds.
     */
    public int maxWorlds(Player p) {
        for (int n = Math.min(99, plugin.getConfig().getInt("max-worlds-per-player", 2)); n > 1; n--) {
            if (p.hasPermission("freebuild.worlds." + n)) return n;
        }
        return 1;
    }

    public boolean mayCreate(Player p) {
        return store().owned(p.getUniqueId()).size() < maxWorlds(p);
    }

    /** The own world a player means: the one they stand in, otherwise their first. Null if they have none. */
    public Island own(Player p) {
        Island here = store().byWorld(p.getWorld());
        return here != null && here.isOwner(p.getUniqueId()) ? here : store().get(p.getUniqueId());
    }

    // ------------------------------------------------------------------ travel

    /** The spawn point, centred on its block and facing the way it was set. */
    public Location spawnLocation() {
        Location l = worlds().spawnWorld().getSpawnLocation();
        return new Location(l.getWorld(), l.getBlockX() + 0.5, l.getY(), l.getBlockZ() + 0.5, l.getYaw(), 0f);
    }

    public void sendToSpawn(Player p) {
        p.teleportAsync(spawnLocation());
    }

    /** /spawn, /is spawn and the menu button. */
    public void spawn(Player p) {
        p.teleportAsync(spawnLocation()).thenAccept(ok -> {
            if (!ok) return;
            Msg.send(p, "at-spawn");
            p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_ENDERMAN_TELEPORT, 0.6f, 1.0f);
        });
    }

    public void home(Player p) {
        Island is = store().get(p.getUniqueId());
        if (is == null) {
            Msg.send(p, "no-island");
            return;
        }
        teleport(p, is);
    }

    /** /is home 2 */
    public void home(Player p, int number) {
        Island is = store().get(p.getUniqueId(), number);
        if (is == null) Msg.send(p, "no-world-number", "number", String.valueOf(number));
        else teleport(p, is);
    }

    /** Checks access, loads the world if needed and teleports. */
    public CompletableFuture<Boolean> teleport(Player p, Island is) {
        switch (entry(p, is)) {
            case BANNED -> { Msg.send(p, "is-banned", "owner", is.ownerName()); return CompletableFuture.completedFuture(false); }
            case PRIVATE -> { Msg.send(p, "is-private", "owner", is.ownerName()); return CompletableFuture.completedFuture(false); }
            default -> { }
        }
        World w;
        try {
            if (worlds().loaded(is) == null) Msg.send(p, "loading", "name", is.name());
            w = worlds().load(is);
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Could not load world of " + is.label() + ": " + e.getMessage());
            Msg.send(p, "create-failed", "reason", String.valueOf(e.getMessage()));
            return CompletableFuture.completedFuture(false);
        }
        boolean own = is.canBuild(p.getUniqueId());
        boolean alreadyThere = p.getWorld().equals(w);
        return p.teleportAsync(is.spawn(w)).thenApply(ok -> {
            if (!ok) return false;
            is.touch();
            if (own) {
                Msg.send(p, "teleported-home", "name", is.name());
            } else {
                Msg.send(p, "teleported-visit", "name", is.name(), "owner", is.ownerName());
                if (!alreadyThere) {
                    is.addVisit();
                    plugin.levels().visited(is, p);
                    Player owner = Bukkit.getPlayer(is.owner());
                    if (owner != null && owner.getWorld().equals(w)) {
                        Msg.send(owner, "visitor-joined", "player", p.getName());
                    }
                }
            }
            store().save(is);
            return true;
        });
    }

    public void museum(Player p) {
        World w = worlds().loadMuseum();
        if (w == null) {
            Msg.send(p, "museum-disabled");
            return;
        }
        p.teleportAsync(worlds().museumSpawn(w)).thenAccept(ok -> {
            if (ok) plugin.levels().museumVisited(p);
            if (ok) Msg.send(p, "museum-welcome");
        });
    }

    // ------------------------------------------------------------------ create / reset

    /** {@code template}: overworld template id for NORMAL worlds (null = default). */
    public void create(Player p, IslandType type, String template) {
        if (!mayCreate(p)) {
            Msg.send(p, "already-have-island");
            return;
        }
        Island is = new Island(p.getUniqueId(), p.getName(), type, store().nextNumber(p.getUniqueId()));
        if (type == IslandType.NORMAL) is.template(templateOrDefault(template));
        is.setPrivate(plugin.getConfig().getBoolean("default-private", false));
        build(p, is, false);
    }

    private String templateOrDefault(String id) {
        var t = plugin.templates().get(dev.freebuild.worlds.world.TemplateService.Dim.OVERWORLD, id);
        if (t == null) t = plugin.templates().fallback(dev.freebuild.worlds.world.TemplateService.Dim.OVERWORLD);
        return t == null ? id : t.id();
    }

    /** Resets one of the player's own worlds (and its Nether) to a new type/template. */
    public void reset(Player p, Island is, IslandType type, String template) {
        if (!resettable(p, is)) return;
        if (!busy.add(p.getUniqueId())) return;
        plugin.trash().discard(is, dev.freebuild.worlds.world.Trash.Kind.WORLD, "reset to " + type.displayName(), p.getName())
                .whenComplete((v, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            busy.remove(p.getUniqueId());
            if (err != null) {
                Msg.send(p, "create-failed", "reason", err.getMessage());
                return;
            }
            is.type(type);
            is.template(type == IslandType.NORMAL ? templateOrDefault(template) : null);
            is.generated(false);
            is.migrated(false);
            is.netherTemplate(null);
            is.warps().clear();
            build(p, is, true);
        }));
    }

    /** Own world, and not deleted or replaced since the menu was opened. */
    private boolean resettable(Player p, Island is) {
        if (is != null && is.isOwner(p.getUniqueId()) && store().isCurrent(is)) return true;
        Msg.send(p, "no-island");
        return false;
    }

    /** Prepares the world folder (template copy off the main thread), then loads and teleports. */
    private void build(Player p, Island is, boolean reset) {
        if (is.type() == IslandType.NORMAL && !plugin.templates().has(dev.freebuild.worlds.world.TemplateService.Dim.OVERWORLD)) {
            Msg.send(p, "create-failed", "reason", "natural terrain is not set up yet, ask an admin");
            return;
        }
        if (!busy.add(p.getUniqueId())) return;
        Msg.send(p, "creating", "type", is.type().displayName());
        CompletableFuture<Void> prepare = is.type() == IslandType.NORMAL
                ? CompletableFuture.runAsync(() -> plugin.templates().cloneInto(dev.freebuild.worlds.world.TemplateService.Dim.OVERWORLD, is.template(), worlds().dimensionDir(is.worldKey())))
                : CompletableFuture.completedFuture(null);
        prepare.whenComplete((v, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            busy.remove(p.getUniqueId());
            if (err != null) {
                Msg.send(p, "create-failed", "reason", String.valueOf(err.getCause() != null ? err.getCause().getMessage() : err.getMessage()));
                return;
            }
            if (!reset && store().get(is.owner(), is.number()) != null) { // an admin made one in the meantime
                Msg.send(p, "already-have-island");
                return;
            }
            store().add(is);
            teleport(p, is).thenAccept(ok -> {
                if (ok) Msg.send(p, reset ? "reset-done" : "created");
            });
        }));
    }

    /** Admin: creates world {@code number} for any (possibly offline) player without teleporting anyone. */
    public CompletableFuture<Island> createFor(UUID owner, String name, int number, IslandType type, String template) {
        if (store().get(owner, number) != null) return CompletableFuture.failedFuture(new IllegalStateException("already has a world " + number));
        if (type == IslandType.NORMAL && !plugin.templates().has(dev.freebuild.worlds.world.TemplateService.Dim.OVERWORLD)) {
            return CompletableFuture.failedFuture(new IllegalStateException("no overworld template yet"));
        }
        Island is = new Island(owner, name, type, number);
        if (type == IslandType.NORMAL) is.template(templateOrDefault(template));
        is.setPrivate(plugin.getConfig().getBoolean("default-private", false));
        CompletableFuture<Void> prepare = type == IslandType.NORMAL
                ? CompletableFuture.runAsync(() -> plugin.templates().cloneInto(dev.freebuild.worlds.world.TemplateService.Dim.OVERWORLD, is.template(), worlds().dimensionDir(is.worldKey())))
                : CompletableFuture.completedFuture(null);
        CompletableFuture<Island> result = new CompletableFuture<>();
        prepare.whenComplete((v, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err != null) { result.completeExceptionally(err); return; }
            if (store().get(owner, number) != null) { result.completeExceptionally(new IllegalStateException("already has a world " + number)); return; }
            try {
                store().add(is);
                worlds().load(is);
                result.complete(is);
            } catch (RuntimeException e) {
                result.completeExceptionally(e);
            }
        }));
        return result;
    }

    // ------------------------------------------------------------------ nether

    /** /is nether and the menu button: go to your Nether, creating it (template picker) the first time. */
    public void nether(Player p) {
        Island is = own(p);
        if (is == null) Msg.send(p, "no-island");
        else nether(p, is);
    }

    /** The Nether of one of the player's own worlds. */
    public void nether(Player p, Island is) {
        if (worlds().netherExists(is)) {
            teleportNether(p, is);
        } else if (!plugin.templates().has(dev.freebuild.worlds.world.TemplateService.Dim.NETHER)) {
            Msg.send(p, "create-failed", "reason", "the Nether is not set up yet, ask an admin");
        } else if (is.netherTemplate() == null || plugin.templates().get(dev.freebuild.worlds.world.TemplateService.Dim.NETHER, is.netherTemplate()) == null) {
            plugin.menus().templatePicker(p, dev.freebuild.worlds.world.TemplateService.Dim.NETHER, (pl, id) -> createNether(pl, is, id), pl -> plugin.menus().main(pl, is));
        } else {
            createNether(p, is, is.netherTemplate());
        }
    }

    /** Copies the chosen Nether template (off the main thread), then loads it and teleports there. */
    public void createNether(Player p, Island is, String templateId) {
        if (!busy.add(p.getUniqueId())) return;
        is.netherTemplate(templateId);
        is.netherGenerated(false);
        store().save(is);
        Msg.send(p, "nether-creating");
        java.io.File dir = worlds().dimensionDir(is.netherKey());
        CompletableFuture<Void> prepare = worlds().netherExists(is) ? CompletableFuture.completedFuture(null)
                : CompletableFuture.runAsync(() -> plugin.templates().cloneInto(dev.freebuild.worlds.world.TemplateService.Dim.NETHER, templateId, dir));
        prepare.whenComplete((v, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            busy.remove(p.getUniqueId());
            if (err != null) {
                Msg.send(p, "create-failed", "reason", String.valueOf(err.getCause() != null ? err.getCause().getMessage() : err.getMessage()));
                return;
            }
            teleportNether(p, is);
        }));
    }

    /** Deletes the Nether and creates it again from another template. */
    public void resetNether(Player p, Island is, String templateId) {
        if (!resettable(p, is)) return;
        plugin.trash().discard(is, dev.freebuild.worlds.world.Trash.Kind.NETHER, "Nether reset", p.getName())
                .whenComplete((v, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err != null) {
                Msg.send(p, "create-failed", "reason", err.getMessage());
                return;
            }
            is.warps().values().removeIf(Island.Warp::nether);
            createNether(p, is, templateId);
        }));
    }

    /** Teleports into an island's Nether (access rules like the main world). */
    public CompletableFuture<Boolean> teleportNether(Player p, Island is) {
        switch (entry(p, is)) {
            case BANNED -> { Msg.send(p, "is-banned", "owner", is.ownerName()); return CompletableFuture.completedFuture(false); }
            case PRIVATE -> { Msg.send(p, "is-private", "owner", is.ownerName()); return CompletableFuture.completedFuture(false); }
            default -> { }
        }
        if (!worlds().netherExists(is)) {
            Msg.send(p, "no-nether-yet", "owner", is.ownerName());
            return CompletableFuture.completedFuture(false);
        }
        World w;
        try {
            w = worlds().loadNether(is);
        } catch (RuntimeException e) {
            Msg.send(p, "create-failed", "reason", String.valueOf(e.getMessage()));
            return CompletableFuture.completedFuture(false);
        }
        return p.teleportAsync(is.netherSpawn(w));
    }

    // ------------------------------------------------------------------ management

    public void setPrivate(Island is, boolean priv) {
        is.setPrivate(priv);
        store().save(is);
        if (priv) {
            World w = worlds().loaded(is);
            if (w != null) {
                for (Player v : w.getPlayers()) {
                    if (entry(v, is) != Entry.ALLOWED) {
                        sendToSpawn(v);
                        Msg.send(v, "is-private", "owner", is.ownerName());
                    }
                }
            }
        }
    }

    public boolean trust(Island is, OfflinePlayer target) {
        if (!is.members().add(target.getUniqueId())) return false;
        is.banned().remove(target.getUniqueId());
        store().save(is);
        refreshIfOnline(target);
        return true;
    }

    public boolean untrust(Island is, OfflinePlayer target) {
        if (!is.members().remove(target.getUniqueId())) return false;
        store().save(is);
        refreshIfOnline(target);
        return true;
    }

    public void ban(Island is, OfflinePlayer target) {
        is.banned().add(target.getUniqueId());
        is.members().remove(target.getUniqueId());
        store().save(is);
        refreshIfOnline(target);
        Player online = target.getPlayer();
        World w = worlds().loaded(is);
        if (online != null && w != null && online.getWorld().equals(w) && entry(online, is) == Entry.BANNED) {
            sendToSpawn(online);
            Msg.send(online, "you-were-kicked", "owner", is.ownerName());
        }
    }

    public boolean unban(Island is, OfflinePlayer target) {
        boolean r = is.banned().remove(target.getUniqueId());
        store().save(is);
        return r;
    }

    public boolean kick(Island is, Player target) {
        World w = worlds().loaded(is);
        if (w == null || !target.getWorld().equals(w) || is.isOwner(target.getUniqueId())) return false;
        sendToSpawn(target);
        Msg.send(target, "you-were-kicked", "owner", is.ownerName());
        return true;
    }

    public void setSpawn(Island is, Location l) {
        if (plugin.special().isSpecial(is)) {
            if (is == plugin.special().museum()) {
                plugin.getConfig().set("museum.spawn.x", l.getX());
                plugin.getConfig().set("museum.spawn.y", l.getY());
                plugin.getConfig().set("museum.spawn.z", l.getZ());
                plugin.getConfig().set("museum.spawn.yaw", (double) l.getYaw());
                plugin.getConfig().set("museum.spawn.pitch", (double) l.getPitch());
                plugin.saveConfig();
            } else {
                l.getWorld().setSpawnLocation(l);
                plugin.fixEssentialsSpawn(true);
            }
            return;
        }
        is.spawn(l);
        store().save(is);
    }

    /** Re-applies settings to the loaded world after a change. */
    public void settingsChanged(Island is) {
        if (plugin.special().isSpecial(is)) {
            plugin.special().save(is);
            World w = plugin.special().world(is);
            if (w != null) worlds().applySettings(w, is, false);
            return;
        }
        store().save(is);
        World w = worlds().loaded(is);
        if (w != null) {
            worlds().applySettings(w, is);
            for (Player p : w.getPlayers()) applyGameMode(p, true);
        }
    }

    // ------------------------------------------------------------------ warps

    /** Letters, digits, - and _, 1 to 16 characters. */
    public static boolean validWarpName(String name) {
        return name != null && name.matches("[A-Za-z0-9_-]{1,16}");
    }

    public int maxWarps(Player p) {
        if (p.hasPermission("freebuild.admin")) return 54;
        int max = plugin.getConfig().getInt("warps.max", 10);
        for (int n = 54; n > max; n--) if (p.hasPermission("freebuild.warps." + n)) return n;
        return max;
    }

    public enum WarpResult { OK, REPLACED, BAD_NAME, NOT_HERE, TOO_MANY }

    /** Creates or moves a warp where the player stands (must be in that island's world or Nether). */
    public WarpResult setWarp(Player p, Island is, String name) {
        if (!validWarpName(name)) return WarpResult.BAD_NAME;
        if (store().byWorld(p.getWorld()) != is) return WarpResult.NOT_HERE;
        Island.Warp old = is.warp(name);
        if (old == null && is.warps().size() >= maxWarps(p)) return WarpResult.TOO_MANY;
        org.bukkit.Material icon = old != null ? old.icon() : null;
        if (old != null) is.warps().remove(old.name().toLowerCase(java.util.Locale.ROOT));
        is.warps().put(name.toLowerCase(java.util.Locale.ROOT),
                Island.Warp.at(name, p.getLocation(), WorldManager.isNether(p.getWorld()), icon));
        store().save(is);
        return old == null ? WarpResult.OK : WarpResult.REPLACED;
    }

    public boolean deleteWarp(Island is, String name) {
        Island.Warp w = is.warp(name);
        if (w == null) return false;
        is.warps().remove(w.name().toLowerCase(java.util.Locale.ROOT));
        store().save(is);
        return true;
    }

    /** Teleports to a warp (same access rules and visit counting as the world spawn). */
    public CompletableFuture<Boolean> teleport(Player p, Island is, Island.Warp warp) {
        switch (entry(p, is)) {
            case BANNED -> { Msg.send(p, "is-banned", "owner", is.ownerName()); return CompletableFuture.completedFuture(false); }
            case PRIVATE -> { Msg.send(p, "is-private", "owner", is.ownerName()); return CompletableFuture.completedFuture(false); }
            default -> { }
        }
        World w;
        try {
            if (warp.nether()) {
                if (!worlds().netherExists(is)) { Msg.send(p, "warp-gone", "warp", warp.name()); return CompletableFuture.completedFuture(false); }
                w = worlds().loadNether(is);
            } else {
                if (worlds().loaded(is) == null) Msg.send(p, "loading", "name", is.name());
                w = worlds().load(is);
            }
        } catch (RuntimeException e) {
            Msg.send(p, "create-failed", "reason", String.valueOf(e.getMessage()));
            return CompletableFuture.completedFuture(false);
        }
        boolean own = is.canBuild(p.getUniqueId());
        boolean alreadyThere = store().byWorld(p.getWorld()) == is;
        return p.teleportAsync(warp.location(w)).thenApply(ok -> {
            if (!ok) return false;
            Msg.send(p, "warped", "warp", warp.name(), "name", is.name());
            if (!own && !alreadyThere) {
                is.addVisit();
                plugin.levels().visited(is, p);
                store().save(is);
            }
            return true;
        });
    }

    // ------------------------------------------------------------------ activity

    /** Remembers that this player (owner or member) was online, for "active worlds". */
    public void markActive(UUID player) {
        long now = System.currentTimeMillis();
        for (Island own : store().owned(player)) { own.activeSeen(now); store().save(own); }
        for (Island is : store().memberOf(player)) { is.activeSeen(now); store().save(is); }
    }

    /**
     * Worlds whose activity is unknown (e.g. right after the migration) get the last time the owner
     * or a member was seen: Paper's player data or Essentials' logout timestamp.
     */
    public void backfillActivity() {
        java.util.List<Island> unknown = store().all().stream().filter(i -> i.activeSeen() == 0).toList();
        if (unknown.isEmpty()) return;
        java.io.File ess = new java.io.File(plugin.getDataFolder().getParentFile(), "Essentials/userdata");
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            java.util.Map<Island, Long> found = new java.util.HashMap<>();
            for (Island is : unknown) {
                long t = 0;
                java.util.Set<UUID> people = new java.util.HashSet<>(is.members());
                people.add(is.owner());
                for (UUID u : people) {
                    try { t = Math.max(t, Bukkit.getOfflinePlayer(u).getLastSeen()); } catch (RuntimeException ignored) { }
                    java.io.File f = new java.io.File(ess, u + ".yml");
                    if (f.isFile()) {
                        var y = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(f);
                        t = Math.max(t, Math.max(y.getLong("timestamps.logout"), y.getLong("timestamps.login")));
                    }
                }
                if (t > 0) found.put(is, t);
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                found.forEach((is, t) -> { is.activeSeen(t); store().save(is); });
                plugin.getLogger().info("Activity: found last-online times for " + found.size() + " of " + unknown.size() + " worlds.");
            });
        });
    }

    /** Days after which a world counts as inactive (hidden in the browser by default). */
    public int activeDays() {
        return Math.max(1, plugin.getConfig().getInt("browser.active-days", 45));
    }

    /** Owner or a member was online recently (or the world is featured / in the spotlight). */
    public boolean isActive(Island is) {
        if (is.highlighted()) return true;
        if (Bukkit.getPlayer(is.owner()) != null) return true;
        for (UUID m : is.members()) if (Bukkit.getPlayer(m) != null) return true;
        return System.currentTimeMillis() - is.activeSeen() < activeDays() * 24L * 3600 * 1000;
    }

    // ------------------------------------------------------------------ likes, random, featured

    /** Toggles a like; returns the new state. */
    public boolean toggleLike(Island is, Player p) {
        boolean liked = is.likes().add(p.getUniqueId());
        if (!liked) is.likes().remove(p.getUniqueId());
        is.likedAt(p.getUniqueId(), liked ? System.currentTimeMillis() : 0);
        store().save(is);
        if (liked) plugin.levels().liked(is, p);
        return liked;
    }

    /** A random public world with something in it, preferring ones with players or likes. */
    public void visitRandom(Player p) {
        java.util.List<Island> pool = store().all().stream()
                .filter(i -> !i.isOwner(p.getUniqueId()) && entry(p, i) == Entry.ALLOWED)
                .filter(i -> i.migrated() || i.visits() > 0 || !i.likes().isEmpty() || i.lastActive() - i.created() > 600_000)
                .toList();
        java.util.List<Island> active = pool.stream().filter(this::isActive).toList();
        if (!active.isEmpty()) pool = active;
        if (pool.isEmpty()) pool = store().all().stream().filter(i -> !i.isOwner(p.getUniqueId()) && entry(p, i) == Entry.ALLOWED).toList();
        if (pool.isEmpty()) {
            Msg.send(p, "no-random");
            return;
        }
        teleport(p, pool.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(pool.size())));
    }

    private void refreshIfOnline(OfflinePlayer target) {
        Player p = target.getPlayer();
        if (p != null) plugin.permissions().refresh(p);
    }

    /** Called whenever a player arrives in a world. */
    public void onEnterWorld(Player p, World from) {
        // walking through a portal between a world and its own Nether keeps the mode the player chose
        Island is = store().byWorld(p.getWorld());
        applyGameMode(p, from != null && is != null && is == store().byWorld(from));
        plugin.permissions().refresh(p);
    }

    /** Whether the owner makes this player play in adventure mode here. */
    public boolean mustPlayAdventure(Player p) {
        if (!plugin.getConfig().getBoolean("force-creative", true)) return false;
        Island is = store().byWorld(p.getWorld());
        return is != null && is.flag(Flag.VISITOR_ADVENTURE) && !canBuild(p, p.getWorld());
    }

    /**
     * Creative for everyone; visitors get adventure mode if the owner turned that on.
     *
     * @param keepChosen leave a mode the player picked with /gamemode alone
     */
    private void applyGameMode(Player p, boolean keepChosen) {
        boolean wasForced = forcedAdventure.remove(p.getUniqueId());
        World w = p.getWorld();
        if (!plugin.getConfig().getBoolean("force-creative", true)) return;
        if (p.getGameMode() == GameMode.SPECTATOR) return;
        if (!(worlds().isManaged(w) || w.equals(worlds().spawnWorld()))) return;
        if (mustPlayAdventure(p)) {
            Island is = store().byWorld(w);
            forcedAdventure.add(p.getUniqueId());
            if (p.getGameMode() != GameMode.ADVENTURE) p.setGameMode(GameMode.ADVENTURE);
            boolean fly = is.flag(Flag.VISITOR_FLY);
            p.setAllowFlight(fly);
            if (!fly) p.setFlying(false);
        } else if (p.getGameMode() != GameMode.CREATIVE && (wasForced || !keepChosen)) {
            p.setGameMode(GameMode.CREATIVE);
        }
    }

    /** Title and sound when someone arrives in a player world. */
    public void welcome(Player p, Island is) {
        boolean nether = dev.freebuild.worlds.world.WorldManager.isNether(p.getWorld());
        net.kyori.adventure.text.Component title = nether
                ? Msg.parse("<gradient:#ff6a3d:#c42b2b><name> · Nether</gradient>", "name", is.name())
                : Msg.parse("<gradient:#5ee7a0:#3fb8ff><name></gradient>", "name", is.name());
        net.kyori.adventure.text.Component sub = is.greeting() != null
                ? Msg.parse("<gray><greeting>", "greeting", is.greeting())
                : Msg.parse("<gray>by <white><owner></white>" + (is.likes().isEmpty() ? "" : " <red>❤</red> <likes>"),
                        "owner", is.ownerName(), "likes", String.valueOf(is.likes().size()));
        p.showTitle(net.kyori.adventure.title.Title.title(title, sub, net.kyori.adventure.title.Title.Times.times(
                java.time.Duration.ofMillis(250), java.time.Duration.ofMillis(2500), java.time.Duration.ofMillis(600))));
        p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_ENDERMAN_TELEPORT, 0.6f, 1.2f);
    }
}
