package uezd.core;

/**
 * Every tunable constant of the simulation lives here and is overridable from JSON / CLI.
 * No magic numbers in the simulation code.
 *
 * Groups:
 *  - sim, needs, utility      — the rhythm of the day, needs and the utility weights of every action;
 *  - kinds                    — one row per object / institution (see {@link KindParams});
 *  - market                   — bread prices, wholesale, queues and wages in the labour market;
 *  - fiscal                   — taxes, allowances, the town treasury and the housing levy;
 *  - social, population, health, nature, world — society, demography, illnesses, weather, town plan;
 *  - construction, town       — housing for grown-up children, public works and town comfort.
 */
public class Params {
    public SimParams sim = new SimParams();
    public NeedsParams needs = new NeedsParams();
    public UtilityParams utility = new UtilityParams();
    public KindsParams kinds = new KindsParams();
    public MarketParams market = new MarketParams();
    public FiscalParams fiscal = new FiscalParams();
    public SocialParams social = new SocialParams();
    public PopulationParams population = new PopulationParams();
    public HealthParams health = new HealthParams();
    public WorldParams world = new WorldParams();
    public NatureParams nature = new NatureParams();
    public ConstructionParams construction = new ConstructionParams();
    /** Municipal development: civic buildings for a growing town and small amenities (street lamps, trees). */
    public TownParams town = new TownParams();
    /** Societies of convictions: core beliefs, factions and the tension between them. */
    public SocietyParams society = new SocietyParams();
    /** Street conflicts and fights. */
    public ConflictParams conflict = new ConflictParams();
    /** Public unrest, riots, concessions and crackdowns. */
    public UnrestParams unrest = new UnrestParams();
    /** Private enterprise: households founding their own shops and farms. */
    public EnterpriseParams enterprise = new EnterpriseParams();
    /** Territory growth (new districts) and paved roads. */
    public ExpansionParams expansion = new ExpansionParams();
    /** Thresholds that turn a finished run into an ending. */
    public EndingsParams endings = new EndingsParams();

    public static class SimParams {
        public int ticksPerDay = 144;          // 10 minutes per tick (hours are converted with ticksPerDay / 24)
        public int daysPerYear = 360;          // 12 months of 30 days, 4 seasons of 90 days
        public double walkCellsPerTick = 36.0; // 3.6 cells/s at 1 s/s: a brisk, lively town pace (≈60 px/s at zoom 1.2)
        // small everyday fidgeting: resting residents shuffle around their spot instead of freezing in place
        public double wanderRadius = 0.30;      // cells around the anchor (home centre)
        public double wanderChancePerTick = 0.30; // chance per tick to pick a new little spot while idling
        public int startTickOfDay = 36;        // start at 06:00
        public int preWorkTicks = 6;           // may leave for work up to 1 hour before opening
        public double decisionNoise = 10.0;    // Gumbel temperature of utility choice
        public int maxBuyQty = 10;
        // terrain: worn footpaths and the stream
        public double pathWearPerTick = 0.006;   // wear added to a cell when somebody walks through it
        public double roadWear = 32.0;           // wear at which a trail becomes a packed path (only busy routes get there)
        public double pathWearDecayPerDay = 0.004; // grass slowly reclaims unused trails, so paths settle at busy routes
        public double pathSpeedBonus = 0.22;     // max walking speed bonus on a worn path
        public double streetSpeedBonus = 0.12;   // planned town streets are packed earth: a small extra bonus
        public double waterSpeedFactor = 0.55;   // wading through the stream is slow
        public int riverWidth = 2;
        /** Daily per-object histories for the cards' charts (false for century runs: saves memory). */
        public boolean recordObjectHistory = true;
    }

    public static class NeedsParams {
        public double satietyDecayPerTick = 0.85;
        public double sleepSatietyFactor = 0.5;
        public double childConsumptionFactor = 0.65; // children under working age eat noticeably less
        public double energyDecayPerTick = 0.9;
        public double sleepRestorePerTick = 2.1;
        public double mealSatiety = 70.0;
        public int eatTicks = 3;
        public double hungryThreshold = 25.0;
        public double hungryGrievancePerTick = 0.05;
        public double starveDamagePerTick = 0.05;
        public double healPerTick = 0.008;
        public double sleepWakeEnergy = 99.5;
    }

