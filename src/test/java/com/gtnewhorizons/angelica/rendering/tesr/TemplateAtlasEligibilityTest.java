package com.gtnewhorizons.angelica.rendering.tesr;

import org.junit.jupiter.api.Test;

import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.NORMAL_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.TEX_X_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.TEX_Y_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.VERTEX_SIZE;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TemplateAtlasEligibilityTest {
    @Test
    void everySourceUvMustBeFiniteAndInsideTheOriginalTexture() {
        for (float outside : new float[] {-Float.MIN_VALUE, 1.0001F, Float.NaN, Float.POSITIVE_INFINITY}) {
            final int[] data = quad();
            data[3 * VERTEX_SIZE + TEX_Y_INDEX] = Float.floatToRawIntBits(outside);
            assertFalse(new TemplateBuffer(data, 4, 7).atlasUvCompatible);
        }
        assertTrue(new TemplateBuffer(quad(), 4, 7).atlasUvCompatible);
        assertFalse(new TemplateBuffer(new int[0], 0, 4).atlasUvCompatible);
    }

    @Test
    void cardinalReuseRequiresARecurrenceAfterADifferentNormal() {
        for (int axis : new int[] {0x00007F, 0x000081, 0x007F00, 0x008100, 0x7F0000, 0x810000}) {
            final TemplateBuffer adjacent = template(axis, axis | 0xFF000000, axis);
            assertFalse(adjacent.reuseCardinalNormals);
            assertTrue(adjacent.atlasUvCompatible);
            final TemplateBuffer repeated = template(axis, axis, 0x5A27D3, axis);
            assertTrue(repeated.reuseCardinalNormals);
            assertTrue(repeated.atlasUvCompatible);
        }
        assertFalse(template(0x5A27D3, 0x007F00, 0x5A27D3).reuseCardinalNormals);
        assertFalse(template(0x000080, 0x007F00, 0x000080).reuseCardinalNormals);
        assertFalse(new TemplateBuffer(new int[0], 0, 4).reuseCardinalNormals);
    }

    @Test
    void uvRejectionAndNormalReuseAreResolvedIndependently() {
        for (int outsideVertex : new int[] {0, 3}) {
            final int[] data = template(0x00007F, 0x007F00, 0x00007F, 0x7F0000).data;
            data[outsideVertex * VERTEX_SIZE + TEX_Y_INDEX] = Float.floatToRawIntBits(Float.NaN);
            final TemplateBuffer template = new TemplateBuffer(data, 4, 7);
            assertFalse(template.atlasUvCompatible);
            assertTrue(template.reuseCardinalNormals);
        }
    }

    private static TemplateBuffer template(int... normals) {
        final int[] data = new int[normals.length * VERTEX_SIZE];
        for (int i = 0; i < normals.length; i++) data[i * VERTEX_SIZE + NORMAL_INDEX] = normals[i];
        return new TemplateBuffer(data, normals.length, 0);
    }

    private static int[] quad() {
        final int[] data = new int[4 * VERTEX_SIZE];
        for (int i = 0; i < 4; i++) {
            data[i * VERTEX_SIZE + TEX_X_INDEX] = Float.floatToRawIntBits(i < 2 ? 0 : 1);
            data[i * VERTEX_SIZE + TEX_Y_INDEX] = Float.floatToRawIntBits(i % 2 == 0 ? 0 : 1);
        }
        return data;
    }
}
