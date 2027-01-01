package net.coderbot.iris.pipeline;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMInitConfig;
import com.gtnewhorizons.angelica.iris.IrisGLSMBridge;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.interfaces.config.IDhApiConfig;
import dhj.embeddedt.embeddium.api.shader.ShaderProviderHolder;
import dhj.embeddedt.embeddium.impl.gl.shader.GlProgram;
import dhj.embeddedt.embeddium.impl.render.chunk.ChunkRenderMatrices;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import net.coderbot.iris.Iris;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.celeritas.IrisCeleritasShaderProvider;
import net.coderbot.iris.celeritas.IrisTerrainPass;
import net.coderbot.iris.celeritas.vertices.ExtendedChunkVertexType;
import net.coderbot.iris.compat.dh.DHCompat;
import net.coderbot.iris.compat.dh.DHCompatInternal;
import net.coderbot.iris.debug.IrisGlDebug;
import net.coderbot.iris.gl.blending.DepthColorStorage;
import net.coderbot.iris.gl.buffer.ShaderStorageBuffer;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.program.ComputeProgram;
import net.coderbot.iris.gl.program.RetainedPrograms;
import net.coderbot.iris.gl.shader.ShaderCompileException;
import net.coderbot.iris.gl.texture.DepthBufferFormat;
import net.coderbot.iris.gl.uniform.UniformHolder;
import net.coderbot.iris.gl.uniform.UniformUpdateFrequency;
import net.coderbot.iris.pipeline.transform.RwImageStoreExtractor;
import net.coderbot.iris.rendertarget.DepthTexture;
import net.coderbot.iris.rendertarget.IRenderTargetExt;
import net.coderbot.iris.rendertarget.RenderTarget;
import net.coderbot.iris.rendertarget.WorldView;
import net.coderbot.iris.rendertarget.WorldViewBridge;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.materialmap.NamespacedId;
import net.coderbot.iris.uniforms.CameraUniforms;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.CommonUniforms;
import net.coderbot.iris.uniforms.SystemTimeUniforms;
import net.coderbot.iris.uniforms.WorldTimeUniforms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntityFurnace;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.DimensionType;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.border.WorldBorder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.joml.Matrix4f;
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
import org.mockito.MockedStatic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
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

    @Test
    void setupReceivesCustomUniformsBeforeTheFirstFrame(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("shaders.properties"), """
            iris.features.required=SSBO
            bufferObject.0=4096
            shadow.enabled=false
            uniform.float.setupGain=2.0 + 3.0
            """);
        Files.writeString(root.resolve("setup.csh"), """
            #version 430
            layout(local_size_x=1) in;
            layout(std430, binding=0) buffer Result { float gain; };
            uniform float setupGain;
            void main() { gain = setupGain; }
            """);
        var pack = new ShaderPack(root, List.of()).getProgramSetForFolder(null);
        withWorld(scene -> {
            var pipeline = new DeferredWorldRenderingPipeline(pack);
            try {
                float gain = Float.intBitsToFloat(readCounter(buffers.firstInt()));
                System.out.printf("[IrisSetup] initialGain=%s%n", gain);
                assertEquals(5f, gain);
            } finally {
                pipeline.destroy();
                RetainedPrograms.useConfiguration(null);
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void setupProgramsShareOnlyTheirDependenciesAndReuseTheResizeFrame(boolean realtime, @TempDir Path root) throws IOException {
        if (realtime) Files.writeString(root.resolve("realtime.properties"), "GAIN=float\n");
        Files.writeString(root.resolve("shaders.properties"), """
            iris.features.required=SSBO
            bufferObject.0=4096
            shadow.enabled=false
            sky=false
            variable.float.smoothed=smooth(measurement, 1.0)
            variable.float.adjusted=smoothed * %s
            uniform.float.initial=adjusted + 1.0
            uniform.float.next=adjusted * 3.0
            """.formatted(realtime ? "GAIN" : "2.0"));
        String source = """
            #version 430
            #define GAIN 2.0 // [1.0 2.0]
            layout(local_size_x=1) in;
            layout(std430, binding=0) buffer Result { float values[2]; };
            uniform float %1$s;
            void main() { values[%2$d] = %1$s; }
            """;
        Files.writeString(root.resolve("setup.csh"), source.formatted("initial", 0));
        Files.writeString(root.resolve("setup1.csh"), source.formatted("next", 1));
        Files.writeString(root.resolve("final.fsh"), """
            #version 120
            uniform float frameOnly;
            void main() { gl_FragColor = vec4(frameOnly); }
            """);
        var pack = new ShaderPack(root, List.of());
        var settings = pack.getShaderPackOptions().getRealtimeSettings();
        assertEquals(realtime, settings.canApplyLive("GAIN", "1.0"));
        withWorld(scene -> {
            var samples = new AtomicInteger();
            var frames = new AtomicInteger();
            var timer = SystemTimeUniforms.TIMER;
            timer.reset();
            timer.beginFrame(0);
            try (var inputs = mockStatic(CommonUniforms.class); var time = mockStatic(WorldTimeUniforms.class)) {
                inputs.when(() -> CommonUniforms.addNonDynamicUniforms(any(), any(), any(), any(), any())).thenAnswer(call -> {
                    UniformHolder holder = call.getArgument(0);
                    holder.uniform1f(UniformUpdateFrequency.PER_FRAME, "measurement", samples::incrementAndGet)
                        .uniform1f(UniformUpdateFrequency.PER_FRAME, "frameOnly", frames::incrementAndGet);
                    return null;
                });
                var pipeline = new DeferredWorldRenderingPipeline(pack.getProgramSetForFolder(null));
                try {
                    int buffer = buffers.firstInt();
                    assertSetupValues(buffer, 3f, 6f);
                    assertFalse(settings.canApplyLive("GAIN", "1.0"));
                    assertEquals(1, samples.get());
                    assertEquals(0, frames.get());
                    Minecraft client = Minecraft.getMinecraft();
                    client.world = mock(WorldClient.class, withSettings().mockMaker(MockMakers.SUBCLASS));
                    client.getFramebuffer().framebufferWidth = 1;
                    timer.beginFrame(100_000_000L);
                    pipeline.beginLevelRendering();
                    assertSetupValues(buffer, 4f, 9f);
                    assertEquals(2, samples.get());
                    assertEquals(1, frames.get());
                } finally {
                    pipeline.abortLevelRendering();
                    pipeline.destroy();
                    RetainedPrograms.useConfiguration(null);
                }
            } finally {
                timer.reset();
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"stone", "grass_block", "furnace[CustomName='Kiln']"})
    void precompileResolvesSetupIdsFromItsOwnPackWithoutChangingTheActiveWorld(String selected, @TempDir Path root) throws IOException {
        var preview = Files.createDirectory(root.resolve("preview"));
        Files.writeString(preview.resolve("block.properties"), "block.91=minecraft:" + selected + "\n");
        Files.writeString(preview.resolve("entity.properties"), "entity.59=minecraft:boat\n");
        Files.writeString(preview.resolve("shaders.properties"), """
            iris.features.required=SSBO
            bufferObject.0=4096
            shadow.enabled=false
            """);
        Files.writeString(preview.resolve("setup.csh"), """
            #version 430
            layout(local_size_x=1) in;
            layout(std430, binding=0) buffer Result { vec2 ids; };
            uniform int currentSelectedBlockId;
            uniform int vehicleId;
            void main() { ids = vec2(currentSelectedBlockId, vehicleId); }
            """);
        var pack = new ShaderPack(preview, List.of()).getProgramSetForFolder(null);
        withDimensions(materialPack(Files.createDirectory(root.resolve("active"))), true, (manager, provider) -> {
            var active = manager.preparePipeline("world0");
            var state = CapturedRenderingState.INSTANCE;
            boolean visible = state.isBlockOutlineVisible();
            var client = Minecraft.getMinecraft();
            client.world = mock(WorldClient.class, withSettings().mockMaker(MockMakers.SUBCLASS));
            client.player = mock(EntityPlayerSP.class, withSettings().mockMaker(MockMakers.SUBCLASS));
            var pos = new BlockPos(32, 64, 64);
            client.objectMouseOver = new RayTraceResult(new Vec3d(pos), EnumFacing.UP, pos);
            when(client.world.getWorldBorder()).thenReturn(new WorldBorder());
            if (selected.startsWith("furnace")) {
                var kiln = new TileEntityFurnace();
                kiln.setPos(pos);
                kiln.setCustomInventoryName("Kiln");
                when(client.world.getTileEntity(pos)).thenReturn(kiln);
                when(client.world.getBlockState(pos)).thenReturn(Blocks.FURNACE.getStateFromMeta(2));
            } else if ("grass_block".equals(selected)) {
                when(client.world.getBlockState(pos)).thenReturn(Blocks.GRASS.getDefaultState());
                when(client.world.getBlockState(pos.up())).thenReturn(Blocks.SNOW_LAYER.getDefaultState());
            } else {
                when(client.world.getBlockState(pos)).thenReturn(Blocks.STONE.getDefaultState());
            }
            when(client.player.getRidingEntity()).thenReturn(new EntityBoat(null, 32, 64, 65));
            state.setBlockOutlineVisible(true);
            BlockRenderingSettings.INSTANCE.clearReloadRequired();
            resetCapture();
            try {
                var scratch = new DeferredWorldRenderingPipeline(pack);
                try {
                    assertSetupValues(buffers.firstInt(), 91f, 59f);
                } finally {
                    manager.discardPipeline(scratch);
                }
                assertSame(active, manager.getPipelineNullable());
                assertMaterialPackActive();
                assertFalse(BlockRenderingSettings.INSTANCE.isReloadRequired());
            } finally {
                state.setBlockOutlineVisible(visible);
            }
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void worldSetupWaitsForTheFirstValidFrameAndPreservesDispatchOrder(boolean resize, @TempDir Path root) throws IOException {
        Files.writeString(root.resolve("shaders.properties"), """
            iris.features.required=SSBO CUSTOM_IMAGES
            bufferObject.0=4096
            image.seed=seedSampler rgba rgba32f float true false 1 1
            shadow.enabled=false
            sky=false
            variable.float.angle=sunAngle * 4.0
            uniform.float.delay=angle + 1.0
            """);
        String source = """
            #version 430
            layout(local_size_x=1) in;
            layout(std430, binding=0) buffer Result { float early; float late; };
            %s
            void main() { %s }
            """;
        Files.writeString(root.resolve("setup.csh"), source.formatted("layout(rgba32f) writeonly uniform image2D seed;",
            "early += 1.0; imageStore(seed, ivec2(0), vec4(2.0));"));
        Files.writeString(root.resolve("setup1.csh"), source.formatted("layout(rgba32f) readonly uniform image2D seed; uniform float delay;",
            "late += delay * imageLoad(seed, ivec2(0)).r;"));
        Files.writeString(root.resolve("setup2.csh"), source.formatted("", "late = late * 2.0 + 1.0;"));
        var pack = new ShaderPack(root, List.of()).getProgramSetForFolder(null);
        withWorld(scene -> {
            var client = Minecraft.getMinecraft();
            var pipeline = new DeferredWorldRenderingPipeline(pack);
            try {
                int buffer = buffers.firstInt();
                assertSetupValues(buffer, 0f, 0f);
                pipeline.beginLevelRendering();
                assertSetupValues(buffer, 0f, 0f);
                client.world = mock(WorldClient.class, withSettings().mockMaker(MockMakers.SUBCLASS));
                when(client.world.getCelestialAngle(anyFloat())).thenReturn(.25f);
                if (resize) client.getFramebuffer().framebufferWidth = 1;
                try (var time = mockStatic(WorldTimeUniforms.class)) {
                    pipeline.beginLevelRendering();
                    assertSetupValues(buffer, 1f, 13f);
                    pipeline.abortLevelRendering();
                    pipeline.beginLevelRendering();
                    assertSetupValues(buffer, 1f, 13f);
                }
            } finally {
                pipeline.abortLevelRendering();
                pipeline.destroy();
                RetainedPrograms.useConfiguration(null);
            }
        });
    }

    @Test
    void shadowComputeSeesSetupFromTheFirstCapturedCameraAndClock(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("realtime.properties"), "GAIN=float\n");
        Files.writeString(root.resolve("shaders.properties"), """
            iris.features.required=SSBO
            bufferObject.0=4096
            shadow.enabled=true
            sky=false
            variable.float.altitude=eyeAltitude * GAIN
            uniform.float.scaled=altitude + 1.0
            """);
        Files.writeString(root.resolve("setup.csh"), """
            #version 430
            #define GAIN 2.0 // [1.0 2.0]
            layout(local_size_x=1) in;
            layout(std430, binding=0) buffer Result { float seed; float seen; };
            uniform int worldTime;
            uniform float scaled;
            void main() { seed = scaled + float(worldTime); }
            """);
        Files.writeString(root.resolve("shadow.csh"), """
            #version 430
            layout(local_size_x=1) in;
            layout(std430, binding=0) buffer Result { float seed; float seen; };
            void main() {
                if (all(equal(gl_GlobalInvocationID, uvec3(0)))) seen = seed;
            }
            """);
        Files.writeString(root.resolve("shadow_solid.vsh"), VERTEX);
        Files.writeString(root.resolve("shadow_solid.fsh"), FRAGMENT.formatted("vec4(1.0)"));
        var pack = new ShaderPack(root, List.of());
        var settings = pack.getShaderPackOptions().getRealtimeSettings();
        assertTrue(settings.canApplyLive("GAIN", "1.0"));
        withWorld(scene -> {
            var client = Minecraft.getMinecraft();
            client.world = new WorldClient(null, new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT),
                DimensionType.OVERWORLD.getId(), EnumDifficulty.NORMAL, new Profiler());
            var camera = CameraUniforms.getUnshiftedCameraPosition();
            double original = camera.y;
            var pipeline = new DeferredWorldRenderingPipeline(pack.getProgramSetForFolder(null));
            try {
                assertFalse(settings.canApplyLive("GAIN", "1.0"));
                int buffer = GL30.glGetIntegeri(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, 0);
                assertSetupValues(buffer, 0f, 0f);
                client.world.setWorldTime(24015L);
                client.world.setTotalWorldTime(24015L);
                camera.y = 64.5;
                pipeline.beginLevelRendering();
                assertSetupValues(buffer, 145f, 145f);
                pipeline.abortLevelRendering();
                camera.y = 90.0;
                pipeline.beginLevelRendering();
                assertSetupValues(buffer, 145f, 145f);
                pipeline.abortLevelRendering();
                client.getFramebuffer().framebufferWidth = 1;
                pipeline.beginLevelRendering();
                assertSetupValues(buffer, 196f, 196f);
            } finally {
                camera.y = original;
                pipeline.abortLevelRendering();
                pipeline.destroy();
                RetainedPrograms.useConfiguration(null);
            }
        });
    }

    private static void assertSetupValues(int buffer, float first, float second) {
        GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
        var result = BufferUtils.createFloatBuffer(2);
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffer);
        GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, result);
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
        System.out.printf("[IrisSetup] initial=%s next=%s%n", result.get(0), result.get(1));
        assertEquals(first, result.get(0), 1e-5f);
        assertEquals(second, result.get(1), 1e-5f);
    }

    @ParameterizedTest
    @ValueSource(strings = {"setup1.csh", "composite_a.csh", "shadow_a.csh", "shadowcomp_a.csh", "final_a.csh",
        "gbuffers_textured.fsh", "indirect.composite"})
    void failedLoadReleasesOnlyTheNewWorld(String stage, @TempDir Path root) throws IOException {
        var good = pack(Files.createDirectory(root.resolve("good")), null);
        var bad = pack(Files.createDirectory(root.resolve("bad")), stage);
        withWorld(scene -> {
            var world = scene.framebuffer();
            var color = scene.color();
            var depth = scene.depth();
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
        });
    }

    private static final String VERTEX = "#version 120\nvoid main() { gl_Position = ftransform(); }\n";
    private static final String FRAGMENT = """
        #version 120
        const int shadowMapResolution = 16;
        uniform sampler2D shadowtex0;
        void main() { gl_FragColor = %s; }
        """;
    private static final String SHADOW_READ = FRAGMENT.formatted("texture2D(shadowtex0, vec2(0.5))");

    private static ProgramSet shadowReaderPack(Path root, String stage, String setting) throws IOException {
        String name = switch (stage) {
            case "terrain", "fade" -> "gbuffers_terrain_solid";
            case "dh" -> "dh_terrain";
            default -> "gbuffers_line";
        };
        if (!setting.equals("auto")) Files.writeString(root.resolve("shaders.properties"), "shadow.enabled=" + setting);
        Files.writeString(root.resolve("shadow_solid.vsh"), VERTEX);
        Files.writeString(root.resolve("shadow_solid.fsh"), FRAGMENT.formatted("vec4(1.0)"));
        Files.writeString(root.resolve(name + ".vsh"), stage.equals("fade") ? """
            #version 120
            attribute float mc_chunkFade;
            uniform sampler2D shadowtex0;
            void main() {
                gl_Position = ftransform();
                if (mc_chunkFade > 0.0) gl_Position.x += texture2D(shadowtex0, vec2(0.5)).x;
            }
            """ : VERTEX);
        Files.writeString(root.resolve(name + ".fsh"), switch (stage) {
            case "line", "terrain", "dh" -> SHADOW_READ;
            default -> FRAGMENT.formatted("vec4(1.0)");
        });
        return new ShaderPack(root, List.of()).getProgramSetForFolder(null);
    }

    private static void loadDhPrograms(DHCompat instance, DeferredWorldRenderingPipeline pipeline) {
        var previous = DhApi.Delayed.configs;
        try {
            var options = mock(IDhApiConfig.class, withSettings()
                .mockMaker(MockMakers.PROXY).defaultAnswer(RETURNS_DEEP_STUBS));
            when(options.graphics().renderingEnabled().getValue()).thenReturn(true);
            DhApi.Delayed.configs = options;
            var programs = new DHCompatInternal(pipeline, false);
            doAnswer(invocation -> {
                programs.clear();
                return null;
            }).when(instance).clearPipeline();
        } finally {
            DhApi.Delayed.configs = previous;
        }
    }

    private record TerrainLink(String source, int id) {}

    private static List<TerrainLink> captureTerrainLinks(MockedStatic<IrisGlDebug> debug) {
        var links = new ArrayList<TerrainLink>();
        debug.when(() -> IrisGlDebug.logCeleritasProgram(anyString(), anyInt(), anyCollection())).thenAnswer(call -> {
            int id = call.getArgument(1);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(id, GL20.GL_LINK_STATUS));
            links.add(new TerrainLink(call.getArgument(0), id));
            return null;
        });
        return links;
    }

    @ParameterizedTest
    @CsvSource({
        "line,       auto,  true,  true",
        "line,       false, true,  false",
        "line,       true,  true,  true",
        "unused,     auto,  false, false",
        "unused,     true,  true,  true",
        "terrain,    auto,  true,  true",
        "fade,       auto,  true,  true",
        "fade,       false, true,  false",
        "dh,         auto,  true,  true",
        "dh,         false, true,  false"
    })
    void firstLinkedShadowReaderControlsTheShadowPass(String stage, String setting, boolean targets, boolean enabled,
                                                     @TempDir Path root) throws IOException {
        var pack = shadowReaderPack(root, stage, setting);
        withWorld(scene -> {
            var provider = new IrisCeleritasShaderProvider();
            try (var holder = mockStatic(ShaderProviderHolder.class);
                 var debug = mockStatic(IrisGlDebug.class);
                 var dh = mockConstruction(DHCompat.class, (instance, ctx) -> {
                     if (!stage.equals("dh")) return;
                     var pipeline = (DeferredWorldRenderingPipeline) ctx.arguments().get(0);
                     loadDhPrograms(instance, pipeline);
                 })) {
                holder.when(ShaderProviderHolder::getProvider).thenReturn(provider);
                var links = captureTerrainLinks(debug);
                var pipeline = new DeferredWorldRenderingPipeline(pack);
                try {
                    var chunks = pipeline.getCeleritasTerrainPipeline();
                    provider.compileTerrainPrograms(chunks);
                    System.out.printf("[IrisShadowLink] stage=%s setting=%s targets=%s renderer=%s terrain=%s links=%s%n", stage,
                        setting, pipeline.hasShadowRenderTargets(), pipeline.getShadowRenderer() != null, chunks.hasShadowPass(), links);
                    assertEquals(targets, pipeline.hasShadowRenderTargets());
                    assertEquals(enabled, pipeline.getShadowRenderer() != null);
                    assertEquals(enabled, chunks.hasShadowPass());
                    for (IrisTerrainPass pass : IrisTerrainPass.VALUES) {
                        if (pass.isShadow()) assertEquals(enabled, chunks.getPassInfo(pass).framebuffer() != null);
                    }
                    var expected = new ArrayList<String>();
                    if (stage.equals("terrain") || stage.equals("fade")) expected.add("gbuffers_terrain_solid");
                    if (enabled) expected.add("shadow_solid");
                    assertEquals(expected, links.stream().map(TerrainLink::source).sorted().toList());
                    for (var link : links) assertTrue(GL20.glIsProgram(link.id()));
                    RetainedPrograms.afterPipelineBuilt();
                    // Initial shadow detection can link terrain before the shadow pass.
                    var bySource = Comparator.comparing(TerrainLink::source);
                    var precompiled = links.stream().sorted(bySource).toList();
                    links.clear();
                    provider.compileTerrainPrograms(chunks);
                    assertEquals(precompiled, links.stream().sorted(bySource).toList());
                } finally {
                    pipeline.destroy();
                    RetainedPrograms.useConfiguration(null);
                }
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            }
        });
    }

    @ParameterizedTest
    @CsvSource({"false,ATTRIBUTES", "true,ATTRIBUTES", "false,PULLED", "true,PULLED_STORAGE"})
    void replaysGbufferTerrainWritesIndependentlyOfShadowRendering(boolean shadow, VertexFetchMode mode, @TempDir Path root) throws IOException {
        assumeTrue(GL11.glGetInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS) > RwImageStoreExtractor.VG_RANGES_SSBO_BINDING);
        Files.writeString(root.resolve("shaders.properties"), """
            iris.features.required=SSBO
            bufferObject.0=4096
            shadow.enabled=%s
            sky=false
            uniform.float.terrainGain=2.0 + 3.0
            """.formatted(shadow));
        Files.writeString(root.resolve("gbuffers_terrain.vsh"), """
            #version 430 core
            layout(std430, binding=0) buffer Results { int value; };
            uniform float terrainGain;
            in float mc_chunkFade;
            in vec3 vaPosition;
            in vec4 mc_Entity;
            void main() {
                value = gl_VertexID + int(terrainGain) + int(8.0 * mc_chunkFade) + int(mc_Entity.x);
                gl_Position = vec4(vaPosition, 1.0);
            }
            """);
        Files.writeString(root.resolve("gbuffers_terrain.fsh"), """
            #version 430 core
            out vec4 outColor0;
            void main() { outColor0 = vec4(1.0); }
            """);
        var pack = new ShaderPack(root, List.of()).getProgramSetForFolder(null);
        withWorld(scene -> {
            var previousPulling = GLSMConfig.useVertexPulling;
            try (var render = mockStatic(RenderSystem.class, CALLS_REAL_METHODS);
                 var holder = mockStatic(ShaderProviderHolder.class);
                 var queries = mockStatic(GLSMQueries.class, CALLS_REAL_METHODS);
                 var tasks = mockStatic(Iris.ShaderTransformExecutor.class)) {
                GLSMConfig.useVertexPulling = mode::isPulled;
                if (mode.isPulled()) holder.when(ShaderProviderHolder::getProvider).thenReturn(new IrisCeleritasShaderProvider());
                if (mode == VertexFetchMode.PULLED) {
                    queries.when(() -> GLSMQueries.glGetInteger(GL43.GL_MAX_VERTEX_SHADER_STORAGE_BLOCKS)).thenReturn(0);
                }
                render.when(RenderSystem::supportsGraphicsStageStorageWrites).thenReturn(false);
                tasks.when(() -> Iris.ShaderTransformExecutor.submitTracked(any(Supplier.class)))
                    .thenAnswer(call -> CompletableFuture.completedFuture(call.getArgument(0, Supplier.class).get()));
                var pipeline = new DeferredWorldRenderingPipeline(pack);
                int ranges = GLSMBuffers.glGenBuffers();
                int vertices = GLSMBuffers.glGenBuffers();
                int binding = RwImageStoreExtractor.VG_RANGES_SSBO_BINDING;
                try {
                    Minecraft.getMinecraft().world = new WorldClient(null,
                        new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT),
                        DimensionType.OVERWORLD.getId(), EnumDifficulty.NORMAL, new Profiler());
                    pipeline.beginLevelRendering();
                    var replay = pipeline.getTerrainReplay(IrisTerrainPass.GBUFFER_SOLID);
                    assertNotNull(replay);
                    assertSame(replay, pipeline.getTerrainReplay(IrisTerrainPass.GBUFFER_CUTOUT));
                    assertNull(pipeline.getTerrainReplay(IrisTerrainPass.SHADOW));
                    if (shadow) assertTrue(pipeline.getShadowRenderer().canReuseShadowGraph());
                    GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, binding, ranges);
                    GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, new int[]{7, 0}, GL15.GL_STATIC_DRAW);
                    var pass = pipeline.getCeleritasTerrainPipeline().getReplayLayout();
                    if (mode.isPulled()) assertEquals(mode, pass.vertexFetchMode());
                    var layout = mode.isPulled() ? pass.vertexType().getLayout() : new ExtendedChunkVertexType().getLayout();
                    var format = layout.vertex();
                    int quadBytes = layout.bytesPerPrimitive(QuadPrimitiveType.TRIANGULATED);
                    var data = BufferUtils.createByteBuffer(2 * quadBytes);
                    int entityOffset = mode.isPulled() ? quadBytes + layout.header().format().getAttribute("mc_Entity").getPointer()
                            : 7 * format.getStride() + format.getAttribute("mc_Entity").getPointer();
                    int blockId = 65000;
                    data.putInt(entityOffset, (blockId + 1) << 1);
                    GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, RwImageStoreExtractor.VG_VBUF_SSBO_BINDING, vertices);
                    GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, data, GL15.GL_STATIC_DRAW);
                    int id = replay.bind(new ChunkRenderMatrices(new Matrix4f(), new Matrix4f()), format);
                    long[] loadTimes = new long[RenderRegion.REGION_SIZE];
                    loadTimes[0] = 100;
                    replay.chunkFade().set(150, loadTimes, 100, 200);
                    GL20.glUniform1i(GL20.glGetUniformLocation(id, "_vg_rangeCount"), 1);
                    GL20.glUniform1i(GL20.glGetUniformLocation(id, "_vg_vertexTotal"), 1);
                    GL43.glDispatchCompute(1, 1, 1);
                    int result = readCounter(GL30.glGetIntegeri(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, 0));
                    System.out.printf("[IrisTerrainReplay] shadow=%s firstVertex=7 gain=5 fade=0.25 result=%d%n", shadow, result);
                    assertEquals(blockId + 14, result);
                } finally {
                    ComputeProgram.unbind();
                    GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, binding, 0);
                    GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, RwImageStoreExtractor.VG_VBUF_SSBO_BINDING, 0);
                    GLSMBuffers.glDeleteBuffers(vertices);
                    GLSMBuffers.glDeleteBuffers(ranges);
                    pipeline.abortLevelRendering();
                    pipeline.destroy();
                    RetainedPrograms.useConfiguration(null);
                }
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                GLSMConfig.useVertexPulling = previousPulling;
            }
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"none", "vsh", "tes", "fsh"})
    void shadowTerrainImagesDisableGraphReuseAfterLink(String stage, @TempDir Path root) throws IOException {
        boolean writes = !stage.equals("none");
        Files.writeString(root.resolve("shaders.properties"), "shadow.enabled=true\n"
            + (stage.equals("tes") ? "iris.features.required=TESSELLATION_SHADERS\n" : ""));
        String header = """
            #version 430 core
            uniform vec3 chunkOffset;
            layout(rgba8) writeonly uniform image2D colorimg0;
            """;
        String store = "if (chunkOffset.x != 0.0) imageStore(colorimg0, ivec2(0), vec4(1.0));";
        Files.writeString(root.resolve("shadow_solid.vsh"), header + """
            in vec3 vaPosition;
            void main() { gl_Position = vec4(vaPosition, 1.0); %s }
            """.formatted(stage.equals("vsh") ? store : ""));
        if (stage.equals("tes")) {
            Files.writeString(root.resolve("shadow_solid.tes"), header + """
                layout(triangles, equal_spacing, ccw) in;
                void main() { gl_Position = gl_in[0].gl_Position; %s }
                """.formatted(store));
        }
        Files.writeString(root.resolve("shadow_solid.fsh"), header + """
            const int shadowMapResolution = 16;
            out vec4 outColor0;
            void main() { outColor0 = vec4(1.0); %s }
            """.formatted(stage.equals("fsh") ? store : ""));
        var pack = new ShaderPack(root, List.of()).getProgramSetForFolder(null);
        withWorld(scene -> {
            var provider = new IrisCeleritasShaderProvider();
            try (var debug = mockStatic(IrisGlDebug.class)) {
                var links = captureTerrainLinks(debug);
                var pipeline = new DeferredWorldRenderingPipeline(pack);
                try {
                    var shadows = pipeline.getShadowRenderer();
                    boolean before = shadows.canReuseShadowGraph();
                    provider.prepareTerrainPrograms(pipeline);
                    assertEquals(1, links.size());
                    int program = links.get(0).id();
                    boolean active = GL20.glGetUniformLocation(program, "colorimg0") != -1;
                    System.out.printf("[IrisShadowImages] stage=%s active=%s reuseBefore=%s reuseAfter=%s%n",
                        stage, active, before, shadows.canReuseShadowGraph());
                    assertEquals(writes, active);
                    assertEquals(!writes, shadows.canReuseShadowGraph());
                } finally {
                    provider.deleteTerrainPrograms(pipeline);
                    pipeline.destroy();
                    RetainedPrograms.useConfiguration(null);
                }
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            }
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "destroy", "abort"})
    void prelinkedTerrainHasOneOwnerUntilRelease(String path, @TempDir Path root) throws IOException {
        if (path.equals("abort")) {
            Files.writeString(root.resolve("shadowcomp.fsh"), "#version 120\nvoid main() { gl_FragColor = unresolvedFunction(); }\n");
        }
        var pack = shadowReaderPack(root, "fade", "auto");
        withWorld(scene -> {
            var provider = new IrisCeleritasShaderProvider();
            try (var holder = mockStatic(ShaderProviderHolder.class); var debug = mockStatic(IrisGlDebug.class)) {
                holder.when(ShaderProviderHolder::getProvider).thenReturn(provider);
                var links = captureTerrainLinks(debug);
                if (path.equals("abort")) {
                    var error = assertThrows(RuntimeException.class, () -> new DeferredWorldRenderingPipeline(pack));
                    assertEquals("shadowcomp.fsh", assertInstanceOf(ShaderCompileException.class, error.getCause()).getFile());
                    assertEquals(List.of("gbuffers_terrain_solid"), links.stream().map(TerrainLink::source).toList());
                } else {
                    var pipeline = new DeferredWorldRenderingPipeline(pack);
                    try {
                        assertEquals(List.of("gbuffers_terrain_solid"), links.stream().map(TerrainLink::source).toList());
                        assertTrue(GL20.glGetUniformLocation(links.get(0).id(), "shadowtex0") >= 0);
                        if (path.equals("live")) {
                            provider.prepareTerrainPrograms(pipeline);
                            assertEquals(List.of("gbuffers_terrain_solid", "shadow_solid"), links.stream().map(TerrainLink::source).toList());
                        }
                        for (var link : links) assertTrue(GL20.glIsProgram(link.id()));
                    } finally {
                        provider.deleteTerrainPrograms(pipeline);
                        pipeline.destroy();
                    }
                }
                for (var link : links) assertEquals(path.equals("live"), GL20.glIsProgram(link.id()));
                RetainedPrograms.afterPipelineBuilt();
                RetainedPrograms.afterPipelineBuilt();
                for (var link : links) assertFalse(GL20.glIsProgram(link.id()));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
                System.out.printf("[IrisShadowLink] path=%s released=%s%n", path, links);
            } finally {
                RetainedPrograms.useConfiguration(null);
            }
        });
    }

    private static void writeTerrain(Path folder, boolean tangent, float ao) throws IOException {
        Files.createDirectory(folder);
        Files.writeString(folder.resolve("gbuffers_terrain_solid.vsh"), tangent ? """
            #version 120
            attribute vec4 at_tangent;
            void main() { gl_Position = ftransform() + at_tangent; }
            """ : VERTEX);
        Files.writeString(folder.resolve("gbuffers_terrain_solid.fsh"), """
            #version 120
            const float ambientOcclusionLevel = %s;
            void main() { gl_FragColor = vec4(1.0); }
            """.formatted(ao));
    }

    private static GlProgram<?> solidProgram(IrisCeleritasShaderProvider provider) {
        var pass = TerrainRenderPass.builder().name("solid").primitiveType(QuadPrimitiveType.TRIANGULATED)
            .vertexType(provider.getVertexType(ChunkMeshFormats.VANILLA_LIKE)).build();
        var solid = new Material(pass, AlphaCutoffParameter.ZERO, true);
        provider.setRenderPassConfiguration(new RenderPassConfiguration<>(Map.of(), Map.of(), solid, solid, solid));
        return provider.getShaderOverride(pass);
    }

    private static void withDimensions(ShaderPack pack, boolean pulling, BiConsumer<PipelineManager, IrisCeleritasShaderProvider> action) {
        withWorld(scene -> {
            var provider = new IrisCeleritasShaderProvider();
            var manager = new PipelineManager(folder -> folder.equals("fixed")
                ? new FixedFunctionWorldRenderingPipeline()
                : new DeferredWorldRenderingPipeline(pack.getProgramSetForFolder(folder)));
            var previous = GLSMConfig.useVertexPulling;
            try (var holder = mockStatic(ShaderProviderHolder.class); var iris = mockStatic(Iris.class, CALLS_REAL_METHODS)) {
                GLSMConfig.useVertexPulling = () -> pulling;
                holder.when(ShaderProviderHolder::getProvider).thenReturn(provider);
                iris.when(Iris::getCurrentPack).thenReturn(Optional.of(pack));
                iris.when(Iris::getPipelineManager).thenReturn(manager);
                try {
                    action.accept(manager, provider);
                } finally {
                    manager.destroyPipeline();
                    RetainedPrograms.useConfiguration(null);
                }
            } finally {
                GLSMConfig.useVertexPulling = previous;
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        });
    }

    @ParameterizedTest
    @CsvSource({"false,0.75,true", "true,0.75,true", "false,0.25,true", "true,0.25,true", "false,0.75,false"})
    void cachedDimensionRestoresTerrainWithoutRelinking(boolean tangent, float ao, boolean pulling, @TempDir Path root) throws IOException {
        writeTerrain(root.resolve("world0"), true, 0.25f);
        writeTerrain(root.resolve("world-1"), tangent, ao);
        withDimensions(new ShaderPack(root, List.of()), pulling, (manager, provider) -> {
            var settings = BlockRenderingSettings.INSTANCE;
            var first = manager.preparePipeline("world0");
            var layout = provider.getVertexType(ChunkMeshFormats.VANILLA_LIKE);
            var original = solidProgram(provider);
            assertTrue(GL20.glIsProgram(original.handle()));
            assertEquals(0.25f, settings.getAmbientOcclusionLevel());
            settings.clearReloadRequired();
            manager.preparePipeline("world-1");
            assertEquals(ao, settings.getAmbientOcclusionLevel());
            assertEquals(tangent, provider.getVertexType(ChunkMeshFormats.VANILLA_LIKE) == layout);
            assertEquals(!tangent || ao != 0.25f, settings.isReloadRequired());
            settings.clearReloadRequired();
            assertSame(first, manager.preparePipeline("world0"));
            var restored = provider.getVertexType(ChunkMeshFormats.VANILLA_LIKE);
            var program = solidProgram(provider);
            System.out.printf("[IrisTerrainResume] pulling=%s tangent=%s ao=%s restoredAo=%s layoutReused=%s programReused=%s reload=%s%n",
                layout.getLayout().header() != null, tangent, ao, settings.getAmbientOcclusionLevel(),
                layout == restored, original == program, settings.isReloadRequired());
            assertAll(
                () -> assertEquals(0.25f, settings.getAmbientOcclusionLevel()),
                () -> assertEquals(!tangent || ao != 0.25f, settings.isReloadRequired()),
                () -> assertSame(layout, restored),
                () -> assertSame(original, program));
            settings.clearReloadRequired();
            assertSame(first, manager.preparePipeline("world0"));
            assertFalse(settings.isReloadRequired());
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void reloadingTerrainKeepsTheLinkAndRebuildsUniformBindings(boolean pulling, @TempDir Path root) throws IOException {
        writeTerrain(root.resolve("world0"), true, 0.25f);
        withDimensions(new ShaderPack(root, List.of()), pulling, (manager, provider) -> {
            manager.preparePipeline("world0");
            var first = solidProgram(provider);
            int handle = first.handle();
            manager.destroyPipeline();
            assertTrue(GL20.glIsProgram(handle));
            manager.preparePipeline("world0");
            var second = solidProgram(provider);
            assertEquals(handle, second.handle());
            assertNotSame(first.getInterface(), second.getInterface());
        });
    }

    private static ShaderPack materialPack(Path root) throws IOException {
        writeTerrain(root.resolve("world0"), true, 0.25f);
        Files.writeString(root.resolve("world0/gbuffers_water.vsh"), VERTEX);
        Files.writeString(root.resolve("world0/gbuffers_water.fsh"), "#version 120\nvoid main() { gl_FragColor = vec4(1.0); }\n");
        Files.writeString(root.resolve("shaders.properties"), "separateAo=true\noldLighting=false\nblend.gbuffers_water=off\n");
        Files.writeString(root.resolve("block.properties"), "block.77=minecraft:stone\nblock.81=minecraft:grass_block:snowy=true\n");
        Files.writeString(root.resolve("item.properties"), "item.23=minecraft:iron_sword\n");
        Files.writeString(root.resolve("entity.properties"), "entity.37=minecraft:pig\n");
        return new ShaderPack(root, List.of());
    }

    private static void assertMaterialPackActive() {
        var settings = BlockRenderingSettings.INSTANCE;
        assertTrue(settings.shouldUseExtendedVertexFormat());
        assertTrue(settings.shouldUseSeparateAo());
        assertTrue(settings.shouldDisableDirectionalShading());
        assertTrue(settings.shouldWriteStainedGlassDepth());
        assertEquals(0.25f, settings.getAmbientOcclusionLevel());
        assertEquals(77, settings.getBlockStateId(Blocks.STONE, 0));
        assertTrue(settings.getSnowyBlocks().contains(Blocks.GRASS));
        assertEquals(23, settings.getItemIds().getInt(new NamespacedId("iron_sword")));
        assertEquals(37, settings.getEntityIds().getInt(new NamespacedId("pig")));
    }

    @Test
    void cachedFixedAndDeferredPipelinesRestoreTheirMaterialRules(@TempDir Path root) throws IOException {
        withDimensions(materialPack(root), false, (manager, provider) -> {
            var settings = BlockRenderingSettings.INSTANCE;
            var first = manager.preparePipeline("world0");
            var fixed = manager.preparePipeline("fixed");
            assertFalse(settings.shouldUseExtendedVertexFormat());
            assertSame(first, manager.preparePipeline("world0"));
            assertMaterialPackActive();
            assertSame(fixed, manager.preparePipeline("fixed"));
            assertFalse(settings.shouldUseExtendedVertexFormat());
            assertFalse(settings.shouldUseSeparateAo());
            assertFalse(settings.shouldDisableDirectionalShading());
            assertFalse(settings.shouldWriteStainedGlassDepth());
            assertFalse(settings.hasSnowyEntries());
            assertEquals(-1, settings.getBlockStateId(Blocks.STONE, 0));
            assertNull(settings.getItemIds());
            assertNull(settings.getEntityIds());
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void precompileKeepsActiveTerrainEvenWhenLinkingFails(boolean fail, @TempDir Path root) throws IOException {
        var preview = Files.createDirectory(root.resolve("preview"));
        if (fail) {
            Files.writeString(preview.resolve("shadowcomp.fsh"), "#version 120\nvoid main() { gl_FragColor = unresolvedFunction(); }\n");
        }
        var other = shadowReaderPack(preview, "fade", "auto");
        withDimensions(materialPack(Files.createDirectory(root.resolve("active"))), true, (manager, provider) -> {
            var active = manager.preparePipeline("world0");
            var program = solidProgram(provider);
            BlockRenderingSettings.INSTANCE.clearReloadRequired();
            if (fail) {
                var error = assertThrows(RuntimeException.class, () -> new DeferredWorldRenderingPipeline(other));
                assertEquals("shadowcomp.fsh", assertInstanceOf(ShaderCompileException.class, error.getCause()).getFile());
            } else {
                var scratch = new DeferredWorldRenderingPipeline(other);
                try {
                    provider.compileTerrainPrograms(scratch.getCeleritasTerrainPipeline());
                } finally {
                    manager.discardPipeline(scratch);
                }
            }
            assertSame(active, manager.getPipelineNullable());
            assertMaterialPackActive();
            assertSame(program, solidProgram(provider));
            assertFalse(BlockRenderingSettings.INSTANCE.isReloadRequired());
        });
    }

    private record Scene(GlFramebuffer framebuffer, RenderTarget color, DepthTexture depth) {}

    private static void withWorld(Consumer<Scene> action) {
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
            action.accept(new Scene(world, color, depth));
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
