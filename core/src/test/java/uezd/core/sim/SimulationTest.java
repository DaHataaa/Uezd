package uezd.core.sim;

import org.junit.jupiter.api.Test;
import uezd.core.Params;
import uezd.core.Rng;
import uezd.core.model.Agent;
import uezd.core.model.NameGen;
import uezd.core.model.Blame;
import uezd.core.model.Building;
import uezd.core.model.Faction;
import uezd.core.model.Household;
import uezd.core.model.Org;
import uezd.core.model.Task;
import uezd.core.model.TaskType;
import uezd.core.params.ParamLoader;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SimulationTest {

    private static Params params(String... overrides) {
        return ParamLoader.load(null, List.of(overrides));
    }

    @Test
    void sameSeedGivesIdenticalRun() {
        Params p = new Params();
        Simulation a = new Simulation(p, 7);
        Simulation b = new Simulation(new Params(), 7);
        a.runDays(120);
        b.runDays(120);
        Map<String, Object> ma = a.summary().toMap();
        Map<String, Object> mb = b.summary().toMap();
        assertEquals(ma, mb);
        assertEquals(a.tick, b.tick);
        assertEquals(a.agents.size(), b.agents.size());
        for (int i = 0; i < a.agents.size(); i++) {
            assertEquals(a.agents.get(i).x, b.agents.get(i).x, 0.0);
            assertEquals(a.agents.get(i).y, b.agents.get(i).y, 0.0);
            assertEquals(a.agents.get(i).satiety, b.agents.get(i).satiety, 0.0);
        }
    }

    @Test
    void differentSeedsGiveDifferentRuns() {
        Simulation a = new Simulation(new Params(), 1);
        Simulation b = new Simulation(new Params(), 2);
        a.runDays(60);
        b.runDays(60);
        assertNotEquals(a.summary().toMap(), b.summary().toMap());
    }

    @Test
    void invariantsHoldForTwoYears() {
        Simulation sim = new Simulation(new Params(), 1);
        sim.runDays(720);
        // checkInvariants() is called after every simulated day inside endOfDay();
        // if something leaked, the run would already have thrown. Validate the books explicitly too:
        double money = 0;
        for (var hh : sim.households) money += hh.money;
        for (var org : sim.orgs) money += org.cash;
        money += sim.treasury;
        // every coin stays in the town except what the treasury paid outside for public works and paved roads
        // (newcomer families bring their own money and food into the town)
        assertEquals(sim.initialMoney + sim.newcomerMoney - sim.worksSpent - sim.roadsSpent, money,
                1e-6 * Math.max(1.0, sim.initialMoney));
        double food = 0;
        for (var hh : sim.households) food += hh.food;
        for (var org : sim.orgs) food += org.stock;
        assertEquals(sim.initialFood + sim.newcomerFood + sim.producedFood - sim.consumedFood - sim.spoiledFood, food,
                1e-6 * Math.max(1.0, sim.initialFood + sim.producedFood));
    }

    @Test
    void invariantsHoldAcrossExtremeParameters() {
        String[][] variants = {
                {"market.foodPriceStart=3"},
                {"market.foodPriceStart=20"},
                {"kinds.farm.wagePerHour=1.0"},
                {"kinds.shop.slots=1"},
                {"market.priceAdjustIntervalTicks=144", "market.foodPriceStart=9"},
                {"population.birthsEnabled=false"},
                {"population.birthChancePerDay=0.005"},
                {"social.talkChancePerAgent=0.5"},
                {"sim.decisionNoise=40"},
        };
        for (String[] v : variants) {
            Simulation sim = new Simulation(params(v), 3);
            sim.runDays(180);
            sim.checkInvariants();
            assertTrue(sim.agents.size() > 0, "some agent must survive in variant " + String.join(",", v));
        }
    }

    @Test
    void defaultTownLivesAndTrades() {
        Simulation sim = new Simulation(new Params(), 1);
        sim.runDays(360);
        RunSummary s = sim.summary();
        assertEquals(360, s.days);
        assertTrue(s.purchases > 1000, "people must buy food: " + s.purchases);
        assertTrue(s.meals > 10000, "people must eat: " + s.meals);
        assertTrue(s.producedFood > 1000, "farms must produce: " + s.producedFood);
        assertTrue(s.conversations > 1000, "people must talk: " + s.conversations);
        assertTrue(s.populationEnd > 250, "the town must survive: " + s.populationEnd);
        assertTrue(s.satietyEnd > 50, "people must be fed: " + s.satietyEnd);
        assertTrue(s.starvationDeaths <= 5, "default parameters should keep starvation marginal: " + s.starvationDeaths);
    }

    @Test
    void slotsAndJobsStayConsistent() {
        Simulation sim = new Simulation(new Params(), 4);
        sim.runDays(200);
        for (var org : sim.orgs) {
            for (int i = 0; i < org.slots.size(); i++) {
                var sl = org.slots.get(i);
                if (sl.workerId >= 0) {
                    var w = sim.agents.get(sl.workerId);
                    assertTrue(w.alive);
                    assertEquals(org.id, w.jobOrg);
                    assertEquals(i, w.jobSlot);
                }
            }
        }
        int employed = 0;
        for (var a : sim.agents) if (a.alive && a.jobOrg >= 0) employed++;
        assertEquals(sim.daily.get(sim.daily.size() - 1).employed, employed);
    }

    @Test
    void lowWagesWithoutAllowanceCauseHardship() {
        Simulation normal = new Simulation(new Params(), 2);
        Simulation poor = new Simulation(params("kinds.farm.wagePerHour=1.5", "fiscal.childAllowancePerDay=0"), 2);
        normal.runDays(360);
        poor.runDays(360);
        assertTrue(poor.summary().meanGrievance > normal.summary().meanGrievance + 5,
                "low wages must produce more grievance");
        assertTrue(poor.summary().starvationDeaths > 100, "1.5 coins/hour without child allowance must cause famine");
        assertTrue(normal.summary().starvationDeaths <= 5, "the default town must not starve: " + normal.summary().starvationDeaths);
    }

    @Test
    void taxesAndAllowanceFlowThroughTreasury() {
        Simulation taxed = new Simulation(params("fiscal.taxRate=0.3"), 1);
        taxed.runDays(60);
        assertTrue(taxed.taxesCollected > 5000, "taxes must be collected: " + taxed.taxesCollected);
        assertTrue(taxed.allowancePaid > 0, "child allowance must be paid from the treasury");
        Simulation noTax = new Simulation(params("fiscal.taxRate=0"), 1);
        noTax.runDays(60);
        assertEquals(0.0, noTax.taxesCollected, 1e-9);
        double hhTaxed = 0, hhNoTax = 0;
        for (var h : taxed.households) hhTaxed += h.money;
        for (var h : noTax.households) hhNoTax += h.money;
        assertTrue(hhTaxed < hhNoTax, "with income tax households keep less cash on hand");
    }

    @Test
    void propertyTaxCanLeadToEvictionAndHomelessness() {
        Simulation sim = new Simulation(params(
                "fiscal.housingTaxPerDay=10", "fiscal.evictionArrears=1",
                "fiscal.childAllowancePerDay=0", "fiscal.taxRate=0"), 1);
        sim.runDays(120);
        assertTrue(sim.evictions > 0, "a heavy property tax must evict families: " + sim.evictions);
        assertTrue(sim.summary().homelessEnd > 0, "evicted families stay homeless at least for a while");
        sim.checkInvariants();
    }

    @Test
    void calendarMovesThroughDaysMonthsAndYears() {
        Simulation sim = new Simulation(new Params(), 1);
        assertEquals(1, sim.yearNumber());
        assertEquals("1 марта, год 1", sim.dateLabel());
        sim.runDays(30);
        assertEquals("1 апреля, год 1", sim.dateLabel());
        sim.runDays(15);
        assertEquals("16 апреля, год 1", sim.dateLabel());
        sim.runDays(315);
        assertEquals("1 марта, год 2", sim.dateLabel());
        sim.runDays(400);
        assertTrue(sim.yearNumber() >= 3, "year counter must advance: " + sim.yearNumber());
    }

    @Test
    void childrenGrowGoToSchoolAndRegisterAsCitizens() {
        Simulation sim = new Simulation(new Params(), 1);
        sim.runDays(1080);
        RunSummary s = sim.summary();
        assertTrue(s.registrations > 0, "young adults must register as citizens: " + s.registrations);
        assertTrue(s.schoolKidsEnd > 20, "school-age children must exist: " + s.schoolKidsEnd);
        assertTrue(s.meanKnowledge > 30, "school must raise knowledge: " + s.meanKnowledge);
        int unregisteredAdults = 0;
        for (var a : sim.agents) if (a.alive && a.age >= 18 && !a.citizen) unregisteredAdults++;
        assertTrue(unregisteredAdults <= 5, "almost all adults must be registered: " + unregisteredAdults);
        Simulation off = new Simulation(params("kinds.school.initialCount=0", "kinds.hall.initialCount=0", "town.civicEnabled=false"), 1);
        off.runDays(1080);
        assertEquals(0, off.summary().registrations);
        assertTrue(s.meanKnowledge > off.summary().meanKnowledge + 1.0,
                "school must add knowledge: " + s.meanKnowledge + " vs " + off.summary().meanKnowledge);
    }

    @Test
    void weatherChangesOverTheYearAndCanBeDisabled() {
        Simulation sim = new Simulation(new Params(), 1);
        sim.runDays(360);
        java.util.HashSet<uezd.core.model.Weather> kinds = new java.util.HashSet<>();
        for (DailySnapshot s : sim.daily) kinds.add(s.weather);
        assertTrue(kinds.size() >= 4, "weather must vary through the year: " + kinds);
        assertTrue(sim.summary().badWeatherShare > 0.03, "harsh weather must happen: " + sim.summary().badWeatherShare);
        Simulation off = new Simulation(params("nature.enabled=false"), 1);
        off.runDays(60);
        for (DailySnapshot s : off.daily) assertEquals(uezd.core.model.Weather.CLEAR, s.weather);
    }

    @Test
    void memoryAndRelationsAppear() {
        Simulation sim = new Simulation(new Params(), 1);
        sim.runDays(90);
        int withMemory = 0, withFriends = 0, withOpinions = 0;
        double tie = sim.p.social.tieThreshold;
        for (var a : sim.agents) {
            if (!a.alive) continue;
            if (a.memCount > 0) withMemory++;
            if (!a.opinions.isEmpty()) withOpinions++;
            for (Float v : a.opinions.values()) if (v >= tie) { withFriends++; break; }
        }
        assertTrue(withMemory > 50, "agents remember events: " + withMemory);
        assertTrue(withOpinions > 50, "agents know each other: " + withOpinions);
        assertTrue(withFriends > 10, "friendships form: " + withFriends);
    }

    // ------------------------------------------------------------------
    // Speed presets, smooth rendering data, illness
    // ------------------------------------------------------------------

    @Test
    void speedPresetsMatchRealTimeProportions() {
        assertEquals(0.0, SimSpeed.PAUSE.ticksPerSecond(144), 0.0);
        assertEquals(1.0 / 600.0, SimSpeed.SECOND.ticksPerSecond(144), 1e-12);
        assertEquals(0.1, SimSpeed.MINUTE.ticksPerSecond(144), 1e-12);
        assertEquals(6.0, SimSpeed.HOUR.ticksPerSecond(144), 1e-12);
        assertEquals(144.0, SimSpeed.DAY.ticksPerSecond(144), 1e-12);
        assertEquals(1008.0, SimSpeed.WEEK.ticksPerSecond(144), 1e-12);
        assertEquals(4320.0, SimSpeed.MONTH.ticksPerSecond(144), 1e-12);
        assertEquals(51840.0, SimSpeed.YEAR.ticksPerSecond(144), 1e-12, "a 360-day year per second");
        assertEquals(12 * SimSpeed.MONTH.ticksPerSecond(144), SimSpeed.YEAR.ticksPerSecond(144), 1e-12);
        // the labels are honest proportions of each other
        assertEquals(60 * SimSpeed.SECOND.ticksPerSecond(144), SimSpeed.MINUTE.ticksPerSecond(144), 1e-12);
        assertEquals(60 * SimSpeed.MINUTE.ticksPerSecond(144), SimSpeed.HOUR.ticksPerSecond(144), 1e-12);
        assertEquals(24 * SimSpeed.HOUR.ticksPerSecond(144), SimSpeed.DAY.ticksPerSecond(144), 1e-12);
        assertEquals(7 * SimSpeed.DAY.ticksPerSecond(144), SimSpeed.WEEK.ticksPerSecond(144), 1e-12);
        assertEquals(30 * SimSpeed.DAY.ticksPerSecond(144), SimSpeed.MONTH.ticksPerSecond(144), 1e-12);
        // with a finer tick (24 s each) an hour per second is 150 ticks/s, but still exactly 3600 simulated seconds/s
        assertEquals(150.0, SimSpeed.HOUR.ticksPerSecond(3600), 1e-9);
        assertEquals(3600.0, SimSpeed.DAY.ticksPerSecond(3600), 1e-9);
        assertEquals(3600.0, SimSpeed.HOUR.ticksPerSecond(3600) * 86400.0 / 3600.0, 1e-9);
        assertEquals(86400.0, SimSpeed.DAY.ticksPerSecond(3600) * 86400.0 / 3600.0, 1e-9);
        assertEquals(SimSpeed.DAY, SimSpeed.byIndex(4));
        assertEquals(SimSpeed.MONTH, SimSpeed.byIndex(6));
        assertEquals(SimSpeed.YEAR, SimSpeed.byIndex(99));
    }

    @Test
    void previousPositionsAreLatchedEveryTickForSmoothRendering() {
        Simulation sim = new Simulation(new Params(), 1);
        double maxStep = sim.p.sim.walkCellsPerTick
                * (1.0 + sim.p.sim.pathSpeedBonus + sim.p.sim.streetSpeedBonus) + 1e-9;
        assertTrue(sim.p.sim.walkCellsPerTick >= 10.0,
                "a brisk natural walk at 1 s/s: " + sim.p.sim.walkCellsPerTick + " cells per 10-minute tick");
        sim.step();
        sim.step();
        int moved = 0;
        for (var a : sim.agents) {
            if (!a.alive) continue;
            assertTrue(Double.isFinite(a.prevX) && Double.isFinite(a.prevY));
            double d = Math.hypot(a.x - a.prevX, a.y - a.prevY);
            if (d > 1e-9) moved++;
            assertTrue(d <= maxStep, "one tick must not move an agent farther than its walking step: " + d);
        }
        assertTrue(moved > 0, "some agents must be walking on the first ticks");
        sim.runDays(1);
        for (var a : sim.agents) {
            if (!a.alive) continue;
            double d = Math.hypot(a.x - a.prevX, a.y - a.prevY);
            assertTrue(d <= maxStep, "tick movement must stay bounded for interpolation: " + d);
        }
        // a newborn starts exactly at home (no interpolation streak from the map corner)
        for (var a : sim.agents) {
            if (a.alive && a.age == 0.0) assertEquals(a.x, a.prevX, 1e-9);
        }
    }

    @Test
    void illnessRunsItsCourseAndGrantsImmunity() {
        Params p = params("health.fallIllPerDay=1.0", "health.sickDurationDays=3", "health.immunityDays=30",
                "health.infectionPerTalk=0.0", "health.badWeatherFactor=1.0", "health.hungryFactor=1.0",
                "health.childFactor=1.0", "health.elderFactor=1.0", "health.sickRestBonus=0",
                "health.sickWorkPenalty=0", "population.birthsEnabled=false");
        Simulation sim = new Simulation(p, 1);
        sim.runDays(1);
        int sick = sim.sickCount();
        assertTrue(sick > 300, "everyone falls ill on day 1: " + sick);
        assertEquals(sick, sim.illnessCases);
        sim.runDays(3);
        assertEquals(0, sim.sickCount(), "illness must end after sickDurationDays");
        int immune = 0;
        for (var a : sim.agents) if (a.alive && a.immuneUntilTick > sim.tick) immune++;
        assertTrue(immune > 300, "recovered agents are immune: " + immune);
        long casesAfterRecovery = sim.illnessCases;
        sim.runDays(20);
        assertEquals(casesAfterRecovery, sim.illnessCases, "no new cases during immunity");
        sim.runDays(15);
        assertTrue(sim.illnessCases > casesAfterRecovery, "immunity expires and new cases appear");
    }

    @Test
    void infectionSpreadsThroughConversations() {
        Params base = params("health.fallIllPerDay=0.0", "health.sickDurationDays=1000",
                "health.infectionPerTalk=0.5", "kinds.hospital.initialCount=0", "population.birthsEnabled=false");
        Simulation sim = new Simulation(base, 1);
        // a group of working residents falls ill: at work, on the square and at home they talk to other people
        int seeded = 0;
        for (var a : sim.agents) {
            if (a.alive && a.jobOrg >= 0 && a.age >= 18 && seeded < 30) {
                a.sick = true;
                a.sickUntilTick = sim.tick + 1000L * sim.ticksPerDay;
                seeded++;
            }
        }
        sim.illnessCases = seeded;
        sim.runDays(10);
        assertTrue(sim.illnessCases > seeded, "sick residents must infect others in conversations: " + sim.illnessCases + " vs " + seeded);

        Simulation closed = new Simulation(params("health.fallIllPerDay=0.0", "health.infectionPerTalk=0.0",
                "kinds.hospital.initialCount=0", "population.birthsEnabled=false"), 1);
        int seeded2 = 0;
        for (var a : closed.agents) {
            if (a.alive && a.jobOrg >= 0 && a.age >= 18 && seeded2 < 30) {
                a.sick = true;
                a.sickUntilTick = closed.tick + 1000L * closed.ticksPerDay;
                seeded2++;
            }
        }
        closed.illnessCases = seeded2;
        closed.runDays(10);
        assertEquals(seeded2, closed.illnessCases, "with infectionPerTalk=0 nobody else gets ill");

        Simulation off = new Simulation(params("health.enabled=false", "health.fallIllPerDay=1.0"), 1);
        off.runDays(10);
        assertEquals(0, off.illnessCases);
        assertEquals(0, off.sickCount());
    }

    @Test
    void hospitalTreatsTheSickForAFee() {
        String[] base = {"health.fallIllPerDay=1.0", "health.infectionPerTalk=0.0", "health.sickDurationDays=30",
                "health.badWeatherFactor=1.0", "health.hungryFactor=1.0", "health.childFactor=1.0",
                "health.elderFactor=1.0", "kinds.hospital.fee=2.0", "population.birthsEnabled=false"};
        Simulation sim = new Simulation(params(base), 1);
        // doctors themselves stay immune in this test, otherwise in an all-sick town nobody would be on duty
        for (Org org : sim.orgs) {
            if (org.type != Org.Type.HEALER) continue;
            for (Org.Slot sl : org.slots) {
                if (sl.workerId >= 0) sim.agents.get(sl.workerId).immuneUntilTick = sim.tick + 1000L * sim.ticksPerDay;
            }
        }
        sim.runDays(1); // everyone else falls ill at the end of the first day
        int sick = sim.sickCount();
        assertTrue(sick > 300, "everyone is ill: " + sick);
        sim.runDays(2);
        assertTrue(sim.healedCases > 250, "doctors must treat the sick: " + sim.healedCases);
        assertTrue(sim.sickCount() < sick / 3, "most patients recover quickly after treatment: " + sim.sickCount());
        assertTrue(sim.treatmentFees > 500, "patients pay the treatment fee: " + sim.treatmentFees);
        sim.checkInvariants();

        String[] noHosp = java.util.Arrays.copyOf(base, base.length + 1);
        noHosp[base.length] = "kinds.hospital.initialCount=0";
        Simulation off = new Simulation(params(noHosp), 1);
        off.runDays(3);
        assertEquals(0, off.healedCases, "without a hospital nobody is treated");
        assertTrue(off.sickCount() > 300, "without treatment the illness runs its full course: " + off.sickCount());
    }

    @Test
    void naturalDailyRhythmsStaggerSleepAndWorkLeaving() {
        Simulation sim = new Simulation(new Params(), 1);
        double minC = 1e9, maxC = -1e9;
        int minLead = Integer.MAX_VALUE, maxLead = Integer.MIN_VALUE;
        for (Agent a : sim.agents) {
            if (!a.alive || a.age < sim.p.population.workAge) continue;
            minC = Math.min(minC, a.rhythm());
            maxC = Math.max(maxC, a.rhythm());
            int lead = sim.workLeadTicks(a);
            assertTrue(lead >= 0 && lead <= sim.p.sim.preWorkTicks * sim.p.utility.leaveEarlyMaxFactor + 1);
            minLead = Math.min(minLead, lead);
            maxLead = Math.max(maxLead, lead);
        }
        assertTrue(maxC - minC > 0.8, "people must have different daily rhythms: " + minC + ".." + maxC);
        assertTrue(maxLead - minLead >= 4, "people must leave for work at different times: " + minLead + ".." + maxLead);

        // the rhythm is derived from character (no separate number): wilful + anxious -> lark, sociable + easy-going -> owl
        Agent lark = sim.agents.get(0), owl = sim.agents.get(1);
        lark.will = 0.95; lark.anxiety = 0.95; lark.sociability = 0.05; lark.intellect = 0.2;
        owl.will = 0.05; owl.sociability = 0.95; owl.intellect = 0.9; owl.anxiety = 0.05;
        assertTrue(lark.rhythm() < -0.6, "wilful and anxious character is an early bird: " + lark.rhythm());
        assertTrue(owl.rhythm() > 0.6, "sociable and easy-going character is a night owl: " + owl.rhythm());
        int shift = sim.p.utility.chronotypeShiftTicks;
        int evening = Math.floorMod(sim.p.utility.nightStartHour * 6 - shift + 2, sim.ticksPerDay);
        int morning = Math.floorMod(sim.p.utility.nightEndHour * 6 + shift - 2, sim.ticksPerDay);
        assertTrue(sim.isNightFor(lark, evening), "early bird is already asleep in the evening");
        assertFalse(sim.isNightFor(owl, evening), "night owl is still awake in the evening");
        assertFalse(sim.isNightFor(lark, morning), "early bird is already up in the morning");
        assertTrue(sim.isNightFor(owl, morning), "night owl is still asleep in the morning");
        sim.runDays(3);
        sim.checkInvariants();
    }

    // ------------------------------------------------------------------
    // Town plan, streets and construction
    // ------------------------------------------------------------------

    private static boolean touchesStreet(Simulation sim, int x, int y) {
        int m = sim.mapSize;
        return sim.street[(y + 1) * m + x] || sim.street[(y - 1) * m + x]
                || sim.street[y * m + x + 1] || sim.street[y * m + x - 1];
    }

    @Test
    void townPlanLaysStreetsSquareAndStreetFrontHouses() {
        Simulation sim = new Simulation(new Params(), 1);
        int streets = 0, plaza = 0;
        for (int i = 0; i < sim.street.length; i++) {
            if (sim.street[i]) streets++;
            if (sim.plaza[i]) plaza++;
        }
        assertTrue(streets > 150, "the plan must lay a street network: " + streets);
        int sr = sim.p.world.squareRadius;
        assertTrue(plaza >= (2 * sr + 1) * (2 * sr + 1) - 5, "central square paving: " + plaza);
        int houses = 0;
        for (Building b : sim.buildings) {
            assertFalse(sim.water[b.y * sim.mapSize + b.x], "building must not stand in the river");
            if (b.type == Building.Type.HOUSE) {
                houses++;
                assertTrue(touchesStreet(sim, b.x, b.y), "house at " + b.x + "," + b.y + " must front a street");
            }
        }
        assertEquals(sim.p.population.initialHouseholds, houses);
        // civic buildings stand on the central square
        int cx = sim.mapSize / 2, cy = sim.mapSize / 2;
        for (int oi : new int[]{sim.shopIds[0], sim.townHallIds[0], sim.schoolIds[0]}) {
            Building b = sim.buildings.get(sim.orgs.get(oi).buildingId);
            assertTrue(Math.abs(b.x - cx) <= sr && Math.abs(b.y - cy) <= sr,
                    "civic building must be on the square: " + b.x + "," + b.y);
        }
        // founders' construction sites exist with a staffed builders' brigade
        int sites = 0;
        for (Building b : sim.buildings) {
            if (b.type != Building.Type.CONSTRUCTION) continue;
            sites++;
            Org org = sim.orgs.get(b.orgId);
            assertEquals(Org.Type.BUILDER, org.type);
            assertTrue(org.filledSlots() > 0, "brigade must be hired at the start");
            assertTrue(touchesStreet(sim, b.x, b.y), "construction site must front a street");
        }
        assertEquals(sim.p.construction.initialSites, sites);
    }

    @Test
    void constructionSitesGrowIntoHousesWithBuilders() {
        Simulation sim = new Simulation(params("kinds.house.workHours=8"), 1);
        sim.runDays(12);
        RunSummary s = sim.summary();
        assertEquals(2, s.housesBuilt, "both founders' sites must be finished: " + s.housesBuilt);
        assertEquals(0, s.constructionSitesEnd);
        assertEquals(sim.p.population.initialHouseholds + 2, s.housesEnd);
        sim.checkInvariants();
        for (Building b : sim.buildings) {
            if (b.orgId < 0 || b.type == Building.Type.CONSTRUCTION) continue;
            Org org = sim.orgs.get(b.orgId);
            if (org.type == Org.Type.BUILDER) assertEquals(0, org.filledSlots(), "brigade is disbanded after completion");
        }
        // disabled construction: no sites, no new houses
        Simulation off = new Simulation(params("construction.enabled=false"), 1);
        off.runDays(12);
        assertEquals(0, off.summary().housesBuilt);
        assertEquals(off.p.population.initialHouseholds, off.summary().housesEnd);
        assertEquals(0, off.summary().constructionSitesEnd);
    }

    @Test
    void grownChildGetsANewHouseAndStartsOwnHousehold() {
        Params p = params("construction.initialSites=0", "construction.wagePerHour=6.0",
                "kinds.house.workHours=4", "kinds.house.cost=80", "construction.leaveReserve=10",
                "kinds.house.maxSites=1", "population.birthsEnabled=false");
        Simulation sim = new Simulation(p, 1);
        // find a family with savings and a child living with a parent; the child becomes a grown-up
        Household family = null;
        Agent child = null;
        for (Household h : sim.households) {
            if (h.homeBuilding < 0 || h.money < 95 || h.members.size() < 2) continue;
            for (int id : h.members) {
                Agent a = sim.agents.get(id);
                if (!a.alive || a.parentId < 0 || a.parentId >= sim.agents.size()) continue;
                Agent parent = sim.agents.get(a.parentId);
                if (parent.alive && parent.householdId == h.id) { child = a; break; }
            }
            if (child != null) { family = h; break; }
        }
        assertNotNull(family, "the town needs a family with a parent and a child");
        child.age = 20.0; // the child has grown up
        int familyId = family.id;
        int oldHouseholds = sim.households.size();
        int oldMembers = family.members.size();
        sim.runDays(1);
        Building site = null;
        for (Building b : sim.buildings) {
            if (b.type == Building.Type.CONSTRUCTION && b.plannedAgent == child.id) site = b;
        }
        assertNotNull(site, "the family commissions a house for its grown-up child");
        assertTrue(site.progress < 1.0, "the site is not built in the same evening it is commissioned");
        sim.runDays(10);
        assertEquals(1, sim.summary().housesBuilt);
        assertEquals(Building.Type.HOUSE, site.type);
        assertEquals(oldHouseholds + 1, sim.households.size(), "a new household appears");
        assertEquals(oldMembers - 1, family.members.size(), "the child leaves the parents' household");
        int newHhId = child.householdId;
        assertNotEquals(familyId, newHhId);
        Household fresh = sim.households.get(newHhId);
        assertEquals(site.id, fresh.homeBuilding, "the grown-up child lives in his own new house");
        assertEquals(1, fresh.members.size());
        assertTrue(fresh.money > 0, "the child takes a share of the family savings");
        sim.checkInvariants();
    }

    // ------------------------------------------------------------------
    // Municipal development: civic buildings, street lamps, trees, strolls
    // ------------------------------------------------------------------

    private static int countType(Simulation sim, Building.Type type) {
        int n = 0;
        for (Building b : sim.buildings) if (b.type == type) n++;
        return n;
    }

    @Test
    void municipalProgrammeBuildsCivicBuildingsAndAmenities() {
        Params p = params("fiscal.treasuryInitial=5000", "fiscal.treasuryReserve=200",
                "kinds.shop.workHours=8", "kinds.school.workHours=10", "kinds.hospital.workHours=12",
                "kinds.lamp.workHours=1", "kinds.tree.workHours=1", "town.maxSites=3",
                "town.treeMatureDays=10", "enterprise.enabled=false");
        Simulation sim = new Simulation(p, 1);
        assertEquals(2, sim.shopIds.length);
        assertEquals(1, sim.schoolIds.length);
        assertEquals(1, sim.hospitalIds.length);
        assertEquals(0, countType(sim, Building.Type.LAMP) + countType(sim, Building.Type.TREE));
        sim.runDays(45);
        RunSummary s = sim.summary();
        assertEquals(3, s.shopsEnd, "a third municipal shop is opened for the growing town");
        assertEquals(2, s.schoolsEnd, "a second school for the pupils");
        assertEquals(2, s.hospitalsEnd, "a second hospital for the residents");
        assertEquals(3, sim.shopIds.length);
        assertEquals(2, sim.schoolIds.length);
        assertEquals(2, sim.hospitalIds.length);
        // every registered id points to an organisation of the right kind in that building
        for (int id : sim.shopIds) assertEquals(Org.Type.SHOP, sim.orgs.get(id).type);
        for (int id : sim.schoolIds) assertEquals(Org.Type.SCHOOL, sim.orgs.get(id).type);
        for (int id : sim.hospitalIds) assertEquals(Org.Type.HEALER, sim.orgs.get(id).type);
        assertEquals(sim.shopIds.length, countType(sim, Building.Type.SHOP));
        // amenities grow with the housing stock and cover a good share of homes
        assertTrue(s.lampsEnd >= 6, "street lamps are put up: " + s.lampsEnd);
        assertTrue(s.treesEnd >= 12, "trees are planted: " + s.treesEnd);
        assertTrue(s.litShareEnd > 0.3, "lamps cover a share of homes: " + s.litShareEnd);
        assertTrue(s.greenShareEnd > 0.3, "trees cover a share of homes: " + s.greenShareEnd);
        double maxGrowth = 0;
        for (Building b : sim.buildings) if (b.type == Building.Type.TREE) maxGrowth = Math.max(maxGrowth, b.growth);
        assertTrue(maxGrowth > 0.5, "saplings grow into mature trees: " + maxGrowth);
        assertTrue(s.civicBuilt >= 3, "civic construction counter: " + s.civicBuilt);
        // the new civic buildings carry working seats (not just walls)
        int seats = 0, filled = 0;
        for (int id : sim.shopIds) { seats += sim.orgs.get(id).slots.size(); filled += sim.orgs.get(id).filledSlots(); }
        for (int id : sim.schoolIds) { seats += sim.orgs.get(id).slots.size(); filled += sim.orgs.get(id).filledSlots(); }
        for (int id : sim.hospitalIds) { seats += sim.orgs.get(id).slots.size(); filled += sim.orgs.get(id).filledSlots(); }
        assertTrue(seats >= sim.shopIds.length * 4 + 2 + 2, "new seats exist: " + seats);
        assertTrue(filled >= 12, "new seats are being filled: " + filled + " of " + seats);
        sim.checkInvariants();
    }

    @Test
    void civicWorksWaitForTreasuryAndCanBeDisabled() {
        Params poor = params("fiscal.treasuryInitial=0", "fiscal.childAllowancePerDay=0", "fiscal.taxRate=0",
                "fiscal.treasuryReserve=1000000", "enterprise.enabled=false");
        Simulation noMoney = new Simulation(poor, 1);
        noMoney.runDays(60);
        assertEquals(0, noMoney.civicBuilt, "no civic works while the treasury cannot keep its reserve");
        assertEquals(0, noMoney.lampsBuilt + noMoney.treesPlanted, "no amenities while the treasury cannot keep its reserve");
        Simulation off = new Simulation(params("town.civicEnabled=false", "town.improvementEnabled=false",
                "enterprise.enabled=false"), 1);
        off.runDays(60);
        assertEquals(0, off.civicBuilt);
        assertEquals(0, off.lampsBuilt + off.treesPlanted);
        assertEquals(2, countType(off, Building.Type.SHOP), "the town stays at its two founding shops");
    }

    @Test
    void lampsAndTreesCalmResidentsAndRaiseTrust() {
        Params p = params("town.civicEnabled=false", "town.improvementEnabled=false",
                "utility.strollDesire=-1000");
        Simulation sim = new Simulation(p, 3);
        Household home = null, farHome = null;
        for (Household h : sim.households) {
            if (h.homeBuilding < 0) continue;
            if (home == null) home = h;
        }
        assertNotNull(home);
        Building hb = sim.buildings.get(home.homeBuilding);
        // sapling next door is not greenery yet
        Building sapling = new Building(sim.buildings.size(), Building.Type.TREE, hb.x + 1, hb.y + 1);
        sapling.growth = 0.1;
        sim.buildings.add(sapling);
        assertEquals(0.0, sim.homeShare(false), 1e-9, "a sapling is not a shady tree yet");
        // find a family whose house is far from this one
        for (Household h : sim.households) {
            if (h.homeBuilding < 0 || h.id == home.id) continue;
            Building b = sim.buildings.get(h.homeBuilding);
            if (Math.hypot(b.x - hb.x, b.y - hb.y) > 12) { farHome = h; break; }
        }
        assertNotNull(farHome);
        // nothing happens without amenities
        for (int id : home.members) { Agent a = sim.agents.get(id); a.grievance = 50; a.trust = 50; }
        sim.applyTownComfort();
        for (int id : home.members) assertEquals(50.0, sim.agents.get(id).trust, 1e-9);
        // a street lamp and a grown tree next door
        sim.buildings.add(new Building(sim.buildings.size(), Building.Type.LAMP, hb.x + 2, hb.y));
        Building tree = new Building(sim.buildings.size(), Building.Type.TREE, hb.x, hb.y + 2);
        tree.growth = 1.0;
        sim.buildings.add(tree);
        assertTrue(sim.homeShare(true) > 0, "lamps cover homes");
        assertTrue(sim.homeShare(false) > 0, "grown trees cover homes");
        for (int id : farHome.members) { Agent a = sim.agents.get(id); a.grievance = 40; a.trust = 40; a.sick = true; }
        sim.applyTownComfort();
        // a lit and green home is fully comfortable: the relief and trust gain are the full comfort rates
        double dG = p.town.comfortGrievanceReliefPerDay;
        double dT = p.town.comfortTrustPerDay;
        assertEquals(dG, p.town.lampGrievanceReliefPerDay() + p.town.treeGrievanceReliefPerDay(), 1e-12);
        assertEquals(dT, p.town.lampTrustPerDay() + p.town.treeTrustPerDay(), 1e-12);
        for (int id : home.members) {
            Agent a = sim.agents.get(id);
            assertEquals(50 - dG, a.grievance, 1e-9, "a lit and green home eases grievance");
            assertEquals(50 + dT, a.trust, 1e-9, "a lit and green home raises trust");
        }
        for (int id : farHome.members) {
            Agent a = sim.agents.get(id);
            assertEquals(40.0, a.grievance, 1e-9, "a family far from any amenity is not affected");
            assertEquals(40.0, a.trust, 1e-9);
        }
    }

    @Test
    void residentsStrollToTheSquareAndTrees() {
        Simulation sim = new Simulation(new Params(), 1);
        while (sim.tickOfDay() < 12 * 6 && sim.tick < sim.ticksPerDay) sim.step();
        assertTrue(sim.strolls > 0, "people go for strolls during the day: " + sim.strolls);
        int roaming = 0, outside = 0;
        for (Agent a : sim.agents) {
            if (!a.alive || a.task.type != TaskType.STROLL) continue;
            roaming++;
            Household hh = sim.households.get(a.householdId);
            if (hh.homeBuilding < 0) { outside++; continue; }
            Building home = sim.buildings.get(hh.homeBuilding);
            if (a.task.phase == Task.MOVING || Math.hypot(a.x - home.centerX(), a.y - home.centerY()) > 1.2) outside++;
        }
        assertTrue(roaming > 0, "some residents are out strolling at midday: " + roaming);
        assertTrue(outside > 0, "strollers walk away from home");
        Simulation calm = new Simulation(params("utility.strollDesire=-1000"), 1);
        while (calm.tickOfDay() < 12 * 6 && calm.tick < calm.ticksPerDay) calm.step();
        assertEquals(0, calm.strolls, "with strolls switched off nobody roams");
        sim.runDays(3);
        sim.checkInvariants();
    }

    @Test
    void dailyHistoryIsRecordedForResidentsFamiliesAndOrganisations() {
        Simulation sim = new Simulation(new Params(), 1);
        sim.runDays(19);
        while (sim.tick % sim.ticksPerDay != 0) sim.step(); // step to the day boundary: the 20th daily record is written here
        Agent a = sim.agents.get(0);
        assertEquals(20, a.histSatiety.size());
        assertEquals(20, a.histMood.size());
        assertEquals(a.satiety, a.histSatiety.get(19), 1e-3, "the last history point is today's value");
        Household hh = sim.households.get(0);
        assertEquals(20, hh.histMembers.size());
        assertTrue(hh.histMembers.get(19) >= 0);
        Org shop = sim.orgs.get(sim.shopIds[0]);
        assertEquals(20, shop.histStock.size());
        assertEquals(20, shop.histQueue.size(), "shops record their daily average queue");
        assertEquals(20, shop.histFilled.size());
    }

    // ------------------------------------------------------------------
    // Council orders (the player) and the town's own care
    // ------------------------------------------------------------------

    @Test
    void councilOrdersBuildWhatThePlayerChooses() {
        // the town does not order anything by itself; only the council's queue is built
        Params p = params("fiscal.treasuryInitial=5000", "town.autoBuild=false",
                "kinds.school.workHours=8", "kinds.tree.workHours=1");
        Simulation sim = new Simulation(p, 1);
        assertFalse(sim.autoBuild, "autoBuild is taken from town.autoBuild");
        assertTrue(sim.orderBuild(Building.Type.SCHOOL));
        assertTrue(sim.orderBuild(Building.Type.TREE));
        assertTrue(sim.orderBuild(Building.Type.TREE));
        assertFalse(sim.orderBuild(Building.Type.HOUSE), "only public works can be ordered");
        assertEquals(3, sim.orders.size());
        assertEquals(p.kinds.school.cost, sim.publicWorkCost(Building.Type.SCHOOL), 1e-9);
        assertTrue(sim.cancelOrder(Building.Type.TREE), "the latest order of that kind can be cancelled");
        assertEquals(2, sim.orders.size());
        sim.runDays(1);
        assertEquals(p.kinds.school.cost + p.kinds.tree.cost, sim.worksSpent, 1e-9,
                "both remaining orders are paid from the treasury in queue order");
        assertEquals(2 + p.construction.initialSites, countType(sim, Building.Type.CONSTRUCTION),
                "their sites are started the same evening, next to the founders' houses");
        assertTrue(sim.orders.isEmpty());
        sim.runDays(30);
        assertEquals(2, sim.schoolIds.length, "the ordered school is built and open");
        assertEquals(1, countType(sim, Building.Type.TREE), "the cancelled tree was not planted, the kept one was");
        assertEquals(0, countType(sim, Building.Type.LAMP), "no lamps: the town does not build by itself");
        assertEquals(2, countType(sim, Building.Type.SHOP));
        assertEquals(1, countType(sim, Building.Type.HOSPITAL));
        sim.checkInvariants();
    }

    @Test
    void ordersWaitForTheTreasuryReserve() {
        Params poor = params("fiscal.treasuryInitial=0", "fiscal.childAllowancePerDay=0", "fiscal.taxRate=0",
                "fiscal.treasuryReserve=1000000", "town.autoBuild=false");
        Simulation sim = new Simulation(poor, 1);
        assertTrue(sim.orderBuild(Building.Type.SCHOOL));
        sim.runDays(10);
        assertEquals(0, sim.worksSpent, 1e-9, "an order waits while the treasury cannot keep its reserve");
        assertEquals(1, sim.orders.size(), "and stays in the queue");
        assertEquals(0, countType(sim, Building.Type.CONSTRUCTION));
        // with a healthy treasury and a free brigade the same order is carried out
        Params rich = params("fiscal.treasuryInitial=5000", "town.autoBuild=false", "kinds.school.workHours=8");
        Simulation richSim = new Simulation(rich, 1);
        richSim.orderBuild(Building.Type.SCHOOL);
        richSim.runDays(20);
        assertEquals(2, richSim.schoolIds.length, "the council's school is built");
        assertTrue(richSim.orders.isEmpty());
        assertEquals(rich.kinds.school.cost, richSim.worksSpent, 1e-9);
    }

    @Test
    void councilOrdersCarryOnNextToTheTownsOwnCare() {
        Simulation sim = new Simulation(new Params(), 1);
        sim.runDays(60);
        // the town built its civic buildings and amenities by its own rules
        assertEquals(3, sim.shopIds.length);
        assertEquals(2, sim.schoolIds.length);
        assertEquals(2, sim.hospitalIds.length);
        int treesBefore = countType(sim, Building.Type.TREE);
        assertTrue(treesBefore >= 18, "the town planted trees by its own rules: " + treesBefore);
        double spentBefore = sim.worksSpent;
        // a council order beyond the town's own norms adds one more object and is paid on top of the town's works
        assertTrue(sim.orderBuild(Building.Type.TREE));
        sim.runDays(10);
        assertEquals(treesBefore + 1, countType(sim, Building.Type.TREE), "the ordered tree adds one more planting");
        assertEquals(spentBefore + sim.publicWorkCost(Building.Type.TREE), sim.worksSpent, 1e-6, "the order is paid from the treasury");
        assertTrue(sim.orders.isEmpty());
        sim.checkInvariants();
    }

    // ------------------------------------------------------------------
    // Council: basic elements of its own decision (clerks, deficits, petitions, pressure, convictions)
    // ------------------------------------------------------------------

    /** The head clerk as the simulation sees him (the most influential living clerk on a town-hall seat). */
    private static Agent councilHeadIn(Simulation sim) {
        Agent best = null;
        for (Agent a : sim.agents) {
            if (!a.alive || a.jobOrg < 0 || a.jobSlot < 0) continue;
            Org org = sim.orgs.get(a.jobOrg);
            if (org.type != Org.Type.ADMIN) continue;
            if (best == null || a.influence > best.influence) best = a;
        }
        return best;
    }

    private static boolean hasSchoolChild(Simulation sim, Agent a) {
        Params pp = new Params(); // default age limits: school starts at 6, work at 16
        Household hh = sim.households.get(a.householdId);
        for (int id : hh.members) {
            Agent m = sim.agents.get(id);
            if (m.alive && m.age >= pp.population.schoolAgeMin && m.age < pp.population.workAge) return true;
        }
        return false;
    }

    /** Public works (civic buildings, lamps, trees) of a given kind that are under construction right now. */
    private static int plannedPublicSites(Simulation sim, Building.Type planned) {
        int n = 0;
        for (Building b : sim.buildings) {
            if (b.type == Building.Type.CONSTRUCTION && b.plannedType == planned) n++;
        }
        return n;
    }

    private static int publicSites(Simulation sim) {
        int n = 0;
        for (Building b : sim.buildings) {
            if (b.type == Building.Type.CONSTRUCTION && Simulation.isPublicWork(b.plannedType)) n++;
        }
        return n;
    }

    /** Civic-only scenario: the shop (1.27), school (1.27) and hospital (1.52) load are above norm from day one. */
    private static final String[] CIVIC_START = {
            "town.improvementEnabled=false", "town.maxSites=1", "town.gavelNoise=0.0", "town.beliefLean=0.0",
            "fiscal.treasuryInitial=5000", "fiscal.treasuryReserve=200",
            "kinds.shop.workHours=8", "kinds.school.workHours=8", "kinds.hospital.workHours=8"
    };

    @Test
    void councilDeficitElementPicksTheMostOverloadedService() {
        // no petitions, no convictions: the biggest deficit — the hospital (380/250) — is ordered first
        Simulation sim = new Simulation(params(CIVIC_START), 1);
        for (Agent a : sim.agents) { a.grievance = 0; a.blame = Blame.SELF; }
        Agent head = councilHeadIn(sim);
        assertNotNull(head, "the town hall has a head clerk");
        sim.runDays(1);
        assertEquals(Building.Type.HOSPITAL, sim.lastCouncilKind, "the largest deficit wins when nothing else interferes");
        assertEquals("нехватка", sim.lastCouncilWhy);
        assertEquals(1, sim.councilDecisions);
        assertEquals(head.id, sim.councilHeadId, "the most influential clerk signs the decision");
        assertEquals(0.0, sim.councilPetitionsTotal(), 1e-9, "nobody petitioned");
        assertEquals(1, plannedPublicSites(sim, Building.Type.HOSPITAL), "the hospital site is started");
        assertEquals(1, publicSites(sim), "no other public work was started");
        sim.checkInvariants();
    }

    @Test
    void councilPetitionsAmplifyAShortService() {
        // 1) quiet town (see councilDeficitElementPicksTheMostOverloadedService): hospital first
        Simulation quiet = new Simulation(params(CIVIC_START), 1);
        for (Agent a : quiet.agents) { a.grievance = 0; a.blame = Blame.SELF; }
        quiet.runDays(1);
        assertEquals(Building.Type.HOSPITAL, quiet.lastCouncilKind);

        // 2) same town, but families with school-age children are aggrieved and blame the government:
        //    they petition for the school, which jumps ahead of the bigger hospital deficit
        String[] overrides = java.util.Arrays.copyOf(CIVIC_START, CIVIC_START.length + 2);
        overrides[CIVIC_START.length] = "town.petitionWeight=20.0";
        overrides[CIVIC_START.length + 1] = "town.petitionGrievance=25.0";
        Simulation loud = new Simulation(params(overrides), 1);
        int petitioners = 0;
        for (Agent a : loud.agents) {
            boolean family = hasSchoolChild(loud, a);
            a.blame = Blame.GOVERNMENT;
            a.grievance = family ? 80 : 0;
            if (family) petitioners++;
        }
        assertTrue(petitioners >= 40, "many residents live in families with school children: " + petitioners);
        loud.runDays(1);
        assertEquals(Building.Type.SCHOOL, loud.lastCouncilKind, "petitions push the school ahead of the hospital");
        assertEquals("нехватка и прошения", loud.lastCouncilWhy);
        assertEquals(0.0, loud.councilPetition(Building.Type.SCHOOL), 1e-9, "the order answers the school petitions");
        assertEquals(1, plannedPublicSites(loud, Building.Type.SCHOOL), "the school site is started");
        assertEquals(1, publicSites(loud), "no other public work was started");
        assertTrue(loud.councilDecisions >= 1);
        loud.checkInvariants();
    }

    @Test
    void councilHeadConvictionsSkewTheChoice() {
        // same deficits every time; only the convictions of the head clerk differ
        String[] base = java.util.Arrays.copyOf(CIVIC_START, CIVIC_START.length + 2);
        base[CIVIC_START.length] = "town.beliefLean=1.0";
        base[CIVIC_START.length + 1] = "town.petitionWeight=0.0";

        // an egalitarian, freedom-loving head: equality pulls to the shop, order pulls away from the hospital
        Simulation liberal = new Simulation(params(base), 1);
        Agent h1 = councilHeadIn(liberal);
        assertNotNull(h1);
        h1.eqAxis = 1.0; h1.orderAxis = -1.0; h1.tradAxis = 0.0;
        for (Agent a : liberal.agents) a.grievance = 0;
        liberal.runDays(1);
        assertEquals(Building.Type.SHOP, liberal.lastCouncilKind, "an egalitarian head clerk builds the shop first");
        liberal.checkInvariants();

        // an order-loving head: order pulls to the hospital (and the school)
        Simulation strict = new Simulation(params(base), 1);
        Agent h2 = councilHeadIn(strict);
        assertNotNull(h2);
        h2.eqAxis = -1.0; h2.orderAxis = 1.0; h2.tradAxis = 0.0;
        for (Agent a : strict.agents) a.grievance = 0;
        strict.runDays(1);
        assertEquals(Building.Type.HOSPITAL, strict.lastCouncilKind, "an order-loving head clerk builds the hospital first");
        strict.checkInvariants();
    }

    @Test
    void councilNeedsClerksAndLegacyRuleStaysAvailable() {
        // legacy mode: no people involved, the most over-loaded service wins, the council counters stay at zero
        String[] legacy = java.util.Arrays.copyOf(CIVIC_START, CIVIC_START.length + 1);
        legacy[CIVIC_START.length] = "town.councilEnabled=false";
        Simulation old = new Simulation(params(legacy), 1);
        for (Agent a : old.agents) a.grievance = 0;
        old.runDays(1);
        assertEquals(0, old.councilDecisions, "the legacy rule does not use the council machinery");
        assertNull(old.lastCouncilKind);
        assertEquals(0.0, old.councilPetitionsTotal(), 1e-9);
        // the legacy formula builds the single most over-loaded service: the hospital (380 / 250)
        assertEquals(1, plannedPublicSites(old, Building.Type.HOSPITAL), "the legacy formula starts the most over-loaded service");
        old.checkInvariants();

        // council mode with an empty hall: nobody can sign an order, the day is counted as a day without a council
        // (jobs are made unattractive so the dismissed clerks do not simply take their seats back during the day)
        Params p = params(CIVIC_START);
        p.utility.findJobBonus = -1_000_000.0;
        Simulation empty = new Simulation(p, 1);
        for (Agent a : empty.agents) a.grievance = 0;
        for (Org org : empty.orgs) {
            if (org.type != Org.Type.ADMIN) continue;
            for (Org.Slot sl : org.slots) {
                if (sl.workerId >= 0) {
                    Agent w = empty.agents.get(sl.workerId);
                    w.jobOrg = -1;
                    w.jobSlot = -1;
                }
                sl.workerId = -1;
            }
        }
        assertEquals(0, empty.councilClerks(), "the hall is empty");
        empty.runDays(1);
        assertEquals(0, empty.councilDecisions, "no clerk, no orders");
        assertTrue(empty.councilNoClerkDays >= 1, "the day counts as a day without a council: " + empty.councilNoClerkDays);
        assertEquals(-1, empty.councilHeadId);
        assertEquals(0, publicSites(empty), "nothing was started without a clerk");
        empty.checkInvariants();
    }

    // ------------------------------------------------------------------
    // Generations: children grow up, pair up and have children of their own
    // ------------------------------------------------------------------

    /** Generation depth of every agent: 0 = founders (no parent in the simulation), children = parent + 1. */
    private static int[] generationsOf(Simulation sim) {
        int[] gen = new int[sim.agents.size()];
        java.util.Arrays.fill(gen, -1);
        for (int i = 0; i < gen.length; i++) genOf(sim, i, gen);
        return gen;
    }

    private static int genOf(Simulation sim, int id, int[] gen) {
        if (gen[id] >= 0) return gen[id];
        Agent a = sim.agents.get(id);
        int g = (a.parentId >= 0 && a.parentId < gen.length && a.parentId != id) ? genOf(sim, a.parentId, gen) + 1 : 0;
        gen[id] = g;
        return g;
    }

    @Test
    void generationsTurnOverThroughCouples() {
        String[] fast = {
                "population.pairChancePerDay=0.35", "population.birthChancePerDay=0.012",
                "population.childTraitNoise=0.05", "fiscal.childAllowancePerDay=20.0",
                "fiscal.taxRate=0.2"
        };
        int fourYears = 4 * new Params().sim.daysPerYear;
        Simulation sim = new Simulation(params(fast), 1);
        sim.runDays(fourYears);
        assertTrue(sim.couplesFormed >= 10, "grown-up children pair up and start families: " + sim.couplesFormed);
        int[] gen = generationsOf(sim);
        int maxG = 0, aliveGen2 = 0;
        boolean grandchildWithLivingParent = false;
        for (Agent a : sim.agents) {
            maxG = Math.max(maxG, gen[a.id]);
            if (!a.alive) continue;
            if (gen[a.id] >= 2) {
                aliveGen2++;
                if (a.parentId >= 0 && sim.agents.get(a.parentId).alive) grandchildWithLivingParent = true;
            }
        }
        assertTrue(maxG >= 2, "grandchildren of the founders are born: max generation " + maxG);
        assertTrue(aliveGen2 >= 5, "several grandchildren are alive: " + aliveGen2);
        assertTrue(grandchildWithLivingParent, "a grandchild has a living parent who was born in this simulation");
        // traits are inherited (they do not change during life): children sit near their parents' traits
        int kids = 0;
        double dev = 0;
        for (Agent a : sim.agents) {
            if (a.parentId < 0 || a.parentId >= sim.agents.size()) continue;
            Agent par = sim.agents.get(a.parentId);
            kids++;
            dev += Math.abs(a.intellect - par.intellect) + Math.abs(a.will - par.will) + Math.abs(a.sociability - par.sociability);
        }
        assertTrue(kids >= 20, "many children have a parent in the simulation: " + kids);
        assertTrue(dev / (3.0 * kids) < 0.2, "traits are inherited from the parents: mean deviation " + (dev / (3.0 * kids)));
        // children who went to school know much more than the founders started with (founders: ~25),
        // and the working grown-ups have learned a craft
        double sumKnowledge = 0, sumCraft = 0;
        int pupils = 0, workers = 0;
        for (Agent a : sim.agents) {
            if (!a.alive || a.parentId < 0) continue;
            if (a.age >= 6 && a.age < 16) { sumKnowledge += a.knowledge; pupils++; }
            if (a.age >= 18) { sumCraft += a.craft; workers++; }
        }
        assertTrue(pupils >= 10, "children of school age are alive: " + pupils);
        assertTrue(sumKnowledge / pupils > 50.0, "schooled children know much more than the founders: " + (sumKnowledge / pupils));
        assertTrue(workers > 0 && sumCraft / workers > 30.0, "grown-up children have learned a craft: " + (sumCraft / Math.max(1, workers)));
        sim.checkInvariants();

        // without pairing nobody starts a family of their own: no grandchildren appear
        String[] off = java.util.Arrays.copyOf(fast, fast.length + 1);
        off[fast.length] = "population.pairingEnabled=false";
        Simulation single = new Simulation(params(off), 1);
        single.runDays(fourYears);
        assertEquals(0, single.couplesFormed);
        int maxSingle = 0;
        int[] g2 = generationsOf(single);
        for (Agent a : single.agents) maxSingle = Math.max(maxSingle, g2[a.id]);
        assertTrue(maxSingle <= 1, "without pairing the next generation does not have children: max generation " + maxSingle);
        single.checkInvariants();
    }

    // ------------------------------------------------------------------
    // Blame attribution: who is blamed depends on character and beliefs
    // ------------------------------------------------------------------

    @Test
    void blameIsSharedAndFollowsBeliefs() {
        Simulation sim = new Simulation(new Params(), 2);
        sim.runDays(720);
        int alive = 0, gov = 0, self = 0;
        for (Agent a : sim.agents) {
            if (!a.alive) continue;
            alive++;
            if (a.blame == Blame.GOVERNMENT) gov++;
            if (a.blame == Blame.SELF) self++;
        }
        double govShare = gov / (double) alive, selfShare = self / (double) alive;
        assertTrue(govShare > 0.25 && govShare < 0.85, "a calm town blames the government only in part: " + govShare);
        assertTrue(selfShare > 0.08, "many residents blame themselves: " + selfShare);

        // egalitarian, unsuggestible and distrustful minds point at the rich; traditionalists point at outsiders
        for (Agent a : sim.agents) {
            if (!a.alive) continue;
            a.eqAxis = 0.8; a.tradAxis = -0.6; a.orderAxis = 0; a.trust = 65; a.knowledge = 15; a.suggestibility = 0.25;
        }
        sim.runDays(2);
        int alive2 = 0, rich = 0;
        for (Agent a : sim.agents) {
            if (!a.alive) continue;
            alive2++;
            if (a.blame == Blame.RICH) rich++;
        }
        assertTrue(rich > alive2 * 0.6, "egalitarians blame the rich: " + rich + " of " + alive2);
        for (Agent a : sim.agents) {
            if (!a.alive) continue;
            a.eqAxis = -0.6; a.tradAxis = 0.8; a.orderAxis = 0; a.trust = 65; a.knowledge = 15; a.suggestibility = 0.25;
        }
        sim.runDays(2);
        int alive3 = 0, outsiders = 0, gov3 = 0;
        for (Agent a : sim.agents) {
            if (!a.alive) continue;
            alive3++;
            if (a.blame == Blame.OUTSIDERS) outsiders++;
            if (a.blame == Blame.GOVERNMENT) gov3++;
        }
        assertTrue(outsiders > alive3 * 0.6, "traditionalists blame outsiders: " + outsiders + " of " + alive3);
        assertTrue(gov3 < alive3 * 0.3, "the government is not blamed by everyone any more: " + gov3 + " of " + alive3);
        sim.checkInvariants();
    }

    // ------------------------------------------------------------------
    // Real life: societies, conflicts, uprisings, private firms, roads, territory, endings
    // ------------------------------------------------------------------

    @Test
    void societiesGrowFromCoreConvictions() {
        Simulation sim = new Simulation(new Params(), 1);
        sim.runDays(720);
        int trad = 0, eq = 0, mkt = 0;
        double eqOfEq = 0, eqOfMkt = 0;
        for (Agent a : sim.agents) {
            if (!a.alive || a.age < 18) continue;
            switch (a.faction) {
                case TRADITION -> trad++;
                case EQUALITY -> { eq++; eqOfEq += a.coreEq; }
                case MARKET -> { mkt++; eqOfMkt += a.coreEq; }
                default -> { }
            }
        }
        assertTrue(trad > 10 && eq > 10 && mkt > 10, "three societies exist: " + trad + "/" + eq + "/" + mkt);
        assertTrue(eqOfEq / eq > eqOfMkt / mkt + 0.25, "equality and market societies hold opposite convictions");
        assertTrue(sim.factionTension > 5 && sim.factionTension < 72, "tension simmers but the town is not at war: " + sim.factionTension);

        Simulation none = new Simulation(params("society.factionsEnabled=false"), 1);
        none.runDays(30);
        for (Agent a : none.agents) if (a.alive) assertEquals(Faction.NONE, a.faction);
        assertEquals(0.0, none.factionTension);
    }

    @Test
    void aggrievedAdultsBrawlAndGetWounded() {
        Params p = params("conflict.fightChancePerAgent=1.0", "conflict.maxFightsPerDay=1.0", "conflict.fightDeathChance=0.0",
                "population.birthsEnabled=false");
        Simulation sim = new Simulation(p, 1);
        // all adults stand in one crowd at the square and are beside themselves
        double sx = sim.mapSize / 2.0 + 0.5, sy = sim.mapSize / 2.0 + 0.5;
        int adults = 0;
        for (Agent a : sim.agents) {
            if (a.age < 18) continue;
            a.x = sx + (adults % 6) * 0.2;
            a.y = sy + (adults / 6) * 0.2;
            a.grievance = 60;
            a.trust = 30;
            adults++;
        }
        double healthBefore = 0;
        for (Agent a : sim.agents) healthBefore += a.health;
        sim.step();
        assertEquals(1, sim.fights, "an angry crowd comes to blows, at most once today");
        double healthAfter = 0;
        for (Agent a : sim.agents) healthAfter += a.health;
        assertTrue(healthAfter < healthBefore - 1.0, "the fighters are wounded: " + healthBefore + " -> " + healthAfter);
        assertTrue(sim.fightInjuries >= 1, "nobody died in this brawl, the loser is wounded");

        Simulation calm = new Simulation(params("conflict.enabled=false"), 1);
        calm.runDays(30);
        assertEquals(0, calm.fights);
    }

    @Test
    void uprisingWinsBreadMoneyWhenManyAreAngry() {
        Params p = params("unrest.relaxPerDay=1.0", "unrest.riotThreshold=50.0", "unrest.riotDecisionDays=2",
                "unrest.riotWinShare=0.30", "unrest.doleUnrestRelief=60.0", "enterprise.enabled=false",
                "population.birthsEnabled=false", "society.factionsEnabled=false");
        Simulation sim = new Simulation(p, 1);
        for (Agent a : sim.agents) {
            if (a.age < 18) continue;
            a.grievance = 70;
            a.trust = 25;
            a.blame = Blame.GOVERNMENT;
        }
        sim.runDays(1);
        assertTrue(sim.riots >= 1 && sim.rioting, "an angry town rises up: unrest=" + sim.unrest + ", riots=" + sim.riots);
        // on the next day the rioters drop work and go to the square
        int riotingTasks = 0;
        for (int i = 0; i < 24; i++) {
            sim.step();
            if (i == 23) for (Agent a : sim.agents) if (a.alive && a.task.type == TaskType.RIOT) riotingTasks++;
        }
        assertTrue(riotingTasks > 10, "aggrieved residents riot on the square: " + riotingTasks);
        double hhMoneyBefore = 0;
        for (Household hh : sim.households) hhMoneyBefore += hh.money;
        int aliveBefore = 0;
        for (Agent a : sim.agents) if (a.alive) aliveBefore++;
        for (int i = 0; i < 4 * sim.ticksPerDay && sim.concessions == 0; i++) sim.step();
        assertTrue(sim.concessions >= 1, "the council yields to a numerous uprising");
        assertTrue(sim.dolePaid > 0, "bread money is paid out: " + sim.dolePaid);
        assertEquals(p.unrest.riotDolePerResident * aliveBefore, sim.dolePaid, 1e-6, "the dole is paid from the treasury for every resident");
        assertTrue(hhMoneyBefore > 0, "families held money before the dole");
        assertFalse(sim.rioting, "the uprising ends with the concession");
        assertEquals(Ending.RIOT_REFORMS, sim.summary().ending);
        sim.checkInvariants();
    }

    @Test
    void uprisingIsCrackedDownWhenFewRiot() {
        Params p = params("unrest.relaxPerDay=1.0", "unrest.riotThreshold=12.0", "unrest.riotDecisionDays=1",
                "unrest.aggrievedWeight=140.0", "unrest.riotWinShare=0.30", "enterprise.enabled=false",
                "population.birthsEnabled=false", "society.factionsEnabled=false");
        Simulation sim = new Simulation(p, 1);
        int marked = 0, adults = 0;
        for (Agent a : sim.agents) {
            if (a.age < 18) continue;
            adults++;
            if (adults % 7 == 0) {
                a.grievance = 60;
                a.trust = 25;
                a.blame = Blame.GOVERNMENT;
                marked++;
            } else {
                a.grievance = 0;
                a.trust = 60;
                a.blame = Blame.SELF;
            }
        }
        assertTrue(marked > 0 && marked < adults * 0.25, "only a handful are angry: " + marked + " of " + adults);
        sim.runDays(1);
        assertTrue(sim.riots >= 1, "unrest boils over even with few rioters: unrest=" + sim.unrest);
        double grievanceBefore = 0;
        for (Agent a : sim.agents) if (a.alive && a.grievance > 20) grievanceBefore += a.grievance;
        for (int i = 0; i < 3 * sim.ticksPerDay && sim.suppressedRiots == 0; i++) sim.step();
        assertTrue(sim.suppressedRiots >= 1, "a small uprising is cracked down on");
        assertEquals(0, sim.concessions, "the council does not pay off a handful of rioters");
        double grievanceAfter = 0;
        for (Agent a : sim.agents) if (a.alive && a.grievance > 20) grievanceAfter += a.grievance;
        assertTrue(grievanceAfter > grievanceBefore, "the crackdown adds grievance: " + grievanceBefore + " -> " + grievanceAfter);
        assertFalse(sim.rioting);
        assertEquals(Ending.RIOT_SUPPRESSED, sim.summary().ending);
        sim.checkInvariants();
    }

    @Test
    void privateFirmIsFoundedTradesAndPaysOwnerAndTreasury() {
        Params p = params("enterprise.maxPrivateFirms=1", "enterprise.foundChancePerDay=1.0", "enterprise.founderReserve=0.0",
                "enterprise.founderMinCraft=0.0", "enterprise.founderMinWill=0.0", "enterprise.founderMaxEq=1.0",
                "enterprise.farmCost=20.0", "enterprise.farmWorkHours=2.0", "enterprise.franchiseFeePerDay=5.0",
                "fiscal.autoTax=false");
        Simulation sim = new Simulation(p, 1);
        sim.runDays(120);
        assertEquals(1, sim.privateFirmsFounded, "one private firm is founded");
        Org firm = null;
        for (Org o : sim.orgs) if (o.ownerHouseholdId >= 0) firm = o;
        assertNotNull(firm, "the firm is operating");
        if (firm.type == Org.Type.FARM) {
            assertEquals(p.enterprise.farmSlots, firm.slots.size(), "a private hutor is smaller than a municipal farm");
        }
        assertTrue(sim.privateProfit > 0, "the firm brings profit to its owner: " + sim.privateProfit);
        assertTrue(sim.enterpriseTax > 0, "the treasury collects fees and profit tax: " + sim.enterpriseTax);
        sim.checkInvariants();

        Simulation off = new Simulation(params("enterprise.enabled=false"), 1);
        off.runDays(60);
        assertEquals(0, off.privateFirmsFounded);
        for (Org o : off.orgs) assertEquals(Org.STATE_OWNER, o.ownerHouseholdId);
    }

    @Test
    void townPavesItsStreetsAndLaysOutNewDistricts() {
        Simulation sim = new Simulation(params("expansion.roadMinWear=0.2"), 1);
        sim.runDays(30);
        assertTrue(sim.roadsPaved > 0, "the busiest streets are paved");
        int paved = 0;
        for (boolean b : sim.paved) if (b) paved++;
        assertEquals((int) sim.roadsPaved, paved);
        assertTrue(sim.roadsSpent > 0, "paving costs the treasury money");
        sim.checkInvariants();

        Simulation growing = new Simulation(params("expansion.enabled=true", "world.townRadius=0.20"), 1);
        int streetsBefore = 0;
        for (boolean b : growing.street) if (b) streetsBefore++;
        int lotsBefore = growing.freeLots();
        assertTrue(growing.expandTown(), "a new district is laid out on free land");
        assertEquals(1, growing.districtsFounded);
        int streetsAfter = 0;
        for (boolean b : growing.street) if (b) streetsAfter++;
        assertTrue(streetsAfter > streetsBefore, "a new street appears: " + streetsBefore + " -> " + streetsAfter);
        assertTrue(growing.freeLots() > lotsBefore, "new building lots appear: " + lotsBefore + " -> " + growing.freeLots());

        Simulation capped = new Simulation(params("expansion.maxDistricts=0"), 1);
        assertFalse(capped.expandTown());
    }

    @Test
    void endingsFollowTheStoryOfTheTown() {
        // famine kills everybody: extinction
        Simulation doomed = new Simulation(params("kinds.farm.initialCount=0", "kinds.shop.initialStock=0",
                "kinds.shop.initialCount=0", "market.foodPriceStart=25", "needs.starveDamagePerTick=5.0",
                "population.birthsEnabled=false", "enterprise.enabled=false", "society.factionsEnabled=false"), 1);
        doomed.runDays(10);
        int alive = 0;
        for (Agent a : doomed.agents) if (a.alive) alive++;
        assertEquals(0, alive, "nobody survives a famine");
        assertEquals(Ending.EXTINCTION, doomed.summary().ending);
    }

    // ------------------------------------------------------------------
    // Playable levers and the warm side of life: tax, dole, austerity, weddings, friends, festivals, newcomers
    // ------------------------------------------------------------------

    @Test
    void playerSetsTaxAndPaysBreadDole() {
        Simulation sim = new Simulation(params("enterprise.enabled=false"), 1);
        sim.runDays(2);
        assertEquals(0.27, sim.taxRate(), 1e-9, "the starting tax is the parameter's rate");
        sim.setTaxRate(0.40);
        assertEquals(0.40, sim.taxRate(), 1e-9);
        sim.setTaxRate(2.0);
        assertEquals(0.50, sim.taxRate(), 1e-9, "the rate is capped at sensible limits");
        sim.setTaxRate(-1.0);
        assertEquals(0.0, sim.taxRate(), 1e-9);
        // a higher rate brings the treasury more wage tax than a lower one
        Simulation low = new Simulation(params("enterprise.enabled=false"), 1);
        low.runDays(1);
        low.setTaxRate(0.10);
        low.runDays(5);
        sim.setTaxRate(0.45);
        sim.runDays(5);
        double lowTax = low.taxesCollected, highTax = sim.taxesCollected;
        assertTrue(highTax > lowTax + 20.0, "higher tax brings more revenue: " + lowTax + " vs " + highTax);
        // auto tax: when switched on the rate creeps up toward the target, when off it stays put
        Params auto = params("fiscal.autoTax=true", "fiscal.taxAdjustPerDay=0.01", "fiscal.taxTreasuryTarget=1000000.0",
                "fiscal.taxMin=0.05", "fiscal.taxMax=0.45");
        Simulation creeping = new Simulation(auto, 1);
        creeping.runDays(3);
        assertTrue(creeping.taxRate() > 0.27 + 0.02, "auto tax raises the rate: " + creeping.taxRate());
        double before = creeping.taxRate();
        creeping.setAutoTax(false);
        creeping.runDays(3);
        assertEquals(before, creeping.taxRate(), 1e-9, "with auto tax off the rate stays where it was");

        // bread dole: the player pays every family a share from the treasury; grievance, distrust and unrest fall
        Simulation town = new Simulation(params("enterprise.enabled=false", "unrest.manualDoleCooldownDays=10"), 1);
        town.runDays(2);
        for (Agent a : town.agents) {
            if (!a.alive) continue;
            a.grievance = 60;
            a.trust = 30;
        }
        town.unrest = 70;
        double cost = town.breadDoleCost();
        double treasuryBefore = town.treasury, hhBefore = 0, hhAfter = 0;
        for (Household hh : town.households) hhBefore += hh.money;
        assertTrue(town.canDistributeBreadDole());
        assertTrue(town.distributeBreadDole(), "the town pays the dole");
        for (Household hh : town.households) hhAfter += hh.money;
        assertEquals(treasuryBefore - cost, town.treasury, 1e-6, "the dole is paid by the treasury");
        assertEquals(town.dolePaid, cost, 1e-6);
        assertEquals(1, town.manualDoles);
        assertTrue(hhAfter > hhBefore + cost * 0.5, "the families receive the bread money");
        assertTrue(town.unrest <= 70 - 20 + 1e-9, "unrest cools after the dole: " + town.unrest);
        for (Agent a : town.agents) {
            if (a.alive && a.grievance > 0) {
                assertTrue(a.grievance <= 60 - 10 + 1e-6, "grievance is eased: " + a.grievance);
                break;
            }
        }
        assertFalse(town.canDistributeBreadDole(), "the dole has a cooldown");
        assertFalse(town.distributeBreadDole(), "no second dole during the cooldown");
        town.runDays(11);
        assertTrue(town.canDistributeBreadDole(), "after the cooldown the dole is possible again");
        town.checkInvariants();
    }

    @Test
    void austerityCutsAllowancesWhenTheTreasuryIsDeepInDebt() {
        String[] common = {"enterprise.enabled=false", "fiscal.taxRate=0.0", "fiscal.autoTax=false", "fiscal.treasuryInitial=-500.0",
                "fiscal.childAllowancePerDay=20.0", "fiscal.treasuryReserve=-1000000.0"};
        String[] austerity = java.util.Arrays.copyOf(common, common.length + 2);
        austerity[common.length] = "fiscal.sekvestrDebtLimit=-100.0";
        austerity[common.length + 1] = "fiscal.sekvestrEndTreasury=-50.0";
        Simulation sim = new Simulation(params(austerity), 1);
        sim.runDays(10);
        assertTrue(sim.sekvestr, "deep debt brings austerity");
        assertTrue(sim.sekvestrDays >= 8, "austerity days are counted: " + sim.sekvestrDays);
        Simulation normal = new Simulation(params(common), 1);
        normal.runDays(10);
        assertFalse(normal.sekvestr);
        assertEquals(0, normal.sekvestrDays);
        assertTrue(normal.allowancePaid > 200.0, "allowances are paid normally: " + normal.allowancePaid);
        double ratio = sim.allowancePaid / normal.allowancePaid;
        assertEquals(0.75, ratio, 0.06, "austerity cuts child allowances by a quarter");
        assertTrue(sim.summary().sekvestrEnd);
        assertTrue(sim.summary().sekvestrDays >= 8);
    }

    @Test
    void weddingsMakeSpousesAndFriendsBringGifts() {
        Params p = params("population.pairChancePerDay=0.6", "population.birthChancePerDay=0.0", "population.birthsEnabled=true",
                "social.tieThreshold=0.5", "social.weddingGift=3.0", "social.weddingMaxGuests=12", "enterprise.enabled=false",
                "population.initialHouseholds=40", "world.mapSize=48");
        Simulation sim = new Simulation(p, 3);
        sim.runDays(90);
        assertTrue(sim.weddings >= 5, "grown-up single people marry: " + sim.weddings);
        int married = 0;
        for (Agent a : sim.agents) {
            if (!a.alive || a.spouseId < 0) continue;
            Agent sp = sim.agents.get(a.spouseId);
            assertTrue(sp.alive, "the spouse is alive");
            assertEquals(a.id, sp.spouseId, "marriage is mutual");
            assertEquals(a.householdId, sp.householdId, "spouses live together");
            married++;
        }
        assertTrue(married >= 4, "spouses are alive: " + married);
        assertTrue(sim.weddingGifts > 0, "friends bring wedding gifts: " + sim.weddingGifts);
        sim.checkInvariants();
    }

    @Test
    void friendsHelpEachOtherAndCrossTiesDampenTension() {
        Params p = params("enterprise.enabled=false", "social.friendGiftMaxPerDay=10", "social.friendGift=8.0",
                "social.friendGiftCooldownDays=1", "social.tieThreshold=0.5", "social.lonelyGrievancePerDay=0.5",
                "social.talkChancePerAgent=1.0", "social.talkEveryTicks=1", "population.birthsEnabled=false",
                "fiscal.childAllowancePerDay=0.0",
                "kinds.farm.wagePerHour=0.0", "kinds.shop.wagePerHour=0.0", "kinds.school.wagePerHour=0.0",
                "kinds.hall.wagePerHour=0.0", "kinds.hospital.wagePerHour=0.0", "kinds.builders.wagePerHour=0.0");
        Simulation sim = new Simulation(p, 1);
        sim.runDays(1); // everyone talks to everyone: friendships appear and the societies take shape
        assertTrue(sim.crossTieShare > 0.0, "friendships connect people from different societies: " + sim.crossTieShare);
        // a family of grown-ups without children (no allowances, no wages: they cannot earn) and a wealthy family
        Household poor = null, rich = null;
        for (Household hh : sim.households) {
            boolean alive = false, kids = false;
            for (int id : hh.members) {
                Agent a = sim.agents.get(id);
                if (!a.alive) continue;
                alive = true;
                if (a.age < 18) kids = true;
            }
            if (!alive || hh.homeBuilding < 0) continue;
            if (poor == null && !kids) { poor = hh; continue; }
            if (hh != poor && hh.money >= 80.0 && hh.food >= 1.0) { rich = hh; break; }
        }
        assertNotNull(poor);
        assertNotNull(rich);
        Agent poorAdult = null;
        for (int id : poor.members) {
            Agent a = sim.agents.get(id);
            if (a.alive && a.age >= 18) { poorAdult = a; break; }
        }
        assertNotNull(poorAdult);
        Agent friend = null;
        for (int id : rich.members) {
            Agent m = sim.agents.get(id);
            if (m.alive && m.age >= 18) { friend = m; break; }
        }
        assertNotNull(friend);
        // the two families are friends: a mutual tie between the poor adult and the rich family's adult
        poorAdult.opinions.put(friend.id, 60f);
        friend.opinions.put(poorAdult.id, 60f);
        // the poor family loses its last money and food to the rich one (the town's books stay balanced)
        rich.money += poor.money;
        rich.food += poor.food;
        poor.money = 0.0;
        poor.food = 0.0;
        poor.lastGiftDay = -1000;
        long giftsBefore = sim.friendGifts;
        double giftMoneyBefore = sim.friendGiftMoney;
        sim.runDays(1);
        assertTrue(sim.friendGifts > giftsBefore, "a friend's family helped a family in need: gifts=" + sim.friendGifts);
        assertTrue(sim.friendGiftMoney > giftMoneyBefore + 7.0, "the gift is counted: " + sim.friendGiftMoney);
        assertTrue(poor.money > 6.0, "the poor family received money: " + poor.money);
        sim.checkInvariants();
    }

    @Test
    void festivalsGiveReliefAndTrust() {
        // default festival days are day-of-year 90 and 270; the first festival is at the end of day 90
        Params p = params("enterprise.enabled=false", "social.festivalGrievanceRelief=5.0",
                "social.festivalTrustGain=1.5", "population.birthsEnabled=false");
        Simulation sim = new Simulation(p, 1);
        sim.runDays(89);
        assertEquals(0, sim.festivalsHeld);
        Agent a = null;
        for (Agent x : sim.agents) if (x.alive && x.age >= 18 && x.jobOrg >= 0) { a = x; break; }
        assertNotNull(a);
        a.grievance = 30.0;
        a.trust = 50.0;
        sim.runDays(1); // day 90: the spring festival
        assertEquals(1, sim.festivalsHeld, "the festival is held on its day");
        assertTrue(a.grievance < 30.0 - 5.0, "the festival eases grievance: " + a.grievance);
        assertTrue(a.trust > 50.4, "the festival adds trust: " + a.trust);
        sim.runDays(1);
        assertEquals(1, sim.festivalsHeld, "a festival day comes once a year");
        Simulation off = new Simulation(params("social.festivalsEnabled=false", "enterprise.enabled=false"), 1);
        off.runDays(91);
        assertEquals(0, off.festivalsHeld);
    }

    @Test
    void newcomersSettleInVacantHousesAndMustRegister() {
        // a short year (12 days) so that the yearly arrival of newcomers happens within a fortnight
        String[] base = {"kinds.house.workHours=0.2", "kinds.house.maxSites=1", "construction.initialSites=1",
                "population.migrationChancePerYear=1.0", "population.birthsEnabled=true", "population.birthChancePerDay=0.0",
                "sim.daysPerYear=12", "enterprise.enabled=false", "society.factionsEnabled=false", "conflict.enabled=false",
                "nature.enabled=false"};
        String[] on = java.util.Arrays.copyOf(base, base.length + 1);
        on[base.length] = "population.migrationEnabled=true";
        Simulation sim = new Simulation(params(on), 2);
        sim.runDays(12); // the year ends (day 12) and the newcomers settle in the vacant municipal house
        assertTrue(sim.newcomerFamilies >= 1, "a newcomer family settled in the vacant house: " + sim.newcomerFamilies);
        assertTrue(sim.newcomers >= 1);
        int unregisteredNewcomers = 0;
        for (Household hh : sim.households) {
            if (hh.members.isEmpty()) continue;
            boolean allNew = true;
            for (int id : hh.members) {
                Agent a = sim.agents.get(id);
                if (!a.alive) continue;
                if (a.citizen) allNew = false;
                // newcomers have no parents in the town
                if (a.parentId >= 0) allNew = false;
            }
            if (allNew) {
                for (int id : hh.members) {
                    Agent a = sim.agents.get(id);
                    if (a.alive && !a.citizen) unregisteredNewcomers++;
                }
            }
        }
        assertTrue(unregisteredNewcomers >= 1, "newcomers are not citizens yet: " + unregisteredNewcomers);
        assertTrue(sim.newcomerMoney > 0, "newcomers brought money: " + sim.newcomerMoney);
        sim.checkInvariants(); // the money and food brought by newcomers are accounted for
        sim.runDays(2);
        sim.checkInvariants();
        String[] off = java.util.Arrays.copyOf(base, base.length + 1);
        off[base.length] = "population.migrationEnabled=false";
        Simulation closed = new Simulation(params(off), 2);
        closed.runDays(12);
        assertEquals(0, closed.newcomerFamilies);
    }

    @Test
    void objectHistorySeriesStayBounded() {
        uezd.core.model.FloatSeries s = new uezd.core.model.FloatSeries();
        for (int i = 0; i < 20000; i++) s.add(i);
        assertTrue(s.size() <= 8192, "the series does not grow without limit: " + s.size());
        assertEquals(19999f, s.get(s.size() - 1), 1e-6, "the latest value is kept");
    }

    // ------------------------------------------------------------------
    // Param loader
    // ------------------------------------------------------------------

    @Test
    void overridesAreAppliedAndUnknownKeysRejected() {
        Params p = params("kinds.farm.wagePerHour=7.5", "sim.ticksPerDay=96", "population.birthsEnabled=false");
        assertEquals(7.5, p.kinds.farm.wagePerHour);
        assertEquals(96, p.sim.ticksPerDay);
        assertFalse(p.population.birthsEnabled);

        // former parameter names (before kinds / market / fiscal) still work as aliases
        Params legacy = params("economy.wageFarmPerHour=4", "economy.taxRate=0.3", "construction.houseCost=120",
                "economy.foodPriceStart=9");
        assertEquals(4.0, legacy.kinds.farm.wagePerHour);
        assertEquals(0.3, legacy.fiscal.taxRate);
        assertEquals(120.0, legacy.kinds.house.cost);
        assertEquals(9.0, legacy.market.foodPriceStart);
        // parameters that were merged away are rejected loudly, not silently ignored
        assertThrows(IllegalArgumentException.class, () -> params("town.civicMinTreasury=1234"));
        assertThrows(IllegalArgumentException.class, () -> params("economy.noSuchField=1"));
        assertThrows(IllegalArgumentException.class, () -> params("kinds.farm.wagePerHour=abc"));
        assertThrows(IllegalArgumentException.class, () -> params("nonsense=1"));
    }

    @Test
    void dumpAndLoadRoundTrip() throws Exception {
        Params p = params("social.talkChancePerAgent=0.11", "market.foodPriceStart=9.5");
        java.nio.file.Path tmp = java.nio.file.Files.createTempFile("uezd-params", ".json");
        try {
            ParamLoader.dumpTo(p, tmp);
            Params loaded = ParamLoader.load(tmp, List.of());
            assertEquals(0.11, loaded.social.talkChancePerAgent, 0.0);
            assertEquals(9.5, loaded.market.foodPriceStart, 0.0);
            assertEquals(p.population.initialHouseholds, loaded.population.initialHouseholds);
            // a file can be combined with a CLI override
            Params patched = ParamLoader.load(tmp, List.of("market.foodPriceStart=12"));
            assertEquals(12.0, patched.market.foodPriceStart, 0.0);
            assertEquals(0.11, patched.social.talkChancePerAgent, 0.0);
        } finally {
            java.nio.file.Files.deleteIfExists(tmp);
        }
    }

    @Test
    void paramsDoNotMutateBetweenRuns() {
        Params shared = new Params();
        double before = shared.market.foodPriceStart;
        Simulation a = new Simulation(shared, 1);
        a.runDays(30);
        Simulation b = new Simulation(shared, 2);
        b.runDays(30);
        assertEquals(before, shared.market.foodPriceStart);
        assertEquals(shared.sim.ticksPerDay, 144);
    }

    @Test
    void dailySnapshotsAreProducedEveryDay() {
        Simulation sim = new Simulation(new Params(), 1);
        sim.runDays(45);
        List<Integer> days = new ArrayList<>();
        for (DailySnapshot s : sim.daily) days.add(s.day);
        assertEquals(45, days.size());
        assertEquals(1, days.get(0));
        assertEquals(45, days.get(days.size() - 1));
    }

    // ------------------------------------------------------------------
    // Player interest: the town chronicle, the council's agenda (goals), the town rating, newlyweds
    // ------------------------------------------------------------------

    @Test
    void chronicleRecordsTownEvents() {
        Simulation sim = new Simulation(new Params(), 1);
        assertTrue(sim.chronicle.isEmpty(), "a fresh town has no news yet");
        sim.runDays(420);
        assertFalse(sim.chronicle.isEmpty(), "the town keeps a chronicle of what happens");
        assertTrue(sim.chronicle.size() <= Simulation.CHRONICLE_MAX);
        java.util.Set<String> kinds = new java.util.HashSet<>();
        long prevSeq = -1;
        for (Simulation.ChronicleEvent ev : sim.chronicle) {
            assertTrue(ev.seq > prevSeq, "chronicle sequence numbers grow");
            prevSeq = ev.seq;
            assertNotNull(ev.text);
            assertFalse(ev.text.isBlank());
            kinds.add(ev.kind);
        }
        assertEquals(sim.chronicleSeq, prevSeq, "the newest news carries the latest sequence number");
        assertTrue(kinds.contains("build"), "new houses, shops and schools make news: " + kinds);
        assertTrue(kinds.contains("wedding"), "weddings make news: " + kinds);
        assertTrue(kinds.contains("festival"), "festivals make news: " + kinds);
        assertTrue(kinds.contains("council") || kinds.contains("order") || kinds.contains("road"), "works make news: " + kinds);
        // the player's own levers are chronicled on the same day without piling up identical lines
        int before = sim.chronicle.size();
        sim.setTaxRate(0.33);
        sim.setTaxRate(0.34);
        sim.orderBuild(Building.Type.SCHOOL);
        sim.orderBuild(Building.Type.TREE);
        Simulation.ChronicleEvent last = sim.chronicle.peekLast();
        assertEquals("order", last.kind, "the newest action of the player is the newest news");
        assertTrue(last.text.contains("заказ"), last.text);
        assertTrue(sim.chronicle.size() >= before, "news stay within the bounded chronicle");
        assertTrue(sim.chronicle.size() <= Simulation.CHRONICLE_MAX, "the chronicle stays bounded");
        boolean taxLine = false;
        for (Simulation.ChronicleEvent ev : sim.chronicle) if (ev.kind.equals("tax") && ev.text.contains("34%")) taxLine = true;
        assertTrue(taxLine, "two tax clicks on one day are merged into one line with the final rate");
    }

    @Test
    void agendaGoalsRewardTheTownAndExpire() {
        Simulation sim = new Simulation(new Params(), 1);
        assertEquals(3, sim.goals.size(), "the council starts with a three-goal agenda");
        sim.runDays(5);
        // a goal that is already met (zero span) is completed on the next daily agenda check and rewards everyone
        sim.goals.clear();
        sim.goals.add(new Simulation.Goal(9001, "Проверочная цель", "calm", 0.0, 0.0, 2, 1, sim.currentDay()));
        double trustBefore = 0, grievBefore = 0;
        int n = 0;
        for (Agent a : sim.agents) {
            if (!a.alive) continue;
            trustBefore += a.trust; grievBefore += a.grievance; n++;
        }
        trustBefore /= n; grievBefore /= n;
        long doneBefore = sim.goalsDone;
        sim.runDays(1);
        assertEquals(doneBefore + 1, sim.goalsDone, "the met goal is counted as done");
        assertEquals(3, sim.goals.size(), "a new goal takes the place of the completed one");
        double trustAfter = 0, grievAfter = 0;
        n = 0;
        for (Agent a : sim.agents) {
            if (!a.alive) continue;
            trustAfter += a.trust; grievAfter += a.grievance; n++;
        }
        trustAfter /= n; grievAfter /= n;
        assertEquals(trustBefore + 2.0, trustAfter, 0.4, "everyone's trust rises by the goal reward (less daily drift)");
        assertTrue(grievAfter < grievBefore + 0.05, "grievance goes down with the reward: " + grievBefore + " -> " + grievAfter);
        boolean goalNews = false;
        for (Simulation.ChronicleEvent ev : sim.chronicle) if (ev.kind.equals("goal") && ev.text.contains("Проверочная цель")) goalNews = true;
        assertTrue(goalNews, "the completed goal makes news");
        // a goal nobody can reach in two years is dropped from the agenda and replaced
        sim.goals.clear();
        sim.goals.add(new Simulation.Goal(9002, "Недостижимая цель", "treasury", 0.0, 1e12, 1, 1, sim.currentDay() - 800));
        sim.runDays(1);
        for (Simulation.Goal g : sim.goals) assertNotEquals(9002, g.id, "an expired goal leaves the agenda");
        assertEquals(3, sim.goals.size(), "the agenda is refilled after a goal expires");
        RunSummary sum = sim.summary();
        assertEquals(sim.goalsDone, sum.goalsDone);
        assertTrue(sum.ratingEnd >= 0.0 && sum.ratingEnd <= 5.0);
        Object ratingInMap = sum.toMap().get("ratingEnd");
        assertNotNull(ratingInMap, "the summary map carries the town rating");
    }

    @Test
    void townRatingReflectsCalmAndTrouble() {
        Simulation sim = new Simulation(new Params(), 1);
        sim.runDays(40);
        double calm = sim.townRating();
        assertTrue(calm > 1.0 && calm <= 5.0, "a working town is rated: " + calm);
        double treasuryBefore = sim.treasury;
        sim.treasury = -80000.0;
        double poor = sim.townRating();
        assertTrue(poor < calm, "an empty treasury pulls the rating down: " + calm + " -> " + poor);
        sim.treasury = treasuryBefore;
        sim.unrest = 95.0;
        double angry = sim.townRating();
        assertTrue(angry < calm - 0.4, "unrest pulls the rating down: " + calm + " -> " + angry);
        assertTrue(angry >= 0.0);
        assertTrue(sim.townRating() <= 5.0);
    }

    @Test
    void newlywedsRememberTheirWeddingDay() {
        Params p = params("population.pairChancePerDay=0.6", "population.birthChancePerDay=0.0", "population.birthsEnabled=true",
                "social.tieThreshold=0.5", "enterprise.enabled=false", "population.initialHouseholds=40", "world.mapSize=48");
        Simulation sim = new Simulation(p, 3);
        sim.runDays(45);
        int spouses = 0;
        for (Agent a : sim.agents) {
            if (!a.alive || a.spouseId < 0) continue;
            Agent sp = sim.agents.get(a.spouseId);
            assertEquals(a.weddingDay, sp.weddingDay, "both spouses share the wedding day");
            assertTrue(a.weddingDay >= 1 && a.weddingDay <= sim.currentDay(), "wedding day is in the past: " + a.weddingDay);
            spouses++;
        }
        assertTrue(spouses >= 2, "weddings happened: " + spouses);
        boolean weddingNews = false;
        for (Simulation.ChronicleEvent ev : sim.chronicle) if (ev.kind.equals("wedding")) weddingNews = true;
        assertTrue(weddingNews, "weddings are reported in the chronicle");
    }

    @Test
    void playerCallsFestivalForTheTown() {
        Params p = params("fiscal.treasuryInitial=5000", "fiscal.taxRate=0.3", "fiscal.autoTax=false", "town.autoBuild=false",
                "fiscal.childAllowancePerDay=0");
        Simulation sim = new Simulation(p, 1);
        sim.runDays(3);
        sim.goals.clear(); // keep goal rewards out of the trust / grievance arithmetic
        assertTrue(sim.canHoldFestival(), "the treasury can pay for a festival");
        double treasuryBefore = sim.treasury;
        double hhMoneyBefore = 0;
        for (Household hh : sim.households) hhMoneyBefore += hh.money;
        double trustBefore = 0, grievBefore = 0;
        int n = 0;
        for (Agent a : sim.agents) {
            if (!a.alive) continue;
            a.grievance = Math.min(95.0, a.grievance + 20.0);
            trustBefore += a.trust; grievBefore += a.grievance; n++;
        }
        trustBefore /= n; grievBefore /= n;
        sim.unrest = 50.0;
        assertFalse(sim.isFestivalToday(), "an ordinary day is not a festival");
        assertTrue(sim.holdFestival(), "the player can call a festival");
        assertTrue(sim.isFestivalToday(), "the whole day becomes a festival");
        assertEquals(treasuryBefore - p.social.festivalCallCost, sim.treasury, 1e-6, "the treasury pays for the festival");
        assertEquals(1, sim.festivalsCalled);
        assertEquals(p.social.festivalCallCost, sim.festivalsSpent, 1e-6);
        double hhMoneyAfter = 0;
        for (Household hh : sim.households) hhMoneyAfter += hh.money;
        assertEquals(p.social.festivalCallCost, hhMoneyAfter - hhMoneyBefore, 1e-6, "the money goes to the families as treat money");
        double trustAfter = 0, grievAfter = 0;
        int m = 0;
        for (Agent a : sim.agents) {
            if (!a.alive) continue;
            trustAfter += a.trust; grievAfter += a.grievance; m++;
        }
        assertEquals(p.social.festivalCallTrustGain, trustAfter / m - trustBefore, 1e-6, "trust rises for everyone");
        assertEquals(-p.social.festivalCallGrievanceRelief, grievAfter / m - grievBefore, 1e-6, "grievance falls for everyone");
        assertEquals(50.0 - p.social.festivalCallUnrestRelief, sim.unrest, 1e-9, "unrest cools");
        assertEquals(1, sim.festivalsHeld);
        assertFalse(sim.canHoldFestival(), "the cooldown starts");
        assertEquals(p.social.festivalCallCooldownDays, sim.festivalCooldownLeft());
        assertFalse(sim.holdFestival(), "no second festival during the cooldown");
        Simulation.ChronicleEvent last = sim.chronicle.peekLast();
        assertEquals("festival", last.kind);
        assertEquals(2, last.tier, "a festival called by the player is big news");
        sim.runDays(1);
        assertEquals(1, sim.festivalsHeld, "the daily festival step does not celebrate the player's festival twice");
        assertEquals(p.social.festivalCallCooldownDays - 1, sim.festivalCooldownLeft());
        assertFalse(sim.isFestivalToday(), "the next ordinary day is not a festival");
        assertEquals(p.social.festivalCallCooldownDays - 1, sim.festivalCooldownLeft());
        sim.runDays(p.social.festivalCallCooldownDays - 1);
        assertTrue(sim.canHoldFestival(), "after the cooldown the festival is possible again");
        double keep = sim.treasury;
        sim.treasury = 10.0;
        assertFalse(sim.canHoldFestival(), "a poor treasury cannot pay for a festival");
        assertFalse(sim.holdFestival());
        sim.treasury = keep; // restore the books: the invariant check below must see a consistent treasury
        sim.checkInvariants();
    }

    @Test
    void surnamesAreDeclinedInNews() {
        assertEquals("Колодцева", Simulation.genitiveSurname("Колодцев", false), "семьи Колодцева");
        assertEquals("Колодцевой", Simulation.genitiveSurname("Колодцева", true), "семьи Колодцевой");
        assertEquals("Ткачёвой", Simulation.genitiveSurname("Ткачёва", true), "семьи Ткачёвой");
        assertEquals("Лугового", Simulation.genitiveSurname("Луговой", false), "семьи Лугового");
        assertEquals("Луговой", Simulation.genitiveSurname("Луговая", true), "семьи Луговой");
        assertEquals("Озёрной", Simulation.genitiveSurname("Озёрная", true), "семьи Озёрной");
        assertEquals("Сосновой", Simulation.genitiveSurname("Сосновая", true), "семьи Сосновой");
        // every town surname is well-formed: the female form is feminine, the male form is not
        Rng rng = new Rng(5);
        for (int i = 0; i < 300; i++) {
            String f = NameGen.fullName(rng, false);
            String m = NameGen.fullName(rng, true);
            String fs = f.substring(f.indexOf(' ') + 1);
            String ms = m.substring(m.indexOf(' ') + 1);
            assertTrue(fs.endsWith("а") || fs.endsWith("я"), "the female surname is feminine: " + f);
            assertFalse(ms.endsWith("а") || ms.endsWith("я"), "the male surname is masculine: " + m);
            assertFalse(fs.contains("ый") || fs.contains("ой"), "no masculine ending in a female surname: " + f);
        }
    }
}
