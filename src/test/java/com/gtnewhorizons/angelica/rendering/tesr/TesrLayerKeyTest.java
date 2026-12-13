package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import com.gtnewhorizons.angelica.api.tesr.TesrShader;
import com.gtnewhorizons.angelica.api.tesr.TesrShaders;
import com.gtnewhorizons.angelica.compat.mojang.RenderLayer;
import com.gtnewhorizons.angelica.shadercompat.ShaderGlint;
import net.coderbot.iris.gbuffer_overrides.matching.SpecialCondition;
import net.coderbot.iris.layer.PassOverride;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;

import static com.gtnewhorizons.angelica.api.tesr.TesrMaterial.AlphaBlend.SOURCE_OVER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

class TesrLayerKeyTest {

    private static final ResourceLocation TEX = new ResourceLocation("angelica", "textures/test.png");
    private static final TesrShader SHADER = TesrShaders.register("test:layer_key", () -> {}, () -> {});
    private static final TesrMaterial.SpecialRender NONE = TesrMaterial.SpecialRender.NONE;
    private static final PassOverride NO_PASS = PassOverride.NONE;
    private static final PassOverride EYES = PassOverride.of(SpecialCondition.ENTITY_EYES, null, null);
    private static final PassOverride TRANSLUCENT = PassOverride.of(null, Boolean.TRUE, null);

