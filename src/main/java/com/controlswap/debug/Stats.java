package com.controlswap.debug;

/**
 * <b>Debug build only.</b> A one-pass mean/σ/max accumulator for the jitter tracer's summary lines.
 *
 * <p>Deliberately tiny: the tracer runs inside the tick loop on both sides, so a summary window
 * keeps four doubles per series rather than a list of samples.</p>
 */
public final class Stats {
    private int n;
    private double sum;
    private double sumSq;
    private double min = Double.MAX_VALUE;
    private double max = -Double.MAX_VALUE;

    public void add(double v) {
        n++;
        sum += v;
        sumSq += v * v;
        if (v < min) min = v;
        if (v > max) max = v;
    }

    public void reset() {
        n = 0;
        sum = 0;
        sumSq = 0;
        min = Double.MAX_VALUE;
        max = -Double.MAX_VALUE;
    }

    public int count() {
        return n;
    }

    public double mean() {
        return n == 0 ? 0 : sum / n;
    }

    public double sd() {
        if (n < 2) return 0;
        double m = mean();
        double var = Math.max(0, sumSq / n - m * m);
        return Math.sqrt(var);
    }

    public double min() {
        return n == 0 ? 0 : min;
    }

    public double max() {
        return n == 0 ? 0 : max;
    }

    /** {@code mean±sd max=…}, to {@code decimals} places. */
    public String fmt(int decimals) {
        String f = "%." + decimals + "f";
        return String.format(f + "±" + f + " max " + f, mean(), sd(), max());
    }
}
