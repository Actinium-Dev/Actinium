package com.gtnewhorizons.angelica.glsm;

import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.sampler.GlSampler;
import net.coderbot.iris.gl.sampler.SamplerHolder;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.gl.state.MultiListenerNotifier;
import net.coderbot.iris.gl.texture.TextureAccess;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.gl.texture.TextureWrapper;
import net.coderbot.iris.gl.uniform.UniformUpdateFrequency;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.samplers.IrisSamplers;
import net.coderbot.iris.shaderpack.ConstDirectiveParser;
import net.coderbot.iris.shaderpack.DispatchingDirectiveHolder;
import net.coderbot.iris.shaderpack.PackShadowDirectives;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shadows.ShadowRenderTargets;
import net.minecraft.client.renderer.texture.AbstractTexture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GLCapabilitiesOverride;
import org.mockito.MockMakers;

import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class ShadowSamplerGLTest extends GLStateManagerIntegrationFixture.WithDisplay {
    private ShadowRenderTargets targets;

    @BeforeAll
    static void initializeGlsm() {
        GLStateManager.bindDisplayContext(new Object(), context);
        installDefaultGlsmConfig();
        GLStateManager.registerClientRenderThread();
        // SDL owns the test context, so Outlands cannot discover its version through Display.
        assumeTrue(GL.getCapabilities().OpenGL33);
        var previous = GLCapabilitiesOverride.get();
        GLCapabilitiesOverride.set(Set.of("OpenGL33"));
        try {
            GLStateManager.preInit(WINDOW_WIDTH, WINDOW_HEIGHT);
        } finally {
            GLCapabilitiesOverride.set(previous);
        }
        RenderSystem.initRenderer();
        GLStateManager.markSplashComplete("ShadowSamplerGLTest");
        assertTrue(RenderSystem.supportsSamplerObjects());
        IrisSamplers.initRenderer();
    }

    private void setup(String directives) {
        var settings = new PackShadowDirectives(ShaderProperties.empty());
        var holder = new DispatchingDirectiveHolder();
        settings.acceptDirectives(holder);
        ConstDirectiveParser.findDirectives(directives).forEach(holder::processDirective);
        var pipeline = mock(WorldRenderingPipeline.class, withSettings().mockMaker(MockMakers.PROXY));
        targets = new ShadowRenderTargets(pipeline, 2, settings);
        uploadDepth(targets.getDepthTexture().getTextureId(), 0.25f, 0.75f);
        uploadDepth(targets.getDepthTextureNoTranslucents().getTextureId(), 0.625f, 0.625f);
    }

    @AfterEach
    void releaseTargets() {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        if (targets != null) targets.destroy();
    }

    private static void uploadDepth(int texture, float left, float right) {
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        var depth = BufferUtils.createFloatBuffer(4);
        depth.put(left).put(right).put(left).put(right).flip();
        GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 2, 2, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, depth);
        // A distinct mip makes sampling a filtered level observable even on a two-texel shadow map.
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 1, GL11.GL_DEPTH_COMPONENT, 1, 1, 0,
            GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, BufferUtils.createFloatBuffer(1).put(0, right));
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
    }

    @Test
    void separateSamplersKeepNearestBaseDepthAndFilteredComparisons() {
        setup("""
            const bool shadowHardwareFiltering = true;
            const bool shadowtex0Mipmap = true;
            const bool shadowtex1Nearest = true;
            """);
        float[] color = draw(true, null, """
            uniform sampler2D shadowtex0, shadowtex1;
            uniform sampler2DShadow shadowtex0HW, shadowtex1HW;
            void main() {
                vec2 uv = vec2(0.375, 0.25);
                result = vec4(textureLod(shadowtex0, uv, 1.0).r,
                    textureLod(shadowtex0HW, vec3(uv, 0.5), 0.0),
                    textureLod(shadowtex0HW, vec3(uv, 0.5), 1.0),
                    texture(shadowtex1, uv).r * texture(shadowtex1HW, vec3(uv, 0.5)));
            }
            """);
        assertArrayEquals(new float[]{0.25f, 0.25f, 1f, 0.625f}, color, 0.005f);
    }

    @Test
    void legacyAliasCanCompareWhileTheOriginalReadsFilteredDepth() {
        setup("""
            const bool shadowHardwareFiltering0 = true;
            const bool shadowtex0Mipmap = true;
            """);
        float[] color = draw(false, null, """
            uniform sampler2D shadowtex0;
            uniform sampler2DShadow shadow;
            void main() {
                vec2 uv = vec2(0.375, 0.25);
                result = vec4(textureLod(shadowtex0, uv, 0.0).r,
                    textureLod(shadow, vec3(uv, 0.5), 0.0),
                    textureLod(shadowtex0, uv, 1.0).r,
                    textureLod(shadow, vec3(uv, 0.5), 1.0));
            }
            """);
        assertArrayEquals(new float[]{0.375f, 0.25f, 0.75f, 1f}, color, 0.005f);
    }

    @Test
    void waterAliasMovesShadowToSecondMapAndItsTypeControlsComparison() {
        setup("const bool shadowtex1Nearest = true;\n");
        float[] color = draw(false, null, """
            uniform sampler2D shadowtex0, watershadow, shadow;
            uniform sampler2DShadow shadowtex1;
            void main() {
                result = vec4(texture(shadowtex0, vec2(0.25)).r, texture(watershadow, vec2(0.75)).r,
                    texture(shadow, vec2(0.25)).r, texture(shadowtex1, vec3(0.25, 0.25, 0.5)));
            }
            """);
        assertArrayEquals(new float[]{0.25f, 0.75f, 0.625f, 1f}, color, 0.005f);
    }

    @ParameterizedTest
    @ValueSource(strings = {"shadowtex1", "shadowtex1HW", "watershadow"})
    void secondaryShadowDepthIsCopiedOnlyForLinkedDepthReaders(String reader) {
        setup("const bool shadowHardwareFiltering1 = true;\n");
        var custom = new TextureWrapper(targets.get(0)::getMainTexture, TextureType.TEXTURE_2D);
        uploadColor(targets.get(0).getMainTexture(), 1, 1);
        assertArrayEquals(new float[]{1, 0, 0, 1}, draw(true, null, """
            uniform sampler2D shadowtex1;
            void main() { result = texture(shadowtex1, vec2(0.25)); }
            """, Object2ObjectMaps.singleton("shadowtex1", custom), null), 0.005f);
        targets.capturePreTranslucentDepth();
        String sample = switch (reader) {
            case "shadowtex1HW" -> """
                uniform sampler2DShadow shadowtex1HW;
                void main() { result = vec4(texture(shadowtex1HW, vec3(0.25, 0.25, 0.5))); }
                """;
            case "watershadow" -> """
                uniform sampler2D watershadow, shadow;
                void main() { result = vec4(texture(shadow, vec2(0.25)).r, texture(watershadow, vec2(0.75)).r, 0, 1); }
                """;
            default -> """
                uniform sampler2D shadowtex1;
                void main() { result = texture(shadowtex1, vec2(0.25)); }
                """;
        };
        boolean compare = reader.equals("shadowtex1HW");
        assertEquals(compare ? 1f : 0.625f, draw(true, null, sample)[0], 0.005f);
        targets.capturePreTranslucentDepth();
        assertEquals(compare ? 0f : 0.25f, draw(true, null, sample)[0], 0.005f);
    }

    @Test
    void colorSamplersPreserveNearestAndFollowTheSelectedSide() {
        setup("const bool shadowcolor0Nearest = true;\n");
        var target = targets.get(0);
        uploadColor(target.getMainTexture(), 0.25f, 0.75f);
        uploadColor(target.getAltTexture(), 0.75f, 0.25f);
        String fragment = """
            uniform sampler2D shadowcolor, shadowcolor0;
            void main() {
                vec2 uv = vec2(0.375, 0.25);
                result = vec4(texture(shadowcolor, uv).r, texture(shadowcolor0, uv).r, 0.0, 1.0);
            }
            """;
        targets.flip(0);
        assertArrayEquals(new float[]{0.75f, 0.75f, 0f, 1f}, draw(true, null, fragment), 0.005f);
        assertArrayEquals(new float[]{0.25f, 0.25f, 0f, 1f}, draw(true, IntSets.EMPTY_SET, fragment), 0.005f);
    }

    @Test
    void shadowColorOverridesFollowBothNamesOnOneTextureUnit() {
        setup("");
        var target = targets.get(0);
        uploadColor(target.getMainTexture(), 0.25f, 0.25f);
        uploadColor(target.getAltTexture(), 0.75f, 0.75f);
        var custom = new TextureWrapper(target::getAltTexture, TextureType.TEXTURE_2D);
        String fragment = """
            uniform sampler2D shadowcolor, shadowcolor0;
            void main() {
                vec2 uv = vec2(0.25);
                result = vec4(texture(shadowcolor, uv).r, texture(shadowcolor0, uv).r, 0, 1);
            }
            """;
        for (String alias : new String[]{"shadowcolor", "shadowcolor0"}) {
            var overrides = Object2ObjectMaps.<String, TextureAccess>singleton(alias, custom);
            assertArrayEquals(new float[]{0.75f, 0.75f, 0, 1}, draw(false, null, fragment, overrides, () -> {
                int program = GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM);
                int legacy = GLSMPrograms.glGetUniformLocation(program, "shadowcolor");
                int indexed = GLSMPrograms.glGetUniformLocation(program, "shadowcolor0");
                assertEquals(GLStateManager.glGetUniformi(program, legacy), GLStateManager.glGetUniformi(program, indexed));
            }), 0.005f);
        }
    }

    @Test
    void firstShadowProgramCanReadAnAttachmentBeforeItsFramebufferIsCreated() {
        float[] color = draw("""
            uniform sampler2D shadowcolor0;
            void main() { result = texture(shadowcolor0, vec2(0.25)); }
            """, IrisSamplers.WORLD_RESERVED_TEXTURE_UNITS, Object2ObjectMaps.emptyMap(),
            samplers -> IrisSamplers.addShadowSamplers(samplers, () -> {
                setup("");
                uploadColor(targets.get(0).getMainTexture(), 0.25f, 0.75f);
                return targets;
            }, false), null);
        assertArrayEquals(new float[]{0.25f, 0, 0, 1}, color, 0.005f);
    }

    private static void uploadColor(int texture, float left, float right) {
        var data = BufferUtils.createFloatBuffer(16);
        for (float red : new float[]{left, right, left, right}) data.put(red).put(0).put(0).put(1);
        data.flip();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 2, 2, GL11.GL_RGBA, GL11.GL_FLOAT, data);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
    }

    @Test
    void dynamicOverrideKeepsItsOwnFilteringAndTracksTextureChanges() {
        setup("""
            const bool shadowHardwareFiltering0 = true;
            const bool shadowtex0Mipmap = true;
            """);
        uploadColor(targets.get(0).getMainTexture(), 0.25f, 0.75f);
        uploadColor(targets.get(0).getAltTexture(), 0.75f, 0.25f);
        var custom = new TextureWrapper(() -> targets.getColorTextureId(0), TextureType.TEXTURE_2D);
        float[] color = draw(true, null, """
            uniform sampler2D shadowtex0;
            uniform sampler2DShadow shadowtex0HW;
            void main() {
                vec2 uv = vec2(0.375, 0.25);
                result = vec4(texture(shadowtex0, uv).r, texture(shadowtex0HW, vec3(uv, 0.5)), 0.0, 1.0);
            }
            """, Object2ObjectMaps.singleton("shadowtex0", custom), () -> {
                assertArrayEquals(new float[]{0.375f, 0.25f, 0f, 1f}, drawPixel(), 0.005f);
                targets.flip(0);
            });
        assertArrayEquals(new float[]{0.625f, 0.25f, 0f, 1f}, color, 0.005f);
    }

    @Test
    void packPbrOverrideKeepsItsFilterAndIgnoresAlbedoNotifications() {
        setup("");
        uploadColor(targets.get(0).getMainTexture(), 0.25f, 0.75f);
        uploadColor(targets.get(0).getAltTexture(), 0.75f, 0.25f);
        var custom = new TextureWrapper(() -> targets.getColorTextureId(0), TextureType.TEXTURE_2D);
        var albedoChange = new MultiListenerNotifier();
        var nearest = new GlSampler(false, false, false, false);
        try {
            float[] color = draw("""
                uniform sampler2D normals, specular;
                void main() {
                    vec2 uv = vec2(0.375, 0.25);
                    result = vec4(texture(normals, uv).r, texture(specular, uv).r, 0, 1);
                }
                """, IrisSamplers.WORLD_RESERVED_TEXTURE_UNITS, Object2ObjectMaps.singleton("specular", custom),
                samplers -> {
                    for (String name : new String[]{"normals", "specular"}) {
                        samplers.addDynamicSampler(TextureType.TEXTURE_2D, () -> targets.getColorTextureId(0),
                            albedoChange, nearest, name);
                    }
                }, () -> {
                    assertArrayEquals(new float[]{0.25f, 0.375f, 0, 1}, drawPixel(), 0.005f);
                    targets.flip(0);
                    albedoChange.run();
                    assertArrayEquals(new float[]{0.75f, 0.375f, 0, 1}, drawPixel(), 0.005f);
                });
            assertArrayEquals(new float[]{0.75f, 0.625f, 0, 1}, color, 0.005f);
        } finally {
            nearest.delete();
        }
    }

    @Test
    void onlyLivePbrInputsRequireAlbedoMaps() {
        setup("");
        var pipeline = mock(WorldRenderingPipeline.class, withSettings().mockMaker(MockMakers.PROXY));
        var white = mock(AbstractTexture.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        var target = targets.get(0);
        uploadColor(target.getMainTexture(), 0.25f, 0.25f);
        uploadColor(target.getAltTexture(), 0.75f, 0.75f);
        when(pipeline.getCurrentSpecularTexture()).thenReturn(target.getMainTexture());
        when(pipeline.getCurrentNormalTexture()).thenReturn(target.getMainTexture());
        var override = new TextureWrapper(target::getAltTexture, TextureType.TEXTURE_2D);
        var overrides = Object2ObjectMaps.<String, TextureAccess>singleton("specular", override);
        String fragment = """
            uniform sampler2D specular, normals;
            void main() {
                result = vec4(texture(specular, vec2(0.25)).r, %s, 0, 1);
            }
            """;
        var units = IrisSamplers.WORLD_RESERVED_TEXTURE_UNITS;
        var availability = InputAvailability.of(true, true);
        assertArrayEquals(new float[]{0.75f, 0, 0, 1}, draw(fragment.formatted("0"), units, overrides, samplers -> {
            assertFalse(IrisSamplers.hasPBRSamplers(samplers));
            IrisSamplers.addLevelSamplers(samplers, pipeline, white, availability);
        }, null), 0.005f);
        assertArrayEquals(new float[]{0.75f, 0.25f, 0, 1}, draw(fragment.formatted("texture(normals, vec2(0.25)).r"),
            units, overrides, samplers -> {
                assertTrue(IrisSamplers.hasPBRSamplers(samplers));
                IrisSamplers.addLevelSamplers(samplers, pipeline, white, availability);
            }, null), 0.005f);
        assertArrayEquals(new float[]{0.25f, 0, 0, 1}, draw(fragment.formatted("0"), units, Object2ObjectMaps.emptyMap(), samplers -> {
            assertTrue(IrisSamplers.hasPBRSamplers(samplers));
            IrisSamplers.addLevelSamplers(samplers, pipeline, white, availability);
        }, null), 0.005f);
    }

    @Test
    void validatesFullUniformNamesAlongsideComparisonAndRegularSamplers() {
        setup("const bool shadowHardwareFiltering = true;");
        String name = "shadowStrength_" + "v".repeat(128);
        String fragment = """
            #version 150
            uniform sampler2D shadowtex0;
            uniform sampler2DShadow shadowtex0HW;
            uniform float %1$s;
            uniform float gain;
            out vec4 result;
            void main() {
                vec2 uv = vec2(0.375, 0.25);
                result = vec4(texture(shadowtex0, uv).r, texture(shadowtex0HW, vec3(uv, 0.5)), gain + %1$s, 1.0);
            }
            """.formatted(name);
        try (var builder = ProgramBuilder.begin("full_uniform_name", VERTEX, null, fragment,
                IrisSamplers.COMPOSITE_RESERVED_TEXTURE_UNITS)) {
            var samplers = ProgramSamplers.customTextureSamplerInterceptor(builder, Object2ObjectMaps.emptyMap());
            IrisSamplers.addShadowSamplers(samplers, targets, null, true);
            builder.uniform1i(UniformUpdateFrequency.ONCE, name, () -> 1);
            builder.uniform1f(UniformUpdateFrequency.ONCE, "gain", () -> 0.5f);
            var program = builder.build();
            int vao = GLSMVertexInput.glGenVertexArrays();
            try {
                targets.createColorFramebuffer(IntSets.EMPTY_SET, new int[]{1}).bind();
                GLSMRasterizer.glViewport(0, 0, 2, 2);
                GLSMVertexInput.glBindVertexArray(vao);
                program.use();
                assertArrayEquals(new float[]{0.25f, 0.25f, 0.5f, 1f}, drawPixel(), 0.005f);
            } finally {
                Program.unbind();
                RenderSystem.unbindAllSamplers();
                GLSMVertexInput.glBindVertexArray(0);
                GLSMVertexInput.glDeleteVertexArrays(vao);
                program.destroy();
            }
        }
    }

    @Test
    void rejectsComparisonsOnColorAttachments() {
        setup("");
        assertThrows(IllegalArgumentException.class, () -> draw(false, null, """
            uniform sampler2DShadow shadowcolor0;
            void main() {
                result = vec4(texture(shadowcolor0, vec3(0.5)));
            }
            """));
    }

    private float[] draw(boolean separate, IntSet flipped, String fragment) {
        return draw(separate, flipped, fragment, Object2ObjectMaps.emptyMap(), null);
    }

    @Test
    void levelSamplersRespectWorldUnitsMissingInputsAndPackOverrides() {
        setup("");
        var pipeline = mock(WorldRenderingPipeline.class, withSettings().mockMaker(MockMakers.PROXY));
        var white = mock(AbstractTexture.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(white.getGlTextureId()).thenReturn(targets.getOrCreate(1).getMainTexture());
        uploadColor(white.getGlTextureId(), 1, 1);
        var target = targets.get(0);
        uploadColor(target.getMainTexture(), 0.25f, 0.25f);
        uploadColor(target.getAltTexture(), 0.75f, 0.75f);
        String fragment = """
            uniform sampler2D u_MainSampler, Sampler0, Sampler2, lightmap;
            void main() {
                vec2 uv = vec2(0.25);
                result = vec4(texture(u_MainSampler, uv).r, texture(Sampler0, uv).r,
                    texture(Sampler2, uv).r, texture(lightmap, uv).r);
            }
            """;
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, target.getAltTexture());
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, target.getMainTexture());
        var world = IrisSamplers.WORLD_RESERVED_TEXTURE_UNITS;
        Consumer<SamplerHolder> textured = samplers ->
            IrisSamplers.addLevelSamplers(samplers, pipeline, white, InputAvailability.of(true, true));
        assertArrayEquals(new float[]{0.25f, 0.25f, 0.75f, 0.75f},
            draw(fragment, world, Object2ObjectMaps.emptyMap(), textured, null), 0.005f);
        assertArrayEquals(new float[]{1, 1, 1, 1},
            draw(fragment, world, Object2ObjectMaps.emptyMap(), samplers ->
                IrisSamplers.addLevelSamplers(samplers, pipeline, white, InputAvailability.of(false, false)), null), 0.005f);
        var custom = new TextureWrapper(white::getGlTextureId, TextureType.TEXTURE_2D);
        assertArrayEquals(new float[]{1, 1, 0.75f, 0.75f},
            draw(fragment, world, Object2ObjectMaps.singleton("gtexture", custom), textured, null), 0.005f);
        assertEquals(target.getMainTexture(), GLSMTextures.getBoundTextureForServerState());
        String unknown = """
            uniform sampler2D packAlias[2], lightmap;
            void main() {
                vec2 uv = vec2(0.25);
                result = vec4(texture(packAlias[0], uv).r, texture(packAlias[1], uv).r,
                    texture(lightmap, uv).r, 1);
            }
            """;
        assertArrayEquals(new float[]{1, 1, 0.75f, 1},
            draw(unknown, world, Object2ObjectMaps.singleton("gtexture", custom), textured, null), 0.005f);
        assertArrayEquals(new float[]{0.25f, 0.25f, 0.75f, 1},
            draw(unknown, world, Object2ObjectMaps.emptyMap(), textured, null), 0.005f);
        var unused = new TextureWrapper(() -> { throw new AssertionError("Unreferenced override"); }, TextureType.TEXTURE_2D);
        assertArrayEquals(new float[]{0.75f, 0, 0, 1}, draw("""
            uniform sampler2D lightmap;
            void main() { result = texture(lightmap, vec2(0.25)); }
            """, world, Object2ObjectMaps.singleton("gtexture", unused), textured, null), 0.005f);
    }

    private static final String VERTEX = """
            #version 150
            void main() {
                vec2 corner = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
            }
            """;

    private float[] draw(boolean separate, IntSet flipped, String fragment,
                         Object2ObjectMap<String, TextureAccess> overrides, Runnable betweenDraws) {
        return draw(fragment, IrisSamplers.COMPOSITE_RESERVED_TEXTURE_UNITS, overrides,
            samplers -> IrisSamplers.addShadowSamplers(samplers, targets, flipped, separate), betweenDraws);
    }

    private float[] draw(String fragment, IntSet reserved, Object2ObjectMap<String, TextureAccess> overrides,
                         Consumer<SamplerHolder> register, Runnable betweenDraws) {
        int program = ProgramBuilder.compileGraphics("level_samplers", null, VERTEX,
            null, null, null, "#version 150\nout vec4 result;\n" + fragment,
            GLSMPrograms::glShaderSource, ProgramCreator::bindDefaultAttributes);
        int vao = GLSMVertexInput.glGenVertexArrays();
        try {
            var builder = ProgramSamplers.builder(program, reserved);
            var samplers = ProgramSamplers.customTextureSamplerInterceptor(builder, overrides);
            register.accept(samplers);
            targets.createColorFramebuffer(IntSets.EMPTY_SET, new int[]{1}).bind();
            GLSMRasterizer.glViewport(0, 0, 2, 2);
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMPrograms.glUseProgram(program);
            var bindings = builder.build();
            bindings.update();
            if (betweenDraws != null) {
                betweenDraws.run();
                bindings.update();
            }
            return drawPixel();
        } finally {
            ProgramSamplers.clearActiveSamplers();
            RenderSystem.unbindAllSamplers();
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMVertexInput.glBindVertexArray(0);
            GLSMVertexInput.glDeleteVertexArrays(vao);
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    private static float[] drawPixel() {
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        var pixel = BufferUtils.createFloatBuffer(4);
        GLSMFramebuffer.glReadPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixel);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        return new float[]{pixel.get(0), pixel.get(1), pixel.get(2), pixel.get(3)};
    }
}
