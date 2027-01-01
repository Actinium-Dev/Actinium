package net.coderbot.iris.pipeline;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMInitConfig;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import it.unimi.dsi.fastutil.ints.Int2ObjectArrayMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.iris.gl.buffer.ShaderStorageBufferHolder;
import net.coderbot.iris.gl.buffer.ShaderStorageInfo;
import net.coderbot.iris.gl.image.GlImage;
import net.coderbot.iris.gl.program.ComputeProgram;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.sampler.SamplerLimits;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gl.texture.PixelFormat;
import net.coderbot.iris.gl.texture.PixelType;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.shaderpack.PackShadowDirectives;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shadows.ShadowRenderTargets;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GLCapabilitiesOverride;
import org.mockito.MockMakers;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class FrameInputsGLTest extends GLStateManagerIntegrationFixture.WithDisplay {
    @BeforeAll
    static void initialize() {
        assumeTrue(GL.getCapabilities().OpenGL44);
        GLStateManager.bindDisplayContext(new Object(), context);
        var previous = GLCapabilitiesOverride.get();
        GLCapabilitiesOverride.set(Set.of("OpenGL33", "OpenGL40", "OpenGL42", "OpenGL43", "OpenGL44"));
        try {
            GLStateManager.initialize(GLSMInitConfig.builder().displaySize(WINDOW_WIDTH, WINDOW_HEIGHT).build());
        } finally {
            GLCapabilitiesOverride.set(previous);
        }
        RenderSystem.initializeGlslCapabilityForTesting(430);
        RenderSystem.initializeImageLoadStoreSupportForTesting(true);
        GLStateManager.markSplashComplete("FrameInputsGLTest");
    }

    @Test
    void shadowWritesSurviveFrameClearsAndPersistentImagesAccumulate() {
        var pipeline = mock(WorldRenderingPipeline.class, withSettings().mockMaker(MockMakers.PROXY));
        var uniforms = mock(CustomUniforms.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        var shadows = new ShadowRenderTargets(pipeline, 1, new PackShadowDirectives(ShaderProperties.empty()));
        var frame = image("frameCount", true);
        var history = image("history", false);
        try (var builder = ProgramBuilder.beginCompute("shadow", """
            #version 430
            layout(local_size_x = 1) in;
            layout(r32ui) uniform uimage2D frameCount, history;
            void main() {
                imageAtomicAdd(frameCount, ivec2(0), 1u);
                imageAtomicAdd(history, ivec2(0), 1u);
            }
            """, IntSets.EMPTY_SET)) {
            builder.addTextureImage(frame::getId, InternalTextureFormat.R32UI, frame.getName());
            builder.addTextureImage(history::getId, InternalTextureFormat.R32UI, history.getName());
            ComputeProgram program = builder.buildCompute();
            try {
                GlImage[] clear = {frame};
                ComputeProgram[] computes = {program};
                for (int i = 1; i <= 2; i++) {
                    DeferredWorldRenderingPipeline.prepareFrameInputs(null, clear, shadows, true, computes, uniforms);
                    assertEquals(1, read(frame));
                    assertEquals(i, read(history));
                }
                DeferredWorldRenderingPipeline.prepareFrameInputs(null, clear, null, false, computes, uniforms);
                assertEquals(0, read(frame));
                assertEquals(2, read(history));
            } finally {
                ComputeProgram.unbind();
                program.destroy();
            }
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            shadows.destroy();
            frame.destroy();
            history.destroy();
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void cachedWorldRestoresItsStorageBeforeShadowDispatchAndSurvivesAnotherWorldClosing() {
        var limits = mock(SamplerLimits.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(limits.getMaxShaderStorageUnits()).thenReturn(GL11.glGetInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS));
        var layout = new Int2ObjectArrayMap<ShaderStorageInfo>();
        layout.put(1, new ShaderStorageInfo(2 * Integer.BYTES, false, 1, 1));
        ShaderStorageBufferHolder first;
        ShaderStorageBufferHolder second;
        try (var samplerLimits = mockStatic(SamplerLimits.class)) {
            samplerLimits.when(SamplerLimits::get).thenReturn(limits);
            first = new ShaderStorageBufferHolder(layout, null, 1, 1);
            second = new ShaderStorageBufferHolder(layout, null, 1, 1);
        }
        var pipeline = mock(WorldRenderingPipeline.class, withSettings().mockMaker(MockMakers.PROXY));
        var uniforms = mock(CustomUniforms.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        var shadows = new ShadowRenderTargets(pipeline, 1, new PackShadowDirectives(ShaderProperties.empty()));
        var result = image("result", true);
        try (var builder = ProgramBuilder.beginCompute("shadow", """
            #version 430
            layout(local_size_x = 1) in;
            layout(std430, binding = 1) buffer History { uint counts[]; };
            layout(r32ui) uniform uimage2D result;
            void main() {
                uint count = atomicAdd(counts[0], 1u) + 1u;
                imageStore(result, ivec2(0), uvec4(count * uint(counts.length())));
            }
            """, IntSets.EMPTY_SET)) {
            builder.addTextureImage(result::getId, InternalTextureFormat.R32UI, result.getName());
            ComputeProgram program = builder.buildCompute();
            try {
                GlImage[] clear = {result};
                ComputeProgram[] computes = {program};
                GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, second.getBufferIndex(1));
                DeferredWorldRenderingPipeline.prepareFrameInputs(first, clear, shadows, true, computes, uniforms);
                assertEquals(2, read(result));
                assertEquals(second.getBufferIndex(1), GL11.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING));
                DeferredWorldRenderingPipeline.prepareFrameInputs(second, clear, shadows, true, computes, uniforms);
                assertEquals(2, read(result));
                DeferredWorldRenderingPipeline.prepareFrameInputs(first, clear, shadows, true, computes, uniforms);
                assertEquals(4, read(result));
                second.destroyBuffers();
                assertEquals(first.getBufferIndex(1), GL30.glGetIntegeri(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, 1));
                GLSMBuffers.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, 1, first.getBufferIndex(1), 0, Integer.BYTES);
                DeferredWorldRenderingPipeline.prepareFrameInputs(first, clear, shadows, true, computes, uniforms);
                assertEquals(6, read(result));
                DeferredWorldRenderingPipeline.prepareFrameInputs(first, clear, shadows, true, computes, uniforms);
                assertEquals(8, read(result));
            } finally {
                ComputeProgram.unbind();
                program.destroy();
            }
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            first.destroyBuffers();
            second.destroyBuffers();
            shadows.destroy();
            result.destroy();
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void shadowCountersBelongToTheActiveWorldAndPreserveOtherStorageBindings() {
        int bindings = GL11.glGetInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS);
        var first = AdaptiveShadowBoundsStats.allocate(Int2ObjectMaps.emptyMap(), bindings);
        var second = AdaptiveShadowBoundsStats.allocate(Int2ObjectMaps.emptyMap(), bindings);
        int generic = GLSMBuffers.glGenBuffers();
        AdaptiveShadowBoundsStats.activate(first);
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, generic);
        String kernel = "#version 430\nlayout(local_size_x=1) in;\n" + AdaptiveShadowBoundsStats.declaration()
            + "void main() {" + AdaptiveShadowBoundsStats.callCounter("SampleFilteredShadow") + "}";
        try (var builder = ProgramBuilder.beginCompute("shadow", kernel, IntSets.EMPTY_SET)) {
            ComputeProgram program = builder.buildCompute();
            try {
                program.use();
                program.dispatch(1, 1);
                AdaptiveShadowBoundsStats.activate(second);
                program.dispatch(1, 1);
                program.dispatch(1, 1);
                assertEquals(2L, AdaptiveShadowBoundsStats.collectStatsAndReset().get("adaptiveShadowBounds.calls"));
                AdaptiveShadowBoundsStats.activate(first);
                second.destroy();
                assertEquals(1L, AdaptiveShadowBoundsStats.collectStatsAndReset().get("adaptiveShadowBounds.calls"));
                assertEquals(generic, GL11.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING));
                program.dispatch(1, 1);
                assertEquals(1L, AdaptiveShadowBoundsStats.collectStatsAndReset().get("adaptiveShadowBounds.calls"));
            } finally {
                ComputeProgram.unbind();
                program.destroy();
            }
        } finally {
            GLSMBuffers.glDeleteBuffers(generic);
            second.destroy();
            first.destroy();
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void shadowCountersLeaveTerrainAndSharedModelStorageAvailable() {
        int bindings = Math.min(GL11.glGetInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS),
            VertexFetchGenerator.VERTEX_DATA_STORAGE_BINDING + 1);
        var occupied = new Int2ObjectArrayMap<String>();
        int free = InstancedAttribs.CUBE_PART_BINDING - 1;
        for (int slot = 0; slot < bindings; slot++) {
            if (slot != free && slot != InstancedAttribs.CUBE_PART_BINDING && slot != InstancedAttribs.CUBE_DESCRIPTION_BINDING
                && slot != VertexFetchGenerator.VERTEX_DATA_STORAGE_BINDING) occupied.put(slot, "pack");
        }
        var stats = AdaptiveShadowBoundsStats.allocate(occupied, bindings);
        try {
            AdaptiveShadowBoundsStats.activate(stats);
            assertEquals(free, AdaptiveShadowBoundsStats.getActiveBinding());
        } finally {
            stats.destroy();
        }
        occupied.put(free, "pack");
        stats = AdaptiveShadowBoundsStats.allocate(occupied, bindings);
        try {
            AdaptiveShadowBoundsStats.activate(stats);
            assertFalse(AdaptiveShadowBoundsStats.isInstrumentationEnabled());
        } finally {
            stats.destroy();
        }
    }

    private static GlImage image(String name, boolean clear) {
        return new GlImage(name, null, TextureType.TEXTURE_2D, PixelFormat.RED_INTEGER,
            InternalTextureFormat.R32UI, PixelType.UNSIGNED_INT, clear, 1, 1, 0);
    }

    private static int read(GlImage image) {
        GL42.glMemoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
        var value = BufferUtils.createByteBuffer(4);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, image.getId());
        GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, value);
        return value.getInt(0);
    }
}
