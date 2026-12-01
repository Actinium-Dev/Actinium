package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizon.gtnhlib.client.renderer.cel.api.util.NormI8;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.ffp.CubeInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.UnitCubeMesh;
import com.gtnewhorizons.angelica.glsm.streaming.GlSharedCubeInstancesImpl;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeLayout;
import com.gtnewhorizons.angelica.glsm.streaming.GpuModelDrawState;
import com.gtnewhorizons.angelica.glsm.streaming.BenchmarkOptions;
import com.gtnewhorizons.angelica.glsm.streaming.PersistentStreamingBuffer;
import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrGroups.InstanceColumns;
import com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrGroups.TexRun;
import it.unimi.dsi.fastutil.ints.IntSets;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.TransformPatcher;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Locale;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static net.coderbot.iris.gl.uniform.UniformUpdateFrequency.ONCE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Compares complete production collection and submission paths without changing their resource layouts. */
class CubeSubmissionModesGLTest extends GLStateManagerIntegrationFixture {
    private static final float MODEL_SCALE = .0625F;
    private static final String VERTEX = """
        #version 330
        varying vec4 result;
        void main() {
            vec3 normal = normalize(gl_NormalMatrix * gl_Normal);
            vec3 attributes = vec3(gl_MultiTexCoord0.xy * 0.08, gl_MultiTexCoord1.x * 0.0001);
            result = gl_Color * vec4(vec3(0.45) + normal * 0.2 + attributes, 1.0);
            gl_Position = ftransform();
        }
        """;
    private static final String FRAGMENT = "#version 330\nvarying vec4 result; void main() { gl_FragData[0] = result; }";
    private boolean previousStorage, previousBatching, previousCube, previousGpu;
    private int previousGlsl;

    private enum Mode {
        TEMPLATE(Instancing.TEMPLATE), CUBE(Instancing.CUBE), SHARED(Instancing.SHARED_CUBE);
        final Instancing kind;
        Mode(Instancing kind) { this.kind = kind; }
    }
    private static final Mode[] MODES = Mode.values();

    @BeforeEach
    void initialize() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("CubeSubmissionModesGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        previousStorage = RenderSystem.supportsBufferStorage();
        previousGlsl = RenderSystem.getMaxGlslVersion();
        previousBatching = ActiniumRuntime.options().performance.enableEntityBatching;
        previousCube = ActiniumRuntime.options().performance.enableCubeInstancing;
        previousGpu = ActiniumRuntime.options().performance.enableGpuCubeData;
        assumeTrue(GlSharedCubeInstancesImpl.isSupported(RENDER_BACKEND));
        RenderSystem.initializeGlslCapabilityForTesting(430);
        ActiniumRuntime.options().performance.enableEntityBatching = true;
        ActiniumRuntime.options().performance.enableCubeInstancing = true;
        ActiniumRuntime.options().performance.enableGpuCubeData = true;
        GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        GL11.glClearColor(0, 0, 0, 0);
    }

    @AfterEach
    void restore() {
        Program.unbind();
        RenderSystem.setBufferStorageSupportForTesting(previousStorage);
        RenderSystem.initializeGlslCapabilityForTesting(previousGlsl);
        ActiniumRuntime.options().performance.enableEntityBatching = previousBatching;
        ActiniumRuntime.options().performance.enableCubeInstancing = previousCube;
        ActiniumRuntime.options().performance.enableGpuCubeData = previousGpu;
    }

