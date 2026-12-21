package uezd.experiments;

import uezd.core.Params;
import uezd.core.model.Agent;
import uezd.core.model.Household;
import uezd.core.model.Org;
import uezd.core.model.Task;
import uezd.core.model.TaskType;
import uezd.core.params.ParamLoader;
import uezd.core.sim.Simulation;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Prints one ordinary day of chosen (or automatically picked) residents as a human-readable diary.
 * Usage: --seed 1 --day 60 [--agents 1,2,3] [--out runs/diary.txt]
 */
public final class Diary {
    private Diary() {
    }

    public static void main(String[] args) throws IOException {
        long seed = 1;
        int day = 60;
        String agentsArg = null;
        String out = null;
        List<String> sets = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--seed" -> seed = Long.parseLong(args[++i]);
                case "--day" -> day = Integer.parseInt(args[++i]);
                case "--agents" -> agentsArg = args[++i];
                case "--out" -> out = args[++i];
                case "--set" -> sets.add(args[++i]);
                default -> System.out.println("Unknown option " + args[i]);
            }
        }
        Params p = ParamLoader.load(null, sets);
        Simulation sim = new Simulation(p, seed);
        sim.runUntilDay(day);

        List<Integer> picked = new ArrayList<>();
        if (agentsArg != null) {
            for (String s : agentsArg.split(",")) picked.add(Integer.parseInt(s.trim()));
        } else {
            // pick archetypes: a farm worker, a cashier, a child, a 16+ with no job if any, an elderly
            int farm = -1, cashier = -1, child = -1, old = -1;
            for (Agent a : sim.agents) {
                if (!a.alive) continue;
                if (farm < 0 && a.jobOrg >= 0 && sim.orgs.get(a.jobOrg).type == Org.Type.FARM && a.age > 25 && a.age < 50) farm = a.id;
                if (cashier < 0 && a.jobOrg >= 0 && sim.orgs.get(a.jobOrg).type == Org.Type.SHOP) cashier = a.id;
                if (child < 0 && a.age > 7 && a.age < 12) child = a.id;
                if (old < 0 && a.age > 55) old = a.id;
            }
            Set<Integer> set = new LinkedHashSet<>();
            if (farm >= 0) set.add(farm);
            if (cashier >= 0) set.add(cashier);
            if (child >= 0) set.add(child);
            if (old >= 0) set.add(old);
            picked.addAll(set);
        }

        StringBuilder sb = new StringBuilder();
        sb.append("Уезд, зерно ").append(seed).append(", день ").append(day).append(" — ")
                .append(sim.dateLabel()).append(" (").append(sim.seasonLabel()).append("), погода: ")
                .append(sim.weather.label).append("\n");
        sb.append("Срез города на утро: жителей ").append(countAlive(sim)).append(", болеют ")
                .append(sim.sickCount()).append(", домов ").append(countType(sim, uezd.core.model.Building.Type.HOUSE))
                .append(", строек ").append(countType(sim, uezd.core.model.Building.Type.CONSTRUCTION))
                .append(", цена хлеба ").append(fmt(sim.orgs.get(sim.shopIds[0]).price)).append(", еды в лавках ")
                .append(fmt(stockSum(sim))).append("\n\n");

        TaskType[] prevType = new TaskType[sim.agents.size()];
        int[] prevPhase = new int[sim.agents.size()];
        double[] prevFood = new double[picked.size()];
        double[] prevMoney = new double[picked.size()];

        for (int k = 0; k < picked.size(); k++) {
            Agent a = sim.agents.get(picked.get(k));
            sb.append("══ ").append(a.name).append(", ").append((int) a.age).append(" лет, ").append(a.male ? "муж." : "жен.")
                    .append(" — ").append(jobLine(sim, a)).append(", семья #").append(a.householdId).append("\n");
            prevFood[k] = sim.households.get(a.householdId).food;
            prevMoney[k] = sim.households.get(a.householdId).money;
        }
        sb.append("\n");

        long end = (long) (day + 1) * sim.ticksPerDay;
        while (sim.tick < end) {
            sim.step();
            int minute = (sim.tickOfDay() % 6) * 10;
            int hour = sim.hourOfDay();
            for (int k = 0; k < picked.size(); k++) {
                Agent a = sim.agents.get(picked.get(k));
                if (!a.alive) continue;
                TaskType t = a.task.type;
                int ph = a.task.phase;
                if (prevType[a.id] == t && prevPhase[a.id] == ph) continue;
                Household hh = sim.households.get(a.householdId);
                String what = describe(sim, a, prevType[a.id], prevPhase[a.id]);
                if (what == null) { prevType[a.id] = t; prevPhase[a.id] = ph; continue; }
                sb.append(String.format(Locale.ROOT, "%02d:%02d  %-22s %s%s  [сытость %.0f, силы %.0f, здоровье %.0f, дома еды %.1f, денег %.0f]%n",
                        hour, minute, a.name.split(" ")[0], what, a.sick ? " (болеет)" : "",
                        a.satiety, a.energy, a.health, hh.food, hh.money));
                prevType[a.id] = t;
                prevPhase[a.id] = ph;
            }
        }
        for (int k = 0; k < picked.size(); k++) {
            Agent a = sim.agents.get(picked.get(k));
            sb.append("\n══ ").append(a.name).append(": доверие ").append(fmt(a.trust)).append(", обида ").append(fmt(a.grievance))
                    .append(", вина: ").append(a.blame).append(", знакомых ").append(a.opinions.size()).append("\n");
        }

        String text = sb.toString();
        if (out != null) {
            Path path = Paths.get(out);
            if (path.getParent() != null) Files.createDirectories(path.getParent());
            try (BufferedWriter w = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
                w.write(text);
            }
            System.out.println("Diary written to " + path.toAbsolutePath());
        } else {
            System.out.println(text);
        }
    }

    private static String g(Agent a, String male, String female) {
        return a.male ? male : female;
    }

    private static String describe(Simulation sim, Agent a, TaskType prev, int prevPhase) {
        Task t = a.task;
        boolean kid = a.age < sim.p.population.workAge;
        boolean homeless = sim.households.get(a.householdId).homeBuilding < 0;
        return switch (t.type) {
            case SLEEP -> homeless
                    ? (prev == TaskType.SLEEP ? null : g(a, "устроился спать на улице", "устроилась спать на улице"))
                    : t.phase == Task.MOVING ? (a.sick ? "идёт домой лечиться" : "идёт домой спать")
                    : (prev == TaskType.SLEEP ? null
                    : (a.sick ? g(a, "остался дома лечиться", "осталась дома лечиться") : g(a, "лёг спать", "легла спать")));
            case EAT -> homeless
                    ? (prev == TaskType.EAT ? null : g(a, "ест на улице", "ест на улице"))
                    : t.phase == Task.MOVING ? "идёт домой есть"
                    : (prev == TaskType.EAT ? null : g(a, "сел есть", "села есть"));
            case BUY -> switch (t.phase) {
                case Task.MOVING -> "идёт в лавку";
                case Task.WAITING -> g(a, "встал", "встала") + " в очередь (" + sim.orgs.get(t.orgId).queue.size() + " чел.)";
                case Task.IN_SERVICE -> "обслуживают у кассы";
                default -> null;
            };
            case WORK -> {
                Org org = sim.orgs.get(t.orgId);
                if (t.phase == Task.MOVING) yield "идёт на работу (" + placeName(org.type) + ")";
                if (prev != TaskType.WORK) yield switch (org.type) {
                    case SHOP -> "заступил(а) за кассу";
                    case FARM -> "начал(а) смену на ферме";
                    case SCHOOL -> "начал(а) уроки в школе";
                    case ADMIN -> "заступил(а) в управе";
                    case HEALER -> "принимает больных в больнице";
                    case BUILDER -> "начал(а) класть сруб на стройке";
                };
                yield null;
            }
            case FIND_JOB -> "идёт устраиваться на работу";
            case SCHOOL -> t.phase == Task.MOVING ? "идёт в школу" : (prev == TaskType.SCHOOL ? null : "в школе");
            case REGISTER -> t.phase == Task.MOVING ? "идёт в управу" : (prev == TaskType.REGISTER ? null : "оформляет гражданство");
            case HEAL -> t.phase == Task.MOVING ? "идёт в больницу" : (prev == TaskType.HEAL ? null : "лечится у лекаря");
            case STROLL -> prev == TaskType.STROLL ? null
                    : t.phase == Task.MOVING ? (kid ? "идёт гулять" : "идёт гулять по городку") : "гуляет по городку";
            case RIOT -> t.phase == Task.MOVING ? "идёт бунтовать на площадь" : (prev == TaskType.RIOT ? null : "бунтует на площади");
            case IDLE -> homeless
                    ? (prev == TaskType.IDLE ? null : "отдыхает на улице")
                    : t.phase == Task.MOVING ? "идёт домой"
                    : (prev == TaskType.IDLE ? null : (kid ? "играет дома" : "отдыхает дома"));
            default -> {
                if (prev == TaskType.EAT && prevPhase == Task.DOING) yield g(a, "поел", "поела");
                if (prev == TaskType.BUY) yield g(a, "вернулся", "вернулась") + " из лавки";
                if (prev == TaskType.WORK) yield "смена окончена";
                if (prev == TaskType.SLEEP) yield g(a, "проснулся", "проснулась");
                yield null;
            }
        };
    }

    private static int countAlive(Simulation sim) {
        int n = 0;
        for (Agent a : sim.agents) if (a.alive) n++;
        return n;
    }

    private static int countType(Simulation sim, uezd.core.model.Building.Type type) {
        int n = 0;
        for (var b : sim.buildings) if (b.type == type) n++;
        return n;
    }

    private static double stockSum(Simulation sim) {
        double s = 0;
        for (int id : sim.shopIds) s += sim.orgs.get(id).stock;
        return s;
    }

    private static String jobLine(Simulation sim, Agent a) {
        if (a.jobOrg < 0) {
            if (a.age < sim.p.population.schoolAgeMin) return "малыш";
            if (a.age < sim.p.population.workAge) return "школьник";
            return a.citizen ? "без работы" : "неучтённый, без работы";
        }
        Org org = sim.orgs.get(a.jobOrg);
        return org.slots.get(a.jobSlot).role + " (" + placeName(org.type) + ")";
    }

    private static String placeName(Org.Type type) {
        return switch (type) {
            case FARM -> "ферма";
            case SHOP -> "лавка";
            case SCHOOL -> "школа";
            case ADMIN -> "управа";
            case HEALER -> "больница";
            case BUILDER -> "стройка";
        };
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }
}
