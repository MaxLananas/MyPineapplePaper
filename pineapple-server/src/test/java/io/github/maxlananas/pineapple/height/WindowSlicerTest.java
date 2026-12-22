package io.github.maxlananas.pineapple.height;

import io.netty.buffer.Unpooled;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Random;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import org.bukkit.support.RegistryHelper;
import org.bukkit.support.environment.VanillaFeature;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cuts real chunk data, and reads the result the way a client does.
 */
@VanillaFeature
class WindowSlicerTest {

    private static final TallWorld EVEREST = new TallWorld(new HeightRange(-64, 10239), TallWorld.MAX_VIEW_HEIGHT);

    private static PalettedContainerFactory containers() {
        return PalettedContainerFactory.create(RegistryHelper.registryAccess());
    }

    private static LevelChunkSection[] emptySections(final PalettedContainerFactory containers) {
        final LevelChunkSection[] sections = new LevelChunkSection[EVEREST.range().sections()];
        Arrays.setAll(sections, index -> new LevelChunkSection(containers.createForBlockStates(), containers.createForBiomes()));
        return sections;
    }

    private static byte[] write(final LevelChunkSection[] sections) {
        final byte[] bytes = new byte[Arrays.stream(sections).mapToInt(LevelChunkSection::getSerializedSize).sum()];
        final FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
        buffer.writerIndex(0);
        for (int index = 0; index < sections.length; index++) {
            sections[index].write(buffer, null, index);
        }
        assertEquals(bytes.length, buffer.writerIndex());
        return bytes;
    }

    private static LevelChunkSection[] readLikeAClient(final PalettedContainerFactory containers, final byte[] bytes) {
        final FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
        final LevelChunkSection[] sections = new LevelChunkSection[EVEREST.view().sections()];
        for (int index = 0; index < sections.length; index++) {
            sections[index] = new LevelChunkSection(containers.createForBlockStates(), containers.createForBiomes());
            sections[index].read(buffer);
        }
        assertEquals(0, buffer.readableBytes(), "the client has read everything");
        return sections;
    }

    @ParameterizedTest
    @ValueSource(ints = {-64, 319, 1791, 1792, 5000, 8848, 10001, 10239})
    void clientsReadTheRightSections(final int y) {
        final PalettedContainerFactory containers = containers();
        final Registry<Biome> biomes = RegistryHelper.registryAccess().lookupOrThrow(Registries.BIOME);
        final List<? extends Holder<Biome>> allBiomes = biomes.listElements().toList();
        final LevelChunkSection[] world = emptySections(containers);
        final Random random = new Random(y);
        for (int index = 0; index < world.length; index++) {
            // Every kind of palette: none, small, large, and values without any palette
            final int kinds = new int[] {0, 1, 2, 16, 17, 256, 2000}[random.nextInt(7)];
            for (int block = 0; block < Math.min(kinds * 4, 4096); block++) {
                world[index].setBlockState(random.nextInt(16), random.nextInt(16), random.nextInt(16), Block.BLOCK_STATE_REGISTRY.byId(1 + random.nextInt(kinds)));
            }
            final int biomeKinds = new int[] {1, 2, 8, 40}[random.nextInt(4)];
            for (int quart = 0; quart < (biomeKinds == 1 ? 0 : 64); quart++) {
                world[index].setNoiseBiome(quart & 3, quart >> 2 & 3, quart >> 4, allBiomes.get(random.nextInt(biomeKinds)));
            }
        }

        final HeightWindow window = EVEREST.windowAt(y);
        final LevelChunkSection[] client = readLikeAClient(containers, WindowSlicer.sections(write(world), window));
        for (int index = 0; index < client.length; index++) {
            final int worldIndex = window.firstSectionIndex() + index;
            for (int block = 0; block < 4096; block++) {
                final int blockX = block & 15;
                final int blockY = block >> 8;
                final int blockZ = block >> 4 & 15;
                assertSame(
                    worldIndex >= 0 && worldIndex < world.length ? world[worldIndex].getBlockState(blockX, blockY, blockZ) : Blocks.AIR.defaultBlockState(),
                    client[index].getBlockState(blockX, blockY, blockZ)
                );
                assertSame(
                    world[Math.clamp(worldIndex, 0, world.length - 1)].getNoiseBiome(blockX >> 2, blockY >> 2, blockZ >> 2),
                    client[index].getNoiseBiome(blockX >> 2, blockY >> 2, blockZ >> 2)
                );
            }
        }
    }

