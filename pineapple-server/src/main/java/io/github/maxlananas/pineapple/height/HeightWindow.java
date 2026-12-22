package io.github.maxlananas.pineapple.height;

/**
 * The part of a tall world one player sees right now.
 *
 * @param world  the world
 * @param offset the true altitude of the client's Y 0, a multiple of 16
 */
public record HeightWindow(TallWorld world, int offset) {

    // Block positions have 12 bits for Y on the wire
    private static final int LOWEST_WIRE_Y = -2048;
    private static final int HIGHEST_WIRE_Y = 2047;

    public HeightWindow {
        if ((offset & 15) != 0) {
            throw new IllegalArgumentException("The window offset must be a multiple of 16, but is " + offset);
        }
    }

    /**
     * Converts a true altitude to the client's Y.
     *
     * @param y the true altitude
     * @return the client's Y
     */
    public double toClient(final double y) {
        return y - this.offset;
    }

    /**
     * Converts the client's Y to a true altitude.
     *
     * @param y the client's Y
     * @return the true altitude
     */
    public double toWorld(final double y) {
        return y + this.offset;
    }

    /**
     * Converts the true altitude of a block to the client's Y, kept within what a block position can carry.
     *
     * <p>Positions outside the window only matter for things like compass targets. Block changes out there are not sent
     * at all, see {@link #showsBlock(int)}.</p>
     *
     * @param y the true altitude of the block
     * @return the client's Y
     */
    public int toClientBlock(final int y) {
        return Math.clamp((long) y - this.offset, LOWEST_WIRE_Y, HIGHEST_WIRE_Y);
    }

    /**
     * Converts the client's Y of a block to its true altitude.
     *
     * @param y the client's Y
     * @return the true altitude
     */
    public int toWorldBlock(final int y) {
        return y + this.offset;
    }

    /**
     * Number of sections between the true and the client's section coordinates.
     *
     * @return the offset in sections
     */
    public int sectionOffset() {
        return this.offset >> 4;
    }

    /**
     * Whether the client has a place for this block.
     *
     * @param y the true altitude of the block
     * @return {@code true} if the block is inside the window
     */
    public boolean showsBlock(final int y) {
        final int clientY = y - this.offset;
        return clientY >= this.world.view().minY() && clientY <= this.world.view().maxY();
    }

    /**
     * Index, in the sections of the world, of the lowest section the client sees. It is negative when the window starts
     * below the world.
     *
     * @return the index
     */
    public int firstSectionIndex() {
        return this.world.view().minSection() + this.sectionOffset() - this.world.range().minSection();
    }
}