    public static class UtilityParams {
        public double wEat = 2.0;
        public double wSleep = 1.1;
        public double nightSleepBonus = 150.0;
        public int nightStartHour = 21;
        public int nightEndHour = 6;
        public double urgentEatBonus = 40.0;
        public double eatMaxSatiety = 70.0;        // eat only when peckish, not at every opportunity
        public double wEatHungerBonus = 1.5;      // extra pull of a meal when below that threshold
        public double wWork = 1.2;
        public double workShiftBonus = 35.0;
        public double desiredMoney = 40.0;
        public double wFoodStock = 1.0;
        public double targetFoodStock = 9.0;
        public double wPriceAversion = 1.0;
        public double wDistance = 0.8;
        public double wQueue = 1.2;
        public double buyWhenStockedFactor = 0.35;
        public double findJobBonus = 12.0;
        public double findJobNeedThreshold = 20.0;
        public double jobSwitchBonus = 8.0;        // willingness to move to a better-paid vacant job
        public double jobSwitchWageMargin = 0.25;
        public double jobSwitchWagePull = 30.0;
        public double idleScore = 8.0;
        public int idleTicks = 6;
        public double minWorkEnergy = 12.0;
        public double sleepMinEnergy = 40.0; // during the day agents only lie down when exhausted
        public double schoolDesire = 48.0;       // kids go to school when they are not hungry
        public double registerDesire = 110.0;     // adults want to register as citizens
        public double healDesire = 85.0;          // a sick resident wants to see a doctor when there is one on duty
        // natural daily rhythms (no schedules): personal chronotype shifts the night window,
        // and people leave for work earlier or later depending on character
        public int chronotypeShiftTicks = 7;      // +/- 70 min of the night window for extreme larks / owls
        // work lead = preWorkTicks * (leaveEarlyMinFactor + (leaveEarlyMaxFactor - leaveEarlyMinFactor) * (will + anxiety) / 2):
        // wilful and anxious people leave earlier, calm and easy-going ones cut it fine
        public double leaveEarlyMinFactor = 0.25;
        public double leaveEarlyMaxFactor = 1.8;
        // daytime strolls: spare time in fine weather is sometimes spent at a pleasant spot (the square, a tree)
        public double strollDesire = 4.2;         // baseline pull of a walk compared with staying at home (idleScore)
        public double strollPull = 5.0;           // sociability pulls this much; greenery near home pulls half of it
        public double strollMinSatiety = 35.0;
        public double strollMinEnergy = 55.0;
        public double strollChildFactor = 0.6;    // children stroll a little less eagerly than adults
    }

    /**
     * One row per object or institution of the town. Only the fields relevant for a kind are filled in;
     * everything about one object (what it costs, how it is built, who works there, when it is open) lives here.
     */
    public static class KindParams {
        /** How many stand in the town at the start (farms, shops, schools, halls, hospitals). */
        public int initialCount = 0;
        /** Price paid into the treasury when the works are ordered (0 = never ordered). */
        public double cost = 0;
        /** Builder-hours needed to finish a construction site of this kind. */
        public double workHours = 0;
        /** How many sites of this kind may be under construction at once (0 = not limited here). */
        public int maxSites = 0;
        /** Pay of the people working here. */
        public double wagePerHour = 0;
        /** Workplace seats (for a shop: cashier seats, alternately in the first and the second shift). */
        public int slots = 0;
        public int openHour = 0;
        public int closeHour = 0;
        /** Shop only: length of one cashier shift; shift 1 runs from opening, shift 2 ends at closing. */
        public int shiftHours = 0;
        /** Work speed factor = skillBase + skillSlope * skill (skill is 0..1; its meaning depends on the kind). */
        public double skillBase = 0;
        public double skillSlope = 0;
        /** Initial cash of the organisations opened at the start. */
        public double initialCash = 0;
        /** Shop only: goods on the shelves at the start. */
        public double initialStock = 0;
        /** Farm only: food produced per worker-hour (before skill, season and weather). */
        public double yieldPerWorkerHour = 0;
        /** Farm only: share of the stock lost every day (before weather). */
        public double spoilagePerDay = 0;
        /** Shop only: cashier minutes needed to serve one customer. */
        public double serviceMinutes = 0;
        /** Hospital only: fee paid by the patient's household, ticks of treatment and health restored. */
        public double fee = 0;
        public int serviceTicks = 0;
        public double restore = 0;
    }

    public static class KindsParams {
        /** A family's log house for a grown-up child (see construction.*). */
        public KindParams house = kind(160.0, 48.0, 4);                 // cost, workHours, maxSites
        /** Farm: craft raises the yield, stock spoils daily. */
        public KindParams farm = farm();
        /** Shop: two overlapping cashier shifts cover the trading day; cashier speed depends on knowledge and influence. */
        public KindParams shop = shop();
        public KindParams school = school();
        /** Town hall: clerks register citizens. */
        public KindParams hall = hall();
        public KindParams hospital = hospital();
        /** The builders' brigade: raises every construction site at the wage of its own kind. */
        public KindParams builders = builders();
        /** Street lamp and tree: small municipal works with a modest price and a one-man brigade. */
        public KindParams lamp = works(14.0, 4.0);
        public KindParams tree = works(7.0, 2.0);

