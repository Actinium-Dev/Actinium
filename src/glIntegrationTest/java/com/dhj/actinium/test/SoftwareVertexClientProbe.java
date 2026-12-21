package com.dhj.actinium.test;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.numeric.NumericBuffer;
import com.gtnewhorizons.angelica.glsm.numeric.NumericKernels;
import com.gtnewhorizons.angelica.glsm.streaming.SoftwareVertexBatch;
import com.gtnewhorizons.angelica.glsm.streaming.SoftwareVertexTransforms;
import com.gtnewhorizons.angelica.rendering.tesr.MeshBuffer;
import com.gtnewhorizons.angelica.rendering.tesr.TemplateBuffer;
import com.gtnewhorizons.angelica.rendering.tesr.VertexTransform;
import net.coderbot.batchedentityrendering.impl.BatchVertexFormats;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Locale;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

/** Measures software vertex components inside the client's real backend and frame submission lifecycle. */
@Mod(modid = "actinium_software_probe", name = "Actinium Software Vertex Probe", version = "1",
    clientSideOnly = true, dependencies = "required-after:actinium")
public final class SoftwareVertexClientProbe {
    private static final Logger LOG = LogManager.getLogger("ActiniumSoftwareProbe");
    private static final String PROPERTY = "actinium.benchmark.softwareProbe";
    private static final VertexFormat FORMAT = BatchVertexFormats.POSITION_COLOR_TEXTURE_LIGHTF_NORMAL;
    private static final int SIZE = 64;
    private final StateBoundary boundary = new StateBoundary();
    private Settings settings;
    private Probe probe;

