package dev.freebuild.worlds.listener;

import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.island.Flag;
import dev.freebuild.worlds.island.IslandService;
import dev.freebuild.worlds.util.Msg;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFertilizeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.block.MoistureChangeEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketEntityEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerShearEntityEvent;
import org.bukkit.event.player.PlayerTakeLecternBookEvent;
import org.bukkit.event.vehicle.VehicleDamageEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.world.StructureGrowEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Visitors may look, not touch (with the exceptions the owner allows), and every world flag is
 * enforced here. Player worlds use their own flags, spawn/museum use the defaults, other worlds are
 * left alone.
 */
public final class ProtectionListener implements Listener {

    private final FreebuildWorlds plugin;
    private final Map<UUID, Long> lastWarning = new ConcurrentHashMap<>();

    public ProtectionListener(FreebuildWorlds plugin) {
        this.plugin = plugin;
    }

    private IslandService islands() { return plugin.islands(); }

    private boolean deny(Player p, World w, Cancellable e) {
        if (islands().canBuild(p, w)) return false;
        e.setCancelled(true);
        warn(p, "no-build");
        return true;
    }

    private void warn(Player p, String key) {
        long now = System.currentTimeMillis();
        Long last = lastWarning.get(p.getUniqueId());
        if (last != null && now - last < 1500) return;
        lastWarning.put(p.getUniqueId(), now);
        p.sendActionBar(Msg.get(key));
    }

    private static Player playerOf(Entity e) {
        if (e instanceof Player p) return p;
        if (e instanceof Projectile pr && pr.getShooter() instanceof Player p) return p;
        return null;
    }