        private static KindParams kind(double cost, double workHours, int maxSites) {
            KindParams k = new KindParams();
            k.cost = cost;
            k.workHours = workHours;
            k.maxSites = maxSites;
            return k;
        }

        private static KindParams works(double cost, double workHours) {
            KindParams k = new KindParams();
            k.cost = cost;
            k.workHours = workHours;
            return k;
        }

        private static KindParams farm() {
            KindParams k = new KindParams();
            k.initialCount = 3;
            k.initialCash = 300.0;
            k.wagePerHour = 2.8;
            k.slots = 120;
            k.openHour = 7;
            k.closeHour = 17;
            k.skillBase = 0.4;
            k.skillSlope = 0.6;
            k.yieldPerWorkerHour = 0.62;
            k.spoilagePerDay = 0.05;
            return k;
        }

        private static KindParams shop() {
            KindParams k = new KindParams();
            k.initialCount = 2;
            k.initialCash = 200.0;
            k.initialStock = 80.0;
            k.cost = 110.0;
            k.workHours = 30.0;
            k.wagePerHour = 3.15;
            k.slots = 4;
            k.openHour = 7;
            k.closeHour = 21;
            k.shiftHours = 8;
            k.skillBase = 0.5;
            k.skillSlope = 0.9;
            k.serviceMinutes = 1.5;
            return k;
        }

        private static KindParams school() {
            KindParams k = new KindParams();
            k.initialCount = 1;
            k.cost = 180.0;
            k.workHours = 52.0;
            k.wagePerHour = 3.2;
            k.slots = 2;
            k.openHour = 8;
            k.closeHour = 14;
            return k;
        }

        private static KindParams hall() {
            KindParams k = new KindParams();
            k.initialCount = 1;
            k.wagePerHour = 3.0;
            k.slots = 2;
            k.openHour = 8;
            k.closeHour = 20;
            return k;
        }

        private static KindParams hospital() {
            KindParams k = new KindParams();
            k.initialCount = 1;
            k.cost = 210.0;
            k.workHours = 60.0;
            k.wagePerHour = 3.6;
            k.slots = 2;
            k.openHour = 8;
            k.closeHour = 15;
            k.fee = 8.0;
            k.serviceTicks = 4;
            k.restore = 30.0;
            return k;
        }

        private static KindParams builders() {
            KindParams k = new KindParams();
            k.wagePerHour = 3.3;
            k.slots = 4;
            k.openHour = 7;
            k.closeHour = 16;
            k.skillBase = 0.55;
            k.skillSlope = 0.65;
            return k;
        }
    }

    /** Bread prices, wholesale, queues and the labour market. */
    public static class MarketParams {
        public double foodPriceStart = 11.0;
        public double foodPriceMin = 4.0;
        public double foodPriceMax = 25.0;
        /** Farm-gate price: shops buy from farms cheaper than they sell, so the trade margin pays their wages. */
        public double wholesalePrice = 9.0;
        public double restockHigh = 125.0;               // shops top up their shelves to this level every tick
        public int priceAdjustIntervalTicks = 0;         // 0 = fixed municipal price; 144 = daily market pricing
        public double priceTargetDaysOfStock = 0.44;     // desired shop stock expressed in days of sales
        public double priceAdjustRate = 0.15;
        // a buyer's patience = queuePatienceTicks * (1 - spread/2 + spread * will)
        public double queuePatienceTicks = 16.0;
        public double queuePatienceSpread = 0.8;
        public double skillGainPerHour = 0.01;
        public double vacancyWageGrowth = 0.05;          // a shop with a vacant cashier seat raises its offer daily
        public double vacancyWageCapMultiplier = 2.0;    // ... up to this multiple of the base wage
    }

    /** Taxes, allowances, the town treasury and the housing levy. */
    public static class FiscalParams {
        public double taxRate = 0.27;                    // starting income tax on wages, collected into the treasury
        /** The council adjusts the income tax daily to keep the treasury near taxTreasuryTarget (false = fixed taxRate). */
        public boolean autoTax = false;
        public double taxAdjustPerDay = 0.0002;          // rate points per day (0.07 per year)
        public double taxMin = 0.05;
        public double taxMax = 0.36;
        public double taxTreasuryTarget = 1200.0;        // below it the tax creeps up, above twice it the tax is cut
        // --- austerity (sekvestr): when the treasury sinks too deep into debt, allowances and public wages are cut
        public double sekvestrDebtLimit = -2000000.0;
        public double sekvestrEndTreasury = -500000.0;
        public double sekvestrAllowanceFactor = 0.75;
        public double sekvestrWageFactor = 0.9;
        public double sekvestrGrievancePerDay = 0.5;      // public servants resent unpaid wages
        // --- wealth levy: a yearly share of every family's savings above a threshold goes to the treasury
        // (this is how the town shares the profit of its merchants and keeps inequality from running away)
        public boolean wealthTaxEnabled = true;
        public double wealthTaxRatePerYear = 0.30;
        public double wealthTaxThreshold = 300.0;
        public double treasuryInitial = 500.0;           // starting balance of the town treasury
        public double treasuryReserve = 700.0;           // public works never take the treasury below this reserve
        /** State child allowance: coins per child under working age per day, paid from the municipal sector. */
        public double childAllowancePerDay = 14.6;
        // housing: property tax, arrears, eviction and moving into a vacant municipal house
        public double housingTaxPerDay = 2.0;            // property tax per household with a home
        public double evictionArrears = 2.5;             // unpaid housing tax that leads to eviction
        public double homelessDeposit = 20.0;            // money needed to move into a vacant municipal house
    }

