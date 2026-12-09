package dev.freebuild.worlds.world;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.generator.BiomeProvider;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;

import java.util.List;
import java.util.Random;

/** Cheap generators: nothing but fixed layers, no caves, decorations, structures or mobs. */
public final class Generators {

    private Generators() {}

    public static final class SingleBiome extends BiomeProvider {
        private final Biome biome;
        public SingleBiome(Biome biome) { this.biome = biome; }
        @Override public Biome getBiome(WorldInfo info, int x, int y, int z) { return biome; }
        @Override public List<Biome> getBiomes(WorldInfo info) { return List.of(biome); }
    }

    /** Base: generates nothing at all. */
    public static class Void extends ChunkGenerator {
        private final Biome biome;
        private final int spawnY;

        public Void(Biome biome, int spawnY) {
            this.biome = biome;
            this.spawnY = spawnY;
        }

        @Override public BiomeProvider getDefaultBiomeProvider(WorldInfo info) { return new SingleBiome(biome); }
        @Override public boolean isParallelCapable() { return true; }
        @Override public boolean shouldGenerateNoise() { return false; }
        @Override public boolean shouldGenerateSurface() { return false; }
        @Override public boolean shouldGenerateBedrock() { return false; }
        @Override public boolean shouldGenerateCaves() { return false; }
        @Override public boolean shouldGenerateDecorations() { return false; }
        @Override public boolean shouldGenerateMobs() { return false; }
        @Override public boolean shouldGenerateStructures() { return false; }

        @Override
        public Location getFixedSpawnLocation(World world, Random random) {
            return new Location(world, 0.5, spawnY, 0.5);
        }
    }

    /**
     * Bedrock at the bottom, stone up to the surface, one layer of grass on top, but only inside the
     * world border (blocks -half..half-1 on both axes); everything outside stays void, like the
     * normal-terrain preset.
     */
    public static final class Flat extends Void {
        private final int surfaceY;
        private final int half;

        /** Unlimited flat ground (no border cut-off). */
        public Flat(int surfaceY) {
            this(surfaceY, Integer.MAX_VALUE / 2);
        }

        /** Flat ground that stops at a border of {@code 2 * half} blocks centred on 0,0. */
        public Flat(int surfaceY, int half) {
            super(Biome.PLAINS, surfaceY + 1);
            this.surfaceY = surfaceY;
            this.half = half;
        }

        @Override
        public void generateNoise(WorldInfo info, Random random, int chunkX, int chunkZ, ChunkData data) {
            // the part of this chunk inside the border, in chunk-local coordinates (max exclusive)
            int x0 = Math.max(0, -half - chunkX * 16), x1 = Math.min(16, half - chunkX * 16);
            int z0 = Math.max(0, -half - chunkZ * 16), z1 = Math.min(16, half - chunkZ * 16);
            if (x0 >= x1 || z0 >= z1) return; // completely outside: void
            int min = info.getMinHeight();
            data.setRegion(x0, min, z0, x1, min + 1, z1, Material.BEDROCK);
            data.setRegion(x0, min + 1, z0, x1, surfaceY, z1, Material.STONE);
            data.setRegion(x0, surfaceY - 3, z0, x1, surfaceY, z1, Material.DIRT);
            data.setRegion(x0, surfaceY, z0, x1, surfaceY + 1, z1, Material.GRASS_BLOCK);
        }
    }
}
