package dhj.embeddedt.embeddium.impl.render.chunk;

import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainAccess;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainOrder;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainRange;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainWork;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkTaskOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkJobCollector;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkJobResult;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.tasks.ChunkBuilderTask;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRebuildLists;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.RenderListManager;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import it.unimi.dsi.fastutil.objects.ObjectArrayFIFOQueue;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceMaps;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceLinkedOpenHashMap;
import org.jetbrains.annotations.Nullable;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Comparator;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Function;

/** Render-thread admission, wakeups and result delivery for one subscribed renderer. */
final class TerrainAccessImpl implements TerrainAccess {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/Terrain");
    private final RenderSectionManager renderer;
    private final Thread thread = Thread.currentThread();
    /** Retain explicit demand across searches until admission. The value is its lane in the current queues. */
    private final Reference2ReferenceLinkedOpenHashMap<RenderSection, ChunkUpdateType> offered = new Reference2ReferenceLinkedOpenHashMap<>();
    private long offerGeneration;
    private final ConcurrentLinkedQueue<TerrainTask> abandoned = new ConcurrentLinkedQueue<>();
    final TerrainPipeline pipeline;
    private long serial;
    private long dispatch;
    private boolean closing;
    /** A nested camera may enqueue more results while the enclosing batch still owns the displaced rows. */
    boolean uploading;
    private @Nullable RenderSection admitting;
    private boolean wokenDuringAdmission;

    TerrainAccessImpl(RenderSectionManager renderer, Function<TerrainAccess, TerrainPipeline> factory) {
        this.renderer = renderer;
        this.pipeline = factory.apply(this);
    }

    private void checkThread() {
        if (Thread.currentThread() != thread) throw new IllegalStateException("Terrain access requires the render thread");
    }

    @Override
    public @Nullable RenderSection section(int x, int y, int z) {
        checkThread();
        return closing ? null : renderer.getRenderSection(x, y, z);
    }

    private boolean attached(RenderSection section) {
        return section(section.getChunkX(), section.getChunkY(), section.getChunkZ()) == section
            && section.ownsTerrainSlot();
    }

    @Override
    public void wake(RenderSection section) {
        if (!attached(section)) return;
        if (section == admitting) wokenDuringAdmission = true;
        if (section.terrainWaiting()) {
            section.terrain().waiting = false;
            offered.put(section, null);
        }
    }

    @Override
    public void offer(RenderSection section) {
        if (attached(section) && !section.terrainWaiting() && section.getPendingUpdate() != null
            && !section.getPendingUpdate().isSort() && section.getBuildCancellationToken() == null) {
            offered.putIfAbsent(section, null);
        }
    }

    @Override
    public void rebuild(RenderSection section, boolean important) {
        if (attached(section)) renderer.forceSectionRebuild(section.getChunkX(), section.getChunkY(),
            section.getChunkZ(), important);
    }

    @Override
    public void invalidate(int x, int y, int z) {
        checkThread();
        if (!closing) renderer.invalidateCachedSectionData(x, y, z);
    }

    @Override
    public int minSection() {
        checkThread();
        return renderer.activeSections().min();
    }

    @Override
    public int maxSectionExclusive() {
        checkThread();
        return renderer.activeSections().maxExclusive();
    }

    @Override
    public @Nullable TerrainRange range(RenderSection section, TerrainRenderPass pass) {
        if (!attached(section)) return null;
        var storage = section.getRegion().getStorage(pass);
        return storage == null ? null : storage.terrainRange(section);
    }

    void remove(RenderSection section) {
        var owner = section.terrain();
        if (owner.retired) return;
        owner.retired = true;
        section.getRegion().onSectionDataChanged();
        offered.remove(section);
        try {
            pipeline.sectionRemoved(section);
        } catch (RuntimeException failure) {
            LOGGER.error("Terrain removal callback failed for {}", section, failure);
        } finally {
            owner.data = null;
        }
    }

    /** Invalidate pending empty outputs too. They have no executor token that a dirty event could cancel. */
    void dirty(RenderSection section, boolean important, boolean renderOnly) {
        var owner = section.terrain();
        owner.revision++;
        owner.build = 0;
        owner.sort = 0;
        pipeline.dirty(section, important, renderOnly);
    }

