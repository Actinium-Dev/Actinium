package dhj.embeddedt.embeddium.impl.render.chunk;

import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import dhj.embeddedt.embeddium.impl.common.util.NativeBuffer;
import dhj.embeddedt.embeddium.impl.gl.arena.PendingUpload;
import dhj.embeddedt.embeddium.impl.gl.arena.staging.FallbackStagingBuffer;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlBufferUsage;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlMutableBuffer;
import dhj.embeddedt.embeddium.impl.gl.device.RenderDevice;
import dhj.embeddedt.embeddium.impl.gl.device.DirectMultiDrawBatch;
import dhj.embeddedt.embeddium.impl.gl.shader.GlProgram;
import dhj.embeddedt.embeddium.impl.gl.shader.GlShader;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderBindingContext;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderConstants;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderType;
import dhj.embeddedt.embeddium.impl.gl.shader.uniform.GlUniform;
import dhj.embeddedt.embeddium.impl.gl.shader.uniform.GlUniformBlock;
import dhj.embeddedt.embeddium.impl.gl.shader.uniform.GlUniformFloat4v;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.gl.util.VertexRange;
import dhj.embeddedt.embeddium.impl.render.chunk.data.SectionRenderDataStorage;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderList;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.RenderVisualsService;
import dhj.embeddedt.embeddium.impl.render.chunk.multidraw.BatchAssembler;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegionTestFactory;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.chunk.fog.FogService;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkFogMode;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderEnvironment;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderOptions;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderTextureSlot;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.DefaultChunkShaderInterface;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.TerrainVertexBufferBinding;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexEncoder;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.impl.QuadRelativeChunkVertex;
import dhj.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import dhj.embeddedt.embeddium.impl.render.viewport.CameraTransform;
import dhj.embeddedt.embeddium.impl.model.quad.properties.ModelQuadFacing;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.stream.Stream;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import java.util.function.UnaryOperator;

