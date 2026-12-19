package uezd.core;

/**
 * Deterministic SplitMix64 random generator.
 * Every agent owns its own stream so behaviour does not depend on iteration order.
 */
public final class Rng {
    private long state;
    private boolean hasGauss;
    private double gaussNext;

    public Rng(long seed) {
        this.state = seed * 0x9E3779B97F4A7C15L + 0x632BE59BD9B4E019L;
    }

    public long nextLong() {
        long z = (state += 0x9E3779B97F4A7C15L);
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** Uniform in [0,1). */
    public double nextDouble() {
        return (nextLong() >>> 11) * 0x1.0p-53;
    }

    public double range(double lo, double hi) {
        return lo + (hi - lo) * nextDouble();
    }

    /** Uniform integer in [0, bound). */
    public int nextInt(int bound) {
        if (bound <= 0) throw new IllegalArgumentException("bound must be positive");
        return (int) ((nextLong() >>> 33) % bound);
    }

    public int rangeInt(int loInclusive, int hiInclusive) {
        return loInclusive + nextInt(hiInclusive - loInclusive + 1);
    }

    public boolean chance(double p) {
        return nextDouble() < p;
    }

    public double gaussian() {
        if (hasGauss) {
            hasGauss = false;
            return gaussNext;
        }
        double u1, u2, s;
        do {
            u1 = 2.0 * nextDouble() - 1.0;
            u2 = 2.0 * nextDouble() - 1.0;
            s = u1 * u1 + u2 * u2;
        } while (s >= 1.0 || s == 0.0);
        double mul = Math.sqrt(-2.0 * Math.log(s) / s);
        gaussNext = u2 * mul;
        hasGauss = true;
        return u1 * mul;
    }

    public double gaussian(double mean, double sd) {
        return mean + sd * gaussian();
    }

    /** Standard Gumbel noise, used for soft-max style action sampling. */
    public double gumbel() {
        double u = nextDouble();
        if (u < 1e-12) u = 1e-12;
        if (u > 1.0 - 1e-12) u = 1.0 - 1e-12;
        return -Math.log(-Math.log(u));
    }
}
