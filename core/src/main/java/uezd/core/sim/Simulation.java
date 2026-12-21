package uezd.core.sim;

import uezd.core.Params;
import uezd.core.Rng;
import uezd.core.model.Agent;
import uezd.core.model.Blame;
import uezd.core.model.Building;
import uezd.core.model.Faction;
import uezd.core.model.Household;
import uezd.core.model.Mem;
import uezd.core.model.NameGen;
import uezd.core.model.Org;
import uezd.core.model.Task;
import uezd.core.model.TaskType;
import uezd.core.model.Weather;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;

/**
 * The whole living town. Pure Java, no graphics, fully deterministic for a given seed and params.
 *
 * Pass 1 ("life and bread"):
 *  - households with shared wallet, shared food stock and a home;
 *  - agents with needs (satiety, energy, health), traits, skills, beliefs, trust and grievance;
 *  - utility-based decisions every time a task ends (no schedule tables, no scripted events);
 *  - farms (municipal, emplоy workers) and shops (municipal, cashier + queue);
 *  - food production, wholesale restocking, adaptive retail price, wages;
 *  - conversations at workplaces, shops and homes (opinions, grievance and trust contagion);
 *  - simple demography: aging, birth, death, starvation.
 */
public final class Simulation {
    public enum DeathCause { STARVATION, FIGHT, RIOT, OTHER }

    public final Params p;
    public final long seed;
    public final Rng rng;
    /** Own random stream of the council's agenda: drawing goals never perturbs the town's main random sequence. */
    private final Rng goalRng;

    public final int mapSize;
    public final double[] fertility;
    /** Stream cells, indexed y * mapSize + x. */
    public final boolean[] water;
    /** Footpath wear per cell, indexed y * mapSize + x. Built by the agents' own feet. */
    public final float[] wear;
    /** Planned town streets (packed earth), indexed y * mapSize + x. */
    public final boolean[] street;
    /** Central square paving, indexed y * mapSize + x. */
    public final boolean[] plaza;
    /** Paved streets (improved roads), indexed y * mapSize + x. */
    public final boolean[] paved;
    /** Cells taken by buildings during planning (lots never overlap). */
    private boolean[][] occupied;
    /** Candidate building lots along the streets, ordered from the centre outward. */
    private int[][] planLots = new int[0][];
    /** Rightmost water cell of the stream in each row (-1 if none); the town is built on its eastern bank. */
    private final int[] riverRight;

    public final ArrayList<Agent> agents = new ArrayList<>();
    public final ArrayList<Household> households = new ArrayList<>();
    public final ArrayList<Building> buildings = new ArrayList<>();
    public final ArrayList<Org> orgs = new ArrayList<>();
    // org ids by kind; shops / schools / hospitals grow when the municipal development programme builds new ones
    public int[] shopIds = new int[0];
    public int[] farmIds = new int[0];
    public int[] schoolIds = new int[0];
    public int[] townHallIds = new int[0];
    public int[] hospitalIds = new int[0];

    public final ArrayList<DailySnapshot> daily = new ArrayList<>();

    public long tick = 0;
    public final int ticksPerDay;
    public final int ticksPerHour;
    public final int ticksPerYear;
    /** Working minutes a cashier gets in one tick (10 at the default 144 ticks a day). */
    private final double minutesPerTick;
    /** Share of an hour that one tick lasts (1/6 at the default 144 ticks a day). */
    private final double hoursPerTick;

    // --- counters (cumulative over the run)
    public long births = 0;
    public long deaths = 0;
    public long starvationDeaths = 0;
    public long purchases = 0;
    public double purchasedUnits = 0;
    public long meals = 0;
    public long giveups = 0;
    public long stockouts = 0;
    public long cashierAbsentTicks = 0;
    public long conversations = 0;
    public long ties = 0;
    public long hires = 0;
    public double producedFood = 0;
    public double consumedFood = 0;
    public double unpaidWages = 0;
    /** Town treasury: collects taxes and settles the municipal sector; pays child allowance. */
    public double treasury;
    /** Income tax actually charged today (the player sets it from the Uprava deck; fiscal.autoTax adjusts it too). */
    public double effectiveTaxRate;
    /** Automatic tax adjustment is on (the town balances its budget by itself); the player may toggle it. */
    public boolean autoTaxEnabled;
    /** Austerity: allowances and public wages are cut while the treasury is deep in debt. */
    public boolean sekvestr = false;
    public long sekvestrDays = 0;
    // --- life: friendship, weddings, festivals, newcomers, the player's bread dole
    /** Friendly gifts given by neighbours to a family in need. */
    public long friendGifts = 0;
    public double friendGiftMoney = 0;
    /** Share of friendships (ties) that connect members of different societies (0..1). */
    public double crossTieShare = 0;
    public long weddings = 0;
    public double weddingGifts = 0;
    public long festivalsHeld = 0;
    public int lastFestivalDay = -1;
    /** Newcomer families that settled in the town and people who came with them. */
    public long newcomerFamilies = 0;
    public long newcomers = 0;
    /** Money and food brought into the town by newcomer families (counted in the invariants). */
    public double newcomerMoney = 0;
    public double newcomerFood = 0;
    /** Bread doles paid by the player from the Uprava deck (and the day of the last one). */
    public long manualDoles = 0;
    public int lastManualDoleDay = -1000;
    /** Festivals called by the player from the Uprava deck: how many, what they cost, the last day and the celebrated day. */
    public long festivalsCalled = 0;
    public double festivalsSpent = 0;
    public int lastPlayerFestivalDay = -1000;
    private int festivalCelebratedDay = -1;
    // --- the town chronicle (news for the player) and the council's agenda (goals)
    /** One news item of the town chronicle. kind: wedding, birth? firm, council, school, shop, hospital, road, district,
     *  newcomer, festival, riot, concession, crackdown, war, peace, split, fight, tax, order, dole, sekvestr, goal. */
    public static final class ChronicleEvent {
        public final long seq;
        public final int day;
        public final String kind;
        public final int tier;          // 1 = ordinary news, 2 = big news (uprising, war, goal, dole...)
        public final String text;
        public final double x, y;       // map cell to look at (-1 = no place)
        ChronicleEvent(long seq, int day, String kind, int tier, String text, double x, double y) {
            this.seq = seq; this.day = day; this.kind = kind; this.tier = tier; this.text = text; this.x = x; this.y = y;
        }
    }
    public static final int CHRONICLE_MAX = 80;
    public final ArrayDeque<ChronicleEvent> chronicle = new ArrayDeque<>();
    public long chronicleSeq = 0;
    /** One goal of the council's agenda: reach target from the value at the day the goal was set. */
    public static final class Goal {
        public final int id;
        public final String text;
        public final String metric;
        public final double from, target;
        public final int rewardTrust, rewardGrievance;
        public final int createdDay;
        Goal(int id, String text, String metric, double from, double target, int rewardTrust, int rewardGrievance, int createdDay) {
            this.id = id; this.text = text; this.metric = metric; this.from = from; this.target = target;
            this.rewardTrust = rewardTrust; this.rewardGrievance = rewardGrievance; this.createdDay = createdDay;
        }
        public String rewardText() {
            return "награда: доверие +" + rewardTrust + ", обида −" + rewardGrievance;
        }
    }
    public final ArrayList<Goal> goals = new ArrayList<>();
    private int goalSeq = 0;
    public long goalsDone = 0;
    private int roadMilestone = 10;
    public double taxesCollected = 0;
    public double allowancePaid = 0;
    /** Money the treasury paid outside the town for public works (materials and contractors): leaves the local economy. */
    public double worksSpent = 0;
    public double housingTaxCollected = 0;
    public double wealthTaxCollected = 0;
    public double spoiledFood = 0;
    public long evictions = 0;
    public long registrations = 0;
    public long schoolTicks = 0;
    public long illnessCases = 0;
    public long illnessDeaths = 0;
    /** Patients cured by doctors in the hospital. */
    public long healedCases = 0;
    /** Treatment fees paid by households to the hospital. */
    public double treatmentFees = 0;
    /** Log houses finished by the builders (founders' sites, private and municipal commissions). */
    public long housesBuilt = 0;
    /** Construction sites ever started. */
    public long constructionStarted = 0;
    /** New municipal shops, schools and hospitals opened by the town development programme. */
    public long civicBuilt = 0;
    /** Street lamps and trees planted by the town improvement works. */
    public long lampsBuilt = 0;
    public long treesPlanted = 0;
    /** Council orders (the player's queue of public works), executed in order as the treasury and the brigade allow. */
    public final ArrayDeque<Building.Type> orders = new ArrayDeque<>();
    /** The town orders public works by itself (see town.autoBuild); council orders are always carried out. */
    public boolean autoBuild;
    // --- the council (the town's own government): observability of its basic elements ------------------------
    /** Decisions taken by the simulated council so far (one per started public work). */
    public long councilDecisions = 0;
    /** Days the council could not sit because the hall has no clerk on staff. */
    public long councilNoClerkDays = 0;
    /** Days the council wanted to build but could not keep the treasury reserve. */
    public long councilMoneyBlockedDays = 0;
    /** Kind and day of the last council order (day -1 when it never ordered anything) and why it was chosen. */
    public Building.Type lastCouncilKind = null;
    public int lastCouncilDay = -1;
    public String lastCouncilWhy = "";
    /** Head clerk who signs the council's decisions: the most influential clerk on staff, -1 when the hall is empty. */
    public int councilHeadId = -1;
    /** Accumulated residents' petitions by kind of public work (index = TOWN_SERVICES order). */
    private final double[] councilPetitions = new double[5];
    /** Fresh petitions filed today (before ageing), same order. */
    private final double[] councilPetitionsToday = new double[5];
    /** Couples that started their own household (vacant house or a newly built one). */
    public long couplesFormed = 0;
    /** Engaged partners of houses under construction: planner agent id → partner agent id (see pairingStep). */
    private final java.util.HashMap<Integer, Integer> engagedPartner = new java.util.HashMap<>();
    /** Strolls started by residents (idle time spent at the square or under a tree). */
    public long strolls = 0;

    // --- society, conflicts, unrest, private enterprise, expansion: state and counters --------------------------
    /** Town-wide unrest (0..100): builds from grievances, distrust, hunger, evictions, tension; cools daily. */
    public double unrest = 0;
    /** True while an uprising is going on (see unrest.*). */
    public boolean rioting = false;
    public int riotStartDay = -1;
    /** Tension between the societies (0..100): grows from polarization and fights, cools daily. */
    public double factionTension = 0;
    /** True while tension is above society.civilWarThreshold (open civil strife). */
    public boolean civilWar = false;
    public long riots = 0;
    public long riotDays = 0;
    public long concessions = 0;
    public long suppressedRiots = 0;
    public long fights = 0;
    public long fightInjuries = 0;
    public long fightDeaths = 0;
    public long riotLooted = 0;
    public long riotDeaths = 0;
    public long riotInjuries = 0;
    /** Bread money paid out by the treasury to households during uprisings (concessions). */
    public double dolePaid = 0;
    /** Private firms founded by households over the run. */
    public long privateFirmsFounded = 0;
    /** Profit received by firm owners, treasury subsidies to loss-making firms, enterprise tax collected. */
    public double privateProfit = 0;
    public double privateSubsidies = 0;
    public double enterpriseTax = 0;
    /** Paved street cells and money the treasury spent on paving. */
    public long roadsPaved = 0;
    public double roadsSpent = 0;
    /** New districts laid out on free land when the old lots ran out. */
    public long districtsFounded = 0;
    /** Peak population seen so far (for the endings). */
    public int peakPopulation = 0;
    private int splitDays = 0;
    private int civilWarDays = 0;
    private int lastSplitDay = -1;
    private int lastCivilWarDay = -1;
    private int lastConcessionDay = -1;
    private int lastSuppressedDay = -1;
    private int lastRiotDay = -1;
    private int lastRiotOutcome = 0; // 0 none, 1 concessions won, 2 uprising cracked down
    private final int[] recentEvictions = new int[30];
    private final int[] recentStockoutDays = new int[30];
    private int recentPos = 0;
    private long lastEvictionsSeen = 0;
    private long lastStockoutsSeen = 0;
    private int fightsToday = 0;
    /** Random multiplier of the harvest for the current year (see nature.harvestShockSd). */
    public double harvestShock = 1.0;
    /** Today's weather (changes at the end of every day, with spells). */
    public Weather weather = Weather.CLEAR;
    private double seasonNow = 1.0;

    private static final String[] SEASON_LABEL = {"весна", "лето", "осень", "зима"};
    private static final String[] MONTH_LABEL = {"март", "апрель", "май", "июнь", "июль", "август",
            "сентябрь", "октябрь", "ноябрь", "декабрь", "январь", "февраль"};
    private static final String[] MONTH_GENITIVE = {"марта", "апреля", "мая", "июня", "июля", "августа",
            "сентября", "октября", "ноября", "декабря", "января", "февраля"};

    // --- rule coefficients (structure of the formulas; the tunable weights live in Params)
    // blame attribution: how strongly each trait or belief feeds its channel (bases are in social.blame*Base)
    // utility bonuses for special circumstances in decide()
    private static final double REGISTER_UNEMPLOYED_BONUS = 40.0; // a jobless adult is eager to get registered
    private static final double HEAL_LOW_HEALTH = 50.0;          // below this health a sick person is extra eager to heal
    private static final double HEAL_LOW_HEALTH_BONUS = 25.0;
    private static final double WORK_HUNGRY_BONUS = 30.0;        // pull of a job when the family has no food at home
    private static final double FIND_JOB_NEED_FACTOR = 0.9;      // job search weighs money slightly less than working
    private static final double FIND_JOB_DISTANCE_WEIGHT = 0.08; // utility lost per cell of distance when choosing a job
    private static final double SWITCH_DISTANCE_WEIGHT = 0.02;   // ... when considering a move to another workplace
    private static final double PRICE_AVERSION_SCALE = 20.0;     // the price of a purchase relative to the family's purse
    private static final double PRICE_AVERSION_FLOOR = 20.0;
    // health: risk multipliers by condition (factors are in health.*)
    private static final double SICK_HUNGRY_SATIETY = 30.0;
    private static final double SICK_CHILD_AGE = 10.0;
    private static final double SICK_ELDER_AGE = 55.0;
    // strolls: where people like to walk
    private static final double HOMELESS_AMENITY = 0.2;          // no comfort of one's own: walks are still a little pleasant
    private static final double STROLL_TREE_CHANCE = 0.6;        // if a grown tree stands nearby, most strolls head there
    private static final double STROLL_TREE_RADIUS_MIN = 0.62, STROLL_TREE_RADIUS_MAX = 0.95;
    private static final double STROLL_SQUARE_RADIUS_MIN = 1.15, STROLL_SQUARE_RADIUS_MAX = 1.85;

    // --- initial totals, used by invariants
    public final double initialMoney;
    public final double initialFood;

    // --- daily accumulators
    private double dayQueueSum = 0;
    private long dayQueueSamples = 0;
    private int dayQueueMax = 0;

    // --- price statistics over all ticks
    private double priceAccum = 0;
    private long priceSamples = 0;
    private double priceMin = Double.MAX_VALUE;
    private double priceMax = 0;
    private double lastSoldAtAdjust = 0;

    // --- reusable scratch
    private final Choice choice = new Choice();
    private int[] groupOffset = new int[0];
    private int[] groupFlat = new int[0];
    private int[] shopOrder = new int[0];

    public Simulation(Params params, long seed) {
        this.p = params;
        this.seed = seed;
        this.rng = new Rng(seed);
        this.goalRng = new Rng(seed ^ 0x5DEECE66DL);
        this.autoBuild = p.town.autoBuild;
        this.effectiveTaxRate = p.fiscal.taxRate;
        this.autoTaxEnabled = p.fiscal.autoTax;
        this.ticksPerDay = p.sim.ticksPerDay;
        this.ticksPerHour = ticksPerDay / 24;
        this.ticksPerYear = ticksPerDay * p.sim.daysPerYear;
        this.minutesPerTick = 1440.0 / ticksPerDay;
        this.hoursPerTick = 1.0 / ticksPerHour;
        this.mapSize = p.world.mapSize;
        this.fertility = new double[mapSize * mapSize];
        this.water = new boolean[mapSize * mapSize];
        this.wear = new float[mapSize * mapSize];
        this.street = new boolean[mapSize * mapSize];
        this.plaza = new boolean[mapSize * mapSize];
        this.paved = new boolean[mapSize * mapSize];
        this.occupied = new boolean[mapSize][mapSize];
        this.riverRight = new int[mapSize];
        Arrays.fill(riverRight, -1);

        generateTerrain();
        generateRiver();
        generateTownPlan();

        // --- buildings: farms on the outskirts, civic buildings on the central square, then houses along streets
        ArrayList<Integer> farmList = new ArrayList<>();
        ArrayList<Integer> townHallList = new ArrayList<>();

        int cx = mapSize / 2;
        int cy = mapSize / 2;
        int sq = Math.max(0, p.world.squareRadius);

        // farms on a ring around the outskirts
        for (int i = 0; i < p.kinds.farm.initialCount; i++) {
            double ang = (Math.PI * 2.0 * i) / Math.max(1, p.kinds.farm.initialCount) + rng.range(-0.35, 0.35);
            double rad = mapSize * 0.33;
            int x = clampCell((int) Math.round(cx + Math.cos(ang) * rad));
            int y = clampCell((int) Math.round(cy + Math.sin(ang) * rad));
            int[] cell = findFreeCellNear(x, y);
            occupied[cell[0]][cell[1]] = true;
            Building b = new Building(buildings.size(), Building.Type.FARM, cell[0], cell[1]);
            buildings.add(b);
            farmList.add(b.id);
            Org org = new Org(orgs.size(), Org.Type.FARM, b.id);
            org.cash = p.kinds.farm.initialCash;
            org.stock = 0;
            org.openTick = hourToTick(p.kinds.farm.openHour);
            org.closeTick = hourToTick(p.kinds.farm.closeHour);
            for (int s = 0; s < p.kinds.farm.slots; s++) {
                org.slots.add(new Org.Slot(org.id, "рабочий", p.kinds.farm.wagePerHour, org.openTick, org.closeTick));
            }
            b.orgId = org.id;
            orgs.add(org);
        }

        // shops on the west and east sides of the central square
        for (int i = 0; i < p.kinds.shop.initialCount; i++) {
            int[] cell = placeCivic(i == 0 ? cx - sq : cx + sq, cy);
            Building b = new Building(buildings.size(), Building.Type.SHOP, cell[0], cell[1]);
            buildings.add(b);
            openShop(b, p.kinds.shop.initialCash, p.kinds.shop.initialStock, p.market.foodPriceStart);
        }

        // school on the south side of the square
        for (int i = 0; i < p.kinds.school.initialCount; i++) {
            int[] cell = placeCivic(cx, cy - sq);
            Building b = new Building(buildings.size(), Building.Type.SCHOOL, cell[0], cell[1]);
            buildings.add(b);
            openSchool(b);
        }

        // town hall (uprava) on the north side of the square
        for (int i = 0; i < p.kinds.hall.initialCount; i++) {
            int[] cell = placeCivic(cx, cy + sq);
            Building b = new Building(buildings.size(), Building.Type.TOWN_HALL, cell[0], cell[1]);
            buildings.add(b);
            townHallList.add(b.id);
            Org org = new Org(orgs.size(), Org.Type.ADMIN, b.id);
            org.openTick = hourToTick(p.kinds.hall.openHour);
            org.closeTick = hourToTick(p.kinds.hall.closeHour);
            for (int s = 0; s < p.kinds.hall.slots; s++) {
                org.slots.add(new Org.Slot(org.id, "писарь", p.kinds.hall.wagePerHour, org.openTick, org.closeTick));
            }
            b.orgId = org.id;
            orgs.add(org);
        }

        // zemstvo hospital on a corner of the square (north-east first)
        for (int i = 0; i < p.kinds.hospital.initialCount; i++) {
            int[] cell = placeCivic(cx + sq, cy + sq);
            Building b = new Building(buildings.size(), Building.Type.HOSPITAL, cell[0], cell[1]);
            buildings.add(b);
            openHospital(b);
        }

        for (int oi = 0; oi < orgs.size(); oi++) {
            Org o = orgs.get(oi);
            if (o.type != Org.Type.BUILDER) o.vacantSlots = o.slots.size(); // builders' seats were counted when opened
        }

        this.farmIds = farmList.stream().mapToInt(Integer::intValue).toArray();
        this.townHallIds = townHallList.stream().mapToInt(Integer::intValue).toArray();

        // --- lots along the planned streets, ordered from the centre outward
        buildLotList(cx, cy);

        // --- households, houses along the streets and residents
        for (int h = 0; h < p.population.initialHouseholds; h++) {
            Household hh = new Household(h);
            households.add(hh);
            hh.money = Math.max(0, rng.gaussian(p.population.initialMoney, p.population.initialMoneySd));
            hh.food = p.population.initialFood;

            int[] cell = nextLot();
            if (cell == null) cell = findFreeCellNear(cx + rng.rangeInt(-10, 10), cy + rng.rangeInt(-10, 10));
            occupied[cell[0]][cell[1]] = true;
            Building house = new Building(buildings.size(), Building.Type.HOUSE, cell[0], cell[1]);
            house.householdId = h;
            hh.homeBuilding = house.id;
            buildings.add(house);

            double hx = house.centerX();
            double hy = house.centerY();

            boolean couple = rng.chance(0.65);
            Agent firstAdult = null;
            Agent secondAdult = null;
            if (couple) {
                boolean firstMale = rng.chance(0.5);
                firstAdult = spawnAdult(hh, hx, hy, firstMale);
                secondAdult = spawnAdult(hh, hx, hy, !firstMale);
            } else {
                firstAdult = spawnAdult(hh, hx, hy, rng.chance(0.5));
            }
            int children = pickChildCount(couple);
            for (int c = 0; c < children; c++) {
                Agent model = (secondAdult != null && rng.chance(0.5)) ? secondAdult : firstAdult;
                Agent otherParent = secondAdult == null ? null : (model == secondAdult ? firstAdult : secondAdult);
                spawnChildFromModel(hh, hx, hy, model, otherParent, rng.range(0.0, 17.9));
            }
        }

        // --- founders' construction sites: municipal log houses for the future
        if (p.construction.enabled) {
            for (int i = 0; i < p.construction.initialSites && i < p.kinds.house.maxSites; i++) {
                startConstruction(-1, Building.Type.HOUSE);
            }
        }

        // --- initial employment: cashiers (random), teachers (best knowledge), clerks (best influence),
        //     then builders' brigades, then farms
        ArrayList<Agent> pool = new ArrayList<>();
        for (Agent a : agents) {
            if (a.age >= p.population.workAge) pool.add(a);
        }
        shuffle(pool);
        for (Org org : orgs) {
            if (org.type != Org.Type.SHOP) continue;
            for (int s = 0; s < org.slots.size() && !pool.isEmpty(); s++) {
                assignJob(pool.remove(0), org, s);
            }
        }
        for (Org org : orgs) {
            if (org.type != Org.Type.SCHOOL) continue;
            for (int s = 0; s < org.slots.size() && !pool.isEmpty(); s++) {
                assignJob(pool.remove(bestBySkill(pool, true)), org, s);
            }
        }
        for (Org org : orgs) {
            if (org.type != Org.Type.ADMIN) continue;
            for (int s = 0; s < org.slots.size() && !pool.isEmpty(); s++) {
                assignJob(pool.remove(bestBySkill(pool, false)), org, s);
            }
        }
        for (Org org : orgs) {
            if (org.type != Org.Type.HEALER) continue;
            for (int s = 0; s < org.slots.size() && !pool.isEmpty(); s++) {
                assignJob(pool.remove(bestBySkill(pool, true)), org, s);
            }
        }
        for (Org org : orgs) {
            if (org.type != Org.Type.BUILDER) continue;
            for (int s = 0; s < org.slots.size() && !pool.isEmpty(); s++) {
                assignJob(pool.remove(0), org, s);
            }
        }
        for (Org org : orgs) {
            if (org.type != Org.Type.FARM) continue;
            for (int s = 0; s < org.slots.size() && !pool.isEmpty(); s++) {
                assignJob(pool.remove(0), org, s);
            }
        }

        for (Agent a : agents) {
            if (a.alive) updateBlame(a);
        }

        this.treasury = p.fiscal.treasuryInitial;

        double money = 0;
        for (Household hh : households) money += hh.money;
        for (Org org : orgs) money += org.cash;
        money += treasury;
        this.initialMoney = money;

        double food = 0;
        for (Household hh : households) food += hh.food;
        for (Org org : orgs) food += org.stock;
        this.initialFood = food;

        this.harvestShock = drawHarvestShock();
        this.tick = p.sim.startTickOfDay;
        this.weather = drawWeather(null);
        refillGoals();
    }

    // =====================================================================
    // Nature: seasons and weather
    // =====================================================================

    public int dayOfYear() {
        return (int) ((tick / ticksPerDay) % p.sim.daysPerYear);
    }

    /** Length of one season in days: the year is split into four equal seasons. */
    public int seasonLength() {
        return Math.max(1, p.sim.daysPerYear / 4);
    }

    public int seasonIndex() {
        int s = dayOfYear() / seasonLength();
        return Math.max(0, Math.min(3, s));
    }

    public String seasonLabel() {
        return SEASON_LABEL[seasonIndex()];
    }

    public String monthLabel() {
        return MONTH_LABEL[(dayOfYear() / 30) % 12];
    }

    public String monthGenitive() {
        return MONTH_GENITIVE[(dayOfYear() / 30) % 12];
    }

    /** 1-based year counter. */
    public int yearNumber() {
        return (int) ((tick / ticksPerDay) / p.sim.daysPerYear) + 1;
    }

    /** 1-based day within the 30-day month. */
    public int dayOfMonth() {
        return dayOfYear() % 30 + 1;
    }

    /** e.g. "12 марта, год 1". */
    public String dateLabel() {
        return dayOfMonth() + " " + monthGenitive() + ", год " + yearNumber();
    }

    private double[] seasonProbs(int season) {
        return switch (season) {
            case 0 -> p.nature.spring;
            case 1 -> p.nature.summer;
            case 2 -> p.nature.autumn;
            default -> p.nature.winter;
        };
    }

    /** Picks the weather for the new day: spells persist with some probability, otherwise a seasonal draw. */
    private Weather drawWeather(Weather previous) {
        if (!p.nature.enabled) return Weather.CLEAR;
        Weather[] all = Weather.values();
        double[] probs = seasonProbs(seasonIndex());
        if (previous != null && p.nature.weatherPersistence > 0
                && probs[previous.ordinal()] > 0 && rng.chance(p.nature.weatherPersistence)) {
            return previous;
        }
        double sum = 0;
        for (int i = 0; i < all.length && i < probs.length; i++) sum += Math.max(0, probs[i]);
        if (sum <= 0) return Weather.CLEAR;
        double r = rng.nextDouble() * sum;
        for (int i = 0; i < all.length && i < probs.length; i++) {
            r -= Math.max(0, probs[i]);
            if (r <= 0) return all[i];
        }
        return Weather.CLEAR;
    }

    private double weatherEffect(double[] effect) {
        int i = weather.ordinal();
        return i < effect.length ? effect[i] : 0.0;
    }

    // =====================================================================
    // World generation helpers
    // =====================================================================

    private void generateTerrain() {
        // cheap value-noise: sum of a few random smooth waves, purely cosmetic for now
        for (int k = 0; k < 6; k++) {
            double fx = rng.range(0.05, 0.22);
            double fy = rng.range(0.05, 0.22);
            double ph = rng.range(0, Math.PI * 2);
            double amp = rng.range(0.4, 1.0);
            for (int y = 0; y < mapSize; y++) {
                for (int x = 0; x < mapSize; x++) {
                    fertility[y * mapSize + x] += amp * Math.sin(x * fx + ph) * Math.cos(y * fy + ph * 0.7);
                }
            }
        }
        double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
        for (double v : fertility) {
            if (v < min) min = v;
            if (v > max) max = v;
        }
        double span = Math.max(1e-9, max - min);
        for (int i = 0; i < fertility.length; i++) fertility[i] = (fertility[i] - min) / span;
    }

    private int clampCell(int v) {
        return Math.max(1, Math.min(mapSize - 2, v));
    }

    public boolean isWater(int x, int y) {
        return x >= 0 && y >= 0 && x < mapSize && y < mapSize && water[y * mapSize + x];
    }

    private boolean isFree(int x, int y) {
        if (x < 1 || y < 1 || x >= mapSize - 1 || y >= mapSize - 1) return false;
        int idx = y * mapSize + x;
        return !occupied[x][y] && !water[idx] && !street[idx] && !plaza[idx];
    }