    @Mod.EventHandler
    public void initialize(FMLInitializationEvent event) {
        final String mode = System.getProperty(PROPERTY, "").trim().toLowerCase(Locale.ROOT);
        if (mode.isEmpty()) return;
        settings = new Settings(mode);
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onRenderWorldLast(RenderWorldLastEvent event) {
        if (probe != null && probe.complete) return;
        final long start = System.nanoTime();
        boundary.capture();
        try {
            if (probe == null) {
                probe = new Probe(settings);
                probe.verify();
                return;
            }
            probe.drawFrame();
        } finally {
            boundary.restore();
        }
        probe.finishFrame(start, System.nanoTime());
    }

    @SubscribeEvent
    public void onWorldUnload(WorldEvent.Unload event) {
        if (!(event.getWorld() instanceof WorldClient) || probe == null) return;
        boundary.capture();
        try {
            if (!probe.complete) probe.report("world-unload", System.nanoTime());
            probe.close();
            probe = null;
        } finally {
            boundary.restore();
        }
    }

    private static final class Settings {
        final boolean gpu;
        final boolean dynamic;
        final String source = System.getProperty(PROPERTY + ".source", "static").trim().toLowerCase(Locale.ROOT);
        final int vertices = Integer.getInteger(PROPERTY + ".vertices", 8192);
        final int commands = Integer.getInteger(PROPERTY + ".commands", 1);
        final int batches = Integer.getInteger(PROPERTY + ".batchesPerFrame", 4);
        final int warmupFrames = Integer.getInteger(PROPERTY + ".warmupFrames", 180);
        final int frames = Integer.getInteger(PROPERTY + ".frames", 0);
        final boolean verify = Boolean.parseBoolean(System.getProperty(PROPERTY + ".verify", "true"));

        Settings(String mode) {
            if (!mode.equals("cpu") && !mode.equals("gpu")) throw new IllegalArgumentException(PROPERTY + " must be cpu or gpu");
            gpu = mode.equals("gpu");
            if (!source.equals("static") && !source.equals("dynamic")) {
                throw new IllegalArgumentException(PROPERTY + ".source must be static or dynamic");
            }
            dynamic = source.equals("dynamic");
            if (vertices < 4 || vertices % 4 != 0 || commands < 1 || commands > vertices / 4
                || batches < 1 || warmupFrames < 0 || frames < 0) {
                throw new IllegalArgumentException("Invalid software client probe dimensions or frame counts");
            }
        }
    }

    private static final class Command {
        final TemplateBuffer source;
        final Matrix4f pose;
        final Matrix4f texture = new Matrix4f().translation(0.125F, 0.25F, 0).scale(0.5F, 0.75F, 1);
        final int color;
        final int light;
        final int handle;
        final int firstVertex;

        Command(int firstQuad, int quads, int index, SoftwareVertexTransforms gpu) {
            source = new TemplateBuffer(vertices(firstQuad, quads), quads * 4, GL11.GL_QUADS);
            firstVertex = firstQuad * 4;
            pose = new Matrix4f().translation(0.125F + index / 64.0F, -0.0625F + index / 128.0F, 0)
                .scale(0.5F, 0.75F, 1);
            color = 0xD0B08060 + index;
            light = 0x00D00090 + index * 0x00010001;
            handle = gpu == null ? 0 : gpu.register(source, source.data, source.vertexCount);
            if (gpu != null && handle == 0) throw new IllegalStateException("Software probe static source registration failed");
        }
    }

    private static final class Probe implements AutoCloseable {
        final Settings settings;
        final SoftwareVertexTransforms gpu;
        final Command[] commands;
        final MeshBuffer cpuMesh = new MeshBuffer();
        final MeshBuffer gpuMesh = new MeshBuffer();
        final NumericBuffer numeric = NumericKernels.buffer();
        final Vector3f scratch = new Vector3f();
        final ByteBuffer cpu;
        final int[] dynamicSource;
        final int[] dynamicSnapshot;
        final long borrowedCopyBytes;
        final int framebuffer;
        final int texture;
        int warmup;
        boolean complete;
        long frames;
        long collectNs;
        long uploadDrawNs;
        long providerEndNs;
        long handlerNs;
        long cadenceNs;
        long lastFrameStart;
        long firstFrameStart;
        long lastReport;
        long frameCollectNs;
        long frameUploadDrawNs;
        long frameProviderEndNs;
        long frameStartVertices;
        long frameStartBatches;
        long baseVertices;
        long baseBatches;

        Probe(Settings settings) {
            this.settings = settings;
            warmup = settings.warmupFrames;
            if (!ShaderManager.isEnabled()) throw new IllegalStateException("Software client probe requires GLSM fixed-function emulation");
            gpu = settings.gpu ? RENDER_BACKEND.createSoftwareVertexTransforms() : null;
            if (settings.gpu && gpu == null) throw new IllegalStateException("Backend has no software vertex compute provider");
            if (gpu != null && (settings.vertices > gpu.maxVertices() || settings.commands > gpu.maxCommands())) {
                throw new IllegalArgumentException("Software client probe exceeds provider batch capacity");
            }
            commands = new Command[settings.commands];
            final int quads = settings.vertices / 4;
            int firstQuad = 0;
            for (int index = 0; index < commands.length; index++) {
                final int count = quads / commands.length + (index < quads % commands.length ? 1 : 0);
                commands[index] = new Command(firstQuad, count, index, settings.dynamic ? null : gpu);
                firstQuad += count;
            }
            if (settings.dynamic && gpu != null) {
                dynamicSource = new int[Math.multiplyExact(settings.vertices, 8)];
                dynamicSnapshot = new int[dynamicSource.length];
                for (Command command : commands) {
                    System.arraycopy(command.source.data, 0, dynamicSource, command.firstVertex * 8,
                        command.source.data.length);
                }
                borrowedCopyBytes = (long) dynamicSource.length * Integer.BYTES;
            } else {
                dynamicSource = null;
                dynamicSnapshot = null;
                borrowedCopyBytes = 0;
            }
            cpu = MemoryUtilities.memAlloc(Math.multiplyExact(settings.vertices, SoftwareVertexBatch.OUTPUT_STRIDE))
                .order(ByteOrder.nativeOrder());
            numeric.bind(cpu);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            texture = GLSMTextures.glGenTextures();
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SIZE, SIZE, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            framebuffer = GLSMFramebuffer.glGenFramebuffers();
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL11.GL_TEXTURE_2D, texture, 0);
            GLSMFramebuffer.glDrawBuffers(GL30.GL_COLOR_ATTACHMENT0);
            GLSMFramebuffer.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
            if (GLSMFramebuffer.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
                throw new IllegalStateException("Software client probe framebuffer is incomplete");
            }
        }

        void drawState() {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            GLSMRasterizer.glViewport(0, 0, SIZE, SIZE);
            GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
            GLSMMatrices.glLoadIdentity();
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            GLSMMatrices.glLoadIdentity();
            for (int unit = 0; unit < GLStateManager.MAX_LEGACY_TEXTURE_UNITS; unit++) {
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
                GLSMEnable.glDisable(GL11.GL_TEXTURE_2D);
            }
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMEnable.glDisable(GL11.GL_LIGHTING);
            GLSMEnable.glDisable(GL11.GL_FOG);
            GLSMEnable.glDisable(GL11.GL_CULL_FACE);
            GLSMEnable.glDisable(GL11.GL_DEPTH_TEST);
            GLSMEnable.glDisable(GL11.GL_BLEND);
            GLSMEnable.glDisable(GL11.GL_SCISSOR_TEST);
            GLSMEnable.glDisable(GL11.GL_STENCIL_TEST);
            GLSMEnable.glDisable(GL11.GL_COLOR_LOGIC_OP);
            for (int plane = 0; plane < GLStateManager.MAX_CLIP_PLANES; plane++) {
                GLSMEnable.glDisable(GL11.GL_CLIP_PLANE0 + plane);
            }
            GLSMDepthStencilAlpha.disableAlphaTest();
            GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL);
            GLSMRasterizer.glShadeModel(GL11.GL_SMOOTH);
            GLSMCurrentAttribs.glColor4f(1, 1, 1, 1);
            GLSMBlend.glColorMask(true, true, true, true);
            GLSMBlend.glClearColor(0, 0, 0, 1);
            GLSMPrograms.glUseProgram(0);
        }

