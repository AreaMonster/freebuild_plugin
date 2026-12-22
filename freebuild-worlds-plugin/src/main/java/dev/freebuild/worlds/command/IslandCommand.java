package dev.freebuild.worlds.command;

import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.gui.Menus;
import dev.freebuild.worlds.island.Flag;
import dev.freebuild.worlds.island.Island;
import dev.freebuild.worlds.island.IslandType;
import dev.freebuild.worlds.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

public final class IslandCommand implements TabExecutor {

    private static final List<String> SUBS = List.of("help", "create", "home", "worlds", "visit", "trust", "untrust", "ban", "unban",
            "kick", "private", "public", "setspawn", "name", "desc", "greeting", "icon", "flag", "settings", "members", "info",
            "like", "random", "search", "reset", "museum", "spawn", "nether", "templates", "warp", "warps", "setwarp", "delwarp", "report");

    private final FreebuildWorlds plugin;

    public IslandCommand(FreebuildWorlds plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            Msg.send(sender, "player-only");
            return true;
        }
        Menus menus = plugin.menus();
        if (args.length == 0) {
            menus.main(p);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "help", "?" -> Msg.send(p, "help");
            case "create", "new" -> {
                if (!p.hasPermission("freebuild.island.create")) { Msg.send(p, "no-permission"); return true; }
                if (!plugin.islands().mayCreate(p)) { Msg.send(p, "already-have-island"); return true; }
                IslandType t = args.length > 1 ? IslandType.parse(args[1]) : null;
                if (t == null) menus.create(p);
                else if (t == IslandType.NORMAL && args.length < 3) {
                    menus.templatePicker(p, dev.freebuild.worlds.world.TemplateService.Dim.OVERWORLD, (pp, id) -> { pp.closeInventory(); plugin.islands().create(pp, t, id); }, menus::create);
                } else plugin.islands().create(p, t, args.length > 2 ? args[2] : null);
            }
            case "home", "h", "go", "tp" -> {
                int n = number(args, 1);
                if (n > 0) plugin.islands().home(p, n);
                else plugin.islands().home(p);
            }
            case "nether" -> {
                int n = number(args, 1);
                Island is = n > 0 ? plugin.store().get(p.getUniqueId(), n) : null;
                if (is != null) plugin.islands().nether(p, is);
                else if (n > 0) Msg.send(p, "no-world-number", "number", String.valueOf(n));
                else plugin.islands().nether(p);
            }
            case "worlds", "list" -> menus.worlds(p);
            case "templates", "gallery" -> menus.gallery(p);
            case "warp", "w" -> warp(p, args);
            case "warps" -> {
                Island is = args.length > 1 ? find(args[1]) : warpWorldHere(p);
                if (is == null) { Msg.send(p, args.length > 1 ? "unknown-player" : "no-island", "player", args.length > 1 ? args[1] : ""); return true; }
                menus.warps(p, is, pl -> pl.closeInventory());
            }
            case "report" -> {
                if (args.length < 2) menus.report(p);
                else menus.fileReport(p, String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
            }
            case "visit", "v" -> {
                if (args.length < 2) { menus.browse(p, 0, Menus.Sort.POPULAR, Menus.Filter.ACTIVE); return true; }
                Island is = number(args, 2) > 0 ? find(args[1] + ":" + number(args, 2)) : find(args[1]);
                if (is == null) {
                    // no exact match: show everything that contains the text
                    menus.browse(p, 0, Menus.Sort.POPULAR, Menus.Filter.ALL, String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
                    return true;
                }
                plugin.islands().teleport(p, is);
            }
            case "museum" -> plugin.islands().museum(p);
            case "search", "find" -> {
                if (args.length < 2) menus.search(p);
                else menus.browse(p, 0, Menus.Sort.POPULAR, Menus.Filter.ALL, String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
            }
            case "spawn", "hub", "lobby" -> plugin.islands().spawn(p);
            case "random", "rtp" -> plugin.islands().visitRandom(p);
            case "like", "unlike" -> {
                Island here = plugin.store().byWorld(p.getWorld());
                if (here == null) { Msg.send(p, "like-where"); return true; }
                if (here.isOwner(p.getUniqueId())) { Msg.send(p, "cannot-self"); return true; }
                boolean liked = plugin.islands().toggleLike(here, p);
                Msg.send(p, liked ? "liked" : "unliked", "name", here.name());
            }
            case "info" -> {
                Island is = args.length > 1 ? find(args[1]) : islandHere(p);
                if (is == null) { Msg.send(p, args.length > 1 ? "unknown-player" : "no-island", "player", args.length > 1 ? args[1] : ""); return true; }
                p.sendMessage(Msg.parse("<prefix><white><bold><name></bold> <gray>by <aqua><owner></aqua>"
                                + "\n<gray>Type: <white><type></white> · Visits: <white><visits></white> · Members: <white><members></white> · <state>",
                        "name", is.name(), "owner", is.ownerName(), "type", is.type().displayName(),
                        "visits", String.valueOf(is.visits()) + " · ❤ " + is.likes().size(), "members", String.valueOf(is.members().size()),
                        "state", is.isPrivate() ? "private" : "public"));
            }
            default -> ownerCommand(p, sub, args);
        }
        return true;
    }

    /** A world number (1-99) at that position, or 0. */
    private static int number(String[] args, int at) {
        return args.length > at && args[at].matches("[1-9][0-9]?") ? Integer.parseInt(args[at]) : 0;
    }

    /** Subcommands an admin may run on the world they stand in. */
    private static final java.util.Set<String> MANAGE = java.util.Set.of("settings", "flags", "flag", "set", "members", "team",
            "private", "lock", "public", "unlock", "open", "privacy", "setspawn", "sethome", "name", "rename", "desc",
            "description", "greeting", "welcome", "icon", "trust", "add", "untrust", "remove", "ban", "deny", "unban", "undeny", "kick",
            "setwarp", "delwarp");
    /** ...and the ones that make sense for spawn/museum. */
    private static final java.util.Set<String> SPECIAL_OK = java.util.Set.of("settings", "flags", "flag", "set", "setspawn", "sethome");

    /**
     * Commands that act on a world: the sender's own, or, for admins standing in a world they may
     * manage (freebuild.admin.worlds / .spawn / .museum), that world.
     */
    private void ownerCommand(Player p, String sub, String[] args) {
        Island is;
        Island here = plugin.islands().manageableHere(p);
        if (here != null && MANAGE.contains(sub)) {
            if (plugin.special().isSpecial(here) && !SPECIAL_OK.contains(sub)) {
                Msg.send(p, "not-for-special", "name", here.name());
                return;
            }
            is = here;
            Msg.send(p, "admin-editing", "name", here.name());
        } else {
            is = plugin.islands().own(p);
            if (is == null) {
                Msg.send(p, "no-island");
                return;
            }
            // with several worlds, standing in one is what makes clear which one is meant
            if (plugin.store().owned(p.getUniqueId()).size() > 1 && plugin.store().byWorld(p.getWorld()) != is) {
                if (sub.equals("reset")) { Msg.send(p, "reset-stand-in-it"); return; }
                Msg.send(p, "own-editing", "name", is.name(), "number", String.valueOf(is.number()));
            }
        }
        switch (sub) {
            case "settings", "flags" -> plugin.menus().settings(p, is);
            case "members", "team" -> plugin.menus().members(p, is);
            case "private", "lock" -> {
                plugin.islands().setPrivate(is, true);
                Msg.send(p, "privacy-now", "state", "private");
            }
            case "public", "unlock", "open" -> {
                plugin.islands().setPrivate(is, false);
                Msg.send(p, "privacy-now", "state", "public");
            }
            case "privacy" -> {
                plugin.islands().setPrivate(is, !is.isPrivate());
                Msg.send(p, "privacy-now", "state", is.isPrivate() ? "private" : "public");
            }
            case "setspawn", "sethome" -> {
                if (plugin.store().byWorld(p.getWorld()) != is) { Msg.send(p, "not-in-own-world"); return; }
                plugin.islands().setSpawn(is, p.getLocation());
                Msg.send(p, "spawn-set");
            }
            case "name", "rename" -> {
                if (args.length < 2) { Msg.send(p, "help"); return; }
                String name = String.join(" ", Arrays.copyOfRange(args, 1, args.length)).trim();
                if (name.length() > 32) { Msg.send(p, "name-too-long"); return; }
                is.name(name);
                plugin.store().save(is);
                Msg.send(p, "renamed", "name", name);
            }
            case "desc", "description" -> {
                String text = args.length < 2 ? null : String.join(" ", Arrays.copyOfRange(args, 1, args.length)).trim();
                is.description(text == null || text.equals("-") ? null : text.substring(0, Math.min(60, text.length())));
                plugin.store().save(is);
                Msg.send(p, "setting-changed", "setting", "Description", "value", is.description() == null ? "none" : is.description());
            }
            case "greeting", "welcome" -> {
                String text = args.length < 2 ? null : String.join(" ", Arrays.copyOfRange(args, 1, args.length)).trim();
                is.greeting(text == null || text.equals("-") ? null : text.substring(0, Math.min(60, text.length())));
                plugin.store().save(is);
                Msg.send(p, "setting-changed", "setting", "Welcome message", "value", is.greeting() == null ? "none" : is.greeting());
            }
            case "icon" -> {
                org.bukkit.Material held = p.getInventory().getItemInMainHand().getType();
                is.icon(held.isAir() ? null : held);
                plugin.store().save(is);
                Msg.send(p, "setting-changed", "setting", "Icon", "value", held.isAir() ? "your head" : held.getKey().getKey());
            }
            case "flag", "set" -> {
                if (args.length < 2) { plugin.menus().settings(p, is); return; }
                Flag f = Flag.parse(args[1]);
                if (f == null) {
                    Msg.send(p, "unknown-flag", "flags", String.join(", ", Arrays.stream(Flag.values()).map(x -> x.key).toList()));
                    return;
                }
                boolean value = args.length > 2 ? args[2].matches("(?i)on|true|yes|allow|1") : !is.flag(f);
                is.flag(f, value);
                plugin.islands().settingsChanged(is);
                Msg.send(p, "setting-changed", "setting", f.label, "value", value ? "on" : "off");
            }
            case "trust", "add" -> withTarget(p, args, target -> {
                if (target.getUniqueId().equals(p.getUniqueId())) { Msg.send(p, "cannot-self"); return; }
                if (plugin.islands().trust(is, target)) Msg.send(p, "trusted", "player", nameOf(target, args[1]));
                else Msg.send(p, "already-member", "player", nameOf(target, args[1]));
            });
            case "untrust", "remove" -> withTarget(p, args, target -> {
                if (plugin.islands().untrust(is, target)) Msg.send(p, "untrusted", "player", nameOf(target, args[1]));
                else Msg.send(p, "not-member", "player", nameOf(target, args[1]));
            });
            case "ban", "deny" -> withTarget(p, args, target -> {
                if (target.getUniqueId().equals(p.getUniqueId())) { Msg.send(p, "cannot-self"); return; }
                plugin.islands().ban(is, target);
                Msg.send(p, "banned", "player", nameOf(target, args[1]));
            });
            case "unban", "undeny" -> withTarget(p, args, target -> {
                plugin.islands().unban(is, target);
                Msg.send(p, "unbanned", "player", nameOf(target, args[1]));
            });
            case "kick" -> {
                if (args.length < 2) { Msg.send(p, "help"); return; }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null || !plugin.islands().kick(is, target)) Msg.send(p, "not-in-your-world", "player", args[1]);
                else Msg.send(p, "kicked", "player", target.getName());
            }
            case "setwarp" -> {
                if (args.length < 2) { Msg.send(p, "warp-bad-name"); return; }
                plugin.menus().setWarpFeedback(p, is, args[1]);
            }
            case "delwarp" -> {
                if (args.length < 2) { plugin.menus().warps(p, is, pl -> pl.closeInventory()); return; }
                if (plugin.islands().deleteWarp(is, args[1])) Msg.send(p, "warp-deleted", "warp", args[1]);
                else Msg.send(p, "warp-unknown", "warp", args[1]);
            }
            case "reset" -> {
                IslandType t = args.length > 1 ? IslandType.parse(args[1]) : null;
                if (t == null) { Msg.send(p, "reset-confirm", "type", "flat|void|normal"); return; }
                // /is reset <type> [template] confirm
                if (!args[args.length - 1].equalsIgnoreCase("confirm")) {
                    Msg.send(p, "reset-confirm", "type", t.name().toLowerCase() + (t == IslandType.NORMAL ? " <template>" : ""));
                    return;
                }
                String template = t == IslandType.NORMAL && args.length > 3 ? args[2] : null;
                plugin.islands().reset(p, is, t, template);
            }
            default -> Msg.send(p, "help");
        }
    }

    /** The world whose warps /is warps and /is warp <name> mean: the one you stand in, else your own. */
    private Island warpWorldHere(Player p) {
        Island here = plugin.store().byWorld(p.getWorld());
        return here != null ? here : plugin.islands().own(p);
    }

    /** /is warp <name> | /is warp <player> [name] */
    private void warp(Player p, String[] args) {
        if (args.length < 2) {
            Island is = warpWorldHere(p);
            if (is == null) { Msg.send(p, "no-island"); return; }
            plugin.menus().warps(p, is, pl -> pl.closeInventory());
            return;
        }
        if (args.length >= 3) {
            Island is = find(args[1]);
            if (is == null) { Msg.send(p, "unknown-player", "player", args[1]); return; }
            Island.Warp w = is.warp(args[2]);
            if (w == null) { Msg.send(p, "warp-unknown", "warp", args[2]); return; }
            plugin.islands().teleport(p, is, w);
            return;
        }
        // one word: a warp of the world you're in, then of your own world, then a player's world
        Island here = plugin.store().byWorld(p.getWorld());
        if (here != null && here.warp(args[1]) != null) { plugin.islands().teleport(p, here, here.warp(args[1])); return; }
        for (Island own : plugin.store().owned(p.getUniqueId())) {
            if (own.warp(args[1]) != null) { plugin.islands().teleport(p, own, own.warp(args[1])); return; }
        }
        Island other = find(args[1]);
        if (other == null) { Msg.send(p, "warp-unknown", "warp", args[1]); return; }
        if (other.warps().isEmpty()) plugin.islands().teleport(p, other);
        else plugin.menus().warps(p, other, pl -> pl.closeInventory());
    }

    private void withTarget(Player p, String[] args, java.util.function.Consumer<OfflinePlayer> action) {
        if (args.length < 2) { Msg.send(p, "help"); return; }
        OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(args[1]);
        if (target == null) { Msg.send(p, "unknown-player", "player", args[1]); return; }
        action.accept(target);
    }

    private static String nameOf(OfflinePlayer op, String fallback) {
        return op.getName() != null ? op.getName() : fallback;
    }

    private Island islandHere(Player p) {
        Island is = plugin.store().byWorld(p.getWorld());
        return is != null ? is : plugin.islands().own(p);
    }

    /** Finds an island by owner name (online, cached; "Steve:2" for their second one) or island name. */
    private Island find(String name) {
        var ref = dev.freebuild.worlds.island.IslandStore.Ref.parse(name);
        Player online = Bukkit.getPlayerExact(ref.player());
        Island hit = online == null ? null : plugin.store().get(online.getUniqueId(), ref.number());
        if (hit == null) hit = plugin.store().byLabel(name);
        if (hit != null) return hit;
        if (!ref.explicit()) {
            // no world 1 (deleted), but maybe another one
            for (Island is : plugin.store().all()) if (is.ownerName().equalsIgnoreCase(name)) return is;
        }
        for (Island is : plugin.store().all()) {
            if (is.rawName() != null && is.rawName().equalsIgnoreCase(name)) return is;
        }
        return null;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return prefix(SUBS, args[0]);
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2) {
            switch (sub) {
                case "create", "reset" -> { return prefix(List.of("flat", "void", "normal"), args[1]); }
                case "home", "h", "go", "tp", "nether" -> {
                    if (!(sender instanceof Player p)) return List.of();
                    List<Island> own = plugin.store().owned(p.getUniqueId());
                    return own.size() < 2 ? List.of() : prefix(own.stream().map(i -> String.valueOf(i.number())).toList(), args[1]);
                }
                case "flag", "flags", "set" -> { return prefix(Arrays.stream(Flag.values()).map(f -> f.key).toList(), args[1]); }
                case "warp", "w" -> {
                    List<String> names = new ArrayList<>();
                    if (sender instanceof Player p) {
                        Island here = plugin.store().byWorld(p.getWorld());
                        if (here != null) here.warps().values().forEach(w -> names.add(w.name()));
                        for (Island own : plugin.store().owned(p.getUniqueId())) own.warps().values().forEach(w -> names.add(w.name()));
                    }
                    for (Island is : plugin.store().all()) if (!is.warps().isEmpty()) names.add(is.label());
                    return prefix(names.stream().distinct().toList(), args[1]);
                }
                case "delwarp", "setwarp" -> {
                    if (!(sender instanceof Player p)) return List.of();
                    Island is = plugin.islands().manageableHere(p);
                    if (is == null) is = plugin.islands().own(p);
                    return is == null ? List.of() : prefix(is.warps().values().stream().map(Island.Warp::name).toList(), args[1]);
                }
                case "report" -> { return prefix(List.of("<reason>"), args[1]); }
                case "visit", "info", "warps" -> {
                    List<String> names = new ArrayList<>();
                    for (Island is : plugin.store().all()) names.add(is.label());
                    return prefix(names, args[1]);
                }
                case "trust", "untrust", "ban", "unban", "kick", "add", "remove" -> {
                    return prefix(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[1]);
                }
                default -> { return List.of(); }
            }
        }
        if (args.length == 3 && (sub.equals("create") || sub.equals("reset")) && args[1].equalsIgnoreCase("normal")) {
            List<String> ids = new java.util.ArrayList<>(plugin.templates().list(dev.freebuild.worlds.world.TemplateService.Dim.OVERWORLD).stream().map(t -> t.id()).toList());
            if (sub.equals("reset")) ids.add("confirm");
            return prefix(ids, args[2]);
        }
        if (args.length == 3 && sub.equals("reset")) return prefix(List.of("confirm"), args[2]);
        if (args.length == 4 && sub.equals("reset")) return prefix(List.of("confirm"), args[3]);
        if (args.length == 3 && (sub.equals("warp") || sub.equals("w"))) {
            Island is = find(args[1]);
            return is == null ? List.of() : prefix(is.warps().values().stream().map(Island.Warp::name).toList(), args[2]);
        }
        if (args.length == 3 && (sub.equals("flag") || sub.equals("flags") || sub.equals("set"))) return prefix(List.of("on", "off"), args[2]);
        return List.of();
    }

    static List<String> prefix(List<String> options, String typed) {
        String t = typed.toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(t)).limit(50).toList();
    }
}
