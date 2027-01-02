package dhj.embeddedt.embeddium.impl.render.chunk.region;

import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileCounter;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainWork;
import dhj.embeddedt.embeddium.impl.gl.arena.PendingUpload;
import dhj.embeddedt.embeddium.impl.gl.arena.TerrainRetirement;
import dhj.embeddedt.embeddium.impl.gl.arena.staging.StagingBuffer;
import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.TerrainCleanup;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkSortOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkTaskOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.TerrainCapture;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkJobResult;
import dhj.embeddedt.embeddium.impl.render.chunk.data.BuiltSectionMeshParts;
import dhj.embeddedt.embeddium.impl.render.chunk.data.SectionRenderDataStorage;
import dhj.embeddedt.embeddium.impl.render.chunk.data.SectionRenderDataStorage.TerrainRow;
import dhj.embeddedt.embeddium.impl.render.chunk.sorting.SortState;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import org.apache.logging.log4j.LogManager;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;

import java.util.Collection;
import java.util.Objects;

/** Stages transfers in selected order. No live row is detached until every replacement has passed validation. */
final class TerrainUploadBatch implements AutoCloseable {
    private final CommandList commands;
    private final RenderPassConfiguration<?> configuration;
    private final TerrainRetirement retirement;
    private final Runnable updateGraph;
    private final ObjectArrayList<Layer> layers = new ObjectArrayList<>();
    private final ObjectArrayList<Replacement> replacements = new ObjectArrayList<>();
    private final Reference2IntOpenHashMap<RenderRegion> regions = new Reference2IntOpenHashMap<>();
    private final Reference2ReferenceOpenHashMap<RenderRegion, Reference2ReferenceOpenHashMap<TerrainRenderPass,
        SectionRenderDataStorage>> newPasses = new Reference2ReferenceOpenHashMap<>();
    private int changed;
    private boolean committed;
    private @Nullable ReferenceOpenHashSet<RenderSection> removedDuringPublication;

    TerrainUploadBatch(CommandList commands, RenderPassConfiguration<?> configuration, TerrainRetirement retirement,
                       Runnable updateGraph) {
        this.commands = commands;
        this.configuration = configuration;
        this.retirement = retirement;
        this.updateGraph = updateGraph;
    }

    boolean submit(StagingBuffer staging, Collection<ChunkJobResult.Success<? extends ChunkTaskOutput>> outputs,
                   RenderRegionManager.TerrainPublication publication) {
        try {
            for (var holder : outputs) collect(holder.output());
            if (!layers.isEmpty()) {
                try (var batch = new Transfers(commands, staging)) {
                    batch.begin();
                    transfer();
                }
            }
            for (var layer : layers) prepare(layer);
            if (!validate(outputs, publication)) return false;
            newPasses.forEach((region, passes) -> passes.forEach(region::publishStorage));
            for (var replacement : replacements) {
                changed++;
                replacement.install();
            }
            publication.publish(outputs, this::rollbackRows);
            committed = true;
            for (var replacement : replacements) replacement.retirePrevious(retirement);
            for (var holder : outputs) {
                var output = holder.output();
                output.terrainTask().finish(TerrainWork.Outcome.PUBLISHED);
            }
            for (var replacement : replacements) replacement.recordInstallation();
            if (RenderProfiling.isEnabled()) {
                for (var holder : outputs) {
                    var output = holder.output();
                    RenderProfiling.add(ProfileCounter.CHUNK_UPLOAD_BYTES, output.uploadBytes());
                    RenderProfiling.add(ProfileCounter.CHUNK_UPLOAD_SECTIONS, 1);
                }
            }
            return true;
        } catch (RuntimeException | Error failure) {
            if (!committed) rollbackRows(failure);
            throw failure;
        }
    }

    @Override
    public void close() {
        if (!committed) {
            try (var cleanup = new TerrainCleanup()) {
                for (var layer : layers) {
                    if (removedDuringPublication != null && removedDuringPublication.contains(layer.output().render)) continue;
                    release(layer.vertices());
                    release(layer.indices());
                }
                newPasses.forEach((region, passes) -> passes.forEach((pass, storage) -> {
                    if (region.getStorage(pass) != storage) cleanup.run(() -> storage.delete(commands));
                }));
                for (var entry : regions.reference2IntEntrySet()) {
                    cleanup.run(() -> finishRegion(entry.getKey(), entry.getIntValue()));
                }
            }
            return;
        }
        for (var entry : regions.reference2IntEntrySet()) finishRegion(entry.getKey(), entry.getIntValue());
    }

    private void finishRegion(RenderRegion region, int previous) {
        region.removeEmptyStorages(commands);
        if (region.getPassSetUpdateCount() != previous) updateGraph.run();
    }

