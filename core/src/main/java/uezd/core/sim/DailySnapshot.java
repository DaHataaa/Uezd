package uezd.core.sim;

import uezd.core.model.Weather;

/** One line of the city chronicle: state at the end of a day. */
public final class DailySnapshot {
    public int day;
    public Weather weather;
    public int season;

    // demographics / state at day end
    public int population;
    public int adults;
    public int children;
    public int households;
    public int employed;
    public int unemployedAdults;
    public int vacancies;
    public int starving;

    // averages over alive agents at day end
    public double meanSatiety;
    public double meanEnergy;
    public double meanHealth;
    public double meanMood;
    public double meanTrust;
    public double meanGrievance;
    public double aggrievedShare;   // grievance >= 50
    public double blameGovShare;
    public double meanCraft;
    public double meanKnowledge;
    public double meanAge;
    public double meanFriends;

    // economy at day end
    public double meanHhMoney;
    public double giniMoney;
    public double priceAvg;
    public double shopStock;
    public int vacantSlots;
    public double foodTotal;

    // day averages
    public double avgQueue;
    public int maxQueue;

    // cumulative counters
    public long births;
    public long deaths;
    public long starvationDeaths;
    public long purchases;
    public double purchasedUnits;
    public long meals;
    public long giveups;
    public long stockouts;
    public long cashierAbsentTicks;
    public long conversations;
    public long ties;
    public long hires;
    public double producedFood;
    public double consumedFood;
    public double moneyTotal;
    public double treasury;
    public double taxes;
    public double allowance;
    public double housingTax;
    public int homeless;
    public int vacantHouses;
    public long evictions;
    public int citizens;
    public int schoolKids;
    public long registrations;
    public double harvestShock;
    public double unpaidWages;
    public int sick;
    public long illnessCases;
    public long illnessDeaths;
    public long healedCases;
    public double treatmentFees;
    public int houses;
    public int constructionSites;
    public int civicSites;
    public long housesBuilt;
    // municipal development: civic buildings, amenities and how much of the town they cover
    public int shops;
    public int schools;
    public int hospitals;
    public int lamps;
    public int trees;
    public double litShare;      // share of homed households within a lamp radius
    public double greenShare;    // share of homed households within a radius of a grown tree
    public long civicBuilt;
    public long lampsBuilt;
    public long treesPlanted;
    /** Residents' petitions waiting for the council (aged total across all kinds of public work). */
    public double councilPetitions;
    public long strolls;
    // household state and food losses (for the summary charts)
    public double hhMoney;
    public double hhFood;
    public double hhArrears;
    public double spoiledFood;

    // societies, conflicts, unrest, private enterprise, expansion
    public double unrest;
    public boolean rioting;
    public double factionTension;
    public boolean civilWar;
    public int factionTrad;
    public int factionEq;
    public int factionMarket;
    public int factionNone;
    public long fights;
    public long privateFirms;
    public double privateProfit;
    public double privateSubsidies;
    public int pavedCells;
    public int districts;
    /** Today's income tax rate (0..1) and whether the town lives under austerity. */
    public double taxRate;
    public boolean sekvestr;
    /** Share of adult friendships (ties) that connect members of different societies (0..1). */
    public double crossTieShare;
    public long riots;
    public long concessions;
    public long suppressedRiots;
    public long civilWarDays;
    public long splitDays;

    // running price range
    public double priceMin;
    public double priceMax;
}