    void requestQueued(RenderSection section, ChunkUpdateType type) {
        if (pipeline.observesRequests()) pipeline.requestQueued(section, type);
    }

    void beforeUpdate(RenderListManager manager, boolean shadow) {
        completeAbandoned();
        pipeline.beforeUpdate(shadow);
        if (shadow || offered.isEmpty()) return;
        var lists = manager.getRebuildLists();
        boolean replaced = offerGeneration != manager.getRebuildGeneration();
        offerGeneration = manager.getRebuildGeneration();
        for (var it = offered.reference2ReferenceEntrySet().fastIterator(); it.hasNext();) {
            var entry = it.next();
            var section = entry.getKey();
            section.terrain().deferred = false;
            var pending = section.getPendingUpdate();
            if (pending == null || section.terrainWaiting() || !attached(section)) {
                it.remove();
            } else if (replaced || entry.getValue() != pending) {
                lists.byUpdateType().get(pending).enqueue(section);
                requestQueued(section, pending);
                entry.setValue(pending);
            }
        }
    }

    void completeAbandoned() {
        Throwable failure = null;
        for (TerrainTask task; (task = abandoned.poll()) != null;) {
            try {
                task.completeAbandoned(closing);
            } catch (RuntimeException | Error cause) {
                if (failure == null) failure = cause;
                else if (failure != cause) failure.addSuppressed(cause);
            }
        }
        if (failure instanceof RuntimeException runtime) throw runtime;
        if (failure instanceof Error error) throw error;
    }

    /** Submission serials disambiguate results completed in the same frame and sorts of superseded geometry. */
    ObjectArrayList<ChunkJobResult.Success<? extends ChunkTaskOutput>> select(
            ObjectArrayList<ChunkJobResult.Success<? extends ChunkTaskOutput>> results) {
        var selected = new Reference2ReferenceLinkedOpenHashMap<RenderSection, ChunkJobResult.Success<? extends ChunkTaskOutput>>();
        for (var holder : results) {
            var output = holder.output();
            var task = output.terrainTask();
            if (task == null || task.pipeline() != pipeline) {
                discard(output);
                continue;
            }
            try {
                if (!task.owns(output)) {
                    discard(output);
                    continue;
                }
            } catch (RuntimeException | Error failure) {
                if (!task.fail(failure)) throw failure;
                continue;
            }
            var previous = selected.get(output.render);
            if (previous != null) {
                var existing = previous.output().terrainTask();
                if (existing.type().isSort() == task.type().isSort() ? existing.serial() >= task.serial() : task.type().isSort()) {
                    discard(output);
                    continue;
                }
                discard(previous.output());
            }
            selected.put(output.render, holder);
        }
        var order = pipeline.order(TerrainOrder.Stage.UPLOAD, false);
        var ordered = new ObjectArrayList<ChunkJobResult.Success<? extends ChunkTaskOutput>>(selected.size());
        if (order != null) {
            var ranked = new ObjectArrayList<RankedOutput>(selected.size());
            for (var holder : selected.values()) {
                var task = holder.output().terrainTask();
                try {
                    long rank = order.rank(task.section(), task.type(), task.work(), distance(task.section()), task.serial());
                    ranked.add(new RankedOutput(holder, rank));
                } catch (RuntimeException | Error failure) {
                    if (!task.fail(failure)) throw failure;
                }
            }
            ranked.sort(Comparator.comparingLong(RankedOutput::rank));
            for (var entry : ranked) ordered.add(entry.holder());
        } else {
            ordered.addAll(selected.values());
        }
        ordered.removeIf(holder -> {
            var output = holder.output();
            var task = output.terrainTask();
            try {
                if (task.owns(output) && task.work().prepareUpload(output) && task.owns(output)) {
                    if (output instanceof ChunkBuildOutput build) renderer.prepareSectionInfo(build.info);
                    return false;
                }
                discard(output);
            } catch (RuntimeException | Error failure) {
                if (!task.fail(failure)) throw failure;
            }
            return true;
        });
        // A later block entity's bounding-box callback may have unloaded an earlier result's section.
        ordered.removeIf(holder -> {
            var output = holder.output();
            var task = output.terrainTask();
            try {
                if (task.owns(output)) return false;
                discard(output);
            } catch (RuntimeException | Error failure) {
                if (!task.fail(failure)) throw failure;
            }
            return true;
        });
        return ordered;
    }

