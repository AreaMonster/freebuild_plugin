package dev.freebuild.worlds.level;

import org.bukkit.Material;

/** Named level ranges with their colour (shown in chat, name tags and the tab list). */
public enum Tier {
    NEWCOMER("Newcomer", 1, "gray", '7', Material.DIRT),
    BUILDER("Builder", 5, "green", 'a', Material.OAK_PLANKS),
    ARCHITECT("Architect", 15, "aqua", 'b', Material.STONE_BRICKS),
    MASTER_BUILDER("Master Builder", 30, "gold", '6', Material.GOLD_BLOCK),
    LEGEND("Legend", 50, "light_purple", 'd', Material.AMETHYST_BLOCK),
    MYTHIC("Mythic", 75, "red", 'c', Material.NETHERITE_BLOCK);

    public final String label;
    public final int minLevel;
    /** MiniMessage colour name */
    public final String color;
    /** legacy colour code (for TAB/LPC through PlaceholderAPI) */
    public final char legacy;
    public final Material icon;

    Tier(String label, int minLevel, String color, char legacy, Material icon) {
        this.label = label;
        this.minLevel = minLevel;
        this.color = color;
        this.legacy = legacy;
        this.icon = icon;
    }

    public static Tier of(int level) {
        Tier t = NEWCOMER;
        for (Tier x : values()) if (level >= x.minLevel) t = x;
        return t;
    }

    public Tier next() {
        return ordinal() + 1 < values().length ? values()[ordinal() + 1] : null;
    }
}
