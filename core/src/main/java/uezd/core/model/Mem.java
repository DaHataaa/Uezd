package uezd.core.model;

/** Kinds of significant events an agent remembers (short ring buffer, used for diary later). */
public final class Mem {
    public static final byte BOUGHT = 1;
    public static final byte ATE = 2;
    public static final byte GAVE_UP_QUEUE = 3;
    public static final byte HUNGRY = 4;
    public static final byte GOT_JOB = 5;
    public static final byte EMPTY_SHELF = 6;
    public static final byte WAGE_ARREARS = 7;
    public static final byte EVICTED = 8;
    public static final byte REGISTERED = 9;
    public static final byte HEALED = 10;

    private Mem() {
    }
}
