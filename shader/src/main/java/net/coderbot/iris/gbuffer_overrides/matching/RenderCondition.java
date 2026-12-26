package net.coderbot.iris.gbuffer_overrides.matching;

public enum RenderCondition {
	DEFAULT,
	SKY,
	TERRAIN_OPAQUE,
	TERRAIN_TRANSLUCENT,
	CLOUDS,
	DESTROY,
	BLOCK_ENTITIES,
	BLOCK_ENTITIES_TRANSLUCENT,
	BEACON_BEAM,
	ENTITIES,
	ENTITIES_TRANSLUCENT,
	PARTICLES,
	PARTICLES_TRANSLUCENT,
	GLINT,
	ENTITY_EYES,
	HAND_OPAQUE,
	HAND_TRANSLUCENT,
	RAIN_SNOW,
	WORLD_BORDER,
	SHADOW_ENTITIES,
	SHADOW_LIGHTNING,
	SHADOW_BLOCK,
	SHADOW_TRANSLUCENT,
	SHADOW;

	public boolean isShadow() {
		return switch (this) {
			case SHADOW, SHADOW_ENTITIES, SHADOW_LIGHTNING, SHADOW_BLOCK, SHADOW_TRANSLUCENT -> true;
			default -> false;
		};
	}

    /**
     * Shared declaration-order values; callers must not modify this array.
     */
    public static final RenderCondition[] VALUES = values();
}
