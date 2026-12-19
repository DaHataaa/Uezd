package uezd.core.model;

/** Daily weather. The order is used as index in nature probability and effect arrays. */
public enum Weather {
    CLEAR("ясно"),
    CLOUDY("облачно"),
    RAIN("дождь"),
    STORM("гроза"),
    DROUGHT("засуха"),
    SNOW("снег"),
    FROST("мороз");

    public final String label;

    Weather(String label) {
        this.label = label;
    }
}
