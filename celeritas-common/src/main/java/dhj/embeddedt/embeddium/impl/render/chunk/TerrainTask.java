package dhj.embeddedt.embeddium.impl.render.chunk;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainWork;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainWork.Outcome;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkSortOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkTaskOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkJob;
import dhj.embeddedt.embeddium.impl.util.task.CancellationToken;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicBoolean;

/** The original job and a possible deferred finish share one admission and one terminal callback. */
public final class TerrainTask {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/Terrain");
    private static final TerrainWork NATIVE = new TerrainWork() {};
    private final TerrainPipeline pipeline;
    private final TerrainWork work;
    private final RenderSection section;
    private final TerrainSection owner;
    private final ChunkUpdateType type;
    private final boolean blocking;
    private final long serial;
    private final long sourceGeometry;
    private final Queue<TerrainTask> abandoned;
    private volatile @Nullable CancellationToken token;
    private @Nullable ChunkJob deferredFinish;
    private volatile @Nullable AtomicBoolean captureCancellation;
    private @Nullable Throwable failure;
    private volatile boolean finished;

    TerrainTask(TerrainPipeline pipeline, @Nullable TerrainWork work, RenderSection section,
                ChunkUpdateType type, boolean blocking, long serial, Queue<TerrainTask> abandoned) {
        this.pipeline = pipeline;
        this.work = work == null ? NATIVE : work;
        this.section = section;
        this.owner = Objects.requireNonNull(section.terrain());
        this.type = type;
        this.blocking = blocking;
        this.serial = serial;
        this.abandoned = abandoned;
        this.sourceGeometry = owner.geometryId;
        if (type.isSort()) {
            owner.sort = serial;
        } else {
            owner.build = serial;
            owner.sort = 0;
        }
    }

    public TerrainPipeline pipeline() { return pipeline; }
    public TerrainWork work() { return work; }
    public RenderSection section() { return section; }
    public ChunkUpdateType type() { return type; }
    public boolean blocking() { return blocking; }
    public long serial() { return serial; }
    public long sourceGeometry() { return sourceGeometry; }

    /** The render owner retains the existing FINISH job for a possible immediate view. */
    public void bindDeferredFinish(ChunkJob job) {
        this.deferredFinish = job;
    }

    public @Nullable ChunkJob deferredFinish() {
        return this.deferredFinish;
    }

    /** Queue publication precedes returning the token to the render thread. */
    void bind(CancellationToken token) {
        this.token = token;
    }

    /** Register before checking the token so cancellation racing the worker handoff cannot be missed. */
    public void watchCaptureCancellation(@Nullable AtomicBoolean signal) {
        captureCancellation = signal;
        if (signal != null && (owner.retired || owner.build != serial || finished || token != null && token.isCancelled())) {
            signal.set(true);
        }
    }

    /** Only the render thread removes a capture or calls its release handlers. */
    public void signalCaptureCancellation() {
        var signal = captureCancellation;
        if (signal != null) signal.set(true);
    }

    public boolean valid() {
        var bound = token;
        return (bound == null || !bound.isCancelled()) && current();
    }

    private boolean current() {
        return !finished && !owner.retired
            && (type.isSort() ? owner.sort == serial && owner.geometryId == sourceGeometry : owner.build == serial)
            && work.valid();
    }

    public boolean owns(ChunkTaskOutput output) {
        return output.render == section && output.terrainTask() == this
            && type.isSort() == (output instanceof ChunkSortOutput)
            && TerrainSection.owns(section) && valid();
    }

    /** The executor sends failures and cancellations to the owner, never running client recovery on a worker. */
    public void abandon(@Nullable Throwable cause) {
        failure = cause;
        abandoned.add(this);
    }

    void completeAbandoned(boolean shutdown) {
        if (finished) return;
        if (failure == null) {
            try {
                finish(shutdown ? Outcome.SHUTDOWN : current() ? Outcome.CANCELLED : Outcome.STALE);
                return;
            } catch (RuntimeException | Error cause) {
                failure = cause;
            }
        }
        if (failure != null) {
            if (!fail(failure)) {
                if (failure instanceof Error error) throw error;
                if (failure instanceof RuntimeException runtime) throw runtime;
                throw new RuntimeException("Terrain work failed", failure);
            }
        }
    }

    /** All terminal calls are serialized by the renderer, including shutdown and callback failures. */
    public void finish(Outcome outcome) {
        if (finished) return;
        finished = true;
        this.deferredFinish = null;
        if (token != null && section.getBuildCancellationToken() == token) {
            section.setBuildCancellationToken(null);
        }
        try {
            work.finished(outcome, outcome == Outcome.FAILED ? failure : null);
        } catch (RuntimeException callbackFailure) {
            LOGGER.error("Terrain completion callback failed for {}", section, callbackFailure);
        }
    }

    boolean fail(Throwable cause) {
        if (finished) return false;
        LOGGER.error("Terrain work failed for {}", section, cause);
        failure = cause;
        try {
            return !(cause instanceof Error) && work.recover(cause);
        } catch (RuntimeException callbackFailure) {
            if (callbackFailure != cause) cause.addSuppressed(callbackFailure);
            return false;
        } finally {
            finish(Outcome.FAILED);
        }
    }
}
