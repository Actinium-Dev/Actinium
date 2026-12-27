package net.coderbot.iris.pipeline;

import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormatElement;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.backend.WindowBackends;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.ParticleInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.PendingProgramSelection;
import com.gtnewhorizons.angelica.iris.IrisGLSMBridge;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.batchedentityrendering.impl.AngelicaBufferSource;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.shader.GlShader;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.gl.shader.ShaderType;
import net.coderbot.iris.gl.state.FogMode;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.ShaderTransformer;
import net.coderbot.iris.pipeline.transform.TransformPatcher;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.IrisInternalUniforms;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.joml.Vector4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Compiles and links the instanced attribute variants of a pack program against a real context, so the
 * declarations the transformer writes are checked by the driver and not only by the text of the source.
 */
class IrisInstancingGLTest extends GLStateManagerIntegrationFixture {

    private static final int SIZE = 8;
    private static final InputAvailability TEX_LM = InputAvailability.of(true, true);

    private static final String CUBE_VERTEX = """
        #version 120
        attribute vec4 mc_Entity;
        attribute vec4 at_tangent;
        attribute vec4 mc_midTexCoord;
        varying vec2 texcoord;
        varying vec2 lmcoord;
        varying vec4 color;
        varying float mats;
        varying vec3 nrm;
        varying vec3 tang;
        varying vec2 midtex;
        uniform int entityId;
        uniform int blockEntityId;
        uniform vec4 entityColor;
        void main() {
            texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
            lmcoord = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;
            color = gl_Color + entityColor + vec4(float(entityId + blockEntityId));
            mats = mc_Entity.x;
            nrm = normalize(gl_NormalMatrix * gl_Normal);
            tang = normalize(gl_NormalMatrix * at_tangent.xyz) * at_tangent.w;
            midtex = mc_midTexCoord.st;
            gl_Position = ftransform();
        }
        """;

    private static final String CUBE_FRAGMENT = """
        #version 120
        varying vec2 texcoord;
        varying vec4 color;
        varying vec2 lmcoord;
        varying float mats;
        varying vec3 nrm;
        varying vec3 tang;
        varying vec2 midtex;
        uniform sampler2D tex;
        uniform int entityId;
        uniform vec4 entityColor;
        void main() {
            gl_FragData[0] = texture2D(tex, texcoord) * (color + vec4(mats, lmcoord, nrm.x)) * entityColor
                + vec4(tang, midtex) + vec4(float(entityId));
        }
        """;

    private static final String TEMPLATE_VERTEX = """
        #version 120
        uniform int entityId;
        varying float mats;
        void main() {
            mats = float(entityId);
            gl_Position = ftransform();
        }
        """;