    @Test
    void summitIsWhereThePlayerIs() {
        final PalettedContainerFactory containers = containers();
        final LevelChunkSection[] world = emptySections(containers);
        for (final int y : new int[] {8847, 8848, 8849, 10001}) {
            world[y + 64 >> 4].setBlockState(3, y & 15, 5, Blocks.DIAMOND_BLOCK.defaultBlockState());
        }
        final HeightWindow window = EVEREST.windowAt(8850);
        final LevelChunkSection[] client = readLikeAClient(containers, WindowSlicer.sections(write(world), window));
        for (final int y : new int[] {8847, 8848, 8849}) {
            final int clientY = window.toClientBlock(y);
            assertSame(Blocks.DIAMOND_BLOCK, client[clientY + 2032 >> 4].getBlockState(3, clientY & 15, 5).getBlock());
        }
        final HeightWindow higher = EVEREST.windowAt(10001);
        final int clientY = higher.toClientBlock(10001);
        assertSame(Blocks.DIAMOND_BLOCK, readLikeAClient(containers, WindowSlicer.sections(write(world), higher))[clientY + 2032 >> 4].getBlockState(3, clientY & 15, 5).getBlock());
    }

    @ParameterizedTest
    @ValueSource(ints = {64, 5000, 8848})
    void worstChunkStillFitsIntoAPacket(final int y) {
        final PalettedContainerFactory containers = containers();
        final LevelChunkSection[] world = emptySections(containers);
        final Random random = new Random(0);
        final List<? extends Holder<Biome>> biomes = RegistryHelper.registryAccess().lookupOrThrow(Registries.BIOME).listElements().toList();
        for (final LevelChunkSection section : world) {
            for (int block = 0; block < 4096; block++) {
                section.setBlockState(block & 15, block >> 8, block >> 4 & 15, Block.BLOCK_STATE_REGISTRY.byId(1 + random.nextInt(20000)));
            }
            for (int quart = 0; quart < 64; quart++) {
                section.setNoiseBiome(quart & 3, quart >> 2 & 3, quart >> 4, biomes.get(random.nextInt(biomes.size())));
            }
        }
        final HeightWindow window = EVEREST.windowAt(y);
        final byte[] sliced = WindowSlicer.sections(write(world), window);
        assertTrue(sliced.length <= WindowSlicer.MAX_CHUNK_BYTES, sliced.length + " bytes");
        // Together with the light of all sections, even if nothing can be compressed
        assertTrue(sliced.length + 2 * 256 * 2048 < 1 << 21);

        final LevelChunkSection[] client = readLikeAClient(containers, sliced);
        final int player = window.toClientBlock(y) + 2032 >> 4;
        for (int index = Math.max(player - 20, -window.firstSectionIndex()); index <= player + 20; index++) {
            assertSame(world[window.firstSectionIndex() + index].getBlockState(1, 2, 3), client[index].getBlockState(1, 2, 3), "sections around the player are complete");
        }
    }

    @Test
    void biomePacketsAreCutTheSameWay() {
        final PalettedContainerFactory containers = containers();
        final Registry<Biome> biomes = RegistryHelper.registryAccess().lookupOrThrow(Registries.BIOME);
        final LevelChunkSection[] world = emptySections(containers);
        world[8848 + 64 >> 4].setNoiseBiome(1, 2, 3, biomes.getOrThrow(Biomes.FROZEN_PEAKS));
        final byte[] bytes = new byte[Arrays.stream(world).mapToInt(section -> section.getBiomes().getSerializedSize()).sum()];
        final FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
        buffer.writerIndex(0);
        for (int index = 0; index < world.length; index++) {
            world[index].getBiomes().write(buffer, null, index);
        }

        final HeightWindow window = EVEREST.windowAt(8848);
        final FriendlyByteBuf sliced = new FriendlyByteBuf(Unpooled.wrappedBuffer(WindowSlicer.biomes(bytes, window)));
        for (int index = 0; index < EVEREST.view().sections(); index++) {
            final LevelChunkSection section = new LevelChunkSection(containers.createForBlockStates(), containers.createForBiomes());
            section.readBiomes(sliced);
            assertEquals(window.firstSectionIndex() + index == 8848 + 64 >> 4, section.getNoiseBiome(1, 2, 3).is(Biomes.FROZEN_PEAKS));
        }
        assertEquals(0, sliced.readableBytes());
    }

