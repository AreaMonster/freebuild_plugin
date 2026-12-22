package dev.freebuild.worlds.gui;

import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.island.Flag;
import dev.freebuild.worlds.island.Island;
import dev.freebuild.worlds.island.IslandType;
import dev.freebuild.worlds.island.Reports;
import dev.freebuild.worlds.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;

import static dev.freebuild.worlds.util.Msg.esc;

/**
 * All chest menus of /is. Every menu has the same frame: a dark bar on top (with an info item in the
 * middle) and at the bottom (back on the left, close on the right), buttons in between.
 */
public final class Menus {

    private static final long WEEK = 7L * 24 * 3600 * 1000;

    public enum Sort {
        POPULAR("Most visited", Comparator.comparingInt(Island::visits).reversed()),
        TRENDING("Trending (7 days)", Comparator.<Island>comparingInt(i -> i.visitsSince(WEEK)).reversed()
                .thenComparing(Comparator.<Island>comparingInt(Island::visits).reversed())),
        LIKES("Most liked", Comparator.<Island>comparingInt(i -> i.likes().size()).reversed()
                .thenComparing(Comparator.<Island>comparingInt(Island::visits).reversed())),
        ACTIVE("Recently active", Comparator.<Island>comparingLong(i -> i.lastActive()).reversed()),
        NEWEST("Newest", Comparator.<Island>comparingLong(i -> i.created()).reversed()),
        NAME("Name", Comparator.comparing(i -> i.name().toLowerCase()));

        final String label;
        final Comparator<Island> comparator;

        Sort(String label, Comparator<Island> c) { this.label = label; this.comparator = c; }
        Sort next() { return values()[(ordinal() + 1) % values().length]; }
        Sort previous() { return values()[(ordinal() + values().length - 1) % values().length]; }
    }

    public enum Filter {
        ACTIVE("Active worlds"), ALL("All worlds"), FEATURED("Featured & spotlight"), ONLINE("Owner online"),
        LIKED("Worlds I liked"), MINE("Worlds I build in");
        final String label;
        Filter(String label) { this.label = label; }
        Filter next() { return values()[(ordinal() + 1) % values().length]; }
        Filter previous() { return values()[(ordinal() + values().length - 1) % values().length]; }
    }

    private static final long[] TIMES = {Island.TIME_CYCLE, 0, 6000, 12000, 13800, 18000};
    private static final String[] TIME_NAMES = {"Day/night cycle", "Morning", "Noon", "Sunset", "Dusk", "Midnight"};
    // icon names in the GUI pack, same order as TIMES and Island.Weather
    private static final String[] TIME_ICONS = {"time_cycle", "time_morning", "time_noon", "time_sunset", "time_dusk", "time_midnight"};
    private static final String[] WEATHER_ICONS = {"weather_clear", "weather_rain", "weather_natural"};
    private static final SimpleDateFormat DATE = new SimpleDateFormat("dd.MM.yyyy");
    static final String LINE = "<dark_gray><strikethrough>                              </strikethrough>";

    private final FreebuildWorlds plugin;
    private final ChatPrompt prompt;

    public Menus(FreebuildWorlds plugin, ChatPrompt prompt) {
        this.plugin = plugin;
        this.prompt = prompt;
    }

    // ================================================================== frame helpers

    /** A menu with dark top and bottom bars and a close button bottom-right. */
    static Menu frame(String id, int rows, String title) {
        Menu m = new Menu(id, rows, Msg.item(title));
        int size = rows * 9;
        for (int i = 0; i < 9; i++) m.set(i, Items.bar());
        for (int i = size - 9; i < size; i++) m.set(i, Items.bar());
        m.set(size - 1, Items.of("close", Material.BARRIER, "<red>Close"), (pl, c) -> {
            pl.closeInventory();
            pl.playSound(pl.getLocation(), Sound.UI_BUTTON_CLICK, 0.3f, 0.8f);
        });
        return m;
    }

    static void back(Menu m, String label, BiConsumer<Player, ClickType> action) {
        m.set(m.getInventory().getSize() - 9, Items.of("back", Material.ARROW, "<gray>« " + label), (pl, c) -> {
            click(pl);
            action.accept(pl, c);
        });
    }

    private static String templateIcon(dev.freebuild.worlds.world.TemplateService.Template t) {
        return "template_" + t.dim().id + "_" + t.id();
    }

    private static String categoryIcon(Flag.Category c) {
        return "category_" + c.name().toLowerCase(java.util.Locale.ROOT);
    }

