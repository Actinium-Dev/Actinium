package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import net.coderbot.iris.gl.shader.GlShader;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.gl.shader.ShaderType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
        final int vao = GL30.glGenVertexArrays();
        try {
            GL30.glBindVertexArray(vao);
            GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
            GL11.glClearColor(1, 0, 1, 0);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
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