        void collectCpu() {
            int offset = 0;
            for (Command command : commands) {
                if (settings.dynamic) {
                    offset = VertexTransform.writePackedVertices(numeric, offset, FORMAT, command.source.data,
                        command.source.vertexCount, command.pose, scratch);
                } else {
                    offset = VertexTransform.writeInstance(numeric, offset, FORMAT, command.source, command.pose,
                        scratch, command.color, command.light, command.texture);
                }
            }
        }

        void collectGpu() {
            gpu.begin(settings.vertices, commands.length);
            if (settings.dynamic) {
                System.arraycopy(dynamicSource, 0, dynamicSnapshot, 0, dynamicSource.length);
                for (Command command : commands) {
                    gpu.addDynamic(dynamicSnapshot, command.firstVertex, command.source.vertexCount,
                        command.pose, -1, 0, null, false);
                }
            } else {
                for (Command command : commands) {
                    gpu.addStatic(command.handle, command.pose, command.color, command.light, command.texture, true);
                }
            }
        }

        void drawCpu() {
            cpuMesh.upload(FORMAT, GL11.GL_QUADS, cpu, settings.vertices);
            cpuMesh.render();
        }

        void drawGpu() {
            gpu.prepare();
            gpuMesh.borrowGpu(FORMAT, GL11.GL_QUADS, gpu.bufferId(), gpu.outputOffset(), settings.vertices);
            gpuMesh.render();
        }