    /** A view can request sorting but have no eligible rows. Touch GL only with the first transfer. */
    static final class Transfers implements AutoCloseable {
        private final CommandList commands;
        private final StagingBuffer staging;
        private boolean started;

        Transfers(CommandList commands, StagingBuffer staging) {
            this.commands = commands;
            this.staging = staging;
        }

        void begin() {
            if (started) return;
            int previous = GLSMQueries.glGetError();
            if (previous != GL11.GL_NO_ERROR) {
                LogManager.getLogger("Actinium/Terrain").warn("GL error 0x{} pending before terrain upload",
                    Integer.toHexString(previous));
            }
            staging.beginUploadBatch();
            started = true;
        }

        @Override
        public void close() {
            if (!started) return;
            staging.endUploadBatch(commands);
            GLSMQueries.checkGLError();
        }
    }

    /** A veto rejects the whole transfer without consuming unrelated requests in the same batch. */
    private boolean validate(Collection<ChunkJobResult.Success<? extends ChunkTaskOutput>> outputs,
                             RenderRegionManager.TerrainPublication publication) {
        ReferenceOpenHashSet<RenderSection> rejected = null;
        for (var holder : outputs) {
            var output = holder.output();
            var task = Objects.requireNonNull(output.terrainTask());
            if (!task.owns(output) || !task.work().validateUpload(output)) {
                if (rejected == null) rejected = new ReferenceOpenHashSet<>();
                rejected.add(output.render);
            }
        }
        for (var holder : outputs) {
            var output = holder.output();
            if (!output.terrainTask().owns(output)) {
                if (rejected == null) rejected = new ReferenceOpenHashSet<>();
                rejected.add(output.render);
            }
        }
        for (var replacement : replacements) {
            var region = replacement.section().getRegion();
            var storage = region.getStorage(replacement.pass());
            if (storage == null) {
                var staged = newPasses.get(region);
                if (staged != null) storage = staged.get(replacement.pass());
            }
            if (storage != replacement.storage() || !replacement.current()) {
                if (rejected == null) rejected = new ReferenceOpenHashSet<>();
                rejected.add(replacement.section());
            }
        }
        if (rejected == null) return true;
        for (var holder : outputs) {
            var output = holder.output();
            if (!rejected.contains(output.render)) publication.retry(output.terrainTask());
        }
        return false;
    }

    private void rollbackRows(Throwable failure) {
        while (changed > 0) {
            try {
                var replacement = replacements.get(--changed);
                if (replacement.section().ownsTerrainSlot()) {
                    replacement.restore();
                } else {
                    // Region removal already retired the installed row, including a sort's shared vertices.
                    if (removedDuringPublication == null) removedDuringPublication = new ReferenceOpenHashSet<>();
                    removedDuringPublication.add(replacement.section());
                    replacement.retirePrevious(retirement);
                }
            } catch (RuntimeException | Error cleanup) {
                if (cleanup != failure) failure.addSuppressed(cleanup);
            }
        }
        newPasses.forEach((region, passes) -> passes.forEach((pass, storage) -> {
            if (storage.isEmpty()) region.withdrawStorage(pass, storage);
        }));
    }

    private void release(@Nullable PendingUpload upload) {
        if (upload != null && upload.allocation() != null) retirement.retire(upload.allocation());
    }

    private void collect(ChunkTaskOutput output) {
        var region = output.render.getRegion();
        if (region.terrainRetirement() != retirement) throw new IllegalStateException("Foreign renderer in upload batch");
        regions.putIfAbsent(region, region.getPassSetUpdateCount());
        int slot = output.render.getSectionIndex();
        if (output instanceof ChunkBuildOutput build) {
            if (build.info == null || build.info.hasBlockGeometry != !build.meshes.isEmpty()) {
                throw new IllegalArgumentException("Invalid section geometry flags");
            }
            for (var pass : region.getPasses()) {
                var storage = region.getStorage(pass);
                if (!build.meshes.containsKey(pass) && storage.terrainRow(slot) != null) {
                    replacements.add(new Replacement(output.render, pass, storage, storage.terrainRow(slot), null));
                }
            }
            for (var entry : build.meshes.reference2ReferenceEntrySet()) {
                var mesh = entry.getValue();
                var pass = entry.getKey();
                if (pass.isSorted() != (mesh.indexBuffer() != null) || pass.isSorted() && mesh.sortState() == null) {
                    throw new IllegalArgumentException("Missing or unexpected terrain indices for " + pass.name());
                }
                layers.add(new Layer(output, pass, mesh, PendingUpload.of(mesh.vertexBuffer()), PendingUpload.of(mesh.indexBuffer())));
            }
        } else if (output instanceof ChunkSortOutput sort) {
            if (sort.meshes.isEmpty() || !sort.meshes.keySet().equals(output.render.getTranslucencySortStates().keySet())) {
                throw new IllegalArgumentException("Incomplete terrain sort");
            }
            for (var entry : sort.meshes.reference2ReferenceEntrySet()) {
                layers.add(new Layer(output, entry.getKey(), null, null, PendingUpload.of(entry.getValue().indexData())));
            }
        } else {
            throw new IllegalArgumentException("Unexpected terrain output " + output.getClass());
        }
    }

