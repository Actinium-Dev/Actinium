package dhj.embeddedt.embeddium.impl.render.chunk;

import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import dhj.embeddedt.embeddium.api.render.chunk.ChunkAnimationProviderHolder;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainAccess;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainBatch;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainDrawCommands;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainDrawCommands.Kind;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainDrawObserver;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainOrder;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainRange;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainView;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainWork;
import dhj.embeddedt.embeddium.impl.common.util.NativeBuffer;
import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import dhj.embeddedt.embeddium.impl.gl.device.MultiDrawBatch;
import dhj.embeddedt.embeddium.impl.gl.device.RenderDevice;
import dhj.embeddedt.embeddium.impl.gl.shader.GlProgram;
import dhj.embeddedt.embeddium.impl.gl.shader.GlShader;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderType;
import dhj.embeddedt.embeddium.impl.gl.tessellation.GlPrimitiveType;
import dhj.embeddedt.embeddium.impl.gl.tessellation.GlTessellation;
import dhj.embeddedt.embeddium.impl.gl.util.VertexRange;
import dhj.embeddedt.embeddium.impl.model.quad.properties.ModelQuadFacing;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildContext;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkTaskOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.tasks.ChunkBuilderTask;
import dhj.embeddedt.embeddium.impl.render.chunk.data.BuiltRenderSectionData;
import dhj.embeddedt.embeddium.impl.render.chunk.data.BuiltSectionMeshParts;
import dhj.embeddedt.embeddium.impl.render.chunk.fog.FogService;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderListIterable;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.SortedRenderLists;
import dhj.embeddedt.embeddium.impl.render.chunk.multidraw.BatchAssembler;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.AsyncOcclusionMode;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.VisibilityEncoding;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderComponent;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderInterface;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderOptions;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderTextureSlot;
import dhj.embeddedt.embeddium.impl.render.chunk.sorting.SortState;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.impl.CompactChunkVertex;
import dhj.embeddedt.embeddium.impl.render.culling.GpuCulling;
import dhj.embeddedt.embeddium.impl.render.culling.GpuCullingMode;
import dhj.embeddedt.embeddium.impl.render.culling.GpuTerrainCuller;
import dhj.embeddedt.embeddium.impl.render.culling.MultiDrawModeResolver;
import dhj.embeddedt.embeddium.impl.render.viewport.CameraTransform;
import dhj.embeddedt.embeddium.impl.render.viewport.Viewport;
import dhj.embeddedt.embeddium.impl.util.task.CancellationToken;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Exercise admission, upload and selection using real arena allocations and a deterministic executor. */
class TerrainPipelineGLTest extends GLStateManagerIntegrationFixture {
    private static final TerrainRenderPass SORTED = TerrainRenderPass.builder().name("translucent")
        .primitiveType(QuadPrimitiveType.TRIANGULATED).vertexType(new CompactChunkVertex())
        .useTranslucencySorting(true).build();
    private static final TerrainRenderPass WATER = TerrainRenderPass.builder().name("water")
        .primitiveType(QuadPrimitiveType.TRIANGULATED).vertexType(SORTED.vertexType())
        .useTranslucencySorting(true).build();
    private static final TerrainRenderPass SOLID = TerrainRenderPass.builder().name("solid")
        .primitiveType(QuadPrimitiveType.TRIANGULATED).vertexType(SORTED.vertexType()).build();
    private static final Material MATERIAL = new Material(SORTED, AlphaCutoffParameter.ZERO, true);
    private static final RenderPassConfiguration<Object> PASSES = new RenderPassConfiguration<>(
        Map.of(), Map.of("sorted", List.of(SORTED, WATER), "solid", List.of(SOLID)), MATERIAL, MATERIAL, MATERIAL);
    private static final Viewport VIEW = new Viewport((x0, y0, z0, x1, y1, z1) -> true, new Vector3d(8, 8, 8));
    private final Policy policy = new Policy();
    private final Draws draws = new Draws();
    private Sections sections;
    private RenderSection first;
    private RenderSection second;

    @BeforeEach
    void start() {
        RenderDevice.INSTANCE.makeActive();
        try (var commands = RenderDevice.INSTANCE.createCommandList()) {
            sections = new Sections(commands, draws, policy);
        }
        sections.onSectionAdded(0, 0, 0);
        sections.onSectionAdded(1, 0, 0);
        first = policy.access.section(0, 0, 0);
        second = policy.access.section(1, 0, 0);
    }

    @AfterEach
    void stop() {
        try {
            if (sections != null) sections.destroy();
        } finally {
            RenderDevice.INSTANCE.makeInactive();
        }
    }

    @Test
    void waitingOwnerMustBeWokenAndAnOldOwnerCannotWakeItsReplacement() {
        policy.waiting = first;
        rebuild();
        assertNull(policy.range(first));
        assertNotNull(policy.range(second));
        int calls = policy.admissions;
        policy.access.offer(first);
        sections.updateChunks(true);
        assertEquals(calls, policy.admissions);
        sections.onSectionRemoved(0, 0, 0);
        sections.onSectionAdded(0, 0, 0);
        var replacement = policy.access.section(0, 0, 0);
        policy.waiting = replacement;
        policy.access.offer(replacement);
        sections.updateChunks(true);
        policy.waiting = null;
        policy.access.wake(first);
        sections.updateChunks(true);
        assertTrue(replacement.terrainWaiting());
        policy.access.wake(replacement);
        sections.updateChunks(true);
        sections.uploadChunks();
        assertNotNull(policy.range(replacement));
        assertNull(policy.range(first));
    }

    @Test
    void synchronousWakeDuringAdmissionDoesNotLoseTheRequest() {
        policy.waiting = first;
        policy.wakeImmediately = true;
        policy.access.offer(first);
        sections.updateChunks(true);
        assertFalse(first.terrainWaiting());
        assertEquals(1, policy.admissions);
        policy.waiting = null;
        sections.updateChunks(true);
        sections.uploadChunks();
        assertNotNull(policy.range(first));
        assertEquals(2, policy.admissions);
    }

    @Test
    void redundantWorldNotificationDoesNotInvalidateOrCancelWork() {
        policy.rebuildNeeded = false;
        policy.rebuildEvents.clear();
        first.setPendingUpdate(null);
        var token = new CancellationToken() {
            private boolean cancelled;

            @Override public boolean isCancelled() { return cancelled; }
            @Override public void setCancelled() {
                cancelled = true;
                policy.rebuildEvents.add("cancel");
            }
        };
        first.setBuildCancellationToken(token);
        long revision = first.terrain().revision;

        sections.scheduleRebuild(0, 0, 0, true);

        assertEquals(List.of("needs:0:true"), policy.rebuildEvents);
        assertEquals(revision, first.terrain().revision);
        assertSame(token, first.getBuildCancellationToken());
        assertFalse(token.isCancelled());
        assertNull(first.getPendingUpdate());
        assertFalse(sections.sectionsRequestingUpdate.contains(first));

        policy.rebuildNeeded = true;
        sections.scheduleRebuild(0, 0, 0, true);

        assertEquals(List.of("needs:0:true", "needs:0:true", "invalidate:0", "dirty:0:true:false", "cancel"),
            policy.rebuildEvents);
        assertEquals(revision + 1, first.terrain().revision);
        assertTrue(token.isCancelled());
        assertNull(first.getBuildCancellationToken());
        assertEquals(ChunkUpdateType.REBUILD, first.getPendingUpdate());
    }

    @Test
    void deferredWorldNotificationIsCheckedOnTheRenderThread() throws InterruptedException {
        policy.rebuildNeeded = false;
        policy.rebuildEvents.clear();
        first.setPendingUpdate(null);
        var sender = new Thread(() -> sections.scheduleRebuild(0, 0, 0, false));
        sender.start();
        sender.join();

        assertTrue(policy.rebuildEvents.isEmpty());
        sections.runAsyncTasks();
        assertEquals(List.of("needs:0:false"), policy.rebuildEvents);
        assertNull(first.getPendingUpdate());
    }

    @Test
    void directRetriesRenderOnlyAndFullRebuildsBypassNotificationFilter() {
        policy.rebuildNeeded = false;
        policy.rebuildEvents.clear();
        first.setPendingUpdate(null);
        second.setPendingUpdate(null);

        policy.access.rebuild(first, false);
        assertEquals(List.of("invalidate:0", "dirty:0:false:false"), policy.rebuildEvents);
        assertEquals(ChunkUpdateType.REBUILD, first.getPendingUpdate());

        policy.rebuildEvents.clear();
        sections.forceSectionRebuild(1, 0, 0, false);
        assertEquals(List.of("invalidate:1", "dirty:1:false:false"), policy.rebuildEvents);
        assertEquals(ChunkUpdateType.REBUILD, second.getPendingUpdate());

        policy.rebuildEvents.clear();
        assertTrue(sections.scheduleRenderOnlyRebuild(0, 0, 0));
        assertEquals(List.of("dirty:0:false:true"), policy.rebuildEvents);

        policy.rebuildEvents.clear();
        sections.scheduleRebuildAll();
        assertEquals(4, policy.rebuildEvents.size());
        for (int x = 0; x < 2; x++) {
            int dirty = policy.rebuildEvents.indexOf("dirty:" + x + ":false:false");
            assertTrue(dirty >= 0);
            assertEquals("invalidate:" + x, policy.rebuildEvents.get(dirty + 1));
        }
    }

