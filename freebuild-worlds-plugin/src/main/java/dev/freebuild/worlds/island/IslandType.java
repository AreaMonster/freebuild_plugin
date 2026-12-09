package dev.freebuild.worlds.island;

import org.bukkit.Material;

public enum IslandType {
    FLAT("Flat", Material.GRASS_BLOCK, "Superflat grass, perfect for building."),
    VOID("Void", Material.GLASS, "An empty sky with a small starter island."),
    NORMAL("Natural", Material.OAK_SAPLING, "Real terrain in a style you pick: plains, cherry grove, desert...");

    private final String displayName;
    private final Material icon;
    private final String description;

    IslandType(String displayName, Material icon, String description) {
        this.displayName = displayName;
        this.icon = icon;
        this.description = description;
    }

    public String displayName() { return displayName; }
    public Material icon() { return icon; }
    public String description() { return description; }

    public static IslandType parse(String s) {
        if (s == null) return null;
        for (IslandType t : values()) {
            if (t.name().equalsIgnoreCase(s) || t.displayName.equalsIgnoreCase(s)) return t;
        }
        return null;
    }
}
