package dev.freebuild.worlds.gui;

import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.level.Achievement;
import dev.freebuild.worlds.level.LevelService;
import dev.freebuild.worlds.level.Tier;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static dev.freebuild.worlds.gui.Menus.LINE;
import static dev.freebuild.worlds.util.Msg.esc;

/** /level: profile, tiers, streak, how to earn XP, achievements and the top builders. */
public final class LevelMenus {

    private final FreebuildWorlds plugin;

    public LevelMenus(FreebuildWorlds plugin) {
        this.plugin = plugin;
    }

    private LevelService lv() { return plugin.levels(); }

    private static String progressBar(long have, long target) {
        int filled = target <= 0 ? 10 : (int) Math.round(Math.min(1.0, have / (double) target) * 10);
        StringBuilder sb = new StringBuilder("<green>");
        for (int i = 0; i < 10; i++) {
            if (i == filled) sb.append("<dark_gray>");
            sb.append('■');
        }
        return sb.toString();
    }

    // ================================================================== profile

    public void profile(Player p) {
        UUID u = p.getUniqueId();
        LevelService.Data d = lv().get(u);
        Tier tier = Tier.of(d.level());
        Tier next = tier.next();
        Menu m = Menus.frame("level", 5, "<dark_gray>✦ Level · " + esc(p.getName()));

        ItemStack head = Items.of(Material.PLAYER_HEAD, "<" + tier.color + "><bold>" + esc(p.getName()),
                LINE, "<gray>Level " + lv().badge(u, false) + " <gray>(" + d.level() + ")",
                "<gray>Tier: <" + tier.color + ">" + tier.label,
                "<dark_gray>[</dark_gray>" + lv().bar(u, false) + "<dark_gray>]</dark_gray> <gray>" + d.xp() + "/" + lv().needed(d.level()) + " XP");
        m.head(plugin, 4, head, u, p.getName());

        m.set(10, Items.glint(Items.of("level", Material.EXPERIENCE_BOTTLE, "<green><bold>Level " + d.level(),
                LINE,
                "<gray>Badge: " + lv().badge(u, false),
                "<gray>Progress: <yellow>" + d.xp() + "</yellow><dark_gray>/</dark_gray><gold>" + lv().needed(d.level()) + " XP",
                "<dark_gray>[</dark_gray>" + lv().bar(u, false) + "<dark_gray>]</dark_gray> <aqua>" + Math.round(lv().progress(u) * 100) + "%",
                "<gray>Total earned: <white>" + d.total() + " XP")));

        List<String> tiers = new ArrayList<>();
        tiers.add(LINE);
        for (Tier t : Tier.values()) {
            boolean reached = d.level() >= t.minLevel;
            tiers.add((t == tier ? "<white>▶ " : "  ") + (reached ? "<" + t.color + ">" : "<dark_gray>") + t.label
                    + " <gray>· level " + t.minLevel + (reached ? " <green>✔" : ""));
        }
        tiers.add("");
        tiers.add(next == null ? "<gold>You reached the highest tier!"
                : "<gray>Next: <" + next.color + ">" + next.label + "</" + next.color + "> <gray>at level <white>" + next.minLevel);
        m.set(12, Items.of("tier_" + tier.name().toLowerCase(Locale.ROOT), tier.icon, "<" + tier.color + "><bold>Tier: " + tier.label, tiers.toArray(String[]::new)));

        m.set(14, Items.of("streak", Material.CLOCK, "<gold><bold>Login streak: " + d.streak() + " day(s)",
                LINE,
                "<gray>Today's bonus: <green>+" + lv().dailyBonus(d.streak()) + " XP",
                "<gray>Tomorrow: <green>+" + lv().dailyBonus(d.streak() + 1) + " XP <gray>(if you come back)",
                "<gray>The bonus grows for " + lv().config("streak-max-days", 7) + " days in a row."));

        m.set(16, Items.of("statistics", Material.BOOK, "<aqua><bold>Statistics",
                LINE,
                "<gray>Time spent building: <white>" + String.format(Locale.ROOT, "%.1f", d.buildMinutes() / 60.0) + " h",
                "<gray>Worlds explored: <white>" + d.worldsVisited(),
                "<gray>Achievements: <white>" + achievementsUnlocked(d) + "/" + Achievement.values().length));

        m.set(29, Items.of("xp_help", Material.KNOWLEDGE_BOOK, "<yellow><bold>How to earn XP",
                LINE,
                "<green>+" + lv().xpFor("build-minute", 5) + "</green> <gray>every minute you build",
                "<dark_gray>  (by hand, WorldEdit or Axiom, in your worlds)",
                "<green>+" + lv().xpFor("active-minute", 1) + "</green> <gray>every active minute online",
                "<green>+" + lv().dailyBonus(1) + "–" + lv().dailyBonus(99) + "</green> <gray>daily bonus (grows with your streak)",
                "<green>+" + lv().xpFor("explore", 3) + "</green> <gray>per new world you visit each day (max " + lv().config("explore-per-day", 15) + ")",
                "<green>+" + lv().xpFor("visit-received", 5) + "</green> <gray>per player visiting your world each day",
                "<green>+" + lv().xpFor("like-received", 25) + "</green> <gray>per player who likes your world",
                "<green>+25–2500</green> <gray>for every achievement",
                "",
                "<dark_gray>Placing and breaking blocks over and",
                "<dark_gray>over doesn't give extra XP."));

        m.set(31, Items.glint(Items.of("achievements", Material.NETHER_STAR, "<gold><bold>Achievements",
                "<gray>" + achievementsUnlocked(d) + " of " + Achievement.values().length + " unlocked", "", "<yellow>Click to view")),
                (pl, c) -> { Menus.click(pl); achievements(pl); });
        m.set(33, Items.of("leaderboard", Material.DIAMOND, "<aqua><bold>Top builders", "<gray>The highest levels on the server", "", "<yellow>Click to view"),
                (pl, c) -> { Menus.click(pl); leaderboard(pl); });

        Menus.back(m, "Your menu", (pl, c) -> plugin.menus().main(pl));
        m.open(p);
    }