    @Test
    void missingSectionAndNativeWorldNotificationsStillInvalidateCache() {
        policy.rebuildNeeded = false;
        policy.rebuildEvents.clear();
        sections.scheduleRebuild(2, 0, 0, false);
        assertEquals(List.of("invalidate:2"), policy.rebuildEvents);

        Sections nativeSections;
        try (var commands = RenderDevice.INSTANCE.createCommandList()) {
            nativeSections = new Sections(commands, new Draws(), null);
        }
        try {
            nativeSections.onSectionAdded(0, 0, 0);
            nativeSections.rebuildEvents.clear();
            nativeSections.scheduleRebuild(0, 0, 0, false);
            assertEquals(List.of("invalidate:0"), nativeSections.rebuildEvents);
            assertEquals(ChunkUpdateType.REBUILD, nativeSections.getRenderSection(0, 0, 0).getPendingUpdate());
        } finally {
            nativeSections.destroy();
        }
    }

    @Test
    void aLaterAdmissionFailureStillCompletesTheEarlierBlockingJob() {
        policy.failAdmission = second;
        policy.access.offer(first);
        policy.access.offer(second);
        assertSame(policy.failure, assertThrows(IllegalStateException.class, () -> sections.updateChunks(true)));
        assertTrue(sections.hasBlockingResultsPending());
        assertTrue(sections.getBuilder().isBuildQueueEmpty());
        sections.uploadChunks();
        assertEquals(List.of(first), policy.published);
        assertNull(first.getBuildCancellationToken());
        policy.failAdmission = null;
        sections.updateChunks(true);
        sections.uploadChunks();
        assertEquals(List.of(first, second), policy.published);
    }

    @Test
    void blockingMeshRemovalIsPendingEvenWhenThereIsNoJobToWaitFor() {
        rebuild();
        sections.empty = true;
        policy.access.rebuild(first, false);
        policy.access.offer(first);
        sections.updateChunks(true);
        assertTrue(sections.hasBlockingResultsPending());
        assertNotNull(policy.range(first));
        sections.uploadChunks();
        assertFalse(sections.hasBlockingResultsPending());
        assertNull(policy.range(first));
        assertNotNull(policy.range(second));
    }

    @Test
    void anExplicitOfferSurvivesAFullBudgetAndAnUnrelatedSearch() {
        int budget = sections.getBuilder().getSchedulingBudget();
        for (int x = 0; x < budget; x++) {
            sections.onSectionAdded(x, 0, 0);
            policy.access.offer(policy.access.section(x, 0, 0));
        }
        int distant = budget + 64;
        sections.onSectionAdded(distant, 0, 0);
        var offscreen = policy.access.section(distant, 0, 0);
        policy.access.offer(offscreen);
        policy.access.offer(offscreen);
        sections.updateChunks(false);
        sections.uploadChunks();
        assertNull(policy.range(offscreen));
        sections.beginTerrainView(VIEW, 1, true, false, false);
        sections.update(VIEW, 1, false);
        sections.endTerrainSetup(false);
        sections.updateChunks(false);
        sections.uploadChunks();
        assertNotNull(policy.range(offscreen));
        assertEquals(1, policy.published.stream().filter(section -> section == offscreen).count());
    }

    @Test
    void aDeferredSectionWaitsForAnotherSchedulingUpdateEvenDuringImmediateCapture() {
        policy.deferred = first;
        policy.access.offer(first);
        sections.updateChunks(true);
        sections.beginTerrainView(VIEW, 1, true, false, false);
        sections.finishImmediateUpdates(VIEW, 1, false);
        sections.endTerrainSetup(false);
        assertNull(policy.range(first));
        assertNotNull(policy.range(second));
        assertEquals(2, policy.admissions);
        policy.deferred = null;
        sections.updateChunks(true);
        sections.uploadChunks();
        assertNotNull(policy.range(first));
        assertEquals(3, policy.admissions);
    }

    @Test
    void vetoAfterStagingPreservesEveryRowAndTheOldSortSources() {
        rebuild();
        var a = policy.range(first);
        var b = policy.range(second);
        var sorts = first.getTranslucencySortStates();
        policy.veto = second;
        policy.published.clear();
        policy.outcomes.clear();
        rebuild();
        assertTrue(policy.published.isEmpty());
        assertEquals(List.of(TerrainWork.Outcome.STALE, TerrainWork.Outcome.STALE), policy.outcomes);
        assertEquals(a, policy.range(first));
        assertEquals(b, policy.range(second));
        assertSame(sorts, first.getTranslucencySortStates());
        assertTrue(policy.withdrawn.isEmpty());
        sections.updateChunks(true);
        sections.uploadChunks();
        assertEquals(List.of(first), policy.published);
        assertNotEquals(a.geometryId(), policy.range(first).geometryId());
        assertEquals(b, policy.range(second));
        policy.veto = null;
        rebuild();
        assertNotEquals(a.geometryId(), policy.range(first).geometryId());
        assertNotEquals(b.geometryId(), policy.range(second).geometryId());
    }

    @Test
    void callbackFailureRestoresRowsBeforeWithdrawalAndCanRetry() {
        rebuild();
        var a = policy.range(first);
        var b = policy.range(second);
        policy.published.clear();
        policy.outcomes.clear();
        policy.fail = second;
        var failure = assertThrows(IllegalStateException.class, this::rebuild);
        assertSame(policy.failure, failure);
        assertEquals(List.of(first, second), policy.published);
        assertEquals(List.of(b, a), policy.withdrawn);
        assertEquals(List.of(TerrainWork.Outcome.FAILED, TerrainWork.Outcome.FAILED), policy.outcomes);
        assertEquals(a, policy.range(first));
        assertEquals(b, policy.range(second));
        policy.fail = null;
        sections.empty = true;
        rebuild();
        assertNull(policy.range(first));
        assertNull(policy.range(second));
        assertTrue(first.getTranslucencySortStates().isEmpty());
        assertTrue(first.isBuilt());
    }

    @Test
    void unloadingDuringPublicationCannotRestoreOldRowsIntoAReusedSlot() {
        rebuild();
        var oldSecond = policy.range(second);
        policy.published.clear();
        policy.duringPublication = () -> {
            sections.onSectionRemoved(0, 0, 0);
            sections.onSectionAdded(0, 0, 0);
        };
        assertThrows(IllegalStateException.class, this::rebuild);
        var replacement = policy.access.section(0, 0, 0);
        assertTrue(first.isDisposed());
        assertFalse(replacement.isBuilt());
        assertNull(policy.range(replacement));
        assertNull(first.getRegion().getStorage(SORTED).terrainRow(first.getSectionIndex()));
        assertEquals(oldSecond, policy.range(second));
        assertEquals(2, policy.withdrawn.size());
        assertEquals(oldSecond, policy.withdrawn.get(0));
        assertNull(policy.withdrawn.get(1));
        policy.access.offer(replacement);
        sections.updateChunks(true);
        sections.uploadChunks();
        assertNotNull(policy.range(replacement));
        assertEquals(oldSecond, policy.range(second));
    }

    @Test
    void rollbackKeepsRebuildsRequestedInsideTheFailingPublication() {
        rebuild();
        var resident = policy.range(first);
        policy.duringPublication = () -> policy.access.rebuild(first, false);
        policy.fail = second;
        assertSame(policy.failure, assertThrows(IllegalStateException.class, this::rebuild));
        assertEquals(resident, policy.range(first));
        assertEquals(ChunkUpdateType.REBUILD, first.getPendingUpdate());
        policy.fail = null;
        policy.access.offer(first);
        sections.updateChunks(true);
        sections.uploadChunks();
        assertNotEquals(resident.geometryId(), policy.range(first).geometryId());
    }

    @Test
    void nestedUploadLeavesItsResultsAndBlockingObligationForTheNextDrain() {
        policy.duringPublication = () -> {
            sections.onSectionAdded(2, 0, 0);
            var child = policy.access.section(2, 0, 0);
            policy.access.offer(child);
            sections.updateChunks(true);
            sections.uploadChunks();
            assertNull(policy.range(child));
            assertTrue(sections.hasBlockingResultsPending());
        };
        rebuild();
        assertEquals(List.of(first, second), policy.published);
        assertTrue(sections.hasBlockingResultsPending());
        var child = policy.access.section(2, 0, 0);
        sections.uploadChunks();
        assertEquals(List.of(first, second, child), policy.published);
        assertNotNull(policy.range(child));
        assertFalse(sections.hasBlockingResultsPending());
    }

