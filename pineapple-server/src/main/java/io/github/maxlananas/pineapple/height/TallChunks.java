package io.github.maxlananas.pineapple.height;

import ca.spottedleaf.moonrise.patches.starlight.light.SWMRNibbleArray;
import java.util.Map;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ZeroBitStorage;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseSettings;
import org.bukkit.craftbukkit.generator.CustomWorldChunkManager;
import org.jspecify.annotations.Nullable;

/**
 * Keeps the many empty sections of tall chunks cheap to generate, save and load.
 */
public final class TallChunks {

    private TallChunks() {
    }

    /**
     * Whether a chunk can be created without any sections until something needs them.
     *
     * @param level    the world
     * @param sections the sections the chunk is created with
     * @return {@code true} if there are none, and creating all of them would be expensive
     */
    public static boolean canWaitForSections(final LevelHeightAccessor level, final @Nullable LevelChunkSection[] sections) {
        if (HeightRange.fitsClient(level.getMinY(), level.getHeight())) {
            return false;
        }
        for (final LevelChunkSection section : sections) {
            if (section != null) {
                return false;
            }
        }
        return true;
    }

    /**
     * A range of section coordinates.
     *
     * @param min the lowest section
     * @param max the highest section
     */
    public record Sections(int min, int max) {
    }

    /**
     * Finds the sections a generator has to be asked about biomes for.
     *
     * <p>The biomes of the vanilla generator do not change above and below its terrain, which only fills a small part of a
     * tall world. The biomes of a plugin may depend on the altitude, so they are asked for everywhere.</p>
     *
     * @param generator the generator
     * @param chunk     the chunk
     * @return the sections, all others have the biomes of the closest of these
     */
    public static Sections sectionsWithOwnBiomes(final ChunkGenerator generator, final ChunkAccess chunk) {
        if (!HeightRange.fitsClient(chunk.getMinY(), chunk.getHeight())
            && generator instanceof final NoiseBasedChunkGenerator noise
            && !(generator.getBiomeSource() instanceof CustomWorldChunkManager)) {
            final NoiseSettings terrain = noise.generatorSettings().value().noiseSettings().clampToHeightAccessor(chunk);
            if (terrain.height() > 0) {
                return new Sections(terrain.minY() >> 4, terrain.minY() + terrain.height() - 1 >> 4);
            }
        }
        return new Sections(chunk.getMinSectionY(), chunk.getMaxSectionY());
    }

    /**
     * Leaves out the heightmaps of a chunk that was saved before its world became taller. They are calculated again.
     *
     * @param level the world
     * @param saved the saved heightmaps
     * @return the heightmaps that fit the world
     */
    public static Map<Heightmap.Types, long[]> usableHeightmaps(final LevelHeightAccessor level, final Map<Heightmap.Types, long[]> saved) {
        if (!HeightRange.fitsClient(level.getMinY(), level.getHeight())) {
            final int length = WindowSlicer.heightmapLongs(level.getHeight());
            saved.values().removeIf(heights -> heights.length != length);
        }
        return saved;
    }

    /**
     * Whether a section does not have to be saved, because {@link #restore} creates the same one again.
     *
     * <p>Sections that other servers can read are always saved.</p>
     *
     * @param level      the world
     * @param sections   the sections of the chunk
     * @param index      the index of the section
     * @param blockLight the block light of the section
     * @param skyLight   the sky light of the section
     * @return {@code true} if the section has nothing worth saving
     */
    public static boolean canRestore(
        final ServerLevel level, final LevelChunkSection[] sections, final int index, final SWMRNibbleArray blockLight, final SWMRNibbleArray skyLight
    ) {
        if (level.pineapple$tallWorld == null || index < 0 || index >= sections.length) {
            return false;
        }
        final int sectionY = level.getMinSectionY() + index;
        final int neighbour = sectionY < 0 ? index + 1 : index - 1;
        if (sectionY == (byte) sectionY || neighbour < 0 || neighbour >= sections.length) {
            return false;
        }
        if (!blockLight.isNullNibbleVisible() || !skyLight.isNullNibbleVisible()) {
            return false;
        }
        if (onlyValue(sections[index].getStates()) != Blocks.AIR.defaultBlockState()) {
            return false;
        }
        final Holder<Biome> biome = onlyValue(sections[index].getBiomes());
        return biome != null && biome == onlyValue(sections[neighbour].getBiomes());
    }

    private static <T> @Nullable T onlyValue(final PalettedContainerRO<T> container) {
        final PalettedContainer.Data<T> data = ((PalettedContainer<T>) container).data;
        return data.storage() instanceof ZeroBitStorage ? data.palette().valueFor(0) : null;
    }

    /**
     * Creates the sections that were not saved, and those of a world that has become taller since. They are empty and
     * have the biomes of the next section towards Y 0.
     *
     * @param level    the world
     * @param pos      the position of the chunk
     * @param sections the sections of the chunk
     */
    public static void restore(final ServerLevel level, final ChunkPos pos, final @Nullable LevelChunkSection[] sections) {
        if (level.pineapple$tallWorld == null) {
            return;
        }
        final int middle = Math.clamp(-level.getMinSectionY(), 0, sections.length - 1);
        if (sections[middle] == null) {
            final LevelChunkSection closest = closestTo(sections, middle);
            if (closest == null) {
                return;
            }
            sections[middle] = emptyLike(level, pos, middle, closest);
        }
        for (int index = middle + 1; index < sections.length; index++) {
            if (sections[index] == null) {
                sections[index] = emptyLike(level, pos, index, sections[index - 1]);
            }
        }
        for (int index = middle - 1; index >= 0; index--) {
            if (sections[index] == null) {
                sections[index] = emptyLike(level, pos, index, sections[index + 1]);
            }
        }
    }

    private static @Nullable LevelChunkSection closestTo(final @Nullable LevelChunkSection[] sections, final int index) {
        for (int distance = 1; distance < sections.length; distance++) {
            if (index + distance < sections.length && sections[index + distance] != null) {
                return sections[index + distance];
            }
            if (index - distance >= 0 && sections[index - distance] != null) {
                return sections[index - distance];
            }
        }
        return null;
    }

    private static LevelChunkSection emptyLike(final ServerLevel level, final ChunkPos pos, final int index, final LevelChunkSection neighbour) {
        return new LevelChunkSection(
            level.palettedContainerFactory().createForBlockStates(level, pos, level.getSectionYFromSectionIndex(index)),
            neighbour.getBiomes().copy()
        );
    }
}