        void verify() {
            long hash = 0;
            if (settings.verify) {
                final ByteBuffer reference = MemoryUtilities.memAlloc(SIZE * SIZE * 4);
                final ByteBuffer actual = MemoryUtilities.memAlloc(reference.capacity());
                try {
                    drawState();
                    GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
                    collectCpu();
                    drawCpu();
                    readPixels(reference);
                    hash = visiblePixelHash(reference);
                    if (gpu != null) {
                        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
                        collectGpu();
                        drawGpu();
                        gpu.endFrame();
                        readPixels(actual);
                        for (int index = 0; index < reference.capacity(); index++) {
                            if (reference.get(index) != actual.get(index)) {
                                throw new IllegalStateException("Software client probe GPU pixel differs at byte " + index);
                            }
                        }
                    }
                } finally {
                    MemoryUtilities.memFree(actual);
                    MemoryUtilities.memFree(reference);
                }
            }
            LOG.info("software-client-probe ready mode={} backend={} provider={} vertices={} commands={} source={} batchesPerFrame={} warmupFrames={} frames={} framebuffer={}x{} vectorized={} vectorBits={} verify={} pixelHash={} collectorCopyBytesPerBatch={} providerCopyBytesPerBatch={} copyScope=heapSnapshot+providerBorrowedInput scope=components-in-client backendSubmit=normal-client gpuElapsedNs=unavailable",
                settings.gpu ? "gpu" : "cpu", RENDER_BACKEND.getName(), gpu == null ? "none" : gpu.getClass().getSimpleName(),
                settings.vertices, commands.length, settings.source, settings.batches, settings.warmupFrames, settings.frames, SIZE, SIZE,
                NumericKernels.isVectorized(), NumericKernels.vectorBits(), settings.verify, Long.toUnsignedString(hash, 16),
                borrowedCopyBytes, borrowedCopyBytes);
        }

        void drawFrame() {
            frameCollectNs = 0;
            frameUploadDrawNs = 0;
            frameStartVertices = gpu == null ? 0 : gpu.transformedVertices();
            frameStartBatches = gpu == null ? 0 : gpu.preparedBatches();
            drawState();
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
            for (int batch = 0; batch < settings.batches; batch++) {
                long start = System.nanoTime();
                if (gpu == null) collectCpu();
                else collectGpu();
                frameCollectNs += System.nanoTime() - start;
                start = System.nanoTime();
                if (gpu == null) drawCpu();
                else drawGpu();
                frameUploadDrawNs += System.nanoTime() - start;
            }
            frameProviderEndNs = 0;
            if (gpu != null) {
                final long start = System.nanoTime();
                gpu.endFrame();
                frameProviderEndNs = System.nanoTime() - start;
            }
        }

        void finishFrame(long start, long end) {
            if (warmup > 0) {
                warmup--;
                return;
            }
            if (frames == 0) {
                firstFrameStart = start;
                lastReport = start;
                baseVertices = frameStartVertices;
                baseBatches = frameStartBatches;
            } else cadenceNs += start - lastFrameStart;
            lastFrameStart = start;
            frames++;
            collectNs += frameCollectNs;
            uploadDrawNs += frameUploadDrawNs;
            providerEndNs += frameProviderEndNs;
            handlerNs += end - start;
            if (settings.frames != 0 && frames >= settings.frames) {
                complete = true;
                report("complete", end);
            } else if (end - lastReport >= 1_000_000_000L) {
                report("progress", end);
                lastReport = end;
            }
        }