    private static void discard(ChunkTaskOutput output) {
        output.finishProfileTask(TaskEvent.Stage.DISCARDED_STALE, 0, -1);
        if (output.terrainTask() != null) output.terrainTask().finish(TerrainWork.Outcome.STALE);
    }

    void retry(TerrainTask task) {
        var section = task.section();
        if (attached(section) && section.getPendingUpdate() == null) {
            section.requestUpdate(task.type());
            offered.put(section, null);
        }
    }

    void beginShutdown() {
        closing = true;
        offered.clear();
        for (var section : renderer.getAllRenderSections()) remove(section);
    }

    private record Candidate(RenderSection section, ChunkUpdateType type, long rank) {}
    private record RankedOutput(ChunkJobResult.Success<? extends ChunkTaskOutput> holder, long rank) {}

    /** Initial work competes with other nonblocking builds only after the visibility search's top-N cut. */
    void submit(ChunkRebuildLists lists, ChunkJobCollector collector, ChunkUpdateType lane, int frame, boolean blocking) {
        var queue = lists.byUpdateType().get(lane);
        var initial = lane == ChunkUpdateType.REBUILD ? lists.byUpdateType().get(ChunkUpdateType.INITIAL_BUILD) : null;
        if (!collector.canOffer() || queue.isEmpty() && (initial == null || initial.isEmpty())) return;
        TerrainOrder order = pipeline.order(TerrainOrder.Stage.SUBMIT, blocking);
        dispatch++;
        if (order == null) {
            submitInOrder(queue, lane, collector, frame, blocking);
            if (initial != null) submitInOrder(initial, ChunkUpdateType.INITIAL_BUILD, collector, frame, blocking);
        } else {
            var candidates = new ObjectArrayList<Candidate>(queue.size() + (initial == null ? 0 : initial.size()));
            int next = 0;
            try {
                drain(queue, lane, candidates, order);
                if (initial != null) drain(initial, ChunkUpdateType.INITIAL_BUILD, candidates, order);
                candidates.sort(Comparator.comparingLong(Candidate::rank));
                while (next < candidates.size()) {
                    var candidate = candidates.get(next++);
                    var section = candidate.section();
                    var type = section.getPendingUpdate();
                    if (type == null || section.terrainSuspended() || !attached(section)) continue;
                    if (type != candidate.type() || !collector.canOffer()) {
                        lists.byUpdateType().get(type).enqueue(section);
                        requestQueued(section, type);
                    } else if (section.getBuildCancellationToken() != null) {
                        offered.put(section, null);
                    } else {
                        admit(collector, section, type, frame, blocking);
                    }
                }
            } finally {
                while (next < candidates.size()) offered.put(candidates.get(next++).section(), null);
            }
        }
        // A top-N consisting entirely of waits or skips produces no upload to request the next search.
        if (initial != null && lists.hasAdditionalUpdates() && initial.isEmpty()) renderer.markGraphDirty();
    }

    private boolean eligible(RenderSection section, ChunkUpdateType lane) {
        if (section.terrainSuspended() || !attached(section) || section.terrain().dispatch == dispatch) return false;
        var type = section.getPendingUpdate();
        if (type == null) return false;
        if (type != lane || section.getBuildCancellationToken() != null) {
            offered.put(section, null);
            return false;
        }
        section.terrain().dispatch = dispatch;
        return true;
    }

    private void submitInOrder(ObjectArrayFIFOQueue<RenderSection> queue, ChunkUpdateType type,
                               ChunkJobCollector collector, int frame, boolean blocking) {
        while (!queue.isEmpty() && collector.canOffer()) {
            var section = queue.dequeue();
            if (eligible(section, type)) admit(collector, section, type, frame, blocking);
        }
    }

