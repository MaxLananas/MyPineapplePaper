package io.github.maxlananas.pineapple.height;

import org.bukkit.support.environment.VanillaFeature;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@VanillaFeature
class TallWorldTest {

    private static final TallWorld EVEREST = new TallWorld(new HeightRange(-64, 10239), TallWorld.MAX_VIEW_HEIGHT);

    @Test
    void largestViewIsWhatVanillaClientsAccept() {
        assertEquals(new HeightRange(-2032, 2031), EVEREST.view());
        assertEquals(4064, EVEREST.view().height());
    }

    @ParameterizedTest
    @ValueSource(ints = {-64, 0, 319, 1791, 1792, 4000, 8847, 8848, 8849, 10001, 10239})
    void playersSeeTheirOwnAltitude(final int y) {
        final HeightWindow window = EVEREST.windowAt(y);
        assertTrue(window.showsBlock(y));
        assertEquals(y, window.toWorldBlock(window.toClientBlock(y)));
        assertEquals(y + 0.25, window.toWorld(window.toClient(y + 0.25)));
        assertSame(window, EVEREST.follow(window, y), "a new window does not move right away");
    }

    @ParameterizedTest
    @ValueSource(ints = {-64, 0, 64, 1000, 1791})
    void lowAltitudesAreNotShifted(final int y) {
        assertEquals(0, EVEREST.windowAt(y).offset());
    }

    @Test
    void windowNeverLosesAPlayerWhoClimbsAndDescends() {
        HeightWindow window = EVEREST.windowAt(64);
        int moves = 0;
        for (int y = 64; y <= 10239; y++) {
            final HeightWindow next = EVEREST.follow(window, y);
            moves += next == window ? 0 : 1;
            window = next;
            assertTrue(window.showsBlock(y), "Y " + y);
        }
        for (int y = 10239; y >= -64; y--) {
            final HeightWindow next = EVEREST.follow(window, y);
            moves += next == window ? 0 : 1;
            window = next;
            assertTrue(window.showsBlock(y), "Y " + y);
        }
        assertEquals(0, window.offset(), "back at the bottom everything is unshifted again");
        assertTrue(moves < 30, "moved " + moves + " times");
    }

    @Test
    void windowDoesNotFlicker() {
        for (int y = -64; y < 10239; y++) {
            HeightWindow window = EVEREST.windowAt(y);
            int moves = 0;
            for (int step = 0; step < 20; step++) {
                final HeightWindow next = EVEREST.follow(window, y + (step & 1) * 2);
                moves += next == window ? 0 : 1;
                window = next;
            }
            assertTrue(moves <= 1, "moved " + moves + " times around Y " + y);
        }
    }

    @Test
    void windowStaysInsideTheWorldWhereItCan() {
        assertEquals(10239, EVEREST.windowAt(10239).toWorldBlock(EVEREST.view().maxY()));
        // Above the build limit there is nothing else to show
        assertEquals(EVEREST.windowAt(10239), EVEREST.windowAt(12000));
    }

    @Test
    void deepWorldsWorkTheSameWay() {
        final TallWorld ocean = new TallWorld(new HeightRange(-11008, 319), TallWorld.MAX_VIEW_HEIGHT);
        HeightWindow window = ocean.windowAt(62);
        for (int y = 62; y >= -11008; y--) {
            window = ocean.follow(window, y);
            assertTrue(window.showsBlock(y), "Y " + y);
        }
        assertEquals(-11008, window.toWorldBlock(ocean.view().minY()));
    }

    @Test
    void extremeWorldsDoNotOverflow() {
        final TallWorld everything = new TallWorld(new HeightRange(HeightRange.LOWEST_Y, HeightRange.HIGHEST_Y), TallWorld.MIN_VIEW_HEIGHT);
        for (final int y : new int[] {Integer.MIN_VALUE, -20000000, HeightRange.LOWEST_Y, 0, HeightRange.HIGHEST_Y, 20000000, Integer.MAX_VALUE}) {
            final HeightWindow window = everything.windowAt(y);
            assertEquals(0, window.offset() & 15);
            assertSame(window, everything.follow(window, y));
        }
        assertTrue(everything.windowAt(HeightRange.LOWEST_Y).showsBlock(HeightRange.LOWEST_Y));
        assertTrue(everything.windowAt(HeightRange.HIGHEST_Y).showsBlock(HeightRange.HIGHEST_Y));
    }

    @Test
    void blocksOutsideTheWindowAreHidden() {
        final HeightWindow summit = EVEREST.windowAt(8848);
        assertTrue(!summit.showsBlock(64));
        // Without the window, Y 8848 would arrive at the client as 656
        assertEquals(656, 8848 & 4095);
        assertEquals(-2048, summit.toClientBlock(64));
        assertEquals(2047, EVEREST.windowAt(0).toClientBlock(8848));
    }

    @ParameterizedTest
    @CsvSource({
        "-64, 319, true",
        "-2032, 2031, true",
        "-2048, 2031, false",
        "-64, 2047, false",
        "-64, 10239, false"
    })
    void knowsWhatClientsCanDisplayWithoutHelp(final int minY, final int maxY, final boolean fits) {
        assertEquals(fits, HeightRange.fitsClient(minY, maxY - minY + 1));
    }

    @ParameterizedTest
    @CsvSource({
        "0, 100",
        "-60, 319",
        "320, 319",
        "-16400, 319",
        "0, 16399",
        "0, 20000015"
    })
    void rejectsRangesThatCannotWork(final int minY, final int maxY) {
        assertThrows(IllegalArgumentException.class, () -> new HeightRange(minY, maxY));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1520, 1540, 4080, 8192})
    void rejectsViewsThatCannotWork(final int viewHeight) {
        assertThrows(IllegalArgumentException.class, () -> new TallWorld(EVEREST.range(), viewHeight));
    }
}
