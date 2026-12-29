package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import net.coderbot.iris.gl.shader.GlShader;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.gl.shader.ShaderType;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.loading.ProgramId;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.mockito.MockMakers;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

class LegacyTextureTransformGLTest extends GLStateManagerIntegrationFixture {
    private static final String VERTEX_POSITION = """
        vec2 corner = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
        gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
        """;
    private static final String VERTEX = "#version 130\nvoid main() { " + VERTEX_POSITION + " }";
    private static final String COLOR_FRAGMENT = """
        #version 130
        varying vec4 vertexColor;
        void main() { gl_FragColor = vertexColor; }
        """;
    private static int previousGlslVersion;

    @BeforeAll
    static void initializeShaders() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        previousGlslVersion = TransformTestSupport.pinGlslVersion(330);
    }

    @AfterAll
    static void restoreShaders() {
        TransformTestSupport.restoreGlslVersion(previousGlslVersion);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "uniform sampler2D texture; uniform sampler2D gcolor; uniform sampler2D auxiliary;",
        "uniform sampler2D texture, gcolor, auxiliary;",
        "uniform sampler2D gcolor, texture, auxiliary;",
        "uniform sampler2D texture, gcolor, auxiliary, gtexture;"
    })
    void legacySamplerAliasesLinkAndKeepOtherDeclarators(String declarations) {
        final String fragment = """
            #version 120
            %s
            void main() {
                vec2 uv = vec2(0.25);
                gl_FragColor = texture2D(texture, uv) + texture2D(gcolor, uv) + texture2D(auxiliary, uv);
            }
            """.formatted(declarations);
        final int program = link(attributes(VERTEX, fragment));
        try {
            assertTrue(GL20.glGetUniformLocation(program, "gtexture") >= 0);
            assertTrue(GL20.glGetUniformLocation(program, "auxiliary") >= 0);
        } finally {
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @Test
    void localGtextureDoesNotPreventMergingGlobalLegacySamplers() {
        final int program = link(attributes(VERTEX, """
            #version 120
            uniform sampler2D gcolor;
            void main() {
                float gtexture = 0.0;
                vec2 uv = vec2(0.25);
                gl_FragColor = texture2D(gcolor, uv) + vec4(gtexture);
            }
            """));
        try {
            assertTrue(GL20.glGetUniformLocation(program, "gcolor") >= 0);
        } finally {
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @Test
    void samplerAliasesWithDifferentTypesKeepTheirNames() {
        final int program = link(attributes(VERTEX, """
            #version 130
            uniform samplerCube gtexture;
            uniform sampler2D gcolor;
            void main() {
                vec4 cubeColor = texture(gtexture, vec3(0.0, 0.0, 1.0));
                vec4 screenColor = texture(gcolor, vec2(0.25));
                gl_FragColor = cubeColor + screenColor;
            }
            """));
        try {
            assertTrue(GL20.glGetUniformLocation(program, "gtexture") >= 0);
            assertTrue(GL20.glGetUniformLocation(program, "gcolor") >= 0);
        } finally {
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @Test
    void missingVertexOutputLinksWithAnInvariantFragmentInput() {
        final int program = link(attributes(VERTEX, """
            #version 120
            invariant varying vec2 uv;
            void main() { gl_FragColor = vec4(uv, 0.5, 1.0); }
            """));
        try {
            GL20.glUseProgram(program);
            assertPixel(0, 0, 128);
        } finally {
            GL20.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @ParameterizedTest
    @EnumSource(value = Patch.class, names = {"ATTRIBUTES", "COMPOSITE", "DH_TERRAIN", "DH_GENERIC"})
    void unusedCoordinatesAndTextureMatricesRetainTheirPassSemantics(Patch patch) {
        final String vertex = """
            #version 130
            uniform int textureUnit;
            varying vec4 vertexColor;
            void main() {
                %s
                vertexColor = vec4((gl_TextureMatrix[2] * gl_MultiTexCoord5).x,
                    (gl_TextureMatrix[textureUnit] * gl_MultiTexCoord7).y,
                    (gl_MultiTexCoord5.w + gl_MultiTexCoord%d.w) * 0.5, 1.0);
            }
            """.formatted(VERTEX_POSITION, patch == Patch.COMPOSITE ? 1 : 7);
        final var stages = switch (patch) {
            case ATTRIBUTES -> attributes(vertex, COLOR_FRAGMENT);
            case COMPOSITE -> TransformPatcher.patchComposite(vertex, null, COLOR_FRAGMENT);
            case DH_TERRAIN -> TransformPatcher.patchDHTerrain("dh_texture_matrices", vertex, null, null, null,
                COLOR_FRAGMENT, Object2ObjectMaps.emptyMap());
            case DH_GENERIC -> TransformPatcher.patchDHGeneric("dh_texture_matrices", vertex, null, null, null,
                COLOR_FRAGMENT, Object2ObjectMaps.emptyMap());
            default -> throw new IllegalArgumentException(patch.name());
        };
        final int program = link(stages);
        try {
            GL20.glUseProgram(program);
            final int lightmap = GL20.glGetUniformLocation(program, "iris_LightmapTextureMatrix");
            if (lightmap >= 0) {
                GL20.glUniformMatrix4fv(lightmap, false, new float[] {
                    1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0.25f, 0.5f, 0, 1
                });
            }
            final int unit = GL20.glGetUniformLocation(program, "textureUnit");
            final boolean usesLightmap = patch == Patch.ATTRIBUTES;
            GL20.glUniform1i(unit, 2);
            assertPixel(usesLightmap ? 64 : 0, usesLightmap ? 128 : 0, 255);
            GL20.glUniform1i(unit, 7);
            assertPixel(usesLightmap ? 64 : 0, 0, 255);
        } finally {
            GL20.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @ParameterizedTest
    @EnumSource(value = ProgramId.class, names = {"Final", "Terrain"})
    void fragmentOnlyDrawsUseTheirOwnTextureAndColorInputs(ProgramId id) {
        var source = programs(Map.of("/" + id.getSourceName() + ".fsh", """
            #version 120
            void main() {
                gl_FragColor = vec4(gl_TexCoord[0].xy, gl_Color.b, 1.0);
            }
            """)).get(id).orElseThrow();
        boolean terrain = id == ProgramId.Terrain;
        int program = link(terrain ? TransformPatcher.patchCeleritasTerrain(source, true)
            : TransformPatcher.patchComposite(source, TextureStage.COMPOSITE_AND_FINAL, Object2ObjectMaps.emptyMap()));
        try {
            GL20.glUseProgram(program);
            setupLegacyInputs(program);
            if (terrain) {
                GL20.glVertexAttrib4f(GL20.glGetAttribLocation(program, "a_Color"), 1, 1, 0.75f, 1);
                GL20.glVertexAttrib2f(GL20.glGetAttribLocation(program, "a_TexCoord"), 0.25f, 0.25f);
                GL30.glVertexAttribI1ui(GL20.glGetAttribLocation(program, "a_LightCoord"), 0);
            }
            int position = terrain ? GL20.glGetAttribLocation(program, "a_PosId") : 0;
            assertPixel(96, 128, terrain ? 191 : 255, () -> drawTriangle(position));
        } finally {
            GL20.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @ParameterizedTest
    @EnumSource(value = Instancing.class, names = {"NONE", "TEMPLATE"})
    void fragmentOnlyGbuffersReceiveDynamicLightmapCoordinatesAndVertexColor(Instancing layout) {
        var source = programs(Map.of("/gbuffers_textured.fsh", """
            #version 120
            uniform int light;
            void main() {
                gl_FragColor = vec4(gl_TexCoord[0].x, gl_TexCoord[light].x + 0.5 * gl_TexCoord[gl_TexCoord.length() - 1].y, gl_Color.b, 1.0);
            }
            """)).get(ProgramId.Textured).orElseThrow();
        int program = link(TransformPatcher.patchAttributes(source, TransformTestSupport.TEX_LM, layout, false));
        try {
            GL20.glUseProgram(program);
            setupLegacyInputs(program);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "light"), 1);
            GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(program, "iris_LightmapTextureMatrix"), false,
                new Matrix4f().scaling(1f / 256).get(new float[16]));
            GL20.glVertexAttrib4f(1, 1, 1, 0.5f, 1);
            if (layout == Instancing.TEMPLATE) {
                GL20.glVertexAttrib4f(InstancedAttribs.LOC_ROW0, 1, 0, 0, 0);
                GL20.glVertexAttrib4f(InstancedAttribs.LOC_ROW1, 0, 1, 0, 0);
                GL20.glVertexAttrib4f(InstancedAttribs.LOC_ROW2, 0, 0, 1, 0);
                GL20.glVertexAttrib4f(InstancedAttribs.LOC_COLOR, 1, 1, 0.5f, 1);
                GL20.glUniform4f(GL20.glGetUniformLocation(program, "iris_ColorModulator"), 1, 1, 1, 1);
            }
            GL20.glVertexAttrib2f(layout == Instancing.NONE ? 3 : InstancedAttribs.LOC_LIGHTMAP, 64, 192);
            assertPixel(96, 159, layout == Instancing.NONE ? 128 : 64, () -> drawTriangle(0));
        } finally {
            GL20.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @Test
    void emptyShadowEntryPointsAcceptInjectedVertexAndFragmentCode() {
        var stages = attributes("#version 120\nvoid main() { /* no shadow in this dimension */ }",
            "#version 120\nvoid main(void) {}");
        GLSMPrograms.glDeleteProgram(link(stages));
    }

    private static ProgramSet programs(Map<String, String> files) {
        var pack = mock(ShaderPack.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        return new ProgramSet(AbsolutePackPath.fromAbsolutePath("/"), path -> files.get(path.getPathString()),
            ShaderProperties.empty(), pack);
    }

    private static void setupLegacyInputs(int program) {
        var matrix = new Matrix4f();
        GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(program, "iris_ModelViewMatrix"), false, matrix.get(new float[16]));
        GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(program, "iris_ProjectionMatrix"), false, matrix.get(new float[16]));
        GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(program, "iris_TextureMatrix"), false,
            matrix.translation(0.125f, 0.25f, 0).get(new float[16]));
        GL20.glVertexAttrib2f(2, 0.25f, 0.25f);
    }

    private static void drawTriangle(int position) {
        int positions = GL15.glGenBuffers();
        try {
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, positions);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, new float[]{-1, -1, 3, -1, -1, 3}, GL15.GL_STATIC_DRAW);
            GL20.glVertexAttribPointer(position, 2, GL11.GL_FLOAT, false, 0, 0L);
            GL20.glEnableVertexAttribArray(position);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        } finally {
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GL15.glDeleteBuffers(positions);
        }
    }

    private static Map<PatchShaderType, String> attributes(String vertex, String fragment) {
        return TransformPatcher.patchAttributes(vertex, null, fragment, TransformTestSupport.TEX_LM);
    }

    private static int link(Map<PatchShaderType, String> stages) {
        final var vertex = new GlShader(ShaderType.VERTEX, "legacy-texture.vsh", stages.get(PatchShaderType.VERTEX));
        try {
            final var fragment = new GlShader(ShaderType.FRAGMENT, "legacy-texture.fsh", stages.get(PatchShaderType.FRAGMENT));
            try {
                return ProgramCreator.create("legacy-texture", vertex, fragment);
            } finally {
                fragment.destroy();
            }
        } finally {
            vertex.destroy();
        }
    }

    private static void assertPixel(int red, int green, int blue) {
        assertPixel(red, green, blue, () -> GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3));
    }

    private static void assertPixel(int red, int green, int blue, Runnable draw) {
        final int vao = GL30.glGenVertexArrays();
        try {
            GL30.glBindVertexArray(vao);
            GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
            GL11.glClearColor(1, 0, 1, 0);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            draw.run();
            final var pixel = BufferUtils.createByteBuffer(4);
            GL11.glReadPixels(WINDOW_WIDTH / 2, WINDOW_HEIGHT / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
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