    @Test
    void firstPublicationFailureDoesNotLeaveAVisiblePassOrStartTheFade() {
        policy.fail = second;
        assertThrows(IllegalStateException.class, this::rebuild);
        assertNull(first.getRegion().getStorage(SORTED));
        assertFalse(first.isBuilt());
        assertFalse(second.isBuilt());
        assertEquals(0, first.getRegion().getSectionLoadTimes()[first.getSectionIndex()]);
        assertEquals(0, first.getRegion().getNewestSectionLoadTime());
    }

    @Test
    void malformedSecondPassRejectsEveryTransferBeforeTheFirstLiveRowChanges() {
        rebuild();
        var a = policy.range(first);
        var b = policy.range(second);
        var source = second.getTranslucencySortStates();
        sections.solid = true;
        sections.invalidRange = second;
        policy.published.clear();
        policy.outcomes.clear();
        assertThrows(IllegalArgumentException.class, this::rebuild);
        assertEquals(List.of(TerrainWork.Outcome.FAILED, TerrainWork.Outcome.FAILED), policy.outcomes);
        assertTrue(policy.published.isEmpty());
        assertEquals(a, policy.range(first));
        assertEquals(b, policy.range(second));
        assertSame(source, second.getTranslucencySortStates());
        assertNull(first.getRegion().getStorage(SOLID));
        sections.invalidRange = null;
        rebuild();
        var solid = policy.access.range(first, SOLID);
        assertNotNull(solid);
        assertEquals(policy.range(first).geometryId(), solid.geometryId());
        assertEquals(0, solid.indexCount());
        sections.solid = false;
        rebuild();
        assertNull(policy.access.range(second, SOLID));
        assertNull(first.getRegion().getStorage(SOLID));
    }

    @Test
    void passSnapshotsFollowUploadsAndStorageRemovalWithoutChangingPublishedLists() {
        sections.water = first;
        var lists = prepareView();
        var region = first.getRegion();
        var live = region.getPasses();
        var collected = new ReferenceOpenHashSet<TerrainRenderPass>();
        region.collectPasses(collected);
        assertTrue(region.hasSortedPass());
        assertTrue(collected.contains(WATER));
        assertTrue(collected.contains(SORTED));
        sections.water = null;
        rebuild();
        collected.clear();
        region.collectPasses(collected);
        assertFalse(live.contains(WATER));
        assertFalse(collected.contains(WATER));
        assertTrue(collected.contains(SORTED));
        assertTrue(lists.hasPass(WATER));
    }

    @Test
    void staleRemovalAtAnAliasedHeightCannotDetachTheVisibleOwner() {
        rebuild();
        var original = policy.range(first);
        sections.onSectionRemoved(first.getChunkX(), first.getChunkY() + (1 << 20), first.getChunkZ());
        assertSame(first, policy.access.section(first.getChunkX(), first.getChunkY(), first.getChunkZ()));
        assertEquals(original, policy.range(first));
    }

    @Test
    void equalPassStatesKeepIndependentSortSourcesAndBorrowOnlyTheirOwnRows() {
        sections.water = first;
        var lists = prepareView();
        assertTrue(lists.hasPass(SORTED));
        assertTrue(lists.hasPass(WATER));
        assertThrows(UnsupportedOperationException.class, () -> first.getRegion().getPasses().remove(WATER));
        var sources = first.getTranslucencySortStates();
        assertEquals(2, sources.size());
        assertEquals(2, sources.get(SORTED).quadCount());
        assertEquals(1, sources.get(WATER).quadCount());
        assertNull(second.getTranslucencySortStates().get(WATER));
        assertThrows(UnsupportedOperationException.class, sources::clear);
        var original = policy.access.range(first, WATER);
        var storage = first.getRegion().getStorage(WATER);
        var arena = storage.getGeometryArena(first.getSectionIndex());
        assertTrue(storage.matchesTerrainRange(first, original, arena));
        sections.sort(first);
        sections.uploadChunks();
        var water = policy.access.range(first, WATER);
        var sorted = policy.range(first);
        assertNotEquals(original.indexId(), water.indexId());
        assertFalse(storage.matchesTerrainRange(first, original, arena));
        assertTrue(storage.matchesTerrainRange(first, water, arena));
        assertEquals(original.geometryId(), water.geometryId());
        assertNotEquals(sorted.indexCount(), water.indexCount());
        sections.beginTerrainView(VIEW, 2, false, false, true);
        sections.update(VIEW, 2, false);
        sections.endTerrainSetup(false);
        var camera = VIEW.getTransform();
        try (var borrow = sections.prepareTerrainIndices(sections.getRenderLists(), camera)) {
            assertFalse(storage.matchesTerrainRange(first, water, arena));
            var temporary = policy.access.range(first, WATER);
            assertTrue(temporary.indexId() < 0);
            assertTrue(storage.matchesTerrainRange(first, temporary, arena));
            assertTrue(policy.range(first).indexId() < 0);
            assertNull(policy.access.range(second, WATER));
        }
        assertTrue(storage.matchesTerrainRange(first, water, arena));
        assertEquals(water, policy.access.range(first, WATER));
        assertEquals(sorted, policy.range(first));
        draws.alsoObserve = SORTED;
        sections.renderLayer(new ChunkRenderMatrices(new Matrix4f(), new Matrix4f()), WATER, camera, camera);
        assertTrue(draws.range.indexId() < 0);
        assertEquals(sorted, draws.otherRange);
        assertEquals(water, policy.access.range(first, WATER));
    }

    @Test
    void cachedDrawRangesRejectRelocationBeforeRebaseAndAcceptTheMovedAllocation() {
        rebuild();
        var region = first.getRegion();
        var storage = region.getStorage(SORTED);
        var arena = storage.getGeometryArena(first.getSectionIndex());
        var indices = region.getResources().getIndexArena();
        var original = policy.range(first);
        assertTrue(storage.matchesTerrainRange(first, original, arena));
        try (var commands = RenderDevice.INSTANCE.createCommandList()) {
            indices.ensureCapacity(commands, indices.getDeviceAllocatedMemory() / Integer.BYTES + 1);
            assertTrue(region.pendingTerrainRebase());
            assertFalse(storage.matchesTerrainRange(first, original, arena));
            var moved = policy.range(first);
            assertNotEquals(original.indexBuffer(), moved.indexBuffer());
            assertTrue(storage.matchesTerrainRange(first, moved, arena));
            region.refresh(commands);
            assertFalse(storage.matchesTerrainRange(first, original, arena));
            assertTrue(storage.matchesTerrainRange(first, moved, arena));
        }
    }

    @Test
    void standaloneSortingOnlyReplacesIndicesAndCannotReplaceNewerGeometry() {
        rebuild();
        var resident = policy.range(first);
        sections.sort(first);
        sections.uploadChunks();
        var sorted = policy.range(first);
        assertEquals(resident.geometryId(), sorted.geometryId());
        assertEquals(resident.vertexBuffer(), sorted.vertexBuffer());
        assertEquals(resident.baseVertex(), sorted.baseVertex());
        assertNotEquals(resident.indexId(), sorted.indexId());
        sections.sort(first);
        policy.outcomes.clear();
        policy.access.rebuild(first, false);
        policy.access.offer(first);
        sections.updateChunks(true);
        sections.uploadChunks();
        assertEquals(List.of(TerrainWork.Outcome.STALE, TerrainWork.Outcome.PUBLISHED), policy.outcomes);
        assertNotEquals(sorted.geometryId(), policy.range(first).geometryId());
    }

    @Test
    void preparingBlockEntitiesCanUnloadAnEarlierSortBeforeStaging() {
        rebuild();
        policy.published.clear();
        policy.outcomes.clear();
        sections.sort(first);
        sections.prepareNext = () -> sections.onSectionRemoved(0, 0, 0);
        policy.access.rebuild(second, false);
        policy.access.offer(second);
        sections.updateChunks(true);
        sections.uploadChunks();
        assertNull(policy.range(first));
        assertEquals(List.of(second), policy.published);
        assertEquals(List.of(TerrainWork.Outcome.STALE, TerrainWork.Outcome.PUBLISHED), policy.outcomes);
    }

    @Test
    void aRecoveredPreparationFailureDoesNotFailAnUnrelatedBuild() {
        policy.recoverable = new IllegalStateException("bounding box unavailable");
        sections.prepareNext = () -> { throw policy.recoverable; };
        rebuild();
        assertNull(policy.range(first));
        assertNotNull(policy.range(second));
        assertEquals(List.of(second), policy.published);
        assertEquals(List.of(TerrainWork.Outcome.FAILED, TerrainWork.Outcome.PUBLISHED), policy.outcomes);
    }

