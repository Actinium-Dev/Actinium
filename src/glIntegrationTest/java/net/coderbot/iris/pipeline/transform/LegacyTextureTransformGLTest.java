package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import it.unimi.dsi.fastutil.ints.IntSets;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.shader.GlShader;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.gl.shader.ShaderType;
import net.coderbot.iris.pipeline.CustomTextureManager;
import net.coderbot.iris.pipeline.transform.parameter.AttributeParameters.LineMode;
import net.coderbot.iris.samplers.IrisSamplers;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.loading.ProgramId;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import net.minecraft.init.Bootstrap;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GLContext;
import org.mockito.MockMakers;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static net.coderbot.iris.gl.uniform.UniformUpdateFrequency.PER_FRAME;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

class LegacyTextureTransformGLTest extends GLStateManagerIntegrationFixture.WithDisplay {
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
    private static ContextCapabilities previousCapabilities;

    @BeforeAll
    static void initializeShaders() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        previousCapabilities = GLStateManager.capabilities;
        GLStateManager.capabilities = GLContext.getCapabilities();
        Bootstrap.register();
        previousGlslVersion = TransformTestSupport.pinGlslVersion(330);
    }

    @AfterAll
    static void restoreShaders() {
        TransformTestSupport.restoreGlslVersion(previousGlslVersion);
        GLStateManager.capabilities = previousCapabilities;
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
    void packUniformsSurviveReservedWordRenamesAndTransformCacheHits() {
        String fragment = """
            #version 330 compatibility
            #define SAMPLE_Y sample[1]
            uniform float sample[2];
            uniform int actinium_renamed_sample;
            uniform int actinium_renamed_sample_1;
            uniform float actinium_renamed_sampler[2];
            uniform sampler2D actinium_renamed_texture;
            void main() {
                vec2 uv = vec2(sample[0], SAMPLE_Y);
                gl_FragColor = texture2D(actinium_renamed_texture, uv)
                    * vec4(actinium_renamed_sample, actinium_renamed_sample_1, actinium_renamed_sampler[0], actinium_renamed_sampler[1]);
            }
            """;
        for (int pass = 0; pass < 2; pass++) {
            var stages = TransformPatcher.patchComposite(VERTEX, null, fragment);
            try (var builder = ProgramBuilder.begin("reserved", stages.get(PatchShaderType.VERTEX),
                    null, stages.get(PatchShaderType.FRAGMENT), IntSets.singleton(2))) {
                int id = builder.getProgramId();
                builder.uniform1f(PER_FRAME, "sample[1]", () -> 0.75f);
                builder.uniform1i(PER_FRAME, "actinium_renamed_sample", () -> 8);
                builder.uniform1i(PER_FRAME, "actinium_renamed_sample_1", () -> 5);
                builder.uniform1f(PER_FRAME, "actinium_renamed_sampler[1]", () -> 0.25f);
                builder.addExternalSampler(2, "actinium_renamed_texture");
                var program = builder.build();
                try {
                    program.use();
                    int location = GLSMPrograms.glGetUniformLocation(id, "sample[1]");
                    assertNotEquals(-1, location);
                    assertEquals(0.75f, GL20.glGetUniformf(id, location));
                    assertEquals(8, GL20.glGetUniformi(id, GL20.glGetUniformLocation(id, "actinium_renamed_sample")));
                    assertEquals(5, GL20.glGetUniformi(id, GL20.glGetUniformLocation(id, "actinium_renamed_sample_1")));
                    assertEquals(0.25f, GL20.glGetUniformf(id, GL20.glGetUniformLocation(id, "actinium_renamed_sampler[1]")));
                    assertEquals(2, GL20.glGetUniformi(id, GL20.glGetUniformLocation(id, "actinium_renamed_texture")));
                    assertEquals(-1, GLSMPrograms.glGetUniformLocation(id, "sampler[1]"));
                    assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
                } finally {
                    Program.unbind();
                    program.discard();
                }
            }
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

    @ParameterizedTest
    @EnumSource(value = ProgramId.class, names = {"Basic", "Textured", "Entities", "Line", "Terrain", "Shadow", "ShadowSolid",
        "DhGeneric", "DhTerrain", "DhShadow", "Final"})
    void stageTextureOverridesTheSameNamedLutOnlyInItsOwnPass(ProgramId id, @TempDir Path root) throws IOException {
        Files.writeString(root.resolve(id.getSourceName() + ".vsh"), VERTEX);
        Files.writeString(root.resolve(id.getSourceName() + ".fsh"), """
            #version 130
            uniform sampler3D lut;
            void main() { gl_FragColor = texelFetch(lut, ivec3(1, 0, 1), 0); }
            """);
        Files.write(root.resolve("lut.bin"), volumeWithSample(0xD95F29FF));
        Files.write(root.resolve("default.bin"), volumeWithSample(0x213D79FF));
        String global = """
            texture.noise=minecraft:dynamic/lightmap_1
            customTexture.lut=default.bin TEXTURE_3D RGBA8 2 2 2 RGBA UNSIGNED_BYTE
            """;
        Files.writeString(root.resolve("shaders.properties"), global);
        assertLutPixel(root, id, 33, 61, 121);
        Files.writeString(root.resolve("shaders.properties"), global
            + "texture.gbuffers.lut=lut.bin TEXTURE_3D RGBA8 2 2 2 RGBA UNSIGNED_BYTE\n");
        if (id == ProgramId.Final) {
            assertLutPixel(root, id, 33, 61, 121);
        } else {
            assertLutPixel(root, id, 217, 95, 41);
        }
    }

    private static byte[] volumeWithSample(int rgba) {
        var volume = ByteBuffer.allocate(2 * 2 * 2 * Integer.BYTES);
        volume.asIntBuffer().put(new int[] {
            0xFF0000FF, 0x00FF00FF, 0x0000FFFF, 0xFFFF00FF,
            0x00FFFFFF, rgba, 0x000000FF, 0xFFFFFFFF
        });
        return volume.array();
    }

    @Test
    void volumeOverrideLeavesAnOrdinary2dSamplerWithTheSameNameAlone(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("gbuffers_textured.vsh"), VERTEX);
        Files.writeString(root.resolve("gbuffers_textured.fsh"), """
            #version 130
            uniform sampler2D lut;
            void main() { gl_FragColor = texelFetch(lut, ivec2(0), 0); }
            """);
        Files.write(root.resolve("lut.bin"), volumeWithSample(0xD95F29FF));
        Files.write(root.resolve("ordinary.bin"), new byte[]{23, 67, 91, -1});
        Files.writeString(root.resolve("shaders.properties"), """
            texture.noise=minecraft:dynamic/lightmap_1
            texture.gbuffers.lut=lut.bin TEXTURE_3D RGBA8 2 2 2 RGBA UNSIGNED_BYTE
            customTexture.lut=ordinary.bin TEXTURE_2D RGBA8 1 1 RGBA UNSIGNED_BYTE
            """);
        assertLutPixel(root, ProgramId.Textured, 23, 67, 91);
    }

    private static void assertLutPixel(Path root, ProgramId id, int red, int green, int blue) throws IOException {
        var pack = new ShaderPack(root, List.of());
        var programs = pack.getProgramSetForFolder(null);
        var source = programs.get(id).orElseThrow();
        var map = programs.getPackDirectives().getTextureMap();
        var stages = switch (id) {
            case Basic -> TransformPatcher.patchLine(source, TransformTestSupport.TEX_LM, false, LineMode.WIDE);
            case Line -> TransformPatcher.patchLine(source, TransformTestSupport.TEX_LM, false, LineMode.PACK);
            case Terrain, ShadowSolid -> TransformPatcher.patchCeleritasTerrain(source, id == ProgramId.Terrain);
            case DhTerrain, DhShadow -> TransformPatcher.patchDHTerrain(source, map);
            case DhGeneric -> TransformPatcher.patchDHGeneric(source, map);
            case Final -> TransformPatcher.patchComposite(source, TextureStage.COMPOSITE_AND_FINAL, map);
            default -> TransformPatcher.patchAttributes(source, TransformTestSupport.TEX_LM,
                id == ProgramId.Entities ? Instancing.TEMPLATE : Instancing.NONE, id == ProgramId.Shadow);
        };
        var textures = new CustomTextureManager(programs.getPackDirectives(), pack.getCustomTextureDataMap(),
            pack.getIrisCustomTextureDataMap(), pack.getCustomNoiseTexture());
        try {
            int program = link(stages);
            try {
                GL20.glUseProgram(program);
                var builder = ProgramSamplers.builder(program, IrisSamplers.WORLD_RESERVED_TEXTURE_UNITS);
                IrisSamplers.addCustomTextures(builder, textures.getIrisCustomTextures());
                builder.build().update();
                assertPixel(red, green, blue);
            } finally {
                ProgramSamplers.clearActiveSamplers();
                GL20.glUseProgram(0);
                GLSMPrograms.glDeleteProgram(program);
            }
        } finally {
            textures.destroy();
        }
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
