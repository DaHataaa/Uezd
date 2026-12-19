package uezd.core.sim;

/**
 * Discrete "speed of life" presets. Each preset is defined by how many <b>simulated seconds</b> pass per one real
 * second, so the ratio between labels and simulation speed is always honest:
 * 1 hour per second means a simulated hour (3600 s) in one real second, regardless of the tick length.
 */
public enum SimSpeed {
    PAUSE("пауза", "пауза", 0.0),
    SECOND("1 с", "1 секунда за секунду", 1.0),
    MINUTE("1 мин", "1 минута в секунду", 60.0),
    HOUR("1 ч", "1 час в секунду", 3_600.0),
    DAY("1 д", "1 день в секунду", 86_400.0),
    WEEK("1 нед", "1 неделя в секунду", 7 * 86_400.0),
    MONTH("1 мес", "1 месяц в секунду", 30 * 86_400.0),
    YEAR("1 год", "1 год в секунду", 360 * 86_400.0);

    public final String shortLabel;
    public final String longLabel;
    /** Simulated seconds per one real second. */
    public final double simSecondsPerRealSecond;

    SimSpeed(String shortLabel, String longLabel, double simSecondsPerRealSecond) {
        this.shortLabel = shortLabel;
        this.longLabel = longLabel;
        this.simSecondsPerRealSecond = simSecondsPerRealSecond;
    }

    /** Simulation ticks per real second: a tick lasts 86400 / ticksPerDay simulated seconds. */
    public double ticksPerSecond(int ticksPerDay) {
        return simSecondsPerRealSecond * ticksPerDay / 86_400.0;
    }

    /** Real seconds one simulation tick takes at this preset (Infinity for PAUSE). */
    public double realSecondsPerTick(int ticksPerDay) {
        double tps = ticksPerSecond(ticksPerDay);
        return tps == 0 ? Double.POSITIVE_INFINITY : 1.0 / tps;
    }

    public static SimSpeed byIndex(int index) {
        SimSpeed[] all = values();
        return all[Math.max(0, Math.min(all.length - 1, index))];
    }
}
