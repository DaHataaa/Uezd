package uezd.core.model;

import java.util.ArrayDeque;
import java.util.ArrayList;

/**
 * Economic organization occupying a building.
 * In pass 1 all organizations are municipal (ownerHouseholdId = -1, the state).
 */
public final class Org {
    public enum Type { FARM, SHOP, SCHOOL, ADMIN, HEALER, BUILDER }

    public static final int STATE_OWNER = -1;

    public final int id;
    public final Type type;
    public final int buildingId;
    public int ownerHouseholdId = STATE_OWNER;

    public double cash;
    /** FARM: food produced and waiting for wholesale. SHOP: food on the shelves. */
    public double stock;
    /** SHOP only: retail price per food unit. */
    public double price;

    /** Service hours (customers are served only within [openTick, closeTick)). */
    public int openTick;
    public int closeTick;

    public final ArrayList<Slot> slots = new ArrayList<>();
    /** Number of vacant slots, maintained incrementally (hot path: hiring decisions never scan all slots). */
    public int vacantSlots = 0;
    /** SHOP only: customers waiting for a cashier. */
    public final ArrayDeque<Integer> queue = new ArrayDeque<>();

    // per-tick diagnostics
    public boolean cashierPresent = false;
    /** Sum of the queue length over all ticks of the day (for the daily average queue history of a shop). */
    public double queueAccum = 0;
    // daily history for the cards' charts
    public final FloatSeries histStock = new FloatSeries();
    public final FloatSeries histFilled = new FloatSeries();
    public final FloatSeries histQueue = new FloatSeries();

    public Org(int id, Type type, int buildingId) {
        this.id = id;
        this.type = type;
        this.buildingId = buildingId;
    }

    public boolean isOpen(int tod) {
        return tod >= openTick && tod < closeTick;
    }

    /** Index of the first vacancy, or -1. */
    public int vacantSlot() {
        for (int i = 0; i < slots.size(); i++) {
            if (slots.get(i).workerId < 0) return i;
        }
        return -1;
    }

    public int filledSlots() {
        int n = 0;
        for (Slot s : slots) if (s.workerId >= 0) n++;
        return n;
    }

    public static final class Slot {
        public final int orgId;
        public final String role;
        public final double baseWagePerHour;
        /** Current offered wage: shops raise it while the cashier seat stays vacant. */
        public double wagePerHour;
        /** Shift of this particular workplace (two cashier shifts cover the whole trading day). */
        public final int shiftStartTick;
        public final int shiftEndTick;
        public int workerId = -1;

        public Slot(int orgId, String role, double wagePerHour, int shiftStartTick, int shiftEndTick) {
            this.orgId = orgId;
            this.role = role;
            this.baseWagePerHour = wagePerHour;
            this.wagePerHour = wagePerHour;
            this.shiftStartTick = shiftStartTick;
            this.shiftEndTick = shiftEndTick;
        }
    }
}