    /** Nearest cell where an ordinary building may stand (never on streets, the square, water or another building). */
    private int[] findFreeCellNear(int x, int y) {
        x = clampCell(x);
        y = clampCell(y);
        if (isFree(x, y)) return new int[]{x, y};
        for (int r = 1; r < mapSize; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dy = -r; dy <= r; dy++) {
                    if (Math.abs(dx) != r && Math.abs(dy) != r) continue;
                    int nx = x + dx, ny = y + dy;
                    if (isFree(nx, ny)) return new int[]{nx, ny};
                }
            }
        }
        throw new IllegalStateException("Map is full");
    }

    /**
     * Town plan: a central paved square, a grid of gently bending earthen lanes, and house lots along them.
     * This is a general layout rule (no scripted map): every seed gets the same kind of old county town,
     * centred on its square, with blocks for gardens behind the street fronts.
     */
    private void generateTownPlan() {
        int cx = mapSize / 2, cy = mapSize / 2;
        int sr = Math.max(0, p.world.squareRadius);
        for (int y = cy - sr; y <= cy + sr; y++) {
            for (int x = cx - sr; x <= cx + sr; x++) {
                if (x < 1 || y < 1 || x >= mapSize - 1 || y >= mapSize - 1) continue;
                int idx = y * mapSize + x;
                if (!water[idx]) plaza[idx] = true;
            }
        }
        double limit = mapSize * p.world.townRadius;
        double limit2 = limit * limit;
        int g = Math.max(5, p.world.blockSize);
        int reach = mapSize / g + 2;
        double amp = Math.max(0.0, p.world.streetMeander);
        // lanes running north-south (the main axis k = 0 is straight and leads into the square)
        for (int k = -reach; k <= reach; k++) {
            int baseX = cx + k * g;
            if (baseX < 1 || baseX >= mapSize - 1) continue;
            double phase = rng.range(0, Math.PI * 2);
            double freq = rng.range(0.11, 0.18);
            int prevX = -1;
            for (int y = 0; y < mapSize; y++) {
                int x = baseX + (k != 0 ? (int) Math.round(amp * Math.sin(y * freq + phase)) : 0);
                if (x < 1 || x >= mapSize - 1) { prevX = -1; continue; }
                double ddx = x - cx, ddy = y - cy;
                if (ddx * ddx + ddy * ddy > limit2) { prevX = -1; continue; }
                markStreet(x, y, limit2, cx, cy);
                if (prevX >= 0 && prevX != x) {
                    for (int xx = Math.min(prevX, x); xx <= Math.max(prevX, x); xx++) markStreet(xx, y, limit2, cx, cy);
                }
                prevX = x;
            }
        }
        // lanes running west-east
        for (int k = -reach; k <= reach; k++) {
            int baseY = cy + k * g;
            if (baseY < 1 || baseY >= mapSize - 1) continue;
            double phase = rng.range(0, Math.PI * 2);
            double freq = rng.range(0.11, 0.18);
            int prevY = -1;
            for (int x = 0; x < mapSize; x++) {
                int y = baseY + (k != 0 ? (int) Math.round(amp * Math.sin(x * freq + phase)) : 0);
                if (y < 1 || y >= mapSize - 1) { prevY = -1; continue; }
                double ddx = x - cx, ddy = y - cy;
                if (ddx * ddx + ddy * ddy > limit2) { prevY = -1; continue; }
                markStreet(x, y, limit2, cx, cy);
                if (prevY >= 0 && prevY != y) {
                    for (int yy = Math.min(prevY, y); yy <= Math.max(prevY, y); yy++) markStreet(x, yy, limit2, cx, cy);
                }
                prevY = y;
            }
        }
    }

    private void markStreet(int x, int y, double limit2, int cx, int cy) {
        if (x < 1 || y < 1 || x >= mapSize - 1 || y >= mapSize - 1) return;
        double dx = x - cx, dy = y - cy;
        if (dx * dx + dy * dy > limit2) return;
        // the town stands on the eastern bank of the stream; the western meadow stays open
        if (x <= riverRight[y] + 1) return;
        int idx = y * mapSize + x;
        if (water[idx] || plaza[idx]) return;
        street[idx] = true;
    }

    /** A civic building on the square: preferred edge cell, else the next free square cell, else the nearest lot. */
    private int[] placeCivic(int prefX, int prefY) {
        prefX = clampCell(prefX);
        prefY = clampCell(prefY);
        if (isCivicFree(prefX, prefY)) {
            occupied[prefX][prefY] = true;
            return new int[]{prefX, prefY};
        }
        int cx = mapSize / 2, cy = mapSize / 2, r = Math.max(0, p.world.squareRadius);
        for (int y = cy + r; y >= cy - r; y--) {
            for (int x = cx - r; x <= cx + r; x++) {
                if (Math.abs(x - cx) != r && Math.abs(y - cy) != r) continue; // perimeter of the square only
                if (isCivicFree(x, y)) {
                    occupied[x][y] = true;
                    return new int[]{x, y};
                }
            }
        }
        int[] c = findFreeCellNear(prefX, prefY);
        occupied[c[0]][c[1]] = true;
        return c;
    }

    private boolean isCivicFree(int x, int y) {
        if (x < 1 || y < 1 || x >= mapSize - 1 || y >= mapSize - 1) return false;
        int idx = y * mapSize + x;
        return !water[idx] && !occupied[x][y] && !street[idx];
    }

    /** Collects all empty cells that front a street, ordered from the centre outward. */
    private void buildLotList(int cx, int cy) {
        ArrayList<int[]> lots = new ArrayList<>();
        for (int y = 1; y < mapSize - 1; y++) {
            for (int x = 1; x < mapSize - 1; x++) {
                if (x <= riverRight[y]) continue; // western bank is a meadow, not a building lot
                if (!isFree(x, y)) continue;
                if (!adjacentToStreet(x, y)) continue;
                lots.add(new int[]{x, y});
            }
        }
        lots.sort((a, b) -> Double.compare(lotScore(a[0], a[1], cx, cy), lotScore(b[0], b[1], cx, cy)));
        planLots = lots.toArray(new int[0][]);
    }

    private double lotScore(int x, int y, int cx, int cy) {
        double dx = x - cx, dy = y - cy;
        int h = x * 374761393 + y * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        double noise = (h & 0xFFFF) / 65535.0;
        return Math.sqrt(dx * dx + dy * dy) + noise * p.world.lotNoise;
    }

    private boolean adjacentToStreet(int x, int y) {
        return street[(y + 1) * mapSize + x] || street[(y - 1) * mapSize + x]
                || street[y * mapSize + x + 1] || street[y * mapSize + x - 1];
    }

    private boolean adjacentBuilding(int x, int y) {
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dy == 0) continue;
                int nx = x + dx, ny = y + dy;
                if (nx >= 0 && ny >= 0 && nx < mapSize && ny < mapSize && occupied[nx][ny]) return true;
            }
        }
        return false;
    }

    /** Next building lot: first with a free yard around it, then any free lot (small maps may be dense). */
    private int[] nextLot() {
        int[] lot = scanLot();
        if (lot != null) return lot;
        // planned lots are exhausted: lay out a new district on free land and look again
        for (int attempt = 0; attempt < 3; attempt++) {
            if (!expandTown()) break;
            lot = scanLot();
            if (lot != null) return lot;
        }
        return null;
    }

    private int[] scanLot() {
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < planLots.length; i++) {
                int[] c = planLots[i];
                if (!isFree(c[0], c[1])) continue;
                if (pass == 0 && adjacentBuilding(c[0], c[1])) continue;
                return c;
            }
        }
        return null;
    }

    /** Free planned lots left (for diagnostics and tests). */
    public int freeLots() {
        int n = 0;
        for (int i = 0; i < planLots.length; i++) {
            if (isFree(planLots[i][0], planLots[i][1])) n++;
        }
        return n;
    }

    /**
     * Territory growth: when the old planned lots run out, a new district is laid out on free land.
     * The rule: take an unpaved edge street cell and a free gap cell next to it, then run a straight new lane
     * outward from the centre (expansion.districtStreetLength cells, away from the stream and never over water or
     * buildings); the free cells along the new lane become lots. The town thus grows outward in districts.
     */
    public boolean expandTown() {
        var ex = p.expansion;
        if (!ex.enabled || districtsFounded >= ex.maxDistricts) return false;
        int cx = mapSize / 2, cy = mapSize / 2;
        int len = Math.max(3, ex.districtStreetLength);
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        int bestX = -1, bestY = -1, bestDx = 0, bestDy = 0;
        double bestScore = -Double.MAX_VALUE;
        for (int y = 2; y < mapSize - 2; y++) {
            for (int x = 2; x < mapSize - 2; x++) {
                int idx = y * mapSize + x;
                if (!street[idx] || paved[idx] || x <= riverRight[y] + 2) continue;
                double dcx = x - cx, dcy = y - cy;
                for (int di = 0; di < dirs.length; di++) {
                    int dx = dirs[di][0], dy = dirs[di][1];
                    int sx = x + dx * 2, sy = y + dy * 2;
                    double dsx = sx - cx, dsy = sy - cy;
                    if (dsx * dcx + dsy * dcy <= 0) continue; // only outward
                    // the gap cell between the old street and the new lane must be free land
                    int gx = x + dx, gy = y + dy;
                    int gidx = gy * mapSize + gx;
                    if (water[gidx] || street[gidx] || plaza[gidx] || occupied[gx][gy] || gx <= riverRight[gy] + 1) continue;
                    boolean ok = true;
                    for (int k = 0; k < len; k++) {
                        int nx = sx + dx * k, ny = sy + dy * k;
                        if (nx < 2 || ny < 2 || nx >= mapSize - 2 || ny >= mapSize - 2) { ok = false; break; }
                        int nidx = ny * mapSize + nx;
                        if (water[nidx] || street[nidx] || plaza[nidx] || occupied[nx][ny]) { ok = false; break; }
                        if (nx <= riverRight[ny] + 2) { ok = false; break; }
                    }
                    if (!ok) continue;
                    double score = Math.sqrt(dsx * dsx + dsy * dsy) + 1.5 * hash01(x * 7 + dx * 3, y * 5 + dy * 11);
                    if (score > bestScore) {
                        bestScore = score;
                        bestX = sx;
                        bestY = sy;
                        bestDx = dx;
                        bestDy = dy;
                    }
                }
            }
        }
        if (bestX < 0) return false;
        for (int k = 0; k < len; k++) {
            street[(bestY + bestDy * k) * mapSize + (bestX + bestDx * k)] = true;
        }
        ArrayList<int[]> lots = new ArrayList<>();
        for (int k = -1; k <= len; k++) {
            int nx = bestX + bestDx * k, ny = bestY + bestDy * k;
            for (int di = 0; di < dirs.length; di++) {
                int lx = nx + dirs[di][0], ly = ny + dirs[di][1];
                if (lx < 1 || ly < 1 || lx >= mapSize - 1 || ly >= mapSize - 1) continue;
                if (lx <= riverRight[ly] || !isFree(lx, ly) || !adjacentToStreet(lx, ly)) continue;
                boolean dup = false;
                for (int q = 0; q < lots.size(); q++) {
                    if (lots.get(q)[0] == lx && lots.get(q)[1] == ly) { dup = true; break; }
                }
                if (!dup) lots.add(new int[]{lx, ly});
            }
        }
        lots.sort((a, b) -> Double.compare(lotScore(a[0], a[1], cx, cy), lotScore(b[0], b[1], cx, cy)));
        int oldLen = planLots.length;
        int[][] next = Arrays.copyOf(planLots, oldLen + lots.size());
        for (int i = 0; i < lots.size(); i++) next[oldLen + i] = lots.get(i);
        planLots = next;
        districtsFounded++;
        chronicle("district", 2, "Заложен новый район: улица в " + len + " клеток и " + lots.size() + " участков",
                bestX + 0.5, bestY + 0.5);
        return true;
    }

    /**
     * Roads: the town paves its busiest unpaved street cells. Every day the council pays for up to
     * expansion.roadCellsPerOrder cells (roadCostPerCell each, keeping expansion.roadTreasuryReserve in the treasury):
     * cells with the highest foot wear plus a bonus for buildings alongside. Paved streets give expansion.roadSpeedBonus.
     */
    private void roadsStep() {
        var ex = p.expansion;
        if (!ex.roadsEnabled || ex.roadCostPerCell <= 0 || ex.roadCellsPerOrder <= 0) return;
        double reserve = ex.roadTreasuryReserve > 0 ? ex.roadTreasuryReserve : p.fiscal.treasuryReserve;
        double cost = ex.roadCostPerCell;
        for (int pick = 0; pick < ex.roadCellsPerOrder; pick++) {
            if (treasury - cost < reserve) break;
            int bx = -1, by = -1;
            double best = 0;
            for (int y = 2; y < mapSize - 2; y++) {
                for (int x = 2; x < mapSize - 2; x++) {
                    int idx = y * mapSize + x;
                    if (!street[idx] || paved[idx] || plaza[idx]) continue;
                    double sc = wear[idx];
                    if (sc < ex.roadMinWear) continue;
                    int adj = 0;
                    if (occupied[x + 1][y]) adj++;
                    if (occupied[x - 1][y]) adj++;
                    if (occupied[x][y + 1]) adj++;
                    if (occupied[x][y - 1]) adj++;
                    sc += adj * 0.35;
                    if (sc > best) {
                        best = sc;
                        bx = x;
                        by = y;
                    }
                }
            }
            if (bx < 0) break;
            paved[by * mapSize + bx] = true;
            treasury -= cost;
            roadsSpent += cost;
            roadsPaved++;
        }
        if (roadsPaved >= roadMilestone) {
            chronicle("road", 1, "Замощено уже " + roadsPaved + " клеток улиц", -1, -1);
            roadMilestone = ((int) (roadsPaved / 10) + 1) * 10;
        }
    }

    /** A small meandering stream on the western side of the map; its banks are greener. */
    private void generateRiver() {
        int width = Math.max(1, p.sim.riverWidth);
        double phase1 = rng.range(0, Math.PI * 2);
        double phase2 = rng.range(0, Math.PI * 2);
        double base = mapSize * rng.range(0.14, 0.21);
        double amp1 = mapSize * 0.05;
        double amp2 = mapSize * 0.025;
        for (int y = 0; y < mapSize; y++) {
            double x = base + amp1 * Math.sin(y * 0.11 + phase1) + amp2 * Math.sin(y * 0.27 + phase2) + y * 0.055;
            int xi = (int) Math.round(x);
            for (int k = 0; k < width; k++) {
                int px = xi + k;
                if (px >= 0 && px < mapSize) water[y * mapSize + px] = true;
            }
        }
        for (int y = 0; y < mapSize; y++) {
            int right = -1;
            for (int x = 0; x < mapSize; x++) {
                if (water[y * mapSize + x]) right = x;
            }
            riverRight[y] = right;
        }
        // greener, more fertile banks within four cells of the water
        for (int y = 0; y < mapSize; y++) {
            for (int x = 0; x < mapSize; x++) {
                int idx = y * mapSize + x;
                if (water[idx]) continue;
                int best = 99;
                for (int dy = -4; dy <= 4 && best > 1; dy++) {
                    for (int dx = -4; dx <= 4; dx++) {
                        if (dx * dx + dy * dy > 16) continue;
                        int nx = x + dx, ny = y + dy;
                        if (nx < 0 || ny < 0 || nx >= mapSize || ny >= mapSize) continue;
                        if (water[ny * mapSize + nx]) {
                            int d = Math.abs(dx) + Math.abs(dy);
                            if (d < best) best = d;
                        }
                    }
                }
                if (best <= 4) fertility[idx] = Math.min(1.0, fertility[idx] + 0.35 * (1.0 - best / 5.0));
            }
        }
    }

    private int pickChildCount(boolean couple) {
        double r = rng.nextDouble();
        if (couple) {
            if (r < 0.30) return 0;
            if (r < 0.65) return 1;
            if (r < 0.88) return 2;
            if (r < 0.97) return 3;
            return 4;
        } else {
            if (r < 0.75) return 0;
            if (r < 0.95) return 1;
            if (r < 0.99) return 2;
            return 3;
        }
    }

    private double clamp01(double v) {
        return v < 0 ? 0 : (v > 1 ? 1 : v);
    }

    private int bestBySkill(ArrayList<Agent> pool, boolean byKnowledge) {
        int best = 0;
        double bestVal = -1;
        for (int i = 0; i < pool.size(); i++) {
            Agent a = pool.get(i);
            double v = byKnowledge ? a.knowledge : a.influence;
            if (v > bestVal) { bestVal = v; best = i; }
        }
        return best;
    }

    private double clampNeg1To1(double v) {
        return v < -1 ? -1 : (v > 1 ? 1 : v);
    }

    private void shuffle(ArrayList<?> list) {
        for (int i = list.size() - 1; i > 0; i--) {
            int j = rng.nextInt(i + 1);
            Object tmp = list.get(i);
            //noinspection unchecked
            ((ArrayList<Object>) list).set(i, list.get(j));
            //noinspection unchecked
            ((ArrayList<Object>) list).set(j, tmp);
        }
    }

    private Agent newAgent(boolean male, double age) {
        Agent a = new Agent(agents.size(), seed);
        a.male = male;
        a.name = NameGen.fullName(rng, male);
        a.age = age;
        a.expectedPrice = p.market.foodPriceStart;
        agents.add(a);
        return a;
    }

    private Agent spawnAdult(Household hh, double hx, double hy, boolean male) {
        Agent a = newAgent(male, rng.range(18.0, 56.0));
        a.householdId = hh.id;
        a.citizen = true; // founding adults are registered citizens
        a.x = hx;
        a.y = hy;
        a.prevX = hx;
        a.prevY = hy;
        a.intellect = clamp01(rng.gaussian(0.5, 0.18));
        a.will = clamp01(rng.gaussian(0.5, 0.18));
        a.sociability = clamp01(rng.gaussian(0.5, 0.18));
        a.anxiety = clamp01(rng.gaussian(0.5, 0.18));
        a.suggestibility = clamp01(rng.gaussian(0.5, 0.18));
        a.craft = clamp(rng.gaussian(25, 10), 0, 80);
        a.knowledge = clamp(rng.gaussian(25, 10), 0, 80);
        a.influence = clamp(rng.gaussian(25, 10), 0, 80);
        a.eqAxis = clampNeg1To1(rng.gaussian(0, 0.3));
        a.orderAxis = clampNeg1To1(rng.gaussian(0, 0.3));
        a.tradAxis = clampNeg1To1(rng.gaussian(0, 0.3));
        a.coreEq = a.eqAxis;
        a.coreOrder = a.orderAxis;
        a.coreTrad = a.tradAxis;
        a.inhEq = a.eqAxis;
        a.inhOrder = a.orderAxis;
        a.inhTrad = a.tradAxis;
        a.trust = clamp(rng.gaussian(p.social.trustStartMean, p.social.trustStartSd), 5, 95);
        a.satiety = rng.range(70, 95);
        a.energy = rng.range(75, 100);
        a.health = rng.range(90, 100);
        hh.members.add(a.id);
        return a;
    }

    private Agent spawnChildFromModel(Household hh, double hx, double hy, Agent model, Agent otherParent, double age) {
        boolean male = rng.chance(0.5);
        Agent a = newAgent(male, age);
        a.householdId = hh.id;
        a.parentId = model.id;
        if (otherParent != null) a.secondParentId = otherParent.id;
        a.x = hx;
        a.y = hy;
        a.prevX = hx;
        a.prevY = hy;
        double n = p.population.childTraitNoise;
        a.intellect = clamp01(model.intellect + rng.gaussian(0, n));
        a.will = clamp01(model.will + rng.gaussian(0, n));
        a.sociability = clamp01(model.sociability + rng.gaussian(0, n));
        a.anxiety = clamp01(model.anxiety + rng.gaussian(0, n));
        a.suggestibility = clamp01(model.suggestibility + rng.gaussian(0, n));
        a.craft = rng.range(2, 8);
        a.knowledge = rng.range(2, 8);
        a.influence = rng.range(2, 8);
        double an = p.population.childAxisNoise;
        a.eqAxis = clampNeg1To1(model.eqAxis + rng.gaussian(0, an));
        a.orderAxis = clampNeg1To1(model.orderAxis + rng.gaussian(0, an));
        a.tradAxis = clampNeg1To1(model.tradAxis + rng.gaussian(0, an));
        a.coreEq = a.eqAxis;
        a.coreOrder = a.orderAxis;
        a.coreTrad = a.tradAxis;
        a.inhEq = a.eqAxis;
        a.inhOrder = a.orderAxis;
        a.inhTrad = a.tradAxis;
        a.trust = clamp(model.trust + rng.gaussian(0, 8), 1, 99);
        a.satiety = rng.range(75, 95);
        a.energy = rng.range(85, 100);
        a.health = 100;
        hh.members.add(a.id);
        return a;
    }

    // =====================================================================
    // Public API
    // =====================================================================

    public int tickOfDay() {
        return (int) (tick % ticksPerDay);
    }

    public int hourOfDay() {
        return tickOfDay() / 6;
    }

    public int currentDay() {
        return (int) (tick / ticksPerDay);
    }

    /** Converts a whole hour (0..23) to the tick of day when it starts. */
    public int hourToTick(int hour) {
        return hour * ticksPerHour;
    }

    public boolean isNight(int tod) {
        int start = hourToTick(p.utility.nightStartHour);
        int end = hourToTick(p.utility.nightEndHour);
        return tod >= start || tod < end;
    }

    /**
     * Personal night window: the chronotype shifts bedtime and waking earlier (larks, negative) or later (owls,
     * positive) by up to chronotypeShiftTicks. This is how mornings and evenings naturally stagger without schedules.
     */
    public boolean isNightFor(Agent a, int tod) {
        int shift = (int) Math.round(a.rhythm() * p.utility.chronotypeShiftTicks);
        int start = Math.floorMod(hourToTick(p.utility.nightStartHour) + shift, ticksPerDay);
        int end = Math.floorMod(hourToTick(p.utility.nightEndHour) + shift, ticksPerDay);
        if (start > end) return tod >= start || tod < end;
        if (start < end) return tod >= start && tod < end;
        return false;
    }

    /**
     * How many ticks before the shift this resident usually leaves for work: wilful and anxious people leave earlier,
     * calm and easy-going ones cut it fine. Derived from character, not from a schedule table.
     */
    int workLeadTicks(Agent a) {
        var u = p.utility;
        double cautious = 0.5 * (a.will + a.anxiety);
        double f = u.leaveEarlyMinFactor + (u.leaveEarlyMaxFactor - u.leaveEarlyMinFactor) * cautious;
        return Math.max(0, (int) Math.round(p.sim.preWorkTicks * f));
    }

    public Org orgOfShop(int index) {
        return orgs.get(shopIds[index]);
    }

    private static int[] appendId(int[] ids, int id) {
        int[] next = java.util.Arrays.copyOf(ids, ids.length + 1);
        next[ids.length] = id;
        return next;
    }

    /** Opens a municipal shop in a ready building and registers it in {@link #shopIds}. */
    private Org openShop(Building b, double cash, double stock, double price) {
        return openShop(b, cash, stock, price, Org.STATE_OWNER);
    }

    private Org openShop(Building b, double cash, double stock, double price, int ownerHouseholdId) {
        Org org = new Org(orgs.size(), Org.Type.SHOP, b.id);
        org.ownerHouseholdId = ownerHouseholdId;
        org.cash = cash;
        org.stock = stock;
        org.price = price;
        Params.KindParams k = p.kinds.shop;
        org.openTick = hourToTick(k.openHour);
        org.closeTick = hourToTick(k.closeHour);
        // two overlapping shifts of equal length cover the trading day: [open, open + shift] and [close - shift, close]
        int shift = k.shiftHours * ticksPerHour;
        for (int s = 0; s < k.slots; s++) {

            boolean firstShift = (s % 2 == 0);
            int shStart = firstShift ? org.openTick : org.closeTick - shift;
            int shEnd = firstShift ? org.openTick + shift : org.closeTick;
            org.slots.add(new Org.Slot(org.id, "кассир", k.wagePerHour, shStart, shEnd));
        }
        org.vacantSlots = org.slots.size();
        b.orgId = org.id;
        orgs.add(org);
        shopIds = appendId(shopIds, org.id);
        return org;
    }

    /** Opens a farm: the municipal one has kinds.farm.slots seats, a private hutor (ownerHouseholdId >= 0) has enterprise.farmSlots. */
    private Org openFarm(Building b, int ownerHouseholdId) {
        Org org = new Org(orgs.size(), Org.Type.FARM, b.id);
        org.ownerHouseholdId = ownerHouseholdId;
        boolean priv = ownerHouseholdId >= 0;
        Params.KindParams k = p.kinds.farm;
        org.openTick = hourToTick(k.openHour);
        org.closeTick = hourToTick(k.closeHour);
        int seats = priv ? p.enterprise.farmSlots : k.slots;
        double wage = priv && p.enterprise.farmWagePerHour > 0 ? p.enterprise.farmWagePerHour : k.wagePerHour;
        for (int s = 0; s < seats; s++) {
            org.slots.add(new Org.Slot(org.id, "работник", wage, org.openTick, org.closeTick));
        }
        org.vacantSlots = seats;
        b.orgId = org.id;
        orgs.add(org);
        farmIds = appendId(farmIds, org.id);
        return org;
    }

    private Org openSchool(Building b) {
        Org org = new Org(orgs.size(), Org.Type.SCHOOL, b.id);
        org.openTick = hourToTick(p.kinds.school.openHour);
        org.closeTick = hourToTick(p.kinds.school.closeHour);
        for (int s = 0; s < p.kinds.school.slots; s++) {
            org.slots.add(new Org.Slot(org.id, "учитель", p.kinds.school.wagePerHour, org.openTick, org.closeTick));
        }
        org.vacantSlots = org.slots.size();
        b.orgId = org.id;
        orgs.add(org);
        schoolIds = appendId(schoolIds, org.id);
        return org;
    }

    private Org openHospital(Building b) {
        Org org = new Org(orgs.size(), Org.Type.HEALER, b.id);
        org.openTick = hourToTick(p.kinds.hospital.openHour);
        org.closeTick = hourToTick(p.kinds.hospital.closeHour);
        for (int s = 0; s < p.kinds.hospital.slots; s++) {
            org.slots.add(new Org.Slot(org.id, "лекарь", p.kinds.hospital.wagePerHour, org.openTick, org.closeTick));
        }
        org.vacantSlots = org.slots.size();
        b.orgId = org.id;
        orgs.add(org);
        hospitalIds = appendId(hospitalIds, org.id);
        return org;
    }

    /** Current common price of bread (average over the municipal shops), or the starting price if there are none. */
    public double averageShopPrice() {
        if (shopIds.length == 0) return p.market.foodPriceStart;
        double sum = 0;
        for (int id : shopIds) sum += orgs.get(id).price;
        return sum / shopIds.length;
    }

    public void runDays(int days) {
        long end = tick + (long) days * ticksPerDay;
        while (tick < end) step();
    }

    public void runUntilDay(int day) {
        long end = (long) day * ticksPerDay;
        while (tick < end) step();
    }

    // =====================================================================
    // Tick
    // =====================================================================

    private double drawHarvestShock() {
        double sd = p.nature.harvestShockSd;
        if (sd <= 0) return 1.0;
        return 1.0 + clamp(rng.gaussian(0, sd), -0.35, 0.35);
    }

    /** Farm yield multiplier over the year: 1 + amplitude * cos(...), peak at harvest day, times the year's shock. */
    private double seasonMultiplier() {
        double dayOfYear = currentDay() % p.sim.daysPerYear;
        double season = p.nature.seasonAmplitude == 0 ? 1.0
                : 1.0 + p.nature.seasonAmplitude
                * Math.cos(2.0 * Math.PI * (dayOfYear - p.nature.seasonPeakDay) / p.sim.daysPerYear);
        return season * harvestShock;
    }

    public void step() {
        int tod = tickOfDay();
        seasonNow = seasonMultiplier() * (1.0 + weatherEffect(p.nature.yieldEffect));

        updateMarkets(tod);

        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (a.alive) {
                a.prevX = a.x;
                a.prevY = a.y;
                updateAgent(a, tod);
            }
        }

        if (tick % p.social.talkEveryTicks == 0) conversations();
        if (p.conflict.enabled && tick % Math.max(1, p.conflict.checkEveryTicks) == 0) conflictsStep();

        accumulateTickMetrics();

        tick++;

        if (tick % ticksPerDay == 0) endOfDay();
    }

    private void updateMarkets(int tod) {
        // --- wholesale: shops buy food from farms in batches, keeping a cash reserve for wages.
        //     Shops with the emptiest shelves get farm deliveries first, so a newly opened shop is not starved
        //     while older shops sit on full shelves.
        double wp = p.market.wholesalePrice;
        for (int oi = 0; oi < orgs.size(); oi++) orgs.get(oi).cashierPresent = false;
        int ns = shopIds.length;
        if (shopOrder.length < ns) shopOrder = new int[Math.max(4, ns)];
        for (int si = 0; si < ns; si++) shopOrder[si] = si;
        for (int a = 1; a < ns; a++) {
            int key = shopOrder[a];
            double keyStock = orgs.get(shopIds[key]).stock;
            int k = a - 1;
            while (k >= 0 && orgs.get(shopIds[shopOrder[k]]).stock > keyStock) {
                shopOrder[k + 1] = shopOrder[k];
                k--;
            }
            shopOrder[k + 1] = key;
        }
        for (int a = 0; a < ns; a++) {
            Org shop = orgs.get(shopIds[shopOrder[a]]);
            if (shop.stock >= p.market.restockHigh) continue;
            double unitPrice = wp;
            // a shop buys from the farm with the emptiest store first, so every farm (municipal and private hutors)
            // gets its fair share of sales and stocks level out across the town
            while (shop.stock < p.market.restockHigh) {
                Org best = null;
                for (int fi = 0; fi < farmIds.length; fi++) {
                    Org farm = orgs.get(farmIds[fi]);
                    if (farm.stock <= 1e-9) continue;
                    if (best == null || farm.stock < best.stock) best = farm;
                }
                if (best == null) break;
                double qty = Math.min(p.market.restockHigh - shop.stock, best.stock);
                if (qty <= 0) break;
                double cost = qty * unitPrice;
                shop.cash -= cost;   // state sector may run a deficit (negative cash = subsidy)
                best.cash += cost;
                shop.stock += qty;
                best.stock -= qty;
            }
        }

        // --- market-wide price discovery once per interval (common price for the municipal shops):
        //     stock cover in days of sales below target -> price up, above target -> price down
        int interval = p.market.priceAdjustIntervalTicks;
        if (interval > 0 && shopIds.length > 0 && tick > 0 && tick % interval == 0) {
            double sold = purchasedUnits - lastSoldAtAdjust;
            lastSoldAtAdjust = purchasedUnits;
            double days = interval / (double) ticksPerDay;
            double salesPerDay = sold / days;
            double totalStock = 0;
            for (int si = 0; si < shopIds.length; si++) totalStock += orgs.get(shopIds[si]).stock;
            double daysOfStock = totalStock / Math.max(1e-6, salesPerDay);
            double target = p.market.priceTargetDaysOfStock;
            double delta = clamp((target - daysOfStock) / target, -1.0, 1.0);
            double price = orgs.get(shopIds[0]).price * (1.0 + delta * p.market.priceAdjustRate);
            price = clamp(price, p.market.foodPriceMin, p.market.foodPriceMax);
            price = Math.round(price * 100.0) / 100.0;
            for (int si = 0; si < shopIds.length; si++) orgs.get(shopIds[si]).price = price;
        }
    }

    private void updateAgent(Agent a, int tod) {
        updateNeeds(a, tod);
        if (!a.alive) return;
        if (a.task.type == TaskType.NONE) decide(a, tod);
        processTask(a, tod);
    }

    private void updateNeeds(Agent a, int tod) {
        boolean sleeping = a.task.type == TaskType.SLEEP && a.task.phase == Task.DOING;
        double satDecay = p.needs.satietyDecayPerTick * (sleeping ? p.needs.sleepSatietyFactor : 1.0);
        if (a.age < p.population.workAge) satDecay *= p.needs.childConsumptionFactor;
        a.satiety -= satDecay;
        if (a.satiety < 0) a.satiety = 0;
        if (sleeping) {
            a.energy += p.needs.sleepRestorePerTick;
            if (a.energy > 100) a.energy = 100;
        } else {
            a.energy -= p.needs.energyDecayPerTick;
            if (a.energy < 0) a.energy = 0;
        }

        if (a.satiety <= 0) {
            a.health -= p.needs.starveDamagePerTick;
            if (!a.starvingFlag) {
                a.starvingFlag = true;
                a.remember(Mem.HUNGRY, 0, tick);
            }
        } else {
            a.starvingFlag = false;
            if (a.satiety > 50 && a.health < 100 && !a.sick) {
                a.health += p.needs.healPerTick;
                if (a.health > 100) a.health = 100;
            }
        }
        if (a.sick) {
            a.health -= p.health.sickHealthDrainPerTick;
            addGrievance(a, p.health.sickGrievancePerTick);
        }

        if (a.satiety < p.needs.hungryThreshold) {
            double k = 1.0 + (p.needs.hungryThreshold - a.satiety) / Math.max(1e-9, p.needs.hungryThreshold);
            addGrievance(a, p.needs.hungryGrievancePerTick * k);
        }

        if (!sleeping && a.energy < p.social.overworkEnergyThreshold) {
            addGrievance(a, p.social.overworkGrievancePerTick);
        }

        if (households.get(a.householdId).homeBuilding < 0) {
            addGrievance(a, p.social.homelessGrievancePerTick);
        }

        if (a.grievance > 0) {
            double d = Math.min(a.grievance, p.social.grievanceDecayPerTick);
            a.grievance -= d;
            if (a.blame == Blame.GOVERNMENT) {
                a.trust = Math.min(100, a.trust + d * p.social.trustGainPerGrievance);
            }
        }
        if (a.grievance < 10 && a.satiety > 50) {
            a.trust += (p.social.trustStartMean - a.trust) * p.social.trustBaselinePull;
        }

        if (a.health <= 0) {
            if (a.satiety > 0 && a.sick) illnessDeaths++;
            killAgent(a, a.satiety <= 0 ? DeathCause.STARVATION : DeathCause.OTHER);
        }
    }

    /** Daily illness step: recovery, immunity, and new cases (weather, hunger, age raise the risk). */
    private void healthStep() {
        if (!p.health.enabled) return;
        long sickTicks = Math.max(1L, (long) (p.health.sickDurationDays * ticksPerDay));
        long immuneTicks = (long) (p.health.immunityDays * ticksPerDay);
        Weather wth = weather;
        double weatherFactor = (wth == Weather.RAIN || wth == Weather.STORM || wth == Weather.SNOW || wth == Weather.FROST)
                ? p.health.badWeatherFactor : 1.0;
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (!a.alive) continue;
            if (a.sick) {
                if (tick >= a.sickUntilTick) {
                    a.sick = false;
                    a.immuneUntilTick = tick + immuneTicks;
                }
                continue;
            }
            if (tick < a.immuneUntilTick) continue;
            double risk = p.health.fallIllPerDay * weatherFactor;
            if (a.satiety < SICK_HUNGRY_SATIETY) risk *= p.health.hungryFactor;
            if (a.age < SICK_CHILD_AGE) risk *= p.health.childFactor;
            if (a.age > SICK_ELDER_AGE) risk *= p.health.elderFactor;
            if (a.rng.chance(risk)) {
                a.sick = true;
                a.sickUntilTick = tick + sickTicks;
                illnessCases++;
            }
        }
    }

    private void addGrievance(Agent a, double delta) {
        if (delta <= 0) return;
        double before = a.grievance;
        double after = before + delta;
        if (after > 100) after = 100;
        a.grievance = after;
        double actual = after - before;
        if (actual > 0 && a.blame == Blame.GOVERNMENT) {
            a.trust -= actual * p.social.trustLossPerGrievance;
            if (a.trust < 0) a.trust = 0;
        }
    }

    // =====================================================================
    // Task processing
    // =====================================================================

    private void processTask(Agent a, int tod) {
        Task t = a.task;
        switch (t.type) {
            case SLEEP -> processSleep(a, t, tod);
            case EAT -> processEat(a, t);
            case BUY -> processBuy(a, t);
            case WORK -> processWork(a, t, tod);
            case FIND_JOB -> processFindJob(a, t, tod);
            case IDLE -> processIdle(a, t);
            case STROLL -> processStroll(a, t);
            case SCHOOL -> processSchool(a, t, tod);
            case REGISTER -> processRegister(a, t, tod);
            case HEAL -> processHeal(a, t, tod);
            case RIOT -> processRiot(a, t, tod);
            default -> { }
        }
    }

    /**
     * An uprising: aggrieved residents gather on the square, grab loaves from the shops, brawl with loyalists and
     * wait for the council to yield or to send the militia. The task ends as soon as the uprising is over.
     */
    private void processRiot(Agent a, Task t, int tod) {
        if (!rioting) {
            finishTask(a);
            return;
        }
        if (t.phase == Task.MOVING) {
            a.placeId = -1;
            if (moveToward(a, t.tx, t.ty)) {
                t.phase = Task.DOING;
                t.timer = p.utility.idleTicks;
            }
        } else if (t.phase == Task.DOING) {
            wanderIdle(a, t);
            if (shopIds.length > 0 && a.rng.chance(p.unrest.riotLootChancePerTick)) {
                Org shop = orgs.get(shopIds[a.rng.nextInt(shopIds.length)]);
                if (shop.stock >= 1.0) {
                    shop.stock -= 1.0; // the loaf moves from the shelf into the rioter's family stock
                    households.get(a.householdId).food += 1.0;
                    riotLooted++;
                }
            }
            if (fightsToday < p.conflict.maxFightsPerDay && a.rng.chance(p.unrest.riotBrawlChancePerTick)) {
                Agent other = findBrawlTarget(a);
                if (other != null) fight(a, other, DeathCause.RIOT);
            }
            t.timer--;
            if (t.timer <= 0) finishTask(a);
        }
    }

    /** A schoolchild walks to school, waits for the opening and learns while a teacher is on duty. */
    private void processSchool(Agent a, Task t, int tod) {
        Org school = orgs.get(t.orgId);
        Building b = buildings.get(school.buildingId);
        if (t.phase == Task.MOVING) {
            a.placeId = -1;
            if (moveToward(a, b.centerX(), b.centerY())) {
                t.phase = Task.DOING;
                a.placeId = school.buildingId;
            }
            return;
        }
        if (t.phase != Task.DOING) return;
        if (tod >= school.closeTick) { finishTask(a); return; }
        if (tod < school.openTick) return; // waits at school for the lessons to start
        Agent teacher = onDutyStaff(school);
        if (teacher != null) {
            double tSkill = 0.6 + 0.4 * clamp01(teacher.knowledge / 100.0);
            double pSkill = 0.6 + 0.4 * a.intellect;
            a.knowledge = Math.min(100, a.knowledge + p.population.schoolLearnPerTick * tSkill * pSkill);
            double rate = p.population.teacherBeliefInfluence;
            a.eqAxis = clampNeg1To1(a.eqAxis + rate * (teacher.eqAxis - a.eqAxis));
            a.orderAxis = clampNeg1To1(a.orderAxis + rate * (teacher.orderAxis - a.orderAxis));
            a.tradAxis = clampNeg1To1(a.tradAxis + rate * (teacher.tradAxis - a.tradAxis));
            schoolTicks++;
        }
    }

    /** An adult comes to the town hall; while a clerk is on duty he pays the fee and becomes a citizen. */
    private void processRegister(Agent a, Task t, int tod) {
        Org hall = orgs.get(t.orgId);
        Building b = buildings.get(hall.buildingId);
        Household hh = households.get(a.householdId);
        if (t.phase == Task.MOVING) {
            a.placeId = -1;
            if (moveToward(a, b.centerX(), b.centerY())) {
                if (tod < hall.openTick || tod >= hall.closeTick || !staffOnDuty(hall)
                        || hh.money < p.population.registrationFee) {
                    finishTask(a);
                    return;
                }
                hh.money -= p.population.registrationFee;
                treasury += p.population.registrationFee;
                a.placeId = hall.buildingId;
                t.phase = Task.DOING;
                t.timer = p.population.registrationTicks;
            }
            return;
        }
        if (t.phase == Task.DOING) {
            t.timer--;
            if (t.timer <= 0) {
                if (staffOnDuty(hall)) {
                    a.citizen = true;
                    registrations++;
                    a.remember(Mem.REGISTERED, 0, tick);
                    a.grievance = Math.max(0, a.grievance - 2.0);
                }
                finishTask(a);
            }
        }
    }

    /** A sick resident goes to the hospital; while a doctor is on duty he pays the fee and is treated. */
    private void processHeal(Agent a, Task t, int tod) {
        Org hosp = orgs.get(t.orgId);
        Building b = buildings.get(hosp.buildingId);
        Household hh = households.get(a.householdId);
        if (t.phase == Task.MOVING) {
            a.placeId = -1;
            if (moveToward(a, b.centerX(), b.centerY())) {
                if (!a.sick || tod < hosp.openTick || tod >= hosp.closeTick || !staffOnDuty(hosp)
                        || hh.money < p.kinds.hospital.fee) {
                    finishTask(a);
                    return;
                }
                hh.money -= p.kinds.hospital.fee;
                hosp.cash += p.kinds.hospital.fee;
                treatmentFees += p.kinds.hospital.fee;
                a.placeId = hosp.buildingId;
                t.phase = Task.DOING;
                t.timer = Math.max(1, p.kinds.hospital.serviceTicks);
            }
            return;
        }
        if (t.phase == Task.DOING) {
            t.timer--;
            if (t.timer <= 0) {
                if (a.sick && staffOnDuty(hosp)) {
                    a.sick = false;
                    a.immuneUntilTick = tick + (long) (p.health.immunityDays * ticksPerDay);
                    a.health = Math.min(100.0, a.health + p.kinds.hospital.restore);
                    a.grievance = Math.max(0.0, a.grievance - 3.0);
                    a.remember(Mem.HEALED, 0, tick);
                    healedCases++;
                }
                finishTask(a);
            }
        }
    }

    private boolean moveToward(Agent a, double tx, double ty) {
        double dx = tx - a.x;
        double dy = ty - a.y;
        double d2 = dx * dx + dy * dy;
        double step = p.sim.walkCellsPerTick * terrainSpeedAt(a.x, a.y);
        double oldX = a.x, oldY = a.y;
        if (d2 <= step * step) {
            a.x = tx;
            a.y = ty;
            stampWear(oldX, oldY, tx, ty);
            return true;
        }
        double inv = step / Math.sqrt(d2);
        a.x += dx * inv;
        a.y += dy * inv;
        stampWear(oldX, oldY, a.x, a.y);
        return false;
    }

    /** Walking speed on a cell: worn paths speed you up, the stream slows you down. */
    private double terrainSpeedAt(double x, double y) {
        int cx = (int) Math.floor(x), cy = (int) Math.floor(y);
        if (cx < 0 || cy < 0 || cx >= mapSize || cy >= mapSize) return 1.0;
        int idx = cy * mapSize + cx;
        double f = 1.0;
        if (p.sim.roadWear > 0) {
            f += p.sim.pathSpeedBonus * clamp(wear[idx] / p.sim.roadWear, 0.0, 1.0);
        }
        if (street[idx]) f += p.sim.streetSpeedBonus;
        if (paved[idx]) f += p.expansion.roadSpeedBonus;
        if (water[idx]) f *= p.sim.waterSpeedFactor;
        int wi = weather.ordinal();
        if (wi < p.nature.walkFactor.length) f *= p.nature.walkFactor[wi];
        return f;
    }

    /** Every footstep wears the ground a little: the busiest routes turn into visible dirt paths. */
    private void stampWear(double x0, double y0, double x1, double y1) {
        double amount = p.sim.pathWearPerTick;
        if (amount <= 0) return;
        // a longer step crosses several cells: sample the route about once per cell so trails stay continuous
        double dist = Math.sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0));
        int samples = Math.max(2, (int) Math.ceil(dist) + 1);
        float share = (float) (amount / samples);
        for (int k = 0; k < samples; k++) {
            double t = k / (double) (samples - 1);
            int cx = (int) Math.floor(x0 + (x1 - x0) * t);
            int cy = (int) Math.floor(y0 + (y1 - y0) * t);
            if (cx >= 0 && cy >= 0 && cx < mapSize && cy < mapSize) {
                int idx = cy * mapSize + cx;
                if (!water[idx]) wear[idx] += share;
            }
        }
    }

    private void finishTask(Agent a) {
        a.task.reset();
        a.placeId = -1;
    }

    private void processSleep(Agent a, Task t, int tod) {
        int home = households.get(a.householdId).homeBuilding;
        if (home < 0) {
            // no roof: sleeps rough right where he is
            if (t.phase == Task.MOVING) {
                t.phase = Task.DOING;
                a.placeId = -1;
            } else if (a.energy >= p.needs.sleepWakeEnergy && !isNightFor(a, tod)) {
                finishTask(a);
            }
            return;
        }
        Building b = buildings.get(home);
        if (t.phase == Task.MOVING) {
            a.placeId = -1;
            if (moveToward(a, b.centerX(), b.centerY())) {
                t.phase = Task.DOING;
                a.placeId = home;
            }
        } else if (t.phase == Task.DOING) {
            if (a.energy >= p.needs.sleepWakeEnergy && !isNightFor(a, tod)) {
                finishTask(a);
            }
        }
    }

    private void processEat(Agent a, Task t) {
        Household hh = households.get(a.householdId);
        int homeId = hh.homeBuilding;
        if (homeId < 0) {
            // homeless: eats from the family stock right where he is
            if (t.phase == Task.MOVING) {
                if (hh.food >= 1.0) {
                    hh.food -= 1.0;
                    consumedFood += 1.0;
                    t.phase = Task.DOING;
                    t.timer = p.needs.eatTicks;
                    a.placeId = -1;
                } else {
                    finishTask(a);
                }
            } else if (t.phase == Task.DOING) {
                t.timer--;
                if (t.timer <= 0) {
                    a.satiety = Math.min(100, a.satiety + p.needs.mealSatiety);
                    meals++;
                    a.remember(Mem.ATE, 0, tick);
                    finishTask(a);
                }
            }
            return;
        }
        Building b = buildings.get(homeId);
        if (t.phase == Task.MOVING) {
            a.placeId = -1;
            if (moveToward(a, b.centerX(), b.centerY())) {
                if (hh.food >= 1.0) {
                    hh.food -= 1.0;
                    consumedFood += 1.0;
                    t.phase = Task.DOING;
                    t.timer = p.needs.eatTicks;
                    a.placeId = homeId;
                } else {
                    finishTask(a);
                }
            }
        } else if (t.phase == Task.DOING) {
            t.timer--;
            if (t.timer <= 0) {
                a.satiety = Math.min(100, a.satiety + p.needs.mealSatiety);
                meals++;
                a.remember(Mem.ATE, 0, tick);
                finishTask(a);
            }
        }
    }

    /** How many ticks a buyer is ready to stand in the queue: wilful people wait longer. */
    private int patienceFor(Agent a) {
        var m = p.market;
        return (int) Math.max(1, Math.round(m.queuePatienceTicks * (1.0 - m.queuePatienceSpread / 2.0 + m.queuePatienceSpread * a.will)));
    }

    private void processBuy(Agent a, Task t) {
        Org shop = orgs.get(t.orgId);
        Building b = buildings.get(shop.buildingId);
        if (t.phase == Task.MOVING) {
            a.placeId = -1;
            if (moveToward(a, b.centerX(), b.centerY())) {
                if (shop.stock < 1.0) {
                    stockouts++;
                    addGrievance(a, p.social.grievanceStockout);
                    a.remember(Mem.EMPTY_SHELF, 0, tick);
                    finishTask(a);
                } else {
                    shop.queue.addLast(a.id);
                    a.inQueue = true;
                    a.placeId = shop.buildingId;
                    t.phase = Task.WAITING;
                    t.patience = patienceFor(a);
                }
            }
        } else if (t.phase == Task.WAITING) {
            t.patience--;
            if (t.patience <= 0) {
                if (shop.queue.remove(a.id)) {
                    a.inQueue = false;
                    giveups++;
                    addGrievance(a, p.social.grievanceGiveUp);
                    a.remember(Mem.GAVE_UP_QUEUE, 0, tick);
                    finishTask(a);
                }
            }
        }
        // IN_SERVICE: completed by the cashier in completeSale()
    }

    private void processWork(Agent a, Task t, int tod) {
        Org org = orgs.get(t.orgId);
        Building b = buildings.get(org.buildingId);
        int shiftStart;
        int shiftEnd;
        if (a.jobSlot >= 0 && a.jobSlot < org.slots.size()) {
            Org.Slot slot = org.slots.get(a.jobSlot);
            shiftStart = slot.shiftStartTick;
            shiftEnd = slot.shiftEndTick;
        } else {
            shiftStart = org.openTick;
            shiftEnd = org.closeTick;
        }

        if (t.phase == Task.MOVING) {
            a.placeId = -1;
            if (moveToward(a, b.centerX(), b.centerY())) {
                if (tod >= shiftEnd) {
                    finishTask(a);
                    return;
                }
                t.phase = Task.DOING;
                a.placeId = org.buildingId;
            }
            return;
        }
        if (t.phase != Task.DOING) return;

        boolean isShop = org.type == Org.Type.SHOP;

        // after the shift: farm workers leave at once, cashiers first finish the customer in hand
        if (tod >= shiftEnd && !(isShop && a.servingBuyerId >= 0)) {
            finishTask(a);
            return;
        }

        if (tod >= shiftStart) {
            if (isShop) {
                // customers are served only while the shop is open (cashiers may shop before/after shift)
                if (tod >= org.openTick && tod < org.closeTick) {
                    org.cashierPresent = true;
                    double sf = 0.5 * (a.knowledge / 100.0) + 0.5 * (a.influence / 100.0);
                    double speed = p.kinds.shop.skillBase + p.kinds.shop.skillSlope * sf;
                    double budget = minutesPerTick * speed;
                    double cost = p.kinds.shop.serviceMinutes;
                    if (a.servingBuyerId < 0) pickNextBuyer(org, a);
                    while (a.servingBuyerId >= 0 && budget >= cost) {
                        budget -= cost;
                        completeSale(org, a);
                        if (tod >= org.closeTick) break; // do not take new customers after closing
                        pickNextBuyer(org, a);
                    }
                }
                payWage(org, a, p.kinds.shop.wagePerHour * hoursPerTick);
                double gain = p.market.skillGainPerHour * hoursPerTick;
                a.knowledge = Math.min(100, a.knowledge + gain * 0.5);
                a.influence = Math.min(100, a.influence + gain * 0.5);
                a.craft = Math.min(100, a.craft + gain * 0.2);
            } else if (org.type == Org.Type.FARM) {
                if (tod >= org.openTick) {
                    double sf = p.kinds.farm.skillBase + p.kinds.farm.skillSlope * clamp01(a.craft / 100.0);
                    double produce = p.kinds.farm.yieldPerWorkerHour * hoursPerTick * sf * seasonNow;
                    org.stock += produce;
                    producedFood += produce;
                    double farmWage = a.jobSlot >= 0 && a.jobSlot < org.slots.size()
                            ? org.slots.get(a.jobSlot).wagePerHour : p.kinds.farm.wagePerHour;
                    payWage(org, a, farmWage * hoursPerTick);
                    a.craft = Math.min(100, a.craft + p.market.skillGainPerHour * hoursPerTick);
                }
            } else if (org.type == Org.Type.BUILDER) {
                // builders' brigade: raises the site it is attached to, paid from the site's municipal cash
                if (tod >= org.openTick) {
                    Building site = buildings.get(org.buildingId);
                    if (site.type != Building.Type.CONSTRUCTION) {
                        finishTask(a);
                        return;
                    }
                    org.cashierPresent = true;
                    payWage(org, a, p.kinds.builders.wagePerHour * hoursPerTick);
                    double speed = p.kinds.builders.skillBase
                            + p.kinds.builders.skillSlope * clamp01(a.craft / 100.0);
                    site.progress += (speed * hoursPerTick) / Math.max(1e-9, site.workHours(p));
                    double gain = p.market.skillGainPerHour * hoursPerTick;
                    a.craft = Math.min(100, a.craft + gain);
                    a.knowledge = Math.min(100, a.knowledge + gain * 0.25);
                    if (site.progress >= 1.0) completeSite(site);
                }
            } else {
                // SCHOOL teachers, ADMIN clerks and HEALER doctors: on duty, paid, slowly grow their skills
                if (tod >= org.openTick) {
                    org.cashierPresent = true;
                    double w = org.slots.get(a.jobSlot).wagePerHour * hoursPerTick;
                    payWage(org, a, w);
                    double gain = p.market.skillGainPerHour * hoursPerTick;
                    if (org.type == Org.Type.SCHOOL || org.type == Org.Type.HEALER) {
                        a.knowledge = Math.min(100, a.knowledge + gain);
                        a.influence = Math.min(100, a.influence + gain * 0.5);
                    } else {
                        a.influence = Math.min(100, a.influence + gain);
                        a.knowledge = Math.min(100, a.knowledge + gain * 0.5);
                    }
                }
            }
        }

        if (tod >= shiftEnd && !(isShop && a.servingBuyerId >= 0)) finishTask(a);
    }

    /** Is at least one employee of this organization on duty right now (independent of the agent iteration order)? */
    private boolean staffOnDuty(Org org) {
        for (int k = 0; k < org.slots.size(); k++) {
            Org.Slot sl = org.slots.get(k);
            if (sl.workerId < 0) continue;
            Agent w = agents.get(sl.workerId);
            if (w.alive && w.task.type == TaskType.WORK && w.task.orgId == org.id && w.task.phase == Task.DOING) return true;
        }
        return false;
    }

    private Agent onDutyStaff(Org org) {
        for (int k = 0; k < org.slots.size(); k++) {
            Org.Slot sl = org.slots.get(k);
            if (sl.workerId < 0) continue;
            Agent w = agents.get(sl.workerId);
            if (w.alive && w.task.type == TaskType.WORK && w.task.orgId == org.id && w.task.phase == Task.DOING) return w;
        }
        return null;
    }

    private void payWage(Org org, Agent a, double amount) {
        // Wages are paid in full: income tax goes to the treasury, the rest to the household.
        // A negative organization balance is settled with the treasury at the end of the day.
        // In austerity (sekvestr) public servants (teachers, clerks, doctors, builders) get only a part of their pay.
        double paid = amount;
        if (sekvestr && org.ownerHouseholdId == Org.STATE_OWNER
                && (org.type == Org.Type.SCHOOL || org.type == Org.Type.ADMIN || org.type == Org.Type.HEALER
                || org.type == Org.Type.BUILDER)) {
            paid = amount * p.fiscal.sekvestrWageFactor;
        }
        double tax = paid * effectiveTaxRate;
        Household hh = households.get(a.householdId);
        org.cash -= paid;
        hh.money += paid - tax;
        treasury += tax;
        taxesCollected += tax;
    }

    private void pickNextBuyer(Org org, Agent cashier) {
        while (!org.queue.isEmpty()) {
            int bid = org.queue.pollFirst();
            Agent buyer = agents.get(bid);
            if (buyer.alive && buyer.task.type == TaskType.BUY && buyer.task.phase == Task.WAITING) {
                buyer.task.phase = Task.IN_SERVICE;
                buyer.task.cashierId = cashier.id;
                cashier.servingBuyerId = bid;
                return;
            }
        }
    }

    private void completeSale(Org org, Agent cashier) {
        int bid = cashier.servingBuyerId;
        cashier.servingBuyerId = -1;
        if (bid < 0) return;
        Agent buyer = agents.get(bid);
        buyer.inQueue = false;
        buyer.task.cashierId = -1;
        if (!buyer.alive || buyer.task.type != TaskType.BUY) return;

        Household hh = households.get(buyer.householdId);
        int want = buyer.task.qty;
        // the purse is respected exactly: rounding of money / price must never buy a unit the family cannot pay for
        int affordable = (int) Math.floor(hh.money / org.price);
        while (affordable > 0 && affordable * org.price > hh.money) affordable--;
        int avail = (int) Math.floor(org.stock + 1e-9);
        int qty = Math.min(want, Math.min(affordable, avail));
        if (qty <= 0) {
            if (avail <= 0) {
                stockouts++;
                addGrievance(buyer, p.social.grievanceStockout);
            } else {
                addGrievance(buyer, p.social.grievanceCantAfford);
            }
            finishTask(buyer);
            return;
        }
        double cost = qty * org.price;
        hh.money -= cost;
        if (hh.money < 0) hh.money = 0;
        org.cash += cost;
        org.stock -= qty;
        if (org.stock < 0) org.stock = 0;
        hh.food += qty;
        purchases++;
        purchasedUnits += qty;
        buyer.remember(Mem.BOUGHT, qty, tick);

        // price shock: paying more than the buyer got used to makes him aggrieved, then he adapts
        double expected = buyer.expectedPrice;
        if (expected > 0.01) {
            double shock = (org.price - expected) / expected;
            if (shock > 0) addGrievance(buyer, p.social.priceShockGrievance * shock * 10.0);
        }
        buyer.expectedPrice = expected + (org.price - expected) * p.social.priceExpectationAdapt;

        finishTask(buyer);
    }

    private void processFindJob(Agent a, Task t, int tod) {
        Org org = orgs.get(t.orgId);
        Building b = buildings.get(org.buildingId);
        if (t.phase == Task.MOVING) {
            a.placeId = -1;
            if (moveToward(a, b.centerX(), b.centerY())) {
                a.placeId = org.buildingId;
                int slot = -1;
                for (int i = 0; i < org.slots.size(); i++) {
                    Org.Slot sl = org.slots.get(i);
                    if (sl.workerId < 0 && tod < sl.shiftEndTick) {
                        slot = i;
                        break;
                    }
                }
                if (slot >= 0) {
                    unassignJob(a);
                    assignJob(a, org, slot);
                    hires++;
                    a.remember(Mem.GOT_JOB, 0, tick);
                }
                finishTask(a);
            }
        }
    }

    /** A stroll: walk to the chosen pleasant spot (square or tree) and linger there in the open air. */
    private void processStroll(Agent a, Task t) {
        if (t.phase == Task.MOVING) {
            a.placeId = -1;
            if (moveToward(a, t.tx, t.ty)) {
                t.phase = Task.DOING;
                t.timer = p.utility.idleTicks;
            }
        } else if (t.phase == Task.DOING) {
            wanderIdle(a, t);
            t.timer--;
            if (t.timer <= 0) finishTask(a);
        }
    }

    /** Resting at home (or where a homeless person sits): idle for a while, fidgeting around the anchor. */
    private void processIdle(Agent a, Task t) {
        int home = households.get(a.householdId).homeBuilding;
        if (home < 0) {
            // homeless: rests where he is
            if (t.phase == Task.MOVING) {
                t.phase = Task.DOING;
                t.timer = p.utility.idleTicks;
                a.placeId = -1;
            } else if (t.phase == Task.DOING) {
                wanderIdle(a, t);
                t.timer--;
                if (t.timer <= 0) finishTask(a);
            }
            return;
        }
        Building b = buildings.get(home);
        if (t.phase == Task.MOVING) {
            a.placeId = -1;
            if (moveToward(a, b.centerX(), b.centerY())) {
                t.phase = Task.DOING;
                t.timer = p.utility.idleTicks;
                a.placeId = home;
            }
        } else if (t.phase == Task.DOING) {
            wanderIdle(a, t);
            t.timer--;
            if (t.timer <= 0) finishTask(a);
        }
    }

    /**
     * Everyday fidgeting: while resting, a resident now and then picks a tiny new spot around the anchor
     * (home centre or the place where a homeless person sits) and shuffles there. General random walk rule.
     */
    private void wanderIdle(Agent a, Task t) {
        if (p.sim.wanderRadius <= 0 || p.sim.wanderChancePerTick <= 0) return;
        if (!a.rng.chance(p.sim.wanderChancePerTick)) return;
        double ang = a.rng.range(0.0, Math.PI * 2.0);
        double rad = a.rng.range(0.25, 1.0) * p.sim.wanderRadius;
        moveToward(a, t.tx + Math.cos(ang) * rad, t.ty + Math.sin(ang) * rad);
    }

    private void assignJob(Agent a, Org org, int slotIdx) {
        if (a.jobOrg >= 0) return;
        Org.Slot slot = org.slots.get(slotIdx);
        slot.workerId = a.id;
        org.vacantSlots = Math.max(0, org.vacantSlots - 1);
        a.jobOrg = org.id;
        a.jobSlot = slotIdx;
    }

    private void unassignJob(Agent a) {
        if (a.jobOrg < 0) return;
        Org old = orgs.get(a.jobOrg);
        if (a.jobSlot >= 0 && a.jobSlot < old.slots.size()) {
            Org.Slot sl = old.slots.get(a.jobSlot);
            if (sl.workerId == a.id) {
                sl.workerId = -1;
                old.vacantSlots++;
            }
        }
        a.jobOrg = -1;
        a.jobSlot = -1;
    }

    /** Best wage among vacant slots of the org whose shift is open now; -1 if none. O(1) for farms. */
    private double bestVacantWage(Org org, int tod, int leadTicks) {
        if (org.vacantSlots <= 0) return -1;
        if (org.type == Org.Type.FARM || org.type == Org.Type.BUILDER) {
            Org.Slot s0 = org.slots.get(0);
            if (tod < s0.shiftStartTick - leadTicks || tod >= s0.shiftEndTick) return -1;
            return s0.wagePerHour;
        }
        double best = -1;
        for (int k = 0; k < org.slots.size(); k++) {
            Org.Slot sl = org.slots.get(k);
            if (sl.workerId >= 0) continue;
            if (tod < sl.shiftStartTick - leadTicks || tod >= sl.shiftEndTick) continue;
            if (sl.wagePerHour > best) best = sl.wagePerHour;
        }
        return best;
    }

    // =====================================================================
    // Decision making (utility based, no schedules)
    // =====================================================================

    /** Only registered citizens (or minors of working age) may take a formal job. */
    private boolean canTakeJob(Agent a) {
        return a.citizen || a.age < p.population.adultAge;
    }

    /** Nearest open organization of the given list (schools, hospitals, town halls may be several now). */
    private Org nearestOpenOrg(int[] orgIds, double x, double y, int tod, boolean needDuty) {
        Org best = null;
        double bestD = Double.MAX_VALUE;
        for (int k = 0; k < orgIds.length; k++) {
            Org o = orgs.get(orgIds[k]);
            if (!o.isOpen(tod)) continue;
            if (needDuty && !staffOnDuty(o)) continue;
            Building b = buildings.get(o.buildingId);
            double dx = b.centerX() - x, dy = b.centerY() - y;
            double d = dx * dx + dy * dy;
            if (d < bestD) { bestD = d; best = o; }
        }
        return best;
    }

    /** How pleasant the home surroundings are, 0..1: the comfort of a lit and/or green home (0.2 without a home). */
    private double homeAmenity(Agent a) {
        Household hh = households.get(a.householdId);
        if (hh.homeBuilding < 0) return HOMELESS_AMENITY;
        return comfortOf(buildings.get(hh.homeBuilding));
    }

    /**
     * A pleasant spot for a stroll: under a grown tree nearby (most strolls if any exists) or on the paved square
     * around the flowerbed. Randomised per stroll so people spread around instead of standing on one point.
     */
    private double[] pickStrollSpot(Agent a) {
        double mature = p.town.treeMatureGrowth;
        double bestD = Double.MAX_VALUE;
        Building tree = null;
        for (int i = 0; i < buildings.size(); i++) {
            Building b = buildings.get(i);
            if (b.type != Building.Type.TREE || b.growth < mature) continue;
            double dx = b.centerX() - a.x, dy = b.centerY() - a.y;
            double d = dx * dx + dy * dy;
            if (d < bestD) { bestD = d; tree = b; }
        }
        if (tree != null && a.rng.chance(STROLL_TREE_CHANCE)) {
            double ang = a.rng.range(0.0, Math.PI * 2.0);
            double rad = a.rng.range(STROLL_TREE_RADIUS_MIN, STROLL_TREE_RADIUS_MAX);
            return new double[]{tree.x + 0.5 + Math.cos(ang) * rad, tree.y + 0.5 + Math.sin(ang) * rad};
        }
        double ang = a.rng.range(0.0, Math.PI * 2.0);
        double rad = a.rng.range(STROLL_SQUARE_RADIUS_MIN, STROLL_SQUARE_RADIUS_MAX);
        return new double[]{mapSize / 2 + 0.5 + Math.cos(ang) * rad, mapSize / 2 + 0.5 + Math.sin(ang) * rad};
    }

    private void decide(Agent a, int tod) {
        Choice c = this.choice;
        c.reset();
        Household hh = households.get(a.householdId);
        int homeId = hh.homeBuilding;
        double homeX, homeY;
        if (homeId >= 0) {
            Building home = buildings.get(homeId);
            homeX = home.centerX();
            homeY = home.centerY();
        } else {
            // homeless: sleeps, eats and idles right where he is
            homeX = a.x;
            homeY = a.y;
        }
        double noise = p.sim.decisionNoise;
        double needMoney = clamp((p.utility.desiredMoney - hh.money) / p.utility.desiredMoney, 0, 1) * 100.0;
        boolean workingAge = a.age >= p.population.workAge;
        boolean night = isNightFor(a, tod);
        int lead = workLeadTicks(a);

        // --- SLEEP (at night, or during the day only when really exhausted; the ill rest at home to recover)
        double sickPenalty = a.sick ? p.health.sickWorkPenalty : 0.0;
        if (night || a.energy < p.utility.sleepMinEnergy || a.sick) {
            double sleepScore = p.utility.wSleep * (100.0 - a.energy) + (night ? p.utility.nightSleepBonus : 0.0)
                    + (a.sick ? p.health.sickRestBonus : 0.0);
            c.offer(a.rng, noise, TaskType.SLEEP, -1, homeX, homeY, 0, 0, 0, sleepScore);
        }

        // --- EAT at home
        if (hh.food >= 1.0 && a.satiety < p.utility.eatMaxSatiety) {
            double s = p.utility.wEat * (100.0 - a.satiety)
                    + p.utility.wEatHungerBonus * (p.utility.eatMaxSatiety - a.satiety)
                    + (a.satiety < p.needs.hungryThreshold ? p.utility.urgentEatBonus : 0.0);
            c.offer(a.rng, noise, TaskType.EAT, -1, homeX, homeY, 0, 0, 0, s);
        }

        // --- SCHOOL: children go to the nearest school that is still open for lessons
        if (!workingAge && a.age >= p.population.schoolAgeMin && a.age < p.population.workAge
                && schoolIds.length > 0 && a.energy > p.utility.minWorkEnergy) {
            Org school = null;
            double bestD = Double.MAX_VALUE;
            for (int si = 0; si < schoolIds.length; si++) {
                Org sc = orgs.get(schoolIds[si]);
                if (!(tod >= sc.openTick - lead && tod < sc.closeTick)) continue;
                Building sb = buildings.get(sc.buildingId);
                double dx = sb.centerX() - a.x, dy = sb.centerY() - a.y;
                double d = dx * dx + dy * dy;
                if (d < bestD) { bestD = d; school = sc; }
            }
            if (school != null) {
                Building sb = buildings.get(school.buildingId);
                c.offer(a.rng, noise, TaskType.SCHOOL, school.id, sb.centerX(), sb.centerY(), 0, 0, 0,
                        p.utility.schoolDesire - sickPenalty);
            }
        }

        // --- REGISTER: adults without a citizen stamp go to the nearest open town hall
        if (a.age >= p.population.adultAge && !a.citizen && townHallIds.length > 0 && a.energy > p.utility.minWorkEnergy
                && hh.money >= p.population.registrationFee) {
            Org hall = nearestOpenOrg(townHallIds, a.x, a.y, tod, false);
            if (hall != null) {
                double s = p.utility.registerDesire + (a.jobOrg < 0 ? REGISTER_UNEMPLOYED_BONUS : 0.0) - sickPenalty;
                Building hb = buildings.get(hall.buildingId);
                c.offer(a.rng, noise, TaskType.REGISTER, hall.id, hb.centerX(), hb.centerY(), 0, 0, 0, s);
            }
        }

        // --- HEAL: a sick resident with money goes to the nearest hospital with a doctor on duty
        if (a.sick && hospitalIds.length > 0 && a.energy > p.utility.minWorkEnergy && hh.money >= p.kinds.hospital.fee) {
            Org hosp = nearestOpenOrg(hospitalIds, a.x, a.y, tod, true);
            if (hosp != null) {
                double s = p.utility.healDesire + (a.health < HEAL_LOW_HEALTH ? HEAL_LOW_HEALTH_BONUS : 0.0);
                Building hb = buildings.get(hosp.buildingId);
                c.offer(a.rng, noise, TaskType.HEAL, hosp.id, hb.centerX(), hb.centerY(), 0, 0, 0, s);
            }
        }

        // --- BUY food in an open shop
        if (workingAge && (a.satiety < p.utility.eatMaxSatiety || hh.food < p.utility.targetFoodStock)) {
            int bestShop = -1;
            int bestQty = 0;
            double bestPrice = 0;
            double bestShopScore = -Double.MAX_VALUE;
            double bestDist = 0;
            for (int si = 0; si < shopIds.length; si++) {
                Org shop = orgs.get(shopIds[si]);
                if (!shop.isOpen(tod)) continue;
                if (shop.stock < 1.0) continue;
                double price = shop.price;
                if (hh.money < price) continue;
                int want = (int) Math.ceil(p.utility.targetFoodStock - hh.food);
                if (want < 1) want = 1;
                if (want > p.sim.maxBuyQty) want = p.sim.maxBuyQty;
                int afford = (int) Math.floor(hh.money / price + 1e-9);
                int avail = (int) Math.floor(shop.stock + 1e-9);
                int qty = Math.min(want, Math.min(afford, avail));
                if (qty < 1) continue;
                Building sb = buildings.get(shop.buildingId);
                double ddx = sb.centerX() - a.x, ddy = sb.centerY() - a.y;
                double dist = Math.sqrt(ddx * ddx + ddy * ddy);
                double shopScore = -(price * qty) * p.utility.wPriceAversion * PRICE_AVERSION_SCALE
                        / Math.max(PRICE_AVERSION_FLOOR, hh.money)
                        - p.utility.wDistance * dist
                        - p.utility.wQueue * shop.queue.size();
                if (shopScore > bestShopScore) {
                    bestShopScore = shopScore;
                    bestShop = shop.id;
                    bestQty = qty;
                    bestPrice = price;
                    bestDist = dist;
                }
            }
            if (bestShop >= 0) {
                double needFactor = hh.food >= 1.0 ? p.utility.buyWhenStockedFactor : 1.0;
                double s = p.utility.wEat * (100.0 - a.satiety) * needFactor
                        + p.utility.wFoodStock * Math.max(0.0, p.utility.targetFoodStock - hh.food)
                        + bestShopScore;
                Building sb = buildings.get(orgs.get(bestShop).buildingId);
                c.offer(a.rng, noise, TaskType.BUY, bestShop, sb.centerX(), sb.centerY(), bestQty, bestPrice, 0, s);
            }
        }

        // --- WORK at the current job
        if (a.jobOrg >= 0) {
            Org org = orgs.get(a.jobOrg);
            int shStart, shEnd;
            if (a.jobSlot >= 0 && a.jobSlot < org.slots.size()) {
                Org.Slot sl = org.slots.get(a.jobSlot);
                shStart = sl.shiftStartTick;
                shEnd = sl.shiftEndTick;
            } else {
                shStart = org.openTick;
                shEnd = org.closeTick;
            }
            if (tod >= shStart - lead && tod < shEnd && a.energy > p.utility.minWorkEnergy) {
                double s = p.utility.wWork * needMoney + p.utility.workShiftBonus - sickPenalty;
                if (hh.food < 1.0) s += p.utility.wWork * WORK_HUNGRY_BONUS;
                Building wb = buildings.get(org.buildingId);
                c.offer(a.rng, noise, TaskType.WORK, org.id, wb.centerX(), wb.centerY(), 0, 0, 0, s);
            }
            // a better-paid vacant slot elsewhere (even in another shift) may lure the worker away
            if (workingAge && canTakeJob(a) && a.energy > p.utility.minWorkEnergy) {
                double curWage = org.slots.get(a.jobSlot).wagePerHour;
                int offerOrg = -1;
                double offerWage = curWage + p.utility.jobSwitchWageMargin;
                for (int oi = 0; oi < orgs.size(); oi++) {
                    Org other = orgs.get(oi);
                    if (other.id == org.id || other.vacantSlots <= 0) continue;
                    double bestW = bestVacantWage(other, tod, lead);
                    if (bestW < 0) continue;
                    Building ob = buildings.get(other.buildingId);
                    double dx = ob.centerX() - a.x, dy = ob.centerY() - a.y;
                    double score = bestW - SWITCH_DISTANCE_WEIGHT * Math.sqrt(dx * dx + dy * dy);
                    if (score > offerWage) { offerWage = score; offerOrg = other.id; }
                }
                if (offerOrg >= 0) {
                    double diff = Math.max(0, offerWage - curWage);
                    double s2 = p.utility.wWork * needMoney + p.utility.workShiftBonus + p.utility.jobSwitchBonus
                            + diff * p.utility.jobSwitchWagePull - sickPenalty;
                    Building ob = buildings.get(orgs.get(offerOrg).buildingId);
                    c.offer(a.rng, noise, TaskType.FIND_JOB, offerOrg, ob.centerX(), ob.centerY(), 0, 0, 0, s2);
                }
            }
        } else if (workingAge && canTakeJob(a) && a.energy > p.utility.minWorkEnergy) {
            // --- FIND A JOB: pick the best vacant slot whose shift we could still join
            int bestOrg = -1;
            double bestUtility = -Double.MAX_VALUE;
            for (int oi = 0; oi < orgs.size(); oi++) {
                Org org = orgs.get(oi);
                double bestSlotWage = bestVacantWage(org, tod, lead);
                if (bestSlotWage < 0) continue;
                Building wb = buildings.get(org.buildingId);
                double dx = wb.centerX() - a.x, dy = wb.centerY() - a.y;
                double utility = bestSlotWage - FIND_JOB_DISTANCE_WEIGHT * Math.sqrt(dx * dx + dy * dy);
                if (utility > bestUtility) {
                    bestUtility = utility;
                    bestOrg = org.id;
                }
            }
            if (bestOrg >= 0) {
                // looking for a job is always somewhat attractive compared to idle; poverty makes it urgent
                double s = p.utility.wWork * needMoney * FIND_JOB_NEED_FACTOR + p.utility.findJobBonus - sickPenalty;
                if (needMoney > p.utility.findJobNeedThreshold) s += p.utility.findJobBonus;
                if (s > 0) {
                    Building wb = buildings.get(orgs.get(bestOrg).buildingId);
                    c.offer(a.rng, noise, TaskType.FIND_JOB, bestOrg, wb.centerX(), wb.centerY(), 0, 0, 0, s);
                }
            }
        }

        // --- STROLL: in the daytime (not in one's personal night), with spare energy, people like to walk to a
        //     pleasant spot — the square or a grown tree nearby. Sociable characters enjoy it more, and so do those
        //     whose home is green and lit; greenery counts half as much as sociability.
        if (!night && !a.sick && a.energy > p.utility.strollMinEnergy && a.satiety > p.utility.strollMinSatiety) {
            double lush = homeAmenity(a);
            double s = p.utility.strollDesire + p.utility.strollPull * ((a.sociability - 0.5) + 0.5 * (lush - 0.5));
            if (a.age < p.population.adultAge) s *= p.utility.strollChildFactor;
            if (s > 0) {
                double[] spot = pickStrollSpot(a);
                c.offer(a.rng, noise, TaskType.STROLL, -1, spot[0], spot[1], 0, 0, 0, s);
            }
        }

        // --- RIOT: during an uprising aggrieved residents drop work and gather on the square
        if (p.unrest.enabled && rioting && isRioter(a) && !night && !a.sick && a.energy > p.utility.minWorkEnergy) {
            int cx = mapSize / 2, cy = mapSize / 2;
            double sr = Math.max(0.5, p.world.squareRadius * 0.8);
            double tx = cx + 0.5 + a.rng.range(-sr, sr);
            double ty = cy + 0.5 + a.rng.range(-sr, sr);
            double s = p.unrest.riotDesire + a.grievance * p.unrest.riotGrievancePull;
            c.offer(a.rng, noise, TaskType.RIOT, -1, tx, ty, 0, 0, 0, s);
        }

        // --- IDLE at home (default fallback)
        c.offer(a.rng, noise, TaskType.IDLE, -1, homeX, homeY, 0, 0, 0, p.utility.idleScore);

        a.task.reset();
        a.task.type = c.type;
        a.task.orgId = c.orgId;
        a.task.tx = c.tx;
        a.task.ty = c.ty;
        a.task.qty = c.qty;
        a.task.price = c.price;
        a.task.patience = c.patience;
        if (c.type == TaskType.STROLL) strolls++;
        a.task.phase = Task.MOVING;
        a.placeId = -1;
    }

    private static final class Choice {
        TaskType type = TaskType.NONE;
        int orgId = -1;
        double tx, ty;
        int qty;
        double price;
        int patience;
        double best = Double.NEGATIVE_INFINITY;

        void reset() {
            type = TaskType.NONE;
            orgId = -1;
            tx = 0;
            ty = 0;
            qty = 0;
            price = 0;
            patience = 0;
            best = Double.NEGATIVE_INFINITY;
        }

        void offer(Rng rng, double noise, TaskType t, int orgId, double tx, double ty,
                   int qty, double price, int patience, double score) {
            double s = score + noise * rng.gumbel();
            if (s > best) {
                best = s;
                type = t;
                this.orgId = orgId;
                this.tx = tx;
                this.ty = ty;
                this.qty = qty;
                this.price = price;
                this.patience = patience;
            }
        }
    }

    // =====================================================================
    // Conversations and social contagion
    // =====================================================================

    private void conversations() {
        int nb = buildings.size();
        if (groupOffset.length < nb + 1) groupOffset = new int[nb + 1];
        Arrays.fill(groupOffset, 0, nb, 0);

        // count agents per place
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (!a.alive) continue;
            if (a.placeId < 0) continue;
            if (a.task.type == TaskType.SLEEP) continue;
            groupOffset[a.placeId]++;
        }
        int total = 0;
        for (int b = 0; b < nb; b++) {
            int c = groupOffset[b];
            groupOffset[b] = total;
            total += c;
        }
        groupOffset[nb] = total;
        if (groupFlat.length < total) groupFlat = new int[Math.max(total, 16)];
        int[] fill = new int[nb];
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (!a.alive) continue;
            if (a.placeId < 0) continue;
            if (a.task.type == TaskType.SLEEP) continue;
            int b = a.placeId;
            groupFlat[groupOffset[b] + fill[b]++] = i;
        }

        for (int b = 0; b < nb; b++) {
            int from = groupOffset[b];
            int to = b + 1 <= nb ? groupOffset[b + 1] : total;
            int n = to - from;
            if (n < 2) continue;
            for (int k = 0; k < n; k++) {
                if (!rng.chance(p.social.talkChancePerAgent)) continue;
                int j = rng.nextInt(n - 1);
                if (j >= k) j++;
                int ia = groupFlat[from + k];
                int ib = groupFlat[from + j];
                Agent a = agents.get(ia);
                Agent bb = agents.get(ib);
                if (a.alive && bb.alive) converse(a, bb);
            }
        }
    }

    private void converse(Agent a, Agent b) {
        conversations++;
        if (p.health.enabled && p.health.infectionPerTalk > 0) {
            infect(a, b);
            infect(b, a);
        }
        double sa = a.suggestibility;
        double sb = b.suggestibility;
        boolean parentChildTalk = (a.age < p.population.workAge) != (b.age < p.population.workAge);
        double rate = p.social.talkAxisRate * (parentChildTalk ? p.population.parentInfluenceFactor : 1.0);
        a.eqAxis = clampNeg1To1(a.eqAxis + rate * sa * (b.eqAxis - a.eqAxis));
        a.orderAxis = clampNeg1To1(a.orderAxis + rate * sa * (b.orderAxis - a.orderAxis));
        a.tradAxis = clampNeg1To1(a.tradAxis + rate * sa * (b.tradAxis - a.tradAxis));
        b.eqAxis = clampNeg1To1(b.eqAxis + rate * sb * (a.eqAxis - b.eqAxis));
        b.orderAxis = clampNeg1To1(b.orderAxis + rate * sb * (a.orderAxis - b.orderAxis));
        b.tradAxis = clampNeg1To1(b.tradAxis + rate * sb * (a.tradAxis - b.tradAxis));

        double dg = b.grievance - a.grievance;
        if (dg > 0) addGrievance(a, dg * p.social.talkGrievanceRate * sa);
        else if (dg < 0) addGrievance(b, -dg * p.social.talkGrievanceRate * sb);

        // envy: a conversation with a much richer household does not go unnoticed
        Household ha = households.get(a.householdId);
        Household hb = households.get(b.householdId);
        if (ha != null && hb != null && ha.id != hb.id) {
            if (ha.money > hb.money * p.social.envyRatio) addGrievance(b, p.social.envyGrievance);
            else if (hb.money > ha.money * p.social.envyRatio) addGrievance(a, p.social.envyGrievance);
        }

        double dt = b.trust - a.trust;
        a.trust = clamp(a.trust + p.social.talkTrustRate * sa * dt, 0, 100);
        b.trust = clamp(b.trust + p.social.talkTrustRate * sb * (a.trust - b.trust), 0, 100);

        Float oa = a.opinions.get(b.id);
        double prevA = oa == null ? 0 : oa;
        double nextA = prevA + p.social.talkOpinionGain;
        a.opinions.put(b.id, (float) nextA);
        if (prevA < p.social.tieThreshold && nextA >= p.social.tieThreshold) ties++;

        Float ob = b.opinions.get(a.id);
        double prevB = ob == null ? 0 : ob;
        double nextB = prevB + p.social.talkOpinionGain;
        b.opinions.put(a.id, (float) nextB);
        if (prevB < p.social.tieThreshold && nextB >= p.social.tieThreshold) ties++;
    }

    /** Contagious conversation: a sick speaker may pass the illness to a susceptible partner. */
    private void infect(Agent source, Agent target) {
        if (!source.sick || target.sick || tick < target.immuneUntilTick) return;
        if (!target.rng.chance(p.health.infectionPerTalk)) return;
        target.sick = true;
        target.sickUntilTick = tick + Math.max(1L, (long) (p.health.sickDurationDays * ticksPerDay));
        illnessCases++;
    }

    /** How many living residents are ill right now. */
    public int sickCount() {
        int n = 0;
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (a.alive && a.sick) n++;
        }
        return n;
    }

    // =====================================================================
    // Blame, death, births
    // =====================================================================

    /**
     * Daily attribution of blame: four channels compete, each starting from its base weight (in social.*) and
     * shifted by the character traits and beliefs that naturally feed it — distrust and knowledge point at the
     * government, an egalitarian streak at the rich, traditionalism at outsiders, suggestibility and trust at oneself.
     */
    private void updateBlame(Agent a) {
        var s = p.social;
        double wGov = s.blameGovBase
                + (100.0 - a.trust) / 100.0 * s.blameGovLowTrust
                + (a.knowledge / 100.0) * s.blameGovKnowledge
                + (1.0 - a.suggestibility) * s.blameGovIndependence;
        double wRich = s.blameRichBase + Math.max(0.0, a.eqAxis) * s.blameRichEquality;
        double wOutsiders = s.blameOutsidersBase + Math.max(0.0, a.tradAxis) * s.blameOutsidersTradition;
        double wSelf = s.blameSelfBase + a.suggestibility * s.blameSelfSuggestibility
                + (a.trust / 100.0) * s.blameSelfTrust;

        Blame best = Blame.GOVERNMENT;
        double bestW = wGov;
        if (wRich > bestW) { bestW = wRich; best = Blame.RICH; }
        if (wOutsiders > bestW) { bestW = wOutsiders; best = Blame.OUTSIDERS; }
        if (wSelf > bestW) { best = Blame.SELF; }
        a.blame = best;
    }

    // =====================================================================
    // Societies of convictions: core beliefs, factions and their tension
    // =====================================================================

    /**
     * Daily update of convictions and societies. A child's core convictions follow his current beliefs (family,
     * school, friends shape them); from the age of 16 they are fixed, and an adult's beliefs are pulled back to
     * them a little every day after all the talk of the day. Adults whose core fits one of the three value
     * profiles belong to that society. The two largest societies set the line of tension, which cools every day
     * and is heated by fights and by splits in the town.
     */
    private void societyStep() {
        var sp = p.society;
        boolean wasSplit = factionTension >= sp.splitThreshold;
        boolean wasCivilWar = civilWar;
        int adults = 0;
        int[] counts = new int[Faction.values().length];
        double[] eqS = new double[4], ordS = new double[4], trS = new double[4];
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (!a.alive) continue;
            if (a.age < p.population.workAge) {
                // upbringing only partly bends the convictions a child was born with (upbringingShift)
                double sh = sp.upbringingShift;
                a.coreEq = clampNeg1To1((1.0 - sh) * a.inhEq + sh * a.eqAxis);
                a.coreOrder = clampNeg1To1((1.0 - sh) * a.inhOrder + sh * a.orderAxis);
                a.coreTrad = clampNeg1To1((1.0 - sh) * a.inhTrad + sh * a.tradAxis);
                a.faction = Faction.NONE;
                continue;
            }
            double k = sp.axisAnchorPullPerDay;
            if (k > 0) {
                a.eqAxis = clampNeg1To1(a.eqAxis + (a.coreEq - a.eqAxis) * k);
                a.orderAxis = clampNeg1To1(a.orderAxis + (a.coreOrder - a.orderAxis) * k);
                a.tradAxis = clampNeg1To1(a.tradAxis + (a.coreTrad - a.tradAxis) * k);
            }
            if (a.age < p.population.adultAge) {
                a.faction = Faction.NONE;
                continue;
            }
            adults++;
            if (!sp.factionsEnabled) {
                a.faction = Faction.NONE;
                continue;
            }
            Faction f = factionOf(a);
            a.faction = f;
            int fi = f.ordinal();
            counts[fi]++;
            eqS[fi] += a.coreEq;
            ordS[fi] += a.coreOrder;
            trS[fi] += a.coreTrad;
        }
        if (!sp.factionsEnabled || adults == 0) {
            factionTension = 0;
            civilWar = false;
            return;
        }
        // the two largest societies set the line of tension
        int f1 = -1, f2 = -1;
        for (Faction f : new Faction[]{Faction.TRADITION, Faction.EQUALITY, Faction.MARKET}) {
            int c = counts[f.ordinal()];
            if (c == 0) continue;
            if (f1 < 0 || c > counts[f1]) {
                f2 = f1;
                f1 = f.ordinal();
            } else if (f2 < 0 || c > counts[f2]) {
                f2 = f.ordinal();
            }
        }
        double gain = 0;
        if (f2 >= 0) {
            double p1 = counts[f1] / (double) adults, p2 = counts[f2] / (double) adults;
            double e1 = eqS[f1] / counts[f1], e2 = eqS[f2] / counts[f2];
            double o1 = ordS[f1] / counts[f1], o2 = ordS[f2] / counts[f2];
            double t1 = trS[f1] / counts[f1], t2 = trS[f2] / counts[f2];
            double dist = Math.sqrt((e1 - e2) * (e1 - e2) + (t1 - t2) * (t1 - t2) + 0.5 * (o1 - o2) * (o1 - o2));
            gain = sp.tensionPolarization * 4.0 * p1 * p2 * clamp01(dist / 0.5);
        }
        // friendships that cross the line of societies hold the town together: the more cross ties, the slower
        // the tension grows (dampened by society.crossTieDamp of the gain)
        int tiesAll = 0, tiesCross = 0;
        if (p.social.crossTieDamp > 0) {
            for (int i = 0; i < agents.size(); i++) {
                Agent a = agents.get(i);
                if (!a.alive || a.age < p.population.adultAge || a.faction == Faction.NONE || a.opinions.isEmpty()) continue;
                for (var e : a.opinions.entrySet()) {
                    int bid = e.getKey();
                    if (bid <= a.id || bid >= agents.size() || e.getValue() < p.social.tieThreshold) continue;
                    Agent b = agents.get(bid);
                    if (!b.alive || b.age < p.population.adultAge || b.faction == Faction.NONE) continue;
                    tiesAll++;
                    if (a.faction != b.faction) tiesCross++;
                }
            }
        }
        crossTieShare = tiesAll > 0 ? tiesCross / (double) tiesAll : 0;
        gain *= 1.0 - Math.max(0.0, Math.min(1.0, p.social.crossTieDamp)) * crossTieShare;
        factionTension = clamp(factionTension * (1.0 - sp.tensionDecayPerDay) + gain, 0.0, 100.0);
        if (civilWar) factionTension = Math.max(0.0, factionTension - sp.warExhaustionPerDay); // war weariness
        if (factionTension >= sp.splitThreshold) {
            splitDays++;
            lastSplitDay = currentDay();
        }
        if (factionTension >= sp.civilWarThreshold) {
            civilWar = true;
        } else if (factionTension < sp.splitThreshold) {
            civilWar = false;
        }
        if (civilWar) {
            civilWarDays++;
            lastCivilWarDay = currentDay();
        }
        if (!wasSplit && factionTension >= sp.splitThreshold) squareNews("split", 2, "Раскол в обществе: накал достиг порога");
        else if (wasSplit && factionTension < sp.splitThreshold && !wasCivilWar) squareNews("split", 1, "Раскол пошёл на убыль");
        if (civilWar && !wasCivilWar) squareNews("war", 2, "Междоусобица! Общества взялись за оружие");
        else if (!civilWar && wasCivilWar) squareNews("peace", 1, "Междоусобица утихла — город выдохся");
    }

    /** The society an adult belongs to: the corner of the belief space his core convictions fit best. */
    private Faction factionOf(Agent a) {
        var sp = p.society;
        double ordShare = sp.factionOrderShare;
        double eqW = 1.0 - ordShare;
        double fitTrad = 0.75 * a.coreTrad + 0.25 * a.coreOrder;
        double fitEq = eqW * a.coreEq + ordShare * a.coreOrder;
        double fitMarket = -eqW * a.coreEq - ordShare * a.coreOrder;
        double best = sp.factionMinFit;
        Faction f = Faction.NONE;
        if (fitTrad >= best) {
            best = fitTrad;
            f = Faction.TRADITION;
        }
        if (fitEq >= best) {
            best = fitEq;
            f = Faction.EQUALITY;
        }
        if (fitMarket >= best) f = Faction.MARKET;
        return f;
    }

    // =====================================================================
    // Friendship, loneliness, weddings, festivals, newcomers: the warm side of life
    // =====================================================================

    /** True when the agent has at least one living friend (opinion at least social.tieThreshold). */
    public boolean hasFriend(Agent a) {
        if (a.opinions.isEmpty()) return false;
        for (var e : a.opinions.entrySet()) {
            if (e.getValue() < p.social.tieThreshold) continue;
            int id = e.getKey();
            if (id >= 0 && id < agents.size() && agents.get(id).alive) return true;
        }
        return false;
    }

    /**
     * Daily friendship step. A lonely adult (no friends at all) feels it a little. Friends help each other in
     * trouble: a family without food and money receives a small gift from a friend's family that can afford it
     * (at most friendship.friendGiftMaxPerDay gifts a day, no gift to the same family more often than every
     * friendGiftCooldownDays days). The receivers are grateful: their opinion of the friend grows.
     */
    private void friendshipStep() {
        var s = p.social;
        if (s.lonelyGrievancePerDay > 0) {
            for (int i = 0; i < agents.size(); i++) {
                Agent a = agents.get(i);
                if (a.alive && a.age >= p.population.adultAge && !hasFriend(a)) addGrievance(a, s.lonelyGrievancePerDay);
            }
        }
        if (!s.friendshipEnabled || s.friendGift <= 0 || s.friendGiftMaxPerDay <= 0) return;
        int day = currentDay();
        int gifts = 0;
        for (int h = 0; h < households.size() && gifts < s.friendGiftMaxPerDay; h++) {
            Household hh = households.get(h);
            if (hh.homeBuilding < 0 || hh.food >= 1.0 || hh.money >= p.market.foodPriceStart * 2.0) continue;
            if (day - hh.lastGiftDay < Math.max(1, s.friendGiftCooldownDays)) continue;
            if (!anyAlive(hh)) continue;
            Agent bestFriend = null;
            Household bestHh = null;
            float bestOp = (float) s.tieThreshold;
            for (int k = 0; k < hh.members.size(); k++) {
                Agent a = agents.get(hh.members.get(k));
                if (!a.alive || a.opinions.isEmpty()) continue;
                for (var e : a.opinions.entrySet()) {
                    float op = e.getValue();
                    if (op < bestOp) continue;
                    int fid = e.getKey();
                    if (fid < 0 || fid >= agents.size()) continue;
                    Agent f = agents.get(fid);
                    if (!f.alive || f.householdId == hh.id) continue;
                    Household fh = households.get(f.householdId);
                    if (fh.homeBuilding < 0 || fh.money < Math.max(40.0, s.friendGift * 3.0) || fh.food < 1.0) continue;
                    bestOp = op;
                    bestFriend = f;
                    bestHh = fh;
                }
            }
            if (bestFriend == null) continue;
            double gift = Math.min(s.friendGift, bestHh.money - 20.0);
            if (gift <= 0) continue;
            bestHh.money -= gift;
            hh.money += gift;
            hh.lastGiftDay = day;
            friendGifts++;
            friendGiftMoney += gift;
            for (int k = 0; k < hh.members.size(); k++) {
                Agent a = agents.get(hh.members.get(k));
                if (a.alive) a.opinions.merge(bestFriend.id, 6f, Float::sum);
            }
            gifts++;
        }
    }

    /** True on the days of town festivals: the scheduled ones (social.festivalDays) or a festival the player called. */
    public boolean isFestivalToday() {
        var s = p.social;
        if (!s.festivalsEnabled) return false;
        if (currentDay() == lastPlayerFestivalDay) return true;
        if (s.festivalDays == null) return false;
        int doy = dayOfYear();
        for (int d : s.festivalDays) if (d == doy) return true;
        return false;
    }

    /** Festivals: all residents get grievance relief and a little trust; the day is remembered (festivalsHeld). */
    private void festivalStep() {
        if (!isFestivalToday()) return;
        if (festivalCelebratedDay == currentDay()) return; // the player already held it today (holdFestival)
        var s = p.social;
        festivalsHeld++;
        lastFestivalDay = currentDay();
        festivalCelebratedDay = currentDay();
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (!a.alive) continue;
            a.grievance = Math.max(0.0, a.grievance - s.festivalGrievanceRelief);
            a.trust = clamp(a.trust + s.festivalTrustGain, 0.0, 100.0);
        }
        String fname = festivalsHeld % 2 == 1 ? "весенний праздник" : "праздник урожая";
        squareNews("festival", 1, "Праздник в уезде: " + fname + " — обида −" + s.festivalGrievanceRelief + ", доверие +" + s.festivalTrustGain);
    }

    /**
     * Newcomers from outside: once a year, if the town is calm (unrest below migrationMaxUnrest) and well fed
     * (mean satiety above migrationMinSatiety) and a municipal house stands vacant, a family from outside may
     * settle in it with a migrationChancePerYear chance: a grown-up (sometimes a couple, sometimes with a child)
     * with their own convictions, some money and food. They are not registered citizens: they must go to the
     * town hall first, and they look for work like everybody else.
     */
    private void migrationStep() {
        var pp = p.population;
        if (!pp.migrationEnabled || !pp.birthsEnabled) return;
        if (unrest > pp.migrationMaxUnrest) return;
        double sat = 0;
        int pop = 0;
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (a.alive) { sat += a.satiety; pop++; }
        }
        if (pop == 0 || sat / pop < pp.migrationMinSatiety) return;
        int houseIdx = findVacantHouse();
        if (houseIdx < 0) return;
        if (!rng.chance(pp.migrationChancePerYear)) return;
        Building house = buildings.get(houseIdx);
        Household hh = new Household(households.size());
        households.add(hh);
        hh.homeBuilding = house.id;
        house.householdId = hh.id;
        hh.money = rng.range(70.0, 140.0);
        newcomerMoney += hh.money;
        hh.food = 3.0;
        newcomerFood += hh.food;
        double hx = house.centerX(), hy = house.centerY();
        boolean couple = rng.chance(0.7);
        Agent first = spawnNewcomer(hh, hx, hy, rng.chance(0.5));
        int n = 1;
        if (couple) {
            Agent second = spawnNewcomer(hh, hx, hy, !first.male);
            n++;
            if (rng.chance(0.3)) {
                spawnChildFromModel(hh, hx, hy, first, second, rng.range(2.0, 12.0));
                n++;
            }
        }
        newcomerFamilies++;
        newcomers += n;
        chronicle("newcomer", 1, "Пришлая семья (" + n + " чел.) поселилась в пустующем доме", hx, hy);
    }

    private Agent spawnNewcomer(Household hh, double hx, double hy, boolean male) {
        Agent a = newAgent(male, rng.range(18.0, 38.0));
        a.householdId = hh.id;
        a.citizen = false; // newcomers must register at the town hall
        a.x = hx;
        a.y = hy;
        a.prevX = hx;
        a.prevY = hy;
        a.intellect = clamp01(rng.gaussian(0.5, 0.18));
        a.will = clamp01(rng.gaussian(0.5, 0.18));
        a.sociability = clamp01(rng.gaussian(0.5, 0.18));
        a.anxiety = clamp01(rng.gaussian(0.5, 0.18));
        a.suggestibility = clamp01(rng.gaussian(0.5, 0.18));
        a.craft = clamp(rng.gaussian(28, 12), 5, 70);
        a.knowledge = clamp(rng.gaussian(28, 12), 5, 70);
        a.influence = clamp(rng.gaussian(18, 8), 3, 55);
        a.eqAxis = clampNeg1To1(rng.gaussian(0, 0.3));
        a.orderAxis = clampNeg1To1(rng.gaussian(0, 0.3));
        a.tradAxis = clampNeg1To1(rng.gaussian(0, 0.3));
        a.coreEq = a.inhEq = a.eqAxis;
        a.coreOrder = a.inhOrder = a.orderAxis;
        a.coreTrad = a.inhTrad = a.tradAxis;
        a.trust = clamp(rng.gaussian(p.social.trustStartMean, p.social.trustStartSd), 5, 95);
        a.satiety = rng.range(75, 95);
        a.energy = rng.range(75, 100);
        a.health = rng.range(85, 100);
        hh.members.add(a.id);
        return a;
    }

    /** Fit of an agent's core convictions with a society (for diagnostics and tests). */
    public double factionFit(Agent a, Faction f) {
        var sp = p.society;
        double ordShare = sp.factionOrderShare;
        double eqW = 1.0 - ordShare;
        return switch (f) {
            case TRADITION -> 0.75 * a.coreTrad + 0.25 * a.coreOrder;
            case EQUALITY -> eqW * a.coreEq + ordShare * a.coreOrder;
            case MARKET -> -eqW * a.coreEq - ordShare * a.coreOrder;
            default -> 0.0;
        };
    }

    // =====================================================================
    // Conflicts: street fights and brawls during uprisings
    // =====================================================================

    /**
     * Street conflicts. An aggrieved adult (grievance above conflict.fightMinGrievance) may pick a quarrel with a
     * neighbouring adult: the chance grows with his grievance, with the tension between societies, and is much
     * higher for rival societies during a split or a civil strife. People who dislike each other quarrel more often.
     * A fight wounds both and may kill the loser; witnesses get aggrieved; the conflict heats the tension further.
     */
    private void conflictsStep() {
        var cp = p.conflict;
        if (fightsToday >= cp.maxFightsPerDay) return;
        var sp = p.society;
        boolean tensionOn = sp.factionsEnabled;
        boolean hot = tensionOn && (civilWar || factionTension >= sp.splitThreshold);
        int n = agents.size();
        for (int i = 0; i < n; i++) {
            Agent a = agents.get(i);
            if (!a.alive || a.age < p.population.adultAge || a.sick) continue;
            if (a.task.type == TaskType.SLEEP || a.task.type == TaskType.RIOT) continue;
            // normally only an aggrieved resident picks a quarrel; in a split town or a civil strife members of
            // the societies clash on sight, even without a personal grievance
            if (a.grievance < cp.fightMinGrievance && !(hot && a.faction != Faction.NONE)) continue;
            double chance = cp.fightChancePerAgent * (0.3 + 0.7 * clamp01(a.grievance / 60.0));
            if (tensionOn) chance *= 1.0 + 0.02 * factionTension;
            if (hot && a.faction != Faction.NONE) chance *= civilWar ? sp.civilWarHeatMult : sp.splitHeatMult;
            if (!a.rng.chance(chance)) continue;
            Agent b = findFightTarget(a);
            if (b != null) {
                fight(a, b, DeathCause.FIGHT);
                if (fightsToday >= cp.maxFightsPerDay) break;
            }
        }
    }

    /** A neighbour for a street fight: an adult of another family standing nearby; rivals and foes are preferred. */
    private Agent findFightTarget(Agent a) {
        var cp = p.conflict;
        double r2 = cp.fightRadius * cp.fightRadius;
        Agent best = null;
        double total = 0;
        for (int i = 0; i < agents.size(); i++) {
            Agent b = agents.get(i);
            if (b == a || !b.alive || b.age < p.population.adultAge || b.sick) continue;
            if (b.householdId == a.householdId) continue;
            if (b.task.type == TaskType.SLEEP) continue;
            double dx = b.x - a.x, dy = b.y - a.y;
            if (dx * dx + dy * dy > r2) continue;
            double w = 1.0;
            if (p.society.factionsEnabled && a.faction != Faction.NONE && b.faction != Faction.NONE
                    && a.faction != b.faction && factionTension >= p.society.splitThreshold * 0.6) w = cp.rivalWeight;
            float op = a.opinions.getOrDefault(b.id, 0f);
            if (op < -10f) w *= 2.0;
            else if (op > 25f) w *= 0.2;
            total += w;
            if (a.rng.nextDouble() * total < w) best = b;
        }
        return best;
    }

    /** A rioter looks for a loyalist standing nearby (an adult who is not rioting). */
    private Agent findBrawlTarget(Agent a) {
        double r2 = p.conflict.fightRadius * p.conflict.fightRadius * 1.6;
        Agent best = null;
        double total = 0;
        for (int i = 0; i < agents.size(); i++) {
            Agent b = agents.get(i);
            if (b == a || !b.alive || b.age < p.population.adultAge || b.sick) continue;
            if (b.householdId == a.householdId || isRioter(b) || b.task.type == TaskType.SLEEP) continue;
            double dx = b.x - a.x, dy = b.y - a.y;
            if (dx * dx + dy * dy > r2) continue;
            double w = 1.0;
            if (p.society.factionsEnabled && a.faction != Faction.NONE && b.faction != Faction.NONE && a.faction != b.faction) {
                w = p.conflict.rivalWeight;
            }
            total += w;
            if (a.rng.nextDouble() * total < w) best = b;
        }
        return best;
    }

    /** A fight: both lose health and gain grievance, the loser more; the loser may die of his wounds. */
    private void fight(Agent a, Agent b, DeathCause cause) {
        var cp = p.conflict;
        if (!a.alive || !b.alive) return;
        fights++;
        fightsToday++;
        double pa = a.will + a.craft / 100.0 + a.rng.nextDouble() * 0.6;
        double pb = b.will + b.craft / 100.0 + b.rng.nextDouble() * 0.6;
        Agent winner = pa >= pb ? a : b;
        Agent loser = winner == a ? b : a;
        double dmg = cp.fightDamage * (0.6 + 0.8 * rng.nextDouble());
        loser.health -= dmg;
        winner.health -= dmg * 0.25;
        addGrievance(a, cp.fightGrievanceAdd);
        addGrievance(b, cp.fightGrievanceAdd);
        a.opinions.merge(b.id, (float) -cp.fightOpinionHit, Float::sum);
        b.opinions.merge(a.id, (float) -cp.fightOpinionHit, Float::sum);
        if (p.society.factionsEnabled && a.faction != Faction.NONE && b.faction != Faction.NONE && a.faction != b.faction) {
            factionTension = Math.min(100.0, factionTension + p.society.tensionPerFight);
        }
        double r2 = cp.fightRadius * cp.fightRadius;
        int witnesses = 0;
        for (int i = 0; i < agents.size() && witnesses < cp.witnessMax; i++) {
            Agent w = agents.get(i);
            if (w == a || w == b || !w.alive || w.task.type == TaskType.SLEEP) continue;
            double dx = w.x - a.x, dy = w.y - a.y;
            if (dx * dx + dy * dy <= r2) {
                addGrievance(w, cp.witnessGrievance);
                witnesses++;
            }
        }
        boolean riot = cause == DeathCause.RIOT;
        if (loser.health <= 0 || rng.chance(cp.fightDeathChance)) {
            killAgent(loser, cause); // killAgent counts fightDeaths / riotDeaths
        } else if (riot) {
            riotInjuries++;
        } else {
            fightInjuries++;
        }
    }

    // =====================================================================
    // Unrest: pressure, uprisings, concessions and crackdowns
    // =====================================================================

    /** True while the agent would take to the streets if an uprising were going on. */
    public boolean isRioter(Agent a) {
        return a.alive && a.age >= p.population.workAge && isRioterAdult(a);
    }

    private boolean isRioterAdult(Agent a) {
        return a.grievance >= p.unrest.riotMinGrievance && a.trust <= p.unrest.riotMaxTrust && a.blame != Blame.SELF;
    }

    /**
     * Daily town-wide mood: unhappiness (aggrieved share, mean grievance), distrust, hunger, recent evictions,
     * empty shelves and tension between societies all feed unrest, which cools by itself every day. When it boils
     * over, an uprising starts. After a few days the council either buys peace (money for every family) if the
     * rioters are numerous enough, or cracks down on them.
     */
    private void unrestStep() {
        var up = p.unrest;
        int pop = 0, adults = 0, aggrieved = 0, hungry = 0, rioters = 0;
        double sumG = 0, sumTrust = 0;
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (!a.alive) continue;
            pop++;
            if (a.grievance >= up.aggrievedLevel) aggrieved++;
            if (a.satiety < up.hungerLevel) hungry++;
            sumG += a.grievance;
            sumTrust += a.trust;
            if (a.age >= p.population.workAge) {
                adults++;
                if (isRioterAdult(a)) rioters++;
            }
        }
        int evToday = (int) Math.max(0, evictions - lastEvictionsSeen);
        lastEvictionsSeen = evictions;
        recentEvictions[recentPos] = evToday;
        recentStockoutDays[recentPos] = stockouts > lastStockoutsSeen ? 1 : 0;
        lastStockoutsSeen = stockouts;
        recentPos = (recentPos + 1) % recentEvictions.length;
        if (pop > peakPopulation) peakPopulation = pop;
        if (!up.enabled) {
            unrest = 0;
            rioting = false;
            return;
        }
        if (pop == 0) return;
        double meanG = sumG / pop, meanTrust = sumTrust / pop;
        int ev30 = 0, stockDays = 0;
        for (int k = 0; k < recentEvictions.length; k++) {
            ev30 += recentEvictions[k];
            stockDays += recentStockoutDays[k];
        }
        double pressure = up.aggrievedWeight * (aggrieved / (double) pop)
                + up.grievanceWeight * meanG
                + up.distrustWeight * Math.max(0.0, up.distrustReference - meanTrust)
                + up.hungerWeight * (hungry / (double) pop)
                + up.evictionWeight * (ev30 * 100.0 / pop)
                + up.stockoutWeight * (stockDays / (double) recentStockoutDays.length)
                + (p.society.factionsEnabled ? up.factionTensionWeight * factionTension : 0.0);
        // unrest relaxes toward today's pressure at a human pace (not instantly)
        unrest = clamp(unrest + (pressure - unrest) * up.relaxPerDay, 0.0, 100.0);
        if (!rioting) {
            if (unrest >= up.riotThreshold) {
                rioting = true;
                riots++;
                riotStartDay = currentDay();
                lastRiotDay = currentDay();
                squareNews("riot", 2, "Восстание! Недовольные бросили работу и идут на площадь");
            }
            return;
        }
        riotDays++;
        if (currentDay() - riotStartDay + 1 >= Math.max(1, up.riotDecisionDays)) {
            double share = rioters / (double) Math.max(1, adults);
            if (share >= up.riotWinShare) concedeRiot();
            else suppressRiot();
        } else if (unrest <= up.riotCalmThreshold) {
            rioting = false; // the anger burnt out before the council had to decide
        }
    }

    /** The council yields: bread money from the treasury for every family, relief and a little trust for everyone. */
    private void concedeRiot() {
        var up = p.unrest;
        int pop = 0, aliveHh = 0;
        for (int i = 0; i < agents.size(); i++) if (agents.get(i).alive) pop++;
        for (int h = 0; h < households.size(); h++) {
            Household hh = households.get(h);
            for (int k = 0; k < hh.members.size(); k++) {
                if (agents.get(hh.members.get(k)).alive) { aliveHh++; break; }
            }
        }
        double total = up.riotDolePerResident * pop;
        if (total > 0 && aliveHh > 0) {
            treasury -= total;
            dolePaid += total;
            double per = total / aliveHh;
            for (int h = 0; h < households.size(); h++) {
                Household hh = households.get(h);
                for (int k = 0; k < hh.members.size(); k++) {
                    if (agents.get(hh.members.get(k)).alive) { hh.money += per; break; }
                }
            }
        }
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (!a.alive) continue;
            a.grievance = Math.max(0.0, a.grievance - up.doleGrievanceRelief);
            a.trust = clamp(a.trust + up.doleTrustGain, 0.0, 100.0);
        }
        unrest = Math.max(0.0, unrest - up.doleUnrestRelief);
        concessions++;
        lastConcessionDay = currentDay();
        lastRiotOutcome = 1;
        rioting = false;
        squareNews("concession", 2, "Управа уступила бунту: хлебные выдачи семьям на " + Math.round(total) + " М");
    }

    /** The council cracks down: rioters are aggrieved and lose trust, some are wounded or killed, unrest drops. */
    private void suppressRiot() {
        var up = p.unrest;
        long deathsBefore = riotDeaths, injuriesBefore = riotInjuries;
        int n = agents.size();
        for (int i = 0; i < n; i++) {
            Agent a = agents.get(i);
            if (!a.alive || !isRioter(a)) continue;
            addGrievance(a, up.suppressGrievance);
            a.trust = Math.max(0.0, a.trust - up.suppressTrustLoss);
            if (a.rng.chance(up.riotInjuryChance)) {
                a.health -= 14.0 + a.rng.range(0.0, 8.0);
                if (a.health <= 0 || a.rng.chance(up.riotDeathChance)) {
                    killAgent(a, DeathCause.RIOT);
                } else {
                    riotInjuries++;
                }
            }
        }
        unrest = Math.max(0.0, unrest - up.suppressUnrestDrop);
        suppressedRiots++;
        lastSuppressedDay = currentDay();
        lastRiotOutcome = 2;
        rioting = false;
        long d = riotDeaths - deathsBefore, inj = riotInjuries - injuriesBefore;
        squareNews("crackdown", 2, "Бунт разогнан силой" + (inj + d > 0 ? ": раненых " + inj + ", погибших " + d : ""));
    }

    private void killAgent(Agent a, DeathCause cause) {
        if (!a.alive) return;
        a.alive = false;
        deaths++;
        // the widow or widower is single again
        if (a.spouseId >= 0 && a.spouseId < agents.size()) {
            Agent spouse = agents.get(a.spouseId);
            if (spouse.spouseId == a.id) spouse.spouseId = -1;
            a.spouseId = -1;
        }
        if (cause == DeathCause.STARVATION) starvationDeaths++;
        else if (cause == DeathCause.FIGHT) fightDeaths++;
        else if (cause == DeathCause.RIOT) riotDeaths++;

        // --- if the deceased was a buyer
        if (a.task.type == TaskType.BUY && a.task.orgId >= 0) {
            Org shop = orgs.get(a.task.orgId);
            if (a.inQueue) {
                shop.queue.remove(a.id);
                a.inQueue = false;
            }
            if (a.task.phase == Task.IN_SERVICE && a.task.cashierId >= 0) {
                Agent cashier = agents.get(a.task.cashierId);
                if (cashier.servingBuyerId == a.id) cashier.servingBuyerId = -1;
            }
        }

        // --- if the deceased was a cashier serving someone: the customer goes back to the front of the queue
        if (a.servingBuyerId >= 0) {
            Agent buyer = agents.get(a.servingBuyerId);
            if (buyer.alive && buyer.inQueue) {
                buyer.task.phase = Task.WAITING;
                buyer.task.cashierId = -1;
                if (buyer.task.orgId >= 0) orgs.get(buyer.task.orgId).queue.addFirst(buyer.id);
            }
            a.servingBuyerId = -1;
        }

        // --- free the job slot
        if (a.jobOrg >= 0) {
            Org org = orgs.get(a.jobOrg);
            if (a.jobSlot >= 0 && a.jobSlot < org.slots.size()) {
                Org.Slot sl = org.slots.get(a.jobSlot);
                if (sl.workerId == a.id) {
                    sl.workerId = -1;
                    org.vacantSlots++;
                }
            }
            a.jobOrg = -1;
            a.jobSlot = -1;
        }

        if (a.householdId >= 0) {
            households.get(a.householdId).members.remove(Integer.valueOf(a.id));
        }
        a.task.reset();
        a.placeId = -1;
    }

    private void mortalityStep() {
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (!a.alive) continue;
            double annual = p.population.adultMortalityPerYear;
            if (a.age > p.population.elderAge) {
                annual += (a.age - p.population.elderAge) * p.population.oldAgeMortalityPerYear;
            }
            double pDay = -Math.expm1(-annual / p.sim.daysPerYear);
            if (a.rng.chance(pDay)) killAgent(a, DeathCause.OTHER);
        }
    }

    private void birthsStep() {
        var pp = p.population;
        int n = households.size();
        for (int h = 0; h < n; h++) {
            Household hh = households.get(h);
            Agent mother = null, father = null;
            int children = 0;
            boolean anyAlive = false;
            for (int k = 0; k < hh.members.size(); k++) {
                Agent a = agents.get(hh.members.get(k));
                if (!a.alive) continue;
                anyAlive = true;
                if (a.age < pp.adultAge) {
                    children++;
                    continue;
                }
                if (!a.male && a.age <= pp.fertileAgeMax) { // adults only: minors were counted as children above
                    if (mother == null) mother = a;
                } else if (a.male && a.age >= pp.adultAge && a.age <= pp.fertileAgeMax + 12) {
                    if (father == null) father = a;
                }
            }
            if (!anyAlive || hh.homeBuilding < 0 || mother == null || father == null) continue;
            if (closeKin(mother, father)) continue; // a father, son or brother is never a partner (e.g. a grown daughter living with her father)
            if (children >= pp.maxChildrenPerHousehold) continue;
            if (hh.money < pp.birthMinMoney || hh.food < pp.birthMinFood) continue;
            if (mother.mood() < pp.birthMinMood) continue;
            if (rng.chance(pp.birthChancePerDay)) spawnNewborn(hh, mother, father);
        }
    }

    private void spawnNewborn(Household hh, Agent mother, Agent father) {
        Building home = buildings.get(hh.homeBuilding);
        double hx = home.centerX(), hy = home.centerY();
        boolean male = rng.chance(0.5);
        Agent c = newAgent(male, 0.0);
        c.householdId = hh.id;
        c.parentId = mother.id;
        c.secondParentId = father.id;
        c.x = hx;
        c.y = hy;
        c.prevX = hx;
        c.prevY = hy;
        double n = p.population.childTraitNoise;
        c.intellect = clamp01(0.5 * (mother.intellect + father.intellect) + rng.gaussian(0, n));
        c.will = clamp01(0.5 * (mother.will + father.will) + rng.gaussian(0, n));
        c.sociability = clamp01(0.5 * (mother.sociability + father.sociability) + rng.gaussian(0, n));
        c.anxiety = clamp01(0.5 * (mother.anxiety + father.anxiety) + rng.gaussian(0, n));
        c.suggestibility = clamp01(0.5 * (mother.suggestibility + father.suggestibility) + rng.gaussian(0, n));
        c.craft = rng.range(1, 5);
        c.knowledge = rng.range(1, 5);
        c.influence = rng.range(1, 5);
        double an = p.population.childAxisNoise;
        c.eqAxis = clampNeg1To1(0.5 * (mother.eqAxis + father.eqAxis) + rng.gaussian(0, an));
        c.orderAxis = clampNeg1To1(0.5 * (mother.orderAxis + father.orderAxis) + rng.gaussian(0, an));
        c.tradAxis = clampNeg1To1(0.5 * (mother.tradAxis + father.tradAxis) + rng.gaussian(0, an));
        c.coreEq = c.eqAxis;
        c.coreOrder = c.orderAxis;
        c.coreTrad = c.tradAxis;
        c.inhEq = c.eqAxis;
        c.inhOrder = c.orderAxis;
        c.inhTrad = c.tradAxis;
        c.trust = clamp(0.5 * (mother.trust + father.trust) + rng.gaussian(0, 6), 1, 99);
        c.satiety = 70;
        c.energy = 80;
        c.health = 100;
        hh.members.add(c.id);
        births++;
    }

    // =====================================================================
    // Metrics, snapshots, invariants
    // =====================================================================

    private void accumulateTickMetrics() {
        int qSum = 0;
        double pSum = 0;
        for (int si = 0; si < shopIds.length; si++) {
            Org shop = orgs.get(shopIds[si]);
            int q = shop.queue.size();
            shop.queueAccum += q;
            dayQueueSum += q;
            dayQueueSamples++;
            if (q > dayQueueMax) dayQueueMax = q;
            if (q > 0 && !shop.cashierPresent) cashierAbsentTicks++;
            pSum += shop.price;
        }
        if (shopIds.length > 0) {
            double avg = pSum / shopIds.length;
            priceAccum += avg;
            priceSamples++;
            if (avg < priceMin) priceMin = avg;
            if (avg > priceMax) priceMax = avg;
        }
    }

    /** State family policy: daily allowance per child, financed by the municipal sector. */
    private void payChildAllowance() {
        double perChild = p.fiscal.childAllowancePerDay * (sekvestr ? p.fiscal.sekvestrAllowanceFactor : 1.0);
        if (perChild <= 0 || orgs.isEmpty()) return;
        double total = 0;
        for (Household hh : households) {
            int kids = 0;
            for (int k = 0; k < hh.members.size(); k++) {
                Agent a = agents.get(hh.members.get(k));
                if (a.alive && a.age < p.population.workAge) kids++;
            }
            if (kids > 0) {
                double amount = kids * perChild;
                hh.money += amount;
                total += amount;
            }
        }
        if (total > 0) {
            treasury -= total;
            allowancePaid += total;
        }
    }

    /**
     * Wealth levy: every evening a family whose savings exceed fiscal.wealthTaxThreshold pays
     * wealthTaxRatePerYear / daysPerYear of the excess into the treasury. It does not touch wages, so the
     * working poor feel nothing, while the town shares in the fortunes of its merchants and owners.
     */
    private void wealthTaxStep() {
        var f = p.fiscal;
        if (!f.wealthTaxEnabled || f.wealthTaxRatePerYear <= 0) return;
        double daily = f.wealthTaxRatePerYear / p.sim.daysPerYear;
        for (int h = 0; h < households.size(); h++) {
            Household hh = households.get(h);
            if (hh.money <= f.wealthTaxThreshold) continue;
            double tax = (hh.money - f.wealthTaxThreshold) * daily;
            if (tax <= 0) continue;
            hh.money -= tax;
            treasury += tax;
            wealthTaxCollected += tax;
        }
    }

    /**
     * Fiscal policy of the town and its government.
     * 1) Austerity (sekvestr): when the treasury sinks below fiscal.sekvestrDebtLimit, child allowances are cut
     *    (sekvestrAllowanceFactor) and public servants get only a part of their pay (sekvestrWageFactor) and grow
     *    aggrieved; the austerity ends when the treasury recovers above sekvestrEndTreasury.
     * 2) Automatic tax: when autoTaxEnabled (the fiscal.autoTax default, toggled from the Uprava deck), the income
     *    tax creeps up while the treasury is below its target and is cut when the treasury is rich.
     */
    private void fiscalPolicyStep() {
        var f = p.fiscal;
        if (!sekvestr && treasury < f.sekvestrDebtLimit) {
            sekvestr = true;
            squareNews("sekvestr", 2, "Секвестр! Казна в долгу: пособия и жалованье бюджетникам урезаны");
        } else if (sekvestr && treasury > f.sekvestrEndTreasury) {
            sekvestr = false;
            squareNews("sekvestr", 1, "Секвестр отменён: казна расплатилась с долгами");
        }
        if (sekvestr) {
            sekvestrDays++;
            for (int i = 0; i < agents.size(); i++) {
                Agent a = agents.get(i);
                if (!a.alive || a.jobOrg < 0) continue;
                Org o = orgs.get(a.jobOrg);
                if (o.ownerHouseholdId == Org.STATE_OWNER && (o.type == Org.Type.SCHOOL || o.type == Org.Type.ADMIN
                        || o.type == Org.Type.HEALER || o.type == Org.Type.BUILDER)) {
                    addGrievance(a, f.sekvestrGrievancePerDay);
                }
            }
        }
        if (!autoTaxEnabled) return;
        if (treasury < f.taxTreasuryTarget) {
            effectiveTaxRate = Math.min(f.taxMax, effectiveTaxRate + f.taxAdjustPerDay);
        } else if (treasury > f.taxTreasuryTarget * 2.0) {
            effectiveTaxRate = Math.max(f.taxMin, effectiveTaxRate - f.taxAdjustPerDay);
        }
    }

    // =====================================================================
    // The player's levers (Uprava deck): tax rate, automatic tax, bread dole
    // =====================================================================

    /** Today's income tax rate (0..1): the player's setting, drifting with autoTax when it is on. */
    public double taxRate() {
        return effectiveTaxRate;
    }

    /** The player sets the income tax rate; it is kept within sensible limits 0..50%. */
    public void setTaxRate(double rate) {
        double next = clamp(rate, 0.0, 0.5);
        if (Math.abs(next - effectiveTaxRate) < 1e-6) return;
        effectiveTaxRate = next;
        chronicleSameDay("tax", 1, "Управа (вы): подоходный налог — " + Math.round(effectiveTaxRate * 100) + "%");
    }

    public void setAutoTax(boolean on) {
        autoTaxEnabled = on;
    }

    /** How much the bread dole would cost the treasury right now: 1.5 M for every living resident. */
    public double breadDoleCost() {
        int pop = 0;
        for (int i = 0; i < agents.size(); i++) if (agents.get(i).alive) pop++;
        return p.unrest.riotDolePerResident * pop;
    }

    public boolean canDistributeBreadDole() {
        return currentDay() - lastManualDoleDay >= Math.max(1, p.unrest.manualDoleCooldownDays);
    }

    /**
     * The player orders a bread dole from the treasury: every family with living members gets an equal share of
     * unrest.riotDolePerResident per resident; everyone's grievance falls, trust rises a little and unrest cools.
     * It works even while an uprising is going on (the council buys peace), but not more often than once a month.
     */
    public boolean distributeBreadDole() {
        if (!canDistributeBreadDole()) return false;
        var up = p.unrest;
        int pop = 0, aliveHh = 0;
        for (int i = 0; i < agents.size(); i++) if (agents.get(i).alive) pop++;
        for (int h = 0; h < households.size(); h++) {
            Household hh = households.get(h);
            for (int k = 0; k < hh.members.size(); k++) {
                if (agents.get(hh.members.get(k)).alive) { aliveHh++; break; }
            }
        }
        double total = up.riotDolePerResident * pop;
        if (total <= 0 || aliveHh == 0) return false;
        treasury -= total;
        dolePaid += total;
        double per = total / aliveHh;
        for (int h = 0; h < households.size(); h++) {
            Household hh = households.get(h);
            for (int k = 0; k < hh.members.size(); k++) {
                if (agents.get(hh.members.get(k)).alive) { hh.money += per; break; }
            }
        }
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (!a.alive) continue;
            a.grievance = Math.max(0.0, a.grievance - up.manualDoleGrievanceRelief);
            a.trust = clamp(a.trust + up.manualDoleTrustGain, 0.0, 100.0);
        }
        unrest = Math.max(0.0, unrest - up.manualDoleUnrestRelief);
        manualDoles++;
        lastManualDoleDay = currentDay();
        chronicle("dole", 2, "Управа (вы): хлебная выдача — " + Math.round(total) + " М на семьи" + (rioting ? " (во время бунта)" : ""),
                mapSize / 2.0 + 0.5, mapSize / 2.0 + 0.5);
        return true;
    }

    /** How many days are left before the player can call the next festival (0 = ready). */
    public int festivalCooldownLeft() {
        return Math.max(0, p.social.festivalCallCooldownDays - (currentDay() - lastPlayerFestivalDay));
    }

    /** The player may call a festival today: festivals are on, the treasury can pay for it and the cooldown is over. */
    public boolean canHoldFestival() {
        var s = p.social;
        return s.festivalsEnabled && festivalCooldownLeft() <= 0 && treasury >= s.festivalCallCost;
    }

    /**
     * The player's own lever: a festival in the town square paid from the treasury (social.festivalCallCost).
     * Everyone's grievance falls by festivalCallGrievanceRelief, trust rises by festivalCallTrustGain, unrest cools by
     * festivalCallUnrestRelief; the whole day is a festival (confetti, hearts, news), then the cooldown runs.
     */
    public boolean holdFestival() {
        if (!canHoldFestival()) return false;
        var s = p.social;
        treasury -= s.festivalCallCost;
        festivalsSpent += s.festivalCallCost;
        // the money goes to the families as treat money (it stays in the town and is spent in the shops)
        int aliveHh = 0;
        for (int h = 0; h < households.size(); h++) {
            Household hh = households.get(h);
            for (int k = 0; k < hh.members.size(); k++) {
                if (agents.get(hh.members.get(k)).alive) { aliveHh++; break; }
            }
        }
        if (aliveHh > 0) {
            double per = s.festivalCallCost / aliveHh;
            for (int h = 0; h < households.size(); h++) {
                Household hh = households.get(h);
                for (int k = 0; k < hh.members.size(); k++) {
                    if (agents.get(hh.members.get(k)).alive) { hh.money += per; break; }
                }
            }
        }
        festivalsCalled++;
        festivalsHeld++;
        lastPlayerFestivalDay = currentDay();
        lastFestivalDay = currentDay();
        festivalCelebratedDay = currentDay();
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (!a.alive) continue;
            a.grievance = Math.max(0.0, a.grievance - s.festivalCallGrievanceRelief);
            a.trust = clamp(a.trust + s.festivalCallTrustGain, 0.0, 100.0);
        }
        unrest = Math.max(0.0, unrest - s.festivalCallUnrestRelief);
        squareNews("festival", 2, "Управа (вы): праздник в уезде — обида −" + f1(s.festivalCallGrievanceRelief)
                + ", доверие +" + f1(s.festivalCallTrustGain) + ", смута −" + Math.round(s.festivalCallUnrestRelief));
        return true;
    }

    private static String f1(double v) {
        return String.format(java.util.Locale.ROOT, "%.1f", v);
    }

    // =====================================================================
    // Chronicle (town news), goals (the council's agenda) and the town rating
    // =====================================================================

    /** Adds a news item to the town chronicle (the last CHRONICLE_MAX items are kept). */
    public void chronicle(String kind, int tier, String text, double x, double y) {
        chronicle.addLast(new ChronicleEvent(++chronicleSeq, currentDay(), kind, tier, text, x, y));
        while (chronicle.size() > CHRONICLE_MAX) chronicle.pollFirst();
    }

    /** Like chronicle(), but two news items of the same kind on the same day are merged into one (tax clicks etc.). */
    private void chronicleSameDay(String kind, int tier, String text) {
        ChronicleEvent last = chronicle.peekLast();
        if (last != null && last.day == currentDay() && last.kind.equals(kind)) chronicle.pollLast();
        chronicle(kind, tier, text, -1, -1);
    }

    private void squareNews(String kind, int tier, String text) {
        chronicle(kind, tier, text, mapSize / 2.0 + 0.5, mapSize / 2.0 + 0.5);
    }

    /** The family name in the genitive ("семьи Колодцевой / Колодцева / Лугового"): news lines read naturally. */
    private String householdSurname(int householdId) {
        if (householdId < 0 || householdId >= households.size()) return "?";
        Household hh = households.get(householdId);
        Agent pick = null;
        for (int k = 0; k < hh.members.size(); k++) {
            Agent a = agents.get(hh.members.get(k));
            if (!a.alive) continue;
            if (pick == null) pick = a;
            if (a.male) { pick = a; break; } // the masculine form of the family name is the base one
        }
        if (pick == null) return "неизвестной семьи";
        String name = pick.name;
        int sp = name.lastIndexOf(' ');
        return genitiveSurname(sp >= 0 ? name.substring(sp + 1) : name, !pick.male);
    }

    /** Genitive of a town surname: Колодцев -> Колодцева, Колодцева -> Колодцевой, Луговой -> Лугового, Луговая -> Луговой. */
    static String genitiveSurname(String surname, boolean female) {
        if (surname == null || surname.isEmpty()) return "";
        if (!female) {
            if (surname.endsWith("ой") || surname.endsWith("ый") || surname.endsWith("ий")) {
                return surname.substring(0, surname.length() - 2) + "ого";
            }
            return surname + "а"; // Колодцев -> Колодцева, Ткачёв -> Ткачёва
        }
        if (surname.endsWith("ая")) return surname.substring(0, surname.length() - 2) + "ой";
        if (surname.endsWith("яя")) return surname.substring(0, surname.length() - 2) + "ей";
        if (surname.endsWith("ова") || surname.endsWith("ева") || surname.endsWith("ёва")
                || surname.endsWith("ина") || surname.endsWith("ына")) {
            return surname.substring(0, surname.length() - 1) + "ой";
        }
        if (surname.endsWith("а")) {
            char prev = surname.length() >= 2 ? Character.toLowerCase(surname.charAt(surname.length() - 2)) : ' ';
            boolean sibilant = "гкхжчшщ".indexOf(prev) >= 0;
            return surname.substring(0, surname.length() - 1) + (sibilant ? "и" : "ы");
        }
        if (surname.endsWith("я")) return surname.substring(0, surname.length() - 1) + "и";
        return surname;
    }

    public static String kindLabel(Building.Type kind) {
        if (kind == null) return "—";
        return switch (kind) {
            case SHOP -> "лавка";
            case FARM -> "хутор";
            case SCHOOL -> "школа";
            case HOSPITAL -> "больница";
            case TOWN_HALL -> "управа";
            case HOUSE -> "дом";
            case LAMP -> "фонарь";
            case TREE -> "дерево";
            default -> "стройка";
        };
    }

    private int countBuilt(Building.Type type) {
        int n = 0;
        for (int i = 0; i < buildings.size(); i++) if (buildings.get(i).type == type) n++;
        return n;
    }

    private int countPrivateFirms() {
        int n = 0;
        for (int i = 0; i < orgs.size(); i++) if (orgs.get(i).ownerHouseholdId >= 0) n++;
        for (int i = 0; i < buildings.size(); i++) {
            Building b = buildings.get(i);
            if (b.type == Building.Type.CONSTRUCTION && b.plannedOwnerHouseholdId >= 0) n++;
        }
        return n;
    }

    private double meanTrustNow() {
        double s = 0; int n = 0;
        for (int i = 0; i < agents.size(); i++) { Agent a = agents.get(i); if (a.alive) { s += a.trust; n++; } }
        return n > 0 ? s / n : 0;
    }

    private double meanSatietyNow() {
        double s = 0; int n = 0;
        for (int i = 0; i < agents.size(); i++) { Agent a = agents.get(i); if (a.alive) { s += a.satiety; n++; } }
        return n > 0 ? s / n : 0;
    }

    private double meanGrievanceNow() {
        double s = 0; int n = 0;
        for (int i = 0; i < agents.size(); i++) { Agent a = agents.get(i); if (a.alive) { s += a.grievance; n++; } }
        return n > 0 ? s / n : 0;
    }

    /** Current value of the measure a goal watches. */
    public double goalValue(Goal g) {
        return switch (g.metric) {
            case "trust" -> meanTrustNow();
            case "grievance" -> meanGrievanceNow();
            case "satiety" -> meanSatietyNow();
            case "treasury" -> treasury;
            case "weddings" -> weddings;
            case "firmsFounded" -> privateFirmsFounded;
            case "schools" -> countBuilt(Building.Type.SCHOOL);
            case "hospitals" -> countBuilt(Building.Type.HOSPITAL);
            case "shops" -> countBuilt(Building.Type.SHOP);
            case "roadsPaved" -> roadsPaved;
            case "newcomers" -> newcomerFamilies;
            case "festivalsCalled" -> festivalsCalled;
            case "calm" -> currentDay() - Math.max(lastRiotDay, 0);
            default -> 0;
        };
    }

    /** Progress of a goal from 0 (just set) to 1 (reached). A setback (e.g. a new riot for a calm spell) drops it again. */
    public double goalProgress(Goal g) {
        double span = g.target - g.from;
        if (Math.abs(span) < 1e-9) return 1.0;
        return clamp((goalValue(g) - g.from) / span, 0.0, 1.0);
    }

    private static final class GCand {
        final String text, metric;
        final double from, target;
        final int rt, rg;
        GCand(String text, String metric, double from, double target, int rt, int rg) {
            this.text = text; this.metric = metric; this.from = from; this.target = target; this.rt = rt; this.rg = rg;
        }
    }

    private boolean goalMetricActive(String metric) {
        for (int i = 0; i < goals.size(); i++) if (goals.get(i).metric.equals(metric)) return true;
        return false;
    }

    /** A new goal that makes sense for the town right now (never two goals about the same measure). */
    private Goal makeGoal() {
        ArrayList<GCand> c = new ArrayList<>();
        double mt = meanTrustNow(), ms = meanSatietyNow(), mg = meanGrievanceNow();
        if (!goalMetricActive("trust") && mt < 78.0) {
            double tgt = Math.min(84.0, Math.round(mt) + 6.0);
            c.add(new GCand("Поднять доверие жителей до " + (int) tgt + "%", "trust", mt, tgt, 2, 1));
        }
        if (!goalMetricActive("grievance") && mg > 2.0) {
            double tgt = Math.max(1.2, mg * 0.6);
            c.add(new GCand("Снизить среднюю обиду до " + String.format(java.util.Locale.ROOT, "%.1f", tgt).replace('.', ','), "grievance", mg, tgt, 2, 1));
        }
        if (!goalMetricActive("treasury")) {
            double tgt = Math.max(1500.0, Math.ceil((treasury + 2000.0) / 100.0) * 100.0);
            c.add(new GCand("Накопить в казне " + (int) tgt + " М", "treasury", treasury, tgt, 1, 1));
        }
        if (!goalMetricActive("satiety") && ms < 79.0) {
            double tgt = Math.min(83.0, Math.round(ms) + 3.0);
            c.add(new GCand("Поднять сытость жителей до " + (int) tgt + "%", "satiety", ms, tgt, 2, 1));
        }
        if (!goalMetricActive("weddings")) {
            c.add(new GCand("Сыграть 4 свадьбы", "weddings", weddings, weddings + 4, 2, 0));
        }
        if (!goalMetricActive("firmsFounded") && p.enterprise.enabled && countPrivateFirms() < p.enterprise.maxPrivateFirms) {
            c.add(new GCand("Открыть новую частную фирму", "firmsFounded", privateFirmsFounded, privateFirmsFounded + 1, 1, 0));
        }
        int residents = 0, pupils = 0;
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (!a.alive) continue;
            residents++;
            if (a.age >= p.population.schoolAgeMin && a.age < p.population.workAge) pupils++;
        }
        int schools = countBuilt(Building.Type.SCHOOL), hospitals = countBuilt(Building.Type.HOSPITAL), shops = countBuilt(Building.Type.SHOP);
        if (!goalMetricActive("schools") && p.town.civicEnabled && residents > 0 && pupils / (p.town.pupilsPerSchool * Math.max(1, schools)) > 0.9) {
            c.add(new GCand("Построить новую школу", "schools", schools, schools + 1, 1, 1));
        }
        if (!goalMetricActive("hospitals") && p.town.civicEnabled && residents > 0 && residents / (p.town.residentsPerHospital * Math.max(1, hospitals)) > 0.95) {
            c.add(new GCand("Построить новую больницу", "hospitals", hospitals, hospitals + 1, 1, 1));
        }
        if (!goalMetricActive("shops") && p.town.civicEnabled && residents > 0 && residents / (p.town.residentsPerShop * Math.max(1, shops)) > 1.0) {
            c.add(new GCand("Открыть новую лавку", "shops", shops, shops + 1, 1, 1));
        }
        if (!goalMetricActive("roadsPaved") && p.expansion.roadsEnabled) {
            c.add(new GCand("Замостить ещё 12 клеток улиц", "roadsPaved", roadsPaved, roadsPaved + 12, 1, 0));
        }
        if (!goalMetricActive("newcomers") && p.population.migrationEnabled) {
            c.add(new GCand("Принять ещё 2 семьи переселенцев", "newcomers", newcomerFamilies, newcomerFamilies + 2, 1, 0));
        }
        if (!goalMetricActive("calm")) {
            double calm = currentDay() - Math.max(lastRiotDay, 0);
            c.add(new GCand("Прожить 240 дней без бунтов", "calm", calm, calm + 240, 2, 1));
        }
        if (!goalMetricActive("festivalsCalled") && p.social.festivalsEnabled) {
            c.add(new GCand("Устроить праздник в уезде (управа)", "festivalsCalled", festivalsCalled, festivalsCalled + 1, 2, 0));
        }
        if (c.isEmpty()) return null;
        GCand k = c.get(goalRng.nextInt(c.size()));
        return new Goal(++goalSeq, k.text, k.metric, k.from, k.target, k.rt, k.rg, currentDay());
    }

    private void refillGoals() {
        for (int guard = 0; guard < 6 && goals.size() < 3; guard++) {
            Goal g = makeGoal();
            if (g == null) break;
            goals.add(g);
        }
    }

    /**
     * Daily agenda check: when a goal is reached the council rewards the town (a little trust and grievance relief
     * for everyone, chronicled as a completed goal), the goal leaves the agenda and a new one takes its place.
     */
    private void goalsStep() {
        for (int i = goals.size() - 1; i >= 0; i--) {
            Goal g = goals.get(i);
            if (goalProgress(g) < 0.999999) {
                // an agenda goal that has not been reached in two years is dropped and replaced (the town moves on)
                if (currentDay() - g.createdDay > 720) goals.remove(i);
                continue;
            }
            goalsDone++;
            for (int j = 0; j < agents.size(); j++) {
                Agent a = agents.get(j);
                if (!a.alive) continue;
                a.trust = clamp(a.trust + g.rewardTrust, 0.0, 100.0);
                a.grievance = Math.max(0.0, a.grievance - g.rewardGrievance);
            }
            squareNews("goal", 2, "Цель выполнена: " + g.text + " (" + g.rewardText() + ")");
            goals.remove(i);
        }
        refillGoals();
    }

    /**
     * The town's rating from 0 to 5 stars, live: trust (up to 1.2), food (0.8), low grievance (0.8), calm (0.7),
     * a healthy treasury (0.6), peace since the last uprising (0.5) and a comfortable, paved town (0.4).
     */
    public double townRating() {
        double r = 0;
        r += 1.2 * clamp01((meanTrustNow() - 20.0) / 55.0);
        r += 0.8 * clamp01((meanSatietyNow() - 40.0) / 40.0);
        r += 0.8 * clamp01(1.0 - meanGrievanceNow() / 30.0);
        r += 0.7 * clamp01(1.0 - unrest / 70.0);
        r += 0.6 * clamp01((treasury + 30000.0) / 30500.0);
        double peace = lastRiotDay < 0 ? 1.0 : clamp01(1.0 - (currentDay() - lastRiotDay) / 360.0);
        r += 0.5 * peace;
        r += 0.4 * clamp01(0.5 * homeShare(true) + 0.35 * homeShare(false) + 0.15 * Math.min(1.0, roadsPaved / 30.0));
        return clamp(r, 0.0, 5.0);
    }

    /** A shop left without a cashier raises the offered wage every day until someone takes the seat. */
    private void raiseWagesForVacancies() {
        double growth = p.market.vacancyWageGrowth;
        if (growth <= 0) return;
        for (int si = 0; si < shopIds.length; si++) {
            Org shop = orgs.get(shopIds[si]);
            for (Org.Slot sl : shop.slots) {
                if (sl.workerId >= 0) continue;
                double cap = sl.baseWagePerHour * p.market.vacancyWageCapMultiplier;
                double wage = Math.min(cap, sl.wagePerHour * (1.0 + growth));
                sl.wagePerHour = Math.round(wage * 100.0) / 100.0;
            }
        }
    }

    /**
     * Daily settlement of all organisations. Municipal revenue and spending goes into one town treasury. A private
     * firm keeps enterprise.keepCash as working capital; the rest of its daily cash is profit: the treasury takes
     * enterprise.profitTaxRate of it, the owner's family gets the rest. A loss is covered by the owner's family and,
     * if they cannot, by the treasury (a subsidy); a firm whose family died out passes to the town.
     */
    private void settleOrgs() {
        var ep = p.enterprise;
        for (int oi = 0; oi < orgs.size(); oi++) {
            Org org = orgs.get(oi);
            if (org.ownerHouseholdId == Org.STATE_OWNER) {
                treasury += org.cash;
                org.cash = 0;
                continue;
            }
            Household owner = org.ownerHouseholdId >= 0 && org.ownerHouseholdId < households.size()
                    ? households.get(org.ownerHouseholdId) : null;
            if (owner == null || !anyAlive(owner)) {
                org.ownerHouseholdId = Org.STATE_OWNER;
                treasury += org.cash;
                org.cash = 0;
                continue;
            }
            if (org.cash > 0 && ep.franchiseFeePerDay > 0) {
                double fee = Math.min(org.cash, ep.franchiseFeePerDay);
                org.cash -= fee;
                treasury += fee;
                enterpriseTax += fee; // patents and fees of private firms
            }
            if (org.cash > ep.keepCash) {
                double profit = org.cash - ep.keepCash;
                double tax = profit * ep.profitTaxRate;
                treasury += tax;
                enterpriseTax += tax;
                owner.money += profit - tax;
                privateProfit += profit - tax;
                org.cash = ep.keepCash;
            } else if (org.cash < 0) {
                double deficit = -org.cash;
                double pay = Math.min(owner.money, deficit);
                owner.money -= pay;
                double rest = deficit - pay;
                org.cash = 0;
                if (rest > 0) {
                    treasury -= rest;
                    privateSubsidies += rest;
                }
            }
        }
    }

    private boolean anyAlive(Household hh) {
        for (int k = 0; k < hh.members.size(); k++) {
            if (agents.get(hh.members.get(k)).alive) return true;
        }
        return false;
    }

    /** Farm output is not stored forever: a small share spoils every day. */
    private void spoilFarmStock() {
        int wi = weather.ordinal();
        double weatherFactor = wi < p.nature.spoilageFactor.length ? p.nature.spoilageFactor[wi] : 1.0;
        double rate = p.kinds.farm.spoilagePerDay * weatherFactor;
        if (rate <= 0) return;
        for (int fi = 0; fi < farmIds.length; fi++) {
            Org farm = orgs.get(farmIds[fi]);
            if (farm.stock > 0) {
                double lost = farm.stock * rate;
                farm.stock -= lost;
                spoiledFood += lost;
            }
        }
    }

    /** Unused trails are slowly reclaimed by grass; busy routes stay worn. */
    private void decayWear() {
        double k = 1.0 - p.sim.pathWearDecayPerDay;
        if (k >= 1.0) return;
        float kf = (float) Math.max(0.0, k);
        for (int i = 0; i < wear.length; i++) wear[i] *= kf;
    }

    /** Daily housing step: property tax, arrears, eviction, and moving back into vacant municipal houses. */
    private void housingStep() {
        double tax = p.fiscal.housingTaxPerDay;
        double evictionLimit = p.fiscal.evictionArrears;
        for (int h = 0; h < households.size(); h++) {
            Household hh = households.get(h);
            if (hh.homeBuilding < 0) continue;
            boolean anyAlive = false;
            for (int k = 0; k < hh.members.size(); k++) {
                if (agents.get(hh.members.get(k)).alive) { anyAlive = true; break; }
            }
            if (!anyAlive) {
                Building b = buildings.get(hh.homeBuilding);
                if (b.householdId == hh.id) b.householdId = -1;
                hh.homeBuilding = -1;
                hh.taxArrears = 0;
                continue;
            }
            if (tax > 0) {
                double paid = Math.min(tax, hh.money);
                hh.money -= paid;
                treasury += paid;
                housingTaxCollected += paid;
                double unpaid = tax - paid;
                if (unpaid > 1e-9) hh.taxArrears += unpaid;
                else hh.taxArrears = Math.max(0, hh.taxArrears - tax * 0.5);
            }
            if (hh.taxArrears >= evictionLimit) evict(hh);
        }
        // homeless families that have saved enough rent a vacant municipal house
        double deposit = p.fiscal.homelessDeposit;
        for (int h = 0; h < households.size(); h++) {
            Household hh = households.get(h);
            if (hh.homeBuilding >= 0 || hh.money < deposit) continue;
            int houseIdx = findVacantHouse();
            if (houseIdx < 0) break;
            hh.money -= deposit;
            treasury += deposit;
            Building b = buildings.get(houseIdx);
            b.householdId = hh.id;
            hh.homeBuilding = houseIdx;
            hh.taxArrears = 0;
        }
    }

    private int findVacantHouse() {
        for (int i = 0; i < buildings.size(); i++) {
            Building b = buildings.get(i);
            if (b.type == Building.Type.HOUSE && b.householdId < 0) return i;
        }
        return -1;
    }

    // =====================================================================
    // Construction: founders' sites and grown-up children building their own house
    // =====================================================================

    /**
     * Starts a construction project on the next free lot along the streets and opens a builders' brigade for it.
     * plannedAgent >= 0: a grown-up child whose family commissioned a house; -1: municipal project.
     */
    private boolean startConstruction(int plannedAgent, Building.Type kind) {
        int[] lot = nextLot();
        if (lot == null) return false;
        return startConstructionAt(lot[0], lot[1], kind, plannedAgent);
    }

    /** Starts a construction site of the given kind on a chosen free cell; small amenity works get a one-man brigade. */
    private boolean startConstructionAt(int x, int y, Building.Type kind, int plannedAgent) {
        return startConstructionAt(x, y, kind, plannedAgent, Org.STATE_OWNER);
    }

    private boolean startConstructionAt(int x, int y, Building.Type kind, int plannedAgent, int ownerHouseholdId) {
        if (!isFree(x, y)) return false;
        occupied[x][y] = true;
        Building b = new Building(buildings.size(), Building.Type.CONSTRUCTION, x, y);
        b.plannedType = kind;
        b.plannedAgent = plannedAgent;
        b.plannedOwnerHouseholdId = ownerHouseholdId;
        buildings.add(b);
        Org org = new Org(orgs.size(), Org.Type.BUILDER, b.id);
        org.openTick = hourToTick(p.kinds.builders.openHour);
        org.closeTick = hourToTick(p.kinds.builders.closeHour);
        int seats = (kind == Building.Type.LAMP || kind == Building.Type.TREE) ? 1 : p.kinds.builders.slots;
        for (int s = 0; s < seats; s++) {
            org.slots.add(new Org.Slot(org.id, "строитель", p.kinds.builders.wagePerHour, org.openTick, org.closeTick));
        }
        org.vacantSlots = org.slots.size();
        b.orgId = org.id;
        orgs.add(org);
        constructionStarted++;
        return true;
    }

    /** Frees the builders of a finished site: the brigade is disbanded and its workers go looking for a new job. */
    private void disbandBrigade(Building b) {
        if (b.orgId < 0 || b.orgId >= orgs.size()) return;
        Org org = orgs.get(b.orgId);
        for (int k = 0; k < org.slots.size(); k++) {
            Org.Slot sl = org.slots.get(k);
            int wid = sl.workerId;
            sl.workerId = -1;
            if (wid < 0) continue;
            Agent w = agents.get(wid);
            if (w.jobOrg == org.id) { w.jobOrg = -1; w.jobSlot = -1; }
            if (w.alive && w.task.type == TaskType.WORK && w.task.orgId == org.id) finishTask(w);
        }
        org.vacantSlots = 0;
    }

    /** The site is finished: it becomes what was planned (house, shop, school, hospital, lamp, tree). */
    private void completeSite(Building b) {
        if (b.type != Building.Type.CONSTRUCTION) return;
        Building.Type kind = b.plannedType;
        int ownerHh = b.plannedOwnerHouseholdId;
        b.type = kind;
        b.progress = 1.0;
        b.builtTick = tick;
        disbandBrigade(b);
        switch (kind) {
            case HOUSE -> {
                housesBuilt++;
                int moverId = b.plannedAgent;
                if (moverId >= 0 && moverId < agents.size()) {
                    Agent mover = agents.get(moverId);
                    Integer partnerId = engagedPartner.remove(moverId);
                    if (partnerId != null && partnerId >= 0 && partnerId < agents.size() && mover.alive && agents.get(partnerId).alive) {
                        // an engaged couple moves into the house together (see pairingStep)
                        formCouple(mover, agents.get(partnerId), b.id);
                    } else if (mover.alive && mover.householdId >= 0 && mover.householdId < households.size()) {
                        Household old = households.get(mover.householdId);
                        if (old.members.size() > 1 && old.members.remove(Integer.valueOf(moverId))) {
                            var cp = p.construction;
                            Household fresh = new Household(households.size());
                            fresh.homeBuilding = b.id;
                            fresh.money = old.money * cp.leaveShare;
                            old.money -= fresh.money;
                            fresh.food = old.food * cp.leaveShare;
                            old.food -= fresh.food;
                            fresh.members.add(moverId);
                            households.add(fresh);
                            mover.householdId = fresh.id;
                            b.householdId = fresh.id;
                            if (mover.task.type == TaskType.SLEEP || mover.task.type == TaskType.EAT
                                    || mover.task.type == TaskType.IDLE) {
                                finishTask(mover); // the next decision will use his own new home
                            }
                        }
                    }
                }
            }
            case SHOP -> {
                if (b.plannedOwnerHouseholdId >= 0 && p.enterprise.enabled) {
                    // a private shop opens with empty shelves at the common town price (the farms restock it on credit)
                    openShop(b, 0.0, 0.0, averageShopPrice(), b.plannedOwnerHouseholdId);
                    privateFirmsFounded++;
                } else {
                    // a new municipal shop opens with empty shelves (the farms restock it) at the common market price
                    openShop(b, 0.0, 0.0, averageShopPrice());
                    civicBuilt++;
                }
            }
            case FARM -> {
                openFarm(b, b.plannedOwnerHouseholdId);
                privateFirmsFounded++;
            }
            case SCHOOL -> {
                openSchool(b);
                civicBuilt++;
            }
            case HOSPITAL -> {
                openHospital(b);
                civicBuilt++;
            }
            case LAMP -> lampsBuilt++;
            case TREE -> {
                b.growth = 0.0; // fresh sapling, grows in applyTreeGrowth()
                treesPlanted++;
            }
            default -> { }
        }
        // news for the chronicle: only things the player can see and care about
        String news = switch (kind) {
            case HOUSE -> {
                String who = householdAt(b);
                yield who != null ? "Новоселье: дом семьи " + who + " готов" : "Новый дом готов";
            }
            case SHOP -> ownerHh >= 0
                    ? "Частная лавка семьи " + householdSurname(ownerHh) + " открылась"
                    : "Открылась городская лавка";
            case FARM -> ownerHh >= 0
                    ? "Частный хутор семьи " + householdSurname(ownerHh) + " открылся"
                    : "Открылся городской хутор";
            case SCHOOL -> "Открылась новая школа";
            case HOSPITAL -> "Открылась новая больница";
            default -> null;
        };
        if (news != null) {
            int tier = (kind == Building.Type.SCHOOL || kind == Building.Type.HOSPITAL) ? 2 : 1;
            chronicle("build", tier, news, b.x + 0.5, b.y + 0.5);
        }
    }

    /** Surname of the family living in a house (by householdId or the household's homeBuilding), or null. */
    private String householdAt(Building b) {
        if (b.householdId >= 0 && b.householdId < households.size()) return householdSurname(b.householdId);
        for (int i = 0; i < households.size(); i++) {
            if (households.get(i).homeBuilding == b.id) return householdSurname(i);
        }
        return null;
    }

    // =====================================================================
    // Private enterprise: households found their own shops and farms
    // =====================================================================

    private boolean householdOwnsFirm(int householdId) {
        for (int i = 0; i < orgs.size(); i++) {
            if (orgs.get(i).ownerHouseholdId == householdId) return true;
        }
        for (int i = 0; i < buildings.size(); i++) {
            Building b = buildings.get(i);
            if (b.type == Building.Type.CONSTRUCTION && b.plannedOwnerHouseholdId == householdId) return true;
        }
        return false;
    }

    private boolean householdHasPendingSite(int householdId) {
        for (int i = 0; i < buildings.size(); i++) {
            Building b = buildings.get(i);
            if (b.type != Building.Type.CONSTRUCTION) continue;
            if (b.plannedType == Building.Type.HOUSE && b.plannedAgent >= 0) {
                if (agents.get(b.plannedAgent).householdId == householdId) return true;
            } else if (b.plannedOwnerHouseholdId == householdId) {
                return true;
            }
        }
        return false;
    }

    /**
     * Private initiative. A few times a year a wealthy household with an enterprising adult (craft, will, no
     * strong egalitarian streak) founds a firm: a private shop or a farm (hutor), whichever service is shorter.
     * The family pays for the construction itself (to the treasury, like any building); builders raise it like any
     * other site. One family — one firm; at most enterprise.maxPrivateFirms private firms at once.
     */
    private void enterpriseStep() {
        var ep = p.enterprise;
        if (!ep.enabled) return;
        int privateActive = 0, pendingPrivate = 0, farms = 0, shops = 0, residents = 0;
        for (int i = 0; i < orgs.size(); i++) if (orgs.get(i).ownerHouseholdId >= 0) privateActive++;
        for (int i = 0; i < buildings.size(); i++) {
            Building b = buildings.get(i);
            Building.Type kind = b.type == Building.Type.CONSTRUCTION ? b.plannedType : b.type;
            if (kind == Building.Type.FARM) farms++;
            else if (kind == Building.Type.SHOP) shops++;
            if (b.type == Building.Type.CONSTRUCTION && b.plannedOwnerHouseholdId >= 0) pendingPrivate++;
        }
        if (privateActive + pendingPrivate >= ep.maxPrivateFirms) return;
        if (!rng.chance(ep.foundChancePerDay)) return;
        for (int i = 0; i < agents.size(); i++) if (agents.get(i).alive) residents++;
        double farmLoad = residents / Math.max(1.0, ep.farmResidentsNorm * Math.max(1, farms));
        double shopLoad = residents / Math.max(1.0, ep.shopResidentsNorm * Math.max(1, shops));
        Building.Type kind;
        double cost;
        if (ep.allowPrivateFarm && (!ep.allowPrivateShop || farmLoad >= shopLoad)) {
            kind = Building.Type.FARM;
            cost = ep.farmCost;
        } else if (ep.allowPrivateShop) {
            kind = Building.Type.SHOP;
            cost = p.kinds.shop.cost;
        } else {
            return;
        }
        Household best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (int h = 0; h < households.size(); h++) {
            Household hh = households.get(h);
            if (hh.homeBuilding < 0 || hh.money < cost + ep.founderReserve) continue;
            if (householdHasPendingSite(hh.id) || householdOwnsFirm(hh.id)) continue;
            for (int k = 0; k < hh.members.size(); k++) {
                Agent a = agents.get(hh.members.get(k));
                if (!a.alive || a.age < p.population.adultAge || a.age > ep.founderMaxAge) continue;
                if (a.craft < ep.founderMinCraft || a.will < ep.founderMinWill || a.eqAxis > ep.founderMaxEq) continue;
                double score = a.craft + 0.5 * a.influence + 30.0 * a.will - 20.0 * Math.max(0.0, a.eqAxis)
                        + 0.05 * hh.money;
                if (score > bestScore) {
                    bestScore = score;
                    best = hh;
                }
                break;
            }
        }
        if (best == null) return;
        int[] lot = nextLot();
        if (lot == null) return;
        best.money -= cost;
        treasury += cost;
        if (!startConstructionAt(lot[0], lot[1], kind, -1, best.id)) {
            best.money += cost; // nowhere to build
            treasury -= cost;
        }
    }

    // =====================================================================
    // Family formation: couples, their own household and children (the next generation)
    // =====================================================================

    /** True when a house under construction is already planned for this agent (he/she will move in when it is built). */
    private boolean isPlannedForHouse(int agentId) {
        for (int i = 0; i < buildings.size(); i++) {
            Building b = buildings.get(i);
            if (b.type == Building.Type.CONSTRUCTION && b.plannedType == Building.Type.HOUSE && b.plannedAgent == agentId) return true;
        }
        return false;
    }

    private int activeHouseSites() {
        int n = 0;
        for (int i = 0; i < buildings.size(); i++) {
            Building b = buildings.get(i);
            if (b.type == Building.Type.CONSTRUCTION && b.plannedType == Building.Type.HOUSE) n++;
        }
        return n;
    }

    /** True when {@code parent} is the father or the mother of {@code child} (both parents are remembered). */
    private static boolean isParentOf(Agent parent, Agent child) {
        return child.parentId == parent.id || child.secondParentId == parent.id;
    }

    /** True when two agents share at least one parent (siblings). */
    private static boolean areSiblings(Agent a, Agent b) {
        return (a.parentId >= 0 && (a.parentId == b.parentId || a.parentId == b.secondParentId))
                || (a.secondParentId >= 0 && (a.secondParentId == b.parentId || a.secondParentId == b.secondParentId));
    }

    /** Parents, children and siblings never become partners. */
    private boolean closeKin(Agent a, Agent b) {
        return isParentOf(a, b) || isParentOf(b, a) || areSiblings(a, b);
    }

    /** A household counts as having a partner for this agent if it holds an unrelated adult of the opposite sex. */
    private boolean hasPartnerAtHome(Agent a) {
        Household hh = households.get(a.householdId);
        for (int k = 0; k < hh.members.size(); k++) {
            Agent b = agents.get(hh.members.get(k));
            if (!b.alive || b.id == a.id || b.age < p.population.adultAge || b.male == a.male) continue;
            if (!closeKin(a, b)) return true;
        }
        return false;
    }

    /**
     * Daily family formation: a single adult (no partner at home, not engaged, no house under construction for them)
     * may meet a suitable single adult of the opposite sex — the best known and liked one, with a dash of chance.
     * The couple either moves into a vacant municipal house at once, or the wealthier of the two families pays for
     * a new log house (the same price and reserve as for a grown child); they move in together when it is finished.
     * Only adults of fertile age pair (women up to fertileAgeMax, men up to fertileAgeMax + 12), like in births.
     */
    private void pairingStep() {
        var pp = p.population;
        var cp = p.construction;
        if (!pp.pairingEnabled || !pp.birthsEnabled) return;
        engagedPartner.entrySet().removeIf(e -> !agents.get(e.getKey()).alive || !agents.get(e.getValue()).alive);
        ArrayList<Agent> women = new ArrayList<>(), men = new ArrayList<>();
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (!a.alive || a.age < pp.adultAge) continue;
            if (isPlannedForHouse(a.id) || engagedPartner.containsKey(a.id) || engagedPartner.containsValue(a.id)) continue;
            if (hasPartnerAtHome(a)) continue;
            if (a.male) {
                if (a.age <= pp.fertileAgeMax + 12) men.add(a);
            } else if (a.age <= pp.fertileAgeMax) {
                women.add(a);
            }
        }
        if (women.isEmpty() || men.isEmpty()) return;
        shuffle(women);
        for (int wi = 0; wi < women.size(); wi++) {
            Agent w = women.get(wi);
            if (!w.alive || !rng.chance(pp.pairChancePerDay)) continue;
            Agent best = null;
            double bestScore = -Double.MAX_VALUE;
            for (int mi = 0; mi < men.size(); mi++) {
                Agent m = men.get(mi);
                if (!m.alive || m.householdId == w.householdId || hasPartnerAtHome(m)) continue;
                if (m.age < pp.adultAge || m.age > pp.fertileAgeMax + 12) continue;
                if (engagedPartner.containsKey(m.id) || engagedPartner.containsValue(m.id)) continue;
                if (closeKin(w, m)) continue;
                double affinity = w.opinions.getOrDefault(m.id, 0f) + m.opinions.getOrDefault(w.id, 0f);
                double score = affinity + rng.range(0.0, 25.0);
                if (score > bestScore) { bestScore = score; best = m; }
            }
            if (best != null && tryPair(w, best, cp)) couplesFormed++;
        }
    }

    /** Tries to settle a pair: into a vacant house at once, or into a new house paid by the wealthier family. */
    private boolean tryPair(Agent w, Agent m, Params.ConstructionParams cp) {
        // 1) a vacant municipal house is ready: the couple moves in at once
        for (int i = 0; i < buildings.size(); i++) {
            Building b = buildings.get(i);
            if (b.type == Building.Type.HOUSE && b.householdId < 0) {
                formCouple(w, m, b.id);
                return true;
            }
        }
        // 2) otherwise the wealthier of the two families pays for a new log house
        if (!cp.enabled) return false;
        var house = p.kinds.house;
        if (activeHouseSites() >= house.maxSites) return false;
        Household hw = households.get(w.householdId), hm = households.get(m.householdId);
        if (householdHasPendingSite(hw.id) || householdHasPendingSite(hm.id)) return false;
        Household payer = hw.money >= hm.money ? hw : hm;
        if (payer.money < house.cost + cp.leaveReserve) return false;
        payer.money -= house.cost;
        treasury += house.cost;
        if (!startConstruction(w.id, Building.Type.HOUSE)) {
            payer.money += house.cost; // no free lot: refund
            treasury -= house.cost;
            return false;
        }
        engagedPartner.put(w.id, m.id);
        return true;
    }

    /**
     * Moves both partners out of their old households into a fresh one at the given house. Each brings a share
     * (construction.leaveShare) of the family money and food, or everything if he/she lived alone.
     */
    private void formCouple(Agent w, Agent m, int houseBuildingId) {
        var cp = p.construction;
        Household fresh = new Household(households.size());
        double money = 0, food = 0;
        Agent[] pair = {w, m};
        Household[] olds = new Household[2];
        for (int pI = 0; pI < 2; pI++) {
            Agent a = pair[pI];
            Household old = households.get(a.householdId);
            olds[pI] = old;
            // who moves with this partner: the partner, his/her under-age children, and — if no adult would stay
            // in the old home — all other minors too, so no child is ever left alone without a grown-up
            ArrayList<Integer> movers = new ArrayList<>();
            movers.add(a.id);
            for (int k = 0; k < old.members.size(); k++) {
                int id = old.members.get(k);
                if (id == a.id) continue;
                Agent c = agents.get(id);
                if (c.alive && c.age < p.population.adultAge && isParentOf(a, c)) movers.add(id);
            }
            boolean adultLeft = false;
            for (int k = 0; k < old.members.size(); k++) {
                int id = old.members.get(k);
                if (movers.contains(id)) continue;
                Agent x = agents.get(id);
                if (x.alive && x.age >= p.population.adultAge) { adultLeft = true; break; }
            }
            if (!adultLeft) {
                for (int k = 0; k < old.members.size(); k++) {
                    int id = old.members.get(k);
                    if (movers.contains(id)) continue;
                    if (agents.get(id).alive) movers.add(id);
                }
            }
            int aliveLeft = 0;
            for (int k = 0; k < old.members.size(); k++) {
                Agent x = agents.get(old.members.get(k));
                if (x.alive && !movers.contains(x.id)) aliveLeft++;
            }
            double takeM = aliveLeft == 0 ? old.money : old.money * cp.leaveShare;
            double takeF = aliveLeft == 0 ? old.food : old.food * cp.leaveShare;
            old.money -= takeM;
            old.food -= takeF;
            money += takeM;
            food += takeF;
            for (int id : movers) {
                old.members.remove(Integer.valueOf(id));
                Agent x = agents.get(id);
                x.householdId = fresh.id;
                fresh.members.add(id);
                if (x.task.type == TaskType.SLEEP || x.task.type == TaskType.EAT || x.task.type == TaskType.IDLE) {
                    finishTask(x); // the next decision will use the new home
                }
            }
        }
        for (Household old : olds) {
            boolean anyAlive = false;
            for (int k = 0; k < old.members.size(); k++) if (agents.get(old.members.get(k)).alive) anyAlive = true;
            if (!anyAlive && old.homeBuilding >= 0 && old.homeBuilding < buildings.size()) {
                if (buildings.get(old.homeBuilding).householdId == old.id) buildings.get(old.homeBuilding).householdId = -1;
                old.homeBuilding = -1;
            }
        }
        fresh.homeBuilding = houseBuildingId;
        fresh.money = money;
        fresh.food = food;
        // a wedding: the two become husband and wife; friends of either side bring a small gift to the new family
        w.spouseId = m.id;
        m.spouseId = w.id;
        w.weddingDay = currentDay();
        m.weddingDay = currentDay();
        weddings++;
        if (p.social.weddingGift > 0 && p.social.weddingMaxGuests > 0) {
            java.util.HashSet<Integer> visited = new java.util.HashSet<>();
            int guests = p.social.weddingMaxGuests;
            Agent[] newlyweds = {w, m};
            for (int pi = 0; pi < 2 && guests > 0; pi++) {
                Agent spouse = newlyweds[pi];
                if (spouse.opinions.isEmpty()) continue;
                for (var e : spouse.opinions.entrySet()) {
                    if (guests <= 0) break;
                    if (e.getValue() < p.social.tieThreshold) continue;
                    int gid = e.getKey();
                    if (gid < 0 || gid >= agents.size() || !visited.add(gid)) continue;
                    Agent g = agents.get(gid);
                    if (!g.alive || g.householdId < 0 || g.householdId == fresh.id) continue;
                    Household gh = households.get(g.householdId);
                    if (gh.money < p.social.weddingGift + 15.0) continue;
                    gh.money -= p.social.weddingGift;
                    fresh.money += p.social.weddingGift;
                    weddingGifts += p.social.weddingGift;
                    guests--;
                }
            }
        }
        households.add(fresh);
        Building home = buildings.get(houseBuildingId);
        home.householdId = fresh.id;
        chronicle("wedding", 1, "Свадьба: " + w.name + " и " + m.name + " стали семьёй", home.centerX(), home.centerY());
    }

    /**
     * Daily family construction rule: a family that has a grown-up child and enough savings builds a new log house
     * for a separate household; the child moves in when the builders finish.
     */
    private void constructionStep() {
        var cp = p.construction;
        var house = p.kinds.house;
        if (!cp.enabled) return;
        int active = 0;
        for (int i = 0; i < buildings.size(); i++) {
            Building b = buildings.get(i);
            if (b.type == Building.Type.CONSTRUCTION && b.plannedType == Building.Type.HOUSE) active++;
        }
        for (int h = 0; h < households.size() && active < house.maxSites; h++) {
            Household hh = households.get(h);
            if (hh.homeBuilding < 0 || hh.members.size() < 2) continue;
            if (hh.money < house.cost + cp.leaveReserve) continue;
            if (householdHasPendingSite(hh.id)) continue;
            // a grown-up child whose parent still lives in the same household is ready to set up his own home
            Agent mover = null;
            for (int k = 0; k < hh.members.size(); k++) {
                Agent a = agents.get(hh.members.get(k));
                if (!a.alive || a.age < cp.leaveAge || a.parentId < 0 || a.parentId >= agents.size()) continue;
                if (isPlannedForHouse(a.id) || engagedPartner.containsKey(a.id) || engagedPartner.containsValue(a.id)) continue;
                Agent parent = agents.get(a.parentId);
                if (!parent.alive || parent.householdId != hh.id) continue;
                if (mover == null || a.age > mover.age) mover = a;
            }
            if (mover == null) continue;
            hh.money -= house.cost;
            treasury += house.cost;
            if (startConstruction(mover.id, Building.Type.HOUSE)) {
                active++;
            } else {
                hh.money += house.cost; // no free lot: refund
                treasury -= house.cost;
                break;
            }
        }
    }

    // =====================================================================
    // Public works and town comfort: five services (shop, school, hospital, lamp, tree)
    // =====================================================================

    /** The municipal services the town looks after; the order breaks ties between equally loaded services. */
    private static final Building.Type[] TOWN_SERVICES = {
            Building.Type.SHOP, Building.Type.SCHOOL, Building.Type.HOSPITAL, Building.Type.LAMP, Building.Type.TREE
    };

    /** Parameters of an object that can stand in the town (one row of Params.kinds). */
    private Params.KindParams kindParams(Building.Type kind) {
        var k = p.kinds;
        return switch (kind) {
            case HOUSE, CONSTRUCTION -> k.house;
            case FARM -> k.farm;
            case SHOP -> k.shop;
            case SCHOOL -> k.school;
            case TOWN_HALL -> k.hall;
            case HOSPITAL -> k.hospital;
            case LAMP -> k.lamp;
            case TREE -> k.tree;
        };
    }

    private static int serviceIndex(Building.Type kind) {
        for (int i = 0; i < TOWN_SERVICES.length; i++) {
            if (TOWN_SERVICES[i] == kind) return i;
        }
        return -1;
    }

    /** How many residents, pupils or houses one object of this kind is expected to serve. */
    private double serviceNorm(Building.Type kind) {
        var tp = p.town;
        return switch (kind) {
            case SHOP -> tp.residentsPerShop;
            case SCHOOL -> tp.pupilsPerSchool;
            case HOSPITAL -> tp.residentsPerHospital;
            case LAMP -> tp.housesPerLamp;
            default -> tp.housesPerTree;
        };
    }

    /** The demand side of a service norm: residents, school-age pupils or houses. */
    private static double serviceDemand(Building.Type kind, int residents, int pupils, int houses) {
        return switch (kind) {
            case SCHOOL -> pupils;
            case LAMP, TREE -> houses;
            default -> residents; // SHOP, HOSPITAL
        };
    }

    private boolean serviceEnabled(Building.Type kind) {
        return (kind == Building.Type.LAMP || kind == Building.Type.TREE) ? p.town.improvementEnabled : p.town.civicEnabled;
    }

    /** The public objects the council can order: everything the municipal services are made of. */
    public static boolean isPublicWork(Building.Type kind) {
        return kind == Building.Type.SHOP || kind == Building.Type.SCHOOL || kind == Building.Type.HOSPITAL
                || kind == Building.Type.LAMP || kind == Building.Type.TREE;
    }

    /** Price of a public object: what the treasury pays for it when the works are ordered (0 for non-public kinds). */
    public double publicWorkCost(Building.Type kind) {
        return isPublicWork(kind) ? kindParams(kind).cost : 0.0;
    }

    /** Council order (the player's decision): queue a public object; it starts when the treasury and the brigade allow. */
    public boolean orderBuild(Building.Type kind) {
        if (!isPublicWork(kind) || orders.size() >= 12) return false;
        orders.addLast(kind);
        chronicleSameDay("order", 1, "Управа (вы): заказ — " + kindLabel(kind) + " (" + String.format(java.util.Locale.ROOT, "%.0f", publicWorkCost(kind)) + " М)");
        return true;
    }

    /** Cancels the most recent queued order of this kind, if any. */
    public boolean cancelOrder(Building.Type kind) {
        var it = orders.descendingIterator();
        while (it.hasNext()) {
            if (it.next() == kind) {
                it.remove();
                return true;
            }
        }
        return false;
    }

    /**
     * Public works of the town. Every service has a norm — how many residents, pupils or houses one object serves;
     * its load is demand divided by what the existing and pending objects can serve. Council orders (the player's)
     * are carried out first, in the order they were placed. Then, if the town builds by itself (town.autoBuild),
     * it orders works for the most over-loaded service (load above 1). A work starts only while fewer than
     * town.maxSites public works are under construction and the treasury can pay its price (kinds.<kind>.cost) and
     * still keep its reserve (fiscal.treasuryReserve).
     */
    private void publicWorksStep() {
        var tp = p.town;
        if (orders.isEmpty() && (!tp.autoBuild || (!tp.civicEnabled && !tp.improvementEnabled))) return;
        int residents = 0, pupils = 0, houses = 0;
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (!a.alive) continue;
            residents++;
            if (a.age >= p.population.schoolAgeMin && a.age < p.population.workAge) pupils++;
        }
        int[] have = new int[TOWN_SERVICES.length];
        int pending = 0;
        for (int i = 0; i < buildings.size(); i++) {
            Building b = buildings.get(i);
            if (b.type == Building.Type.HOUSE) houses++;
            Building.Type kind = b.type == Building.Type.CONSTRUCTION ? b.plannedType : b.type;
            int idx = serviceIndex(kind);
            if (idx < 0) continue;
            have[idx]++;
            if (b.type == Building.Type.CONSTRUCTION) pending++;
        }
        // 1) council orders come first, in the order they were placed
        while (!orders.isEmpty() && pending < tp.maxSites) {
            Building.Type kind = orders.peekFirst();
            double cost = kindParams(kind).cost;
            if (treasury - cost < p.fiscal.treasuryReserve) break; // wait for money
            if (!startPublicWorks(kind)) { orders.pollFirst(); continue; } // nowhere to build: drop the order
            treasury -= cost;
            worksSpent += cost;
            orders.pollFirst();
            have[serviceIndex(kind)]++;
            pending++;
        }
        if (!tp.autoBuild) return;
        if (!tp.councilEnabled) {
            // 2a) legacy rule: the most over-loaded enabled service gets a new object, no people involved
            for (int free = tp.maxSites - pending; free > 0; free--) {
                Building.Type want = null;
                double worstLoad = 1.0;
                for (int si = 0; si < TOWN_SERVICES.length; si++) {
                    Building.Type kind = TOWN_SERVICES[si];
                    if (!serviceEnabled(kind)) continue;
                    double load = serviceDemand(kind, residents, pupils, houses) / Math.max(1e-9, serviceNorm(kind) * have[si]);
                    if (load > worstLoad) { worstLoad = load; want = kind; }
                }
                if (want == null) break;
                double cost = kindParams(want).cost;
                if (treasury - cost < p.fiscal.treasuryReserve) break;
                if (!startPublicWorks(want)) break;
                treasury -= cost;
                worksSpent += cost;
                have[serviceIndex(want)]++;
            }
            return;
        }
        // 2b) the council: the clerks on staff decide, weighing the priority of each kind of work
        Agent head = councilHead();
        councilHeadId = head != null ? head.id : -1;
        if (head == null) { councilNoClerkDays++; return; }
        double pressure = councilPublicPressure();
        double infWeight = 0.4 + 0.6 * clamp01(head.influence / 100.0);
        double noiseSigma = tp.gavelNoise * (1.4 - head.will); // a wilful head sticks to the priority, a timid one wavers
        boolean blockedByMoney = false;
        for (int free = tp.maxSites - pending; free > 0; free--) {
            Building.Type want = null;
            double bestScore = Double.NEGATIVE_INFINITY;
            String why = "";
            for (int si = 0; si < TOWN_SERVICES.length; si++) {
                Building.Type kind = TOWN_SERVICES[si];
                if (!serviceEnabled(kind)) continue;
                double load = serviceDemand(kind, residents, pupils, houses) / Math.max(1e-9, serviceNorm(kind) * have[si]);
                double deficit = Math.max(0.0, load - 1.0);
                double petShare = councilPetitions[si] / Math.max(1, residents);
                double priority = deficit + tp.petitionWeight * petShare;
                if (priority <= 1e-9) continue;
                priority *= councilIdeologyFactor(head, kind, tp.beliefLean, infWeight);
                if (kind == Building.Type.LAMP || kind == Building.Type.TREE) priority *= 1.0 + pressure;
                double score = priority + noiseSigma * rng.gumbel();
                if (score > bestScore) {
                    bestScore = score;
                    want = kind;
                    why = deficit > 0 && petShare > 0 ? "нехватка и прошения" : (deficit > 0 ? "нехватка" : "прошения");
                }
            }
            if (want == null) break;
            double cost = kindParams(want).cost;
            if (treasury - cost < p.fiscal.treasuryReserve) { blockedByMoney = true; break; }
            if (!startPublicWorks(want)) break;
            treasury -= cost;
            worksSpent += cost;
            int si = serviceIndex(want);
            have[si]++;
            pending++;
            councilPetitions[si] = 0.0;      // the order answers the petitions of this kind
            councilDecisions++;
            lastCouncilKind = want;
            lastCouncilDay = currentDay();
            lastCouncilWhy = why;
            chronicle("council", 1, "Управа заказала: " + kindLabel(want) + " (" + why + ")", -1, -1);
        }
        if (blockedByMoney) councilMoneyBlockedDays++;
    }

    // =====================================================================
    // The council: clerks, petitions, public pressure, convictions
    // =====================================================================

    /** The head clerk: the most influential living clerk who holds a seat in a town hall (null if the hall is empty). */
    private Agent councilHead() {
        Agent best = null;
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (!a.alive || a.jobOrg < 0 || a.jobSlot < 0 || a.jobOrg >= orgs.size()) continue;
            Org org = orgs.get(a.jobOrg);
            if (org.type != Org.Type.ADMIN) continue;
            if (a.jobSlot >= org.slots.size() || org.slots.get(a.jobSlot).workerId != a.id) continue;
            if (best == null || a.influence > best.influence) best = a;
        }
        return best;
    }

    /** How many living clerks hold a seat in the town hall(s). */
    public int councilClerks() {
        int n = 0;
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (!a.alive || a.jobOrg < 0 || a.jobSlot < 0 || a.jobOrg >= orgs.size()) continue;
            Org org = orgs.get(a.jobOrg);
            if (org.type == Org.Type.ADMIN && a.jobSlot < org.slots.size() && org.slots.get(a.jobSlot).workerId == a.id) n++;
        }
        return n;
    }

    /** Public mood as the council sees it: share blaming the government and the lack of trust (0..~1.2). */
    private double councilPublicPressure() {
        var tp = p.town;
        int pop = 0, blameGov = 0;
        double trustSum = 0;
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (!a.alive) continue;
            pop++;
            if (a.blame == Blame.GOVERNMENT) blameGov++;
            trustSum += a.trust;
        }
        if (pop == 0) return 0;
        double blameShare = blameGov / (double) pop;
        double distrust = Math.max(0.0, 50.0 - trustSum / pop) / 50.0;
        return blameShare * tp.blameUrgency + distrust * tp.distrustUrgency;
    }

    /**
     * Convictions of the head clerk give each kind a natural pull along the three belief axes:
     * equality → shop and school, order → school and hospital, tradition → lamp and tree.
     */
    private static double councilIdeologyFactor(Agent head, Building.Type kind, double beliefLean, double influenceWeight) {
        double fit = switch (kind) {
            case SHOP -> head.eqAxis;
            case SCHOOL -> head.eqAxis * 0.8 + head.orderAxis * 0.6;
            case HOSPITAL -> head.orderAxis;
            case LAMP -> head.orderAxis * 0.4 + head.tradAxis * 0.9;
            default -> head.tradAxis; // TREE
        };
        return Math.max(0.15, 1.0 + beliefLean * influenceWeight * fit);
    }

    /**
     * Petitions: a resident whose grievance is high and who blames the government asks the council for the thing
     * his household lacks most — bread (SHOP), a doctor (HOSPITAL), a school for the children (SCHOOL), a lamp or
     * a tree near home. Petitions are counted per kind, age with town.petitionMemory and are reset for a kind
     * when its order starts.
     */
    private void councilPetitionStep() {
        var tp = p.town;
        for (int si = 0; si < councilPetitionsToday.length; si++) councilPetitionsToday[si] = 0;
        boolean on = tp.autoBuild && tp.councilEnabled;
        if (on) {
            int residents = 0, pupils = 0, houses = 0;
            for (int i = 0; i < agents.size(); i++) {
                Agent a = agents.get(i);
                if (!a.alive) continue;
                residents++;
                if (a.age >= p.population.schoolAgeMin && a.age < p.population.workAge) pupils++;
            }
            int[] have = new int[TOWN_SERVICES.length];
            for (int i = 0; i < buildings.size(); i++) {
                Building b = buildings.get(i);
                if (b.type == Building.Type.HOUSE) houses++;
                Building.Type kind = b.type == Building.Type.CONSTRUCTION ? b.plannedType : b.type;
                int idx = serviceIndex(kind);
                if (idx >= 0) have[idx]++;
            }
            // a resident only petitions about a service that is really short of capacity (load above 1)
            boolean[] shortOf = new boolean[TOWN_SERVICES.length];
            for (int si = 0; si < TOWN_SERVICES.length; si++) {
                Building.Type kind = TOWN_SERVICES[si];
                double load = serviceDemand(kind, residents, pupils, houses) / Math.max(1e-9, serviceNorm(kind) * have[si]);
                shortOf[si] = serviceEnabled(kind) && load > 1.0;
            }
            for (int i = 0; i < agents.size(); i++) {
                Agent a = agents.get(i);
                if (!a.alive || a.grievance < tp.petitionGrievance || a.blame != Blame.GOVERNMENT) continue;
                Building.Type want = petitionKind(a, shortOf);
                if (want != null) councilPetitionsToday[serviceIndex(want)] += 1.0;
            }
        }
        for (int si = 0; si < councilPetitions.length; si++) {
            councilPetitions[si] = on ? councilPetitions[si] * tp.petitionMemory + councilPetitionsToday[si] : 0.0;
        }
    }

    /** The most pressing lack a troubled resident petitions about, among the services that are short of capacity. */
    private Building.Type petitionKind(Agent a, boolean[] shortOf) {
        if (a.satiety < p.needs.hungryThreshold && shortOf[serviceIndex(Building.Type.SHOP)]) return Building.Type.SHOP;
        if (a.sick && shortOf[serviceIndex(Building.Type.HOSPITAL)]) return Building.Type.HOSPITAL;
        Household hh = households.get(a.householdId);
        if (shortOf[serviceIndex(Building.Type.SCHOOL)]) {
            for (int k = 0; k < hh.members.size(); k++) {
                Agent m = agents.get(hh.members.get(k));
                if (m.alive && m.age >= p.population.schoolAgeMin && m.age < p.population.workAge) return Building.Type.SCHOOL;
            }
        }
        if (hh.homeBuilding >= 0) {
            Building home = buildings.get(hh.homeBuilding);
            if (shortOf[serviceIndex(Building.Type.LAMP)] && !homeLit(home)) return Building.Type.LAMP;
            if (shortOf[serviceIndex(Building.Type.TREE)] && !homeGreen(home)) return Building.Type.TREE;
        }
        return null;
    }

    /** Accumulated petitions for a kind of public work (residents who asked the council for it). */
    public double councilPetition(Building.Type kind) {
        int si = serviceIndex(kind);
        return si >= 0 ? councilPetitions[si] : 0.0;
    }

    /** Total accumulated petitions across all kinds. */
    public double councilPetitionsTotal() {
        double sum = 0;
        for (double v : councilPetitions) sum += v;
        return sum;
    }

    /** Starts a municipal object: civic buildings take the next free lot, lamps and trees the best free spot by a street. */
    private boolean startPublicWorks(Building.Type kind) {
        if (kind != Building.Type.LAMP && kind != Building.Type.TREE) return startConstruction(-1, kind);
        int[] spot = findImproveSpot(kind);
        return spot != null && startConstructionAt(spot[0], spot[1], kind, -1);
    }

    private static double hash01(int x, int y) {
        int h = x * 374761393 + y * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFF) / 65535.0;
    }

    /** True when a street or the paved square is in one of the four cells next to (x, y). */
    private boolean touchesPaved(int x, int y) {
        int idx = y * mapSize + x;
        return street[(y + 1) * mapSize + x] || street[(y - 1) * mapSize + x]
                || street[y * mapSize + x + 1] || street[y * mapSize + x - 1]
                || plaza[(y + 1) * mapSize + x] || plaza[(y - 1) * mapSize + x]
                || plaza[y * mapSize + x + 1] || plaza[y * mapSize + x - 1];
    }

    /**
     * Best free spot for a street lamp or a tree: a freed lot next to a street or the square inside the town.
     * Lamps try to spread evenly (maximising the distance to the nearest existing lamp); trees scatter with a pull
     * to the square and the busy centre.
     */
    private int[] findImproveSpot(Building.Type kind) {
        var tp = p.town;
        int cx = mapSize / 2, cy = mapSize / 2;
        double townR = mapSize * p.world.townRadius + districtsFounded * 5.0; // lamps and trees follow new districts
        boolean lamp = kind == Building.Type.LAMP;
        double minSpacing = lamp ? tp.lampSpacing : tp.treeSpacing;
        int n = buildings.size();
        double[] ox = new double[n + 2], oy = new double[n + 2];
        int cnt = 0;
        for (int i = 0; i < buildings.size(); i++) {
            Building b = buildings.get(i);
            boolean same = b.type == kind || (b.type == Building.Type.CONSTRUCTION && b.plannedType == kind);
            if (!same) continue;
            ox[cnt] = b.centerX(); oy[cnt] = b.centerY(); cnt++;
        }
        int[] best = null;
        double bestScore = -Double.MAX_VALUE;
        for (int y = 1; y < mapSize - 1; y++) {
            for (int x = 1; x < mapSize - 1; x++) {
                if (x <= riverRight[y]) continue; // keep the western meadow open
                if (!isFree(x, y)) continue;
                if (!touchesPaved(x, y)) continue;
                double dx = x + 0.5 - cx, dy = y + 0.5 - cy;
                double dc = Math.sqrt(dx * dx + dy * dy);
                if (dc > townR) continue;
                double dmin = 1e9;
                for (int k = 0; k < cnt; k++) {
                    double ddx = x + 0.5 - ox[k], ddy = y + 0.5 - oy[k];
                    double d = Math.sqrt(ddx * ddx + ddy * ddy);
                    if (d < dmin) dmin = d;
                }
                if (cnt > 0 && dmin < minSpacing * 0.5) continue;
                double spacing = Math.min(dmin, minSpacing * 1.7);
                double score = lamp
                        ? spacing * 2.0 - dc * 0.08 + 0.15 * hash01(x, y)
                        : spacing * 1.5 - dc * 0.22 + 0.35 * hash01(x, y);
                if (score > bestScore) { bestScore = score; best = new int[]{x, y}; }
            }
        }
        return best;
    }

    /** Trees grow from saplings to mature trees; comfort and the picture depend on growth (see town.treeMatureGrowth). */
    private void applyTreeGrowth() {
        double days = Math.max(1.0, p.town.treeMatureDays);
        double step = 1.0 / days;
        for (int i = 0; i < buildings.size(); i++) {
            Building b = buildings.get(i);
            if (b.type == Building.Type.TREE && b.growth < 1.0) b.growth = Math.min(1.0, b.growth + step);
        }
    }

    /** True when a building of the given type stands within the radius of the home (for trees: grown enough). */
    private boolean hasNearby(Building home, Building.Type kind, double radius, boolean matureOnly) {
        if (radius <= 0) return false;
        double r2 = radius * radius;
        double hx = home.centerX(), hy = home.centerY();
        double mature = p.town.treeMatureGrowth;
        for (int i = 0; i < buildings.size(); i++) {
            Building b = buildings.get(i);
            if (b.type != kind) continue;
            if (matureOnly && b.growth < mature) continue;
            double dx = b.centerX() - hx, dy = b.centerY() - hy;
            if (dx * dx + dy * dy <= r2) return true;
        }
        return false;
    }

    private boolean homeLit(Building home) {
        return hasNearby(home, Building.Type.LAMP, p.town.lampRadius, false);
    }

    private boolean homeGreen(Building home) {
        return hasNearby(home, Building.Type.TREE, p.town.treeRadius, true);
    }

    /** Comfort of a home, 0..1: a lamp within reach gives its share, a grown tree gives the rest. */
    private double comfortOf(Building home) {
        var tp = p.town;
        double c = 0;
        if (homeLit(home)) c += tp.lampShareOfComfort;
        if (homeGreen(home)) c += 1.0 - tp.lampShareOfComfort;
        return c;
    }

    /** Share of homed families whose house is within a lamp radius (lit == true) or a tree radius. */
    public double homeShare(boolean lit) {
        int total = 0, covered = 0;
        for (int i = 0; i < households.size(); i++) {
            Household hh = households.get(i);
            if (hh.homeBuilding < 0) continue;
            total++;
            Building home = buildings.get(hh.homeBuilding);
            if (lit ? homeLit(home) : homeGreen(home)) covered++;
        }
        return total > 0 ? covered / (double) total : 0.0;
    }

    /** How many families live in houses within the given radius (in cells) of a point — for an amenity's card. */
    public int homesNear(double x, double y, double radius) {
        double r2 = radius * radius;
        int n = 0;
        for (int i = 0; i < households.size(); i++) {
            Household hh = households.get(i);
            if (hh.homeBuilding < 0) continue;
            Building home = buildings.get(hh.homeBuilding);
            double dx = home.centerX() - x, dy = home.centerY() - y;
            if (dx * dx + dy * dy <= r2) n++;
        }
        return n;
    }

    /**
     * Daily comfort of the town: every family's home has a comfort from 0 to 1 (a lamp brings light, a grown tree
     * brings greenery); comfort eases nightly grievance and nudges trust up. Improvements thus spread through the
     * town as lamps and trees appear.
     */
    void applyTownComfort() {
        var tp = p.town;
        for (int i = 0; i < households.size(); i++) {
            Household hh = households.get(i);
            if (hh.homeBuilding < 0) continue;
            double c = comfortOf(buildings.get(hh.homeBuilding));
            if (c <= 0) continue;
            double relief = tp.comfortGrievanceReliefPerDay * c;
            double trust = tp.comfortTrustPerDay * c;
            for (int k = 0; k < hh.members.size(); k++) {
                Agent a = agents.get(hh.members.get(k));
                if (!a.alive) continue;
                a.grievance = Math.max(0, a.grievance - relief);
                a.trust = Math.min(100, a.trust + trust);
            }
        }
    }

    private void evict(Household hh) {
        Building b = buildings.get(hh.homeBuilding);
        if (b.householdId == hh.id) b.householdId = -1;
        hh.homeBuilding = -1;
        hh.taxArrears = 0;
        evictions++;
        for (int k = 0; k < hh.members.size(); k++) {
            Agent a = agents.get(hh.members.get(k));
            if (!a.alive) continue;
            addGrievance(a, p.social.evictionGrievance);
            a.remember(Mem.EVICTED, 0, tick);
            if (a.task.type == TaskType.SLEEP || a.task.type == TaskType.EAT || a.task.type == TaskType.IDLE) {
                finishTask(a);
            }
        }
    }

    private void endOfDay() {
        spoilFarmStock();
        decayWear();
        settleOrgs();
        raiseWagesForVacancies();
        payChildAllowance();
        wealthTaxStep();
        fiscalPolicyStep();
        housingStep();
        friendshipStep();
        pairingStep();
        constructionStep();
        enterpriseStep();
        roadsStep();
        councilPetitionStep();
        publicWorksStep();
        applyTreeGrowth();
        applyTownComfort();
        applyWeatherGrievance();
        festivalStep();
        double ageStep = 1.0 / p.sim.daysPerYear;
        for (int i = 0; i < agents.size(); i++) {
            Agent ag = agents.get(i);
            if (ag.alive) ag.age += ageStep;
        }
        if (currentDay() % p.sim.daysPerYear == 0) {
            harvestShock = drawHarvestShock();
            migrationStep();
        }
        healthStep();
        if (p.population.birthsEnabled) birthsStep();
        mortalityStep();
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (a.alive) updateBlame(a);
        }
        societyStep();
        unrestStep();
        goalsStep();
        recordObjectHistory();
        daily.add(snapshot());
        checkInvariants();
        weather = drawWeather(weather);

        dayQueueSum = 0;
        dayQueueSamples = 0;
        dayQueueMax = 0;
        fightsToday = 0;
    }

    /** Bad weather adds to the general mood of the town; a clear day eases it a little. */
    private void applyWeatherGrievance() {
        if (!p.nature.enabled) return;
        int wi = weather.ordinal();
        if (wi >= p.nature.grievancePerDay.length) return;
        double delta = p.nature.grievancePerDay[wi];
        if (delta == 0) return;
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (!a.alive) continue;
            if (delta > 0) addGrievance(a, delta);
            else a.grievance = Math.max(0, a.grievance + delta);
        }
    }

    /** One point per day for every resident, family and organisation — the data behind the cards' history charts. */
    private void recordObjectHistory() {
        if (!p.sim.recordObjectHistory) return;
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (!a.alive) continue;
            a.histSatiety.add(a.satiety);
            a.histHealth.add(a.health);
            a.histMood.add(a.mood());
            a.histTrust.add(a.trust);
            a.histGrievance.add(a.grievance);
        }
        for (int i = 0; i < households.size(); i++) {
            Household hh = households.get(i);
            int alive = 0;
            for (int k = 0; k < hh.members.size(); k++) if (agents.get(hh.members.get(k)).alive) alive++;
            hh.histMembers.add(alive);
            hh.histMoney.add(hh.money);
            hh.histFood.add(hh.food);
            hh.histArrears.add(hh.taxArrears);
        }
        for (int i = 0; i < orgs.size(); i++) {
            Org o = orgs.get(i);
            o.histStock.add(o.stock);
            o.histFilled.add(o.filledSlots());
            if (o.type == Org.Type.SHOP) {
                o.histQueue.add(o.queueAccum / ticksPerDay);
                o.queueAccum = 0;
            }
        }
    }

    private DailySnapshot snapshot() {
        DailySnapshot s = new DailySnapshot();
        s.day = currentDay();
        s.weather = weather;
        s.season = seasonIndex();

        int population = 0, adults = 0, employed = 0;
        double sumSat = 0, sumEn = 0, sumHealth = 0, sumMood = 0, sumTrust = 0, sumGriev = 0;
        double aggrieved = 0, blameGov = 0, sumCraft = 0, sumKnow = 0, sumAge = 0, sumFriends = 0;
        double threshold = p.social.tieThreshold;
        int homelessCount = 0, sickCount = 0;
        int citizensCount = 0, schoolKidsCount = 0;
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (!a.alive) continue;
            population++;
            if (households.get(a.householdId).homeBuilding < 0) homelessCount++;
            if (a.sick) sickCount++;
            if (a.citizen) citizensCount++;
            if (a.age >= p.population.schoolAgeMin && a.age < p.population.workAge) schoolKidsCount++;
            if (a.age >= p.population.workAge) adults++;
            if (a.jobOrg >= 0) employed++;
            sumSat += a.satiety;
            sumEn += a.energy;
            sumHealth += a.health;
            sumMood += a.mood();
            sumTrust += a.trust;
            sumGriev += a.grievance;
            if (a.grievance >= 50) aggrieved++;
            if (a.blame == Blame.GOVERNMENT) blameGov++;
            sumCraft += a.craft;
            sumKnow += a.knowledge;
            sumAge += a.age;
            for (Float op : a.opinions.values()) if (op >= threshold) sumFriends++;

        }
        s.population = population;
        s.adults = adults;
        s.children = population - adults;
        s.employed = employed;
        s.unemployedAdults = Math.max(0, adults - employed);
        s.starving = 0;
        for (Agent a : agents) if (a.alive && a.satiety < 10) s.starving++;

        int vacant = 0;
        for (Org org : orgs) for (Org.Slot sl : org.slots) if (sl.workerId < 0) vacant++;
        s.vacancies = vacant;
        s.vacantSlots = vacant;

        double inv = population > 0 ? 1.0 / population : 0;
        s.meanSatiety = sumSat * inv;
        s.meanEnergy = sumEn * inv;
        s.meanHealth = sumHealth * inv;
        s.meanMood = sumMood * inv;
        s.meanTrust = sumTrust * inv;
        s.meanGrievance = sumGriev * inv;
        s.aggrievedShare = aggrieved * inv;
        s.blameGovShare = blameGov * inv;
        s.meanCraft = sumCraft * inv;
        s.meanKnowledge = sumKnow * inv;
        s.meanAge = sumAge * inv;
        s.meanFriends = sumFriends * inv;

        // households
        int hhCount = 0;
        double moneySum = 0, hhFoodSum = 0, hhArrearsSum = 0;
        double[] monies = new double[households.size()];
        for (Household hh : households) {
            hhFoodSum += hh.food;
            hhArrearsSum += hh.taxArrears;
            if (hh.members.isEmpty()) continue;
            hhCount++;
            moneySum += hh.money;
            monies[hhCount - 1] = hh.money;
        }
        s.households = hhCount;
        s.meanHhMoney = hhCount > 0 ? moneySum / hhCount : 0;
        s.hhMoney = moneySum;
        s.hhFood = hhFoodSum;
        s.hhArrears = hhArrearsSum;
        s.giniMoney = gini(monies, hhCount);
        s.spoiledFood = spoiledFood;

        // economy
        double pSum = 0, stockSum = 0;
        for (int si = 0; si < shopIds.length; si++) {
            Org shop = orgs.get(shopIds[si]);
            pSum += shop.price;
            stockSum += shop.stock;
        }
        s.priceAvg = shopIds.length > 0 ? pSum / shopIds.length : 0;
        s.shopStock = stockSum;

        double food = 0;
        for (Household hh : households) food += hh.food;
        for (Org org : orgs) food += org.stock;
        s.foodTotal = food;

        double money = 0;
        for (Household hh : households) money += hh.money;
        for (Org org : orgs) money += org.cash;
        money += treasury;
        s.moneyTotal = money;
        s.treasury = treasury;
        s.taxes = taxesCollected;
        s.allowance = allowancePaid;
        s.housingTax = housingTaxCollected;
        s.homeless = homelessCount;
        s.evictions = evictions;
        s.citizens = citizensCount;
        s.schoolKids = schoolKidsCount;
        s.registrations = registrations;
        s.sick = sickCount;
        s.illnessCases = illnessCases;
        s.illnessDeaths = illnessDeaths;
        s.healedCases = healedCases;
        s.treatmentFees = treatmentFees;
        s.harvestShock = harvestShock;
        int vacantHomes = 0, houses = 0, sites = 0, civicSites = 0, shops = 0, schools = 0, hospitals = 0, lamps = 0, trees = 0;
        for (int i = 0; i < buildings.size(); i++) {
            Building b = buildings.get(i);
            switch (b.type) {
                case HOUSE -> {
                    houses++;
                    if (b.householdId < 0) vacantHomes++;
                }
                case CONSTRUCTION -> {
                    if (b.plannedType == Building.Type.HOUSE) sites++;
                    else civicSites++;
                }
                case SHOP -> shops++;
                case SCHOOL -> schools++;
                case HOSPITAL -> hospitals++;
                case LAMP -> lamps++;
                case TREE -> trees++;
                default -> { }
            }
        }
        s.houses = houses;
        s.constructionSites = sites;
        s.civicSites = civicSites;
        s.housesBuilt = housesBuilt;
        s.vacantHouses = vacantHomes;
        s.shops = shops;
        s.schools = schools;
        s.hospitals = hospitals;
        s.lamps = lamps;
        s.trees = trees;
        s.litShare = homeShare(true);
        s.greenShare = homeShare(false);
        s.civicBuilt = civicBuilt;
        s.lampsBuilt = lampsBuilt;
        s.treesPlanted = treesPlanted;
        s.councilPetitions = councilPetitionsTotal();
        s.strolls = strolls;

        // societies, conflicts, unrest, private enterprise, expansion
        int fTrad = 0, fEq = 0, fMkt = 0, fNone = 0, firms = 0;
        for (int i = 0; i < agents.size(); i++) {
            Agent a = agents.get(i);
            if (!a.alive || a.age < p.population.adultAge) continue;
            switch (a.faction) {
                case TRADITION -> fTrad++;
                case EQUALITY -> fEq++;
                case MARKET -> fMkt++;
                default -> fNone++;
            }
        }
        for (int oi = 0; oi < orgs.size(); oi++) if (orgs.get(oi).ownerHouseholdId >= 0) firms++;
        s.unrest = unrest;
        s.rioting = rioting;
        s.factionTension = factionTension;
        s.civilWar = civilWar;
        s.factionTrad = fTrad;
        s.factionEq = fEq;
        s.factionMarket = fMkt;
        s.factionNone = fNone;
        s.fights = fights;
        s.privateFirms = firms;
        s.privateProfit = privateProfit;
        s.privateSubsidies = privateSubsidies;
        s.pavedCells = (int) roadsPaved;
        s.districts = (int) districtsFounded;
        s.taxRate = effectiveTaxRate;
        s.sekvestr = sekvestr;
        s.crossTieShare = crossTieShare;
        s.riots = riots;
        s.concessions = concessions;
        s.suppressedRiots = suppressedRiots;
        s.civilWarDays = civilWarDays;
        s.splitDays = splitDays;

        s.avgQueue = dayQueueSamples > 0 ? dayQueueSum / dayQueueSamples : 0;
        s.maxQueue = dayQueueMax;

        s.births = births;
        s.deaths = deaths;
        s.starvationDeaths = starvationDeaths;
        s.purchases = purchases;
        s.purchasedUnits = purchasedUnits;
        s.meals = meals;
        s.giveups = giveups;
        s.stockouts = stockouts;
        s.cashierAbsentTicks = cashierAbsentTicks;
        s.conversations = conversations;
        s.ties = ties;
        s.hires = hires;
        s.producedFood = producedFood;
        s.consumedFood = consumedFood;
        s.unpaidWages = unpaidWages;
        s.priceMin = priceMin;
        s.priceMax = priceMax;
        return s;
    }

    private static double gini(double[] values, int n) {
        if (n <= 0) return 0;
        Arrays.sort(values, 0, n);
        double sum = 0;
        for (int i = 0; i < n; i++) sum += values[i];
        if (sum <= 1e-12) return 0;
        double weighted = 0;
        for (int i = 0; i < n; i++) weighted += (i + 1.0) * values[i];
        return Math.max(0, (2.0 * weighted) / (n * sum) - (n + 1.0) / n);
    }

    /** Throws IllegalStateException if the books do not balance or references are broken. */
    public void checkInvariants() {
        double money = 0;
        for (Household hh : households) money += hh.money;
        for (Org org : orgs) money += org.cash;
        money += treasury;
        // public works and paved roads are paid outside the town for materials and contractors; newcomers bring money in
        double expectedMoney = initialMoney + newcomerMoney - worksSpent - roadsSpent;
        // 1e-5 relative: floating-point rounding of millions of payments stays far below this even over centuries
        if (Math.abs(money - expectedMoney) > 1e-5 * Math.max(1.0, Math.abs(expectedMoney))) {
            throw new IllegalStateException("Money invariant broken at tick " + tick + ": " + money + " vs " + expectedMoney);
        }
        double food = 0;
        for (Household hh : households) food += hh.food;
        for (Org org : orgs) food += org.stock;
        double expectedFood = initialFood + newcomerFood + producedFood - consumedFood - spoiledFood;
        if (Math.abs(food - expectedFood) > 1e-5 * Math.max(1.0, Math.abs(expectedFood))) {
            throw new IllegalStateException("Food invariant broken at tick " + tick + ": " + food + " vs " + expectedFood);
        }
        for (Household hh : households) {
            if (hh.money < -1e-9 || hh.food < -1e-9) {
                throw new IllegalStateException("Negative household balance at tick " + tick + " hh " + hh.id);
            }
        }
        for (Org org : orgs) {
            if (org.stock < -1e-9) {
                throw new IllegalStateException("Negative org stock at tick " + tick + " org " + org.id);
            }
            for (int i = 0; i < org.slots.size(); i++) {
                Org.Slot sl = org.slots.get(i);
                if (sl.workerId >= 0) {
                    Agent w = agents.get(sl.workerId);
                    if (!w.alive || w.jobOrg != org.id || w.jobSlot != i) {
                        throw new IllegalStateException("Slot/worker mismatch at tick " + tick + " org " + org.id);
                    }
                }
            }
        }
        for (Agent a : agents) {
            if (!a.alive) continue;
            if (a.inQueue) {
                if (a.task.type != TaskType.BUY || a.task.orgId < 0) {
                    throw new IllegalStateException("inQueue without BUY task, agent " + a.id + " at tick " + tick);
                }
                Org shop = orgs.get(a.task.orgId);
                if (a.task.phase == Task.WAITING && !shop.queue.contains(a.id)) {
                    throw new IllegalStateException("Waiting agent is not in queue, agent " + a.id + " at tick " + tick);
                }
            }
            if (a.task.type == TaskType.BUY && a.task.phase == Task.IN_SERVICE) {
                if (a.task.cashierId < 0) throw new IllegalStateException("IN_SERVICE without cashier, agent " + a.id);
                Agent cashier = agents.get(a.task.cashierId);
                if (!cashier.alive || cashier.servingBuyerId != a.id) {
                    throw new IllegalStateException("Broken service link, buyer " + a.id + " at tick " + tick);
                }
            }
            if (a.servingBuyerId >= 0) {
                Agent b = agents.get(a.servingBuyerId);
                if (!b.alive || b.task.type != TaskType.BUY || b.task.phase != Task.IN_SERVICE || b.task.cashierId != a.id) {
                    throw new IllegalStateException("Broken cashier->buyer link, cashier " + a.id + " at tick " + tick);
                }
            }
        }
    }

    // =====================================================================
    // Summary
    // =====================================================================

    public RunSummary summary() {
        RunSummary r = new RunSummary();
        int n = daily.size();
        r.days = n;
        if (n == 0) return r;
        int window = Math.min(30, n);

        double sat = 0, en = 0, mood = 0, trust = 0, griev = 0, agg = 0, gini = 0, price = 0, stock = 0;
        double pop = 0, adults = 0, employed = 0, vac = 0;
        for (int i = n - window; i < n; i++) {
            DailySnapshot s = daily.get(i);
            sat += s.meanSatiety;
            en += s.meanEnergy;
            mood += s.meanMood;
            trust += s.meanTrust;
            griev += s.meanGrievance;
            agg += s.aggrievedShare;
            gini += s.giniMoney;
            price += s.priceAvg;
            stock += s.shopStock;
            pop += s.population;
            adults += s.adults;
            employed += s.employed;
            vac += s.vacancies;
        }
        double w = 1.0 / window;
        r.satietyEnd = sat * w;
        r.energyEnd = en * w;
        r.moodEnd = mood * w;
        r.trustEnd = trust * w;
        r.grievanceEnd = griev * w;
        r.aggrievedShareEnd = agg * w;
        r.giniEnd = gini * w;
        r.priceEnd = price * w;
        r.shopStockEnd = stock * w;
        r.populationEnd = (int) Math.round(pop * w);
        r.adultsEnd = (int) Math.round(adults * w);
        r.employedEnd = (int) Math.round(employed * w);
        r.unemployedRateEnd = r.adultsEnd > 0 ? Math.max(0, r.adultsEnd - r.employedEnd) / (double) r.adultsEnd : 0;

        double sSat = 0, sMood = 0, sTrust = 0, sGriev = 0, sAgg = 0, sQueue = 0, sPrice = 0;
        int qMax = 0;
        int volatileDays = 0;
        int badWeatherDays = 0;
        double prevPrice = Double.NaN;
        for (int i = 0; i < n; i++) {
            DailySnapshot s = daily.get(i);
            if (s.weather == Weather.STORM || s.weather == Weather.DROUGHT || s.weather == Weather.FROST) badWeatherDays++;
            sSat += s.meanSatiety;
            sMood += s.meanMood;
            sTrust += s.meanTrust;
            sGriev += s.meanGrievance;
            sAgg += s.aggrievedShare;
            sQueue += s.avgQueue;
            sPrice += s.priceAvg;
            if (s.maxQueue > qMax) qMax = s.maxQueue;
            if (!Double.isNaN(prevPrice) && prevPrice > 0 && Math.abs(s.priceAvg - prevPrice) / prevPrice > 0.10) volatileDays++;
            prevPrice = s.priceAvg;
        }
        double inv = 1.0 / n;
        r.meanSatiety = sSat * inv;
        r.meanMood = sMood * inv;
        r.meanTrust = sTrust * inv;
        r.meanGrievance = sGriev * inv;
        r.meanAggrievedShare = sAgg * inv;
        r.avgQueue = sQueue * inv;
        r.maxQueue = qMax;
        r.priceAvg = priceSamples > 0 ? priceAccum / priceSamples : 0;
        r.priceMin = priceSamples > 0 ? priceMin : 0;
        r.priceMax = priceSamples > 0 ? priceMax : 0;
        r.volatilePriceDayShare = (double) volatileDays / Math.max(1, n - 1);
        r.badWeatherShare = (double) badWeatherDays / n;

        r.births = births;
        r.deaths = deaths;
        r.starvationDeaths = starvationDeaths;
        r.purchases = purchases;
        r.purchasedPerDay = purchases * inv;
        r.meals = meals;
        r.giveups = giveups;
        r.stockouts = stockouts;
        r.cashierAbsentTicks = cashierAbsentTicks;
        r.producedFood = producedFood;
        r.consumedFood = consumedFood;
        r.conversations = conversations;
        r.ties = ties;
        r.hires = hires;
        r.unpaidWages = unpaidWages;
        DailySnapshot last = daily.get(n - 1);
        r.householdsEnd = last.households;
        r.moneyTotal = last.moneyTotal;
        r.treasuryEnd = last.treasury;
        r.taxRateEnd = effectiveTaxRate;
        r.taxes = last.taxes;
        r.allowance = last.allowance;
        r.housingTax = last.housingTax;
        r.wealthTax = wealthTaxCollected;
        r.homelessEnd = last.homeless;
        r.evictions = evictions;
        r.sickEnd = last.sick;
        r.illnessCases = last.illnessCases;
        r.illnessDeaths = last.illnessDeaths;
        r.healedCases = healedCases;
        r.treatmentFees = treatmentFees;
        r.housesEnd = last.houses;
        r.constructionSitesEnd = last.constructionSites;
        r.housesBuilt = housesBuilt;
        r.shopsEnd = last.shops;
        r.schoolsEnd = last.schools;
        r.hospitalsEnd = last.hospitals;
        r.lampsEnd = last.lamps;
        r.treesEnd = last.trees;
        r.litShareEnd = last.litShare;
        r.greenShareEnd = last.greenShare;
        r.civicBuilt = civicBuilt;
        r.lampsBuilt = lampsBuilt;
        r.treesPlanted = treesPlanted;
        r.councilDecisions = councilDecisions;
        r.councilNoClerkDays = councilNoClerkDays;
        r.councilMoneyBlockedDays = councilMoneyBlockedDays;
        r.councilPetitionsEnd = last != null ? last.councilPetitions : 0;
        r.couplesFormed = couplesFormed;
        r.strolls = strolls;
        r.citizensEnd = last.citizens;
        r.schoolKidsEnd = last.schoolKids;
        r.registrations = registrations;
        r.foodTotal = last.foodTotal;
        r.meanCraft = last.meanCraft;
        r.meanKnowledge = last.meanKnowledge;
        r.meanAge = last.meanAge;
        r.meanFriends = last.meanFriends;
        // societies, conflicts, unrest, enterprise, expansion
        r.unrestEnd = last.unrest;
        r.factionTensionEnd = last.factionTension;
        r.factionTradEnd = last.factionTrad;
        r.factionEqEnd = last.factionEq;
        r.factionMarketEnd = last.factionMarket;
        r.factionNoneEnd = last.factionNone;
        r.riots = riots;
        r.riotDays = riotDays;
        r.concessions = concessions;
        r.suppressedRiots = suppressedRiots;
        r.civilWarDays = civilWarDays;
        r.splitDays = splitDays;
        r.fights = fights;
        r.fightDeaths = fightDeaths;
        r.riotDeaths = riotDeaths;
        r.riotInjuries = riotInjuries;
        r.riotLooted = riotLooted;
        r.dolePaid = dolePaid;
        r.peakPopulation = peakPopulation;
        r.privateFirmsEnd = last.privateFirms;
        r.privateFirmsFounded = privateFirmsFounded;
        r.privateProfit = privateProfit;
        r.privateSubsidies = privateSubsidies;
        r.enterpriseTax = enterpriseTax;
        r.roadsPaved = roadsPaved;
        r.roadsSpent = roadsSpent;
        r.districtsFounded = districtsFounded;
        r.pavedCellsEnd = last.pavedCells;
        r.sekvestrEnd = sekvestr;
        r.sekvestrDays = sekvestrDays;
        r.manualDoles = manualDoles;
        r.friendGifts = friendGifts;
        r.friendGiftMoney = friendGiftMoney;
        r.crossTieShareEnd = crossTieShare;
        r.weddings = weddings;
        r.weddingGifts = weddingGifts;
        r.festivals = festivalsHeld;
        r.newcomers = newcomers;
        r.newcomerFamilies = newcomerFamilies;
        r.goalsDone = goalsDone;
        r.ratingEnd = townRating();
        r.festivalsCalled = festivalsCalled;
        r.festivalsSpent = festivalsSpent;
        r.ending = classifyEnding();
        return r;
    }

    /**
     * Classifies the finished run into an ending. Priority: the town died out or emptied; a recent civil war;
     * a recent uprising that won concessions (or was drowned in blood); a lasting split into two societies;
     * merchant rule (several private firms and high inequality); prosperity (growth, trust, low grievance);
     * otherwise the quiet stagnation of a town that goes on without changing.
     */
    public Ending classifyEnding() {
        var ep = p.endings;
        int n = daily.size();
        if (n == 0) return Ending.STAGNATION;
        DailySnapshot last = daily.get(n - 1);
        int day = n;
        int pop = last.population;
        if (pop == 0) return Ending.EXTINCTION;
        if (pop < Math.max(ep.depopulationFloor, (int) Math.round(peakPopulation * ep.depopulationShare))) {
            return Ending.DEPOPULATION;
        }
        if (civilWarDays > 0 && lastCivilWarDay >= 0 && day - lastCivilWarDay <= ep.civilWarMemoryDays) {
            return Ending.CIVIL_WAR;
        }
        if (riots > 0 && lastConcessionDay >= 0 && day - lastConcessionDay <= ep.riotMemoryDays
                && (lastSuppressedDay < 0 || lastConcessionDay > lastSuppressedDay)) {
            return Ending.RIOT_REFORMS;
        }
        if (suppressedRiots > 0 && lastSuppressedDay >= 0 && day - lastSuppressedDay <= ep.riotMemoryDays
                && (lastConcessionDay < 0 || lastSuppressedDay > lastConcessionDay)) {
            return Ending.RIOT_SUPPRESSED;
        }
        if (splitDays > 0 && lastSplitDay >= 0 && day - lastSplitDay <= ep.splitMemoryDays) return Ending.SPLIT;
        int firms = 0;
        for (int oi = 0; oi < orgs.size(); oi++) if (orgs.get(oi).ownerHouseholdId >= 0) firms++;
        if (firms >= ep.oligarchyMinFirms && last.giniMoney >= ep.oligarchyGini) return Ending.OLIGARCHY;
        int popYearAgo = daily.get(Math.max(0, n - 1 - p.sim.daysPerYear)).population;
        double growth = popYearAgo > 0 ? (pop - popYearAgo) / (double) popYearAgo : 0;
        if (last.meanTrust >= ep.prosperityTrust && last.meanGrievance <= ep.prosperityMaxGrievance
                && growth >= ep.prosperityGrowth) {
            return Ending.PROSPERITY;
        }
        return Ending.STAGNATION;
    }

    public static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
