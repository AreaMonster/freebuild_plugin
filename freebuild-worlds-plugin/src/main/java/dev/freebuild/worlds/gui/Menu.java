package dev.freebuild.worlds.gui;

import com.destroystokyo.paper.profile.PlayerProfile;
import dev.freebuild.worlds.util.Skins;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.Listener;
import org.bukkit.event.EventHandler;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.Plugin;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/** A chest GUI whose slots run actions when clicked. */
public final class Menu implements InventoryHolder {


    private final Inventory inventory;
    private final Map<Integer, BiConsumer<Player, ClickType>> actions = new HashMap<>();

    public Menu(int rows, Component title) {
        this.inventory = Bukkit.createInventory(this, rows * 9, title);
    }

    @Override
    public Inventory getInventory() { return inventory; }

    public Menu set(int slot, ItemStack item) {
        inventory.setItem(slot, item);
        actions.remove(slot);
        return this;
    }

    public Menu set(int slot, ItemStack item, BiConsumer<Player, ClickType> action) {
        inventory.setItem(slot, item);
        actions.put(slot, action);
        return this;
    }

    public Menu fill(ItemStack item) {
        for (int i = 0; i < inventory.getSize(); i++) {
            if (inventory.getItem(i) == null) inventory.setItem(i, item);
        }
        return this;
    }

    public void open(Player p) { p.openInventory(inventory); }

    /** Puts a player head in the slot; the skin is filled in later if it has to be fetched. */
    public void head(Plugin plugin, int slot, ItemStack head, UUID uuid, String name) {
        SkullMeta meta = (SkullMeta) head.getItemMeta();
        PlayerProfile now = Skins.now(uuid, name);
        meta.setPlayerProfile(now);
        head.setItemMeta(meta);
        inventory.setItem(slot, head);
        if (now.hasTextures()) return;
        Skins.fetch(uuid, name, profile -> {
            ItemStack current = inventory.getItem(slot);
            if (current == null || !(current.getItemMeta() instanceof SkullMeta sm)) return;
            if (sm.getPlayerProfile() == null || !uuid.equals(sm.getPlayerProfile().getId())) return;
            sm.setPlayerProfile(profile);
            current.setItemMeta(sm);
            inventory.setItem(slot, current);
        });
    }

    void click(InventoryClickEvent e) {
        BiConsumer<Player, ClickType> a = actions.get(e.getRawSlot());
        if (a != null && e.getWhoClicked() instanceof Player p) a.accept(p, e.getClick());
    }

    public static final class Listener implements org.bukkit.event.Listener {
        @EventHandler
        public void onClick(InventoryClickEvent e) {
            if (!(e.getInventory().getHolder(false) instanceof Menu menu)) return;
            e.setCancelled(true);
            if (e.getClickedInventory() == e.getInventory()) menu.click(e);
        }

        @EventHandler
        public void onDrag(InventoryDragEvent e) {
            if (e.getInventory().getHolder(false) instanceof Menu) e.setCancelled(true);
        }
    }
}