    /** Combine consecutive transfers only, preserving cross-region priority. */
    private void transfer() {
        int next = 0;
        while (next < layers.size()) {
            var region = layers.get(next).output().render.getRegion();
            var vertices = new ObjectArrayList<PendingUpload>();
            var indices = new ObjectArrayList<PendingUpload>();
            do {
                var layer = layers.get(next++);
                if (layer.vertices() != null) vertices.add(layer.vertices());
                if (layer.indices() != null) indices.add(layer.indices());
            } while (next < layers.size() && layers.get(next).output().render.getRegion() == region);
            try {
                var resources = region.createResources(commands);
                if (!vertices.isEmpty()) resources.uploadGeometry(commands, vertices);
                if (!indices.isEmpty()) resources.getOrCreateIndexArena(commands).upload(commands, indices.stream());
            } finally {
                region.refreshAfterTerrainUpload(commands);
            }
        }
    }

    private void prepare(Layer layer) {
        var output = layer.output();
        var task = Objects.requireNonNull(output.terrainTask());
        var section = output.render;
        var region = section.getRegion();
        var pass = layer.pass();
        var storage = region.getStorage(pass);
        if (storage == null) {
            if (layer.mesh() == null) throw new IllegalStateException("Sort has no resident pass");
            var staged = newPasses.computeIfAbsent(region, ignored -> new Reference2ReferenceOpenHashMap<>());
            storage = staged.computeIfAbsent(pass, key -> region.allocateStorage(key, configuration));
        }
        var old = storage.terrainRow(section.getSectionIndex());
        var indices = layer.indices() == null ? null : layer.indices().getResult();
        if (indices != null && (long) indices.getLength() * Integer.BYTES != layer.indices().getLength()) {
            throw new IllegalArgumentException("Unaligned terrain index buffer");
        }
        TerrainRow row;
        if (layer.mesh() == null) {
            if (old == null || old.owner() != section || old.geometryId() != task.sourceGeometry()
                || old.indices() == null || indices == null || old.indices().getLength() != indices.getLength()) {
                throw new IllegalStateException("Sort no longer owns the resident terrain layout");
            }
            row = old.withIndices(indices, task.serial(), output.renderCapture());
        } else {
            row = storage.prepareTerrainRow(section, task.serial(), layer.vertices().getResult(), indices,
                layer.mesh(), output.renderCapture());
            int primitives = row.vertexCount() / pass.primitiveType().getVerticesPerPrimitive();
            if ((long) primitives * pass.bytesPerPrimitive() != layer.vertices().getLength()
                || pass.isSorted() && !(layer.mesh().sortState() instanceof SortState.None)
                    && layer.mesh().sortState().quadCount() != primitives) {
                throw new IllegalArgumentException("Terrain ranges do not cover the vertex buffer");
            }
        }
        storage.validateTerrainRow(row);
        replacements.add(new Replacement(section, pass, storage, old, row));
    }

    private record Layer(ChunkTaskOutput output, TerrainRenderPass pass, @Nullable BuiltSectionMeshParts mesh,
                         @Nullable PendingUpload vertices, @Nullable PendingUpload indices) {}

    private record Replacement(RenderSection section, TerrainRenderPass pass, SectionRenderDataStorage storage,
                               @Nullable TerrainRow previous, @Nullable TerrainRow next) {
        boolean current() {
            return storage.terrainRow(section.getSectionIndex()) == previous
                && (previous == null || previous.owner() == section && previous.geometryId() == section.terrainGeometryId());
        }

        void install() {
            storage.installTerrainRow(section.getSectionIndex(), next);
        }

        void recordInstallation() {
            if (next != null) {
                TerrainCapture.installed(section, storage, pass.name(), previous != null && previous.vertices() == next.vertices());
            }
        }

        void restore() {
            if (storage.terrainRow(section.getSectionIndex()) == next) {
                storage.installTerrainRow(section.getSectionIndex(), previous);
            }
        }

        void retirePrevious(TerrainRetirement retirement) {
            if (previous == null) return;
            if (next == null || previous.vertices() != next.vertices()) retirement.retire(previous.vertices());
            if (previous.indices() != null) retirement.retire(previous.indices());
        }
    }
}
