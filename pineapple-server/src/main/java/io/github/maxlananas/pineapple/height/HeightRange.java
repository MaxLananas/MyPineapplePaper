package io.github.maxlananas.pineapple.height;

/**
 * A vertical range of blocks, both ends included, aligned on chunk sections.
 *
 * @param minY the lowest block, a multiple of 16
 * @param maxY the highest block, one below a multiple of 16
 */
public record HeightRange(int minY, int maxY) {

    /**
     * Lowest block a world may use on this server.
     */
    public static final int LOWEST_Y = -16384;
    /**
     * Highest block a world may use on this server.
     */
    public static final int HIGHEST_Y = 16383;

    /**
     * Lowest block a vanilla client accepts in a dimension.
     */
    public static final int CLIENT_LOWEST_Y = -2032;
    /**
     * Highest block a vanilla client accepts in a dimension.
     *
     * <p>Block positions carry 12 bits for Y on the wire, which is where this limit comes from.</p>
     */
    public static final int CLIENT_HIGHEST_Y = 2031;

    public HeightRange {
        if (minY > maxY) {
            throw new IllegalArgumentException("min-y (" + minY + ") must be below max-y (" + maxY + ")");
        }
        if (minY < LOWEST_Y || maxY > HIGHEST_Y) {
            throw new IllegalArgumentException("Y " + minY + " to " + maxY + " is outside the supported range, " + LOWEST_Y + " to " + HIGHEST_Y);
        }
        if ((minY & 15) != 0) {
            throw new IllegalArgumentException("min-y must be a multiple of 16, but is " + minY + " (try " + (minY & ~15) + ")");
        }
        if ((maxY & 15) != 15) {
            throw new IllegalArgumentException("max-y must be one below a multiple of 16, but is " + maxY + " (try " + (maxY | 15) + ")");
        }
    }

    /**
     * Creates the range of a dimension type.
     *
     * @param minY   the lowest block
     * @param height the number of blocks
     * @return the range
     */
    public static HeightRange ofDimension(final int minY, final int height) {
        return new HeightRange(minY, minY + height - 1);
    }

    /**
     * Whether a vanilla client can be told about this range as it is.
     *
     * @param minY   the lowest block
     * @param height the number of blocks
     * @return {@code true} if no window is needed
     */
    public static boolean fitsClient(final int minY, final int height) {
        return minY >= CLIENT_LOWEST_Y && minY + height - 1 <= CLIENT_HIGHEST_Y;
    }

    /**
     * Number of blocks in this range.
     *
     * @return the height
     */
    public int height() {
        return this.maxY - this.minY + 1;
    }

    /**
     * Number of chunk sections in this range.
     *
     * @return the section count
     */
    public int sections() {
        return this.height() >> 4;
    }

    /**
     * Section coordinate of the lowest section.
     *
     * @return the lowest section
     */
    public int minSection() {
        return this.minY >> 4;
    }

    /**
     * Whether all blocks of another range are part of this one.
     *
     * @param other the other range
     * @return {@code true} if nothing of the other range sticks out
     */
    public boolean contains(final HeightRange other) {
        return this.minY <= other.minY && this.maxY >= other.maxY;
    }
}
