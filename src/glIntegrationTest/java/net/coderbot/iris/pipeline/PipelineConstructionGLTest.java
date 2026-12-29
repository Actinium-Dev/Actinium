package net.coderbot.iris.pipeline;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMInitConfig;
import com.gtnewhorizons.angelica.iris.IrisGLSMBridge;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import net.coderbot.iris.gl.blending.DepthColorStorage;
import net.coderbot.iris.gl.buffer.ShaderStorageBuffer;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.program.RetainedPrograms;
import net.coderbot.iris.gl.shader.ShaderCompileException;
import net.coderbot.iris.gl.texture.DepthBufferFormat;
import net.coderbot.iris.rendertarget.DepthTexture;
import net.coderbot.iris.rendertarget.IRenderTargetExt;
import net.coderbot.iris.rendertarget.RenderTarget;
import net.coderbot.iris.rendertarget.WorldView;
import net.coderbot.iris.rendertarget.WorldViewBridge;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.init.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GLCapabilitiesOverride;
import org.mockito.MockMakers;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class PipelineConstructionGLTest extends GLStateManagerIntegrationFixture.WithDisplay {
    private static final IntLinkedOpenHashSet programs = new IntLinkedOpenHashSet();
    private static final IntLinkedOpenHashSet buffers = new IntLinkedOpenHashSet();
    private static final IntLinkedOpenHashSet textures = new IntLinkedOpenHashSet();

    @BeforeAll
    static void initialize() {
        assumeTrue(GL.getCapabilities().OpenGL44);
        installDefaultGlsmConfig();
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
        GLStateManager.markSplashComplete("PipelineConstructionGLTest");
        Bootstrap.register();
        IrisGLSMBridge.register();
        GLSMHooks.TEXTURE_BIND.addListener(event -> {
            if (event.textureId > 0) textures.add(event.textureId);
        });
        GLSMHooks.PROGRAM_CHANGE.addListener(event -> {
            if (event.postBind && event.newProgram != 0) {
                programs.add(event.newProgram);
                int buffer = GL30.glGetIntegeri(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, 0);
                if (buffer != 0) buffers.add(buffer);
            }
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"setup1.csh", "composite_a.csh", "shadow_a.csh", "shadowcomp_a.csh", "final_a.csh",
        "gbuffers_textured.fsh", "indirect.composite"})
    void failedLoadReleasesOnlyTheNewWorld(String stage, @TempDir Path root) throws IOException {
        var good = pack(Files.createDirectory(root.resolve("good")), null);
        var bad = pack(Files.createDirectory(root.resolve("bad")), stage);
        var depth = new DepthTexture(2, 2, DepthBufferFormat.DEPTH24);
        var color = RenderTarget.builder().setDimensions(2, 2).build();
        var world = new GlFramebuffer();
        world.addColorAttachment(0, color.getMainTexture());
        var framebuffer = mock(Framebuffer.class, withSettings().mockMaker(MockMakers.SUBCLASS).extraInterfaces(IRenderTargetExt.class));
        framebuffer.framebufferWidth = framebuffer.framebufferHeight = 2;
        framebuffer.framebufferObject = world.getId();
        framebuffer.framebufferTexture = color.getMainTexture();
        when(((IRenderTargetExt) framebuffer).iris$getDepthTextureId()).thenReturn(depth.getTextureId());
        var view = mock(WorldView.class, withSettings().mockMaker(MockMakers.PROXY));
        when(view.framebuffer()).thenReturn(framebuffer);
        var client = mock(Minecraft.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        client.gameSettings = new GameSettings();
        when(client.getFramebuffer()).thenReturn(framebuffer);
        var previous = WorldViewBridge.setView(view);
        boolean active = GLSMHooks.consumersActive;
        try (var printer = mockStatic(PatchedShaderPrinter.class); var minecraft = mockStatic(Minecraft.class)) {
            minecraft.when(Minecraft::getMinecraft).thenReturn(client);
            GLSMHooks.consumersActive = true;
            resetCapture();
            var first = new DeferredWorldRenderingPipeline(good);
            var originalPrograms = new IntLinkedOpenHashSet(programs);
            int originalBuffer;
            var stats = AdaptiveShadowBoundsStats.allocate(Int2ObjectMaps.emptyMap(), RenderSystem.getMaxSSBOBindings());
            try {
                assertEquals(1, buffers.size());
                originalBuffer = buffers.firstInt();
                assertEquals(1, readCounter(originalBuffer));
                AdaptiveShadowBoundsStats.activate(stats);
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
                world.bindAsDrawBuffer();
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE3);
                resetCapture();
                GLSMHooks.consumersActive = true;

                Throwable failure = assertThrows(RuntimeException.class, () -> new DeferredWorldRenderingPipeline(bad));
                while (failure.getCause() != null) {
                    assertEquals(0, failure.getSuppressed().length);
                    failure = failure.getCause();
                }
                if (stage.equals("indirect.composite")) {
                    assertInstanceOf(IllegalArgumentException.class, failure);
                } else {
                    assertEquals(stage, assertInstanceOf(ShaderCompileException.class, failure).getFile());
                }
                assertEquals(0, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
                assertEquals(world.getId(), GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
                assertEquals(GL13.GL_TEXTURE3, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
                assertSame(stats, AdaptiveShadowBoundsStats.current());
                assertEquals(1, buffers.size());
                for (int id : buffers) assertFalse(GL15.glIsBuffer(id), "Leaked SSBO " + id);
                assertTrue(programs.size() >= 2, "Expected center depth and setup");
                for (int id : programs) {
                    assertFalse(DepthColorStorage.isOwnedProgram(id), "Stale registration for " + id);
                    assertFalse(GL20.glIsProgram(id), "Leaked GL program " + id);
                }
                textures.remove(color.getMainTexture());
                textures.remove(depth.getTextureId());
                assertFalse(textures.isEmpty());

                // GLSM flushes pending deletes before allocating another texture name.
                int next = GLSMTextures.glGenTextures();
                try {
                    for (int id : textures) assertFalse(GL11.glIsTexture(id), "Leaked texture " + id);
                } finally {
                    GLSMTextures.glDeleteTextures(next);
                }

                assertTrue(GL11.glIsTexture(depth.getTextureId()));
                assertTrue(GL11.glIsTexture(color.getMainTexture()));
                for (int id : originalPrograms) assertTrue(DepthColorStorage.isOwnedProgram(id));
                ShaderStorageBuffer.bindForFrame(0, originalBuffer);
                assertEquals(originalBuffer, GL30.glGetIntegeri(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, 0));
                assertEquals(1, readCounter(originalBuffer));
                System.out.printf("[IrisPipelineCleanup] failed=%s programs=%d textures=%d ssbos=%d retainedWorldPrograms=%d%n",
                    stage, programs.size(), textures.size(), buffers.size(), originalPrograms.size());
            } finally {
                stats.destroy();
                first.destroy();
            }
            assertFalse(GL15.glIsBuffer(originalBuffer));
            for (int id : originalPrograms) {
                assertFalse(DepthColorStorage.isOwnedProgram(id));
                assertTrue(GL20.glIsProgram(id), "Successful loads should retain reusable links");
            }
            RetainedPrograms.useConfiguration(null);
            for (int id : originalPrograms) assertFalse(GL20.glIsProgram(id));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMHooks.consumersActive = active;
            WorldViewBridge.setView(previous);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            world.destroy();
            color.destroy();
            depth.destroy();
        }
    }

    private static void resetCapture() {
        programs.clear();
        buffers.clear();
        textures.clear();
    }

    private static int readCounter(int buffer) {
        GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
        var result = BufferUtils.createIntBuffer(1);
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffer);
        GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, result);
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
        return result.get(0);
    }

    private static ProgramSet pack(Path root, String failure) throws IOException {
        boolean shadow = "shadowcomp_a.csh".equals(failure) || "shadow_a.csh".equals(failure);
        boolean indirect = "indirect.composite".equals(failure);
        Files.writeString(root.resolve("shaders.properties"), "iris.features.required=SSBO\nbufferObject.0=4096\n"
            + "shadow.enabled=" + shadow + "\n" + (indirect ? "indirect.composite=1 0\n" : ""));
        Files.writeString(root.resolve("setup.csh"), """
            #version 430
            layout(local_size_x=1) in;
            layout(std430, binding=0) buffer History { uint count; };
            void main() { atomicAdd(count, 1u); }
            """);
        String source = "#version 430\nlayout(local_size_x=1) in;\nvoid main() { %s }\n";
        Files.writeString(root.resolve("composite.csh"), source.formatted(""));
        if (shadow) {
            Files.writeString(root.resolve("shadow.csh"), source.formatted(""));
            Files.writeString(root.resolve("shadowcomp.csh"), source.formatted(""));
            Files.writeString(root.resolve("shadowcomp.fsh"), """
                #version 120
                const int shadowMapResolution = 16;
                void main() { gl_FragColor = vec4(1.0); }
                """);
        }
        if ("final_a.csh".equals(failure)) {
            Files.writeString(root.resolve("final.fsh"), "#version 120\nvoid main() { gl_FragColor = vec4(1.0); }\n");
            Files.writeString(root.resolve("final.csh"), source.formatted(""));
        }
        if ("gbuffers_textured.fsh".equals(failure)) {
            Files.writeString(root.resolve("gbuffers_basic.fsh"), "#version 120\nvoid main() { gl_FragColor = vec4(1.0); }\n");
            Files.writeString(root.resolve(failure), "#version 120\nvoid main() { gl_FragColor = unresolvedFunction(); }\n");
        } else if (failure != null && !indirect) {
            Files.writeString(root.resolve(failure), source.formatted("unresolvedFunction();"));
        }
        return new ShaderPack(root, List.of()).getProgramSetForFolder(null);
    }

    @Test
    void failedCleanupKeepsThePrimaryErrorAndContinuesInReverseOrder() {
        var construction = new PipelineConstruction();
        var failure = new IllegalStateException("shader failed");
        var cleanup = new IllegalArgumentException("cleanup failed");
        var released = new ArrayList<String>();
        construction.onFailure(() -> released.add("texture"));
        construction.onFailure(() -> {
            released.add("framebuffer");
            throw cleanup;
        });
        construction.abort(failure);
        assertEquals(List.of("framebuffer", "texture"), released);
        assertEquals(List.of(cleanup), List.of(failure.getSuppressed()));
    }
}
