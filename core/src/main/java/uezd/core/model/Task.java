package uezd.core.model;

/** Current activity of an agent. Reused object, no allocation per decision. */
public final class Task {
    public static final int MOVING = 0;
    public static final int DOING = 1;
    public static final int WAITING = 2;     // standing in a shop queue
    public static final int IN_SERVICE = 3;  // being served by a cashier

    public TaskType type = TaskType.NONE;
    public int phase = MOVING;
    public int orgId = -1;       // target org for BUY / WORK / FIND_JOB
    public int timer = 0;        // ticks left for timed phases
    public double tx;
    public double ty;
    public int qty = 0;          // desired purchase quantity
    public double price = 0;     // price seen at decision time (for diagnostics)
    public int patience = 0;     // remaining queue patience ticks
    public int cashierId = -1;   // BUY: who is serving me right now

    public void reset() {
        type = TaskType.NONE;
        phase = MOVING;
        orgId = -1;
        timer = 0;
        qty = 0;
        price = 0;
        patience = 0;
        cashierId = -1;
    }

    public boolean isActive() {
        return type != TaskType.NONE;
    }
}
