package net.coderbot.iris.gl.program;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.ints.Int2ObjectArrayMap;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.iris.gl.buffer.ShaderStorageBufferHolder;
import net.coderbot.iris.gl.image.ImageLimits;
import net.coderbot.iris.gl.sampler.SamplerLimits;
import net.coderbot.iris.gl.state.MultiListenerNotifier;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.rendertarget.RenderTarget;
import net.coderbot.iris.shaderpack.ComputeSource;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.include.IncludeGraph;
import net.coderbot.iris.shaderpack.option.ShaderPackOptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.mockito.MockMakers;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class ComputeDispatchGLTest extends GLStateManagerIntegrationFixture {
    private static final String COMPUTE = """
        #version 430
        layout(local_size_x = 1) in;
        layout(rgba8) writeonly uniform image2D colorimg0;
        void main() {
            if (gl_GlobalInvocationID.x == 0u)
                imageStore(colorimg0, ivec2(0), vec4(float(gl_NumWorkGroups.x) / 255.0, 0.0, 0.0, 1.0));
        }
        """;

    @BeforeAll
    static void initialize() {
        assumeTrue(GL.getCapabilities().OpenGL44);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("ComputeDispatchGLTest");
        RenderSystem.initializeGlslCapabilityForTesting(430);
        RenderSystem.initializeFormatFallbackSupportForTesting(true, true);
        RenderSystem.initializeImageLoadStoreSupportForTesting(true);
    }

    @Test
    void unboundComputeStopsRebindingTexturesOnSamplerUpdates() {
        var limits = mock(SamplerLimits.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(limits.getMaxTextureUnits()).thenReturn(GL11.glGetInteger(GL20.GL_MAX_TEXTURE_IMAGE_UNITS));
        var target = RenderTarget.builder().setDimensions(1, 1).build();
        var texture = new AtomicInteger(target.getMainTexture());
        var changes = new MultiListenerNotifier();
        try (var samplers = mockStatic(SamplerLimits.class)) {
            samplers.when(SamplerLimits::get).thenReturn(limits);
            try (var builder = ProgramBuilder.beginCompute("setup", """
                #version 430
                layout(local_size_x = 1) in;
                layout(std430, binding = 0) buffer Result { vec4 pixel; };
                uniform sampler2D sourceTexture;
                void main() { pixel = texelFetch(sourceTexture, ivec2(0), 0); }
                """, IntSets.EMPTY_SET)) {
                builder.addDynamicSampler(texture::get, changes, "sourceTexture");
                var program = builder.buildCompute();
                try {
                    program.use();
                    int id = program.getProgramId();
                    int unit = GL20.glGetUniformi(id, GL20.glGetUniformLocation(id, "sourceTexture"));
                    GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
                    assertEquals(target.getMainTexture(), GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
                    texture.set(target.getAltTexture());
                    changes.run();
                    assertEquals(target.getAltTexture(), GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
                    ComputeProgram.unbind();
                    texture.set(target.getMainTexture());
                    changes.run();
                    assertEquals(target.getAltTexture(), GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
                } finally {
                    ComputeProgram.unbind();
                    program.destroy();
                }
            }
        } finally {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            target.destroy();
            RetainedPrograms.useConfiguration(null);
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void dispatchesOnlyTheNamedPassIndirectlyAndWritesDefaultColorStorage(@TempDir Path shaders) throws IOException {
        Files.writeString(shaders.resolve("final.csh"), COMPUTE);
        Files.write(shaders.resolve("groups.bin"), ByteBuffer.allocate(16).order(ByteOrder.nativeOrder())
            .putInt(0).putInt(2).putInt(1).putInt(1).array());
        var graph = new IncludeGraph(shaders, ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/final.csh")));
        var properties = new ShaderProperties("""
            bufferObject.1=16 groups.bin
            indirect.final_a=1 4
            """, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
        var pack = new ProgramSet(AbsolutePackPath.fromAbsolutePath("/"), path -> switch (path.getPathString()) {
            case "/final.csh", "/final_a.csh" -> COMPUTE;
            default -> null;
        }, properties, mock(ShaderPack.class, withSettings().mockMaker(MockMakers.SUBCLASS)));

        // The fixture creates an LWJGL 3 context without the game's LWJGL 2 capability cache.
        var samplers = mock(SamplerLimits.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(samplers.getMaxTextureUnits()).thenReturn(GL11.glGetInteger(GL20.GL_MAX_TEXTURE_IMAGE_UNITS));
        when(samplers.getMaxShaderStorageUnits()).thenReturn(GL11.glGetInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS));
        var images = mock(ImageLimits.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(images.getMaxImageUnits()).thenReturn(GL11.glGetInteger(GL42.GL_MAX_IMAGE_UNITS));
        try (var samplerLimits = mockStatic(SamplerLimits.class); var imageLimits = mockStatic(ImageLimits.class)) {
            samplerLimits.when(SamplerLimits::get).thenReturn(samplers);
            imageLimits.when(ImageLimits::get).thenReturn(images);
            var buffers = new ShaderStorageBufferHolder(new Int2ObjectArrayMap<>(properties.getBufferObjects()), shaders, 5, 1);
            try {
                assertEquals(5, dispatch(pack.getFinalCompute()[0], buffers));
                assertEquals(2, dispatch(pack.getFinalCompute()[1], buffers));
            } finally {
                GLSMBuffers.glBindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, 0);
                buffers.destroyBuffers();
            }
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    private static int dispatch(ComputeSource source, ShaderStorageBufferHolder buffers) {
        var target = RenderTarget.builder().setDimensions(1, 1).setInternalFormat(InternalTextureFormat.RGBA).build();
        try (var builder = ProgramBuilder.beginCompute(source.getName(), source.getSource().orElseThrow(), IntSets.EMPTY_SET)) {
            builder.addTextureImage(target::getMainTexture, InternalTextureFormat.RGBA, "colorimg0");
            var program = builder.buildCompute(source, buffers);
            try {
                program.use();
                program.dispatch(5, 1);
                GL42.glMemoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, target.getMainTexture());
                var pixel = ByteBuffer.allocateDirect(4);
                GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
                return Byte.toUnsignedInt(pixel.get(0));
            } finally {
                ComputeProgram.unbind();
                program.destroy();
            }
        } finally {
            target.destroy();
        }
    }
}