    private void drain(ObjectArrayFIFOQueue<RenderSection> queue, ChunkUpdateType type,
                       ObjectArrayList<Candidate> candidates, TerrainOrder order) {
        while (!queue.isEmpty()) {
            var section = queue.dequeue();
            if (!eligible(section, type)) continue;
            try {
                long rank = order.rank(section, type, null, distance(section), candidates.size());
                candidates.add(new Candidate(section, type, rank));
            } catch (RuntimeException | Error failure) {
                offered.put(section, null);
                throw failure;
            }
        }
    }

    private long distance(RenderSection section) {
        var camera = renderer.cameraPosition;
        return (long) section.getSquaredDistanceFromBlockCenter((int) Math.floor(camera.x),
            (int) Math.floor(camera.y), (int) Math.floor(camera.z));
    }

    private void admit(ChunkJobCollector collector, RenderSection section, ChunkUpdateType type, int frame, boolean blocking) {
        if (!offered.isEmpty()) offered.remove(section);
        var camera = renderer.cameraPosition;
        long revision = section.terrain().revision;
        TerrainWork work;
        admitting = section;
        wokenDuringAdmission = false;
        try {
            work = pipeline.admit(section, type, frame, camera.x, camera.y, camera.z);
        } catch (RuntimeException | Error failure) {
            if (attached(section)) offered.put(section, null);
            throw failure;
        } finally {
            admitting = null;
        }
        if (!attached(section) || section.getPendingUpdate() != type || revision != section.terrain().revision) {
            if (attached(section)) offered.put(section, null);
            if (work != null && !(work instanceof TerrainWork.Decision)) work.finished(TerrainWork.Outcome.STALE, null);
            return;
        }
        if (work == TerrainWork.WAIT && !wokenDuringAdmission) {
            section.terrain().waiting = true;
            return;
        }
        if (work == TerrainWork.SKIP) {
            if (section.getPendingUpdate() == type) section.setPendingUpdate(null);
            return;
        }
        if (work == TerrainWork.DEFER || work == TerrainWork.WAIT) {
            section.terrain().deferred = true;
            offered.put(section, null);
            return;
        }

        var admission = new TerrainTask(pipeline, work, section, type, blocking, ++serial, abandoned);
        ChunkBuilderTask<? extends ChunkTaskOutput> task = null;
        boolean transferred = false;
        try {
            if (type.isSort()) {
                task = renderer.createSortTask(section, frame);
                if (task == null) {
                    section.setPendingUpdate(null);
                    admission.finish(TerrainWork.Outcome.STALE);
                    return;
                }
            } else {
                try (TerrainScope ignored = admission.work().enter(TerrainWork.Phase.SNAPSHOT)) {
                    task = renderer.createRebuildTask(section, frame);
                }
            }
            if (!attached(section) || !admission.valid() || section.getPendingUpdate() != type) {
                if (attached(section)) offered.put(section, null);
                admission.finish(TerrainWork.Outcome.STALE);
                return;
            }
            if (task == null) {
                var empty = new ChunkBuildOutput(section, RenderSection.EMPTY_DATA, Reference2ReferenceMaps.emptyMap(), frame);
                empty.attachTerrainTask(admission);
                renderer.queueEmptyTerrainResult(empty);
            } else {
                task.attachTerrainTask(admission);
                var job = renderer.getBuilder().scheduleTask(task, type.isImportant(), distance(section), collector::onTerrainJobFinished);
                transferred = true;
                admission.bind(job);
                collector.addSubmittedJob(job);
                section.setBuildCancellationToken(job);
            }
            if (!type.isSort()) {
                section.lastCameraX = camera.x;
                section.lastCameraY = camera.y;
                section.lastCameraZ = camera.z;
                section.setLastSubmittedBuildFrame(frame);
            }
            section.setLastSubmittedFrame(frame);
            section.setPendingUpdate(null);
        } catch (RuntimeException | Error failure) {
            if (transferred || !admission.fail(failure)) throw failure;
        } finally {
            if (!transferred && task != null) task.releaseUnstartedContext();
        }
    }
}
