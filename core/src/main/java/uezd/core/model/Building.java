package uezd.core.model;

import uezd.core.Params;

public final class Building {
    public enum Type { HOUSE, FARM, SHOP, SCHOOL, TOWN_HALL, HOSPITAL, CONSTRUCTION, LAMP, TREE }

    public final int id;
    /** CONSTRUCTION turns into plannedType when the builders finish (a house, a shop, a school, a lamp, a tree...). */
    public Type type;
    public final int x;
    public final int y;
    /** For houses: household living here. */
    public int householdId = -1;
    /** For farms/shops/schools/town hall/construction sites: linked organization. */
    public int orgId = -1;
    /** CONSTRUCTION: progress 0..1. */
    public double progress = 0.0;
    /** CONSTRUCTION: what will stand here once the builders finish. */
    public Type plannedType = Type.HOUSE;
    /** CONSTRUCTION: grown-up child who will move into a house commissioned by the family (-1 = municipal house). */
    public int plannedAgent = -1;
    /** CONSTRUCTION: household that pays for a private firm (shop, farm); -1 for municipal works. */
    public int plannedOwnerHouseholdId = -1;
    /** TREE: growth 0 (sapling) .. 1 (mature). */
    public double growth = 1.0;
    /** Tick when the building was completed (lamps, trees, houses, civic buildings). */
    public long builtTick = 0;

    /** Builder-hours needed to finish the construction site (by its planned type). */
    public double workHours(Params p) {
        return switch (plannedType) {
            case FARM -> p.enterprise.farmWorkHours;
            case SHOP -> p.kinds.shop.workHours;
            case SCHOOL -> p.kinds.school.workHours;
            case HOSPITAL -> p.kinds.hospital.workHours;
            case LAMP -> p.kinds.lamp.workHours;
            case TREE -> p.kinds.tree.workHours;
            default -> p.kinds.house.workHours;
        };
    }

    public Building(int id, Type type, int x, int y) {
        this.id = id;
        this.type = type;
        this.x = x;
        this.y = y;
    }

    public double centerX() {
        return x + 0.5;
    }

    public double centerY() {
        return y + 0.5;
    }
}
