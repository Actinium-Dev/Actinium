package dhj.embeddedt.embeddium.impl.render.chunk;

import com.gtnewhorizons.angelica.debugger.cpu.CpuProfileOutput;
import com.gtnewhorizons.angelica.debugger.cpu.JgdtRenderProfilerImpl;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.profiling.CpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileSnapshot;
import com.gtnewhorizons.angelica.glsm.profiling.RenderFrames;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import dhj.embeddedt.embeddium.impl.common.util.NativeBuffer;
import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import dhj.embeddedt.embeddium.impl.gl.device.RenderDevice;
import dhj.embeddedt.embeddium.impl.gl.util.VertexRange;
import dhj.embeddedt.embeddium.impl.model.quad.properties.ModelQuadFacing;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildContext;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.tasks.ChunkBuilderTask;
import dhj.embeddedt.embeddium.impl.render.chunk.data.BuiltRenderSectionData;
import dhj.embeddedt.embeddium.impl.render.chunk.fog.FogService;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderListIterable;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.AsyncOcclusionMode;
import dhj.embeddedt.embeddium.impl.render.viewport.CameraTransform;
import dhj.embeddedt.embeddium.impl.render.viewport.Viewport;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkSortOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkTaskOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkJobResult;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.data.BuiltSectionMeshParts;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegionManager;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.impl.CompactChunkVertex;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.*;

class ChunkUploadTraceGLTest extends GLStateManagerIntegrationFixture {
    private static final AtomicBoolean ENABLED = new AtomicBoolean();
    private static final List<TaskEvent> EVENTS = new ArrayList<>();
    private static final List<CpuTiming> TIMINGS = new ArrayList<>();
    private static final TerrainRenderPass PASS = TerrainRenderPass.builder().name("trace-test")
        .primitiveType(QuadPrimitiveType.TRIANGULATED).vertexType(new CompactChunkVertex()).useTranslucencySorting(true).build();
    private final List<ChunkTaskOutput> outputs = new ArrayList<>();
    private CommandList commands;
    private RenderRegionManager regions;
    private RenderRegion region;
    private RenderPassConfiguration<Object> configuration;

    @BeforeAll
    static void install() {
        RenderProfiling.install(new JgdtRenderProfilerImpl(ENABLED::get, System::nanoTime, new CpuProfileOutput() {
            @Override public boolean capturesTimings() { return true; }
            @Override public void task(TaskEvent event) { EVENTS.add(event); }
            @Override public void timing(CpuTiming timing) { TIMINGS.add(timing); }
            @Override public void snapshot(ProfileSnapshot snapshot) { assertNotNull(snapshot); }
        }));
    }

    @BeforeEach
    void setup() {
        EVENTS.clear();
        TIMINGS.clear();
        ENABLED.set(true);
        RenderFrames.begin();
        RenderDevice.INSTANCE.makeActive();
        commands = RenderDevice.INSTANCE.createCommandList();
        configuration = new RenderPassConfiguration<Object>(Map.of(), Map.of("trace", List.of(PASS)), null, null, null);
        regions = new RenderRegionManager(commands, configuration);
        region = regions.createForChunk(0, 0, 0);
    }

    @AfterEach
    void cleanup() {
        try {
            for (var output : outputs) output.delete();
            regions.delete(commands);
        } finally {
            commands.close();
            RenderDevice.INSTANCE.makeInactive();
            RenderFrames.end();
            ENABLED.set(false);
        }
    }