    private static long achievementsUnlocked(LevelService.Data d) {
        return java.util.Arrays.stream(Achievement.values()).filter(d::has).count();
    }

    // ================================================================== achievements

    public void achievements(Player p) {
        UUID u = p.getUniqueId();
        LevelService.Data d = lv().get(u);
        Menu m = Menus.frame("achievements", 5, "<dark_gray>✦ Achievements · " + achievementsUnlocked(d) + "/" + Achievement.values().length);
        m.set(4, Items.of("achievements", Material.NETHER_STAR, "<gold><bold>Achievements", LINE,
                "<gray>Each one pays out XP once.", "<gray>Unlocked ones glow."));
        int slot = 9;
        for (Achievement a : Achievement.values()) {
            if (slot >= 36) break;
            boolean done = d.has(a);
            long have = lv().progress(u, a);
            List<String> lore = new ArrayList<>();
            lore.add("<gray>" + a.description);
            lore.add(LINE);
            if (done) {
                lore.add("<green>✔ Unlocked");
            } else if (a.target > 1) {
                lore.add("<dark_gray>[</dark_gray>" + progressBar(have, a.target) + "<dark_gray>]</dark_gray> <white>" + have + "<gray>/" + a.target);
            } else {
                lore.add("<red>✘ Not yet");
            }
            lore.add("<gray>Reward: <green>+" + a.xp + " XP");
            ItemStack it = Items.of(done ? "achievement_" + a.name().toLowerCase(Locale.ROOT) : "achievement_locked", done ? a.icon : Material.GRAY_DYE, (done ? "<gold><bold>" : "<gray><bold>") + a.title, lore.toArray(String[]::new));
            m.set(slot++, done ? Items.glint(it) : it);
        }
        Menus.back(m, "Level", (pl, c) -> profile(pl));
        m.open(p);
    }

    // ================================================================== leaderboard

    public void leaderboard(Player p) {
        Menu m = Menus.frame("leaderboard", 6, "<dark_gray>✦ Top builders");
        m.set(4, Items.of("leaderboard", Material.DIAMOND, "<aqua><bold>Top builders", LINE, "<gray>Highest level first, then XP."));
        List<Map.Entry<UUID, LevelService.Data>> top = lv().top(36);
        int slot = 9;
        int rank = 1;
        for (Map.Entry<UUID, LevelService.Data> e : top) {
            UUID u = e.getKey();
            LevelService.Data d = e.getValue();
            OfflinePlayer op = Bukkit.getOfflinePlayer(u);
            String name = op.getName() == null ? u.toString().substring(0, 8) : op.getName();
            Tier t = Tier.of(d.level());
            String medal = rank == 1 ? "<gold>#1 " : rank == 2 ? "<white>#2 " : rank == 3 ? "<#c77d3a>#3 " : "<gray>#" + rank + " ";
            ItemStack head = Items.of(Material.PLAYER_HEAD, medal + "<" + t.color + "><bold>" + esc(name),
                    "<gray>Level " + lv().badge(u, false) + " <gray>(" + d.level() + ") · <" + t.color + ">" + t.label,
                    "<gray>Total XP: <white>" + d.total(), "<gray>Achievements: <white>" + achievementsUnlocked(d) + "/" + Achievement.values().length);
            m.head(plugin, slot, rank <= 3 ? Items.glint(head) : head, u, name);
            slot++;
            rank++;
        }
        if (top.isEmpty()) {
            m.set(22, Items.of("empty", Material.BARRIER, "<gray>Nobody has earned XP yet", "<gray>Be the first!"));
        }
        Menus.back(m, "Level", (pl, c) -> profile(pl));
        m.open(p);
    }
}
