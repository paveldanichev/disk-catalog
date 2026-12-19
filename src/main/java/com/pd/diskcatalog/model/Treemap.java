package com.pd.diskcatalog.model;

/**
 * The squarified treemap layout (Bruls, Huizing and van Wijk): splits a rectangle into one
 * rectangle per size, each with an area proportional to its size, keeping them as close to squares
 * as it can. Rows of rectangles are laid along the shorter side of what is left, and a row grows
 * while that makes its worst aspect ratio better.
 */
public final class Treemap {

    private Treemap() {
    }

    /** A rectangle of the layout. */
    public record Rect(double x, double y, double w, double h) {

        public double area() {
            return w * h;
        }

        /** The longer side over the shorter one; infinite for an empty rectangle. */
        public double aspectRatio() {
            double min = Math.min(w, h);
            return min <= 0 ? Double.POSITIVE_INFINITY : Math.max(w, h) / min;
        }
    }

    /**
     * Lays out the first count sizes in the rectangle (x, y, w, h). The sizes should be sorted
     * largest first for the best shapes, and must not be negative. Returns one rectangle per size,
     * in the same order; together they fill the rectangle. Sizes of 0 get empty rectangles.
     */
    public static Rect[] squarify(long[] sizes, int count, double x, double y, double w, double h) {
        Rect[] out = new Rect[count];
        double total = 0;
        for (int i = 0; i < count; i++) total += sizes[i];
        if (count == 0) return out;
        if (total <= 0 || w <= 0 || h <= 0) {
            for (int i = 0; i < count; i++) out[i] = new Rect(x, y, 0, 0);
            return out;
        }
        double scale = w * h / total;
        double rx = x;
        double ry = y;
        double rw = w;
        double rh = h;
        int i = 0;
        while (i < count) {
            double side = Math.min(rw, rh);
            int j = i;
            double rowArea = 0;
            double worst = Double.POSITIVE_INFINITY;
            double max = 0;
            double min = Double.POSITIVE_INFINITY;
            while (j < count) {
                double a = sizes[j] * scale;
                double newArea = rowArea + a;
                double newMax = Math.max(max, a);
                double newMin = Math.min(min, a);
                double newWorst = worst(newArea, newMax, newMin, side);
                if (j > i && newWorst > worst) break;
                rowArea = newArea;
                max = newMax;
                min = newMin;
                worst = newWorst;
                j++;
            }
            boolean last = j == count;
            if (rw >= rh) {
                // A column at the left of what is left.
                double colW = last ? rw : rh <= 0 ? 0 : Math.min(rw, rowArea / rh);
                double yy = ry;
                for (int k = i; k < j; k++) {
                    double hk = k == j - 1 ? ry + rh - yy : (rowArea <= 0 ? 0 : rh * (sizes[k] * scale) / rowArea);
                    out[k] = new Rect(rx, yy, colW, Math.max(0, hk));
                    yy += hk;
                }
                rx += colW;
                rw -= colW;
            } else {
                // A row at the top of what is left.
                double rowH = last ? rh : rw <= 0 ? 0 : Math.min(rh, rowArea / rw);
                double xx = rx;
                for (int k = i; k < j; k++) {
                    double wk = k == j - 1 ? rx + rw - xx : (rowArea <= 0 ? 0 : rw * (sizes[k] * scale) / rowArea);
                    out[k] = new Rect(xx, ry, Math.max(0, wk), rowH);
                    xx += wk;
                }
                ry += rowH;
                rh -= rowH;
            }
            i = j;
        }
        return out;
    }

    /** The worst aspect ratio of a row of the given total area, largest and smallest area, along side. */
    private static double worst(double rowArea, double max, double min, double side) {
        if (rowArea <= 0 || min <= 0 || side <= 0) return Double.POSITIVE_INFINITY;
        double s2 = side * side;
        double r2 = rowArea * rowArea;
        return Math.max(s2 * max / r2, r2 / (s2 * min));
    }
}
