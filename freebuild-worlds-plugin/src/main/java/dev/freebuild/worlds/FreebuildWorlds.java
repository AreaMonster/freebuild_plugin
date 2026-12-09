package dev.freebuild.worlds;

import dev.freebuild.worlds.command.AdminCommand;
import dev.freebuild.worlds.command.IslandCommand;
import dev.freebuild.worlds.gui.ChatPrompt;
import dev.freebuild.worlds.gui.Menu;
import dev.freebuild.worlds.gui.Menus;
import dev.freebuild.worlds.island.IslandService;
import dev.freebuild.worlds.island.IslandStore;
import dev.freebuild.worlds.island.PermissionSync;
import dev.freebuild.worlds.listener.PlayerListener;
import dev.freebuild.worlds.listener.ProtectionListener;
import dev.freebuild.worlds.listener.SpawnListener;
import dev.freebuild.worlds.migration.PlotMigrator;
import dev.freebuild.worlds.util.Msg;
import dev.freebuild.worlds.world.Generators;
import dev.freebuild.worlds.world.SpawnBuilder;
import dev.freebuild.worlds.world.SpawnShowcase;
import dev.freebuild.worlds.world.TemplateService;
import dev.freebuild.worlds.world.WorldManager;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;

public final class FreebuildWorlds extends JavaPlugin {

    private IslandStore store;
    private WorldManager worlds;
    private TemplateService templates;
    private IslandService islands;
    private PermissionSync permissions;
    private Menus menus;
    private PlotMigrator migrator;
    private PlayerListener playerListener;
    private dev.freebuild.worlds.level.LevelService levels;
    private dev.freebuild.worlds.gui.LevelMenus levelMenus;
    private dev.freebuild.worlds.island.SpecialWorlds special;
    private SpawnListener spawnListener;
    private SpawnShowcase showcase;
    private dev.freebuild.worlds.guard.LagGuard lagGuard;
    private dev.freebuild.worlds.world.Trash trash;
    private dev.freebuild.worlds.island.Reports reports;
    private dev.freebuild.worlds.island.Spotlight spotlight;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        Msg.load(this);
        dev.freebuild.worlds.util.Skins.init(this);
        store = new IslandStore(getDataFolder(), getLogger());
        store.loadAll();
        levels = new dev.freebuild.worlds.level.LevelService(this);
        levelMenus = new dev.freebuild.worlds.gui.LevelMenus(this);
        worlds = new WorldManager(this);
        special = new dev.freebuild.worlds.island.SpecialWorlds(this);
        templates = new TemplateService(this);
        islands = new IslandService(this);
        trash = new dev.freebuild.worlds.world.Trash(this);
        reports = new dev.freebuild.worlds.island.Reports(this);
        spotlight = new dev.freebuild.worlds.island.Spotlight(this);
        permissions = new PermissionSync(this);
        ChatPrompt prompt = new ChatPrompt(this);
        menus = new Menus(this, prompt);
        migrator = new PlotMigrator(this);
        playerListener = new PlayerListener(this);

        var pm = getServer().getPluginManager();
        pm.registerEvents(new ProtectionListener(this), this);
        pm.registerEvents(playerListener, this);
        pm.registerEvents(new Menu.Listener(), this);
        pm.registerEvents(prompt, this);
        spawnListener = new SpawnListener(this);
        pm.registerEvents(spawnListener, this);
        pm.registerEvents(new dev.freebuild.worlds.listener.NetherListener(this), this);
        showcase = new SpawnShowcase(this);
        pm.registerEvents(showcase, this);
        lagGuard = new dev.freebuild.worlds.guard.LagGuard(this);
        pm.registerEvents(lagGuard, this);