    @Test
    void temporaryIndicesSurvivePreparationAndReturnToTheResidentRangesAfterAnInterruptedDraw() {
        rebuild();
        var resident = policy.range(first);
        sections.beginTerrainView(VIEW, 1, false, false, true);
        sections.update(VIEW, 1, false);
        sections.endTerrainSetup(false);
        var lists = sections.getRenderLists();
        var camera = VIEW.getTransform();
        TerrainRange prepared;
        try (var ignored = sections.prepareTerrainIndices(lists, camera)) {
            prepared = policy.range(first);
            assertTrue(prepared.indexId() < 0);
            assertEquals(resident.geometryId(), prepared.geometryId());
        }
        assertEquals(resident, policy.range(first));
        draws.interrupt = true;
        assertThrows(IllegalStateException.class, () -> sections.renderLayer(
            new ChunkRenderMatrices(new Matrix4f(), new Matrix4f()), SORTED, camera, camera));
        assertSame(lists, draws.lists);
        assertEquals(prepared, draws.range);
        assertEquals(resident, policy.range(first));
    }

    @Test
    void nestedCameraRestoresTheOuterBorrowBeforeReturningTheResidentIndices() {
        rebuild();
        var resident = policy.range(first);
        sections.beginTerrainView(VIEW, 1, false, false, true);
        sections.update(VIEW, 1, false);
        sections.endTerrainSetup(false);
        var parent = sections.getRenderLists();
        try (var outer = sections.prepareTerrainIndices(parent, VIEW.getTransform())) {
            var borrowed = policy.range(first);
            assertNotEquals(resident.indexId(), borrowed.indexId());
            try (var saved = sections.saveTerrainView()) {
                assertEquals(resident, policy.range(first));
                var child = new Viewport((x0, y0, z0, x1, y1, z1) -> true, new Vector3d(14, 8, 8));
                sections.beginTerrainView(child, 2, false, false, true);
                sections.update(child, 2, false);
                sections.endTerrainSetup(false);
                try (var inner = sections.prepareTerrainIndices(sections.getRenderLists(), child.getTransform())) {
                    var other = policy.range(first);
                    assertNotEquals(borrowed.indexId(), other.indexId());
                    assertNotEquals(resident.indexId(), other.indexId());
                }
                assertEquals(resident, policy.range(first));
            }
            assertSame(parent, sections.getRenderLists());
            assertEquals(borrowed, policy.range(first));
        }
        assertEquals(resident, policy.range(first));
    }

    @Test
    void directAndIndirectBatchesKeepOnlyTheSectionsThatEmittedCommands() {
        rebuild();
        sections.beginTerrainView(VIEW, 1, true, false, false);
        sections.update(VIEW, 1, false);
        sections.endTerrainSetup(false);
        var lists = sections.getRenderLists();
        var list = lists.getRegion(0);
        var region = list.getRegion();
        var storage = region.getStorage(SORTED);
        try (var commands = RenderDevice.INSTANCE.createCommandList()) {
            for (var mode : List.of(MultiDrawMode.DIRECT, MultiDrawMode.INDIRECT)) {
                var batch = BatchAssembler.fillRegion(region, storage, list, VIEW.getTransform(), SORTED, false, mode);
                assertNotNull(batch);
                try {
                    batch.upload(commands);
                    var members = batch.terrainCommands().batch();
                    assertEquals(2, members.memberCount());
                    assertEquals(batch.size(), members.commandCount());
                    assertEquals(0, members.member(0).firstCommand());
                    assertEquals(members.member(0).commandCount(), members.member(1).firstCommand());
                    for (int i = 0; i < members.memberCount(); i++) {
                        var member = members.member(i);
                        assertEquals(policy.range(member.section()), member.range());
                        assertEquals(-1, member.computeSlot());
                    }
                    batch.clear();
                    assertNull(batch.terrainCommands());
                } finally {
                    batch.delete(commands);
                }
            }
        }
    }

