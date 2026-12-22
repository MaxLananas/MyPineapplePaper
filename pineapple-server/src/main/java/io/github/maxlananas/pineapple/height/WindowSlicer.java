package io.github.maxlananas.pineapple.height;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/**
 * Cuts the part of a chunk a client sees out of the network form of the whole chunk.
 */
public final class WindowSlicer {

    /**
     * Most bytes that are sent for the sections of one chunk.
     *
     * <p>A packet can have 2 MiB after compression. Random blocks hardly get smaller, and the light of a full window takes
     * up to 1 MiB, so this is what is left with some room for block entities. Ordinary chunks are far below.</p>
     */
    public static final int MAX_CHUNK_BYTES = 1_000_000;

    private static final int COLUMNS = 16 * 16;
    // Each section starts with its number of blocks and fluids, as shorts
    private static final int SECTION_COUNTERS_BYTES = 2 * Short.BYTES;
    // Containers with more bits per entry have no palette
    private static final int MAX_BLOCK_PALETTE_BITS = 8;
    private static final int MAX_BIOME_PALETTE_BITS = 3;
    // One layer of 16x16 light values, 4 bits each
    private static final int LIGHT_LAYER_BYTES = COLUMNS / 2;
    private static final int LIGHT_LAYERS = 16;

    private WindowSlicer() {
    }

    /**
     * Converts a heightmap of the whole chunk to the one a client expects for its window.
     *
     * @param heights the packed heights, counted from the bottom of the world
     * @param window  the window
     * @return the packed heights, counted from the bottom of the client's view
     */
    public static long[] heightmap(final long[] heights, final HeightWindow window) {
        final HeightRange range = window.world().range();
        final HeightRange view = window.world().view();
        final int sourceBits = bitsFor(range.height());
        final int targetBits = bitsFor(view.height());
        final int sourcePerLong = Long.SIZE / sourceBits;
        final int targetPerLong = Long.SIZE / targetBits;
        final long sourceMask = (1L << sourceBits) - 1L;
        final int shift = range.minY() - window.offset() - view.minY();

        final long[] result = new long[heightmapLongs(view.height())];
        for (int column = 0; column < COLUMNS; column++) {
            final int height = (int) (heights[column / sourcePerLong] >>> (column % sourcePerLong * sourceBits) & sourceMask);
            // 0 is a column without any block
            final long clientHeight = height == 0 ? 0 : Math.clamp((long) height + shift, 0, view.height());
            result[column / targetPerLong] |= clientHeight << (column % targetPerLong * targetBits);
        }
        return result;
    }

    static int heightmapLongs(final int height) {
        final int perLong = Long.SIZE / bitsFor(height);
        return (COLUMNS + perLong - 1) / perLong;
    }

    private static int bitsFor(final int height) {
        // Same as Mth.ceillog2(height + 1), which is what heightmaps use
        return Integer.SIZE - Integer.numberOfLeadingZeros(height);
    }

    /**
     * Joins the sections a client sees. Outside the world there is air, with the biomes of the closest section.
     *
     * @param sections the network form of all sections of the chunk
     * @param window   the window
     * @return the network form of the visible sections
     * @throws IllegalArgumentException if the bytes are not the sections of a chunk of this world
     */
    public static byte[] sections(final byte[] sections, final HeightWindow window) {
        final int worldSections = window.world().range().sections();
        final int[] ends = new int[worldSections];
        final int[] biomes = new int[worldSections];
        final int[] position = {0};
        for (int index = 0; index < worldSections; index++) {
            position[0] += SECTION_COUNTERS_BYTES;
            skipContainer(sections, position, 16 * 16 * 16, MAX_BLOCK_PALETTE_BITS);
            biomes[index] = position[0];
            skipContainer(sections, position, 4 * 4 * 4, MAX_BIOME_PALETTE_BITS);
            ends[index] = position[0];
        }
        if (position[0] != sections.length) {
            throw new IllegalArgumentException("Expected " + worldSections + " sections in " + sections.length + " bytes, but they end at " + position[0]);
        }
        final byte[] below = airWithBiomes(sections, biomes[0], ends[0]);
        final byte[] above = airWithBiomes(sections, biomes[worldSections - 1], ends[worldSections - 1]);

        final int count = window.world().view().sections();
        final int first = window.firstSectionIndex();
        long size = 0;
        for (int index = 0; index < count; index++) {
            final int section = first + index;
            size += section < 0 ? below.length : section >= worldSections ? above.length : ends[section] - start(ends, section);
        }

        // A client drops the connection above the limit. Losing the sections farthest away from the player is better.
        final int middle = window.world().usualHeight(window.offset()) - window.world().view().minY() >> 4;
        int from = 0;
        int to = count;
        while (size > MAX_CHUNK_BYTES) {
            final int dropped = first + (to - middle > middle - from ? --to : from++);
            if (dropped >= 0 && dropped < worldSections) {
                size += below.length - (ends[dropped] - start(ends, dropped));
            }
        }

        final byte[] result = new byte[(int) size];
        int written = 0;
        for (int index = 0; index < count; index++) {
            final int section = first + index;
            final byte[] source;
            int start = 0;
            int length;
            if (section < 0) {
                source = below;
                length = below.length;
            } else if (section >= worldSections) {
                source = above;
                length = above.length;
            } else if (index < from || index >= to) {
                source = below;
                length = below.length;
            } else {
                source = sections;
                start = start(ends, section);
                length = ends[section] - start;
            }
            System.arraycopy(source, start, result, written, length);
            written += length;
        }
        return result;
    }