    public static class SocialParams {
        public int talkEveryTicks = 2;
        public double talkChancePerAgent = 0.04;
        public double talkAxisRate = 0.03;
        public double talkGrievanceRate = 0.05;
        public double talkTrustRate = 0.03;
        public double talkOpinionGain = 1.5;
        public double tieThreshold = 25.0;
        public double grievanceDecayPerTick = 0.02;
        public double grievanceGiveUp = 12.0;
        public double grievanceStockout = 6.0;
        public double grievanceCantAfford = 3.0;
        public double trustStartMean = 55.0;
        public double trustStartSd = 12.0;
        public double trustLossPerGrievance = 0.25;
        public double trustGainPerGrievance = 0.2;
        public double trustBaselinePull = 0.0004;    // when life is fine, trust slowly drifts back to its baseline
        public double priceShockGrievance = 2.0;         // grievance on a purchase when the price is above the remembered one
        public double priceExpectationAdapt = 0.25;      // how fast the remembered price adapts to the current one
        public double envyGrievance = 0.5;               // grievance from talking to a much richer neighbour
        public double envyRatio = 1.6;
        public double overworkGrievancePerTick = 0.015;
        public double overworkEnergyThreshold = 10.0;
        public double evictionGrievance = 20.0;          // one-time grievance when a family loses its home
        public double homelessGrievancePerTick = 0.01;   // slow grievance while sleeping rough
        // Blame attribution: four addresses compete; each starts from its base weight and is shifted by the
        // character traits and beliefs that feed it (distrust/knowledge/independence -> government, equality -> the
        // rich, tradition -> outsiders, suggestibility/trust -> oneself). Bases are close so the shares stay varied.
        public double blameGovBase = 0.19;
        public double blameRichBase = 0.26;
        public double blameOutsidersBase = 0.22;
        public double blameSelfBase = 0.13;
        public double blameGovLowTrust = 0.30;
        public double blameGovKnowledge = 0.10;
        public double blameGovIndependence = 0.10;
        public double blameRichEquality = 0.65;
        public double blameOutsidersTradition = 0.60;
        public double blameSelfSuggestibility = 0.30;
        public double blameSelfTrust = 0.22;
        // --- friendship, love, festivities: the warm side of life
        /** Friends (opinion at least tieThreshold) help each other: a poor family gets a small gift from a friend's family. */
        public boolean friendshipEnabled = true;
        public double friendGift = 8.0;
        public int friendGiftMaxPerDay = 3;
        public int friendGiftCooldownDays = 14;
        /** Daily grievance of an adult who has no friends at all (loneliness). */
        public double lonelyGrievancePerDay = 0.12;
        /** How strongly friendships between members of different societies dampen the growth of tension (0..1). */
        public double crossTieDamp = 0.5;
        /** A wedding: friends of the newlyweds bring a small money gift to the new family. */
        public double weddingGift = 3.0;
        public int weddingMaxGuests = 12;
        /** Festivals (day-of-year indices): all residents get grievance relief and a little trust. */
        public boolean festivalsEnabled = true;
        public int[] festivalDays = {90, 270};
        public double festivalGrievanceRelief = 5.0;
        public double festivalTrustGain = 1.5;
        // --- the player's own lever: a festival called from the Uprava deck (paid by the treasury, with a cooldown)
        public double festivalCallCost = 350.0;
        public double festivalCallGrievanceRelief = 6.0;
        public double festivalCallTrustGain = 2.5;
        public double festivalCallUnrestRelief = 12.0;
        public int festivalCallCooldownDays = 45;
    }