    @ParameterizedTest
    @EnumSource(value = MultiDrawMode.class, names = {"DIRECT", "INDIRECT", "INDIVIDUAL"})
    void actualBatchDispatchClosesTheObserverBeforeReportingSuccess(MultiDrawMode mode) {
        assumeTrue(MultiDrawModeResolver.resolve(mode) == mode);
        String old = System.setProperty("actinium.chunkMultiDrawMode", mode.id());
        try (var commands = RenderDevice.INSTANCE.createCommandList()) {
            var renderer = new ObservedRenderer(policy);
            try {
                var lists = prepareView();
                var camera = VIEW.getTransform();
                var matrices = new ChunkRenderMatrices(new Matrix4f(), new Matrix4f());
                renderer.render(matrices, commands, lists, SORTED, camera, camera);
                assertEquals(List.of("begin", "backend", "end", "batch", "submitted", "submitted"), policy.drawEvents);
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());

                policy.drawEvents.clear();
                policy.rejectDraw = second;
                renderer.render(matrices, commands, lists, SORTED, camera, camera);
                assertTrue(policy.drawEvents.isEmpty());

                policy.rejectDraw = null;
                renderer.interrupt = true;
                assertThrows(IllegalStateException.class, () -> renderer.render(matrices, commands, lists, SORTED, camera, camera));
                assertEquals(List.of("begin", "backend", "end"), policy.drawEvents);

                policy.drawEvents.clear();
                policy.epoch++;
                renderer.render(matrices, commands, lists, SORTED, camera, camera);
                assertTrue(policy.drawEvents.isEmpty());
            } finally {
                renderer.delete(commands);
            }
        } finally {
            restoreMode(old);
        }
    }

    @Test
    void visibleGeometryCanCoverSharedIndicesButNeverBypassTheFinalOwnershipCheck() {
        sections.solid = true;
        try (var commands = RenderDevice.INSTANCE.createCommandList()) {
            var renderer = new ObservedRenderer(policy);
            try {
                var lists = prepareView();
                var camera = VIEW.getTransform();
                var matrices = new ChunkRenderMatrices(new Matrix4f(), new Matrix4f());
                policy.acceptVisible = true;
                policy.skipDraws = true;
                renderer.render(matrices, commands, lists, SORTED, camera, camera);
                assertTrue(policy.drawEvents.isEmpty());
                renderer.render(matrices, commands, lists, SOLID, camera, camera);
                assertTrue(policy.drawEvents.contains("backend"));
                policy.drawEvents.clear();
                policy.duringBegin = () -> ++policy.epoch;
                renderer.render(matrices, commands, lists, SOLID, camera, camera);
                assertEquals(List.of("begin", "end"), policy.drawEvents);
                policy.drawEvents.clear();
                lists = sections.getRenderLists();
                policy.duringBegin = () -> first.getRegion().getStorage(SOLID).removeMeshes(first.getSectionIndex());
                renderer.render(matrices, commands, lists, SOLID, camera, camera);
                assertEquals(List.of("begin", "end"), policy.drawEvents);
            } finally {
                renderer.delete(commands);
            }
        }
    }

    @ParameterizedTest
    @EnumSource(value = MultiDrawMode.class, names = {"DIRECT", "INDIRECT", "INDIVIDUAL"})
    void anAllocationRemovedByAnAllowCallbackRejectsTheWholeBatch(MultiDrawMode mode) {
        assumeTrue(MultiDrawModeResolver.resolve(mode) == mode);
        String old = System.setProperty("actinium.chunkMultiDrawMode", mode.id());
        try (var commands = RenderDevice.INSTANCE.createCommandList()) {
            var renderer = new ObservedRenderer(policy);
            try {
                var lists = prepareView();
                var camera = VIEW.getTransform();
                var matrices = new ChunkRenderMatrices(new Matrix4f(), new Matrix4f());
                var storage = first.getRegion().getStorage(SORTED);
                policy.duringAllow = () -> storage.removeMeshes(first.getSectionIndex());
                renderer.render(matrices, commands, lists, SORTED, camera, camera);
                assertTrue(lists.terrainCurrent());
                assertNull(policy.range(first));
                assertNotNull(policy.range(second));
                assertTrue(policy.drawEvents.isEmpty());
            } finally {
                renderer.delete(commands);
            }
        } finally {
            restoreMode(old);
        }
    }

    @ParameterizedTest
    @EnumSource(value = MultiDrawMode.class, names = {"DIRECT", "INDIRECT", "INDIVIDUAL"})
    void beginDrawInvalidationClosesTheScopeWithoutSubmitting(MultiDrawMode mode) {
        assumeTrue(MultiDrawModeResolver.resolve(mode) == mode);
        String old = System.setProperty("actinium.chunkMultiDrawMode", mode.id());
        try (var commands = RenderDevice.INSTANCE.createCommandList()) {
            var renderer = new ObservedRenderer(policy);
            try {
                var lists = prepareView();
                var camera = VIEW.getTransform();
                policy.duringBegin = () -> policy.epoch++;
                renderer.render(new ChunkRenderMatrices(new Matrix4f(), new Matrix4f()), commands, lists, SORTED, camera, camera);
                assertEquals(List.of("begin", "end"), policy.drawEvents);
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                renderer.delete(commands);
            }
        } finally {
            restoreMode(old);
        }
    }

    @ParameterizedTest
    @EnumSource(value = Kind.class, names = {"DIRECT", "INDIRECT", "INDIVIDUAL"})
    void memberCallbackInvalidationStopsTheRemainingNativeCommands(Kind kind) {
        assumeTrue(BackendManager.RENDER_BACKEND.supportsDrawObservation());
        var mode = MultiDrawMode.valueOf(kind.name());
        assumeTrue(MultiDrawModeResolver.resolve(mode) == mode);
        String old = System.setProperty("actinium.chunkMultiDrawMode", mode.id());
        try (var commands = RenderDevice.INSTANCE.createCommandList()) {
            var renderer = new ObservedRenderer(policy);
            try {
                var lists = prepareView();
                var camera = VIEW.getTransform();
                policy.observe = kind;
                policy.duringMember = () -> policy.epoch++;
                renderer.render(new ChunkRenderMatrices(new Matrix4f(), new Matrix4f()), commands, lists, SORTED, camera, camera);
                assertEquals(List.of("begin", "backend", "open1", "close1", "end"), policy.drawEvents);
                assertNull(policy.borrowed);
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                renderer.delete(commands);
            }
        } finally {
            restoreMode(old);
        }
    }

    @Test
    void unloadingOneRendererKeepsTheOtherRenderersComputeSlotsAtTheSameCoordinates() {
        assumeTrue(GpuCulling.hardwareAvailability() == GpuCulling.Availability.AVAILABLE);
        var previousMode = GpuCulling.mode();
        String old = System.setProperty("actinium.chunkMultiDrawMode", MultiDrawMode.INDIRECT.id());
        GpuCulling.setMode(GpuCullingMode.COMPUTE);
        try (var commands = RenderDevice.INSTANCE.createCommandList()) {
            rebuild();
            var original = first.getRegion().getStorage(SORTED);
            int index = first.getSectionIndex();
            int originalSlot = original.getSlotCache()[index];
            var mirror = GpuCulling.sectionMeta();
            assertTrue(mirror.owns(original, index, originalSlot));
            var otherPolicy = new Policy();
            var other = new Sections(commands, new Draws(), otherPolicy);
            try {
                other.onSectionAdded(0, 0, 0);
                var peer = otherPolicy.access.section(0, 0, 0);
                otherPolicy.access.offer(peer);
                other.updateChunks(true);
                other.uploadChunks();
                var storage = peer.getRegion().getStorage(SORTED);
                int slot = storage.getSlotCache()[index];
                assertNotEquals(originalSlot, slot);
                assertTrue(mirror.owns(storage, index, slot));
                assertNull(policy.range(peer));
                assertNull(otherPolicy.range(first));
                GpuCulling.onWorldUnload();
            } finally {
                other.destroy();
            }
            assertTrue(mirror.owns(original, index, originalSlot));
            sections.sort(first);
            sections.uploadChunks();
            assertTrue(mirror.owns(original, index, originalSlot));
        } finally {
            GpuCulling.setMode(previousMode);
            restoreMode(old);
        }
    }

    @ParameterizedTest
    @EnumSource(value = Kind.class, names = {"DIRECT", "INDIRECT", "INDIVIDUAL", "ANIMATED"})
    void observesNativeMemberRangesAndRetiresCommandAccess(Kind kind) {
        assumeTrue(BackendManager.RENDER_BACKEND.supportsDrawObservation());
        var mode = kind == Kind.ANIMATED ? MultiDrawMode.DIRECT : MultiDrawMode.valueOf(kind.name());
        assumeTrue(MultiDrawModeResolver.resolve(mode) == mode);
        String old = System.setProperty("actinium.chunkMultiDrawMode", mode.id());
        var provider = ChunkAnimationProviderHolder.getProvider();
        try (var commands = RenderDevice.INSTANCE.createCommandList()) {
            var renderer = new ObservedRenderer(policy);
            try {
                var lists = prepareView();
                var camera = VIEW.getTransform();
                var matrices = new ChunkRenderMatrices(new Matrix4f(), new Matrix4f());
                if (kind == Kind.ANIMATED) {
                    ChunkAnimationProviderHolder.setProvider((section, offset) -> {
                        offset[1] = 1;
                        return true;
                    });
                }
                policy.observe = kind;
                renderer.render(matrices, commands, lists, SORTED, camera, camera);
                if (kind == Kind.ANIMATED) {
                    assertEquals(List.of("begin", "open0", "close0", "complete", "end", "batch", "submitted",
                        "begin", "open0", "close0", "complete", "end", "batch", "submitted"), policy.drawEvents);
                } else {
                    assertEquals(List.of("begin", "backend", "open1", "close1", "complete", "end", "batch",
                        "submitted", "submitted"), policy.drawEvents);
                    for (int fail = 0; fail < 2; fail++) {
                        policy.drawEvents.clear();
                        policy.failClose = fail;
                        assertSame(policy.failure, assertThrows(IllegalStateException.class,
                            () -> renderer.render(matrices, commands, lists, SORTED, camera, camera)));
                        assertEquals(fail == 0 ? List.of("begin", "backend", "open0", "close0", "end")
                            : List.of("begin", "backend", "open1", "close1", "end", "batch", "submitted", "submitted"),
                            policy.drawEvents);
                    }
                }
                assertThrows(IllegalStateException.class, () -> policy.borrowed.commandCount());
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                renderer.delete(commands);
            }
        } finally {
            ChunkAnimationProviderHolder.setProvider(provider);
            restoreMode(old);
        }
    }

    private static ByteBuffer copyCommands(TerrainDrawCommands commands) {
        int read = GL11.glGetInteger(GL31.GL_COPY_READ_BUFFER);
        int write = GL11.glGetInteger(GL31.GL_COPY_WRITE_BUFFER);
        int destination = GL15.glGenBuffers();
        int offset = TerrainDrawCommands.STRIDE;
        var bytes = BufferUtils.createByteBuffer(commands.commandCount() * TerrainDrawCommands.STRIDE);
        try {
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, destination);
            GL15.glBufferData(GL31.GL_COPY_WRITE_BUFFER, offset + bytes.remaining(), GL15.GL_STREAM_READ);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, write);
            commands.copyIndirectTo(destination, offset);
            assertEquals(read, GL11.glGetInteger(GL31.GL_COPY_READ_BUFFER));
            assertEquals(write, GL11.glGetInteger(GL31.GL_COPY_WRITE_BUFFER));
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, destination);
            GL15.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, offset, bytes);
            return bytes;
        } finally {
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, read);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, write);
            GL15.glDeleteBuffers(destination);
        }
    }

    @Test
    void computeDispatchChecksSlotOwnershipAndEpochBeforeOpeningTheObserver() {
        assumeTrue(GpuCulling.hardwareAvailability() == GpuCulling.Availability.AVAILABLE);
        var previousMode = GpuCulling.mode();
        String old = System.setProperty("actinium.chunkMultiDrawMode", MultiDrawMode.INDIRECT.id());
        GpuCulling.setMode(GpuCullingMode.COMPUTE);
        try (var commands = RenderDevice.INSTANCE.createCommandList()) {
            for (int x = -2; x < 0; x++) {
                sections.onSectionAdded(x, 0, 0);
                policy.access.offer(policy.access.section(x, 0, 0));
            }
            sections.water = first;
            var lists = prepareView();
            assertTrue(lists.hasPass(WATER));
            var region = first.getRegion();
            var other = policy.access.section(-1, 0, 0).getRegion();
            assertEquals(2, lists.getNumRegions());
            var camera = VIEW.getTransform();
            var matrices = new ChunkRenderMatrices(new Matrix4f(), new Matrix4f(), true);
            var renderer = new ObservedRenderer(policy);
            var culler = new GpuTerrainCuller(GpuCulling.culler(), GpuCulling.sectionMeta());
            try {
                // Let the renderer create and cache the real VAO and the program for this pass.
                policy.skipDraws = true;
                renderer.render(matrices, commands, lists, SORTED, camera, camera);
                policy.skipDraws = false;
                policy.compute = true;
                var tessellation = region.getResources().getTessellation(SORTED.tessellationKey());
                assertNotNull(tessellation);
                TerrainBatch.Member previous = null;
                for (int frame = 0; frame < 2; frame++) {
                    if (frame == 1 && BackendManager.RENDER_BACKEND.supportsDrawObservation()) policy.observe = Kind.COMPUTE;
                    culler.prepareAllPasses(matrices, lists, camera, camera, false);
                    culler.beginRenderPass(matrices, lists, SORTED, camera, camera, false);
                    try {
                        assertTrue(culler.isComputeActiveThisPass());
                        renderer.begin(SORTED);
                        try {
                            var otherBatch = culler.batchForRegion(other);
                            assertNotNull(otherBatch);
                            otherBatch.execute(commands, other.getResources().getTessellation(SORTED.tessellationKey()),
                                GlPrimitiveType.TRIANGLES);
                            var batch = culler.batchForRegion(region);
                            assertNotNull(batch);
                            batch.execute(commands, tessellation, GlPrimitiveType.TRIANGLES);
                            assertEquals(policy.observe == null ? List.of("begin", "end", "batch", "begin", "end", "batch")
                                : List.of("begin", "complete", "end", "batch", "begin", "complete", "end", "batch"),
                                policy.drawEvents);
                            assertNotNull(policy.lastComputeMember);
                            if (frame != 0) assertSame(previous, policy.lastComputeMember);
                            previous = policy.lastComputeMember;
                            assertEquals(List.of(0, 2), policy.computeBases.stream().sorted().toList());
                            policy.computeBases.clear();
                            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
                            policy.drawEvents.clear();
                            if (frame == 0) {
                                policy.rejectDraw = first;
                            } else {
                                GpuCulling.sectionMeta().removeOwned(region.getStorage(SORTED), first.getSectionIndex());
                            }
                            batch.execute(commands, tessellation, GlPrimitiveType.TRIANGLES);
                            assertTrue(policy.drawEvents.isEmpty());
                            policy.rejectDraw = null;
                            if (frame == 0) {
                                policy.epoch++;
                                batch.execute(commands, tessellation, GlPrimitiveType.TRIANGLES);
                                assertTrue(policy.drawEvents.isEmpty());
                                lists = sections.getRenderLists();
                            }
                        } finally {
                            renderer.end(SORTED);
                        }
                    } finally {
                        culler.endPass();
                    }
                    if (frame == 0) {
                        // A second sorted pass walks its own list after the epoch changed.
                        culler.beginRenderPass(matrices, lists, WATER, camera, camera, false);
                        try {
                            assertTrue(culler.isComputeActiveThisPass());
                            assertNotNull(culler.batchForRegion(region));
                        } finally {
                            culler.endPass();
                        }
                    }
                }
                culler.prepareAllPasses(matrices, lists, camera, camera, false);
                assertFalse(culler.isComputeActiveThisPass());
            } finally {
                culler.delete();
                renderer.delete(commands);
            }
        } finally {
            GpuCulling.setMode(previousMode);
            restoreMode(old);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aMirrorChangeBeforeDispatchOrInsideDrawVetoRejectsTheCommands(boolean insideVeto) {
        assumeTrue(GpuCulling.hardwareAvailability() == GpuCulling.Availability.AVAILABLE);
        var previousMode = GpuCulling.mode();
        String old = System.setProperty("actinium.chunkMultiDrawMode", MultiDrawMode.INDIRECT.id());
        GpuCulling.setMode(GpuCullingMode.COMPUTE);
        try (var commands = RenderDevice.INSTANCE.createCommandList()) {
            var lists = prepareView();
            var region = first.getRegion();
            var storage = region.getStorage(SORTED);
            var mirror = GpuCulling.sectionMeta();
            var camera = VIEW.getTransform();
            var matrices = new ChunkRenderMatrices(new Matrix4f(), new Matrix4f(), true);
            var renderer = new ObservedRenderer(policy);
            var culler = new GpuTerrainCuller(GpuCulling.culler(), mirror);
            try {
                policy.skipDraws = true;
                renderer.render(matrices, commands, lists, SORTED, camera, camera);
                policy.skipDraws = false;
                policy.compute = true;
                var tessellation = region.getResources().getTessellation(SORTED.tessellationKey());
                assertNotNull(tessellation);
                if (insideVeto) culler.prepareAllPasses(matrices, lists, camera, camera, false);
                culler.beginRenderPass(matrices, lists, SORTED, camera, camera, false);
                try {
                    assertTrue(culler.isComputeActiveThisPass());
                    var batch = culler.batchForRegion(region);
                    assertNotNull(batch);
                    Runnable remove = () -> mirror.removeOwned(storage, first.getSectionIndex());
                    if (insideVeto) policy.duringAllow = remove;
                    else remove.run();
                    renderer.begin(SORTED);
                    try {
                        batch.execute(commands, tessellation, GlPrimitiveType.TRIANGLES);
                    } finally {
                        renderer.end(SORTED);
                    }
                    if (!insideVeto) assertFalse(culler.isComputeActiveThisPass());
                    assertNull(policy.duringAllow);
                    assertTrue(policy.drawEvents.isEmpty());
                    assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
                } finally {
                    culler.endPass();
                }
            } finally {
                culler.delete();
                renderer.delete(commands);
            }
        } finally {
            GpuCulling.setMode(previousMode);
            restoreMode(old);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void pendingArenaRelocationRejectsCommandsUntilTheNextUploadRebasesThem(boolean compute) {
        if (compute) assumeTrue(GpuCulling.hardwareAvailability() == GpuCulling.Availability.AVAILABLE);
        var previousMode = GpuCulling.mode();
        var mode = compute ? MultiDrawMode.INDIRECT : MultiDrawMode.DIRECT;
        String old = System.setProperty("actinium.chunkMultiDrawMode", mode.id());
        GpuCulling.setMode(compute ? GpuCullingMode.COMPUTE : GpuCullingMode.CPU_ONLY);
        try (var commands = RenderDevice.INSTANCE.createCommandList()) {
            var lists = prepareView();
            var region = first.getRegion();
            var indices = region.getResources().getIndexArena();
            var camera = VIEW.getTransform();
            var matrices = new ChunkRenderMatrices(new Matrix4f(), new Matrix4f(), true);
            var renderer = new ObservedRenderer(policy);
            var culler = compute ? new GpuTerrainCuller(GpuCulling.culler(), GpuCulling.sectionMeta()) : null;
            try {
                policy.skipDraws = true;
                renderer.render(matrices, commands, lists, SORTED, camera, camera);
                policy.skipDraws = false;
                policy.compute = compute;
                if (compute) culler.beginRenderPass(matrices, lists, SORTED, camera, camera, false);
                indices.ensureCapacity(commands, indices.getDeviceAllocatedMemory() / Integer.BYTES + 1);
                assertTrue(region.pendingTerrainRebase());
                if (compute) {
                    assertTrue(culler.isComputeActiveThisPass());
                    var batch = culler.batchForRegion(region);
                    assertNotNull(batch);
                    renderer.begin(SORTED);
                    try {
                        batch.execute(commands, region.getResources().getTessellation(SORTED.tessellationKey()), GlPrimitiveType.TRIANGLES);
                    } finally {
                        renderer.end(SORTED);
                        culler.endPass();
                    }
                    assertFalse(culler.isComputeActiveThisPass());
                } else {
                    renderer.render(matrices, commands, lists, SORTED, camera, camera);
                }
                assertTrue(policy.drawEvents.isEmpty());

                sections.sort(first);
                sections.uploadChunks();
                assertFalse(region.pendingTerrainRebase());
                lists = sections.getRenderLists();
                if (compute) {
                    policy.skipDraws = true;
                    renderer.render(matrices, commands, lists, SORTED, camera, camera);
                    policy.skipDraws = false;
                    culler.prepareAllPasses(matrices, lists, camera, camera, false);
                    culler.beginRenderPass(matrices, lists, SORTED, camera, camera, false);
                    var batch = culler.batchForRegion(region);
                    assertNotNull(batch);
                    renderer.begin(SORTED);
                    try {
                        batch.execute(commands, region.getResources().getTessellation(SORTED.tessellationKey()), GlPrimitiveType.TRIANGLES);
                    } finally {
                        renderer.end(SORTED);
                        culler.endPass();
                    }
                    assertEquals(List.of("begin", "end", "batch"), policy.drawEvents);
                } else {
                    renderer.render(matrices, commands, lists, SORTED, camera, camera);
                    assertEquals(List.of("begin", "backend", "end", "batch", "submitted", "submitted"), policy.drawEvents);
                }
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                if (culler != null) culler.delete();
                renderer.delete(commands);
            }
        } finally {
            GpuCulling.setMode(previousMode);
            restoreMode(old);
        }
    }

    @Test
    void repeatedMaterialDrawRetainsThePreparedOffsetOnlyForTheSameView() {
        assumeTrue(GpuCulling.hardwareAvailability() == GpuCulling.Availability.AVAILABLE);
        var previousMode = GpuCulling.mode();
        String old = System.setProperty("actinium.chunkMultiDrawMode", MultiDrawMode.INDIRECT.id());
        GpuCulling.setMode(GpuCullingMode.COMPUTE);
        try (var commands = RenderDevice.INSTANCE.createCommandList()) {
            sections.water = first;
            var lists = prepareView();
            var region = first.getRegion();
            var camera = VIEW.getTransform();
            var matrices = new ChunkRenderMatrices(new Matrix4f(), new Matrix4f(), true);
            var renderer = new ObservedRenderer(policy);
            var culler = new GpuTerrainCuller(GpuCulling.culler(), GpuCulling.sectionMeta());
            try {
                policy.skipDraws = true;
                renderer.render(matrices, commands, lists, WATER, camera, camera);
                policy.skipDraws = false;
                policy.compute = true;
                var tessellation = region.getResources().getTessellation(WATER.tessellationKey());
                assertNotNull(tessellation);
                culler.prepareAllPasses(matrices, lists, camera, camera, false);
                for (int i = 0; i < 4; ++i) {
                    if (i == 2) culler.prepareAllPasses(matrices, lists, camera, camera, false);
                    var draw = i == 3
                        ? new ChunkRenderMatrices(new Matrix4f().scale(0.5f), new Matrix4f(), true) : matrices;
                    culler.beginRenderPass(draw, lists, WATER, camera, camera, false);
                    try {
                        renderer.begin(WATER);
                        try {
                            var batch = culler.batchForRegion(region);
                            assertNotNull(batch);
                            batch.execute(commands, tessellation, GlPrimitiveType.TRIANGLES);
                        } finally {
                            renderer.end(WATER);
                        }
                    } finally {
                        culler.endPass();
                    }
                }
                // The translucent pass precedes water in the shared buffer. A new
                // projection requires an independent walk, whose write offset is zero.
                assertEquals(List.of(2, 2, 2, 0), policy.computeBases);
                assertEquals(List.of("begin", "end", "batch", "begin", "end", "batch",
                                     "begin", "end", "batch", "begin", "end", "batch"), policy.drawEvents);
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                culler.delete();
                renderer.delete(commands);
            }
        } finally {
            GpuCulling.setMode(previousMode);
            restoreMode(old);
        }
    }

    private static void restoreMode(String previous) {
        if (previous == null) System.clearProperty("actinium.chunkMultiDrawMode");
        else System.setProperty("actinium.chunkMultiDrawMode", previous);
    }

    private SortedRenderLists prepareView() {
        rebuild();
        sections.beginTerrainView(VIEW, 1, true, false, false);
        sections.update(VIEW, 1, false);
        sections.endTerrainSetup(false);
        return sections.getRenderLists();
    }

    private void rebuild() {
        for (var section : List.of(first, second)) {
            policy.access.rebuild(section, false);
            policy.access.offer(section);
        }
        sections.updateChunks(true);
        sections.uploadChunks();
    }

    private static final class Policy implements TerrainPipeline {
        final List<RenderSection> published = new ArrayList<>();
        final List<TerrainRange> withdrawn = new ArrayList<>();
        final List<TerrainWork.Outcome> outcomes = new ArrayList<>();
        final List<String> drawEvents = new ArrayList<>();
        final List<String> rebuildEvents = new ArrayList<>();
        final List<Integer> computeBases = new ArrayList<>();
        TerrainBatch.Member lastComputeMember;
        final IllegalStateException failure = new IllegalStateException("publication interrupted");
        RuntimeException recoverable;
        TerrainAccess access;
        RenderSection waiting;
        RenderSection deferred;
        RenderSection veto;
        RenderSection fail;
        RenderSection failAdmission;
        Runnable duringPublication;
        Runnable duringAllow;
        boolean acceptVisible;
        Runnable duringBegin;
        Runnable duringMember;
        RenderSection rejectDraw;
        Kind observe;
        int failClose = -1;
        TerrainDrawCommands borrowed;
        long epoch;
        boolean compute;
        boolean skipDraws;
        boolean wakeImmediately;
        boolean rebuildNeeded = true;
        int admissions;

        TerrainRange range(RenderSection section) {
            return access.range(section, SORTED);
        }

        @Override public boolean deferEmpty(RenderSection section) { return true; }
        @Override public boolean needsRebuild(RenderSection section, boolean important) {
            rebuildEvents.add("needs:" + section.getChunkX() + ":" + important);
            return rebuildNeeded;
        }
        @Override public void dirty(RenderSection section, boolean important, boolean renderOnly) {
            rebuildEvents.add("dirty:" + section.getChunkX() + ":" + important + ":" + renderOnly);
        }
        @Override public long viewEpoch() { return epoch; }

        @Override
        public boolean acceptsVisibleGeometry(TerrainView view, TerrainRenderPass pass) {
            return acceptVisible;
        }

        @Override
        public boolean allowDraw(TerrainView view, RenderSection section, TerrainRenderPass pass, TerrainRange range) {
            if (duringAllow != null) {
                var action = duringAllow;
                duringAllow = null;
                if (compute) assertFalse(Thread.holdsLock(GpuCulling.sectionMeta()));
                action.run();
            }
            return !skipDraws && section != rejectDraw;
        }

        @Override
        public TerrainScope beginDraw(TerrainView view, TerrainRenderPass pass, TerrainBatch batch) {
            assertEquals(observe == Kind.ANIMATED || pass == WATER ? 1 : 2, batch.memberCount());
            for (int i = 0; i < batch.memberCount(); i++) {
                var member = batch.member(i);
                assertEquals(access.range(member.section(), pass), member.range());
                assertEquals(compute, member.computeSlot() >= 0);
                assertEquals(i, member.firstCommand());
            }
            drawEvents.add("begin");
            if (duringBegin != null) {
                var action = duringBegin;
                duringBegin = null;
                action.run();
            }
            if (observe != null) return new TerrainDrawObserver() {
                @Override public boolean observe(int index, TerrainBatch.Member member) {
                    assertSame(batch.member(index), member);
                    return Policy.this.observe != Kind.COMPUTE
                        && index == (failClose < 0 ? batch.memberCount() - 1 : failClose);
                }

                @Override public TerrainScope beginMember(int index, TerrainBatch.Member member) {
                    drawEvents.add("open" + index);
                    if (duringMember != null) {
                        var action = duringMember;
                        duringMember = null;
                        action.run();
                    }
                    return () -> {
                        drawEvents.add("close" + index);
                        if (failClose == index) throw failure;
                    };
                }

                @Override public void complete(TerrainDrawCommands commands) {
                    borrowed = commands;
                    assertEquals(Policy.this.observe, commands.kind());
                    assertEquals(batch.commandCount(), commands.commandCount());
                    if (commands.kind() == Kind.COMPUTE) {
                        var copy = copyCommands(commands);
                        var actual = BufferUtils.createByteBuffer(copy.remaining());
                        GL15.glGetBufferSubData(GL40.GL_DRAW_INDIRECT_BUFFER,
                            (long) batch.commandBase() * TerrainDrawCommands.STRIDE, actual);
                        assertEquals(actual, copy);
                    } else {
                        var bytes = commands.kind() == Kind.INDIRECT ? copyCommands(commands) : null;
                        for (int i = 0; i < batch.memberCount(); i++) {
                            var range = batch.member(i).range();
                            var command = bytes == null ? commands.directCommand(i)
                                : new TerrainDrawCommands.Command(bytes.getInt(), bytes.getInt(), bytes.getInt(),
                                    bytes.getInt(), bytes.getInt());
                            assertEquals(range.baseVertex(), command.baseVertex());
                            assertEquals(range.firstIndex(), command.firstIndex());
                            assertEquals(range.indexCount(), command.count());
                            assertTrue(command.instanceCount() > 0);
                        }
                    }
                    drawEvents.add("complete");
                }

                @Override public void unsupported() { throw new AssertionError("OpenGL observer unavailable"); }
                @Override public void close() { drawEvents.add("end"); }
            };
            return () -> drawEvents.add("end");
        }

        @Override
        public void submitted(TerrainView view, TerrainRenderPass pass, TerrainBatch batch) {
            assertEquals("end", drawEvents.get(drawEvents.size() - 1));
            assertEquals(observe == Kind.ANIMATED || pass == WATER ? 1 : 2, batch.commandCount());
            assertEquals(batch.commandCount(), batch.memberCount());
            assertEquals(compute, batch.member(0).computeSlot() >= 0);
            if (compute) {
                computeBases.add(batch.commandBase());
                lastComputeMember = batch.member(0);
            } else assertEquals(0, batch.commandBase());
            drawEvents.add("batch");
            if (!compute) TerrainPipeline.super.submitted(view, pass, batch);
        }

        @Override
        public void submitted(TerrainView view, RenderSection section, TerrainRenderPass pass, TerrainRange range,
                              int firstCommand, int commandCount) {
            drawEvents.add("submitted");
        }

        @Override public boolean sortForView(TerrainView view, TerrainRenderPass pass, CameraTransform camera) {
            return true;
        }

        @Override
        public TerrainOrder order(TerrainOrder.Stage stage, boolean blocking) {
            return stage == TerrainOrder.Stage.UPLOAD ? (section, type, work, priority, sequence) -> section.getChunkX() : null;
        }

        @Override
        public TerrainWork admit(RenderSection section, ChunkUpdateType type, int frame, double x, double y, double z) {
            admissions++;
            if (section == failAdmission) throw failure;
            if (section == deferred) return TerrainWork.DEFER;
            if (section == waiting) {
                if (wakeImmediately) access.wake(section);
                return TerrainWork.WAIT;
            }
            return new TerrainWork() {
                @Override public boolean recover(Throwable cause) { return cause == recoverable; }
                @Override public boolean validateUpload(ChunkTaskOutput output) { return section != veto; }
                @Override public void published(ChunkTaskOutput output) {
                    Policy.this.published.add(section);
                    if (duringPublication != null) {
                        var action = duringPublication;
                        duringPublication = null;
                        action.run();
                    }
                    if (section == fail) throw failure;
                }
                @Override public void withdrawn(ChunkTaskOutput output) { Policy.this.withdrawn.add(range(section)); }
                @Override public void finished(Outcome outcome, Throwable cause) { outcomes.add(outcome); }
            };
        }
    }

    /** Exercise the production assembly, validation and draw paths with an offscreen, texture-free program. */
    private static final class ObservedRenderer extends DefaultChunkRenderer {
        private final Policy policy;
        private boolean interrupt;

        ObservedRenderer(Policy policy) {
            super(RenderDevice.INSTANCE, PASSES, null);
            this.policy = policy;
        }

        @Override protected List<ChunkShaderComponent.Factory<?>> getShaderComponents() { return List.of(); }
        @Override protected void configureShaderInterface(ChunkShaderInterface shader) {}

        @Override
        protected GlProgram<ChunkShaderInterface> createShader(String path, ChunkShaderOptions options) {
            var vertex = new GlShader(ShaderType.VERTEX, "terrain_observer.vsh",
                "#version 330 core\nvoid main() { gl_Position = vec4(2.0, 2.0, 2.0, 1.0); }");
            try {
                var fragment = new GlShader(ShaderType.FRAGMENT, "terrain_observer.fsh",
                    "#version 330 core\nout vec4 color;\nvoid main() { color = vec4(1.0); }");
                try {
                    return GlProgram.builder("terrain_observer").attachShader(vertex).attachShader(fragment)
                        .link(context -> new ChunkShaderInterface() {
                            @Override public void setupState(TerrainRenderPass pass) {}
                            @Override public GlPrimitiveType getPrimitiveType() { return GlPrimitiveType.TRIANGLES; }
                            @Override public void setProjectionMatrix(Matrix4fc matrix) {}
                            @Override public void setModelViewMatrix(Matrix4fc matrix) {}
                            @Override public void setRegionOffset(float x, float y, float z) {}
                            @Override public void setTextureSlot(ChunkShaderTextureSlot slot, int value) {}
                        });
                } finally {
                    fragment.delete();
                }
            } finally {
                vertex.delete();
            }
        }

        @Override
        protected void executeBatch(CommandList commands, MultiDrawBatch batch, GlTessellation tessellation,
                                    GlPrimitiveType primitive) {
            policy.drawEvents.add("backend");
            if (interrupt) throw new IllegalStateException("backend rejected the draw");
            super.executeBatch(commands, batch, tessellation, primitive);
        }
    }

    private static final class Sections extends RenderSectionManager {
        private final List<String> rebuildEvents;
        private boolean empty;
        private boolean solid;
        private RenderSection water;
        private RenderSection invalidRange;
        private Runnable prepareNext;

        Sections(CommandList commands, Draws draws, Policy policy) {
            super(PASSES, () -> new ChunkBuildContext(PASSES), (device, passes) -> draws, 4, commands, 0, 1, -1, false);
            rebuildEvents = policy == null ? new ArrayList<>() : policy.rebuildEvents;
            if (policy != null) {
                openTerrainPipeline(access -> {
                    policy.access = access;
                    return policy;
                });
            }
        }

        @Override protected AsyncOcclusionMode getAsyncOcclusionMode() { return AsyncOcclusionMode.NONE; }
        @Override protected boolean useFogOcclusion() { return false; }
        @Override protected boolean useRasterOcclusionCulling() { return false; }
        @Override protected boolean shouldUseOcclusionCulling(Viewport viewport, boolean spectator) { return false; }
        @Override public FogService getFogService() { throw new AssertionError("Fog is disabled"); }
        @Override protected boolean isSectionVisuallyEmpty(int x, int y, int z) { return true; }
        @Override protected void invalidateCachedSectionData(int x, int y, int z) {
            rebuildEvents.add("invalidate:" + x);
        }

        @Override
        protected void prepareSectionInfo(BuiltRenderSectionData info) {
            if (prepareNext != null) {
                var action = prepareNext;
                prepareNext = null;
                action.run();
            }
        }

        void sort(RenderSection section) {
            section.setPendingUpdate(ChunkUpdateType.SORT);
            renderListManager.getRebuildLists().byUpdateType().get(ChunkUpdateType.SORT).enqueue(section);
            updateChunks(true);
        }

        @Override
        protected ChunkBuilderTask<ChunkBuildOutput> createRebuildTask(RenderSection section, int frame) {
            if (empty) return null;
            return new ChunkBuilderTask<>() {
                @Override
                public ChunkBuildOutput execute(ChunkBuildContext context, CancellationToken token) {
                    var sort = new SortState.Dynamic(new float[]{1, 1, 1, 12, 12, 12});
                    var primitive = SORTED.primitiveType();
                    var indices = new NativeBuffer(primitive.getIndexBufferSize(sort.quadCount()));
                    primitive.generateSortedIndexBuffer(indices.getDirectBuffer(), sort.quadCount(), sort, 0, 0, 0);
                    var vertices = new NativeBuffer(sort.quadCount() * SORTED.bytesPerPrimitive());
                    var ranges = Map.of(ModelQuadFacing.UNASSIGNED,
                        new VertexRange(0, sort.quadCount() * primitive.getVerticesPerPrimitive()));
                    var meshes = new Reference2ReferenceOpenHashMap<TerrainRenderPass, BuiltSectionMeshParts>();
                    meshes.put(SORTED, new BuiltSectionMeshParts(vertices, indices, sort, ranges));
                    if (section == water) {
                        var waterSort = new SortState.Dynamic(new float[]{2, 4, 6});
                        var waterIndices = new NativeBuffer(primitive.getIndexBufferSize(waterSort.quadCount()));
                        primitive.generateSortedIndexBuffer(waterIndices.getDirectBuffer(), waterSort.quadCount(),
                            waterSort, 0, 0, 0);
                        var interval = new VertexRange(0, primitive.getVerticesPerPrimitive());
                        meshes.put(WATER, new BuiltSectionMeshParts(new NativeBuffer(WATER.bytesPerPrimitive()),
                            waterIndices, waterSort, Map.of(ModelQuadFacing.UNASSIGNED, interval)));
                    }
                    if (solid) {
                        var interval = new VertexRange(section == invalidRange ? 1 : 0, primitive.getVerticesPerPrimitive());
                        meshes.put(SOLID, new BuiltSectionMeshParts(new NativeBuffer(SOLID.bytesPerPrimitive()),
                            null, null, Map.of(ModelQuadFacing.UNASSIGNED, interval)));
                    }
                    var info = new BuiltRenderSectionData();
                    info.visibilityData = VisibilityEncoding.EVERYTHING;
                    info.hasBlockGeometry = true;
                    return new ChunkBuildOutput(section, info, meshes, frame);
                }
            };
        }
    }

    private static final class Draws implements ChunkRenderer {
        private SortedRenderLists lists;
        private TerrainRange range;
        private TerrainRenderPass alsoObserve;
        private TerrainRange otherRange;
        private boolean interrupt;

        @Override
        public void render(ChunkRenderMatrices matrices, CommandList commands, ChunkRenderListIterable renderLists,
                           TerrainRenderPass pass, CameraTransform occlusionCamera, CameraTransform camera) {
            lists = (SortedRenderLists) renderLists;
            var region = lists.getRegion(0).getRegion();
            var owner = region.getSection(LocalSectionIndex.pack(0, 0, 0));
            range = region.getStorage(pass).terrainRange(owner);
            if (alsoObserve != null) otherRange = region.getStorage(alsoObserve).terrainRange(owner);
            if (interrupt) throw new IllegalStateException("interrupted draw");
        }

        @Override public void delete(CommandList commands) { lists = null; }
        @Override public RenderPassConfiguration<?> getRenderPassConfiguration() { return PASSES; }
    }
}
