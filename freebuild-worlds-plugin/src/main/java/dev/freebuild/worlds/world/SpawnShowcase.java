package dev.freebuild.worlds.world;

import com.destroystokyo.paper.profile.PlayerProfile;
import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.island.Island;
import dev.freebuild.worlds.util.Skins;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Skull;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static dev.freebuild.worlds.util.Msg.esc;

/**
 * Keeps the spawn podiums up to date (top worlds by likes, featured worlds) and lets players
 * right-click a pedestal to visit that world. Also refreshes the "how it works" panel from config.
 */
public final class SpawnShowcase implements Listener {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final FreebuildWorlds plugin;
    private final NamespacedKey islandKey;
    private final Map<UUID, Long> cooldown = new ConcurrentHashMap<>();

    public SpawnShowcase(FreebuildWorlds plugin) {
        this.plugin = plugin;
        this.islandKey = new NamespacedKey(plugin, "showcase_island");
        Bukkit.getScheduler().runTaskTimer(plugin, this::refresh, 100L, 1200L);
    }

    /** Worlds for a podium, best first. */
    private List<Island> pick(String group) {
        var pub = plugin.store().all().stream().filter(i -> !i.isPrivate());
        if (SpawnBuilder.SHOW_FEATURED.equals(group)) {
            // hand-picked first, then this week's spotlight
            List<Island> featured = plugin.store().all().stream().filter(i -> !i.isPrivate() && i.highlighted())
                    .sorted(Comparator.comparing((Island i) -> !i.featured())
                            .thenComparing(Comparator.<Island>comparingInt(i -> i.likes().size()).reversed())).limit(3).toList();
            if (!featured.isEmpty()) return featured;
            return pub.filter(i -> i.visits() > 0 || !i.likes().isEmpty())
                    .sorted(Comparator.<Island>comparingLong(i -> i.lastActive()).reversed()).limit(3).toList();
        }
        return pub.filter(i -> i.visits() > 0 || !i.likes().isEmpty())
                .sorted(Comparator.<Island>comparingInt(i -> i.likes().size()).reversed()
                        .thenComparing(Comparator.<Island>comparingInt(i -> i.visits()).reversed()))
                .limit(3).toList();
    }

    private String featuredTitle() {
        if (plugin.store().all().stream().anyMatch(i -> !i.isPrivate() && i.featured())) return "✦ FEATURED ✦";
        if (plugin.store().all().stream().anyMatch(i -> !i.isPrivate() && i.spotlight())) return "✦ WEEKLY SPOTLIGHT ✦";
        return "✦ RECENTLY ACTIVE ✦";
    }

    public void refresh() {
        World w = plugin.worlds().spawnWorld();
        if (w.getPlayers().isEmpty()) return;
        File f = new File(plugin.getDataFolder(), "spawn-portals.yml");
        ConfigurationSection heads = f.isFile() ? YamlConfiguration.loadConfiguration(f).getConfigurationSection("showcases") : null;

        // labels only: the click boxes carry the same tag
        Map<String, Entity> tagged = new HashMap<>();
        for (TextDisplay e : w.getEntitiesByClass(TextDisplay.class)) {
            for (String t : e.getScoreboardTags()) if (t.startsWith("fb_show_") || t.equals("fb_info") || t.equals("fb_title")) tagged.put(t, e);
        }
        if (tagged.get("fb_info") instanceof TextDisplay info) {
            info.text(MM.deserialize(SpawnBuilder.infoText(plugin.getConfig().getStringList("spawn.tips"))));
        }
        if (tagged.get("fb_title") instanceof TextDisplay title) {
            long visits = 0;
            for (Island i : plugin.store().all()) visits += i.visits();
            title.text(MM.deserialize(SpawnBuilder.titleText(Bukkit.getOnlinePlayers().size(), plugin.store().all().size(), visits)));
        }
        for (String group : List.of(SpawnBuilder.SHOW_TOP, SpawnBuilder.SHOW_FEATURED)) {
            List<Island> list = pick(group);
            if (SpawnBuilder.SHOW_FEATURED.equals(group) && tagged.get("fb_show_featured_title") instanceof TextDisplay title) {
                title.text(MM.deserialize("<bold><#3fb8ff>" + featuredTitle() + "</#3fb8ff></bold>\n<gray>Right-click a pedestal to visit"));
            }
            for (int rank = 1; rank <= 3; rank++) {
                Island is = rank <= list.size() ? list.get(rank - 1) : null;
                String tag = "fb_show_" + group + "_" + rank;
                if (tagged.get(tag) instanceof TextDisplay td) {
                    td.text(MM.deserialize(is == null
                            ? "<gold>#" + rank + "</gold>\n<gray>Your world here?"
                            : "<gold>#" + rank + "</gold> <white><bold>" + esc(is.name()) + "</bold></white>\n<gray>by " + esc(is.ownerName())
                              + " · <red>❤</red> " + is.likes().size() + " · " + is.visits() + " visits"));
                }
                for (Entity e : w.getEntities()) {
                    if (e instanceof Interaction it && it.getScoreboardTags().contains(tag)) {
                        if (is == null) it.getPersistentDataContainer().remove(islandKey);
                        else it.getPersistentDataContainer().set(islandKey, PersistentDataType.STRING, is.owner().toString());
                    }
                }
                List<Integer> pos = heads == null ? List.of() : heads.getIntegerList(group + "." + rank);
                if (pos.size() == 3 && w.isChunkLoaded(pos.get(0) >> 4, pos.get(2) >> 4)) {
                    setHead(w.getBlockAt(pos.get(0), pos.get(1), pos.get(2)), is);
                }
            }
        }
    }

