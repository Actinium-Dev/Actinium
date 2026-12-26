package net.coderbot.iris.rendertarget;

import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.ints.Int2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import it.unimi.dsi.fastutil.ints.IntSets;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import net.coderbot.iris.gl.image.ImageLimits;
import net.coderbot.iris.gl.texture.DepthBufferFormat;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gl.texture.TextureAccess;
import net.coderbot.iris.pipeline.PatchedShaderPrinter;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.postprocess.BufferFlipper;
import net.coderbot.iris.postprocess.CenterDepthSampler;
import net.coderbot.iris.postprocess.CompositeRenderer;
import net.coderbot.iris.postprocess.ProgramBuildContext;
import net.coderbot.iris.shaderpack.ComputeSource;
import net.coderbot.iris.shaderpack.PackDirectivesFixtures;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ProgramSource;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import net.coderbot.iris.uniforms.FrameUpdateNotifier;
import net.coderbot.iris.uniforms.ViewportUniforms;
import org.joml.Vector2i;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.mockito.MockMakers;

import java.util.EnumMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class CompositeMipmapGLTest extends GLStateManagerIntegrationFixture {
    private static final int RED = 0xFF0000FF;
    private static final int GREEN = 0xFF00FF00;

    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("CompositeMipmapGLTest");
        GLStateManager.recreateDefaultVertexArray();
        var caps = GL.getCapabilities();
        RenderSystem.initializeGlslCapabilityForTesting(caps.OpenGL43 ? 430 : 150);
        RenderSystem.initializeFormatFallbackSupportForTesting(caps.OpenGL31, caps.OpenGL30);
        RenderSystem.initializeImageLoadStoreSupportForTesting(caps.OpenGL42);
    }

    @Test
    void onlyRegeneratesTheWrittenSideAndReenablesFilteringForCleanLevels() {
        RenderTarget target = RenderTarget.builder().setDimensions(4, 4).setNearestFiltering(true).build();
        try {
            int main = target.getMainTexture();
            int alt = target.getAltTexture();
            fill(main, 4, RED);
            fill(alt, 4, GREEN);
            target.setupMipmapping(false);
            target.setupMipmapping(true);
            target.resetMinFilter();
            assertEquals(GL11.GL_NEAREST, filter(alt));
            fill(main, 4, GREEN);
            fill(alt, 4, RED);
            target.markDirty(false);
            target.setupMipmapping(false);
            target.setupMipmapping(true);
            assertEquals(GREEN, levelOne(main, 4));
            assertEquals(GREEN, levelOne(alt, 4));
            assertEquals(GL11.GL_NEAREST_MIPMAP_NEAREST, filter(alt));
            target.markDirty(true);
            target.setupMipmapping(true);
            assertEquals(RED, levelOne(alt, 4));
            target.resize(new Vector2i(8, 8), List.of());
            fill(main, 8, RED);
            target.setupMipmapping(false);
            assertEquals(RED, levelOne(main, 8));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            target.destroy();
        }
    }

    @Test
    void signedMipmapsFollowTheResizedTextureOnBothSides() {
        var format = InternalTextureFormat.R32I;
        var target = RenderTarget.builder().setDimensions(3, 1).setInternalFormat(format).setPixelFormat(format.getPixelFormat()).build();
        try {
            for (var size : List.of(new Vector2i(3, 1), new Vector2i(1, 7))) {
                target.resize(size, List.of());
                for (boolean alt : new boolean[]{false, true}) {
                    int value = alt ? -123456791 : -123456789;
                    var row = BufferUtils.createIntBuffer(size.x * size.y);
                    row.put(row.capacity() / 2, value);
                    int texture = alt ? target.getAltTexture() : target.getMainTexture();
                    GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
                    GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, size.x, size.y, GL30.GL_RED_INTEGER, GL11.GL_INT, row);
                    target.setupMipmapping(alt);
                    var pixel = BufferUtils.createIntBuffer(1);
                    GL11.glGetTexImage(GL11.GL_TEXTURE_2D, size.x == 3 ? 1 : 2, GL30.GL_RED_INTEGER, GL11.GL_INT, pixel);
                    assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
                    assertEquals(value, pixel.get(0));
                }
            }
        } finally {
            target.destroy();
        }
    }

    @Test
    void finalSamplesWorldWritesEvenWhenCompositeHasNoPasses() {
        var directives = PackDirectivesFixtures.colortex0();
        var depth = new DepthTexture(4, 4, DepthBufferFormat.DEPTH24);
        var targets = new RenderTargets(depth, 4, 4, depth.getTextureId(), 0, DepthBufferFormat.DEPTH24, directives);
        var view = mock(WorldView.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        var previous = WorldViewBridge.setView(view);
        try {
            var composite = new CompositeRenderer(directives, new ProgramSource[0], new ComputeSource[0][],
                targets, null, null, null, new BufferFlipper(), null, null, new Int2BooleanOpenHashMap(), null, null);
            var inputs = new FinalPassInputs(ShaderProperties.empty().getTemporalDirectives(), targets, IntSets.singleton(0), null);
            inputs.setupMipmapping(0);
            assertEquals(0, targets.getCreatedTargetCount(), "An unused mipmap directive needs no storage");
            int alt = targets.getOrCreate(0).getAltTexture();
            fill(alt, 4, RED);
            inputs.setupMipmapping(0);
            assertEquals(RED, levelOne(alt, 4));
            fill(alt, 4, GREEN);
            composite.renderAll();
            inputs.setupMipmapping(0);
            assertEquals(GREEN, levelOne(alt, 4));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            WorldViewBridge.setView(previous);
            targets.destroy();
            depth.destroy();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void imageStoreOutsideDrawBuffersInvalidatesTheSampledSide(boolean preRaster) {
        assumeTrue(GL.getCapabilities().OpenGL43);
        String vertex = """
            #version 430
            void main() {
                vec2 position = vec2(gl_VertexID & 1, gl_VertexID >> 1);
                gl_Position = vec4(position * 2.0 - 1.0, 0.0, 1.0);
            }
            """;
        String fragment = """
            #version 430
            /* DRAWBUFFERS:1 */
            const bool colortex0MipmapEnabled = true;
            const bool colortex6MipmapEnabled = true;
            layout(location=0) out vec4 result;
            """ + (preRaster ? "void main() { result = vec4(0.0); }" : """
            layout(rgba8) writeonly uniform image2D colorimg0;
            void main() {
                imageStore(colorimg0, ivec2(gl_FragCoord.xy), vec4(0, 1, 0, 1));
                result = vec4(0.0);
            }
            """);
        var stages = new EnumMap<PatchShaderType, String>(PatchShaderType.class);
        stages.put(PatchShaderType.VERTEX, vertex);
        stages.put(PatchShaderType.FRAGMENT, fragment);
        if (preRaster) stages.put(PatchShaderType.COMPUTE, """
            // _vg_mode: composite-fsh
            #version 430
            layout(local_size_x=4,local_size_y=4) in;
            layout(rgba8) writeonly uniform image2D colorimg0;
            void main() { imageStore(colorimg0, ivec2(gl_GlobalInvocationID.xy), vec4(0, 1, 0, 1)); }
            """);
        var properties = ShaderProperties.empty();
        var programs = new ProgramSet(AbsolutePackPath.fromAbsolutePath("/"), path -> switch (path.getPathString()) {
            case "/composite.vsh" -> vertex;
            case "/composite.fsh" -> fragment;
            default -> null;
        }, properties, mock(ShaderPack.class, withSettings().mockMaker(MockMakers.SUBCLASS)));
        var depth = new DepthTexture(4, 4, DepthBufferFormat.DEPTH24);
        var targets = new RenderTargets(depth, 4, 4, depth.getTextureId(), 0, DepthBufferFormat.DEPTH24, programs.getPackDirectives());
        var previous = WorldViewBridge.setView(mock(WorldView.class, withSettings().mockMaker(MockMakers.SUBCLASS)));
        var uniforms = properties.getCustomUniforms().build(ViewportUniforms::addViewportUniforms);
        var noise = mock(TextureAccess.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(noise.getTextureId()).thenReturn(depth::getTextureId);
        var context = new ProgramBuildContext(targets, noise, new FrameUpdateNotifier(),
            mock(CenterDepthSampler.class, withSettings().mockMaker(MockMakers.SUBCLASS)), () -> null,
            Object2ObjectMaps.emptyMap(), uniforms, Set.of(), Object2ObjectMaps.emptyMap(), null, null);
        var limits = mock(ImageLimits.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(limits.getMaxImageUnits()).thenReturn(GL11.glGetInteger(GL42.GL_MAX_IMAGE_UNITS));
        try (var debugOutput = mockStatic(PatchedShaderPrinter.class); var imageLimits = mockStatic(ImageLimits.class)) {
            imageLimits.when(ImageLimits::get).thenReturn(limits);
            var composite = new CompositeRenderer(programs.getComposite(), programs.getCompositeCompute(),
                new BufferFlipper(), context, new Int2BooleanOpenHashMap(),
                Int2ObjectMaps.singleton(0, CompletableFuture.completedFuture(stages)), "composite", TextureStage.COMPOSITE_AND_FINAL);
            try {
                uniforms.optimise();
                uniforms.update();
                assertEquals(2, targets.getCreatedTargetCount(), "Only the image and the draw buffer are active");
                int texture = targets.get(0).getMainTexture();
                fill(texture, 4, RED);
                composite.renderAll();
                assertEquals(2, targets.getCreatedTargetCount(), "An unused mipmap request must not allocate colortex6");
                assertEquals(RED, levelOne(texture, 4));
                targets.get(0).setupMipmapping(false);
                assertEquals(GREEN, levelOne(texture, 4));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                composite.destroy();
            }
        } finally {
            WorldViewBridge.setView(previous);
            targets.destroy();
            depth.destroy();
        }
    }

    private static void fill(int texture, int size, int color) {
        var pixels = BufferUtils.createIntBuffer(size * size);
        while (pixels.hasRemaining()) pixels.put(color);
        pixels.flip();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, size, size, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
    }

    private static int levelOne(int texture, int size) {
        var pixels = BufferUtils.createIntBuffer(size * size / 4);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        return pixels.get(0);
    }

    private static int filter(int texture) {
        return RenderSystem.getTexParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER);
    }
}
