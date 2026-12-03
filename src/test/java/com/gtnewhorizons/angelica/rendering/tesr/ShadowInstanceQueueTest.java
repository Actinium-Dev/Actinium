package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.compat.mojang.RenderLayer;
import net.coderbot.batchedentityrendering.impl.AngelicaBufferSource;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShadowInstanceQueueTest {
    @Test
    void acceptsMixedProjectedAndLegacyInputsAndClearsTheirSegmentState() {
        final AngelicaBufferSource source = new AngelicaBufferSource();
        final RenderLayer layer = RetainedTesrTestSupport.testLayer();
        final ShadowInstanceStream writer = new ShadowInstanceStream(source, layer);
        writer.begin(new Matrix4f(), 0x00F000A0, 19L, 0, true);
        writer.projection(0.5F, 0.25F, -0.125F, 0.5F, 0.75F, 0.25F, 0.5F, 0.75F);
        writer.receiver(-0.5F, 0F, -0.5F, 0.5F, 0.5F, 0F, 1F);
        writer.quad(-1, 0, -1, 1, 1, 0, 0, 1, 1, 0x80FFFFFF);
        writer.receiver(-0.25F, 0F, -0.25F, 0.75F, 0.75F, 0F, 0.5F);
        assertTrue(writer.projectsReceivers());
        assertEquals(3, writer.size());
        assertTrue(source.hasPendingLayers());
        writer.clear();
        writer.begin(new Matrix4f(), 0, 0L, 0);
        assertFalse(writer.projectsReceivers());
        assertEquals(0, writer.size());
    }

    @Test
    void schedulesAHookOnlyLayerAndExpiresItsGeometryAtTheNextSegment() {
        final AngelicaBufferSource source = new AngelicaBufferSource();
        final RetainedTesrGroups groups = new RetainedTesrGroups(source);
        final RenderLayer layer = RetainedTesrTestSupport.testLayer();
        groups.beginPass(new Matrix4f(), 0D, 0D, 0D);
        final ShadowInstanceWriter writer = groups.beginShadowInstances(layer, new Matrix4f(), 0, 0L, 0);
        assertFalse(groups.hasDraws(layer));
        assertFalse(source.hasPendingLayers());

        for (int i = 0; i < 73; i++) {
            writer.quad(i, 0F, -1F, i + 1F, 1F, 0F, 0F, 1F, 1F, 0x80FFFFFF);
        }

        assertEquals(73, writer.size());
        assertTrue(source.isEmpty());
        assertTrue(source.hasPendingLayers());
        assertTrue(groups.hasDraws(layer));
        groups.continuePass(new Matrix4f(), 0D, 0D, 0D, null, null);
        assertEquals(0, writer.size());
        assertFalse(groups.hasDraws(layer));
        groups.clear();
    }
}
