package dev.freebuild.worlds.world;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.TreeType;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Rotatable;
import org.bukkit.block.data.type.PointedDripstone;
import org.bukkit.entity.Interaction;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Generates the spawn hub in the void spawn world: a floating island with a plaza, a fountain, four
 * lantern-lit paths and four walk-through portal gates (your world, visit worlds, random world,
 * museum), floating labels, trees, flowers and a few small floating islets around it.
 * <p>
 * The portal trigger boxes are written to spawn-portals.yml so admins who build their own spawn can
 * reuse or move them.
 */
public final class SpawnBuilder {

    public static final String TAG = "freebuild_spawn";
    private static final MiniMessage MM = MiniMessage.miniMessage();

    /** Surface height of the hub. */
    public static final int Y = 64;
    private static final int PLAZA = 15;
    private static final int GATE = 33;

    /** One portal gate: direction, action and look. */
    public record Gate(int dx, int dz, String action, String title, String subtitle, Material accent,
                       Material glass, Color particle) {}

    public static List<Gate> gates(boolean museum) {
        List<Gate> g = new ArrayList<>();
        g.add(new Gate(0, -1, "home", "<bold><#5ee7a0>YOUR WORLD", "<gray>Walk through to go home",
                Material.EMERALD_BLOCK, Material.LIME_STAINED_GLASS, Color.fromRGB(0x5EE7A0)));
        g.add(new Gate(1, 0, "browse", "<bold><#3fb8ff>VISIT WORLDS", "<gray>Browse everyone's builds",
                Material.DIAMOND_BLOCK, Material.LIGHT_BLUE_STAINED_GLASS, Color.fromRGB(0x3FB8FF)));
        g.add(new Gate(-1, 0, "random", "<bold><#c77dff>RANDOM WORLD", "<gray>Surprise me!",
                Material.AMETHYST_BLOCK, Material.PURPLE_STAINED_GLASS, Color.fromRGB(0xC77DFF)));
        g.add(museum
                ? new Gate(0, 1, "museum", "<bold><#ffb84d>MUSEUM", "<gray>The old Freebuild plot world",
                    Material.GOLD_BLOCK, Material.ORANGE_STAINED_GLASS, Color.fromRGB(0xFFB84D))
                : new Gate(0, 1, "featured", "<bold><#ffb84d>FEATURED", "<gray>The best worlds on the server",
                    Material.GOLD_BLOCK, Material.ORANGE_STAINED_GLASS, Color.fromRGB(0xFFB84D)));
        return g;
    }

    private SpawnBuilder() {}

    public static Location spawnPoint(World w) {
        return new Location(w, 0.5, Y + 1, 9.5, 180f, 0f);
    }

    /** Showcase podiums and the other corner features (centres of the four areas between the paths). */
    public static final int CORNER = 19;
    public static final String SHOW_TOP = "top", SHOW_FEATURED = "featured";

    /** Clears the old hub and builds the new one. Writes spawn-portals.yml into {@code dataFolder}. */
    public static void build(World w, File dataFolder, boolean museum, List<String> tips) {
        Random rnd = new Random(20261205L);
        clear(w);
        island(w, rnd);
        plaza(w);
        plazaLamps(w);
        fountain(w);
        List<Gate> gates = gates(museum);
        for (Gate g : gates) {
            path(w, g, rnd);
            gate(w, g);
        }
        Map<String, List<int[]>> heads = new LinkedHashMap<>();
        heads.put(SHOW_TOP, showcase(w, CORNER, -CORNER, SHOW_TOP, "<bold><gold>★ TOP WORLDS ★</gold></bold>\n<gray>Right-click a pedestal to visit"));
        heads.put(SHOW_FEATURED, showcase(w, CORNER, CORNER, SHOW_FEATURED, "<bold><#3fb8ff>✦ FEATURED ✦</#3fb8ff></bold>\n<gray>Right-click a pedestal to visit"));
        infoBoard(w, -CORNER, -CORNER, tips);
        pond(w, -CORNER, CORNER, rnd);
        decorate(w, rnd);
        islets(w, rnd);
        labels(w, gates);
        writePortals(new File(dataFolder, "spawn-portals.yml"), gates, heads);
        Location sp = spawnPoint(w);
        w.setSpawnLocation(sp.getBlockX(), sp.getBlockY(), sp.getBlockZ(), sp.getYaw());
    }

    // ------------------------------------------------------------------ helpers

