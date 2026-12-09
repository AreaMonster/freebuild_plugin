package dev.freebuild.worlds.hook;

import com.fastasyncworldedit.bukkit.regions.BukkitMaskManager;
import com.fastasyncworldedit.core.regions.FaweMask;
import com.fastasyncworldedit.core.util.WEManager;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.CuboidRegion;
import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.island.Island;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * Tells FAWE that owners and members may edit the whole of their world (inside the border).
 * Everywhere else FAWE's region restrictions block edits, exactly like PlotSquared did before.
 */
public final class FaweHook extends BukkitMaskManager {

    private final FreebuildWorlds plugin;

    private FaweHook(FreebuildWorlds plugin) {
        super(plugin.getName());
        this.plugin = plugin;
    }

    public static void register(FreebuildWorlds plugin) {
        WEManager.weManager().addManager(new FaweHook(plugin));
        plugin.getLogger().info("Hooked into FastAsyncWorldEdit region restrictions.");
    }

    @Override
    public FaweMask getMask(com.sk89q.worldedit.entity.Player wePlayer, MaskType type, boolean isWhitelist) {
        Player p = BukkitAdapter.adapt(wePlayer);
        World w = p.getWorld();
        Island is = plugin.store().byWorld(w);
        if (is == null || !plugin.islands().canBuild(p, w)) return null;
        int half = plugin.worlds().worldSize() / 2;
        CuboidRegion region = new CuboidRegion(BukkitAdapter.adapt(w),
                BlockVector3.at(-half, w.getMinHeight(), -half),
                BlockVector3.at(half - 1, w.getMaxHeight() - 1, half - 1));
        return new FaweMask(region) {
            @Override
            public boolean isValid(com.sk89q.worldedit.entity.Player player, MaskType t) {
                Player bp = BukkitAdapter.adapt(player);
                return bp.getWorld().equals(w) && plugin.islands().canBuild(bp, bp.getWorld());
            }
        };
    }
}