    public static class PopulationParams {
        public int initialHouseholds = 150;
        public double initialMoney = 150.0;
        public double initialMoneySd = 40.0;
        public double initialFood = 5.0;
        public int workAge = 16;           // end of childhood: school ends and work begins at this age
        public int schoolAgeMin = 6;
        public double registrationFee = 2.0;
        public int registrationTicks = 2;
        public double schoolLearnPerTick = 0.0045;   // knowledge gained per school tick (x teacher / x pupil)
        public double teacherBeliefInfluence = 0.00005; // teachers slowly rub their beliefs into pupils
        public double parentInfluenceFactor = 1.8;   // adult<->child conversations shift beliefs stronger
        public int adultAge = 18;          // majority: citizenship, start of fertile age
        public int elderAge = 62;          // old-age mortality accelerates after this age
        public double adultMortalityPerYear = 0.004;
        public double oldAgeMortalityPerYear = 0.09;
        public boolean birthsEnabled = true;
        public double birthChancePerDay = 0.0007;
        public double birthMinMoney = 30.0;
        public double birthMinFood = 1.5;
        public double birthMinMood = 45.0;
        public int maxChildrenPerHousehold = 4;
        public int fertileAgeMax = 42;
        public double childTraitNoise = 0.08;
        public double childAxisNoise = 0.15;
        // --- family formation: single grown-up children meet, pair and start their own household
        /** Single adults of the opposite sex pair up, move into a vacant house or build a new one, and have children. */
        public boolean pairingEnabled = true;
        /** Daily chance for a single adult woman (18..fertileAgeMax) to find a partner among the single men. */
        public double pairChancePerDay = 0.02;
        // --- newcomers from outside: they settle in a vacant house, bring money and new convictions, and must register
        /** Once a year a family from outside may settle in a vacant municipal house (if the town is calm and well fed). */
        public boolean migrationEnabled = true;
        public double migrationChancePerYear = 0.35;
        public double migrationMinSatiety = 65.0;
        public double migrationMaxUnrest = 35.0;
    }

    public static class HealthParams {
        public boolean enabled = true;
        public double fallIllPerDay = 0.00045;    // base daily chance to fall ill
        public double badWeatherFactor = 2.0;     // rain/storm/snow/frost double the chance
        public double hungryFactor = 1.8;         // satiety below 30
        public double childFactor = 1.4;          // age under 10
        public double elderFactor = 1.6;          // age over 55
        public double infectionPerTalk = 0.012;   // chance to infect a conversation partner
        public double sickDurationDays = 7.0;
        public double sickHealthDrainPerTick = 0.03;
        public double sickGrievancePerTick = 0.02;
        public double immunityDays = 90.0;
        public double sickRestBonus = 46.0;       // utility bonus for SLEEP/rest at home while ill
        public double sickWorkPenalty = 60.0;     // subtracted from WORK / FIND_JOB / SCHOOL / REGISTER while ill
    }

    public static class WorldParams {
        public int mapSize = 64;
        public int blockSize = 7;            // street grid spacing (blocks of 6 x 6 lots between lanes)
        public int squareRadius = 2;         // half-size of the central square (5 x 5 cells with the civic buildings)
        public double streetMeander = 0.9;   // how far (in cells) the lanes gently bend
        public double townRadius = 0.42;     // planned streets stay within this fraction of the map size from the centre
        public double lotNoise = 3.2;        // randomness of house lots around the centre (organic growth)
    }

    /** Log-house construction for the founders and for grown-up children leaving home. */
    public static class ConstructionParams {
        public boolean enabled = true;
        public int initialSites = 2;              // houses laid down by the founders
        public double leaveAge = 19.0;            // grown-up children may set up their own household from this age
        public double leaveReserve = 40.0;        // the family keeps at least this much after paying for the house
        public double leaveShare = 0.35;          // share of the family's remaining money and food the child takes along
    }

