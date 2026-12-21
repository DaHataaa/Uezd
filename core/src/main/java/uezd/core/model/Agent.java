package uezd.core.model;

import uezd.core.Rng;

import java.util.HashMap;

/**
 * A resident. 16 core numbers:
 * 3 needs (satiety, energy, health), 5 traits, 3 skills, 3 belief axes,
 * 1 blame target, 1 money (held by the household).
 * Everything else (mood, critical thinking, authority) is derived.
 */
public final class Agent {
    public static final int MEMORY_SIZE = 8;

    public final int id;
    public final Rng rng;
    public String name;
    public boolean male;
    public boolean alive = true;
    /** Husband or wife (set when a couple starts its own household); -1 while single. */
    public int spouseId = -1;
    /** Day of the wedding that made the couple (currentDay() of formCouple; -1 = not married). Newlyweds show a heart. */
    public int weddingDay = -1;
    /** Parent living in the same household when the agent was born / placed as a child (-1 for founders). */
    public int parentId = -1;
    /** The other parent when both are known (the model parent in {@link #parentId} stays the first one). */
    public int secondParentId = -1;

    // --- needs, 0..100
    public double satiety = 80;
    public double energy = 80;
    public double health = 100;

    // --- traits, 0..1
    public double intellect;
    public double will;
    public double sociability;
    public double anxiety;
    public double suggestibility;

    // --- skills, 0..100
    public double craft;
    public double knowledge;
    public double influence;

    // --- beliefs, -1..1
    public double eqAxis;     // -1 market ... +1 equality
    public double orderAxis;  // -1 freedom ... +1 order
    public double tradAxis;   // -1 progress ... +1 tradition
    /** Core convictions (formed by the age of 16): adults drift from them in talks but are pulled back to them. */
    public double coreEq;
    public double coreOrder;
    public double coreTrad;
    /** Convictions a child was born with (inherited from the parents with noise); upbringing only partly bends them. */
    public double inhEq;
    public double inhOrder;
    public double inhTrad;
    /** The society (camp of convictions) the agent belongs to as an adult. */
    public Faction faction = Faction.NONE;

    // --- political attitude, 0..100
    public double trust;
    public double grievance;
    public Blame blame = Blame.GOVERNMENT;
    /** Price the agent got used to when buying food (inflation makes him aggrieved). */
    public double expectedPrice;
    // daily history for the resident card's charts
    public final FloatSeries histSatiety = new FloatSeries();
    public final FloatSeries histHealth = new FloatSeries();
    public final FloatSeries histMood = new FloatSeries();
    public final FloatSeries histTrust = new FloatSeries();
    public final FloatSeries histGrievance = new FloatSeries();

    // --- life
    public double age;
    public int householdId = -1;
    /** Registered citizen: adults register at the town hall; only citizens (and minors 16-17) can seek work. */
    public boolean citizen = false;

    // --- job
    public int jobOrg = -1;
    public int jobSlot = -1;

    /**
     * Derived daily rhythm (-1 = early bird, +1 = night owl), computed from character: wilful and anxious people
     * tend to be larks, sociable and easy-going ones are night owls. Not a separate core number — it moves with
     * traits, so a child inherits the family rhythm through the inherited traits.
     */
    public double rhythm() {
        double evening = 0.9 * (0.5 - will) + 0.75 * (sociability - 0.5) + 0.45 * (intellect - 0.5)
                - 0.4 * (anxiety - 0.5);
        return Math.max(-1.0, Math.min(1.0, evening * 2.2));
    }

    // --- space
    public double x;
    public double y;
    /** Position at the beginning of the current tick (for smooth render interpolation). */
    public double prevX;
    public double prevY;
    /** Building the agent is currently inside / waiting at, or -1 while walking. */
    public int placeId = -1;

    // --- health: illness with immunity
    public boolean sick = false;
    public long sickUntilTick = 0;
    public long immuneUntilTick = 0;

    // --- activity
    public final Task task = new Task();
    public boolean inQueue = false;
    public boolean starvingFlag = false;

    // --- cashier state: whom this cashier is serving right now
    public int servingBuyerId = -1;

    // --- social graph: agentId -> opinion, roughly -100..100
    public final HashMap<Integer, Float> opinions = new HashMap<>();

    // --- short memory ring
    public final byte[] memKind = new byte[MEMORY_SIZE];
    public final long[] memTick = new long[MEMORY_SIZE];
    public final double[] memValue = new double[MEMORY_SIZE];
    public int memCount = 0;
    public int memHead = 0;

    public Agent(int id, long seed) {
        this.id = id;
        this.rng = new Rng(seed ^ (0x9E3779B97F4A7C15L * (id + 1L)));
    }

    public boolean employed() {
        return jobOrg >= 0;
    }

    public void remember(byte kind, double value, long tick) {
        memKind[memHead] = kind;
        memTick[memHead] = tick;
        memValue[memHead] = value;
        memHead = (memHead + 1) % MEMORY_SIZE;
        if (memCount < MEMORY_SIZE) memCount++;
    }

    /** Derived mood, 0..100. */
    public double mood() {
        double m = 0.4 * satiety + 0.2 * energy + 0.2 * health + 0.2 * (100.0 - grievance);
        if (m < 0) return 0;
        if (m > 100) return 100;
        return m;
    }

    /** Derived critical thinking, 0..100. */
    public double criticality() {
        double c = (0.35 + 0.65 * (knowledge / 100.0)) * (0.4 + 0.6 * intellect) * (1.0 - 0.6 * suggestibility);
        return Math.max(0, Math.min(100, c * 100.0));
    }

    /** Derived authority / weight in public opinion, 0..100. */
    public double authority() {
        double a = 0.25 * influence + 0.2 * (knowledge / 2.0) + 0.15 * (craft / 2.0) + (age > 30 ? 6 : 0);
        return Math.max(0, Math.min(100, a));
    }
}
