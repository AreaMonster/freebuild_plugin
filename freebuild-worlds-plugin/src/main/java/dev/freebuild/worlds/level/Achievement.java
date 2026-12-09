package dev.freebuild.worlds.level;

import org.bukkit.Material;

/** One-time goals; each pays out XP once. Progress is computed by {@link LevelService#progress}. */
public enum Achievement {
    HOME_SWEET_HOME("Home sweet home", "Create your own world", Material.RED_BED, 1, 50),
    MAKE_IT_YOURS("Make it yours", "Give your world a name, description, welcome message or icon", Material.ITEM_FRAME, 1, 50),
    TEAMWORK("Teamwork", "Let a friend build in your world (/is trust)", Material.EMERALD, 1, 50),
    POWER_TOOLS("Power tools", "Build with WorldEdit or Axiom", Material.WOODEN_AXE, 1, 50),
    HISTORY_BUFF("History buff", "Visit the museum of the old plot world", Material.BOOKSHELF, 1, 25),
    EXPLORER("Explorer", "Visit 10 different worlds", Material.COMPASS, 10, 100),
    GLOBETROTTER("Globetrotter", "Visit 50 different worlds", Material.FILLED_MAP, 50, 400),
    APPRECIATOR("Appreciator", "Like 10 worlds", Material.POPPY, 10, 100),
    CROWD_FAVOURITE("Crowd favourite", "Get 10 likes on your world", Material.RED_DYE, 10, 300),
    SUPERSTAR("Superstar", "Get 50 likes on your world", Material.NETHER_STAR, 50, 1500),
    OPEN_HOUSE("Open house", "Get 25 visits on your world", Material.OAK_DOOR, 25, 150),
    LANDMARK("Landmark", "Get 250 visits on your world", Material.LODESTONE, 250, 800),
    GETTING_STARTED("Getting started", "Build for 1 hour", Material.BRICKS, 60, 100),
    DEDICATED("Dedicated", "Build for 10 hours", Material.STONE_BRICKS, 600, 600),
    MASTER_CRAFTSMAN("Master craftsman", "Build for 50 hours", Material.CHISELED_QUARTZ_BLOCK, 3000, 2500),
    REGULAR("Regular", "Play 7 days in a row", Material.CLOCK, 7, 250),
    DEVOTED("Devoted", "Play 30 days in a row", Material.RECOVERY_COMPASS, 30, 1500),
    IN_THE_SPOTLIGHT("In the spotlight", "Get featured by the team or into the weekly spotlight", Material.BEACON, 1, 750),
    COMMUNITY_PILLAR("Community pillar", "Have 5 builders in your world", Material.PLAYER_HEAD, 5, 300);

    public final String title;
    public final String description;
    public final Material icon;
    public final long target;
    public final long xp;

    Achievement(String title, String description, Material icon, long target, long xp) {
        this.title = title;
        this.description = description;
        this.icon = icon;
        this.target = target;
        this.xp = xp;
    }
}
