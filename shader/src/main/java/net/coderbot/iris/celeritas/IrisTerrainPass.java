package net.coderbot.iris.celeritas;

import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import net.coderbot.iris.gbuffer_overrides.matching.RenderCondition;
import net.coderbot.iris.shaderpack.loading.ProgramId;

public enum IrisTerrainPass {
    SHADOW(ProgramId.ShadowSolid, RenderCondition.SHADOW_SOLID),
    SHADOW_CUTOUT(ProgramId.ShadowCutout, RenderCondition.SHADOW_CUTOUT),
    SHADOW_TRANSLUCENT(ProgramId.ShadowWater, RenderCondition.SHADOW_TRANSLUCENT),
    GBUFFER_SOLID(ProgramId.TerrainSolid, RenderCondition.TERRAIN_SOLID),
    GBUFFER_CUTOUT(ProgramId.TerrainCutout, RenderCondition.TERRAIN_CUTOUT),
    GBUFFER_TRANSLUCENT(ProgramId.Water, RenderCondition.TERRAIN_TRANSLUCENT);

    public static final IrisTerrainPass[] VALUES = values();

    private final ProgramId program;
    private final RenderCondition condition;

    IrisTerrainPass(ProgramId program, RenderCondition condition) {
        this.program = program;
        this.condition = condition;
    }

    public ProgramId program() {
        return program;
    }

    public RenderCondition condition() {
        return condition;
    }

    public String getName() {
        return program.getSourceName();
    }

    public boolean isShadow() {
        return condition.isShadow();
    }

    /** Shared fallback shaders must not discard opaque terrain by atlas alpha. */
    boolean usesOpaqueAlpha(String sourceName) {
        return (this == GBUFFER_SOLID || this == SHADOW) && !getName().equals(sourceName);
    }

    public TerrainRenderPass toTerrainPass(RenderPassConfiguration<?> config) {
        return switch (this) {
            case SHADOW, GBUFFER_SOLID -> config.defaultSolidMaterial().pass;
            case SHADOW_CUTOUT, GBUFFER_CUTOUT -> config.defaultCutoutMippedMaterial().pass;
            case SHADOW_TRANSLUCENT, GBUFFER_TRANSLUCENT -> config.defaultTranslucentMaterial().pass;
        };
    }

    public static IrisTerrainPass fromTerrainPass(TerrainRenderPass pass, boolean isShadow) {
        return switch (pass.semantic()) {
            case WATER, TRANSLUCENT -> isShadow ? SHADOW_TRANSLUCENT : GBUFFER_TRANSLUCENT;
            case CUTOUT -> isShadow ? SHADOW_CUTOUT : GBUFFER_CUTOUT;
            case SOLID -> isShadow ? SHADOW : GBUFFER_SOLID;
        };
    }
}