    private static void set(World w, int x, int y, int z, Material m) {
        w.getBlockAt(x, y, z).setType(m, false);
    }

    private static void set(World w, int x, int y, int z, BlockData d) {
        w.getBlockAt(x, y, z).setBlockData(d, false);
    }

    /** Local gate coordinates (a = distance along the gate direction, p = sideways) to world x/z. */
    private static int wx(Gate g, int a, int p) { return g.dx() * a + (g.dz() != 0 ? p : 0); }
    private static int wz(Gate g, int a, int p) { return g.dz() * a + (g.dx() != 0 ? p : 0); }

    private static double edgeRadius(double theta) {
        return 41 + 2.6 * Math.sin(3 * theta + 0.4) + 1.8 * Math.sin(7 * theta + 1.3) + 1.1 * Math.sin(11 * theta);
    }

    /** Areas reserved for the corner features (no trees there). */
    private static boolean nearCorner(int x, int z, double radius) {
        for (int sx : new int[]{-1, 1}) for (int sz : new int[]{-1, 1}) {
            double dx = x - sx * CORNER, dz = z - sz * CORNER;
            if (dx * dx + dz * dz < radius * radius) return true;
        }
        return false;
    }

    private static boolean onPathOrPlaza(int x, int z) {
        double d = Math.sqrt(x * x + z * z);
        if (d <= PLAZA + 1.5) return true;
        return (Math.abs(x) <= 4 && Math.abs(z) <= GATE + 3) || (Math.abs(z) <= 4 && Math.abs(x) <= GATE + 3);
    }

    // ------------------------------------------------------------------ parts

    private static void clear(World w) {
        for (Entity e : w.getEntities()) {
            if (e.getScoreboardTags().contains(TAG)) e.remove();
        }
        for (int x = -110; x <= 110; x++) {
            for (int z = -110; z <= 110; z++) {
                for (int y = 20; y <= 110; y++) {
                    Block b = w.getBlockAt(x, y, z);
                    if (!b.getType().isAir()) b.setType(Material.AIR, false);
                }
            }
        }
    }

    private static void island(World w, Random rnd) {
        Material[] rock = {Material.STONE, Material.STONE, Material.STONE, Material.ANDESITE, Material.COBBLESTONE, Material.TUFF};
        for (int x = -48; x <= 48; x++) {
            for (int z = -48; z <= 48; z++) {
                double d = Math.sqrt(x * x + z * z);
                double r = edgeRadius(Math.atan2(z, x));
                if (d > r) continue;
                double t = d / r;
                int depth = (int) Math.round(Math.pow(1 - t * t, 0.7) * 26 + 2 + rnd.nextInt(3));
                for (int dy = 0; dy < depth; dy++) {
                    int y = Y - dy;
                    Material m;
                    if (dy == 0) m = Material.GRASS_BLOCK;
                    else if (dy < 4) m = Material.DIRT;
                    else if (dy >= depth - 2) m = rnd.nextBoolean() ? Material.TUFF : Material.DEEPSLATE;
                    else m = rock[rnd.nextInt(rock.length)];
                    set(w, x, y, z, m);
                }
                // hanging roots under the rim, dripstone further in
                if (t > 0.85 && rnd.nextInt(6) == 0) set(w, x, Y - depth, z, Material.HANGING_ROOTS);
                else if (t < 0.8 && rnd.nextInt(16) == 0) {
                    int len = 1 + rnd.nextInt(3);
                    for (int i = 0; i < len; i++) {
                        PointedDripstone pd = (PointedDripstone) Material.POINTED_DRIPSTONE.createBlockData();
                        pd.setVerticalDirection(BlockFace.DOWN);
                        pd.setThickness(i == len - 1 ? PointedDripstone.Thickness.TIP
                                : i == len - 2 ? PointedDripstone.Thickness.FRUSTUM : PointedDripstone.Thickness.MIDDLE);
                        set(w, x, Y - depth - i, z, pd);
                    }
                }
            }
        }
    }