    static void click(Player p) {
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.4f, 1.3f);
    }

    private static void open(Player p, Menu m) {
        m.open(p);
    }

    /** Back from a sub menu: the owner's main menu, or the admin manage menu. */
    private void back(Player p, Island is) {
        if (is.isOwner(p.getUniqueId())) main(p, is);
        else manage(p, is);
    }

    // ================================================================== main

    /** The menu of the own world the player stands in, otherwise of their first one. */
    public void main(Player p) {
        Island is = plugin.islands().own(p);
        if (is == null) create(p);
        else main(p, is);
    }

    /** The menu of one of the player's own worlds. */
    public void main(Player p, Island is) {
        if (!plugin.store().isCurrent(is)) { // deleted or restored while a menu was open
            main(p);
            return;
        }
        boolean several = plugin.store().owned(p.getUniqueId()).size() > 1;
        Menu m = frame("main", 5, several ? "<dark_gray>✦ " + esc(is.name()) : "<dark_gray>✦ Your world");
        World w = plugin.worlds().loaded(is);
        List<Player> here = w == null ? List.of() : w.getPlayers();

        // header: you and your world in numbers
        List<String> stats = new ArrayList<>();
        stats.add(LINE);
        stats.add("<gray>World: <white>" + esc(is.name()));
        stats.add("<gray>Visits: <white>" + is.visits() + " <dark_gray>(" + is.visitsSince(WEEK) + " this week)");
        stats.add("<gray>Likes: <red>❤ <white>" + is.likes().size());
        stats.add("<gray>Builders: <white>" + is.members().size());
        stats.add("<gray>Players here now: <white>" + here.size());
        stats.add("<gray>Visibility: " + (is.isPrivate() ? "<red>Private" : "<green>Public"));
        var lv = plugin.levels();
        stats.add(LINE);
        stats.add("<gray>Level: " + lv.badge(p.getUniqueId(), false) + " <gray>(" + lv.level(p.getUniqueId()) + ") · <"
                + lv.tier(p.getUniqueId()).color + ">" + lv.tier(p.getUniqueId()).label);
        stats.add("<dark_gray>[</dark_gray>" + lv.bar(p.getUniqueId(), false) + "<dark_gray>]</dark_gray> <gray>"
                + lv.xp(p.getUniqueId()) + "/" + lv.needed(lv.level(p.getUniqueId())) + " XP");
        stats.add("");
        stats.add("<yellow>Click: levels, achievements, top builders");
        ItemStack header = Items.of(Material.PLAYER_HEAD, "<gradient:#5ee7a0:#3fb8ff><bold>" + esc(p.getName()), stats.toArray(String[]::new));
        m.head(plugin, 4, header, p.getUniqueId(), p.getName());
        m.set(4, m.getInventory().getItem(4), (pl, c) -> { click(pl); plugin.levelMenus().profile(pl); });

        m.set(10, Items.of("home", Material.RED_BED, "<green><bold>Go home", "<gray>Teleport to <white>" + esc(is.name())),
                (pl, c) -> { pl.closeInventory(); plugin.islands().teleport(pl, is); });
        m.set(11, Items.of("visit_worlds", Material.COMPASS, "<aqua><bold>Visit worlds",
                "<gray>Browse, search and sort", "<gray>" + plugin.store().all().size() + " worlds to explore"),
                (pl, c) -> { click(pl); browse(pl, 0, Sort.TRENDING, Filter.ACTIVE); });
        m.set(12, Items.of("random_world", Material.ENDER_PEARL, "<light_purple><bold>Random world", "<gray>Surprise me!"),
                (pl, c) -> { pl.closeInventory(); plugin.islands().visitRandom(pl); });
        m.set(13, info(is));
        m.set(14, Items.of("members", Material.PLAYER_HEAD, "<yellow><bold>Members & visitors",
                "<gray>" + is.members().size() + " builder(s), " + is.banned().size() + " banned",
                "<gray>Kick or ban players in your world"), (pl, c) -> { click(pl); members(pl, is); });
        m.set(15, Items.of("settings", Material.COMPARATOR, "<gold><bold>Settings",
                "<gray>" + Flag.values().length + " flags, time, weather"), (pl, c) -> { click(pl); settings(pl, is); });
        m.set(16, privacyItem(is), (pl, c) -> {
            plugin.islands().setPrivate(is, !is.isPrivate());
            Msg.send(pl, "privacy-now", "state", is.isPrivate() ? "private" : "public");
            click(pl);
            main(pl, is);
        });

        boolean inOwn = plugin.store().byWorld(p.getWorld()) == is;
        m.set(19, Items.of("set_spawn", Material.LODESTONE, "<light_purple><bold>Set spawn here",
                inOwn ? "<gray>Visitors arrive where you stand" : "<red>Stand in your world first"), (pl, c) -> {
            if (plugin.store().byWorld(pl.getWorld()) != is) { Msg.send(pl, "not-in-own-world"); return; }
            plugin.islands().setSpawn(is, pl.getLocation());
            Msg.send(pl, "spawn-set");
            pl.closeInventory();
        });
        m.set(20, Items.of("customize", Material.ITEM_FRAME, "<aqua><bold>Customize", "<gray>Name, description, welcome message, icon"),
                (pl, c) -> { click(pl); customize(pl, is); });
        boolean hasNether = plugin.worlds().netherExists(is);
        m.set(21, Items.of("nether", Material.NETHERRACK, "<#ff6a3d><bold>Your Nether",
                hasNether ? "<gray>Teleport to your own Nether" : "<gray>Pick a Nether style and create it",
                "<gray>Nether portals in your world lead there too", "", hasNether ? "<yellow>Click to go" : "<yellow>Click to create"),
                (pl, c) -> { pl.closeInventory(); plugin.islands().nether(pl, is); });
        m.set(38, Items.of("build_in", Material.BRICKS, "<yellow><bold>Worlds I build in", "<gray>Worlds where you are a member"),
                (pl, c) -> { click(pl); browse(pl, 0, Sort.ACTIVE, Filter.MINE); });
        m.set(42, Items.of("gallery", Material.FILLED_MAP, "<aqua><bold>Terrain templates", "<gray>Look at every Overworld and Nether style",
                "<gray>you can choose from"), (pl, c) -> { click(pl); gallery(pl); });
        likeButton(m, 22, p);
        m.set(23, Items.of("spawn", Material.BEACON, "<white><bold>Spawn", "<gray>Back to the spawn hub"),
                (pl, c) -> { pl.closeInventory(); plugin.islands().spawn(pl); });
        if (plugin.worlds().museumEnabled()) {
            m.set(24, Items.of("museum", Material.BOOKSHELF, "<gold><bold>Museum", "<gray>Walk through the old Freebuild plot world"),
                    (pl, c) -> { pl.closeInventory(); plugin.islands().museum(pl); });
        }
        m.set(25, Items.of("reset", Material.TNT, "<red><bold>Reset world", "<gray>Delete everything and start over"),
                (pl, c) -> { click(pl); reset(pl, is); });

        m.set(40, Items.of("warps", Material.ENDER_EYE, "<green><bold>Warps",
                "<gray>" + is.warps().size() + " named spot(s) in your world", "<gray>Visitors can jump straight there",
                "", "<yellow>Click to open"), (pl, c) -> { click(pl); warps(pl, is, pp -> main(pp, is)); });
        reportButton(m, 43, p);
        if (several || plugin.islands().mayCreate(p)) {
            m.set(39, Items.of(Material.CHEST_MINECART, "<gradient:#5ee7a0:#3fb8ff><bold>Your worlds", several
                    ? "<gray>You are looking at <white>" + esc(is.name()) : "<gray>You can have another world",
                    "", several ? "<yellow>Click to switch" : "<yellow>Click to create it"), (pl, c) -> { click(pl); worlds(pl); });
        }

        // row 4: who is in your world right now
        visitorRow(m, 27, is, p, pl -> main(pl, is));
        adminButton(m, 36, p);
        open(p, m);
    }

    /** All worlds a player owns, and a button for another one if they may have more. */
    public void worlds(Player p) {
        List<Island> own = plugin.store().owned(p.getUniqueId());
        if (own.isEmpty()) {
            create(p);
            return;
        }
        Menu m = frame("worlds", 3, "<dark_gray>✦ Your worlds");
        int slot = 9;
        for (Island is : own) {
            if (slot > 17) break;
            World w = plugin.worlds().loaded(is);
            m.set(slot++, Items.of(is.icon() != null && is.icon().isItem() ? is.icon() : is.type().icon(), "<white><bold>" + esc(is.name()),
                    "<gray>World " + is.number() + " · <white>" + is.type().displayName(),
                    "<gray>Visits: <white>" + is.visits() + "  <red>❤ <white>" + is.likes().size(),
                    "<gray>Players here now: <white>" + (w == null ? 0 : w.getPlayers().size()),
                    is.isPrivate() ? "<red>Private" : "<green>Public", "",
                    "<yellow>Left-click: <white>go there", "<yellow>Right-click: <white>open its menu"), (pl, c) -> {
                if (c.isRightClick()) {
                    click(pl);
                    main(pl, is);
                } else {
                    pl.closeInventory();
                    plugin.islands().teleport(pl, is);
                }
            });
        }
        if (slot <= 17 && plugin.islands().mayCreate(p)) {
            m.set(slot, Items.of("create_info", Material.WRITABLE_BOOK, "<green><bold>+ Create another world",
                    "<gray>You can have <white>" + plugin.islands().maxWorlds(p) + "</white> worlds"), (pl, c) -> { click(pl); create(pl); });
        }
        back(m, "Your menu", (pl, c) -> main(pl));
        open(p, m);
    }

    /** Heads of the players currently in the world (left-click: kick, shift-click: ban). */
    private void visitorRow(Menu m, int firstSlot, Island is, Player viewer, java.util.function.Consumer<Player> reopen) {
        World w = plugin.worlds().loaded(is);
        if (w == null) return;
        int slot = firstSlot;
        for (Player other : w.getPlayers()) {
            if (slot >= firstSlot + 9) break;
            if (other.equals(viewer)) continue;
            boolean builder = is.canBuild(other.getUniqueId());
            boolean protectedPlayer = is.isOwner(other.getUniqueId()) || plugin.islands().bypassesBans(other);
            ItemStack head = Items.of(Material.PLAYER_HEAD, "<white>" + esc(other.getName()),
                    builder ? "<green>Builder" : "<gray>Visitor", protectedPlayer ? "<dark_gray>Can't be kicked" : "<yellow>Left-click: kick  ·  Shift-click: ban");
            m.head(plugin, slot, head, other.getUniqueId(), other.getName());
            m.set(slot, m.getInventory().getItem(slot), (pl, c) -> {
                if (protectedPlayer) return;
                if (c.isShiftClick()) {
                    plugin.islands().ban(is, other);
                    Msg.send(pl, "banned", "player", other.getName());
                } else if (plugin.islands().kick(is, other)) {
                    Msg.send(pl, "kicked", "player", other.getName());
                }
                click(pl);
                reopen.accept(pl);
            });
            slot++;
        }
    }

    /** For admins standing in a world they may manage (player world, spawn or museum). */
    private void adminButton(Menu m, int slot, Player p) {
        Island here = plugin.islands().manageableHere(p);
        if (here == null) return;
        boolean special = plugin.special().isSpecial(here);
        m.set(slot, Items.glint(Items.of("admin", Material.COMMAND_BLOCK, "<red><bold>⚙ Manage this world <dark_gray>(admin)",
                "<gray>" + (special ? esc(here.name()) : esc(here.name()) + " by " + esc(here.ownerName())),
                special ? "<gray>Flags, time, weather, spawn point" : "<gray>Flags, members, privacy, name...",
                "<yellow>Click to open")), (pl, c) -> { click(pl); manage(pl, here); });
    }

    /** Admin view of any world: everything the owner could change. */
    public void manage(Player p, Island is) {
        if (!plugin.islands().canManage(p, is)) {
            Msg.send(p, "no-permission");
            return;
        }
        boolean special = plugin.special().isSpecial(is);
        Menu m = frame("manage", 5, "<dark_red>⚙ Manage · " + esc(is.name()));
        m.set(4, special ? Items.of("server_world", Material.BEACON, "<white><bold>" + esc(is.name()), "<gray>Server world",
                "<dark_gray>Needs " + plugin.special().permission(is)) : info(is));
        m.set(11, Items.of("settings", Material.COMPARATOR, "<gold><bold>Settings", "<gray>Flags, time, weather"),
                (pl, c) -> { click(pl); settings(pl, is); });
        boolean inIt = special ? plugin.special().of(p.getWorld()) == is : plugin.store().byWorld(p.getWorld()) == is;
        m.set(15, Items.of("set_spawn", Material.LODESTONE, "<light_purple><bold>Set spawn here",
                inIt ? "<gray>Players arrive where you stand" : "<red>Stand in that world first"), (pl, c) -> {
            boolean there = special ? plugin.special().of(pl.getWorld()) == is : plugin.store().byWorld(pl.getWorld()) == is;
            if (!there) { Msg.send(pl, "not-in-own-world"); return; }
            plugin.islands().setSpawn(is, pl.getLocation());
            Msg.send(pl, "spawn-set");
            pl.closeInventory();
        });
        if (!special) {
            m.set(12, Items.of("members", Material.PLAYER_HEAD, "<yellow><bold>Members & visitors",
                    "<gray>" + is.members().size() + " builder(s), " + is.banned().size() + " banned"), (pl, c) -> { click(pl); members(pl, is); });
            m.set(13, Items.of("customize", Material.ITEM_FRAME, "<aqua><bold>Customize", "<gray>Name, description, welcome message, icon"),
                    (pl, c) -> { click(pl); customize(pl, is); });
            m.set(14, privacyItem(is), (pl, c) -> {
                plugin.islands().setPrivate(is, !is.isPrivate());
                click(pl);
                manage(pl, is);
            });
            m.set(21, Items.of("teleport", Material.ENDER_PEARL, "<light_purple><bold>Go there", "<gray>Teleport to this world's spawn"),
                    (pl, c) -> { pl.closeInventory(); plugin.islands().teleport(pl, is); });
            if (p.hasPermission("freebuild.admin")) {
                ItemStack feat = Items.of(is.featured() ? "featured_on" : "featured_off", Material.NETHER_STAR, is.featured() ? "<gold><bold>★ Featured" : "<gray><bold>Not featured",
                        "<gray>Featured worlds show first in the browser", "<gray>and on the spawn podium", "<yellow>Click to toggle");
                m.set(23, is.featured() ? Items.glint(feat) : feat, (pl, c) -> {
                    is.featured(!is.featured());
                    plugin.store().save(is);
                    click(pl);
                    manage(pl, is);
                });
            }
            visitorRow(m, 27, is, p, pl -> manage(pl, is));
        }
        back(m, "Your menu", (pl, c) -> main(pl));
        open(p, m);
    }

    /** When standing in someone else's world: a like button for it. */
    private void likeButton(Menu m, int slot, Player p) {
        Island here = plugin.store().byWorld(p.getWorld());
        if (here == null || here.isOwner(p.getUniqueId())) return;
        boolean liked = here.likes().contains(p.getUniqueId());
        ItemStack it = Items.of(liked ? "liked" : "like", liked ? Material.RED_DYE : Material.GRAY_DYE,
                liked ? "<red><bold>❤ You like this world" : "<white><bold>❤ Like this world",
                "<gray>" + esc(here.name()) + " by " + esc(here.ownerName()),
                "<gray>" + here.likes().size() + " like(s)", liked ? "<yellow>Click to unlike" : "<yellow>Click to like");
        m.set(slot, liked ? Items.glint(it) : it, (pl, c) -> {
            boolean now = plugin.islands().toggleLike(here, pl);
            pl.playSound(pl.getLocation(), now ? Sound.ENTITY_EXPERIENCE_ORB_PICKUP : Sound.UI_BUTTON_CLICK, 0.6f, 1.4f);
            if (now) Msg.send(pl, "liked", "name", here.name());
            main(pl);
        });
    }

    private ItemStack info(Island is) {
        List<String> lore = new ArrayList<>();
        lore.add(LINE);
        if (is.description() != null) lore.add("<white>" + esc(is.description()));
        lore.add("<gray>Owner: <white>" + esc(is.ownerName()));
        lore.add("<gray>Type: <white>" + is.type().displayName());
        lore.add("<gray>Visits: <white>" + is.visits() + "  <red>❤ <white>" + is.likes().size());
        lore.add("<gray>Created: <white>" + DATE.format(new Date(is.created())));
        if (is.featured()) lore.add("<gold>★ Featured world");
        if (is.spotlight()) lore.add("<#ffb84d>✦ In this week's spotlight");
        if (is.migrated()) lore.add("<dark_gray>Moved from the old plot world (" + is.migratedPlots().size() + " plot(s))");
        ItemStack it = Items.of(is.icon() != null ? "" : "world_info", icon(is), "<white><bold>" + esc(is.name()), lore.toArray(String[]::new));
        return is.highlighted() ? Items.glint(it) : it;
    }

    private static Material icon(Island is) {
        return is.icon() != null && is.icon().isItem() ? is.icon() : Material.NAME_TAG;
    }

    private ItemStack privacyItem(Island is) {
        return is.isPrivate()
                ? Items.of("private", Material.GRAY_DYE, "<red><bold>Private", "<gray>Only members can visit", "<yellow>Click to make public")
                : Items.of("public", Material.LIME_DYE, "<green><bold>Public", "<gray>Everyone can visit", "<yellow>Click to make private");
    }

    // ================================================================== create / reset

    public void create(Player p) {
        Menu m = frame("create", 5, "<dark_gray>✦ Create your world");
        m.set(4, Items.of("create_info", Material.WRITABLE_BOOK, "<gradient:#5ee7a0:#3fb8ff><bold>Your own 1000×1000 world",
                LINE, "<gray>Build anything, use <aqua>WorldEdit</aqua> and <aqua>Axiom</aqua>,",
                "<gray>invite friends, make it public or private.", "<gray>Pick a starting terrain below:"));
        typeButtons(m, (pl, type) -> {
            if (type == IslandType.NORMAL) {
                templatePicker(pl, dev.freebuild.worlds.world.TemplateService.Dim.OVERWORLD, (pp, id) -> { pp.closeInventory(); plugin.islands().create(pp, type, id); }, this::create);
            } else {
                pl.closeInventory();
                plugin.islands().create(pl, type, null);
            }
        });
        m.set(29, Items.of("spawn", Material.BEACON, "<white><bold>Spawn", "<gray>Back to the spawn hub"),
                (pl, c) -> { pl.closeInventory(); plugin.islands().spawn(pl); });
        m.set(30, Items.of("visit_worlds", Material.COMPASS, "<aqua><bold>Look around first", "<gray>Visit other players' worlds"),
                (pl, c) -> { click(pl); browse(pl, 0, Sort.TRENDING, Filter.ACTIVE); });
        m.set(32, Items.of("random_world", Material.ENDER_PEARL, "<light_purple><bold>Random world"),
                (pl, c) -> { pl.closeInventory(); plugin.islands().visitRandom(pl); });
        if (plugin.worlds().museumEnabled()) {
            m.set(33, Items.of("museum", Material.BOOKSHELF, "<gold><bold>Museum", "<gray>The old plot world"),
                    (pl, c) -> { pl.closeInventory(); plugin.islands().museum(pl); });
        }
        adminButton(m, 36, p);
        open(p, m);
    }

    private void reset(Player p, Island is) {
        Menu m = frame("reset", 4, "<dark_red>Reset · choose a new start");
        m.set(4, Items.of("reset", Material.TNT, "<red><bold>Start over", LINE, "<white>" + esc(is.name()) + " <gray>is deleted and created", "<gray>again with the terrain you pick."));
        typeButtons(m, (pl, type) -> {
            if (type == IslandType.NORMAL) {
                templatePicker(pl, dev.freebuild.worlds.world.TemplateService.Dim.OVERWORLD, (pp, id) -> confirmReset(pp, is, type, id), pp -> reset(pp, is));
            } else {
                confirmReset(pl, is, type, null);
            }
        });
        if (plugin.worlds().netherExists(is)) {
            m.set(22, Items.of("nether_reset", Material.NETHERRACK, "<#ff6a3d><bold>Reset only the Nether",
                    "<gray>Delete your Nether and pick a new style.", "<gray>Your main world stays as it is."),
                    (pl, c) -> templatePicker(pl, dev.freebuild.worlds.world.TemplateService.Dim.NETHER, (pp, id) -> confirmNetherReset(pp, is, id), pp -> reset(pp, is)));
        }
        back(m, "Back", (pl, c) -> main(pl, is));
        open(p, m);
    }

    private void typeButtons(Menu m, BiConsumer<Player, IslandType> onPick) {
        int[] slots = {11, 13, 15};
        IslandType[] types = IslandType.values();
        for (int i = 0; i < types.length; i++) {
            IslandType t = types[i];
            boolean available = t != IslandType.NORMAL || plugin.templates().has(dev.freebuild.worlds.world.TemplateService.Dim.OVERWORLD);
            m.set(slots[i], Items.of(available ? "type_" + t.name().toLowerCase(java.util.Locale.ROOT) : "empty", available ? t.icon() : Material.BARRIER, "<green><bold>" + t.displayName(),
                    LINE, "<gray>" + t.description(), "", available ? "<yellow>Click to choose" : "<red>Not set up yet"),
                    (pl, c) -> { if (available) onPick.accept(pl, t); });
        }
    }

    private void confirmReset(Player p, Island is, IslandType type, String template) {
        Menu m = frame("confirm", 3, "<dark_red>Really reset your world?");
        var t = template == null ? null : plugin.templates().get(dev.freebuild.worlds.world.TemplateService.Dim.OVERWORLD, template);
        m.set(11, Items.of("confirm_yes", Material.LIME_CONCRETE, "<red><bold>Yes, delete everything",
                "<gray>World: <white>" + esc(is.name()),
                "<gray>New type: <white>" + type.displayName() + (t != null ? " · " + esc(t.name()) : ""),
                "<gray>Your Nether is deleted too.", undoHint()), (pl, c) -> {
            pl.closeInventory();
            plugin.islands().reset(pl, is, type, template);
        });
        m.set(15, Items.of("confirm_no", Material.RED_CONCRETE, "<green><bold>No, keep my world"), (pl, c) -> { click(pl); main(pl, is); });
        open(p, m);
    }

    private void confirmNetherReset(Player p, Island is, String template) {
        Menu m = frame("confirm", 3, "<dark_red>Really reset your Nether?");
        var t = plugin.templates().get(dev.freebuild.worlds.world.TemplateService.Dim.NETHER, template);
        m.set(11, Items.of("confirm_yes", Material.LIME_CONCRETE, "<red><bold>Yes, delete my Nether",
                "<gray>World: <white>" + esc(is.name()),
                "<gray>New style: <white>" + (t != null ? esc(t.name()) : template), undoHint()), (pl, c) -> {
            pl.closeInventory();
            plugin.islands().resetNether(pl, is, template);
        });
        m.set(15, Items.of("confirm_no", Material.RED_CONCRETE, "<green><bold>No, keep it"), (pl, c) -> { click(pl); main(pl, is); });
        open(p, m);
    }

    // ================================================================== templates

    /**
     * Pick a template of one dimension. Left-click chooses, right-click opens a read-only preview.
     * {@code back} is where the back button goes.
     */
    public void templatePicker(Player p, dev.freebuild.worlds.world.TemplateService.Dim dim, BiConsumer<Player, String> onPick, java.util.function.Consumer<Player> back) {
        var templates = plugin.templates().list(dim);
        boolean nether = dim == dev.freebuild.worlds.world.TemplateService.Dim.NETHER;
        Menu m = frame(nether ? "templates_nether" : "templates", 5, nether ? "<dark_gray>✦ Choose your Nether" : "<dark_gray>✦ Choose your terrain");
        m.set(4, Items.of(nether ? "templates_nether" : "templates_overworld", nether ? Material.NETHERRACK : Material.GRASS_BLOCK, nether ? "<#ff6a3d><bold>Nether styles" : "<green><bold>Terrain styles",
                LINE, "<gray>Every world is a copy of one of these.", "<yellow>Left-click: <gray>choose", "<yellow>Right-click: <gray>walk through a preview first"));
        int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34};
        for (int i = 0; i < templates.size() && i < slots.length; i++) {
            var t = templates.get(i);
            m.set(slots[i], Items.of(templateIcon(t), t.icon(), (nether ? "<#ff6a3d><bold>" : "<green><bold>") + esc(t.name()),
                    "<gray>" + esc(t.description()), LINE,
                    "<gray>Biome: <white>" + (t.biome() == null ? "mixed" : t.biome().replace('_', ' ')),
                    "", "<yellow>Left-click: <white>choose this", "<yellow>Right-click: <white>preview"), (pl, c) -> {
                click(pl);
                if (c.isRightClick()) {
                    pl.closeInventory();
                    plugin.templates().preview(pl, t);
                } else {
                    onPick.accept(pl, t.id());
                }
            });
        }
        if (templates.isEmpty()) {
            m.set(22, Items.of("empty", Material.BARRIER, "<red><bold>No templates yet", "<gray>An admin has to run", "<white>/fbadmin template presets"));
        }
        back(m, "Back", (pl, c) -> back.accept(pl));
        open(p, m);
    }

    /** Every template of both dimensions, to look at (right/left-click: preview). */
    public void gallery(Player p) {
        Menu m = frame("gallery", 5, "<dark_gray>✦ Terrain templates");
        m.set(4, Items.of("gallery", Material.FILLED_MAP, "<aqua><bold>Terrain templates", LINE,
                "<gray>Click a style to walk through a preview.", "<gray>Pick one when you create or reset",
                "<gray>your world or your Nether."));
        int slot = 10;
        for (var t : plugin.templates().list(dev.freebuild.worlds.world.TemplateService.Dim.OVERWORLD)) {
            if (slot > 16) break;
            m.set(slot++, Items.of(templateIcon(t), t.icon(), "<green><bold>" + esc(t.name()), "<gray>" + esc(t.description()), "", "<yellow>Click to preview"),
                    (pl, c) -> { pl.closeInventory(); plugin.templates().preview(pl, t); });
        }
        slot = 28;
        for (var t : plugin.templates().list(dev.freebuild.worlds.world.TemplateService.Dim.NETHER)) {
            if (slot > 34) break;
            m.set(slot++, Items.of(templateIcon(t), t.icon(), "<#ff6a3d><bold>" + esc(t.name()), "<gray>" + esc(t.description()), "", "<yellow>Click to preview"),
                    (pl, c) -> { pl.closeInventory(); plugin.templates().preview(pl, t); });
        }
        m.set(19, Items.of("templates_overworld", Material.GRASS_BLOCK, "<green><bold>Overworld ↑"));
        m.set(37, Items.of("templates_nether", Material.NETHERRACK, "<#ff6a3d><bold>Nether ↑"));
        back(m, "Your menu", (pl, c) -> main(pl));
        open(p, m);
    }

    // ================================================================== browse

    public void browse(Player p, int page, Sort sort, Filter filter) {
        browse(p, page, sort, filter, null);
    }

    /** True if the world's name, owner or description contains the search text. */
    public static boolean matches(Island i, String query) {
        if (query == null || query.isBlank()) return true;
        String q = query.toLowerCase(java.util.Locale.ROOT).trim();
        return i.name().toLowerCase(java.util.Locale.ROOT).contains(q)
                || i.ownerName().toLowerCase(java.util.Locale.ROOT).contains(q)
                || (i.description() != null && i.description().toLowerCase(java.util.Locale.ROOT).contains(q));
    }

    public void search(Player p) {
        prompt.ask(p, "<gray>Type a <white>world name, player or word</white> to search for:", (pp, text) -> {
            if (text == null || text.equals("-")) browse(pp, 0, Sort.TRENDING, Filter.ACTIVE);
            else browse(pp, 0, Sort.POPULAR, Filter.ALL, text);
        });
    }

    public void browse(Player p, int page, Sort sort, Filter filter, String query) {
        UUID me = p.getUniqueId();
        String q = query == null || query.isBlank() ? null : query.trim();
        List<Island> list = plugin.store().all().stream()
                .filter(i -> plugin.islands().listedFor(p, i))
                .filter(i -> matches(i, q))
                .filter(i -> switch (filter) {
                    case ACTIVE -> plugin.islands().isActive(i) || i.canBuild(me);
                    case ALL -> true;
                    case FEATURED -> i.highlighted();
                    case ONLINE -> Bukkit.getPlayer(i.owner()) != null;
                    case LIKED -> i.likes().contains(me);
                    case MINE -> i.canBuild(me);
                })
                .sorted(Comparator.comparing((Island i) -> !i.featured()).thenComparing((Island i) -> !i.spotlight()).thenComparing(sort.comparator))
                .toList();
        int pages = Math.max(1, (list.size() + 44) / 45);
        int pg = Math.max(0, Math.min(page, pages - 1));
        String heading = q != null ? "\"" + esc(q.length() > 16 ? q.substring(0, 16) + "…" : q) + "\"" : filter.label;
        Menu m = new Menu("browse", 6, Msg.item("<dark_gray>✦ " + heading + " <gray>(" + (pg + 1) + "/" + pages + ")"));
        if (list.isEmpty()) {
            m.set(22, Items.of("empty", Material.BARRIER, "<red><bold>No worlds found",
                    q != null ? "<gray>Nothing matches <white>\"" + esc(q) + "\"" : "<gray>Nothing to show with this filter",
                    "<yellow>Try another search or filter"));
        }
        for (int i = 0; i < 45 && pg * 45 + i < list.size(); i++) {
            Island is = list.get(pg * 45 + i);
            World w = plugin.worlds().loaded(is);
            int here = w == null ? 0 : w.getPlayers().size();
            boolean online = Bukkit.getPlayer(is.owner()) != null;
            int week = is.visitsSince(WEEK);
            List<String> lore = new ArrayList<>();
            lore.add("<gray>by <white>" + esc(is.ownerName()) + (online ? " <green>● online" : ""));
            if (is.featured()) lore.add("<gold>★ Featured");
            if (is.spotlight()) lore.add("<#ffb84d>✦ Weekly spotlight");
            lore.add(LINE);
            if (is.description() != null) lore.add("<white>" + esc(is.description()));
            lore.add("<gray>" + is.type().displayName() + " · <white>" + is.visits() + "</white> visits · <red>❤</red> <white>" + is.likes().size());
            if (week > 0) lore.add("<gold>▲ " + week + " visit(s) this week");
            if (here > 0) lore.add("<aqua>● " + here + " player(s) here now");
            if (is.isPrivate()) lore.add("<red>Private");
            if (filter != Filter.ACTIVE && !plugin.islands().isActive(is)) {
                lore.add("<dark_gray>Inactive" + (is.activeSeen() > 0 ? " · last seen " + DATE.format(new Date(is.activeSeen())) : ""));
            }
            lore.add("");
            lore.add("<yellow>Click to visit");
            if (!is.warps().isEmpty()) lore.add("<yellow>Right-click: <white>" + is.warps().size() + " warp(s)");
            ItemStack item;
            if (is.icon() != null && is.icon().isItem()) {
                item = Items.of(is.icon(), "<white><bold>" + esc(is.name()), lore.toArray(String[]::new));
                if (is.highlighted()) Items.glint(item);
                m.set(i, item);
            } else {
                item = Items.of(Material.PLAYER_HEAD, "<white><bold>" + esc(is.name()), lore.toArray(String[]::new));
                if (is.highlighted()) Items.glint(item);
                m.head(plugin, i, item, is.owner(), is.ownerName());
            }
            m.set(i, m.getInventory().getItem(i), (pl, c) -> {
                if (c.isRightClick() && !is.warps().isEmpty()) {
                    click(pl);
                    warps(pl, is, pp -> browse(pp, pg, sort, filter, q));
                    return;
                }
                pl.closeInventory();
                plugin.islands().teleport(pl, is);
            });
        }
        for (int s = 45; s < 54; s++) m.set(s, Items.bar());
        if (pg > 0) m.set(45, Items.of("page_previous", Material.ARROW, "<yellow>« Previous page", "<gray>Page " + pg + " of " + pages),
                (pl, c) -> { click(pl); browse(pl, pg - 1, sort, filter, q); });
        ItemStack searchItem = q == null
                ? Items.of("search", Material.OAK_SIGN, "<aqua><bold>Search", "<gray>Find worlds by name, owner", "<gray>or description", "<yellow>Click and type in chat")
                : Items.glint(Items.of("search_active", Material.OAK_SIGN, "<aqua><bold>Search: <white>" + esc(q),
                    "<gray>" + list.size() + " result(s)", "<yellow>Left-click: new search", "<yellow>Right-click: clear"));
        m.set(46, searchItem, (pl, c) -> {
            click(pl);
            if (q != null && c.isRightClick()) browse(pl, 0, sort, filter, null);
            else search(pl);
        });
        m.set(47, cycler("sort", Material.HOPPER, "Sort", sort.label, java.util.Arrays.stream(Sort.values()).map(s -> s.label).toList(), sort.ordinal()),
                (pl, c) -> { click(pl); browse(pl, 0, c.isRightClick() ? sort.previous() : sort.next(), filter, q); });
        m.set(48, Items.of("random_world", Material.ENDER_PEARL, "<light_purple><bold>Random world"), (pl, c) -> { pl.closeInventory(); plugin.islands().visitRandom(pl); });
        m.set(49, Items.of("menu", Material.OAK_DOOR, "<gray>« Your menu"), (pl, c) -> { click(pl); main(pl); });
        m.set(50, Items.of("close", Material.BARRIER, "<red>Close"), (pl, c) -> pl.closeInventory());
        m.set(51, cycler("filter", Material.SPYGLASS, "Show", filter.label, java.util.Arrays.stream(Filter.values()).map(f -> f.label).toList(), filter.ordinal()),
                (pl, c) -> { click(pl); browse(pl, 0, sort, c.isRightClick() ? filter.previous() : filter.next(), q); });
        if (pg < pages - 1) m.set(53, Items.of("page_next", Material.ARROW, "<yellow>Next page »", "<gray>Page " + (pg + 2) + " of " + pages),
                (pl, c) -> { click(pl); browse(pl, pg + 1, sort, filter, q); });
        open(p, m);
    }

    /** A button that cycles through options; the lore lists all of them with the current one marked. */
    private static ItemStack cycler(String iconId, Material icon, String what, String current, List<String> options, int index) {
        List<String> lore = new ArrayList<>();
        for (int i = 0; i < options.size(); i++) {
            lore.add(i == index ? "<aqua>▶ <white>" + options.get(i) : "<dark_gray>  " + options.get(i));
        }
        lore.add("");
        lore.add("<yellow>Left-click: next  ·  Right-click: back");
        return Items.of(iconId, icon, "<gold><bold>" + what + ": <white>" + current, lore.toArray(String[]::new));
    }

    // ================================================================== settings

    public void settings(Player p, Island is) {
        boolean special = plugin.special().isSpecial(is);
        Menu m = frame("settings", 5, "<dark_gray>⚙ Settings · " + esc(is.name()));
        m.set(4, Items.of("settings", Material.COMPARATOR, "<gold><bold>World settings", LINE,
                "<gray>Pick a category to switch flags", "<gray>on and off, or change time and weather."));
        int[] slots = {11, 13, 15};
        Flag.Category[] cats = Flag.Category.values();
        for (int i = 0; i < cats.length; i++) {
            Flag.Category cat = cats[i];
            List<String> lore = new ArrayList<>();
            lore.add("<gray>" + cat.description);
            lore.add(LINE);
            for (Flag f : Flag.in(cat)) lore.add((is.flag(f) ? "<green>✔ " : "<red>✘ ") + "<gray>" + f.label);
            lore.add("");
            lore.add("<yellow>Click to edit");
            m.set(slots[i], Items.of(categoryIcon(cat), cat.icon, "<gold><bold>" + cat.label, lore.toArray(String[]::new)),
                    (pl, c) -> { click(pl); flags(pl, is, cat); });
        }
        int ti = 0;
        for (int i = 0; i < TIMES.length; i++) if (TIMES[i] == is.time()) ti = i;
        int timeIndex = ti;
        m.set(29, cycler(TIME_ICONS[timeIndex], Material.CLOCK, "Time", TIME_NAMES[timeIndex], List.of(TIME_NAMES), timeIndex), (pl, c) -> {
            int n = (timeIndex + (c.isRightClick() ? TIMES.length - 1 : 1)) % TIMES.length;
            is.time(TIMES[n]);
            changed(is);
            click(pl);
            settings(pl, is);
        });
        Island.Weather[] weathers = Island.Weather.values();
        List<String> weatherNames = List.of("Always clear", "Always rain", "Natural");
        m.set(31, cycler(WEATHER_ICONS[is.weather().ordinal()], is.weather() == Island.Weather.RAIN ? Material.WATER_BUCKET : Material.SUNFLOWER, "Weather",
                weatherNames.get(is.weather().ordinal()), weatherNames, is.weather().ordinal()), (pl, c) -> {
            int n = (is.weather().ordinal() + (c.isRightClick() ? weathers.length - 1 : 1)) % weathers.length;
            is.weather(weathers[n]);
            changed(is);
            click(pl);
            settings(pl, is);
        });
        if (!special) {
            m.set(33, privacyItem(is), (pl, c) -> {
                plugin.islands().setPrivate(is, !is.isPrivate());
                click(pl);
                settings(pl, is);
            });
        }
        m.set(40, Items.of("reset_flags", Material.WATER_BUCKET, "<white><bold>Reset flags", "<gray>Put every flag back to its default",
                "<red>Shift-click to confirm"), (pl, c) -> {
            if (!c.isShiftClick()) return;
            is.resetFlags();
            changed(is);
            pl.playSound(pl.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 0.5f, 1.6f);
            settings(pl, is);
        });
        back(m, "Back", (pl, c) -> back(pl, is));
        open(p, m);
    }

    /** A category page: every flag as its icon with an on/off switch right below it. */
    public void flags(Player p, Island is, Flag.Category cat) {
        List<Flag> flags = Flag.in(cat);
        Menu m = frame("flags_" + cat.name().toLowerCase(java.util.Locale.ROOT), 4, "<dark_gray>⚙ " + cat.label + " · " + esc(is.name()));
        m.set(4, Items.of(categoryIcon(cat), cat.icon, "<gold><bold>" + cat.label, LINE, "<gray>" + cat.description, "",
                "<gray>Click an icon or its switch to toggle."));
        int start = Math.max(0, (9 - flags.size()) / 2);
        for (int i = 0; i < flags.size() && i < 9; i++) {
            Flag f = flags.get(i);
            boolean on = is.flag(f);
            BiConsumer<Player, ClickType> toggle = (pl, c) -> {
                is.flag(f, !is.flag(f));
                changed(is);
                pl.playSound(pl.getLocation(), Sound.BLOCK_LEVER_CLICK, 0.5f, is.flag(f) ? 1.4f : 0.8f);
                flags(pl, is, cat);
            };
            ItemStack icon = Items.of("flag_" + f.key.replace('-', '_'), f.icon, (on ? "<green><bold>" : "<red><bold>") + f.label,
                    "<gray>" + f.description, "", "<gray>Now: " + Items.onOff(on) + (on == f.def ? " <dark_gray>(default)" : ""),
                    "<yellow>Click to toggle", "<dark_gray>/is flag " + f.key + " on|off");
            m.set(9 + start + i, on ? Items.glint(icon) : icon, toggle);
            ItemStack sw = on
                    ? Items.of("switch_on", Material.LIME_STAINED_GLASS_PANE, "<green><bold>✔ On", "<gray>" + f.label, "<yellow>Click to turn off")
                    : Items.of("switch_off", Material.RED_STAINED_GLASS_PANE, "<red><bold>✘ Off", "<gray>" + f.label, "<yellow>Click to turn on");
            m.set(18 + start + i, sw, toggle);
        }
        back(m, "Settings", (pl, c) -> settings(pl, is));
        open(p, m);
    }

    private void changed(Island is) {
        plugin.islands().settingsChanged(is);
    }

    // ================================================================== customize

    public void customize(Player p, Island is) {
        Menu m = frame("customize", 4, "<dark_gray>✎ Customize · " + esc(is.name()));
        m.set(4, info(is));
        m.set(10, Items.of("name", Material.NAME_TAG, "<white><bold>Name", "<gray>Now: <white>" + esc(is.name()), "", "<yellow>Click to change"),
                (pl, c) -> prompt.ask(pl, "<gray>Type the new <white>name</white> for the world (max 32):", (pp, text) -> {
                    if (text != null) {
                        if (text.length() > 32) { Msg.send(pp, "name-too-long"); return; }
                        is.name(text.equals("-") ? null : text);
                        plugin.store().save(is);
                        Msg.send(pp, "renamed", "name", is.name());
                    }
                    customize(pp, is);
                }));
        m.set(12, Items.of("description", Material.WRITABLE_BOOK, "<white><bold>Description",
                "<gray>Shown in the world browser", "<gray>Now: <white>" + (is.description() == null ? "<dark_gray>none" : esc(is.description())),
                "", "<yellow>Click to change"),
                (pl, c) -> prompt.ask(pl, "<gray>Type a short <white>description</white> (max 60):", (pp, text) -> {
                    if (text != null) {
                        is.description(text.equals("-") ? null : text.substring(0, Math.min(60, text.length())));
                        plugin.store().save(is);
                        Msg.send(pp, "setting-changed", "setting", "Description", "value", is.description() == null ? "none" : is.description());
                    }
                    customize(pp, is);
                }));
        m.set(14, Items.of("greeting", Material.OAK_SIGN, "<white><bold>Welcome message",
                "<gray>Shown as a title when someone arrives", "<gray>Now: <white>" + (is.greeting() == null ? "<dark_gray>none" : esc(is.greeting())),
                "", "<yellow>Click to change"),
                (pl, c) -> prompt.ask(pl, "<gray>Type the <white>welcome message</white> visitors see (max 60):", (pp, text) -> {
                    if (text != null) {
                        is.greeting(text.equals("-") ? null : text.substring(0, Math.min(60, text.length())));
                        plugin.store().save(is);
                        Msg.send(pp, "setting-changed", "setting", "Welcome message", "value", is.greeting() == null ? "none" : is.greeting());
                    }
                    customize(pp, is);
                }));
        Material held = p.getInventory().getItemInMainHand().getType();
        m.set(16, Items.of(is.icon() != null ? "" : "icon", icon(is), "<white><bold>Icon",
                "<gray>Shown in the world browser", "",
                held.isAir() ? "<yellow>Hold an item and click to use it" : "<yellow>Click to use the item in your hand",
                "<gray>Right-click to go back to the owner's head"), (pl, c) -> {
            Material h = pl.getInventory().getItemInMainHand().getType();
            is.icon(c.isRightClick() || h.isAir() ? null : h);
            plugin.store().save(is);
            click(pl);
            customize(pl, is);
        });
        back(m, "Back", (pl, c) -> back(pl, is));
        open(p, m);
    }

    // ================================================================== members

    public void members(Player p, Island is) {
        Menu m = frame("members", 6, "<dark_gray>☺ Members & visitors · " + esc(is.name()));
        m.set(4, Items.of("members", Material.PLAYER_HEAD, "<yellow><bold>Members & visitors", LINE,
                "<green>Rows 2–3: <gray>builders (shift-click: remove)",
                "<aqua>Row 4: <gray>players here now (click: kick, shift: ban)",
                "<red>Row 5: <gray>banned (shift-click: unban)"));
        int slot = 9;
        for (UUID u : is.members()) {
            if (slot >= 27) break;
            OfflinePlayer op = Bukkit.getOfflinePlayer(u);
            String name = op.getName() == null ? u.toString().substring(0, 8) : op.getName();
            ItemStack head = Items.of(Material.PLAYER_HEAD, "<green>" + esc(name),
                    "<gray>Can build here" + (op.isOnline() ? " <green>● online" : ""), "<red>Shift-click to remove");
            m.head(plugin, slot, head, u, name);
            m.set(slot, m.getInventory().getItem(slot), (pl, c) -> {
                if (!c.isShiftClick()) return;
                if (plugin.islands().untrust(is, op)) Msg.send(pl, "untrusted", "player", name);
                click(pl);
                members(pl, is);
            });
            slot++;
        }
        visitorRow(m, 27, is, p, pl -> members(pl, is));
        slot = 36;
        for (UUID u : is.banned()) {
            if (slot >= 45) break;
            OfflinePlayer op = Bukkit.getOfflinePlayer(u);
            String name = op.getName() == null ? u.toString().substring(0, 8) : op.getName();
            m.set(slot, Items.of("banned", Material.BARRIER, "<red>" + esc(name), "<gray>Banned from this world", "<yellow>Shift-click to unban"), (pl, c) -> {
                if (!c.isShiftClick()) return;
                if (plugin.islands().unban(is, op)) Msg.send(pl, "unbanned", "player", name);
                click(pl);
                members(pl, is);
            });
            slot++;
        }
        m.set(47, Items.of("add_builder", Material.EMERALD, "<green><bold>Add a builder", "<gray>Click and type a player name"),
                (pl, c) -> prompt.ask(pl, "<gray>Type the <white>player name</white> who may build here:", (pp, text) -> {
                    if (text != null) {
                        String name = text.split(" ")[0];
                        OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(name);
                        if (target == null) Msg.send(pp, "unknown-player", "player", name);
                        else if (target.getUniqueId().equals(is.owner())) Msg.send(pp, "cannot-self");
                        else if (plugin.islands().trust(is, target)) Msg.send(pp, "trusted", "player", name);
                        else Msg.send(pp, "already-member", "player", name);
                    }
                    members(pp, is);
                }));
        m.set(49, Items.of("members_help", Material.WRITABLE_BOOK, "<yellow><bold>Commands",
                "<white>/is trust <name> <gray>- may build", "<white>/is ban <name> <gray>- may not visit",
                "<white>/is kick <name> <gray>- send to spawn"));
        m.set(51, Items.of("ban", Material.IRON_BARS, "<red><bold>Ban a player", "<gray>Click and type a player name",
                "<gray>They can't visit and are sent to spawn"),
                (pl, c) -> prompt.ask(pl, "<gray>Type the <white>player name</white> to ban from this world:", (pp, text) -> {
                    if (text != null) {
                        String name = text.split(" ")[0];
                        OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(name);
                        if (target == null) Msg.send(pp, "unknown-player", "player", name);
                        else if (target.getUniqueId().equals(is.owner())) Msg.send(pp, "cannot-self");
                        else {
                            plugin.islands().ban(is, target);
                            Msg.send(pp, "banned", "player", name);
                        }
                    }
                    members(pp, is);
                }));
        back(m, "Back", (pl, c) -> back(pl, is));
        open(p, m);
    }

    private String undoHint() {
        return plugin.trash().enabled()
                ? "<gray>Staff can restore it for " + plugin.trash().keepDays() + " days."
                : "<red>This cannot be undone!";
    }

    // ================================================================== warps

    /** The warps of a world. Everyone who may visit can use them; owners/admins can edit them. */
    public void warps(Player p, Island is, java.util.function.Consumer<Player> back) {
        boolean manager = plugin.islands().canManage(p, is);
        Menu m = frame("warps", 6, "<dark_gray>✦ Warps · " + esc(is.name()));
        List<String> head = new ArrayList<>(List.of(LINE, "<gray>Named spots in <white>" + esc(is.name()), "<yellow>Click a warp to go there"));
        if (manager) {
            head.add("");
            head.add("<gray>Shift-left: use held item as icon");
            head.add("<gray>Shift-right: delete");
        }
        m.set(4, Items.of("warps", Material.ENDER_EYE, "<green><bold>Warps", head.toArray(String[]::new)));
        int slot = 9;
        for (Island.Warp w : List.copyOf(is.warps().values())) {
            if (slot >= 45) break;
            Material icon = w.icon() != null && w.icon().isItem() ? w.icon() : w.nether() ? Material.CRIMSON_NYLIUM : Material.ENDER_PEARL;
            List<String> lore = new ArrayList<>();
            lore.add("<gray>" + (w.nether() ? "<#ff6a3d>Nether</#ff6a3d>" : "Overworld") + " · " + (int) w.x() + ", " + (int) w.y() + ", " + (int) w.z());
            lore.add("");
            lore.add("<yellow>Click to go there");
            if (manager) lore.add("<dark_gray>Shift-left: icon · Shift-right: delete");
            m.set(slot++, Items.of(w.icon() != null ? "" : w.nether() ? "warp_nether" : "warp", icon, "<white><bold>" + esc(w.name()), lore.toArray(String[]::new)), (pl, c) -> {
                if (manager && c == ClickType.SHIFT_RIGHT) {
                    plugin.islands().deleteWarp(is, w.name());
                    Msg.send(pl, "warp-deleted", "warp", w.name());
                    click(pl);
                    warps(pl, is, back);
                } else if (manager && c == ClickType.SHIFT_LEFT) {
                    Material h = pl.getInventory().getItemInMainHand().getType();
                    is.warps().put(w.name().toLowerCase(java.util.Locale.ROOT),
                            new Island.Warp(w.name(), w.nether(), w.x(), w.y(), w.z(), w.yaw(), w.pitch(), h.isAir() ? null : h));
                    plugin.store().save(is);
                    click(pl);
                    warps(pl, is, back);
                } else {
                    pl.closeInventory();
                    plugin.islands().teleport(pl, is, w);
                }
            });
        }
        if (is.warps().isEmpty()) {
            m.set(22, Items.of("empty", Material.BARRIER, "<gray><bold>No warps yet",
                    manager ? "<gray>Stand somewhere nice and click" : "<gray>The owner hasn't set any",
                    manager ? "<gray>\"Add a warp here\" below" : ""));
        }
        if (manager) {
            boolean inIt = plugin.store().byWorld(p.getWorld()) == is;
            m.set(49, Items.of("warp_add", Material.LIME_DYE, "<green><bold>Add a warp here",
                    inIt ? "<gray>Saves where you stand right now" : "<red>Stand in this world first",
                    "<gray>" + is.warps().size() + "/" + plugin.islands().maxWarps(p) + " warps",
                    "<dark_gray>/is setwarp <name>"), (pl, c) -> {
                if (plugin.store().byWorld(pl.getWorld()) != is) { Msg.send(pl, "not-in-own-world"); return; }
                prompt.ask(pl, "<gray>Type a <white>name</white> for the warp (letters, numbers, - and _, max 16):", (pp, text) -> {
                    if (text != null && !text.equals("-")) setWarpFeedback(pp, is, text.trim());
                    warps(pp, is, back);
                });
            });
        }
        back(m, "Back", (pl, c) -> back.accept(pl));
        open(p, m);
    }

    /** Shared by the menu and /is setwarp. */
    public void setWarpFeedback(Player p, Island is, String name) {
        switch (plugin.islands().setWarp(p, is, name)) {
            case OK -> Msg.send(p, "warp-set", "warp", name);
            case REPLACED -> Msg.send(p, "warp-moved", "warp", name);
            case BAD_NAME -> Msg.send(p, "warp-bad-name");
            case NOT_HERE -> Msg.send(p, "not-in-own-world");
            case TOO_MANY -> Msg.send(p, "warp-too-many", "max", String.valueOf(plugin.islands().maxWarps(p)));
        }
    }

    // ================================================================== reports

    /** In someone else's world: report it. */
    private void reportButton(Menu m, int slot, Player p) {
        Island here = plugin.store().byWorld(p.getWorld());
        if (here == null || here.isOwner(p.getUniqueId())) return;
        m.set(slot, Items.of("report", Material.BELL, "<red><bold>Report this world",
                "<gray>" + esc(here.name()) + " by " + esc(here.ownerName()),
                "<gray>Tell the staff about something", "<gray>that breaks the rules"), (pl, c) -> { click(pl); report(pl); });
    }

    /** Pick a reason for reporting the world the player stands in. */
    public void report(Player p) {
        Island here = plugin.store().byWorld(p.getWorld());
        if (here == null) { Msg.send(p, "report-where"); return; }
        if (here.isOwner(p.getUniqueId())) { Msg.send(p, "cannot-self"); return; }
        Menu m = frame("report", 3, "<dark_red>Report · " + esc(here.name()));
        m.set(4, Items.of("report", Material.BELL, "<red><bold>Why are you reporting it?", LINE,
                "<gray>" + esc(here.name()) + " by " + esc(here.ownerName()),
                "<gray>Staff are told where you are standing,", "<gray>so stand near the problem."));
        Material[] icons = {Material.ROTTEN_FLESH, Material.OAK_SIGN, Material.REDSTONE, Material.PAPER, Material.WRITABLE_BOOK};
        String[] reasonIcons = {"reason_build", "reason_text", "reason_lag", "reason_copied", "reason_other"};
        int[] slots = {11, 12, 13, 14, 15};
        for (int i = 0; i < Reports.REASONS.size() && i < slots.length; i++) {
            String reason = Reports.REASONS.get(i);
            boolean other = i == Reports.REASONS.size() - 1;
            m.set(slots[i], Items.of(reasonIcons[i], icons[i], "<white><bold>" + reason, other ? "<gray>Type the reason in chat" : "<yellow>Click to report"), (pl, c) -> {
                if (other) {
                    prompt.ask(pl, "<gray>Describe the problem in a few words (max 120):", (pp, text) -> {
                        if (text != null && !text.equals("-")) fileReport(pp, text);
                    });
                } else {
                    pl.closeInventory();
                    fileReport(pl, reason);
                }
            });
        }
        open(p, m);
    }

    public void fileReport(Player p, String reason) {
        switch (plugin.reports().file(p, reason)) {
            case OK -> Msg.send(p, "report-sent");
            case OWN_WORLD -> Msg.send(p, "cannot-self");
            case NOT_A_WORLD -> Msg.send(p, "report-where");
            case ALREADY -> Msg.send(p, "report-already");
            case COOLDOWN -> Msg.send(p, "report-cooldown");
        }
    }

    /** Staff queue: open reports (oldest first) or recently handled ones. */
    public void reports(Player p, int page, boolean showClosed) {
        if (!p.hasPermission(Reports.PERMISSION)) { Msg.send(p, "no-permission"); return; }
        List<Reports.Report> list = showClosed ? plugin.reports().closed() : plugin.reports().open();
        int pages = Math.max(1, (list.size() + 35) / 36);
        int pg = Math.max(0, Math.min(page, pages - 1));
        Menu m = frame("reports", 6, (showClosed ? "<dark_gray>Handled reports" : "<dark_red>Open reports") + " <gray>(" + (pg + 1) + "/" + pages + ")");
        m.set(4, Items.of("report", Material.BELL, showClosed ? "<gray><bold>Handled reports" : "<red><bold>Open reports: " + list.size(), LINE,
                "<yellow>Left-click: <gray>teleport to the spot",
                showClosed ? "<yellow>Right-click: <gray>reopen" : "<yellow>Right-click: <gray>mark as handled",
                showClosed ? "" : "<yellow>Shift-right: <gray>handle all about that world",
                "<yellow>Shift-left: <gray>manage that world"));
        for (int i = 0; i < 36 && pg * 36 + i < list.size(); i++) {
            Reports.Report r = list.get(pg * 36 + i);
            int others = plugin.reports().about(r).size();
            List<String> lore = new ArrayList<>();
            lore.add("<gray>World: <white>" + esc(r.worldName) + " <gray>by <white>" + esc(r.ownerName));
            lore.add("<gray>Reason: <white>" + esc(r.reason));
            lore.add("<gray>From: <white>" + esc(r.reporterName) + " <gray>· " + ago(r.time));
            lore.add("<gray>Where: <white>" + (r.nether() ? "Nether " : "") + (int) r.x + ", " + (int) r.y + ", " + (int) r.z);
            if (!showClosed && others > 1) lore.add("<red>" + others + " open reports about this world");
            if (showClosed) lore.add("<gray>Handled by <white>" + esc(r.handledBy) + " <gray>· " + ago(r.handledAt));
            m.set(9 + i, Items.of(showClosed ? "report_handled" : others > 1 ? "report_urgent" : "report_open", showClosed ? Material.PAPER : others > 1 ? Material.RED_BANNER : Material.WRITABLE_BOOK,
                    (showClosed ? "<gray>" : "<red>") + "<bold>#" + r.id + " · " + esc(r.ownerName), lore.toArray(String[]::new)), (pl, c) -> {
                switch (c) {
                    case LEFT -> { pl.closeInventory(); plugin.reports().teleport(pl, r); }
                    case RIGHT -> {
                        if (showClosed) plugin.reports().reopen(r); else plugin.reports().close(r, pl.getName());
                        click(pl);
                        reports(pl, pg, showClosed);
                    }
                    case SHIFT_RIGHT -> {
                        if (!showClosed) Msg.send(pl, "reports-closed", "count", String.valueOf(plugin.reports().closeAll(r, pl.getName())), "owner", r.ownerName);
                        click(pl);
                        reports(pl, pg, showClosed);
                    }
                    case SHIFT_LEFT -> {
                        Island is = plugin.store().byWorldName(r.island());
                        if (is != null && plugin.islands().canManage(pl, is)) { click(pl); manage(pl, is); }
                    }
                    default -> { }
                }
            });
        }
        if (list.isEmpty()) m.set(31, Items.of("all_done", Material.LIME_DYE, "<green><bold>Nothing to do", "<gray>No " + (showClosed ? "handled" : "open") + " reports."));
        if (pg > 0) m.set(45, Items.of("page_previous", Material.ARROW, "<yellow>« Previous page"), (pl, c) -> { click(pl); reports(pl, pg - 1, showClosed); });
        m.set(49, Items.of(showClosed ? "report_open" : "report_handled", showClosed ? Material.WRITABLE_BOOK : Material.PAPER, showClosed ? "<red><bold>Show open reports" : "<gray><bold>Show handled reports",
                "<gray>Handled reports are kept 30 days"), (pl, c) -> { click(pl); reports(pl, 0, !showClosed); });
        if (pg < pages - 1) m.set(53, Items.of("page_next", Material.ARROW, "<yellow>Next page »"), (pl, c) -> { click(pl); reports(pl, pg + 1, showClosed); });
        open(p, m);
    }

    // ================================================================== recycle bin (admins)

    /** Deleted and reset worlds. {@code owner} null = everyone. */
    public void trash(Player p, UUID owner, int page) {
        if (!p.hasPermission("freebuild.admin")) { Msg.send(p, "no-permission"); return; }
        var bin = plugin.trash();
        List<dev.freebuild.worlds.world.Trash.Entry> list = owner == null ? bin.all() : bin.list(owner);
        int pages = Math.max(1, (list.size() + 35) / 36);
        int pg = Math.max(0, Math.min(page, pages - 1));
        Menu m = frame("trash", 6, "<dark_gray>♻ Recycle bin <gray>(" + (pg + 1) + "/" + pages + ")");
        m.set(4, Items.of("trash", Material.COMPOSTER, "<green><bold>Recycle bin", LINE,
                "<gray>Reset and deleted worlds are kept", "<gray>for <white>" + bin.keepDays() + " days<gray>, then deleted for good.",
                "", "<yellow>Click: <gray>restore", "<yellow>Shift-right: <gray>delete now"));
        for (int i = 0; i < 36 && pg * 36 + i < list.size(); i++) {
            var e = list.get(pg * 36 + i);
            boolean nether = e.kind() == dev.freebuild.worlds.world.Trash.Kind.NETHER;
            ItemStack it = Items.of(nether ? "trash_nether" : "trash_world", nether ? Material.NETHERRACK : Material.GRASS_BLOCK,
                    "<white><bold>" + esc(e.label()) + (nether ? " <#ff6a3d>· Nether" : ""),
                    "<gray>" + esc(e.reason()) + " <gray>by <white>" + esc(e.by()),
                    "<gray>" + new SimpleDateFormat("dd.MM.yyyy HH:mm").format(new Date(e.time())) + " · " + ago(e.time()),
                    "<gray>Contains: <white>" + (e.hasWorld() ? "world" : "") + (e.hasWorld() && e.hasNether() ? " + " : "") + (e.hasNether() ? "Nether" : ""),
                    "<dark_gray>Deleted for good in " + bin.daysLeft(e) + " day(s)",
                    "", "<yellow>Click to restore");
            m.set(9 + i, it, (pl, c) -> {
                click(pl);
                if (c == ClickType.SHIFT_RIGHT) confirmTrashDelete(pl, e, owner);
                else confirmRestore(pl, e, owner);
            });
        }
        if (list.isEmpty()) m.set(31, Items.of("all_done", Material.LIME_DYE, "<green><bold>Empty", "<gray>Nothing in the recycle bin."));
        if (pg > 0) m.set(45, Items.of("page_previous", Material.ARROW, "<yellow>« Previous page"), (pl, c) -> { click(pl); trash(pl, owner, pg - 1); });
        if (pg < pages - 1) m.set(53, Items.of("page_next", Material.ARROW, "<yellow>Next page »"), (pl, c) -> { click(pl); trash(pl, owner, pg + 1); });
        open(p, m);
    }

    private void confirmRestore(Player p, dev.freebuild.worlds.world.Trash.Entry e, UUID owner) {
        Island current = plugin.store().get(e.owner(), e.number());
        boolean nether = e.kind() == dev.freebuild.worlds.world.Trash.Kind.NETHER;
        Menu m = frame("confirm", 3, "<dark_green>Restore " + esc(e.label()) + (nether ? "'s Nether" : "'s world") + "?");
        m.set(11, Items.of("confirm_yes", Material.LIME_CONCRETE, "<green><bold>Yes, restore it",
                current == null ? "<gray>There is no such world right now." : "<gray>What they have now goes into the bin,",
                current == null ? "" : "<gray>so this can be undone too."), (pl, c) -> {
            pl.closeInventory();
            Msg.send(pl, "restore-started", "owner", e.label());
            plugin.trash().restore(e, pl.getName()).whenComplete((is, err) -> {
                if (err != null) Msg.send(pl, "create-failed", "reason", String.valueOf(err.getMessage()));
                else Msg.send(pl, "restore-done", "owner", e.label());
            });
        });
        m.set(15, Items.of("confirm_no", Material.RED_CONCRETE, "<red><bold>Cancel"), (pl, c) -> { click(pl); trash(pl, owner, 0); });
        open(p, m);
    }

    private void confirmTrashDelete(Player p, dev.freebuild.worlds.world.Trash.Entry e, UUID owner) {
        Menu m = frame("confirm", 3, "<dark_red>Delete for good?");
        m.set(11, Items.of("confirm_delete", Material.LAVA_BUCKET, "<red><bold>Yes, delete it now", "<gray>" + esc(e.label()) + " · " + esc(e.reason()),
                "<red>This cannot be undone!"), (pl, c) -> {
            plugin.trash().purge(e).whenComplete((v, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
                if (pl.isOnline()) trash(pl, owner, 0);
            }));
        });
        m.set(15, Items.of("confirm_no", Material.RED_CONCRETE, "<green><bold>No, keep it"), (pl, c) -> { click(pl); trash(pl, owner, 0); });
        open(p, m);
    }

    /** "5 min ago", "3 h ago", "2 days ago". */
    static String ago(long t) {
        long s = Math.max(0, (System.currentTimeMillis() - t) / 1000);
        if (s < 3600) return Math.max(1, s / 60) + " min ago";
        if (s < 86400) return s / 3600 + " h ago";
        return s / 86400 + " day(s) ago";
    }
}
