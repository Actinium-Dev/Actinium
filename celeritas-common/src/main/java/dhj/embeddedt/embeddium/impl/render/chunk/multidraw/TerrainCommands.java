package dhj.embeddedt.embeddium.impl.render.chunk.multidraw;

import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainBatch;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainBatch.Member;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainDrawCommands.Kind;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainDrawObserver;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainRange;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import dhj.embeddedt.embeddium.impl.gl.arena.GlBufferArena;
import dhj.embeddedt.embeddium.impl.gl.tessellation.GlTessellation;
import dhj.embeddedt.embeddium.impl.render.chunk.data.SectionRenderDataStorage;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderList;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.SortedRenderLists;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.culling.SectionMetaBuffer;
import dhj.embeddedt.embeddium.impl.render.viewport.CameraTransform;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.jetbrains.annotations.Nullable;

/** Identifies the allocations read by an assembled batch, including indirect commands after CPU storage is freed. */
public final class TerrainCommands implements TerrainScope {
    private final SectionRenderDataStorage storage;
    private int commandBase;
    private final ObjectArrayList<Member> members = new ObjectArrayList<>();
    private final TerrainBatch batch = new TerrainBatch() {
        @Override public int memberCount() { return recorded; }
        @Override public Member member(int index) { return members.get(index); }
        @Override public int commandBase() { return commandBase; }
        @Override public int commandCount() { return size; }
    };
    private int recorded;
    private int size;
    private boolean invalid;
    private long drawRevision;
    private boolean completeWalk;
    private boolean previousWalkComplete;
    private boolean replayable;
    private int[] computed;
    private byte[] stagedSections;
    private long stagedWalk;
    private int stagedEntry, stagedBase, stagedCount, stagedMaximum, stagedMask;
    private CameraTransform stagedCamera;
    private SortedRenderLists drawing;
    private TerrainRenderPass drawPass;
    private TerrainSubmission observation;
    private boolean submitted;
    private boolean checking;
    private boolean validated;
    private SortedRenderLists checkedLists;
    private ChunkRenderList checkedList;
    private TerrainRenderPass checkedPass;
    private RenderRegion.GeometryPage checkedPage;
    private GlTessellation checkedTessellation;
    private SectionMetaBuffer checkedMirror;
    private Object matchedSelection;
    private RenderRegion.GeometryPage matchedPage;
    private SectionMetaBuffer matchedMirror;
    private GlBufferArena matchedIndexArena;
    private int checkedVertexBuffer, checkedIndexBuffer, checkedRegionRevision;
    private long checkedStorageRevision, checkedMirrorRevision, checkedGlobalMirrorRevision;
    private @Nullable SectionMetaBuffer slotsMirror;
    private int @Nullable [] matchedPublishedSlots;
    private long matchedSlotsRevision, matchedSlotsGlobalRevision;

    public TerrainCommands(SectionRenderDataStorage storage, int commandBase) {
        this.storage = storage;
        this.commandBase = commandBase;
        this.drawRevision = storage.drawRevision();
    }

    /** Reuse unchanged members of the previous compute walk, including their immutable allocation snapshots. */
    public boolean restart(SectionRenderDataStorage storage, int commandBase) {
        if (this.storage != storage || drawing != null || checking) return false;
        clearValidation();
        long revision = storage.drawRevision();
        this.previousWalkComplete = completeWalk;
        this.replayable = previousWalkComplete && drawRevision == revision;
        if (!replayable) forgetValidation();
        this.completeWalk = false;
        this.drawRevision = revision;
        this.commandBase = commandBase;
        this.recorded = 0;
        this.size = 0;
        this.invalid = false;
        return true;
    }

    /** A shorter walk must release the owners that left the view. */
    public boolean finishRecording(int commandCount) {
        if (recorded < members.size()) {
            forgetValidation();
            members.removeElements(recorded, members.size());
        }
        this.completeWalk = !invalid && size == commandCount && storage.drawRevision() == drawRevision;
        if (!completeWalk) forgetValidation();
        return completeWalk;
    }

    /** The compute staging walk encodes the metadata offsets in use before the actual dispatch. */
    public boolean computeCurrent(TerrainRenderPass pass) {
        var region = storage.getRegion();
        return !invalid && completeWalk && region != null && region.getStorage(pass) == storage
            && !region.pendingTerrainRebase() && storage.drawRevision() == drawRevision;
    }