    private static int start(final int[] ends, final int section) {
        return section == 0 ? 0 : ends[section - 1];
    }

    private static byte[] airWithBiomes(final byte[] sections, final int from, final int to) {
        // No blocks, no fluids, and a container that only has block state 0, which is air
        final int header = SECTION_COUNTERS_BYTES + 2;
        final byte[] result = new byte[header + to - from];
        System.arraycopy(sections, from, result, header, to - from);
        return result;
    }

    private static void skipContainer(final byte[] bytes, final int[] position, final int entries, final int maxPaletteBits) {
        final int bits = bytes[position[0]++];
        if (bits == 0) {
            // A single value for all entries
            readVarInt(bytes, position);
            return;
        }
        final int palette = bits <= maxPaletteBits ? readVarInt(bytes, position) : 0;
        for (int entry = 0; entry < palette; entry++) {
            readVarInt(bytes, position);
        }
        final int perLong = Long.SIZE / bits;
        position[0] += (entries + perLong - 1) / perLong * Long.BYTES;
    }

    /**
     * Light of the sections of one chunk, in the form used by light packets.
     *
     * @param data   the sections with an entry in {@code layers}
     * @param empty  the sections that are completely dark
     * @param layers the light values, from the lowest to the highest section in {@code data}
     */
    public record Light(BitSet data, BitSet empty, List<byte[]> layers) {
    }

    /**
     * Picks the light of the sections a client sees.
     *
     * <p>A client that has no sky light for a section looks for the next section above that has some, and assumes full
     * daylight if there is none. When the window ends below such a section, its light is put at the top of the window, or
     * the client would see daylight below a closed roof.</p>
     *
     * @param light    the light of the whole chunk
     * @param window   the window
     * @param wholeSky whether this is all the sky light of the chunk, and not block light or an update of some sections
     * @return the light of the visible sections
     */
    public static Light light(final Light light, final HeightWindow window, final boolean wholeSky) {
        // Light has one more section than blocks at both ends, so the indices of both sides are shifted the same way
        final int first = window.firstSectionIndex();
        final int top = window.world().view().sections() + 1;
        final BitSet data = new BitSet(top + 1);
        final BitSet empty = new BitSet(top + 1);
        final List<byte[]> layers = new ArrayList<>();

        int layer = 0;
        for (int section = light.data().nextSetBit(0); section >= 0; section = light.data().nextSetBit(section + 1)) {
            final int index = section - first;
            if (index >= 0 && index <= top) {
                data.set(index);
                layers.add(light.layers().get(layer));
            }
            layer++;
        }
        for (int section = light.empty().nextSetBit(0); section >= 0; section = light.empty().nextSetBit(section + 1)) {
            final int index = section - first;
            if (index >= 0 && index <= top) {
                empty.set(index);
            }
        }

        if (wholeSky && !data.get(top) && !empty.get(top)) {
            final int above = Math.max(0, first + top + 1);
            final int nextData = light.data().nextSetBit(above);
            final int nextEmpty = light.empty().nextSetBit(above);
            if (nextData >= 0 && (nextEmpty < 0 || nextData < nextEmpty)) {
                data.set(top);
                layers.add(repeatLowestLayer(light.layers().get(light.data().get(0, nextData).cardinality())));
            } else if (nextEmpty >= 0) {
                empty.set(top);
            }
        }
        return new Light(data, empty, layers);
    }

    private static byte[] repeatLowestLayer(final byte[] section) {
        final byte[] result = new byte[LIGHT_LAYER_BYTES * LIGHT_LAYERS];
        for (int layer = 0; layer < LIGHT_LAYERS; layer++) {
            System.arraycopy(section, 0, result, layer * LIGHT_LAYER_BYTES, LIGHT_LAYER_BYTES);
        }
        return result;
    }

    /**
     * Joins the biome containers of the sections a client sees. Outside the world the closest container is repeated.
     *
     * @param containers the network form of all biome containers of the chunk
     * @param window     the window
     * @return the network form of the visible containers
     * @throws IllegalArgumentException if the bytes are not the biomes of a chunk of this world
     */
    public static byte[] biomes(final byte[] containers, final HeightWindow window) {
        final int worldSections = window.world().range().sections();
        final int[] ends = new int[worldSections];
        final int[] position = {0};
        for (int index = 0; index < worldSections; index++) {
            skipContainer(containers, position, 4 * 4 * 4, MAX_BIOME_PALETTE_BITS);
            ends[index] = position[0];
        }
        if (position[0] != containers.length) {
            throw new IllegalArgumentException("Expected " + worldSections + " biome containers in " + containers.length + " bytes, but they end at " + position[0]);
        }
        final int first = window.firstSectionIndex();
        final int count = window.world().view().sections();
        int size = 0;
        for (int index = 0; index < count; index++) {
            final int section = Math.clamp(first + index, 0, worldSections - 1);
            size += ends[section] - start(ends, section);
        }
        final byte[] result = new byte[size];
        int written = 0;
        for (int index = 0; index < count; index++) {
            final int section = Math.clamp(first + index, 0, worldSections - 1);
            final int start = start(ends, section);
            System.arraycopy(containers, start, result, written, ends[section] - start);
            written += ends[section] - start;
        }
        return result;
    }

    private static int readVarInt(final byte[] bytes, final int[] position) {
        int value = 0;
        int shift = 0;
        byte current;
        do {
            current = bytes[position[0]++];
            value |= (current & 127) << shift;
            shift += 7;
        } while ((current & 128) != 0);
        return value;
    }
}