        IslandCommand isCmd = new IslandCommand(this);
        register("island", isCmd);
        register("fbadmin", new AdminCommand(this));
        getServer().getPluginManager().registerEvents(levels, this);
        PluginCommand level = getCommand("level");
        if (level != null) level.setExecutor((sender, cmd, label, args) -> {
            if (args.length > 0) {
                org.bukkit.OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(args[0]);
                if (op == null) { Msg.send(sender, "unknown-player", "player", args[0]); return true; }
                levels.showProfile(sender, op.getUniqueId(), op.getName());
            } else if (sender instanceof Player p) {
                levelMenus.profile(p);
            }
            return true;
        });
        PluginCommand museum = getCommand("museum");
        if (museum != null) museum.setExecutor((sender, cmd, label, args) -> {
            if (sender instanceof Player p) {
                if (p.hasPermission("freebuild.museum")) islands.museum(p);
                else Msg.send(p, "no-permission");
            }
            return true;
        });

        // Runs once the server has fully started (all worlds and plugins loaded).
        Bukkit.getScheduler().runTask(this, this::afterStartup);
        long interval = Math.max(5, getConfig().getLong("unload-check-interval-seconds", 20)) * 20L;
        Bukkit.getScheduler().runTaskTimer(this, () -> worlds.tickUnloads(), interval, interval);
        Bukkit.getScheduler().runTaskTimerAsynchronously(this, () -> playerListener.save(), 6000L, 6000L);
        // "active worlds": remember who of the owners/members is online every 5 minutes
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) islands.markActive(p.getUniqueId());
        }, 6000L, 6000L);
    }

    private void register(String name, IslandCommand exec) {
        PluginCommand c = getCommand(name);
        if (c != null) { c.setExecutor(exec); c.setTabCompleter(exec); }
    }

    private void register(String name, AdminCommand exec) {
        PluginCommand c = getCommand(name);
        if (c != null) { c.setExecutor(exec); c.setTabCompleter(exec); }
    }

    private void afterStartup() {
        var pm = getServer().getPluginManager();
        if (pm.isPluginEnabled("FastAsyncWorldEdit")) {
            try {
                dev.freebuild.worlds.hook.FaweHook.register(this);
            } catch (Throwable t) {
                getLogger().warning("Could not hook into FAWE: " + t);
            }
        } else {
            getLogger().warning("FastAsyncWorldEdit not found: WorldEdit is not restricted to player worlds!");
        }
        if (pm.isPluginEnabled("AxiomPaper")) {
            try {
                dev.freebuild.worlds.hook.AxiomHook.register(this);
            } catch (Throwable t) {
                getLogger().warning("Could not hook into Axiom: " + t);
            }
        }
        if (pm.isPluginEnabled("PlaceholderAPI")) {
            try {
                dev.freebuild.worlds.hook.PlaceholderHook.register(this);
            } catch (Throwable t) {
                getLogger().warning("Could not register placeholders: " + t);
            }
        }
        // The spawn world: always midday, no weather, no mobs.
        World spawn = worlds.spawnWorld();
        // Spawn flags/time/weather (editable in-game with freebuild.admin.spawn, stored in special/spawn.yml)
        if (getConfig().getBoolean("spawn.lock-time-and-weather", true)) {
            worlds.applySettings(spawn, special.spawn(), false);
        }
        // First start of a fresh void spawn world: generate the hub once.
        File marker = new File(getDataFolder(), ".spawn-built");
        if (!marker.exists() && spawn.getBlockAt(0, 64, 0).getType().isAir()
                && spawn.getHighestBlockYAt(0, 0) <= spawn.getMinHeight()) {
            buildSpawn();
            getLogger().info("Generated the spawn hub in " + spawn.getName());
        }
        try {
            marker.createNewFile();
        } catch (IOException ignored) {
        }
        for (Player p : Bukkit.getOnlinePlayers()) islands.onEnterWorld(p);
        registerSpawnCommand();
        fixEssentialsSpawn(false);
        islands.backfillActivity();
    }

    /**
     * EssentialsSpawn needs the world's UUID in spawn.yml, which only exists once the new spawn world
     * was created. If spawn.yml has no usable world, point it at our spawn and reload Essentials.
     */
    public void fixEssentialsSpawn(boolean force) {
        if (!Bukkit.getPluginManager().isPluginEnabled("Essentials")) return;
        File f = new File(getDataFolder().getParentFile(), "Essentials/spawn.yml");
        org.bukkit.configuration.file.YamlConfiguration y = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(f);
        World spawn = worlds.spawnWorld();
        String uid = y.getString("spawns.default.world");
        if (!force && uid != null && Bukkit.getWorld(parseUuid(uid)) != null) return;
        org.bukkit.Location l = islands.spawnLocation();
        y.set("spawns.default.world", spawn.getUID().toString());
        y.set("spawns.default.world-name", spawn.getName());
        y.set("spawns.default.x", l.getX());
        y.set("spawns.default.y", l.getY());
        y.set("spawns.default.z", l.getZ());
        y.set("spawns.default.yaw", (double) l.getYaw());
        y.set("spawns.default.pitch", 0.0);
        try {
            y.save(f);
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "essentials reload");
            getLogger().info("Pointed Essentials /spawn at the spawn hub.");
        } catch (IOException e) {
            getLogger().warning("Could not update Essentials/spawn.yml: " + e.getMessage());
        }
    }

    private static java.util.UUID parseUuid(String s) {
        try {
            return java.util.UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return new java.util.UUID(0, 0);
        }
    }

    /** /spawn, but only if no other plugin (e.g. EssentialsSpawn) already provides it. */
    private void registerSpawnCommand() {
        if (!getConfig().getBoolean("spawn.command", true) || Bukkit.getCommandMap().getCommand("spawn") != null) return;
        Bukkit.getCommandMap().register("freebuildworlds", new org.bukkit.command.Command("spawn", "Go to the spawn hub",
                "/spawn", java.util.List.of("hub")) {
            @Override
            public boolean execute(org.bukkit.command.CommandSender sender, String label, String[] args) {
                if (sender instanceof Player p) islands.spawn(p);
                return true;
            }
        });
        for (Player p : Bukkit.getOnlinePlayers()) p.updateCommands();
        getLogger().info("Registered /spawn (no other plugin provides it).");
    }

    @Override
    public void onDisable() {
        if (store != null) store.saveAll();
        if (levels != null) levels.save();
        if (reports != null) reports.save();
        dev.freebuild.worlds.util.Skins.save();
        if (playerListener != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                // remember positions on shutdown too (quit events may not fire)
                playerListener.onQuit(new org.bukkit.event.player.PlayerQuitEvent(p, net.kyori.adventure.text.Component.empty(),
                        org.bukkit.event.player.PlayerQuitEvent.QuitReason.DISCONNECTED));
            }
            playerListener.save();
        }
    }

    /** Lets bukkit.yml use "FreebuildWorlds:void" or "FreebuildWorlds:flat" (used for the spawn world). */
    @Override
    public ChunkGenerator getDefaultWorldGenerator(String worldName, String id) {
        if ("flat".equalsIgnoreCase(id)) return new Generators.Flat(getConfig().getInt("flat-surface-y", 62));
        return new Generators.Void(Biome.PLAINS, 65);
    }

    /** (Re)generates the spawn hub and reloads its portals. */
    public void buildSpawn() {
        SpawnBuilder.build(worlds.spawnWorld(), getDataFolder(), worlds.museumEnabled(), getConfig().getStringList("spawn.tips"));
        spawnListener.reload();
        Bukkit.getScheduler().runTaskLater(this, showcase::refresh, 20L);
    }

    public SpawnListener spawnListener() { return spawnListener; }

    public dev.freebuild.worlds.guard.LagGuard lagGuard() { return lagGuard; }

    public IslandStore store() { return store; }
    public dev.freebuild.worlds.world.Trash trash() { return trash; }
    public dev.freebuild.worlds.island.Reports reports() { return reports; }
    public dev.freebuild.worlds.island.Spotlight spotlight() { return spotlight; }
    public WorldManager worlds() { return worlds; }
    public dev.freebuild.worlds.level.LevelService levels() { return levels; }
    public dev.freebuild.worlds.gui.LevelMenus levelMenus() { return levelMenus; }
    public dev.freebuild.worlds.island.SpecialWorlds special() { return special; }
    public TemplateService templates() { return templates; }
    public IslandService islands() { return islands; }
    public PermissionSync permissions() { return permissions; }
    public Menus menus() { return menus; }
    public PlotMigrator migrator() { return migrator; }
}