    /** The staging buffer is written in increasing entry order. Only the preceding walk's untouched suffix survives. */
    public boolean reuseStaging(long walk, int entry, ChunkRenderList list, int mask, @Nullable CameraTransform camera) {
        if (!replayable || stagedSections == null || stagedWalk + 1 != walk || entry != stagedEntry
                || commandBase != stagedBase || mask != stagedMask || !list.matchesGeometry(stagedSections)) return false;
        if (mask == BatchAssembler.MASK_NOT_UNIFORM && (camera.intX != stagedCamera.intX
                || camera.intY != stagedCamera.intY || camera.intZ != stagedCamera.intZ)) return false;
        stagedWalk = walk;
        recorded = members.size();
        size = stagedCount;
        return true;
    }

    /** Preserve the order independently of the visibility search's mutable list pool. */
    public void staged(long walk, int entry, ChunkRenderList list, int mask, @Nullable CameraTransform camera, int maximum) {
        if (!completeWalk) throw new IllegalStateException("Incomplete terrain staging range");
        if (stagedSections == null || !list.matchesGeometry(stagedSections)) stagedSections = list.copyGeometry();
        stagedWalk = walk;
        stagedEntry = entry;
        stagedBase = commandBase;
        stagedCount = size;
        stagedMaximum = maximum;
        stagedMask = mask;
        stagedCamera = mask == BatchAssembler.MASK_NOT_UNIFORM ? camera : null;
    }

    public int stagedMaximum() {
        return stagedMaximum;
    }

    /**
     * Reuse the CPU layout of a member at the same position. The current frame still emits a visible entry,
     * checks the mirror before dispatch and validates the actual allocation and view at draw time.
     */
    public @Nullable Member replay(int index, int first, int slot, int faces) {
        if (!previousWalkComplete || computed == null || recorded >= members.size() || computed[index] != faces || first != size) return null;
        var old = members.get(recorded);
        if (old.section().getSectionIndex() != index || old.computeSlot() != slot || old.firstCommand() != first) return null;
        // Changing another row invalidates whole-region staging but leaves this row's verified range intact.
        if (!replayable && storage.terrainRange(old.section()) != old.range()) return null;
        recorded++;
        size += old.commandCount();
        return old;
    }

    public void remember(int index, int faces, int maxElements) {
        if (computed == null) computed = new int[RenderRegion.REGION_SIZE * 2];
        computed[index] = faces;
        computed[index + RenderRegion.REGION_SIZE] = maxElements;
    }

    public int maximumElements(int index) {
        return computed[index + RenderRegion.REGION_SIZE];
    }

    /** The borrowed view cannot be cast back to the mutable recorder. */
    public TerrainBatch batch() { return batch; }

    /** A compute slot is recorded only for commands generated by the section mirror. */
    public @Nullable TerrainRange record(int index, int first, int count, int computeSlot) {
        var row = storage.terrainDrawRow(index);
        var range = row == null ? null : storage.terrainRange(row.owner());
        if (range == null || first != size || count <= 0) {
            invalidate();
            return null;
        }
        if (recorded == members.size()) {
            forgetValidation();
            members.add(new Member(row.owner(), range, first, count, computeSlot));
        } else {
            var old = members.get(recorded);
            if (old.section() != row.owner() || old.range() != range || old.firstCommand() != first
                || old.commandCount() != count || old.computeSlot() != computeSlot) {
                forgetValidation();
                members.set(recorded, new Member(row.owner(), range, first, count, computeSlot));
            }
        }
        recorded++;
        size += count;
        return range;
    }

    /** Verify the actual encoded commands while their CPU memory is still available. */
    public void check(TerrainRange range, int base, int count, long pointer) {
        var primitive = storage.getPrimitiveType();
        int elements = primitive.getIndexBufferElementsPerPrimitive();
        int stride = primitive.getVerticesPerPrimitive();
        long offset = (long) base - range.baseVertex();
        long vertices = (long) (count / elements) * stride;
        if (offset < 0 || offset % stride != 0 || count <= 0 || count % elements != 0
            || (long) base + vertices > (long) range.baseVertex() + range.vertexCount()
            || (pointer & 3) != 0 || pointer < 0
            || (range.indexCount() == 0 ? pointer != 0
                : pointer / Integer.BYTES != range.firstIndex() + offset / stride * elements
                    || pointer / Integer.BYTES + count > (long) range.firstIndex() + range.indexCount())) {
            invalid = true;
        }
    }

    /** No member of a shared batch may be submitted if one of its captured identities is no longer current. */
    public boolean allow(SortedRenderLists lists, ChunkRenderList list, TerrainRenderPass pass,
                         RenderRegion.GeometryPage page, GlTessellation tessellation, int commandCount) {
        return allow(lists, list, pass, page, tessellation, commandCount, null);
    }

