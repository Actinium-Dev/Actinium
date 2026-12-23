package com.dhj.actinium.compat.mmce;

import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import net.coderbot.iris.layer.GbufferPrograms;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

import java.util.Collections;
import java.util.Map;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.*;

class MmceTranslucencyIntegrationTest extends GLStateManagerIntegrationFixture {
    private enum Group { DEFAULT, BLOOM, TRANSPARENT, BLOOM_TRANSPARENT }

    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @ParameterizedTest
    @EnumSource(Group.class)
    void onlyGlassUsesSourceAlphaInTheUnshadedWorld(Group group) {
        GLSMAttribStack.glPushAttrib(GL11.GL_COLOR_BUFFER_BIT);
        try {
            GLSMEnable.glDisable(GL11.GL_BLEND);
            GLSMEnable.glDisable(GL11.GL_ALPHA_TEST);
            GLSMBlend.glBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ZERO, GL11.GL_ONE);
            GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_LESS, 0.5f);
            Map<?, ?> buffers = Collections.emptyMap();
            int[] calls = {0};
            BiConsumer<Enum<?>, Map<?, ?>> draw = (type, received) -> {
                calls[0]++;
                assertSame(group, type);
                assertSame(buffers, received);
                boolean glass = group == Group.TRANSPARENT || group == Group.BLOOM_TRANSPARENT;
                assertState(glass);
            };
            assertSame(draw, MmceControllerRenderCompat.withShaderTranslucency(draw));
            MmceControllerRenderCompat.drawBatch(() ->
                MmceControllerRenderCompat.withShaderTranslucency(draw).accept(group, buffers), false);
            assertEquals(1, calls[0]);
            assertState(false);
            assertSame(draw, MmceControllerRenderCompat.withShaderTranslucency(draw));
        } finally {
            GLSMAttribStack.glPopAttrib();
        }
    }

    @Test
    void aFailedNestedDrawRestoresBothTheParentAndNativeBloom() {
        GLSMAttribStack.glPushAttrib(GL11.GL_COLOR_BUFFER_BIT);
        try {
            GLSMEnable.glEnable(GL11.GL_BLEND);
            GLSMEnable.glEnable(GL11.GL_ALPHA_TEST);
            GLSMBlend.glBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE);
            GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_LEQUAL, 0.25f);
            RuntimeException failure = new RuntimeException("draw failed");
            BiConsumer<Enum<?>, Map<?, ?>> draw = (group, buffers) -> {
                assertState(true);
                throw failure;
            };
            MmceControllerRenderCompat.drawBatch(() -> {
                assertSame(failure, assertThrows(RuntimeException.class, () ->
                    MmceControllerRenderCompat.drawBatch(() ->
                        MmceControllerRenderCompat.withShaderTranslucency(draw)
                            .accept(Group.BLOOM_TRANSPARENT, Collections.emptyMap()), false)));
                assertNotSame(draw, MmceControllerRenderCompat.withShaderTranslucency(draw));
                assertTrue(GL11.glIsEnabled(GL11.GL_BLEND));
                assertEquals(GL11.GL_ONE, GL11.glGetInteger(GL14.GL_BLEND_DST_RGB));
                assertTrue(GLSMEnable.glIsEnabled(GL11.GL_ALPHA_TEST));
                assertEquals(GL11.GL_LEQUAL, GLStateManager.glGetInteger(GL11.GL_ALPHA_TEST_FUNC));
                assertEquals(0.25f, GLStateManager.glGetFloat(GL11.GL_ALPHA_TEST_REF));
            }, false);
            assertSame(draw, MmceControllerRenderCompat.withShaderTranslucency(draw));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMAttribStack.glPopAttrib();
        }
    }

    @ParameterizedTest
    @EnumSource(Group.class)
    void nestedMainDrawCannotLoseOrOverrideTheShaderDeclaration(Group group) {
        Boolean saved = GbufferPrograms.getDeclaredTranslucency();
        RuntimeException failure = new RuntimeException("draw failed");
        boolean glass = group == Group.TRANSPARENT || group == Group.BLOOM_TRANSPARENT;
        try {
            for (Boolean initial : new Boolean[]{null, Boolean.FALSE, Boolean.TRUE}) {
                GbufferPrograms.setTranslucencyDeclaration(initial);
                MmceControllerRenderCompat.drawBatch(() -> {
                    assertSame(failure, assertThrows(RuntimeException.class, () ->
                        MmceControllerRenderCompat.drawBatch(() ->
                            MmceControllerRenderCompat.withShaderTranslucency((type, buffers) -> {
                                assertEquals(initial, GbufferPrograms.getDeclaredTranslucency());
                                throw failure;
                            }).accept(group, Collections.emptyMap()), false)));
                    assertEquals(initial, GbufferPrograms.getDeclaredTranslucency());
                    assertSame(failure, assertThrows(RuntimeException.class, () ->
                        MmceControllerRenderCompat.withShaderTranslucency((type, buffers) -> {
                            assertEquals(glass ? Boolean.TRUE : initial, GbufferPrograms.getDeclaredTranslucency());
                            throw failure;
                        }).accept(group, Collections.emptyMap())));
                    assertEquals(initial, GbufferPrograms.getDeclaredTranslucency());
                }, true);
                assertEquals(initial, GbufferPrograms.getDeclaredTranslucency());
            }
        } finally {
            GbufferPrograms.setTranslucencyDeclaration(saved);
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    private static void assertState(boolean glass) {
        assertEquals(glass, GL11.glIsEnabled(GL11.GL_BLEND));
        assertEquals(glass, GLSMEnable.glIsEnabled(GL11.GL_BLEND));
        assertEquals(glass, GLSMEnable.glIsEnabled(GL11.GL_ALPHA_TEST));
        assertEquals(glass ? GL11.GL_SRC_ALPHA : GL11.GL_ONE, GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB));
        assertEquals(glass ? GL11.GL_ONE_MINUS_SRC_ALPHA : GL11.GL_ZERO, GL11.glGetInteger(GL14.GL_BLEND_DST_RGB));
        assertEquals(glass ? GL11.GL_ONE : GL11.GL_ZERO, GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA));
        assertEquals(glass ? GL11.GL_ZERO : GL11.GL_ONE, GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA));
        assertEquals(glass ? GL11.GL_GREATER : GL11.GL_LESS, GLStateManager.glGetInteger(GL11.GL_ALPHA_TEST_FUNC));
        assertEquals(glass ? 0.0f : 0.5f, GLStateManager.glGetFloat(GL11.GL_ALPHA_TEST_REF));
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }
}
