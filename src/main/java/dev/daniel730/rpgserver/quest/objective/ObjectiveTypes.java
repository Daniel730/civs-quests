package dev.daniel730.rpgserver.quest.objective;

public final class ObjectiveTypes {

    public static final String BUILD_REGION = "build_region";
    public static final String SKILL_LEVEL = "skill_level";
    public static final String KILL_MOB = "kill_mob";
    public static final String MINE_BLOCK = "mine_block";
    public static final String EARN_MONEY = "earn_money";
    public static final String BALANCE_MIN = "balance_min";
    public static final String SHOP_BUY = "shop_buy";
    public static final String SHOP_SELL = "shop_sell";
    public static final String SHOP_REVENUE = "shop_revenue";
    public static final String CIVS_SKILL_XP = "civs_skill_xp";
    public static final String CIVS_SKILL_LEVEL = "civs_skill_level";
    public static final String AUCTION_LIST = "auction_list";
    public static final String AUCTION_BUY = "auction_buy";
    public static final String CAST_SPELL = "cast_spell";
    public static final String VEIN_MINE = "vein_mine";
    public static final String JOIN_TOWN = "join_town";
    public static final String CUSTOM_MOB_KILL = "custom_mob_kill";
    public static final String OPEN_HUB = "open_hub";
    public static final String DISCOVER_POI = "discover_poi";
    public static final String DISCOVER_BIOME = "discover_biome";
    public static final String ENTER_COMBAT = "enter_combat";
    /** Monsters of the dangerous zones; {@code zone}: a zone's id, "elite", or none for any. */
    public static final String ZONE_KILL = "zone_kill";
    /** Helped to finish something of the living world; {@code event}: horde, boss, meteor, treasure or conquest. */
    public static final String WORLD_EVENT = "world_event";
    /** Belongs to a town that grew to this type or beyond it. */
    public static final String TOWN_TYPE = "town_type";
    /** Helped with a stage of a great building, or had a ready-made one built. */
    public static final String OBRA_STAGE = "obra_stage";

    private ObjectiveTypes() {
    }
}
