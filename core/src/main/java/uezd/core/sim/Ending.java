package uezd.core.sim;

/**
 * How the story of a town ended (classified from the chronicle of the run). A run no longer ends simply with
 * "people lived" or "everybody died": a town can prosper, stagnate under its merchants, split into two societies,
 * slide into civil strife, live through a revolt that won concessions (or was drowned in blood), or empty out.
 */
public enum Ending {
    PROSPERITY("prosperity", "Процветание"),
    STAGNATION("stagnation", "Тихий застой"),
    OLIGARCHY("oligarchy", "Купцы у власти"),
    SPLIT("split", "Раскол"),
    CIVIL_WAR("civil_war", "Междоусобица"),
    RIOT_REFORMS("reforms", "Бунт и уступки"),
    RIOT_SUPPRESSED("suppressed", "Кровавый бунт"),
    DEPOPULATION("depopulation", "Запустение"),
    EXTINCTION("extinction", "Вымирание");

    public final String id;
    public final String label;

    Ending(String id, String label) {
        this.id = id;
        this.label = label;
    }
}