    /**
     * Municipal development (a general rule, no scripted events): the town looks after five services — a shop,
     * a school, a hospital, street lamps and trees — and orders public works for whichever is most under-served,
     * as long as the treasury can pay for them and keep its reserve. Every service has a norm (how many residents,
     * pupils or houses one object serves). A home touched by a lamp and/or a grown tree gets "comfort" (0..1),
     * which eases nightly grievance and nudges trust up.
     */
    public static class TownParams {
        public boolean civicEnabled = true;
        public boolean improvementEnabled = true;
        /** The town orders public works by itself; when false only the council's (the player's) orders are built. */
        public boolean autoBuild = true;
        // --- the council (the town's own government): basic elements of its decision, one weight per element
        /** When true the council decides by itself: the clerks on staff weigh service deficits, residents' petitions,
         *  public blame and distrust, and their own convictions (plus a little temper). When false the legacy rule
         *  picks the single most over-loaded service without any noise or people. */
        public boolean councilEnabled = true;
        /** Temper of the council's choice: Gumbel noise added to every candidate's priority. */
        public double gavelNoise = 0.25;
        /** Weight of residents' petitions in a kind's priority (petition share of the population × this weight). */
        public double petitionWeight = 6.0;
        /** A resident petitions the council when grievance reaches this level (0..100). */
        public double petitionGrievance = 25.0;
        /** Daily retention of accumulated petitions (0.85: a petition stays influential for about a week). */
        public double petitionMemory = 0.85;
        /** How strongly the share of residents blaming the government pushes quick visible works (lamps, trees). */
        public double blameUrgency = 0.8;
        /** How strongly low public trust pushes quick visible works. */
        public double distrustUrgency = 0.4;
        /** How strongly the head clerk's convictions skew the choice (0 = a neutral official). */
        public double beliefLean = 0.6;
        // --- norms: one object per this many residents / pupils / houses
        public double residentsPerShop = 150.0;
        public double pupilsPerSchool = 60.0;
        public double residentsPerHospital = 250.0;
        public double housesPerLamp = 18.0;
        public double housesPerTree = 8.0;
        /** Public works (civic buildings, lamps, trees) under construction at once. */
        public int maxSites = 2;
        // --- where lamps and trees stand and how a tree grows
        public double lampSpacing = 4.0;          // lamps try to stand at least this many cells apart
        public double treeSpacing = 2.5;          // trees try to stand at least this many cells apart
        public double treeMatureDays = 180.0;     // a sapling grows from 0 to 1 in this many days
        public double treeMatureGrowth = 0.4;     // from this growth on a tree gives shade and comfort
        // --- comfort (applied once a day through every family's home)
        public double lampRadius = 5.0;           // houses within this distance of a lamp are "lit"
        public double treeRadius = 4.0;           // houses within this distance of a grown tree are "green"
        public double lampShareOfComfort = 0.55;  // a lamp gives 55% of the comfort, a grown tree the other 45%
        public double comfortGrievanceReliefPerDay = 0.40; // grievance relief of a fully comfortable home (lit and green)
        public double comfortTrustPerDay = 0.075;          // trust gain of a fully comfortable home

        /** Grievance relief per day for a home that only has a lamp nearby. */
        public double lampGrievanceReliefPerDay() {
            return comfortGrievanceReliefPerDay * lampShareOfComfort;
        }

        /** Grievance relief per day for a home that only has a grown tree nearby. */
        public double treeGrievanceReliefPerDay() {
            return comfortGrievanceReliefPerDay * (1.0 - lampShareOfComfort);
        }

        /** Trust gain per day for a home that only has a lamp nearby. */
        public double lampTrustPerDay() {
            return comfortTrustPerDay * lampShareOfComfort;
        }

        /** Trust gain per day for a home that only has a grown tree nearby. */
        public double treeTrustPerDay() {
            return comfortTrustPerDay * (1.0 - lampShareOfComfort);
        }
    }

    /**
     * Society: convictions have a core. While a child grows up the core simply follows the current beliefs (family,
     * school, friends); by the age of 16 convictions are fixed, and an adult only bends under talks and daily life,
     * being gently pulled back to his core. The core places an adult in one of the three societies (factions):
     * TRADITION (tradition + order), EQUALITY (equality + order), MARKET (the opposite pole of equality).
     */
    public static class SocietyParams {
        public boolean factionsEnabled = true;
        /** Daily pull of an adult's beliefs back to the core convictions (0 = pure imitation, as before). */
        public double axisAnchorPullPerDay = 0.02;
        /** While growing up, how far family, school and friends bend the convictions a child was born with (0..1). */
        public double upbringingShift = 0.5;
        /** Minimum fit with a society's value profile; below it a resident stays unaffiliated. */
        public double factionMinFit = 0.045;
        /** Share of the order axis inside the equality / market fit (the rest is the equality axis). */
        public double factionOrderShare = 0.25;
        /** Daily cooling of tension between societies (share per day). */
        public double tensionDecayPerDay = 0.025;
        /** Tension added by one fight between members of different societies. */
        public double tensionPerFight = 1.5;
        /** Daily tension built by two large opposing societies: weight × 4·p1·p2 × closeness of their beliefs. */
        public double tensionPolarization = 1.5;
        /** Tension above this means the town is split ("раскол"): rivals clash in the street. */
        public double splitThreshold = 45.0;
        /** Tension above this is open civil strife ("междоусобица"). */
        public double civilWarThreshold = 72.0;
        /** During a split, how much more often members of rival societies start fights. */
        public double splitHeatMult = 2.0;
        /** During a civil war, how much more often fights happen at all. */
        public double civilWarHeatMult = 3.0;
        /** War weariness: extra daily drop of tension while a civil strife is going on (wars burn out). */
        public double warExhaustionPerDay = 1.6;
    }

