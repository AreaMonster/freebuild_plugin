package dev.freebuild.worlds.gui;

import com.destroystokyo.paper.profile.PlayerProfile;
import dev.freebuild.worlds.util.Skins;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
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

    /** Name in gui-registry.yml, decides the background image of the GUI pack. */
    private final String id;
    private final Component title;
    private Inventory inventory;
    private final Map<Integer, BiConsumer<Player, ClickType>> actions = new HashMap<>();

    public Menu(String id, int rows, Component title) {
        this.id = id;
        this.title = title;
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

    public void open(Player p) { open(p, false); }

    /** {@code forcePack}: show the custom look even if the player doesn't seem to have the pack. */
    void open(Player p, boolean forcePack) {
        GuiPack pack = GuiPack.get();
        if (pack != null && (forcePack || pack.shows(p))) {
            // the title can't change later, so the dressed menu is a new inventory
            Inventory dressed = Bukkit.createInventory(this, inventory.getSize(), pack.title(id, title));
            for (int i = 0; i < inventory.getSize(); i++) dressed.setItem(i, pack.dress(id, inventory.getItem(i)));
            inventory = dressed;
        }
        p.openInventory(inventory);
    }

    /**
     * Puts a player head in the slot. If we don't have the skin, the head only gets the player's id
     * and the viewer's own game loads the skin. Never give an item a profile without textures through
     * SkullMeta: Paper then asks Mojang right away, for every single head and every change of the item.
     */
    public void head(Plugin plugin, int slot, ItemStack head, UUID uuid, String name) {
        PlayerProfile known = Skins.now(uuid, name);
        if (known.hasTextures()) {
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            meta.setPlayerProfile(known);
            head.setItemMeta(meta);
        } else if (!Skins.isBedrock(uuid)) { // Bedrock players have no Mojang skin to load
            head.setData(DataComponentTypes.PROFILE, ResolvableProfile.resolvableProfile().uuid(uuid).build());
        }
        inventory.setItem(slot, head);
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
