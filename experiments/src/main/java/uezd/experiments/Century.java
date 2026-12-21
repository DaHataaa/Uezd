package uezd.experiments;

import uezd.core.Params;
import uezd.core.model.Agent;
import uezd.core.model.Faction;
import uezd.core.params.ParamLoader;
import uezd.core.sim.Ending;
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
 * Long-run ("century") experiment: the town lives for 100+ years. Every few years a line of the chronicle is printed
 * (population, trust, grievance, inequality, tension between societies, uprisings, fights, treasury, private firms,
 * paved roads, districts) and at the end every seed gets its ending. The point is to see whether a town stays on an
 * even keel for generations and what can knock it off: crises, uprisings, merchant rule, civil strife, decline.
 *
 * Usage: --years 120 --seeds 1..3 [--every 10] [--out runs/century.txt] [--csv runs/century.csv] [--set k=v ...]
 */
public final class Century {
    private Century() {
    }

    public static void main(String[] args) throws IOException {
        int years = 120;
        long seedFrom = 1, seedTo = 1;
        int every = 10;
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
        base.sim.recordObjectHistory = false; // century runs need no per-object daily charts: saves hundreds of MB
        int daysPerYear = base.sim.daysPerYear;
        StringBuilder report = new StringBuilder();
        List<String> csvLines = new ArrayList<>();
        csvLines.add("seed,years,ending,popEnd,peakPop,trustEnd,grievEnd,giniEnd,unrestEnd,factionTensionEnd,"
                + "factionTrad,factionEq,factionMarket,factionNone,riots,riotDays,concessions,suppressedRiots,"
                + "civilWarDays,splitDays,fights,fightDeaths,riotDeaths,riotLooted,dolePaid,"
                + "privateFirmsFounded,privateFirmsEnd,privateProfit,privateSubsidies,enterpriseTax,"
                + "roadsPaved,roadsSpent,districtsFounded,treasuryEnd,taxRateEnd,taxes,allowance,"
                + "births,deaths,starveDeaths,evictions,couplesFormed,shopsEnd,farmsEnd,housesEnd,housesBuilt,"
                + "weddings,weddingGifts,friendGifts,friendGiftMoney,festivals,newcomers,newcomerFamilies,"
                + "sekvestrDays,manualDoles,wealthTax,crossTieEnd,goalsDone,ratingEnd,festivalsCalled,festivalsSpent");

        for (long seed = seedFrom; seed <= seedTo; seed++) {
            Simulation sim = new Simulation(base, seed);
            report.append("========================================================================\n");
            report.append(String.format(Locale.ROOT, "СИД %d — %d лет (%d дней)%n", seed, years, years * daysPerYear));
            report.append("------------------------------------------------------------------------\n");
            report.append(String.format(Locale.ROOT,
                    "%-5s %-6s %-6s %-6s %-6s %-6s %-7s %-7s %-6s %-6s %-6s %-6s %-7s %-7s %-6s %-6s %-6s %-6s %-7s%n",
                    "год", "люди", "сыт", "довер", "обида", "джини", "накал", "смута", "Т/Р/Рын", "бунты", "бунтдн",
                    "уступ", "дворы", "казна", "фирмы", "лавки", "хутор", "дороги", "высел"));
            for (int yr = 1; yr <= years; yr++) {
                int popBefore = alive(sim);
                sim.runDays(daysPerYear);
                if (yr % every == 0 || yr == years) {
                    int t = 0, e = 0, m = 0, n = 0, adults = 0;
                    for (int i = 0; i < sim.agents.size(); i++) {
                        Agent a = sim.agents.get(i);
                        if (!a.alive || a.age < 18) continue;
                        adults++;
                        switch (a.faction) {
                            case TRADITION -> t++;
                            case EQUALITY -> e++;
                            case MARKET -> m++;
                            default -> n++;
                        }
                    }
                    int farms = 0;
                    for (int oi = 0; oi < sim.orgs.size(); oi++) if (sim.orgs.get(oi).type == uezd.core.model.Org.Type.FARM) farms++;
                    int shops = 0;
                    for (int oi = 0; oi < sim.orgs.size(); oi++) if (sim.orgs.get(oi).type == uezd.core.model.Org.Type.SHOP) shops++;
                    report.append(String.format(Locale.ROOT,
                            "%-5d %-6d %-6.0f %-6.0f %-6.1f %-6.2f %-7.1f %-7.1f %-6s %-6d %-6d %-6d %-7d %-7.0f %-6d %-6d %-6d %-6d %-7d%n",
                            yr, popBefore, sim.summary().satietyEnd, sim.summary().trustEnd, sim.summary().grievanceEnd,
                            sim.summary().giniEnd, sim.factionTension, sim.unrest,
                            (adults > 0 ? Math.round(100.0 * t / adults) + "/" + Math.round(100.0 * e / adults) + "/" + Math.round(100.0 * m / adults) : "-"),
                            sim.riots, sim.riotDays, sim.concessions, sim.housesBuilt, sim.treasury,
                            (int) sim.summary().privateFirmsEnd, shops, farms, sim.roadsPaved, sim.evictions));
                }
            }
            RunSummary s = sim.summary();
            report.append(String.format(Locale.ROOT,
                    "ИТОГ сида %d: концовка «%s» (%s); люди %d (пик %d), доверие %.1f, обида %.2f, джини %.2f;%n"
                            + "  бунтов %d (дней %d): уступок %d, подавлено %d; раскол %d дн., междоусобица %d дн.; драк %d (погибло %d, в бунтах %d),%n"
                            + "  награблено еды %d, хлебных выдач на %.0f;%n"
                            + "  частных фирм основано %d (работает %d), прибыль владельцам %.0f, субсидии им %.0f, пошлины и налог %.0f;%n"
                            + "  дорог проложено %d (%.0f М), новых посадов %d; казна %.0f, ставка налога %.3f;%n"
                            + "  родилось %d, умерло %d (голодных %d), выселено %d, пар %d; лавок %d, ферм %d, домов %d (+%d);%n"
                            + "  жизнь: свадеб %d (подарки %.0f М), дружеских подарков %d (%.0f М), праздников %d, переселенцев %d семей (%d чел.),%n"
                            + "  секвестр %d дн., хлебных выдач игрока %d, налог на достаток %.0f М, дружба между обществами %.1f%%;%n"
                            + "  повестка: целей выполнено %d, оценка городка %.2f, праздников игрока %d (%.0f М).%n%n",
                    seed, s.ending.label, s.ending.id, s.populationEnd, s.peakPopulation, s.trustEnd, s.grievanceEnd, s.giniEnd,
                    s.riots, s.riotDays, s.concessions, s.suppressedRiots, s.splitDays, s.civilWarDays, s.fights,
                    s.fightDeaths, s.riotDeaths, s.riotLooted, s.dolePaid,
                    s.privateFirmsFounded, s.privateFirmsEnd, s.privateProfit, s.privateSubsidies, s.enterpriseTax,
                    s.roadsPaved, s.roadsSpent, s.districtsFounded, s.treasuryEnd, s.taxRateEnd,
                    s.births, s.deaths, s.starvationDeaths, s.evictions, s.couplesFormed, s.shopsEnd, farms(sim),
                    s.housesEnd, s.housesBuilt,
                    s.weddings, s.weddingGifts, s.friendGifts, s.friendGiftMoney, s.festivals, s.newcomerFamilies,
                    s.newcomers, s.sekvestrDays, s.manualDoles, s.wealthTax, s.crossTieShareEnd * 100.0,
                    s.goalsDone, s.ratingEnd, s.festivalsCalled, s.festivalsSpent));
            csvLines.add(String.format(Locale.ROOT,
                    "%d,%d,%s,%d,%d,%.2f,%.2f,%.3f,%.2f,%.2f,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%.2f,"
                            + "%d,%d,%.2f,%.2f,%.2f,%d,%.2f,%d,%.2f,%.4f,%.2f,%.2f,%d,%d,%d,%d,%d,%d,%d,%d,%d,"
                            + "%d,%.2f,%d,%.2f,%d,%d,%d,%d,%d,%.2f,%.4f,%d,%.2f,%d,%.2f",
                    seed, years, s.ending.id, s.populationEnd, s.peakPopulation, s.trustEnd, s.grievanceEnd, s.giniEnd,
                    s.unrestEnd, s.factionTensionEnd, s.factionTradEnd, s.factionEqEnd, s.factionMarketEnd, s.factionNoneEnd,
                    s.riots, s.riotDays, s.concessions, s.suppressedRiots, s.civilWarDays, s.splitDays, s.fights,
                    s.fightDeaths, s.riotDeaths, s.riotLooted, s.dolePaid,
                    s.privateFirmsFounded, s.privateFirmsEnd, s.privateProfit, s.privateSubsidies, s.enterpriseTax,
                    s.roadsPaved, s.roadsSpent, s.districtsFounded, s.treasuryEnd, s.taxRateEnd, s.taxes, s.allowance,
                    s.births, s.deaths, s.starvationDeaths, s.evictions, s.couplesFormed, s.shopsEnd, farms(sim),
                    s.housesEnd, s.housesBuilt,
                    s.weddings, s.weddingGifts, s.friendGifts, s.friendGiftMoney, s.festivals, s.newcomerFamilies,
                    s.newcomers, s.sekvestrDays, s.manualDoles, s.wealthTax, s.crossTieShareEnd,
                    s.goalsDone, s.ratingEnd, s.festivalsCalled, s.festivalsSpent));
            System.out.printf(Locale.ROOT, "seed %d, %d years: ending=%s, pop=%d (peak %d), trust=%.1f, griev=%.2f, gini=%.2f, "
                            + "riots=%d (conc %d, supp %d), civilWarDays=%d, splitDays=%d, fights=%d, firms=%d, roads=%d, districts=%d, treasury=%.0f%n",
                    seed, years, s.ending.label, s.populationEnd, s.peakPopulation, s.trustEnd, s.grievanceEnd, s.giniEnd,
                    s.riots, s.concessions, s.suppressedRiots, s.civilWarDays, s.splitDays, s.fights,
                    s.privateFirmsFounded, s.roadsPaved, s.districtsFounded, s.treasuryEnd);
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

    private static int farms(Simulation sim) {
        int n = 0;
        for (int i = 0; i < sim.orgs.size(); i++) if (sim.orgs.get(i).type == uezd.core.model.Org.Type.FARM) n++;
        return n;
    }

    private static int alive(Simulation sim) {
        int n = 0;
        for (int i = 0; i < sim.agents.size(); i++) if (sim.agents.get(i).alive) n++;
        return n;
    }
}
