package com.pd.diskcatalog.model;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** Tests of the squarified layout of {@link Treemap}. */
class TreemapTest {

    private static final double EPS = 1e-6;

    private static Treemap.Rect[] layout(long[] sizes, double w, double h) {
        return Treemap.squarify(sizes, sizes.length, 10, 20, w, h);
    }

    private static void assertFills(long[] sizes, Treemap.Rect[] rects, double w, double h) {
        double total = Arrays.stream(sizes).sum();
        double area = 0;
        for (int i = 0; i < rects.length; i++) {
            Treemap.Rect r = rects[i];
            assertEquals(sizes[i] / total * w * h, r.area(), 1e-6 * w * h, "area of " + i);
            assertTrue(r.x() >= 10 - EPS && r.y() >= 20 - EPS, "inside " + r);
            assertTrue(r.x() + r.w() <= 10 + w + EPS && r.y() + r.h() <= 20 + h + EPS, "inside " + r);
            area += r.area();
        }
        assertEquals(w * h, area, 1e-6 * w * h);
        for (int i = 0; i < rects.length; i++) {
            for (int j = i + 1; j < rects.length; j++) {
                Treemap.Rect a = rects[i];
                Treemap.Rect b = rects[j];
                double ox = Math.min(a.x() + a.w(), b.x() + b.w()) - Math.max(a.x(), b.x());
                double oy = Math.min(a.y() + a.h(), b.y() + b.h()) - Math.max(a.y(), b.y());
                assertFalse(ox > EPS && oy > EPS, i + " and " + j + " overlap: " + a + " " + b);
            }
        }
    }

    @Test
    void oneSizeFillsTheRectangle() {
        Treemap.Rect[] r = layout(new long[]{42}, 300, 200);
        assertEquals(new Treemap.Rect(10, 20, 300, 200), r[0]);
    }

    @Test
    void fourEqualSizesInASquareAreFourSquares() {
        long[] sizes = {5, 5, 5, 5};
        Treemap.Rect[] r = layout(sizes, 100, 100);
        assertFills(sizes, r, 100, 100);
        for (Treemap.Rect rect : r) assertEquals(1.0, rect.aspectRatio(), EPS);
    }

    @Test
    void theClassicExampleKeepsItsShapesClose() {
        // The example of the paper: 6, 6, 4, 3, 2, 2, 1 in a 6 x 4 rectangle.
        long[] sizes = {6, 6, 4, 3, 2, 2, 1};
        Treemap.Rect[] r = layout(sizes, 6, 4);
        assertFills(sizes, r, 6, 4);
        // The first row is the two 6s side by side in a column of width 3.
        assertEquals(3, r[0].w(), EPS);
        assertEquals(3, r[1].w(), EPS);
        for (Treemap.Rect rect : r) assertTrue(rect.aspectRatio() < 3, "aspect of " + rect);
    }

    @Test
    void manyRandomSizesFillWithoutOverlap() {
        Random random = new Random(7);
        long[] sizes = new long[300];
        for (int i = 0; i < sizes.length; i++) sizes[i] = 1 + (long) (Math.pow(random.nextDouble(), 4) * 1_000_000_000L);
        Arrays.sort(sizes);
        for (int i = 0; i < sizes.length / 2; i++) {
            long t = sizes[i];
            sizes[i] = sizes[sizes.length - 1 - i];
            sizes[sizes.length - 1 - i] = t;
        }
        Treemap.Rect[] r = layout(sizes, 1200, 700);
        assertFills(sizes, r, 1200, 700);
        // Squarified: the large rectangles are not slivers.
        for (int i = 0; i < 20; i++) assertTrue(r[i].aspectRatio() < 4, "aspect of " + i + ": " + r[i]);
    }

    @Test
    void zeroSizesGetEmptyRectanglesAndOnlyTheCountIsUsed() {
        long[] sizes = {10, 0, 99};
        Treemap.Rect[] r = Treemap.squarify(sizes, 2, 0, 0, 50, 20);
        assertEquals(2, r.length);
        assertEquals(1000, r[0].area(), EPS);
        assertEquals(0, r[1].area(), EPS);
        Treemap.Rect[] none = Treemap.squarify(new long[]{0, 0}, 2, 0, 0, 50, 20);
        assertEquals(0, none[0].area());
        assertEquals(0, Treemap.squarify(new long[0], 0, 0, 0, 50, 20).length);
    }
}
