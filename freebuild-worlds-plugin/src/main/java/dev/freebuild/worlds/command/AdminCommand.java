package dev.freebuild.worlds.command;

import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.gui.GuiPack;
import dev.freebuild.worlds.island.Flag;
import dev.freebuild.worlds.island.Island;
import dev.freebuild.worlds.island.IslandType;
import dev.freebuild.worlds.util.Msg;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

import static dev.freebuild.worlds.command.IslandCommand.prefix;

public final class AdminCommand implements TabExecutor {

    private final FreebuildWorlds plugin;

    public AdminCommand(FreebuildWorlds plugin) {
        this.plugin = plugin;
    }

    private static void say(CommandSender s, String text) {
        s.sendMessage(Component.text(text));
    }

    /** Subcommands for people who aren't admins: moderators (reports) and pack artists (guipack). */
    private static List<String> partial(CommandSender s) {
        List<String> out = new java.util.ArrayList<>();
        if (s.hasPermission(dev.freebuild.worlds.island.Reports.PERMISSION)) out.add("reports");
        if (s.hasPermission(GuiPack.PERMISSION)) out.add("guipack");
        return out;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("freebuild.admin") && !(args.length > 0 && partial(sender).contains(args[0].toLowerCase(Locale.ROOT)))) {
            Msg.send(sender, "no-permission");
            return true;
        }
        if (args.length == 0) {
            say(sender, """
                    /fbadmin info - loaded worlds and stats
                    /fbadmin tp <player> - enter any world (ignores privacy)
                    /fbadmin bypass - build anywhere
                    /fbadmin unload <player|all> - unload worlds now
                    /fbadmin delete <player> confirm - delete a world (goes to the recycle bin)
                    /fbadmin trash [player] - recycle bin: reset/deleted worlds (GUI)
                    /fbadmin restore <player> [n] - put back the n-th newest bin entry (default 1)
                    /fbadmin reports [list|close <id>] - reported worlds (GUI)
                    /fbadmin spotlight [list|rotate] - weekly spotlight worlds
                    /fbadmin template list|presets|generate|delete - terrain templates (overworld and nether)
                    /fbadmin nether <player> [template] - load/create someone's Nether
                    /fbadmin buildspawn - (re)generate the spawn hub (replaces everything within 110 blocks of 0,0!)
                    /fbadmin migrate <dryrun|run|stop> [limit] - move PlotSquared plots into worlds
                    /fbadmin feature <player> - toggle "featured" (shown first in the browser)
                    /fbadmin create <player> <flat|void|normal> - create a world for someone (<player>:2 = their second world, works everywhere here)
                    /fbadmin load <player> - load a world without entering it
                    /fbadmin probe <x1> <x2> <z> <y> [player] - list blocks along a line (museum or a player world)
                    /fbadmin levels reset|set|give - builder levels
                    /fbadmin manage <player|spawn|museum> - change any world's settings, members...
                    /fbadmin flag <player|spawn|museum> <flag> [on|off] - set a flag directly
                    /fbadmin lag [freeze|unfreeze <player|world>] - lag guard status
                    /fbadmin guipack [status|test|preview <menu>|icons|resend] - custom menu artwork
                    /fbadmin reload""");
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "info" -> {
                long loaded = plugin.worlds().loadedCount();
                say(sender, "Player worlds: " + plugin.store().all().size() + ", loaded now: " + loaded
                        + ", templates: " + plugin.templates().list(dev.freebuild.worlds.world.TemplateService.Dim.OVERWORLD).size() + " overworld / "
                        + plugin.templates().list(dev.freebuild.worlds.world.TemplateService.Dim.NETHER).size() + " nether"
                        + ", museum: " + (plugin.worlds().museumEnabled() ? "enabled" : "disabled"));
                for (World w : Bukkit.getWorlds()) {
                    if (!plugin.worlds().isManaged(w)) continue;
                    Island is = plugin.store().byWorld(w);
                    say(sender, " - " + (is != null ? is.label() : w.getName()) + ": " + w.getPlayers().size()
                            + " players, " + w.getLoadedChunks().length + " chunks");
                }
            }
            case "tp" -> {
                if (!(sender instanceof Player p) || args.length < 2) { say(sender, "/fbadmin tp <player>"); return true; }
                Island is = byName(args[1]);
                if (is == null) { Msg.send(p, "unknown-player", "player", args[1]); return true; }
                plugin.islands().teleport(p, is); // admins pass the privacy check, bans need freebuild.admin.banbypass
            }
            case "bypass" -> {
                if (!(sender instanceof Player p)) return true;
                Msg.send(p, "admin-bypass", "state", plugin.islands().toggleBypass(p) ? "on" : "off");
            }
            case "unload" -> {
                if (args.length < 2) { say(sender, "/fbadmin unload <player|all>"); return true; }
                if (args[1].equalsIgnoreCase("all")) {
                    say(sender, "Unloaded " + plugin.worlds().unloadAll() + " worlds.");
                } else {
                    Island is = byName(args[1]);
                    World w = is == null ? null : plugin.worlds().loaded(is);
                    say(sender, w == null ? "Not loaded." : plugin.worlds().unload(w, true) ? "Unloaded." : "Could not unload.");
                }
            }
            case "delete" -> {
                if (args.length < 3 || !args[2].equalsIgnoreCase("confirm")) {
                    say(sender, plugin.trash().enabled()
                            ? "This deletes the world (kept " + plugin.trash().keepDays() + " days in the recycle bin). /fbadmin delete <player> confirm"
                            : "This permanently deletes the world (recycle bin is off). /fbadmin delete <player> confirm");
                    return true;
                }
                Island is = byName(args[1]);
                if (is == null) { say(sender, "No world for " + args[1]); return true; }
                plugin.trash().discard(is, dev.freebuild.worlds.world.Trash.Kind.WORLD, "deleted by an admin", sender.getName())
                        .whenComplete((v, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
                    if (err != null) { say(sender, "Delete failed: " + err.getMessage()); return; }
                    plugin.store().remove(is);
                    say(sender, "Deleted the world of " + is.label() + "." + (plugin.trash().enabled()
                            ? " Undo with /fbadmin restore " + is.label() : ""));
                }));
            }
            case "trash", "bin" -> {
                java.util.UUID owner = null;
                if (args.length > 1) {
                    owner = ownerId(args[1]);
                    if (owner == null) { say(sender, "Nothing in the recycle bin for " + args[1]); return true; }
                }
                if (sender instanceof Player p) { plugin.menus().trash(p, owner, 0); return true; }
                var list = owner == null ? plugin.trash().all() : plugin.trash().list(owner);
                say(sender, "Recycle bin (" + list.size() + ", kept " + plugin.trash().keepDays() + " days):");
                java.util.Map<String, Integer> count = new java.util.HashMap<>();
                for (var e : list) {
                    int n = count.merge(e.owner() + ":" + e.number(), 1, Integer::sum); // the n for /fbadmin restore
                    say(sender, " - " + e.label() + " " + n + ": " + e.kind() + " " + new java.util.Date(e.time()) + " (" + e.reason() + ", by " + e.by() + ")");
                }
            }
            case "restore" -> {
                if (args.length < 2) { say(sender, "/fbadmin restore <player[:world number]> [n]  (n = 1 for the newest, see /fbadmin trash <player>)"); return true; }
                java.util.UUID owner = ownerId(args[1]);
                var list = owner == null ? List.<dev.freebuild.worlds.world.Trash.Entry>of()
                        : plugin.trash().list(owner, dev.freebuild.worlds.island.IslandStore.Ref.parse(args[1]).number());
                int n = 1;
                if (args.length > 2) {
                    try { n = Integer.parseInt(args[2]); } catch (NumberFormatException e) { say(sender, "Not a number: " + args[2]); return true; }
                }
                if (n < 1 || n > list.size()) { say(sender, "No bin entry #" + n + " for " + args[1] + " (" + list.size() + " entries)."); return true; }
                var entry = list.get(n - 1);
                say(sender, "Restoring " + entry.label() + "'s " + (entry.kind() == dev.freebuild.worlds.world.Trash.Kind.NETHER ? "Nether" : "world")
                        + " from " + new java.util.Date(entry.time()) + "...");
                plugin.trash().restore(entry, sender.getName()).whenComplete((is, err) ->
                        say(sender, err != null ? "Restore failed: " + err.getMessage() : "Restored. What they had before is now in the bin."));
            }
            case "reports" -> {
                String act = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
                if (act.equals("close") && args.length > 2) {
                    try {
                        var r = plugin.reports().get(Integer.parseInt(args[2].replace("#", "")));
                        if (r == null) { say(sender, "No report #" + args[2]); return true; }
                        plugin.reports().close(r, sender.getName());
                        say(sender, "Closed report #" + r.id + ".");
                    } catch (NumberFormatException e) {
                        say(sender, "/fbadmin reports close <id>");
                    }
                    return true;
                }
                if (sender instanceof Player p && !act.equals("list")) { plugin.menus().reports(p, 0, false); return true; }
                var open = plugin.reports().open();
                say(sender, open.size() + " open report(s):");
                for (var r : open) say(sender, " #" + r.id + " " + r.ownerName + "'s world (" + r.worldName + "): " + r.reason + " (by " + r.reporterName + ")");
            }
            case "spotlight" -> {
                var sp = plugin.spotlight();
                if (args.length > 1 && args[1].equalsIgnoreCase("rotate")) {
                    var picked = sp.rotate(true);
                    say(sender, picked.isEmpty() ? "No world qualified (public, active, enough likes/visits, not picked recently)."
                            : "New spotlight: " + String.join(", ", picked.stream().map(Island::label).toList()));
                    return true;
                }
                say(sender, "Spotlight " + (sp.enabled() ? "on" : "off") + ", next rotation " + new java.util.Date(sp.nextRotation()) + ". Now: "
                        + String.join(", ", sp.current().stream().map(Island::label).toList()));
                var cands = sp.candidates();
                say(sender, "Top candidates: " + String.join(", ", cands.stream().limit(8)
                        .map(e -> e.getKey().label() + String.format(" (%.0f)", e.getValue())).toList()));
            }
            case "template", "templates" -> {
                var ts = plugin.templates();
                String act = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "list";
                switch (act) {
                    case "list" -> {
                        for (var dim : dev.freebuild.worlds.world.TemplateService.Dim.values()) {
                            var list = ts.list(dim);
                            say(sender, dim.id + " (" + list.size() + "): " + String.join(", ",
                                    list.stream().map(t -> t.id() + (t.biome() == null ? "" : " [" + t.biome() + "]")).toList()));
                        }
                        if (ts.isGenerating()) say(sender, "A template is being generated right now.");
                    }
                    case "presets" -> {
                        int n = ts.generatePresets(sender);
                        say(sender, n == 0 ? "All premade templates exist already." : "Generating " + n + " premade templates one after another (watch the console).");
                    }
                    case "generate" -> {
                        // /fbadmin template generate <overworld|nether> <id> [biome|mixed] [seed] [display name...]
                        var dim = args.length > 2 ? dev.freebuild.worlds.world.TemplateService.Dim.parse(args[2]) : null;
                        if (dim == null || args.length < 4) {
                            say(sender, "/fbadmin template generate <overworld|nether> <id> [biome|mixed] [seed] [name...]");
                            return true;
                        }
                        String id = args[3].toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "");
                        org.bukkit.block.Biome biome = args.length > 4 ? dev.freebuild.worlds.world.TemplateService.biome(args[4]) : null;
                        if (args.length > 4 && !args[4].equalsIgnoreCase("mixed") && biome == null) {
                            say(sender, "Unknown biome " + args[4]);
                            return true;
                        }
                        long seed;
                        try {
                            seed = args.length > 5 ? Long.parseLong(args[5]) : ThreadLocalRandom.current().nextLong();
                        } catch (NumberFormatException e) {
                            seed = args[5].hashCode();
                        }
                        String name = args.length > 6 ? String.join(" ", java.util.Arrays.copyOfRange(args, 6, args.length)) : id;
                        org.bukkit.Material icon = dim == dev.freebuild.worlds.world.TemplateService.Dim.NETHER ? org.bukkit.Material.NETHERRACK : org.bukkit.Material.GRASS_BLOCK;
                        ts.queue(sender, dim, id, name, biome, icon, biome == null ? "Mixed terrain" : "Biome: " + args[4], seed);
                        say(sender, "Queued " + dim.id + " template '" + name + "'. Existing worlds made from it are not changed.");
                    }
                    case "delete" -> {
                        var dim = args.length > 2 ? dev.freebuild.worlds.world.TemplateService.Dim.parse(args[2]) : null;
                        if (dim == null || args.length < 4 || ts.get(dim, args[3]) == null) {
                            say(sender, "/fbadmin template delete <overworld|nether> <id>");
                            return true;
                        }
                        ts.delete(dim, args[3]);
                        say(sender, "Deleted " + dim.id + " template " + args[3] + ". Worlds already made from it keep their terrain.");
                    }
                    default -> say(sender, "/fbadmin template list | presets | generate <dim> <id> [biome] [seed] [name] | delete <dim> <id>");
                }
            }
            case "nether" -> {
                if (args.length < 2) { say(sender, "/fbadmin nether <player> [template]"); return true; }
                Island is = byName(args[1]);
                if (is == null) { say(sender, "No world for " + args[1]); return true; }
                if (!plugin.worlds().netherExists(is)) {
                    String id = args.length > 2 ? args[2] : (is.netherTemplate() != null ? is.netherTemplate()
                            : plugin.templates().fallback(dev.freebuild.worlds.world.TemplateService.Dim.NETHER) == null ? null : plugin.templates().fallback(dev.freebuild.worlds.world.TemplateService.Dim.NETHER).id());
                    if (id == null) { say(sender, "No Nether templates yet: /fbadmin template presets"); return true; }
                    is.netherTemplate(id);
                }
                World w = plugin.worlds().loadNether(is);
                say(sender, "Loaded " + w.getKey().asString() + " (template " + is.netherTemplate() + "), spawn "
                        + (int) is.netherSpawn(w).getX() + "," + (int) is.netherSpawn(w).getY() + "," + (int) is.netherSpawn(w).getZ());
                if (sender instanceof Player p) plugin.islands().teleportNether(p, is);
            }
            case "buildspawn" -> {
                long t = System.currentTimeMillis();
                plugin.buildSpawn();
                say(sender, "Generated the spawn hub in " + (System.currentTimeMillis() - t) + " ms and set the world spawn. Portals: spawn-portals.yml");
            }
            case "migrate" -> {
                String mode = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
                int limit = 0;
                if (args.length > 2) {
                    try { limit = Integer.parseInt(args[2]); } catch (NumberFormatException ignored) { }
                }
                switch (mode) {
                    case "dryrun", "dry" -> plugin.migrator().run(sender, true, 0);
                    case "run" -> plugin.migrator().run(sender, false, limit);
                    case "stop" -> {
                        plugin.migrator().stop();
                        say(sender, "Migration will pause after the current owner.");
                    }
                    default -> say(sender, "/fbadmin migrate <dryrun|run|stop> [limit]");
                }
            }
            case "feature" -> {
                if (args.length < 2) { say(sender, "/fbadmin feature <player>"); return true; }
                Island is = byName(args[1]);
                if (is == null) { say(sender, "No world for " + args[1]); return true; }
                is.featured(!is.featured());
                plugin.store().save(is);
                say(sender, is.label() + "'s world is " + (is.featured() ? "now featured." : "no longer featured."));
            }
            case "create" -> {
                if (args.length < 3 || IslandType.parse(args[2]) == null) { say(sender, "/fbadmin create <player[:world number]> <flat|void|normal>"); return true; }
                var ref = dev.freebuild.worlds.island.IslandStore.Ref.parse(args[1]);
                OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(ref.player());
                if (op == null) { say(sender, "Unknown player " + args[1]); return true; }
                plugin.islands().createFor(op.getUniqueId(), op.getName(), ref.number(), IslandType.parse(args[2]), args.length > 3 ? args[3] : null).whenComplete((is, err) ->
                        say(sender, err != null ? "Could not create: " + (err.getCause() != null ? err.getCause().getMessage() : err.getMessage())
                                : "Created " + is.type().displayName() + " world for " + is.label() + ", spawn y=" + (int) is.spawn((org.bukkit.World) null).getY()));
            }
            case "load" -> {
                if (args.length < 2) { say(sender, "/fbadmin load <player>"); return true; }
                Island is = byName(args[1]);
                if (is == null) { say(sender, "No world for " + args[1]); return true; }
                World w = plugin.worlds().load(is);
                say(sender, "Loaded " + w.getKey().asString() + " (unloads again when empty).");
            }
            case "probe" -> {
                if (args.length < 5) { say(sender, "/fbadmin probe <x1> <x2> <z> <y> [player]"); return true; }
                World w;
                if (args.length > 5) {
                    Island is = byName(args[5]);
                    if (is == null) { say(sender, "No world for " + args[5]); return true; }
                    w = plugin.worlds().load(is);
                } else {
                    w = plugin.worlds().loadMuseum();
                }
                if (w == null) { say(sender, "Museum not available."); return true; }
                int x1 = Integer.parseInt(args[1]), x2 = Integer.parseInt(args[2]);
                int z = Integer.parseInt(args[3]), y = Integer.parseInt(args[4]);
                StringBuilder sb = new StringBuilder();
                Material run = null;
                int runStart = x1;
                for (int x = x1; x <= x2 + 1; x++) {
                    Material m = x <= x2 ? w.getBlockAt(x, y, z).getType() : null;
                    if (m != run) {
                        if (run != null) sb.append(runStart).append("..").append(x - 1).append("=").append(run.name().toLowerCase()).append("  ");
                        run = m;
                        runStart = x;
                    }
                }
                say(sender, "y=" + y + " z=" + z + ": " + sb);
            }
            case "levels" -> {
                var lv = plugin.levels();
                String act = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
                switch (act) {
                    case "reset" -> {
                        if (args.length < 3) { say(sender, "/fbadmin levels reset <player|all>"); return true; }
                        if (args[2].equalsIgnoreCase("all")) {
                            say(sender, "Reset the levels of " + lv.resetAll() + " players. Everyone starts at level 1.");
                        } else {
                            OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(args[2]);
                            if (op == null) { say(sender, "Unknown player " + args[2]); return true; }
                            lv.reset(op.getUniqueId());
                            say(sender, "Reset " + op.getName() + " to level 1.");
                        }
                    }
                    case "set", "give" -> {
                        if (args.length < 4) { say(sender, "/fbadmin levels set <player> <level>  |  give <player> <xp>"); return true; }
                        Player target = Bukkit.getPlayerExact(args[2]);
                        OfflinePlayer op = target != null ? target : Bukkit.getOfflinePlayerIfCached(args[2]);
                        if (op == null) { say(sender, "Unknown player " + args[2]); return true; }
                        long n;
                        try { n = Long.parseLong(args[3]); } catch (NumberFormatException ex) { say(sender, "Not a number: " + args[3]); return true; }
                        if (act.equals("set")) {
                            lv.setLevel(op.getUniqueId(), (int) Math.max(1, n));
                            say(sender, op.getName() + " is now level " + lv.level(op.getUniqueId()) + ".");
                        } else if (target != null) {
                            lv.give(target, n, "from an admin");
                            say(sender, "Gave " + n + " XP to " + target.getName() + ".");
                        } else {
                            say(sender, "The player must be online to receive XP.");
                        }
                        lv.sync(op.getUniqueId());
                    }
                    default -> say(sender, "/fbadmin levels reset <player|all>  |  set <player> <level>  |  give <player> <xp>");
                }
            }
            case "manage" -> {
                if (!(sender instanceof Player p) || args.length < 2) { say(sender, "/fbadmin manage <player|spawn|museum>"); return true; }
                Island is = target(args[1]);
                if (is == null) { say(sender, "No world for " + args[1]); return true; }
                plugin.menus().manage(p, is);
            }
            case "flag" -> {
                if (args.length < 3) { say(sender, "/fbadmin flag <player|spawn|museum> <flag> [on|off]"); return true; }
                Island is = target(args[1]);
                if (is == null) { say(sender, "No world for " + args[1]); return true; }
                if (sender instanceof Player p && !plugin.islands().canManage(p, is)) { Msg.send(p, "no-permission"); return true; }
                Flag f = Flag.parse(args[2]);
                if (f == null) { say(sender, "Unknown flag. Flags: " + String.join(", ", java.util.Arrays.stream(Flag.values()).map(x -> x.key).toList())); return true; }
                boolean value = args.length > 3 ? args[3].matches("(?i)on|true|yes|allow|1") : !is.flag(f);
                is.flag(f, value);
                plugin.islands().settingsChanged(is);
                say(sender, is.name() + ": " + f.label + " = " + (value ? "on" : "off"));
            }
            case "lag" -> {
                var guard = plugin.lagGuard();
                if (args.length >= 3 && (args[1].equalsIgnoreCase("freeze") || args[1].equalsIgnoreCase("unfreeze"))) {
                    Island is = byName(args[2]);
                    World w = is != null ? plugin.worlds().loaded(is) : Bukkit.getWorld(args[2]);
                    if (w == null) { say(sender, "That world is not loaded."); return true; }
                    if (args[1].equalsIgnoreCase("freeze")) say(sender, "Frozen, removed " + guard.freeze(w, 60, "manual freeze by " + sender.getName()) + " entities.");
                    else { guard.unfreeze(w); say(sender, "Unfrozen."); }
                    return true;
                }
                say(sender, String.format("Server: %.1f ms/tick (TPS %.1f). Worst worlds:", guard.lastMspt(), Bukkit.getTPS()[0]));
                List<World> ws = new java.util.ArrayList<>(Bukkit.getWorlds());
                ws.sort((a, b) -> Double.compare(guard.score(b), guard.score(a)));
                for (int i = 0; i < Math.min(6, ws.size()); i++) say(sender, " - " + guard.describe(ws.get(i)));
            }
            case "guipack" -> guiPack(sender, args);
            case "reload" -> {
                plugin.reloadConfig();
                plugin.guiPack().reload();
                Msg.load(plugin);
                plugin.spawnListener().reload();
                plugin.lagGuard().reload();
                say(sender, "Reloaded config.yml, messages.yml and spawn-portals.yml.");
            }
            default -> say(sender, "Unknown subcommand. /fbadmin for help.");
        }
        return true;
    }

    private void guiPack(CommandSender sender, String[] args) {
        GuiPack pack = plugin.guiPack();
        String act = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "status";
        Player p = sender instanceof Player pl ? pl : null;
        switch (act) {
            case "status" -> pack.status().forEach(line -> say(sender, line));
            case "resend" -> {
                plugin.reloadConfig();
                pack.reload();
                say(sender, "Checking the pack again; everyone online gets it if it changed.");
            }
            case "test" -> {
                if (p == null) { Msg.send(sender, "player-only"); return; }
                Msg.send(p, pack.toggleTest(p) ? "guipack-test-on" : "guipack-test-off");
            }
            case "icons" -> {
                if (p == null) { Msg.send(sender, "player-only"); return; }
                pack.iconSheet(p, 0);
            }
            case "preview" -> {
                if (p == null) { Msg.send(sender, "player-only"); return; }
                GuiPack.MenuInfo m = args.length > 2 ? pack.menus().get(args[2].toLowerCase(Locale.ROOT)) : null;
                if (m == null) say(sender, "/fbadmin guipack preview <" + String.join("|", pack.menus().keySet()) + ">");
                else pack.preview(p, m);
            }
            default -> say(sender, "/fbadmin guipack status | test | preview <menu> | icons | resend");
        }
    }

    /** A player's world, or the spawn/museum settings. */
    private Island target(String name) {
        if (name.equalsIgnoreCase("spawn")) return plugin.special().spawn();
        if (name.equalsIgnoreCase("museum")) return plugin.special().museum();
        return byName(name);
    }

    /** A player's UUID by world owner name, cached name, or recycle bin entry. */
    private java.util.UUID ownerId(String name) {
        name = dev.freebuild.worlds.island.IslandStore.Ref.parse(name).player();
        for (Island is : plugin.store().all()) if (is.ownerName().equalsIgnoreCase(name)) return is.owner();
        for (var e : plugin.trash().all()) if (e.ownerName().equalsIgnoreCase(name)) return e.owner();
        OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(name);
        return op == null ? null : op.getUniqueId();
    }

    /** "Steve" (always world 1, never silently another one) or "Steve:2". */
    private Island byName(String name) {
        return plugin.store().byLabel(name);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("freebuild.admin")) {
            if (args.length == 1) return prefix(partial(sender), args[0]);
            if (!partial(sender).contains(args[0].toLowerCase(Locale.ROOT))) return List.of();
        }
        if (args.length == 1) {
            return prefix(List.of("info", "levels", "manage", "flag", "lag", "tp", "bypass", "feature", "trash", "restore", "reports", "spotlight", "guipack", "create", "load", "unload", "delete", "template", "nether", "buildspawn", "migrate", "probe", "reload"), args[0]);
        }
        if (args.length == 2) {
            return switch (args[0].toLowerCase(Locale.ROOT)) {
                case "migrate" -> prefix(List.of("dryrun", "run", "stop"), args[1]);
                case "lag" -> prefix(List.of("freeze", "unfreeze"), args[1]);
                case "levels" -> prefix(List.of("reset", "set", "give"), args[1]);
                case "reports" -> prefix(List.of("list", "close"), args[1]);
                case "spotlight" -> prefix(List.of("list", "rotate"), args[1]);
                case "guipack" -> prefix(List.of("status", "test", "preview", "icons", "resend"), args[1]);
                case "trash", "bin", "restore" -> prefix(plugin.trash().all().stream().map(e -> e.label()).distinct().toList(), args[1]);
                case "manage", "flag" -> {
                    List<String> names = new java.util.ArrayList<>(List.of("spawn", "museum"));
                    plugin.store().all().forEach(i -> names.add(i.label()));
                    yield prefix(names, args[1]);
                }
                case "template", "templates" -> prefix(List.of("list", "presets", "generate", "delete"), args[1]);
                case "nether" -> prefix(plugin.store().all().stream().map(Island::label).toList(), args[1]);
                case "tp", "load", "unload", "delete", "feature" -> prefix(plugin.store().all().stream().map(Island::label).toList(), args[1]);
                default -> List.of();
            };
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("guipack") && args[1].equalsIgnoreCase("preview")) {
            return prefix(List.copyOf(plugin.guiPack().menus().keySet()), args[2]);
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("flag")) {
            return prefix(java.util.Arrays.stream(Flag.values()).map(f -> f.key).toList(), args[2]);
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("flag")) return prefix(List.of("on", "off"), args[3]);
        return List.of();
    }
}
