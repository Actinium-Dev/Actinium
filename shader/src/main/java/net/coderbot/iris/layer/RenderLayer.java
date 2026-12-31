package net.coderbot.iris.layer;

import net.coderbot.iris.Iris;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.gbuffer_overrides.matching.RenderCondition;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.irisshaders.iris.api.v0.IrisProgram;
import net.irisshaders.iris.api.v0.IrisShadowProgram;

/** A mod-owned 1.12.2 draw layer with independent world and shadow programs. */
public final class RenderLayer {
    private final String name;
    private final RenderCondition terrain;
    private Binding main;
    private Binding shadow;

    private RenderLayer(String name, RenderCondition terrain) {
        this.name = name;
        this.terrain = terrain;
    }

    public static RenderLayer solid() {
        return new RenderLayer("solid", RenderCondition.TERRAIN_SOLID);
    }

    public static RenderLayer cutout() {
        return new RenderLayer("cutout", RenderCondition.TERRAIN_CUTOUT);
    }

    public static RenderLayer translucent() {
        return new RenderLayer("translucent", RenderCondition.TERRAIN_TRANSLUCENT);
    }

    public void assign(IrisProgram program) {
        if (main != null) throw new IllegalStateException("World shader already assigned to " + name);
        RenderCondition condition = switch (program) {
            // The line draw hook supplies the expanded line program for GL_LINES and GL_LINE_STRIP.
            case BASIC, TEXTURED, LINES -> RenderCondition.DEFAULT;
            case TERRAIN -> terrain;
            case TERRAIN_SOLID -> RenderCondition.TERRAIN_SOLID;
            case TERRAIN_CUTOUT -> RenderCondition.TERRAIN_CUTOUT;
            case TRANSLUCENT -> RenderCondition.TERRAIN_TRANSLUCENT;
            case SKY_BASIC, SKY_TEXTURED -> RenderCondition.SKY;
            case ARMOR_GLINT -> RenderCondition.GLINT;
            case ENTITIES -> RenderCondition.ENTITIES;
            case ENTITIES_TRANSLUCENT -> RenderCondition.ENTITIES_TRANSLUCENT;
            case CLOUDS -> RenderCondition.CLOUDS;
            case BLOCK -> RenderCondition.BLOCK_ENTITIES;
            case BLOCK_TRANSLUCENT -> RenderCondition.BLOCK_ENTITIES_TRANSLUCENT;
            case HAND -> RenderCondition.HAND_OPAQUE;
            case HAND_TRANSLUCENT -> RenderCondition.HAND_TRANSLUCENT;
            case PARTICLES -> RenderCondition.PARTICLES;
            case PARTICLES_TRANSLUCENT -> RenderCondition.PARTICLES_TRANSLUCENT;
            case EMISSIVE_ENTITIES -> RenderCondition.ENTITY_EYES;
            case BEACON_BEAM -> RenderCondition.BEACON_BEAM;
        };
        InputAvailability inputs = switch (program) {
            case BASIC, SKY_BASIC, LINES -> InputAvailability.of(false, false);
            case TEXTURED, SKY_TEXTURED, ARMOR_GLINT, EMISSIVE_ENTITIES, CLOUDS -> InputAvailability.of(true, false);
            default -> InputAvailability.of(true, true);
        };
        main = new Binding(condition, inputs);
    }

    public void assignShadow(IrisShadowProgram program) {
        if (shadow != null) throw new IllegalStateException("Shadow shader already assigned to " + name);
        shadow = new Binding(switch (program) {
            case SHADOW -> RenderCondition.SHADOW;
            case SHADOW_TERRAIN_CUTOUT -> RenderCondition.SHADOW_CUTOUT;
            case SHADOW_TRANSLUCENT -> RenderCondition.SHADOW_TRANSLUCENT;
            case SHADOW_ENTITIES -> RenderCondition.SHADOW_ENTITIES;
            case SHADOW_LIGHTNING -> RenderCondition.SHADOW_LIGHTNING;
            case SHADOW_BLOCK -> RenderCondition.SHADOW_BLOCK;
        }, InputAvailability.of(true, true));
    }

    public Binding binding(boolean shadowPass) {
        return shadowPass ? shadow : main;
    }

    /** Submit geometry synchronously so deferred batches are flushed before the caller's pass resumes. */
    public void draw(Runnable geometry) {
        var manager = Iris.getPipelineManagerNullable();
        if (manager != null && manager.getPipelineNullable() instanceof DeferredWorldRenderingPipeline pipeline) {
            pipeline.drawLayer(this, geometry);
        } else {
            geometry.run();
        }
    }

    public record Binding(RenderCondition condition, InputAvailability inputs) {}

    @Override
    public String toString() {
        return name;
    }
}
