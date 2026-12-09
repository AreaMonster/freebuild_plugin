package dev.freebuild.worlds.island;

import org.bukkit.Material;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** On/off world settings. Stored in each island file under settings.&lt;key&gt;. */
public enum Flag {
    // ---------------------------------------------------------------- environment
    ANIMALS(Category.ENVIRONMENT, "animals", false, Material.PIG_SPAWN_EGG,
            "Animal spawning", "Cows, sheep, pigs... spawn naturally"),
    MONSTERS(Category.ENVIRONMENT, "monsters", false, Material.ZOMBIE_HEAD,
            "Monster spawning", "Zombies, creepers... spawn at night"),
    FIRE_SPREAD(Category.ENVIRONMENT, "fire-spread", false, Material.FLINT_AND_STEEL,
            "Fire spread", "Fire spreads and burns blocks"),
    EXPLOSIONS(Category.ENVIRONMENT, "explosions", false, Material.TNT,
            "Explosions", "TNT and creepers break blocks"),
    LEAF_DECAY(Category.ENVIRONMENT, "leaf-decay", false, Material.OAK_LEAVES,
            "Leaf decay", "Leaves far from logs disappear"),
    CROP_GROWTH(Category.ENVIRONMENT, "crop-growth", true, Material.WHEAT,
            "Plant growth", "Crops, saplings, cane and cactus grow"),
    PLANT_SPREAD(Category.ENVIRONMENT, "plant-spread", false, Material.VINE,
            "Grass & vine spread", "Grass, mycelium and vines spread"),
    NATURAL_DECAY(Category.ENVIRONMENT, "natural-decay", false, Material.ICE,
            "Melting & freezing", "Ice/snow form and melt, coral dies, farmland dries"),

    // ---------------------------------------------------------------- physics
    REDSTONE(Category.PHYSICS, "redstone", true, Material.REDSTONE,
            "Redstone", "Redstone circuits work"),
    LIQUID_FLOW(Category.PHYSICS, "liquid-flow", true, Material.WATER_BUCKET,
            "Water & lava flow", "Liquids spread when placed"),
    FALLING_BLOCKS(Category.PHYSICS, "falling-blocks", true, Material.SAND,
            "Falling blocks", "Sand, gravel and concrete powder fall"),
    PISTONS(Category.PHYSICS, "pistons", true, Material.PISTON,
            "Pistons", "Pistons push and pull blocks"),

    // ---------------------------------------------------------------- visitors
    VISITOR_DOORS(Category.VISITORS, "visitor-doors", true, Material.OAK_DOOR,
            "Doors & gates", "Visitors may open doors, trapdoors and gates"),
    VISITOR_BUTTONS(Category.VISITORS, "visitor-buttons", true, Material.STONE_BUTTON,
            "Buttons & levers", "Visitors may use buttons, levers and pressure plates"),
    VISITOR_CONTAINERS(Category.VISITORS, "visitor-containers", false, Material.CHEST,
            "Containers", "Visitors may open chests, barrels, furnaces..."),
    VISITOR_ADVENTURE(Category.VISITORS, "visitor-adventure", false, Material.MAP,
            "Adventure mode", "Visitors play in adventure mode (parkour, maps, games)"),
    VISITOR_FLY(Category.VISITORS, "visitor-fly", true, Material.FEATHER,
            "Visitor flight", "Visitors in adventure mode may fly"),
    VISITOR_DAMAGE(Category.VISITORS, "visitor-damage", false, Material.GOLDEN_APPLE,
            "Damage", "Players take fall, fire and mob damage (adventure mode)"),
    PVP(Category.VISITORS, "pvp", false, Material.IRON_SWORD,
            "PvP", "Players can hurt each other"),
    VISITOR_DROP(Category.VISITORS, "visitor-drop", false, Material.DROPPER,
            "Drop items", "Visitors may drop items");

    public enum Category {
        ENVIRONMENT("Environment", Material.OAK_SAPLING, "Mobs, fire, plants, weather effects"),
        PHYSICS("Physics", Material.PISTON, "Redstone, liquids, falling blocks"),
        VISITORS("Visitors", Material.PLAYER_HEAD, "What visitors may do here");

        public final String label;
        public final Material icon;
        public final String description;

        Category(String label, Material icon, String description) {
            this.label = label;
            this.icon = icon;
            this.description = description;
        }
    }

    public final Category category;
    public final String key;
    public final boolean def;
    public final Material icon;
    public final String label;
    public final String description;

    Flag(Category category, String key, boolean def, Material icon, String label, String description) {
        this.category = category;
        this.key = key;
        this.def = def;
        this.icon = icon;
        this.label = label;
        this.description = description;
    }

    public static List<Flag> in(Category c) {
        return Arrays.stream(values()).filter(f -> f.category == c).toList();
    }

    public static Flag parse(String s) {
        if (s == null) return null;
        String k = s.toLowerCase(Locale.ROOT).replace('_', '-');
        for (Flag f : values()) if (f.key.equals(k) || f.name().equalsIgnoreCase(s)) return f;
        return null;
    }
}
