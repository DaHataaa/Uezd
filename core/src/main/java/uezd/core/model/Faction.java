package uezd.core.model;

/**
 * A society (a camp of residents sharing the same core convictions). Three corners of the belief space compete:
 * tradition (tradition + order), equality (equality + a little order) and market (the opposite pole of equality).
 * Residents whose convictions fit none of the corners well enough stay unaffiliated.
 */
public enum Faction {
    NONE("Непримкнувшие"),
    TRADITION("Традиция"),
    EQUALITY("Равенство"),
    MARKET("Рынок");

    public final String label;

    Faction(String label) {
        this.label = label;
    }
}
