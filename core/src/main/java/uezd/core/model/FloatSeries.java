package uezd.core.model;

import java.util.Arrays;

/**
 * Growable list of daily values (one point per simulated day) used for per-object history charts.
 * The length is bounded: once the series is full every second point is dropped, so even a century-long
 * life keeps a whole-lifespan chart without growing without limit.
 */
public final class FloatSeries {
    private static final int MAX_POINTS = 8192;
    private float[] data = new float[64];
    private int size = 0;

    public void add(double v) {
        if (size == MAX_POINTS) {
            for (int i = 0; i < size / 2; i++) data[i] = data[i * 2];
            size /= 2;
        }
        if (size == data.length) data = Arrays.copyOf(data, size * 2);
        data[size++] = (float) v;
    }

    public int size() {
        return size;
    }

    public float get(int i) {
        return data[i];
    }
}
