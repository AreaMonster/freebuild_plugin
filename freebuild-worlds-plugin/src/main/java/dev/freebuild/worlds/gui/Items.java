package dev.freebuild.worlds.gui;

import dev.freebuild.worlds.util.Msg;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;

public final class Items {

    /** Name of the button's icon in the GUI resource pack (see {@link GuiPack}). */
    static final NamespacedKey ICON = new NamespacedKey("freebuild", "gui_icon");

    private Items() {}

    /** A button with an icon in the GUI pack; {@code m} is what everyone without the pack sees. */
    public static ItemStack of(String icon, Material m, String name, String... lore) {
        ItemStack it = of(m, name, lore);
        ItemMeta meta = it.getItemMeta();
        meta.getPersistentDataContainer().set(ICON, PersistentDataType.STRING, icon);
        it.setItemMeta(meta);
        return it;
    }

    /** Name and lore lines are MiniMessage. */
    public static ItemStack of(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Msg.item(name));
        List<Component> l = new ArrayList<>();
        for (String s : lore) {
            for (String line : s.split("\n")) l.add(Msg.item(line));
        }
        if (!l.isEmpty()) meta.lore(l);
        meta.addItemFlags(ItemFlag.values());
        it.setItemMeta(meta);
        return it;
    }

    public static ItemStack glint(ItemStack it) {
        ItemMeta meta = it.getItemMeta();
        meta.setEnchantmentGlintOverride(true);
        it.setItemMeta(meta);
        return it;
    }

    /** Dark filler for the top and bottom bars of menus. */
    public static ItemStack bar() {
        ItemStack it = of("filler", Material.BLACK_STAINED_GLASS_PANE, " ");
        ItemMeta meta = it.getItemMeta();
        meta.setHideTooltip(true);
        it.setItemMeta(meta);
        return it;
    }

    public static ItemStack glass() {
        return of(Material.GRAY_STAINED_GLASS_PANE, " ");
    }

    public static String onOff(boolean v) {
        return v ? "<green>On" : "<red>Off";
    }
}