    @Test
    void productionPathsMatchPixelsAcrossCubeCounts() {
        RenderSystem.setBufferStorageSupportForTesting(false);
        try (Programs programs = new Programs()) {
            for (int cubeCount : new int[] {1, 6, 9, 11}) {
                for (int frameRuns : new int[] {1, 3}) {
                    try (Scenario scenario = new Scenario(programs, 12, cubeCount, 4, false, frameRuns)) {
                        final ByteBuffer expected = scenario.pixels(Mode.TEMPLATE);
                        int colored = 0;
                        for (int pixel = 0; pixel < expected.capacity(); pixel += 4) if (expected.get(pixel + 3) != 0) colored++;
                        assertTrue(colored > 0);
                        for (Mode mode : new Mode[] {Mode.CUBE, Mode.SHARED}) {
                            final ByteBuffer actual = scenario.pixels(mode);
                            for (int field = 0; field < expected.capacity(); field++) {
                                assertEquals(expected.get(field) & 255, actual.get(field) & 255, 2,
                                    "mode=" + mode + " cubes=" + cubeCount + " pixelByte=" + field);
                            }
                        }
                    }
                }
            }
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void compareProductionSubmissionAndGpuCost() {
        assumeTrue(Boolean.getBoolean("actinium.benchmark.cubeModes"));
        final int warmup = Integer.getInteger("actinium.benchmark.cubeModes.warmup", 8);
        final int samples = Integer.getInteger("actinium.benchmark.cubeModes.samples", 21);
        final long warmupMillis = Long.getLong("actinium.benchmark.cubeModes.warmupMillis", 1000L);
        assertTrue(warmup >= 0 && samples > 0);
        // Production template meshes own independent VAO/VBO pairs, so their ranges cannot share one MDI command.
        System.out.printf(Locale.ROOT,
            "cube-mode-device renderer=%s version=%s warmup=%d warmupMillis=%d samples=%d framebuffer=%dx%d queryReadback=afterAllSubmissions mdiEligible=false mdiReason=independentVaoVboPerMesh%n",
            GL11.glGetString(GL11.GL_RENDERER), GL11.glGetString(GL11.GL_VERSION), warmup, warmupMillis, samples, WINDOW_WIDTH, WINDOW_HEIGHT);
        try (Programs programs = new Programs()) {
            for (boolean persistent : new boolean[] {false, true}) {
                if (!BenchmarkOptions.selected("actinium.benchmark.cubeModes.storage", persistent ? "persistent" : "orphan")) continue;
                if (persistent && (SystemProperties.FORCE_ORPHAN_STREAMING
                    || !GL.getCapabilities().OpenGL44 && !GL.getCapabilities().GL_ARB_buffer_storage)) continue;
                RenderSystem.setBufferStorageSupportForTesting(persistent);
                for (int parts : BenchmarkOptions.sizes("actinium.benchmark.cubeModes.parts", 1, 128, 1274, 4096)) {
                    for (int cubes : BenchmarkOptions.sizes("actinium.benchmark.cubeModes.cubes", 1, 6, 9, 11)) {
                        for (int meshes : BenchmarkOptions.sizes("actinium.benchmark.cubeModes.meshes", 1, 16)) {
                            if (meshes > parts) continue;
                            for (int frameRuns : BenchmarkOptions.sizes("actinium.benchmark.cubeModes.runs", 1, 8)) {
                                if (frameRuns > parts) continue;
                                try (Scenario scenario = new Scenario(programs, parts, cubes, meshes, persistent, frameRuns)) {
                                    scenario.measure(warmup, warmupMillis, samples);
                                }
                            }
                        }
                    }
                }
            }
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    private static final class Programs implements AutoCloseable {
        final Program[] values = new Program[MODES.length];
        Programs() {
            for (Mode mode : MODES) {
                final var patched = TransformPatcher.patchAttributesInstanced(VERTEX, null, null, null,
                    FRAGMENT, InputAvailability.of(true, true), mode.kind);
                final ProgramBuilder builder = ProgramBuilder.begin("cubeSubmission" + mode, patched.get(PatchShaderType.VERTEX),
                    null, patched.get(PatchShaderType.FRAGMENT), IntSets.emptySet());
                builder.uniformMatrix(ONCE, "iris_ProjectionMatrix", Matrix4f::new);
                builder.uniform4f(ONCE, "iris_ColorModulator", () -> new Vector4f(1));
                builder.uniform1i("actinium_CubePartBase", GpuModelDrawState::partBase, GpuModelDrawState::setPartBaseListener);
                values[mode.ordinal()] = builder.build();
            }
        }
        @Override public void close() {
            Program.unbind();
            for (Program program : values) if (program != null) program.destroy();
        }
    }

    private static final class Scenario implements AutoCloseable {
        final Programs programs;
        final int parts, cubesPerPart, meshes, frameRuns;
        final boolean persistent;
        final InstanceRing ring = new InstanceRing();
        final InstancedTemplateRenderer renderer = new InstancedTemplateRenderer(ring);
        final InstanceColumns[] columns = new InstanceColumns[MODES.length];
        final TexRun[][] runs = new TexRun[MODES.length][];
        final IntOpenHashSet frameBuffers = new IntOpenHashSet();
        int previousInputBuffer;
        final CubeParams[][] cubes;
        final GpuCubeGeometry[] geometries;
        final TemplateBuffer[] templates;
        final Matrix4f[] poses;
        long sequence;
        int lastDraws;
        long lastPrepares, lastLogicalBytes, lastCopyBytes;

        Scenario(Programs programs, int parts, int cubesPerPart, int meshes, boolean persistent, int frameRuns) {
            this.programs = programs;
            this.parts = parts;
            this.cubesPerPart = cubesPerPart;
            this.meshes = meshes;
            this.frameRuns = frameRuns;
            this.persistent = persistent;
            assertTrue(renderer.gpuCubeDataEnabled());
            assertEquals(Instancing.SHARED_CUBE, renderer.gpuCubeInstancing());
            cubes = new CubeParams[meshes][];
            geometries = new GpuCubeGeometry[meshes];
            templates = new TemplateBuffer[meshes];
            for (int mesh = 0; mesh < meshes; mesh++) {
                cubes[mesh] = geometry(cubesPerPart, mesh);
                geometries[mesh] = new GpuCubeGeometry(cubes[mesh]);
                templates[mesh] = template(cubes[mesh]);
            }
            poses = new Matrix4f[parts];
            final int side = (int) Math.ceil(Math.sqrt(parts));
            for (int part = 0; part < parts; part++) {
                poses[part] = new Matrix4f().translate(-1 + (part % side + .5F) * 2 / side,
                    -1 + (part / side + .5F) * 2 / side, 0).rotateY((part % 5) * .07F)
                    .scale(1.4F / side, 1.6F / side, 1.2F / side);
            }
            for (Mode mode : MODES) {
                columns[mode.ordinal()] = new InstanceColumns();
                runs[mode.ordinal()] = new TexRun[frameRuns];
                for (int index = 0; index < frameRuns; index++) {
                    final TexRun run = new TexRun();
                    run.start = parts * index / frameRuns;
                    run.end = parts * (index + 1) / frameRuns;
                    run.parts = run.end - run.start;
                    run.instances = run.parts * cubesPerPart;
                    runs[mode.ordinal()][index] = run;
                }
            }
        }

        void collect(Mode mode) {
            final InstanceColumns data = columns[mode.ordinal()];
            data.clear();
            for (int part = 0; part < parts; part++) {
                final int mesh = part % meshes;
                final int color = 0xFFB5D3E1;
                final int light = 0x00F000A0;
                if (mode == Mode.TEMPLATE) data.add(templates[mesh], poses[part], light, color, 0, 0);
                else if (mode == Mode.CUBE) data.addCubes(null, cubes[mesh], MODEL_SCALE, poses[part], light, color, 0, 0, null);
                else data.addCompactCubes(cubes[mesh], MODEL_SCALE, poses[part], light, color, 0, 0, null,
                    geometries[mesh], renderer.gpuCubeProvider());
            }
            for (TexRun run : runs[mode.ordinal()]) data.runs.add(run);
        }

        void submit(Mode mode) {
            final InstanceColumns data = columns[mode.ordinal()];
            final long prepares = renderer.gpuCubePrepares(), copied = renderer.gpuCubeCopiedBytes();
            final long drawStart = GLSMDraws.drawCalls;
            programs.values[mode.ordinal()].use();
            renderer.selectGpuCubePath(mode == Mode.SHARED);
            if (mode == Mode.TEMPLATE) for (TexRun run : runs[mode.ordinal()]) renderer.drawTemplates(data, run, sequence);
            else if (mode == Mode.CUBE) for (TexRun run : runs[mode.ordinal()]) renderer.drawCubes(data, run);
            else {
                renderer.beginCubePreparation(data, 0, frameRuns, ++sequence, false);
                while (renderer.prepareCubeBatch()) {
                    for (int draw = 0; draw < renderer.preparedCubeDraws(); draw++) renderer.drawPreparedCubes(renderer.preparedCubeDraw(draw));
                    renderer.finishCubeBatch();
                }
            }
            lastDraws = (int) (GLSMDraws.drawCalls - drawStart);
            lastPrepares = renderer.gpuCubePrepares() - prepares;
            lastLogicalBytes = mode == Mode.TEMPLATE ? (long) parts * InstancedAttribs.STRIDE
                : mode == Mode.CUBE ? (long) parts * cubesPerPart * CubeInstancedAttribs.STRIDE
                : (long) parts * GpuCubeLayout.PART_STRIDE + (long) parts * cubesPerPart * GpuCubeLayout.REFERENCE_STRIDE;
            lastCopyBytes = mode == Mode.SHARED ? renderer.gpuCubeCopiedBytes() - copied : persistent ? 0 : lastLogicalBytes;
        }

        void endFrame() { renderer.endFrame(); ring.endFrame(); }

        int newSharedInputBuffers() {
            frameBuffers.clear();
            int created = 0;
            int last = previousInputBuffer;
            for (TexRun run : runs[Mode.SHARED.ordinal()]) {
                if (run.gpuSlices == null) continue;
                for (int index = 0; index < run.gpuSlices.size(); index++) {
                    final int buffer = run.gpuSlices.get(index).buffer;
                    if (frameBuffers.add(buffer) && buffer != previousInputBuffer) created++;
                    last = buffer;
                }
            }
            previousInputBuffer = last;
            return created;
        }

        long sharedInputStoreBytes() {
            final int previous = GLSMBuffers.getBoundVBO();
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, renderer.gpuCubeProvider().bufferId());
            final long bytes = GL15.glGetBufferParameteri(GL15.GL_ARRAY_BUFFER, GL15.GL_BUFFER_SIZE);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, previous);
            return bytes;
        }

        ByteBuffer pixels(Mode mode) {
            collect(mode);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            submit(mode);
            endFrame();
            if (mode == Mode.SHARED) newSharedInputBuffers();
            final ByteBuffer result = BufferUtils.createByteBuffer(WINDOW_WIDTH * WINDOW_HEIGHT * 4);
            GL11.glReadPixels(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, result);
            return result;
        }

        void measure(int warmup, long warmupMillis, int samples) {
            final long deadline = BenchmarkOptions.warmupDeadline(warmupMillis);
            int warmupRounds = 0;
            while (warmupRounds < Math.max(1, warmup) || System.nanoTime() < deadline) {
                for (Mode mode : MODES) {
                    collect(mode);
                    submit(mode);
                    endFrame();
                    if (mode == Mode.SHARED) newSharedInputBuffers();
                }
                GL11.glFinish();
                warmupRounds++;
            }
            final int modes = MODES.length;
            final int[][] queries = new int[modes][samples];
            final long[][] collectTimes = new long[modes][samples], submitTimes = new long[modes][samples], gpuTimes = new long[modes][samples];
            final long[][] endTimes = new long[modes][samples], wallTimes = new long[modes][samples], controlTimes = new long[modes][samples];
            final long[][] fences = new long[modes][samples], newInputBuffers = new long[modes][samples];
            final long[][] orphanStores = new long[modes][samples];
            final long[][] drawCounts = new long[modes][samples], prepares = new long[modes][samples], logical = new long[modes][samples], copies = new long[modes][samples];
            try {
                for (int sample = 0; sample < samples; sample++) {
                    for (int order = 0; order < modes; order++) {
                        final Mode mode = MODES[(sample + order) % modes];
                        final int index = mode.ordinal();
                        queries[index][sample] = GL15.glGenQueries();
                        final long beforeFences = PersistentStreamingBuffer.getFencesIssuedByAllRings();
                        final long start = System.nanoTime();
                        collect(mode);
                        collectTimes[index][sample] = System.nanoTime() - start;
                        GL15.glBeginQuery(GL33.GL_TIME_ELAPSED, queries[index][sample]);
                        final long submitStart = System.nanoTime();
                        submit(mode);
                        submitTimes[index][sample] = System.nanoTime() - submitStart;
                        final long endStart = System.nanoTime();
                        endFrame();
                        endTimes[index][sample] = System.nanoTime() - endStart;
                        GL15.glEndQuery(GL33.GL_TIME_ELAPSED);
                        wallTimes[index][sample] = System.nanoTime() - start;
                        controlTimes[index][sample] = wallTimes[index][sample] - collectTimes[index][sample]
                            - submitTimes[index][sample] - endTimes[index][sample];
                        fences[index][sample] = PersistentStreamingBuffer.getFencesIssuedByAllRings() - beforeFences;
                        if (mode == Mode.SHARED) {
                            newInputBuffers[index][sample] = newSharedInputBuffers();
                            if (!persistent) orphanStores[index][sample] = frameBuffers.size();
                        }
                        drawCounts[index][sample] = lastDraws;
                        prepares[index][sample] = lastPrepares;
                        logical[index][sample] = lastLogicalBytes;
                        copies[index][sample] = lastCopyBytes;
                    }
                }
                for (int mode = 0; mode < modes; mode++) for (int sample = 0; sample < samples; sample++) {
                    gpuTimes[mode][sample] = GL33.glGetQueryObjectui64(queries[mode][sample], GL15.GL_QUERY_RESULT);
                }
                final long inputStoreBytes = sharedInputStoreBytes();
                for (Mode mode : MODES) {
                    final int index = mode.ordinal();
                    System.out.printf(Locale.ROOT,
                        "cube-mode-cost storage=%s mode=%s parts=%d cubesPerPart=%d meshKinds=%d runsPerFrame=%d cubeInstances=%d cpuCollectNs=%d cpuPackUploadDrawNs=%d cpuEndFrameNs=%d cpuFrameWallNs=%d cpuQueryControlNs=%d gpuElapsedNs=%d drawCalls=%d prepareCalls=%d uploadCalls=%d logicalUploadBytes=%d explicitCopyBytes=%d retainedPartCopyBytes=%d vertexInstances=%d templateStaticBytes=%d descriptorStaticBytes=%d sharedNewInputBufferNames=%d sharedOrphanStoreCalls=%d sharedInputStoreBytes=%d fencesIssued=%d warmupRounds=%d warmupMillis=%d endFrameCalls=1 cpuTimerQueriesIncluded=true cpuGpuTimesSummed=false queryScope=pack+upload+prepare+draw+endFrame collectionInGpuQuery=false%n",
                        persistent ? "persistent" : "orphan", mode, parts, cubesPerPart, meshes, frameRuns, parts * cubesPerPart,
                        median(collectTimes[index]), median(submitTimes[index]), median(endTimes[index]), median(wallTimes[index]),
                        median(controlTimes[index]), median(gpuTimes[index]),
                        median(drawCounts[index]), median(prepares[index]), mode == Mode.SHARED ? median(prepares[index]) : frameRuns,
                        median(logical[index]), median(copies[index]), mode == Mode.SHARED ? (long) parts * GpuCubeLayout.PART_STRIDE : 0,
                        (long) parts * cubesPerPart * UnitCubeMesh.VERTEX_COUNT,
                        mode == Mode.TEMPLATE ? (long) meshes * cubesPerPart * UnitCubeMesh.VERTEX_COUNT * 32 : 0,
                        mode == Mode.SHARED ? (long) meshes * cubesPerPart * GpuCubeLayout.DESCRIPTOR_STRIDE : 0,
                        median(newInputBuffers[index]), median(orphanStores[index]), mode == Mode.SHARED ? inputStoreBytes : 0,
                        median(fences[index]), warmupRounds, warmupMillis);
                }
            } finally {
                for (int[] modeQueries : queries) for (int query : modeQueries) if (query != 0) GL15.glDeleteQueries(query);
            }
        }

        @Override public void close() {
            Program.unbind();
            renderer.clear();
            ring.delete();
            for (InstanceColumns data : columns) if (data.compact != null) data.compact.delete();
        }
    }

    private static CubeParams[] geometry(int count, int mesh) {
        final CubeParams[] result = new CubeParams[count];
        for (int cube = 0; cube < count; cube++) result[cube] = new CubeParams(-6 + cube % 3 * 3,
            -6 + cube / 3 % 3 * 3, -1 + (cube % 2) * .1F, 3 + mesh * .03F, 3 + (cube % 2) * .4F,
            2 + mesh * .015F, .125F, .25F, .0625F, .0625F, .03125F, .03125F);
        return result;
    }

    private static TemplateBuffer template(CubeParams[] cubes) {
        final int[] data = new int[cubes.length * UnitCubeMesh.VERTEX_COUNT * 8];
        int pointer = 0;
        for (CubeParams cube : cubes) for (UnitCubeMesh.Face face : UnitCubeMesh.FACES) for (int vertex = 0; vertex < 4; vertex++) {
            final float[] corner = UnitCubeMesh.CORNERS[face.corners()[vertex]];
            final UnitCubeMesh.Span u = face.net().u(vertex), v = face.net().v(vertex);
            data[pointer] = Float.floatToRawIntBits((cube.minX() + corner[0] * cube.spanX()) * MODEL_SCALE);
            data[pointer + 1] = Float.floatToRawIntBits((cube.minY() + corner[1] * cube.spanY()) * MODEL_SCALE);
            data[pointer + 2] = Float.floatToRawIntBits((cube.minZ() + corner[2] * cube.spanZ()) * MODEL_SCALE);
            data[pointer + 3] = Float.floatToRawIntBits(cube.u0() + u.a() * cube.uScaleX() + u.z() * cube.uScaleZ());
            data[pointer + 4] = Float.floatToRawIntBits(cube.v0() + v.a() * cube.vScaleY() + v.z() * cube.vScaleZ());
            data[pointer + 5] = -1;
            data[pointer + 6] = NormI8.pack(face.normal()[0], face.normal()[1], face.normal()[2]);
            pointer += 8;
        }
        return new TemplateBuffer(data, cubes.length * UnitCubeMesh.VERTEX_COUNT, GL11.GL_QUADS);
    }

    private static long median(long[] values) { Arrays.sort(values); return values[values.length / 2]; }
}
