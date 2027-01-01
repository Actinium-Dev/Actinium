package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.ffp.CubeInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeLayout;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.CapturedStateScope;
import net.coderbot.iris.uniforms.GlintMode;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class InlineGlintGLTest extends GLStateManagerIntegrationFixture {
    private static final String VERTEX = """
        #version 330
        void main() {
            vec2 corner = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
            gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
        }
        """;
    private static final String FRAGMENT = """
        #version 330
        out vec4 color;
        void main() { color = vec4(mc_sampleGlint() + vec3(0.0, 0.0, mc_hasGlint() ? 1.0 : 0.0), 1.0); }
        """;
    private static final String GEOMETRY = """
        #version 330
        layout(triangles) in;
        layout(triangle_strip, max_vertices = 3) out;
        void main() {
            for (int i = 0; i < 3; ++i) {
                gl_Position = gl_in[i].gl_Position;
                if (mc_hasGlint()) EmitVertex();
            }
            EndPrimitive();
        }
        """;
    private static final String CONTROL = """
        #version 400
        layout(vertices=3) out;
        void main() {
            gl_out[gl_InvocationID].gl_Position = gl_in[gl_InvocationID].gl_Position;
            gl_TessLevelOuter[gl_InvocationID] = mc_hasGlint() ? 1.0 : 0.0;
            if (gl_InvocationID == 0) gl_TessLevelInner[0] = 1.0;
        }
        """;
    private static final String EVALUATION = """
        #version 400
        layout(triangles, equal_spacing, ccw) in;
        void main() {
            gl_Position = mc_hasGlint() ? gl_in[0].gl_Position * gl_TessCoord.x
                + gl_in[1].gl_Position * gl_TessCoord.y + gl_in[2].gl_Position * gl_TessCoord.z : vec4(0.0);
        }
        """;
    private static int previousVersion;

    @BeforeAll
    static void initializeShaders() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        previousVersion = TransformTestSupport.pinGlslVersion(GL.getCapabilities().OpenGL43 ? 430
            : GL.getCapabilities().OpenGL40 ? 400 : 330);
    }

    @AfterAll
    static void restoreShaders() {
        TransformTestSupport.restoreGlslVersion(previousVersion);
    }

    @ParameterizedTest
    @EnumSource(value = Instancing.class, names = {"NONE", "TEMPLATE", "TEMPLATE_ATLAS", "CUBE"})
    void glintDependsOnTheMaterialAndUsesIndependentTextureCoordinates(Instancing layout) {
        String fragment = layout == Instancing.NONE ? FRAGMENT : FRAGMENT.replace("out vec4 color;",
            "uniform sampler2D glintTexture; uniform float glintAlpha; out vec4 color;");
        var stages = TransformPatcher.patchAttributesInstanced(VERTEX, null, null, null, fragment,
            TransformTestSupport.TEX_LM, layout);
        int program = link(stages);
        int texture = GL11.glGenTextures();
        try {
            GL20.glUseProgram(program);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            var pixels = BufferUtils.createByteBuffer(8);
            pixels.put(new byte[]{-1, 0, 0, -1, 0, -1, 0, -1}).flip();
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 2, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "glintTexture"), 0);
            GL20.glUniform1f(GL20.glGetUniformLocation(program, "glintAlpha"), 0.5f);
            int transform = GL20.glGetUniformLocation(program, "iris_GlintTransform");
            GL20.glUniform4f(transform, 0, 0, 1, 0);
            int material = GL20.glGetAttribLocation(program, layout == Instancing.NONE ? "iris_Entity" : "iris_InstEntity");
            assertTrue(material >= 0);
            if (layout == Instancing.CUBE) {
                GL20.glVertexAttrib4f(CubeInstancedAttribs.LOC_CUBE_TEX, 0, 0, 1, 1);
                GL20.glVertexAttrib4f(CubeInstancedAttribs.LOC_LIGHTMAP_SCALE, 0, 0, 0, 0);
                GL20.glVertexAttrib4f(3, 0, 0, 0, 0);
            }
            GL20.glVertexAttrib4f(0, 0.5f, 0, 0, 1);
            GL20.glVertexAttrib4f(2, 0.08f, 0, 0, 1);
            GL20.glVertexAttrib3f(4, 0, 0, -1);
            setMaterial(material, GlintMode.NONE);
            assertPixel(0, 0, 0);
            setMaterial(material, GlintMode.ITEM);
            assertPixel(0, 128, 255);
            setMaterial(material, GlintMode.ARMOR);
            assertPixel(128, 0, 255);
            setMaterial(material, GlintMode.DECAL);
            assertPixel(0, 128, 255);
            GL20.glUniform4f(transform, 0.538f, 0, 1, 0);
            assertPixel(0, 128, 255);
            setMaterial(material, GlintMode.HAND_DECAL);
            assertPixel(128, 0, 255);
            setMaterial(material, GlintMode.ENTITY);
            assertPixel(0, 128, 255);
            GL20.glUniform4f(transform, 0, 0, 0, 0);
            assertPixel(0, 0, 0);
        } finally {
            GL11.glDeleteTextures(texture);
            GL20.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void geometryAndTessellationForwardTheProjection(boolean tessellate) {
        if (tessellate) assumeTrue(GL.getCapabilities().OpenGL40);
        String vertex = VERTEX.replace("gl_Position =", "if (mc_hasGlint()) gl_Position =");
        String fragment = """
            #version 330
            out vec4 color;
            void main() { color = mc_hasGlint() ? vec4(0.0, 1.0, 0.0, 1.0) : vec4(0.0); }
            """;
        int program = link(TransformPatcher.patchAttributesInstanced(vertex, GEOMETRY,
            tessellate ? CONTROL : null, tessellate ? EVALUATION : null, fragment, TransformTestSupport.TEX_LM, Instancing.NONE));
        int previousPatch = tessellate ? GL11.glGetInteger(GL40.GL_PATCH_VERTICES) : 0;
        try {
            GL20.glUseProgram(program);
            GL20.glUniform4f(GL20.glGetUniformLocation(program, "iris_GlintTransform"), 0, 0, 1, 0);
            setMaterial(GL20.glGetAttribLocation(program, "iris_Entity"), GlintMode.ITEM);
            if (tessellate) GL40.glPatchParameteri(GL40.GL_PATCH_VERTICES, 3);
            assertPixel(tessellate ? GL40.GL_PATCHES : GL11.GL_TRIANGLES, 0, 255, 0);
        } finally {
            if (tessellate) GL40.glPatchParameteri(GL40.GL_PATCH_VERTICES, previousPatch);
            GL20.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @Test
    void sharedCubeStorageKeepsGlintAndItemIdsTogetherAcrossParts() {
        assumeTrue(GL.getCapabilities().OpenGL43);
        String fragment = """
            #version 430
            uniform int currentRenderedItemId;
            out vec4 color;
            void main() {
                color = vec4(mc_hasGlint() ? 1.0 : 0.0, float(currentRenderedItemId) / 255.0, 0.0, 1.0);
            }
            """;
        int program = link(TransformPatcher.patchAttributesInstanced(VERTEX, null, null, null, fragment,
            TransformTestSupport.TEX_LM, Instancing.SHARED_CUBE));
        int buffer = GL15.glGenBuffers();
        try (var ignored = new CapturedStateScope()) {
            var state = CapturedRenderingState.INSTANCE;
            var parts = BufferUtils.createByteBuffer(2 * GpuCubeLayout.PART_STRIDE);
            long address = MemoryUtilities.memAddress(parts);
            state.setInlineGlint(GlintMode.NONE);
            GpuCubeLayout.writePart(address, new Matrix4f(), 0, -1, 0, state.entityInfo(122), 1);
            state.setInlineGlint(GlintMode.ARMOR);
            GpuCubeLayout.writePart(address + GpuCubeLayout.PART_STRIDE, new Matrix4f(), 0, -1, 0, state.entityInfo(65), 1);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffer);
            GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, parts, GL15.GL_STATIC_DRAW);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 6, buffer);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 7, buffer);
            GL30.glVertexAttribI2ui(InstancedAttribs.LOC_ROW0, 0, 0);
            GL20.glUseProgram(program);
            GL20.glUniform4f(GL20.glGetUniformLocation(program, "iris_GlintTransform"), 0, 0, 1, 0);
            int base = GL20.glGetUniformLocation(program, "actinium_CubePartBase");
            GL20.glUniform1i(base, 0);
            assertPixel(0, 122, 0);
            GL20.glUniform1i(base, 1);
            assertPixel(255, 65, 0);
        } finally {
            GL20.glUseProgram(0);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 6, 0);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 7, 0);
            GL15.glDeleteBuffers(buffer);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @Test
    void compositeGetsEmptyGlint() {
        int program = link(TransformPatcher.patchComposite(VERTEX, null, FRAGMENT));
        try {
            GL20.glUseProgram(program);
            assertPixel(0, 0, 0);
        } finally {
            GL20.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    private static int link(Map<PatchShaderType, String> stages) {
        return ProgramBuilder.compileGraphics("inline_glint", null, stages.get(PatchShaderType.VERTEX),
            stages.get(PatchShaderType.GEOMETRY), stages.get(PatchShaderType.TESS_CONTROL), stages.get(PatchShaderType.TESS_EVAL),
            stages.get(PatchShaderType.FRAGMENT), GLSMPrograms::glShaderSource, ProgramCreator::bindDefaultAttributes);
    }

    private static void assertPixel(int red, int green, int blue) {
        assertPixel(GL11.GL_TRIANGLES, red, green, blue);
    }

    private static void setMaterial(int location, GlintMode mode) {
        GL20.glVertexAttrib4f(location, 0, 0, 0, mode.ordinal() / 65535f);
    }

    private static void assertPixel(int primitive, int red, int green, int blue) {
        int vao = GL30.glGenVertexArrays();
        try {
            GL30.glBindVertexArray(vao);
            GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
            GL11.glClearColor(1, 0, 1, 0);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GL11.glDrawArrays(primitive, 0, 3);
            var pixel = BufferUtils.createByteBuffer(4);
            GL11.glReadPixels(WINDOW_WIDTH / 2, WINDOW_HEIGHT / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            assertEquals(red, Byte.toUnsignedInt(pixel.get(0)), 1);
            assertEquals(green, Byte.toUnsignedInt(pixel.get(1)), 1);
            assertEquals(blue, Byte.toUnsignedInt(pixel.get(2)), 1);
            assertEquals(255, Byte.toUnsignedInt(pixel.get(3)));
        } finally {
            GL30.glBindVertexArray(0);
            GL30.glDeleteVertexArrays(vao);
        }
    }
}
