package dhj.embeddedt.embeddium.impl.render.chunk;

import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.states.PixelStoreState;
import dhj.embeddedt.embeddium.api.shader.ShaderProvider;
import dhj.embeddedt.embeddium.api.shader.ShaderProviderHolder;
import dhj.embeddedt.embeddium.impl.gl.device.RenderDevice;
import dhj.embeddedt.embeddium.impl.gl.shader.GlProgram;
import dhj.embeddedt.embeddium.impl.gl.shader.GlShader;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderConstants;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderParser;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderType;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.fog.FogService;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkFogMode;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderComponent;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderEnvironment;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderInterface;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderOptions;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.DefaultChunkShaderInterface;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.sampling.AtlasEdgeMask;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.sampling.TerrainSampling;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import dhj.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import dhj.embeddedt.embeddium.impl.texture.TexelSampling;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TerrainSamplingGLTest extends GLStateManagerIntegrationFixture {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void precompilesAndReusesDefaultTerrainProgramsOnlyWithoutAnActivePack(boolean packActive) {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        var solid = TerrainRenderPass.builder().name("solid").vertexType(ChunkMeshFormats.VANILLA_LIKE)
                .primitiveType(QuadPrimitiveType.TRIANGULATED).build();
        var cutout = TerrainRenderPass.builder().name("cutout").vertexType(ChunkMeshFormats.VANILLA_LIKE)
                .primitiveType(QuadPrimitiveType.TRIANGULATED).fragmentDiscard(true).build();
        var solidMaterial = new Material(solid, AlphaCutoffParameter.ZERO, false);
        var cutoutMaterial = new Material(cutout, AlphaCutoffParameter.ZERO, false);
        var config = new RenderPassConfiguration<>(Map.of("solid", solidMaterial), Map.of("solid", List.of(solid)),
                solidMaterial, cutoutMaterial, solidMaterial, solidMaterial, Map.of("cutout", cutoutMaterial));
        var fog = new TestFog();
        var previousProvider = ShaderProviderHolder.getProvider();
        var provider = mock(ShaderProvider.class);
        when(provider.isShadersEnabled()).thenReturn(packActive);
        ShaderProviderHolder.setProvider(provider);

        RenderDevice.enterManagedCode();
        try (var commands = RenderDevice.INSTANCE.createCommandList()) {
            var renderer = new PrecompileTestRenderer(config, fog);
            try {
                renderer.precompileDefaultPrograms();
                if (packActive) {
                    assertTrue(renderer.compiled.isEmpty());
                    return;
                }

                assertEquals(2, renderer.compiled.size());
                fog.mode = ChunkFogMode.SMOOTH;
                for (var pass : List.of(solid, cutout)) {
                    var warmed = renderer.compiled.get(new ChunkShaderOptions(List.of(ChunkFogMode.SMOOTH), pass));
                    assertNotNull(warmed);
                    renderer.begin(pass);
                    try {
                        assertSame(warmed, renderer.activeProgram);
                    } finally {
                        renderer.end(pass);
                    }
                }
                assertEquals(2, renderer.compiled.size());
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                renderer.delete(commands);
            }
        } finally {
            RenderDevice.exitManagedCode();
            ShaderProviderHolder.setProvider(previousProvider);
        }
    }

    private static final class PrecompileTestRenderer extends DefaultChunkRenderer {
        private final Map<ChunkShaderOptions, GlProgram<ChunkShaderInterface>> compiled = new HashMap<>();

        private PrecompileTestRenderer(RenderPassConfiguration<?> configuration, FogService fog) {
            super(RenderDevice.INSTANCE, configuration, fog);
        }

        @Override
        protected GlProgram<ChunkShaderInterface> createShader(String path, ChunkShaderOptions options) {
            var program = super.createShader(path, options);
            this.compiled.put(options, program);
            return program;
        }

        @Override
        protected void configureShaderInterface(ChunkShaderInterface shader) {
        }
    }

    @ParameterizedTest
    @CsvSource({
            "NEAREST, true, false, 4", "NEAREST, true, true, 4",
            "LINEAR, true, false, 4", "LINEAR, true, true, 4",
            "LINEAR, false, false, 4", "LINEAR, false, true, 4", "LINEAR, false, false, 0"
    })
    void compilesTerrainAndCutoutPrograms(TexelSampling texels, boolean rgss, boolean anisotropic, int levels) {
        AtlasEdgeMask mask = AtlasEdgeMask.create(64, 32, levels, new int[] { 0, 0, 32, 16, 32, 0, 16, 16 });
        TerrainSampling sampling = new TerrainSampling.EdgeMasked(mask, anisotropic, rgss, texels);
        var solidPass = TerrainRenderPass.builder()
                .name("solid")
                .vertexType(ChunkMeshFormats.VANILLA_LIKE)
                .primitiveType(QuadPrimitiveType.TRIANGULATED)
                .fragmentDiscard(false)
                .build();
        var cutoutPass = TerrainRenderPass.builder()
                .name("cutout")
                .vertexType(ChunkMeshFormats.VANILLA_LIKE)
                .primitiveType(QuadPrimitiveType.TRIANGULATED)
                .fragmentDiscard(true)
                .build();

        try {
            assertCompiles(solidPass, sampling);
            assertCompiles(cutoutPass, sampling);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            sampling.delete();
        }
    }

    private static GlProgram<Void> motionProgram(ShaderConstants constants) {
        var vertex = new GlShader(ShaderType.VERTEX, "motion_probe.vsh", """
                #version 330 core
                uniform vec3 probe;
                out vec2 v_TexCoord;
                out float v_MaterialAlphaCutoff;
                out float v_MaterialUseMip;
                out vec4 v_Color;
                void main() {
                    vec2 corner = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                    gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
                    v_TexCoord = vec2((probe.x + (corner.x * 64.0 - 0.5) * probe.y) / 32.0, 0.5);
                    v_MaterialAlphaCutoff = 0.5;
                    v_MaterialUseMip = probe.z;
                    v_Color = vec4(1.0);
                }
                """);
        var fragment = ShaderLoader.loadShader(ShaderType.FRAGMENT, "actinium:blocks/block_layer_opaque.fsh", constants);
        try {
            return GlProgram.builder("terrain_motion").attachShader(vertex).attachShader(fragment).link(context -> null);
        } finally {
            vertex.delete();
            fragment.delete();
        }
    }

    @ParameterizedTest
    @CsvSource({"solid, ACTINIUM_SOLID_MINIFICATION", "translucent, ACTINIUM_TRANSLUCENT_MINIFICATION"})
    void movingStripesBlendBeforeTheFirstMipWithoutSofteningMagnifiedTexels(String name, String define) {
        var pass = TerrainRenderPass.builder().name(name)
                .vertexType(ChunkMeshFormats.COMPACT)
                .primitiveType(QuadPrimitiveType.TRIANGULATED)
                .extraDefines(Map.of(define, ""))
                .fragmentDiscard(false).build();
        assertCompiles(pass, TerrainSampling.NATIVE);
        var original = motionProgram(ShaderConstants.builder().build());
        var filtered = motionProgram(ShaderConstants.builder().add(define).build());
        int vao = GL30.glGenVertexArrays();
        int atlas = GLStateManager.glGenTextures();
        boolean depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        try {
            GL30.glBindVertexArray(vao);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
            GLStateManager.glActiveTexture(GL13.GL_TEXTURE0);
            GLStateManager.glBindTexture(GL11.GL_TEXTURE_2D, atlas);
            var pixels = BufferUtils.createIntBuffer(32 * 16);
            for (int i = 0; i < 32 * 16; ++i) {
                pixels.put(i % 32 >= 16 ? 0x00ff00ff : (i & 1) == 0 ? 0xff0000ff : 0x0000ffff);
            }
            GLStateManager.forcePixelUnpackState(PixelStoreState.DEFAULT);
            try {
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 32, 16, 0,
                        GL11.GL_RGBA, GL12.GL_UNSIGNED_INT_8_8_8_8, pixels.flip());
            } finally {
                GLStateManager.restorePixelUnpackState(PixelStoreState.DEFAULT);
            }
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 4);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST_MIPMAP_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
            for (float size : new float[] {0.875f, 1.0f, 1.25f}) {
                double before = stripeContrast(original, size);
                double after = stripeContrast(filtered, size);
                System.out.println(name + " stripe contrast at " + size + " texels/pixel: " + before + " -> " + after);
                assertTrue(before > 0.5 && after < before * 0.8);
            }
            assertEquals(1, stripeContrast(filtered, 0.5f), 0.01, "Magnified stripes stay sharp");
            assertEquals(0, stripeContrast(filtered, 4), 0.02, "Distant stripes average to purple");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            if (depth) GL11.glEnable(GL11.GL_DEPTH_TEST);
            filtered.unbind();
            filtered.delete();
            original.delete();
            GL30.glBindVertexArray(0);
            GL30.glDeleteVertexArrays(vao);
            GLStateManager.glDeleteTextures(atlas);
        }
    }

    private static double stripeContrast(GlProgram<Void> program, float size) {
        program.bind();
        GL20.glUniform1i(GL20.glGetUniformLocation(program.handle(), "u_BlockTex"), 0);
        int probe = GL20.glGetUniformLocation(program.handle(), "probe");
        var pixel = BufferUtils.createFloatBuffer(3);
        double sum = 0;
        for (int step = 0; step < 32; ++step) {
            GL20.glUniform3f(probe, 14.03125f + step / 16.0f, size, 1);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            GL11.glReadPixels(0, 0, 1, 1, GL11.GL_RGB, GL11.GL_FLOAT, pixel);
            assertEquals(0, pixel.get(1), 0.01, "Neighbor green");
            assertEquals(1, pixel.get(0) + pixel.get(2), 0.02, "Mean brightness");
            sum += Math.abs(pixel.get(0) - pixel.get(2));
        }
        return sum / 32;
    }

    private static void uploadWindowAtlas() {
        var texels = BufferUtils.createIntBuffer(32 * 16);
        for (int i = 0; i < 32 * 16; i++) {
            int x = i % 32;
            // Red mullion, transparent blue glass and an unrelated opaque green neighbor.
            texels.put(x >= 16 ? 0x00ff00ff : x == 7 ? 0xff0000ff : 0x0000ff00);
        }
        GLStateManager.forcePixelUnpackState(PixelStoreState.DEFAULT);
        try {
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 32, 16, 0,
                    GL11.GL_RGBA, GL12.GL_UNSIGNED_INT_8_8_8_8, texels.flip());
        } finally {
            GLStateManager.restorePixelUnpackState(PixelStoreState.DEFAULT);
        }
    }

    @Test
    void bloomEdgesPreserveEnergyAtSubpixelPositionsWithoutLeakingNeighborColors() {
        var pass = TerrainRenderPass.builder().name("bloom")
                .vertexType(ChunkMeshFormats.COMPACT).primitiveType(QuadPrimitiveType.TRIANGULATED)
                .extraDefines(Map.of("ACTINIUM_BLOOM_LEVELS", "4")).fragmentDiscard(true).build();
        assertCompiles(pass, TerrainSampling.NATIVE);
        var program = motionProgram(ShaderConstants.builder().add("USE_FRAGMENT_DISCARD")
                .add("ACTINIUM_BLOOM_LEVELS", "4").build());
        int vao = GL30.glGenVertexArrays(), atlas = GLStateManager.glGenTextures();
        boolean depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean blending = GL11.glIsEnabled(GL11.GL_BLEND);
        int src = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB);
        int dst = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
        int srcAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA);
        int dstAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
        var clear = BufferUtils.createFloatBuffer(4);
        GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, clear);
        try {
            GL30.glBindVertexArray(vao);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
            GLStateManager.glActiveTexture(GL13.GL_TEXTURE0);
            GLStateManager.glBindTexture(GL11.GL_TEXTURE_2D, atlas);
            uploadWindowAtlas();
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 4);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST_MIPMAP_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
            program.bind();
            GL20.glUniform1i(GL20.glGetUniformLocation(program.handle(), "u_BlockTex"), 0);
            int probe = GL20.glGetUniformLocation(program.handle(), "probe");
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glClearColor(0, 0, 0, 0);
            var pixel = BufferUtils.createFloatBuffer(3);
            for (int i = 0; i < 16; ++i) {
                float offset = i / 16f;
                float sum = 0;
                for (int x = 0; x < 2; x++) {
                    GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                    GL20.glUniform3f(probe, 6.5f + offset + x, 1, 2);
                    GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                    GL11.glReadPixels(0, 0, 1, 1, GL11.GL_RGB, GL11.GL_FLOAT, pixel);
                    assertEquals(0, pixel.get(1), 0.01, "Green neighbor");
                    assertEquals(0, pixel.get(2), 0.01, "Transparent blue");
                    assertEquals(x == 0 ? offset : 1 - offset, pixel.get(0), 0.02);
                    sum += pixel.get(0);
                }
                assertEquals(1, sum, 0.02);
            }
            assertEquals(0, redPixels(probe, 15.9375f, 1.2f, 2, 1));
            assertEquals(WINDOW_HEIGHT, redPixels(probe, 7.01f, 0.5f, 2, 1));
            assertEquals(0, redPixels(probe, 6.99f, 0.5f, 2, 1));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GL11.glClearColor(clear.get(0), clear.get(1), clear.get(2), clear.get(3));
            GL14.glBlendFuncSeparate(src, dst, srcAlpha, dstAlpha);
            if (!blending) GL11.glDisable(GL11.GL_BLEND);
            if (depth) GL11.glEnable(GL11.GL_DEPTH_TEST);
            program.unbind();
            program.delete();
            GL30.glBindVertexArray(0);
            GL30.glDeleteVertexArrays(vao);
            GLStateManager.glDeleteTextures(atlas);
        }
    }

    @Test
    void movingGlassRetainsThinLinesWithoutReadingAdjacentTiles() {
        var pass = TerrainRenderPass.builder().name("cutout")
                .vertexType(ChunkMeshFormats.COMPACT)
                .primitiveType(QuadPrimitiveType.TRIANGULATED)
                .extraDefines(Map.of("ACTINIUM_GLASS_COVERAGE", ""))
                .fragmentDiscard(true).build();
        assertCompiles(pass, TerrainSampling.NATIVE);
        var constants = ShaderConstants.builder().add("USE_FRAGMENT_DISCARD").add("ACTINIUM_GLASS_COVERAGE").build();
        int vao = GL30.glGenVertexArrays();
        int atlas = GLStateManager.glGenTextures();
        var program = motionProgram(constants);
        boolean depthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        var clear = BufferUtils.createFloatBuffer(4);
        GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, clear);
        try {
            GL30.glBindVertexArray(vao);
            GLStateManager.glActiveTexture(GL13.GL_TEXTURE0);
            GLStateManager.glBindTexture(GL11.GL_TEXTURE_2D, atlas);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            uploadWindowAtlas();
            program.bind();
            GL20.glUniform1i(GL20.glGetUniformLocation(program.handle(), "u_BlockTex"), 0);
            int probe = GL20.glGetUniformLocation(program.handle(), "probe");
            GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glClearColor(0, 0, 0, 0);
            double rawError = 0, filteredError = 0;
            for (int frame = 0; frame < 32; frame++) {
                float origin = 4.0f + frame / 16.0f;
                // At two texels per pixel the line should occupy half a column on average.
                rawError += Math.abs(32 - redPixels(probe, origin, 2, 0, 4));
                filteredError += Math.abs(32 - redPixels(probe, origin, 2, -2, 4));
                // When the window spans four texels a one-texel bar covers a quarter of the column.
                assertEquals(16, redPixels(probe, 6.125f + frame / 12.0f, 4, -2, 1), 3);
                assertEquals(redPixels(probe, origin, 0.25f, 0, 20),
                        redPixels(probe, origin, 0.25f, -2, 20), "Magnified edge");
            }
            assertTrue(rawError > 0 && filteredError < rawError / 3, "Motion error " + rawError + " -> " + filteredError);
            assertEquals(0, redPixels(probe, 15.9375f, 2, -2, 1), "Neighbor at atlas seam");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GL11.glClearColor(clear.get(0), clear.get(1), clear.get(2), clear.get(3));
            if (depthTest) GL11.glEnable(GL11.GL_DEPTH_TEST);
            program.unbind();
            program.delete();
            GL30.glBindVertexArray(0);
            GL30.glDeleteVertexArrays(vao);
            GLStateManager.glDeleteTextures(atlas);
        }
    }

    private static int redPixels(int probe, float origin, float footprint, float material, int columns) {
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        GL20.glUniform3f(probe, origin, footprint, material);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        var pixels = BufferUtils.createByteBuffer(columns * WINDOW_HEIGHT * 4);
        GL11.glReadPixels(0, 0, columns, WINDOW_HEIGHT, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        int red = 0;
        for (int i = 0; i < pixels.capacity(); i += 4) {
            assertEquals(0, pixels.get(i + 1), "Sampled green atlas neighbor");
            assertEquals(0, pixels.get(i + 2), "Transparent blue leaked");
            if (pixels.get(i) != 0) red++;
        }
        return red;
    }

    @Test
    void linearSamplingBlendsWithinSpritesAndPreservesMipThreeDetail() {
        var mask = Objects.requireNonNull(AtlasEdgeMask.create(32, 16, 4,
                new int[] { 0, 0, 16, 16, 16, 0, 16, 16 }));
        var sampling = new TerrainSampling.EdgeMasked(mask, false, false, TexelSampling.LINEAR);
        int atlas = GLStateManager.glGenTextures();
        int vao = GL30.glGenVertexArrays();
        try {
            GLStateManager.glActiveTexture(GL13.GL_TEXTURE1);
            GLStateManager.glBindTexture(GL11.GL_TEXTURE_2D, mask.handle());
            mask.upload();
            GLStateManager.glActiveTexture(GL13.GL_TEXTURE0);
            GLStateManager.glBindTexture(GL11.GL_TEXTURE_2D, atlas);
            uploadCheckerboardAndGreenNeighbor();
            GL30.glBindVertexArray(vao);

            var program = samplingProgram(sampling);
            try {
                program.bind();
                GL20.glUniform1i(GL20.glGetUniformLocation(program.handle(), "u_BlockTex"), 0);
                GL20.glUniform1i(GL20.glGetUniformLocation(program.handle(), "u_AtlasEdgeMask"), 1);
                int probe = GL20.glGetUniformLocation(program.handle(), "u_Probe");
                assertSample(probe, 8, 4, 0.25f, 0.5f, 0.5f);
                assertSample(probe, 15.9375f, 4, 0.25f, 0, 1);
                // The transparent blue quadrant must not tint the visible red edge.
                assertSample(probe, 4, 7.75f, 1, 1, 0);

                // Eight texels per pixel select the 2x2 checkerboard. Mip 4 would be solid purple.
                assertSample(probe, 4, 4, 8, 1, 0);
                assertSample(probe, 12, 4, 8, 0, 1);
                assertSample(probe, 4, 12, 8, 0, 1);
                assertSample(probe, 12, 12, 8, 1, 0);
                assertSample(probe, 6, 4, 8, 0.75f, 0.25f);
                assertSample(probe, 15.9375f, 4, 8, 0, 1);
                float mipThreeAndHalf = (float) Math.pow(2, 3.5);
                assertSample(probe, 4, 4, mipThreeAndHalf, 0.75f, 0.25f);
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                program.unbind();
                program.delete();
            }
        } finally {
            GL30.glBindVertexArray(0);
            GL30.glDeleteVertexArrays(vao);
            GLStateManager.glActiveTexture(GL13.GL_TEXTURE0);
            GLStateManager.glDeleteTextures(atlas);
            sampling.delete();
        }
    }

    private static void uploadCheckerboardAndGreenNeighbor() {
        var pixels = BufferUtils.createIntBuffer(32 * 16);
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 32; x++) {
                int checker = x / 8 == y / 8 ? 0xff0000ff : 0x0000ffff;
                if (x < 8 && y >= 8) {
                    checker = 0x0000ff00;
                }
                pixels.put(x < 16 ? checker : 0x00ff00ff);
            }
        }
        GLStateManager.forcePixelUnpackState(PixelStoreState.DEFAULT);
        try {
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 32, 16, 0,
                    GL11.GL_RGBA, GL12.GL_UNSIGNED_INT_8_8_8_8, pixels.flip());
        } finally {
            GLStateManager.restorePixelUnpackState(PixelStoreState.DEFAULT);
        }
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 4);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
    }

    private static GlProgram<Void> samplingProgram(TerrainSampling sampling) {
        var constants = ShaderConstants.builder().add("USE_FRAGMENT_DISCARD");
        sampling.addDefines(constants);
        String source = ShaderParser.parseShader("""
                #version 330 core
                #import <actinium:include/terrain_sampling.glsl>
                uniform sampler2D u_BlockTex;
                uniform vec3 u_Probe;
                out vec4 color;
                void main() {
                    vec2 texel = u_Probe.xy + (gl_FragCoord.xy - 0.5) * u_Probe.z;
                    color = _sample_terrain(u_BlockTex, texel / CELERITAS_ATLAS_SIZE, true);
                }
                """, ShaderLoader::getShaderSource, constants.build());
        var vertex = new GlShader(ShaderType.VERTEX, "sampling.vsh", """
                #version 330 core
                void main() {
                    vec2 corner = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                    gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
                }
                """);
        var fragment = new GlShader(ShaderType.FRAGMENT, "sampling.fsh", source);
        try {
            return GlProgram.builder("terrain_probe").attachShader(vertex).attachShader(fragment).link(context -> null);
        } finally {
            vertex.delete();
            fragment.delete();
        }
    }

    private static void assertSample(int probe, float x, float y, float texelsPerPixel, float red, float blue) {
        GL20.glUniform3f(probe, x, y, texelsPerPixel);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        var pixel = BufferUtils.createFloatBuffer(3);
        GL11.glReadPixels(0, 0, 1, 1, GL11.GL_RGB, GL11.GL_FLOAT, pixel);
        String position = " at (" + x + ", " + y + ")";
        assertEquals(0, pixel.get(1), 0.01f, "Neighbor green" + position);
        assertEquals(red, pixel.get(0), 0.01f, "Red" + position);
        assertEquals(blue, pixel.get(2), 0.01f, "Blue" + position);
    }

    @Test
    void atlasMaskUploadRestoresPixelUnpackState() {
        var original = GLStateManager.getPixelUnpackState();
        int activeUnit = GLStateManager.getActiveTextureUnit();
        int previousTexture = GLStateManager.getTextures().getTextureUnitBindings(activeUnit).getBinding();
        AtlasEdgeMask mask = Objects.requireNonNull(
                AtlasEdgeMask.create(32, 16, 2, new int[] { 0, 0, 16, 8 }));
        var testState = new PixelStoreState(8, 17, 2, 1,
                original.imageHeight(), original.skipImages(), original.swapBytes(), original.lsbFirst());

        try {
            GLStateManager.glBindTexture(GL11.GL_TEXTURE_2D, mask.handle());
            GLStateManager.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, testState.alignment());
            GLStateManager.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, testState.rowLength());
            GLStateManager.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, testState.skipRows());
            GLStateManager.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, testState.skipPixels());
            mask.upload();

            assertEquals(testState, GLStateManager.getPixelUnpackState());
            assertEquals(testState.alignment(), GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT));
            assertEquals(testState.rowLength(), GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH));
            assertEquals(testState.skipRows(), GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS));
            assertEquals(testState.skipPixels(), GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLStateManager.restorePixelUnpackState(testState);
            GLStateManager.glBindTexture(GL11.GL_TEXTURE_2D, previousTexture);
            GLStateManager.glActiveTexture(GL13.GL_TEXTURE0 + activeUnit);
            mask.delete();
        }
    }

    private static void assertCompiles(TerrainRenderPass pass, TerrainSampling sampling) {
        var options = new ChunkShaderOptions(List.of(ChunkFogMode.NONE), pass, sampling);
        var mode = pass.vertexFetchMode();
        Map<String, String> sources = mode.isPulled()
                ? VertexFetchGenerator.sources(pass.vertexType().getLayout(), 4, mode, false)
                : Map.of(VertexFetchGenerator.IMPORT_NAME, "");
        var vertex = ShaderLoader.loadShader(ShaderType.VERTEX, "actinium:blocks/block_layer_opaque.vsh",
                options.constants(), sources, VertexFetchGenerator.requiredExtensions(mode));
        var fragment = ShaderLoader.loadShader(ShaderType.FRAGMENT, "actinium:blocks/block_layer_opaque.fsh",
                options.constants());
        try {
            var builder = GlProgram.builder("terrain_sampling_test").attachShader(vertex).attachShader(fragment);
            int index = 0;
            for (var attribute : pass.vertexType().getVertexFormat().getAttributes()) {
                builder.bindAttribute(attribute.getName(), index++);
            }
            var program = builder.link(context -> new DefaultChunkShaderInterface(context, options,
                    new ChunkShaderEnvironment(new TestFog())));
            try {
                assertNotEquals(0, program.handle());
            } finally {
                program.delete();
            }
        } finally {
            vertex.delete();
            fragment.delete();
        }
    }

    private static final class TestFog implements FogService {
        private ChunkFogMode mode = ChunkFogMode.NONE;

        @Override public float getFogEnd() { return 32.0f; }
        @Override public float getFogStart() { return 16.0f; }
        @Override public float getFogDensity() { return 0.0f; }
        @Override public int getFogShapeIndex() { return FOG_SHAPE_SPHERICAL; }
        @Override public float getFogCutoff() { return getFogEnd(); }
        @Override public float[] getFogColor() { return new float[] { 0, 0, 1, 1 }; }
        @Override public ChunkShaderComponent.Factory<?> getFogMode() {
            return this.mode;
        }
    }

}
