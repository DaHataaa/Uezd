package uezd.core.model;

import java.util.ArrayList;

/** Shared wallet, shared food stock, shared home. */
public final class Household {
    public final int id;
    public final ArrayList<Integer> members = new ArrayList<>();
    public int homeBuilding = -1;
    public double money;
    public double food;
    /** Unpaid housing tax accumulated towards eviction. */
    public double taxArrears;
    /** Day when the family last received a friendly gift (so friends do not give every day). */
    public int lastGiftDay = -1000;
    // daily history for the cards' charts
    public final FloatSeries histMembers = new FloatSeries();
    public final FloatSeries histMoney = new FloatSeries();
    public final FloatSeries histFood = new FloatSeries();
    public final FloatSeries histArrears = new FloatSeries();

    public Household(int id) {
        this.id = id;
    }
}