    private static final String TEMPLATE_GEOMETRY = """
        #version 150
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

    private static final String TEMPLATE_FRAGMENT = """
        #version 120
        uniform int entityId;
        uniform vec4 entityColor;
        void main() {
            gl_FragData[0] = entityColor + vec4(float(entityId));
        }
        """;

    private static final String TINT_VERTEX = """
        #version 120
        void main() {
            gl_Position = vec4(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0, 0.0, 1.0);
        }
        """;

    private static final String TINT_FRAGMENT = """
        #version 120
        uniform vec4 entityColor;
        void main() {
            gl_FragData[0] = vec4(mix(vec3(0, 0, 1), entityColor.rgb, entityColor.a), 1);
        }
        """;

    private static final String ID_FRAGMENT = """
        #version 120
        uniform int entityId, blockEntityId;
        uniform int currentRenderedItemId;
        uniform int expectedId;
        // a parameter and a local sharing the id names keep their own values
        bool isFortyTwo(int entityId) { return entityId == 42; }
        void main() {
            bool matches = entityId == expectedId && blockEntityId == expectedId && currentRenderedItemId == expectedId;
            bool shadowed = isFortyTwo(42);
            { int blockEntityId = 7; shadowed = shadowed && blockEntityId == 7; }
            gl_FragData[0] = matches && shadowed ? vec4(0, 1, 0, 1) : vec4(1, 0, 0, 1);
        }
        """;

    private static final String TES_VERTEX = """
        #version 400
        uniform int entityId;
        uniform vec4 entityColor;
        out vec4 tint;
        void main() {
            tint = entityColor + vec4(float(entityId));
            gl_Position = ftransform();
        }
        """;

    private static final String TES_CONTROL = """
        #version 400
        layout(vertices = 3) out;
        in vec4 tint[];
        out vec4 tintTCS[];
        void main() {
            gl_TessLevelOuter[0] = 1.0;
            gl_TessLevelOuter[1] = 1.0;
            gl_TessLevelOuter[2] = 1.0;
            gl_TessLevelInner[0] = 1.0;
            tintTCS[gl_InvocationID] = tint[gl_InvocationID];
            gl_out[gl_InvocationID].gl_Position = gl_in[gl_InvocationID].gl_Position;
        }
        """;

    private static final String TES_EVAL = """
        #version 400
        layout(triangles) in;
        in vec4 tintTCS[];
        out vec4 tintTES;
        void main() {
            gl_Position = gl_in[0].gl_Position;
            tintTES = tintTCS[0];
        }
        """;

    private static final String TES_FRAGMENT = """
        #version 400
        uniform int entityId;
        uniform vec4 entityColor;
        in vec4 tintTES;
        void main() {
            gl_FragData[0] = tintTES + entityColor + vec4(float(entityId));
        }
        """;

    private static int previousMaxGlslVersion;

    private int vao;
    private int buffer;
    private final ByteBuffer pixels = BufferUtils.createByteBuffer(SIZE * SIZE * 4);

    @BeforeAll
    static void pinGlslVersion() {
        installDefaultGlsmConfig();
        previousMaxGlslVersion = RenderSystem.getMaxGlslVersion();
        RenderSystem.initializeGlslCapabilityForTesting(330);
        ShaderTransformer.init();
    }

    @AfterAll
    static void restoreGlslVersion() {
        RenderSystem.initializeGlslCapabilityForTesting(previousMaxGlslVersion);
        TransformPatcher.clearCache();
        ShaderTransformer.init();
    }

    @BeforeEach
    void setUp() {
        TransformPatcher.clearCache();
        WindowBackends.useSdl();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        ShaderManager.disable();
        GLSMDepthStencilAlpha.disableDepthTest();
        GLSMBlend.disableBlend();
        GLSMRasterizer.disableCull();
        GLSMBlend.glColorMask(true, true, true, true);
        GLSMRasterizer.glViewport(0, 0, SIZE, SIZE);
        vao = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(vao);
        buffer = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
    }

    @AfterEach
    void tearDown() {
        GLSMPrograms.glUseProgram(0);
        if (buffer != 0) GLSMBuffers.glDeleteBuffers(buffer);
        GLSMVertexInput.glBindVertexArray(0);
        if (vao != 0) GLSMVertexInput.glDeleteVertexArrays(vao);
        GLSMRasterizer.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
        while (GL11.glGetError() != GL11.GL_NO_ERROR) { }
    }

    @Test
    void cubeVariantCompiles() {
        final Map<PatchShaderType, String> result = TransformPatcher.patchAttributesInstanced(
            CUBE_VERTEX, null, null, null, CUBE_FRAGMENT, TEX_LM, Instancing.CUBE);
        assertNotNull(result);
        final String vertex = result.get(PatchShaderType.VERTEX);
        final String fragment = result.get(PatchShaderType.FRAGMENT);
        assertNotNull(vertex);
        assertNotNull(fragment);
        assertTrue(vertex.startsWith("#version 330"), () -> "expected a 3.3 core vertex shader:\n" + vertex);
        compile(GL20.GL_VERTEX_SHADER, vertex);
        compile(GL20.GL_FRAGMENT_SHADER, fragment);
    }

    private static final String PARTICLE_VERTEX = """
        #version 120
        varying vec2 texcoord;
        varying vec2 lmcoord;
        varying vec4 color;
        varying vec3 nrm;
        uniform int entityId;
        void main() {
            texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
            lmcoord = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;
            color = gl_Color;
            nrm = normalize(gl_NormalMatrix * gl_Normal);
            gl_Position = ftransform();
        }
        """;

    private static final String PARTICLE_FRAGMENT = """
        #version 120
        varying vec2 texcoord;
        varying vec2 lmcoord;
        varying vec4 color;
        varying vec3 nrm;
        uniform sampler2D tex;
        void main() {
            gl_FragData[0] = texture2D(tex, texcoord) * color + vec4(lmcoord, nrm.x, 1.0);
        }
        """;

    @Test
    void particleVariantCompilesAndLinks() {
        final Map<PatchShaderType, String> result = TransformPatcher.patchAttributesInstanced(
            PARTICLE_VERTEX, null, null, null, PARTICLE_FRAGMENT, TEX_LM, Instancing.PARTICLE);
        assertNotNull(result);
        final String vertex = result.get(PatchShaderType.VERTEX);
        assertNotNull(vertex);
        assertTrue(vertex.startsWith("#version 330"), () -> "expected a 3.3 core vertex shader: " + vertex);
        assertTrue(vertex.contains("iris_ParticleOffset"), vertex);
        assertTrue(vertex.contains("iris_ParticleCorner"), vertex);
        assertTrue(vertex.contains("iris_InstCenterHalf"), vertex);
        assertTrue(vertex.contains("iris_InstUv"), vertex);
        assertTrue(vertex.contains("iris_InstColor"), vertex);
        assertTrue(vertex.contains("iris_InstLightmap"), vertex);
        assertTrue(vertex.contains("const vec3 iris_Normal"), vertex);
        assertTrue(vertex.contains("iris_Normal = vec3 ( 0.0 , 0.0 , 1.0 )"), vertex);
        assertFalse(vertex.contains("in vec3 iris_Normal"), "location 4 is not part of the particle quad");
        linkAndDiscard("particleVariant", result);
    }

    @Test
    void templateVariantCompilesAndLinksWithGeometryStage() {
        final Map<PatchShaderType, String> result = TransformPatcher.patchAttributesInstanced(
            TEMPLATE_VERTEX, TEMPLATE_GEOMETRY, null, null, TEMPLATE_FRAGMENT, TEX_LM, Instancing.TEMPLATE);
        assertNotNull(result);
        assertNotNull(result.get(PatchShaderType.GEOMETRY));
        linkAndDiscard("templateVariant", result);
    }

    @ParameterizedTest
    @EnumSource(value = Instancing.class, names = { "NONE", "PARTICLE", "WEATHER" })
    void particleAndBlockIdsReachFloatAndIntegerShaderInputs(Instancing kind) {
        final String vertex = """
            #version 330 compatibility
            in %s mc_Entity;
            flat out ivec4 ids;
            void main() {
                ids = ivec4(mc_Entity);
                gl_Position = vec4(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0, 0.0, 1.0);
            }
            """;
        final String fragment = """
            #version 330 compatibility
            flat in ivec4 ids;
            uniform ivec2 expected;
            void main() {
                gl_FragData[0] = all(equal(ids, ivec4(expected, 0, 1))) ? vec4(0, 1, 0, 1) : vec4(1, 0, 0, 1);
            }
            """;
        final ByteBuffer instance = BufferUtils.createByteBuffer(ParticleInstancedAttribs.STRIDE);
        if (kind == Instancing.PARTICLE) {
            ParticleInstancedAttribs.pointInstanceAttribs(0);
            GLSMVertexInput.glEnableVertexAttribArray(ParticleInstancedAttribs.LOC_IDS);
            GLSMVertexInput.glVertexAttribDivisor(ParticleInstancedAttribs.LOC_IDS, 1);
        }
        for (String type : List.of("vec4", "ivec4")) {
            final int program = linkProgram("particleIds", kind == Instancing.NONE
                ? TransformPatcher.patchAttributes(vertex.formatted(type), null, null, null, fragment, TEX_LM)
                : TransformPatcher.patchAttributesInstanced(vertex.formatted(type), null, null, null, fragment, TEX_LM, kind));
            try {
                GLSMPrograms.glUseProgram(program);
                final int uniform = GLSMPrograms.glGetUniformLocation(program, "expected");
                for (int[] ids : new int[][] { {-1, -1}, {0, -1}, {65534, 32768}, {-1, 50020} }) {
                    if (kind == Instancing.PARTICLE) {
                        final int packed = (ids[0] + 1) | ((ids[1] + 1) << 16);
                        ParticleInstancedAttribs.writeInstance(memAddress0(instance), 0, 0, 0, 1, 0, 0, 1, 1, -1, 0, packed);
                        GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, instance, GL15.GL_STREAM_DRAW);
                    } else {
                        GLSMCurrentAttribs.glVertexAttrib4f(ProgramCreator.MC_ENTITY, ids[0], ids[1], 0, 1);
                    }
                    GLSMPrograms.glUniform2i(uniform, ids[0], ids[1]);
                    clear();
                    GLSMDraws.glDrawArraysInstanced(GL11.GL_TRIANGLES, 0, 3, 1);
                    assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
                    assertRgb(SIZE / 2, 0, 255, 0);
                }
            } finally {
                GLSMPrograms.glUseProgram(0);
                GLSMPrograms.glDeleteProgram(program);
            }
        }
    }

    @Test
    void tracksTheLinkedParticleMaterialInput() {
        assertParticleMaterialInput("vec4", "mc_Entity", true);
        assertParticleMaterialInput("ivec4", "vec4(mc_Entity)", true);
        assertParticleMaterialInput("vec4", "vec4(1)", false);
        assertParticleMaterialInput("ivec4", "vec4(1)", false);
    }

    private static void assertParticleMaterialInput(String type, String output, boolean readsMaterial) {
        final var stages = TransformPatcher.patchAttributesInstanced("""
            #version 330 compatibility
            in %s mc_Entity;
            out vec4 color;
            void main() {
                gl_Position = gl_Vertex;
                color = %s;
            }
            """.formatted(type, output), null, null, null, """
            #version 330 compatibility
            in vec4 color;
            void main() { gl_FragData[0] = color; }
            """, TEX_LM, Instancing.NONE);
        final Program program = ProgramBuilder.begin("particleMaterialUsage", stages.get(PatchShaderType.VERTEX), null,
            stages.get(PatchShaderType.FRAGMENT), IntSets.EMPTY_SET).build();
        try {
            assertEquals(readsMaterial, program.readsCurrentEntityAttribute(), type + " -> " + output);
        } finally {
            program.destroy();
        }
    }

    @Test
    void restoresAllCurrentEntityAttributeLanesAfterNestedFailure() {
        final Program program = ProgramBuilder.begin("particleMaterialScope", """
            #version 330 core
            in vec4 mc_Entity;
            flat out vec4 lanes;
            void main() {
                lanes = mc_Entity;
                gl_Position = vec4(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0, 0, 1);
            }
            """, null, """
            #version 330 core
            flat in vec4 lanes;
            uniform vec4 expected;
            out vec4 color;
            void main() { color = lanes == expected ? vec4(0, 1, 0, 1) : vec4(1, 0, 0, 1); }
            """, IntSets.EMPTY_SET).build();
        final int location = ProgramCreator.MC_ENTITY;
        try {
            program.use();
            final int expected = GLSMPrograms.glGetUniformLocation(program.getProgramId(), "expected");
            GLSMCurrentAttribs.glVertexAttrib2s(location, (short) 135, (short) -19);
            GLSMCurrentAttribs.pushEntityAttrib();
            try {
                RenderSystem.vertexAttrib4f(location, 51, -37, 0.25f, 0.5f);
                final var failure = new IllegalStateException("failed particle");
                try {
                    GLSMCurrentAttribs.pushEntityAttrib();
                    try {
                        GLSMCurrentAttribs.glVertexAttrib3f(location, 13, 17, 0.75f);
                        assertMaterialLanes(expected, 13, 17, 0.75f, 1);
                        throw failure;
                    } finally {
                        GLSMCurrentAttribs.popEntityAttrib();
                    }
                } catch (IllegalStateException thrown) {
                    assertSame(failure, thrown);
                }
                assertMaterialLanes(expected, 51, -37, 0.25f, 0.5f);
            } finally {
                GLSMCurrentAttribs.popEntityAttrib();
            }
            assertMaterialLanes(expected, 135, -19, 0, 1);
        } finally {
            GLSMCurrentAttribs.glVertexAttrib4f(location, 0, 0, 0, 1);
            Program.unbind();
            program.destroy();
        }
    }

    private void assertMaterialLanes(int expected, float x, float y, float z, float w) {
        assertTrue(GLSMCurrentAttribs.entityAttribEquals(x, y, z, w));
        GLSMPrograms.glUniform4f(expected, x, y, z, w);
        clear();
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        assertEquals(255, readPixel()[1]);
    }

    @Test
    void highEntityBlockAndItemIdsReachTheFragmentShader() {
        final int[] ids = { -1, 0, 32767, 32768, 45020, 50020, 50072, 65534 };
        final ByteBuffer data = BufferUtils.createByteBuffer(InstancedAttribs.HEAD_SIZE);
        final int program = linkProgram("highIds", TransformPatcher.patchAttributesInstanced(
            TINT_VERTEX, null, null, null, ID_FRAGMENT, TEX_LM, Instancing.TEMPLATE));
        try {
            GLSMPrograms.glUseProgram(program);
            InstancedAttribs.pointHead(0, InstancedAttribs.HEAD_SIZE);
            GLSMVertexInput.glEnableVertexAttribArray(InstancedAttribs.LOC_ENTITY);
            GLSMVertexInput.glVertexAttribDivisor(InstancedAttribs.LOC_ENTITY, 1);
            for (int id : ids) {
                data.putLong(InstancedAttribs.OFFSET_ENTITY, InstancedAttribs.packEntityInfo(id, id, id));
                GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, data, GL15.GL_STREAM_DRAW);
                GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program, "expectedId"), id);
                clear();
                GLSMDraws.glDrawArraysInstanced(GL11.GL_TRIANGLES, 0, 3, 1);
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), "draw error for id " + id);
                final int[] pixel = readPixel();
                assertEquals(255, pixel[1], "material id " + id + " pixel " + Arrays.toString(pixel));
            }
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @ParameterizedTest
    @EnumSource(value = Instancing.class, names = { "TEMPLATE", "TEMPLATE_ATLAS", "CUBE", "PARTICLE", "SHADOW" })
    void queuedColorsSurviveAnotherRenderersCurrentColor(Instancing kind) {
        final Program program = colorProgram(kind, TEX_LM);
        final Vector4f shaderColor = new Vector4f(GLStateManager.getShaderColorR(), GLStateManager.getShaderColorG(),
            GLStateManager.getShaderColorB(), GLStateManager.getShaderColorA());
        GLSMAttribStack.glPushAttrib(GL11.GL_CURRENT_BIT | GL11.GL_COLOR_BUFFER_BIT);
        try {
            final int vertex = VertexFormatElement.Usage.COLOR.getAttributeLocation();
            final int meshColor = 0xFF80FFFF;
            final int[] colors = { meshColor, meshColor, meshColor, meshColor, 0xFFFF80FF, 0x80FF80FF };
            GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, colors, GL15.GL_STATIC_DRAW);
            if (kind.hasInstanceHead()) {
                GLSMVertexInput.glEnableVertexAttribArray(vertex);
                GLSMVertexInput.glVertexAttribPointer(vertex, 4, GL11.GL_UNSIGNED_BYTE, true, 0, 0L);
            }
            GLSMVertexInput.glEnableVertexAttribArray(InstancedAttribs.LOC_COLOR);
            GLSMVertexInput.glVertexAttribPointer(InstancedAttribs.LOC_COLOR, 4, GL11.GL_UNSIGNED_BYTE, true, 0, 4L * Integer.BYTES);
            GLSMVertexInput.glVertexAttribDivisor(InstancedAttribs.LOC_COLOR, 1);

            GLSMBlend.enableBlend();
            GLSMBlend.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GLSMCurrentAttribs.glColor4f(0.25f, 0.5f, 1, 0.25f);
            program.use();
            clear();
            GLSMDraws.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 4, 2);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            assertRgb(SIZE / 4, 255, 128, kind.hasInstanceHead() ? 128 : 255);
            assertRgb(3 * SIZE / 4, 128, 64, kind.hasInstanceHead() ? 64 : 128);

            GLSMCurrentAttribs.setShaderColor(1, 1, 1, 0.5f);
            clear();
            GLSMDraws.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 4, 2);
            assertRgb(SIZE / 4, 128, 64, kind.hasInstanceHead() ? 64 : 128);
            assertRgb(3 * SIZE / 4, 64, 32, kind.hasInstanceHead() ? 32 : 64);
        } finally {
            Program.unbind();
            GLSMCurrentAttribs.setShaderColor(shaderColor.x, shaderColor.y, shaderColor.z, shaderColor.w);
            program.destroy();
            GLSMAttribStack.glPopAttrib();
        }
    }

    @Test
    void drawWithoutVertexColorsUsesCurrentColor() {
        final Program program = colorProgram(Instancing.NONE, new InputAvailability(true, false, false));
        GLSMAttribStack.glPushAttrib(GL11.GL_CURRENT_BIT | GL11.GL_COLOR_BUFFER_BIT);
        try {
            GLSMCurrentAttribs.glColor4f(0.25f, 0.5f, 1, 0.5f);
            GLSMBlend.enableBlend();
            GLSMBlend.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            program.use();
            clear();
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            assertRgb(SIZE / 4, 32, 64, 128);

            Program.unbind();
            GLStateManager.clearCurrentColor();
            program.use();
            clear();
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
            assertRgb(SIZE / 4, 255, 255, 255);
        } finally {
            Program.unbind();
            program.destroy();
            GLSMAttribStack.glPopAttrib();
        }
    }

    private static Program colorProgram(Instancing kind, InputAvailability inputs) {
        IrisGLSMBridge.register();
        final var stages = TransformPatcher.patchAttributesInstanced("""
            #version 120
            varying vec4 tint;
            void main() {
                tint = gl_Color;
                gl_Position = vec4(float(gl_VertexID % 2 + gl_InstanceID) - 1.0,
                                   gl_VertexID < 2 ? -1.0 : 1.0, 0.0, 1.0);
            }
            """, null, null, null, """
            #version 120
            varying vec4 tint;
            void main() { gl_FragData[0] = tint; }
            """, inputs, kind);
        final ProgramBuilder builder = ProgramBuilder.begin("queuedColor", stages.get(PatchShaderType.VERTEX), null,
            stages.get(PatchShaderType.FRAGMENT), IntSets.EMPTY_SET);
        IrisInternalUniforms.addFogUniforms(builder, FogMode.PER_VERTEX);
        final Program program = builder.build();
        // Warm the dynamic uniform cache before the next renderer changes the legacy current color.
        program.use();
        Program.unbind();
        return program;
    }

    private void assertRgb(int x, int red, int green, int blue) {
        pixels.clear();
        GLSMFramebuffer.glReadPixels(x, SIZE / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        assertEquals(red, pixels.get(0) & 255, 1, "red at x=" + x);
        assertEquals(green, pixels.get(1) & 255, 1, "green at x=" + x);
        assertEquals(blue, pixels.get(2) & 255, 1, "blue at x=" + x);
    }

    @ParameterizedTest
    @EnumSource(value = Instancing.class, names = { "NONE", "TEMPLATE", "CUBE" })
    void freshEntityTintPreservesColorBeforeAndAfterAHurtScope(Instancing kind) {
        final CapturedRenderingState state = CapturedRenderingState.INSTANCE;
        final Map<PatchShaderType, String> transformed = kind == Instancing.NONE
            ? TransformPatcher.patchAttributes(TINT_VERTEX, null, null, null, TINT_FRAGMENT, TEX_LM)
            : TransformPatcher.patchAttributesInstanced(TINT_VERTEX, null, null, null, TINT_FRAGMENT, TEX_LM, kind);
        final int program = linkProgram("entityTint", transformed);
        final ByteBuffer data = BufferUtils.createByteBuffer(InstancedAttribs.HEAD_SIZE);

        try {
            GLSMPrograms.glUseProgram(program);
            final int entityColorLocation = GLSMPrograms.glGetUniformLocation(program, "entityColor");
            InstancedAttribs.pointHead(0, InstancedAttribs.HEAD_SIZE);
            GLSMVertexInput.glEnableVertexAttribArray(InstancedAttribs.LOC_OVERLAY);
            GLSMVertexInput.glVertexAttribDivisor(InstancedAttribs.LOC_OVERLAY, 1);

            state.pushCurrentEntityColor();
            try {
                state.setCurrentEntityColor(0, 0, 0, 0);
                assertTint(kind, state, entityColorLocation, data, new int[] { 0, 0, 255 });

                state.pushCurrentEntityColor();
                try {
                    state.setCurrentEntityColor(1, 0, 0, 0.5f);
                    assertTint(kind, state, entityColorLocation, data, new int[] { 128, 0, 127 });
                } finally {
                    state.popCurrentEntityColor();
                }

                assertTint(kind, state, entityColorLocation, data, new int[] { 0, 0, 255 });
            } finally {
                state.popCurrentEntityColor();
            }
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    /**
     * Both the overlay attribute the instance head carries and the per-draw uniform are written from
     * the current entity color, so the same expectation holds for every layout.
     */
    private void assertTint(Instancing kind, CapturedRenderingState state, int entityColorLocation, ByteBuffer data, int[] expected) {
        final Vector4f color = state.getCurrentEntityColor();
        if (entityColorLocation >= 0) {
            GLSMPrograms.glUniform4f(entityColorLocation, color.x, color.y, color.z, color.w);
        }
        data.putInt(InstancedAttribs.OFFSET_OVERLAY, AngelicaBufferSource.packEntityColor(color));
        GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, data, GL15.GL_STREAM_DRAW);

        clear();
        if (kind == Instancing.NONE) {
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        } else {
            GLSMDraws.glDrawArraysInstanced(GL11.GL_TRIANGLES, 0, 3, 1);
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), "draw error");

        final int[] pixel = readPixel();
        for (int channel = 0; channel < 3; channel++) {
            assertEquals(expected[channel], pixel[channel], 2, kind + " tint pixel " + Arrays.toString(pixel));
        }
    }

    private void clear() {
        GLSMBlend.glClearColor(0, 0, 0, 1);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
    }

    private int[] readPixel() {
        pixels.clear();
        GLSMFramebuffer.glReadPixels(SIZE / 2, SIZE / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        return new int[] { pixels.get(0) & 0xFF, pixels.get(1) & 0xFF, pixels.get(2) & 0xFF, pixels.get(3) & 0xFF };
    }

    @Test
    void tessellationVariantLinksTheEntityVaryingsWithoutAGeometryStage() {
        assumeTrue(GL.getCapabilities().OpenGL40, "tessellation stages need a GL 4.0 context");
        final int previous = RenderSystem.getMaxGlslVersion();
        RenderSystem.initializeGlslCapabilityForTesting(460);
        ShaderTransformer.init();
        TransformPatcher.clearCache();
        try {
            final Map<PatchShaderType, String> result = TransformPatcher.patchAttributesInstanced(
                TES_VERTEX, null, TES_CONTROL, TES_EVAL, TES_FRAGMENT, TEX_LM, Instancing.TEMPLATE);
            assertNotNull(result);
            assertNotNull(result.get(PatchShaderType.TESS_CONTROL));
            assertNotNull(result.get(PatchShaderType.TESS_EVAL));
            linkAndDiscard("templateTess", result);
        } finally {
            RenderSystem.initializeGlslCapabilityForTesting(previous);
            TransformPatcher.clearCache();
            ShaderTransformer.init();
        }
    }

    private static void linkAndDiscard(String name, Map<PatchShaderType, String> result) {
        GLSMPrograms.glDeleteProgram(linkProgram(name, result));
    }

    @Test
    void indexedForeignDrawSwitchesClipVariantAndRestoresItWithinTheScope() {
        boolean previousClipSupport = RenderSystem.hasClipCullDistance();
        RenderSystem.initializeClipCullDistanceSupportForTesting(false);
        int plain = 0;
        int clipped = 0;
        int foreign = 0;
        int indices = GLSMBuffers.glGenBuffers();
        try {
            String vertex = "#version 120\nvoid main() { gl_Position = gl_Vertex; }";
            String fragment = "#version 120\nvoid main() { gl_FragColor = vec4(1.0); }";
            var plainStages = TransformPatcher.patchAttributesInstanced(
                vertex, null, null, null, fragment, TEX_LM, Instancing.NONE);
            plain = linkProgram("unclipped", plainStages);
            clipped = linkProgram("clipped", TransformPatcher.patchAttributesInstanced(
                vertex, null, null, null, fragment, TEX_LM, Instancing.NONE, true));
            foreign = linkProgram("foreign", plainStages);
            int plainProgram = plain;
            int clippedProgram = clipped;

            GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, new float[] {-1, -1, 3, -1, -1, 3}, GL15.GL_STATIC_DRAW);
            GLSMVertexInput.glEnableVertexAttribArray(0);
            GLSMVertexInput.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 0, 0L);
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indices);
            GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, new int[] {0, 1, 2}, GL15.GL_STATIC_DRAW);

            class Selection implements PendingProgramSelection {
                int program = plainProgram;
                int passMatches;
                final DeferredProgramMatch match = DeferredProgramMatch.forDisplayLists(this,
                    GLStateManager::isForeignDraw, () -> passMatches++);

                @Override
                public void resolvePendingProgram() {
                    match.resolve();
                    match.resolveProgramRebind(program, () -> {
                        int selected = GLSMRasterizer.clipEmulationActive() ? clippedProgram : plainProgram;
                        GLSMPrograms.glUseProgram(selected);
                        program = selected;
                    });
                }
            }
            Selection selection = new Selection();
            GLSMPrograms.glUseProgram(plain);

            GLStateManager.beginForeignDraw();
            try {
                selection.match.request();
                DoubleBuffer equation = BufferUtils.createDoubleBuffer(4).put(new double[] {1, 0, 0, 0}).flip();
                GLSMRasterizer.glClipPlane(GL11.GL_CLIP_PLANE0, equation);
                GLSMEnable.glEnable(GL11.GL_CLIP_PLANE0);
                selection.match.requestProgramRebind();

                GL20.glUseProgram(foreign);
                assertIndexedDraw(foreign, true);
                GL20.glUseProgram(plain);
                assertIndexedDraw(clipped, false);
                GLSMEnable.glDisable(GL11.GL_CLIP_PLANE0);
                selection.match.requestProgramRebind();
                assertIndexedDraw(plain, true);
                assertEquals(0, selection.passMatches);
            } finally {
                GLStateManager.endForeignDraw();
            }
            assertEquals(1, selection.passMatches);
            assertNull(GLSMHooks.pendingProgramSelection);
        } finally {
            GLSMEnable.glDisable(GL11.GL_CLIP_PLANE0);
            GLSMPrograms.glUseProgram(0);
            GLSMBuffers.glDeleteBuffers(indices);
            GLSMPrograms.glDeleteProgram(foreign);
            GLSMPrograms.glDeleteProgram(clipped);
            GLSMPrograms.glDeleteProgram(plain);
            RenderSystem.initializeClipCullDistanceSupportForTesting(previousClipSupport);
        }
    }

    private void assertIndexedDraw(int expectedProgram, boolean leftVisible) {
        clear();
        GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 3, GL11.GL_UNSIGNED_INT, 0L);
        assertEquals(expectedProgram, GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
        pixels.clear();
        GLSMFramebuffer.glReadPixels(0, SIZE / 2, SIZE, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        assertEquals(leftVisible, pixels.get((SIZE / 4) * 4) != 0);
        assertTrue(pixels.get((3 * SIZE / 4) * 4) != 0);
    }

    @ParameterizedTest
    @EnumSource(Instancing.class)
    void emulatedClipPlanesAreLiveOnlyInTheClippedProgram(Instancing kind) {
        boolean previous = RenderSystem.hasClipCullDistance();
        int previousVersion = RenderSystem.getMaxGlslVersion();
        if (kind.usesVertexStorage()) {
            assumeTrue(GL.getCapabilities().OpenGL43);
            RenderSystem.initializeGlslCapabilityForTesting(430);
        }
        RenderSystem.initializeClipCullDistanceSupportForTesting(false);
        try {
            for (boolean clipped : new boolean[] {false, true, false}) {
                Map<PatchShaderType, String> stages = TransformPatcher.patchAttributesInstanced(
                    TEMPLATE_VERTEX, null, null, null, TEMPLATE_FRAGMENT, TEX_LM, kind, clipped);
                int program = linkProgram("clipDistance", stages);
                try {
                    assertEquals(clipped, GL20.glGetUniformLocation(program, "actinium_ClipPlane[7]") >= 0);
                } finally {
                    GLSMPrograms.glDeleteProgram(program);
                }
            }
        } finally {
            RenderSystem.initializeClipCullDistanceSupportForTesting(previous);
            RenderSystem.initializeGlslCapabilityForTesting(previousVersion);
        }
    }

    private static final String CLIP_GEOM_VERTEX = """
        #version 330
        void main() {
            gl_Position = vec4(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0, 0.0, 1.0);
        }
        """;

    private static final String CLIP_GEOM_GEOMETRY = """
        #version 330
        layout(triangles) in;
        layout(triangle_strip, max_vertices = 3) out;
        out vec4 geomColor;
        void main() {
            for (int i = 0; i < 3; i++) {
                gl_Position = gl_in[i].gl_Position;
                geomColor = vec4(0.0, 1.0, 0.0, 1.0);
                EmitVertex();
            }
            EndPrimitive();
        }
        """;

    private static final String CLIP_GEOM_FRAGMENT = """
        #version 330
        in vec4 geomColor;
        void main() { gl_FragData[0] = geomColor; }
        """;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void geometryProgramLinksAndDrawsWithNativeClipPlanes(boolean clippedVariant) {
        boolean previous = RenderSystem.hasClipCullDistance();
        RenderSystem.initializeClipCullDistanceSupportForTesting(true);
        TransformPatcher.clearCache();
        try {
            Map<PatchShaderType, String> stages = TransformPatcher.patchAttributesInstanced(
                CLIP_GEOM_VERTEX, CLIP_GEOM_GEOMETRY, null, null, CLIP_GEOM_FRAGMENT, TEX_LM, Instancing.NONE, clippedVariant);
            assertTrue(RenderSystem.hasClipCullDistance(), "expected native clip support in test");
            assertNotNull(stages.get(PatchShaderType.GEOMETRY));
            int program = linkProgram("nativeClipGeometry", stages);
            try {
                assertTrue(GL20.glGetUniformLocation(program, "actinium_ClipPlane[7]") < 0);
                GLSMPrograms.glUseProgram(program);
                clear();
                GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), "draw error");
                assertRgb(SIZE / 2, 0, 255, 0);
            } finally {
                GLSMPrograms.glUseProgram(0);
                GLSMPrograms.glDeleteProgram(program);
            }
        } finally {
            RenderSystem.initializeClipCullDistanceSupportForTesting(previous);
            TransformPatcher.clearCache();
        }
    }

    @Test
    void tessellationProgramLinksWithNativeClipPlanes() {
        assumeTrue(GL.getCapabilities().OpenGL40, "tessellation stages need a GL 4.0 context");
        boolean previousClip = RenderSystem.hasClipCullDistance();
        int previousVersion = RenderSystem.getMaxGlslVersion();
        RenderSystem.initializeClipCullDistanceSupportForTesting(true);
        RenderSystem.initializeGlslCapabilityForTesting(460);
        ShaderTransformer.init();
        TransformPatcher.clearCache();
        try {
            Map<PatchShaderType, String> stages = TransformPatcher.patchAttributes(
                TES_VERTEX, null, TES_CONTROL, TES_EVAL, TES_FRAGMENT, TEX_LM);
            assertNotNull(stages.get(PatchShaderType.TESS_EVAL));
            int program = linkProgram("nativeClipTess", stages);
            try {
                assertTrue(GL20.glGetUniformLocation(program, "actinium_ClipPlane[7]") < 0);
            } finally {
                GLSMPrograms.glDeleteProgram(program);
            }
        } finally {
            RenderSystem.initializeClipCullDistanceSupportForTesting(previousClip);
            RenderSystem.initializeGlslCapabilityForTesting(previousVersion);
            TransformPatcher.clearCache();
            ShaderTransformer.init();
        }
    }

    @Test
    void emulatedPlaneClipsThePackDrawInEyeSpace() {
        boolean previous = RenderSystem.hasClipCullDistance();
        RenderSystem.initializeClipCullDistanceSupportForTesting(false);
        try {
            Map<PatchShaderType, String> stages = TransformPatcher.patchAttributesInstanced(
                "#version 120\nvoid main() { gl_Position = gl_Vertex; }", null, null, null,
                "#version 120\nvoid main() { gl_FragColor = vec4(1.0); }",
                TEX_LM, Instancing.NONE, true);
            int program = linkProgram("clipEyeSpace", stages);
            try {
                GLSMPrograms.glUseProgram(program);
                GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(program, "iris_ModelViewMatrix"), false,
                    new float[] {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0.5f, 0, 0, 1});
                GL20.glUniform4f(GL20.glGetUniformLocation(program, "actinium_ClipPlane[7]"), 1, 0, 0, 0);
                GL15.glBufferData(GL15.GL_ARRAY_BUFFER, new float[] {-1, -1, 3, -1, -1, 3}, GL15.GL_STATIC_DRAW);
                GL20.glEnableVertexAttribArray(0);
                GL20.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 0, 0L);
                clear();
                GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                ByteBuffer row = BufferUtils.createByteBuffer(SIZE * 4);
                GL11.glReadPixels(0, SIZE / 2, SIZE, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, row);
                for (int x = 0; x < SIZE; x++) {
                    assertEquals(x >= SIZE / 4, row.get(x * 4) != 0, "x = " + x);
                }
            } finally {
                GLSMPrograms.glUseProgram(0);
                GLSMPrograms.glDeleteProgram(program);
            }
        } finally {
            RenderSystem.initializeClipCullDistanceSupportForTesting(previous);
        }
    }

    private static int linkProgram(String name, Map<PatchShaderType, String> result) {
        final String vertex = result.get(PatchShaderType.VERTEX);
        final String geometry = result.get(PatchShaderType.GEOMETRY);
        final String tessControl = result.get(PatchShaderType.TESS_CONTROL);
        final String tessEval = result.get(PatchShaderType.TESS_EVAL);
        final String fragment = result.get(PatchShaderType.FRAGMENT);
        assertNotNull(vertex);
        assertNotNull(fragment);

        final List<GlShader> shaders = new ArrayList<>(4);
        try {
            shaders.add(new GlShader(ShaderType.VERTEX, name + "Vertex", vertex));
            if (tessControl != null) {
                shaders.add(new GlShader(ShaderType.TESSELATION_CONTROL, name + "TessControl", tessControl));
            }
            if (tessEval != null) {
                shaders.add(new GlShader(ShaderType.TESSELATION_EVAL, name + "TessEval", tessEval));
            }
            if (geometry != null) {
                shaders.add(new GlShader(ShaderType.GEOMETRY, name + "Geometry", geometry));
            }
            shaders.add(new GlShader(ShaderType.FRAGMENT, name + "Fragment", fragment));
            return ProgramCreator.create(name, shaders.toArray(new GlShader[0]));
        } finally {
            for (GlShader shader : shaders) {
                shader.destroy();
            }
        }
    }

    private static void compile(int type, String source) {
        final int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        final boolean compiled = GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_TRUE;
        final String log = compiled ? "" : GL20.glGetShaderInfoLog(shader);
        GLSMPrograms.glDeleteShader(shader);
        if (!compiled) {
            throw new IllegalStateException(log);
        }
    }
}
