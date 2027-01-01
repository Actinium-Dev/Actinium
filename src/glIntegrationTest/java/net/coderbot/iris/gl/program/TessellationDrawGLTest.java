package net.coderbot.iris.gl.program;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.TessellationState;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.TransformPatcher;
import net.coderbot.iris.pipeline.transform.TransformTestSupport;
import net.coderbot.iris.postprocess.FullScreenQuadRenderer;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL40;

import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class TessellationDrawGLTest extends GLStateManagerIntegrationFixture.WithDisplay {
    private static final String VERTEX = """
        #version 400 core
        uniform bool stripOrder;
        void main() {
            const vec2 corners[4] = vec2[4](vec2(-1,-1), vec2(1,-1), vec2(1,1), vec2(-1,1));
            int i = gl_VertexID;
            gl_Position = vec4(corners[stripOrder && i >= 2 ? 5 - i : i], 0, 1);
        }
        """;
    private static final String CONTROL = """
        #version 400 core
        layout(vertices=3) out;
        void main() {
            gl_out[gl_InvocationID].gl_Position = gl_in[gl_InvocationID].gl_Position;
            if (gl_InvocationID == 0) {
                gl_TessLevelOuter[0] = gl_TessLevelOuter[1] = gl_TessLevelOuter[2] = 2;
                gl_TessLevelInner[0] = 2;
            }
        }
        """;
    private static final String EVALUATION = """
        #version 400 core
        layout(triangles, equal_spacing, ccw) in;
        void main() {
            gl_Position = gl_in[0].gl_Position * gl_TessCoord.x
                        + gl_in[1].gl_Position * gl_TessCoord.y
                        + gl_in[2].gl_Position * gl_TessCoord.z;
        }
        """;
    private static final String FRAGMENT = """
        #version 400 core
        out vec4 color;
        void main() { color = vec4(1,0,0,1); }
        """;

    @BeforeEach
    void initialize() {
        assumeTrue(GL.getCapabilities().OpenGL40);
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("TessellationDrawGLTest");
        GLStateManager.bindDisplayContext(this, context);
        GLStateManager.recreateDefaultVertexArray();
        GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
        GL11.glClearColor(0, 0, 0, 1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void drawsCompleteWorldAndFullscreenPrimitivesAndRestoresOtherPrograms(boolean withControl) {
        Program patches = ProgramBuilder.begin("patches", VERTEX, null, withControl ? CONTROL : null,
            EVALUATION, FRAGMENT, IntSets.EMPTY_SET).build();
        Program standard = ProgramBuilder.begin("standard", VERTEX, null, FRAGMENT, IntSets.EMPTY_SET).build();
        int elements = GLSMBuffers.glGenBuffers();
        int commands = GLSMBuffers.glGenBuffers();
        int previous = GL11.glGetInteger(GL40.GL_PATCH_VERTICES);
        try {
            GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, 4);
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, elements);
            GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, ints(0, 1, 2, 2, 3, 0), GL15.GL_STATIC_DRAW);
            patches.use();
            assertQuad(() -> GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_INT, 0L));
            assertQuad(() -> GLSMDraws.glDrawElementsInstanced(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_INT, 0L, 1));
            assertQuad(() -> GLSMDraws.drawPreparedArrays(GL11.GL_QUADS, 0, 4, true));
            assertQuad(() -> GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4));
            if (GL.getCapabilities().OpenGL43) {
                GLSMBuffers.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, commands);
                GLSMBuffers.glBufferData(GL40.GL_DRAW_INDIRECT_BUFFER, ints(4, 1, 0, 0), GL15.GL_STATIC_DRAW);
                assertQuad(() -> GLSMDraws.glMultiDrawArraysIndirect(GL11.GL_QUADS, 0L, 1, 0));
                assertEquals(commands, GL11.glGetInteger(GL40.GL_DRAW_INDIRECT_BUFFER_BINDING));
            }
            assertEquals(elements, GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING));
            standard.use();
            assertQuad(() -> GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_INT, 0L));
            patches.use();
            GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(patches.getProgramId(), "stripOrder"), 1);
            assertQuad(() -> GLSMDraws.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 4, 1));
            assertQuad(FullScreenQuadRenderer.INSTANCE::render);
        } finally {
            GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, previous);
            GLSMBuffers.glDeleteBuffers(elements);
            GLSMBuffers.glDeleteBuffers(commands);
            Program.unbind();
            patches.destroy();
            standard.destroy();
        }
    }

    @ParameterizedTest
    @CsvSource({"true,true,NONE", "false,false,NONE", "false,true,NONE", "false,true,TEMPLATE"})
    void transformedStagesDeliverColorFogAndEntityInputs(boolean composite, boolean withGeometry, Instancing layout) {
        int previousVersion = TransformTestSupport.pinGlslVersion(400);
        int previous = GL11.glGetInteger(GL40.GL_PATCH_VERTICES);
        try {
            String vertex = """
                #version 400 compatibility
                void main() {
                    const vec2 corners[4] = vec2[4](vec2(-1,-1), vec2(1,-1), vec2(-1,1), vec2(1,1));
                    gl_Position = vec4(corners[gl_VertexID], 0, 1);
                    gl_TexCoord[5] = gl_Position * 0.5 + 0.5;
                    gl_FrontColor = vec4(0.5, 0.0, 0.0, 1.0);
                    gl_FogFragCoord = 2.0;
                }
                """;
            String geometry = """
                #version 400 compatibility
                layout(triangles) in;
                layout(triangle_strip, max_vertices = 3) out;
                void main() {
                    for (int i = 0; i < 3; i++) {
                        gl_Position = gl_in[i].gl_Position;
                        EmitVertex();
                    }
                    EndPrimitive();
                }
                """;
            String multiplier = composite ? "1.0" : "float(entityId == 17)";
            if (layout.hasInstanceMaterial()) multiplier += " * entityColor.r";
            String fragment = """
                #version 400 compatibility
                uniform int entityId;
                uniform vec4 entityColor;
                void main() {
                    float x = gl_TexCoord[5].x * %d.0;
                    gl_FragColor = gl_Color * gl_FogFragCoord * %s * float(abs(x - gl_FragCoord.x) < 0.01);
                }
                """.formatted(WINDOW_WIDTH, multiplier);
            var stages = composite
                ? TransformPatcher.patchComposite(vertex, geometry, CONTROL, EVALUATION, fragment,
                    TextureStage.COMPOSITE_AND_FINAL, null)
                : TransformPatcher.patchAttributesInstanced(vertex, withGeometry ? geometry : null, null, EVALUATION,
                    fragment, TransformTestSupport.TEX_LM, layout);
            Program program = ProgramBuilder.begin("varyings", stages.get(PatchShaderType.VERTEX),
                stages.get(PatchShaderType.GEOMETRY), stages.get(PatchShaderType.TESS_CONTROL),
                stages.get(PatchShaderType.TESS_EVAL), stages.get(PatchShaderType.FRAGMENT), IntSets.EMPTY_SET).build();
            try {
                program.use();
                GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, 4);
                int entityLocation = layout.hasInstanceMaterial() ? InstancedAttribs.LOC_ENTITY : ImmediateExtendedAttribHandler.LOC_ENTITY_IDS;
                GLSMCurrentAttribs.glVertexAttrib4f(entityLocation, 17f / 65535f, 0, 0, 1);
                if (layout.hasInstanceMaterial()) GLSMCurrentAttribs.glVertexAttrib4f(InstancedAttribs.LOC_OVERLAY, 1, 0, 0, 1);
                assertQuad(FullScreenQuadRenderer.INSTANCE::render);
            } finally {
                Program.unbind();
                program.destroy();
            }
        } finally {
            GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, previous);
            TransformTestSupport.restoreGlslVersion(previousVersion);
        }
    }

    @Test
    void nestedFailureRestoresTheCallersPatchSizeWithoutReenteringBatchSubmission() {
        int previous = GL11.glGetInteger(GL40.GL_PATCH_VERTICES);
        Runnable previousFlush = BatchStateGuard.flush;
        try {
            GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, 4);
            BatchStateGuard.flush = () -> { throw new AssertionError("draw-local state flushed another batch"); };
            assertThrows(IllegalStateException.class, () -> {
                try (var outer = TessellationState.begin(true)) {
                    try (var inner = TessellationState.begin(true)) {
                        assertEquals(GL40.GL_PATCHES, inner.mode(GL11.GL_TRIANGLES));
                    }
                    assertEquals(3, GL11.glGetInteger(GL40.GL_PATCH_VERTICES));
                    throw new IllegalStateException("failed draw");
                }
            });
            assertRestored();
        } finally {
            BatchStateGuard.flush = previousFlush;
            GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, previous);
        }
    }

    private static IntBuffer ints(int... values) {
        return BufferUtils.createIntBuffer(values.length).put(values).flip();
    }

    private static void assertQuad(Runnable draw) {
        GLStateManager.disableDepthTest();
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        draw.run();
        assertRestored();
        var pixel = BufferUtils.createByteBuffer(4);
        for (int x : new int[]{5, WINDOW_WIDTH - 6}) {
            for (int y : new int[]{9, WINDOW_HEIGHT - 10}) {
                GL11.glReadPixels(x, y, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
                assertEquals(255, Byte.toUnsignedInt(pixel.get(0)), "red at " + x + ", " + y);
            }
        }
    }

    private static void assertRestored() {
        assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
        assertEquals(4, GL11.glGetInteger(GL40.GL_PATCH_VERTICES));
        assertEquals(4, GLSMQueries.glGetInteger(GL40.GL_PATCH_VERTICES));
    }
}