    /** Check compute slots against the mirror that produced this dispatch. */
    public boolean allow(SortedRenderLists lists, ChunkRenderList list, TerrainRenderPass pass,
                         RenderRegion.GeometryPage page, GlTessellation tessellation, int commandCount,
                         @Nullable SectionMetaBuffer mirror) {
        var pipeline = lists.terrainPipeline();
        var view = lists.terrainView();
        if (checking || drawing != null) return false;
        clearValidation();
        if (invalid || size == 0 || recorded != members.size() || commandCount != size || pipeline == null || view == null) return false;
        checkedLists = lists;
        checkedList = list;
        checkedPass = pass;
        checkedPage = page;
        checkedTessellation = tessellation;
        checkedMirror = mirror;
        boolean accepted = false;
        checking = true;
        try {
            if (!validateCurrent()) return false;
            if (view.primary() && !view.shadow() && !view.portal() && !pass.isSorted()
                    && pipeline.acceptsVisibleGeometry(view, pass)) {
                return accepted = validateCurrent();
            }
            final int count = recorded;
            final Object[] rows = members.elements();
            for (int i = 0; i < count; i++) {
                var member = (Member) rows[i];
                if (!pipeline.allowDraw(view, member.section(), pass, member.range()) || invalid) return false;
                if (i + 1 < count && (checkedStorageRevision != storage.drawRevision()
                    || checkedRegionRevision != list.getRegion().getDataRevision()) && !validateCurrent()) return false;
            }
            return accepted = validateCurrent();
        } finally {
            checking = false;
            if (!accepted) {
                forgetValidation();
                clearValidation();
            }
        }
    }

    /** Reentrant callbacks may change the view or allocations between the initial veto and native submission. */
    public boolean readyToSubmit() {
        return drawing != null && validateCurrent();
    }

    private boolean validateCurrent() {
        if (invalid || checkedLists == null || !checkedLists.terrainCurrent() || invalid) return false;
        var region = checkedList.getRegion();
        if (region != storage.getRegion() || region.getStorage(checkedPass) != storage || checkedTessellation == null
            || checkedPage.getTessellation(checkedPass.tessellationKey()) != checkedTessellation) return false;
        var page = checkedPage.getArena();
        var resources = region.getResources();
        // Until the rebase completes, the metadata offsets and cached tessellation can still address the old buffer.
        if (page.isDeleted() || resources == null || region.pendingTerrainRebase()) return false;
        int vertexBuffer = page.getBufferObject().handle();
        var indexArena = checkedPass.isSorted() ? resources.getIndexArena() : null;
        int indexBuffer = indexArena == null || indexArena.isDeleted() ? 0 : indexArena.getBufferObject().handle();
        long storageRevision = storage.drawRevision();
        int regionRevision = region.getDataRevision();
        var mirror = checkedMirror;
        long globalMirrorRevision = mirror == null ? 0 : mirror.mutationRevision();
        long mirrorRevision = currentOwnerRevision(mirror, globalMirrorRevision);
        if (mirror != null && mirrorRevision == 0) return false;
        var selectionIdentity = checkedList.selectionIdentity();
        if (validated && matchedSelection == selectionIdentity
            && matchedPage == checkedPage && matchedMirror == mirror
            && checkedStorageRevision == storageRevision && checkedRegionRevision == regionRevision
            && checkedMirrorRevision == mirrorRevision && checkedVertexBuffer == vertexBuffer
            && matchedIndexArena == indexArena && checkedIndexBuffer == indexBuffer) {
            checkedGlobalMirrorRevision = globalMirrorRevision;
            return true;
        }
        if (mirror == null ? !matchesMembers(checkedList, page, vertexBuffer, indexArena, indexBuffer,
                null, null)
            : !mirror.matchesDrawBatch(storage, this, checkedList, page, vertexBuffer, indexArena, indexBuffer)) return false;
        if (mirror != null && mirror.mutationRevision() != globalMirrorRevision
                && mirror.ownerRevision(storage) != mirrorRevision) return false;
        checkedStorageRevision = storageRevision;
        checkedRegionRevision = regionRevision;
        checkedMirrorRevision = mirrorRevision;
        checkedGlobalMirrorRevision = globalMirrorRevision;
        checkedVertexBuffer = vertexBuffer;
        matchedSelection = selectionIdentity;
        matchedPage = checkedPage;
        matchedMirror = mirror;
        matchedIndexArena = indexArena;
        checkedIndexBuffer = indexBuffer;
        validated = true;
        return true;
    }

