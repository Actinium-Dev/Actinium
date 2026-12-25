package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormatElement;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.numeric.NumericBuffer;
import com.gtnewhorizons.angelica.glsm.numeric.NumericKernels;
import com.gtnewhorizons.angelica.glsm.numeric.ScalarVertexKernelImpl;
import com.gtnewhorizons.angelica.glsm.numeric.VertexKernel;
import com.gtnewhorizons.angelica.glsm.streaming.GlSoftwareVertexTransformsImpl;
import com.gtnewhorizons.angelica.glsm.streaming.SoftwareVertexBatch;
import com.gtnewhorizons.angelica.glsm.streaming.SoftwareVertexCommandLayout;
import com.gtnewhorizons.angelica.glsm.streaming.SoftwareVertexTransforms;
import com.gtnewhorizons.angelica.glsm.streaming.BenchmarkOptions;
import com.gtnewhorizons.angelica.glsm.streaming.PersistentStreamingBuffer;
import net.coderbot.batchedentityrendering.impl.BatchVertexFormats;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Locale;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Compares complete production CPU and compute submissions with one shared ordinary mesh draw. */
class SoftwareVertexBatchCostGLTest extends GLStateManagerIntegrationFixture {
    private static final VertexFormat FORMAT = BatchVertexFormats.POSITION_COLOR_TEXTURE_LIGHTF_NORMAL;
    private static final VertexKernel SCALAR = new ScalarVertexKernelImpl();
    private static final int[] VERTICES = {24, 216, 1024, 8192};
    private static final int[] NO_DYNAMIC = new int[0];
    private static final Variant[] VARIANTS = Variant.values();
    private static boolean routeFormats;
    private GlFramebuffer target;
    private int targetTexture;

    private enum Variant { NATIVE, SCALAR, PRODUCTION, GPU_ENCODED }

    @BeforeAll
    static void installCanonicalFormatRouting() {
        routeVertexFormats(false);
        VertexFormat.registerSetupBufferStateOverride((format, offset) -> {
            if (!routeFormats) return false;
            long pointer = offset;
            for (VertexFormatElement element : format.getElements()) {
                final VertexFormatElement.Usage usage = element.getUsage();
                final int location = usage.getAttributeLocation(element.getIndex());
                GLSMVertexInput.glEnableVertexAttribArray(location);
                GLSMVertexInput.glVertexAttribPointer(location, element.getCount(), element.getType().getGlType(),
                    usage.isNormalized(), format.getVertexSize(), pointer);
                pointer += element.getByteSize();
            }
            GLStateManager.getVaoManager().setVertexFlags(format.getVertexFlags());
            return true;
        });
        VertexFormat.registerClearBufferStateOverride(format -> {
            if (!routeFormats) return false;
            for (VertexFormatElement element : format.getElements()) {
                GLSMVertexInput.glDisableVertexAttribArray(element.getUsage().getAttributeLocation(element.getIndex()));
            }
            GLStateManager.getVaoManager().setVertexFlags(0);
            return true;
        });
    }

