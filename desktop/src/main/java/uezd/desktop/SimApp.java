package uezd.desktop;

import com.badlogic.gdx.ApplicationAdapter;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.InputAdapter;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.OrthographicCamera;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.PixmapIO;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.GlyphLayout;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.g2d.freetype.FreeTypeFontGenerator;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.badlogic.gdx.math.Matrix4;
import com.badlogic.gdx.utils.BufferUtils;
import com.badlogic.gdx.utils.ScreenUtils;
import uezd.core.Params;
import uezd.core.model.Agent;
import uezd.core.model.Blame;
import uezd.core.model.Building;
import uezd.core.model.FloatSeries;
import uezd.core.model.Household;
import uezd.core.model.Org;
import uezd.core.model.Task;
import uezd.core.model.TaskType;
import uezd.core.model.Weather;
import uezd.core.sim.DailySnapshot;
import uezd.core.sim.SimSpeed;
import uezd.core.sim.Simulation;

import java.io.File;
import java.util.Locale;

/**
 * Pass-1 top-down viewer in a soft "Material 3" pastel style: rounded elevated cards, chips in the top bar,
 * Roboto typography, weather icons and animated precipitation. The map light follows the simulated time of day
 * AND the weather: sunny day, rainy dusk, stormy gloom, snowy winter, indigo night with warm glowing windows.
 */
public final class SimApp extends ApplicationAdapter {
    /** Discrete "speed of life" presets (shared with the core, so labels and simulation time always match). */
    private static final SimSpeed[] SPEEDS = SimSpeed.values();
    private static final int SPEED_STOPS = SPEEDS.length;
    /** Simulation time budget per rendered frame, keeps the viewer at a steady 60 fps even at extreme speeds. */
    private static final double SIM_BUDGET_NANOS = 9_000_000.0;
    private static final String CYR = "АБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯабвгдеёжзийклмнопрстуфхцчшщъыьэюя№—…«»–•≥·−×±°←→↑↓‹›";

    // ---- Material 3 scheme, teal seed: cool near-white tonal surfaces, one vivid accent, no paper/brown tints
    private static final float[] SURFACE = {0.972f, 0.980f, 0.980f};             // #F8FAFA
    private static final float[] SURFACE_CONTAINER = {0.890f, 0.925f, 0.925f};   // #E3ECEC tonal tiles
    private static final float[] SURFACE_HIGH = {0.847f, 0.894f, 0.894f};        // #D8E4E4 chips and tab rest state
    private static final float[] INK = {0.090f, 0.114f, 0.114f};                 // #171D1D
    private static final float[] INK_SOFT = {0.271f, 0.325f, 0.325f};            // #455353
    private static final float[] PRIMARY = {0.000f, 0.420f, 0.443f};             // #006B71
    private static final float[] ON_PRIMARY = {1.000f, 1.000f, 1.000f};
    private static final float[] SECONDARY_CONTAINER = {0.812f, 0.914f, 0.918f}; // #CFE9EA tonal teal container
    private static final float[] ON_SECONDARY_CONTAINER = {0.043f, 0.180f, 0.184f};
    private static final float[] OUTLINE = {0.478f, 0.541f, 0.541f};             // #7A8A8A
    private static final float[] GOLD = {0.851f, 0.596f, 0.114f};                // #D9981D
    private static final float[] RATING_CONTAINER = {0.976f, 0.910f, 0.722f};    // warm chip of the town rating

    // ---- residents
    // Resident colours: deeper and more saturated than the paper tints so every dot reads on grass, sand and at dusk.
    private static final float[] COL_SLEEP = {0.435f, 0.388f, 0.851f};    // indigo
    private static final float[] COL_EAT = {0.941f, 0.678f, 0.180f};      // amber
    private static final float[] COL_FARM = {0.910f, 0.435f, 0.227f};     // terracotta
    private static final float[] COL_CASHIER = {0.184f, 0.498f, 0.878f};  // azure
    private static final float[] COL_BUY = {0.071f, 0.647f, 0.580f};      // teal
    private static final float[] COL_JOB = {0.647f, 0.310f, 0.839f};      // orchid
    private static final float[] COL_IDLE = {0.357f, 0.431f, 0.525f};     // steel slate (rests and strolls)
    private static final float[] COL_HUNGRY = {0.863f, 0.294f, 0.243f};   // signal red
    private static final float[] COL_RIOT = {0.720f, 0.090f, 0.180f};     // deep crimson: rioting on the square
    private static final float[] COL_LOVE = {0.86f, 0.25f, 0.42f};        // hearts of newlyweds on the map

    /** Daylight keyframes: hour, red, green, blue. */
    private static final double[][] LIGHT_KEYS = {
            {0.0, 0.25, 0.30, 0.50},
            {4.5, 0.26, 0.31, 0.51},
            {6.0, 0.86, 0.72, 0.68},
            {7.5, 1.00, 0.98, 0.93},
            {16.5, 1.00, 0.96, 0.90},
            {18.5, 1.00, 0.89, 0.79},
            {20.0, 0.72, 0.66, 0.80},
            {21.5, 0.34, 0.38, 0.62},
            {24.0, 0.25, 0.30, 0.50}
    };

    private final Params params;
    private final long seed;
    private final int fastForwardDays;
    private final float autoClose;
    private final String screenshotPath;
    private final float screenshotAfter;
    private final String forceWeather;
    private final int initialSpeed;
    private final int demoAgent, demoBuilding, demoSummaryTab, demoInfoTab, demoDetail, demoPinSummary;
    private int pendingPinSummary = -1;

    private Simulation sim;
    private ShapeRenderer shapes;
    private SpriteBatch batch;
    private BitmapFont font;
    private BitmapFont fontBold;
    private BitmapFont fontSmall;
    private BitmapFont fontMedium;
    private BitmapFont fontTitle;
    private BitmapFont fontName;
    private final GlyphLayout glyphs = new GlyphLayout();
    private final OrthographicCamera camera = new OrthographicCamera();
    private int projW = -1, projH = -1;

    private int w = 1440, h = 900, cellPx = 14;
    private static final double ZOOM_DEFAULT = 1.2, ZOOM_NEAR = 2.8;
    private double camX = 32, camY = 32, zoom = ZOOM_DEFAULT;
    private int speedIndex = 4;           // default: 1 day per second
    private int pauseRemember = 4;
    private double tickAcc = 0;
    private boolean throttled = false;    // sim could not keep up with the chosen preset
    /** Fraction of the current tick already elapsed, used to glide agents from prevX/prevY to x/y. */
    private double renderAlpha = 1.0;
    private boolean smoothPositions = false;
    private int selectedAgent = -1;
    private int selectedBuilding = -1;
    private int summaryTab = 0;          // 0 people, 1 town, 2 market
    private int infoTab = 0;             // tab of the selected resident / building card
    private static final String[] SUMMARY_TABS = {"Люди", "Город", "Рынок", "Нравы", "Всего"};
    private static final String[] SUMMARY_TAG_CAPTIONS = {"реалтайм-показатели — меняются каждый тик", "накопленные итоги за всё время",
            "жизнь городка: смута, общества, частные фирмы и праздники"};
    private static final String[] TABS_RESIDENT = {"Обзор", "Характер", "Быт"};
    private static final String[] TABS_HOUSE = {"Жильцы", "Дом"};
    private static final String[] TABS_SITE = {"Бригада", "Стройка"};
    private static final String[] TABS_WORK = {"Сотрудники", "Место"};
    private static final String[] TABS_AMENITY = {"Сведения"};
    private final float[] sumTabX = new float[6], sumTabW = new float[6];
    private float sumTabY = 0f;
    // chart wing beside the summary: opened by a summary tile/row (origin 1, slides out from the summary)
    // or by a card tile/row (origin 2, drops down from the top card); closed while chartFlyOpen is false
    private boolean chartFlyOpen = false;
    private int chartOrigin = 0;                // 1 = from the summary, 2 = from the info card
    private SeriesDef chartCardDef = null;      // series of a card-owned history (origin 2)
    private FloatSeries chartHist = null;       // its daily values
    private String chartCardLabel = null;       // metric label clicked in the card (to toggle the same chart)
    private String chartFlyLabel = null;        // summary metric whose chart is shown (origin 1)
    private float flyHdr = 0f;                  // extra header drop when the handle sits on the top edge
    private int flyN = 0;                       // number of daily points in the active series
    // grab handles (pill buttons in the middle of the edge a sheet slides out of)
    private float sumHandleX = 0f, sumHandleY = 0f, railHandleX = 0f, railHandleY = 0f;
    private float cardHandleX = 0f, cardHandleY = 0f;
    private float legendHandleX = 0f, legendHandleY = 0f;
    private boolean sumHandleHover = false, railHandleHover = false, cardHandleHover = false, legendHandleHover = false;
    private float chartFlyAnim = 0f;
    private boolean chartFlyCollapseHover = false;
    private int chartFlyHoverIdx = -1;
    private float flyCollapseX = 0f, flyCollapseY = 0f;
    private float flyPlotL = 0f, flyPlotR = 1f, flyPlotB = 0f, flyPlotT = 1f;
    private double flyMin = 0, flyMax = 1, flyMean = 0, flyTrueMin = 0, flyTrueMax = 0;
    private double[] flyVals = new double[0];
    private String flyTitle = "", flyValue = "—", flyStats = "", flyDelta = "", flyXStart = "", flyXEnd = "";
    private int flyDeltaKind = 0;
    private final String[] flyYLabels = new String[3];
    private SeriesDef flyDef = null;
    private int demoFlyIndex = -1;              // demo helper: open the chart of the K-th metric of the current tab
    private int demoCardFly = -1;               // demo helper: open the card chart of the K-th metric of the open card
    private String demoOrders = null;           // demo helper: comma-separated public works to queue at the start
    // uprava (the council): the player's panel for ordering public works
    private boolean upravaExpanded = false;
    private float upravaAnim = 0f;
    private boolean upravaCollapseHover = false, upravaPillHover = false, upravaToggleHover = false;
    private boolean upravaTaxMinusHover = false, upravaTaxPlusHover = false, upravaDoleHover = false, upravaFestHover = false;
    private float upravaFestX = 0f, upravaFestY = 0f;
    private static final float UPRAVA_FEST_W = 244f, UPRAVA_FEST_H = 28f;
    private int upravaOptHover = -1, upravaQueueHover = -1;
    private float upravaCollapseX = 0f, upravaCollapseY = 0f;
    private float upravaToggleX = 0f, upravaToggleY = 0f;
    private float upravaTaxMinusX = 0f, upravaTaxMinusY = 0f, upravaTaxPlusX = 0f, upravaTaxPlusY = 0f;
    private float upravaDoleX = 0f, upravaDoleY = 0f;
    private static final float UPRAVA_BTN_S = 26f, UPRAVA_DOLE_W = 252f, UPRAVA_DOLE_H = 28f;
    private final float[] upravaOptX = new float[5], upravaOptY = new float[5];
    private final Building.Type[] upravaQueueKinds = new Building.Type[5];
    private final int[] upravaQueueCounts = new int[5];
    private int upravaQueueKindsCount = 0;
    private final float[] upravaQueueX = new float[5], upravaQueueY = new float[5], upravaQueueW = new float[5], upravaQueueH = new float[5];
    private final float[] infoTabX = new float[3], infoTabW = new float[3];
    private float infoTabY = 0f;
    private int infoTabCount = 0;
    private String[] infoTabLabels = TABS_RESIDENT;
    private String infoBadgeText = "";
    private float infoBadgeX = 0f, infoBadgeY = 0f, infoBadgeW = 0f;
    private float[] infoBadgeBg = SURFACE_HIGH;

    // ---- chronicle ticker (bottom centre) and its rising sheet: latest news, the council's agenda, town rating
    private boolean chronExpanded = false;
    private float chronAnim = 0f;
    private boolean chronPillHover = false, chronCollapseHover = false;
    private float chronCollapseX = 0f, chronCollapseY = 0f;
    private static final float CHRON_W = 700f, CHRON_H = 470f;
    private static final int CHRON_ROWS = 9;
    private final float[] chronRowX = new float[CHRON_ROWS], chronRowY = new float[CHRON_ROWS],
            chronRowW = new float[CHRON_ROWS], chronRowH = new float[CHRON_ROWS];
    private int chronRowCount = 0;
    private int chronHoverRow = -1;
    private final java.util.ArrayList<Simulation.ChronicleEvent> chronShown = new java.util.ArrayList<>();
    // the ticker line: newest news, big news held a little longer (and flashed), or a piece of advice on idle days
    private String tickerKind = "", tickerText = "", tickerDate = "";
    private int tickerTier = 1;
    private long tickerSeq = -1;
    private float tickerSince = -100f;
    private boolean tickerAdvice = false;
    // map ping: a pulsing ring on the spot of a chronicle event the player clicked
    private double pingX = -1, pingY = -1;
    private float pingUntil = -10f;
    // map burst: a short ring where fresh big news happened (riots, festivals, goals, schools...)
    private long burstSeenSeq = -1;
    private double burstX = -1, burstY = -1;
    private float burstUntil = -10f;
    private float[] burstColor = {0.85f, 0.60f, 0.11f};
    // top-bar town rating chip (stars)
    private float ratingChipX = 0f, ratingChipW = 0f;
    private static final float RATING_PIP_R = 3.1f, RATING_PIP_STEP = 9.5f;
    // the town's year starts in March (the core's MONTH_LABEL order): month index = dayOfYear / 30
    private static final String[] MONTHS_SHORT = {"мар", "апр", "май", "июн", "июл", "авг", "сен", "окт", "ноя", "дек", "янв", "фев"};

    /**
     * One metric: in detailed mode it is a labeled row with a dotted leader; in compact mode a tile with a big
     * icon and value (residents also keep a few context rows beneath the tiles). Hover/click reveals its hint.
     */
    private static final class Metric {
        int icon;
        String labelText, rawValue, hint;
        String tileLabel;   // short label for a narrow compact-card tile, centred (falls back to labelText)
        String tileCaption; // short caption for a card tile under the value (falls back to labelText)
        String label, value;
        float x, labelX, y, labelEnd, valueStart, rightX;
        boolean leader;
        boolean navLink;   // clickable row in a resident's card ("Дом", "Семья", "Работа", "Родитель")
        // compact tile geometry (when compactTile is true)
        boolean compactTile;
        float tileX, tileY, tileW, tileH, tileIconX, tileIconY, tileTextX, tileTextY;
        String tileValue;
        int tileFontKind; // 0 = big value font, 1 = bold, 2 = small
        // optional label drawn inside the tile: either right-aligned beside the value or under it
        boolean tileShowLabel, tileLabelBelow;
        float tileLabelX, tileLabelY, tileLabelRight;
        float tileValueMax;
    }

    /** One tile of the collapsed summary rail (the slim sidebar shown instead of the full summary card). */
    private static final class RailItem {
        int icon, tab;
        String label, hint, value;
        float x, y, w, h, iconX, iconY, valueX, valueY, labelX, labelY;
        int fontKind;
    }

    private static final class Hit {
        final Metric metric;
        final float x, y, w, h;

        Hit(Metric metric, float x, float y, float w, float h) {
            this.metric = metric;
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }
    }

    private final java.util.ArrayList<Metric> summaryMetrics = new java.util.ArrayList<>();
    private final java.util.ArrayList<Metric> infoMetrics = new java.util.ArrayList<>();
    private final java.util.ArrayList<Metric> compactMetrics = new java.util.ArrayList<>();
    private final java.util.ArrayList<Hit> summaryHits = new java.util.ArrayList<>();
    private final java.util.ArrayList<Hit> infoHits = new java.util.ArrayList<>();
    private final java.util.ArrayList<Hit> compactHits = new java.util.ArrayList<>();
    private Metric compactActive = null;
    private String pinnedCompactLabel = null;
    private final java.util.ArrayList<RailItem> railItems = new java.util.ArrayList<>();

    // ---- collapsible panels: logical state + 0..1 animation progress (0 = short form, 1 = expanded)
    private boolean summaryExpanded = false;   // false: slim rail on the left; true: full summary card with tabs
    private boolean legendExpanded = false;    // false: small pill bottom-right; true: full legend card
    private boolean cardExpanded = false;      // false: compact info card; true: full card with tabs and lists
    private float summaryAnim = 0f, legendAnim = 0f, cardAnim = 0f;
    private float lastDt = 0.016f;
    // hover flags of the panel buttons and tabs
    private boolean sumCollapseHover = false, detailBtnHover = false, railBtnHover = false;
    private boolean legendCollapseHover = false, legendPillHover = false, cardToggleHover = false;
    private int sumTabHover = -1, infoTabHover = -1;
    private int railHover = -1;
    private float tipX = 0f, tipY = 0f;
    private String tipText = "";
    private String compactContext = "";        // default line under the compact card tiles
    private String compactCaption = "";        // what that line currently shows (hover hint, tooltip or context)
    private String demoPanels = null;
    // button geometry
    private float sumCollapseX, sumCollapseY, railExpandX, railExpandY, cardToggleX, cardToggleY, legendCollapseX, legendCollapseY;
    // summary section strip: tag ("СЕЙЧАС" / "ВСЕГО" / "ИСТОРИЯ") + explanation, divider between the tab groups
    private String sumTagText = "", sumTagHint = "";
    private float sumTagX, sumTagY, sumTagW, sumDividerX;

    /** One row of a people list ("Жильцы" / "Сотрудники" / "Бригада"): clickable when agentId >= 0. */
    private static final class PersonHit {
        final int agentId;      // -1 = a free seat (not clickable)
        final String left, detail;
        float x, y, w, h;

        PersonHit(int agentId, String left, String detail) {
            this.agentId = agentId;
            this.left = left;
            this.detail = detail;
        }
    }
    private final java.util.ArrayList<PersonHit> infoPeopleHits = new java.util.ArrayList<>();
    private int infoHoverAgent = -1;
    /** Person highlighted in a people list when arriving from their card (e.g. "Работа" -> workplace). */
    private int infoFocusAgent = -1;
    private boolean infoFocusInList = false;
    private String infoListNote = null;   // overflow row under a long list ("…и ещё N работников")
    private String infoListFoot = null;   // construction note under the brigade list
    private String infoListEmpty = null;  // placeholder when a list has no rows

    /** One step of the navigation history: what was selected, on which tab and which person was in focus. */
    private static final class NavEntry {
        final int agentId, buildingId, infoTab, focusAgent;

        NavEntry(int agentId, int buildingId, int infoTab, int focusAgent) {
            this.agentId = agentId;
            this.buildingId = buildingId;
            this.infoTab = infoTab;
            this.focusAgent = focusAgent;
        }
    }
    private final java.util.ArrayDeque<NavEntry> navBack = new java.util.ArrayDeque<>();
    private final java.util.ArrayDeque<NavEntry> navFwd = new java.util.ArrayDeque<>();
    private float navBackX, navFwdX, navBtnY;
    private static final float NAV_BTN_H = 28f, NAV_BTN_W = 28f;
    private boolean navHoverBack = false, navHoverFwd = false;
    private static final int NAV_HISTORY_LIMIT = 32;
    private String demoNav = null;
    private int demoHoverX = -1, demoHoverY = -1;   // --hover X,Y: frozen mouse position for hover-state screenshots
    private boolean detailMode = false;      // false: compact icon+value tiles; true: full labeled rows
    private boolean infoHasCaption = false;
    private boolean infoResident = false;
    private String pinnedSummaryLabel = null, pinnedInfoLabel = null;
    private Metric summaryActive = null, infoActive = null;
    private String summaryCaption = "", infoCaption = "";
    private float detailBtnX, detailBtnY, detailBtnW, detailBtnH = 24f;
    private String detailBtnText = "Подробнее";
    private final Matrix4 iconMatrix = new Matrix4();
    private final Matrix4 iconIdentity = new Matrix4();
    private BitmapFont fontValue;
    private boolean dragging = false;
    private boolean sliderDragging = false;
    private int speedHoverStop = -1;   // speed preset under the cursor on the vertical rail (preview)
    // double-click detection on the map: a single click opens the compact card, a double click the expanded one
    private float uiTime = 0f, lastClickTime = -10f;
    private int lastClickKind = 0, lastClickId = -1;
    private float lastDragX, lastDragY;
    private float elapsed = 0f;
    private int frameCount = 0;
    private boolean fontsLoaded = false;

    private float ambR = 1f, ambG = 1f, ambB = 1f;
    private float night = 0f;

    // top bar chips (laid out once per frame before the shapes pass)
    private static final int MAX_CHIPS = 6;
    private final float[] chipX = new float[MAX_CHIPS];
    private final float[] chipW = new float[MAX_CHIPS];
    private final String[] chipText = new String[MAX_CHIPS];
    private final int[] chipStyle = new int[MAX_CHIPS]; // 0 neutral, 1 weather, 2 secondary
    private int chipCount = 0;
    private float titleEndX = 160f;
    private boolean hintVisible = false;
    private float topHintX = 0f;
    private static final String HINT = "SPACE — пауза  1–7 — скорость  WASD — камера  колесо — зум  TAB — вкладка  L — вид  C — хроника  Backspace — назад";

    // ---- screen layout (up coordinates, y = 0 at the bottom):
    //   left, vertically centred   — the summary (collapsed rail or full sheet), sliding out of the left edge;
    //   right of the summary       — the history chart wing, the same height as the summary, following its width;
    //   top centre of the workspace — the resident / building card, dropping down from the top edge;
    //   right edge, vertically     — the speed rail;
    //   bottom corners             — control pills (uprava on the left, legend on the right) with sheets rising above them.
    private static final float PANEL_X = 16, PANEL_W = 560, PANEL_H = 620;   // expanded summary sheet
    private static final float RAIL_W = 196, RAIL_H = 600;                   // its collapsed rail form
    private static final float TOPBAR_H = 54;
    private static final float TAB_H = 28f;
    private static final float LEGEND_W = 330, LEGEND_H = 388;
    private static final float LEGEND_PILL_W = 196, UPRAVA_PILL_W = 150, PILL_H = 46f, CONTROLS_Y = 14f;
    private static final float SHEET_GAP = 10f;                              // gap between a bottom pill and its sheet
    private static final float CARD_W = 500, CARD_COMPACT_H = 160f, CARD_H = 440f, CARD_MIN_H = 196f, CARD_TOP_GAP = 16f;
    // the expanded card hugs its content: current animated height and the height the open tab needs
    private float cardHNow = CARD_H, cardHTarget = CARD_H;
    private float infoContentBottom = 0f;       // lowest text baseline used by the current card tab
    private boolean chartRestoreCard = false;   // a chart opened from the expanded card folds it; closing restores it
    private static final float CHART_W = 500, CHART_GAP = 16f;               // the chart wing beside the summary (room for the rail's handle)
    private static final float RIGHT_RAIL = 104f;                            // strip kept free for the vertical speed rail
    private static final float BTN = 34f;          // small round buttons (card history arrows)
    private static final float HANDLE_LONG = 92f, HANDLE_SHORT = 26f;        // pill-shaped grab handles of the sheets
    /** Map key labels, drawn in a 3-column grid under the residents' colours (icons use the same index). */
    private static final String[] MAP_LEGEND_LABELS = {
            "дом", "ферма", "лавка",
            "школа", "управа", "больница",
            "стройка", "улица", "площадь",
            "ручей", "тропа", "клумба",
            "фонарь", "дерево"
    };
    private static final float CARD_R = 20;
    // vertical speed rail on the right edge, tucked under the top bar (leaves the bottom-right corner to the legend)
    private static final float SPEED_W = 92f, SPEED_H = 436f;

    // ---- metric icons (small vector pictograms in front of every stat row)
    private static final int IC_PEOPLE = 0, IC_CHILD = 1, IC_WORK = 2, IC_ID = 3, IC_CAP = 4, IC_BOWL = 5, IC_SMILE = 6,
            IC_HEART = 7, IC_SHIELD = 8, IC_FLAME = 9, IC_FROWN = 10, IC_THERMO = 11, IC_PLUS = 12, IC_HOUSE = 13,
            IC_HOUSE_DOT = 14, IC_HAMMER = 15, IC_HOUSE_CHECK = 16, IC_HOMELESS = 17, IC_DOOR_OUT = 18,
            IC_FAMILY = 19, IC_BABY = 20, IC_TOMB = 21, IC_COIN = 22, IC_RECEIPT = 23, IC_HOUSE_COIN = 24,
            IC_HOUSE_WARN = 25, IC_BREAD = 26, IC_STORE = 27, IC_CRATE = 28, IC_PURSE = 29, IC_QUEUE = 30,
            IC_BAG_EMPTY = 31, IC_SHELF_EMPTY = 32, IC_WHEAT = 33, IC_SPOIL = 34, IC_CART = 35, IC_BOLT = 36,
            IC_CLOCK = 37, IC_SUN = 38, IC_MOON = 39, IC_BOOK = 40, IC_BULB = 41, IC_TARGET = 42, IC_CHAT = 43,
            IC_WAVE = 44, IC_SWIRL = 45, IC_SCALES = 46, IC_LIST = 47, IC_COLUMN = 48, IC_POINTER = 49,
            IC_MAGNIFIER = 50, IC_TOOL = 51, IC_MEGAPHONE = 52, IC_NOTE = 53, IC_TAG = 54, IC_PARENT = 55,
            IC_CHECK = 56, IC_INFO = 57, IC_PERSON = 58, IC_BASKET = 59, IC_LEAF = 60;
    private static final float[] IC_INK = {0.20f, 0.28f, 0.29f};
    private static final float[] IC_GOLD = {0.80f, 0.60f, 0.24f};
    private static final float[] IC_RED = {0.78f, 0.37f, 0.32f};
    private static final float[] IC_GREEN = {0.45f, 0.62f, 0.46f};
    private static final float[] IC_BLUE = {0.43f, 0.57f, 0.73f};
    private static final float[] IC_SAND = {0.86f, 0.75f, 0.59f};
    private static final float[] IC_CREAM = {0.965f, 0.94f, 0.90f};
    private static final float[] IC_LIGHT_GOLD = {0.95f, 0.82f, 0.46f};
    /** Colour used for "cut-out" details inside icons (matches the background behind the icon). */
    private float[] iconCut = SURFACE;

    public SimApp(Params params, long seed, int fastForwardDays, float autoClose, String screenshotPath,
                  float screenshotAfter, String forceWeather, int initialSpeed,
                  int demoAgent, int demoBuilding, int demoSummaryTab, int demoInfoTab,
                  int demoDetail, int demoPinSummary, String demoNav, String demoHover,
                  String demoPanels, int demoFlyIndex, String demoOrders) {
        this.params = params;
        this.demoNav = demoNav;
        this.demoPanels = demoPanels;
        this.demoFlyIndex = demoFlyIndex;
        this.demoOrders = demoOrders;
        if (demoHover != null && demoHover.contains(",")) {
            try {
                String[] xy = demoHover.split(",");
                demoHoverX = Integer.parseInt(xy[0].trim());
                demoHoverY = Integer.parseInt(xy[1].trim());
            } catch (NumberFormatException e) {
                System.out.println("Bad --hover value: " + demoHover);
            }
        }
        this.seed = seed;
        this.fastForwardDays = fastForwardDays;
        this.autoClose = autoClose;
        this.screenshotPath = screenshotPath;
        this.screenshotAfter = screenshotAfter;
        this.forceWeather = forceWeather;
        this.initialSpeed = Math.max(0, Math.min(SPEED_STOPS - 1, initialSpeed));
        this.demoAgent = demoAgent;
        this.demoBuilding = demoBuilding;
        this.demoSummaryTab = demoSummaryTab;
        this.demoInfoTab = demoInfoTab;
        this.demoDetail = demoDetail;
        this.demoPinSummary = demoPinSummary;
        this.pendingPinSummary = demoPinSummary;
    }

    @Override
    public void create() {
        speedIndex = initialSpeed;
        pauseRemember = initialSpeed == 0 ? 4 : initialSpeed;
        sim = new Simulation(params, seed);
        if (fastForwardDays > 0) sim.runDays(fastForwardDays);
        registerSeries();
        if (demoOrders != null) {
            for (String k : demoOrders.split(",")) {
                try {
                    sim.orderBuild(Building.Type.valueOf(k.trim().toUpperCase()));
                } catch (IllegalArgumentException e) {
                    System.out.println("[Uezd] unknown order kind: " + k);
                }
            }
        }
        if (forceWeather != null) {
            try {
                sim.weather = Weather.valueOf(forceWeather.trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                System.out.println("Unknown weather: " + forceWeather);
            }
        }
        camX = sim.mapSize / 2.0;
        camY = sim.mapSize / 2.0;
        summaryTab = Math.max(0, Math.min(SUMMARY_TABS.length - 1, demoSummaryTab));
        if (demoBuilding >= 0 && demoBuilding < sim.buildings.size()) {
            selectedBuilding = demoBuilding;
            selectedAgent = -1;
        } else if (demoAgent >= 0 && demoAgent < sim.agents.size() && sim.agents.get(demoAgent).alive) {
            selectedAgent = demoAgent;
            selectedBuilding = -1;
        }
        infoTab = Math.max(0, demoInfoTab);
        detailMode = demoDetail != 0;
        if (demoPanels != null) {
            for (String tok : demoPanels.split(",")) {
                switch (tok.trim().toLowerCase()) {
                    case "summary", "s" -> { summaryExpanded = true; summaryAnim = 1f; }
                    case "card", "c" -> { cardExpanded = true; cardAnim = 1f; }
                    case "legend", "l" -> { legendExpanded = true; legendAnim = 1f; }
                    case "uprava", "u" -> { upravaExpanded = true; upravaAnim = 1f; }
                    case "chronicle", "chron", "h" -> { chronExpanded = true; chronAnim = 1f; }
                    case "near", "close" -> zoom = 2.6;   // demo/screenshot helper: close-up of the town centre
                    case "all", "a" -> {
                        summaryExpanded = legendExpanded = cardExpanded = true;
                        summaryAnim = legendAnim = cardAnim = 1f;
                    }
                    case "", "none" -> { }
                    default -> System.out.println("[Uezd] unknown panel: " + tok);
                }
            }
        }

        shapes = new ShapeRenderer();
        batch = new SpriteBatch();
        loadFonts();

        Gdx.input.setInputProcessor(new InputAdapter() {
            @Override
            public boolean scrolled(float amountX, float amountY) {
                zoomAt(Gdx.input.getX(), Gdx.input.getY(), amountY);
                return true;
            }

            @Override
            public boolean touchDown(int screenX, int screenY, int pointer, int button) {
                if (button == Input.Buttons.BACK) { goBack(); return true; }
                if (button == Input.Buttons.FORWARD) { goForward(); return true; }
                if (button == Input.Buttons.LEFT) {
                    // speed rail first: it sits on top of the map along the right edge
                    int syUp = Gdx.graphics.getHeight() - screenY;
                    if (screenX >= speedX() - 8f && screenX <= speedX() + SPEED_W + 8f
                            && syUp >= speedY() - 8f && syUp <= speedY() + SPEED_H + 8f) {
                        sliderDragging = true;
                        setSpeedFromY(syUp);
                        return true;
                    }
                    if (handleHudClick(screenX, syUp)) return true;
                    selectAt(screenX, screenY);
                    return true;
                }
                if (button == Input.Buttons.RIGHT || button == Input.Buttons.MIDDLE) {
                    dragging = true;
                    lastDragX = screenX;
                    lastDragY = screenY;
                    return true;
                }
                return false;
            }

            @Override
            public boolean touchDragged(int screenX, int screenY, int pointer) {
                if (sliderDragging) {
                    setSpeedFromY(Gdx.graphics.getHeight() - screenY);
                    return true;
                }
                if (dragging) {
                    double ppc = cellPx * zoom;
                    camX -= (screenX - lastDragX) / ppc;
                    camY += (screenY - lastDragY) / ppc;
                    clampCamera();
                    lastDragX = screenX;
                    lastDragY = screenY;
                    return true;
                }
                return false;
            }

            @Override
            public boolean touchUp(int screenX, int screenY, int pointer, int button) {
                dragging = false;
                sliderDragging = false;
                return true;
            }
        });
        if (demoNav != null && !demoNav.isEmpty()) runDemoNav(demoNav);
    }

    /** Demo/self-check helper: replays a chain of navigations through the same methods the UI uses. */
    private void runDemoNav(String spec) {
        for (String raw : spec.split(">")) {
            String tok = raw.trim();
            if (tok.isEmpty()) continue;
            String result = "ok";
            if (tok.equals("osum")) {
                summaryExpanded = true;                    // same as clicking the rail: starts the morph animation
            } else if (tok.equals("csum")) {
                summaryExpanded = false;
            } else if (tok.equals("ocard")) {
                cardExpanded = true;
            } else if (tok.equals("ccard")) {
                cardExpanded = false;
            } else if (tok.equals("oleg")) {
                legendExpanded = true;
            } else if (tok.equals("cleg")) {
                legendExpanded = false;
            } else if (tok.equals("back")) {
                if (!goBack()) result = "no history";
            } else if (tok.equals("fwd")) {
                if (!goForward()) result = "no history";
            } else if (tok.equals("esc")) {
                if (infoCardVisible()) {
                    pushCurrent(-1);
                    selectedAgent = -1; selectedBuilding = -1; infoFocusAgent = -1;
                    pinnedSummaryLabel = null; pinnedInfoLabel = null; pinnedCompactLabel = null;
                }
            } else if (tok.equals("home") || tok.equals("family") || tok.equals("work") || tok.equals("parent")) {
                String label = switch (tok) {
                    case "home" -> "Дом";
                    case "family" -> "Семья";
                    case "work" -> "Работа";
                    default -> "Родитель";
                };
                if (!residentSelected()) {
                    result = "no resident selected";
                } else {
                    Agent a = sim.agents.get(selectedAgent);
                    Building target = residentNavTarget(a, label);
                    if (target != null) navigateToBuilding(target.id, a.id);
                    else {
                        int pid = residentNavParentId(a, label);
                        if (pid >= 0) navigateToAgent(pid, -1);
                        else result = "no target";
                    }
                }
            } else if (tok.startsWith("row")) {
                int k = Integer.parseInt(tok.substring(3));
                result = "no people list";
                if (!residentSelected() && infoCardVisible() && infoTab == 0) {
                    Building b = sim.buildings.get(selectedBuilding);
                    Org org = b.orgId >= 0 && b.orgId < sim.orgs.size() ? sim.orgs.get(b.orgId) : null;
                    buildPeopleRows(b, org);
                    for (PersonHit ph : infoPeopleHits) {
                        if (ph.agentId < 0) continue;
                        if (k == 0) { navigateToAgent(ph.agentId, ph.agentId); result = "ok"; break; }
                        k--;
                    }
                }
            } else if (tok.startsWith("b")) {
                navigateToBuilding(Integer.parseInt(tok.substring(1)), -1);
            } else if (tok.startsWith("a")) {
                navigateToAgent(Integer.parseInt(tok.substring(1)), -1);
            } else if (tok.startsWith("tab")) {
                infoTab = Integer.parseInt(tok.substring(3));
            } else if (tok.startsWith("flyc")) {
                demoCardFly = Integer.parseInt(tok.substring(4));   // demo: open the chart of the K-th card metric
            } else {
                result = "unknown token";
            }
            System.out.println("[Uezd] nav " + tok + ": " + result + " -> " + navState());
        }
    }

    private String navState() {
        String sel;
        if (residentSelected()) sel = "agent=" + selectedAgent + " (" + sim.agents.get(selectedAgent).name + ")";
        else if (infoCardVisible()) sel = "building=" + selectedBuilding + " (" + buildingTitle(sim.buildings.get(selectedBuilding)) + ")";
        else sel = "none";
        return sel + " tab=" + infoTab + " focus=" + infoFocusAgent + " back=" + navBack.size() + " fwd=" + navFwd.size();
    }

    // =====================================================================
    // Typography: Roboto from resources (with system fallbacks)
    // =====================================================================

    private void loadFonts() {
        boolean hasPair = Gdx.files.classpath("fonts/GolosText.ttf").exists() && Gdx.files.classpath("fonts/Forum.ttf").exists();
        if (hasPair) {
            // body: Golos Text (modern Russian sans); display: Forum (classic town-chronicle serif)
            String body = "classpath:fonts/GolosText.ttf";
            String display = "classpath:fonts/Forum.ttf";
            fontSmall = generateFont(body, 15, 0f);
            fontMedium = generateFont(body, 15, 0.42f);
            font = generateFont(body, 17, 0f);
            fontBold = generateFont(body, 18, 0.80f);
            fontValue = generateFont(body, 21, 0.80f);
            fontTitle = generateFont(display, 29, 0.30f);     // only the «УЕЗД» wordmark keeps the antique serif
            fontName = generateFont(body, 20, 0.74f);         // all HUD headings are modern sans (Golos Text) now
            fontsLoaded = true;
            return;
        }
        String regular = findFont("C:/Windows/Fonts/segoeui.ttf", "C:/Windows/Fonts/arial.ttf", "C:/Windows/Fonts/tahoma.ttf",
                "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf");
        String bold = findFont("C:/Windows/Fonts/segoeuib.ttf", "C:/Windows/Fonts/arialbd.ttf", "C:/Windows/Fonts/tahomabd.ttf",
                "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf");
        if (regular == null) {
            font = new BitmapFont();
            fontSmall = new BitmapFont();
            fontMedium = fontSmall;
            fontBold = font;
            fontValue = font;
            fontTitle = font;
            fontName = font;
            font.getData().setScale(0.8f);
            fontSmall.getData().setScale(0.7f);
            return;
        }
        if (bold == null) bold = regular;
        fontSmall = generateFont(regular, 15, 0f);
        fontMedium = generateFont(bold, 14, 0f);
        font = generateFont(regular, 17, 0f);
        fontBold = generateFont(bold, 18, 0f);
        fontTitle = generateFont(bold, 25, 0f);
        fontName = fontBold;
        fontsLoaded = true;
    }

    private static BitmapFont generateFont(String path, int size, float boldness) {
        var fh = path.startsWith("classpath:") ? Gdx.files.classpath(path.substring("classpath:".length())) : Gdx.files.absolute(path);
        FreeTypeFontGenerator gen = new FreeTypeFontGenerator(fh);
        try {
            FreeTypeFontGenerator.FreeTypeFontParameter fp = new FreeTypeFontGenerator.FreeTypeFontParameter();
            fp.size = size;
            fp.characters = FreeTypeFontGenerator.DEFAULT_CHARS + CYR;
            fp.minFilter = Texture.TextureFilter.Linear;
            fp.magFilter = Texture.TextureFilter.Linear;
            fp.color = com.badlogic.gdx.graphics.Color.WHITE;
            if (boldness > 0) {
                fp.borderWidth = boldness;
                fp.borderColor = com.badlogic.gdx.graphics.Color.WHITE;
            }
            return gen.generateFont(fp);
        } finally {
            gen.dispose();
        }
    }

    private static String findFont(String... candidates) {
        for (String c : candidates) if (new File(c).isFile()) return c;
        return null;
    }

    // =====================================================================
    // Input
    // =====================================================================

    private void handleKeys(float dt) {
        if (Gdx.input.isKeyJustPressed(Input.Keys.SPACE)) {
            if (speedIndex == 0) setSpeed(pauseRemember);
            else { pauseRemember = speedIndex; setSpeed(0); }
        }
        if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_1)) setSpeed(1);
        if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_2)) setSpeed(2);
        if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_3)) setSpeed(3);
        if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_4)) setSpeed(4);
        if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_5)) setSpeed(5);
        if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_6)) setSpeed(6);
        if (Gdx.input.isKeyJustPressed(Input.Keys.NUM_7)) setSpeed(7);
        boolean alt = Gdx.input.isKeyPressed(Input.Keys.ALT_LEFT) || Gdx.input.isKeyPressed(Input.Keys.ALT_RIGHT);
        // browser-style history: Backspace / Alt+← back, Alt+→ or Shift+Backspace forward
        if ((alt && Gdx.input.isKeyJustPressed(Input.Keys.LEFT))
                || (!alt && Gdx.input.isKeyJustPressed(Input.Keys.BACKSPACE))) {
            goBack();
        }
        if ((alt && Gdx.input.isKeyJustPressed(Input.Keys.RIGHT))
                || (alt && Gdx.input.isKeyJustPressed(Input.Keys.BACKSPACE))) {
            goForward();
        }
        if (Gdx.input.isKeyJustPressed(Input.Keys.ESCAPE)) {
            if (chartFlyOpen || chartFlyVisible()) {
                closeChart(); // the chart wing is the topmost layer: Esc closes it first
            } else if (infoCardVisible()) {
                pushCurrent(-1); // the closed card stays one step back in history
                selectedAgent = -1; selectedBuilding = -1; infoFocusAgent = -1;
            }
            pinnedSummaryLabel = null; pinnedInfoLabel = null; pinnedCompactLabel = null;
        }
        if (Gdx.input.isKeyJustPressed(Input.Keys.TAB)) {
            // TAB always works on what is open: the card first, otherwise the summary (expanding it if collapsed)
            if (infoCardVisible()) {
                if (!cardExpanded) {
                    if (chartFlyOpen && chartOrigin == 2) closeChart();   // expanding the card folds its chart away
                    cardExpanded = true; pinnedInfoLabel = null; pinnedCompactLabel = null;
                } else { infoTab = (infoTab + 1) % Math.max(1, infoTabCount); pinnedInfoLabel = null; pinnedCompactLabel = null; }
            } else if (!summaryExpanded) {
                summaryExpanded = true;
            } else {
                summaryTab = (summaryTab + 1) % SUMMARY_TABS.length;
                pinnedSummaryLabel = null;
            }
        }
        if (Gdx.input.isKeyJustPressed(Input.Keys.L)) toggleDetail();
        if (Gdx.input.isKeyJustPressed(Input.Keys.C)) {
            chronExpanded = !chronExpanded;
            if (chronExpanded) { upravaExpanded = false; legendExpanded = false; }
        }

        double pan = 22.0 * dt * Math.max(0.6, zoom);
        if (!alt) {
            if (Gdx.input.isKeyPressed(Input.Keys.A) || Gdx.input.isKeyPressed(Input.Keys.LEFT)) camX -= pan;
            if (Gdx.input.isKeyPressed(Input.Keys.D) || Gdx.input.isKeyPressed(Input.Keys.RIGHT)) camX += pan;
        }
        if (Gdx.input.isKeyPressed(Input.Keys.W) || Gdx.input.isKeyPressed(Input.Keys.UP)) camY += pan;
        if (Gdx.input.isKeyPressed(Input.Keys.S) || Gdx.input.isKeyPressed(Input.Keys.DOWN)) camY -= pan;
        if (Gdx.input.isKeyJustPressed(Input.Keys.F)) {
            zoom = Math.abs(zoom - ZOOM_DEFAULT) > 1e-6 ? ZOOM_DEFAULT : ZOOM_NEAR;
            clampCamera();
        }
        clampCamera();
    }

    private void clampCamera() {
        camX = Math.max(-4, Math.min(sim.mapSize + 4, camX));
        camY = Math.max(-4, Math.min(sim.mapSize + 4, camY));
        zoom = Math.max(0.6, Math.min(6.0, zoom));
    }

    /** Picks the speed preset whose stop on the vertical rail is nearest to the touched height. */
    private void setSpeedFromY(float screenYUp) {
        int best = 0;
        double bestD = Double.MAX_VALUE;
        for (int i = 0; i < SPEED_STOPS; i++) {
            double d = Math.abs(screenYUp - speedStopY(i));
            if (d < bestD) { bestD = d; best = i; }
        }
        setSpeed(best);
    }

    private void setSpeed(int index) {
        speedIndex = Math.max(0, Math.min(SPEED_STOPS - 1, index));
        if (speedIndex != 0) pauseRemember = speedIndex;
        // keep the sub-tick phase (no visual snap when changing speed), but never carry a backlog into a slow preset
        if (tickAcc >= 1.0 || tickAcc < 0.0) tickAcc = 0.0;
        throttled = false;
    }

    /** Smooth (interpolated) position of an agent: prevX/prevY -> x/y over the elapsed fraction of the tick. */
    private double smoothX(Agent a) {
        return smoothPositions ? a.prevX + (a.x - a.prevX) * renderAlpha : a.x;
    }

    private double smoothY(Agent a) {
        return smoothPositions ? a.prevY + (a.y - a.prevY) * renderAlpha : a.y;
    }

    private void zoomAt(int mx, int myDown, float amountY) {
        w = Gdx.graphics.getWidth();
        h = Gdx.graphics.getHeight();
        cellPx = Math.max(3, Math.min(w, h) / sim.mapSize);
        double wx = toCellX(mx);
        double wy = toCellY(h - myDown);
        double factor = amountY > 0 ? 0.87 : 1.15;
        zoom = Math.max(0.6, Math.min(6.0, zoom * factor));
        camX = wx - (mx - w * 0.5) / (cellPx * zoom);
        camY = wy - ((h - myDown) - h * 0.5) / (cellPx * zoom);
        clampCamera();
    }

    /** Generous hit zone of a grab handle: 6 px of slop on every side so the pills are easy to grab. */
    private boolean overHandle(float mx, float my, float hx, float hy, float hw, float hh) {
        return inRect(mx, my, hx - 6f, hy - 6f, hw + 12f, hh + 12f);
    }

    /** Tabs, panel buttons and HUD panels capture clicks, so the map behind a card is never selected by accident. */
    private boolean handleHudClick(float mx, float myUp) {
        boolean sheetC = cardSheetVisible();
        // ---- chart wing: its grab handle closes it, the wing itself blocks the map underneath
        if (chartFlyVisible() && chartOrigin != 0) {
            boolean cardSrc = chartOrigin == 2;
            if (cardSrc ? overHandle(mx, myUp, flyCollapseX, flyCollapseY, HANDLE_LONG, HANDLE_SHORT)
                    : overHandle(mx, myUp, flyCollapseX, flyCollapseY, HANDLE_SHORT, HANDLE_LONG)) { closeChart(); return true; }
            if (inRect(mx, myUp, chartXNow(), chartYNow(), CHART_W, chartHNow())) return true;
        }
        // ---- uprava (the council, bottom-left): the pill toggles the control deck; inside it the controls act
        boolean overUpravaPill = inRect(mx, myUp, upravaPillX(), upravaPillY(), UPRAVA_PILL_W, PILL_H);
        if (upravaSheetVisible()) {
            if (overHandle(mx, myUp, upravaCollapseX, upravaCollapseY, HANDLE_LONG, HANDLE_SHORT)) { upravaExpanded = false; return true; }
            if (inRect(mx, myUp, upravaToggleX, upravaToggleY, UPRAVA_TOGGLE_W, UPRAVA_TOGGLE_H)) { sim.autoBuild = !sim.autoBuild; return true; }
            // policy row: income tax −/+ and the player's bread dole
            if (inRect(mx, myUp, upravaTaxMinusX, upravaTaxMinusY, UPRAVA_BTN_S, UPRAVA_BTN_S)) { sim.setTaxRate(sim.taxRate() - 0.01); return true; }
            if (inRect(mx, myUp, upravaTaxPlusX, upravaTaxPlusY, UPRAVA_BTN_S, UPRAVA_BTN_S)) { sim.setTaxRate(sim.taxRate() + 0.01); return true; }
            if (inRect(mx, myUp, upravaDoleX, upravaDoleY, UPRAVA_DOLE_W, UPRAVA_DOLE_H)) { sim.distributeBreadDole(); return true; }
            if (inRect(mx, myUp, upravaFestX, upravaFestY, UPRAVA_FEST_W, UPRAVA_FEST_H)) { sim.holdFestival(); return true; }
            for (int i = 0; i < UPRAVA_KINDS.length; i++) {
                if (inRect(mx, myUp, upravaOptX[i], upravaOptY[i], UPRAVA_OPT_W, UPRAVA_OPT_H)) { sim.orderBuild(UPRAVA_KINDS[i]); return true; }
            }
            for (int i = 0; i < upravaQueueKindsCount; i++) {
                if (inRect(mx, myUp, upravaQueueX[i], upravaQueueY[i], upravaQueueW[i], upravaQueueH[i])) { sim.cancelOrder(upravaQueueKinds[i]); return true; }
            }
            if (inRect(mx, myUp, upravaXNow(), upravaY(), UPRAVA_W, UPRAVA_H)) return true;
        }
        if (overUpravaPill) { upravaExpanded = !upravaExpanded; if (upravaExpanded) chronExpanded = false; return true; }
        // ---- selected resident / building: handle (expand / collapse), history arrows, tabs, rows / tiles
        if (cardShown()) {
            if (overHandle(mx, myUp, cardHandleX, cardHandleY, HANDLE_LONG, HANDLE_SHORT)) {
                if (chartFlyOpen && chartOrigin == 2) { closeChart(); cardExpanded = true; }   // expand card, fold chart
                else cardExpanded = !cardExpanded;
                pinnedInfoLabel = null; pinnedCompactLabel = null;
                return true;
            }
            if (inRect(mx, myUp, navBackX, navBtnY, NAV_BTN_W, NAV_BTN_H)) { if (!navBack.isEmpty()) goBack(); return true; }
            if (inRect(mx, myUp, navFwdX, navBtnY, NAV_BTN_W, NAV_BTN_H)) { if (!navFwd.isEmpty()) goForward(); return true; }
            if (sheetC) {
                if (infoTabCount > 0 && myUp >= infoTabY && myUp <= infoTabY + TAB_H) {
                    for (int i = 0; i < infoTabCount; i++) {
                        if (mx >= infoTabX[i] && mx <= infoTabX[i] + infoTabW[i]) {
                            if (infoTab != i) { infoTab = i; pinnedInfoLabel = null; pinnedCompactLabel = null; }
                            return true;
                        }
                    }
                }
                for (int i = 0; i < infoHits.size(); i++) {
                    Hit h = infoHits.get(i);
                    if (inRect(mx, myUp, h.x, h.y, h.w, h.h)) {
                        String k = h.metric.labelText;
                        if (residentSelected()) {
                            Agent a = sim.agents.get(selectedAgent);
                            Building target = residentNavTarget(a, k);
                            if (target != null) {
                                // e.g. "Работа": open the workplace with this resident focused in its staff list
                                navigateToBuilding(target.id, a.id);
                                return true;
                            }
                            int pid = residentNavParentId(a, k);
                            if (pid >= 0) { navigateToAgent(pid, -1); return true; }
                        }
                        pinnedInfoLabel = k.equals(pinnedInfoLabel) ? null : k;
                        if (chartFlyOpen && chartOrigin == 2 && k.equals(chartCardLabel)) closeChart();
                        else openChartFromCard(k);   // figures without a history simply keep the hint pinned
                        return true;
                    }
                }
                for (int i = 0; i < infoPeopleHits.size(); i++) {
                    PersonHit ph = infoPeopleHits.get(i);
                    if (ph.agentId >= 0 && inRect(mx, myUp, ph.x, ph.y, ph.w, ph.h)) {
                        // focus the resident: their card opens, the map highlights them, their home and family;
                        // the list we came from remembers this person so "Назад" highlights their row again
                        navigateToAgent(ph.agentId, ph.agentId);
                        return true;
                    }
                }
            } else {
                for (int i = 0; i < compactHits.size(); i++) {
                    Hit h = compactHits.get(i);
                    if (inRect(mx, myUp, h.x, h.y, h.w, h.h)) {
                        String k = h.metric.labelText;
                        pinnedCompactLabel = k.equals(pinnedCompactLabel) ? null : k;
                        if (chartFlyOpen && chartOrigin == 2 && k.equals(chartCardLabel)) closeChart();
                        else openChartFromCard(k);
                        return true;
                    }
                }
            }
        }
        // ---- summary: the sheet (handle, view toggle, tabs, figures) or the collapsed rail
        if (summarySheetVisible()) {
            if (overHandle(mx, myUp, sumHandleX, sumHandleY, HANDLE_SHORT, HANDLE_LONG)) {
                summaryExpanded = false;
                pinnedSummaryLabel = null;
                if (chartOrigin == 1) closeChart();
                return true;
            }
            if (inRect(mx, myUp, detailBtnX, detailBtnY, detailBtnW, detailBtnH)) { toggleDetail(); return true; }
            if (myUp >= sumTabY && myUp <= sumTabY + TAB_H) {
                for (int i = 0; i < SUMMARY_TABS.length; i++) {
                    if (mx >= sumTabX[i] && mx <= sumTabX[i] + sumTabW[i]) {
                        if (summaryTab != i) {
                            summaryTab = i;
                            pinnedSummaryLabel = null;
                            if (chartOrigin == 1) closeChart();
                        }
                        return true;
                    }
                }
            }
            for (int i = 0; i < summaryHits.size(); i++) {
                Hit h = summaryHits.get(i);
                if (inRect(mx, myUp, h.x, h.y, h.w, h.h)) {
                    // a click pins the hint and opens the history chart of this figure right beside the summary
                    String k = h.metric.labelText;
                    pinnedSummaryLabel = k.equals(pinnedSummaryLabel) ? null : k;
                    if (chartFlyOpen && chartOrigin == 1 && k.equals(chartFlyLabel)) closeChart();
                    else openChartFromSummary(k);
                    return true;
                }
            }
        } else {
            if (overHandle(mx, myUp, railHandleX, railHandleY, HANDLE_SHORT, HANDLE_LONG)) {
                summaryExpanded = true;      // the rail expands only by its handle
                return true;
            }
            for (int i = 0; i < railItems.size(); i++) {
                RailItem it = railItems.get(i);
                if (inRect(mx, myUp, it.x, it.y, it.w, it.h)) {
                    // a rail tile opens the chart beside the rail; the summary itself stays collapsed
                    String k = railSeriesLabel(it.label);
                    if (chartFlyOpen && chartOrigin == 1 && k.equals(chartFlyLabel)) closeChart();
                    else openChartFromSummary(k);
                    return true;
                }
            }
        }
        // ---- legend (bottom-right): the pill toggles the sheet rising above it, the sheet's top-edge handle lowers it
        if (legendSheetVisible() && overHandle(mx, myUp, legendHandleX, legendHandleY, HANDLE_LONG, HANDLE_SHORT)) {
            legendExpanded = false;
            return true;
        }
        if (inRect(mx, myUp, legendPillX(), legendPillY(), LEGEND_PILL_W, PILL_H)) {
            legendExpanded = !legendExpanded;
            if (legendExpanded) chronExpanded = false;
            return true;
        }
        // ---- chronicle ticker (bottom centre): the pill toggles the sheet; a click on a news row jumps to its place
        if (chronSheetVisible() && overHandle(mx, myUp, chronCollapseX, chronCollapseY, HANDLE_LONG, HANDLE_SHORT)) {
            chronExpanded = false;
            return true;
        }
        if (inRect(mx, myUp, chronPillX(), chronPillY(), chronPillW(), PILL_H)) {
            chronExpanded = !chronExpanded;
            if (chronExpanded) { upravaExpanded = false; legendExpanded = false; }
            return true;
        }
        if (chronSheetVisible()) {
            for (int i = 0; i < chronRowCount; i++) {
                if (inRect(mx, myUp, chronRowX[i], chronRowY[i], chronRowW[i], chronRowH[i])) {
                    focusOnEvent(chronShown.get(i));
                    return true;
                }
            }
            if (inRect(mx, myUp, chronXNow(), chronYNow(), CHRON_W, CHRON_H)) return true;
        }
        if (myUp >= h - TOPBAR_H) return true;
        // ---- the rest of the HUD only swallows the click, the map behind it is never selected by accident
        boolean overSummary = summarySheetVisible()
                ? inRect(mx, myUp, sumX(), sumY(), PANEL_W, PANEL_H)
                : inRect(mx, myUp, railXNow(), railY(), RAIL_W, RAIL_H);
        if (overSummary) return true;
        if (chartFlyVisible() && chartOrigin != 0 && inRect(mx, myUp, chartXNow(), chartYNow(), CHART_W, chartHNow())) return true;
        if (upravaSheetVisible() && inRect(mx, myUp, upravaXNow(), upravaY(), UPRAVA_W, UPRAVA_H)) return true;
        if (legendSheetVisible() && inRect(mx, myUp, legendXNow(), legendSheetYNow(), LEGEND_W, LEGEND_H)) return true;
        if (cardShown()) {
            if (sheetC) return inRect(mx, myUp, cardXNow(), expandedCardY(), CARD_W, cardHNow);
            return inRect(mx, myUp, compactXNow(), compactCardY(), CARD_W, CARD_COMPACT_H);
        }
        return false;
    }

    /** The label of a summary figure a collapsed-rail tile stands for. */
    private static String railSeriesLabel(String railLabel) {
        return switch (railLabel) {
            case "Люди" -> "Жителей";
            case "Хлеб" -> "Цена хлеба";
            case "Бездомные" -> "Бездомных";
            default -> railLabel;
        };
    }

    /** Switches between the compact icon+value tiles and the detailed labeled rows. */
    private void toggleDetail() {
        detailMode = !detailMode;
        pinnedSummaryLabel = null;
        pinnedInfoLabel = null; pinnedCompactLabel = null;
        pinnedCompactLabel = null;
    }

    private static boolean inRect(float x, float y, float rx, float ry, float rw, float rh) {
        return x >= rx && x <= rx + rw && y >= ry && y <= ry + rh;
    }

    /** Left click on the map: a resident first (if close enough), then the building under the cursor. */
    private void selectAt(int inputX, int inputYDown) {
        if (chartFlyOpen) closeChart(); // a click on the map closes the chart wing; the card (if any) comes back
        chartRestoreCard = false;       // ... but a new selection always opens its card compact, as usual
        w = Gdx.graphics.getWidth();
        h = Gdx.graphics.getHeight();
        cellPx = Math.max(3, Math.min(w, h) / sim.mapSize);
        float sy = h - inputYDown;
        int best = -1;
        double bestD = 16 * 16;
        for (Agent a : sim.agents) {
            if (!a.alive) continue;
            float px = sx(drawCellX(a));
            float py = sy(drawCellY(a));
            double dx = px - inputX, dy = py - sy;
            double d = dx * dx + dy * dy;
            if (d < bestD) { bestD = d; best = a.id; }
        }
        int found = -1;
        if (best < 0) {
            double cellX = toCellX(inputX), cellY = toCellY(sy);
            for (int i = sim.buildings.size() - 1; i >= 0; i--) {
                Building b = sim.buildings.get(i);
                if (cellX >= b.x - 0.08 && cellX <= b.x + 1.08 && cellY >= b.y - 0.08 && cellY <= b.y + 1.08) {
                    found = b.id;
                    break;
                }
            }
        }
        int kind = best >= 0 ? 1 : (found >= 0 ? 2 : 0);
        int id = best >= 0 ? best : found;
        boolean doubleClick = kind != 0 && kind == lastClickKind && id == lastClickId && uiTime - lastClickTime < 0.40f;
        // clicking the already selected object: a double click expands its card, a single click changes nothing
        if (best >= 0 && best == selectedAgent) {
            if (doubleClick) { cardExpanded = true; lastClickTime = -10f; return; }
            lastClickTime = uiTime; lastClickKind = kind; lastClickId = id;
            return;
        }
        if (best < 0 && found == selectedBuilding && found >= 0) {
            if (doubleClick) { cardExpanded = true; lastClickTime = -10f; return; }
            lastClickTime = uiTime; lastClickKind = kind; lastClickId = id;
            return;
        }
        // clicked a person on the map while their own house/workplace is open: remember them in that list
        int focus = -1;
        if (best >= 0 && !residentSelected() && infoCardVisible() && belongsToBuilding(sim.buildings.get(selectedBuilding), best)) {
            focus = best;
        }
        pushCurrent(focus);
        if (best >= 0) {
            selectedAgent = best; selectedBuilding = -1;
        } else {
            selectedAgent = -1; selectedBuilding = found;
        }
        // a single click always opens the compact card; the expanded sheet is a double click (or its handle)
        boolean wasExpanded = cardExpanded;
        cardExpanded = doubleClick;
        if (wasExpanded && !doubleClick) cardAnim = Math.max(cardAnim, 0f); // the expanded sheet slides back up
        infoTab = 0;
        infoFocusAgent = -1;
        pinnedInfoLabel = null; pinnedCompactLabel = null;
        infoHoverAgent = -1;
        lastClickTime = doubleClick ? -10f : uiTime; lastClickKind = kind; lastClickId = id;
    }

    // =====================================================================
    // Navigation: browser-style back / forward through cards, tabs and people lists
    // =====================================================================

    /** What the user sees right now: the selected card, its tab and the person focused in a people list. */
    private NavEntry snapshot(int focusOverride) {
        boolean res = residentSelected();
        boolean bld = selectedBuilding >= 0 && selectedBuilding < sim.buildings.size();
        if (res) return new NavEntry(selectedAgent, -1, infoTab, -1);
        if (bld) return new NavEntry(-1, selectedBuilding, infoTab, focusOverride >= 0 ? focusOverride : infoFocusAgent);
        return new NavEntry(-1, -1, 0, -1);
    }

    /**
     * Remembers the card currently on screen before a user-initiated jump. {@code focusOverride} lets the caller
     * pin the person we are leaving from, so returning "Назад" highlights that row in the house / staff list again.
     */
    private void pushCurrent(int focusOverride) {
        if (!infoCardVisible()) return;
        navBack.push(snapshot(focusOverride));
        trimHistory(navBack);
        navFwd.clear();
    }

    private static void trimHistory(java.util.ArrayDeque<NavEntry> stack) {
        while (stack.size() > NAV_HISTORY_LIMIT) stack.removeLast();
    }

    private boolean entryValid(NavEntry e) {
        if (e.agentId >= 0) return e.agentId < sim.agents.size() && sim.agents.get(e.agentId).alive;
        if (e.buildingId >= 0) return e.buildingId < sim.buildings.size();
        return true;
    }

    /** Pops the newest entry that can still be shown (residents may have died since the card was left). */
    private NavEntry popValid(java.util.ArrayDeque<NavEntry> stack) {
        while (!stack.isEmpty()) {
            NavEntry e = stack.pop();
            if (entryValid(e)) return e;
        }
        return null;
    }

    private NavEntry firstValid(java.util.ArrayDeque<NavEntry> stack) {
        for (NavEntry e : stack) if (entryValid(e)) return e;
        return null;
    }

    private void applyEntry(NavEntry e) {
        if (e.agentId >= 0 && e.agentId < sim.agents.size() && sim.agents.get(e.agentId).alive) {
            selectedAgent = e.agentId; selectedBuilding = -1;
        } else if (e.buildingId >= 0 && e.buildingId < sim.buildings.size()) {
            selectedAgent = -1; selectedBuilding = e.buildingId;
        } else {
            selectedAgent = -1; selectedBuilding = -1;
        }
        infoTab = Math.max(0, e.infoTab);
        infoFocusAgent = e.focusAgent >= 0 && e.focusAgent < sim.agents.size() && sim.agents.get(e.focusAgent).alive ? e.focusAgent : -1;
        pinnedInfoLabel = null; pinnedCompactLabel = null;
        infoHoverAgent = -1;
    }

    private boolean goBack() {
        NavEntry next = popValid(navBack);
        if (next == null) return false;
        navFwd.push(snapshot(-1)); // the view we are leaving becomes one step forward (even a closed card)
        trimHistory(navFwd);
        applyEntry(next);
        return true;
    }

    private boolean goForward() {
        NavEntry next = popValid(navFwd);
        if (next == null) return false;
        navBack.push(snapshot(-1));
        trimHistory(navBack);
        applyEntry(next);
        return true;
    }

    /** Opens a resident's card: pushes the current view, focuses the resident, clears pins. */
    private void navigateToAgent(int agentId, int focusForPrevious) {
        if (agentId < 0 || agentId >= sim.agents.size() || !sim.agents.get(agentId).alive) return;
        pushCurrent(focusForPrevious);
        selectedAgent = agentId;
        selectedBuilding = -1;
        infoTab = 0;
        infoFocusAgent = -1;
        pinnedInfoLabel = null; pinnedCompactLabel = null;
        infoHoverAgent = -1;
    }

    /**
     * Opens a building's card. {@code focusAgent} is highlighted in its people list and on the map (you arrived
     * there from that resident's card); the list scrolls to keep that person visible.
     */
    private void navigateToBuilding(int buildingId, int focusAgent) {
        if (buildingId < 0 || buildingId >= sim.buildings.size()) return;
        pushCurrent(-1);
        selectedAgent = -1;
        selectedBuilding = buildingId;
        infoTab = 0;
        infoFocusAgent = focusAgent >= 0 && focusAgent < sim.agents.size() && sim.agents.get(focusAgent).alive ? focusAgent : -1;
        pinnedInfoLabel = null; pinnedCompactLabel = null;
        infoHoverAgent = -1;
    }

    /** True when the agent lives in this house or works at this organisation. */
    private boolean belongsToBuilding(Building b, int agentId) {
        if (agentId < 0 || agentId >= sim.agents.size() || !sim.agents.get(agentId).alive) return false;
        Agent a = sim.agents.get(agentId);
        if (b.type == Building.Type.HOUSE) return b.householdId >= 0 && a.householdId == b.householdId;
        return b.orgId >= 0 && a.jobOrg == b.orgId;
    }

    // =====================================================================
    // Projection helpers
    // =====================================================================

    private float sx(double cellX) {
        return (float) ((cellX - camX) * cellPx * zoom + w * 0.5);
    }

    private float sy(double cellY) {
        return (float) ((cellY - camY) * cellPx * zoom + h * 0.5);
    }

    private double toCellX(float px) {
        return camX + (px - w * 0.5) / (cellPx * zoom);
    }

    private double toCellY(float pyUp) {
        return camY + (pyUp - h * 0.5) / (cellPx * zoom);
    }

    private static double hash01(int id, int salt) {
        int h = id * 0x9E3779B1 + salt * 0x85EBCA6B;
        h ^= h >>> 15;
        h *= 0x2C1B3C6D;
        h ^= h >>> 12;
        return (h & 0xFFFF) / 65535.0;
    }

    /**
     * Stable personal spot around the anchor (in cells). Outdoors people stand a bit apart; inside a building the
     * offset stays well within the walls, so nobody looks stuck in a corner or inside a wall.
     */
    private static double spotX(Agent a) {
        boolean inside = a.placeId >= 0;
        double ang = hash01(a.id, 11) * Math.PI * 2.0;
        double rad = inside ? 0.03 + 0.07 * hash01(a.id, 12) : 0.10 + 0.24 * hash01(a.id, 13);
        return Math.cos(ang) * rad;
    }

    private static double spotY(Agent a) {
        boolean inside = a.placeId >= 0;
        double ang = hash01(a.id, 21) * Math.PI * 2.0;
        double rad = inside ? 0.03 + 0.07 * hash01(a.id, 22) : 0.10 + 0.22 * hash01(a.id, 23);
        return Math.sin(ang) * rad;
    }

    private static boolean isMoving(Agent a) {
        return Math.abs(a.x - a.prevX) + Math.abs(a.y - a.prevY) > 1e-6;
    }

    /** Tiny living motion in cells: gait sway while walking, breathing and slow side-to-side pacing while standing. */
    /** Sleeping residents lie still: no sway, no fidgeting. */
    private static boolean isAsleep(Agent a) {
        return a.task.type == TaskType.SLEEP && a.task.phase == Task.DOING;
    }

    private float swayX(Agent a, boolean moving) {
        if (isAsleep(a)) return 0f;
        float ph = a.id * 1.71f;
        float k = a.placeId >= 0 ? 0.62f : 1f; // indoors people sway more modestly so they stay within the walls
        if (moving) return (float) Math.sin(elapsed * 10f + ph) * 0.03f * k;
        return (float) (Math.sin(elapsed * 0.85f + ph) * 0.06f + Math.sin(elapsed * 2.3f + ph * 1.37f) * 0.022f) * k;
    }

    private float swayY(Agent a, boolean moving) {
        if (isAsleep(a)) return 0f;
        float ph = a.id * 2.31f;
        float k = a.placeId >= 0 ? 0.62f : 1f;
        if (moving) return (float) Math.abs(Math.cos(elapsed * 10f + ph)) * 0.04f * k;
        return (float) (Math.sin(elapsed * 1.13f + ph) * 0.032f) * k;
    }

    /** Final cell position of a resident for drawing and picking: interpolated position + personal spot + living sway. */
    private double drawCellX(Agent a) {
        return smoothX(a) + spotX(a) + swayX(a, isMoving(a));
    }

    private double drawCellY(Agent a) {
        return smoothY(a) + spotY(a) + swayY(a, isMoving(a));
    }

    // =====================================================================
    // Main loop
    // =====================================================================

    @Override
    public void render() {
        float dt = Math.min(Gdx.graphics.getDeltaTime(), 0.1f);
        elapsed += dt;
        frameCount++;
        if (autoClose > 0 && elapsed > autoClose) {
            System.out.println("[Uezd] viewer OK: frames=" + frameCount + ", simulated day=" + sim.currentDay()
                    + ", population=" + aliveCount() + ", cyrillicFont=" + fontsLoaded);
            Gdx.app.exit();
            return;
        }
        handleKeys(dt);

        double tps = SPEEDS[speedIndex].ticksPerSecond(params.sim.ticksPerDay);
        int steps = 0;
        if (tps > 0) {
            tickAcc += dt * tps;
            long t0 = System.nanoTime();
            while (tickAcc >= 1.0) {
                sim.step();
                tickAcc -= 1.0;
                steps++;
                if ((steps & 7) == 0 && System.nanoTime() - t0 > SIM_BUDGET_NANOS) break;
            }
            boolean behind = tickAcc >= 1.0;
            if (behind) {
                // never accumulate an endless backlog: keep at most a fraction of a second of target ticks
                double maxBacklog = Math.max(1.0, tps * 0.2);
                if (tickAcc > maxBacklog) tickAcc = maxBacklog;
            }
            throttled = behind;
        } else {
            throttled = false;
        }

        // Smooth picture: agents are drawn at prevX/prevY + alpha * (x - prevX, y - prevY), where alpha is the
        // fraction of the current tick that has already elapsed. At slow speeds (1 s/s, 1 min/s, 1 h/s) this makes
        // residents glide along their path instead of hopping cell-by-cell every tick, and it stays consistent
        // with simulated time at any frame rate. Only when the sim lags behind the chosen preset (throttled) do
        // we show the actual current positions.
        if (!throttled) {
            smoothPositions = true;
            renderAlpha = Math.max(0.0, Math.min(1.0, tickAcc));
        } else {
            smoothPositions = false;
            renderAlpha = 1.0;
        }

        lastDt = dt;
        draw();

        if (screenshotPath != null && elapsed > screenshotAfter) {
            captureScreenshot(screenshotPath);
            System.out.println("[Uezd] viewer OK: frames=" + frameCount + ", simulated day=" + sim.currentDay()
                    + ", weather=" + sim.weather.name() + ", population=" + aliveCount() + ", cyrillicFont=" + fontsLoaded);
            Gdx.app.exit();
        }
    }

    private void captureScreenshot(String path) {
        int bw = Gdx.graphics.getBackBufferWidth();
        int bh = Gdx.graphics.getBackBufferHeight();
        byte[] pixels = ScreenUtils.getFrameBufferPixels(0, 0, bw, bh, true);
        Pixmap pixmap = new Pixmap(bw, bh, Pixmap.Format.RGBA8888);
        BufferUtils.copy(pixels, 0, pixmap.getPixels(), pixels.length);
        com.badlogic.gdx.files.FileHandle fh = Gdx.files.absolute(path);
        PixmapIO.writePNG(fh, pixmap);
        pixmap.dispose();
        System.out.println("[Uezd] screenshot saved: " + fh.file().getAbsolutePath());
    }

    private float[] weatherTint(Weather w) {
        return switch (w) {
            case CLEAR -> new float[]{1.00f, 1.00f, 1.00f};
            case CLOUDY -> new float[]{0.90f, 0.91f, 0.93f};
            case RAIN -> new float[]{0.82f, 0.87f, 0.94f};
            case STORM -> new float[]{0.68f, 0.73f, 0.85f};
            case DROUGHT -> new float[]{1.00f, 0.95f, 0.82f};
            case SNOW -> new float[]{0.93f, 0.96f, 1.00f};
            case FROST -> new float[]{0.88f, 0.94f, 1.00f};
        };
    }

    private void updateAmbient(int tod) {
        double hour = tod / 6.0;
        for (int i = 0; i < LIGHT_KEYS.length - 1; i++) {
            double[] a = LIGHT_KEYS[i], b = LIGHT_KEYS[i + 1];
            if (hour >= a[0] && hour <= b[0]) {
                double t = (b[0] - a[0]) < 1e-9 ? 0 : (hour - a[0]) / (b[0] - a[0]);
                ambR = (float) (a[1] + (b[1] - a[1]) * t);
                ambG = (float) (a[2] + (b[2] - a[2]) * t);
                ambB = (float) (a[3] + (b[3] - a[3]) * t);
                break;
            }
        }
        float[] wt = weatherTint(sim.weather);
        ambR *= wt[0];
        ambG *= wt[1];
        ambB *= wt[2];
        float lum = ambR * 0.3f + ambG * 0.5f + ambB * 0.2f;
        night = (0.93f - lum) / 0.36f;
        if (night < 0) night = 0;
        if (night > 1) night = 1;
    }

    private void draw() {
        w = Gdx.graphics.getWidth();
        h = Gdx.graphics.getHeight();
        cellPx = Math.max(3, Math.min(w, h) / sim.mapSize);
        uiTime += lastDt;
        updateUiAnim(lastDt);
        updateAmbient(sim.tickOfDay());
        layoutTopBar();
        layoutTabs();
        layoutMetrics();
        layoutChronicle();

        Gdx.gl.glClearColor(0.50f * ambR, 0.615f * ambG, 0.51f * ambB, 1f);
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
        Gdx.gl.glEnable(GL20.GL_BLEND);
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA);

        if (w != projW || h != projH) {
            camera.setToOrtho(false, w, h);
            camera.update();
            projW = w;
            projH = h;
        }
        Matrix4 projection = camera.combined;

        shapes.setProjectionMatrix(projection);
        shapes.begin(ShapeRenderer.ShapeType.Filled);
        drawTerrain();
        drawLampLight();
        drawBuildings();
        drawSelectionGlow();
        drawAgents();
        drawWeatherOverlay();
        drawFestivalOverlay();
        shapes.end();

        // selection highlight and mood rings sit on the map, underneath every HUD card
        shapes.begin(ShapeRenderer.ShapeType.Line);
        drawMoodRings();
        drawSelectionRing();
        drawBurstRing();
        drawPingRing();
        shapes.end();

        shapes.begin(ShapeRenderer.ShapeType.Filled);
        drawHudBack();
        shapes.end();

        // the chart line and text belong to the wing: clipped to the wing rectangle, so they stay hidden behind the
        // summary while the wing slides out and below the top bar while it drops from above
        shapes.begin(ShapeRenderer.ShapeType.Line);
        if (chartFlyVisible() && chartOrigin != 0) scissorWing();
        drawChartFlyLine();
        shapes.end();          // flush the lines while the wing clip is still active
        scissorOff();

        batch.setProjectionMatrix(projection);
        batch.begin();
        drawHudText();
        scissorOff();
        batch.end();

        scissorOff();
        Gdx.gl.glDisable(GL20.GL_BLEND);
    }

    // =====================================================================
    // World rendering
    // =====================================================================

    private static float hash01(int x, int y, int salt) {
        int h = x * 374761393 + y * 668265263 + salt * 1274126177;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFF) / 65535f;
    }

    private void drawTerrain() {
        int x0 = Math.max(-300, (int) Math.floor(toCellX(0)) - 1);
        int x1 = Math.min(sim.mapSize + 300, (int) Math.ceil(toCellX(w)) + 1);
        int y0 = Math.max(-300, (int) Math.floor(toCellY(0)) - 1);
        int y1 = Math.min(sim.mapSize + 300, (int) Math.ceil(toCellY(h)) + 1);
        float size = (float) (cellPx * zoom) + 1.1f;
        double pxPerCell = cellPx * zoom;
        boolean drawTrees = pxPerCell >= 5.0;
        boolean snowCover = sim.weather == Weather.SNOW || sim.weather == Weather.FROST;

        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                float px = sx(x), py = sy(y);
                boolean inside = x >= 0 && y >= 0 && x < sim.mapSize && y < sim.mapSize;
                if (!inside) {
                    float r = 0.50f, g = 0.615f, b = 0.51f;
                    if (((x + y) & 1) == 1) { r *= 0.95f; g *= 0.95f; b *= 0.95f; }
                    shapes.setColor(r * ambR, g * ambG, b * ambB, 1f);
                    shapes.rect(px, py, size, size);
                    if (drawTrees && hash01(x, y, 1) < 0.40f) {
                        float tr = (float) (0.34 + 0.14 * hash01(x, y, 2)) * (float) pxPerCell;
                        float tx = px + (0.25f + 0.5f * hash01(x, y, 3)) * (float) pxPerCell;
                        float ty = py + (0.25f + 0.5f * hash01(x, y, 4)) * (float) pxPerCell;
                        shapes.setColor(0.40f * ambR, 0.535f * ambG, 0.445f * ambB, 1f);
                        shapes.circle(tx + 1f, ty - 1.4f, tr, 10);
                        shapes.setColor(0.445f * ambR, 0.58f * ambG, 0.475f * ambB, 1f);
                        shapes.circle(tx, ty, tr, 10);
                        shapes.setColor(0.56f * ambR, 0.68f * ambG, 0.54f * ambB, 1f);
                        shapes.circle(tx - tr * 0.28f, ty + tr * 0.3f, tr * 0.45f, 8);
                        if (snowCover) {
                            shapes.setColor(0.92f * ambR + 0.05f, 0.94f * ambG + 0.05f, 0.97f * ambB + 0.05f, 0.55f);
                            shapes.circle(tx - tr * 0.1f, ty + tr * 0.25f, tr * 0.38f, 8);
                        }
                    }
                    continue;
                }
                int idx = y * sim.mapSize + x;
                if (sim.water[idx]) {
                    boolean wl = x > 0 && sim.water[idx - 1];
                    boolean wr = x < sim.mapSize - 1 && sim.water[idx + 1];
                    boolean wd = y > 0 && sim.water[idx - sim.mapSize];
                    boolean wu = y < sim.mapSize - 1 && sim.water[idx + sim.mapSize];
                    shapes.setColor(0.82f * ambR, 0.78f * ambG, 0.64f * ambB, 1f);
                    shapes.rect(px, py, size, size);
                    float ix = px + (wl ? 0f : 0.14f * size);
                    float iy = py + (wd ? 0f : 0.14f * size);
                    float iw = size - (wl ? 0f : 0.14f * size) - (wr ? 0f : 0.14f * size);
                    float ih = size - (wd ? 0f : 0.14f * size) - (wu ? 0f : 0.14f * size);
                    float wr2 = 0.55f, wg2 = 0.74f, wb2 = 0.82f;
                    if (((x + y) & 1) == 1) { wr2 += 0.04f; wg2 += 0.03f; wb2 += 0.02f; }
                    if (sim.weather == Weather.FROST) { wr2 += 0.10f; wg2 += 0.07f; wb2 += 0.06f; }
                    shapes.setColor(wr2 * ambR, wg2 * ambG, wb2 * ambB, 1f);
                    shapes.rect(ix, iy, iw + 0.5f, ih + 0.5f);
                    if (sim.weather != Weather.SNOW && sim.weather != Weather.FROST && hash01(x, y, 7) < 0.30f && sim.weather != Weather.RAIN && sim.weather != Weather.STORM) {
                        shapes.setColor(0.82f * ambR, 0.90f * ambG, 0.92f * ambB, 0.55f);
                        shapes.rect(ix + iw * 0.25f, iy + ih * 0.45f, iw * 0.42f, Math.max(1f, ih * 0.10f));
                    }
                    continue;
                }
                float r, g, b;
                if (sim.street[idx]) {
                    if (sim.paved[idx]) {
                        // paved road: worn stone slabs laid by the town
                        boolean light = ((((x >> 1) + (y >> 1)) & 1) == 0);
                        r = light ? 0.835f : 0.790f;
                        g = light ? 0.805f : 0.762f;
                        b = light ? 0.742f : 0.700f;
                        float grain = hash01(x, y, 14);
                        if (grain < 0.18f) { r -= 0.020f; g -= 0.019f; b -= 0.017f; }
                    } else {
                        // packed-earth lane of the town plan
                        r = 0.842f; g = 0.774f; b = 0.630f;
                        float grain = hash01(x, y, 12);
                        if (grain < 0.32f) { r -= 0.022f; g -= 0.020f; b -= 0.017f; }
                        else if (grain > 0.80f) { r += 0.018f; g += 0.016f; b += 0.014f; }
                    }
                    if (sim.weather == Weather.SNOW) {
                        float k = 0.62f;
                        r = r + (0.905f - r) * k; g = g + (0.915f - g) * k; b = b + (0.940f - b) * k;
                    } else if (sim.weather == Weather.FROST) {
                        float k = 0.30f;
                        r = r + (0.880f - r) * k; g = g + (0.900f - g) * k; b = b + (0.930f - b) * k;
                    } else if (sim.weather == Weather.RAIN || sim.weather == Weather.STORM) {
                        r *= 0.90f; g *= 0.89f; b *= 0.87f; // damp earth
                    }
                } else if (sim.plaza[idx]) {
                    // paving slabs of the central square in a soft checker
                    boolean light = ((((x - sim.mapSize / 2) >> 1) + ((y - sim.mapSize / 2) >> 1)) & 1) == 0;
                    r = light ? 0.905f : 0.862f;
                    g = light ? 0.855f : 0.812f;
                    b = light ? 0.768f : 0.724f;
                    if (sim.weather == Weather.SNOW) {
                        float k = 0.58f;
                        r = r + (0.93f - r) * k; g = g + (0.94f - g) * k; b = b + (0.96f - b) * k;
                    } else if (sim.weather == Weather.FROST) {
                        float k = 0.22f;
                        r = r + (0.88f - r) * k; g = g + (0.90f - g) * k; b = b + (0.93f - b) * k;
                    } else if (sim.weather == Weather.RAIN || sim.weather == Weather.STORM) {
                        r *= 0.92f; g *= 0.91f; b *= 0.90f;
                    }
                } else {
                    double f = sim.fertility[idx];
                    r = (float) (0.757 + (0.514 - 0.757) * f);
                    g = (float) (0.792 + (0.651 - 0.792) * f);
                    b = (float) (0.600 + (0.451 - 0.600) * f);
                    // winter: snow lies on the fields
                    if (sim.weather == Weather.SNOW) {
                        float k = 0.72f;
                        r = r + (0.94f - r) * k; g = g + (0.95f - g) * k; b = b + (0.97f - b) * k;
                    } else if (sim.weather == Weather.FROST) {
                        float k = 0.35f;
                        r = r + (0.90f - r) * k; g = g + (0.93f - g) * k; b = b + (0.96f - b) * k;
                    }
                    if (((x + y) & 1) == 1) { r *= 0.968f; g *= 0.968f; b *= 0.968f; }
                    double wf = params.sim.roadWear > 0 ? sim.wear[idx] / params.sim.roadWear : 0;
                    if (wf > 0.04) {
                        double wfc = Math.min(1.0, wf);
                        float t = (float) Math.min(0.90, wfc * wfc * 0.90);
                        r = r + (0.875f - r) * t;
                        g = g + (0.822f - g) * t;
                        b = b + (0.655f - b) * t;
                    }
                }
                shapes.setColor(r * ambR, g * ambG, b * ambB, 1f);
                shapes.rect(px, py, size, size);
            }
        }

        // a round flowerbed in the middle of the central square (snow-covered in winter)
        if (params.world.squareRadius >= 1) {
            float cs = (float) (cellPx * zoom);
            float mx = sx(sim.mapSize / 2 + 0.5), my = sy(sim.mapSize / 2 + 0.5);
            shapes.setColor(0.16f, 0.13f, 0.10f, 0.14f);
            shapes.circle(mx + 1.2f, my - 1.4f, cs * 0.80f, 22);
            colored(0.795f, 0.735f, 0.640f);
            shapes.circle(mx, my, cs * 0.80f, 22);
            colored(0.855f, 0.805f, 0.715f);
            shapes.circle(mx, my, cs * 0.67f, 22);
            if (snowCover) {
                colored(0.94f, 0.95f, 0.97f);
                shapes.circle(mx, my, cs * 0.61f, 22);
            } else {
                colored(0.495f, 0.625f, 0.415f);
                shapes.circle(mx, my, cs * 0.56f, 20);
                for (int k = 0; k < 9; k++) {
                    double ang = k * 2.399963 + 0.4;
                    double rad = cs * 0.40 * Math.sqrt((k + 0.5) / 9.0);
                    float fx = mx + (float) (Math.cos(ang) * rad), fy = my + (float) (Math.sin(ang) * rad);
                    int kind = k % 3;
                    float fr = kind == 0 ? 0.93f : (kind == 1 ? 0.86f : 0.95f);
                    float fg = kind == 0 ? 0.72f : (kind == 1 ? 0.48f : 0.90f);
                    float fb = kind == 0 ? 0.38f : (kind == 1 ? 0.44f : 0.78f);
                    shapes.setColor(fr * ambR, fg * ambG, fb * ambB, 1f);
                    shapes.circle(fx, fy, cs * 0.06f, 8);
                }
            }
        }
    }

    private float[] mix(float[] a, float[] b, float t) {
        return new float[]{a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t};
    }

    private void colored(float r, float g, float b) {
        shapes.setColor(r * ambR, g * ambG, b * ambB, 1f);
    }

    private static final float[] WIN_DAY = {0.741f, 0.816f, 0.886f};
    private static final float[] WIN_NIGHT = {1.00f, 0.88f, 0.64f};
    /** Roof palettes of the town houses: main slope and the lighter top band / highlight. */
    private static final float[][] ROOF_MAIN = {
            {0.788f, 0.510f, 0.404f}, // terracotta
            {0.470f, 0.580f, 0.420f}, // moss green
            {0.455f, 0.525f, 0.640f}, // slate blue
            {0.800f, 0.640f, 0.360f}, // ochre
            {0.700f, 0.430f, 0.370f}, // brick red
            {0.560f, 0.440f, 0.540f}  // plum
    };
    private static final float[][] ROOF_TOP = {
            {0.865f, 0.620f, 0.505f}, {0.585f, 0.685f, 0.500f}, {0.575f, 0.640f, 0.745f},
            {0.900f, 0.750f, 0.455f}, {0.825f, 0.545f, 0.455f}, {0.680f, 0.550f, 0.640f}
    };
    private static final float[][] WALL_TONES = {
            {0.941f, 0.863f, 0.745f}, // cream
            {0.925f, 0.835f, 0.690f}, // wheat
            {0.895f, 0.865f, 0.760f}, // pale oatmeal
            {0.855f, 0.845f, 0.790f}, // grey-beige
            {0.940f, 0.805f, 0.720f}  // peach
    };
    private static final float[][] SHUTTER_COLORS = {
            {0.36f, 0.52f, 0.54f}, {0.42f, 0.50f, 0.66f}, {0.42f, 0.56f, 0.40f},
            {0.66f, 0.42f, 0.36f}, {0.58f, 0.44f, 0.32f}
    };

    /** Brightness of lit windows: dim daylight glass turns into a warm glow after dusk. */
    private float litWindowK() {
        return Math.min(1f, 0.68f + 0.32f * ((ambR + ambG + ambB) / 3f) + 0.20f * night);
    }

    private void drawBuildings() {
        float cs = (float) (cellPx * zoom);
        float[] win = mix(WIN_DAY, WIN_NIGHT, night);
        float snow = sim.weather == Weather.SNOW ? 1f : (sim.weather == Weather.FROST ? 0.55f : 0f);
        float snowLight = 0.6f + 0.4f * ((ambR + ambG + ambB) / 3f);
        for (Building b : sim.buildings) {
            if (b.x < toCellX(0) - 2 || b.x > toCellX(w) + 2 || b.y < toCellY(0) - 2 || b.y > toCellY(h) + 2) continue;
            float px = sx(b.x), py = sy(b.y);
            switch (b.type) {
                case HOUSE -> drawHouse(b, px, py, cs, win, snow, snowLight);
                case LAMP -> drawLamp(px, py, cs, snow, snowLight);
                case TREE -> drawTree(b, px, py, cs, snow, snowLight);
                case FARM -> {
                    shapes.setColor(0.16f, 0.13f, 0.10f, 0.16f);
                    shapes.rect(px - 0.02f * cs, py - 0.16f * cs, 1.26f * cs, 1.24f * cs);
                    colored(0.737f, 0.624f, 0.420f);
                    shapes.rect(px - 0.12f * cs, py - 0.12f * cs, 1.24f * cs, 1.24f * cs);
                    colored(0.906f, 0.816f, 0.596f);
                    shapes.rect(px, py, cs, cs);
                    colored(0.800f, 0.700f, 0.480f);
                    shapes.rect(px, py + 0.30f * cs, cs, 0.06f * cs);
                    shapes.rect(px, py + 0.62f * cs, cs, 0.06f * cs);
                    colored(0.965f, 0.905f, 0.730f);
                    for (int k = 0; k < 4; k++) {
                        shapes.circle(px + (0.18f + 0.21f * k) * cs, py + 0.50f * cs, 0.085f * cs, 8);
                    }
                    if (snow > 0) {
                        shapes.setColor(0.95f * snowLight, 0.96f * snowLight, 0.99f * snowLight, 0.85f * snow);
                        shapes.rect(px, py + 0.86f * cs, cs, 0.14f * cs);
                    }
                }
                case SHOP -> {
                    shapes.setColor(0.16f, 0.13f, 0.10f, 0.20f);
                    shapes.rect(px + 0.07f * cs, py - 0.13f * cs, 1.1f * cs, 1.1f * cs);
                    colored(0.455f, 0.565f, 0.720f);
                    shapes.rect(px - 0.06f * cs, py - 0.06f * cs, 1.12f * cs, 1.12f * cs);
                    colored(0.663f, 0.757f, 0.878f);
                    shapes.rect(px, py, cs, cs);
                    for (int k = 0; k < 5; k++) {
                        if ((k & 1) == 0) colored(0.957f, 0.933f, 0.875f);
                        else colored(0.560f, 0.675f, 0.820f);
                        shapes.rect(px + 0.07f * cs + k * 0.172f * cs, py + 0.78f * cs, 0.172f * cs, 0.16f * cs);
                    }
                    if (snow > 0) {
                        shapes.setColor(0.95f * snowLight, 0.96f * snowLight, 0.99f * snowLight, snow);
                        shapes.rect(px + 0.02f * cs, py + 0.93f * cs, 0.96f * cs, 0.07f * cs);
                    }
                    float k = 0.70f + 0.30f * ((ambR + ambG + ambB) / 3f);
                    shapes.setColor(0.965f * k, 0.945f * k, 0.900f * k, 1f);
                    shapes.rect(px + 0.20f * cs, py + 0.26f * cs, 0.60f * cs, 0.36f * cs);
                    colored(0.560f, 0.675f, 0.820f);
                    shapes.rect(px + 0.49f * cs, py + 0.26f * cs, 0.035f * cs, 0.36f * cs);
                }
                case SCHOOL -> {
                    // ochre schoolhouse: row of windows, a small pediment and a red flag
                    shapes.setColor(0.16f, 0.13f, 0.10f, 0.20f);
                    shapes.rect(px, py - 0.08f * cs, 1.04f * cs, 1.0f * cs);
                    colored(0.706f, 0.608f, 0.494f);
                    shapes.rect(px - 0.10f * cs, py - 0.10f * cs, 1.20f * cs, 1.20f * cs);
                    colored(0.941f, 0.867f, 0.678f);
                    shapes.rect(px, py, cs, cs);
                    colored(0.740f, 0.470f, 0.360f);
                    shapes.rect(px, py + 0.76f * cs, cs, 0.24f * cs);
                    shapes.triangle(px + 0.5f * cs, py + 1.10f * cs, px + 0.22f * cs, py + 0.76f * cs, px + 0.78f * cs, py + 0.76f * cs);
                    float sk = 0.70f + 0.30f * ((ambR + ambG + ambB) / 3f);
                    shapes.setColor(0.985f * sk, 0.965f * sk, 0.905f * sk, 1f);
                    for (int wv = 0; wv < 3; wv++) shapes.rect(px + (0.11f + 0.27f * wv) * cs, py + 0.32f * cs, 0.18f * cs, 0.24f * cs);
                    colored(0.620f, 0.400f, 0.300f);
                    shapes.rect(px + 0.44f * cs, py + 0.04f * cs, 0.16f * cs, 0.26f * cs);
                    colored(0.45f, 0.38f, 0.30f);
                    shapes.rect(px + 0.48f * cs, py + 1.0f * cs, 0.035f * cs, 0.34f * cs);
                    colored(0.80f, 0.36f, 0.28f);
                    shapes.triangle(px + 0.515f * cs, py + 1.30f * cs, px + 0.515f * cs, py + 1.16f * cs, px + 0.78f * cs, py + 1.23f * cs);
                    if (snow > 0) {
                        shapes.setColor(0.95f * snowLight, 0.96f * snowLight, 0.99f * snowLight, snow);
                        shapes.rect(px, py + 0.94f * cs, cs, 0.06f * cs);
                    }
                }
                case TOWN_HALL -> {
                    // stone uprava: columns, pediment, emblem and a flag
                    shapes.setColor(0.16f, 0.13f, 0.10f, 0.22f);
                    shapes.rect(px + 0.02f * cs, py - 0.12f * cs, 1.16f * cs, 1.08f * cs);
                    colored(0.639f, 0.580f, 0.482f);
                    shapes.rect(px - 0.12f * cs, py - 0.12f * cs, 1.24f * cs, 1.14f * cs);
                    colored(0.929f, 0.894f, 0.820f);
                    shapes.rect(px - 0.02f * cs, py - 0.02f * cs, 1.04f * cs, 0.84f * cs);
                    colored(0.985f, 0.965f, 0.92f);
                    for (int colI = 0; colI < 4; colI++) shapes.rect(px + (0.07f + 0.25f * colI) * cs, py + 0.04f * cs, 0.10f * cs, 0.60f * cs);
                    colored(0.50f, 0.36f, 0.25f);
                    shapes.rect(px + 0.42f * cs, py + 0.0f * cs, 0.16f * cs, 0.30f * cs);
                    colored(0.843f, 0.639f, 0.545f);
                    shapes.rect(px - 0.12f * cs, py + 0.80f * cs, 1.24f * cs, 0.10f * cs);
                    shapes.triangle(px + 0.50f * cs, py + 1.12f * cs, px - 0.10f * cs, py + 0.90f * cs, px + 1.10f * cs, py + 0.90f * cs);
                    colored(0.855f, 0.612f, 0.502f);
                    shapes.rect(px - 0.12f * cs, py + 0.86f * cs, 1.24f * cs, 0.035f * cs);
                    colored(0.80f, 0.62f, 0.24f);
                    shapes.circle(px + 0.50f * cs, py + 0.98f * cs, 0.07f * cs, 12);
                    colored(0.45f, 0.38f, 0.30f);
                    shapes.rect(px + 0.98f * cs, py + 1.05f * cs, 0.035f * cs, 0.36f * cs);
                    colored(0.80f, 0.36f, 0.28f);
                    shapes.triangle(px + 1.015f * cs, py + 1.35f * cs, px + 1.015f * cs, py + 1.21f * cs, px + 1.28f * cs, py + 1.28f * cs);
                    if (snow > 0) {
                        shapes.setColor(0.95f * snowLight, 0.96f * snowLight, 0.99f * snowLight, 0.85f * snow);
                        shapes.triangle(px + 0.50f * cs, py + 1.09f * cs, px - 0.06f * cs, py + 0.89f * cs, px + 1.06f * cs, py + 0.89f * cs);
                    }
                }
                case HOSPITAL -> {
                    // zemstvo hospital: whitewashed walls, green roof with a gable and a red cross
                    shapes.setColor(0.16f, 0.13f, 0.10f, 0.20f);
                    shapes.rect(px + 0.05f * cs, py - 0.10f * cs, 1.08f * cs, 1.06f * cs);
                    colored(0.780f, 0.800f, 0.760f);
                    shapes.rect(px - 0.08f * cs, py - 0.08f * cs, 1.16f * cs, 1.16f * cs);
                    colored(0.965f, 0.955f, 0.925f);
                    shapes.rect(px, py, cs, cs);
                    colored(0.420f, 0.600f, 0.480f);
                    shapes.rect(px, py + 0.74f * cs, cs, 0.26f * cs);
                    shapes.triangle(px + 0.50f * cs, py + 1.10f * cs, px + 0.20f * cs, py + 0.74f * cs, px + 0.80f * cs, py + 0.74f * cs);
                    colored(0.620f, 0.740f, 0.800f);
                    shapes.rect(px + 0.12f * cs, py + 0.38f * cs, 0.16f * cs, 0.18f * cs);
                    shapes.rect(px + 0.72f * cs, py + 0.38f * cs, 0.16f * cs, 0.18f * cs);
                    colored(0.500f, 0.400f, 0.320f);
                    shapes.rect(px + 0.42f * cs, py + 0.02f * cs, 0.16f * cs, 0.24f * cs);
                    colored(0.820f, 0.300f, 0.280f);
                    shapes.rect(px + 0.36f * cs, py + 0.86f * cs, 0.28f * cs, 0.085f * cs);
                    shapes.rect(px + 0.457f * cs, py + 0.80f * cs, 0.09f * cs, 0.20f * cs);
                    if (snow > 0) {
                        shapes.setColor(0.95f * snowLight, 0.96f * snowLight, 0.99f * snowLight, 0.85f * snow);
                        shapes.triangle(px + 0.50f * cs, py + 1.07f * cs, px + 0.22f * cs, py + 0.75f * cs, px + 0.78f * cs, py + 0.75f * cs);
                    }
                }
                case CONSTRUCTION -> {
                    // log house under construction: clay clearing, foundation, log rows rising with progress, rafters
                    float pr = (float) Math.max(0.04, Math.min(1.0, b.progress));
                    shapes.setColor(0.16f, 0.13f, 0.10f, 0.14f);
                    shapes.rect(px - 0.02f * cs, py - 0.12f * cs, 1.14f * cs, 1.12f * cs);
                    colored(0.800f, 0.714f, 0.550f);
                    shapes.rect(px - 0.08f * cs, py - 0.08f * cs, 1.16f * cs, 1.16f * cs);
                    colored(0.742f, 0.654f, 0.498f);
                    shapes.rect(px + 0.08f * cs, py + 0.08f * cs, 0.92f * cs, 0.92f * cs);
                    colored(0.870f, 0.808f, 0.676f);
                    shapes.rect(px + 0.14f * cs, py + 0.14f * cs, 0.80f * cs, 0.80f * cs);
                    colored(0.66f, 0.62f, 0.56f);
                    for (int k = 0; k < 4; k++) {
                        shapes.rect(px + (0.13f + 0.20f * k) * cs, py + 0.15f * cs, 0.16f * cs, 0.09f * cs);
                    }
                    int rows = Math.max(1, (int) Math.ceil(pr * 5f));
                    for (int k = 0; k < rows; k++) {
                        if (k % 2 == 0) colored(0.745f, 0.556f, 0.384f);
                        else colored(0.690f, 0.503f, 0.345f);
                        float inset = (k == rows - 1 && pr < 0.92f) ? 0.03f : 0f;
                        shapes.rect(px + (0.14f + inset) * cs, py + (0.25f + 0.114f * k) * cs,
                                (0.76f - 2f * inset) * cs, 0.095f * cs);
                    }
                    if (pr > 0.55f) {
                        colored(0.560f, 0.420f, 0.300f);
                        float top = py + (0.25f + 0.114f * rows) * cs;
                        shapes.rect(px + 0.10f * cs, top, 0.055f * cs, 0.26f * cs);
                        shapes.rect(px + 0.845f * cs, top, 0.055f * cs, 0.26f * cs);
                        shapes.rect(px + 0.085f * cs, top + 0.245f * cs, 0.83f * cs, 0.055f * cs);
                        shapes.rect(px + 0.485f * cs, top, 0.04f * cs, 0.26f * cs);
                    }
                    // a pile of fresh logs beside the site
                    for (int k = 0; k < 3; k++) {
                        float lx = px + (0.90f - 0.075f * (k % 2)) * cs;
                        float ly = py + (0.04f + 0.075f * k) * cs;
                        colored(0.620f, 0.455f, 0.315f);
                        shapes.circle(lx, ly, 0.06f * cs, 8);
                        shapes.setColor(0.86f * ambR, 0.72f * ambG, 0.52f * ambB, 0.95f);
                        shapes.circle(lx, ly, 0.03f * cs, 7);
                    }
                    if (snow > 0) {
                        shapes.setColor(0.95f * snowLight, 0.96f * snowLight, 0.99f * snowLight, 0.70f * snow);
                        shapes.rect(px + 0.08f * cs, py + 0.92f * cs, 0.84f * cs, 0.07f * cs);
                    }
                }
            }
        }
    }

    /** Warm pools of light that street lamps throw on the dark ground at night (drawn after the terrain). */
    private void drawLampLight() {
        if (night <= 0.04f) return;
        float cs = (float) (cellPx * zoom);
        float a = Math.min(1f, night);
        for (Building b : sim.buildings) {
            if (b.type != Building.Type.LAMP) continue;
            if (b.x < toCellX(0) - 3 || b.x > toCellX(w) + 3 || b.y < toCellY(0) - 3 || b.y > toCellY(h) + 3) continue;
            float cx = sx(b.x + 0.5), cy = sy(b.y + 0.5);
            // a soft radial falloff built from a few translucent discs
            shapes.setColor(1.0f, 0.75f, 0.39f, 0.028f * a);
            shapes.circle(cx, cy, cs * 2.30f, 32);
            shapes.setColor(1.0f, 0.76f, 0.40f, 0.036f * a);
            shapes.circle(cx, cy, cs * 1.90f, 30);
            shapes.setColor(1.0f, 0.78f, 0.42f, 0.048f * a);
            shapes.circle(cx, cy, cs * 1.50f, 28);
            shapes.setColor(1.0f, 0.80f, 0.44f, 0.062f * a);
            shapes.circle(cx, cy, cs * 1.15f, 24);
            shapes.setColor(1.0f, 0.83f, 0.48f, 0.085f * a);
            shapes.circle(cx, cy, cs * 0.82f, 22);
            shapes.setColor(1.0f, 0.86f, 0.54f, 0.115f * a);
            shapes.circle(cx, cy, cs * 0.52f, 18);
        }
    }

    /** A street lamp: slim post, lantern head; by night it glows and bathes the cell in warm light. */
    private void drawLamp(float px, float py, float cs, float snow, float snowLight) {
        boolean on = night > 0.05f;
        float cx = px + 0.5f * cs, base = py + 0.16f * cs, top = py + 0.80f * cs;
        if (on) {
            float gl = Math.min(1f, night);
            shapes.setColor(1.0f, 0.84f, 0.50f, 0.095f * gl);
            shapes.circle(cx, top + 0.02f * cs, 0.66f * cs, 20);
            shapes.setColor(1.0f, 0.86f, 0.55f, 0.19f * gl);
            shapes.circle(cx, top + 0.02f * cs, 0.38f * cs, 16);
            shapes.setColor(1.0f, 0.92f, 0.68f, 0.30f * gl);
            shapes.circle(cx, top + 0.02f * cs, 0.21f * cs, 12);
        }
        // post shadow, foot and post
        shapes.setColor(0.14f, 0.11f, 0.08f, 0.22f);
        shapes.circle(cx + 0.06f * cs, base - 0.05f * cs, 0.13f * cs, 10);
        colored(0.32f, 0.28f, 0.26f);
        shapes.rect(cx - 0.10f * cs, base - 0.06f * cs, 0.20f * cs, 0.09f * cs);
        shapes.rect(cx - 0.05f * cs, base, 0.10f * cs, (top - base) - 0.08f * cs);
        colored(0.48f, 0.42f, 0.38f);
        shapes.rect(cx - 0.018f * cs, base, 0.036f * cs, (top - base) - 0.08f * cs);
        // bracket and lantern head
        colored(0.30f, 0.26f, 0.24f);
        shapes.rect(cx - 0.13f * cs, top - 0.09f * cs, 0.26f * cs, 0.045f * cs);
        if (on) {
            shapes.setColor(1.0f, 0.84f + 0.05f * night, 0.46f + 0.16f * night, 1f);
        } else {
            colored(0.86f, 0.83f, 0.72f);
        }
        shapes.rect(cx - 0.085f * cs, top - 0.05f * cs, 0.17f * cs, 0.17f * cs);
        if (on) {
            shapes.setColor(1.0f, 0.97f, 0.82f, 1f);
            shapes.circle(cx, top + 0.035f * cs, 0.06f * cs, 10);
        }
        colored(0.27f, 0.24f, 0.23f);
        shapes.triangle(cx, top + 0.20f * cs, cx - 0.12f * cs, top + 0.12f * cs, cx + 0.12f * cs, top + 0.12f * cs);
        if (snow > 0) {
            shapes.setColor(0.95f * snowLight, 0.96f * snowLight, 0.99f * snowLight, snow * 0.9f);
            shapes.triangle(cx, top + 0.185f * cs, cx - 0.085f * cs, top + 0.125f * cs, cx + 0.085f * cs, top + 0.125f * cs);
        }
    }

    /**
     * A planted tree: it grows from a small sapling into a broad crown, and changes with the seasons — fresh green
     * with blossom in spring, dense green in summer, gold and crimson in autumn, bare branches (or a snowy spruce) in
     * winter. Three variants: broad-leaved, white birch and dark spruce.
     */
    private void drawTree(Building b, float px, float py, float cs, float snow, float snowLight) {
        float g = (float) Math.max(0.24, Math.min(1.0, b.growth));
        float cx = px + 0.5f * cs, gy = py + 0.30f * cs;
        int variant = Math.min(2, (int) (hash01(b.x, b.y, 51) * 3.0));
        int season = sim.seasonIndex();
        boolean winter = season == 3 || snow > 0.2f;
        // shadow
        shapes.setColor(0.14f, 0.12f, 0.08f, 0.20f);
        shapes.circle(cx + 0.10f * cs, gy - 0.05f * cs, 0.30f * g * cs, 16);
        // trunk
        float trunkW = 0.085f * cs * (0.6f + 0.4f * g);
        float trunkH = 0.30f * g * cs + 0.12f * cs;
        if (variant == 1) colored(0.93f, 0.92f, 0.87f); // birch
        else colored(0.50f, 0.37f, 0.26f);
        shapes.rect(cx - trunkW * 0.5f, gy, trunkW, trunkH);
        if (variant == 1) {
            colored(0.30f, 0.27f, 0.25f);
            shapes.rect(cx - trunkW * 0.42f, gy + trunkH * 0.25f, trunkW * 0.55f, 0.022f * cs);
            shapes.rect(cx, gy + trunkH * 0.55f, trunkW * 0.42f, 0.022f * cs);
        }
        float topY = gy + trunkH;
        float r = (0.25f + 0.21f * g) * cs;
        if (variant == 2) {
            // spruce: three tiers of dark green, dusted with snow in winter
            for (int k = 0; k < 3; k++) {
                float f = 1f - k * 0.24f;
                float y0 = topY + (k * 0.19f - 0.06f) * g * cs;
                if (k % 2 == 0) colored(0.26f, 0.44f, 0.33f);
                else colored(0.34f, 0.53f, 0.38f);
                shapes.triangle(cx, y0 + 0.56f * r * f, cx - 0.42f * r * f, y0, cx + 0.42f * r * f, y0);
            }
            if (snow > 0) {
                shapes.setColor(0.95f * snowLight, 0.96f * snowLight, 0.99f * snowLight, 0.85f * snow);
                shapes.triangle(cx, topY + 0.50f * r, cx - 0.16f * r, topY + 0.26f * r, cx + 0.16f * r, topY + 0.26f * r);
            }
            return;
        }
        if (winter) {
            // bare branches
            colored(0.47f, 0.36f, 0.27f);
            shapes.rect(cx - 0.028f * cs, topY - 0.02f * cs, 0.056f * cs, 0.24f * g * cs);
            shapes.rect(cx - 0.22f * g * cs, topY + 0.09f * g * cs, 0.20f * g * cs, 0.04f * cs);
            shapes.rect(cx + 0.02f * g * cs, topY + 0.16f * g * cs, 0.20f * g * cs, 0.04f * cs);
            shapes.rect(cx - 0.11f * g * cs, topY + 0.18f * g * cs, 0.045f * cs, 0.15f * g * cs);
            shapes.rect(cx + 0.09f * g * cs, topY + 0.05f * g * cs, 0.04f * cs, 0.12f * g * cs);
            if (snow > 0) {
                shapes.setColor(0.95f * snowLight, 0.96f * snowLight, 0.99f * snowLight, 0.85f * snow);
                shapes.rect(cx - 0.22f * g * cs, topY + 0.13f * g * cs, 0.18f * g * cs, 0.03f * cs);
            }
            return;
        }
        float[] leafA, leafB, leafC;
        if (season == 2) { // autumn
            if (variant == 1) {
                leafA = new float[]{0.86f, 0.62f, 0.25f}; leafB = new float[]{0.93f, 0.74f, 0.32f}; leafC = new float[]{0.97f, 0.84f, 0.46f};
            } else {
                leafA = new float[]{0.78f, 0.42f, 0.26f}; leafB = new float[]{0.88f, 0.55f, 0.28f}; leafC = new float[]{0.94f, 0.70f, 0.36f};
            }
        } else if (season == 0) { // spring
            leafA = new float[]{0.44f, 0.62f, 0.38f}; leafB = new float[]{0.56f, 0.72f, 0.44f}; leafC = new float[]{0.68f, 0.82f, 0.52f};
        } else { // summer
            if (variant == 1) {
                leafA = new float[]{0.40f, 0.58f, 0.36f}; leafB = new float[]{0.52f, 0.69f, 0.42f}; leafC = new float[]{0.64f, 0.79f, 0.50f};
            } else {
                leafA = new float[]{0.33f, 0.50f, 0.32f}; leafB = new float[]{0.43f, 0.61f, 0.38f}; leafC = new float[]{0.55f, 0.71f, 0.45f};
            }
        }
        colored(leafA[0], leafA[1], leafA[2]);
        shapes.circle(cx - 0.05f * cs, topY + 0.12f * g * cs, r, 18);
        colored(leafB[0], leafB[1], leafB[2]);
        shapes.circle(cx + 0.17f * r, topY + 0.18f * r, r * 0.78f, 16);
        shapes.circle(cx - 0.24f * r, topY + 0.02f * r, r * 0.66f, 16);
        colored(leafC[0], leafC[1], leafC[2]);
        shapes.circle(cx - 0.12f * r, topY + 0.56f * r, r * 0.52f, 14);
        if (season == 0 && hash01(b.x, b.y, 53) < 0.55) {
            shapes.setColor(0.99f, 0.93f, 0.90f, 0.95f);
            shapes.circle(cx + 0.16f * r, topY + 0.36f * r, 0.08f * cs, 8);
            shapes.circle(cx - 0.26f * r, topY + 0.74f * r, 0.07f * cs, 8);
            shapes.circle(cx + 0.05f * r, topY + 0.92f * r, 0.06f * cs, 8);
        }
        if (snow > 0) {
            shapes.setColor(0.95f * snowLight, 0.96f * snowLight, 0.99f * snowLight, 0.80f * snow);
            shapes.circle(cx - 0.10f * r, topY + 0.80f * r, r * 0.55f, 14);
        }
    }

    /**
     * A town house. Every house is visibly its own: six roof palettes (terracotta, moss, slate, ochre, brick, plum),
     * five wall tones, three roof shapes (band roof, gable, hip roof with an attic window), chimneys. Richer families
     * keep a larger house: two windows instead of one, painted shutters, flower boxes and a porch step.
     */
    private void drawHouse(Building b, float px, float py, float cs, float[] win, float snow, float snowLight) {
        double h1 = hash01(b.x, b.y, 17), h2 = hash01(b.x, b.y, 23), h3 = hash01(b.x, b.y, 31), h4 = hash01(b.x, b.y, 37);
        int pal = Math.min(ROOF_MAIN.length - 1, (int) (h3 * ROOF_MAIN.length));
        int wallI = Math.min(WALL_TONES.length - 1, (int) (h2 * WALL_TONES.length));
        Household hh = b.householdId >= 0 && b.householdId < sim.households.size() ? sim.households.get(b.householdId) : null;
        double wealth = hh != null ? hh.money : 0;
        int tier = wealth >= 140 ? 2 : (wealth >= 55 ? 1 : 0);
        int style = Math.min(2, (int) (h4 * 3));
        float inset = tier == 2 ? 0.11f : (tier == 0 ? 0.19f : 0.15f);
        float w = 1f - 2f * inset;
        float wallTop = py + (inset + 0.50f) * cs;
        // soft shadow
        shapes.setColor(0.16f, 0.13f, 0.10f, 0.22f);
        shapes.rect(px + (inset + 0.03f) * cs, py + (inset - 0.05f) * cs, (w + 0.04f) * cs, (w + 0.04f) * cs);
        // walls
        float[] wall = WALL_TONES[wallI];
        float tint = (float) (h1 - 0.5) * 0.05f;
        colored(wall[0] + tint, wall[1] + tint * 0.8f, wall[2] + tint * 0.6f);
        shapes.rect(px + inset * cs, py + inset * cs, w * cs, 0.52f * cs);
        // log plinth
        colored(wall[0] * 0.84f + 0.02f, wall[1] * 0.84f, wall[2] * 0.84f);
        shapes.rect(px + inset * cs, py + inset * cs, w * cs, 0.07f * cs);
        colored(wall[0] * 0.90f, wall[1] * 0.90f, wall[2] * 0.90f);
        shapes.rect(px + inset * cs, py + (inset + 0.22f) * cs, w * cs, 0.022f * cs);
        // roof
        float[] rm = ROOF_MAIN[pal], rt = ROOF_TOP[pal];
        float rx0 = px + (inset - 0.03f) * cs, rw = (w + 0.06f) * cs, ry = wallTop - 0.02f * cs;
        float roofH = style == 1 ? 0.34f : (style == 2 ? 0.28f : 0.24f);
        if (style == 0) {
            colored(rm[0], rm[1], rm[2]);
            shapes.rect(rx0, ry, rw, 0.22f * cs);
            colored(rt[0], rt[1], rt[2]);
            shapes.rect(rx0, ry + 0.18f * cs, rw, 0.045f * cs);
        } else if (style == 1) {
            float apexX = px + 0.5f * cs, apexY = ry + roofH * cs, eaveY = ry + 0.02f * cs;
            colored(rm[0], rm[1], rm[2]);
            shapes.triangle(apexX, apexY, rx0, eaveY, rx0 + rw, eaveY);
            colored(rt[0], rt[1], rt[2]);
            shapes.triangle(apexX, apexY, rx0, eaveY, apexX - 0.02f * cs, eaveY);
            colored(0.25f, 0.18f, 0.14f);
            shapes.rect(apexX - 0.035f * cs, apexY - 0.03f * cs, 0.07f * cs, 0.05f * cs);
        } else {
            colored(rm[0], rm[1], rm[2]);
            shapes.rect(rx0, ry, rw, 0.11f * cs);
            shapes.triangle(rx0, ry + 0.11f * cs, rx0 + rw, ry + 0.11f * cs, px + 0.5f * cs, ry + roofH * cs + 0.04f * cs);
            colored(rt[0], rt[1], rt[2]);
            shapes.triangle(rx0, ry + 0.11f * cs, px + 0.36f * cs, ry + 0.11f * cs, px + 0.5f * cs, ry + roofH * cs + 0.04f * cs);
            // dormer with a tiny lit pane
            colored(0.25f, 0.19f, 0.15f);
            shapes.rect(px + 0.40f * cs, ry + 0.10f * cs, 0.20f * cs, 0.15f * cs);
            colored(rm[0], rm[1], rm[2]);
            shapes.triangle(px + 0.50f * cs, ry + 0.32f * cs, px + 0.38f * cs, ry + 0.23f * cs, px + 0.62f * cs, ry + 0.23f * cs);
            float ak = litWindowK();
            shapes.setColor(win[0] * ak, win[1] * ak, win[2] * ak, 1f);
            shapes.rect(px + 0.44f * cs, ry + 0.14f * cs, 0.12f * cs, 0.09f * cs);
        }
        // chimney (not on every house) with a snow cap in winter
        if (h1 > 0.30f) {
            float chx = px + (0.64f + 0.06f * (float) h4) * cs;
            float chTop = ry + (style == 0 ? 0.24f : roofH * 0.86f) * cs;
            colored(0.62f, 0.42f, 0.34f);
            shapes.rect(chx, chTop - 0.10f * cs, 0.085f * cs, 0.21f * cs);
            colored(0.48f, 0.33f, 0.27f);
            shapes.rect(chx, chTop + 0.09f * cs, 0.085f * cs, 0.03f * cs);
            if (snow > 0) {
                shapes.setColor(0.95f * snowLight, 0.96f * snowLight, 0.99f * snowLight, snow);
                shapes.rect(chx, chTop + 0.11f * cs, 0.085f * cs, 0.035f * cs);
            }
        }
        // snow on the roof
        if (snow > 0) {
            shapes.setColor(0.95f * snowLight, 0.96f * snowLight, 0.99f * snowLight, snow);
            if (style == 0) shapes.rect(rx0, ry + 0.20f * cs, rw, 0.055f * cs);
            else if (style == 1) shapes.triangle(px + 0.5f * cs, ry + roofH * cs + 0.02f * cs, px + 0.34f * cs, ry + roofH * cs * 0.55f, px + 0.66f * cs, ry + roofH * cs * 0.55f);
            else shapes.triangle(px + 0.5f * cs, ry + roofH * cs + 0.06f * cs, px + 0.36f * cs, ry + 0.17f * cs, px + 0.64f * cs, ry + 0.17f * cs);
        }
        // windows: one in a humble house, two in a wealthier one; warm light pours out at night
        float wk = litWindowK();
        int wins = tier >= 1 ? 2 : 1;
        float wy = py + (inset + 0.17f) * cs, wh = 0.19f * cs;
        float[] wxArr = wins == 2
                ? new float[]{px + (inset + 0.11f) * cs, px + (inset + w - 0.11f - 0.17f) * cs}
                : new float[]{px + (inset + w * 0.5f - 0.085f) * cs};
        for (float wx : wxArr) {
            if (night > 0.05f) {
                float gl = Math.min(1f, night);
                shapes.setColor(1.0f, 0.70f, 0.28f, 0.12f * gl);
                shapes.circle(wx + 0.085f * cs, wy + 0.10f * cs, 0.40f * cs, 16);
                shapes.setColor(1.0f, 0.78f, 0.38f, 0.20f * gl);
                shapes.circle(wx + 0.085f * cs, wy + 0.10f * cs, 0.21f * cs, 14);
            }
            if (tier >= 1) {
                float[] sh = tier >= 2 ? SHUTTER_COLORS[pal % SHUTTER_COLORS.length] : new float[]{0.55f, 0.42f, 0.34f};
                colored(sh[0] * 0.92f, sh[1] * 0.92f, sh[2] * 0.92f);
                shapes.rect(wx - 0.055f * cs, wy, 0.05f * cs, wh);
                shapes.rect(wx + 0.17f * cs, wy, 0.05f * cs, wh);
            }
            shapes.setColor(win[0] * wk, win[1] * wk, win[2] * wk, 1f);
            shapes.rect(wx, wy, 0.17f * cs, wh);
            colored(wall[0] * 0.72f, wall[1] * 0.72f, wall[2] * 0.72f);
            shapes.rect(wx + 0.075f * cs, wy, 0.02f * cs, wh);
            if (tier >= 2 && snow == 0) {
                colored(0.45f, 0.36f, 0.28f);
                shapes.rect(wx - 0.02f * cs, wy - 0.045f * cs, 0.21f * cs, 0.05f * cs);
                colored(0.56f, 0.68f, 0.42f);
                shapes.rect(wx - 0.01f * cs, wy - 0.02f * cs, 0.19f * cs, 0.03f * cs);
                shapes.setColor(0.86f, 0.42f, 0.42f, 1f); shapes.circle(wx + 0.03f * cs, wy + 0.01f * cs, 0.038f * cs, 6);
                shapes.setColor(0.94f, 0.70f, 0.32f, 1f); shapes.circle(wx + 0.085f * cs, wy + 0.02f * cs, 0.038f * cs, 6);
                shapes.setColor(0.90f, 0.56f, 0.62f, 1f); shapes.circle(wx + 0.14f * cs, wy + 0.01f * cs, 0.038f * cs, 6);
            }
        }
        // door and porch step for wealthy homes
        colored(0.42f, 0.30f, 0.22f);
        shapes.rect(px + (0.5f - 0.07f) * cs, py + (inset + 0.02f) * cs, 0.14f * cs, 0.20f * cs);
        if (tier >= 2) {
            colored(0.78f, 0.70f, 0.58f);
            shapes.rect(px + (0.5f - 0.12f) * cs, py + (inset - 0.02f) * cs, 0.24f * cs, 0.05f * cs);
        }
    }

    /**
     * Residents inside buildings are softly translucent (clearly visible, not ghostly); the cursor nearby brings them
     * to full colour (x-ray). Anyone on the street is always drawn at alpha 1.0.
     */
    private static final float INDOOR_ALPHA = 0.52f;
    private static final float XRAY_OUTER_CELLS = 3.0f, XRAY_INNER_CELLS = 1.0f;

    /**
     * True only when the resident should be drawn as being INSIDE a building right now.
     * The core walks a resident to the destination within the same tick that flips the state to "arrived", so during
     * the viewer's glide along that last step (prev -> cur, renderAlpha < 1) the state already says "at the place"
     * while the person is still visibly walking down the street. That is why the previous position is checked too:
     * if the resident's previous spot was not inside this building, they have just arrived and are still on the way
     * (opaque); once a tick starts with them already inside, they settle to the indoor look.
     */
    private boolean agentInsideNow(Agent a) {
        if (a.placeId < 0 || a.task.phase == Task.MOVING) return false;
        if (a.placeId >= sim.buildings.size()) return false;
        Building b = sim.buildings.get(a.placeId);
        return a.prevX >= b.x - 0.15 && a.prevX <= b.x + 1.15 && a.prevY >= b.y - 0.15 && a.prevY <= b.y + 1.15;
    }

    private void drawAgents() {
        float cs = (float) (cellPx * zoom);
        float ar = 0.62f + 0.38f * ambR, ag = 0.62f + 0.38f * ambG, ab = 0.62f + 0.38f * ambB;
        float[] col = new float[3];
        // cursor in world cells: the same frozen point as the hover logic when a demo hover is set
        float cursorSx = demoHoverX >= 0 ? demoHoverX : Gdx.input.getX();
        float cursorSy = demoHoverX >= 0 ? h - demoHoverY : h - Gdx.input.getY();
        double curX = toCellX(cursorSx), curY = toCellY(cursorSy);
        for (Agent a : sim.agents) {
            if (!a.alive) continue;
            double ax = drawCellX(a), ay = drawCellY(a);
            float px = sx(ax);
            float py = sy(ay);
            if (px < -20 || px > w + 20 || py < -20 || py > h + 20) continue;
            // Transparency rule, in full: ONLY a resident who is actually inside a building is faded, and only the
            // cursor nearby (x-ray) reveals them. Anyone on the street — walking, strolling, working, resting, sleeping
            // rough — is at alpha 1.0, always. The task phase is re-checked here so a walker can never be faded even
            // if the core ever left a placeId on them while moving.
            boolean inside = agentInsideNow(a);
            float r = agentDotRadius(a, cs, inside);
            float alpha = 1f;
            if (inside) {
                float k = 0f; // 0 = hidden in the house, 1 = full x-ray
                double d = Math.hypot(ax - curX, ay - curY);
                if (d < XRAY_OUTER_CELLS) k = (float) Math.max(0f, Math.min(1f, (XRAY_OUTER_CELLS - d) / (XRAY_OUTER_CELLS - XRAY_INNER_CELLS)));
                k = k * k * (3f - 2f * k);
                alpha = INDOOR_ALPHA + (1f - INDOOR_ALPHA) * k;
            }
            agentColor(a, col);
            float dim = a.sick ? 0.78f : 1f; // the ill look a little washed out and wear a rose halo
            float er = col[0] * ar * dim, eg = col[1] * ag * dim, eb = col[2] * ab * dim;
            // a flat modern marker: one soft shadow, a thin darker edge of its own colour (never white), and the dot
            shapes.setColor(0.04f, 0.09f, 0.10f, 0.22f * alpha);
            shapes.circle(px + 0.9f, py - 1.1f, r * 1.08f, 12);
            shapes.setColor(er * 0.72f, eg * 0.72f, eb * 0.72f, alpha);
            shapes.circle(px, py, r + 1.05f, 14);
            shapes.setColor(er, eg, eb, alpha);
            shapes.circle(px, py, r, 14);
            if (a.sick) {
                shapes.setColor(0.86f, 0.36f, 0.38f, 0.30f * alpha);
                shapes.circle(px, py, r + 3.0f, 14);
                shapes.setColor(0.86f, 0.36f, 0.38f, 0.95f * alpha);
                float cr = Math.max(1.6f, r * 0.26f);
                shapes.rect(px - cr, py + r + 2.4f, cr * 2f, cr * 0.72f);
                shapes.rect(px - cr * 0.36f, py + r + 2.4f - cr * 0.64f, cr * 0.72f, cr * 2f);
            }
            // ---- moods and feelings, right on the map:
            // newlyweds carry a little heart while out on the street; content residents sparkle now and then;
            // the hungry get a red exclamation mark (the rings of the aggrieved and the rioting are drawn in the line pass)
            if (!inside && a.weddingDay >= 0 && a.spouseId >= 0 && sim.currentDay() - a.weddingDay <= 24) {
                float hs = Math.max(3.0f, Math.min(5.4f, r * 0.72f));
                float bob = 1.0f * (float) Math.sin(uiTime * 3.2f + a.id * 1.3f);
                drawHeartShape(px, py + r + hs * 1.7f + 2.4f + bob, hs, COL_LOVE, 0.96f * alpha);
            } else if (!a.sick && a.age >= params.population.adultAge && a.grievance < 4.0 && a.trust >= 62.0
                    && a.satiety >= 55.0 && a.task.type != TaskType.RIOT) {
                float tw = (float) Math.sin(uiTime * 2.6f + a.id * 1.7f);
                if (tw > 0.45f) {
                    float k = (tw - 0.45f) / 0.55f;
                    float ls = Math.max(1.8f, Math.min(3.2f, r * 0.42f)) * (0.7f + 0.3f * k);
                    drawSpark(px + r * 0.95f, py + r * 1.05f, ls, Math.max(0.7f, ls * 0.34f), 0.9f * k * alpha);
                }
            }
            // the mark shows on a close-up, or for the truly starving at any zoom (otherwise it would crowd the dots)
            if (a.satiety < 14.0 && !a.sick && (cs >= 24.0f || a.satiety < 7.0)) {
                float es = Math.max(1.4f, Math.min(2.4f, r * 0.26f));
                float ex = px, ey = py + r + 2.8f;
                shapes.setColor(0.80f, 0.17f, 0.14f, 0.95f * alpha);
                shapes.rect(ex - es * 0.5f, ey + es * 0.9f, es, es * 2.0f);
                shapes.circle(ex, ey + es * 0.35f, es * 0.62f, 8);
            }
        }
    }

    /** Radius of a resident's dot on the map (children are smaller, people indoors even smaller). */
    private float agentDotRadius(Agent a, float cs, boolean inside) {
        float r = cs * (a.age < params.population.workAge ? 0.17f : 0.25f);
        if (inside) r = Math.min(r, cs * 0.19f); // indoors residents are drawn smaller so they never touch the walls
        return Math.max(2.2f, Math.min(r, 13f));
    }

    /**
     * Rings of mood on the map (line pass, drawn under the selection): a crimson pulsing ring for those who riot on
     * the square, a red ring for the aggrieved (grievance 50+) and a thin red ring around the hungry.
     */
    private void drawMoodRings() {
        float cs = (float) (cellPx * zoom);
        float cursorSx = demoHoverX >= 0 ? demoHoverX : Gdx.input.getX();
        float cursorSy = demoHoverX >= 0 ? h - demoHoverY : h - Gdx.input.getY();
        double curX = toCellX(cursorSx), curY = toCellY(cursorSy);
        for (int i = 0; i < sim.agents.size(); i++) {
            Agent a = sim.agents.get(i);
            if (!a.alive) continue;
            boolean aggrieved = a.grievance >= 50.0;
            boolean hungry = a.satiety < 14.0;
            boolean rioting = a.task.type == TaskType.RIOT;
            if (!aggrieved && !hungry && !rioting) continue;
            boolean inside = agentInsideNow(a);
            double ax = drawCellX(a), ay = drawCellY(a);
            float alpha = 1f;
            if (inside) {
                double d = Math.hypot(ax - curX, ay - curY);
                if (d >= XRAY_OUTER_CELLS) continue;
                float k = (float) Math.max(0f, Math.min(1f, (XRAY_OUTER_CELLS - d) / (XRAY_OUTER_CELLS - XRAY_INNER_CELLS)));
                alpha = INDOOR_ALPHA + (1f - INDOOR_ALPHA) * k;
            }
            float px = sx(ax), py = sy(ay);
            if (px < -20 || px > w + 20 || py < -20 || py > h + 20) continue;
            float r = agentDotRadius(a, cs, inside);
            float ph = a.id * 0.9f;
            if (rioting) {
                float pulse = 0.5f + 0.5f * (float) Math.sin(uiTime * 6.0f + ph);
                Gdx.gl.glLineWidth(2.2f);
                shapes.setColor(0.62f, 0.05f, 0.12f, (0.70f + 0.25f * pulse) * alpha);
                shapes.circle(px, py, r + 3.2f + 1.1f * pulse, 20);
                Gdx.gl.glLineWidth(1.6f);
                shapes.setColor(0.62f, 0.05f, 0.12f, 0.45f * alpha);
                shapes.circle(px, py, r + 6.4f + 1.6f * pulse, 22);
            } else if (aggrieved) {
                float pulse = 0.5f + 0.5f * (float) Math.sin(uiTime * 3.4f + ph);
                Gdx.gl.glLineWidth(1.9f);
                shapes.setColor(0.80f, 0.20f, 0.16f, (0.55f + 0.35f * pulse) * alpha);
                shapes.circle(px, py, r + 2.8f + 0.9f * pulse, 18);
            } else if (hungry) {
                Gdx.gl.glLineWidth(1.8f);
                shapes.setColor(0.90f, 0.35f, 0.22f, 0.72f * alpha);
                shapes.circle(px, py, r + 2.2f, 16);
            }
        }
    }

    /** A short expanding ring where fresh big news happened (line pass): the map answers the chronicle. */
    private void drawBurstRing() {
        if (burstX < 0 || uiTime > burstUntil) return;
        float cs = (float) (cellPx * zoom);
        float t = 1f - Math.max(0f, Math.min(1f, (burstUntil - uiTime) / 2.4f));
        float px = sx(burstX), py = sy(burstY);
        Gdx.gl.glLineWidth(2.4f);
        shapes.setColor(burstColor[0], burstColor[1], burstColor[2], 0.90f * (1f - t));
        shapes.circle(px, py, cs * (0.5f + 2.2f * t), 30);
        Gdx.gl.glLineWidth(1.6f);
        shapes.setColor(burstColor[0], burstColor[1], burstColor[2], 0.55f * (1f - t));
        shapes.circle(px, py, cs * (0.3f + 1.3f * t), 26);
    }

    /** A pulsing ring on the spot where the player jumped from the chronicle (line pass). */
    private void drawPingRing() {
        if (pingX < 0 || uiTime > pingUntil) return;
        float cs = (float) (cellPx * zoom);
        float px = sx(pingX), py = sy(pingY);
        float t = 1f - Math.max(0f, Math.min(1f, (pingUntil - uiTime) / 2.6f));
        Gdx.gl.glLineWidth(2.6f);
        shapes.setColor(GOLD[0], GOLD[1], GOLD[2], 0.95f * (1f - t));
        shapes.circle(px, py, cs * (0.6f + 1.6f * t), 30);
        Gdx.gl.glLineWidth(1.8f);
        shapes.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 0.75f * (1f - t));
        shapes.circle(px, py, cs * (0.3f + 1.0f * t), 26);
    }

    private void agentColor(Agent a, float[] out) {
        float[] c;
        if (a.satiety < 14) c = COL_HUNGRY;
        else {
            switch (a.task.type) {
                case SLEEP -> c = COL_SLEEP;
                case EAT -> c = COL_EAT;
                case BUY -> c = COL_BUY;
                case WORK -> {
                    Org org = a.task.orgId >= 0 ? sim.orgs.get(a.task.orgId) : null;
                    c = (org != null && org.type == Org.Type.SHOP) ? COL_CASHIER : COL_FARM;
                }
                case FIND_JOB -> c = COL_JOB;
                case IDLE, STROLL -> c = COL_IDLE;
                case RIOT -> c = COL_RIOT;
                default -> c = COL_IDLE;
            }
        }
        out[0] = c[0]; out[1] = c[1]; out[2] = c[2];
    }

    private static final float[][] CONFETTI_COLORS = {
            {0.94f, 0.45f, 0.55f}, {0.98f, 0.78f, 0.32f}, {0.30f, 0.66f, 0.72f}, {0.50f, 0.62f, 0.90f}, {0.60f, 0.78f, 0.48f}
    };

    /** Festival days (scheduled or called by the player): coloured confetti drifts down over the town. */
    private void drawFestivalOverlay() {
        if (!sim.isFestivalToday()) return;
        int n = 110;
        for (int i = 0; i < n; i++) {
            float hx = hash01(i, 41, 11), hy = hash01(i, 43, 13);
            float speed = 46f + 50f * hx;
            float fall = (float) ((elapsed * speed + hy * 1300f) % (h + 40f));
            float x = hx * (w + 40f) - 20f + (float) Math.sin(elapsed * 1.3f + i * 1.9f) * 26f;
            float y = h - fall;
            float[] c = CONFETTI_COLORS[i % CONFETTI_COLORS.length];
            float rot = (elapsed * 120f + i * 47f) % 360f;
            // the confetti dims with the daylight like everything else on the map, so a festival night stays a night
            shapes.setColor(c[0] * (0.45f + 0.55f * ambR), c[1] * (0.45f + 0.55f * ambG), c[2] * (0.45f + 0.55f * ambB), 0.90f);
            shapes.rect(x, y, 2f, 3f, 7.6f, 5.0f, 1f, 1f, rot);
        }
    }

    /** Screen-space precipitation: rain streaks, storm drops (with a soft flash now and then) and snowflakes. */
    private void drawWeatherOverlay() {
        Weather wth = sim.weather;
        if (wth == Weather.RAIN || wth == Weather.STORM) {
            boolean storm = wth == Weather.STORM;
            int n = storm ? 170 : 120;
            for (int i = 0; i < n; i++) {
                float hx = hash01(i, 11, 3), hy = hash01(i, 13, 5);
                float speed = 780f + 520f * hx;
                float fall = (float) ((elapsed * speed + hy * 2200f) % (h + 50f));
                float x = hx * (w + 40f) - 20f + fall * 0.10f;
                float y = h - fall;
                shapes.setColor(0.86f, 0.92f, 1.0f, storm ? 0.30f : 0.36f);
                shapes.rect(x, y, 1.6f, storm ? 22f : 15f);
            }
            if (storm && (elapsed * 0.9f) % 3.5f < 0.11f) {
                shapes.setColor(0.95f, 0.97f, 1.0f, 0.12f);
                shapes.rect(0, 0, w, h);
            }
        } else if (wth == Weather.SNOW) {
            for (int i = 0; i < 150; i++) {
                float hx = hash01(i, 21, 7), hy = hash01(i, 23, 9);
                float speed = 46f + 52f * hx;
                float fall = (float) ((elapsed * speed + hy * 1400f) % (h + 30f));
                float x = hx * w + (float) Math.sin(elapsed * 0.9f + i * 1.7f) * 16f;
                float y = h - fall;
                shapes.setColor(1f, 1f, 1f, 0.82f);
                shapes.circle(x, y, 1.5f + 1.3f * hy, 8);
            }
        }
    }

    /**
     * Selection highlight: the selected resident or building, the people attached to it (household members or the
     * workplace staff), and thin link lines from the building to those people.
     */
    // shared scratch of the selection highlighter (glow in the filled pass, strokes in the line pass)
    private Building selAnchor;
    private Agent selPrimary;
    private final java.util.ArrayList<Agent> selRelated = new java.util.ArrayList<>();
    private double selCurX = 0, selCurY = 0;
    private static final float[] SEL_INK = {0.00f, 0.31f, 0.35f}; // deep teal reads well on the pastel map and roofs

    /** Works out what is highlighted: the selected object (or home) and the people related to it. */
    private void collectSelection() {
        selAnchor = null;
        selPrimary = null;
        selRelated.clear();
        float cursorSx = demoHoverX >= 0 ? demoHoverX : Gdx.input.getX();
        float cursorSy = demoHoverX >= 0 ? h - demoHoverY : h - Gdx.input.getY();
        selCurX = toCellX(cursorSx);
        selCurY = toCellY(cursorSy);
        if (residentSelected()) {
            selPrimary = sim.agents.get(selectedAgent);
            Household hh = sim.households.get(selPrimary.householdId);
            if (hh.homeBuilding >= 0 && hh.homeBuilding < sim.buildings.size()) selAnchor = sim.buildings.get(hh.homeBuilding);
            for (int id : hh.members) {
                Agent m = sim.agents.get(id);
                if (m.alive) selRelated.add(m);
            }
        } else if (infoCardVisible()) {
            Building b = sim.buildings.get(selectedBuilding);
            selAnchor = b;
            if (b.type == Building.Type.HOUSE) {
                if (b.householdId >= 0 && b.householdId < sim.households.size()) {
                    for (int id : sim.households.get(b.householdId).members) {
                        Agent m = sim.agents.get(id);
                        if (m.alive) selRelated.add(m);
                    }
                }
            } else if (b.orgId >= 0 && b.orgId < sim.orgs.size()) {
                Org org = sim.orgs.get(b.orgId);
                for (Org.Slot sl : org.slots) {
                    if (selRelated.size() >= 14) break; // big farms: show the first brigade members, not a spider web
                    if (sl.workerId < 0) continue;
                    Agent w = sim.agents.get(sl.workerId);
                    if (w.alive) selRelated.add(w);
                }
            }
            // the person we arrived from (e.g. "Работа" in their card) is ringed thicker and never lost among staff
            if (belongsToBuilding(b, infoFocusAgent)) {
                Agent f = sim.agents.get(infoFocusAgent);
                if (!selRelated.contains(f)) {
                    if (selRelated.size() >= 14) selRelated.remove(selRelated.size() - 1);
                    selRelated.add(f);
                }
                selPrimary = f;
            }
        }
    }

    /** True when the resident is actually inside a building (the only case that gets any fade). */
    private boolean agentIndoors(Agent a) {
        return agentInsideNow(a);
    }

    /** How visible a resident currently is: 1 on the street, 0..1 indoors depending on the cursor x-ray. */
    private double selReveal(Agent a) {
        if (!agentIndoors(a)) return 1.0;
        double d = Math.hypot(drawCellX(a) - selCurX, drawCellY(a) - selCurY);
        if (d >= XRAY_OUTER_CELLS) return 0.0;
        double k = Math.max(0.0, Math.min(1.0, (XRAY_OUTER_CELLS - d) / (XRAY_OUTER_CELLS - XRAY_INNER_CELLS)));
        return k * k * (3.0 - 2.0 * k);
    }

    /** A hidden resident (indoors, away from the cursor) is skipped by the highlight: no rings around empty houses. */
    private boolean selShown(Agent a) {
        return selReveal(a) > 0.35;
    }

    private float selRingRadius(Agent a, float cs, boolean inside) {
        float r = Math.max(7.0f, cs * (inside ? 0.22f : 0.33f));
        if (a.age < params.population.workAge) r *= 0.72f;
        return r;
    }

    /** Filled soft accent under the selected object and its visible people (drawn on the map, under the residents). */
    private void drawSelectionGlow() {
        collectSelection();
        if (selAnchor == null && selPrimary == null) return;
        float cs = (float) (cellPx * zoom);
        if (selAnchor != null) {
            float px = sx(selAnchor.x), py = sy(selAnchor.y), pad = cs * 0.20f;
            shapes.setColor(SEL_INK[0], SEL_INK[1], SEL_INK[2], 0.13f);
            roundRect(px - pad, py - pad, cs + 2f * pad, cs + 2f * pad, 6.5f);
        }
        for (Agent m : selRelated) {
            if (!selShown(m)) continue;
            boolean isPrimary = m == selPrimary;
            float mx = sx(drawCellX(m)), my = sy(drawCellY(m));
            float r = selRingRadius(m, cs, agentIndoors(m));
            shapes.setColor(SEL_INK[0], SEL_INK[1], SEL_INK[2], isPrimary ? 0.18f : 0.11f);
            shapes.circle(mx, my, r + (isPrimary ? 5.2f : 4.4f), 26);
        }
        if (infoHoverAgent >= 0 && infoHoverAgent < sim.agents.size() && sim.agents.get(infoHoverAgent).alive) {
            Agent hv = sim.agents.get(infoHoverAgent);
            if (selShown(hv)) {
                float hx = sx(drawCellX(hv)), hy = sy(drawCellY(hv));
                float hr = selRingRadius(hv, cs, agentIndoors(hv));
                shapes.setColor(SEL_INK[0], SEL_INK[1], SEL_INK[2], 0.13f);
                shapes.circle(hx, hy, hr + 4.4f, 26);
            }
        }
    }

    /** Rounded-rect perimeter drawn with thin line segments (the Line pass cannot fill, so the frame is stroked). */
    private void roundRectLine(float x, float y, float ww, float hh, float r, int seg) {
        float[] px = new float[4 * (seg + 1)];
        float[] py = new float[4 * (seg + 1)];
        int n = 0;
        float[][] corners = {{x + ww - r, y + r, -90f}, {x + ww - r, y + hh - r, 0f}, {x + r, y + hh - r, 90f}, {x + r, y + r, 180f}};
        for (float[] c : corners) {
            for (int i = 0; i <= seg; i++) {
                double ang = Math.toRadians(c[2] + 90.0 * i / seg);
                px[n] = c[0] + (float) Math.cos(ang) * r;
                py[n] = c[1] + (float) Math.sin(ang) * r;
                n++;
            }
        }
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            shapes.line(px[i], py[i], px[j], py[j]);
        }
    }

    /** Crisp Material strokes over the map: rounded frame on the object, thin links and clean rings on visible people. */
    private void drawSelectionRing() {
        collectSelection();
        if (selAnchor == null && selPrimary == null) return;
        float cs = (float) (cellPx * zoom);
        float ax = 0, ay = 0;
        if (selAnchor != null) {
            ax = sx(selAnchor.x + 0.5);
            ay = sy(selAnchor.y + 0.5);
            Gdx.gl.glLineWidth(1.6f);
            shapes.setColor(SEL_INK[0], SEL_INK[1], SEL_INK[2], 0.38f);
            for (Agent m : selRelated) {
                if (!selShown(m)) continue;
                float mx = sx(drawCellX(m)), my = sy(drawCellY(m));
                if (Math.abs(mx - ax) + Math.abs(my - ay) > 9f) shapes.line(ax, ay, mx, my);
            }
        }
        for (Agent m : selRelated) {
            if (!selShown(m)) continue;
            boolean isPrimary = m == selPrimary;
            float mx = sx(drawCellX(m)), my = sy(drawCellY(m));
            float r = selRingRadius(m, cs, agentIndoors(m));
            Gdx.gl.glLineWidth(isPrimary ? 2.8f : 2.0f);
            shapes.setColor(SEL_INK[0], SEL_INK[1], SEL_INK[2], isPrimary ? 1f : 0.82f);
            shapes.circle(mx, my, r, 28);
        }
        if (selAnchor != null) {
            float px = sx(selAnchor.x), py = sy(selAnchor.y), pad = cs * 0.20f;
            Gdx.gl.glLineWidth(2.2f);
            shapes.setColor(SEL_INK[0], SEL_INK[1], SEL_INK[2], 0.95f);
            roundRectLine(px - pad, py - pad, cs + 2f * pad, cs + 2f * pad, 6.5f, 4);
        }
        // hovering a person in the house/workplace list lights up that person on the map (when they are visible)
        if (infoHoverAgent >= 0 && infoHoverAgent < sim.agents.size() && sim.agents.get(infoHoverAgent).alive) {
            Agent hv = sim.agents.get(infoHoverAgent);
            if (selShown(hv)) {
                float hx = sx(drawCellX(hv)), hy = sy(drawCellY(hv));
                float hr = selRingRadius(hv, cs, agentIndoors(hv));
                Gdx.gl.glLineWidth(2.2f);
                shapes.setColor(SEL_INK[0], SEL_INK[1], SEL_INK[2], 0.95f);
                shapes.circle(hx, hy, hr, 28);
            }
        }
        Gdx.gl.glLineWidth(1f);
    }

    // =====================================================================
    // HUD: Material cards, chips, weather icon
    // =====================================================================

    private void roundRect(float x, float y, float ww, float hh, float r) {
        shapes.rect(x + r, y, ww - 2 * r, hh);
        shapes.rect(x, y + r, ww, hh - 2 * r);
        shapes.circle(x + r, y + r, r, 14);
        shapes.circle(x + ww - r, y + r, r, 14);
        shapes.circle(x + r, y + hh - r, r, 14);
        shapes.circle(x + ww - r, y + hh - r, r, 14);
    }

    /** Colour mixed from fg at the given opacity over an opaque bg. */
    private static float[] mix(float[] fg, float alpha, float[] bg) {
        return new float[]{bg[0] + (fg[0] - bg[0]) * alpha, bg[1] + (fg[1] - bg[1]) * alpha, bg[2] + (fg[2] - bg[2]) * alpha};
    }

    /**
     * Rounded rect painted with a translucent colour over a known opaque background. The alpha is resolved into an
     * opaque colour first, because {@link #roundRect} is built from overlapping primitives and a raw alpha would be
     * applied twice in the overlapping caps, leaving darker circles at the ends of the pill.
     */
    private void roundRectOver(float x, float y, float ww, float hh, float r, float cr, float cg, float cb, float alpha, float[] bg) {
        shapes.setColor(bg[0] + (cr - bg[0]) * alpha, bg[1] + (cg - bg[1]) * alpha, bg[2] + (cb - bg[2]) * alpha, 1f);
        roundRect(x, y, ww, hh, r);
    }

    /**
     * Opaque sheet with a solid hairline border. Nothing here is translucent on purpose: {@link #roundRect} is built
     * from overlapping rectangles and circles, and any alpha < 1 would be blended twice in the overlaps, leaving
     * darker seam artefacts at the rounded corners.
     */
    private static final float[] CARD_BORDER = mix(OUTLINE, 0.42f, SURFACE);
    private static final float[] HOVER_RING = mix(PRIMARY, 0.85f, SURFACE);   // opaque hover outline over a card surface

    private void card(float x, float y, float ww, float hh) {
        shapes.setColor(CARD_BORDER[0], CARD_BORDER[1], CARD_BORDER[2], 1f);
        roundRect(x - 1.2f, y - 1.2f, ww + 2.4f, hh + 2.4f, CARD_R + 1.2f);
        shapes.setColor(SURFACE[0], SURFACE[1], SURFACE[2], 1f);
        roundRect(x, y, ww, hh, CARD_R);
    }

    /**
     * Clips all following drawing (shapes and text alike) to a rectangle in HUD coordinates, always intersected with
     * the area below the top app bar. Used while panels slide: text is drawn in a single batch after every shape, so
     * without clipping it would paint over the panel that is sliding above it; the scissor keeps text/seams inside
     * the moving sheet and makes the rail's/summary's text disappear exactly where the sheet edge covers it.
     */
    private void scissorOn(float x, float y, float ww, float hh) {
        // text is deferred in the SpriteBatch, so whatever is already queued must be flushed under the OLD clip first
        if (batch != null && batch.isDrawing()) batch.flush();
        float sc = (float) Gdx.graphics.getBackBufferHeight() / h;
        float topLimit = h - TOPBAR_H;
        float xa = Math.max(0f, x), ya = Math.max(0f, y);
        float xb = Math.min(w, x + ww), yb = Math.min(Math.min(h, topLimit), y + hh);
        int ix = Math.round(xa * sc), iy = Math.round(ya * sc);
        int iw = Math.max(0, Math.round(xb * sc) - ix), ih = Math.max(0, Math.round(yb * sc) - iy);
        Gdx.gl.glEnable(GL20.GL_SCISSOR_TEST);
        Gdx.gl.glScissor(ix, iy, iw, ih);
    }

    /** Restores the default HUD clip: the whole window below the top app bar. */
    private void scissorBase() {
        scissorOn(0f, 0f, w, h - TOPBAR_H);
    }

    private void scissorOff() {
        if (batch != null && batch.isDrawing()) batch.flush();
        Gdx.gl.glDisable(GL20.GL_SCISSOR_TEST);
    }

    /** The visible rectangle of the chart wing (keeps its shapes, line and text inside the moving / unfolding wing). */
    private void scissorWing() {
        if (chartOrigin == 2) {
            // unfolds downward from under the compact card: from the top edge down to the reveal line; the clip
            // reaches a little below the line so the handle riding the moving bottom edge stays visible
            float top = chartTop2() + 2f, rev = chartRevealY() - 32f;
            scissorOn(chartXNow() - 4f, rev, CHART_W + 8f, top - rev);
        } else {
            // slides out to the right from behind the summary: the part still behind the summary is clipped away
            float xa = Math.max(chartXNow(), sumRightNow()), ya = chartYNow(), xb = chartXNow() + CHART_W + 4f, yb = ya + chartHNow() + 4f;
            scissorOn(xa, ya, xb - xa, yb - ya);
        }
    }

    /**
     * Pill-shaped grab handle: opaque surface / primary fill with an opaque accent ring and a clean chevron.
     * dir: 0 up, 1 down, 2 left, 3 right (the way the chevron points).
     */
    private void drawHandle(float hx, float hy, float hw, float hh, int dir, boolean hover) {
        float r = Math.min(hw, hh) * 0.5f;
        float[] chevron;
        if (hover) {
            // hover / active: solid accent pill with a white chevron
            shapes.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
            roundRect(hx - 2.2f, hy - 2.2f, hw + 4.4f, hh + 4.4f, r + 2.2f);
            float[] hovFill = mix(PRIMARY, 0.86f, ON_PRIMARY);
            shapes.setColor(hovFill[0], hovFill[1], hovFill[2], 1f);
            roundRect(hx, hy, hw, hh, r);
            chevron = ON_PRIMARY;
        } else {
            // resting: white pill with a bold 2.2 px accent outline and a thick accent chevron
            shapes.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
            roundRect(hx - 2.2f, hy - 2.2f, hw + 4.4f, hh + 4.4f, r + 2.2f);
            shapes.setColor(SURFACE[0], SURFACE[1], SURFACE[2], 1f);
            roundRect(hx, hy, hw, hh, r);
            chevron = PRIMARY;
        }
        float cx = hx + hw * 0.5f, cy = hy + hh * 0.5f;
        float dx = dir == 2 ? -1f : (dir == 3 ? 1f : 0f);
        float dy = dir == 0 ? 1f : (dir == 1 ? -1f : 0f);
        float reach = Math.min(hw, hh) >= 60f ? 9.2f : 6.4f;   // longer handles get a slightly larger chevron
        float tipX = cx + dx * (reach * 0.62f), tipY = cy + dy * (reach * 0.62f);
        float baseX = cx - dx * (reach * 0.24f), baseY = cy - dy * (reach * 0.24f);
        float wing = reach * 0.68f;
        shapes.setColor(chevron[0], chevron[1], chevron[2], 1f);
        shapes.rectLine(baseX - dy * wing, baseY + dx * wing, tipX, tipY, 3.3f);
        shapes.rectLine(baseX + dy * wing, baseY - dx * wing, tipX, tipY, 3.3f);
    }

    /** A flat resident-colour dot (no white rim, the palette is deep enough to read on any surface). */
    private void drawLegendDot(float cx, float cy, float[] c) {
        shapes.setColor(c[0], c[1], c[2], 1f);
        shapes.circle(cx, cy, 5.8f, 16);
    }

    /** A ring sample on a HUD card (outer disc + inner cut-out in the card colour). */
    private void drawLegendRing(float cx, float cy, float rOuter, float rInner, float[] c) {
        shapes.setColor(c[0], c[1], c[2], 1f);
        shapes.circle(cx, cy, rOuter, 18);
        shapes.setColor(SURFACE[0], SURFACE[1], SURFACE[2], 1f);
        shapes.circle(cx, cy, rInner, 18);
    }

    /** A small heart built from two circles and a triangle (newlyweds on the map). */
    private void drawHeartShape(float cx, float cy, float s, float[] c, float alpha) {
        shapes.setColor(c[0], c[1], c[2], alpha);
        shapes.circle(cx - s * 0.48f, cy + s * 0.28f, s * 0.55f, 12);
        shapes.circle(cx + s * 0.48f, cy + s * 0.28f, s * 0.55f, 12);
        shapes.triangle(cx - s * 0.99f, cy + s * 0.16f, cx + s * 0.99f, cy + s * 0.16f, cx, cy - s * 1.05f);
    }

    /** A tiny four-point spark of contentment. */
    private void drawSpark(float cx, float cy, float len, float thick, float alpha) {
        shapes.setColor(1.0f, 0.84f, 0.40f, alpha);
        shapes.rect(cx - len, cy - thick * 0.5f, len * 2f, thick);
        shapes.rect(cx - thick * 0.5f, cy - len, thick, len * 2f);
    }

    private void divider(float x, float y, float ww) {
        shapes.setColor(OUTLINE[0], OUTLINE[1], OUTLINE[2], 0.26f);
        shapes.rect(x, y, ww, 1.2f);
    }

    private static float[] weatherContainer(Weather w) {
        return switch (w) {
            case CLEAR -> new float[]{0.976f, 0.910f, 0.722f};
            case CLOUDY -> new float[]{0.882f, 0.871f, 0.831f};
            case RAIN -> new float[]{0.804f, 0.871f, 0.925f};
            case STORM -> new float[]{0.741f, 0.776f, 0.871f};
            case DROUGHT -> new float[]{0.969f, 0.847f, 0.667f};
            case SNOW -> new float[]{0.875f, 0.918f, 0.957f};
            case FROST -> new float[]{0.827f, 0.898f, 0.957f};
        };
    }

    // ---- geometry of the sheets (all in libGDX up coordinates, y = 0 at the bottom of the window)

    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }

    private static float slideEase(float t) {
        t = Math.max(0f, Math.min(1f, t));
        return t * t * (3f - 2f * t);
    }

    private static float approach(float cur, float target, float step) {
        return cur < target ? Math.min(target, cur + step) : Math.max(target, cur - step);
    }

    private void updateUiAnim(float dt) {
        summaryAnim = approach(summaryAnim, summaryExpanded ? 1f : 0f, dt / 0.24f);
        cardAnim = approach(cardAnim, cardExpanded ? 1f : 0f, dt / 0.24f);
        if (cardSheetVisible()) cardHNow += (cardHTarget - cardHNow) * Math.min(1f, dt * 15f);   // tab switch: height glides
        legendAnim = approach(legendAnim, legendExpanded ? 1f : 0f, dt / 0.22f);
        // a card-owned chart waits until the expanded card has folded back to compact, then unfolds below it
        boolean chartHeld = chartFlyOpen && chartOrigin == 2 && cardAnim > 0.05f;
        chartFlyAnim = approach(chartFlyAnim, chartFlyOpen && !chartHeld ? 1f : 0f, dt / 0.24f);
        if (!chartFlyOpen && chartRestoreCard && chartOrigin == 2 && chartFlyAnim <= 0.0001f && cardAnim <= 0.02f) {
            chartRestoreCard = false;
            cardExpanded = true;      // the expanded card returns after its chart has folded back into it
        }
        upravaAnim = approach(upravaAnim, upravaExpanded ? 1f : 0f, dt / 0.22f);
        chronAnim = approach(chronAnim, chronExpanded ? 1f : 0f, dt / 0.22f);
    }

    private boolean summarySheetVisible() { return summaryAnim > 0.0001f; }
    private boolean cardSheetVisible() { return cardAnim > 0.0001f; }
    private boolean legendSheetVisible() { return legendAnim > 0.0001f; }

    /** Smooth progress of the summary: 0 = collapsed rail, 1 = full sheet. */
    private float sumEase() { return slideEase(summaryAnim); }
    /** Right edge of the summary in its current form (the chart wing and the top card align to it). */
    private float sumRightNow() { return PANEL_X + lerp(RAIL_W, PANEL_W, sumEase()); }
    /** Height of the summary in its current form. */
    private float sumHNow() { return lerp(RAIL_H, PANEL_H, sumEase()); }

    // --- summary: left edge, vertically centred; the rail stays put, the full sheet slides out of the left edge
    private float railXNow() { return PANEL_X; }
    private float railY() { return (h - RAIL_H) * 0.5f; }
    private float sumY() { return (h - PANEL_H) * 0.5f; }
    private float sumX() { return PANEL_X - (1f - slideEase(summaryAnim)) * (PANEL_W + 24f); }
    private float sumSectionY() { return sumY() + PANEL_H - 102f; }   // bottom edge of the 24 px strip under the tabs
    private float sumContentTop() { return sumY() + PANEL_H - 110f; }  // top edge of tiles
    private float sumRowsStart() { return sumY() + PANEL_H - 126f; }   // first baseline of the list view
    private static final float SUM_PAD = 24f;                          // content inset of the summary sheet

    // --- info card: top centre of the workspace right of the summary; the full sheet drops from the top edge
    private float cardCenterX() { return (sumRightNow() + (w - RIGHT_RAIL)) * 0.5f; }
    private float cardBaseX() { return cardCenterX() - CARD_W * 0.5f; }
    /** Resting top edge of the card column, right under the top bar. */
    private float cardRestTop() { return h - TOPBAR_H - CARD_TOP_GAP; }
    /**
     * Bottom edge of the expanded sheet (its height is cardHNow: it fits the content of the open tab, between
     * CARD_MIN_H and CARD_H). At rest it sits under the top bar; while opening it starts completely above the
     * screen and drops straight down over the compact card.
     */
    private float expandedCardY() {
        return cardRestTop() - cardHNow + (1f - slideEase(cardAnim)) * (cardHNow + 90f);
    }
    /** Top edge of the expanded sheet while it slides; every line of the sheet content is laid out from here. */
    private float sheetTop() { return expandedCardY() + cardHNow; }
    /** The compact card always rests under the top bar, even while the full sheet drops over / rises off it. */
    private float compactCardY() { return cardRestTop() - CARD_COMPACT_H; }
    private float compactCardTop() { return cardRestTop(); }
    private float compactNavY() { return compactCardTop() - 58f; }
    private float cardXNow() { return cardBaseX(); }
    private float compactXNow() { return cardBaseX(); }
    private float cardYNow() { return cardSheetVisible() ? expandedCardY() : compactCardY(); }

    // --- chart wing. Origin 1 (a figure of the summary): sits right beside the summary, same height as the summary,
    //     slides out from behind it. Origin 2 (a figure of the top card): hangs in the card's own column right
    //     below the compact card and UNFOLDS DOWNWARD from under it.
    private float chartBaseX() { return sumRightNow() + CHART_GAP; }
    private float chartY() { return (h - sumHNow()) * 0.5f; }
    /** Top edge of the card-owned chart: right under the compact card (below the card's hanging handle). */
    private float chartTop2() { return compactCardY() - HANDLE_SHORT - 8f; }
    /** Height of the wing in the current form: the summary's visual height, capped so the card chart fits the window. */
    private float chartHNow() {
        // leave room under the card's chart for its caption and for the chronicle ticker at the bottom edge
        if (chartOrigin == 2) return Math.max(220f, Math.min(sumHNow(), chartTop2() - 104f));
        return sumHNow();
    }
    private float chartXNow() {
        if (chartOrigin == 2) return cardBaseX();
        return chartBaseX() - (1f - slideEase(chartFlyAnim)) * 110f;
    }
    private float chartYNow() {
        if (chartOrigin == 2) return chartTop2() - chartHNow();
        return chartY();
    }
    /** Bottom edge of the card-owned chart while it unfolds: travels from the card down to the resting bottom. */
    private float chartRevealY() {
        if (chartOrigin != 2) return chartYNow();
        return chartTop2() - slideEase(chartFlyAnim) * chartHNow();
    }

    // --- bottom corners: pills at the bottom edge, their sheets rise from the bottom edge above the pills
    private float legendPillX() { return w - LEGEND_PILL_W - 16f; }
    private float legendPillY() { return CONTROLS_Y; }
    private float legendXFull() { return w - LEGEND_W - 16f; }
    private float legendXNow() { return legendXFull(); }
    private float legendSheetYFull() { return CONTROLS_Y + PILL_H + SHEET_GAP; }
    /** At rest the sheet sits above the pill; closed it is completely below the bottom edge (nothing peeks out). */
    private float legendSheetYNow() { return legendSheetYFull() - (1f - slideEase(legendAnim)) * (LEGEND_H + legendSheetYFull() + 10f); }
    private float upravaPillX() { return 16f; }
    private float upravaPillY() { return CONTROLS_Y; }
    private float upravaYFull() { return CONTROLS_Y + PILL_H + SHEET_GAP; }
    private float upravaY() { return upravaYFull() - (1f - slideEase(upravaAnim)) * (UPRAVA_H + upravaYFull() + 10f); }
    private float upravaXNow() { return 16f; }

    // --- bottom centre: the chronicle ticker sits between the Uprava and Legend pills; its sheet rises above it
    private float chronPillW() {
        float avail = legendPillX() - (upravaPillX() + UPRAVA_PILL_W) - 28f;
        return Math.max(300f, Math.min(780f, avail));
    }
    private float chronPillX() { return (upravaPillX() + UPRAVA_PILL_W + legendPillX()) * 0.5f - chronPillW() * 0.5f; }
    private float chronPillY() { return CONTROLS_Y; }
    private float chronXNow() {
        float x = chronPillX() + (chronPillW() - CHRON_W) * 0.5f;
        return Math.max(8f, Math.min(w - CHRON_W - 8f, x));
    }
    private float chronYFull() { return CONTROLS_Y + PILL_H + SHEET_GAP; }
    private float chronYNow() { return chronYFull() - (1f - slideEase(chronAnim)) * (CHRON_H + chronYFull() + 10f); }
    private boolean chronSheetVisible() { return chronAnim > 0.0001f; }

    // --- vertical speed rail on the right edge (pause at the bottom, the fastest preset at the top)
    private float speedX() { return w - SPEED_W - 12f; }
    private float speedY() { return h - TOPBAR_H - SPEED_H - 10f; }
    /** y of the i-th speed stop: pause at the bottom, the fastest preset at the top. */
    private float speedStopY(int i) { return speedY() + 40f + i * (SPEED_H - 80f) / (SPEED_STOPS - 1); }

    // =====================================================================
    // Chronicle ticker, agenda and town rating
    // =====================================================================

    /** Layout of the chronicle sheet rows, the ticker line and its grab handle (once per frame, before shapes). */
    private void layoutChronicle() {
        refreshTicker();
        // fresh big news with a place on the map: a short burst ring marks where it happened
        Simulation.ChronicleEvent fresh = sim.chronicle.peekLast();
        if (fresh != null && fresh.seq > burstSeenSeq) {
            if (burstSeenSeq >= 0) {
                for (Simulation.ChronicleEvent ev : sim.chronicle) {
                    if (ev.seq > burstSeenSeq && ev.tier >= 2 && ev.x >= 0) {
                        burstX = ev.x; burstY = ev.y; burstUntil = uiTime + 2.4f;
                        float[] bc = chronicleColor(ev.kind);
                        burstColor = new float[]{bc[0], bc[1], bc[2]};
                    }
                }
            }
            burstSeenSeq = fresh.seq;
        }
        chronShown.clear();
        var it = sim.chronicle.descendingIterator();
        while (it.hasNext() && chronShown.size() < CHRON_ROWS) chronShown.add(it.next());
        chronRowCount = chronShown.size();
        float cxP = chronXNow(), top = chronYNow() + CHRON_H - 226f;
        for (int i = 0; i < chronRowCount; i++) {
            chronRowX[i] = cxP + 16f;
            chronRowY[i] = top - (i + 1) * 26f + 1f;
            chronRowW[i] = CHRON_W - 32f;
            chronRowH[i] = 25f;
        }
        chronCollapseX = cxP + (CHRON_W - HANDLE_LONG) * 0.5f;
        chronCollapseY = chronYNow() + CHRON_H - 20f;
        if (pingX >= 0 && uiTime > pingUntil) { pingX = -1; pingY = -1; }
    }

    /** Colour of the chronicle dot by the kind of news. */
    private static float[] chronicleColor(String kind) {
        if (kind == null) return OUTLINE;
        return switch (kind) {
            case "riot", "crackdown", "war" -> new float[]{0.72f, 0.09f, 0.18f};
            case "concession", "dole", "sekvestr" -> new float[]{0.85f, 0.45f, 0.12f};
            case "wedding" -> new float[]{0.86f, 0.25f, 0.42f};
            case "festival", "goal" -> GOLD;
            case "build", "council", "order", "road", "district", "split", "peace", "advice" -> PRIMARY;
            case "newcomer" -> new float[]{0.26f, 0.42f, 0.72f};
            default -> OUTLINE;
        };
    }

    private String shortDate(int day) {
        int doy = Math.max(0, day) % params.sim.daysPerYear;
        int mon = Math.min(11, Math.max(0, doy / 30));
        return (doy % 30 + 1) + " " + MONTHS_SHORT[mon];
    }

    private void setTicker(Simulation.ChronicleEvent ev) {
        tickerKind = ev.kind; tickerTier = ev.tier; tickerText = ev.text; tickerDate = shortDate(ev.day); tickerSeq = ev.seq;
    }

    /**
     * Picks what the bottom ticker shows: the newest news, but big news (tier 2) is held longer and may interrupt
     * ordinary lines; on quiet days the ticker alternates between the latest event and a piece of advice.
     */
    private void refreshTicker() {
        Simulation.ChronicleEvent newest = sim.chronicle.peekLast();
        if (newest == null) {
            String adv = adviceNow();
            tickerAdvice = true;
            tickerKind = "advice"; tickerTier = 1; tickerDate = ""; tickerSeq = 0;
            tickerText = adv != null ? adv : "Городок просыпается: жители идут на работу и на площадь";
            return;
        }
        if (tickerSeq < 0) {
            setTicker(newest);
            tickerAdvice = false;
            tickerSince = uiTime;
            return;
        }
        if (newest.seq > tickerSeq) {
            Simulation.ChronicleEvent big = null;
            for (Simulation.ChronicleEvent ev : sim.chronicle) if (ev.seq > tickerSeq && ev.tier >= 2) big = ev;
            Simulation.ChronicleEvent cand = big != null ? big : newest;
            float age = uiTime - tickerSince;
            float minShow = tickerTier >= 2 && !tickerAdvice ? 2.4f : 1.4f;
            if (cand.tier >= 2 && (tickerAdvice || tickerTier < 2)) minShow = 0.8f;
            if (age >= minShow) {
                setTicker(cand);
                tickerAdvice = false;
                tickerSince = uiTime;
            }
            return;
        }
        // no fresh news: after a few quiet seconds show a piece of advice, then return to the latest line
        if (!tickerAdvice && uiTime - tickerSince > 5.0f) {
            String adv = adviceNow();
            if (adv != null) {
                tickerAdvice = true;
                tickerKind = "advice"; tickerTier = 1; tickerText = adv; tickerDate = ""; tickerSince = uiTime;
            }
        } else if (tickerAdvice && uiTime - tickerSince > 6.5f) {
            tickerAdvice = false;
            setTicker(newest);
            tickerSince = uiTime;
        }
    }

    /** One contextual hint for the player, chosen from what the town needs most right now (null = nothing to say). */
    private String adviceNow() {
        if (aliveCount() == 0) return null;
        if (sim.rioting) return "Бунт на площади! Откройте управу и выдайте хлебную выдачу — она гасит смуту";
        if (sim.sekvestr) return "Секвестр: казна в долгу. Поднимите налог в управе или перестаньте заказывать стройки";
        double thr = params.unrest.riotThreshold;
        if (sim.unrest >= thr - 15.0) {
            return "Смута " + Math.round(sim.unrest) + " из " + Math.round(thr) + " — до бунта недалеко. Снизьте налог или выдайте хлеб";
        }
        double sat = 0, griev = 0; int pop = 0;
        for (int i = 0; i < sim.agents.size(); i++) {
            Agent a = sim.agents.get(i);
            if (!a.alive) continue;
            sat += a.satiety; griev += a.grievance; pop++;
        }
        if (pop > 0 && sat / pop < 52.0) return "Жители недоедают: закажите лавку или выдайте хлебную выдачу";
        if (pop > 0 && griev / pop > 14.0) return "Обида копится: снизьте налог, устройте праздник или выдайте хлеб";
        if (sim.treasury < -1500.0 && sim.orders.isEmpty()) return "Казна в минусе: поднимите налог на 1–2% — или включите «Город строит сам»";
        if (!sim.goals.isEmpty()) {
            Simulation.Goal g = sim.goals.get(0);
            return "Повестка управы: «" + g.text + "» — " + Math.round(sim.goalProgress(g) * 100.0) + "%, " + g.rewardText();
        }
        return "Заказывайте лавки, школы и фонари в управе; меняйте налог под казну — и следите за хроникой";
    }

    /** A click on a news row: the camera moves to the place of the event, a pulsing ping marks it, the sheet folds. */
    private void focusOnEvent(Simulation.ChronicleEvent ev) {
        if (ev.x < 0 || ev.y < 0) return;
        camX = ev.x; camY = ev.y;
        zoom = Math.max(zoom, 1.8);
        clampCamera();
        pingX = ev.x; pingY = ev.y; pingUntil = uiTime + 2.6f;
        chronExpanded = false;
    }

    private void layoutTopBar() {
        // simulated time with seconds: the sub-tick progress fills the gap between 10-minute ticks
        int tod = sim.tickOfDay();
        double frac = (tickAcc >= 0.0 && tickAcc < 1.0) ? tickAcc : 0.0;
        int totalSec = (int) Math.floor((tod + frac) * (86_400.0 / params.sim.ticksPerDay)) % 86_400;
        int hour = totalSec / 3600, minute = (totalSec % 3600) / 60, second = totalSec % 60;
        glyphs.setText(fontTitle, "УЕЗД");
        float titleW = glyphs.width;
        float x = 54f + titleW + 18f;
        titleEndX = x;
        chipCount = 0;
        addChip(sim.dateLabel(), 0, x);
        if (chipCount > 0) x = chipX[chipCount - 1] + chipW[chipCount - 1] + 8f;
        addChip(sim.seasonLabel(), 0, x);
        if (chipCount > 0) x = chipX[chipCount - 1] + chipW[chipCount - 1] + 8f;
        addChip(String.format(Locale.ROOT, "%02d:%02d:%02d · %s", hour, minute, second, periodName(hour)), 0, x);
        if (chipCount > 0) x = chipX[chipCount - 1] + chipW[chipCount - 1] + 8f;
        addChip(sim.weather.label, 1, x);
        if (chipCount > 0) x = chipX[chipCount - 1] + chipW[chipCount - 1] + 8f;
        // town rating (0..5): the text lives in the chip, the five pips are drawn right after it in the shapes pass
        ratingChipX = 0f; ratingChipW = 0f;
        String ratingText = "Оценка " + String.format(Locale.ROOT, "%.1f", sim.townRating());
        glyphs.setText(fontMedium, ratingText);
        float rw = glyphs.width + 26f + 8f + 5f * RATING_PIP_STEP;
        if (chipCount < MAX_CHIPS && x + rw <= w - 12f) {
            ratingChipX = x; ratingChipW = rw;
            chipX[chipCount] = x; chipW[chipCount] = rw; chipText[chipCount] = ratingText; chipStyle[chipCount] = 3;
            chipCount++;
        }

        glyphs.setText(fontSmall, HINT);
        float hintW = glyphs.width;
        topHintX = w - 16f - hintW;
        float chipsEnd = chipCount > 0 ? chipX[chipCount - 1] + chipW[chipCount - 1] : titleEndX;
        hintVisible = topHintX > chipsEnd + 16f;
    }

    private void addChip(String text, int style, float x) {
        if (chipCount >= MAX_CHIPS) return;
        glyphs.setText(fontMedium, text);
        float width = glyphs.width + 26f;
        if (x + width > w - 12f) return;
        chipX[chipCount] = x;
        chipW[chipCount] = width;
        chipText[chipCount] = text;
        chipStyle[chipCount] = style;
        chipCount++;
    }

    private boolean residentSelected() {
        return selectedAgent >= 0 && selectedAgent < sim.agents.size() && sim.agents.get(selectedAgent).alive;
    }

    private boolean infoCardVisible() {
        return residentSelected() || (selectedBuilding >= 0 && selectedBuilding < sim.buildings.size());
    }

    /** A street lamp or a tree is selected: its card shows facts instead of a staff list. */
    private boolean amenitySelected() {
        if (residentSelected() || selectedBuilding < 0 || selectedBuilding >= sim.buildings.size()) return false;
        Building.Type t = sim.buildings.get(selectedBuilding).type;
        return t == Building.Type.LAMP || t == Building.Type.TREE;
    }

    /** Lays out tab pills, view toggle, section strip, grab handles and badges (once per frame, before the shapes pass). */
    private void layoutTabs() {
        // ---- summary sheet: grouped tabs (real-time | totals), section strip and the view toggle
        float sx = sumX(), sy = sumY();
        float cx = sx + SUM_PAD;
        summaryTab = ((summaryTab % SUMMARY_TABS.length) + SUMMARY_TABS.length) % SUMMARY_TABS.length;
        sumDividerX = 0f;
        for (int i = 0; i < SUMMARY_TABS.length; i++) {
            glyphs.setText(fontMedium, SUMMARY_TABS[i]);
            float tw = Math.max(58f, glyphs.width + 28f);
            if (i == 4) {
                cx += 14f;                  // gap + divider between "what is now" and "what has accumulated"
                sumDividerX = cx - 7f;
            }
            sumTabX[i] = cx;
            sumTabW[i] = tw;
            cx += tw + 8f;
        }
        sumTabY = sy + PANEL_H - 42f - TAB_H;
        // section strip under the tabs: what kind of figures this tab shows
        int tagIdx = summaryTab <= 3 ? 0 : 1;
        sumTagText = tagIdx == 0 ? "СЕЙЧАС" : "ВСЕГО";
        sumTagHint = SUMMARY_TAG_CAPTIONS[tagIdx];
        glyphs.setText(fontMedium, sumTagText);
        sumTagW = glyphs.width + 22f;
        sumTagX = sx + SUM_PAD;
        sumTagY = sumSectionY();
        // [Список / Плитки] in the header
        detailBtnText = detailMode ? "Плитки" : "Список";
        glyphs.setText(fontSmall, detailBtnText);
        detailBtnW = glyphs.width + 32f;
        detailBtnH = 28f;
        detailBtnX = sx + PANEL_W - 16f - detailBtnW;
        detailBtnY = sy + PANEL_H - 42f + (TAB_H - detailBtnH) * 0.5f;
        // Grab handles live on the edge of the window that actually moves: the summary grows to the right, so its
        // handle rides the right edge (same x for the rail and the sheet, they share the centre line); the card
        // drops down from the top, so its handle sits on the bottom edge.
        sumHandleX = sumRightNow() - HANDLE_SHORT * 0.5f;
        sumHandleY = h * 0.5f - HANDLE_LONG * 0.5f;
        railHandleX = sumHandleX;
        railHandleY = sumHandleY;
        layoutUprava();
        // the legend sheet rises from the bottom edge: its handle sits in the middle of the top edge
        legendHandleX = legendXNow() + (LEGEND_W - HANDLE_LONG) * 0.5f;
        legendHandleY = legendSheetYNow() + LEGEND_H - 20f;
        infoTabCount = 0;
        cardHandleX = cardBaseX() + (CARD_W - HANDLE_LONG) * 0.5f;
        cardHandleY = (cardSheetVisible() ? expandedCardY() : compactCardY()) - HANDLE_SHORT - 2f;
        if (!infoCardVisible()) return;
        float cx0 = cardXNow();
        // card header: [←] [→] colour dot, title ... badge; everything is laid out from the sheet's moving top edge
        navBtnY = sheetTop() - 58f;
        navBackX = cx0 + 14f;
        navFwdX = navBackX + NAV_BTN_W + 2f;
        if (residentSelected()) {
            infoTabLabels = TABS_RESIDENT;
            Agent a = sim.agents.get(selectedAgent);
            infoBadgeText = statusOf(a);
            infoBadgeBg = a.sick ? new float[]{0.93f, 0.79f, 0.76f} : SECONDARY_CONTAINER;
        } else {
            Building b = sim.buildings.get(selectedBuilding);
            infoTabLabels = b.type == Building.Type.HOUSE ? TABS_HOUSE
                    : (b.type == Building.Type.CONSTRUCTION ? TABS_SITE
                    : ((b.type == Building.Type.LAMP || b.type == Building.Type.TREE) ? TABS_AMENITY : TABS_WORK));
            infoBadgeText = buildingBadge(b);
            infoBadgeBg = buildingBadgeBg(b);
        }
        infoTabCount = infoTabLabels.length;
        layoutTabRow(infoTabLabels, cx0 + 16f, infoTabX, infoTabW);
        infoTabY = sheetTop() - 62f - TAB_H;
        if (infoTab >= infoTabCount) infoTab = 0;
        // in the expanded sheet the status badge sits at the right end of the tab row, leaving the whole header to the title
        glyphs.setText(fontSmall, infoBadgeText);
        infoBadgeW = glyphs.width + 22f;
        infoBadgeX = cx0 + CARD_W - 16f - infoBadgeW;
        infoBadgeY = infoTabY + (TAB_H - 25f) * 0.5f;
    }

    private void layoutTabRow(String[] labels, float x, float[] xs, float[] ws) {
        float cx = x;
        for (int i = 0; i < labels.length; i++) {
            glyphs.setText(fontMedium, labels[i]);
            float tw = Math.max(58f, glyphs.width + 28f);
            xs[i] = cx;
            ws[i] = tw;
            cx += tw + 8f;
        }
    }

    private void drawTabRowShapes(int count, float[] xs, float[] ws, float y, int active, int hover) {
        for (int i = 0; i < count; i++) {
            if (i == active) {
                shapes.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
                roundRect(xs[i], y, ws[i], TAB_H, TAB_H * 0.5f);
            } else if (i == hover) {
                // opaque blend of PRIMARY over the card surface: no alpha seams at the round caps
                roundRectOver(xs[i], y, ws[i], TAB_H, TAB_H * 0.5f, PRIMARY[0], PRIMARY[1], PRIMARY[2], 0.27f, SURFACE);
            } else {
                shapes.setColor(SURFACE_HIGH[0], SURFACE_HIGH[1], SURFACE_HIGH[2], 1f);
                roundRect(xs[i], y, ws[i], TAB_H, TAB_H * 0.5f);
            }
        }
    }

    private void drawTabRowText(String[] labels, int count, float[] xs, float[] ws, float y, int active, int hover) {
        for (int i = 0; i < count && i < labels.length; i++) {
            if (i == active) fontMedium.setColor(ON_PRIMARY[0], ON_PRIMARY[1], ON_PRIMARY[2], 1f);
            else if (i == hover) fontMedium.setColor(INK[0], INK[1], INK[2], 1f);
            else fontMedium.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 1f);
            glyphs.setText(fontMedium, labels[i]);
            float tx = xs[i] + Math.max(12f, (ws[i] - glyphs.width) * 0.5f);
            fontMedium.draw(batch, labels[i], tx, y + 19.5f);
        }
    }

    private int ordinalOf(Building target) {
        int n = 0;
        for (int i = 0; i < sim.buildings.size(); i++) {
            Building b = sim.buildings.get(i);
            if (b.type == target.type) {
                n++;
                if (b.id == target.id) return n;
            }
        }
        return n;
    }

    private int houseNumber(int buildingId) {
        if (buildingId < 0 || buildingId >= sim.buildings.size()) return 0;
        Building b = sim.buildings.get(buildingId);
        return b.type == Building.Type.HOUSE ? ordinalOf(b) : 0;
    }

    private String buildingTitle(Building b) {
        return switch (b.type) {
            case HOUSE -> "Дом №" + ordinalOf(b);
            case FARM -> "Ферма №" + ordinalOf(b);
            case SHOP -> "Лавка №" + ordinalOf(b);
            case SCHOOL -> ordinalOf(b) > 1 ? "Школа №" + ordinalOf(b) : "Школа";
            case TOWN_HALL -> ordinalOf(b) > 1 ? "Управа №" + ordinalOf(b) : "Управа";
            case HOSPITAL -> ordinalOf(b) > 1 ? "Больница №" + ordinalOf(b) : "Больница";
            case CONSTRUCTION -> {
                String what = switch (b.plannedType) {
                    case SHOP -> "Лавка";
                    case SCHOOL -> "Школа";
                    case HOSPITAL -> "Больница";
                    case LAMP -> "Фонарь";
                    case TREE -> "Дерево";
                    default -> "Дом";
                };
                yield "Стройка: " + what;
            }
            case LAMP -> "Фонарь №" + ordinalOf(b);
            case TREE -> "Дерево №" + ordinalOf(b);
        };
    }

    /** Growth word of a planted tree: sapling, growing or grown. */
    private String treeStage(Building b) {
        if (b.growth < params.town.treeMatureGrowth) return "саженец";
        if (b.growth < 0.95) return "подрастает";
        return "взрослое";
    }

    private String buildingBadge(Building b) {
        return switch (b.type) {
            case HOUSE -> b.householdId >= 0 ? "жилой" : "пустует";
            case CONSTRUCTION -> Math.round(Math.max(0.0, Math.min(1.0, b.progress)) * 100) + "%";
            case FARM, SHOP, SCHOOL, TOWN_HALL, HOSPITAL -> {
                Org o = b.orgId >= 0 && b.orgId < sim.orgs.size() ? sim.orgs.get(b.orgId) : null;
                yield o != null && o.isOpen(sim.tickOfDay()) ? "открыто" : "закрыто";
            }
            case LAMP -> night > 0.3f ? "горит" : "фонарь";
            case TREE -> treeStage(b);
        };
    }

    private float[] buildingBadgeBg(Building b) {
        return switch (b.type) {
            case CONSTRUCTION -> new float[]{0.976f, 0.910f, 0.722f};
            case HOUSE -> b.householdId >= 0 ? SECONDARY_CONTAINER : SURFACE_HIGH;
            case LAMP -> night > 0.3f ? new float[]{0.99f, 0.89f, 0.65f} : SURFACE_HIGH;
            case TREE -> new float[]{0.80f, 0.88f, 0.74f};
            default -> buildingBadge(b).equals("открыто") ? SECONDARY_CONTAINER : SURFACE_HIGH;
        };
    }

    /** Small weather glyph drawn inside a circular container. */
    private void drawWeatherGlyph(float cx, float cy) {
        Weather wth = sim.weather;
        float[] bg = weatherContainer(wth);
        shapes.setColor(bg[0], bg[1], bg[2], 1f);
        shapes.circle(cx, cy, 19f, 24);
        java.util.function.BiConsumer<Float, Float> cloud = (ox, oy) -> {
            shapes.circle(cx + ox - 5.2f, cy + oy - 1.2f, 4.6f, 14);
            shapes.circle(cx + ox + 0.2f, cy + oy + 1.8f, 5.6f, 14);
            shapes.circle(cx + ox + 5.6f, cy + oy - 0.8f, 4.4f, 14);
            shapes.rect(cx + ox - 6.0f, cy + oy - 4.2f, 12.2f, 4.6f);
        };
        switch (wth) {
            case CLEAR -> {
                shapes.setColor(0.95f, 0.74f, 0.30f, 0.35f);
                shapes.circle(cx, cy, 11.5f, 20);
                shapes.setColor(0.90f, 0.62f, 0.19f, 1f);
                shapes.circle(cx, cy, 6.6f, 20);
            }
            case DROUGHT -> {
                shapes.setColor(0.89f, 0.50f, 0.20f, 1f);
                shapes.circle(cx, cy + 1.5f, 7.2f, 20);
                shapes.setColor(0.55f, 0.34f, 0.20f, 0.85f);
                shapes.rect(cx - 8f, cy - 7.5f, 16f, 1.6f);
                shapes.rect(cx - 4f, cy - 10f, 8f, 1.4f);
            }
            case CLOUDY -> {
                shapes.setColor(0.98f, 0.975f, 0.96f, 1f);
                cloud.accept(0f, 0.5f);
                shapes.setColor(0.84f, 0.85f, 0.87f, 0.9f);
                shapes.rect(cx - 6f, cy - 4.4f, 12.2f, 1.4f);
            }
            case RAIN -> {
                shapes.setColor(0.98f, 0.98f, 0.97f, 1f);
                cloud.accept(0f, 3.2f);
                shapes.setColor(0.30f, 0.52f, 0.80f, 1f);
                shapes.circle(cx - 4.2f, cy - 5.6f, 1.7f, 8);
                shapes.circle(cx, cy - 7.6f, 1.7f, 8);
                shapes.circle(cx + 4.2f, cy - 5.6f, 1.7f, 8);
            }
            case STORM -> {
                shapes.setColor(0.73f, 0.76f, 0.83f, 1f);
                cloud.accept(0f, 3.2f);
                shapes.setColor(0.96f, 0.78f, 0.24f, 1f);
                shapes.triangle(cx + 1.2f, cy - 2.2f, cx - 3.4f, cy - 2.2f, cx - 0.4f, cy - 9.4f);
                shapes.triangle(cx - 0.6f, cy - 9.4f, cx + 3.6f, cy - 4.2f, cx - 0.2f, cy - 4.2f);
            }
            case SNOW -> {
                shapes.setColor(0.98f, 0.98f, 0.98f, 1f);
                cloud.accept(0f, 3.2f);
                shapes.setColor(0.98f, 0.99f, 1.0f, 1f);
                shapes.circle(cx - 4.4f, cy - 6.2f, 1.9f, 8);
                shapes.circle(cx, cy - 8.0f, 1.9f, 8);
                shapes.circle(cx + 4.4f, cy - 6.2f, 1.9f, 8);
            }
            case FROST -> {
                shapes.setColor(0.97f, 0.99f, 1.0f, 1f);
                for (int k = 0; k < 6; k++) {
                    double ang = Math.toRadians(k * 60 + 30);
                    float ux = (float) Math.cos(ang), uy = (float) Math.sin(ang);
                    shapes.triangle(cx + ux * 10f, cy + uy * 10f, cx - uy * 1.8f, cy + ux * 1.8f, cx + uy * 1.8f, cy - ux * 1.8f);
                }
                shapes.setColor(0.74f, 0.86f, 0.95f, 1f);
                shapes.circle(cx, cy, 2.4f, 12);
            }
        }
    }

    private void drawHudBack() {
        // ---- the chart wing is the lowest HUD layer: it slides out from BEHIND the summary and from under
        //      the top app bar, so it is painted first and every other panel paints over it. The card-owned chart
        //      unfolds downward from under the compact card, so it is clipped to its revealed part.
        if (chartFlyVisible() && chartOrigin == 2) {
            scissorWing();
            drawChartFlyShapes();
            scissorOff();
        } else {
            drawChartFlyShapes();
        }

        // ---- summary: the rail is a persistent base layer; the full sheet slides in over it from the left edge
        //      (the rail only disappears once the sheet completely covers it, so nothing blinks out during the motion)
        if (summaryAnim < 0.999f) {
            float rx = railXNow(), ry = railY();
            card(rx, ry, RAIL_W, RAIL_H);
            for (int i = 0; i < railItems.size(); i++) {
                RailItem it = railItems.get(i);
                boolean active = chartFlyOpen && chartOrigin == 1 && it.label.equals(chartFlyLabel);
                boolean hov = i == railHover && summaryAnim < 0.02f;
                float[] tileBg = active ? mix(PRIMARY, 0.10f, SURFACE_CONTAINER) : SURFACE_CONTAINER;
                shapes.setColor(tileBg[0], tileBg[1], tileBg[2], 1f);
                roundRect(it.x, it.y, it.w, it.h, 14f);
                if (active || hov) {
                    float[] ring = mix(PRIMARY, active ? 0.80f : 0.45f, SURFACE);
                    shapes.setColor(ring[0], ring[1], ring[2], 1f);
                    roundRect(it.x - 1.2f, it.y - 1.2f, it.w + 2.4f, it.h + 2.4f, 15.2f);
                    shapes.setColor(tileBg[0], tileBg[1], tileBg[2], 1f);
                    roundRect(it.x, it.y, it.w, it.h, 14f);
                }
                float[] disc = mix(PRIMARY, active ? 0.22f : 0.15f, tileBg);
                shapes.setColor(disc[0], disc[1], disc[2], 1f);
                shapes.circle(it.iconX, it.iconY, 15.5f, 22);
                iconCut = disc;
                drawMetricIcon(it.icon, it.iconX, it.iconY, 1.35f);
                iconCut = SURFACE;
            }
            // while the sheet is sliding its own handle rides the moving right edge, so the rail's handle rests only
            // when the rail is actually collapsed
            if (summaryAnim < 0.02f) drawHandle(railHandleX, railHandleY, HANDLE_SHORT, HANDLE_LONG, 3, railHandleHover);
        }
        if (summarySheetVisible()) {
            float sx = sumX(), sy = sumY();
            card(sx, sy, PANEL_W, PANEL_H);
            drawTabRowShapes(SUMMARY_TABS.length, sumTabX, sumTabW, sumTabY, summaryTab, sumTabHover);
            if (sumDividerX > 0f) {
                shapes.setColor(OUTLINE[0], OUTLINE[1], OUTLINE[2], 0.45f);
                shapes.rect(sumDividerX - 0.6f, sumTabY + 5f, 1.2f, TAB_H - 10f);
            }
            // section strip: what kind of figures the active tab shows ("СЕЙЧАС" / "ВСЕГО")
            float[] tagBg = summaryTab <= 2 ? SECONDARY_CONTAINER : new float[]{0.976f, 0.910f, 0.722f};
            shapes.setColor(tagBg[0], tagBg[1], tagBg[2], 1f);
            roundRect(sumTagX, sumTagY, sumTagW, 24f, 12f);
            // header button: [Список / Плитки]
            if (detailBtnHover) {
                roundRectOver(detailBtnX - 1.6f, detailBtnY - 1.6f, detailBtnW + 3.2f, detailBtnH + 3.2f, 15.6f,
                        PRIMARY[0], PRIMARY[1], PRIMARY[2], 0.85f, SURFACE);
            }
            shapes.setColor(detailBtnHover ? SURFACE_HIGH[0] : SECONDARY_CONTAINER[0], detailBtnHover ? SURFACE_HIGH[1] : SECONDARY_CONTAINER[1],
                    detailBtnHover ? SURFACE_HIGH[2] : SECONDARY_CONTAINER[2], 1f);
            roundRect(detailBtnX, detailBtnY, detailBtnW, detailBtnH, 14f);
            drawMetricDecor(summaryMetrics, summaryActive, sx, sy, PANEL_W, !detailMode, true);
            drawHandle(sumHandleX, sumHandleY, HANDLE_SHORT, HANDLE_LONG, 2, sumHandleHover);
        }

        // ---- legend (bottom-right): the sheet rises from below the bottom edge and slides out from behind its pill,
        //      so the sheet is drawn first and the pill (the collapsed form) always sits on top of it
        if (legendSheetVisible()) {
            float lxP = legendXNow(), lyP = legendSheetYNow();
            card(lxP, lyP, LEGEND_W, LEGEND_H);
            float lx = lxP + 18f, row0 = lyP + LEGEND_H - 66f, c2 = lx + 152f;
            drawLegendDot(lx + 7f, row0 - 3f, COL_SLEEP);
            drawLegendDot(lx + 7f, row0 - 26f, COL_BUY);
            drawLegendDot(lx + 7f, row0 - 49f, COL_JOB);
            drawLegendDot(lx + 7f, row0 - 72f, COL_IDLE);
            drawLegendDot(c2 + 7f, row0 - 3f, COL_EAT);
            drawLegendDot(c2 + 7f, row0 - 26f, COL_CASHIER);
            drawLegendDot(c2 + 7f, row0 - 49f, COL_FARM);
            drawLegendDot(c2 + 7f, row0 - 72f, COL_HUNGRY);
            // moods: a red ring = aggrieved, a heart = newlyweds, a spark = content, a crimson ring = rioting
            float my1 = lyP + LEGEND_H - 182f, my2 = lyP + LEGEND_H - 205f;
            drawLegendRing(lx + 7f, my1, 5.8f, 3.3f, new float[]{0.80f, 0.20f, 0.16f});
            drawHeartShape(c2 + 7f, my1, 4.0f, new float[]{0.86f, 0.25f, 0.42f}, 1f);
            drawSpark(lx + 7f, my2, 4.6f, 1.5f, 1f);
            drawLegendRing(c2 + 7f, my2, 5.8f, 3.3f, new float[]{0.62f, 0.05f, 0.12f});
            divider(lxP + 18f, lyP + LEGEND_H - 220f, LEGEND_W - 36f);
            float[] mapColX = {lxP + 18f, lxP + 116f, lxP + 214f};
            for (int i = 0; i < MAP_LEGEND_LABELS.length; i++) {
                int row = i / 3, col = i % 3;
                drawMapIcon(i, mapColX[col], lyP + LEGEND_H - 262f - row * 23f - 11f);
            }
            drawHandle(legendHandleX, legendHandleY, HANDLE_LONG, HANDLE_SHORT, 1, legendHandleHover);
        }
        {
            float px = legendPillX(), py = legendPillY();
            if (legendPillHover) {
                shapes.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
                roundRect(px - 1.6f, py - 1.6f, LEGEND_PILL_W + 3.2f, PILL_H + 3.2f, CARD_R + 1.6f);
            }
            card(px, py, LEGEND_PILL_W, PILL_H);
            float dy = py + PILL_H * 0.5f;
            drawLegendDot(px + 24f, dy, COL_SLEEP);
            drawLegendDot(px + 36f, dy, COL_IDLE);
            drawLegendDot(px + 48f, dy, COL_FARM);
            drawLegendDot(px + 60f, dy, COL_EAT);
        }

        // ---- chronicle + agenda sheet (bottom centre): rises from the bottom edge behind its ticker pill
        if (chronSheetVisible()) {
            float cxP = chronXNow(), cyP = chronYNow();
            card(cxP, cyP, CHRON_W, CHRON_H);
            float bx = cxP + 20f, bw = CHRON_W - 40f;
            for (int i = 0; i < sim.goals.size() && i < 3; i++) {
                Simulation.Goal g = sim.goals.get(i);
                float barY = cyP + CHRON_H - 102f - i * 40f;
                shapes.setColor(SURFACE_HIGH[0], SURFACE_HIGH[1], SURFACE_HIGH[2], 1f);
                roundRect(bx, barY, bw, 7f, 3.5f);
                float pr = (float) sim.goalProgress(g);
                if (pr > 0.005f) {
                    boolean done = pr >= 0.999f;
                    shapes.setColor(done ? IC_GREEN[0] : PRIMARY[0], done ? IC_GREEN[1] : PRIMARY[1],
                            done ? IC_GREEN[2] : PRIMARY[2], 1f);
                    roundRect(bx, barY, Math.max(7f, bw * Math.max(0.015f, Math.min(1f, pr))), 7f, 3.5f);
                }
            }
            divider(cxP + 20f, cyP + CHRON_H - 196f, CHRON_W - 40f);
            for (int i = 0; i < chronRowCount; i++) {
                Simulation.ChronicleEvent ev = chronShown.get(i);
                if (i == chronHoverRow) {
                    shapes.setColor(SURFACE_HIGH[0], SURFACE_HIGH[1], SURFACE_HIGH[2], 1f);
                    roundRect(chronRowX[i], chronRowY[i], chronRowW[i], chronRowH[i], 10f);
                }
                float[] kc = chronicleColor(ev.kind);
                shapes.setColor(kc[0], kc[1], kc[2], 1f);
                shapes.circle(cxP + 82f, chronRowY[i] + chronRowH[i] * 0.5f, 4.2f, 12);
            }
            drawHandle(chronCollapseX, chronCollapseY, HANDLE_LONG, HANDLE_SHORT, 1, chronCollapseHover);
        }
        // ---- ticker pill (always visible, stays on top of the rising sheet)
        {
            float px = chronPillX(), py = chronPillY(), pw = chronPillW();
            boolean urgent = !tickerAdvice && tickerTier >= 2 && uiTime - tickerSince < 3.0f;
            if (urgent || chronPillHover || chronExpanded) {
                float[] rc = urgent ? GOLD : PRIMARY;
                shapes.setColor(rc[0], rc[1], rc[2], 1f);
                roundRect(px - 1.6f, py - 1.6f, pw + 3.2f, PILL_H + 3.2f, CARD_R + 1.6f);
            }
            card(px, py, pw, PILL_H);
            float[] dc = tickerAdvice ? PRIMARY : chronicleColor(tickerKind);
            float pulse = urgent ? 0.5f + 0.5f * (float) Math.sin(uiTime * 9f) : 0f;
            float dotR = 7f + (urgent ? 1.2f * pulse : 0f);
            if (urgent) {
                shapes.setColor(GOLD[0], GOLD[1], GOLD[2], 0.22f + 0.25f * pulse);
                shapes.circle(px + 25f, py + PILL_H * 0.5f, dotR + 5.0f + 1.5f * pulse, 20);
            }
            shapes.setColor(dc[0], dc[1], dc[2], 1f);
            shapes.circle(px + 25f, py + PILL_H * 0.5f, dotR, 18);
        }

        // ---- vertical speed rail on the right edge: pause at the bottom, the fastest preset at the top
        float rx0 = speedX(), ry0 = speedY();
        card(rx0, ry0, SPEED_W, SPEED_H);
        float stx = rx0 + 22f, sty0 = speedStopY(0), sty1 = speedStopY(SPEED_STOPS - 1);
        shapes.setColor(OUTLINE[0], OUTLINE[1], OUTLINE[2], 0.32f);
        roundRect(stx - 1f, sty0, 2f, sty1 - sty0, 1f);
        if (speedIndex > 0) {
            shapes.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 0.90f);
            roundRect(stx - 1f, sty0, 2f, Math.max(2f, speedStopY(speedIndex) - sty0), 1f);
        }
        for (int i = 0; i < SPEED_STOPS; i++) {
            float stopY = speedStopY(i);
            if (i == speedIndex) {
                shapes.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 0.16f);
                shapes.circle(stx, stopY, 12f, 20);
                shapes.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
                shapes.circle(stx, stopY, 6.6f, 20);
            } else {
                if (i == speedHoverStop) {
                    shapes.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 0.14f);
                    shapes.circle(stx, stopY, 12f, 20);
                }
                float[] dc = i < speedIndex ? PRIMARY : OUTLINE;
                shapes.setColor(SURFACE[0], SURFACE[1], SURFACE[2], 0.95f);
                shapes.circle(stx, stopY, 5.4f, 16);
                shapes.setColor(dc[0], dc[1], dc[2], i < speedIndex ? 1f : 0.75f);
                shapes.circle(stx, stopY, 3.2f, 16);
            }
        }

        // ---- selected resident / building: compact card at the top centre, the full sheet drops in from the top edge
        if (cardShown()) {
            float[] col = new float[3];
            if (residentSelected()) agentColor(sim.agents.get(selectedAgent), col);
            else buildingColor(sim.buildings.get(selectedBuilding), col);
            boolean sheetC = cardSheetVisible();
            float dotX = navFwdX + NAV_BTN_W + 16f;
            // compact card: persistent base layer under the dropping full sheet (so nothing pops in or out)
            if (cardAnim < 0.999f) {
                float cx = compactXNow(), cy = compactCardY(), cny = compactNavY();
                card(cx, cy, CARD_W, CARD_COMPACT_H);
                drawNavButtonShapes(navBackX, cny, false, !navBack.isEmpty(), navHoverBack);
                drawNavButtonShapes(navFwdX, cny, true, !navFwd.isEmpty(), navHoverFwd);
                drawLegendDot(dotX, cny + NAV_BTN_H * 0.5f, col);
                drawMetricDecor(compactMetrics, compactActive, cx, cy, CARD_W, true, true);
                // while the full sheet is moving, only its handle is shown (it rides the sheet's bottom edge)
                if (!sheetC) drawHandle(cardBaseX() + (CARD_W - HANDLE_LONG) * 0.5f, cy - HANDLE_SHORT - 2f, HANDLE_LONG, HANDLE_SHORT, 1, cardHandleHover);
            }
            if (sheetC) {
                float cx0 = cardXNow(), cy0 = expandedCardY();
                card(cx0, cy0, CARD_W, cardHNow);
                drawNavButtonShapes(navBackX, navBtnY, false, !navBack.isEmpty(), navHoverBack);
                drawNavButtonShapes(navFwdX, navBtnY, true, !navFwd.isEmpty(), navHoverFwd);
                drawLegendDot(dotX, navBtnY + NAV_BTN_H * 0.5f, col);
                shapes.setColor(infoBadgeBg[0], infoBadgeBg[1], infoBadgeBg[2], 1f);
                roundRect(infoBadgeX, infoBadgeY, infoBadgeW, 25f, 12.5f);
                drawTabRowShapes(infoTabCount, infoTabX, infoTabW, infoTabY, infoTab, infoTabHover);
                drawMetricDecor(infoMetrics, infoActive, cx0, cy0, CARD_W, !detailMode, infoHasCaption);
                // people list: the person we came from stays highlighted, hovering lights up a row
                for (int i = 0; i < infoPeopleHits.size(); i++) {
                    PersonHit ph = infoPeopleHits.get(i);
                    if (ph.agentId < 0) continue;
                    if (ph.agentId == infoFocusAgent) {
                        roundRectOver(ph.x, ph.y + 0.5f, ph.w, ph.h - 1f, 10f,
                                SECONDARY_CONTAINER[0], SECONDARY_CONTAINER[1], SECONDARY_CONTAINER[2], 0.9f, SURFACE);
                        shapes.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
                        roundRect(ph.x, ph.y + 4.5f, 3f, ph.h - 9f, 1.5f);
                    }
                }
                if (infoHoverAgent >= 0) {
                    for (int i = 0; i < infoPeopleHits.size(); i++) {
                        PersonHit ph = infoPeopleHits.get(i);
                        if (ph.agentId == infoHoverAgent) {
                            boolean onFocus = ph.agentId == infoFocusAgent;
                            float[] bgc = onFocus ? mix(SECONDARY_CONTAINER, 0.9f, SURFACE) : SURFACE;
                            roundRectOver(ph.x, ph.y + 0.5f, ph.w, ph.h - 1f, 10f, PRIMARY[0], PRIMARY[1], PRIMARY[2], onFocus ? 0.20f : 0.14f, bgc);
                            break;
                        }
                    }
                }
                // the sheet's grab handle travels with its moving bottom edge, drawn last so it stays on top
                drawHandle(cardHandleX, cardHandleY, HANDLE_LONG, HANDLE_SHORT, 0, cardHandleHover);
            }
        }

        // ---- uprava deck + pill sit above the other panels
        drawUpravaShapes();

        // ---- top app bar is painted LAST: a solid flat surface with a single hairline underneath, so the dropping
        //      card sheet and the chart wing slide out from under the header and never cover it
        shapes.setColor(SURFACE[0], SURFACE[1], SURFACE[2], 1f);
        shapes.rect(0, h - TOPBAR_H, w, TOPBAR_H);
        shapes.setColor(CARD_BORDER[0], CARD_BORDER[1], CARD_BORDER[2], 1f);
        shapes.rect(0, h - TOPBAR_H - 1.2f, w, 1.2f);
        drawWeatherGlyph(30f, h - TOPBAR_H * 0.5f);
        float chipY = h - TOPBAR_H + 13f, chipH = 28f;
        for (int i = 0; i < chipCount; i++) {
            float[] bg = switch (chipStyle[i]) {
                case 1 -> weatherContainer(sim.weather);
                case 2 -> SECONDARY_CONTAINER;
                case 3 -> RATING_CONTAINER;
                default -> SURFACE_HIGH;
            };
            shapes.setColor(bg[0], bg[1], bg[2], 1f);
            roundRect(chipX[i], chipY, chipW[i], chipH, chipH * 0.5f);
        }
        // town rating pips inside its chip: five little stars filled to the current rating (half star = partial fill)
        if (ratingChipW > 0f) {
            float rating = (float) sim.townRating();
            float pipsX = ratingChipX + ratingChipW - 13f - 5f * RATING_PIP_STEP + RATING_PIP_STEP * 0.5f;
            float cy = chipY + chipH * 0.5f;
            for (int i = 0; i < 5; i++) {
                float px = pipsX + i * RATING_PIP_STEP;
                shapes.setColor(OUTLINE[0], OUTLINE[1], OUTLINE[2], 0.32f);
                shapes.circle(px, cy, RATING_PIP_R, 12);
                float fill = Math.max(0f, Math.min(1f, rating - i));
                if (fill > 0.03f) {
                    shapes.setColor(GOLD[0], GOLD[1], GOLD[2], 1f);
                    if (fill >= 0.97f) shapes.circle(px, cy, RATING_PIP_R, 12);
                    else shapes.circle(px - RATING_PIP_R * (1f - fill), cy, RATING_PIP_R * Math.max(0.55f, fill), 12);
                }
            }
        }

        // ---- floating tooltip (rail tiles, legend pill, uprava, chart flyout)
        if (!tipText.isEmpty()) {
            glyphs.setText(fontSmall, tipText);
            float tw = glyphs.width + 28f;
            shapes.setColor(INK[0], INK[1], INK[2], 1f);
            roundRect(tipX, tipY, tw, 30f, 15f);
        }
    }

    /** Big round button with a chevron: dir 0 = up, 1 = down, 2 = left, 3 = right. */
    private void drawChevronButton(float bx, float by, int dir, boolean hover) {
        float cx = bx + BTN * 0.5f, cy = by + BTN * 0.5f;
        float r = BTN * 0.5f;
        if (hover) {
            shapes.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 0.85f);
            shapes.circle(cx, cy, r + 1.2f, 30);
            shapes.setColor(SURFACE_HIGH[0], SURFACE_HIGH[1], SURFACE_HIGH[2], 1f);
            shapes.circle(cx, cy, r - 1.4f, 30);
        } else {
            shapes.setColor(SECONDARY_CONTAINER[0], SECONDARY_CONTAINER[1], SECONDARY_CONTAINER[2], 1f);
            shapes.circle(cx, cy, r, 30);
        }
        float dx = dir == 2 ? -1f : (dir == 3 ? 1f : 0f);
        float dy = dir == 0 ? 1f : (dir == 1 ? -1f : 0f);
        float tipX2 = cx + dx * 6.4f, tipY2 = cy + dy * 6.4f;
        float baseX = cx - dx * 2.2f, baseY = cy - dy * 2.2f;
        shapes.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
        shapes.rectLine(baseX - dy * 6.2f, baseY + dx * 6.2f, tipX2, tipY2, 3.0f);
        shapes.rectLine(baseX + dy * 6.2f, baseY - dx * 6.2f, tipX2, tipY2, 3.0f);
    }

    /** Round back / forward button in the card header: teal when usable, dimmed when history is empty. */
    private void drawNavButtonShapes(float bx, float by, boolean forward, boolean enabled, boolean hover) {
        float cx = bx + NAV_BTN_W * 0.5f, cy = by + NAV_BTN_H * 0.5f;
        float[] arrow;
        if (enabled) {
            if (hover) {
                // hover: bold accent ring around a white button
                shapes.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
                shapes.circle(cx, cy, 14.6f, 26);
                shapes.setColor(SURFACE[0], SURFACE[1], SURFACE[2], 1f);
                shapes.circle(cx, cy, 12.3f, 26);
            } else {
                shapes.setColor(SECONDARY_CONTAINER[0], SECONDARY_CONTAINER[1], SECONDARY_CONTAINER[2], 1f);
                shapes.circle(cx, cy, 13.6f, 26);
            }
            arrow = PRIMARY;
        } else {
            shapes.setColor(SURFACE_HIGH[0], SURFACE_HIGH[1], SURFACE_HIGH[2], 1f);
            shapes.circle(cx, cy, 13.6f, 26);
            arrow = mix(INK_SOFT, 0.42f, SURFACE_HIGH);
        }
        float dir = forward ? 1f : -1f;
        shapes.setColor(arrow[0], arrow[1], arrow[2], 1f);
        shapes.rectLine(cx - dir * 6.2f, cy, cx + dir * 6.2f, cy, 2.6f);
        shapes.rectLine(cx + dir * 6.2f, cy, cx + dir * 1.8f, cy + 5.2f, 2.6f);
        shapes.rectLine(cx + dir * 6.2f, cy, cx + dir * 1.8f, cy - 5.2f, 2.6f);
    }

    /** Small 13x13 map key icons for the legend card (same order as MAP_LEGEND_LABELS). */
    private void drawMapIcon(int kind, float ix, float iy) {
        switch (kind) {
            case 0 -> { // house
                shapes.setColor(0.941f, 0.863f, 0.745f, 1f); shapes.rect(ix + 1.5f, iy + 1f, 10f, 7.5f);
                shapes.setColor(0.788f, 0.510f, 0.404f, 1f); shapes.rect(ix + 1f, iy + 7f, 11f, 2.6f);
                shapes.setColor(0.855f, 0.612f, 0.502f, 1f); shapes.rect(ix, iy + 9.4f, 13f, 1.6f);
            }
            case 1 -> { // farm
                shapes.setColor(0.906f, 0.816f, 0.596f, 1f); shapes.rect(ix, iy, 13f, 11f);
                shapes.setColor(0.800f, 0.700f, 0.480f, 1f); shapes.rect(ix, iy + 2.5f, 13f, 1.4f); shapes.rect(ix, iy + 6f, 13f, 1.4f);
                shapes.setColor(0.965f, 0.905f, 0.730f, 1f);
                shapes.circle(ix + 3f, iy + 10f, 1.1f, 6); shapes.circle(ix + 6.5f, iy + 10f, 1.1f, 6); shapes.circle(ix + 10f, iy + 10f, 1.1f, 6);
            }
            case 2 -> { // shop with a striped awning
                shapes.setColor(0.663f, 0.757f, 0.878f, 1f); shapes.rect(ix, iy, 13f, 9f);
                shapes.setColor(0.957f, 0.933f, 0.875f, 1f); shapes.rect(ix, iy + 10f, 3.25f, 3f);
                shapes.setColor(0.560f, 0.675f, 0.820f, 1f); shapes.rect(ix + 3.25f, iy + 10f, 3.25f, 3f);
                shapes.setColor(0.957f, 0.933f, 0.875f, 1f); shapes.rect(ix + 6.5f, iy + 10f, 3.25f, 3f);
                shapes.setColor(0.560f, 0.675f, 0.820f, 1f); shapes.rect(ix + 9.75f, iy + 10f, 3.25f, 3f);
            }
            case 3 -> { // school
                shapes.setColor(0.941f, 0.867f, 0.678f, 1f); shapes.rect(ix + 1f, iy + 1f, 11f, 8f);
                shapes.setColor(0.740f, 0.470f, 0.360f, 1f); shapes.rect(ix + 0.5f, iy + 8.5f, 12f, 2.8f);
                shapes.setColor(0.985f, 0.965f, 0.905f, 1f); shapes.rect(ix + 3f, iy + 3.5f, 2f, 2.6f); shapes.rect(ix + 8f, iy + 3.5f, 2f, 2.6f);
                shapes.setColor(0.80f, 0.36f, 0.28f, 1f); shapes.rect(ix + 11.5f, iy + 11f, 1.5f, 2f);
            }
            case 4 -> { // town hall with columns
                shapes.setColor(0.929f, 0.894f, 0.820f, 1f); shapes.rect(ix, iy + 1f, 13f, 7.5f);
                shapes.setColor(0.985f, 0.965f, 0.92f, 1f);
                for (int k = 0; k < 4; k++) shapes.rect(ix + 1.5f + k * 3f, iy + 1.5f, 1.4f, 6.5f);
                shapes.setColor(0.843f, 0.639f, 0.545f, 1f); shapes.triangle(ix + 6.5f, iy + 12.5f, ix, iy + 8.5f, ix + 13f, iy + 8.5f);
            }
            case 5 -> { // hospital with a red cross
                shapes.setColor(0.965f, 0.955f, 0.925f, 1f); shapes.rect(ix + 0.5f, iy + 1f, 12f, 8.5f);
                shapes.setColor(0.42f, 0.60f, 0.48f, 1f); shapes.rect(ix, iy + 9f, 13f, 2.2f);
                shapes.triangle(ix + 6.5f, iy + 12.8f, ix + 2.5f, iy + 9.3f, ix + 10.5f, iy + 9.3f);
                shapes.setColor(0.82f, 0.30f, 0.28f, 1f); shapes.rect(ix + 4.2f, iy + 4.8f, 4.6f, 1.4f); shapes.rect(ix + 5.8f, iy + 3.2f, 1.4f, 4.6f);
            }
            case 6 -> { // construction site
                shapes.setColor(0.800f, 0.714f, 0.550f, 1f); shapes.rect(ix, iy, 13f, 12f);
                shapes.setColor(0.870f, 0.808f, 0.676f, 1f); shapes.rect(ix + 2f, iy + 2f, 9f, 8f);
                shapes.setColor(0.745f, 0.556f, 0.384f, 1f); shapes.rect(ix + 2.5f, iy + 2.5f, 8f, 1.8f); shapes.rect(ix + 2.5f, iy + 5.2f, 8f, 1.8f);
                shapes.setColor(0.690f, 0.503f, 0.345f, 1f); shapes.rect(ix + 2.5f, iy + 7.9f, 8f, 1.8f);
            }
            case 7 -> { // street
                shapes.setColor(0.842f, 0.774f, 0.630f, 1f); shapes.rect(ix, iy + 1f, 13f, 10f);
                shapes.setColor(0.780f, 0.710f, 0.570f, 1f); shapes.circle(ix + 3.5f, iy + 4f, 0.9f, 6); shapes.circle(ix + 9f, iy + 7.5f, 0.9f, 6);
            }
            case 8 -> { // square paving
                shapes.setColor(0.905f, 0.855f, 0.768f, 1f); shapes.rect(ix, iy, 6.5f, 6.5f); shapes.rect(ix + 6.5f, iy + 6.5f, 6.5f, 6.5f);
                shapes.setColor(0.862f, 0.812f, 0.724f, 1f); shapes.rect(ix + 6.5f, iy, 6.5f, 6.5f); shapes.rect(ix, iy + 6.5f, 6.5f, 6.5f);
            }
            case 9 -> { // river
                shapes.setColor(0.82f, 0.78f, 0.64f, 1f); shapes.rect(ix, iy, 13f, 12f);
                shapes.setColor(0.55f, 0.74f, 0.82f, 1f); shapes.rect(ix + 2f, iy, 9f, 12f);
                shapes.setColor(0.75f, 0.86f, 0.90f, 1f); shapes.rect(ix + 4f, iy + 6.5f, 5f, 1.2f);
            }
            case 10 -> { // worn footpath
                shapes.setColor(0.72f, 0.76f, 0.58f, 1f); shapes.rect(ix, iy, 13f, 12f);
                shapes.setColor(0.875f, 0.822f, 0.655f, 1f); shapes.rect(ix, iy + 5f, 13f, 3f);
            }
            case 11 -> { // flowerbed
                shapes.setColor(0.50f, 0.63f, 0.42f, 1f); shapes.circle(ix + 6.5f, iy + 6f, 6f, 14);
                shapes.setColor(0.93f, 0.72f, 0.38f, 1f); shapes.circle(ix + 4.5f, iy + 6.5f, 1.4f, 6);
                shapes.setColor(0.86f, 0.48f, 0.44f, 1f); shapes.circle(ix + 8.3f, iy + 8f, 1.4f, 6);
                shapes.setColor(0.95f, 0.90f, 0.78f, 1f); shapes.circle(ix + 8f, iy + 4f, 1.3f, 6);
            }
            case 12 -> { // street lamp: post with a warm lantern
                shapes.setColor(0.42f, 0.36f, 0.30f, 1f); shapes.rect(ix + 5.8f, iy, 1.5f, 9.5f);
                shapes.rect(ix + 3.6f, iy + 9.0f, 6f, 1.4f);
                shapes.setColor(1.0f, 0.86f, 0.50f, 1f); shapes.circle(ix + 6.5f, iy + 10.6f, 2.6f, 10);
                shapes.setColor(1.0f, 0.96f, 0.80f, 1f); shapes.circle(ix + 6.5f, iy + 10.6f, 1.2f, 8);
            }
            default -> { // tree
                shapes.setColor(0.50f, 0.38f, 0.26f, 1f); shapes.rect(ix + 5.8f, iy, 1.6f, 5f);
                shapes.setColor(0.34f, 0.52f, 0.32f, 1f); shapes.circle(ix + 6.5f, iy + 7f, 4.6f, 14);
                shapes.setColor(0.44f, 0.62f, 0.38f, 1f); shapes.circle(ix + 4.6f, iy + 8f, 3.1f, 12);
                shapes.setColor(0.56f, 0.72f, 0.44f, 1f); shapes.circle(ix + 5.4f, iy + 8.6f, 1.7f, 10);
            }
        }
    }

    private void icr(float[] c, float x, float y, float w, float h) {
        shapes.setColor(c[0], c[1], c[2], 1f);
        shapes.rect(x, y, w, h);
    }

    private void icc(float[] c, float x, float y, float r, int seg) {
        shapes.setColor(c[0], c[1], c[2], 1f);
        shapes.circle(x, y, r, seg);
    }

    private void ict(float[] c, float x1, float y1, float x2, float y2, float x3, float y3) {
        shapes.setColor(c[0], c[1], c[2], 1f);
        shapes.triangle(x1, y1, x2, y2, x3, y3);
    }

    private void icCut(float x, float y, float w, float h) {
        shapes.setColor(iconCut[0], iconCut[1], iconCut[2], 1f);
        shapes.rect(x, y, w, h);
    }

    private void icCutC(float x, float y, float r, int seg) {
        shapes.setColor(iconCut[0], iconCut[1], iconCut[2], 1f);
        shapes.circle(x, y, r, seg);
    }

    /** Small pictogram (14x14 before scaling) centred at (cx, cy); compact tiles draw it at 1.5x. */
    private void drawMetricIcon(int kind, float cx, float cy, float scale) {
        boolean scaled = Math.abs(scale - 1f) > 1e-4f;
        if (scaled) {
            iconMatrix.idt().translate(cx, cy, 0f).scl(scale, scale, 1f).translate(-cx, -cy, 0f);
            shapes.setTransformMatrix(iconMatrix);
        }
        float l = cx - 7f, b = cy - 7f;
        switch (kind) {
            case IC_PEOPLE -> {
                icc(IC_INK, l + 4.4f, b + 9.4f, 2.0f, 10); icc(IC_INK, l + 4.0f, b + 6.6f, 2.7f, 12); icr(IC_INK, l + 1.6f, b + 2.6f, 5.0f, 4.2f);
                icc(IC_INK, l + 9.8f, b + 9.2f, 1.8f, 10); icc(IC_INK, l + 9.8f, b + 6.6f, 2.4f, 12); icr(IC_INK, l + 7.6f, b + 2.6f, 4.6f, 4.0f);
            }
            case IC_PERSON -> { icc(IC_INK, l + 7f, b + 10.0f, 2.4f, 12); icc(IC_INK, l + 7f, b + 6.2f, 3.2f, 14); icr(IC_INK, l + 3.8f, b + 2.2f, 6.4f, 4.4f); }
            case IC_CHILD -> { icc(IC_INK, l + 7f, b + 10.0f, 2.1f, 10); icc(IC_INK, l + 7f, b + 6.8f, 2.6f, 12); icr(IC_INK, l + 4.4f, b + 2.4f, 5.2f, 4.4f); }
            case IC_WORK -> { icr(IC_INK, l + 1.4f, b + 2.0f, 11.2f, 8.4f); icCut(l + 1.4f, b + 6.4f, 11.2f, 1.2f); icr(IC_INK, l + 4.8f, b + 9.8f, 4.4f, 2.2f); icCut(l + 5.8f, b + 10.4f, 2.4f, 1.3f); }
            case IC_ID -> { icr(IC_INK, l + 1.4f, b + 2.4f, 11.2f, 9.2f); icCut(l + 2.4f, b + 3.4f, 9.2f, 7.2f); icc(IC_INK, l + 5.2f, b + 7.6f, 1.5f, 10); icr(IC_INK, l + 7.3f, b + 7.1f, 3.0f, 1.0f); icr(IC_INK, l + 7.3f, b + 5.3f, 2.2f, 1.0f); }
            case IC_CAP -> { ict(IC_INK, l + 7f, b + 12.4f, l + 0.6f, b + 8.8f, l + 7f, b + 5.2f); ict(IC_INK, l + 7f, b + 12.4f, l + 13.4f, b + 8.8f, l + 7f, b + 5.2f); icr(IC_INK, l + 4.2f, b + 2.4f, 5.6f, 2.6f); icc(IC_GOLD, l + 12.2f, b + 7.8f, 0.9f, 8); icr(IC_GOLD, l + 11.8f, b + 4.4f, 0.8f, 3.4f); }
            case IC_BOWL -> { icc(IC_INK, l + 7f, b + 6.6f, 5.0f, 18); icCut(l + 1f, b + 6.8f, 12f, 7f); icr(IC_INK, l + 1.2f, b + 6.4f, 11.6f, 1.2f); icc(IC_GOLD, l + 4.8f, b + 8.6f, 0.75f, 7); icc(IC_GOLD, l + 5.2f, b + 10.0f, 0.7f, 7); icc(IC_GOLD, l + 9.0f, b + 8.6f, 0.75f, 7); icc(IC_GOLD, l + 9.4f, b + 10.0f, 0.7f, 7); }
            case IC_SMILE -> { icc(IC_GOLD, l + 7f, b + 7f, 5.8f, 20); icc(IC_INK, l + 4.8f, b + 8.4f, 0.85f, 8); icc(IC_INK, l + 9.2f, b + 8.4f, 0.85f, 8); icr(IC_INK, l + 4.2f, b + 5.6f, 5.6f, 0.9f); icr(IC_INK, l + 3.6f, b + 6.3f, 0.9f, 0.9f); icr(IC_INK, l + 9.5f, b + 6.3f, 0.9f, 0.9f); }
            case IC_HEART -> { icc(IC_RED, l + 4.8f, b + 9.0f, 2.6f, 12); icc(IC_RED, l + 9.2f, b + 9.0f, 2.6f, 12); ict(IC_RED, l + 1.9f, b + 7.8f, l + 12.1f, b + 7.8f, l + 7f, b + 2.0f); }
            case IC_SHIELD -> { icr(IC_BLUE, l + 2.4f, b + 6.0f, 9.2f, 4.8f); ict(IC_BLUE, l + 2.4f, b + 10.6f, l + 11.6f, b + 10.6f, l + 7f, b + 12.6f); ict(IC_BLUE, l + 2.4f, b + 6.2f, l + 11.6f, b + 6.2f, l + 7f, b + 1.8f); icc(SURFACE, l + 7f, b + 6.8f, 1.7f, 8); }
            case IC_FLAME -> { ict(IC_RED, l + 7f, b + 12.8f, l + 2.0f, b + 6.2f, l + 12.0f, b + 6.2f); icc(IC_RED, l + 7f, b + 5.4f, 4.4f, 16); ict(IC_GOLD, l + 7.2f, b + 8.8f, l + 4.6f, b + 4.8f, l + 9.8f, b + 4.8f); icc(IC_GOLD, l + 7.2f, b + 4.8f, 2.4f, 12); }
            case IC_FROWN -> { icc(IC_RED, l + 7f, b + 7f, 5.8f, 20); icc(IC_INK, l + 4.8f, b + 8.6f, 0.85f, 8); icc(IC_INK, l + 9.2f, b + 8.6f, 0.85f, 8); icr(IC_INK, l + 4.2f, b + 5.9f, 5.6f, 0.9f); icr(IC_INK, l + 3.6f, b + 4.8f, 0.9f, 1.1f); icr(IC_INK, l + 9.5f, b + 4.8f, 0.9f, 1.1f); }
            case IC_THERMO -> { icr(IC_INK, l + 5.6f, b + 4.6f, 2.8f, 7.3f); icc(IC_INK, l + 7f, b + 11.4f, 1.8f, 12); icc(IC_RED, l + 7f, b + 3.6f, 2.6f, 14); icr(IC_RED, l + 6.4f, b + 4.8f, 1.2f, 5.6f); }
            case IC_PLUS -> { icc(IC_GREEN, l + 7f, b + 7f, 5.8f, 18); icr(IC_CREAM, l + 5.9f, b + 3.6f, 2.2f, 6.8f); icr(IC_CREAM, l + 3.6f, b + 5.9f, 6.8f, 2.2f); }
            case IC_HOUSE -> { icr(IC_SAND, l + 2.2f, b + 2.2f, 9.6f, 6.6f); ict(IC_RED, l + 7f, b + 12.6f, l + 0.8f, b + 8.4f, l + 13.2f, b + 8.4f); icr(IC_INK, l + 5.8f, b + 2.2f, 2.4f, 4.0f); icr(IC_BLUE, l + 3.5f, b + 5.6f, 1.9f, 1.9f); }
            case IC_HOUSE_DOT -> { icr(IC_INK, l + 2.2f, b + 2.2f, 9.6f, 6.6f); icCut(l + 3.2f, b + 3.2f, 7.6f, 4.8f); ict(IC_RED, l + 7f, b + 12.6f, l + 0.8f, b + 8.4f, l + 13.2f, b + 8.4f); icc(IC_BLUE, l + 7f, b + 5.2f, 1.6f, 10); }
            case IC_HAMMER -> { icr(IC_INK, l + 6.3f, b + 1.8f, 1.5f, 8.4f); icr(IC_INK, l + 2.8f, b + 8.8f, 8.4f, 2.8f); icr(IC_GOLD, l + 6.3f, b + 8.2f, 1.5f, 0.9f); }
            case IC_HOUSE_CHECK -> { icr(IC_SAND, l + 1.2f, b + 3.4f, 8.0f, 5.4f); ict(IC_RED, l + 5.2f, b + 12.2f, l + 0.2f, b + 9.0f, l + 10.2f, b + 9.0f); icc(IC_GREEN, l + 10.8f, b + 4.4f, 3.3f, 14); icr(IC_CREAM, l + 9.2f, b + 4.2f, 1.0f, 0.9f); icr(IC_CREAM, l + 10.0f, b + 3.4f, 1.0f, 0.9f); icr(IC_CREAM, l + 10.8f, b + 4.4f, 0.9f, 0.9f); icr(IC_CREAM, l + 11.4f, b + 5.2f, 0.9f, 0.9f); }
            case IC_HOMELESS -> { icc(IC_INK, l + 7f, b + 9.8f, 2.1f, 12); icc(IC_INK, l + 7f, b + 6.8f, 2.6f, 12); icr(IC_INK, l + 4.5f, b + 2.2f, 5.0f, 4.2f); icCutC(l + 7f, b + 8.6f, 1.2f, 8); for (int k = 0; k < 6; k++) icr(IC_RED, l + 2.0f + k * 1.7f, b + 10.9f - k * 1.65f, 1.7f, 1.7f); }
            case IC_DOOR_OUT -> { icr(IC_INK, l + 1.4f, b + 1.8f, 5.8f, 10.6f); icCut(l + 2.3f, b + 2.7f, 4.0f, 8.8f); icr(IC_RED, l + 7.6f, b + 6.2f, 3.6f, 1.6f); ict(IC_RED, l + 10.6f, b + 9.2f, l + 10.6f, b + 4.8f, l + 13.6f, b + 7.0f); }
            case IC_FAMILY -> { icc(IC_INK, l + 4.2f, b + 9.4f, 2.0f, 10); icc(IC_INK, l + 4.2f, b + 6.6f, 2.6f, 12); icr(IC_INK, l + 1.8f, b + 2.6f, 4.8f, 4.2f); icc(IC_INK, l + 9.8f, b + 9.4f, 2.0f, 10); icc(IC_INK, l + 9.8f, b + 6.6f, 2.6f, 12); icr(IC_INK, l + 7.4f, b + 2.6f, 4.8f, 4.2f); icc(IC_GOLD, l + 7f, b + 6.4f, 1.8f, 10); icc(IC_GOLD, l + 7f, b + 4.4f, 2.0f, 10); icr(IC_GOLD, l + 5.2f, b + 1.8f, 3.6f, 2.8f); }
            case IC_BABY -> { icc(IC_GOLD, l + 7f, b + 6.8f, 4.9f, 20); icc(IC_INK, l + 5.3f, b + 7.2f, 0.75f, 8); icc(IC_INK, l + 8.7f, b + 7.2f, 0.75f, 8); icr(IC_INK, l + 6.1f, b + 5.0f, 1.8f, 0.8f); icc(IC_INK, l + 7f, b + 11.9f, 1.3f, 8); }
            case IC_TOMB -> { icc(IC_INK, l + 7f, b + 8.4f, 3.9f, 18); icr(IC_INK, l + 3.1f, b + 2.6f, 7.8f, 6.0f); icr(IC_INK, l + 1.6f, b + 1.6f, 10.8f, 1.2f); icr(IC_CREAM, l + 6.5f, b + 4.4f, 1.0f, 4.4f); icr(IC_CREAM, l + 4.8f, b + 6.4f, 4.4f, 1.0f); }
            case IC_COIN -> { icc(IC_GOLD, l + 7f, b + 7f, 5.8f, 20); icc(IC_LIGHT_GOLD, l + 7f, b + 7f, 4.4f, 18); icr(IC_INK, l + 6.5f, b + 4.4f, 1.0f, 4.6f); icr(IC_INK, l + 5.2f, b + 6.5f, 3.6f, 0.9f); icr(IC_INK, l + 5.2f, b + 5.2f, 3.0f, 0.8f); }
            case IC_RECEIPT -> { icr(IC_INK, l + 2.6f, b + 1.6f, 8.8f, 11.6f); icr(IC_CREAM, l + 3.5f, b + 2.5f, 7.0f, 9.8f); icr(IC_INK, l + 4.4f, b + 9.6f, 5.2f, 0.9f); icr(IC_INK, l + 4.4f, b + 7.6f, 5.2f, 0.9f); icr(IC_INK, l + 4.4f, b + 5.6f, 3.4f, 0.9f); icc(IC_GOLD, l + 9.2f, b + 3.8f, 1.5f, 10); }
            case IC_HOUSE_COIN -> { icr(IC_SAND, l + 1.2f, b + 4.4f, 7.6f, 5.2f); ict(IC_RED, l + 5.0f, b + 12.4f, l + 0.2f, b + 9.4f, l + 9.8f, b + 9.4f); icc(IC_GOLD, l + 10.4f, b + 4.2f, 3.5f, 16); icc(IC_INK, l + 10.4f, b + 4.2f, 0.9f, 8); }
            case IC_HOUSE_WARN -> { icr(IC_SAND, l + 1.2f, b + 3.8f, 7.6f, 5.4f); ict(IC_RED, l + 5.0f, b + 12.4f, l + 0.2f, b + 9.2f, l + 9.8f, b + 9.2f); icc(IC_RED, l + 11.0f, b + 4.2f, 3.3f, 14); icr(IC_CREAM, l + 10.5f, b + 4.6f, 1.0f, 1.9f); icc(IC_CREAM, l + 11.0f, b + 3.0f, 0.6f, 8); }
            case IC_BREAD -> { icc(IC_GOLD, l + 7f, b + 6.4f, 5.2f, 20); icc(IC_LIGHT_GOLD, l + 7f, b + 6.6f, 4.2f, 18); icc(IC_INK, l + 4.6f, b + 8.0f, 0.55f, 6); icc(IC_INK, l + 5.4f, b + 8.8f, 0.55f, 6); icc(IC_INK, l + 7.0f, b + 8.0f, 0.55f, 6); icc(IC_INK, l + 7.8f, b + 8.8f, 0.55f, 6); icc(IC_INK, l + 9.4f, b + 8.0f, 0.55f, 6); icc(IC_INK, l + 10.2f, b + 8.8f, 0.55f, 6); }
            case IC_STORE -> { icr(IC_BLUE, l + 1.2f, b + 9.4f, 2.9f, 2.8f); icr(IC_CREAM, l + 4.1f, b + 9.4f, 2.9f, 2.8f); icr(IC_BLUE, l + 7.0f, b + 9.4f, 2.9f, 2.8f); icr(IC_CREAM, l + 9.9f, b + 9.4f, 2.9f, 2.8f); icr(IC_CREAM, l + 1.8f, b + 2.2f, 10.4f, 7.2f); icr(IC_BLUE, l + 3.0f, b + 3.0f, 2.6f, 3.2f); icr(IC_BLUE, l + 8.2f, b + 3.0f, 2.6f, 3.2f); }
            case IC_CRATE -> { icr(IC_SAND, l + 1.4f, b + 2.6f, 11.2f, 7.8f); icr(IC_INK, l + 1.4f, b + 5.8f, 11.2f, 0.9f); icr(IC_INK, l + 6.5f, b + 2.6f, 0.9f, 7.8f); icc(IC_GOLD, l + 7f, b + 11.2f, 2.3f, 12); }
            case IC_PURSE -> { icc(IC_GOLD, l + 7f, b + 5.8f, 4.9f, 18); icr(IC_GOLD, l + 5.2f, b + 8.8f, 3.6f, 2.8f); icr(IC_INK, l + 4.6f, b + 9.2f, 4.8f, 1.0f); icc(IC_INK, l + 7f, b + 5.2f, 0.9f, 8); }
            case IC_QUEUE -> { icc(IC_INK, l + 2.4f, b + 9.4f, 1.4f, 8); icc(IC_INK, l + 2.4f, b + 6.0f, 1.9f, 10); icr(IC_INK, l + 1.2f, b + 2.6f, 2.4f, 2.4f); icc(IC_GOLD, l + 7.0f, b + 9.4f, 1.4f, 8); icc(IC_GOLD, l + 7.0f, b + 6.0f, 1.9f, 10); icr(IC_GOLD, l + 5.8f, b + 2.6f, 2.4f, 2.4f); icc(IC_INK, l + 11.6f, b + 9.4f, 1.4f, 8); icc(IC_INK, l + 11.6f, b + 6.0f, 1.9f, 10); icr(IC_INK, l + 10.4f, b + 2.6f, 2.4f, 2.4f); }
            case IC_BAG_EMPTY -> { icr(IC_INK, l + 2.6f, b + 2.2f, 8.8f, 8.2f); icr(IC_INK, l + 4.6f, b + 10.2f, 0.9f, 2.0f); icr(IC_INK, l + 8.5f, b + 10.2f, 0.9f, 2.0f); icr(IC_INK, l + 4.6f, b + 11.4f, 4.8f, 0.9f); icc(IC_RED, l + 5.4f, b + 5.4f, 0.8f, 6); icc(IC_RED, l + 6.6f, b + 6.2f, 0.8f, 6); icc(IC_RED, l + 7.8f, b + 7.0f, 0.8f, 6); icc(IC_RED, l + 6.6f, b + 4.8f, 0.8f, 6); icc(IC_RED, l + 7.8f, b + 5.6f, 0.8f, 6); icc(IC_RED, l + 5.4f, b + 6.8f, 0.8f, 6); }
            case IC_SHELF_EMPTY -> { icr(IC_INK, l + 1.6f, b + 2.0f, 10.8f, 10.4f); icCut(l + 2.6f, b + 3.0f, 8.8f, 8.4f); icr(IC_INK, l + 2.6f, b + 6.4f, 8.8f, 1.0f); icr(IC_RED, l + 4.4f, b + 8.6f, 4.2f, 1.0f); }
            case IC_WHEAT -> { icr(IC_INK, l + 6.5f, b + 1.8f, 1.0f, 9.4f); icc(IC_GOLD, l + 5.2f, b + 5.2f, 1.25f, 8); icc(IC_GOLD, l + 8.8f, b + 5.6f, 1.25f, 8); icc(IC_GOLD, l + 5.0f, b + 7.2f, 1.25f, 8); icc(IC_GOLD, l + 9.0f, b + 7.6f, 1.25f, 8); icc(IC_GOLD, l + 5.4f, b + 9.2f, 1.25f, 8); icc(IC_GOLD, l + 8.6f, b + 9.6f, 1.25f, 8); icc(IC_GOLD, l + 7.0f, b + 11.6f, 1.25f, 8); }
            case IC_SPOIL -> { icr(IC_RED, l + 6.3f, b + 6.4f, 1.4f, 4.8f); ict(IC_RED, l + 4.2f, b + 6.8f, l + 9.8f, b + 6.8f, l + 7f, b + 2.8f); }
            case IC_CART -> { icr(IC_INK, l + 2.6f, b + 4.8f, 8.6f, 4.6f); icr(IC_INK, l + 1.2f, b + 9.2f, 4.2f, 0.9f); icr(IC_INK, l + 4.6f, b + 9.2f, 0.9f, 3.8f); icc(IC_INK, l + 4.2f, b + 2.4f, 1.5f, 10); icc(IC_INK, l + 9.6f, b + 2.4f, 1.5f, 10); }
            case IC_BOLT -> { ict(IC_GOLD, l + 8.8f, b + 12.8f, l + 2.6f, b + 6.6f, l + 7.0f, b + 6.6f); ict(IC_GOLD, l + 7.0f, b + 6.6f, l + 11.4f, b + 7.0f, l + 5.2f, b + 1.2f); icr(IC_GOLD, l + 5.6f, b + 5.4f, 3.4f, 2.2f); }
            case IC_CLOCK -> { icc(IC_INK, l + 7f, b + 7f, 5.8f, 20); icCutC(l + 7f, b + 7f, 4.5f, 18); icr(IC_INK, l + 6.5f, b + 7.0f, 1.0f, 3.4f); icr(IC_INK, l + 7.0f, b + 6.5f, 2.9f, 1.0f); icc(IC_INK, l + 7f, b + 7f, 0.8f, 8); }
            case IC_SUN -> { icc(IC_GOLD, l + 7f, b + 7f, 3.7f, 18); for (int k = 0; k < 8; k++) { double a = k * Math.PI / 4.0; icc(IC_GOLD, l + 7f + (float) Math.cos(a) * 6.0f, b + 7f + (float) Math.sin(a) * 6.0f, 0.85f, 6); } }
            case IC_MOON -> { icc(IC_GOLD, l + 6.4f, b + 7.0f, 5.2f, 20); icCutC(l + 9.0f, b + 8.4f, 4.3f, 18); icc(IC_GOLD, l + 11.2f, b + 3.2f, 0.9f, 8); }
            case IC_BOOK -> { icr(IC_BLUE, l + 1.8f, b + 2.0f, 10.4f, 10.4f); icr(IC_CREAM, l + 3.4f, b + 2.8f, 8.2f, 8.8f); icr(IC_INK, l + 1.8f, b + 2.0f, 1.6f, 10.4f); icr(IC_INK, l + 4.6f, b + 8.6f, 5.2f, 0.9f); icr(IC_INK, l + 4.6f, b + 6.6f, 5.2f, 0.9f); icr(IC_INK, l + 4.6f, b + 4.6f, 3.6f, 0.9f); }
            case IC_BULB -> { icc(IC_GOLD, l + 7f, b + 8.8f, 4.0f, 18); icr(IC_INK, l + 5.2f, b + 2.0f, 3.6f, 2.8f); icr(IC_INK, l + 5.8f, b + 4.2f, 2.4f, 1.2f); }
            case IC_TARGET -> { icc(IC_RED, l + 7f, b + 7f, 5.8f, 16); icCutC(l + 7f, b + 7f, 4.2f, 14); icc(IC_RED, l + 7f, b + 7f, 2.8f, 12); icCutC(l + 7f, b + 7f, 1.4f, 10); icc(IC_RED, l + 7f, b + 7f, 0.7f, 8); }
            case IC_CHAT -> { icr(IC_BLUE, l + 1.2f, b + 5.8f, 7.8f, 5.4f); ict(IC_BLUE, l + 2.2f, b + 5.8f, l + 4.8f, b + 5.8f, l + 2.2f, b + 3.4f); icc(IC_CREAM, l + 3.2f, b + 8.4f, 0.55f, 6); icc(IC_CREAM, l + 5.2f, b + 8.4f, 0.55f, 6); icc(IC_CREAM, l + 7.2f, b + 8.4f, 0.55f, 6); icr(IC_GOLD, l + 5.8f, b + 2.6f, 7.0f, 4.8f); ict(IC_GOLD, l + 10.4f, b + 2.6f, l + 12.6f, b + 1.0f, l + 12.6f, b + 2.6f); icc(IC_CREAM, l + 7.6f, b + 5.0f, 0.5f, 6); icc(IC_CREAM, l + 9.4f, b + 5.0f, 0.5f, 6); icc(IC_CREAM, l + 11.2f, b + 5.0f, 0.5f, 6); }
            case IC_WAVE -> { for (int row = 0; row < 3; row++) { float yy = b + 9.6f - row * 3.0f; icr(IC_RED, l + 1.2f, yy, 2.2f, 1.0f); icr(IC_RED, l + 3.4f, yy + 0.7f, 2.2f, 1.0f); icr(IC_RED, l + 5.6f, yy, 2.2f, 1.0f); icr(IC_RED, l + 7.8f, yy + 0.7f, 2.2f, 1.0f); icr(IC_RED, l + 10.0f, yy, 2.4f, 1.0f); } }
            case IC_SWIRL -> { icc(IC_INK, l + 7f, b + 7f, 5.6f, 18); icCutC(l + 7f, b + 7f, 4.2f, 16); icc(IC_INK, l + 7f, b + 7f, 2.8f, 14); icCutC(l + 7f, b + 7f, 1.4f, 12); icc(IC_INK, l + 7f, b + 7f, 0.7f, 8); }
            case IC_SCALES -> { icr(IC_INK, l + 6.5f, b + 2.0f, 1.0f, 8.6f); icr(IC_INK, l + 4.0f, b + 1.6f, 6.0f, 1.0f); icr(IC_INK, l + 1.4f, b + 9.8f, 11.2f, 1.0f); ict(IC_GOLD, l + 1.0f, b + 9.4f, l + 5.2f, b + 9.4f, l + 3.1f, b + 6.0f); ict(IC_GOLD, l + 8.8f, b + 9.4f, l + 13.0f, b + 9.4f, l + 10.9f, b + 6.0f); icc(IC_INK, l + 7f, b + 10.6f, 1.1f, 8); }
            case IC_LIST -> { icr(IC_INK, l + 2.2f, b + 9.4f, 9.6f, 1.7f); icr(IC_INK, l + 2.2f, b + 6.2f, 9.6f, 1.7f); icr(IC_INK, l + 2.2f, b + 3.0f, 9.6f, 1.7f); icc(IC_GOLD, l + 1.0f, b + 10.25f, 0.75f, 6); icc(IC_GOLD, l + 1.0f, b + 7.05f, 0.75f, 6); icc(IC_GOLD, l + 1.0f, b + 3.85f, 0.75f, 6); }
            case IC_COLUMN -> { icr(IC_INK, l + 1.4f, b + 1.6f, 11.2f, 1.4f); icr(IC_INK, l + 1.8f, b + 10.4f, 10.4f, 1.6f); icr(IC_INK, l + 3.2f, b + 3.0f, 1.7f, 7.4f); icr(IC_INK, l + 6.15f, b + 3.0f, 1.7f, 7.4f); icr(IC_INK, l + 9.1f, b + 3.0f, 1.7f, 7.4f); ict(IC_INK, l + 7f, b + 12.8f, l + 1.6f, b + 10.4f, l + 12.4f, b + 10.4f); }
            case IC_POINTER -> { icr(IC_RED, l + 7.8f, b + 6.6f, 4.6f, 1.8f); icr(IC_RED, l + 2.0f, b + 4.6f, 6.4f, 3.8f); icr(IC_RED, l + 3.4f, b + 8.2f, 2.0f, 1.6f); }
            case IC_MAGNIFIER -> { icc(IC_INK, l + 6.0f, b + 8.2f, 4.2f, 18); icCutC(l + 6.0f, b + 8.2f, 2.9f, 16); icr(IC_BLUE, l + 8.4f, b + 4.2f, 1.8f, 1.8f); icr(IC_BLUE, l + 9.8f, b + 2.8f, 1.8f, 1.8f); icr(IC_BLUE, l + 11.0f, b + 1.4f, 1.8f, 1.8f); }
            case IC_TOOL -> { for (int k = 0; k < 4; k++) icr(IC_INK, l + 2.6f + k * 1.9f, b + 2.6f + k * 1.9f, 2.3f, 2.3f); icc(IC_INK, l + 10.4f, b + 10.0f, 2.4f, 14); icCutC(l + 10.8f, b + 10.4f, 0.9f, 10); icCut(l + 11.2f, b + 10.0f, 1.6f, 0.9f); icc(IC_INK, l + 2.8f, b + 3.0f, 1.9f, 12); icCutC(l + 3.0f, b + 3.2f, 0.8f, 8); }
            case IC_MEGAPHONE -> { ict(IC_GOLD, l + 1.8f, b + 5.6f, l + 1.8f, b + 8.4f, l + 10.4f, b + 11.8f); ict(IC_GOLD, l + 1.8f, b + 8.4f, l + 10.4f, b + 11.8f, l + 10.4f, b + 2.2f); icr(IC_GOLD, l + 1.6f, b + 6.2f, 2.2f, 3.4f); icr(IC_INK, l + 3.0f, b + 2.8f, 1.6f, 3.6f); icc(IC_RED, l + 11.8f, b + 11.2f, 0.7f, 6); icc(IC_RED, l + 12.6f, b + 9.6f, 0.65f, 6); icc(IC_RED, l + 12.0f, b + 7.8f, 0.7f, 6); }
            case IC_NOTE -> { icr(IC_INK, l + 2.4f, b + 1.8f, 9.2f, 10.8f); icr(IC_CREAM, l + 3.4f, b + 2.8f, 7.2f, 8.8f); icr(IC_INK, l + 4.4f, b + 9.6f, 5.2f, 0.9f); icr(IC_INK, l + 4.4f, b + 7.6f, 5.2f, 0.9f); icr(IC_INK, l + 4.4f, b + 5.6f, 4.0f, 0.9f); icr(IC_RED, l + 8.4f, b + 10.4f, 1.6f, 3.2f); }
            case IC_TAG -> { icr(IC_GOLD, l + 1.8f, b + 4.8f, 9.8f, 4.8f); ict(IC_GOLD, l + 11.6f, b + 4.8f, l + 11.6f, b + 9.6f, l + 13.6f, b + 7.2f); icCutC(l + 3.8f, b + 7.2f, 1.0f, 8); }
            case IC_PARENT -> { icc(IC_INK, l + 4.4f, b + 9.6f, 2.2f, 10); icc(IC_INK, l + 4.4f, b + 6.2f, 2.8f, 12); icr(IC_INK, l + 1.8f, b + 2.2f, 5.2f, 4.4f); icc(IC_GOLD, l + 10.4f, b + 6.8f, 1.6f, 10); icc(IC_GOLD, l + 10.4f, b + 4.6f, 1.8f, 10); icr(IC_GOLD, l + 8.6f, b + 2.0f, 3.6f, 2.8f); }
            case IC_CHECK -> { icc(IC_GREEN, l + 7f, b + 7f, 5.8f, 18); icr(IC_CREAM, l + 3.4f, b + 6.6f, 1.4f, 1.2f); icr(IC_CREAM, l + 4.6f, b + 5.6f, 1.4f, 1.2f); icr(IC_CREAM, l + 5.8f, b + 6.4f, 1.4f, 1.4f); icr(IC_CREAM, l + 7.0f, b + 7.6f, 1.4f, 1.4f); icr(IC_CREAM, l + 8.2f, b + 8.8f, 1.4f, 1.4f); }
            case IC_INFO -> { icc(IC_BLUE, l + 7f, b + 7f, 5.8f, 18); icc(IC_CREAM, l + 7f, b + 10.0f, 0.9f, 8); icr(IC_CREAM, l + 6.2f, b + 4.0f, 1.6f, 4.8f); }
            case IC_BASKET -> { icr(IC_GOLD, l + 2.2f, b + 3.0f, 9.6f, 5.6f); icCut(l + 4.2f, b + 4.2f, 1.0f, 3.2f); icCut(l + 6.4f, b + 4.2f, 1.0f, 3.2f); icCut(l + 8.6f, b + 4.2f, 1.0f, 3.2f); icr(IC_INK, l + 4.2f, b + 9.0f, 1.0f, 2.6f); icr(IC_INK, l + 8.8f, b + 9.0f, 1.0f, 2.6f); icr(IC_INK, l + 4.2f, b + 11.0f, 5.6f, 1.0f); }
            default -> { icc(IC_GREEN, l + 6.6f, b + 7.4f, 4.8f, 18); icCutC(l + 9.4f, b + 9.2f, 4.4f, 16); icr(IC_INK, l + 2.6f, b + 2.0f, 0.9f, 4.6f); }
        }
        if (scaled) shapes.setTransformMatrix(iconIdentity);
    }

    private static String periodName(int hour) {
        if (hour >= 5 && hour < 9) return "утро";
        if (hour >= 9 && hour < 17) return "день";
        if (hour >= 17 && hour < 21) return "вечер";
        return "ночь";
    }

    private static String money(double v) {
        return String.format(Locale.ROOT, "%,d", Math.round(v)).replace(',', ' ');
    }

    private void drawHudText() {
        // ---- top app bar (never clipped by the HUD clip below it)
        fontTitle.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
        fontTitle.draw(batch, "УЕЗД", 54f, h - 17f);
        float chipY = h - TOPBAR_H + 13f;
        for (int i = 0; i < chipCount; i++) {
            if (chipStyle[i] == 2) fontMedium.setColor(ON_SECONDARY_CONTAINER[0], ON_SECONDARY_CONTAINER[1], ON_SECONDARY_CONTAINER[2], 1f);
            else fontMedium.setColor(INK[0], INK[1], INK[2], 1f);
            fontMedium.draw(batch, chipText[i], chipX[i] + 13f, chipY + 19f);
        }
        if (hintVisible) {
            fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 0.9f);
            fontSmall.draw(batch, HINT, topHintX, h - 20f);
        }
        // everything below the header is clipped to the area under the top app bar, so a panel sliding out from
        // under the header never paints text over it
        scissorBase();

        // ---- summary: the rail (base layer) and the full sheet sliding in over it from the left edge
        if (summaryAnim < 0.999f) {
            // while the sheet slides in, the part of the rail it already covers is clipped away (no double text)
            if (summarySheetVisible()) scissorOn(sumRightNow(), 0f, w - sumRightNow(), h);
            float rx = railXNow(), ry = railY();
            fontName.setColor(INK[0], INK[1], INK[2], 1f);
            fontName.draw(batch, "Сводка", rx + 18f, ry + RAIL_H - 15f);
            for (int i = 0; i < railItems.size(); i++) {
                RailItem it = railItems.get(i);
                if (it.fontKind == 0) { fontValue.setColor(INK[0], INK[1], INK[2], 1f); fontValue.draw(batch, it.value, it.valueX, it.valueY); }
                else if (it.fontKind == 1) { fontBold.setColor(INK[0], INK[1], INK[2], 1f); fontBold.draw(batch, it.value, it.valueX, it.valueY); }
                else { fontSmall.setColor(INK[0], INK[1], INK[2], 1f); fontSmall.draw(batch, it.value, it.valueX, it.valueY); }
                fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 0.95f);
                fontSmall.draw(batch, fit(fontSmall, it.label, it.w - 40f), it.labelX, it.labelY);
            }
            if (summarySheetVisible()) scissorBase();
        }
        if (summarySheetVisible()) {
            float sx = sumX(), sy = sumY();
            fontName.setColor(INK[0], INK[1], INK[2], 1f);
            fontName.draw(batch, "Сводка", sx + SUM_PAD, sy + PANEL_H - 18f);
            drawTabRowText(SUMMARY_TABS, SUMMARY_TABS.length, sumTabX, sumTabW, sumTabY, summaryTab, sumTabHover);
            // section strip: tag + explanation
            if (summaryTab <= 2) fontMedium.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
            else fontMedium.setColor(INK[0], INK[1], INK[2], 1f);
            fontMedium.draw(batch, sumTagText, sumTagX + 11f, sumTagY + 16.5f);
            fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 1f);
            fontSmall.draw(batch, fit(fontSmall, sumTagHint, PANEL_W - SUM_PAD - 60f - sumTagW), sumTagX + sumTagW + 10f, sumTagY + 16.5f);
            // detail toggle label ("Список" / "Плитки")
            if (detailBtnHover) fontSmall.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
            else fontSmall.setColor(ON_SECONDARY_CONTAINER[0], ON_SECONDARY_CONTAINER[1], ON_SECONDARY_CONTAINER[2], 1f);
            fontSmall.draw(batch, detailBtnText, detailBtnX + 16f, detailBtnY + 19.5f);
            drawMetrics(summaryMetrics, !detailMode);
            fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], summaryActive != null ? 1f : 0.88f);
            fontSmall.draw(batch, fit(fontSmall, summaryCaption, PANEL_W - SUM_PAD - 44f), sx + SUM_PAD, sy + 26.5f);
        }

        // ---- legend: the pill in the bottom-right corner and its sheet rising above it
        {
            float px = legendPillX(), py = legendPillY();
            fontName.setColor(INK[0], INK[1], INK[2], 1f);
            fontName.draw(batch, "Легенда", px + 74f, py + 29.5f);
        }
        if (legendSheetVisible()) {
            // the sheet rises from under the pill: its text is clipped to the area above the pill
            scissorOn(0f, legendPillY() + PILL_H, w, h);
            float lxP = legendXNow(), lyPanel = legendSheetYNow();
            float lx = lxP + 18f;
            float row0 = lyPanel + LEGEND_H - 66f;
            fontName.setColor(INK[0], INK[1], INK[2], 1f);
            fontName.draw(batch, "Легенда", lx, lyPanel + LEGEND_H - 20f);
            fontMedium.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 1f);
            fontMedium.draw(batch, "Жители", lx, lyPanel + LEGEND_H - 44f);
            fontSmall.setColor(INK[0], INK[1], INK[2], 1f);
            float c2 = lx + 152f;
            fontSmall.draw(batch, "спит", lx + 19f, row0);
            fontSmall.draw(batch, "покупает", lx + 19f, row0 - 23f);
            fontSmall.draw(batch, "ищет работу", lx + 19f, row0 - 46f);
            fontSmall.draw(batch, "отдыхает", lx + 19f, row0 - 69f);
            fontSmall.draw(batch, "ест", c2 + 19f, row0);
            fontSmall.draw(batch, "кассир", c2 + 19f, row0 - 23f);
            fontSmall.draw(batch, "работает", c2 + 19f, row0 - 46f);
            fontSmall.draw(batch, "голоден", c2 + 19f, row0 - 69f);
            fontMedium.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 1f);
            fontMedium.draw(batch, "Настроения", lx, lyPanel + LEGEND_H - 160f);
            fontSmall.setColor(INK[0], INK[1], INK[2], 1f);
            float my1 = lyPanel + LEGEND_H - 182f, my2 = lyPanel + LEGEND_H - 205f;
            fontSmall.draw(batch, "обижен · кольцо", lx + 19f, my1 + 5f);
            fontSmall.draw(batch, "доволен · искра", lx + 19f, my2 + 5f);
            fontSmall.draw(batch, "молодожёны", c2 + 19f, my1 + 5f);
            fontSmall.draw(batch, "бунтует · кольцо", c2 + 19f, my2 + 5f);
            fontMedium.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 1f);
            fontMedium.draw(batch, "Карта", lx, lyPanel + LEGEND_H - 238f);
            fontSmall.setColor(INK[0], INK[1], INK[2], 1f);
            float[] mapColX = {lx, lx + 98f, lx + 196f};
            for (int i = 0; i < MAP_LEGEND_LABELS.length; i++) {
                int row = i / 3, col = i % 3;
                fontSmall.draw(batch, MAP_LEGEND_LABELS[i], mapColX[col] + 19f, lyPanel + LEGEND_H - 262f - row * 23f);
            }
            scissorBase();
        }

        // ---- chronicle ticker + its rising sheet (bottom centre): agenda first, then the news feed
        {
            float px = chronPillX(), py = chronPillY(), pw = chronPillW();
            boolean urgent = !tickerAdvice && tickerTier >= 2 && uiTime - tickerSince < 3.0f;
            String label = tickerAdvice ? "Совет" : "Хроника";
            fontName.setColor(INK[0], INK[1], INK[2], 1f);
            fontName.draw(batch, label, px + 38f, py + 29.5f);
            glyphs.setText(fontName, label);
            float textLeft = px + 38f + glyphs.width + 20f;
            String line = tickerAdvice ? tickerText : (tickerDate.isEmpty() ? tickerText : tickerDate + " · " + tickerText);
            float avail = pw - (textLeft - px) - 16f;
            if (urgent) {
                line = fit(fontMedium, line, avail);
                fontMedium.setColor(INK[0], INK[1], INK[2], 1f);
                fontMedium.draw(batch, line, textLeft, py + 29.5f);
            } else {
                line = fit(fontSmall, line, avail);
                if (tickerAdvice) fontSmall.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 0.95f);
                else fontSmall.setColor(INK[0], INK[1], INK[2], 0.92f);
                fontSmall.draw(batch, line, textLeft, py + 28.5f);
            }
        }
        if (chronSheetVisible()) {
            scissorOn(0f, chronPillY() + PILL_H, w, h);
            float cxP = chronXNow(), cyP = chronYNow(), top = cyP + CHRON_H;
            fontName.setColor(INK[0], INK[1], INK[2], 1f);
            fontName.draw(batch, "Хроника", cxP + 20f, top - 18f);
            String stats = "Оценка " + String.format(Locale.ROOT, "%.1f", sim.townRating()) + " · целей выполнено: " + sim.goalsDone;
            fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 1f);
            drawRight(fontSmall, stats, cxP + CHRON_W - 20f, top - 18f);
            fontMedium.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 1f);
            fontMedium.draw(batch, "Повестка управы", cxP + 20f, top - 52f);
            int goalsShown = Math.min(3, sim.goals.size());
            for (int i = 0; i < goalsShown; i++) {
                Simulation.Goal g = sim.goals.get(i);
                float yb = top - 84f - i * 40f;
                String pct = Math.round(sim.goalProgress(g) * 100.0) + "%";
                glyphs.setText(fontMedium, pct);
                float pctW = glyphs.width;
                fontMedium.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
                fontMedium.draw(batch, pct, cxP + CHRON_W - 20f - pctW, yb);
                String reward = g.rewardText();
                glyphs.setText(fontSmall, reward);
                float rewardW = glyphs.width;
                fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 0.95f);
                fontSmall.draw(batch, reward, cxP + CHRON_W - 20f - pctW - 14f - rewardW, yb - 1f);
                float maxText = CHRON_W - 40f - pctW - 14f - rewardW - 18f;
                String gt = fit(fontMedium, g.text, maxText);
                fontMedium.setColor(INK[0], INK[1], INK[2], 1f);
                fontMedium.draw(batch, gt, cxP + 20f, yb);
            }
            if (goalsShown == 0) {
                fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 0.9f);
                fontSmall.draw(batch, "Повестка пуста — управа подберёт новые цели", cxP + 20f, top - 84f);
            }
            fontMedium.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 1f);
            fontMedium.draw(batch, "Лента событий", cxP + 20f, top - 216f);
            if (chronRowCount > 0) {
                fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 0.85f);
                drawRight(fontSmall, "клик по событию — показать место", cxP + CHRON_W - 20f, top - 216f);
            } else {
                fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 0.9f);
                fontSmall.draw(batch, "Пока тихо: новости появятся, как только в городке что-то случится", cxP + 20f, top - 234f);
            }
            for (int i = 0; i < chronRowCount; i++) {
                Simulation.ChronicleEvent ev = chronShown.get(i);
                float by = chronRowY[i] + 17.5f;
                fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 1f);
                fontSmall.draw(batch, shortDate(ev.day), cxP + 26f, by);
                String txt = fit(fontSmall, ev.text, CHRON_W - 20f - 84f - 26f);
                if (i == chronHoverRow) fontSmall.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
                else fontSmall.setColor(INK[0], INK[1], INK[2], 1f);
                fontSmall.draw(batch, txt, cxP + 20f + 84f, by);
            }
            scissorBase();
        }

        // ---- vertical speed rail: short names beside the stops, full speed name (and the throttled note) to its left
        float svx = speedX(), svy = speedY();
        for (int i = 0; i < SPEED_STOPS; i++) {
            String shortLabel = SPEEDS[i].shortLabel;
            float ly = speedStopY(i) + (i == speedIndex ? 4.5f : 4f);
            if (i == speedIndex) {
                fontMedium.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
                fontMedium.draw(batch, shortLabel, svx + 42f, ly);
            } else {
                fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 1f);
                fontSmall.draw(batch, shortLabel, svx + 42f, ly);
            }
        }
        int speedLabelIdx = speedHoverStop >= 0 ? speedHoverStop : speedIndex;
        String speedLong = SPEEDS[speedLabelIdx].longLabel;
        fontMedium.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], speedHoverStop >= 0 && speedHoverStop != speedIndex ? 0.85f : 1f);
        drawRight(fontMedium, speedLong, svx - 10f, svy + SPEED_H - 8f);
        if (throttled) {
            fontSmall.setColor(0.60f, 0.26f, 0.18f, 0.95f);
            drawRight(fontSmall, "не успевает — идёт медленнее", svx - 10f, svy + 26f);
        }

        // ---- selected resident or building: compact card at the top centre and the full sheet (drops from the top)
        if (cardShown()) {
            boolean sheetC = cardSheetVisible();
            String title;
            if (residentSelected()) {
                Agent a = sim.agents.get(selectedAgent);
                title = a.name + ", " + (int) a.age + " " + ageWord((int) a.age) + " (" + (a.male ? "м" : "ж") + ")";
            } else {
                title = buildingTitle(sim.buildings.get(selectedBuilding));
            }
            // the compact card is a persistent base layer: its text is clipped at the dropping sheet's bottom edge,
            // so the sheet covers the compact text smoothly instead of the two texts overlapping
            if (cardAnim < 0.999f) {
                if (sheetC) scissorOn(0f, 0f, w, expandedCardY());
                float cx = compactXNow();
                drawInfoTitleAt(title, cx, compactCardTop());
                drawMetrics(compactMetrics, true);
                if (infoHasCaption) {
                    fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], compactActive != null ? 1f : 0.88f);
                    fontSmall.draw(batch, fit(fontSmall, compactCaption, CARD_W - 48f), cx + 24f, compactCardY() + 17f);
                }
                if (sheetC) scissorBase();
            }
            if (sheetC) {
                float cx0 = cardXNow();
                float listX = cx0 + 20f, listRight = cx0 + CARD_W - 20f;
                drawInfoTitleAt(title, cx0, sheetTop());
                fontSmall.setColor(INK[0], INK[1], INK[2], 1f);
                fontSmall.draw(batch, infoBadgeText, infoBadgeX + 11f, infoBadgeY + 17.5f);
                drawTabRowText(infoTabLabels, infoTabCount, infoTabX, infoTabW, infoTabY, infoTab, infoTabHover);
                if (residentSelected()) {
                    drawMetrics(infoMetrics, !detailMode);
                } else {
                    float y0 = sheetTop() - 96f, step = 24f, maxW = listRight - listX;
                    if (infoTab == 0 && !amenitySelected()) drawPeopleList(listX, listRight, y0, step, maxW);
                    else drawMetrics(infoMetrics, !detailMode);
                }
                if (infoHasCaption) {
                    fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], infoActive != null ? 1f : 0.88f);
                    fontSmall.draw(batch, fit(fontSmall, infoCaption, CARD_W - 56f), cx0 + 28f, expandedCardY() + 26.5f);
                }
            }
        }

        // ---- uprava (bottom-left) and the chart wing beside the summary
        drawUpravaText();
        if (chartFlyVisible() && chartOrigin != 0) {
            // the wing's line and text stay inside the wing rectangle: hidden behind the summary while sliding out,
            // and below the top bar while dropping in
            scissorWing();
            drawChartFlyText();
            scissorBase();
        }

        // ---- floating tooltip on top of everything
        if (!tipText.isEmpty()) {
            fontSmall.setColor(1f, 1f, 1f, 1f);   // tooltips are dark inverse-surface pills with white text
            fontSmall.draw(batch, tipText, tipX + 14f, tipY + 20f);
        }
        scissorOff();
    }

    // =====================================================================
    // Info cards: residents and buildings share one layout (header, badge, tabs, rows)
    // =====================================================================

    private void layoutRow(Metric m, float iconX, float labelX, float rightX, float y, float maxW) {
        m.x = iconX;
        m.labelX = labelX;
        m.y = y;
        m.rightX = rightX;
        float valRight = rightX - (m.navLink ? 13f : 0f); // room for the "›" chevron of a clickable row
        m.value = fit(fontBold, m.rawValue, maxW * 0.62f);
        glyphs.setText(fontBold, m.value);
        float vw = glyphs.width;
        m.label = fit(font, m.labelText, maxW - vw - 16f);
        glyphs.setText(font, m.label);
        float lw = glyphs.width;
        m.labelEnd = labelX + lw;
        m.valueStart = valRight - vw;
        m.leader = m.valueStart - m.labelEnd > 16f;
    }

    private Metric addMetric(java.util.List<Metric> list, int icon, String label, String value,
                             float iconX, float labelX, float rightX, float y, float maxW) {
        Metric m = new Metric();
        m.icon = icon;
        m.labelText = label;
        m.rawValue = value;
        m.hint = hintFor(label);
        m.compactTile = false;
        layoutRow(m, iconX, labelX, rightX, y, maxW);
        list.add(m);
        return m;
    }

    /** A row of a resident's card that navigates somewhere when clicked (Дом, Семья, Работа, Родитель). */
    private Metric addNavMetric(java.util.List<Metric> list, int icon, String label, String value,
                                float iconX, float labelX, float rightX, float y, float maxW) {
        Metric m = addMetric(list, icon, label, value, iconX, labelX, rightX, y, maxW);
        m.navLink = true;
        layoutRow(m, iconX, labelX, rightX, y, maxW);
        return m;
    }

    private static boolean isTileLabel(String label) {
        return switch (label) {
            case "Сытость", "Силы", "Здоровье", "Настроение", "Доверие", "Обида",
                    "Денег у семьи", "Еды у семьи",
                    "Ум", "Воля", "Общительность", "Тревожность", "Внушаемость",
                    "Равенство", "Порядок", "Традиция", "Вина", "Критичность", "Ритм дня",
                    "Детей в семье", "Мастерство", "Знание", "Влияние", "Знакомых",
                    "Событий в памяти", "Ждёт цену хлеба", "Смена" -> true;
            default -> false;
        };
    }

    /** One-line explanation shown in the hover/click caption bar ("label — hint"). */
    private String hintFor(String label) {
        return switch (label) {
            case "Жителей" -> "все живые жители городка, чел.";
            case "Детей" -> "жители младше 16 лет, чел.";
            case "Работают" -> "имеют место работы, чел.";
            case "Граждан" -> "зарегистрированы в управе, чел.";
            case "Школьников" -> "дети от 6 до 16 лет, чел.";
            case "Средний возраст" -> "средний возраст всех жителей, лет";
            case "Налог с зарплат" -> "ставка налога на зарплаты, %";
            case "Сборы за жильё" -> "налог на жильё, собранный в казну, М (монеты)";
            case "Сытость" -> "сытость, 0–100%";
            case "Настроение" -> "настроение, 0–100%";
            case "Здоровье" -> "здоровье, 0–100%";
            case "Доверие" -> "доверие к власти, 0–100%";
            case "Обида" -> "накопленная обида, 0–100%";
            case "Обиженных (≥ 50)" -> "доля жителей с обидой 50 и выше, %";
            case "Болеют сейчас" -> "жители, которые болеют сейчас, чел.";
            case "Вылечено от болезней" -> "пациенты, вылеченные в больнице, чел.";
            case "Домов" -> "жилые дома городка";
            case "Строек" -> "дома, которые строят сейчас";
            case "Построено" -> "срубы, завершённые бригадами";
            case "Пустует домов" -> "муниципальные дома без жильцов";
            case "Бездомных" -> "жители без крыши, чел.";
            case "Бездомные" -> "жители без крыши, чел.";
            case "Выселено" -> "выселения за долг по жилью";
            case "Семей" -> "домохозяйства городка";
            case "Рождений" -> "дети, родившиеся в городке";
            case "Смертей (голод)" -> "все смерти; в скобках — от голода";
            case "Казна" -> "баланс городской казны, М (монеты)";
            case "Собрано налогов" -> "доходы казны с зарплат и жилья, М (монеты)";
            case "Налог на жильё" -> "плата за дом, М/день (монет в день)";
            case "Недоимка по жилью" -> "неоплаченный налог на жильё, М (монеты)";
            case "Цена хлеба" -> "цена единицы еды в лавках, М (монеты)";
            case "Хлеб" -> "цена хлеба в лавках, М (монеты)";
            case "Еды в лавках" -> "запас еды на полках лавок, единицы еды";
            case "Еды у семей" -> "запасы еды в семьях, единицы еды";
            case "Денег у семей" -> "деньги на руках у семей, М (монеты)";
            case "Очередь сейчас" -> "покупатели, ждущие кассу, чел.";
            case "Ушло без покупки" -> "не дождались очереди или денег, чел.";
            case "Пустых полок (всего)" -> "попытки купить при пустых полках";
            case "Куплено" -> "покупок еды за всё время, единицы еды";
            case "Съедено" -> "съеденных порций, единицы еды";
            case "Произведено" -> "еды произведено фермами, единицы еды";
            case "Испорчено" -> "еда, испортившаяся на складах, единицы еды";
            case "Урожай года" -> "множитель урожая в этом году, × от обычного";
            case "Закупка у ферм" -> "оптовая цена еды для лавок, М (монеты)";
            case "Статус" -> "положение жителя или дома";
            case "Болезнь" -> "болеет; выздоровеет через N дней";
            case "Семья" -> "дом, в котором живёт семья; нажмите, чтобы открыть";
            case "Муж" -> "супруг: пара, с которой начата своя семья (свадьба была в городке)";
            case "Жена" -> "супруга: пара, с которой начата своя семья (свадьба была в городке)";
            case "Денег у семьи" -> "общий кошелёк семьи, М (монеты)";
            case "Еды у семьи" -> "запас еды в семье, единицы еды";
            case "Силы" -> "энергия, 0–100%";
            case "Работа" -> "профессия, место и ставка; нажмите, чтобы открыть";
            case "Сейчас" -> "чем занят прямо сейчас";
            case "Ум" -> "интеллект, 0–1";
            case "Воля" -> "воля, 0–1 (раньше выходит на работу)";
            case "Общительность" -> "общительность, 0–1";
            case "Тревожность" -> "тревожность, 0–1 (раньше встаёт)";
            case "Внушаемость" -> "внушаемость, 0–1";
            case "Равенство" -> "ось: −1 рынок … +1 равенство";
            case "Порядок" -> "ось: −1 свобода … +1 порядок";
            case "Традиция" -> "ось: −1 прогресс … +1 традиция";
            case "Вина" -> "на кого привычно злиться";
            case "Критичность" -> "критичность мышления, 0–100%";
            case "Ритм дня" -> "из черт: жаворонок, средний или сова";
            case "Дом" -> "дом семьи; нажмите, чтобы открыть";
            case "Детей в семье" -> "дети младше 16 лет в семье, чел.";
            case "Родитель" -> "родитель, если он жив; нажмите, чтобы открыть";
            case "Мастерство" -> "навык труда, 0–100%";
            case "Знание" -> "навык знаний, 0–100%";
            case "Влияние" -> "навык влияния, 0–100%";
            case "Знакомых" -> "сколько людей знает, чел.";
            case "Событий в памяти" -> "записей в личной памяти";
            case "Ждёт цену хлеба" -> "привычная цена хлеба, М (монеты)";
            case "Смена" -> "часы работы";
            case "Люди" -> "все живые жители городка, чел.";
            case "Жильцов" -> "жители, закреплённые за домом, чел.";
            case "Детей в доме" -> "дети младше 16 лет в доме, чел.";
            case "Недоимка по налогу" -> "долг семьи по налогу на жильё, М (монеты)";
            case "Выселение при недоимке" -> "порог долга для выселения, М (монеты)";
            case "Еды на полках" -> "запас еды в этой лавке, единицы еды";
            case "Кассиров" -> "занятые места кассиров";
            case "Часы работы" -> "когда место открыто";
            case "Ставка кассира" -> "зарплата кассира, М/ч (монет в час)";
            case "Запас на складе" -> "еда на складе фермы, единицы еды";
            case "Погода" -> "сегодняшняя погода";
            case "Рабочих" -> "занятые места рабочих";
            case "Ставка" -> "зарплата, М/ч (монет в час)";
            case "Сезонность урожая" -> "колебания урожая за год, %";
            case "Учеников" -> "дети школьного возраста, чел.";
            case "Учителей" -> "занятые места учителей";
            case "Учитель на месте" -> "идёт ли сейчас урок";
            case "Занятия" -> "часы уроков";
            case "Ставка учителя" -> "зарплата учителя, М/ч (монет в час)";
            case "Обучение" -> "плата за школу";
            case "Писарей" -> "занятые места писарей";
            case "На смене" -> "есть ли кто-то на рабочем месте";
            case "Регистраций граждан" -> "сколько человек получили гражданство, чел.";
            case "Пошлина за регистрацию" -> "плата за оформление, М (монеты)";
            case "Ставка писаря" -> "зарплата писаря, М/ч (монет в час)";
            case "Граждан в городе" -> "все граждане городка, чел.";
            case "Глава управы" -> "самый влиятельный писарь на ставке в управе — он решает, что строить";
            case "Последнее решение" -> "последний заказ управы: вид работ и день, когда он начат";
            case "Прошения" -> "просьбы жителей, обиженных на власть: чего им не хватает (копятся несколько дней)";
            case "Прошений" -> "сколько прошений ждёт ответа управы, чел. (копятся несколько дней)";
            case "Смута" -> "недовольство городка, 0–100: растёт от обид, нужды, выселений и накала; выше 55 — восстание";
            case "Накал обществ" -> "напряжение между Традицией, Равенством и Рынком, 0–100; 45 — раскол, 72 — междоусобица";
            case "Сторонники Традиции" -> "взрослые, чьи убеждения ближе всего к Традиции, чел.";
            case "Сторонники Равенства" -> "взрослые, чьи убеждения ближе всего к Равенству, чел.";
            case "Сторонники Рынка" -> "взрослые, чьи убеждения ближе всего к Рынку, чел.";
            case "Без стороны" -> "взрослые без выраженных убеждений, чел.";
            case "Драк (всего)" -> "уличные драки за всё время: обиженные, чужаки из обществ и бунтари";
            case "Бунтов" -> "восстания за всё время: при смуте 55 и выше жители идут на площадь";
            case "Уступок" -> "бунты, которые управа погасила хлебными выдачами";
            case "Разгонов" -> "бунты, которые управа разогнала силой";
            case "Частных фирм" -> "хутора и лавки, основанные семьями (дают владельцам прибыль, а казне — пошлину)";
            case "Мощёных клеток" -> "клетки улиц, замощённые за счёт казны (быстрее ходьба)";
            case "Новых посадов" -> "новые улицы с участками, проложенные, когда кончились старые";
            case "Дружба обществ" -> "доля дружеских связей между людьми из разных обществ, % — она гасит накал";
            case "Лекарей" -> "занятые места лекарей";
            case "Вылечено" -> "пациенты, вылеченные в больнице, чел.";
            case "Сборы за лечение" -> "пошлины, уплаченные пациентами, М (монеты)";
            case "Часы приёма" -> "когда работает больница";
            case "Приём" -> "плата за лечение, М (монеты)";
            case "Ставка лекаря" -> "зарплата лекаря, М/ч (монет в час)";
            case "Готовность" -> "насколько готов дом, %";
            case "Сделано" -> "отработано часов из нужных";
            case "Бригада" -> "строители на объекте";
            case "Заказчик" -> "для кого строится дом";
            case "Ставка бригады" -> "зарплата строителя, М/ч (монет в час)";
            case "Дом стоит" -> "цена дома для заказчика, М (монеты)";
            case "Смета" -> "цена общественных работ для казны, М (монеты)";
            case "Депозит для вселения" -> "сколько М (монет) нужно для въезда";
            case "Фонарей" -> "уличные фонари, поставленные городом, шт.";
            case "Деревьев" -> "деревья, посаженные городом, шт.";
            case "Освещено" -> "доля домов в радиусе света фонарей, %";
            case "Озеленено" -> "доля домов рядом со взрослыми деревьями, %";
            case "Домов под светом" -> "сколько домов стоит в радиусе света этого фонаря (" + f1(params.town.lampRadius) + " кл.)";
            case "Радиус света" -> "на каком расстоянии фонарь освещает дома, клетки";
            case "Меньше обиды" -> "на сколько в день тает обида жителей ближайших домов";
            case "Прибавка доверия" -> "на сколько в день растёт доверие жителей ближайших домов";
            case "Установлен" -> "день, когда фонарь поставили";
            case "Состояние" -> "горит ли фонарь прямо сейчас";
            case "Рост" -> "насколько выросло дерево, %";
            case "Домов рядом" -> "сколько домов стоит в радиусе действия дерева (" + f1(params.town.treeRadius) + " кл.)";
            case "Посажено" -> "день, когда дерево посадили";
            case "Станет взрослым" -> "когда дерево дорастёт до взрослого (рост 95%)";
            case "Что строят" -> "какое здание появится, когда бригада закончит";
            case "Заказ" -> "для кого или чего строится объект";
            default -> "";
        };
    }

    private void layoutMetrics() {
        summaryMetrics.clear();
        summaryHits.clear();
        railItems.clear();
        infoMetrics.clear();
        infoHits.clear();
        infoPeopleHits.clear();
        compactMetrics.clear();
        compactHits.clear();
        infoResident = false;
        infoHasCaption = false;
        infoListNote = null; infoListFoot = null; infoListEmpty = null; infoFocusInList = false;
        compactContext = "";
        // the collapsed rail is laid out every frame: it also slides out while the sheet is opening
        buildRail();
        if (summarySheetVisible()) {
            addSummaryMetrics();
            if (!detailMode) layoutSummaryTiles();
            else buildRowHits(summaryMetrics, summaryHits, sumX() + SUM_PAD - 10f, PANEL_W - SUM_PAD - 16f, 28f);
            if (pendingPinSummary >= 0) {
                if (pendingPinSummary < summaryMetrics.size()) pinnedSummaryLabel = summaryMetrics.get(pendingPinSummary).labelText;
                pendingPinSummary = -1;
            }
        }
        // demo helper: open the chart of the K-th metric of the current summary form or of the selected card
        if (demoFlyIndex >= 0) {
            if (summarySheetVisible()) {
                if (demoFlyIndex < summaryMetrics.size()) openChartFromSummary(summaryMetrics.get(demoFlyIndex).labelText);
            } else if (demoFlyIndex < railItems.size()) {
                openChartFromSummary(railSeriesLabel(railItems.get(demoFlyIndex).label));
            }
            demoFlyIndex = -1;
        }
        if (chartOrigin == 1 && (chartFlyLabel == null || !seriesDefs.containsKey(chartFlyLabel))) closeChart();
        prepareFlyChart();
        // the card stays on screen under its own chart (origin 2, unfolding below it); only the summary's chart
        // (origin 1, beside the summary) covers the card's column and makes it step aside
        if (infoCardVisible() && !(chartFlyVisible() && chartOrigin == 1)) {
            infoHasCaption = true;
            // compact card is laid out for as long as it is visible (it stays underneath while the full sheet slides)
            if (cardAnim < 0.999f) {
                buildCompactInfo();
                layoutCompactCard();
            }
            if (cardSheetVisible()) {
                float cx0 = cardXNow();
                float iconX = cx0 + 28f, labelX = cx0 + 44f, rightX = cx0 + CARD_W - 20f;
                float maxW = rightX - labelX;
                if (residentSelected()) {
                    infoResident = true;
                    Agent a = sim.agents.get(selectedAgent);
                    addResidentMetrics(a, sim.households.get(a.householdId), iconX, labelX, rightX, maxW);
                } else {
                    Building b = sim.buildings.get(selectedBuilding);
                    if (b.type == Building.Type.LAMP || b.type == Building.Type.TREE) {
                        if (infoTab == 0) addAmenityMetrics(b, iconX, labelX, rightX, maxW);
                    } else if (infoTab == 1) {
                        Org org = b.orgId >= 0 && b.orgId < sim.orgs.size() ? sim.orgs.get(b.orgId) : null;
                        switch (b.type) {
                            case HOUSE -> addHouseMetrics(b, iconX, labelX, rightX, maxW);
                            case SHOP, FARM, SCHOOL, TOWN_HALL, HOSPITAL -> addWorkplaceMetrics(b, org, iconX, labelX, rightX, maxW);
                            case CONSTRUCTION -> addSiteMetrics(b, org, iconX, labelX, rightX, maxW);
                            default -> { }
                        }
                    }
                }
                boolean peopleList = infoTab == 0 && !residentSelected() && !amenitySelected();
                infoHasCaption = !infoMetrics.isEmpty() || peopleList;
                if (!infoMetrics.isEmpty()) {
                    if (!detailMode) layoutInfoCompact();
                    else buildRowHits(infoMetrics, infoHits, cx0, CARD_W, 24f);
                }
                if (peopleList) {
                    Building b = sim.buildings.get(selectedBuilding);
                    Org org = b.orgId >= 0 && b.orgId < sim.orgs.size() ? sim.orgs.get(b.orgId) : null;
                    buildPeopleRows(b, org);
                }
                // dynamic height: the sheet hugs the content of the open tab (never a fixed tall empty box)
                float need;
                if (peopleList) {
                    boolean empty = infoPeopleHits.isEmpty() && infoListEmpty != null;
                    int lines = empty ? 1 : infoPeopleHits.size() + (infoListNote != null ? 1 : 0) + (infoListFoot != null ? 1 : 0);
                    need = 96f + (lines - 1) * 24f + 62f;
                } else if (!infoMetrics.isEmpty()) {
                    if (!detailMode) need = (cardRestTop() - infoContentBottom) + 62f;
                    else need = 96f + (infoMetrics.size() - 1) * 24f + 62f;
                } else {
                    need = 260f;
                }
                cardHTarget = Math.max(CARD_MIN_H, Math.min(CARD_H, need));
                if (cardAnim < 0.02f) cardHNow = cardHTarget;   // opening from rest: start already at the right height
            }
        }
        // demo helper: open the chart of the K-th metric of the selected card (after the card layout is built)
        if (demoCardFly >= 0 && infoCardVisible() && !chartFlyVisible()) {
            java.util.List<Hit> hits = cardSheetVisible() ? infoHits : compactHits;
            if (demoCardFly < hits.size()) {
                String lbl = hits.get(demoCardFly).metric.labelText;
                if (!openChartFromCard(lbl)) pinnedInfoLabel = lbl;
            }
            demoCardFly = -1;
            prepareFlyChart();
        }
        resolveHover();
    }

    private void buildPeopleRows(Building b, Org org) {
        infoPeopleHits.clear();
        infoListNote = null;
        infoListFoot = null;
        infoListEmpty = null;
        infoFocusInList = false;
        float y0 = sheetTop() - 96f;
        final int maxRows = 13;
        java.util.ArrayList<Integer> ids = new java.util.ArrayList<>();
        java.util.ArrayList<String> lefts = new java.util.ArrayList<>(), details = new java.util.ArrayList<>();
        String emptyText;
        if (b.type == Building.Type.HOUSE) {
            emptyText = "Дом пустует — жильцов нет";
            if (b.householdId >= 0 && b.householdId < sim.households.size()) {
                for (int id : sim.households.get(b.householdId).members) {
                    Agent a = sim.agents.get(id);
                    if (!a.alive) continue;
                    ids.add(id);
                    lefts.add("• " + a.name + ", " + (int) a.age);
                    details.add(shortRole(a));
                }
            }
        } else {
            emptyText = b.type == Building.Type.CONSTRUCTION ? "Бригада ещё не нанята"
                    : (org != null && org.type == Org.Type.FARM ? "Работников пока нет" : "Сотрудников пока нет");
            if (org != null) {
                boolean farm = org.type == Org.Type.FARM;
                for (Org.Slot sl : org.slots) {
                    Agent w = sl.workerId >= 0 && sl.workerId < sim.agents.size() ? sim.agents.get(sl.workerId) : null;
                    boolean has = w != null && w.alive;
                    if (farm && !has) continue;
                    ids.add(has ? w.id : -1);
                    lefts.add(has ? "• " + w.name + ", " + (int) w.age : "• место свободно");
                    details.add(hhmm(sl.shiftStartTick) + "–" + hhmm(sl.shiftEndTick) + " · " + f2(sl.wagePerHour) + "/ч");
                }
            }
        }
        if (ids.isEmpty()) {
            infoListEmpty = emptyText;
            return;
        }
        int total = ids.size();
        boolean overflow = total > maxRows;
        int shown = overflow ? maxRows - 1 : total;
        int focusIdx = infoFocusAgent >= 0 ? ids.indexOf(infoFocusAgent) : -1;
        int start = 0;
        if (overflow && focusIdx >= 0) {
            start = Math.max(0, Math.min(focusIdx - 2, total - shown));
        }
        for (int k = 0; k < shown; k++) {
            int idx = start + k;
            PersonHit row = new PersonHit(ids.get(idx), lefts.get(idx), details.get(idx));
            row.x = cardXNow() + 10f;
            row.w = CARD_W - 20f;
            row.y = y0 - k * 24f - 19f;
            row.h = 24f;
            infoPeopleHits.add(row);
        }
        infoFocusInList = focusIdx >= start && focusIdx < start + shown;
        if (overflow) {
            int hidden = total - shown;
            infoListNote = b.type == Building.Type.HOUSE ? "…и ещё " + hidden + " жильцов" : "…и ещё " + hidden + " работников";
        }
        if (b.type == Building.Type.CONSTRUCTION) {
            infoListFoot = b.plannedAgent >= 0 && b.plannedAgent < sim.agents.size() && sim.agents.get(b.plannedAgent).alive
                    ? "Дом для: " + sim.agents.get(b.plannedAgent).name
                    : "Общественный дом (городской запас)";
        }
    }

    private void buildRowHits(java.util.List<Metric> list, java.util.List<Hit> hits, float cardX, float cardW, float step) {
        for (int i = 0; i < list.size(); i++) {
            Metric m = list.get(i);
            if (step >= 28f) hits.add(new Hit(m, cardX + 10f, m.y - 21f, cardW - 20f, 27f));
            else hits.add(new Hit(m, cardX + 10f, m.y - 19f, cardW - 20f, 24f));
        }
    }

    // ---- value formatting with units (%, M for coins, food units, years, people)

    private static String pct(double v) { return Math.round(v) + "%"; }
    private static String pct1(double v) { return String.format(Locale.ROOT, "%.1f%%", v); }
    /** Money with the compact "к"/"млн" scale and the currency letter: "17 М", "10к М", "1.5 млн М". */
    private static String coins(double v) { return minusSign(compactMoney(v)) + " М"; }
    private static String coins0(double v) { return Math.round(v) + " М"; }
    private static String food(double v) { return String.format(Locale.ROOT, "%.1f ед.", v); }
    private static String food0(double v) { return Math.round(v) + " ед."; }
    private static String foodBig(double v) { return money(v) + " ед."; }

    private void pickTileFont(Metric m, String rv, float valueMax) {
        glyphs.setText(fontValue, rv);
        if (glyphs.width <= valueMax) { m.tileFontKind = 0; m.tileValue = rv; return; }
        glyphs.setText(fontBold, rv);
        if (glyphs.width <= valueMax) { m.tileFontKind = 1; m.tileValue = rv; return; }
        m.tileFontKind = 2;
        m.tileValue = fit(fontSmall, rv, valueMax);
    }

    /**
     * Expanded summary tiles: two columns of wide tiles. Besides the big icon and value, every tile carries its
     * soft label under the value, so the summary needs no hover to be understood.
     */
    private void layoutSummaryTiles() {
        float left = sumX() + SUM_PAD, top = sumContentTop(), innerW = PANEL_W - SUM_PAD - 26f;
        float gapX = 10f, tileH = 52f, gapY = 8f;
        float tileW = (innerW - gapX) / 2f;
        for (int i = 0; i < summaryMetrics.size(); i++) {
            Metric m = summaryMetrics.get(i);
            int col = i % 2, row = i / 2;
            m.compactTile = true;
            m.tileX = left + col * (tileW + gapX);
            m.tileY = top - row * (tileH + gapY) - tileH;
            m.tileW = tileW;
            m.tileH = tileH;
            m.tileIconX = m.tileX + 26f;
            m.tileIconY = m.tileY + tileH * 0.5f;
            m.tileTextX = m.tileX + 48f;
            m.tileShowLabel = true;
            m.tileLabelBelow = true;
            m.tileLabelX = m.tileTextX;
            m.tileLabelY = m.tileY + 17f;
            m.tileValueMax = tileW - 48f - 12f;
            pickTileFont(m, m.rawValue, m.tileValueMax);
            m.tileTextY = m.tileY + (m.tileFontKind == 0 ? 38f : (m.tileFontKind == 1 ? 37f : 36f));
            summaryHits.add(new Hit(m, m.tileX, m.tileY, m.tileW, m.tileH));
        }
    }

    /**
     * Compact info card: 2x2 labelled tiles (big icon, big value, soft label under it). Works for residents and
     * for buildings of every kind; the caption line below the tiles shows context or the hovered tile's hint.
     */
    private void layoutCompactCard() {
        // one row of four labelled tiles across the wide top card
        float cx0 = compactXNow(), top = compactCardTop() - 62f, left = cx0 + 14f, innerW = CARD_W - 28f;
        float gapX = 8f, tileH = 50f, tileW = (innerW - gapX * 3f) / 4f;
        for (int i = 0; i < compactMetrics.size() && i < 4; i++) {
            Metric m = compactMetrics.get(i);
            m.compactTile = true;
            m.tileX = left + i * (tileW + gapX);
            m.tileY = top - tileH;
            m.tileW = tileW;
            m.tileH = tileH;
            m.tileIconX = m.tileX + 18f;
            m.tileIconY = m.tileY + tileH * 0.5f + 4f;
            m.tileTextX = m.tileX + 33f;
            m.tileShowLabel = true;
            m.tileLabel = shortTileLabel(m.labelText);
            m.tileLabelBelow = true;
            m.tileLabelX = m.tileTextX;
            m.tileLabelY = m.tileY + 15f;
            m.tileValueMax = tileW - 33f - 4f;
            pickTileFont(m, m.rawValue, m.tileValueMax);
            m.tileTextY = m.tileY + (m.tileFontKind == 0 ? 37f : (m.tileFontKind == 1 ? 36f : 35f));
            compactHits.add(new Hit(m, m.tileX, m.tileY, m.tileW, m.tileH));
        }
    }

    /** Compact-card tiles are only ~110 px wide: give long metric names a short caption that fits under the value. */
    private static String shortTileLabel(String label) {
        return switch (label) {
            case "Денег у семьи" -> "Деньги";
            case "Еды у семьи" -> "Еда";
            case "Недоимка по налогу" -> "Недоимка";
            case "Налог на жильё" -> "Налог";
            case "Депозит для вселения" -> "Депозит";
            case "Еды на полках" -> "На полках";
            case "Очередь сейчас" -> "Очередь";
            case "Запас на складе" -> "Запас";
            case "Урожай года" -> "Урожай";
            case "Учитель на месте" -> "Учитель";
            case "Граждан в городе" -> "Граждан";
            case "Пошлина за регистрацию" -> "Пошлина";
            case "Болеют сейчас" -> "Болеют";
            case "Домов под светом" -> "Под светом";
            case "Меньше обиды" -> "Обида";
            case "Прибавка доверия" -> "Доверие";
            case "Что строят" -> "Строят";
            default -> label;
        };
    }

    /** Card tiles: same shape as the summary tiles — icon in a tonal disc, big value and a small caption under it. */
    private static final float CARD_TILE_H = 52f, CARD_TILE_GAP = 8f;

    /** Captions of narrow 3-column card tiles: a few long metric names get an unambiguous short caption. */
    private static String tileCaptionFor(String label) {
        return switch (label) {
            case "Денег у семьи" -> "Деньги";
            case "Еды у семьи" -> "Еда";
            case "Детей в семье" -> "Детей";
            case "Событий в памяти" -> "Событий";
            case "Ждёт цену хлеба" -> "Ждёт цену";
            case "Общительность" -> "Общение";
            default -> label;
        };
    }

    private void layoutInfoCompact() {
        float cx0 = cardXNow(), top = sheetTop() - 90f, left = cx0 + 16f, innerW = CARD_W - 32f;
        if (infoResident) {
            int tileCount = layoutTiles(infoMetrics, infoHits, left, top, innerW, 3, true);
            int rows = (tileCount + 2) / 3;
            float bottom = top - rows * (CARD_TILE_H + CARD_TILE_GAP) + CARD_TILE_GAP;
            float y = rows == 0 ? top - 8f : bottom - 18f;
            float iconX = cx0 + 26f, labelX = cx0 + 42f, rightX = cx0 + CARD_W - 24f, maxW = rightX - labelX;
            for (int i = 0; i < infoMetrics.size(); i++) {
                Metric m = infoMetrics.get(i);
                if (m.compactTile) continue;
                layoutRow(m, iconX, labelX, rightX, y, maxW);
                infoHits.add(new Hit(m, cx0 + 10f, y - 19f, CARD_W - 20f, 24f));
                bottom = y;
                y -= 24f;
            }
            infoContentBottom = bottom;
        } else {
            int tileCount = layoutTiles(infoMetrics, infoHits, left, top, innerW, 2, false);
            int rows = (tileCount + 1) / 2;
            infoContentBottom = top - rows * (CARD_TILE_H + CARD_TILE_GAP) + CARD_TILE_GAP;
        }
    }

    /**
     * Places metrics as labelled tiles (tonal icon disc + big value + caption under it). When {@code residentTiles}
     * is true only labels from {@link #isTileLabel} become tiles; otherwise every metric becomes a tile.
     * Returns the number of tiles placed.
     */
    private int layoutTiles(java.util.List<Metric> list, java.util.List<Hit> hits, float left, float top,
                            float innerW, int cols, boolean residentTiles) {
        float gapX = 8f, tileH = CARD_TILE_H, gapY = CARD_TILE_GAP;
        float tileW = (innerW - gapX * (cols - 1)) / cols;
        int idx = 0;
        for (int i = 0; i < list.size(); i++) {
            Metric m = list.get(i);
            if (residentTiles && !isTileLabel(m.labelText)) continue;
            int col = idx % cols, row = idx / cols;
            m.compactTile = true;
            m.tileX = left + col * (tileW + gapX);
            m.tileY = top - row * (tileH + gapY) - tileH;
            m.tileW = tileW;
            m.tileH = tileH;
            m.tileIconX = m.tileX + 26f;
            m.tileIconY = m.tileY + tileH * 0.5f;
            m.tileTextX = m.tileX + 48f;
            m.tileShowLabel = true;
            m.tileLabel = null;
            m.tileCaption = tileCaptionFor(m.labelText);
            m.tileLabelBelow = true;
            m.tileLabelX = m.tileTextX;
            m.tileLabelY = m.tileY + 17f;
            m.tileValueMax = tileW - 48f - 10f;
            pickTileFont(m, m.rawValue, m.tileValueMax);
            m.tileTextY = m.tileY + (m.tileFontKind == 0 ? 38f : (m.tileFontKind == 1 ? 37f : 36f));
            hits.add(new Hit(m, m.tileX, m.tileY, m.tileW, m.tileH));
            idx++;
        }
        return idx;
    }

    // ---- collapsed summary rail: eight principal figures in a column (icon + value + small label)

    private void buildRail() {
        int pop = 0, homeless = 0;
        double sat = 0, mood = 0, trust = 0, griev = 0;
        for (Agent a : sim.agents) {
            if (!a.alive) continue;
            pop++;
            if (sim.households.get(a.householdId).homeBuilding < 0) homeless++;
            sat += a.satiety; mood += a.mood(); trust += a.trust; griev += a.grievance;
        }
        double inv = pop > 0 ? 1.0 / pop : 0;
        double price = sim.shopIds.length > 0 ? sim.orgs.get(sim.shopIds[0]).price : 0;
        addRailItem(IC_PEOPLE, 0, "Люди", "" + pop);
        addRailItem(IC_BOWL, 0, "Сытость", pct(sat * inv));
        addRailItem(IC_SMILE, 0, "Настроение", pct(mood * inv));
        addRailItem(IC_SHIELD, 0, "Доверие", pct1(trust * inv));
        addRailItem(IC_FLAME, 0, "Обида", pct1(griev * inv));
        addRailItem(IC_COIN, 1, "Казна", coins(sim.treasury));
        addRailItem(IC_BREAD, 2, "Хлеб", f2(price) + " М");
        addRailItem(IC_HOMELESS, 1, "Бездомные", "" + homeless);
    }

    private void addRailItem(int icon, int tab, String label, String value) {
        RailItem it = new RailItem();
        it.icon = icon;
        it.tab = tab;
        it.label = label;
        it.value = value;
        it.hint = hintFor(label);
        int idx = railItems.size();
        float rx = railXNow();
        it.x = rx + 12f;
        it.w = RAIL_W - 24f;
        it.h = 56f;
        it.y = railY() + RAIL_H - 50f - (idx + 1) * it.h - idx * 5f;
        it.iconX = it.x + 16f;
        it.iconY = it.y + it.h * 0.5f;
        it.valueX = it.x + 34f;
        float valueMax = it.w - 34f - 8f;
        glyphs.setText(fontValue, value);
        if (glyphs.width <= valueMax) {
            it.fontKind = 0; it.valueY = it.y + 36f;
        } else {
            glyphs.setText(fontBold, value);
            if (glyphs.width <= valueMax) {
                it.fontKind = 1; it.valueY = it.y + 35f;
            } else {
                it.fontKind = 2; it.value = fit(fontSmall, value, valueMax); it.valueY = it.y + 34f;
            }
        }
        it.labelX = it.valueX;
        it.labelY = it.y + 16f;
        railItems.add(it);
    }

    // ---- compact card content: the four most useful CURRENT figures for a resident / building + one context line

    private void addCompactMetric(int icon, String label, String value) {
        Metric m = new Metric();
        m.icon = icon;
        m.labelText = label;
        m.rawValue = value;
        m.hint = hintFor(label);
        compactMetrics.add(m);
    }

    private int aliveIn(Household hh) {
        int n = 0;
        for (int id : hh.members) if (sim.agents.get(id).alive) n++;
        return n;
    }

    private void buildCompactInfo() {
        compactMetrics.clear();
        infoResident = residentSelected();
        if (infoResident) {
            Agent a = sim.agents.get(selectedAgent);
            Household hh = sim.households.get(a.householdId);
            addCompactMetric(IC_BOWL, "Сытость", pct(a.satiety));
            addCompactMetric(IC_HEART, "Здоровье", pct(a.health));
            addCompactMetric(IC_SMILE, "Настроение", pct(a.mood()));
            addCompactMetric(IC_SHIELD, "Доверие", pct(a.trust));
            int hb = hh.homeBuilding;
            String house = hb >= 0 && hb < sim.buildings.size() ? "дом №" + houseNumber(hb) : "без дома";
            compactContext = statusOf(a) + " · " + describeTask(a) + " · " + house;
            return;
        }
        Building b = sim.buildings.get(selectedBuilding);
        Org org = b.orgId >= 0 && b.orgId < sim.orgs.size() ? sim.orgs.get(b.orgId) : null;
        String ctx;
        switch (b.type) {
            case HOUSE -> {
                Household hh = b.householdId >= 0 && b.householdId < sim.households.size() ? sim.households.get(b.householdId) : null;
                if (hh == null) {
                    addCompactMetric(IC_PEOPLE, "Жильцов", "0 чел.");
                    addCompactMetric(IC_HOUSE_COIN, "Налог на жильё", f2(params.fiscal.housingTaxPerDay) + " М/день");
                    addCompactMetric(IC_COIN, "Депозит для вселения", coins0(params.fiscal.homelessDeposit));
                    addCompactMetric(IC_INFO, "Статус", "пустует");
                    ctx = "Свободный муниципальный дом — заселится, когда семья внесёт депозит";
                } else {
                    addCompactMetric(IC_PEOPLE, "Жильцов", aliveIn(hh) + " чел.");
                    addCompactMetric(IC_PURSE, "Денег у семьи", coins(hh.money));
                    addCompactMetric(IC_CRATE, "Еды у семьи", food(hh.food));
                    addCompactMetric(IC_HOUSE_WARN, "Недоимка по налогу", f2(hh.taxArrears) + " М");
                    ctx = "Налог " + f2(params.fiscal.housingTaxPerDay) + " М/день · выселение при долге "
                            + f1(params.fiscal.evictionArrears) + " М";
                }
            }
            case SHOP -> {
                int filled = org != null ? filledSlots(org) : 0;
                addCompactMetric(IC_BREAD, "Цена хлеба", org != null ? f2(org.price) + " М" : "—");
                addCompactMetric(IC_STORE, "Еды на полках", org != null ? food0(org.stock) : "—");
                addCompactMetric(IC_QUEUE, "Очередь сейчас", org != null ? "" + org.queue.size() : "0");
                addCompactMetric(IC_PEOPLE, "Кассиров", org != null ? filled + "/" + org.slots.size() : "—");
                ctx = org != null ? (org.isOpen(sim.tickOfDay()) ? "Открыто" : "Закрыто") + " · часы " + hhmm(org.openTick) + "–" + hhmm(org.closeTick) : "";
            }
            case FARM -> {
                int filled = org != null ? filledSlots(org) : 0;
                addCompactMetric(IC_CRATE, "Запас на складе", org != null ? food(org.stock) : "—");
                addCompactMetric(IC_PEOPLE, "Рабочих", org != null ? filled + "/" + org.slots.size() : "—");
                addCompactMetric(IC_LEAF, "Урожай года", String.format(Locale.ROOT, "×%.2f", sim.harvestShock));
                addCompactMetric(IC_SUN, "Погода", sim.weather.label);
                ctx = org != null ? (org.isOpen(sim.tickOfDay()) ? "Открыто" : "Закрыто") + " · часы " + hhmm(org.openTick) + "–" + hhmm(org.closeTick) : "";
            }
            case SCHOOL -> {
                int filled = org != null ? filledSlots(org) : 0;
                addCompactMetric(IC_CAP, "Учеников", "" + countSchoolAge());
                addCompactMetric(IC_PEOPLE, "Учителей", org != null ? filled + "/" + org.slots.size() : "—");
                addCompactMetric(IC_CHECK, "Учитель на месте", org != null && staffOnDutySim(org) ? "да" : "нет");
                addCompactMetric(IC_CLOCK, "Занятия", org != null ? shortHour(org.openTick) + "–" + shortHour(org.closeTick) + " ч" : "—");
                ctx = org != null ? (org.isOpen(sim.tickOfDay()) ? "Открыто" : "Закрыто") + " · обучение бесплатное" : "";
            }
            case TOWN_HALL -> {
                int filled = org != null ? filledSlots(org) : 0;
                addCompactMetric(IC_PEOPLE, "Писарей", org != null ? filled + "/" + org.slots.size() : "—");
                addCompactMetric(IC_CHECK, "На смене", org != null && staffOnDutySim(org) ? "да" : "нет");
                addCompactMetric(IC_ID, "Граждан в городе", "" + countCitizens());
                addCompactMetric(IC_TAG, "Пошлина за регистрацию", coins0(params.population.registrationFee));
                ctx = org != null ? (org.isOpen(sim.tickOfDay()) ? "Открыто" : "Закрыто") + " · часы " + hhmm(org.openTick) + "–" + hhmm(org.closeTick) : "";
            }
            case HOSPITAL -> {
                int filled = org != null ? filledSlots(org) : 0;
                addCompactMetric(IC_PEOPLE, "Лекарей", org != null ? filled + "/" + org.slots.size() : "—");
                addCompactMetric(IC_CHECK, "На смене", org != null && staffOnDutySim(org) ? "да" : "нет");
                addCompactMetric(IC_THERMO, "Болеют сейчас", "" + sim.sickCount());
                addCompactMetric(IC_TAG, "Приём", coins0(params.kinds.hospital.fee));
                ctx = org != null ? (org.isOpen(sim.tickOfDay()) ? "Открыто" : "Закрыто") + " · часы приёма " + hhmm(org.openTick) + "–" + hhmm(org.closeTick) : "";
            }
            case LAMP -> {
                int homes = sim.homesNear(b.centerX(), b.centerY(), params.town.lampRadius);
                addCompactMetric(IC_HOUSE, "Домов под светом", "" + homes);
                addCompactMetric(IC_FLAME, "Меньше обиды", "−" + f2(params.town.lampGrievanceReliefPerDay()) + "/д");
                addCompactMetric(IC_SHIELD, "Прибавка доверия", "+" + f2(params.town.lampTrustPerDay()) + "/д");
                addCompactMetric(IC_INFO, "Состояние", night > 0.3f ? "горит" : "выключен");
                int day = (int) (b.builtTick / Math.max(1, params.sim.ticksPerDay)) + 1;
                ctx = "Фонарь освещает дома в радиусе " + f1(params.town.lampRadius) + " кл. · поставлен в день " + day;
            }
            case TREE -> {
                boolean grown = b.growth >= params.town.treeMatureGrowth;
                String stage = treeStage(b);
                addCompactMetric(IC_INFO, "Статус", stage.equals("подрастает") ? "растёт" : stage);   // "подрастает" не влезает в плитку
                addCompactMetric(IC_LEAF, "Рост", pct(b.growth * 100));
                addCompactMetric(IC_FLAME, "Меньше обиды", grown ? "−" + f2(params.town.treeGrievanceReliefPerDay()) + "/д" : "—");
                addCompactMetric(IC_SHIELD, "Прибавка доверия", grown ? "+" + f2(params.town.treeTrustPerDay()) + "/д" : "—");
                int day = (int) (b.builtTick / Math.max(1, params.sim.ticksPerDay)) + 1;
                ctx = grown ? "Взрослое дерево · рядом " + sim.homesNear(b.centerX(), b.centerY(), params.town.treeRadius) + " домов · посажено в день " + day
                        : "Саженец · станет взрослым примерно через " + Math.max(1, (int) Math.ceil((params.town.treeMatureGrowth - b.growth) * params.town.treeMatureDays)) + " дн.";
            }
            default -> { // CONSTRUCTION
                double pr = Math.max(0.0, Math.min(1.0, b.progress));
                double need = Math.max(1.0, b.workHours(params));
                int filled = org != null ? filledSlots(org) : 0;
                addCompactMetric(IC_HAMMER, "Готовность", String.format(Locale.ROOT, "%.0f%%", pr * 100));
                addCompactMetric(IC_CLOCK, "Сделано", String.format(Locale.ROOT, "%.0f из %.0f ч", pr * need, need));
                addCompactMetric(IC_PEOPLE, "Бригада", filled + "/" + (org != null ? org.slots.size() : 0));
                String forWhom = b.plannedType == Building.Type.HOUSE
                        ? (b.plannedAgent >= 0 && b.plannedAgent < sim.agents.size() && sim.agents.get(b.plannedAgent).alive
                        ? sim.agents.get(b.plannedAgent).name : null) : null;
                String what = switch (b.plannedType) {
                    case SHOP -> "лавка";
                    case SCHOOL -> "школа";
                    case HOSPITAL -> "больница";
                    case LAMP -> "фонарь";
                    case TREE -> "дерево";
                    default -> forWhom != null ? forWhom : "город";
                };
                addCompactMetric(IC_PERSON, b.plannedType == Building.Type.HOUSE ? "Заказчик" : "Что строят", what);
                ctx = b.plannedType != Building.Type.HOUSE ? "Городская стройка: " + what + " — платит казна"
                        : (forWhom != null ? "Дом для: " + forWhom : "Общественный дом (городской запас)");
            }
        }
        if (belongsToBuilding(b, infoFocusAgent)) {
            ctx = "Из карточки: " + personShort(sim.agents.get(infoFocusAgent)) + " · «←» — назад";
        }
        compactContext = ctx;
    }

    private int filledSlots(Org org) {
        int n = 0;
        for (Org.Slot sl : org.slots) {
            if (sl.workerId >= 0 && sl.workerId < sim.agents.size() && sim.agents.get(sl.workerId).alive) n++;
        }
        return n;
    }

    // =====================================================================
    // Chart wing beside the summary: the daily history of one figure, attached to the right of the summary
    // =====================================================================

    // value styles of a chart series
    private static final int SF_INT = 0, SF_PCT = 1, SF_MONEY = 2, SF_MONEY2 = 3, SF_FOOD = 4, SF_AGE = 5, SF_X = 6;

    /** One figure that has a daily history: what it is called, how it is read and whether growth is good. */
    private static final class SeriesDef {
        final String title, unit;
        final int style, good; // good: +1 growth is good, -1 growth is bad, 0 neutral
        final java.util.function.ToDoubleFunction<DailySnapshot> get;

        SeriesDef(String title, int style, String unit, int good, java.util.function.ToDoubleFunction<DailySnapshot> get) {
            this.title = title; this.style = style; this.unit = unit; this.good = good; this.get = get;
        }
    }

    private final java.util.Map<String, SeriesDef> seriesDefs = new java.util.LinkedHashMap<>();

    private void putSeries(String label, String title, int style, String unit, int good,
                           java.util.function.ToDoubleFunction<DailySnapshot> get) {
        seriesDefs.put(label, new SeriesDef(title, style, unit, good, get));
    }

    /** Every figure of the summary tabs ("Люди", "Город", "Рынок", "Всего") gets its daily series. */
    private void registerSeries() {
        // --- Люди
        putSeries("Жителей", "Жителей", SF_INT, "чел.", 1, s -> s.population);
        putSeries("Детей", "Детей", SF_INT, "чел.", 0, s -> s.children);
        putSeries("Работают", "Работают", SF_INT, "чел.", 1, s -> s.employed);
        putSeries("Граждан", "Граждан", SF_INT, "чел.", 1, s -> s.citizens);
        putSeries("Школьников", "Школьников", SF_INT, "чел.", 0, s -> s.schoolKids);
        putSeries("Средний возраст", "Средний возраст", SF_AGE, "", 0, s -> s.meanAge);
        putSeries("Сытость", "Сытость", SF_PCT, "", 1, s -> s.meanSatiety);
        putSeries("Настроение", "Настроение", SF_PCT, "", 1, s -> s.meanMood);
        putSeries("Здоровье", "Здоровье", SF_PCT, "", 1, s -> s.meanHealth);
        putSeries("Доверие", "Доверие", SF_PCT, "", 1, s -> s.meanTrust);
        putSeries("Обида", "Обида", SF_PCT, "", -1, s -> s.meanGrievance);
        putSeries("Обиженных (≥ 50)", "Обиженных (≥ 50)", SF_PCT, "", -1, s -> s.aggrievedShare * 100.0);
        putSeries("Болеют сейчас", "Болеют сейчас", SF_INT, "чел.", -1, s -> s.sick);
        // --- Город
        putSeries("Домов", "Домов", SF_INT, "", 1, s -> s.houses);
        putSeries("Строек", "Строек", SF_INT, "", 0, s -> s.constructionSites);
        putSeries("Пустует домов", "Пустует домов", SF_INT, "", -1, s -> s.vacantHouses);
        putSeries("Бездомных", "Бездомных", SF_INT, "чел.", -1, s -> s.homeless);
        putSeries("Семей", "Семей", SF_INT, "", 0, s -> s.households);
        putSeries("Фонарей", "Фонарей", SF_INT, "", 1, s -> s.lamps);
        putSeries("Деревьев", "Деревьев", SF_INT, "", 1, s -> s.trees);
        putSeries("Освещено", "Освещено", SF_PCT, "", 1, s -> s.litShare * 100.0);
        putSeries("Озеленено", "Озеленено", SF_PCT, "", 1, s -> s.greenShare * 100.0);
        putSeries("Казна", "Казна", SF_MONEY, "", 1, s -> s.treasury);
        putSeries("Недоимка по жилью", "Недоимка по жилью", SF_MONEY, "", -1, s -> s.hhArrears);
        putSeries("Налог на жильё", "Налог на жильё", SF_MONEY2, "", 0, s -> params.fiscal.housingTaxPerDay);
        putSeries("Налог с зарплат", "Налог с зарплат", SF_PCT, "", 0, s -> s.taxRate * 100.0);
        putSeries("Прошений", "Прошений", SF_INT, "чел.", -1, s -> s.councilPetitions);
        // --- Нравы (жизнь городка)
        putSeries("Смута", "Смута", SF_INT, "", -1, s -> s.unrest);
        putSeries("Накал обществ", "Накал обществ", SF_INT, "", -1, s -> s.factionTension);
        putSeries("Сторонники Традиции", "Сторонники Традиции", SF_INT, "чел.", 0, s -> s.factionTrad);
        putSeries("Сторонники Равенства", "Сторонники Равенства", SF_INT, "чел.", 0, s -> s.factionEq);
        putSeries("Сторонники Рынка", "Сторонники Рынка", SF_INT, "чел.", 0, s -> s.factionMarket);
        putSeries("Без стороны", "Без стороны", SF_INT, "чел.", 0, s -> s.factionNone);
        putSeries("Драк (всего)", "Драк (всего)", SF_INT, "", -1, s -> s.fights);
        putSeries("Бунтов", "Бунтов", SF_INT, "", -1, s -> s.riots);
        putSeries("Уступок", "Уступок", SF_INT, "", 0, s -> s.concessions);
        putSeries("Разгонов", "Разгонов", SF_INT, "", -1, s -> s.suppressedRiots);
        putSeries("Частных фирм", "Частных фирм", SF_INT, "", 0, s -> s.privateFirms);
        putSeries("Мощёных клеток", "Мощёных клеток", SF_INT, "", 1, s -> s.pavedCells);
        putSeries("Новых посадов", "Новых посадов", SF_INT, "", 1, s -> s.districts);
        putSeries("Дружба обществ", "Дружба обществ", SF_PCT, "", 1, s -> s.crossTieShare * 100.0);
        // --- Рынок
        putSeries("Цена хлеба", "Цена хлеба", SF_MONEY2, "", -1, s -> s.priceAvg);
        putSeries("Еды в лавках", "Еды в лавках", SF_FOOD, "", 1, s -> s.shopStock);
        putSeries("Еды у семей", "Еды у семей", SF_FOOD, "", 1, s -> s.hhFood);
        putSeries("Денег у семей", "Денег у семей", SF_MONEY, "", 1, s -> s.hhMoney);
        putSeries("Очередь сейчас", "Очередь за день", SF_INT, "чел.", -1, s -> s.avgQueue);
        putSeries("Урожай года", "Урожай года", SF_X, "", 1, s -> s.harvestShock);
        // --- Всего
        putSeries("Рождений", "Рождений", SF_INT, "чел.", 1, s -> s.births);
        putSeries("Смертей (голод)", "Смертей", SF_INT, "чел.", -1, s -> s.deaths);
        putSeries("Построено", "Построено", SF_INT, "", 1, s -> s.housesBuilt);
        putSeries("Выселено", "Выселено", SF_INT, "", -1, s -> s.evictions);
        putSeries("Вылечено", "Вылечено", SF_INT, "чел.", 1, s -> s.healedCases);
        putSeries("Собрано налогов", "Собрано налогов", SF_MONEY, "", 1, s -> s.taxes);
        putSeries("Сборы за жильё", "Сборы за жильё", SF_MONEY, "", 1, s -> s.housingTax);
        putSeries("Куплено", "Куплено", SF_FOOD, "", 1, s -> s.purchases);
        putSeries("Съедено", "Съедено", SF_FOOD, "", 0, s -> s.meals);
        putSeries("Произведено", "Произведено", SF_FOOD, "", 1, s -> s.producedFood);
        putSeries("Испорчено", "Испорчено", SF_FOOD, "", -1, s -> s.spoiledFood);
        putSeries("Ушло без покупки", "Ушло без покупки", SF_INT, "", -1, s -> s.giveups);
        putSeries("Пустых полок (всего)", "Пустых полок (всего)", SF_INT, "", -1, s -> s.stockouts);
    }

    private static String minusSign(String s) {
        return s.replace('-', '−');
    }

    private static String pluralDays(int n) {
        int m100 = n % 100, m10 = n % 10;
        if (m100 >= 11 && m100 <= 14) return n + " дн.";
        if (m10 == 1) return n + " день";
        return n + " дн.";
    }

    /** Compact count for chart axes: 950 → "950", 12 345 → "12.3к", 1 250 000 → "1.25 млн". */
    private static String compactCount(double v) {
        double a = Math.abs(v);
        if (a < 1000.0) return minusSign(String.format(Locale.ROOT, "%.0f", v));
        return minusSign(a < 1_000_000.0
                ? trimZeros(String.format(Locale.ROOT, "%.1f", v / 1000.0)) + "к"
                : trimZeros(String.format(Locale.ROOT, "%.2f", v / 1_000_000.0)) + " млн");
    }

    private String seriesValue(SeriesDef d, double v) {
        return switch (d.style) {
            case SF_INT -> Math.round(v) + (d.unit.isEmpty() ? "" : " " + d.unit);
            case SF_PCT -> f1(v) + "%";
            case SF_MONEY -> minusSign(compactMoney(v)) + " М";
            case SF_MONEY2 -> minusSign(f2(v)) + " М";
            case SF_FOOD -> foodBig(v);
            case SF_AGE -> f1(v) + " лет";
            default -> "×" + f2(v);
        };
    }

    private String seriesAxis(SeriesDef d, double v) {
        return switch (d.style) {
            case SF_INT, SF_FOOD -> compactCount(v);
            case SF_PCT -> minusSign(String.format(Locale.ROOT, "%.0f", v));
            case SF_MONEY -> minusSign(compactMoney(v));
            case SF_MONEY2, SF_X -> minusSign(f2(v));
            default -> f1(v); // age
        };
    }

    /** Format of the change since the first day ("+4 чел.", "−0.35 М", "+1.2к ед."). */
    private String seriesDelta(SeriesDef d, double absDelta) {
        return switch (d.style) {
            case SF_INT -> Math.round(absDelta) + (d.unit.isEmpty() ? "" : " " + d.unit);
            case SF_PCT, SF_AGE -> f1(absDelta);
            case SF_MONEY -> minusSign(compactMoney(absDelta)) + " М";
            case SF_MONEY2 -> minusSign(f2(absDelta)) + " М";
            case SF_FOOD -> compactCount(absDelta) + " ед.";
            default -> f2(absDelta);
        };
    }

    /** The wing is on screen (sliding out, open, or retracting). While it is, the info card steps aside. */
    private boolean chartFlyVisible() { return chartFlyAnim > 0.0001f; }

    /**
     * The card stays on screen while its own chart unfolds below it; it only steps aside for the summary's chart,
     * which slides out beside the summary into the card's column.
     */
    private boolean cardShown() { return infoCardVisible() && !(chartFlyVisible() && chartOrigin == 1); }

    /** Opens (or switches) the wing to a figure of the summary: it slides out to the right of the summary. */
    private void openChartFromSummary(String label) {
        if (label == null || !seriesDefs.containsKey(label)) return;
        if (!chartFlyOpen || chartOrigin != 1) chartFlyAnim = 0f;
        if (chartRestoreCard) { cardExpanded = true; chartRestoreCard = false; }   // leaving the card chart behind
        chartOrigin = 1;
        chartFlyLabel = label;
        chartCardDef = null;
        chartHist = null;
        chartCardLabel = null;
        chartFlyOpen = true;
    }

    /**
     * Opens (or switches) the wing to a figure of the selected resident / building card. It hangs under the compact
     * card in the card's own column and unfolds downward from it; an expanded card first folds back to compact (and
     * is restored when the chart closes). The data comes from the per-object daily history. Returns false when
     * this figure has no history.
     */
    private boolean openChartFromCard(String label) {
        SeriesDef def = null;
        FloatSeries hist = null;
        if (residentSelected()) {
            Agent a = sim.agents.get(selectedAgent);
            Household hh = sim.households.get(a.householdId);
            switch (label) {
                case "Сытость" -> { def = new SeriesDef("Сытость", SF_PCT, "", 1, null); hist = a.histSatiety; }
                case "Здоровье" -> { def = new SeriesDef("Здоровье", SF_PCT, "", 1, null); hist = a.histHealth; }
                case "Настроение" -> { def = new SeriesDef("Настроение", SF_PCT, "", 1, null); hist = a.histMood; }
                case "Доверие" -> { def = new SeriesDef("Доверие", SF_PCT, "", 1, null); hist = a.histTrust; }
                case "Обида" -> { def = new SeriesDef("Обида", SF_PCT, "", -1, null); hist = a.histGrievance; }
                case "Денег у семьи", "Денег семьи" -> { def = new SeriesDef("Денег у семьи", SF_MONEY, "", 1, null); hist = hh.histMoney; }
                case "Еды у семьи", "Еды семьи" -> { def = new SeriesDef("Еды у семьи", SF_FOOD, "", 1, null); hist = hh.histFood; }
                default -> { }
            }
        } else if (selectedBuilding >= 0 && selectedBuilding < sim.buildings.size()) {
            Building b = sim.buildings.get(selectedBuilding);
            if (b.type == Building.Type.HOUSE) {
                if (b.householdId >= 0 && b.householdId < sim.households.size()) {
                    Household hh = sim.households.get(b.householdId);
                    switch (label) {
                        case "Жильцов" -> { def = new SeriesDef("Жильцов", SF_INT, "чел.", 0, null); hist = hh.histMembers; }
                        case "Денег у семьи", "Денег семьи" -> { def = new SeriesDef("Денег у семьи", SF_MONEY, "", 1, null); hist = hh.histMoney; }
                        case "Еды у семьи", "Еды семьи" -> { def = new SeriesDef("Еды у семьи", SF_FOOD, "", 1, null); hist = hh.histFood; }
                        case "Недоимка по налогу", "Недоимка по жилью", "Недоимка" -> { def = new SeriesDef("Недоимка по налогу", SF_MONEY, "", -1, null); hist = hh.histArrears; }
                        default -> { }
                    }
                }
            } else if (b.orgId >= 0 && b.orgId < sim.orgs.size()) {
                Org org = sim.orgs.get(b.orgId);
                switch (label) {
                    case "Еды на полках", "Запас на складе", "Запас" -> { def = new SeriesDef("Запас", SF_FOOD, "", 1, null); hist = org.histStock; }
                    case "Очередь сейчас", "Очередь" -> { def = new SeriesDef("Очередь за день", SF_INT, "чел.", -1, null); hist = org.histQueue; }
                    case "Кассиров", "Рабочих", "Учителей", "Учитель", "Писарей", "Лекарей", "Бригада" -> { def = new SeriesDef(label, SF_INT, "чел.", 0, null); hist = org.histFilled; }
                    default -> { }
                }
            }
        }
        if (def == null) {
            // a town-wide figure shown on a workplace card (bread price, harvest, illnesses) uses its summary series
            SeriesDef global = seriesDefs.get(label);
            if (global == null) return false;
            def = global;
            hist = null;
        }
        if (!chartFlyOpen || chartOrigin != 2) chartFlyAnim = 0f;
        chartOrigin = 2;
        chartCardDef = def;
        chartHist = hist;
        chartCardLabel = label;
        chartFlyLabel = null;
        chartFlyOpen = true;
        // the chart hangs under the COMPACT card: an expanded card folds back to compact while its chart is open
        if (cardExpanded) {
            chartRestoreCard = true;
            cardExpanded = false;
        }
        return true;
    }

    private void closeChart() {
        chartFlyOpen = false;
        // if the chart was opened from an expanded card, the card expands again once the chart has folded away
        // (see updateUiAnim); switching to a summary chart or selecting something else simply forgets that
        if (chartRestoreCard && chartOrigin != 2) chartRestoreCard = false;
    }

    /** Name of the object whose history is shown (for the wing title when opened from the info card). */
    private String chartCardObjectName() {
        if (residentSelected()) return sim.agents.get(selectedAgent).name;
        if (selectedBuilding >= 0 && selectedBuilding < sim.buildings.size()) return buildingTitle(sim.buildings.get(selectedBuilding));
        return "";
    }

    private void prepareFlyChart() {
        float x = chartXNow(), y = chartYNow(), hh = chartHNow(), top = y + hh;
        boolean cardSrc = chartOrigin == 2;
        // Grab handle on the moving edge of the wing: beside the summary it slides out to the right -> right edge;
        // below the card it unfolds downward -> the handle rides the moving bottom edge (the reveal line)
        if (cardSrc) {
            flyCollapseX = x + (CHART_W - HANDLE_LONG) * 0.5f;
            flyCollapseY = chartRevealY() - HANDLE_SHORT - 2f;
        } else {
            flyCollapseX = x + CHART_W - HANDLE_SHORT * 0.5f;
            flyCollapseY = y + hh * 0.5f - HANDLE_LONG * 0.5f;
        }
        flyHdr = 0f;
        float plotT = top - 112f - flyHdr, plotB = y + 78f;
        SeriesDef def = null;
        int n = 0;
        if (chartOrigin == 1 && chartFlyLabel != null) {
            def = seriesDefs.get(chartFlyLabel);
            n = def != null ? sim.daily.size() : 0;
        } else if (chartOrigin == 2 && chartCardDef != null) {
            def = chartCardDef;
            n = chartHist != null ? chartHist.size() : sim.daily.size();
        }
        flyDef = def;
        if (def == null || n == 0) {
            flyN = 0;
            flyPlotL = x + 66f; flyPlotR = x + CHART_W - 24f; flyPlotB = plotB; flyPlotT = plotT;
            flyTitle = ""; flyValue = "—"; flyStats = ""; flyDelta = ""; flyDeltaKind = 0;
            flyYLabels[0] = ""; flyYLabels[1] = ""; flyYLabels[2] = ""; flyXStart = ""; flyXEnd = "";
            flyMin = 0; flyMax = 1; flyTrueMin = 0; flyTrueMax = 0; flyMean = 0;
            return;
        }
        if (flyVals.length < n) flyVals = new double[n];
        double min = Double.MAX_VALUE, max = -Double.MAX_VALUE, first = 0, last = 0, sum = 0;
        for (int i = 0; i < n; i++) {
            double v = chartOrigin == 2 && chartHist != null ? chartHist.get(i) : def.get.applyAsDouble(sim.daily.get(i));
            flyVals[i] = v;
            if (v < min) min = v;
            if (v > max) max = v;
            if (i == 0) first = v;
            last = v;
            sum += v;
        }
        flyN = n;
        flyTrueMin = min; flyTrueMax = max; flyMean = sum / n;
        double lo = min, hi = max;
        if (hi - lo < 1e-9) {
            double pad = Math.max(1.0, Math.abs(hi) * 0.1);
            lo -= pad; hi += pad;
        } else {
            double pad = (hi - lo) * 0.12;
            lo -= pad; hi += pad;
        }
        if (def.style == SF_PCT) { lo = Math.max(0, lo); hi = Math.min(100, hi); }
        if ((def.style == SF_INT || def.style == SF_FOOD || def.style == SF_AGE) && lo < 0) lo = 0;
        flyMin = lo; flyMax = hi;
        flyTitle = cardSrc ? chartCardObjectName() + " · " + def.title : def.title;
        flyValue = seriesValue(def, last);
        flyYLabels[0] = seriesAxis(def, hi);
        flyYLabels[1] = seriesAxis(def, (lo + hi) * 0.5);
        flyYLabels[2] = seriesAxis(def, lo);
        flyStats = "мин " + seriesAxis(def, flyTrueMin) + " · среднее " + seriesAxis(def, flyMean)
                + " · макс " + seriesAxis(def, flyTrueMax);
        flyXStart = "день 1";
        flyXEnd = "день " + n;
        flyDelta = ""; flyDeltaKind = 0;
        if (n >= 2) {
            double d = last - first;
            if (Math.abs(d) > 1e-9) {
                flyDelta = (d > 0 ? "+" : "−") + seriesDelta(def, Math.abs(d)) + " за " + pluralDays(n);
                flyDeltaKind = def.good > 0 ? (d > 0 ? 1 : 2) : (def.good < 0 ? (d > 0 ? 2 : 1) : 0);
            } else {
                flyDelta = "без изменений";
            }
        }
        float maxLabel = 0f;
        for (int g = 0; g < 3; g++) {
            glyphs.setText(fontSmall, flyYLabels[g]);
            maxLabel = Math.max(maxLabel, glyphs.width);
        }
        flyPlotL = Math.max(x + 66f, x + 24f + maxLabel + 10f);
        if (flyPlotL > x + CHART_W * 0.40f) flyPlotL = x + CHART_W * 0.40f;
        flyPlotR = x + CHART_W - 24f;
        flyPlotB = plotB;
        flyPlotT = plotT;
    }

    private float flyPlotY(double v) {
        return flyPlotB + (float) ((v - flyMin) / (flyMax - flyMin)) * (flyPlotT - flyPlotB);
    }

    private float flyPlotX(int i, int n) {
        return n <= 1 ? (flyPlotL + flyPlotR) * 0.5f : flyPlotL + (flyPlotR - flyPlotL) * i / (float) (n - 1);
    }

    /** Background of the chart wing: card, header blocks, grid, area under the curve, origin tag and the grab handle. */
    private void drawChartFlyShapes() {
        if (!chartFlyVisible() || chartOrigin == 0) return;
        float x = chartXNow(), y = chartYNow(), hh = chartHNow(), top = y + hh;
        boolean cardSrc = chartOrigin == 2;
        float hdr = 0f;
        card(x, y, CHART_W, hh);
        // origin tag (bottom right, beside the hover caption): filled primary for "из сводки", soft teal for "из карточки"
        String tag = cardSrc ? "ИЗ КАРТОЧКИ" : "ИЗ СВОДКИ";
        glyphs.setText(fontMedium, tag);
        float tagW = glyphs.width + 22f, tagH = 24f;
        float tagX = x + CHART_W - 24f - tagW, tagY = y + 13f;
        if (cardSrc) shapes.setColor(SECONDARY_CONTAINER[0], SECONDARY_CONTAINER[1], SECONDARY_CONTAINER[2], 1f);
        else shapes.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
        roundRect(tagX, tagY, tagW, tagH, 12f);
        // a thin divider between the header block and the plot
        shapes.setColor(OUTLINE[0], OUTLINE[1], OUTLINE[2], 0.35f);
        shapes.rect(x + 24f, flyPlotT + 14f, CHART_W - 48f, 1.1f);
        if (flyDef != null && flyN >= 2) {
            for (int g = 0; g < 3; g++) {
                float gy = flyPlotT - g * (flyPlotT - flyPlotB) / 2f;
                shapes.setColor(OUTLINE[0], OUTLINE[1], OUTLINE[2], g == 2 ? 0.90f : 0.42f);
                shapes.rect(flyPlotL, gy - 0.6f, flyPlotR - flyPlotL, 1.2f);
            }
            for (int g = 1; g < 4; g++) {
                float gx = flyPlotL + g * (flyPlotR - flyPlotL) / 4f;
                shapes.setColor(OUTLINE[0], OUTLINE[1], OUTLINE[2], 0.18f);
                shapes.rect(gx - 0.5f, flyPlotB, 1.0f, flyPlotT - flyPlotB);
            }
            if (flyMin < 0 && flyMax > 0) {
                float zy = flyPlotY(0);
                shapes.setColor(OUTLINE[0], OUTLINE[1], OUTLINE[2], 0.95f);
                shapes.rect(flyPlotL, zy - 0.8f, flyPlotR - flyPlotL, 1.6f);
            }
            int n = flyN;
            // soft area under the curve with a second, dimmer layer near the bottom for depth
            shapes.setColor(0.12f, 0.36f, 0.47f, 0.13f);
            for (int i = 0; i + 1 < n; i++) {
                float x0 = flyPlotX(i, n), x1 = flyPlotX(i + 1, n);
                float y0 = flyPlotY(flyVals[i]), y1 = flyPlotY(flyVals[i + 1]);
                shapes.triangle(x0, flyPlotB, x1, flyPlotB, x1, y1);
                shapes.triangle(x0, flyPlotB, x1, y1, x0, y0);
            }
            shapes.setColor(0.12f, 0.36f, 0.47f, 0.09f);
            float base = flyPlotB + (flyPlotT - flyPlotB) * 0.28f;
            for (int i = 0; i + 1 < n; i++) {
                float x0 = flyPlotX(i, n), x1 = flyPlotX(i + 1, n);
                float y0 = flyPlotY(flyVals[i]), y1 = flyPlotY(flyVals[i + 1]);
                if (y0 <= base && y1 <= base) continue;
                float a0 = Math.max(y0, base), a1 = Math.max(y1, base);
                if (y0 < base) { float t = (base - y0) / (y1 - y0); x0 = x0 + (x1 - x0) * t; y0 = base; }
                if (y1 < base) { float t = (base - y1) / (y0 - y1); x1 = x1 + (x0 - x1) * t; y1 = base; }
                shapes.triangle(x0, base, x1, base, x1, a1);
                shapes.triangle(x0, base, x1, a1, x0, a0);
            }
        }
        if (cardSrc) drawHandle(flyCollapseX, flyCollapseY, HANDLE_LONG, HANDLE_SHORT, 0, chartFlyCollapseHover);
        else drawHandle(flyCollapseX, flyCollapseY, HANDLE_SHORT, HANDLE_LONG, 2, chartFlyCollapseHover);
    }

    /** The wing's curve, extremes, last point and hover crosshair (drawn in the line pass, above the wing card). */
    private void drawChartFlyLine() {
        if (!chartFlyVisible() || chartOrigin == 0 || flyDef == null || flyN <= 0) return;
        int n = flyN;
        if (n >= 4 && flyTrueMax - flyTrueMin > 1e-9) {
            int iMin = 0, iMax = 0;
            for (int i = 1; i < n; i++) {
                if (flyVals[i] < flyVals[iMin]) iMin = i;
                if (flyVals[i] > flyVals[iMax]) iMax = i;
            }
            shapes.setColor(0.80f, 0.60f, 0.24f, 0.95f);
            shapes.circle(flyPlotX(iMax, n), flyPlotY(flyVals[iMax]), 3.0f, 14);
            shapes.setColor(0.43f, 0.57f, 0.73f, 0.95f);
            shapes.circle(flyPlotX(iMin, n), flyPlotY(flyVals[iMin]), 3.0f, 14);
        }
        Gdx.gl.glLineWidth(2.4f);
        shapes.setColor(0.12f, 0.36f, 0.47f, 0.95f);
        if (n == 1) {
            shapes.circle(flyPlotX(0, 1), flyPlotY(flyVals[0]), 2.6f, 14);
        } else {
            for (int i = 0; i + 1 < n; i++) shapes.line(flyPlotX(i, n), flyPlotY(flyVals[i]), flyPlotX(i + 1, n), flyPlotY(flyVals[i + 1]));
        }
        float lx = flyPlotX(n - 1, n), ly = flyPlotY(flyVals[n - 1]);
        shapes.setColor(0.12f, 0.36f, 0.47f, 0.18f);
        shapes.circle(lx, ly, 7.5f, 18);
        shapes.setColor(0.12f, 0.36f, 0.47f, 1f);
        shapes.circle(lx, ly, 3.6f, 16);
        shapes.setColor(SURFACE[0], SURFACE[1], SURFACE[2], 1f);
        shapes.circle(lx, ly, 1.5f, 12);
        if (chartFlyHoverIdx >= 0 && chartFlyHoverIdx < n) {
            float hx = flyPlotX(chartFlyHoverIdx, n), hy = flyPlotY(flyVals[chartFlyHoverIdx]);
            shapes.setColor(0.12f, 0.36f, 0.47f, 0.38f);
            shapes.rect(hx - 0.7f, flyPlotB, 1.4f, flyPlotT - flyPlotB);
            shapes.setColor(0.12f, 0.36f, 0.47f, 1f);
            shapes.circle(hx, hy, 5.2f, 16);
            shapes.setColor(SURFACE[0], SURFACE[1], SURFACE[2], 1f);
            shapes.circle(hx, hy, 2.4f, 12);
        }
        Gdx.gl.glLineWidth(1f);
    }

    private void drawChartFlyText() {
        if (!chartFlyVisible() || chartOrigin == 0 || flyDef == null) return;
        float x = chartXNow(), y = chartYNow(), hh = chartHNow(), top = y + hh;
        boolean cardSrc = chartOrigin == 2;
        float hdr = 0f;
        float left = x + 24f, right = x + CHART_W - 24f;
        // line 1: title on the left, the latest value in primary colour on the right
        glyphs.setText(fontBold, flyValue);
        float valueW = glyphs.width;
        fontBold.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
        drawRight(fontBold, flyValue, right, top - 34f - hdr);
        fontBold.setColor(INK[0], INK[1], INK[2], 1f);
        fontBold.draw(batch, fit(fontBold, flyTitle, right - left - valueW - 16f), left, top - 34f - hdr);
        // line 2: min / average / max
        fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 1f);
        fontSmall.draw(batch, fit(fontSmall, flyStats, right - left), left, top - 52f - hdr);
        // origin tag at the bottom right, level with the hover caption
        String tag = cardSrc ? "ИЗ КАРТОЧКИ" : "ИЗ СВОДКИ";
        glyphs.setText(fontMedium, tag);
        float tagW = glyphs.width + 22f;
        float tagX = right - tagW, tagY = y + 13f;
        fontMedium.setColor(cardSrc ? ON_SECONDARY_CONTAINER[0] : ON_PRIMARY[0], cardSrc ? ON_SECONDARY_CONTAINER[1] : ON_PRIMARY[1],
                cardSrc ? ON_SECONDARY_CONTAINER[2] : ON_PRIMARY[2], 1f);
        fontMedium.draw(batch, tag, tagX + 11f, tagY + 17f);
        float captionMax = tagX - 12f - left;
        // line 3: change since the first day
        if (flyDelta != null && !flyDelta.isEmpty()) {
            if (flyDeltaKind == 1) fontSmall.setColor(0.26f, 0.50f, 0.32f, 1f);
            else if (flyDeltaKind == 2) fontSmall.setColor(0.68f, 0.30f, 0.25f, 1f);
            else fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 1f);
            fontSmall.draw(batch, fit(fontSmall, flyDelta, CHART_W - 48f), left, top - 72f - hdr);
        }
        if (flyN <= 0) return;
        // y-axis labels (right-aligned to the plot) and the two day labels under the plot
        fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 1f);
        for (int g = 0; g < 3; g++) {
            float gy = flyPlotT - g * (flyPlotT - flyPlotB) / 2f;
            drawRight(fontSmall, flyYLabels[g], flyPlotL - 10f, gy + 4.5f);
        }
        fontSmall.draw(batch, flyXStart, flyPlotL, flyPlotB - 15f);
        drawRight(fontSmall, flyXEnd, flyPlotR, flyPlotB - 15f);
        // bottom line: the hovered day's value, or a hint
        int n = flyN;
        if (chartFlyHoverIdx >= 0 && chartFlyHoverIdx < n) {
            fontSmall.setColor(INK[0], INK[1], INK[2], 1f);
            fontSmall.draw(batch, fit(fontSmall, "День " + (chartFlyHoverIdx + 1) + " · " + flyTitle + ": " + seriesValue(flyDef, flyVals[chartFlyHoverIdx]),
                    captionMax), left, y + 24f);
        } else {
            fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 0.88f);
            fontSmall.draw(batch, fit(fontSmall, "Наведите на график — значение за день", captionMax), left, y + 24f);
        }
    }

    // =====================================================================
    // Uprava: the council's panel for ordering public works (the player's lever on construction)
    // =====================================================================

    // the council's control deck: a wide one-row strip rising above its pill (header | mode | works | queue)
    // two rows: works and orders on top, policy controls (tax, bread dole, town mood) below; grab handle on the top edge
    private static final float UPRAVA_W = 1292f, UPRAVA_H = 124f, UPRAVA_ROW2 = 38f;
    private static final Building.Type[] UPRAVA_KINDS = {
            Building.Type.SHOP, Building.Type.SCHOOL, Building.Type.HOSPITAL, Building.Type.LAMP, Building.Type.TREE
    };
    private static final String[] UPRAVA_NAMES = {"Лавка", "Школа", "Больница", "Фонарь", "Дерево"};
    private static final float UPRAVA_OPT_W = 92f, UPRAVA_OPT_H = 46f, UPRAVA_OPT_GAP = 6f;
    private static final float UPRAVA_TOGGLE_W = 196f, UPRAVA_TOGGLE_H = 32f;
    private static final float UPRAVA_CHIP_W = 90f, UPRAVA_CHIP_H = 26f, UPRAVA_CHIP_GAP = 6f;

    private boolean upravaSheetVisible() { return upravaAnim > 0.0001f; }

    private int upravaQueueExtra = 0;   // queued kinds beyond the two chips that fit on the deck

    private void layoutUprava() {
        float x = upravaXNow(), y = upravaY();
        // the deck rises from the bottom edge, so its grab handle sits in the middle of the top edge
        upravaCollapseX = x + (UPRAVA_W - HANDLE_LONG) * 0.5f;
        upravaCollapseY = y + UPRAVA_H - 20f;
        upravaToggleX = x + 360f;
        upravaToggleY = y + 16f + UPRAVA_ROW2;
        for (int i = 0; i < UPRAVA_KINDS.length; i++) {
            upravaOptX[i] = x + 570f + i * (UPRAVA_OPT_W + UPRAVA_OPT_GAP);
            upravaOptY[i] = y + 9f + UPRAVA_ROW2;
        }
        // policy row: [Налог:] (−) 27% (+)  [Хлебная выдача]  mood / austerity status
        upravaTaxMinusX = x + 74f;
        upravaTaxMinusY = y + 8f;
        upravaTaxPlusX = x + 146f;
        upravaTaxPlusY = y + 8f;
        upravaDoleX = x + 200f;
        upravaDoleY = y + 7f;
        upravaFestX = x + UPRAVA_W - 18f - UPRAVA_FEST_W;
        upravaFestY = y + 7f;
        for (int i = 0; i < 5; i++) upravaQueueCounts[i] = 0;
        upravaQueueKindsCount = 0;
        upravaQueueExtra = 0;
        for (Building.Type kind : sim.orders) {
            int idx = -1;
            for (int i = 0; i < upravaQueueKindsCount; i++) if (upravaQueueKinds[i] == kind) { idx = i; break; }
            if (idx < 0) { idx = upravaQueueKindsCount++; upravaQueueKinds[idx] = kind; }
            upravaQueueCounts[idx]++;
        }
        if (upravaQueueKindsCount > 2) {
            for (int i = 2; i < upravaQueueKindsCount; i++) upravaQueueExtra += upravaQueueCounts[i];
            upravaQueueKindsCount = 2;
        }
        for (int i = 0; i < upravaQueueKindsCount; i++) {
            upravaQueueX[i] = x + 1068f + i * (UPRAVA_CHIP_W + UPRAVA_CHIP_GAP);
            upravaQueueY[i] = y + 19f + UPRAVA_ROW2;
            upravaQueueW[i] = UPRAVA_CHIP_W;
            upravaQueueH[i] = UPRAVA_CHIP_H;
        }
    }

    /** A small round policy button of the Uprava deck (tax −/+): hover ring, surface fill; the sign is drawn as text. */
    private void drawUpravaRoundBtn(float bx, float by, boolean hover) {
        if (hover) {
            shapes.setColor(HOVER_RING[0], HOVER_RING[1], HOVER_RING[2], 1f);
            shapes.circle(bx + UPRAVA_BTN_S * 0.5f, by + UPRAVA_BTN_S * 0.5f, UPRAVA_BTN_S * 0.5f + 1.8f, 20);
        }
        shapes.setColor(SURFACE_HIGH[0], SURFACE_HIGH[1], SURFACE_HIGH[2], 1f);
        shapes.circle(bx + UPRAVA_BTN_S * 0.5f, by + UPRAVA_BTN_S * 0.5f, UPRAVA_BTN_S * 0.5f, 20);
    }

    private String upravaName(Building.Type kind) {
        for (int i = 0; i < UPRAVA_KINDS.length; i++) if (UPRAVA_KINDS[i] == kind) return UPRAVA_NAMES[i];
        return "";
    }

    private void drawUpravaShapes() {
        // ---- the wide control deck rises first, and the pill (the collapsed form) is drawn last so the deck
        //      slides out from behind it while opening and hides behind it while closing
        if (upravaSheetVisible()) {
            float x = upravaXNow(), y = upravaY();
            card(x, y, UPRAVA_W, UPRAVA_H);
            // hairline separators between the four blocks of the deck
            shapes.setColor(OUTLINE[0], OUTLINE[1], OUTLINE[2], 0.26f);
            shapes.rect(x + 348f, y + 9f + UPRAVA_ROW2, 1.2f, 48f);
            shapes.rect(x + 560f, y + 9f + UPRAVA_ROW2, 1.2f, 48f);
            shapes.rect(x + 1076f, y + 9f + UPRAVA_ROW2, 1.2f, 48f);
            // hairline between the works row and the policy row
            shapes.rect(x + 18f, y + 44f, UPRAVA_W - 36f, 1.0f);
            // tax − / + round buttons
            drawUpravaRoundBtn(upravaTaxMinusX, upravaTaxMinusY, upravaTaxMinusHover);
            drawUpravaRoundBtn(upravaTaxPlusX, upravaTaxPlusY, upravaTaxPlusHover);
            // bread dole button (dimmed while its monthly cooldown runs)
            boolean doleReady = sim.canDistributeBreadDole();
            if (upravaDoleHover && doleReady) {
                shapes.setColor(HOVER_RING[0], HOVER_RING[1], HOVER_RING[2], 1f);
                roundRect(upravaDoleX - 1.6f, upravaDoleY - 1.6f, UPRAVA_DOLE_W + 3.2f, UPRAVA_DOLE_H + 3.2f, 16.0f);
            }
            shapes.setColor(doleReady ? SURFACE_HIGH[0] : SURFACE[0], doleReady ? SURFACE_HIGH[1] : SURFACE[1],
                    doleReady ? SURFACE_HIGH[2] : SURFACE[2], 1f);
            roundRect(upravaDoleX, upravaDoleY, UPRAVA_DOLE_W, UPRAVA_DOLE_H, 14f);
            // festival button (dimmed while it is on cooldown or the treasury cannot pay for it)
            boolean festReady = sim.canHoldFestival();
            if (upravaFestHover && festReady) {
                shapes.setColor(HOVER_RING[0], HOVER_RING[1], HOVER_RING[2], 1f);
                roundRect(upravaFestX - 1.6f, upravaFestY - 1.6f, UPRAVA_FEST_W + 3.2f, UPRAVA_FEST_H + 3.2f, 16.0f);
            }
            shapes.setColor(festReady ? SECONDARY_CONTAINER[0] : SURFACE[0], festReady ? SECONDARY_CONTAINER[1] : SURFACE[1],
                    festReady ? SECONDARY_CONTAINER[2] : SURFACE[2], 1f);
            roundRect(upravaFestX, upravaFestY, UPRAVA_FEST_W, UPRAVA_FEST_H, 14f);
            drawHandle(upravaCollapseX, upravaCollapseY, HANDLE_LONG, HANDLE_SHORT, 1, upravaCollapseHover);
            boolean on = sim.autoBuild;
            if (upravaToggleHover) {
                shapes.setColor(HOVER_RING[0], HOVER_RING[1], HOVER_RING[2], 1f);
                roundRect(upravaToggleX - 1.6f, upravaToggleY - 1.6f, UPRAVA_TOGGLE_W + 3.2f, UPRAVA_TOGGLE_H + 3.2f, 17.6f);
            }
            float[] tb = on ? SURFACE_HIGH : SURFACE;
            shapes.setColor(tb[0], tb[1], tb[2], 1f);
            roundRect(upravaToggleX, upravaToggleY, UPRAVA_TOGGLE_W, UPRAVA_TOGGLE_H, 16f);
            float tx = upravaToggleX + UPRAVA_TOGGLE_W - 40f, ty = upravaToggleY + 7f;
            shapes.setColor(on ? PRIMARY[0] : OUTLINE[0], on ? PRIMARY[1] : OUTLINE[1], on ? PRIMARY[2] : OUTLINE[2], on ? 0.55f : 0.9f);
            roundRect(tx, ty, 34f, 18f, 9f);
            shapes.setColor(on ? PRIMARY[0] : SURFACE[0], on ? PRIMARY[1] : SURFACE[1], on ? PRIMARY[2] : SURFACE[2], 1f);
            shapes.circle(on ? tx + 25f : tx + 9f, ty + 9f, 7f, 18);
            for (int i = 0; i < UPRAVA_KINDS.length; i++) {
                float bx = upravaOptX[i], by = upravaOptY[i];
                if (upravaOptHover == i) {
                    shapes.setColor(HOVER_RING[0], HOVER_RING[1], HOVER_RING[2], 1f);
                    roundRect(bx - 1.6f, by - 1.6f, UPRAVA_OPT_W + 3.2f, UPRAVA_OPT_H + 3.2f, 15.6f);
                }
                float[] bg = upravaOptHover == i ? SURFACE : SURFACE_HIGH;
                shapes.setColor(bg[0], bg[1], bg[2], 1f);
                roundRect(bx, by, UPRAVA_OPT_W, UPRAVA_OPT_H, 14f);
            }
            for (int i = 0; i < upravaQueueKindsCount; i++) {
                boolean hov = upravaQueueHover == i;
                if (hov) {
                    shapes.setColor(HOVER_RING[0], HOVER_RING[1], HOVER_RING[2], 1f);
                    roundRect(upravaQueueX[i] - 1.4f, upravaQueueY[i] - 1.4f, upravaQueueW[i] + 2.8f, upravaQueueH[i] + 2.8f, 13.4f);
                }
                shapes.setColor(SECONDARY_CONTAINER[0], SECONDARY_CONTAINER[1], SECONDARY_CONTAINER[2], 1f);
                roundRect(upravaQueueX[i], upravaQueueY[i], upravaQueueW[i], upravaQueueH[i], 12f);
            }
        }
        // ---- control pill at the bottom-left corner (always visible, stays on top of the rising deck)
        {
            float px = upravaPillX(), py = upravaPillY();
            if (upravaPillHover) {
                shapes.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
                roundRect(px - 1.6f, py - 1.6f, UPRAVA_PILL_W + 3.2f, PILL_H + 3.2f, CARD_R + 1.6f);
            }
            card(px, py, UPRAVA_PILL_W, PILL_H);
            shapes.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
            shapes.circle(px + 26f, py + PILL_H * 0.5f, 7f, 16);
            int pending = sim.orders.size();
            if (pending > 0) {
                shapes.setColor(GOLD[0], GOLD[1], GOLD[2], 1f);
                shapes.circle(px + UPRAVA_PILL_W - 26f, py + PILL_H * 0.5f, 12f, 20);
            }
        }
    }

    private void drawUpravaText() {
        {
            float px = upravaPillX(), py = upravaPillY();
            fontName.setColor(INK[0], INK[1], INK[2], 1f);
            fontName.draw(batch, "Управа", px + 42f, py + 29.5f);
            int pending = sim.orders.size();
            if (pending > 0) {
                glyphs.setText(fontMedium, "" + pending);
                fontMedium.setColor(1f, 0.97f, 0.93f, 1f);
                fontMedium.draw(batch, "" + pending, px + UPRAVA_PILL_W - 26f - glyphs.width * 0.5f, py + PILL_H * 0.5f + 4.5f);
            }
        }
        if (upravaSheetVisible()) {
            // the deck rises from behind its pill: its text is clipped to the area above the pill
            scissorOn(0f, upravaPillY() + PILL_H, w, h);
            float x = upravaXNow(), y = upravaY();
            // block 1: title, treasury and reserve
            float ty = y + UPRAVA_ROW2;
            fontName.setColor(INK[0], INK[1], INK[2], 1f);
            fontName.draw(batch, "Управа", x + 18f, ty + 38f);
            fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 1f);
            fontSmall.draw(batch, "Казна", x + 138f, ty + 38f);
            fontBold.setColor(INK[0], INK[1], INK[2], 1f);
            fontBold.draw(batch, minusSign(compactMoney(sim.treasury)) + " М", x + 186f, ty + 39f);
            fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 0.9f);
            fontSmall.draw(batch, "запас " + coins0(params.fiscal.treasuryReserve), x + 272f, ty + 38f);
            // block 2: who orders the works
            fontMedium.setColor(INK[0], INK[1], INK[2], 1f);
            fontMedium.draw(batch, sim.autoBuild ? "Город строит сам" : "Строим мы, вручную", upravaToggleX + 14f, upravaToggleY + 21f);
            // block 3: order buttons (name + price)
            for (int i = 0; i < UPRAVA_KINDS.length; i++) {
                float bx = upravaOptX[i], by = upravaOptY[i];
                String name = UPRAVA_NAMES[i];
                glyphs.setText(fontMedium, name);
                fontMedium.setColor(INK[0], INK[1], INK[2], 1f);
                fontMedium.draw(batch, name, bx + (UPRAVA_OPT_W - glyphs.width) * 0.5f, by + 29f);
                String price = minusSign(compactMoney(sim.publicWorkCost(UPRAVA_KINDS[i]))) + " М";
                glyphs.setText(fontSmall, price);
                fontSmall.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 0.92f);
                fontSmall.draw(batch, price, bx + (UPRAVA_OPT_W - glyphs.width) * 0.5f, by + 12f);
            }
            // block 4: the queue (chips are clickable to cancel; kinds beyond two are counted as "+N")
            if (upravaQueueKindsCount == 0) {
                fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 0.9f);
                fontSmall.draw(batch, "очередь пуста", x + 1090f, y + 38f + UPRAVA_ROW2);
            } else {
                for (int i = 0; i < upravaQueueKindsCount; i++) {
                    String t = upravaName(upravaQueueKinds[i]);
                    if (upravaQueueCounts[i] > 1) t += " ×" + upravaQueueCounts[i];
                    String tt = fit(fontSmall, t, UPRAVA_CHIP_W - 10f);
                    glyphs.setText(fontSmall, tt);
                    fontSmall.setColor(INK[0], INK[1], INK[2], 1f);
                    fontSmall.draw(batch, tt, upravaQueueX[i] + (UPRAVA_CHIP_W - glyphs.width) * 0.5f, upravaQueueY[i] + 18f);
                }
                if (upravaQueueExtra > 0) {
                    fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 0.9f);
                    fontSmall.draw(batch, "+" + upravaQueueExtra, x + 1068f + 2f * (UPRAVA_CHIP_W + UPRAVA_CHIP_GAP) + 2f, y + 37f + UPRAVA_ROW2);
                }
            }
            // ---- policy row: income tax − rate +, bread dole, and the mood of the town
            {
                float py = y + 8f;
                fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 1f);
                fontSmall.draw(batch, "Налог", x + 18f, py + 18f);
                fontMedium.setColor(INK[0], INK[1], INK[2], 1f);
                drawCentered(fontMedium, "−", upravaTaxMinusX + UPRAVA_BTN_S * 0.5f, py + 18.5f);
                String rateText = Math.round(sim.taxRate() * 100) + "%";
                drawCentered(fontMedium, rateText, upravaTaxMinusX + UPRAVA_BTN_S + 9f + 26f, py + 18.5f);
                drawCentered(fontMedium, "+", upravaTaxPlusX + UPRAVA_BTN_S * 0.5f, py + 18.5f);
                boolean doleReady = sim.canDistributeBreadDole();
                String doleText = doleReady
                        ? "Хлебная выдача · " + coins0(sim.breadDoleCost())
                        : "Выдача будет через " + Math.max(1, params.unrest.manualDoleCooldownDays - (sim.currentDay() - sim.lastManualDoleDay)) + " дн.";
                fontMedium.setColor(doleReady ? INK[0] : INK_SOFT[0], doleReady ? INK[1] : INK_SOFT[1], doleReady ? INK[2] : INK_SOFT[2], doleReady ? 1f : 0.75f);
                drawCentered(fontMedium, doleText, upravaDoleX + UPRAVA_DOLE_W * 0.5f, py + 18.5f);
                // festival button: cost, cooldown or lack of money
                boolean festReady = sim.canHoldFestival();
                String festText;
                if (sim.festivalCooldownLeft() > 0) festText = "Праздник через " + sim.festivalCooldownLeft() + " дн.";
                else if (sim.treasury < params.social.festivalCallCost) festText = "Праздник · нужно " + coins0(params.social.festivalCallCost);
                else festText = "Праздник · " + coins0(params.social.festivalCallCost);
                if (festReady) fontMedium.setColor(ON_SECONDARY_CONTAINER[0], ON_SECONDARY_CONTAINER[1], ON_SECONDARY_CONTAINER[2], 1f);
                else fontMedium.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 0.75f);
                drawCentered(fontMedium, festText, upravaFestX + UPRAVA_FEST_W * 0.5f, py + 18.5f);
                // town mood and austerity warning
                String mood = "Смута " + Math.round(sim.unrest) + " · Накал " + Math.round(sim.factionTension)
                        + " · Драк " + sim.fights + " · Бунтов " + sim.riots;
                if (sim.sekvestr) mood += " · СЕКВЕСТР";
                mood = fit(fontSmall, mood, upravaFestX - 12f - (x + 476f));
                fontSmall.setColor(sim.sekvestr ? IC_RED[0] : (sim.unrest >= params.unrest.riotThreshold - 15 ? IC_RED[0] : INK_SOFT[0]),
                        sim.sekvestr ? IC_RED[1] : (sim.unrest >= params.unrest.riotThreshold - 15 ? IC_RED[1] : INK_SOFT[1]),
                        sim.sekvestr ? IC_RED[2] : (sim.unrest >= params.unrest.riotThreshold - 15 ? IC_RED[2] : INK_SOFT[2]), 0.95f);
                fontSmall.draw(batch, mood, x + 476f, py + 18f);
            }
            scissorBase();
        }
    }

    private void resolveHover() {
        float mx, my;
        if (demoHoverX >= 0) {
            mx = demoHoverX; my = Gdx.graphics.getHeight() - demoHoverY;
        } else {
            mx = Gdx.input.getX(); my = Gdx.graphics.getHeight() - Gdx.input.getY();
        }
        boolean sheetS = summarySheetVisible(), sheetC = cardSheetVisible(), sheetL = legendSheetVisible();
        Metric hoverS = null, hoverI = null, hoverC = null;
        for (int i = 0; i < summaryHits.size(); i++) {
            Hit h = summaryHits.get(i);
            if (mx >= h.x && mx <= h.x + h.w && my >= h.y && my <= h.y + h.h) { hoverS = h.metric; break; }
        }
        if (cardShown()) {
            for (int i = 0; i < infoHits.size(); i++) {
                Hit h = infoHits.get(i);
                if (mx >= h.x && mx <= h.x + h.w && my >= h.y && my <= h.y + h.h) { hoverI = h.metric; break; }
            }
            if (!sheetC) {
                for (int i = 0; i < compactHits.size(); i++) {
                    Hit h = compactHits.get(i);
                    if (mx >= h.x && mx <= h.x + h.w && my >= h.y && my <= h.y + h.h) { hoverC = h.metric; break; }
                }
            }
        }
        summaryActive = hoverS != null ? hoverS : findByLabel(summaryMetrics, pinnedSummaryLabel);
        infoActive = hoverI != null ? hoverI : findByLabel(infoMetrics, pinnedInfoLabel);
        compactActive = hoverC != null ? hoverC : findByLabel(compactMetrics, pinnedCompactLabel);
        // reset per-frame hover state
        railHover = -1;
        tipText = "";
        detailBtnHover = false;
        legendPillHover = false;
        legendHandleHover = false;
        sumHandleHover = false;
        railHandleHover = false;
        cardHandleHover = false;
        sumTabHover = -1;
        infoTabHover = -1;
        chronPillHover = false;
        chronCollapseHover = false;
        chronHoverRow = -1;
        upravaCollapseHover = false;
        upravaPillHover = false;
        upravaToggleHover = false;
        upravaTaxMinusHover = false;
        upravaTaxPlusHover = false;
        upravaDoleHover = false;
        upravaFestHover = false;
        upravaOptHover = -1;
        upravaQueueHover = -1;
        chartFlyCollapseHover = false;
        chartFlyHoverIdx = -1;
        speedHoverStop = -1;

        // ---- top-bar rating chip: what makes up the town's rating
        if (ratingChipW > 0f && inRect(mx, my, ratingChipX, h - TOPBAR_H + 13f, ratingChipW, 28f)) {
            tipText = "Оценка городка (0–5): доверие, сытость, низкая обида, спокойствие, казна, мир после бунта и благоустройство";
            glyphs.setText(fontSmall, tipText);
            float tw = glyphs.width + 28f;
            tipX = Math.max(12f, Math.min(w - 12f - tw, ratingChipX + ratingChipW * 0.5f - tw * 0.5f));
            tipY = h - TOPBAR_H - 40f;
        }

        // ---- vertical speed rail (right edge): hovering a stop previews its full name
        if (inRect(mx, my, speedX() - 6f, speedY() - 6f, SPEED_W + 12f, SPEED_H + 12f)) {
            int near = 0;
            float best = Float.MAX_VALUE;
            for (int i = 0; i < SPEED_STOPS; i++) {
                float d = Math.abs(my - speedStopY(i));
                if (d < best) { best = d; near = i; }
            }
            speedHoverStop = near;
        }

        // ---- summary: the open sheet (handle, tabs, view toggle, figures) or the collapsed rail
        if (sheetS) {
            sumHandleHover = overHandle(mx, my, sumHandleX, sumHandleY, HANDLE_SHORT, HANDLE_LONG);
            detailBtnHover = inRect(mx, my, detailBtnX, detailBtnY, detailBtnW, detailBtnH);
            if (my >= sumTabY && my <= sumTabY + TAB_H) {
                for (int i = 0; i < SUMMARY_TABS.length; i++) {
                    if (mx >= sumTabX[i] && mx <= sumTabX[i] + sumTabW[i]) { sumTabHover = i; break; }
                }
            }
            if (sumHandleHover) summaryCaption = "Свернуть сводку в боковую панель";
            else if (detailBtnHover) summaryCaption = detailMode ? "Вид «Плитки»: иконка и число в плитке" : "Вид «Список»: подписанные строки с пунктиром";
            else if (sumTabHover >= 0) summaryCaption = SUMMARY_TAG_CAPTIONS[sumTabHover <= 2 ? 0 : 1];
            else summaryCaption = captionFor(summaryActive, "Наведите на показатель — расшифровка; клик — график");
        } else {
            if (overHandle(mx, my, railHandleX, railHandleY, HANDLE_SHORT, HANDLE_LONG)) {
                railHandleHover = true;
                tipText = "Развернуть сводку";
                glyphs.setText(fontSmall, tipText);
                tipX = railXNow() + RAIL_W + 10f;
                tipY = railHandleY + HANDLE_LONG * 0.5f - 15f;
            } else {
                for (int i = 0; i < railItems.size(); i++) {
                    RailItem it = railItems.get(i);
                    if (inRect(mx, my, it.x, it.y, it.w, it.h)) {
                        railHover = i;
                        tipText = it.label + " — " + it.hint + " · клик — график";
                        glyphs.setText(fontSmall, tipText);
                        float tw = glyphs.width + 28f;
                        tipX = Math.min(w - 12f - tw, railXNow() + RAIL_W + 10f);
                        tipY = it.y + it.h * 0.5f - 15f;
                        break;
                    }
                }
            }
        }

        // ---- chart wing: handle and the hover crosshair
        if (chartFlyVisible() && chartOrigin != 0) {
            boolean cardSrc = chartOrigin == 2;
            chartFlyCollapseHover = cardSrc ? overHandle(mx, my, flyCollapseX, flyCollapseY, HANDLE_LONG, HANDLE_SHORT)
                    : overHandle(mx, my, flyCollapseX, flyCollapseY, HANDLE_SHORT, HANDLE_LONG);
            if (chartFlyCollapseHover) {
                tipText = cardSrc ? "Закрыть график" : "Закрыть график";
                glyphs.setText(fontSmall, tipText);
                float tw = glyphs.width + 28f;
                // origin 2: handle hangs under the bottom edge -> tip below it; origin 1: handle rides the right edge -> tip to its left
                if (cardSrc) { tipX = flyCollapseX + (HANDLE_LONG - tw) * 0.5f; tipY = flyCollapseY - 38f; }
                else { tipX = flyCollapseX - tw - 8f; tipY = flyCollapseY + HANDLE_LONG * 0.5f - 15f; }
            }
            int fn = flyN;
            if (fn > 0 && mx >= flyPlotL - 3f && mx <= flyPlotR + 3f && my >= flyPlotB && my <= flyPlotT) {
                int idx = fn <= 1 ? 0 : (int) Math.round((mx - flyPlotL) / (flyPlotR - flyPlotL) * (fn - 1));
                chartFlyHoverIdx = Math.max(0, Math.min(fn - 1, idx));
            }
        }

        // ---- legend (bottom-right): the pill stays in the corner and toggles the sheet; the sheet's top-edge handle lowers it
        if (sheetL && overHandle(mx, my, legendHandleX, legendHandleY, HANDLE_LONG, HANDLE_SHORT)) {
            legendHandleHover = true;
            tipText = "Свернуть легенду";
            glyphs.setText(fontSmall, tipText);
            tipX = legendHandleX + (HANDLE_LONG - (glyphs.width + 28f)) * 0.5f;
            tipY = legendHandleY + HANDLE_SHORT + 8f;
        } else if (inRect(mx, my, legendPillX(), legendPillY(), LEGEND_PILL_W, PILL_H)) {
            legendPillHover = true;
            tipText = legendExpanded ? "Свернуть легенду" : "Показать легенду";
            glyphs.setText(fontSmall, tipText);
            tipX = w - 16f - (glyphs.width + 28f);
            tipY = legendPillY() + PILL_H + 8f;
        }

        // ---- chronicle ticker + sheet (bottom centre): pill tooltip, handle tooltip, news row hover
        if (chronSheetVisible() && overHandle(mx, my, chronCollapseX, chronCollapseY, HANDLE_LONG, HANDLE_SHORT)) {
            chronCollapseHover = true;
            tipText = "Свернуть хронику";
            glyphs.setText(fontSmall, tipText);
            float tw = glyphs.width + 28f;
            tipX = Math.max(12f, Math.min(w - 12f - tw, chronCollapseX + (HANDLE_LONG - tw) * 0.5f));
            tipY = Math.min(h - 40f, chronCollapseY + HANDLE_SHORT + 6f);
        } else if (inRect(mx, my, chronPillX(), chronPillY(), chronPillW(), PILL_H)) {
            chronPillHover = true;
            tipText = chronExpanded ? "Свернуть хронику и повестку" : "Хроника и повестка управы — последние события городка";
            glyphs.setText(fontSmall, tipText);
            float tw = glyphs.width + 28f;
            tipX = Math.max(12f, Math.min(w - 12f - tw, chronPillX() + (chronPillW() - tw) * 0.5f));
            tipY = chronExpanded ? Math.min(h - 40f, chronYNow() + CHRON_H + 8f) : chronPillY() + PILL_H + 8f;
        }
        if (chronSheetVisible()) {
            for (int i = 0; i < chronRowCount; i++) {
                if (inRect(mx, my, chronRowX[i], chronRowY[i], chronRowW[i], chronRowH[i])) {
                    chronHoverRow = i;
                    Simulation.ChronicleEvent ev = chronShown.get(i);
                    if (ev.x >= 0 && !chronCollapseHover) {
                        tipText = "Показать место на карте";
                        glyphs.setText(fontSmall, tipText);
                        float tw = glyphs.width + 28f;
                        tipX = Math.max(12f, Math.min(w - 12f - tw, mx + 16f));
                        tipY = Math.max(8f, chronRowY[i] - 34f);
                    }
                    break;
                }
            }
        }

        // ---- uprava (bottom-left): the pill toggles the deck; inside the deck the controls get their tooltips
        if (inRect(mx, my, upravaPillX(), upravaPillY(), UPRAVA_PILL_W, PILL_H)) {
            upravaPillHover = true;
            tipText = upravaExpanded ? "Свернуть управу" : "Управа — заказы на строительство";
            glyphs.setText(fontSmall, tipText);
            float tw = glyphs.width + 28f;
            tipX = upravaPillX() + UPRAVA_PILL_W + 10f;
            if (tipX + tw > w - 12f) tipX = Math.max(12f, upravaPillX() - tw - 10f);
            tipY = upravaPillY() + 8f;
        } else if (upravaSheetVisible()) {
            upravaCollapseHover = overHandle(mx, my, upravaCollapseX, upravaCollapseY, HANDLE_LONG, HANDLE_SHORT);
            upravaToggleHover = inRect(mx, my, upravaToggleX, upravaToggleY, UPRAVA_TOGGLE_W, UPRAVA_TOGGLE_H);
            upravaTaxMinusHover = inRect(mx, my, upravaTaxMinusX, upravaTaxMinusY, UPRAVA_BTN_S, UPRAVA_BTN_S);
            upravaTaxPlusHover = inRect(mx, my, upravaTaxPlusX, upravaTaxPlusY, UPRAVA_BTN_S, UPRAVA_BTN_S);
            upravaDoleHover = inRect(mx, my, upravaDoleX, upravaDoleY, UPRAVA_DOLE_W, UPRAVA_DOLE_H);
            upravaFestHover = inRect(mx, my, upravaFestX, upravaFestY, UPRAVA_FEST_W, UPRAVA_FEST_H);
            for (int i = 0; i < UPRAVA_KINDS.length; i++) {
                if (inRect(mx, my, upravaOptX[i], upravaOptY[i], UPRAVA_OPT_W, UPRAVA_OPT_H)) { upravaOptHover = i; break; }
            }
            for (int i = 0; i < upravaQueueKindsCount; i++) {
                if (inRect(mx, my, upravaQueueX[i], upravaQueueY[i], upravaQueueW[i], upravaQueueH[i])) { upravaQueueHover = i; break; }
            }
            if (upravaCollapseHover) tipText = "Свернуть управу";
            else if (upravaToggleHover) tipText = sim.autoBuild
                    ? (params.town.councilEnabled
                            ? "Управа заказывает сама: дефицит служб, прошения и обида жителей — нажмите, чтобы строить вручную"
                            : "Город заказывает работы сам — нажмите, чтобы строить вручную")
                    : "Работы идут по вашим заказам — нажмите, чтобы город строил сам";
            else if (upravaTaxMinusHover) tipText = "Снизить подоходный налог на 1%: легче жителям, меньше денег казне (сейчас " + Math.round(sim.taxRate() * 100) + "%)";
            else if (upravaTaxPlusHover) tipText = "Поднять подоходный налог на 1%: больше денег казне, но больше обид (сейчас " + Math.round(sim.taxRate() * 100) + "%)";
            else if (upravaDoleHover) tipText = sim.canDistributeBreadDole()
                    ? "Хлебная выдача: раздать по " + f1(params.unrest.riotDolePerResident) + " М каждому жителю из казны — обида и смута падают"
                    : "Хлебная выдача уже была недавно: повторить можно через " + Math.max(1, params.unrest.manualDoleCooldownDays - (sim.currentDay() - sim.lastManualDoleDay)) + " дн.";
            else if (upravaFestHover) tipText = sim.festivalCooldownLeft() > 0
                    ? "Праздник уже был недавно: повторить можно через " + sim.festivalCooldownLeft() + " дн."
                    : (sim.treasury < params.social.festivalCallCost
                            ? "Праздник стоит " + coins0(params.social.festivalCallCost) + " — в казне не хватает " + coins0(params.social.festivalCallCost - sim.treasury)
                            : "Устроить праздник: доверие +" + f1(params.social.festivalCallTrustGain) + ", обида −" + f1(params.social.festivalCallGrievanceRelief)
                                    + ", смута −" + Math.round(params.social.festivalCallUnrestRelief) + "; " + coins0(params.social.festivalCallCost)
                                    + " из казны уйдут семьям на угощение");
            else if (upravaOptHover >= 0) tipText = "Заказать: " + UPRAVA_NAMES[upravaOptHover] + " · " + coins0(sim.publicWorkCost(UPRAVA_KINDS[upravaOptHover]));
            else if (upravaQueueHover >= 0) tipText = "Отменить последний заказ: " + upravaName(upravaQueueKinds[upravaQueueHover]);
            if (!tipText.isEmpty()) {
                // tooltips of the deck float just above it, over the map, never over its own buttons
                glyphs.setText(fontSmall, tipText);
                float tw = glyphs.width + 28f;
                tipX = Math.max(12f, Math.min(w - 12f - tw, mx - tw * 0.5f));
                tipY = Math.min(h - 44f, upravaY() + UPRAVA_H + 8f);
            }
        }

        // ---- rows of a people list: hovering highlights the row and rings the person on the map
        infoHoverAgent = -1;
        if (sheetC && cardShown()) {
            for (int i = 0; i < infoPeopleHits.size(); i++) {
                PersonHit ph = infoPeopleHits.get(i);
                if (ph.agentId >= 0 && mx >= ph.x && mx <= ph.x + ph.w && my >= ph.y && my <= ph.y + ph.h) {
                    infoHoverAgent = ph.agentId;
                    break;
                }
            }
        }
        // ---- selected card: handle (expand / collapse), navigation arrows, tabs, then the caption line
        navHoverBack = false;
        navHoverFwd = false;
        String navTip = "", toggleTip = "";
        if (cardShown()) {
            cardHandleHover = overHandle(mx, my, cardHandleX, cardHandleY, HANDLE_LONG, HANDLE_SHORT);
            if (cardHandleHover) {
                toggleTip = sheetC ? "Свернуть карточку" : "Развернуть карточку — все показатели, вкладки и списки";
                if (!sheetC) tipText = "";   // compact card shows the tip in its caption line
            }
            if (!navBack.isEmpty() && inRect(mx, my, navBackX, navBtnY, NAV_BTN_W, NAV_BTN_H)) navHoverBack = true;
            else if (!navFwd.isEmpty() && inRect(mx, my, navFwdX, navBtnY, NAV_BTN_W, NAV_BTN_H)) navHoverFwd = true;
            if (navHoverBack) {
                NavEntry e = firstValid(navBack);
                if (e != null) navTip = "Назад: " + describeEntry(e); else navHoverBack = false;
            } else if (navHoverFwd) {
                NavEntry e = firstValid(navFwd);
                if (e != null) navTip = "Вперёд: " + describeEntry(e); else navHoverFwd = false;
            }
            if (sheetC && infoTabCount > 0 && my >= infoTabY && my <= infoTabY + TAB_H) {
                for (int i = 0; i < infoTabCount; i++) {
                    if (mx >= infoTabX[i] && mx <= infoTabX[i] + infoTabW[i]) { infoTabHover = i; break; }
                }
            }
        }
        // compact card caption line: nav/toggle tooltip > hovered tile hint > context line
        compactCaption = "";
        if (!sheetC) {
            if (!navTip.isEmpty()) compactCaption = navTip;
            else if (!toggleTip.isEmpty()) compactCaption = toggleTip;
            else if (compactActive != null) compactCaption = captionFor(compactActive, "");
            else if (compactContext != null) compactCaption = compactContext;
        }
        // sheet caption line: nav/toggle tooltip > metric hint > list row / list default
        infoCaption = "";
        if (infoHasCaption) {
            if (!navTip.isEmpty()) {
                infoCaption = navTip;
            } else if (!toggleTip.isEmpty()) {
                infoCaption = toggleTip;
            } else if (cardHandleHover && !sheetC) {
                infoCaption = compactCaption;
            } else if (infoActive != null) {
                String nav = infoResident ? residentNavCaption(sim.agents.get(selectedAgent), infoActive.labelText) : null;
                infoCaption = nav != null ? nav : captionFor(infoActive, "");
            } else if (!residentSelected() && infoTab == 0 && !amenitySelected()) {
                if (infoHoverAgent >= 0 && infoHoverAgent < sim.agents.size() && sim.agents.get(infoHoverAgent).alive) {
                    infoCaption = "Открыть карточку: " + personShort(sim.agents.get(infoHoverAgent));
                } else if (infoFocusInList && infoFocusAgent >= 0) {
                    infoCaption = "Из карточки: " + personShort(sim.agents.get(infoFocusAgent)) + " · «←» — назад";
                } else {
                    Building b = sim.buildings.get(selectedBuilding);
                    infoCaption = b.type == Building.Type.HOUSE
                            ? "Нажмите на жильца — откроется его карточка"
                            : "Нажмите на сотрудника — откроется его карточка";
                }
            } else {
                infoCaption = "Наведите на показатель — расшифровка; клик — график";
            }
        }
    }

    private static String personShort(Agent a) {
        return a.name + ", " + (int) a.age + " " + ageWord((int) a.age);
    }

    /** How a history step is named in the "Назад / Вперёд" tooltip. */
    private String describeEntry(NavEntry e) {
        if (e == null) return "";
        if (e.agentId >= 0 && e.agentId < sim.agents.size() && sim.agents.get(e.agentId).alive) {
            return personShort(sim.agents.get(e.agentId));
        }
        if (e.buildingId >= 0 && e.buildingId < sim.buildings.size()) {
            String title = buildingTitle(sim.buildings.get(e.buildingId));
            if (e.focusAgent >= 0 && e.focusAgent < sim.agents.size() && sim.agents.get(e.focusAgent).alive) {
                return title + " · " + personShort(sim.agents.get(e.focusAgent));
            }
            return title;
        }
        return "закрыть карточку";
    }

    /** Where a resident's card row leads when clicked: home (Дом/Семья) or workplace (Работа). */
    private Building residentNavTarget(Agent a, String label) {
        if (label.equals("Дом") || label.equals("Семья")) {
            int hb = sim.households.get(a.householdId).homeBuilding;
            return hb >= 0 && hb < sim.buildings.size() ? sim.buildings.get(hb) : null;
        }
        if (label.equals("Работа") && a.jobOrg >= 0 && a.jobOrg < sim.orgs.size()) {
            return sim.buildings.get(sim.orgs.get(a.jobOrg).buildingId);
        }
        return null;
    }

    /** The living parent behind the "Родитель" row of a resident's card, or -1. */
    private int residentNavParentId(Agent a, String label) {
        if (!label.equals("Родитель")) return -1;
        if (a.parentId >= 0 && a.parentId < sim.agents.size() && sim.agents.get(a.parentId).alive) return a.parentId;
        return -1;
    }

    /** Hover caption for a clickable row of a resident's card: what it opens. */
    private String residentNavCaption(Agent a, String label) {
        Building b = residentNavTarget(a, label);
        if (label.equals("Дом")) return b != null ? "Дом — открыть: " + buildingTitle(b) : null;
        if (label.equals("Семья")) return b != null ? "Семья — открыть дом семьи: " + buildingTitle(b) : null;
        if (label.equals("Работа")) return b != null ? "Работа — открыть место работы: " + buildingTitle(b) : null;
        int pid = residentNavParentId(a, label);
        return pid >= 0 ? "Родитель — открыть карточку: " + personShort(sim.agents.get(pid)) : null;
    }

    private static Metric findByLabel(java.util.List<Metric> list, String label) {
        if (label == null) return null;
        for (int i = 0; i < list.size(); i++) if (list.get(i).labelText.equals(label)) return list.get(i);
        return null;
    }

    private static String captionFor(Metric m, String fallback) {
        if (m == null) return fallback;
        return m.hint == null || m.hint.isEmpty() ? m.labelText : m.labelText + " — " + m.hint;
    }

    private void drawMetrics(java.util.List<Metric> list, boolean tiles) {
        for (int i = 0; i < list.size(); i++) {
            Metric m = list.get(i);
            if (tiles && m.compactTile) {
                if (m.tileFontKind == 0) { fontValue.setColor(INK[0], INK[1], INK[2], 1f); fontValue.draw(batch, m.tileValue, m.tileTextX, m.tileTextY); }
                else if (m.tileFontKind == 1) { fontBold.setColor(INK[0], INK[1], INK[2], 1f); fontBold.draw(batch, m.tileValue, m.tileTextX, m.tileTextY); }
                else { fontSmall.setColor(INK[0], INK[1], INK[2], 1f); fontSmall.draw(batch, m.tileValue, m.tileTextX, m.tileTextY); }
                if (m.tileShowLabel) {
                    fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 0.95f);
                    String tl = m.tileLabel != null ? m.tileLabel : (m.tileCaption != null ? m.tileCaption : m.labelText);
                    if (m.tileLabel != null) {
                        // narrow compact-card tile: the short caption is centred under the value across the whole tile
                        String fitted = fit(fontSmall, tl, m.tileW - 14f);
                        glyphs.setText(fontSmall, fitted);
                        fontSmall.draw(batch, fitted, m.tileX + (m.tileW - glyphs.width) * 0.5f, m.tileLabelY);
                    } else if (m.tileLabelBelow) fontSmall.draw(batch, fit(fontSmall, tl, m.tileW - 44f), m.tileLabelX, m.tileLabelY);
                    else drawRight(fontSmall, fit(fontSmall, tl, m.tileW * 0.56f), m.tileLabelRight, m.tileLabelY);
                }
                continue;
            }
            // clickable rows of a resident's card look like links: teal label + a chevron after the value
            if (m.navLink) font.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
            else font.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 1f);
            font.draw(batch, m.label, m.labelX, m.y);
            fontBold.setColor(INK[0], INK[1], INK[2], 1f);
            fontBold.draw(batch, m.value, m.valueStart, m.y);
            if (m.navLink) {
                fontBold.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
                fontBold.draw(batch, "›", m.rightX - 7f, m.y - 0.5f);
            }
        }
    }

    /** Icons, tile backgrounds, row highlights, dotted leaders and the caption pill (shapes pass). */
    private void drawMetricDecor(java.util.List<Metric> list, Metric active, float cardX, float cardY, float cardW,
                                 boolean tiles, boolean captionBar) {
        for (int i = 0; i < list.size(); i++) {
            Metric m = list.get(i);
            boolean isActive = m == active;
            if (tiles && m.compactTile) {
                float[] tileBg = isActive ? mix(PRIMARY, 0.10f, SURFACE_CONTAINER) : SURFACE_CONTAINER;
                shapes.setColor(tileBg[0], tileBg[1], tileBg[2], 1f);
                roundRect(m.tileX, m.tileY, m.tileW, m.tileH, 14f);
                if (isActive) {
                    float[] ring = mix(PRIMARY, 0.80f, SURFACE);
                    shapes.setColor(ring[0], ring[1], ring[2], 1f);
                    roundRect(m.tileX - 1.2f, m.tileY - 1.2f, m.tileW + 2.4f, m.tileH + 2.4f, 15.2f);
                    shapes.setColor(tileBg[0], tileBg[1], tileBg[2], 1f);
                    roundRect(m.tileX, m.tileY, m.tileW, m.tileH, 14f);
                }
                // Material tonal icon container: a soft accent disc behind the pictogram
                float scale = m.tileShowLabel ? (m.tileLabelBelow ? 1.4f : 1.65f) : 1.5f;
                float[] disc = mix(PRIMARY, isActive ? 0.20f : 0.13f, tileBg);
                shapes.setColor(disc[0], disc[1], disc[2], 1f);
                shapes.circle(m.tileIconX, m.tileIconY, 10.4f * scale, 22);
                iconCut = disc;
                drawMetricIcon(m.icon, m.tileIconX, m.tileIconY, scale);
                iconCut = SURFACE;
                continue;
            }
            if (isActive) {
                if (m.navLink) roundRectOver(cardX + 12f, m.y - 18f, cardW - 24f, 24f, 10f, PRIMARY[0], PRIMARY[1], PRIMARY[2], 0.13f, SURFACE);
                else roundRectOver(cardX + 12f, m.y - 18f, cardW - 24f, 24f, 10f, PRIMARY[0], PRIMARY[1], PRIMARY[2], 0.08f, SURFACE);
            }
            float[] disc = mix(PRIMARY, 0.11f, SURFACE);
            shapes.setColor(disc[0], disc[1], disc[2], 1f);
            shapes.circle(m.x, m.y - 4.5f, 10.5f, 20);
            iconCut = disc;
            drawMetricIcon(m.icon, m.x, m.y - 4.5f, 1f);
            iconCut = SURFACE;
            if (m.leader) {
                shapes.setColor(OUTLINE[0], OUTLINE[1], OUTLINE[2], 0.45f);
                for (float dx = m.labelEnd + 8f; dx < m.valueStart - 8f; dx += 7f) {
                    shapes.circle(dx, m.y - 4f, 0.9f, 6);
                }
            }
        }
        if (captionBar) {
            roundRectOver(cardX + 16f, cardY + 8f, cardW - 32f, 26f, 13f, SURFACE_HIGH[0], SURFACE_HIGH[1], SURFACE_HIGH[2], 0.72f, SURFACE);
        }
    }

    private void addSummaryMetrics() {
        int pop = 0, emp = 0, kids = 0, homeless = 0, citizens = 0, schoolKids = 0, unregistered = 0, sick = 0, agg = 0;
        double sat = 0, mood = 0, trust = 0, griev = 0, health = 0, sumAge = 0;
        for (Agent a : sim.agents) {
            if (!a.alive) continue;
            pop++;
            if (a.age < params.population.workAge) kids++;
            if (a.jobOrg >= 0) emp++;
            if (sim.households.get(a.householdId).homeBuilding < 0) homeless++;
            if (a.citizen) citizens++;
            if (a.age >= params.population.schoolAgeMin && a.age < params.population.workAge) schoolKids++;
            if (a.age >= params.population.adultAge && !a.citizen) unregistered++;
            if (a.sick) sick++;
            sat += a.satiety; mood += a.mood(); trust += a.trust; griev += a.grievance; health += a.health;
            sumAge += a.age;
            if (a.grievance >= 50) agg++;
        }
        int vacantHouses = 0, houses = 0, sites = 0, lamps = 0, trees = 0;
        for (Building b : sim.buildings) {
            if (b.type == Building.Type.HOUSE) {
                houses++;
                if (b.householdId < 0) vacantHouses++;
            } else if (b.type == Building.Type.CONSTRUCTION) {
                sites++;
            } else if (b.type == Building.Type.LAMP) {
                lamps++;
            } else if (b.type == Building.Type.TREE) {
                trees++;
            }
        }
        double inv = pop > 0 ? 1.0 / pop : 0;
        double price = sim.shopIds.length > 0 ? sim.orgs.get(sim.shopIds[0]).price : 0;
        double shopStock = 0; int queue = 0;
        for (int sid : sim.shopIds) { Org o = sim.orgs.get(sid); shopStock += o.stock; queue += o.queue.size(); }
        double hhMoney = 0, hhFood = 0, hhArrears = 0;
        for (Household hh : sim.households) { hhMoney += hh.money; hhFood += hh.food; hhArrears += hh.taxArrears; }

        float sx = sumX();
        float iconX = sx + SUM_PAD + 6f, labelX = sx + SUM_PAD + 22f, rightX = sx + PANEL_W - 28f;
        float maxW = rightX - labelX;
        float y = sumRowsStart(), step = 28f;
        java.util.List<Metric> list = summaryMetrics;
        if (summaryTab == 0) {
            // real-time: people
            addMetric(list, IC_PEOPLE, "Жителей", "" + pop, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_CHILD, "Детей", "" + kids, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_WORK, "Работают", "" + emp, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_ID, "Граждан", "" + citizens, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_CAP, "Школьников", "" + schoolKids, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_CLOCK, "Средний возраст", String.format(Locale.ROOT, "%.1f лет", sumAge * inv), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_BOWL, "Сытость", pct(sat * inv), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_SMILE, "Настроение", pct(mood * inv), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_HEART, "Здоровье", pct(health * inv), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_SHIELD, "Доверие", pct1(trust * inv), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_FLAME, "Обида", pct1(griev * inv), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_FROWN, "Обиженных (≥ 50)", pct(agg * inv * 100), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_THERMO, "Болеют сейчас", "" + sick, iconX, labelX, rightX, y, maxW);
        } else if (summaryTab == 1) {
            // real-time: town
            addMetric(list, IC_HOUSE, "Домов", "" + houses, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_HAMMER, "Строек", "" + sites, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_HOUSE_DOT, "Пустует домов", "" + vacantHouses, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_HOMELESS, "Бездомных", "" + homeless, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_FAMILY, "Семей", "" + sim.households.size(), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_SUN, "Фонарей", "" + lamps, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_LEAF, "Деревьев", "" + trees, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_BULB, "Освещено", pct(sim.homeShare(true) * 100), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_SUN, "Озеленено", pct(sim.homeShare(false) * 100), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_COIN, "Казна", coins(sim.treasury), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_HOUSE_WARN, "Недоимка по жилью", f1(hhArrears) + " М", iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_HOUSE_COIN, "Налог на жильё", f2(params.fiscal.housingTaxPerDay) + " М/день", iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_RECEIPT, "Налог с зарплат", pct(sim.taxRate() * 100), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_NOTE, "Прошений", "" + Math.round(sim.councilPetitionsTotal()), iconX, labelX, rightX, y, maxW);
        } else if (summaryTab == 3) {
            // real-time: life — unrest, societies, conflicts, enterprise, friendships
            int fTrad = 0, fEq = 0, fMkt = 0, fNone = 0, firms = 0;
            for (Agent a : sim.agents) {
                if (!a.alive || a.age < params.population.adultAge) continue;
                switch (a.faction) {
                    case TRADITION -> fTrad++;
                    case EQUALITY -> fEq++;
                    case MARKET -> fMkt++;
                    default -> fNone++;
                }
            }
            for (Org o : sim.orgs) if (o.ownerHouseholdId >= 0) firms++;
            addMetric(list, IC_FLAME, "Смута", f1(sim.unrest), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_BOLT, "Накал обществ", f1(sim.factionTension), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_BOOK, "Сторонники Традиции", "" + fTrad, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_SCALES, "Сторонники Равенства", "" + fEq, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_CART, "Сторонники Рынка", "" + fMkt, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_PEOPLE, "Без стороны", "" + fNone, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_TARGET, "Драк (всего)", "" + sim.fights, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_MEGAPHONE, "Бунтов", "" + sim.riots, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_BREAD, "Уступок", "" + sim.concessions, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_SHIELD, "Разгонов", "" + sim.suppressedRiots, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_STORE, "Частных фирм", "" + firms, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_LIST, "Мощёных клеток", "" + sim.roadsPaved, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_HOUSE, "Новых посадов", "" + sim.districtsFounded, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_CHAT, "Дружба обществ", pct(sim.crossTieShare * 100), iconX, labelX, rightX, y, maxW);
        } else if (summaryTab == 2) {
            // real-time: market
            addMetric(list, IC_BREAD, "Цена хлеба", f2(price) + " М", iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_STORE, "Еды в лавках", food0(shopStock), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_CRATE, "Еды у семей", food0(hhFood), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_PURSE, "Денег у семей", coins(hhMoney), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_QUEUE, "Очередь сейчас", "" + queue, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_LEAF, "Урожай года", String.format(Locale.ROOT, "×%.2f", sim.harvestShock), iconX, labelX, rightX, y, maxW);
        } else {
            // cumulative statistics ("Итоги"): separated from real-time tabs
            addMetric(list, IC_BABY, "Рождений", "" + sim.births, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_TOMB, "Смертей (голод)", sim.deaths + " (" + sim.starvationDeaths + ")", iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_HOUSE_CHECK, "Построено", "" + sim.housesBuilt, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_DOOR_OUT, "Выселено", "" + sim.evictions, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_PLUS, "Вылечено", "" + sim.healedCases, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_RECEIPT, "Собрано налогов", coins(sim.taxesCollected), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_HOUSE_COIN, "Сборы за жильё", coins(sim.housingTaxCollected), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_BASKET, "Куплено", foodBig(sim.purchases), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_BOWL, "Съедено", foodBig(sim.meals), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_WHEAT, "Произведено", foodBig(sim.producedFood), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_SPOIL, "Испорчено", foodBig(sim.spoiledFood), iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_BAG_EMPTY, "Ушло без покупки", "" + sim.giveups, iconX, labelX, rightX, y, maxW); y -= step;
            addMetric(list, IC_SHELF_EMPTY, "Пустых полок (всего)", "" + sim.stockouts, iconX, labelX, rightX, y, maxW);
        }
    }

    private void addResidentMetrics(Agent a, Household hh, float iconX, float labelX, float rightX, float maxW) {
        float y = sheetTop() - 96f;
        java.util.List<Metric> list = infoMetrics;
        int houseNo = hh.homeBuilding < 0 ? 0 : houseNumber(hh.homeBuilding);
        String home = houseNo > 0 ? "дом №" + houseNo : "без дома";
        boolean homeLink = residentNavTarget(a, "Дом") != null;
        boolean workLink = residentNavTarget(a, "Работа") != null;
        boolean parentLink = residentNavParentId(a, "Родитель") >= 0;
        if (infoTab == 0) {
            addMetric(list, IC_ID, "Статус", statusOf(a), iconX, labelX, rightX, y, maxW); y -= 24f;
            if (a.sick) {
                int daysLeft = (int) Math.max(1, Math.ceil((a.sickUntilTick - sim.tick) / (double) params.sim.ticksPerDay));
                addMetric(list, IC_THERMO, "Болезнь", "болеет, ещё " + daysLeft + " дн.", iconX, labelX, rightX, y, maxW); y -= 24f;
            }
            // family is named by its house, not by a household number
            if (homeLink) addNavMetric(list, IC_FAMILY, "Семья", home, iconX, labelX, rightX, y, maxW);
            else addMetric(list, IC_FAMILY, "Семья", home, iconX, labelX, rightX, y, maxW);
            y -= 24f;
            if (a.spouseId >= 0 && a.spouseId < sim.agents.size() && sim.agents.get(a.spouseId).alive) {
                Agent sp = sim.agents.get(a.spouseId);
                addMetric(list, IC_HEART, sp.male == a.male ? "Пара" : (a.male ? "Жена" : "Муж"), sp.name, iconX, labelX, rightX, y, maxW);
                y -= 24f;
            }
            addMetric(list, IC_PURSE, "Денег у семьи", coins(hh.money), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_CRATE, "Еды у семьи", food(hh.food), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_BOWL, "Сытость", pct(a.satiety), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_BOLT, "Силы", pct(a.energy), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_HEART, "Здоровье", pct(a.health), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_SMILE, "Настроение", pct(a.mood()), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_SHIELD, "Доверие", pct(a.trust), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_FLAME, "Обида", pct(a.grievance), iconX, labelX, rightX, y, maxW); y -= 24f;
            if (workLink) addNavMetric(list, IC_WORK, "Работа", jobShort(a), iconX, labelX, rightX, y, maxW);
            else addMetric(list, IC_WORK, "Работа", jobShort(a), iconX, labelX, rightX, y, maxW);
            y -= 24f;
            addMetric(list, IC_CLOCK, "Сейчас", describeTask(a), iconX, labelX, rightX, y, maxW);
        } else if (infoTab == 1) {
            addMetric(list, IC_BULB, "Ум", f2(a.intellect), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_TARGET, "Воля", f2(a.will), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_CHAT, "Общительность", f2(a.sociability), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_WAVE, "Тревожность", f2(a.anxiety), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_SWIRL, "Внушаемость", f2(a.suggestibility), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_SCALES, "Равенство", signed2(a.eqAxis), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_LIST, "Порядок", signed2(a.orderAxis), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_COLUMN, "Традиция", signed2(a.tradAxis), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_POINTER, "Вина", blameName(a.blame), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_MAGNIFIER, "Критичность", pct(a.criticality()), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_MOON, "Ритм дня", chronotypeLabel(a), iconX, labelX, rightX, y, maxW);
        } else {
            if (workLink) addNavMetric(list, IC_WORK, "Работа", jobShort(a), iconX, labelX, rightX, y, maxW);
            else addMetric(list, IC_WORK, "Работа", jobShort(a), iconX, labelX, rightX, y, maxW);
            y -= 24f;
            addMetric(list, IC_CLOCK, "Сейчас", describeTask(a), iconX, labelX, rightX, y, maxW); y -= 24f;
            if (homeLink) addNavMetric(list, IC_HOUSE, "Дом", home, iconX, labelX, rightX, y, maxW);
            else addMetric(list, IC_HOUSE, "Дом", home, iconX, labelX, rightX, y, maxW);
            y -= 24f;
            int alive = 0, hhKids = 0;
            for (int id : hh.members) {
                Agent m = sim.agents.get(id);
                if (!m.alive) continue;
                alive++;
                if (m.age < params.population.workAge) hhKids++;
            }
            if (homeLink) addNavMetric(list, IC_FAMILY, "Семья", alive + " чел.", iconX, labelX, rightX, y, maxW);
            else addMetric(list, IC_FAMILY, "Семья", alive + " чел.", iconX, labelX, rightX, y, maxW);
            y -= 24f;
            addMetric(list, IC_CHILD, "Детей в семье", "" + hhKids, iconX, labelX, rightX, y, maxW); y -= 24f;
            String parent = "—";
            if (a.parentId >= 0 && a.parentId < sim.agents.size()) {
                Agent par = sim.agents.get(a.parentId);
                if (par.alive) parent = par.name + (par.householdId == a.householdId ? " (рядом)" : " (отдельно)");
            }
            if (parentLink) addNavMetric(list, IC_PARENT, "Родитель", parent, iconX, labelX, rightX, y, maxW);
            else addMetric(list, IC_PARENT, "Родитель", parent, iconX, labelX, rightX, y, maxW);
            y -= 24f;
            addMetric(list, IC_TOOL, "Мастерство", pct(a.craft), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_BOOK, "Знание", pct(a.knowledge), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_MEGAPHONE, "Влияние", pct(a.influence), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_PEOPLE, "Знакомых", "" + a.opinions.size(), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_NOTE, "Событий в памяти", "" + a.memCount, iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_TAG, "Ждёт цену хлеба", f1(a.expectedPrice) + " М", iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_CLOCK, "Смена", a.jobOrg >= 0 ? shiftShort(a) : "—", iconX, labelX, rightX, y, maxW);
        }
    }

    private void addHouseMetrics(Building b, float iconX, float labelX, float rightX, float maxW) {
        float y = sheetTop() - 96f;
        java.util.List<Metric> list = infoMetrics;
        Household hh = b.householdId >= 0 && b.householdId < sim.households.size() ? sim.households.get(b.householdId) : null;
        if (hh == null) {
            addMetric(list, IC_INFO, "Статус", "пустует (муниципальный)", iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_HOUSE_COIN, "Налог на жильё", f2(params.fiscal.housingTaxPerDay) + " М/день", iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_COIN, "Депозит для вселения", coins0(params.fiscal.homelessDeposit), iconX, labelX, rightX, y, maxW);
            return;
        }
        int alive = 0, hhKids = 0;
        for (int id : hh.members) {
            Agent m = sim.agents.get(id);
            if (!m.alive) continue;
            alive++;
            if (m.age < params.population.workAge) hhKids++;
        }
        addMetric(list, IC_PEOPLE, "Жильцов", alive + " чел.", iconX, labelX, rightX, y, maxW); y -= 24f;
        addMetric(list, IC_CHILD, "Детей в доме", hhKids + " чел.", iconX, labelX, rightX, y, maxW); y -= 24f;
        addMetric(list, IC_PURSE, "Денег у семьи", coins(hh.money), iconX, labelX, rightX, y, maxW); y -= 24f;
        addMetric(list, IC_CRATE, "Еды у семьи", food(hh.food), iconX, labelX, rightX, y, maxW); y -= 24f;
        addMetric(list, IC_HOUSE_WARN, "Недоимка по налогу", f2(hh.taxArrears) + " М", iconX, labelX, rightX, y, maxW); y -= 24f;
        addMetric(list, IC_HOUSE_COIN, "Налог на жильё", f2(params.fiscal.housingTaxPerDay) + " М/день", iconX, labelX, rightX, y, maxW); y -= 24f;
        addMetric(list, IC_DOOR_OUT, "Выселение при недоимке", f1(params.fiscal.evictionArrears) + " М", iconX, labelX, rightX, y, maxW); y -= 24f;
        addMetric(list, IC_INFO, "Статус", alive > 0 ? "жилой" : "дом вымер", iconX, labelX, rightX, y, maxW);
    }

    private void addWorkplaceMetrics(Building b, Org org, float iconX, float labelX, float rightX, float maxW) {
        float y = sheetTop() - 96f;
        java.util.List<Metric> list = infoMetrics;
        if (org == null) {
            addMetric(list, IC_INFO, "Организация", "не найдена", iconX, labelX, rightX, y, maxW);
            return;
        }
        int filled = filledSlots(org);
        String hours = hhmm(org.openTick) + "–" + hhmm(org.closeTick);
        boolean duty = staffOnDutySim(org);
        switch (b.type) {
            case SHOP -> {
                addMetric(list, IC_BREAD, "Цена хлеба", f2(org.price) + " М", iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_STORE, "Еды на полках", food0(org.stock), iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_QUEUE, "Очередь сейчас", "" + org.queue.size(), iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_PEOPLE, "Кассиров", filled + " из " + org.slots.size(), iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_CLOCK, "Часы работы", hours, iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_COIN, "Ставка кассира", f2(params.kinds.shop.wagePerHour) + " М/ч", iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_CART, "Закупка у ферм", f2(params.market.wholesalePrice) + " М", iconX, labelX, rightX, y, maxW);
            }
            case FARM -> {
                addMetric(list, IC_CRATE, "Запас на складе", food(org.stock), iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_LEAF, "Урожай года", String.format(Locale.ROOT, "×%.2f", sim.harvestShock), iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_SUN, "Погода", sim.weather.label, iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_PEOPLE, "Рабочих", filled + " из " + org.slots.size(), iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_CLOCK, "Часы работы", hours, iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_COIN, "Ставка", f2(params.kinds.farm.wagePerHour) + " М/ч", iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_WHEAT, "Сезонность урожая", String.format(Locale.ROOT, "±%.0f%%", params.nature.seasonAmplitude * 100), iconX, labelX, rightX, y, maxW);
            }
            case SCHOOL -> {
                addMetric(list, IC_CAP, "Учеников", "" + countSchoolAge(), iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_PEOPLE, "Учителей", filled + " из " + org.slots.size(), iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_CHECK, "Учитель на месте", duty ? "да" : "нет", iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_CLOCK, "Занятия", hours, iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_COIN, "Ставка учителя", f2(params.kinds.school.wagePerHour) + " М/ч", iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_BOOK, "Обучение", "бесплатное", iconX, labelX, rightX, y, maxW);
            }
            case TOWN_HALL -> {
                addMetric(list, IC_PEOPLE, "Писарей", filled + " из " + org.slots.size(), iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_CHECK, "На смене", duty ? "да" : "нет", iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_ID, "Регистраций граждан", "" + sim.registrations, iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_COIN, "Пошлина за регистрацию", coins0(params.population.registrationFee), iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_CLOCK, "Часы работы", hours, iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_COIN, "Ставка писаря", f2(params.kinds.hall.wagePerHour) + " М/ч", iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_PEOPLE, "Граждан в городе", "" + countCitizens(), iconX, labelX, rightX, y, maxW); y -= 24f;
                // the council's own decision: who signs it, what was ordered last and how many petitions are waiting
                String head = sim.councilHeadId >= 0 && sim.councilHeadId < sim.agents.size() ? sim.agents.get(sim.councilHeadId).name : "нет писарей";
                addMetric(list, IC_PERSON, "Глава управы", head, iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_LIST, "Последнее решение", councilLastDecision(), iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_NOTE, "Прошения", councilPetitionsSummary(), iconX, labelX, rightX, y, maxW);
            }
            case HOSPITAL -> {
                addMetric(list, IC_PEOPLE, "Лекарей", filled + " из " + org.slots.size(), iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_CHECK, "На смене", duty ? "да" : "нет", iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_PLUS, "Вылечено", "" + sim.healedCases, iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_COIN, "Сборы за лечение", coins(sim.treatmentFees), iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_CLOCK, "Часы приёма", hours, iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_TAG, "Приём", coins0(params.kinds.hospital.fee), iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_COIN, "Ставка лекаря", f2(params.kinds.hospital.wagePerHour) + " М/ч", iconX, labelX, rightX, y, maxW); y -= 24f;
                addMetric(list, IC_THERMO, "Болеют сейчас", "" + sim.sickCount(), iconX, labelX, rightX, y, maxW);
            }
            default -> { }
        }
    }

    private void addSiteMetrics(Building b, Org org, float iconX, float labelX, float rightX, float maxW) {
        float y = sheetTop() - 96f;
        java.util.List<Metric> list = infoMetrics;
        double pr = Math.max(0.0, Math.min(1.0, b.progress));
        double need = Math.max(1.0, b.workHours(params));
        int filled = org != null ? filledSlots(org) : 0;
        addMetric(list, IC_HAMMER, "Готовность", pct(pr * 100), iconX, labelX, rightX, y, maxW); y -= 24f;
        addMetric(list, IC_CLOCK, "Сделано", String.format(Locale.ROOT, "%.0f из %.0f ч", pr * need, need), iconX, labelX, rightX, y, maxW); y -= 24f;
        addMetric(list, IC_PEOPLE, "Бригада", filled + " из " + (org != null ? org.slots.size() : 0), iconX, labelX, rightX, y, maxW); y -= 24f;
        String forWhom = b.plannedType != Building.Type.HOUSE ? "город (благоустройство)"
                : (b.plannedAgent >= 0 && b.plannedAgent < sim.agents.size() && sim.agents.get(b.plannedAgent).alive
                ? sim.agents.get(b.plannedAgent).name : "город (общественный дом)");
        boolean houseSite = b.plannedType == Building.Type.HOUSE;
        addMetric(list, IC_PERSON, houseSite ? "Заказчик" : "Заказ", forWhom, iconX, labelX, rightX, y, maxW); y -= 24f;
        addMetric(list, IC_COIN, "Ставка бригады", f2(params.kinds.builders.wagePerHour) + " М/ч", iconX, labelX, rightX, y, maxW); y -= 24f;
        addMetric(list, IC_CLOCK, "Смена", String.format(Locale.ROOT, "%d:00–%d:00", params.kinds.builders.openHour, params.kinds.builders.closeHour), iconX, labelX, rightX, y, maxW); y -= 24f;
        double cost = switch (b.plannedType) {
            case SHOP -> params.kinds.shop.cost;
            case SCHOOL -> params.kinds.school.cost;
            case HOSPITAL -> params.kinds.hospital.cost;
            case LAMP -> params.kinds.lamp.cost;
            case TREE -> params.kinds.tree.cost;
            default -> params.kinds.house.cost;
        };
        addMetric(list, IC_HOUSE_COIN, houseSite ? "Дом стоит" : "Смета", String.format(Locale.ROOT, "%.0f М", cost), iconX, labelX, rightX, y, maxW);
    }

    /** Facts of a street lamp or a planted tree: what it does for the neighbours and when it appeared. */
    private void addAmenityMetrics(Building b, float iconX, float labelX, float rightX, float maxW) {
        float y = sheetTop() - 96f;
        java.util.List<Metric> list = infoMetrics;
        int day = (int) (b.builtTick / Math.max(1, params.sim.ticksPerDay)) + 1;
        if (b.type == Building.Type.LAMP) {
            int homes = sim.homesNear(b.centerX(), b.centerY(), params.town.lampRadius);
            addMetric(list, IC_HOUSE, "Домов под светом", "" + homes, iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_SUN, "Радиус света", f1(params.town.lampRadius) + " кл.", iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_FLAME, "Меньше обиды", "−" + f2(params.town.lampGrievanceReliefPerDay()) + "/день", iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_SHIELD, "Прибавка доверия", "+" + f2(params.town.lampTrustPerDay()) + "/день", iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_CLOCK, "Установлен", "день " + day, iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_INFO, "Состояние", night > 0.3f ? "горит" : "днём выключен", iconX, labelX, rightX, y, maxW);
        } else {
            boolean grown = b.growth >= params.town.treeMatureGrowth;
            int homes = grown ? sim.homesNear(b.centerX(), b.centerY(), params.town.treeRadius) : 0;
            addMetric(list, IC_INFO, "Статус", treeStage(b), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_LEAF, "Рост", pct(b.growth * 100), iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_HOUSE, "Домов рядом", grown ? "" + homes : "пока нет", iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_FLAME, "Меньше обиды", grown ? "−" + f2(params.town.treeGrievanceReliefPerDay()) + "/день" : "—", iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_SHIELD, "Прибавка доверия", grown ? "+" + f2(params.town.treeTrustPerDay()) + "/день" : "—", iconX, labelX, rightX, y, maxW); y -= 24f;
            addMetric(list, IC_CLOCK, "Посажено", "день " + day, iconX, labelX, rightX, y, maxW); y -= 24f;
            boolean fullGrown = b.growth >= 0.95;
            addMetric(list, IC_CLOCK, "Станет взрослым", fullGrown ? "уже взрослое" : "через ~" + Math.max(1, (int) Math.ceil((0.95 - b.growth) * params.town.treeMatureDays)) + " дн.", iconX, labelX, rightX, y, maxW);
        }
    }

    private void drawInfoTitleAt(String title, float cardX, float top) {
        // header layout: [←] [→] colour dot, title ... (the grab handle hangs under the bottom edge, the badge on the tab row)
        float titleMax = Math.max(80f, CARD_W - 100f - 18f);
        float tx = cardX + 100f;
        fontName.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
        glyphs.setText(fontName, title);
        if (glyphs.width <= titleMax) {
            fontName.draw(batch, title, tx, top - 40f);
        } else {
            // long names: fall back to the slightly smaller bold body font instead of cutting the name
            glyphs.setText(fontBold, title);
            fontBold.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
            fontBold.draw(batch, fit(fontBold, title, titleMax), tx, top - 40.5f);
        }
    }

    /** Draws the rows built by {@link #buildPeopleRows}: household members, staff or brigade, with notes. */
    private void drawPeopleList(float x, float right, float y0, float step, float maxW) {
        if (infoListEmpty != null) {
            fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 1f);
            fontSmall.draw(batch, infoListEmpty, x, y0);
            return;
        }
        float y = y0;
        for (int i = 0; i < infoPeopleHits.size(); i++) {
            PersonHit r = infoPeopleHits.get(i);
            if (r.agentId >= 0) {
                boolean focus = r.agentId == infoFocusAgent;
                BitmapFont lf = focus ? fontMedium : font;
                if (focus) lf.setColor(PRIMARY[0], PRIMARY[1], PRIMARY[2], 1f);
                else lf.setColor(INK[0], INK[1], INK[2], 1f);
                listRow(r.left, r.detail, lf, x, right, y, maxW);
            } else {
                glyphs.setText(fontSmall, r.detail);
                float rw = glyphs.width;
                fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 1f);
                drawRight(fontSmall, r.detail, right, y);
                font.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 0.9f);
                font.draw(batch, fit(font, r.left, maxW - rw - 16f), x, y);
            }
            y -= step;
        }
        fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 1f);
        if (infoListNote != null) {
            fontSmall.draw(batch, infoListNote, x, y);
            y -= step;
        }
        if (infoListFoot != null) {
            fontSmall.draw(batch, fit(fontSmall, infoListFoot, maxW), x, y - 4f);
        }
    }

    private boolean staffOnDutySim(Org org) {
        for (Org.Slot sl : org.slots) {
            if (sl.workerId < 0) continue;
            Agent w = sim.agents.get(sl.workerId);
            if (w.alive && w.task.type == TaskType.WORK && w.task.orgId == org.id && w.task.phase == Task.DOING) return true;
        }
        return false;
    }

    private int countCitizens() {
        int n = 0;
        for (Agent a : sim.agents) if (a.alive && a.citizen) n++;
        return n;
    }

    private int countSchoolAge() {
        int n = 0;
        for (Agent a : sim.agents) {
            if (a.alive && a.age >= params.population.schoolAgeMin && a.age < params.population.workAge) n++;
        }
        return n;
    }

    /** Short name of a public work kind for the council lines ("Школа", "Фонарь"…). */
    private static String councilKindName(Building.Type kind) {
        if (kind == null) return "—";
        return switch (kind) {
            case SHOP -> "Лавка";
            case SCHOOL -> "Школа";
            case HOSPITAL -> "Больница";
            case LAMP -> "Фонарь";
            case TREE -> "Дерево";
            default -> "—";
        };
    }

    /** The last council order as shown in the town hall card: "Школа · день 151" or "пока нет". */
    private String councilLastDecision() {
        if (sim.lastCouncilKind == null) return "пока нет";
        return councilKindName(sim.lastCouncilKind) + " · день " + sim.lastCouncilDay;
    }

    /** Petitions waiting for the council: total and up to two largest kinds, e.g. "12 · школа 9, свет 3". */
    private String councilPetitionsSummary() {
        double total = sim.councilPetitionsTotal();
        if (total < 0.5) return "0";
        Building.Type[] kinds = {Building.Type.SCHOOL, Building.Type.LAMP, Building.Type.TREE, Building.Type.SHOP, Building.Type.HOSPITAL};
        String[] names = {"школа", "фонари", "деревья", "еда", "лечение"};
        int first = -1, second = -1;
        for (int i = 0; i < kinds.length; i++) {
            if (sim.councilPetition(kinds[i]) < 0.5) continue;
            if (first < 0 || sim.councilPetition(kinds[i]) > sim.councilPetition(kinds[first])) { second = first; first = i; }
            else if (second < 0 || sim.councilPetition(kinds[i]) > sim.councilPetition(kinds[second])) second = i;
        }
        StringBuilder sb = new StringBuilder("" + Math.round(total));
        if (first >= 0) sb.append(" · ").append(names[first]).append(" ").append(Math.round(sim.councilPetition(kinds[first])));
        if (second >= 0) sb.append(", ").append(names[second]).append(" ").append(Math.round(sim.councilPetition(kinds[second])));
        return sb.toString();
    }

    private String shortRole(Agent a) {
        if (a.sick) return "болеет";
        if (a.jobOrg >= 0 && a.jobSlot >= 0) {
            Org org = sim.orgs.get(a.jobOrg);
            if (a.jobSlot < org.slots.size()) return org.slots.get(a.jobSlot).role + " · " + placeName(org.type);
        }
        if (a.age < params.population.schoolAgeMin) return "малыш";
        if (a.age < params.population.workAge) return "школьник";
        if (a.age < params.population.adultAge) return "юноша";
        return a.citizen ? "без работы" : "неучтённый";
    }

    private void listRow(String left, String detail, BitmapFont leftFont, float x, float rightX, float y, float maxW) {
        fontSmall.setColor(INK_SOFT[0], INK_SOFT[1], INK_SOFT[2], 1f);
        glyphs.setText(fontSmall, detail);
        float rw = glyphs.width;
        drawRight(fontSmall, detail, rightX, y);
        leftFont.draw(batch, fit(leftFont, left, maxW - rw - 16f), x, y);
    }

    /** Short job description for the resident card: role, place and wage (details live in the workplace card). */
    private String jobShort(Agent a) {
        if (a.jobOrg < 0 || a.jobSlot < 0) return "без работы";
        Org org = sim.orgs.get(a.jobOrg);
        if (a.jobSlot >= org.slots.size()) return "—";
        Org.Slot sl = org.slots.get(a.jobSlot);
        return sl.role + " · " + placeName(org.type) + " · " + f2(sl.wagePerHour) + "/ч";
    }

    private String shiftShort(Agent a) {
        if (a.jobOrg < 0 || a.jobSlot < 0) return "—";
        Org org = sim.orgs.get(a.jobOrg);
        if (a.jobSlot >= org.slots.size()) return "—";
        Org.Slot sl = org.slots.get(a.jobSlot);
        return hhmm(sl.shiftStartTick) + "–" + hhmm(sl.shiftEndTick);
    }

    private static String signed2(double v) {
        if (Math.abs(v) < 0.005) return "0.00";
        return v > 0 ? "+" + f2(v) : "−" + f2(-v);
    }

    private static String chronotypeLabel(Agent a) {
        double r = a.rhythm();
        if (r <= -0.35) return "жаворонок";
        if (r >= 0.35) return "сова";
        return "средний";
    }

    /** Right-aligned text for the value column of list rows. */
    /** Draws a single line centred on the given x (using the shared glyph layout helper for its width). */
    private void drawCentered(BitmapFont f, String text, float cx, float y) {
        glyphs.setText(f, text);
        f.draw(batch, text, cx - glyphs.width * 0.5f, y);
    }

    private void drawRight(BitmapFont f, String text, float rightEdge, float y) {
        glyphs.setText(f, text);
        f.draw(batch, text, rightEdge - glyphs.width, y);
    }

    /** Shortens text with an ellipsis so it always fits the given width. */
    private String fit(BitmapFont f, String text, float maxW) {
        glyphs.setText(f, text);
        if (glyphs.width <= maxW) return text;
        int lo = 0, hi = text.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            glyphs.setText(f, text.substring(0, mid) + "…");
            if (glyphs.width <= maxW) lo = mid;
            else hi = mid - 1;
        }
        return text.substring(0, lo) + "…";
    }

    private static void buildingColor(Building b, float[] out) {
        switch (b.type) {
            case HOUSE -> { out[0] = 0.788f; out[1] = 0.510f; out[2] = 0.404f; }
            case FARM -> { out[0] = 0.906f; out[1] = 0.816f; out[2] = 0.596f; }
            case SHOP -> { out[0] = 0.560f; out[1] = 0.675f; out[2] = 0.820f; }
            case SCHOOL -> { out[0] = 0.941f; out[1] = 0.685f; out[2] = 0.400f; }
            case TOWN_HALL -> { out[0] = 0.843f; out[1] = 0.639f; out[2] = 0.545f; }
            case HOSPITAL -> { out[0] = 0.420f; out[1] = 0.600f; out[2] = 0.480f; }
            case CONSTRUCTION -> { out[0] = 0.780f; out[1] = 0.700f; out[2] = 0.550f; }
            case LAMP -> { out[0] = 0.93f; out[1] = 0.72f; out[2] = 0.32f; }
            case TREE -> { out[0] = 0.36f; out[1] = 0.55f; out[2] = 0.34f; }
        }
    }

    private static String ageWord(int age) {
        int m100 = age % 100, m10 = age % 10;
        if (m100 >= 11 && m100 <= 14) return "лет";
        if (m10 == 1) return "год";
        if (m10 >= 2 && m10 <= 4) return "года";
        return "лет";
    }

    /** Compact number with "к" / "млн": 10 000 -> "10к", 12 500 -> "12.5к", 1 200 000 -> "1.2 млн". */
    private static String compactMoney(double v) {
        double a = Math.abs(v);
        if (a < 1000.0) return money(v);
        String s = a < 1_000_000.0
                ? trimZeros(String.format(Locale.ROOT, "%.1f", v / 1000.0)) + "к"
                : trimZeros(String.format(Locale.ROOT, "%.2f", v / 1_000_000.0)) + " млн";
        return s;
    }

    private static String trimZeros(String s) {
        if (s.indexOf('.') >= 0) {
            s = s.replaceAll("0+$", "");
            if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static String f1(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }

    private int aliveCount() {
        int n = 0;
        for (Agent a : sim.agents) if (a.alive) n++;
        return n;
    }

    private static String f2(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private static String blameName(Blame b) {
        return switch (b) {
            case GOVERNMENT -> "власть";
            case RICH -> "богатые";
            case OUTSIDERS -> "чужаки";
            case SELF -> "сам/судьба";
        };
    }

    private String jobText(Agent a) {
        if (a.jobOrg < 0) return "без работы";
        Org org = sim.orgs.get(a.jobOrg);
        if (a.jobSlot < 0 || a.jobSlot >= org.slots.size()) return "—";
        Org.Slot sl = org.slots.get(a.jobSlot);
        return sl.role + " (" + placeName(org.type) + ", смена "
                + hhmm(sl.shiftStartTick) + "–" + hhmm(sl.shiftEndTick) + ", " + f2(sl.wagePerHour) + "/ч)";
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

    private static String hhmm(int tickOfDay) {
        return String.format(Locale.ROOT, "%02d:%02d", tickOfDay / 6, (tickOfDay % 6) * 10);
    }

    /** Compact hour for narrow tiles: 8:00 → "8", 14:30 → "14:30" (used by "8–14 ч"). */
    private static String shortHour(int tickOfDay) {
        int h = tickOfDay / 6, m = (tickOfDay % 6) * 10;
        return m == 0 ? "" + h : String.format(Locale.ROOT, "%d:%02d", h, m);
    }

    private String describeTask(Agent a) {
        Task t = a.task;
        boolean homeless = sim.households.get(a.householdId).homeBuilding < 0;
        return switch (t.type) {
            case SLEEP -> homeless
                    ? (t.phase == Task.DOING ? "спит на улице" : "устраивается на ночлег")
                    : (t.phase == Task.DOING ? "спит дома" : "идёт домой спать");
            case EAT -> homeless
                    ? (t.phase == Task.DOING ? "ест на улице" : "перекусывает на улице")
                    : (t.phase == Task.DOING ? "ест дома" : "идёт домой есть");
            case BUY -> {
                if (t.phase == Task.MOVING) yield "идёт в лавку";
                if (t.phase == Task.WAITING) yield "стоит в очереди (терпение " + t.patience + ")";
                if (t.phase == Task.IN_SERVICE) yield "его обслуживают";
                yield "в лавке";
            }
            case WORK -> {
                Org o = t.orgId >= 0 ? sim.orgs.get(t.orgId) : null;
                if (o == null) yield "работает";
                if (t.phase == Task.MOVING) yield "идёт на работу (" + placeName(o.type) + ")";
                if (!o.isOpen(sim.tickOfDay())) yield "на работе (до открытия)";
                yield switch (o.type) {
                    case SHOP -> "работает за кассой";
                    case FARM -> "работает на ферме";
                    case SCHOOL -> "учительствует в школе";
                    case ADMIN -> "служит в управе";
                    case HEALER -> "лечит больных в больнице";
                    case BUILDER -> "строит сруб на стройке";
                };
            }
            case FIND_JOB -> t.phase == Task.MOVING ? "идёт устраиваться на работу" : "устраивается на работу";
            case SCHOOL -> t.phase == Task.MOVING ? "идёт в школу" : (sim.tickOfDay() < sim.orgs.get(t.orgId).openTick ? "ждёт начала уроков" : "учится в школе");
            case REGISTER -> t.phase == Task.MOVING ? "идёт в управу регистрироваться" : "оформляет гражданство в управе";
            case HEAL -> t.phase == Task.MOVING ? "идёт в больницу" : "лечится у лекаря";
            case STROLL -> t.phase == Task.MOVING ? "идёт гулять по городку" : "гуляет по городку";
            case IDLE -> homeless ? "отдыхает на улице" : "отдыхает дома";
            default -> "…";
        };
    }

    private String statusOf(Agent a) {
        if (a.age < params.population.schoolAgeMin) return "малыш";
        if (a.age < params.population.workAge) return "школьник";
        if (a.age < params.population.adultAge) return "юноша (16–17)";
        return a.citizen ? "гражданин" : "неучтённый";
    }

    @Override
    public void dispose() {
        if (shapes != null) shapes.dispose();
        if (batch != null) batch.dispose();
        if (font != null) font.dispose();
        if (fontSmall != null) font.dispose();
        if (fontMedium != null && fontMedium != fontSmall) fontMedium.dispose();
        if (fontBold != null && fontBold != font) fontBold.dispose();
        if (fontValue != null && fontValue != font && fontValue != fontBold) fontValue.dispose();
        if (fontTitle != null && fontTitle != font && fontTitle != fontBold) fontTitle.dispose();
        if (fontName != null && fontName != fontTitle && fontName != fontBold && fontName != font) fontName.dispose();
    }
}
