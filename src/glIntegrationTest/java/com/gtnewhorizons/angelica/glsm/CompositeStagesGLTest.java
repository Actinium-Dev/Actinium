package com.gtnewhorizons.angelica.glsm;

import com.google.common.collect.ImmutableList;
import it.unimi.dsi.fastutil.ints.Int2BooleanMaps;
import it.unimi.dsi.fastutil.ints.IntSets;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import net.coderbot.iris.features.FeatureFlags;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.gl.texture.TextureWrapper;
import net.coderbot.iris.pipeline.PatchedShaderPrinter;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.postprocess.BufferFlipper;
import net.coderbot.iris.postprocess.CompositeRenderer;
import net.coderbot.iris.rendertarget.WorldView;
import net.coderbot.iris.rendertarget.WorldViewBridge;
import net.coderbot.iris.samplers.IrisSamplers;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.include.IncludeGraph;
import net.coderbot.iris.shaderpack.option.ShaderPackOptions;
import net.coderbot.iris.shadows.ShadowCompositeRenderer;
import net.coderbot.iris.shadows.ShadowRenderTargets;
import net.coderbot.iris.uniforms.FrameUpdateNotifier;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import net.minecraft.client.shader.Framebuffer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GLCapabilitiesOverride;
import org.mockito.MockMakers;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class CompositeStagesGLTest extends GLStateManagerIntegrationFixture.WithDisplay {
    private static final int SIZE = 19;
    private ShadowRenderTargets targets;
    private ShadowCompositeRenderer renderer;

    @BeforeAll
    static void initialize() {
        GLStateManager.bindDisplayContext(new Object(), context);
        installDefaultGlsmConfig();
        GLStateManager.registerClientRenderThread();
        assumeTrue(GL.getCapabilities().OpenGL43);
        var previous = GLCapabilitiesOverride.get();
        GLCapabilitiesOverride.set(Set.of("OpenGL33", "OpenGL40", "OpenGL42", "OpenGL43"));
        try {
            GLStateManager.preInit(WINDOW_WIDTH, WINDOW_HEIGHT);
        } finally {
            GLCapabilitiesOverride.set(previous);
        }
        RenderSystem.initRenderer();
        RenderSystem.initializeGlslCapabilityForTesting(430);
        RenderSystem.initializeImageLoadStoreSupportForTesting(true);
        GLStateManager.markSplashComplete("CompositeStagesGLTest");
        IrisSamplers.initRenderer();
    }

    private void setupShadow(ProgramSet pack) {
        var pipeline = mock(WorldRenderingPipeline.class, withSettings().mockMaker(MockMakers.PROXY));
        when(pipeline.getTextureMap()).thenReturn(Object2ObjectMaps.emptyMap());
        var directives = pack.getPackDirectives();
        targets = new ShadowRenderTargets(pipeline, SIZE, directives.getShadowDirectives());
        try (var printer = mockStatic(PatchedShaderPrinter.class)) {
            renderer = new ShadowCompositeRenderer(pipeline, directives, pack.getShadowComposite(), pack.getShadowCompCompute(),
                targets, null, () -> IntSets.EMPTY_SET, null, new TextureWrapper(() -> 0, TextureType.TEXTURE_2D),
                new FrameUpdateNotifier(), Object2ObjectMaps.emptyMap(), Set.of(), Int2BooleanMaps.EMPTY_MAP,
                Object2ObjectMaps.emptyMap(), mock(CustomUniforms.class, withSettings().mockMaker(MockMakers.SUBCLASS)));
        }
    }

    @AfterEach
    void cleanup() {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        if (renderer != null) renderer.destroy();
        if (targets != null) targets.destroy();
    }

    @Test
    void suffixedShadowComputeUsesShadowExtentForRelativeAndDefaultDispatch() {
        String compute = """
            #version 430
            layout(local_size_x = 4, local_size_y = 2) in;
            layout(rgba8) writeonly uniform image2D shadowcolorimg0;
            %s
            void main() {
                if (all(equal(gl_GlobalInvocationID, uvec3(0))))
                    imageStore(shadowcolorimg0, ivec2(%d, 0), vec4(vec2(gl_NumWorkGroups.xy) / 255., 0., 1.));
            }
            """;
        setupShadow(programs(Map.of("/shadowcomp_a.csh", compute.formatted("", 0),
            "/shadowcomp_b.csh", compute.formatted("const vec2 workGroupsRender = vec2(0.5, 0.25);", 1)), ShaderProperties.empty()));
        var framebuffer = mock(Framebuffer.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        framebuffer.framebufferWidth = 32;
        framebuffer.framebufferHeight = 12;
        var view = mock(WorldView.class, withSettings().mockMaker(MockMakers.PROXY));
        when(view.framebuffer()).thenReturn(framebuffer);
        var previous = WorldViewBridge.setView(view);
        try {
            renderer.renderAll();
        } finally {
            WorldViewBridge.setView(previous);
        }
        GL42.glMemoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
        var pixels = BufferUtils.createByteBuffer(SIZE * SIZE * 4);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, targets.get(0).getMainTexture());
        GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        assertEquals(5, pixels.get(0));
        assertEquals(10, pixels.get(1));
        assertEquals(3, pixels.get(4));
        assertEquals(3, pixels.get(5));
    }

    @Test
    void emptyDeferredStageLeavesEntityOrderingIntact() {
        var programs = programs(Map.of(), ShaderProperties.empty());
        var renderer = new CompositeRenderer(programs.getPackDirectives(), programs.getDeferred(), programs.getDeferredCompute(),
            null, null, null, null, new BufferFlipper(), null, Object2ObjectMaps.emptyMap(), Int2BooleanMaps.EMPTY_MAP, null, null);
        try {
            assertFalse(renderer.hasPasses());
        } finally {
            renderer.destroy();
        }
    }

    private static ProgramSet shadowRaster(String outputs, ShaderProperties properties) {
        return programs(Map.of("/shadowcomp.vsh", """
            #version 120
            void main() { gl_Position = ftransform(); }
            """, "/shadowcomp.fsh", """
            #version 120
            /* RENDERTARGETS: %s */
            void main() {
                gl_FragData[0] = vec4(0.2, 0.0, 0.0, 1.0);
                gl_FragData[1] = vec4(0.4, 0.0, 0.0, 1.0);
            }
            """.formatted(outputs)), properties);
    }

    private int red(int index) {
        var pixels = BufferUtils.createByteBuffer(SIZE * SIZE * 4);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, targets.getColorTextureId(index));
        GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        return Byte.toUnsignedInt(pixels.get(0));
    }

    @Test
    void clearingSparseShadowTargetsLeavesUnusedTexturesUnallocated() {
        var pipeline = mock(WorldRenderingPipeline.class, withSettings().mockMaker(MockMakers.PROXY));
        when(pipeline.hasFeature(FeatureFlags.HIGHER_SHADOWCOLOR)).thenReturn(true);
        var settings = programs(Map.of("/final.fsh", """
            #version 120
            const bool shadowcolor0Clear = false;
            const vec4 shadowcolor3ClearColor = vec4(0.2, 0.0, 0.0, 1.0);
            const vec4 shadowcolor7ClearColor = vec4(0.4, 0.0, 0.0, 1.0);
            void main() { gl_FragColor = vec4(1.0); }
            """), ShaderProperties.empty()).getPackDirectives().getShadowDirectives();
        targets = new ShadowRenderTargets(pipeline, SIZE, settings);
        targets.createIfEmpty(7);
        targets.clearColorBuffers();
        int initialClear = GLSMFramebuffer.getDrawFramebuffer();
        assertEquals(102, red(7));
        for (int i = 1; i < 7; i++) assertNull(targets.get(i));

        targets.createFramebufferWritingToMain(new int[]{0, 7}).bind();
        GLSMBlend.glClearColor(0.6f, 0, 0, 1);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
        int original = GLSMFramebuffer.getDrawFramebuffer();
        targets.createIfEmpty(3);
        assertEquals(original, GLSMFramebuffer.getDrawFramebuffer());
        assertEquals(51, red(3));
        targets.flip(3);
        assertEquals(51, red(3));
        targets.clearColorBuffers();
        assertFalse(GL30.glIsFramebuffer(initialClear));
        int frameClear = GLSMFramebuffer.getDrawFramebuffer();
        assertEquals(153, red(0));
        assertEquals(102, red(7));
        targets.createFramebufferWritingToAlt(new int[]{3}).bind();
        GLSMBlend.glClearColor(0.8f, 0, 0, 1);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
        targets.clearColorBuffers();
        assertEquals(frameClear, GLSMFramebuffer.getDrawFramebuffer());
        assertEquals(51, red(3));
        assertEquals(153, red(0));
    }

    @Test
    void unavailableShadowAttachmentFallsBackToBothDefaultTextures() {
        setupShadow(shadowRaster("1,6", ShaderProperties.empty()));
        renderer.renderAll();
        assertEquals(51, red(0));
        assertEquals(102, red(1));
    }

    @Test
    void shadowBlendTargetsTheBoundSlotAndReleasesItAfterDrawing(@TempDir Path directory) {
        var graph = new IncludeGraph(directory, ImmutableList.of());
        var settings = new ShaderProperties("blend.shadowcomp.colortex1=ONE ONE ONE ZERO",
            new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
        setupShadow(shadowRaster("1,0", settings));
        targets.createFramebufferWritingToAlt(new int[]{0, 1}).bind();
        GLSMBlend.glClearColor(0.2f, 0, 0, 1);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
        renderer.renderAll();
        assertEquals(102, red(1));
        assertEquals(102, red(0));
        assertFalse(GL30.glIsEnabledi(GL11.GL_BLEND, 0));
        assertFalse(GL30.glIsEnabledi(GL11.GL_BLEND, 1));
    }

    private static ProgramSet programs(Map<String, String> sources, ShaderProperties properties) {
        return new ProgramSet(AbsolutePackPath.fromAbsolutePath("/"), path -> sources.get(path.getPathString()),
            properties, mock(ShaderPack.class, withSettings().mockMaker(MockMakers.SUBCLASS)));
    }
}
