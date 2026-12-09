package dev.freebuild.worlds.hook;

import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.island.Island;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * PlaceholderAPI placeholders, about the world the player is standing in:
 * <pre>
 * %freebuild_world_owner%    owner name ("" outside player worlds; "Museum" / "Spawn" there)
 * %freebuild_world_name%     world display name
 * %freebuild_world_visits%   visit count
 * %freebuild_world_likes%    like count
 * %freebuild_world_description%
 * %freebuild_world_members%  number of builders
 * %freebuild_world_privacy%  Public / Private
 * %freebuild_world_type%     Flat / Void / Normal
 * %freebuild_role%           Owner / Member / Visitor ("" outside player worlds)
 * %freebuild_is_owner%       true / false (standing in own world)
 * %freebuild_has_world%      true / false
 * %freebuild_location%       Spawn / Museum / "<world name> by <owner>"
 * %freebuild_level%          builder level (number), _level_roman (XII), _level_xp, _level_needed,
 *                            _level_percent, _level_bar (10 coloured squares), _level_badge ([XII] in the
 *                            tier colour), _level_tier (Builder...), _level_tier_color, _level_streak
 * </pre>
 */
public final class PlaceholderHook extends PlaceholderExpansion {

    private final FreebuildWorlds plugin;

    private PlaceholderHook(FreebuildWorlds plugin) {
        this.plugin = plugin;
    }

    public static void register(FreebuildWorlds plugin) {
        if (new PlaceholderHook(plugin).register()) plugin.getLogger().info("Registered PlaceholderAPI placeholders (%freebuild_...%).");
    }

    @Override public String getIdentifier() { return "freebuild"; }
    @Override public String getAuthor() { return "Freebuild"; }
    @Override public String getVersion() { return plugin.getPluginMeta().getVersion(); }
    @Override public boolean persist() { return true; }

    @Override
    public String onRequest(OfflinePlayer offline, String params) {
        if (params.equals("has_world")) return String.valueOf(offline != null && plugin.store().get(offline.getUniqueId()) != null);
        if (params.startsWith("level") && offline != null) {
            var lv = plugin.levels();
            java.util.UUID u = offline.getUniqueId();
            return switch (params) {
                case "level" -> String.valueOf(lv.level(u));
                case "level_roman" -> dev.freebuild.worlds.level.LevelService.roman(lv.level(u));
                case "level_xp" -> String.valueOf(lv.xp(u));
                case "level_needed" -> String.valueOf(lv.needed(lv.level(u)));
                case "level_percent" -> String.valueOf(Math.round(lv.progress(u) * 100));
                case "level_bar" -> lv.bar(u, true);
                case "level_badge" -> lv.badge(u, true);
                case "level_tier" -> lv.tier(u).label;
                case "level_tier_color" -> "§" + lv.tier(u).legacy;
                case "level_streak" -> String.valueOf(lv.get(u).streak());
                default -> null;
            };
        }
        Player p = offline == null ? null : offline.getPlayer();
        if (p == null) return "";
        if (params.equals("location")) {
            Island at = plugin.store().byWorld(p.getWorld());
            if (at != null) return at.name() + (at.rawName() == null ? "" : " by " + at.ownerName())
                    + (dev.freebuild.worlds.world.WorldManager.isNether(p.getWorld()) ? " · Nether" : "");
            if (plugin.worlds().isMuseum(p.getWorld())) return "Museum";
            if (p.getWorld().equals(plugin.worlds().spawnWorld())) return "Spawn";
            return p.getWorld().getName();
        }
        World w = p.getWorld();
        Island is = plugin.store().byWorld(w);
        if (is == null) {
            String where = plugin.worlds().isMuseum(w) ? "Museum" : w.equals(plugin.worlds().spawnWorld()) ? "Spawn" : "";
            return switch (params) {
                case "world_owner", "world_name" -> where;
                case "is_owner" -> "false";
                default -> "";
            };
        }
        return switch (params) {
            case "world_owner" -> is.ownerName();
            case "world_name" -> is.name();
            case "world_visits" -> String.valueOf(is.visits());
            case "world_likes" -> String.valueOf(is.likes().size());
            case "world_description" -> is.description() == null ? "" : is.description();
            case "world_members" -> String.valueOf(is.members().size());
            case "world_privacy" -> is.isPrivate() ? "Private" : "Public";
            case "world_type" -> is.type().displayName();
            case "role" -> is.isOwner(p.getUniqueId()) ? "Owner" : is.isMember(p.getUniqueId()) ? "Member" : "Visitor";
            case "is_owner" -> String.valueOf(is.isOwner(p.getUniqueId()));
            default -> null;
        };
    }
}