import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class PulledTerrainGLTest extends GLStateManagerIntegrationFixture {
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4, RenderRegion.REGION_SIZE - 1})
    void fadesTerrainAndReusesCompletedRegionUniformsPerProgram(int section) {
        assumeTrue(VertexFetchMode.isPullingSupported());
        var device = RenderDevice.INSTANCE;
        device.makeActive();
        try (var commands = device.createCommandList()) {
            var type = new QuadRelativeChunkVertex();
            int durationMs = 1000;
            long duration = TimeUnit.MILLISECONDS.toNanos(durationMs);
            long loaded = TimeUnit.SECONDS.toNanos(10);
            var pass = TerrainRenderPass.builder().name("fade").vertexType(type)
                    .primitiveType(QuadPrimitiveType.TRIANGULATED).hasNoLightmap(true)
                    .chunkFadeInDurationMs(durationMs).build();
            var uploads = new AtomicInteger();
            var program = createFadeProgram(pass, ChunkFogMode.SMOOTH,
                    context -> new CountingFadeBindings(context, uploads));
            var staging = new FallbackStagingBuffer(commands);
            var resources = new RenderRegion.DeviceResources(commands, staging, pass.bytesPerPrimitive());
            int vao = GL30.glGenVertexArrays();
            int indices = GL15.glGenBuffers();
            int texture = GL11.glGenTextures();
            int color = GL11.glGenTextures();
            int framebuffer = GL30.glGenFramebuffers();
            try {
                var material = new Material(pass, AlphaCutoffParameter.ZERO, false);
                var data = BufferUtils.createByteBuffer(pass.bytesPerPrimitive());
                type.createEncoder().writePrimitive(LWJGL.memAddress(data), material, quad(0xFFFFFFFF), section);
                commands.uploadData((GlMutableBuffer) resources.getVertexBuffer(), data, GlBufferUsage.STATIC_DRAW);
                GL30.glBindVertexArray(vao);
                GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indices);
                GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, new int[] {0, 1, 2, 2, 3, 0}, GL15.GL_STATIC_DRAW);
                GL13.glActiveTexture(GL13.GL_TEXTURE0);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, color);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 4, 4, 0, GL11.GL_RGBA,
                        GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
                GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, color, 0);
                assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER));
                GL11.glViewport(0, 0, 4, 4);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
                var texel = BufferUtils.createByteBuffer(4);
                texel.put(new byte[] {(byte) 255, 0, 0, (byte) 128}).flip();
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0, GL11.GL_RGBA,
                        GL11.GL_UNSIGNED_BYTE, texel);
                GL11.glDisable(GL11.GL_BLEND);
                GL11.glDisable(GL11.GL_DEPTH_TEST);
                GL11.glDisable(GL11.GL_CULL_FACE);
                program.bind();
                var shader = program.getInterface();
                shader.setupState(pass);
                shader.setProjectionMatrix(new Matrix4f());
                shader.setModelViewMatrix(new Matrix4f());
                shader.setRegionOffset(-16 * LocalSectionIndex.unpackX(section), -16 * LocalSectionIndex.unpackY(section),
                        -16 * LocalSectionIndex.unpackZ(section));
                shader.setTextureSlot(ChunkShaderTextureSlot.BLOCK, 0);

                long[] loadTimes = new long[RenderRegion.REGION_SIZE];
                loadTimes[section] = loaded;
                loadTimes[LocalSectionIndex.incY(section)] = loaded - duration;
                try (var binding = new TerrainVertexBufferBinding(pass.vertexFetchMode(), device, shader.getVertexDataTextureUnit())) {
                    binding.bind(resources);
                    shader.setSectionFadeProgress(loaded, loadTimes, loaded);
                    assertFadePixel(0, 255);
                    assertEquals(1.0f, readFade(program, LocalSectionIndex.incY(section)));
                    assertEquals(1.0f, readFade(program, LocalSectionIndex.decY(section)));
                    shader.setSectionFadeProgress(loaded + duration / 2, loadTimes, loaded);
                    assertFadePixel(128, 128);
                    shader.setSectionFadeProgress(loaded + duration, loadTimes, loaded);
                    assertFadePixel(255, 0);
                    shader.setSectionFadeProgress(loaded + 2 * duration, loadTimes, loaded);
                    assertEquals(3, uploads.get());

                    long next = loaded + 3 * duration;
                    loadTimes[section] = next;
                    shader.setSectionFadeProgress(next, loadTimes, next);
                    assertFadePixel(0, 255);
                    shader.setSectionFadeProgress(next, new long[RenderRegion.REGION_SIZE], 0);
                    assertFadePixel(255, 0);
                    assertEquals(5, uploads.get());
                }

                var second = createFadeProgram(pass, ChunkFogMode.SMOOTH, UnaryOperator.identity());
                try {
                    second.bind();
                    second.getInterface().setSectionFadeProgress(loaded + 4 * duration, loadTimes, loaded + 3 * duration);
                    assertEquals(1.0f, readFade(second, section));
                } finally {
                    second.unbind();
                    second.delete();
                }
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                program.unbind();
                program.delete();
                GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
                GL30.glDeleteFramebuffers(framebuffer);
                GL11.glDeleteTextures(color);
                GL11.glDeleteTextures(texture);
                GL30.glBindVertexArray(0);
                GL30.glDeleteVertexArrays(vao);
                GL15.glDeleteBuffers(indices);
                resources.delete(commands);
                staging.delete(commands);
            }
        } finally {
            device.makeInactive();
        }
    }

    @ParameterizedTest
    @CsvSource({"0,SMOOTH", "-1,SMOOTH", "1000,NONE"})
    void omitsFadeUniformWhenFadingOrFogIsDisabled(int durationMs, ChunkFogMode fogMode) {
        var pass = TerrainRenderPass.builder().name("no_fade").vertexType(ChunkMeshFormats.COMPACT)
                .primitiveType(QuadPrimitiveType.TRIANGULATED).hasNoLightmap(true)
                .chunkFadeInDurationMs(durationMs).build();
        var program = createFadeProgram(pass, fogMode, UnaryOperator.identity());
        try {
            program.bind();
            assertEquals(-1, GL20.glGetUniformLocation(program.handle(), "celeritas_ChunkFade"));
            program.getInterface().setSectionFadeProgress(0, new long[RenderRegion.REGION_SIZE], 0);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            program.unbind();
            program.delete();
        }
    }

    private static GlProgram<DefaultChunkShaderInterface> createFadeProgram(TerrainRenderPass pass, ChunkFogMode fogMode,
            UnaryOperator<ShaderBindingContext> bindings) {
        var options = new ChunkShaderOptions(List.of(fogMode), pass);
        var mode = pass.vertexFetchMode();
        var sources = mode.isPulled()
                ? VertexFetchGenerator.sources(pass.vertexType().getLayout(), 4, mode, false)
                : Map.of(VertexFetchGenerator.IMPORT_NAME, "");
        var vertex = ShaderLoader.loadShader(ShaderType.VERTEX, "actinium:blocks/block_layer_opaque.vsh",
                options.constants(), sources, VertexFetchGenerator.requiredExtensions(mode));
        var fragment = ShaderLoader.loadShader(ShaderType.FRAGMENT, "actinium:blocks/block_layer_opaque.fsh",
                options.constants());
        try {
            var builder = GlProgram.builder("chunk_fade").attachShader(vertex).attachShader(fragment);
            if (!mode.isPulled()) {
                int index = 0;
                for (var attribute : pass.vertexType().getVertexFormat().getAttributes()) {
                    builder.bindAttribute(attribute.getName(), index++);
                }
            }
            return builder.link(context -> new DefaultChunkShaderInterface(bindings.apply(context), options,
                    new ChunkShaderEnvironment(new TestFog(fogMode))));
        } finally {
            vertex.delete();
            fragment.delete();
        }
    }

    private static float readFade(GlProgram<?> program, int section) {
        int location = GL20.glGetUniformLocation(program.handle(), "celeritas_ChunkFade[" + section / 4 + "]");
        float[] fades = new float[4];
        GL20.glGetUniformfv(program.handle(), location, fades);
        return fades[section % 4];
    }

    private static void assertFadePixel(int red, int blue) {
        GL32.glDrawElementsBaseVertex(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_INT, 0L, 0);
        var pixel = BufferUtils.createByteBuffer(4);
        GL11.glReadPixels(2, 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        assertEquals(red, Byte.toUnsignedInt(pixel.get(0)), 1);
        assertEquals(0, Byte.toUnsignedInt(pixel.get(1)));
        assertEquals(blue, Byte.toUnsignedInt(pixel.get(2)), 1);
        assertEquals(128, Byte.toUnsignedInt(pixel.get(3)), 1);
    }

    private record CountingFadeBindings(ShaderBindingContext delegate, AtomicInteger uploads)
            implements ShaderBindingContext {
        @Override
        @SuppressWarnings("unchecked")
        public <U extends GlUniform<?>> U bindUniformIfPresent(String name, IntFunction<U> factory) {
            if (!name.equals("celeritas_ChunkFade")) {
                return delegate.bindUniformIfPresent(name, factory);
            }
            return delegate.bindUniformIfPresent(name, index -> {
                if (!(factory.apply(index) instanceof GlUniformFloat4v)) {
                    throw new AssertionError("Expected a vec4 array uniform");
                }
                return (U) new GlUniformFloat4v(index) {
                    @Override
                    public void setArray(FloatBuffer value) {
                        super.setArray(value);
                        uploads.incrementAndGet();
                    }
                };
            });
        }

        @Override
        public GlUniformBlock bindUniformBlockIfPresent(String name, int bindingPoint) {
            return delegate.bindUniformBlockIfPresent(name, bindingPoint);
        }
    }

    private record TestFog(ChunkFogMode mode) implements FogService {
        @Override
        public float getFogEnd() {
            return 32.0f;
        }

        @Override
        public float getFogStart() {
            return 16.0f;
        }

        @Override
        public float getFogDensity() {
            return 0.0f;
        }

        @Override
        public int getFogShapeIndex() {
            return FOG_SHAPE_SPHERICAL;
        }

        @Override
        public float getFogCutoff() {
            return getFogEnd();
        }

        @Override
        public float[] getFogColor() {
            return new float[] {0, 0, 1, 1};
        }

        @Override
        public ChunkFogMode getFogMode() {
            return mode;
        }
    }

    @Test
    void preservesSortedDrawOrderAcrossPagesAndIndexUpdates() {
        assumeTrue(VertexFetchMode.isPullingSupported());
        var device = RenderDevice.INSTANCE;
        device.makeActive();
        try (var commands = device.createCommandList()) {
            var type = new QuadRelativeChunkVertex();
            var pass = TerrainRenderPass.builder().name("paged_quad").vertexType(type)
                    .primitiveType(QuadPrimitiveType.TRIANGULATED).hasNoLightmap(true)
                    .useReverseOrder(true).useTranslucencySorting(true).build();
            var material = new Material(pass, AlphaCutoffParameter.ZERO, false);
            var configuration = new RenderPassConfiguration<>(Map.of(), Map.of("test", List.of(pass)),
                    material, material, material);
            var program = createProgram(pass.vertexFetchMode(), new ChunkShaderOptions(List.of(), pass).constants(), type);
            int stride = pass.bytesPerPrimitive();
            var staging = new FallbackStagingBuffer(commands);
            var region = RenderRegionTestFactory.paged(staging, stride, stride * 3L);
            var resources = region.createResources(commands);
            var storage = region.createStorage(pass, configuration);
            var list = new ChunkRenderList(region);
            int vao = GL30.glGenVertexArrays();
            var encoder = type.createEncoder();
            var data = BufferUtils.createByteBuffer(stride * 2);
            var ranges = Map.of(ModelQuadFacing.UNASSIGNED, new VertexRange(0, 4));
            var params = SectionRenderDataStorage.BatchCacheParams.of(false, 0);
            try {
                for (int section : new int[] { 0, 2, 1 }) {
                    encoder.writePrimitive(LWJGL.memAddress(data), material,
                            section == 0 ? quad(0x800000FF) : section == 1 ? quad(0x8000FF00) : quad(0x80FF0000), 0);
                    data.limit(section == 1 ? 2 * stride : stride);
                    var vertices = NativeBuffer.copy(data);
                    var indices = makeQuadIndices();
                    try {
                        var upload = PendingUpload.of(vertices);
                        var indexUpload = PendingUpload.of(indices);
                        if (resources.uploadGeometry(commands, new ArrayList<>(List.of(upload)))) region.refresh(commands);
                        if (resources.getOrCreateIndexArena(commands).upload(commands, Stream.of(indexUpload))) region.refresh(commands);
                        storage.setMeshes(section, upload.getResult(), indexUpload.getResult(), ranges);
                    } finally {
                        vertices.free();
                        indices.free();
                    }
                }
                for (int section = 0; section < 3; section++) {
                    list.add(section, 1 << RenderVisualsService.HAS_BLOCK_GEOMETRY);
                }
                assertEquals(2, resources.getGeometryPageCount());
                for (int page = 0; page < 2; page++) {
                    assertTrue(resources.getGeometryPage(page).getArena().getDeviceAllocatedMemoryL() <= stride * 3L);
                }
                var owner = storage.getGeometryArena(1);
                var camera = new CameraTransform(0, 0, 0);
                var cached = BatchAssembler.createCachedBatch(region, storage, list, camera, pass, false,
                        commands, MultiDrawMode.DIRECT, (cmd, r, p, page) -> null);
                storage.storeCachedMultiDrawBatch(commands, params, cached);
                storage.removeIndexBuffer(1);
                var replacement = makeQuadIndices();
                try {
                    var upload = PendingUpload.of(replacement);
                    if (resources.getIndexArena().upload(commands, Stream.of(upload))) region.refresh(commands);
                    storage.replaceIndexBuffer(1, upload.getResult());
                } finally {
                    replacement.free();
                }
                assertNull(storage.getCachedMultiDrawBatch(commands, params));
                assertSame(owner, storage.getGeometryArena(1));
                cached = BatchAssembler.createCachedBatch(region, storage, list, camera, pass, false,
                        commands, MultiDrawMode.DIRECT, (cmd, r, p, page) -> null);
                storage.storeCachedMultiDrawBatch(commands, params, cached);
                assertEquals(List.of(resources.getGeometryPage(0), resources.getGeometryPage(1), resources.getGeometryPage(0)),
                        cached.getPageBatches().stream().map(draw -> draw.page()).toList());

                GL30.glBindVertexArray(vao);
                GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, resources.getIndexBuffer().handle());
                program.bind();
                setUniforms(program, pass.vertexFetchMode());
                GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
                GL11.glClearColor(0, 0, 0, 1);
                GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                GL11.glEnable(GL11.GL_BLEND);
                GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
                try (var binding = new TerrainVertexBufferBinding(pass.vertexFetchMode(), device, 2)) {
                    for (var draw : cached.getPageBatches()) {
                        binding.bind(draw.page());
                        var batch = (DirectMultiDrawBatch) draw.batch();
                        assertEquals(1, batch.size());
                        GL32.glDrawElementsBaseVertex(GL11.GL_TRIANGLES, LWJGL.memGetInt(batch.pElementCount),
                                GL11.GL_UNSIGNED_INT, LWJGL.memGetAddress(batch.pElementPointer),
                                LWJGL.memGetInt(batch.pBaseVertex));
                    }
                }
                var pixel = BufferUtils.createByteBuffer(4);
                GL11.glReadPixels(WINDOW_WIDTH / 2, WINDOW_HEIGHT / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
                assertTrue(Math.abs(Byte.toUnsignedInt(pixel.get(0)) - 128) <= 1);
                assertTrue(Math.abs(Byte.toUnsignedInt(pixel.get(1)) - 64) <= 1);
                assertTrue(Math.abs(Byte.toUnsignedInt(pixel.get(2)) - 32) <= 1);
            } finally {
                GL11.glDisable(GL11.GL_BLEND);
                program.unbind();
                program.delete();
                GL30.glBindVertexArray(0);
                GL30.glDeleteVertexArrays(vao);
                region.delete(commands);
                staging.delete(commands);
            }
        } finally {
            device.makeInactive();
        }
    }

    private static NativeBuffer makeQuadIndices() {
        var indices = BufferUtils.createByteBuffer(6 * Integer.BYTES);
        indices.asIntBuffer().put(new int[] { 0, 1, 2, 2, 3, 0 });
        return NativeBuffer.copy(indices);
    }

    @Test
    void readsTheSecondQuadThroughABufferTexture() {
        assumeTrue(GL.getCapabilities().OpenGL33);
        drawSecondQuad(VertexFetchMode.PULLED);
    }

    @Test
    void readsTheSecondQuadThroughShaderStorage() {
        assumeTrue(GL.getCapabilities().OpenGL43);
        assumeTrue(VertexFetchMode.select(QuadRelativeChunkVertex.LAYOUT) == VertexFetchMode.PULLED_STORAGE);
        drawSecondQuad(VertexFetchMode.PULLED_STORAGE);
    }

    private static void drawSecondQuad(VertexFetchMode mode) {
        var device = RenderDevice.INSTANCE;
        device.makeActive();
        try (var commands = device.createCommandList()) {
            var type = new QuadRelativeChunkVertex();
            var pass = TerrainRenderPass.builder().name("pulled_quad").vertexType(type)
                    .primitiveType(QuadPrimitiveType.TRIANGULATED).hasNoLightmap(true).build();
            var constants = new ChunkShaderOptions(List.of(), pass).constants();
            var program = createProgram(mode, constants, type);
            int stride = pass.bytesPerPrimitive();
            var stagingBuffer = new FallbackStagingBuffer(commands);
            var resources = new RenderRegion.DeviceResources(commands, stagingBuffer, stride);
            int vao = GL30.glGenVertexArrays();
            int indices = GL15.glGenBuffers();
            try {
                var data = BufferUtils.createByteBuffer(2 * stride);
                var encoder = type.createEncoder();
                var material = new Material(pass, AlphaCutoffParameter.ZERO, false);
                long address = LWJGL.memAddress(data);
                encoder.writePrimitive(address, material, quad(0xFF0000FF), 0);
                encoder.writePrimitive(address + stride, material, quad(0xFF00FF00), 0);
                commands.uploadData((GlMutableBuffer) resources.getVertexBuffer(), data, GlBufferUsage.STATIC_DRAW);

                GL30.glBindVertexArray(vao);
                GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indices);
                GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, new int[] { 0, 1, 2, 2, 3, 0 }, GL15.GL_STATIC_DRAW);
                program.bind();
                setUniforms(program, mode);
                GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
                GL11.glClearColor(0, 0, 0, 1);
                GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                try (var binding = new TerrainVertexBufferBinding(mode, device, 2)) {
                    binding.bind(resources);
                    GL32.glDrawElementsBaseVertex(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_INT, 0L, 4);
                }
                var pixel = BufferUtils.createByteBuffer(4);
                GL11.glReadPixels(WINDOW_WIDTH / 2, WINDOW_HEIGHT / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
                assertEquals(0, Byte.toUnsignedInt(pixel.get(0)));
                assertEquals(255, Byte.toUnsignedInt(pixel.get(1)));
                assertEquals(0, Byte.toUnsignedInt(pixel.get(2)));
            } finally {
                program.unbind();
                program.delete();
                GL30.glBindVertexArray(0);
                GL30.glDeleteVertexArrays(vao);
                GL15.glDeleteBuffers(indices);
                resources.delete(commands);
                stagingBuffer.delete(commands);
            }
        } finally {
            device.makeInactive();
        }
    }

    private static void setUniforms(GlProgram<?> program, VertexFetchMode mode) {
        float[] identity = new Matrix4f().get(new float[16]);
        GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(program.handle(), "u_ModelViewMatrix"), false, identity);
        GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(program.handle(), "u_ProjectionMatrix"), false, identity);
        if (mode == VertexFetchMode.PULLED) {
            GL20.glUniform1i(GL20.glGetUniformLocation(program.handle(), VertexFetchGenerator.VERTEX_DATA_SAMPLER), 2);
        }
    }

    private static GlProgram<Void> createProgram(VertexFetchMode mode, ShaderConstants constants, QuadRelativeChunkVertex type) {
        var sources = VertexFetchGenerator.sources(type.getLayout(), 4, mode, false);
        var vertex = ShaderLoader.loadShader(ShaderType.VERTEX, "actinium:blocks/block_layer_opaque.vsh", constants, sources,
                VertexFetchGenerator.requiredExtensions(mode));
        var fragment = new GlShader(ShaderType.FRAGMENT, "pulled_quad.fsh", """
                #version 330 core
                in vec4 v_Color;
                out vec4 fragColor;
                void main() { fragColor = v_Color; }
                """);
        try {
            return GlProgram.builder("pulled_quad").attachShader(vertex).attachShader(fragment).link(context -> null);
        } finally {
            vertex.delete();
            fragment.delete();
        }
    }

    private static ChunkVertexEncoder.Vertex[] quad(int color) {
        var vertices = ChunkVertexEncoder.Vertex.uninitializedQuad();
        vertices[0].x = vertices[3].x = -0.75f;
        vertices[1].x = vertices[2].x = 0.75f;
        vertices[0].y = vertices[1].y = -0.75f;
        vertices[2].y = vertices[3].y = 0.75f;
        for (var vertex : vertices) {
            vertex.color = color;
        }
        return vertices;
    }
}
