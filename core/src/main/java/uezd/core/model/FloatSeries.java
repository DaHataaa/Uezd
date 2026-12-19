package uezd.core.model;

import java.util.Arrays;

/** Growable list of daily values (one point per simulated day) used for per-object history charts. */
public final class FloatSeries {
    private float[] data = new float[64];
    private int size = 0;

    public void add(double v) {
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