    /** Street conflicts: an aggrieved adult may pick a quarrel with somebody standing nearby. */
    public static class ConflictParams {
        public boolean enabled = true;
        /** How often (in ticks) quarrels are checked. */
        public int checkEveryTicks = 6;
        /** Chance per check for one aggrieved adult to start a fight (scaled by his grievance and tension). */
        public double fightChancePerAgent = 0.0004;
        /** A street day rarely sees more brawls than this (keeps a crisis from turning into a slaughter). */
        public double maxFightsPerDay = 2.0;
        /** A resident starts fights only when his grievance reaches this level. */
        public double fightMinGrievance = 25.0;
        /** Reach of a brawl: people standing within this many cells of each other. */
        public double fightRadius = 2.5;
        /** Health lost by the loser of a fight (the winner gets off with a quarter of that). */
        public double fightDamage = 16.0;
        /** Chance that the loser dies of his injuries. */
        public double fightDeathChance = 0.012;
        /** Grievance added to both fighters by a brawl. */
        public double fightGrievanceAdd = 5.0;
        /** Opinion drop between the fighters. */
        public double fightOpinionHit = 45.0;
        /** How much more willing a fighter is to pick somebody from a rival society. */
        public double rivalWeight = 2.5;
        /** Grievance gained by witnesses of a brawl (within the fight radius; at most witnessMax of them). */
        public double witnessGrievance = 0.3;
        public int witnessMax = 4;
    }

    /**
     * Unrest: a daily town-wide mood (0..100) built by aggrieved residents, grievance, distrust, hunger, evictions
     * and tension between societies. It cools every day. Above the riot threshold an uprising starts: aggrieved
     * distrustful adults stop working, gather on the square, loot shops and clash with loyalists. After
     * riotDecisionDays the council either yields (bread money for every household, grievance relief, trust gain)
     * if the rioters are numerous enough, or cracks down (grievance and distrust grow, the wounded and dead remain).
     */
    public static class UnrestParams {
        public boolean enabled = true;
        /** How fast unrest moves toward the day's pressure: unrest += (pressure - unrest) × relaxPerDay. */
        public double relaxPerDay = 0.2;
        /** A resident counts as aggrieved for unrest when his grievance reaches this level. */
        public double aggrievedLevel = 30.0;
        /** Unrest from the share of aggrieved residents. */
        public double aggrievedWeight = 45.0;
        /** Unrest from the mean grievance. */
        public double grievanceWeight = 0.55;
        /** Trust level considered normal; lower trust feeds unrest. */
        public double distrustReference = 50.0;
        public double distrustWeight = 0.5;
        /** A resident counts as hungry below this satiety. */
        public double hungerLevel = 35.0;
        public double hungerWeight = 40.0;
        /** Unrest from evictions in the last 30 days per 100 residents. */
        public double evictionWeight = 1.0;
        /** Unrest from the share of days with empty shelves in the last 30 days. */
        public double stockoutWeight = 4.0;
        /** Unrest from tension between societies (× factionTension). */
        public double factionTensionWeight = 0.10;
        /** Unrest level at which an uprising starts. */
        public double riotThreshold = 55.0;
        /** An uprising ends when unrest falls to this level (after a crackdown). */
        public double riotCalmThreshold = 30.0;
        /** Rioters: adults with grievance at least this high and trust at most riotMaxTrust, not blaming themselves. */
        public double riotMinGrievance = 25.0;
        public double riotMaxTrust = 45.0;
        /** Share of adults who must be rioting for the council to yield. */
        public double riotWinShare = 0.30;
        /** Days of rioting before the council decides: yield or crack down. */
        public int riotDecisionDays = 3;
        /** The pull of rioting vs work: base desire + grievance × pull. */
        public double riotDesire = 45.0;
        public double riotGrievancePull = 0.9;
        /** Concession: bread money from the treasury per resident, relief and trust gain for everyone. */
        public double riotDolePerResident = 1.5;
        public double doleGrievanceRelief = 12.0;
        public double doleUnrestRelief = 40.0;
        public double doleTrustGain = 4.0;
        /** Crackdown: grievance and trust loss for rioters, unrest drop, injuries and deaths. */
        public double suppressGrievance = 8.0;
        public double suppressTrustLoss = 4.0;
        public double suppressUnrestDrop = 30.0;
        public double riotInjuryChance = 0.25;
        public double riotDeathChance = 0.03;
        /** Per tick while rioting on the square: chance to loot one loaf from a shop, chance to brawl with a loyalist. */
        public double riotLootChancePerTick = 0.012;
        public double riotBrawlChancePerTick = 0.002;
        // --- the player's own bread dole from the Uprava deck (costs the same 1.5 M per resident)
        public double manualDoleGrievanceRelief = 10.0;
        public double manualDoleUnrestRelief = 20.0;
        public double manualDoleTrustGain = 3.0;
        public int manualDoleCooldownDays = 30;
    }

