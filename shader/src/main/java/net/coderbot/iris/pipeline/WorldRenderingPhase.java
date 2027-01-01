package net.coderbot.iris.pipeline;

import net.minecraft.util.BlockRenderLayer;
import org.jetbrains.annotations.Nullable;

public enum WorldRenderingPhase {
	NONE,
	SKY,
	SUNSET,
	CUSTOM_SKY, // Unused, just here to match OptiFine ordinals
	SUN,
	MOON,
	STARS,
	VOID,
	TERRAIN_SOLID,
	TERRAIN_CUTOUT_MIPPED,
	TERRAIN_CUTOUT,
	ENTITIES,
	BLOCK_ENTITIES,
	DESTROY,
	OUTLINE,
	DEBUG,
	HAND_SOLID,
	TERRAIN_TRANSLUCENT,
	TRIPWIRE,
	PARTICLES,
	CLOUDS,
	RAIN_SNOW,
	WORLD_BORDER,
	HAND_TRANSLUCENT;

    /**
     * Shared declaration-order values; callers must not modify this array.
     */
    public static final WorldRenderingPhase[] VALUES = values();

    public static WorldRenderingPhase forTerrainLayer(BlockRenderLayer layer) {
        return switch (layer) {
            case SOLID -> TERRAIN_SOLID;
            case CUTOUT_MIPPED -> TERRAIN_CUTOUT_MIPPED;
            case CUTOUT -> TERRAIN_CUTOUT;
            case TRANSLUCENT -> TERRAIN_TRANSLUCENT;
        };
    }

    /** The pack directive affects only the solid chunk group and the visible entity list. */
    public boolean shouldSkip(@Nullable WorldRenderingPipeline pipeline, boolean shadowPass) {
        if (shadowPass || pipeline == null || !pipeline.skipAllRendering()) return false;
        return switch (this) {
            case TERRAIN_SOLID, TERRAIN_CUTOUT_MIPPED, TERRAIN_CUTOUT, ENTITIES -> true;
            default -> false;
        };
    }

}
