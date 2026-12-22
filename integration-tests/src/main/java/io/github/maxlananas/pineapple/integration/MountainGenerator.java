package io.github.maxlananas.pineapple.integration;

import java.util.Random;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;
import org.jspecify.annotations.Nullable;

/**
 * Generates a single mountain as high as Mount Everest at the origin, and flat land around it.
 */
public final class MountainGenerator extends ChunkGenerator {

    static final int SUMMIT = 8848;
    static final int LAND = 64;
    private static final int RADIUS = 160;

    /**
     * Finds the highest block of a column.
     *
     * @param x the x coordinate
     * @param z the z coordinate
     * @return its altitude
     */
    static int surface(final int x, final int z) {
        final double distance = Math.sqrt((double) x * x + (double) z * z);
        if (distance >= RADIUS) {
            return LAND;
        }
        return LAND + (int) Math.round((SUMMIT - LAND) * Math.pow(1.0 - distance / RADIUS, 1.5));
    }

    private static Material rock(final int y, final int surface) {
        if (y == surface) {
            return y > 5000 ? Material.SNOW_BLOCK : Material.GRASS_BLOCK;
        }
        // Layers make it easy to see on a screenshot which altitude is shown
        return switch (Math.floorMod(y >> 4, 4)) {
            case 0 -> Material.STONE;
            case 1 -> Material.ANDESITE;
            case 2 -> Material.GRANITE;
            default -> Material.DEEPSLATE;
        };
    }

    @Override
    public void generateNoise(final WorldInfo worldInfo, final Random random, final int chunkX, final int chunkZ, final ChunkData chunkData) {
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                final int surface = surface((chunkX << 4) + x, (chunkZ << 4) + z);
                for (int y = Math.max(worldInfo.getMinHeight(), surface - 80); y <= surface; y++) {
                    chunkData.setBlock(x, y, z, rock(y, surface));
                }
                // The inside is one kind of rock, which is what most of a real mountain looks like to the server
                chunkData.setRegion(x, worldInfo.getMinHeight(), z, x + 1, Math.max(worldInfo.getMinHeight() + 1, surface - 80), z + 1, Material.STONE);
            }
        }
    }

    @Override
    public @Nullable Location getFixedSpawnLocation(final World world, final Random random) {
        return new Location(world, 200.5, LAND + 1, 200.5);
    }
}