    private static void plaza(World w) {
        for (int x = -PLAZA - 1; x <= PLAZA + 1; x++) {
            for (int z = -PLAZA - 1; z <= PLAZA + 1; z++) {
                double d = Math.sqrt(x * x + z * z);
                if (d > PLAZA + 0.4) continue;
                double theta = Math.atan2(z, x) + Math.PI;
                int sector = (int) (theta / (Math.PI / 8));
                Material m;
                if (d > PLAZA - 1) m = Material.POLISHED_DEEPSLATE;
                else if (d >= 5 && d < 6) m = Material.SMOOTH_STONE;
                else if (d >= 6 && d < PLAZA - 1) m = sector % 2 == 0 ? Material.STONE_BRICKS : Material.POLISHED_ANDESITE;
                else m = Material.POLISHED_ANDESITE;
                set(w, x, Y, z, m);
            }
        }
        // benches facing the fountain
        for (int i = 0; i < 4; i++) {
            double a = Math.PI / 4 + i * Math.PI / 2;
            int bx = (int) Math.round(Math.cos(a) * 10), bz = (int) Math.round(Math.sin(a) * 10);
            set(w, bx, Y + 1, bz, Material.SPRUCE_SLAB);
            set(w, bx + (bx > 0 ? 1 : -1), Y + 1, bz, Material.SPRUCE_SLAB);
            set(w, bx, Y + 1, bz + (bz > 0 ? 1 : -1), Material.SPRUCE_SLAB);
            set(w, bx + (bx > 0 ? 1 : -1), Y + 1, bz + (bz > 0 ? 1 : -1), Material.POTTED_AZALEA_BUSH);
        }
    }