    @Test
    void sharedBatchAssociatesBothResultsAndSortingWithTheirOwnByteCounts() {
        var first = build(0, true);
        var second = build(1, false);
        long firstBytes = first.uploadBytes();
        long secondBytes = second.uploadBytes();
        regions.uploadMeshes(commands, List.of(new ChunkJobResult.Success<>(first, 1), new ChunkJobResult.Success<>(second, 1)), () -> {});
        var completed = EVENTS.stream().filter(event -> event.stage() == TaskEvent.Stage.UPLOAD_SUBMITTED).toList();
        assertEquals(2, completed.size());
        assertEquals(firstBytes, completed.get(0).uploadBytes());
        assertEquals(secondBytes, completed.get(1).uploadBytes());
        assertEquals(completed.get(0).cpuToken(), completed.get(1).cpuToken());
        assertEquals(TIMINGS.getFirst().token(), completed.getFirst().cpuToken());
        assertNotEquals(completed.get(0).task().id(), completed.get(1).task().id());
        assertNotNull(region.getStorage(PASS));
        assertEquals(24, firstBytes - secondBytes);
        var meshes = new Reference2ReferenceOpenHashMap<TerrainRenderPass, ChunkSortOutput.SortedMesh>();
        meshes.put(PASS, new ChunkSortOutput.SortedMesh(NativeBuffer.copy(ByteBuffer.allocateDirect(24))));
        var sort = new ChunkSortOutput(first.render, 2, meshes);
        outputs.add(sort);
        sort.attachProfileTask(RenderProfiling.submitTask(ProfilePoint.CHUNK_SORT, RenderFrames.current()));
        regions.uploadMeshes(commands, List.of(new ChunkJobResult.Success<>(sort, 1)), () -> {});
        assertEquals(24, EVENTS.getLast().uploadBytes());
        assertEquals(TaskEvent.Stage.UPLOAD_SUBMITTED, EVENTS.getLast().stage());
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void failedBatchRetainsFailureAndClosesAllResultTraces() {
        var first = build(0, true);
        var second = build(1, false);
        var failure = new IllegalStateException("graph update failed");
        assertSame(failure, assertThrows(IllegalStateException.class, () -> regions.uploadMeshes(commands,
            List.of(new ChunkJobResult.Success<>(first, 1), new ChunkJobResult.Success<>(second, 1)), () -> { throw failure; })));
        var failed = EVENTS.stream().filter(event -> event.stage() == TaskEvent.Stage.UPLOAD_BATCH_FAILED).toList();
        assertEquals(2, failed.size());
        assertTrue(failed.stream().allMatch(event -> event.uploadBytes() == -1));
        assertFalse(first.hasProfileTask());
        assertFalse(second.hasProfileTask());
        assertEquals(1, TIMINGS.size());
    }

    @Test
    void zeroByteRemovalIsSubmittedAfterCollectionIsDisabled() {
        var output = new ChunkBuildOutput(new RenderSection(region, 0, 0, 0), null, new Reference2ReferenceOpenHashMap<>(), 1);
        outputs.add(output);
        output.attachProfileTask(RenderProfiling.submitTask(ProfilePoint.CHUNK_BUILD, RenderFrames.current()));
        ENABLED.set(false);
        regions.uploadMeshes(commands, List.of(new ChunkJobResult.Success<>(output, 1)), () -> {});
        assertEquals(TaskEvent.Stage.UPLOAD_SUBMITTED, EVENTS.getLast().stage());
        assertEquals(0, EVENTS.getLast().uploadBytes());
        assertEquals(0, EVENTS.getLast().cpuToken());
        assertTrue(TIMINGS.isEmpty());
    }

    @Test
    void emptyAndSingleResultBatchesKeepTheSameUploadAndDiscardSemantics() {
        TestSections sections = new TestSections(commands, configuration);
        try {
            sections.uploadChunks();
            assertTrue(EVENTS.isEmpty());

            var section = new RenderSection(region, 0, 0, 0);
            var valid = enqueue(sections, section, 5);
            sections.uploadChunks();
            assertEquals(5, section.getLastBuiltFrame());
            assertFalse(valid.hasProfileTask());

            var stale = enqueue(sections, section, 4);
            sections.uploadChunks();
            assertEquals(5, section.getLastBuiltFrame());
            assertFalse(stale.hasProfileTask());

            var disposed = new RenderSection(region, 1, 0, 0);
            disposed.delete();
            var discarded = enqueue(sections, disposed, 6);
            sections.uploadChunks();
            assertFalse(discarded.hasProfileTask());
            assertEquals(1, count(TaskEvent.Stage.UPLOAD_SUBMITTED));
            assertEquals(1, count(TaskEvent.Stage.DISCARDED_STALE));
            assertEquals(1, count(TaskEvent.Stage.DISCARDED_DISPOSED));
            assertEquals(0, count(TaskEvent.Stage.DISCARDED_ABORTED));
        } finally { sections.destroy(); }
    }

    @Test
    void sectionFilteringReportsDisposedStaleAndSupersededResults() {
        TestSections sections = new TestSections(commands, configuration);
        try {
            var disposed = new RenderSection(region, 0, 0, 0);
            disposed.delete();
            enqueue(sections, disposed, 1);
            var stale = new RenderSection(region, 1, 0, 0);
            stale.setLastBuiltFrame(5);
            enqueue(sections, stale, 1);
            var replaced = new RenderSection(region, 2, 0, 0);
            enqueue(sections, replaced, 1);
            enqueue(sections, replaced, 3);
            enqueue(sections, replaced, 2);
            sections.uploadChunks();
            assertEquals(3, replaced.getLastBuiltFrame());
            assertEquals(1, count(TaskEvent.Stage.DISCARDED_DISPOSED));
            assertEquals(1, count(TaskEvent.Stage.DISCARDED_STALE));
            assertEquals(2, count(TaskEvent.Stage.DISCARDED_SUPERSEDED));
            assertEquals(1, count(TaskEvent.Stage.UPLOAD_SUBMITTED));
            assertEquals(0, count(TaskEvent.Stage.DISCARDED_ABORTED));
        } finally { sections.destroy(); }
    }

    @Test
    void shutdownDiscardsQueuedResultsAfterDisable() {
        TestSections sections = new TestSections(commands, configuration);
        enqueue(sections, new RenderSection(region, 0, 0, 0), 1);
        ENABLED.set(false);
        sections.destroy();
        assertEquals(TaskEvent.Stage.DISCARDED_SHUTDOWN, EVENTS.getLast().stage());
        assertEquals(0, count(TaskEvent.Stage.UPLOAD_STARTED));
    }

    @Test
    void failedCollectionClosesEarlierSuccessfulResultsAndPreservesOriginalFailure() {
        TestSections sections = new TestSections(commands, configuration);
        try {
            var output = enqueue(sections, new RenderSection(region, 0, 0, 0), 1);
            var failure = new IllegalStateException("worker failed");
            sections.getBuildResults().add(new ChunkJobResult.Failure<>(failure));
            assertSame(failure, assertThrows(IllegalStateException.class, sections::uploadChunks));
            assertEquals(TaskEvent.Stage.DISCARDED_ABORTED, EVENTS.getLast().stage());
            assertFalse(output.hasProfileTask());
            assertEquals(0, count(TaskEvent.Stage.UPLOAD_STARTED));
        } finally { sections.destroy(); }
    }

    private static long count(TaskEvent.Stage stage) {
        return EVENTS.stream().filter(event -> event.stage() == stage).count();
    }

    private ChunkBuildOutput enqueue(TestSections sections, RenderSection section, int frame) {
        var output = new ChunkBuildOutput(section, new BuiltRenderSectionData(), new Reference2ReferenceOpenHashMap<>(), frame);
        output.attachProfileTask(RenderProfiling.submitTask(ProfilePoint.CHUNK_BUILD, RenderFrames.current()));
        sections.getBuildResults().add(new ChunkJobResult.Success<>(output, 1));
        return output;
    }

    private static final class TestSections extends RenderSectionManager {
        TestSections(CommandList commands, RenderPassConfiguration<?> configuration) {
            super(configuration, () -> new ChunkBuildContext(configuration),
                (device, config) -> new TestRendererImpl(config), 2, commands, 0, 1, -1, false);
        }
        @Override protected AsyncOcclusionMode getAsyncOcclusionMode() { return AsyncOcclusionMode.NONE; }
        @Override protected boolean useFogOcclusion() { return false; }
        @Override protected boolean useRasterOcclusionCulling() { return false; }
        @Override protected boolean shouldUseOcclusionCulling(Viewport viewport, boolean spectator) { return false; }
        @Override public FogService getFogService() { throw new AssertionError("No visibility queries expected"); }
        @Override protected boolean isSectionVisuallyEmpty(int x, int y, int z) { return true; }
        @Override protected ChunkBuilderTask<ChunkBuildOutput> createRebuildTask(RenderSection section, int frame) {
            throw new AssertionError("No rebuild submission expected");
        }
    }

    private record TestRendererImpl(RenderPassConfiguration<?> configuration) implements ChunkRenderer {
        @Override public void render(ChunkRenderMatrices matrices, CommandList commands, ChunkRenderListIterable lists,
                                     TerrainRenderPass pass, CameraTransform occlusionCamera, CameraTransform camera) {
            throw new AssertionError("No drawing expected");
        }
        @Override public void delete(CommandList commands) { assertNotNull(commands); }
        @Override public RenderPassConfiguration<?> getRenderPassConfiguration() { return configuration; }
    }

    private ChunkBuildOutput build(int x, boolean indexed) {
        int vertices = PASS.primitiveType().getVerticesPerPrimitive();
        int bytes = vertices * PASS.vertexType().getVertexFormat().getStride();
        var meshes = new Reference2ReferenceOpenHashMap<TerrainRenderPass, BuiltSectionMeshParts>();
        meshes.put(PASS, new BuiltSectionMeshParts(NativeBuffer.copy(ByteBuffer.allocateDirect(bytes)),
            indexed ? NativeBuffer.copy(ByteBuffer.allocateDirect(24)) : null, null,
            Map.of(ModelQuadFacing.UNASSIGNED, new VertexRange(0, vertices))));
        var output = new ChunkBuildOutput(new RenderSection(region, x, 0, 0), null, meshes, 1);
        outputs.add(output);
        output.attachProfileTask(RenderProfiling.submitTask(ProfilePoint.CHUNK_BUILD, RenderFrames.current()));
        return output;
    }
}