    @Test
    void modelLayersFollowTextureAndLightingAcrossRepeatedHitsAndEvictions() {
        final ResourceLocation[] textures = new ResourceLocation[12];
        final boolean[] lighting = {true, true, false, true};
        for (int i = 0; i < textures.length; i++) textures[i] = new ResourceLocation("test", "skin/" + i);
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < textures.length; i++) {
                final ResourceLocation texture = textures[pass == 0 ? i : textures.length - 1 - i];
                for (boolean lit : lighting) {
                    final RenderLayer expected = RenderLayer.tesr(texture, EntityMaterials.SOLID, NO_PASS,
                        0, 0, ShaderGlint.NO_TINT, DrawState.DISABLED, lit, true);
                    assertSame(expected, ModelPartBatcher.INSTANCE.layerFor(texture, EntityMaterials.SOLID, NO_PASS,
                        0, 0, ShaderGlint.NO_TINT, DrawState.DISABLED, lit, true, false));
                }
            }
        }
    }

    @Test
    void scratchProbeMatchesCopiedKey() {
        final TesrBatchRenderer.LayerKey scratch = new TesrBatchRenderer.LayerKey().set(TEX, TesrMaterial.Transparency.TRANSLUCENT, SOURCE_OVER, true, false, true, false, 0.1f, true, TesrMaterial.SpecialRender.GLINT, SHADER, false, EYES, 1.0f, 2.0f, DrawState.CULL_FRONT, true, false);
        final TesrBatchRenderer.LayerKey stored = scratch.copy();
        assertNotSame(scratch, stored);
        assertEquals(scratch, stored);
        assertEquals(scratch.hashCode(), stored.hashCode());

        scratch.set(TEX, TesrMaterial.Transparency.TRANSLUCENT, SOURCE_OVER, true, false, true, false, 0.1f, true, TesrMaterial.SpecialRender.GLINT, SHADER, false, EYES, 1.0f, 2.0f, DrawState.CULL_FRONT, true, false);
        assertEquals(stored, scratch, "re-set scratch still matches stored copy");
        scratch.alphaBlend = TesrMaterial.AlphaBlend.MATCH_RGB;
        assertNotEquals(stored, scratch, "the alpha factors change the render target contents");
    }

    @Test
    void fieldChangesBreakEquality() {
        final TesrBatchRenderer.LayerKey base = new TesrBatchRenderer.LayerKey().set(TEX, TesrMaterial.Transparency.OPAQUE, SOURCE_OVER, false, false, false, false, 0f, false, NONE, null, false, NO_PASS, 0.0f, 0.0f, DrawState.DISABLED, false, true);
        final TesrBatchRenderer.LayerKey other = base.copy();

        other.set(null, TesrMaterial.Transparency.OPAQUE, SOURCE_OVER, false, false, false, false, 0f, false, NONE, null, false, NO_PASS, 0.0f, 0.0f, DrawState.DISABLED, false, true);
        assertNotEquals(base, other);
        other.set(TEX, TesrMaterial.Transparency.TRANSLUCENT, SOURCE_OVER, false, false, false, false, 0f, false, NONE, null, false, NO_PASS, 0.0f, 0.0f, DrawState.DISABLED, false, true);
        assertNotEquals(base, other);
        other.set(TEX, TesrMaterial.Transparency.OPAQUE, SOURCE_OVER, false, false, false, false, 0.5f, false, NONE, null, false, NO_PASS, 0.0f, 0.0f, DrawState.DISABLED, false, true);
        assertNotEquals(base, other);
        other.set(TEX, TesrMaterial.Transparency.OPAQUE, SOURCE_OVER, false, false, false, true, 0f, false, NONE, null, false, NO_PASS, 0.0f, 0.0f, DrawState.DISABLED, false, true);
        assertNotEquals(base, other);
        other.set(TEX, TesrMaterial.Transparency.OPAQUE, SOURCE_OVER, false, false, false, false, 0f, false, TesrMaterial.SpecialRender.GLINT, null, false, NO_PASS, 0.0f, 0.0f, DrawState.DISABLED, false, true);
        assertNotEquals(base, other);
        other.set(TEX, TesrMaterial.Transparency.OPAQUE, SOURCE_OVER, false, false, false, false, 0f, false, NONE, SHADER, false, NO_PASS, 0.0f, 0.0f, DrawState.DISABLED, false, true);
        assertNotEquals(base, other);
        other.set(TEX, TesrMaterial.Transparency.OPAQUE, SOURCE_OVER, false, false, false, false, 0f, false, NONE, null, true, NO_PASS, 0.0f, 0.0f, DrawState.DISABLED, false, true);
        assertNotEquals(base, other);
        other.set(TEX, TesrMaterial.Transparency.OPAQUE, SOURCE_OVER, false, false, false, false, 0f, false, NONE, null, false, NO_PASS, 0.0f, 0.0f, DrawState.CULL_FRONT, false, true);
        assertNotEquals(base, other);
        other.set(TEX, TesrMaterial.Transparency.OPAQUE, SOURCE_OVER, false, false, false, false, 0f, false, NONE, null, false, NO_PASS, 0.0f, 0.0f, DrawState.DISABLED, true, true);
        assertNotEquals(base, other);
        other.set(TEX, TesrMaterial.Transparency.OPAQUE, SOURCE_OVER, false, false, false, false, 0f, false, NONE, null, false, NO_PASS, 0.0f, 0.0f, DrawState.DISABLED, false, false);
        assertNotEquals(base, other);

        other.set(TEX, TesrMaterial.Transparency.OPAQUE, SOURCE_OVER, true, false, false, false, 0f, false, NONE, null, false, NO_PASS, 0.0f, 0.0f, DrawState.DISABLED, false, true);
        assertNotEquals(base, other);
        other.set(TEX, TesrMaterial.Transparency.OPAQUE, SOURCE_OVER, false, true, false, false, 0f, false, NONE, null, false, NO_PASS, 0.0f, 0.0f, DrawState.DISABLED, false, true);
        assertNotEquals(base, other);
        other.set(TEX, TesrMaterial.Transparency.OPAQUE, SOURCE_OVER, false, false, true, false, 0f, false, NONE, null, false, NO_PASS, 0.0f, 0.0f, DrawState.DISABLED, false, true);
        assertNotEquals(base, other);
        other.set(TEX, TesrMaterial.Transparency.OPAQUE, SOURCE_OVER, false, false, false, false, 0f, true, NONE, null, false, NO_PASS, 0.0f, 0.0f, DrawState.DISABLED, false, true);
        assertNotEquals(base, other);
        other.set(TEX, TesrMaterial.Transparency.OPAQUE, SOURCE_OVER, false, false, false, false, 0f, false, NONE, null, false, EYES, 0.0f, 0.0f, DrawState.DISABLED, false, true);
        assertNotEquals(base, other);
        other.set(TEX, TesrMaterial.Transparency.OPAQUE, SOURCE_OVER, false, false, false, false, 0f, false, NONE, null, false, TRANSLUCENT, 0.0f, 0.0f, DrawState.DISABLED, false, true);
        assertNotEquals(base, other);
        other.set(TEX, TesrMaterial.Transparency.OPAQUE, SOURCE_OVER, false, false, false, false, 0f, false, NONE, null, false, NO_PASS, -1.0f, -1.0f, DrawState.DISABLED, false, true);
        assertNotEquals(base, other);

        other.set(TEX, TesrMaterial.Transparency.OPAQUE, SOURCE_OVER, false, false, false, false, 0f, false, NONE, null, false, NO_PASS, 0.0f, 0.0f, DrawState.DISABLED, false, true);
        assertEquals(base, other);
    }

    @Test
    void passOverridesAreInterned() {
        assertSame(EYES, PassOverride.of(SpecialCondition.ENTITY_EYES, null, null));
        assertSame(TRANSLUCENT, PassOverride.of(null, Boolean.TRUE, null));
        assertSame(PassOverride.NONE, PassOverride.of(null, null, null));
        assertNotSame(PassOverride.of(null, Boolean.TRUE, null), PassOverride.of(null, Boolean.FALSE, null));
    }
}