        void report(String phase, long now) {
            if (frames == 0) return;
            final long prepared = gpu == null ? 0 : gpu.preparedBatches() - baseBatches;
            final long transformed = gpu == null ? 0 : gpu.transformedVertices() - baseVertices;
            final long expectedBatches = frames * settings.batches;
            if (gpu != null && (prepared != expectedBatches || transformed != expectedBatches * settings.vertices)) {
                throw new IllegalStateException("Software client probe provider counts do not match encoded draws");
            }
            LOG.info("software-client-probe {} mode={} backend={} vertices={} commands={} source={} batchesPerFrame={} measuredFrames={} cpuCollectTotalNs={} cpuUploadDrawTotalNs={} cpuProviderEndTotalNs={} cpuHandlerTotalNs={} clientFrameIntervalTotalNs={} clientFrameIntervals={} elapsedWallNs={} gpuPreparedBatches={} gpuTransformedVertices={} providerAllocatedBytes={} collectorCopyBytesTotal={} providerCopyBytesTotal={} copyScope=heapSnapshot+providerBorrowedInput clientIntervalIncludesWorldAndSubmit=true cpuProviderEndIncludesBackendSubmit=false gpuElapsedNs=unavailable cpuGpuTimesSummed=false",
                phase, settings.gpu ? "gpu" : "cpu", RENDER_BACKEND.getName(), settings.vertices, commands.length,
                settings.source, settings.batches, frames, collectNs, uploadDrawNs, providerEndNs, handlerNs, cadenceNs,
                frames - 1, now - firstFrameStart, prepared, transformed, gpu == null ? 0 : gpu.allocatedBytes(),
                expectedBatches * borrowedCopyBytes, expectedBatches * borrowedCopyBytes);
        }

        @Override
        public void close() {
            cpuMesh.delete();
            gpuMesh.delete();
            if (gpu != null) gpu.destroy();
            numeric.clear();
            MemoryUtilities.memFree(cpu);
            GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    private static final class StateBoundary {
        int drawFramebuffer;
        int readFramebuffer;
        int matrixMode;
        int program;
        int nativeProgram;
        boolean ffpActive;

        void capture() {
            drawFramebuffer = GLSMFramebuffer.getDrawFramebuffer();
            readFramebuffer = GLSMFramebuffer.getReadFramebuffer();
            matrixMode = GLSMQueries.glGetInteger(GL11.GL_MATRIX_MODE);
            program = GLSMPrograms.getActiveProgram();
            final ShaderManager ffp = ShaderManager.getInstance();
            nativeProgram = ffp.getBoundProgramId();
            ffpActive = ffp.isActive();
            GLSMAttribStack.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
            GLSMAttribStack.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT | GL11.GL_CLIENT_PIXEL_STORE_BIT);
            GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
            GLSMMatrices.glPushMatrix();
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            GLSMMatrices.glPushMatrix();
        }

        void restore() {
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            GLSMMatrices.glPopMatrix();
            GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
            GLSMMatrices.glPopMatrix();
            GLSMMatrices.glMatrixMode(matrixMode);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFramebuffer);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFramebuffer);
            GLSMAttribStack.glPopAttrib();
            GLSMAttribStack.glPopClientAttrib();
            final ShaderManager ffp = ShaderManager.getInstance();
            ffp.deactivate();
            GLSMPrograms.glUseProgram(program);
            if (!ffpActive) {
                ffp.deactivate();
                RENDER_BACKEND.useProgram(nativeProgram);
            }
        }
    }

    private static void readPixels(ByteBuffer destination) {
        GLSMTextures.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
        GLSMTextures.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
        GLSMTextures.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 0);
        GLSMTextures.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, 0);
        GLSMTextures.glPixelStorei(GL12.GL_PACK_IMAGE_HEIGHT, 0);
        GLSMTextures.glPixelStorei(GL12.GL_PACK_SKIP_IMAGES, 0);
        GLSMFramebuffer.glReadPixels(0, 0, SIZE, SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, destination);
    }

    private static long visiblePixelHash(ByteBuffer pixels) {
        boolean visible = false;
        long hash = 0xcbf29ce484222325L;
        for (int index = 0; index < pixels.capacity(); index++) {
            final int value = pixels.get(index) & 255;
            if ((index & 3) != 3 && value != 0) visible = true;
            hash = (hash ^ value) * 0x100000001b3L;
        }
        if (!visible) throw new IllegalStateException("Software client probe reference draw produced no visible pixels");
        return hash;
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
                data[offset + 6] = switch (global % 3) {
                    case 0 -> 0x00007F;
                    case 1 -> 0x007F00;
                    default -> 0x7F0000;
                };
                data[offset + 7] = 0x00A000B0 + (global & 15);
            }
        }
        return data;
    }
}