    @ParameterizedTest
    @ValueSource(ints = {-64, 1792, 5000, 8848, 10239})
    void heightmapsMatchTheWindow(final int y) {
        final HeightWindow window = EVEREST.windowAt(y);
        // ceil(log2(10304 + 1)) and ceil(log2(4064 + 1))
        final SimpleBitStorage world = new SimpleBitStorage(14, 256);
        final Random random = new Random(y);
        for (int column = 0; column < 256; column++) {
            world.set(column, random.nextInt(8) == 0 ? 0 : random.nextInt(10304 + 1));
        }
        final SimpleBitStorage client = new SimpleBitStorage(12, 256, WindowSlicer.heightmap(world.getRaw(), window));
        for (int column = 0; column < 256; column++) {
            final int firstFree = world.get(column) - 64;
            final int expected = world.get(column) == 0 ? 0 : Math.clamp(firstFree - window.offset() + 2032, 0, 4064);
            assertEquals(expected, client.get(column));
        }
    }

    private static byte[] layer(final int value) {
        final byte[] bytes = new byte[2048];
        Arrays.fill(bytes, (byte) value);
        return bytes;
    }

    private static BitSet bits(final int... indices) {
        final BitSet bits = new BitSet();
        Arrays.stream(indices).forEach(bits::set);
        return bits;
    }

    @Test
    void lightMovesWithItsSections() {
        final HeightWindow window = EVEREST.windowAt(8848);
        final int first = window.firstSectionIndex();
        final WindowSlicer.Light light = new WindowSlicer.Light(bits(0, first - 1, first, first + 100, first + 255, first + 256), bits(5, first + 7), List.of(layer(1), layer(2), layer(3), layer(4), layer(5), layer(6)));
        final WindowSlicer.Light client = WindowSlicer.light(light, window, true);
        assertEquals(bits(0, 100, 255), client.data());
        assertEquals(bits(7), client.empty());
        assertEquals(3, client.layers().size());
        assertArrayEquals(layer(3), client.layers().get(0));
        assertArrayEquals(layer(4), client.layers().get(1));
        assertArrayEquals(layer(5), client.layers().get(2));
    }

    @Test
    void roofAboveTheWindowKeepsItDark() {
        final HeightWindow window = EVEREST.windowAt(4000);
        final int top = window.firstSectionIndex() + EVEREST.view().sections() + 1;

        // Without help the client would assume daylight, because it does not know of the dark section above
        final WindowSlicer.Light dark = WindowSlicer.light(new WindowSlicer.Light(bits(), bits(top + 30), List.of()), window, true);
        assertEquals(bits(255), dark.empty());

        final byte[] gradient = layer(0x77);
        Arrays.fill(gradient, 0, 128, (byte) 0x33);
        final WindowSlicer.Light dim = WindowSlicer.light(new WindowSlicer.Light(bits(top + 30), bits(top + 31), List.of(gradient)), window, true);
        assertEquals(bits(255), dim.data());
        assertArrayEquals(layer(0x33), dim.layers().getFirst());

        // Open sky above: nothing to add
        final WindowSlicer.Light open = WindowSlicer.light(new WindowSlicer.Light(bits(3), bits(), List.of(layer(9))), window, true);
        assertTrue(open.data().isEmpty() && open.empty().isEmpty());
        // An update of some sections says nothing about the others
        final WindowSlicer.Light update = WindowSlicer.light(new WindowSlicer.Light(bits(), bits(top + 30), List.of()), window, false);
        assertTrue(update.empty().isEmpty());
    }
}
