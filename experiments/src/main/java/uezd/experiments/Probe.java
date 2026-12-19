package uezd.experiments;

import uezd.core.Params;
import uezd.core.model.Agent;
import uezd.core.model.Org;
import uezd.core.sim.Simulation;

public final class Probe {
    public static void main(String[] args) {
        long seed = args.length > 0 ? Long.parseLong(args[0]) : 7;
        int day = args.length > 1 ? Integer.parseInt(args[1]) : 250;
        Simulation sim = new Simulation(new Params(), seed);
        sim.runDays(day);
        System.out.println("seed=" + seed + " day=" + day + " pop=" + alive(sim) + " giveups=" + sim.giveups + " starveDeaths=" + sim.starvationDeaths);
        for (int sid : sim.shopIds) {
            Org o = sim.orgs.get(sid);
            System.out.println("shop " + sid + " at (" + sim.buildings.get(o.buildingId).x + "," + sim.buildings.get(o.buildingId).y + ") stock=" + Math.round(o.stock) + " q=" + o.queue.size());
            for (int i = 0; i < o.slots.size(); i++) {
                Org.Slot sl = o.slots.get(i);
                if (sl.workerId < 0) System.out.println("   slot " + i + " VACANT shift " + sl.shiftStartTick + "-" + sl.shiftEndTick + " wage=" + sl.wagePerHour);
                else {
                    Agent w = sim.agents.get(sl.workerId);
                    System.out.println("   slot " + i + " worker #" + w.id + " " + w.name + " age=" + Math.round(w.age) + " sat=" + Math.round(w.satiety) + " task=" + w.task.type + "/" + w.task.phase);
                }
            }
        }
        int jobless = 0, teens = 0, vacantSlots = 0;
        for (Agent a : sim.agents) {
            if (!a.alive) continue;
            if (a.age >= 16 && a.jobOrg < 0) { jobless++; if (a.age < 20) teens++; }
        }
        for (Org o : sim.orgs) for (Org.Slot sl : o.slots) if (sl.workerId < 0) vacantSlots++;
        System.out.println("jobless adults=" + jobless + " (teens " + teens + ") vacantSlots=" + vacantSlots);
        // poorest households
        java.util.List<uezd.core.model.Household> hhs = new java.util.ArrayList<>(sim.households);
        hhs.sort((x, y) -> Double.compare(x.money, y.money));
        int shown = 0;
        for (var hh : hhs) {
            if (hh.members.isEmpty() || shown >= 8) continue;
            if (hh.money > 45) break;
            int workers = 0, kids = 0, n = 0;
            StringBuilder who = new StringBuilder();
            for (int id : hh.members) {
                Agent a = sim.agents.get(id);
                if (!a.alive) continue;
                n++;
                if (a.jobOrg >= 0) workers++;
                if (a.age < 16) kids++;
                who.append(String.format(" [%d age=%.0f job=%s sat=%.0f]", a.id, a.age, a.jobOrg >= 0 ? sim.orgs.get(a.jobOrg).type : "-", a.satiety));
            }
            if (n == 0) continue;
            shown++;
            System.out.printf("poor hh#%d money=%.1f food=%.1f home=%d members=%d workers=%d kids=%d%s%n", hh.id, hh.money, hh.food, hh.homeBuilding, n, workers, kids, who);
        }
    }

    private static int alive(Simulation sim) {
        int n = 0;
        for (Agent a : sim.agents) if (a.alive) n++;
        return n;
    }
}
