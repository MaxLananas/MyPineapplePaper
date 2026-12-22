package io.github.maxlananas.pineapple.height;

/**
 * Decides which part of a tall world each player sees.
 *
 * <p>All positions on the server are true altitudes. A client only knows its own {@link #view() view}, which is shifted
 * by an offset: {@code client Y = true Y - offset}. The offset is always a multiple of 16, so sections stay aligned.</p>
 */
public final class TallWorld {

    /**
     * Smallest view that still leaves room between two moves of the window.
     */
    public static final int MIN_VIEW_HEIGHT = 1536;
    /**
     * Tallest dimension a vanilla client accepts.
     */
    public static final int MAX_VIEW_HEIGHT = HeightRange.CLIENT_HIGHEST_Y - HeightRange.CLIENT_LOWEST_Y + 1;

    // Moving starts this many blocks before the player reaches the end of the view
    private static final int EDGE_MARGIN = 240;
    // Clients draw a dark void below their horizon (Y 63), so a raised window keeps its player well above it
    private static final int HORIZON_MARGIN = 256;

    private final HeightRange range;
    private final HeightRange view;
    private final int lowestOffset;
    private final int highestOffset;
    private final int near;
    private final int far;
    private final int target;

    /**
     * Creates the windows of a world.
     *
     * @param range      the true range of the world
     * @param viewHeight the height of the part a client sees
     * @throws IllegalArgumentException if clients cannot handle this height
     */
    public TallWorld(final HeightRange range, final int viewHeight) {
        if (viewHeight < MIN_VIEW_HEIGHT || viewHeight > MAX_VIEW_HEIGHT || (viewHeight & 31) != 0) {
            throw new IllegalArgumentException(
                "client-view-height must be a multiple of 32 from " + MIN_VIEW_HEIGHT + " to " + MAX_VIEW_HEIGHT + ", but is " + viewHeight
            );
        }
        this.range = range;
        this.view = new HeightRange(-(viewHeight >> 1), (viewHeight >> 1) - 1);
        this.lowestOffset = Math.min(0, range.minY() - this.view.minY());
        this.highestOffset = Math.max(0, range.maxY() - this.view.maxY());
        this.near = HORIZON_MARGIN;
        this.far = this.view.maxY() - EDGE_MARGIN;
        this.target = (this.near + this.far) >> 1;
    }

    /**
     * The true range of the world.
     *
     * @return the range
     */
    public HeightRange range() {
        return this.range;
    }

    /**
     * The range of the dimension clients are told about.
     *
     * @return the view
     */
    public HeightRange view() {
        return this.view;
    }

    /**
     * Picks the window of a player who just arrived.
     *
     * @param y the true altitude of the player
     * @return the window
     */
    public HeightWindow windowAt(final int y) {
        return new HeightWindow(this, this.clamp(Math.abs((long) y) <= this.far ? 0 : this.idealOffset(y)));
    }

    /**
     * Moves a window along with its player, but only once the player gets close to its end.
     *
     * @param current the window the player has now
     * @param y       the true altitude of the player
     * @return the same window, or the one to move to
     */
    public HeightWindow follow(final HeightWindow current, final int y) {
        final int offset = current.offset();
        final long clientY = (long) y - offset;
        final boolean comfortable;
        if (offset == 0) {
            comfortable = Math.abs(clientY) <= this.far;
        } else if (offset > 0) {
            comfortable = clientY >= this.near && clientY <= this.far;
        } else {
            comfortable = clientY <= -this.near && clientY >= -this.far;
        }
        if (comfortable) {
            return current;
        }
        final int next = this.clamp(this.idealOffset(y));
        return next == offset ? current : new HeightWindow(this, next);
    }

    /**
     * Where players usually are inside a window.
     *
     * @param offset the offset of the window
     * @return the client's Y
     */
    int usualHeight(final int offset) {
        return offset == 0 ? this.target >> 1 : offset > 0 ? this.target : -this.target;
    }

    private int idealOffset(final int y) {
        // Low altitudes keep the unshifted window, so the client shows the true Y there
        final int unshifted = this.far - HORIZON_MARGIN;
        if (y > unshifted) {
            return (y - this.target) & ~15;
        }
        if (y < -unshifted) {
            return -((-y - this.target) & ~15);
        }
        return 0;
    }

    private int clamp(final int offset) {
        return Math.clamp(offset, this.lowestOffset, this.highestOffset);
    }
}
