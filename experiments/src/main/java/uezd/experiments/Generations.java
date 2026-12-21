package uezd.experiments;

import uezd.core.Params;
import uezd.core.model.Agent;
import uezd.core.model.Blame;
import uezd.core.model.Building;
import uezd.core.model.Org;
import uezd.core.params.ParamLoader;
import uezd.core.sim.RunSummary;
import uezd.core.sim.Simulation;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Generational analysis over a long run: who are the founders, their children, grandchildren…, how their traits,
 * beliefs, skills, trust and blame change from generation to generation, and whether the town stays stable.
 *
 * Usage: --years 20 --seeds 1..3 [--every 5] [--out runs/generations.txt] [--csv runs/generations.csv] [--set k=v]
 */
public final class Generations {
    private Generations() {
    }

    public static void main(String[] args) throws IOException {
        int years = 20;
        long seedFrom = 1, seedTo = 1;
        int every = 5;
        String out = null, csv = null;
        List<String> sets = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--years" -> years = Integer.parseInt(args[++i]);
                case "--seeds" -> {
                    String s = args[++i];
                    if (s.contains("..")) {
                        String[] ab = s.split("\\.\\.");
                        seedFrom = Long.parseLong(ab[0]);
                        seedTo = Long.parseLong(ab[1]);
                    } else {
                        seedFrom = seedTo = Long.parseLong(s);
                    }
                }
                case "--every" -> every = Integer.parseInt(args[++i]);
                case "--out" -> out = args[++i];
                case "--csv" -> csv = args[++i];
                case "--set" -> sets.add(args[++i]);
                default -> System.out.println("Unknown option " + args[i]);
            }
        }
        Params base = ParamLoader.load(null, sets);
        base.sim.recordObjectHistory = false; // the generational report needs no per-object daily charts
        int ticksPerDay = base.sim.ticksPerDay;
        int daysPerYear = base.sim.daysPerYear;

        StringBuilder report = new StringBuilder();
        List<String> csvLines = new ArrayList<>();
        csvLines.add("seed,generation,everBorn,aliveEnd,died,meanAgeAlive,meanAgeAtDeath,intellect,will,sociability,anxiety,"
                + "suggestibility,eqAxis,orderAxis,tradAxis,craft,knowledge,influence,trust,grievance,blameGovShare,"
                + "blameRichShare,blameOutsidersShare,blameSelfShare,childrenPerMember,satiety,mood");

        for (long seed = seedFrom; seed <= seedTo; seed++) {
            Simulation sim = new Simulation(base, seed);
            report.append("========================================================================\n");
            report.append(String.format(Locale.ROOT, "СИД %d — %d лет (%d дней), симуляция до дня %d%n",
                    seed, years, years * daysPerYear, sim.currentDay()));
            report.append("------------------------------------------------------------------------\n");
            report.append(String.format(Locale.ROOT, "%-6s %-6s %-22s %-24s %-28s%n",
                    "год", "день", "живых по поколениям", "убеждения (eq/ord/trad)", "доверие / обида / знания"));
            int totalDays = years * daysPerYear;
            int stepDays = Math.max(1, every) * daysPerYear;
            for (int d = stepDays; d <= totalDays; d += stepDays) {
                runUntilDay(sim, d);
                int[] gen = generations(sim);
                int maxG = 0;
                int[] aliveByGen = new int[16];
                double eq = 0, ord = 0, trad = 0, trust = 0, griev = 0, know = 0;
                int pop = 0;
                for (Agent a : sim.agents) {
                    if (!a.alive) continue;
                    int g = gen[a.id];
                    if (g >= aliveByGen.length) g = aliveByGen.length - 1;
                    aliveByGen[g]++;
                    if (g > maxG) maxG = g;
                    eq += a.eqAxis; ord += a.orderAxis; trad += a.tradAxis;
                    trust += a.trust; griev += a.grievance; know += a.knowledge;
                    pop++;
                }
                StringBuilder gens = new StringBuilder();
                for (int g = 0; g <= maxG; g++) {
                    if (g > 0) gens.append(" / ");
                    gens.append(aliveByGen[g]);
                }
                String per = String.format(Locale.ROOT, "%+.2f / %+.2f / %+.2f", eq / pop, ord / pop, trad / pop);
                String soc = String.format(Locale.ROOT, "%.1f / %.1f / %.1f", trust / pop, griev / pop, know / pop);
                report.append(String.format(Locale.ROOT, "%-6d %-6d %-22s %-24s %-28s%n",
                        d / daysPerYear, sim.currentDay(), gens, per, soc));
            }

            // --- end of run: per-generation table
            runUntilDay(sim, totalDays);
            int[] gen = generations(sim);
            int maxG = 0;
            for (Agent a : sim.agents) maxG = Math.max(maxG, gen[a.id]);
            int[] byParent = childrenByParent(sim);
            report.append("\nПоколения к концу прогона (0 — основатели, 1 — их дети, 2 — внуки…):\n");
            report.append(String.format(Locale.ROOT,
                    "%-4s %-6s %-6s %-6s %-7s %-8s %-30s %-22s %-24s %-20s %-22s %-6s%n",
                    "пок", "рожд", "живы", "умерли", "ср.возр", "возр.см", "черты: ум / воля / общ / трев / внуш",
                    "оси: рав / пор / трад", "навыки: маст / знан / влиян", "доверие / обида",
                    "винят: власть/богат/чужие/сам", "детей"));
            for (int g = 0; g <= maxG; g++) {
                int born = 0, alive = 0, died = 0;
                int[] bl = new int[Blame.values().length];
                double ageAlive = 0, ageDead = 0;
                double in = 0, wi = 0, so = 0, an = 0, su = 0, eq = 0, or = 0, tr = 0, cr = 0, kn = 0, inf = 0;
                double trust = 0, gr = 0, sat = 0, mood = 0, kids = 0;
                for (Agent a : sim.agents) {
                    if (gen[a.id] != g) continue;
                    born++;
                    in += a.intellect; wi += a.will; so += a.sociability; an += a.anxiety; su += a.suggestibility;
                    eq += a.eqAxis; or += a.orderAxis; tr += a.tradAxis;
                    cr += a.craft; kn += a.knowledge; inf += a.influence;
                    trust += a.trust; gr += a.grievance; sat += a.satiety; mood += a.mood();
                    bl[a.blame.ordinal()]++;
                    kids += byParent[a.id];
                    if (a.alive) { alive++; ageAlive += a.age; }
                    else { died++; ageDead += a.age; }
                }
                if (born == 0) continue;
                double n = born;
                double kidsPer = kids / n;
                String traits = String.format(Locale.ROOT, "%.2f / %.2f / %.2f / %.2f / %.2f", in / n, wi / n, so / n, an / n, su / n);
                String axes = String.format(Locale.ROOT, "%+.2f / %+.2f / %+.2f", eq / n, or / n, tr / n);
                String skills = String.format(Locale.ROOT, "%.1f / %.1f / %.1f", cr / n, kn / n, inf / n);
                String blame = String.format(Locale.ROOT, "%.0f%% / %.0f%% / %.0f%% / %.0f%%",
                        100.0 * bl[Blame.GOVERNMENT.ordinal()] / n, 100.0 * bl[Blame.RICH.ordinal()] / n,
                        100.0 * bl[Blame.OUTSIDERS.ordinal()] / n, 100.0 * bl[Blame.SELF.ordinal()] / n);
                report.append(String.format(Locale.ROOT,
                        "%-4d %-6d %-6d %-6d %-7.1f %-8s %-30s %-22s %-24s %-20s %-22s %-6.2f%n",
                        g, born, alive, died, alive > 0 ? ageAlive / alive : 0, died > 0 ? String.format(Locale.ROOT, "%.1f", ageDead / died) : "—",
                        traits, axes, skills, String.format(Locale.ROOT, "%.1f / %.1f", trust / n, gr / n), blame, kidsPer));
                csvLines.add(String.format(Locale.ROOT,
                        "%d,%d,%d,%d,%d,%.3f,%.3f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.3f,%.3f,%.3f,%.3f,%.3f,%.4f,%.4f,%.4f,%.4f,%.3f,%.3f,%.3f",
                        seed, g, born, alive, died, alive > 0 ? ageAlive / alive : 0, died > 0 ? ageDead / died : 0,
                        in / n, wi / n, so / n, an / n, su / n, eq / n, or / n, tr / n, cr / n, kn / n, inf / n,
                        trust / n, gr / n, bl[Blame.GOVERNMENT.ordinal()] / n, bl[Blame.RICH.ordinal()] / n,
                        bl[Blame.OUTSIDERS.ordinal()] / n, bl[Blame.SELF.ordinal()] / n, kidsPer, sat / n, mood / n));
            }
            // --- macro picture at the end
            RunSummary s = sim.summary();
            int dead = 0;
            for (Agent a : sim.agents) if (!a.alive) dead++;
            report.append(String.format(Locale.ROOT,
                    "%nИтог: население %d, взрослых %d, занято %d, безработных %.1f; сытость %.1f, настроение %.1f, доверие %.1f, обида %.2f, джини %.2f;%n"
                            + "  казна %.0f, налоги %.0f, пособия %.0f; домов %d (+%d), лавок %d, школ %d, больниц %d, фонарей %d, деревьев %d;%n"
                            + "  родилось %d, умерло %d (голодных %d), выселено %d, бездомных %d; знания %.1f, мастерство %.1f;%n"
                            + "  управа: решений %d, дней без писарей %d, дней без денег %d; болезней %d, вылечено %d; прогулок %d; пар создано %d;%n"
                            + "  общества: накал %.1f (Традиция %d / Равенство %d / Рынок %d / без стороны %d); бунтов %d (уступок %d, подавлено %d), раскол %d дн., междоусобица %d дн.;%n"
                            + "  драк %d (погибло %d, в бунтах %d); частных фирм основано %d (работает %d), прибыль %.0f, пошлины и налог %.0f; дорог %d, посадов %d;%n"
                            + "  КОНЦОВКА: %s (%s)%n",
                    s.populationEnd, s.adultsEnd, s.employedEnd, s.unemployedRateEnd, s.satietyEnd, s.moodEnd, s.trustEnd, s.grievanceEnd, s.giniEnd,
                    s.treasuryEnd, s.taxes, s.allowance, s.housesEnd, s.housesBuilt, s.shopsEnd, s.schoolsEnd, s.hospitalsEnd, s.lampsEnd, s.treesEnd,
                    s.births, s.deaths, s.starvationDeaths, s.evictions, s.homelessEnd, lastMeanKnowledge(sim), s.meanCraft,
                    s.councilDecisions, s.councilNoClerkDays, s.councilMoneyBlockedDays, s.illnessCases, s.healedCases, s.strolls, s.couplesFormed,
                    s.factionTensionEnd, s.factionTradEnd, s.factionEqEnd, s.factionMarketEnd, s.factionNoneEnd,
                    s.riots, s.concessions, s.suppressedRiots, s.splitDays, s.civilWarDays,
                    s.fights, s.fightDeaths, s.riotDeaths, s.privateFirmsFounded, s.privateFirmsEnd, s.privateProfit, s.enterpriseTax,
                    s.roadsPaved, s.districtsFounded, s.ending.label, s.ending.id));
            report.append('\n');
            System.out.printf(Locale.ROOT, "seed %d, %d years: pop=%d, born=%d, dead=%d, gens=%d, trust=%.1f, griev=%.2f, ending=%s%n",
                    seed, years, s.populationEnd, s.births, dead, maxG + 1, s.trustEnd, s.grievanceEnd, s.ending.id);
        }
        if (out != null) {
            Path path = Paths.get(out);
            if (path.getParent() != null) Files.createDirectories(path.getParent());
            try (BufferedWriter w = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
                w.write(report.toString());
            }
            System.out.println("Отчёт: " + path.toAbsolutePath());
        } else {
            System.out.println(report);
        }
        if (csv != null) {
            Path path = Paths.get(csv);
            if (path.getParent() != null) Files.createDirectories(path.getParent());
            Files.write(path, csvLines, StandardCharsets.UTF_8);
            System.out.println("CSV: " + path.toAbsolutePath());
        }
    }

    private static void runUntilDay(Simulation sim, int day) {
        while (sim.currentDay() < day) sim.step();
        while (sim.tickOfDay() != 0) sim.step(); // finish the current day so the day-end step has happened
    }

    private static double lastMeanKnowledge(Simulation sim) {
        return sim.daily.isEmpty() ? 0 : sim.daily.get(sim.daily.size() - 1).meanKnowledge;
    }

    /** Generation depth of every agent: 0 = no parent in the simulation (founders), child = parent + 1. */
    private static int[] generations(Simulation sim) {
        int n = sim.agents.size();
        int[] gen = new int[n];
        java.util.Arrays.fill(gen, -1);
        for (int i = 0; i < n; i++) genOf(sim, i, gen);
        return gen;
    }

    private static int genOf(Simulation sim, int id, int[] gen) {
        if (gen[id] >= 0) return gen[id];
        Agent a = sim.agents.get(id);
        int g = (a.parentId >= 0 && a.parentId < sim.agents.size() && a.parentId != id) ? genOf(sim, a.parentId, gen) + 1 : 0;
        gen[id] = g;
        return g;
    }

    private static int[] childrenByParent(Simulation sim) {
        int[] c = new int[sim.agents.size()];
        for (Agent a : sim.agents) {
            if (a.parentId >= 0 && a.parentId < c.length) c[a.parentId]++;
        }
        return c;
    }
}
