package uezd.desktop;

import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration;
import uezd.core.Params;
import uezd.core.params.ParamLoader;

import java.util.ArrayList;
import java.util.List;

/**
 * Windowed viewer for the pass-1 simulation.
 *
 * Args:
 *   --seed N
 *   --fastForward DAYS     run the town for N days before opening the window
 *   --set key=value        override any parameter (repeatable)
 *   --autoClose SECONDS    close automatically (smoke test)
 *
 * Demo / screenshot helpers: --screenshot PATH, --screenshotAfter SEC, --forceWeather CLEAR|RAIN|SNOW|..., --speed 0..7,
 *   --open summary|card|legend|uprava|all, --summaryTab N, --selectAgent ID, --selectBuilding ID, --infoTab N,
 *   --detail 0|1, --fly K (chart of the K-th summary or rail metric), --demoNav "b106>tab1>flyc1" (flycK = chart of the
 *   K-th metric of the open card), --order "SHOP,TREE", --hover "X,Y".
 */
public final class DesktopLauncher {
    private DesktopLauncher() {
    }

    public static void main(String[] args) {
        long seed = 1;
        int fastForward = 0;
        float autoClose = -1f;
        String screenshot = null;
        float screenshotAfter = 2f;
        String forceWeather = null;
        int speed = 4;
        int selectAgent = -1, selectBuilding = -1, summaryTab = 0, infoTab = 0, detail = 0, pinSummary = -1;
        String demoNav = null, demoHover = null, demoPanels = null, demoOrders = null;
        int flyMetric = -1;
        List<String> overrides = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--seed" -> seed = Long.parseLong(args[++i]);
                case "--fastForward" -> fastForward = Integer.parseInt(args[++i]);
                case "--set" -> overrides.add(args[++i]);
                case "--autoClose" -> autoClose = Float.parseFloat(args[++i]);
                case "--screenshot" -> screenshot = args[++i];
                case "--screenshotAfter" -> screenshotAfter = Float.parseFloat(args[++i]);
                case "--forceWeather" -> forceWeather = args[++i]; // demo helper: CLEAR, RAIN, SNOW, ...
                case "--speed" -> speed = Integer.parseInt(args[++i]); // 0 pause, 1..6 presets
                // demo/verification helpers for cards and tabs:
                case "--selectAgent" -> selectAgent = Integer.parseInt(args[++i]);
                case "--selectBuilding" -> selectBuilding = Integer.parseInt(args[++i]);
                case "--summaryTab" -> summaryTab = Integer.parseInt(args[++i]);
                case "--infoTab" -> infoTab = Integer.parseInt(args[++i]);
                case "--detail" -> detail = Integer.parseInt(args[++i]); // 1 = detailed labeled rows instead of compact tiles
                case "--pinSummary" -> pinSummary = Integer.parseInt(args[++i]); // pin a summary metric caption by index
                case "--fly" -> flyMetric = Integer.parseInt(args[++i]); // open the history chart of the K-th summary metric of the current tab
                case "--order" -> demoOrders = args[++i]; // queue public works for the council: e.g. "SHOP,TREE" (client-side demo helper)
                // replay a chain of navigations through the same code the UI uses, e.g. "b106>row0>work>back>fwd":
                // bID building, aID person, rowK k-th row of an open people list, home/family/work/parent, back, fwd, esc, tabN
                case "--demoNav" -> demoNav = args[++i];
                case "--hover" -> demoHover = args[++i]; // frozen mouse position "X,Y" (screen pixels) for hover-state screenshots
                // panels expanded from the start: comma list of summary, card, legend (or "all") — by default all are collapsed
                case "--open" -> demoPanels = args[++i];
                default -> System.out.println("Unknown option: " + args[i]);
            }
        }
        Params params = ParamLoader.load(null, overrides);

        Lwjgl3ApplicationConfiguration cfg = new Lwjgl3ApplicationConfiguration();
        cfg.setTitle("Уезд — жизнь и хлеб (pass 1)");
        cfg.setWindowedMode(1440, 900);
        cfg.setResizable(true);
        cfg.useVsync(true);
        cfg.setForegroundFPS(60);
        cfg.setBackBufferConfig(8, 8, 8, 8, 16, 0, 0);

        new Lwjgl3Application(new SimApp(params, seed, fastForward, autoClose, screenshot, screenshotAfter, forceWeather,
                speed, selectAgent, selectBuilding, summaryTab, infoTab, detail, pinSummary, demoNav, demoHover,
                demoPanels, flyMetric, demoOrders), cfg);
    }
}