    /**
     * Private enterprise: a wealthy household with an enterprising adult (craft, will, no strong egalitarian streak)
     * may found a private firm — a farm (hutor) or a shop — paying for the construction itself. The firm's daily
     * cash is settled with its owner: everything above the working capital is profit (minus a small enterprise tax),
     * a loss is covered by the owner's family and, if they cannot, by the treasury.
     */
    public static class EnterpriseParams {
        public boolean enabled = true;
        public boolean allowPrivateFarm = true;
        public boolean allowPrivateShop = true;
        /** How many private firms may operate (or be under construction) at once. */
        public int maxPrivateFirms = 4;
        /** Daily chance that a new firm is founded when there are eligible households. */
        public double foundChancePerDay = 0.01;
        /** The founder's family keeps at least this much money after paying for the construction. */
        public double founderReserve = 60.0;
        public double founderMinCraft = 20.0;
        public double founderMinWill = 0.5;
        public double founderMaxEq = 0.15;
        public double founderMaxAge = 60.0;
        /** Share of the private firm's daily profit taken by the treasury. */
        public double profitTaxRate = 0.45;
        /** Private farm (hutor): price paid by the founder, builder-hours, seats and wage. */
        public double farmCost = 90.0;
        public double farmWorkHours = 24.0;
        public int farmSlots = 14;
        public double farmWagePerHour = 0.0;   // 0 = kinds.farm.wagePerHour
        /** Load norms used to choose what is missing: residents per farm / per shop. */
        public double farmResidentsNorm = 160.0;
        public double shopResidentsNorm = 150.0;
        /** Working capital kept in the firm; the rest of the daily cash above it goes to the owner. */
        public double keepCash = 60.0;
        /** Daily franchise (patent) fee a private firm pays the treasury out of its cash before profit is split. */
        public double franchiseFeePerDay = 90.0;
    }

    /** Territory growth (new districts with a new street and lots) and paved roads. */
    public static class ExpansionParams {
        public boolean enabled = true;
        /** Free planned lots below this number trigger the laying out of a new district. */
        public int lowLotThreshold = 6;
        /** Length (in cells) of the new street laid out in a district. */
        public int districtStreetLength = 7;
        /** Maximum number of new districts over the whole run. */
        public int maxDistricts = 12;
        /** Paving of streets: the busiest unpaved street cells are paved while the treasury can pay. */
        public boolean roadsEnabled = true;
        public double roadCostPerCell = 5.0;
        public int roadCellsPerOrder = 8;
        public double roadSpeedBonus = 0.18;
        /** The treasury keeps at least this much when paving (0 = fiscal.treasuryReserve). */
        public double roadTreasuryReserve = 200.0;
        /** Only cells with wear at least this high are worth paving (0 = any street cell). */
        public double roadMinWear = 2.0;
    }

    /** Thresholds that classify a finished run into one of the endings. */
    public static class EndingsParams {
        public double depopulationShare = 0.45;
        public int depopulationFloor = 80;
        /** How long (days) a civil war, split or riot outcome keeps its mark on the ending. */
        public int civilWarMemoryDays = 720;
        public int splitMemoryDays = 360;
        public int riotMemoryDays = 720;
        public int oligarchyMinFirms = 3;
        public double oligarchyGini = 0.78;
        public double prosperityGrowth = 0.005;
        public double prosperityTrust = 55.0;
        public double prosperityMaxGrievance = 10.0;
    }

    /**
     * Nature: seasons and daily weather. All arrays are indexed by Weather ordinal:
     * CLEAR, CLOUDY, RAIN, STORM, DROUGHT, SNOW, FROST.
     */
    public static class NatureParams {
        public boolean enabled = true;
        public double weatherPersistence = 0.55;  // chance that yesterday's weather continues (spells)
        /** Farm yield swings by +/- this share over the year, peaking at yieldPeakDay. */
        public double seasonAmplitude = 0.15;
        public int seasonPeakDay = 240;
        /** Random yearly harvest shock: relative standard deviation (0 = stable harvests). */
        public double harvestShockSd = 0.05;
        // seasonal probabilities
        public double[] spring = {0.40, 0.27, 0.27, 0.06, 0.00, 0.00, 0.00};
        public double[] summer = {0.48, 0.12, 0.12, 0.08, 0.20, 0.00, 0.00};
        public double[] autumn = {0.24, 0.36, 0.28, 0.08, 0.02, 0.00, 0.02};
        public double[] winter = {0.18, 0.27, 0.00, 0.05, 0.00, 0.38, 0.12};
        // effects by weather
        public double[] yieldEffect = {0.03, 0.00, 0.06, -0.12, -0.22, -0.05, -0.10};
        public double[] walkFactor = {1.00, 1.00, 0.94, 0.86, 1.00, 0.80, 0.92};
        public double[] spoilageFactor = {1.15, 1.00, 0.95, 1.00, 1.50, 0.60, 0.70};
        public double[] grievancePerDay = {-0.40, 0.00, 0.30, 1.20, 0.80, 0.00, 0.50};
    }
}