    @BeforeEach
    void initializeProductionDrawState() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("SoftwareVertexBatchCostGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        assumeTrue(GlSoftwareVertexTransformsImpl.isSupported(RENDER_BACKEND));
        GLStateManager.recreateDefaultVertexArray();
        routeFormats = true;
        ShaderManager.enable();
        ShaderManager.getInstance().activate();
        GLSMRasterizer.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        GLSMEnable.glDisable(GL11.GL_TEXTURE_2D);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMEnable.glDisable(GL11.GL_TEXTURE_2D);
        GLSMEnable.glDisable(GL11.GL_LIGHTING);
        GLSMEnable.glDisable(GL11.GL_FOG);
        GLSMEnable.glDisable(GL11.GL_CULL_FACE);
        GLSMEnable.glDisable(GL11.GL_DEPTH_TEST);
        GLSMEnable.glDisable(GL11.GL_BLEND);
        GLSMDepthStencilAlpha.disableAlphaTest();
        GLSMCurrentAttribs.glColor4f(1, 1, 1, 1);
        GLSMBlend.glColorMask(true, true, true, true);
        GLSMBlend.glClearColor(0, 0, 0, 1);
        targetTexture = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, targetTexture);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, WINDOW_WIDTH, WINDOW_HEIGHT, 0,
            GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        target = new GlFramebuffer();
        target.addColorAttachment(0, targetTexture);
        target.drawBuffers(new int[] {0});
        target.readBuffer(0);
        target.bind();
        assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, RENDER_BACKEND.checkFramebufferStatus(GL30.GL_FRAMEBUFFER));
    }

    @AfterEach
    void releaseDrawState() {
        if (target != null) {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            target.destroy();
            GLSMTextures.glDeleteTextures(targetTexture);
        }
        routeFormats = false;
        if (ShaderManager.getInstance().isActive()) ShaderManager.getInstance().deactivate();
        ShaderManager.disable();
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void completeCpuAndGpuSubmissionsProduceTheSameVerticesAndPixels() {
        for (int vertices : VERTICES) {
            for (boolean manyCommands : new boolean[] {false, true}) {
                for (boolean dynamic : new boolean[] {false, true}) {
                    try (Batch batch = new Batch(vertices, manyCommands, dynamic)) {
                        batch.verify();
                        if (dynamic) {
                            for (Command command : batch.commands) command.source.data[5] ^= 0x00202020;
                            batch.verify();
                        }
                    }
                }
            }
        }
    }

    @Test
    void compareCompleteSoftwareVertexBatchCost() {
        assumeTrue(Boolean.getBoolean("actinium.benchmark.softwareVertices"));
        assumeTrue(GL.getCapabilities().OpenGL33);
        final int warmup = Integer.getInteger("actinium.benchmark.softwareVertices.warmup", 16);
        final int samples = Integer.getInteger("actinium.benchmark.softwareVertices.samples", 63);
        final long warmupMillis = Long.getLong("actinium.benchmark.softwareVertices.warmupMillis", 1000L);
        final int batchesPerFrame = Integer.getInteger("actinium.benchmark.softwareVertices.batchesPerFrame", 4);
        final boolean raw = Boolean.getBoolean("actinium.benchmark.softwareVertices.raw");
        assertTrue(warmup >= 0 && samples > 0 && batchesPerFrame > 0);
        System.out.printf(Locale.ROOT,
            "software-vertices-device renderer=%s gl=%s java=%s vectorModuleResolved=%s vectorKernel=%s vectorized=%s vectorBits=%d warmup=%d warmupMillis=%d samples=%d batchesPerFrame=%d framebuffer=%dx%d%n",
            GL11.glGetString(GL11.GL_RENDERER), GL11.glGetString(GL11.GL_VERSION), Runtime.version(),
            ModuleLayer.boot().findModule("jdk.incubator.vector").isPresent(), NumericKernels.vertices().getClass().getName(),
            NumericKernels.isVectorized(), NumericKernels.vectorBits(), warmup, warmupMillis, samples, batchesPerFrame, WINDOW_WIDTH, WINDOW_HEIGHT);
        for (int vertices : BenchmarkOptions.sizes("actinium.benchmark.softwareVertices.vertices", VERTICES)) {
            for (int[] commandVertices : commandCases(vertices)) {
                for (boolean dynamic : new boolean[] {false, true}) {
                    if (!BenchmarkOptions.selected("actinium.benchmark.softwareVertices.source", dynamic ? "dynamic" : "static")) continue;
                    try (Batch batch = new Batch(vertices, commandVertices, dynamic)) {
                        batch.verify();
                        batch.measure(warmup, warmupMillis, samples, batchesPerFrame, raw);
                    }
                }
            }
        }
    }

    private static int[][] commandCases(int vertices) {
        final String counts = "actinium.benchmark.softwareVertices.commandCounts";
        final String sizes = "actinium.benchmark.softwareVertices.verticesPerCommand";
        final boolean configuredCounts = System.getProperty(counts) != null;
        final boolean configuredSizes = System.getProperty(sizes) != null;
        if (configuredCounts && configuredSizes) {
            throw new IllegalArgumentException("Choose commandCounts or verticesPerCommand for software benchmarks");
        }
        if (configuredCounts || configuredSizes) {
            final int[] requested = BenchmarkOptions.sizes(configuredCounts ? counts : sizes);
            final int[][] result = new int[requested.length][];
            for (int index = 0; index < requested.length; index++) {
                result[index] = configuredCounts ? balancedCommands(vertices, requested[index])
                    : fixedCommands(vertices, requested[index]);
            }
            return result;
        }
        final boolean single = BenchmarkOptions.selected("actinium.benchmark.softwareVertices.commands", "single");
        final boolean many = BenchmarkOptions.selected("actinium.benchmark.softwareVertices.commands", "many");
        final int[][] result = new int[(single ? 1 : 0) + (many ? 1 : 0)][];
        int index = 0;
        if (single) result[index++] = balancedCommands(vertices, 1);
        if (many) result[index] = balancedCommands(vertices, Math.min(16, vertices / 4));
        return result;
    }

    private static int[] balancedCommands(int vertices, int commandCount) {
        if (vertices <= 0 || vertices % 4 != 0 || commandCount <= 0 || commandCount > vertices / 4) {
            throw new IllegalArgumentException("Software benchmark commands require complete nonempty quads");
        }
        final int quads = vertices / 4;
        final int[] result = new int[commandCount];
        for (int index = 0; index < result.length; index++) {
            result[index] = (quads / commandCount + (index < quads % commandCount ? 1 : 0)) * 4;
        }
        return result;
    }

    private static int[] fixedCommands(int vertices, int commandVertices) {
        if (vertices <= 0 || vertices % 4 != 0 || commandVertices <= 0 || commandVertices % 4 != 0) {
            throw new IllegalArgumentException("Software benchmark command sizes must contain complete quads");
        }
        final int[] result = new int[(vertices + commandVertices - 1) / commandVertices];
        for (int index = 0; index < result.length; index++) result[index] = Math.min(commandVertices, vertices - index * commandVertices);
        return result;
    }

    private static final class Command {
        final TemplateBuffer source;
        final Matrix4f pose;
        final Matrix4f texture = new Matrix4f().translation(0.125F, 0.25F, 0).scale(0.5F, 0.75F, 1);
        final int color, light;

        Command(int firstQuad, int quads, int index) {
            source = new TemplateBuffer(vertices(firstQuad, quads), quads * 4, GL11.GL_QUADS);
            final int poseIndex = index % 16;
            pose = new Matrix4f().translation(0.125F + poseIndex / 64.0F, -0.0625F + poseIndex / 128.0F, 0)
                .scale(0.5F, 0.75F, 1);
            color = 0xD0B08060 + index;
            light = 0x00D00090 + index * 0x00010001;
        }
    }

    private static final class Batch implements AutoCloseable {
        final int vertices;
        final boolean dynamic;
        final Command[] commands;
        final SoftwareVertexTransforms gpu = new GlSoftwareVertexTransformsImpl(RENDER_BACKEND);
        final MeshBuffer cpuMesh = new MeshBuffer();
        final MeshBuffer gpuMesh = new MeshBuffer();
        final NumericBuffer numeric = NumericKernels.buffer();
        final Vector3f scratch = new Vector3f();
        final ByteBuffer cpu;
        final ByteBuffer expected;
        final ByteBuffer actual;
        final ByteBuffer encoded;
        final int[] packed;
        final int tiles;
        final int minCommandVertices, maxCommandVertices;

        Batch(int vertices, boolean manyCommands, boolean dynamic) {
            this(vertices, balancedCommands(vertices, manyCommands ? Math.min(16, vertices / 4) : 1), dynamic);
        }

        Batch(int vertices, int[] commandVertices, boolean dynamic) {
            this.vertices = vertices;
            this.dynamic = dynamic;
            commands = new Command[commandVertices.length];
            int firstQuad = 0;
            int tileCount = 0;
            int smallest = Integer.MAX_VALUE, largest = 0;
            for (int index = 0; index < commands.length; index++) {
                final int commandSize = commandVertices[index];
                final int count = commandSize / 4;
                smallest = Math.min(smallest, commandSize);
                largest = Math.max(largest, commandSize);
                commands[index] = new Command(firstQuad, count, index);
                firstQuad += count;
                tileCount += (count * 4 + SoftwareVertexBatch.TILE_VERTICES - 1) / SoftwareVertexBatch.TILE_VERTICES;
                if (!dynamic) {
                    final TemplateBuffer source = commands[index].source;
                    final int handle = gpu.register(source, source.data, source.vertexCount);
                    assertNotEquals(0, handle);
                    assertEquals(handle, source.softwareSource(gpu));
                    assertEquals(handle, gpu.register(source, source.data, source.vertexCount));
                }
            }
            assertEquals(vertices, firstQuad * 4);
            tiles = tileCount;
            minCommandVertices = smallest;
            maxCommandVertices = largest;
            cpu = MemoryUtilities.memAlloc(vertices * SoftwareVertexBatch.OUTPUT_STRIDE).order(ByteOrder.nativeOrder());
            expected = MemoryUtilities.memAlloc(cpu.capacity()).order(ByteOrder.nativeOrder());
            actual = MemoryUtilities.memAlloc(cpu.capacity()).order(ByteOrder.nativeOrder());
            encoded = MemoryUtilities.memAlloc(commands.length * SoftwareVertexCommandLayout.STRIDE);
            numeric.bind(cpu);
            packed = dynamic ? new int[vertices * 8] : NO_DYNAMIC;
        }

        void collect(Variant variant) {
            if (variant == Variant.GPU_ENCODED) {
                gpu.begin(vertices, commands.length);
                int output = 0;
                final long records = MemoryUtilities.memAddress(encoded);
                for (int index = 0; index < commands.length; index++) {
                    final Command command = commands[index];
                    final TemplateBuffer source = command.source;
                    final int sourceIndex;
                    if (dynamic) {
                        sourceIndex = output * 8;
                        System.arraycopy(source.data, 0, packed, sourceIndex, source.data.length);
                    } else sourceIndex = source.softwareSource(gpu);
                    SoftwareVertexCommandLayout.write(records + (long) index * SoftwareVertexCommandLayout.STRIDE,
                        sourceIndex, output, source.vertexCount, !dynamic, command.pose, dynamic ? -1 : command.color,
                        dynamic ? 0 : command.light, dynamic ? null : command.texture, !dynamic);
                    output += source.vertexCount;
                }
                gpu.addEncoded(encoded, commands.length, packed, 0, dynamic ? vertices : 0);
                return;
            }
            int offset = 0;
            final long base = MemoryUtilities.memAddress(cpu);
            for (Command command : commands) {
                final TemplateBuffer source = command.source;
                switch (variant) {
                    case NATIVE -> {
                        if (dynamic) VertexTransform.writePackedVertices(base + offset, FORMAT, source.data,
                            source.vertexCount, command.pose, scratch);
                        else VertexTransform.writeInstance(base + offset, FORMAT, source, command.pose, scratch,
                            command.color, command.light, command.texture);
                    }
                    case SCALAR -> SCALAR.writeBatchVertices(numeric, offset, source.data, source.vertexCount,
                        command.pose, scratch, dynamic ? -1 : command.color, dynamic ? 0 : command.light,
                        dynamic ? null : command.texture, !dynamic);
                    case PRODUCTION -> {
                        if (dynamic) VertexTransform.writePackedVertices(numeric, offset, FORMAT, source.data,
                            source.vertexCount, command.pose, scratch);
                        else VertexTransform.writeInstance(numeric, offset, FORMAT, source, command.pose, scratch,
                            command.color, command.light, command.texture);
                    }
                    default -> throw new IllegalStateException("Unexpected CPU variant " + variant);
                }
                offset += source.vertexCount * SoftwareVertexBatch.OUTPUT_STRIDE;
            }
        }

        void uploadAndDraw(Variant variant) {
            if (variant == Variant.GPU_ENCODED) {
                gpu.prepare();
                gpuMesh.borrowGpu(FORMAT, GL11.GL_QUADS, gpu.bufferId(), gpu.outputOffset(), vertices);
                gpuMesh.render();
            } else {
                cpuMesh.upload(FORMAT, GL11.GL_QUADS, cpu, vertices);
                cpuMesh.render();
            }
        }

        void verify() {
            clear();
            collect(Variant.NATIVE);
            uploadAndDraw(Variant.NATIVE);
            MemoryUtilities.memCopy(MemoryUtilities.memAddress(cpu), MemoryUtilities.memAddress(expected), cpu.capacity());
            final byte[] pixels = pixels();
            boolean visible = false;
            for (int index = 0; index < pixels.length; index += 4) {
                visible |= pixels[index] != 0 || pixels[index + 1] != 0 || pixels[index + 2] != 0;
            }
            assertTrue(visible, "The production reference draw must render visible geometry");
            for (Variant variant : new Variant[] {Variant.SCALAR, Variant.PRODUCTION, Variant.GPU_ENCODED}) {
                clear();
                collect(variant);
                uploadAndDraw(variant);
                if (variant == Variant.GPU_ENCODED) {
                    final int previousRead = GLSMBuffers.getBoundCopyReadBuffer();
                    GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, gpu.bufferId());
                    try {
                        GL15.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, gpu.outputOffset(), actual);
                    } finally {
                        GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, previousRead);
                    }
                } else MemoryUtilities.memCopy(MemoryUtilities.memAddress(cpu), MemoryUtilities.memAddress(actual), cpu.capacity());
                compareVertices(expected, actual, vertices, variant);
                assertArrayEquals(pixels, pixels(), label(variant));
            }
            gpu.endFrame();
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), label(Variant.GPU_ENCODED));
        }

        void measure(int warmup, long warmupMillis, int samples, int batchesPerFrame, boolean raw) {
            final long deadline = BenchmarkOptions.warmupDeadline(warmupMillis);
            int warmupRounds = 0;
            while (warmupRounds < Math.max(1, warmup) || System.nanoTime() < deadline) {
                for (Variant variant : VARIANTS) {
                    for (int batch = 0; batch < batchesPerFrame; batch++) {
                        collect(variant);
                        uploadAndDraw(variant);
                    }
                    if (variant == Variant.GPU_ENCODED) gpu.endFrame();
                }
                GL11.glFinish();
                warmupRounds++;
            }
            final int[][] queries = new int[VARIANTS.length][samples];
            final long[][] collect = new long[VARIANTS.length][samples];
            final long[][] submit = new long[VARIANTS.length][samples];
            final long[][] total = new long[VARIANTS.length][samples];
            final long[][] elapsed = new long[VARIANTS.length][samples];
            final int frames = (samples + batchesPerFrame - 1) / batchesPerFrame;
            final long[][] frameCollect = new long[VARIANTS.length][frames], frameSubmit = new long[VARIANTS.length][frames];
            final long[][] frameEnd = new long[VARIANTS.length][frames], frameWall = new long[VARIANTS.length][frames];
            final long[][] frameControl = new long[VARIANTS.length][frames], frameFences = new long[VARIANTS.length][frames];
            final long beforeBatches = gpu.preparedBatches();
            try {
                for (int[] variantQueries : queries) for (int index = 0; index < samples; index++) variantQueries[index] = GL15.glGenQueries();
                for (int frame = 0; frame < frames; frame++) {
                    for (int order = 0; order < VARIANTS.length; order++) {
                        final int index = (frame + order) % VARIANTS.length;
                        final Variant variant = VARIANTS[index];
                        final long fences = PersistentStreamingBuffer.getFencesIssuedByAllRings();
                        final long wallStart = System.nanoTime();
                        for (int sample = frame * batchesPerFrame, end = Math.min(samples, (frame + 1) * batchesPerFrame); sample < end; sample++) {
                            long start = System.nanoTime();
                            collect(variant);
                            collect[index][sample] = System.nanoTime() - start;
                            GL15.glBeginQuery(GL33.GL_TIME_ELAPSED, queries[index][sample]);
                            start = System.nanoTime();
                            uploadAndDraw(variant);
                            submit[index][sample] = System.nanoTime() - start;
                            GL15.glEndQuery(GL33.GL_TIME_ELAPSED);
                            total[index][sample] = collect[index][sample] + submit[index][sample];
                            frameCollect[index][frame] += collect[index][sample];
                            frameSubmit[index][frame] += submit[index][sample];
                        }
                        if (variant == Variant.GPU_ENCODED) {
                            final long start = System.nanoTime();
                            gpu.endFrame();
                            frameEnd[index][frame] = System.nanoTime() - start;
                        }
                        frameWall[index][frame] = System.nanoTime() - wallStart;
                        frameControl[index][frame] = frameWall[index][frame] - frameCollect[index][frame]
                            - frameSubmit[index][frame] - frameEnd[index][frame];
                        frameFences[index][frame] = PersistentStreamingBuffer.getFencesIssuedByAllRings() - fences;
                    }
                }
                GL11.glFlush();
                int readyBeforeDrain = 0;
                for (int[] variantQueries : queries) {
                    for (int query : variantQueries) readyBeforeDrain += GL15.glGetQueryObjecti(query, GL15.GL_QUERY_RESULT_AVAILABLE) != 0 ? 1 : 0;
                }
                for (int variant = 0; variant < VARIANTS.length; variant++) {
                    for (int sample = 0; sample < samples; sample++) {
                        elapsed[variant][sample] = GL33.glGetQueryObjectui64(queries[variant][sample], GL15.GL_QUERY_RESULT);
                    }
                    final boolean compute = VARIANTS[variant] == Variant.GPU_ENCODED;
                    System.out.printf(Locale.ROOT,
                        "software-vertices-cost vertices=%d commands=%d commandVerticesMin=%d commandVerticesMax=%d tiles=%d tileUtilization=%.6f source=%s variant=%s cpuBatchWorkMedianNs=%d cpuBatchWorkP95Ns=%d cpuCollectMedianNs=%d cpuUploadDrawMedianNs=%d gpuElapsedMedianNs=%d gpuElapsedP95Ns=%d batchesPerFrame=%d queryReadyBeforeDrain=%d/%d commandBytes=%d tileBytes=%d collectorCopyBytes=%d providerCopyBytes=%d cpuVertexUploadBytes=%d gpuTransformedOutputBytes=%d providerAllocatedBytes=%d staticRegistration=%s staticUploadTimed=false sourceGenerationTimed=false frameEndTimed=true batchWorkIncludesFrameEnd=false cpuBatchTimerQueriesIncluded=false gpuScope=upload+compute+barrier+ordinaryDraw gpuScopeIncludesFrameEnd=false%n",
                        vertices, commands.length, minCommandVertices, maxCommandVertices, tiles,
                        (double) vertices / ((long) tiles * SoftwareVertexBatch.TILE_VERTICES), dynamic ? "dynamic" : "static", VARIANTS[variant],
                        percentile(total[variant], 0.5), percentile(total[variant], 0.95), percentile(collect[variant], 0.5),
                        percentile(submit[variant], 0.5), percentile(elapsed[variant], 0.5), percentile(elapsed[variant], 0.95),
                        batchesPerFrame, readyBeforeDrain, samples * VARIANTS.length,
                        compute ? (long) commands.length * SoftwareVertexCommandLayout.STRIDE : 0,
                        compute ? (long) tiles * SoftwareVertexBatch.TILE_STRIDE : 0,
                        compute && dynamic ? (long) vertices * SoftwareVertexBatch.SOURCE_STRIDE : 0,
                        compute && dynamic ? (long) vertices * SoftwareVertexBatch.SOURCE_STRIDE : 0,
                        compute ? 0 : (long) vertices * SoftwareVertexBatch.OUTPUT_STRIDE,
                        compute ? (long) vertices * SoftwareVertexBatch.OUTPUT_STRIDE : 0,
                        compute ? gpu.allocatedBytes() : 0, compute && !dynamic ? "warm-owner-cache" : "none");
                    System.out.printf(Locale.ROOT,
                        "software-vertices-frame-cost vertices=%d commands=%d commandVerticesMin=%d commandVerticesMax=%d tiles=%d tileUtilization=%.6f source=%s variant=%s frames=%d batchesPerFrame=%d finalFrameBatches=%d cpuFrameCollectMedianNs=%d cpuFrameUploadDrawMedianNs=%d cpuFrameEndMedianNs=%d cpuFrameWallMedianNs=%d cpuFrameWallP95Ns=%d cpuFrameQueryControlMedianNs=%d fencesPerFrameMedian=%d warmupRounds=%d warmupMillis=%d cpuFrameWallIncludesTimerQueries=true cpuGpuTimesSummed=false%n",
                        vertices, commands.length, minCommandVertices, maxCommandVertices, tiles,
                        (double) vertices / ((long) tiles * SoftwareVertexBatch.TILE_VERTICES), dynamic ? "dynamic" : "static", VARIANTS[variant], frames, batchesPerFrame,
                        samples - (frames - 1) * batchesPerFrame, percentile(frameCollect[variant], .5), percentile(frameSubmit[variant], .5),
                        percentile(frameEnd[variant], .5), percentile(frameWall[variant], .5), percentile(frameWall[variant], .95),
                        percentile(frameControl[variant], .5), percentile(frameFences[variant], .5), warmupRounds, warmupMillis);
                    if (raw) System.out.printf(Locale.ROOT,
                        "software-vertices-raw vertices=%d commands=%d source=%s variant=%s cpuTotalNs=%s cpuCollectNs=%s cpuUploadDrawNs=%s gpuElapsedNs=%s%n",
                        vertices, commands.length, dynamic ? "dynamic" : "static", VARIANTS[variant],
                        Arrays.toString(total[variant]), Arrays.toString(collect[variant]), Arrays.toString(submit[variant]), Arrays.toString(elapsed[variant]));
                    if (raw) System.out.printf(Locale.ROOT,
                        "software-vertices-frame-raw vertices=%d commands=%d source=%s variant=%s cpuFrameWallNs=%s cpuFrameEndNs=%s cpuFrameControlNs=%s%n",
                        vertices, commands.length, dynamic ? "dynamic" : "static", VARIANTS[variant],
                        Arrays.toString(frameWall[variant]), Arrays.toString(frameEnd[variant]), Arrays.toString(frameControl[variant]));
                }
                assertEquals(samples, gpu.preparedBatches() - beforeBatches);
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                for (int[] variantQueries : queries) for (int query : variantQueries) if (query != 0) GL15.glDeleteQueries(query);
            }
        }

        String label(Variant variant) {
            return "vertices=" + vertices + " commands=" + commands.length + " dynamic=" + dynamic + " variant=" + variant;
        }

        @Override
        public void close() {
            cpuMesh.delete();
            gpuMesh.delete();
            gpu.destroy();
            numeric.clear();
            MemoryUtilities.memFree(encoded);
            MemoryUtilities.memFree(actual);
            MemoryUtilities.memFree(expected);
            MemoryUtilities.memFree(cpu);
        }
    }

    private static int[] vertices(int firstQuad, int quads) {
        final int[] data = new int[quads * 4 * 8];
        for (int quad = 0; quad < quads; quad++) {
            final int global = firstQuad + quad;
            final float x = (global & 15) * 0.09375F - 0.75F;
            final float y = ((global >>> 4) & 15) * 0.09375F - 0.75F;
            for (int vertex = 0; vertex < 4; vertex++) {
                final int offset = (quad * 4 + vertex) * 8;
                data[offset] = Float.floatToRawIntBits(x + (vertex >= 2 ? 0.0625F : 0));
                data[offset + 1] = Float.floatToRawIntBits(y + (vertex == 1 || vertex == 2 ? 0.0625F : 0));
                data[offset + 2] = Float.floatToRawIntBits((global & 3) * 0.0625F);
                data[offset + 3] = Float.floatToRawIntBits(vertex >= 2 ? 0.75F : 0.125F);
                data[offset + 4] = Float.floatToRawIntBits(vertex == 1 || vertex == 2 ? 0.875F : 0.25F);
                data[offset + 5] = 0xFF6090C0 + (global & 31);
                data[offset + 6] = switch (global % 3) { case 0 -> 0x00007F; case 1 -> 0x007F00; default -> 0x7F0000; };
                data[offset + 7] = 0x00A000B0 + (global & 15);
            }
        }
        return data;
    }

    private static void compareVertices(ByteBuffer expected, ByteBuffer actual, int vertices, Variant variant) {
        for (int vertex = 0; vertex < vertices; vertex++) {
            for (int component = 0; component < 9; component++) {
                final int offset = vertex * SoftwareVertexBatch.OUTPUT_STRIDE + component * Integer.BYTES;
                if (variant != Variant.GPU_ENCODED || component == 3 || component == 8) {
                    assertEquals(expected.getInt(offset), actual.getInt(offset), variant + " vertex=" + vertex + " component=" + component);
                } else {
                    final float value = expected.getFloat(offset);
                    assertEquals(value, actual.getFloat(offset), Math.max(Math.ulp(value), Float.MIN_NORMAL) * 2,
                        variant + " vertex=" + vertex + " component=" + component);
                }
            }
        }
    }

    private static long percentile(long[] samples, double quantile) {
        final long[] sorted = samples.clone();
        Arrays.sort(sorted);
        return sorted[Math.max(0, (int) Math.ceil(sorted.length * quantile) - 1)];
    }

    private static void clear() { GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT); }

    private static byte[] pixels() {
        final ByteBuffer data = MemoryUtilities.memAlloc(WINDOW_WIDTH * WINDOW_HEIGHT * 4);
        try {
            GLSMFramebuffer.glReadPixels(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, data);
            final byte[] pixels = new byte[data.remaining()];
            data.get(pixels);
            return pixels;
        } finally {
            MemoryUtilities.memFree(data);
        }
    }
}