    private long currentOwnerRevision(@Nullable SectionMetaBuffer mirror, long globalRevision) {
        if (mirror == null) return 0;
        // The global revision is a lock-free fast path. A changed global revision only requires this owner's stamp.
        if (matchedMirror == mirror && checkedGlobalMirrorRevision == globalRevision) return checkedMirrorRevision;
        if (slotsMirror == mirror && matchedSlotsGlobalRevision == globalRevision) return matchedSlotsRevision;
        return mirror.ownerRevision(storage);
    }

    /** Validate slot ownership once per recorded membership and mirror owner revision. */
    public boolean matchesComputeSlots(SectionMetaBuffer mirror, int[] slots, int[] published, long revision) {
        if (invalid || !completeWalk || recorded != members.size()) return false;
        long globalRevision = mirror.mutationRevision();
        if (slotsMirror == mirror && matchedSlotsRevision == revision && matchedPublishedSlots == published) {
            matchedSlotsGlobalRevision = globalRevision;
            return true;
        }
        final int count = recorded;
        final Object[] rows = members.elements();
        for (int i = 0; i < count; i++) {
            var member = (Member) rows[i];
            int index = member.section().getSectionIndex();
            int slot = member.computeSlot();
            if (slot < 0 || slots[index] != slot || published[index] != slot) return false;
        }
        slotsMirror = mirror;
        matchedSlotsRevision = revision;
        matchedSlotsGlobalRevision = globalRevision;
        matchedPublishedSlots = published;
        return true;
    }

    /** No extension callbacks may run here: the compute mirror calls this while holding its ownership lock. */
    public boolean matchesMembers(ChunkRenderList list, GlBufferArena page, int vertexBuffer,
                                  @Nullable GlBufferArena indexArena, int indexBuffer,
                                  int @Nullable [] mirrorSlots, int @Nullable [] publishedSlots) {
        final int count = recorded;
        final Object[] rows = members.elements();
        for (int i = 0; i < count; i++) {
            var member = (Member) rows[i];
            var section = member.section();
            int index = section.getSectionIndex();
            var expected = member.range();
            int slot = member.computeSlot();
            if (!list.selects(index, section, expected.geometryId())
                || !storage.matchesTerrainRange(section, expected, page, vertexBuffer, indexArena, indexBuffer, false)
                || (mirrorSlots == null ? slot >= 0 : slot < 0 || mirrorSlots[index] != slot || publishedSlots[index] != slot)) return false;
        }
        return true;
    }

    private void clearValidation() {
        checkedLists = null;
        checkedList = null;
        checkedPass = null;
        checkedPage = null;
        checkedTessellation = null;
        checkedMirror = null;
    }

    /** Retain native allocation checks independently of view publication and policy callbacks. */
    private void forgetValidation() {
        if (!validated && slotsMirror == null) return;
        validated = false;
        matchedSelection = null;
        matchedPage = null;
        matchedMirror = null;
        matchedIndexArena = null;
        slotsMirror = null;
        matchedPublishedSlots = null;
    }

    /** Clearing or retiring the command buffer also invalidates a borrowed recorder. */
    public void invalidate() {
        invalid = true;
        forgetValidation();
    }

    boolean commandStorageAvailable() {
        return !invalid;
    }

    /** Hold the notification until the client scope closes, including on exceptional exits. */
    public @Nullable TerrainCommands beginDraw(SortedRenderLists lists, TerrainRenderPass pass) {
        if (invalid || drawing != null || checking || checkedLists != lists || checkedPass != pass) return null;
        drawing = lists;
        drawPass = pass;
        return this;
    }

    public @Nullable TerrainScope openObserver() {
        return drawing.terrainPipeline().beginDraw(drawing.terrainView(), drawPass, batch);
    }

    /** Called inside the client's scope so a failing capability callback also closes that scope. */
    public void observe(TerrainDrawObserver observer, Kind kind) {
        if (BackendManager.RENDER_BACKEND.supportsDrawObservation()) {
            observation = new TerrainSubmission(this, batch, observer, kind);
        } else {
            observer.unsupported();
        }
    }

    public @Nullable TerrainSubmission observation() {
        return observation;
    }

    /** Record backend success before invoking any additional client code. */
    public void complete() {
        if (observation != null && observation.aborted()) return;
        submitted = true;
        if (observation != null) observation.complete();
    }

    @Override
    public void close() {
        var lists = drawing;
        var pass = drawPass;
        boolean notify = submitted || observation != null && observation.fullyIssued();
        try {
            if (notify) lists.terrainPipeline().submitted(lists.terrainView(), pass, batch);
        } finally {
            // A nested camera can start recording while the outer callback still borrows the members.
            drawing = null;
            drawPass = null;
            observation = null;
            submitted = false;
            clearValidation();
        }
    }
}