    /**
     * A two-tier crystal fountain: a wide lit basin, a quartz pedestal with a glass core the beacon
     * beam shines through, and an upper bowl whose water spills over its whole edge as a ring of
     * water curtains (they land at radius ~3.3, well inside the basin, so nothing floods).
     */
    private static void fountain(World w) {
        BlockData source = Material.WATER.createBlockData();
        // lower basin, rim and a clean ring around it
        for (int x = -7; x <= 7; x++) {
            for (int z = -7; z <= 7; z++) {
                double d = Math.sqrt(x * x + z * z);
                if (d < 5.3) {
                    Material floor = d >= 3.7 && d < 4.4 ? Material.SEA_LANTERN
                            : d < 2.5 ? Material.DARK_PRISMARINE : Material.PRISMARINE_BRICKS;
                    set(w, x, Y - 1, z, floor);
                    set(w, x, Y, z, source);
                    set(w, x, Y + 1, z, Material.AIR);
                } else if (d < 6.4) {
                    set(w, x, Y - 1, z, Material.SMOOTH_QUARTZ);
                    set(w, x, Y, z, Material.SMOOTH_QUARTZ);
                    set(w, x, Y + 1, z, Material.SMOOTH_QUARTZ_SLAB);
                } else if (d < 7.1) {
                    set(w, x, Y, z, Material.POLISHED_DIORITE);
                }
            }
        }
        // beacon under the centre, its iron base hidden inside the island
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) set(w, x, Y - 2, z, Material.IRON_BLOCK);
        set(w, 0, Y - 1, 0, Material.BEACON);
        // pedestal: quartz pillars around a glass core
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                if (x == 0 && z == 0) continue;
                set(w, x, Y, z, Material.QUARTZ_PILLAR);
                set(w, x, Y + 1, z, Material.QUARTZ_PILLAR);
            }
        }
        // the crystal core, the beam goes straight through it
        for (int y = Y; y <= Y + 5; y++) set(w, 0, y, 0, Material.CYAN_STAINED_GLASS);
        // upper bowl: floor at Y+2, water at Y+3
        List<int[]> edge = new ArrayList<>();
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                double d = Math.sqrt(x * x + z * z);
                if (d > 2.5 || (x == 0 && z == 0)) continue;
                set(w, x, Y + 2, z, Material.SMOOTH_QUARTZ);
                if (d > 1.6) edge.add(new int[]{x, z});
                else set(w, x, Y + 3, z, source);
            }
        }
        // the edge water is placed last and with physics (re-placing an identical block would not
        // trigger an update), so it starts spilling over all around
        for (int[] e : edge) w.getBlockAt(e[0], Y + 3, e[1]).setBlockData(source, true);
    }

    private static void path(World w, Gate g, Random rnd) {
        for (int a = PLAZA - 1; a <= GATE + 2; a++) {
            for (int p = -2; p <= 2; p++) {
                Material m = Math.abs(p) == 2 ? Material.POLISHED_ANDESITE
                        : switch (rnd.nextInt(10)) { case 0, 1 -> Material.MOSSY_STONE_BRICKS; case 2 -> Material.CRACKED_STONE_BRICKS; default -> Material.STONE_BRICKS; };
                set(w, wx(g, a, p), Y, wz(g, a, p), m);
            }
            if (a == PLAZA + 9) arch(w, g, a);
            if (a > PLAZA + 1 && a < GATE - 1 && (a - PLAZA) % 6 == 0) {
                for (int side : new int[]{-3, 3}) {
                    int x = wx(g, a, side), z = wz(g, a, side);
                    set(w, x, Y + 1, z, Material.STONE_BRICK_WALL);
                    set(w, x, Y + 2, z, Material.STONE_BRICK_WALL);
                    set(w, x, Y + 3, z, Material.LANTERN);
                }
            }
        }
    }

    /** A cherry-wood arch covered in flowering azalea over the path. */
    private static void arch(World w, Gate g, int a) {
        for (int side : new int[]{-3, 3}) {
            for (int y = Y + 1; y <= Y + 4; y++) set(w, wx(g, a, side), y, wz(g, a, side), Material.STRIPPED_CHERRY_LOG);
        }
        for (int p = -3; p <= 3; p++) set(w, wx(g, a, p), Y + 5, wz(g, a, p), leaves(Material.FLOWERING_AZALEA_LEAVES));
        for (int p = -2; p <= 2; p++) set(w, wx(g, a, p), Y + 6, wz(g, a, p), leaves(p % 2 == 0 ? Material.AZALEA_LEAVES : Material.FLOWERING_AZALEA_LEAVES));
        for (int side : new int[]{-2, 2}) set(w, wx(g, a, side), Y + 4, wz(g, a, side), leaves(Material.FLOWERING_AZALEA_LEAVES));
        set(w, wx(g, a, 0), Y + 4, wz(g, a, 0), lantern(true));
    }

    /** Leaves that never decay. */
    private static BlockData leaves(Material m) {
        BlockData d = m.createBlockData();
        if (d instanceof org.bukkit.block.data.type.Leaves l) l.setPersistent(true);
        return d;
    }

    private static void gate(World w, Gate g) {
        // thick quartz pillars, a beam, a crown with the coloured accent block
        for (int a = GATE - 1; a <= GATE + 1; a++) {
            for (int side : new int[]{-4, 4}) {
                for (int y = Y + 1; y <= Y + 8; y++) set(w, wx(g, a, side), y, wz(g, a, side), Material.QUARTZ_PILLAR);
                set(w, wx(g, a, side), Y + 1, wz(g, a, side), Material.CHISELED_QUARTZ_BLOCK);
            }
            for (int p = -4; p <= 4; p++) set(w, wx(g, a, p), Y + 9, wz(g, a, p), Material.QUARTZ_BRICKS);
        }
        for (int p = -3; p <= 3; p++) set(w, wx(g, GATE, p), Y + 10, wz(g, GATE, p), Material.SMOOTH_QUARTZ);
        for (int p = -1; p <= 1; p++) set(w, wx(g, GATE, p), Y + 11, wz(g, GATE, p), Material.SMOOTH_QUARTZ);
        set(w, wx(g, GATE, 0), Y + 12, wz(g, GATE, 0), g.accent());
        // coloured glass trim inside the opening edges
        for (int y = Y + 1; y <= Y + 8; y++) {
            set(w, wx(g, GATE + 1, -3), y, wz(g, GATE + 1, -3), g.glass());
            set(w, wx(g, GATE + 1, 3), y, wz(g, GATE + 1, 3), g.glass());
        }
        for (int p = -3; p <= 3; p++) set(w, wx(g, GATE + 1, p), Y + 8, wz(g, GATE + 1, p), g.glass());
        // lanterns hanging from the beam, a glowing floor in the opening
        set(w, wx(g, GATE - 1, -3), Y + 8, wz(g, GATE - 1, -3), lantern(true));
        set(w, wx(g, GATE - 1, 3), Y + 8, wz(g, GATE - 1, 3), lantern(true));
        for (int p = -2; p <= 2; p++) set(w, wx(g, GATE, p), Y, wz(g, GATE, p), Material.SEA_LANTERN);
        // end rods on the beam corners, coloured banners hanging on the inner side of the beam
        for (int side : new int[]{-4, 4}) set(w, wx(g, GATE, side), Y + 10, wz(g, GATE, side), Material.END_ROD);
        Material banner = Material.matchMaterial(g.glass().name().replace("_STAINED_GLASS", "_WALL_BANNER"));
        if (banner != null) {
            BlockFace towardCenter = face(-g.dx(), -g.dz());
            for (int p : new int[]{-2, 2}) {
                BlockData b = banner.createBlockData();
                if (b instanceof Directional d) d.setFacing(towardCenter);
                set(w, wx(g, GATE - 2, p), Y + 9, wz(g, GATE - 2, p), b);
            }
        }
    }

    private static BlockFace face(int dx, int dz) {
        if (dx > 0) return BlockFace.EAST;
        if (dx < 0) return BlockFace.WEST;
        return dz > 0 ? BlockFace.SOUTH : BlockFace.NORTH;
    }

    /** The closest of the 16 skull rotations for looking along (fx, fz). */
    private static BlockFace rotation(double fx, double fz) {
        BlockFace[] faces = {BlockFace.SOUTH, BlockFace.SOUTH_SOUTH_WEST, BlockFace.SOUTH_WEST, BlockFace.WEST_SOUTH_WEST,
                BlockFace.WEST, BlockFace.WEST_NORTH_WEST, BlockFace.NORTH_WEST, BlockFace.NORTH_NORTH_WEST,
                BlockFace.NORTH, BlockFace.NORTH_NORTH_EAST, BlockFace.NORTH_EAST, BlockFace.EAST_NORTH_EAST,
                BlockFace.EAST, BlockFace.EAST_SOUTH_EAST, BlockFace.SOUTH_EAST, BlockFace.SOUTH_SOUTH_EAST};
        double yaw = Math.toDegrees(Math.atan2(-fx, fz));
        int i = (int) Math.round(yaw / 22.5);
        return faces[((i % 16) + 16) % 16];
    }

    private static void plazaLamps(World w) {
        for (int k = 0; k < 8; k++) {
            double a = Math.toRadians(22.5 + 45 * k);
            int x = (int) Math.round(Math.cos(a) * 13), z = (int) Math.round(Math.sin(a) * 13);
            set(w, x, Y + 1, z, Material.STONE_BRICK_WALL);
            set(w, x, Y + 2, z, Material.STONE_BRICK_WALL);
            set(w, x, Y + 3, z, Material.STONE_BRICK_WALL);
            set(w, x, Y + 4, z, Material.LANTERN);
        }
    }

    /**
     * A round stage with three pedestals (1st in the middle and highest) facing the plaza. Heads, labels
     * and the click targets are filled in at runtime by SpawnShowcase. Returns the head block positions.
     */
    private static List<int[]> showcase(World w, int cx, int cz, String group, String title) {
        double len = Math.sqrt(cx * cx + cz * cz);
        double fx = -cx / len, fz = -cz / len;     // towards the plaza
        double rx = -fz, rz = fx;                  // sideways
        for (int x = -6; x <= 6; x++) {
            for (int z = -6; z <= 6; z++) {
                double d = Math.sqrt(x * x + z * z);
                if (d > 5.6) continue;
                Material m = d > 4.6 ? Material.POLISHED_DEEPSLATE : d < 1.6 ? Material.CHISELED_QUARTZ_BLOCK
                        : ((x + z) & 1) == 0 ? Material.SMOOTH_QUARTZ : Material.QUARTZ_BRICKS;
                set(w, cx + x, Y, cz + z, m);
            }
        }
        Material[] tops = {Material.GOLD_BLOCK, Material.IRON_BLOCK, Material.WAXED_COPPER_BLOCK};
        int[] heights = {3, 2, 1};
        int[] side = {0, -1, 1};
        List<int[]> heads = new ArrayList<>();
        for (int rank = 1; rank <= 3; rank++) {
            int k = side[rank - 1];
            int px = (int) Math.round(cx + rx * k * 3.2 + fx * Math.abs(k) * 1.3);
            int pz = (int) Math.round(cz + rz * k * 3.2 + fz * Math.abs(k) * 1.3);
            int h = heights[rank - 1];
            for (int y = Y + 1; y < Y + h; y++) set(w, px, y, pz, Material.QUARTZ_PILLAR);
            set(w, px, Y + h, pz, tops[rank - 1]);
            BlockData head = Material.PLAYER_HEAD.createBlockData();
            // skull rotation points the back of the head along the vector, so use the opposite
            if (head instanceof Rotatable r) r.setRotation(rotation(-fx, -fz));
            set(w, px, Y + h + 1, pz, head);
            heads.add(new int[]{px, Y + h + 1, pz});
            String tag = "fb_show_" + group + "_" + rank;
            // just above the head
            Location label = new Location(w, px + 0.5, Y + h + 1.7, pz + 0.5);
            text(w, label, "<gold>#" + rank + "</gold>\n<gray>…", 1.15f, tag);
            int height = h;
            w.spawn(new Location(w, px + 0.5, Y + 1, pz + 0.5), Interaction.class, it -> {
                it.setInteractionWidth(1.3f);
                it.setInteractionHeight(height + 1.1f);
                it.setResponsive(true);
                it.setPersistent(true);
                it.addScoreboardTag(TAG);
                it.addScoreboardTag(tag);
            });
        }
        // title floating behind the podium, two lamp posts
        text(w, new Location(w, cx - fx * 2.5 + 0.5, Y + 7.2, cz - fz * 2.5 + 0.5), title, 1.6f, "fb_show_" + group + "_title");
        for (int k : new int[]{-1, 1}) {
            int lx = (int) Math.round(cx + rx * k * 4.8 - fx * 3.2), lz = (int) Math.round(cz + rz * k * 4.8 - fz * 3.2);
            set(w, lx, Y + 1, lz, Material.QUARTZ_PILLAR);
            set(w, lx, Y + 2, lz, Material.QUARTZ_PILLAR);
            set(w, lx, Y + 3, lz, Material.SEA_LANTERN);
        }
        return heads;
    }

    /** A round reading corner with a floating "how it works" panel (text refreshed from config). */
    private static void infoBoard(World w, int cx, int cz, List<String> tips) {
        for (int x = -5; x <= 5; x++) {
            for (int z = -5; z <= 5; z++) {
                double d = Math.sqrt(x * x + z * z);
                if (d > 4.6) continue;
                set(w, cx + x, Y, cz + z, d > 3.6 ? Material.POLISHED_DEEPSLATE : Material.SPRUCE_PLANKS);
            }
        }
        for (int[] o : new int[][]{{3, 0}, {-3, 0}, {0, 3}, {0, -3}}) {
            set(w, cx + o[0], Y + 1, cz + o[1], Material.BOOKSHELF);
            set(w, cx + o[0], Y + 2, cz + o[1], Material.BOOKSHELF);
            set(w, cx + o[0], Y + 3, cz + o[1], Material.LANTERN);
        }
        set(w, cx, Y + 1, cz, Material.LECTERN);
        w.spawn(new Location(w, cx + 0.5, Y + 3.2, cz + 0.5), TextDisplay.class, td -> {
            td.text(MM.deserialize(infoText(tips)));
            td.setBillboard(Display.Billboard.VERTICAL);
            td.setAlignment(TextDisplay.TextAlignment.LEFT);
            td.setLineWidth(260);
            td.setShadowed(true);
            td.setBackgroundColor(Color.fromARGB(150, 10, 12, 20));
            td.setViewRange(1.5f);
            td.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(1.1f, 1.1f, 1.1f), new AxisAngle4f()));
            td.setPersistent(true);
            td.addScoreboardTag(TAG);
            td.addScoreboardTag("fb_info");
        });
    }

    /** The big label above the fountain, with live numbers (refreshed by SpawnShowcase). */
    public static String titleText(int online, int worlds, long visits) {
        return "<bold><gradient:#5ee7a0:#3fb8ff>FREEBUILD</gradient></bold>\n<gray>Your own world · Build anything\n"
                + "<#5ee7a0>●</#5ee7a0> <white>" + online + "</white> <gray>online · <white>" + worlds + "</white> <gray>worlds · <white>"
                + visits + "</white> <gray>visits\n<white>/is</white> <gray>opens the menu";
    }

    public static String infoText(List<String> tips) {
        StringBuilder sb = new StringBuilder("<bold><gradient:#5ee7a0:#3fb8ff>HOW IT WORKS</gradient></bold>\n");
        for (String t : tips) sb.append("\n<#5ee7a0>▸</#5ee7a0> <white>").append(t);
        return sb.toString();
    }

    /** A small pond whose stream runs to the island edge and falls off as a waterfall. */
    private static void pond(World w, int cx, int cz, Random rnd) {
        BlockData source = Material.WATER.createBlockData();
        for (int x = -5; x <= 5; x++) {
            for (int z = -5; z <= 5; z++) {
                double d = Math.sqrt(x * x / 1.3 + z * z);
                if (d > 4.2) continue;
                set(w, cx + x, Y - 2, cz + z, Material.CLAY);
                if (d < 2.5) set(w, cx + x, Y - 1, cz + z, source);
                else set(w, cx + x, Y - 1, cz + z, Material.SAND);
                set(w, cx + x, Y, cz + z, source);
                if (rnd.nextInt(9) == 0) set(w, cx + x, Y + 1, cz + z, Material.LILY_PAD);
            }
        }
        // sugar cane and a few rocks on the rim
        for (int i = 0; i < 40; i++) {
            double a = rnd.nextDouble() * Math.PI * 2;
            int x = cx + (int) Math.round(Math.cos(a) * 5.6), z = cz + (int) Math.round(Math.sin(a) * 4.8);
            if (w.getBlockAt(x, Y, z).getType() != Material.GRASS_BLOCK) continue;
            if (rnd.nextInt(3) == 0) set(w, x, Y + 1, z, Material.MOSSY_COBBLESTONE);
            else { set(w, x, Y + 1, z, Material.SUGAR_CANE); set(w, x, Y + 2, z, Material.SUGAR_CANE); }
        }
        // stream: staircase towards the edge (away from the centre), all source blocks
        int x = cx - 3, z = cz + 3;
        boolean stepX = true;
        int[] last = null;
        for (int i = 0; i < 40; i++) {
            if (Math.sqrt(x * x + z * z) > edgeRadius(Math.atan2(z, x)) - 0.5) break;
            set(w, x, Y - 1, z, Material.STONE);
            set(w, x, Y, z, source);
            w.getBlockAt(x, Y + 1, z).setType(Material.AIR, false);
            last = new int[]{x, z};
            if (stepX) x--; else z++;
            stepX = !stepX;
        }
        if (last != null) {
            // clear the rim so the water can spill over, then kick off the flow
            for (int[] o : new int[][]{{-1, 0}, {0, 1}}) {
                int ex = last[0] + o[0], ez = last[1] + o[1];
                if (Math.sqrt(ex * ex + ez * ez) > edgeRadius(Math.atan2(ez, ex)) - 1.5) {
                    for (int y = Y; y >= Y - 3; y--) w.getBlockAt(ex, y, ez).setType(Material.AIR, false);
                }
            }
            w.getBlockAt(last[0], Y, last[1]).setBlockData(source, true);
        }
    }

    private static BlockData lantern(boolean hanging) {
        BlockData d = Material.LANTERN.createBlockData();
        if (d instanceof org.bukkit.block.data.type.Lantern l) l.setHanging(hanging);
        return d;
    }

    private static void decorate(World w, Random rnd) {
        Material[] flowers = {Material.POPPY, Material.DANDELION, Material.CORNFLOWER, Material.ALLIUM, Material.AZURE_BLUET,
                Material.OXEYE_DAISY, Material.PINK_TULIP, Material.LILY_OF_THE_VALLEY};
        // trees first, between the paths
        TreeType[] trees = {TreeType.CHERRY, TreeType.CHERRY, TreeType.TREE, TreeType.BIRCH};
        int planted = 0;
        for (int i = 0; i < 400 && planted < 14; i++) {
            double ang = rnd.nextDouble() * Math.PI * 2;
            double dist = 20 + rnd.nextDouble() * 16;
            int x = (int) Math.round(Math.cos(ang) * dist), z = (int) Math.round(Math.sin(ang) * dist);
            if (Math.abs(x) <= 8 || Math.abs(z) <= 8 || nearCorner(x, z, 9.5)) continue;
            if (dist > edgeRadius(Math.atan2(z, x)) - 4) continue;
            if (w.getBlockAt(x, Y, z).getType() != Material.GRASS_BLOCK || !w.getBlockAt(x, Y + 1, z).getType().isAir()) continue;
            if (w.generateTree(new Location(w, x, Y + 1, z), rnd, trees[planted % trees.length])) planted++;
        }
        for (int x = -46; x <= 46; x++) {
            for (int z = -46; z <= 46; z++) {
                if (onPathOrPlaza(x, z)) continue;
                if (w.getBlockAt(x, Y, z).getType() != Material.GRASS_BLOCK || !w.getBlockAt(x, Y + 1, z).getType().isAir()) continue;
                int roll = rnd.nextInt(100);
                if (roll < 14) set(w, x, Y + 1, z, Material.SHORT_GRASS);
                else if (roll < 20) set(w, x, Y + 1, z, flowers[rnd.nextInt(flowers.length)]);
                else if (roll < 22) set(w, x, Y + 1, z, Material.PINK_PETALS);
                else if (roll < 23) set(w, x, Y + 1, z, Material.FERN);
            }
        }
    }

    private static void islets(World w, Random rnd) {
        int count = 8;
        for (int i = 0; i < count; i++) {
            double ang = Math.PI * 2 * i / count + 0.35 + rnd.nextDouble() * 0.3;
            double dist = 58 + rnd.nextDouble() * 20;
            int cx = (int) Math.round(Math.cos(ang) * dist), cz = (int) Math.round(Math.sin(ang) * dist);
            int cy = Y - 12 + rnd.nextInt(28);
            int r = 3 + rnd.nextInt(4);
            for (int x = -r - 1; x <= r + 1; x++) {
                for (int z = -r - 1; z <= r + 1; z++) {
                    double d = Math.sqrt(x * x + z * z) + rnd.nextDouble() * 0.6;
                    if (d > r) continue;
                    int depth = (int) Math.round((1 - d / r) * (r * 1.6)) + 1;
                    for (int dy = 0; dy < depth; dy++) {
                        set(w, cx + x, cy - dy, cz + z, dy == 0 ? Material.GRASS_BLOCK : dy < 2 ? Material.DIRT : Material.STONE);
                    }
                    if (rnd.nextInt(4) == 0) set(w, cx + x, cy + 1, cz + z, rnd.nextBoolean() ? Material.SHORT_GRASS : Material.DANDELION);
                }
            }
            if (r >= 4) w.generateTree(new Location(w, cx, cy + 1, cz), rnd, rnd.nextBoolean() ? TreeType.CHERRY : TreeType.TREE);
        }
    }

    private static void labels(World w, List<Gate> gates) {
        for (Gate g : gates) {
            Location l = new Location(w, wx(g, GATE, 0) + 0.5, Y + 14.2, wz(g, GATE, 0) + 0.5);
            text(w, l, g.title() + "\n" + g.subtitle(), 2.2f);
        }
        text(w, new Location(w, 0.5, Y + 10.5, 0.5), titleText(0, 0, 0), 2.6f, "fb_title");
    }

    private static void text(World w, Location l, String mini, float scale) {
        text(w, l, mini, scale, null);
    }

    private static void text(World w, Location l, String mini, float scale, String extraTag) {
        w.spawn(l, TextDisplay.class, td -> {
            if (extraTag != null) td.addScoreboardTag(extraTag);
            td.text(MM.deserialize(mini));
            td.setBillboard(Display.Billboard.CENTER);
            td.setAlignment(TextDisplay.TextAlignment.CENTER);
            td.setShadowed(true);
            td.setSeeThrough(false);
            td.setBackgroundColor(Color.fromARGB(90, 0, 0, 0));
            td.setViewRange(2.0f);
            td.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                    new Vector3f(scale, scale, scale), new AxisAngle4f()));
            td.setPersistent(true);
            td.addScoreboardTag(TAG);
        });
    }

    private static void writePortals(File file, List<Gate> gates, Map<String, List<int[]>> heads) {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of(
                "Walk-through portals in the spawn world. Written by /fbadmin buildspawn.",
                "Actions: home, browse, random, museum, featured. Boxes are block coordinates (inclusive).",
                "Built your own spawn? Move the boxes to your portals and run /fbadmin reload."));
        for (Gate g : gates) {
            String k = "portals." + g.action();
            int x1 = wx(g, GATE - 1, -3), z1 = wz(g, GATE - 1, -3);
            int x2 = wx(g, GATE + 1, 3), z2 = wz(g, GATE + 1, 3);
            y.set(k + ".action", g.action());
            y.set(k + ".min", List.of(Math.min(x1, x2), Y + 1, Math.min(z1, z2)));
            y.set(k + ".max", List.of(Math.max(x1, x2), Y + 7, Math.max(z1, z2)));
            y.set(k + ".color", String.format("#%06X", g.particle().asRGB()));
            // the curtain of particles is drawn in the middle plane of the gate
            y.set(k + ".curtain", List.of(wx(g, GATE, -3), wz(g, GATE, -3), wx(g, GATE, 3), wz(g, GATE, 3)));
        }
        for (Map.Entry<String, List<int[]>> e : heads.entrySet()) {
            int rank = 1;
            for (int[] h : e.getValue()) y.set("showcases." + e.getKey() + "." + rank++, List.of(h[0], h[1], h[2]));
        }
        try {
            file.getParentFile().mkdirs();
            y.save(file);
        } catch (IOException ignored) {
        }
    }
}