    // ================================================================== player actions

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) { deny(e.getPlayer(), e.getBlock().getWorld(), e); }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onMultiPlace(BlockMultiPlaceEvent e) { deny(e.getPlayer(), e.getBlock().getWorld(), e); }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) { deny(e.getPlayer(), e.getBlock().getWorld(), e); }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSign(SignChangeEvent e) { deny(e.getPlayer(), e.getBlock().getWorld(), e); }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent e) { deny(e.getPlayer(), e.getBlock().getWorld(), e); }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent e) { deny(e.getPlayer(), e.getBlock().getWorld(), e); }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucketEntity(PlayerBucketEntityEvent e) { deny(e.getPlayer(), e.getEntity().getWorld(), e); }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onFertilize(BlockFertilizeEvent e) {
        if (e.getPlayer() != null) deny(e.getPlayer(), e.getBlock().getWorld(), e);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onLectern(PlayerTakeLecternBookEvent e) { deny(e.getPlayer(), e.getLectern().getWorld(), e); }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        Player p = e.getPlayer();
        if (!islands().canBuild(p, p.getWorld()) && islands().off(p.getWorld(), Flag.VISITOR_DROP)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        World w = p.getWorld();
        if (islands().canBuild(p, w)) return;
        Block b = e.getClickedBlock();
        if (e.getAction() == Action.PHYSICAL) {
            // pressure plates and tripwires count as buttons; farmland is never trampled by visitors
            if (b == null || b.getType() == Material.FARMLAND || !islands().canUse(p, b)) e.setCancelled(true);
            return;
        }
        if (b == null) {
            // right-click in the air: spawn eggs, boats, fireworks... (food and potions are fine)
            if (e.getItem() != null && e.getAction() == Action.RIGHT_CLICK_AIR
                    && !e.getItem().getType().isEdible() && e.getItem().getType() != Material.POTION) {
                e.setUseItemInHand(Event.Result.DENY);
            }
            return;
        }
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK) {
            e.setUseItemInHand(Event.Result.DENY);
            if (!islands().canUse(p, b)) {
                e.setUseInteractedBlock(Event.Result.DENY);
                if (b.getType().isInteractable()) warn(p, "no-interact");
            }
        } else if (e.getAction() == Action.LEFT_CLICK_BLOCK) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onEntityPlace(EntityPlaceEvent e) {
        if (e.getPlayer() != null) deny(e.getPlayer(), e.getEntity().getWorld(), e);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHangingPlace(HangingPlaceEvent e) {
        if (e.getPlayer() != null) deny(e.getPlayer(), e.getEntity().getWorld(), e);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHangingBreak(HangingBreakByEntityEvent e) {
        Player p = playerOf(e.getRemover());
        if (p != null) deny(p, e.getEntity().getWorld(), e);
        else if (islands().flagAt(e.getEntity().getWorld(), Flag.EXPLOSIONS) != null && e.getRemover() != null
                && islands().off(e.getEntity().getWorld(), Flag.EXPLOSIONS)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        // item frames, armor stands, villager trades, leads, name tags...
        if (!islands().canBuild(e.getPlayer(), e.getRightClicked().getWorld())) {
            if (e.getRightClicked() instanceof org.bukkit.entity.Boat || e.getRightClicked() instanceof org.bukkit.entity.Minecart) return;
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteractAtEntity(PlayerInteractAtEntityEvent e) {
        if (!islands().canBuild(e.getPlayer(), e.getRightClicked().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onArmorStand(PlayerArmorStandManipulateEvent e) { deny(e.getPlayer(), e.getRightClicked().getWorld(), e); }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onShear(PlayerShearEntityEvent e) { deny(e.getPlayer(), e.getEntity().getWorld(), e); }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamageByEntity(EntityDamageByEntityEvent e) {
        Player attacker = playerOf(e.getDamager());
        World w = e.getEntity().getWorld();
        if (attacker == null) return;
        if (e.getEntity() instanceof Player) {
            if (islands().off(w, Flag.PVP)) e.setCancelled(true);
            return;
        }
        if (!islands().canBuild(attacker, w)) e.setCancelled(true);
    }

    /** Players don't get hurt unless the world turned damage on (only matters in adventure mode). */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player)) return;
        if (e.getCause() == EntityDamageEvent.DamageCause.VOID || e.getCause() == EntityDamageEvent.DamageCause.KILL) return;
        if (e instanceof EntityDamageByEntityEvent ed && playerOf(ed.getDamager()) != null) return; // PvP handled above
        if (islands().off(e.getEntity().getWorld(), Flag.VISITOR_DAMAGE)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent e) {
        if (islands().off(e.getEntity().getWorld(), Flag.VISITOR_DAMAGE) && e.getFoodLevel() < e.getEntity().getFoodLevel()) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onVehicleDamage(VehicleDamageEvent e) {
        Player p = playerOf(e.getAttacker());
        if (p != null && !islands().canBuild(p, e.getVehicle().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onVehicleDestroy(VehicleDestroyEvent e) {
        Player p = playerOf(e.getAttacker());
        if (p != null && !islands().canBuild(p, e.getVehicle().getWorld())) e.setCancelled(true);
    }

    // ================================================================== environment flags

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        if (islands().off(e.getEntity().getWorld(), Flag.EXPLOSIONS)) e.blockList().clear();
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        if (islands().off(e.getBlock().getWorld(), Flag.EXPLOSIONS)) e.blockList().clear();
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent e) {
        if (e.getEntity() instanceof Player) return;
        World w = e.getBlock().getWorld();
        if (e.getEntity() instanceof FallingBlock) {
            // a gravity block starting to fall (block -> air); landing is allowed so nothing gets lost
            if (e.getTo().isAir() && islands().off(w, Flag.FALLING_BLOCKS)) e.setCancelled(true);
            return;
        }
        // endermen, ravagers, withers, silverfish...
        if (islands().off(w, Flag.EXPLOSIONS)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (islands().off(e.getBlock().getWorld(), Flag.FIRE_SPREAD)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent e) {
        if (e.getPlayer() != null) {
            deny(e.getPlayer(), e.getBlock().getWorld(), e);
            return;
        }
        switch (e.getCause()) {
            case SPREAD, LAVA, LIGHTNING, FIREBALL -> {
                if (islands().off(e.getBlock().getWorld(), Flag.FIRE_SPREAD)) e.setCancelled(true);
            }
            default -> { }
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSpread(BlockSpreadEvent e) {
        World w = e.getBlock().getWorld();
        if (e.getSource().getType() == Material.FIRE) {
            if (islands().off(w, Flag.FIRE_SPREAD)) e.setCancelled(true);
        } else if (islands().off(w, Flag.PLANT_SPREAD)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onLeaves(LeavesDecayEvent e) {
        if (islands().off(e.getBlock().getWorld(), Flag.LEAF_DECAY)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onGrow(BlockGrowEvent e) {
        if (islands().off(e.getBlock().getWorld(), Flag.CROP_GROWTH)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onStructureGrow(StructureGrowEvent e) {
        if (e.getPlayer() != null && !islands().canBuild(e.getPlayer(), e.getWorld())) {
            e.setCancelled(true);
        } else if (e.getPlayer() == null && islands().off(e.getWorld(), Flag.CROP_GROWTH)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onForm(BlockFormEvent e) {
        // ice/snow forming, concrete powder hardening is a physics thing and stays allowed
        Material to = e.getNewState().getType();
        if ((to == Material.ICE || to == Material.SNOW || to == Material.FROSTED_ICE)
                && islands().off(e.getBlock().getWorld(), Flag.NATURAL_DECAY)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onFade(BlockFadeEvent e) {
        Material m = e.getBlock().getType();
        boolean natural = m == Material.ICE || m == Material.SNOW || m == Material.SNOW_BLOCK || m == Material.FROSTED_ICE
                || Tag.CORALS.isTagged(m) || Tag.CORAL_BLOCKS.isTagged(m) || Tag.WALL_CORALS.isTagged(m)
                || m == Material.FARMLAND || m == Material.TURTLE_EGG;
        if (natural && islands().off(e.getBlock().getWorld(), Flag.NATURAL_DECAY)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onMoisture(MoistureChangeEvent e) {
        if (islands().off(e.getBlock().getWorld(), Flag.NATURAL_DECAY)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onRedstone(BlockRedstoneEvent e) {
        if (e.getNewCurrent() > 0 && islands().off(e.getBlock().getWorld(), Flag.REDSTONE)) e.setNewCurrent(0);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        if (e.getBlock().isLiquid() && islands().off(e.getBlock().getWorld(), Flag.LIQUID_FLOW)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        if (islands().off(e.getBlock().getWorld(), Flag.PISTONS)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        if (islands().off(e.getBlock().getWorld(), Flag.PISTONS)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent e) {
        World w = e.getEntity().getWorld();
        switch (e.getSpawnReason()) {
            case NATURAL, PATROL, RAID, REINFORCEMENTS, VILLAGE_INVASION, TRAP, JOCKEY, MOUNT, CHUNK_GEN, SPAWNER -> {
                boolean monster = e.getEntity() instanceof Enemy;
                if (islands().off(w, monster ? Flag.MONSTERS : Flag.ANIMALS)) e.setCancelled(true);
            }
            default -> { }
        }
    }
}
