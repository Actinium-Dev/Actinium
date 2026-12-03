package net.coderbot.iris.parsing;

public enum BiomeCategories {
	NONE,
	TAIGA,
	EXTREME_HILLS,
	JUNGLE,
	MESA,
	PLAINS,
	SAVANNA,
	ICY,
	THE_END,
	BEACH,
	FOREST,
	OCEAN,
	DESERT,
	RIVER,
	SWAMP,
	MUSHROOM,
	NETHER,

	// TODO: This is in Optifine, but undocumented...
	MOUNTAIN,
    UNDERGROUND;

    /**
     * Shared declaration-order values; callers must not modify this array.
     */
    public static final BiomeCategories[] VALUES = values();
}