    private void setHead(Block b, Island is) {
        if (b.getType() != Material.PLAYER_HEAD) return;
        if (!(b.getState() instanceof Skull skull)) return;
        if (is == null) {
            if (skull.getPlayerProfile() != null) {
                // a skull's profile can't be set to nothing, so place the same head again without one
                org.bukkit.block.data.BlockData head = b.getBlockData();
                b.setType(Material.AIR, false);
                b.setBlockData(head, false);
            }
            return;
        }
        UUID owner = is.owner();
        PlayerProfile current = skull.getPlayerProfile();
        boolean sameOwner = current != null && owner.equals(current.getId());
        PlayerProfile now = Skins.now(owner, is.ownerName());
        if (!sameOwner || (now.hasTextures() && !current.hasTextures())) {
            skull.setPlayerProfile(now);
            skull.update(true, false);
        }
        if (now.hasTextures()) return;
        Skins.fetch(owner, is.ownerName(), profile -> {
            if (b.getState() instanceof Skull s && s.getPlayerProfile() != null && owner.equals(s.getPlayerProfile().getId())) {
                s.setPlayerProfile(profile);
                s.update(true, false);
            }
        });
    }

    private boolean visit(Player p, Entity e) {
        if (!(e instanceof Interaction it)) return false;
        boolean ours = it.getScoreboardTags().stream().anyMatch(t -> t.startsWith("fb_show_"));
        if (!ours) return false;
        long now = System.currentTimeMillis();
        Long last = cooldown.get(p.getUniqueId());
        if (last != null && now - last < 1500) return true;
        cooldown.put(p.getUniqueId(), now);
        String owner = it.getPersistentDataContainer().get(islandKey, PersistentDataType.STRING);
        Island is = owner == null ? null : plugin.store().get(UUID.fromString(owner));
        if (is == null) {
            plugin.menus().main(p);
            return true;
        }
        plugin.islands().teleport(p, is);
        return true;
    }

    private long lastTriggered;

    /** Refresh shortly after someone arrives at spawn, so they never see stale/empty podiums. */
    private void soon(World w) {
        if (!w.equals(plugin.worlds().spawnWorld())) return;
        long now = System.currentTimeMillis();
        if (now - lastTriggered < 10_000) return;
        lastTriggered = now;
        Bukkit.getScheduler().runTaskLater(plugin, this::refresh, 20L);
    }

    @EventHandler
    public void onJoin(org.bukkit.event.player.PlayerJoinEvent e) { soon(e.getPlayer().getWorld()); }

    @EventHandler
    public void onWorldChange(org.bukkit.event.player.PlayerChangedWorldEvent e) { soon(e.getPlayer().getWorld()); }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(PlayerInteractEntityEvent e) {
        if (visit(e.getPlayer(), e.getRightClicked())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onHit(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player p && visit(p, e.getEntity())) e.setCancelled(true);
    }
}
