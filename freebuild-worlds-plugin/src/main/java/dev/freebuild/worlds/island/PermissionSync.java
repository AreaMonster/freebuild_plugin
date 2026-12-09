package dev.freebuild.worlds.island;

import dev.freebuild.worlds.FreebuildWorlds;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachment;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Grants WorldEdit/Axiom permissions only while a player stands in a world they may build in.
 * The edits themselves are additionally checked by the FAWE and Axiom hooks.
 */
public final class PermissionSync {

    private final FreebuildWorlds plugin;
    private final Map<UUID, PermissionAttachment> attachments = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> state = new ConcurrentHashMap<>();

    public PermissionSync(FreebuildWorlds plugin) {
        this.plugin = plugin;
    }

    public void refresh(Player p) {
        boolean builder = plugin.islands().canBuild(p, p.getWorld())
                && (plugin.store().byWorld(p.getWorld()) != null || plugin.islands().bypassing(p));
        Boolean previous = state.put(p.getUniqueId(), builder);
        if (previous != null && previous == builder && attachments.containsKey(p.getUniqueId())) return;

        PermissionAttachment old = attachments.remove(p.getUniqueId());
        if (old != null) {
            try { p.removeAttachment(old); } catch (IllegalArgumentException ignored) { }
        }
        PermissionAttachment a = p.addAttachment(plugin);
        apply(a, plugin.getConfig().getStringList("global-permissions"));
        if (builder) apply(a, plugin.getConfig().getStringList("builder-permissions"));
        attachments.put(p.getUniqueId(), a);
        p.updateCommands();
        if (plugin.getServer().getPluginManager().isPluginEnabled("AxiomPaper")) {
            try {
                dev.freebuild.worlds.hook.AxiomHook.permissionsChanged(p);
            } catch (Throwable ignored) {
                // different AxiomPaper version
            }
        }
    }

    private static void apply(PermissionAttachment a, List<String> nodes) {
        for (String node : nodes) {
            if (node.startsWith("-")) a.setPermission(node.substring(1), false);
            else a.setPermission(node, true);
        }
    }

    public void forget(Player p) {
        attachments.remove(p.getUniqueId());
        state.remove(p.getUniqueId());
    }
}
