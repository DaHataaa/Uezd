package uezd.experiments;

import uezd.core.Params;
import uezd.core.params.ParamLoader;
import uezd.core.sim.DailySnapshot;
import uezd.core.sim.RunSummary;
import uezd.core.sim.Simulation;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

/**
 * Headless runner and parameter sweep tool.
 *
 * Examples:
 *   --days 720 --seeds 1..3 --traceEvery 30 --trace
 *   --days 1080 --seeds 1..8 --sweep kinds.farm.wagePerHour=3,4,5 --sweep social.grievanceGiveUp=6,12,20
 *   --dumpParams runs/default-params.json
 */
public final class Runner {
    private Runner() {
    }

    public static void main(String[] args) throws Exception {
        Map<String, List<String>> multi = new LinkedHashMap<>();
        Map<String, String> single = new LinkedHashMap<>();
        List<String> flags = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.equals("--help") || a.equals("-h")) {
                printHelp();
                return;
            }
            if (!a.startsWith("--")) throw new IllegalArgumentException("Unexpected argument: " + a);
            String key = a.substring(2);
            boolean takesValue = switch (key) {
                case "params", "set", "sweep", "seeds", "days", "years", "out", "traceEvery",
                     "dumpParams", "threads", "name" -> true;
                default -> false;
            };
            if (takesValue) {
                if (i + 1 >= args.length) throw new IllegalArgumentException("Missing value for --" + key);
                String val = args[++i];
                if (key.equals("set") || key.equals("sweep")) {
                    multi.computeIfAbsent(key, k -> new ArrayList<>()).add(val);
                } else {
                    single.put(key, val);
                }
            } else {
                flags.add(key);
            }
        }
        if (flags.contains("help")) {
            printHelp();
            return;
        }

        Path baseFile = single.containsKey("params") ? Paths.get(single.get("params")) : null;
        List<String> setOverrides = multi.getOrDefault("set", List.of());

        // --- dump params and exit
        if (single.containsKey("dumpParams")) {
            Params params = ParamLoader.load(baseFile, setOverrides);
            Path out = Paths.get(single.get("dumpParams"));
            ParamLoader.dumpTo(params, out);
            System.out.println("Default parameters written to " + out.toAbsolutePath());
            return;
        }

        int days;
        if (single.containsKey("days")) {
            days = Integer.parseInt(single.get("days"));
        } else if (single.containsKey("years")) {
            Params probe = ParamLoader.load(baseFile, setOverrides);
            days = (int) Math.round(Double.parseDouble(single.get("years")) * probe.sim.daysPerYear);
        } else {
            days = 720;
        }

        long[] seeds = parseSeeds(single.getOrDefault("seeds", "1"));
        boolean quiet = flags.contains("quiet");
        boolean trace = flags.contains("trace");
        boolean daily = flags.contains("daily");
        int traceEvery = Integer.parseInt(single.getOrDefault("traceEvery", "30"));
        List<String> sweepSpecs = multi.getOrDefault("sweep", List.of());

        String name = single.getOrDefault("name", "run");
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Path outDir = Paths.get(single.getOrDefault("out", "runs/" + name + "-" + stamp));
        Files.createDirectories(outDir);

        // --- cartesian product of sweep values
        List<String> sweepKeys = new ArrayList<>();
        List<List<String>> sweepValues = new ArrayList<>();
        for (String spec : sweepSpecs) {
            int eq = spec.indexOf('=');
            if (eq <= 0) throw new IllegalArgumentException("Sweep must be key=v1,v2,... : " + spec);
            sweepKeys.add(spec.substring(0, eq).trim());
            List<String> vals = Arrays.stream(spec.substring(eq + 1).split(","))
                    .map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toList());
            if (vals.isEmpty()) throw new IllegalArgumentException("No values in sweep: " + spec);
            sweepValues.add(vals);
        }
        List<List<String>> combos = cartesian(sweepValues);

        // --- tasks
        List<Task> tasks = new ArrayList<>();
        int runIdx = 0;
        for (int ci = 0; ci < combos.size(); ci++) {
            List<String> comboVals = combos.get(ci);
            List<String> comboOverrides = new ArrayList<>();
            for (int k = 0; k < sweepKeys.size(); k++) comboOverrides.add(sweepKeys.get(k) + "=" + comboVals.get(k));
            for (long seed : seeds) {
                tasks.add(new Task(runIdx++, ci, seed, comboVals, comboOverrides));
            }
        }

        int threads = Integer.parseInt(single.getOrDefault("threads", "0"));
        if (threads <= 0) threads = Math.max(1, Runtime.getRuntime().availableProcessors() - 1);
        threads = Math.min(threads, tasks.size());

        long t0 = System.currentTimeMillis();
        List<Result> results = new ArrayList<>();
        boolean traceNow = trace && tasks.size() == 1;
        if (threads <= 1 || tasks.size() == 1) {
            for (Task t : tasks) results.add(execute(t, baseFile, setOverrides, days, outDir, daily, seeds[0], traceNow, traceEvery));
        } else {
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            List<Future<Result>> futures = new ArrayList<>();
            for (Task t : tasks) {
                futures.add(pool.submit(() -> execute(t, baseFile, setOverrides, days, outDir, daily, seeds[0], false, traceEvery)));
            }
            pool.shutdown();
            for (Future<Result> f : futures) {
                try {
                    results.add(f.get());
                } catch (ExecutionException e) {
                    Throwable c = e.getCause();
                    System.err.println("RUN FAILED: " + c);
                    c.printStackTrace();
                }
            }
        }
        long elapsed = System.currentTimeMillis() - t0;

        // --- failures?
        List<Result> failed = results.stream().filter(r -> r.error != null).toList();
        for (Result r : failed) {
            System.err.println("FAILED run " + r.task.index + " seed=" + r.task.seed + " params=" + r.task.overrides + " : " + r.error);
        }
        List<Result> ok = results.stream().filter(r -> r.error == null).toList();

        // --- summary.csv
        Path summaryFile = outDir.resolve("summary.csv");
        try (BufferedWriter w = Files.newBufferedWriter(summaryFile, StandardCharsets.UTF_8)) {
            StringBuilder h = new StringBuilder("run,seed");
            for (String k : sweepKeys) h.append(',').append(k);
            LinkedHashMap<String, Object> sample = ok.isEmpty() ? new LinkedHashMap<>()
                    : ok.get(0).summary.toMap();
            for (String k : sample.keySet()) h.append(',').append(k);
            w.write(h.toString());
            w.newLine();
            for (Result r : ok) {
                StringBuilder sb = new StringBuilder();
                sb.append(r.task.index).append(',').append(r.task.seed);
                for (String v : r.task.comboValues) sb.append(',').append(v);
                for (Object v : r.summary.toMap().values()) sb.append(',').append(fmt(v));
                w.write(sb.toString());
                w.newLine();
            }
        }

        // --- console table (aggregated over seeds per combo)
        if (!quiet) {
            System.out.println("Runs: " + ok.size() + " ok, " + failed.size() + " failed; " + days + " days each; " + elapsed + " ms");
            System.out.println("Output: " + outDir.toAbsolutePath());
            List<String> cols = List.of("popEnd", "satietyEnd", "moodEnd", "trustEnd", "grievEnd", "aggrievedEnd",
                    "giniEnd", "priceEnd", "queueAvg", "giveups", "stockouts", "starveDeaths", "births", "unempEnd",
                    "sickEnd", "illnessCases", "housesEnd", "housesBuilt", "shopsEnd", "schoolsEnd", "hospitalsEnd",
                    "lampsEnd", "treesEnd", "litShareEnd", "greenShareEnd", "unrestEnd", "fights", "privateFirmsEnd",
                    "roadsPaved");
            StringBuilder head = new StringBuilder();
            head.append(String.format("%-28s", "sweep"));
            for (String c : cols) head.append(String.format("%14s", c));
            System.out.println(head);
            for (int ci = 0; ci < combos.size(); ci++) {
                int cIdx = ci;
                List<Result> group = ok.stream().filter(r -> r.task.comboIndex == cIdx).toList();
                if (group.isEmpty()) continue;
                StringBuilder row = new StringBuilder();
                String label = combos.get(ci).isEmpty() ? "(default)" : String.join(",", combos.get(ci));
                row.append(String.format("%-28s", truncate(label, 28)));
                Map<String, Double> means = new LinkedHashMap<>();
                for (Result r : group) {
                    for (Map.Entry<String, Object> e : r.summary.toMap().entrySet()) {
                        double v = 0;
                        if (e.getValue() instanceof Number n) v = n.doubleValue();
                        means.merge(e.getKey(), v, Double::sum);
                    }
                }
                for (String c : cols) {
                    double v = means.getOrDefault(c, Double.NaN) / group.size();
                    row.append(String.format(Locale.ROOT, "%14.2f", v));
                }
                System.out.println(row);
            }
        }
        if (!failed.isEmpty()) System.exit(2);
    }

    record Task(int index, int comboIndex, long seed, List<String> comboValues, List<String> overrides) {
    }

    record Result(Task task, RunSummary summary, Throwable error) {
    }

    private static Result execute(Task task, Path baseFile, List<String> setOverrides, int days,
                                  Path outDir, boolean writeDaily, long firstSeed, boolean trace, int traceEvery) {
        try {
            List<String> all = new ArrayList<>(setOverrides);
            all.addAll(task.overrides);
            Params params = ParamLoader.load(baseFile, all);
            Simulation sim = new Simulation(params, task.seed);
            sim.runDays(days);
            RunSummary summary = sim.summary();
            if (writeDaily && task.seed == firstSeed) {
                String fname = "daily_" + task.index + ".csv";
                writeDaily(outDir.resolve(fname), sim);
            }
            if (trace) printTrace(sim, traceEvery);
            return new Result(task, summary, null);
        } catch (Throwable t) {
            return new Result(task, null, t);
        }
    }

    private static void printTrace(Simulation sim, int every) {
        System.out.println("TRACE (every " + every + " days):");
        System.out.printf("%6s %6s %6s %6s %6s %6s %6s %6s %6s %6s %6s %6s %6s %6s %6s %6s %6s %6s%n",
                "day", "pop", "empl", "sat", "ener", "mood", "trust", "griev", "agg%", "gini", "price", "stock",
                "queue", "qmax", "giveup", "starve", "births", "talks");
        for (DailySnapshot s : sim.daily) {
            if (s.day % every != 0) continue;
            System.out.printf(Locale.ROOT, "%6d %6d %6d %6.1f %6.1f %6.1f %6.1f %6.1f %6.1f %6.2f %6.2f %6.1f %6.2f %6d %6d %6d %6d %6d%n",
                    s.day, s.population, s.employed, s.meanSatiety, s.meanEnergy, s.meanMood, s.meanTrust,
                    s.meanGrievance, s.aggrievedShare * 100, s.giniMoney, s.priceAvg, s.shopStock, s.avgQueue,
                    s.maxQueue, s.giveups, s.starvationDeaths, s.births, s.conversations);
        }
    }

    private static void writeDaily(Path file, Simulation sim) throws IOException {
        try (BufferedWriter w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            w.write("day,season,weather,pop,adults,employed,unempRate,satiety,energy,health,mood,trust,grievance,aggrieved,blameGov,gini,price,shopStock,avgQueue,maxQueue,starving,births,deaths,starveDeaths,purchases,giveups,stockouts,foodTotal,moneyTotal,treasury,taxes,allowance,homeless,vacantHouses,evictions,housingTax,citizens,schoolKids,registrations,sick,illnessCases,illnessDeaths,healedCases,treatmentFees,houses,constructionSites,housesBuilt,harvestShock,talks,ties,shops,schools,hospitals,lamps,trees,litShare,greenShare,civicSites,civicBuilt,lampsBuilt,treesPlanted,councilPetitions,strolls,hhArrears,hhFood,hhMoney,spoiledFood," +
                    "unrest,rioting,factionTension,civilWar,factionTrad,factionEq,factionMarket,factionNone,fights,privateFirms,pavedCells,districts," +
                    "taxRate,sekvestr,crossTieShare,riots,concessions,suppressedRiots");
            w.newLine();
            for (DailySnapshot s : sim.daily) {
                double unemp = s.adults > 0 ? (double) s.unemployedAdults / s.adults : 0;
                w.write(String.join(",",
                        "" + s.day, "" + s.season, s.weather == null ? "" : s.weather.name(),
                        "" + s.population, "" + s.adults, "" + s.employed, r3(unemp),
                        r2(s.meanSatiety), r2(s.meanEnergy), r2(s.meanHealth), r2(s.meanMood), r2(s.meanTrust),
                        r2(s.meanGrievance), r3(s.aggrievedShare), r3(s.blameGovShare), r3(s.giniMoney),
                        r2(s.priceAvg), r2(s.shopStock), r2(s.avgQueue), "" + s.maxQueue, "" + s.starving,
                        "" + s.births, "" + s.deaths, "" + s.starvationDeaths, "" + s.purchases, "" + s.giveups,
                        "" + s.stockouts, r2(s.foodTotal), r2(s.moneyTotal), r2(s.treasury), r2(s.taxes), r2(s.allowance),
                        "" + s.homeless, "" + s.vacantHouses, "" + s.evictions, r2(s.housingTax),
                        "" + s.citizens, "" + s.schoolKids, "" + s.registrations, "" + s.sick,
                        "" + s.illnessCases, "" + s.illnessDeaths, "" + s.healedCases, r2(s.treatmentFees),
                        "" + s.houses, "" + s.constructionSites,
                        "" + s.housesBuilt, r2(s.harvestShock),
                        "" + s.conversations, "" + s.ties,
                        "" + s.shops, "" + s.schools, "" + s.hospitals, "" + s.lamps, "" + s.trees,
                        r3(s.litShare), r3(s.greenShare), "" + s.civicSites,
                        "" + s.civicBuilt, "" + s.lampsBuilt, "" + s.treesPlanted, r2(s.councilPetitions), "" + s.strolls,
                        r2(s.hhArrears), r2(s.hhFood), r2(s.hhMoney), r2(s.spoiledFood),
                        r2(s.unrest), s.rioting ? "1" : "0", r2(s.factionTension), s.civilWar ? "1" : "0",
                        "" + s.factionTrad, "" + s.factionEq, "" + s.factionMarket, "" + s.factionNone,
                        "" + s.fights, "" + s.privateFirms, "" + s.pavedCells, "" + s.districts,
                        r3(s.taxRate), s.sekvestr ? "1" : "0", r3(s.crossTieShare), "" + s.riots, "" + s.concessions,
                        "" + s.suppressedRiots));
                w.newLine();
            }
        }
    }

    private static String r2(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private static String r3(double v) {
        return String.format(Locale.ROOT, "%.3f", v);
    }

    private static String fmt(Object v) {
        if (v instanceof Double d) return String.format(Locale.ROOT, "%.4f", d);
        return String.valueOf(v);
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    private static List<List<String>> cartesian(List<List<String>> lists) {
        List<List<String>> result = new ArrayList<>();
        result.add(new ArrayList<>());
        for (List<String> list : lists) {
            List<List<String>> next = new ArrayList<>();
            for (List<String> prefix : result) {
                for (String v : list) {
                    List<String> item = new ArrayList<>(prefix);
                    item.add(v);
                    next.add(item);
                }
            }
            result = next;
        }
        return result;
    }

    private static long[] parseSeeds(String spec) {
        spec = spec.trim();
        if (spec.contains("..")) {
            String[] parts = spec.split("\\.\\.");
            long from = Long.parseLong(parts[0].trim());
            long to = Long.parseLong(parts[1].trim());
            long[] res = new long[(int) (to - from + 1)];
            for (int i = 0; i < res.length; i++) res[i] = from + i;
            return res;
        }
        String[] parts = spec.split(",");
        long[] res = new long[parts.length];
        for (int i = 0; i < parts.length; i++) res[i] = Long.parseLong(parts[i].trim());
        return res;
    }

    private static void printHelp() {
        System.out.println("""
                Uezd simulation runner (headless)

                Options:
                  --days N               length of each run in simulated days (default 720)
                  --years Y              same as --days Y*daysPerYear (overridden by --days)
                  --seeds 1..5 | 1,2,3   seeds (default 1)
                  --set key=value        override a parameter (repeatable)
                  --sweep key=v1,v2,..   sweep a parameter; several --sweep make a cartesian product
                  --params file.json     base parameter file (optional)
                  --out dir              output directory (default runs/<name>-<timestamp>)
                  --name name            label used in the default output directory
                  --trace                print a day-by-day trace for single-seed runs
                  --traceEvery N         trace every N days (default 30)
                  --daily                write daily_<run>.csv for the first seed of each combo
                  --threads N            worker threads (default: cores-1)
                  --dumpParams file      write all current parameters to JSON and exit
                  --quiet                no console table

                Parameter names are dot paths of uezd.core.Params, e.g. kinds.farm.wagePerHour or market.foodPriceStart.
                """);
    }
}
