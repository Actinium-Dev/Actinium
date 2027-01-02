package dhj.embeddedt.embeddium.impl.render.chunk.lists;

import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.AsyncOcclusionMode;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.SectionLattice;
import it.unimi.dsi.fastutil.objects.ObjectArrayFIFOQueue;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3ic;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * State shared by every graph search of one world renderer: the {@link SectionLattice}, the single search thread,
 * and the bookkeeping that keeps lattice mutations off that thread while a search is running.
 *
 * <p>One {@link RenderListManager} per pass (terrain, and optionally shadow) submits its searches here. All searches
 * run in submission order so that the shadow search can consume the terrain search's root set. At the join point
 * the render thread can take a search the executor has not claimed yet.
 */
public final class SectionGraph {
    private final SectionLattice lattice;

    @Nullable
    private final ExecutorService executor;

    // Number of submitted searches that have not been joined. While non-zero, structural mutations are forbidden
    // and metadata updates are deferred.
    private int inFlight;
    @Nullable
    private Search<?> lastSearch;

    // Tasks deferred by submitUpdateTask() while a search is in flight. Drained on the render thread by
    // runDeferredTasks() once every search has been joined.
    private final ObjectArrayFIFOQueue<Runnable> updateTasks = new ObjectArrayFIFOQueue<>();

    public SectionGraph(int minSectionY, int maxSectionY, AsyncOcclusionMode asyncMode, boolean hasShadowPass, boolean rasterOcclusion) {
        this.lattice = new SectionLattice(minSectionY, maxSectionY, hasShadowPass, rasterOcclusion);

        if (asyncMode != AsyncOcclusionMode.NONE) {
            this.executor = Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable);
                thread.setName("Celeritas chunk graph search thread");
                thread.setDaemon(true);
                return thread;
            });
        } else {
            this.executor = null;
        }
    }

    SectionLattice getLattice() {
        return this.lattice;
    }

    /**
     * Prepare the occlusion window for the searches a frame is about to submit through {@link #submit}.
     *
     * <p>A running search reads the lattice's parallel arrays for its whole duration, so the window may only be
     * allocated, rebased or slid while no search is in flight. A frame that searches more than one viewport — the
     * terrain pass and the shadow pass share this lattice, and root their searches at cameras a frame apart — must
     * therefore prepare every one of them <em>before</em> submitting the first search. Rebasing the window under a
     * search in flight clears the very cells its queue still points at, and the traversal then classifies a slot
     * whose region id is the lattice's empty-cell sentinel.
     *
     * <p>This method fails fast when that ordering is violated instead of corrupting a live search.
     *
     * @param searchDistance         render distance every prepared search will be run with
     * @param cameraSectionPositions sections the frame's searches will be rooted at, one per pass
     */
    public void prepareWindow(float searchDistance, Vector3ic... cameraSectionPositions) {
        this.assertSearchNotRunning();
        this.lattice.ensureWindowCovers(searchDistance, cameraSectionPositions);
    }

    /**
     * Queue an asynchronous search when possible, otherwise run inline.
     * The caller must pair every submission with {@link #onSearchJoined()} after joining the returned future.
     */
    <T> CompletableFuture<T> submit(Supplier<T> task, boolean async) {
        this.inFlight++;

        try {
            if (async && this.executor != null) {
                Search<T> search = new Search<>(this.lastSearch, task);
                this.executor.execute(search);
                this.lastSearch = search;
                return search;
            }
            return CompletableFuture.completedFuture(task.get());
        } catch (RuntimeException | Error failure) {
            this.inFlight--;
            throw failure;
        }
    }

    void onSearchJoined() {
        if (this.inFlight <= 0) {
            throw new IllegalStateException("No search in flight");
        }
        if (--this.inFlight == 0) {
            this.lastSearch = null;
        }
    }

    static final class Search<T> extends CompletableFuture<T> implements Runnable {
        @Nullable
        private Search<?> previous;
        @Nullable
        private Supplier<T> task;

        Search(@Nullable Search<?> previous, Supplier<T> task) {
            this.previous = previous;
            this.task = task;
        }

        @Override
        public T join() {
            if (!isDone()) run();
            return super.join();
        }

        @Override
        public void run() {
            final Supplier<T> action;
            synchronized (this) {
                action = this.task;
                if (action == null) return;
                this.task = null;
            }
            // The executor can reach the shadow work while the render thread is still searching terrain.
            // Wait outside the claim lock.
            Search<?> earlier = this.previous;
            this.previous = null;
            if (earlier != null && !earlier.isDone()) {
                try {
                    earlier.join();
                } catch (CompletionException | CancellationException ignored) {
                    // The earlier pass reports its failure to its own RenderListManager.
                }
            }
            if (!isDone()) {
                try {
                    complete(action.get());
                } catch (Throwable failure) {
                    completeExceptionally(failure instanceof CompletionException ? failure : new CompletionException(failure));
                }
            }
        }
    }

    /**
     * Run deferred lattice updates if no search is in flight. Callers must have joined the searches they submitted,
     * which establishes the happens-before edge for the search thread's writes to the lattice arrays.
     */
    void runDeferredTasks() {
        if (this.inFlight > 0) {
            return;
        }

        while (!this.updateTasks.isEmpty()) {
            this.updateTasks.dequeue().run();
        }
    }

    // Structural mutations to the lattice (adding/removing nodes, rewiring neighbor links)
    // are unsafe while a search holds a reference to it.
    private void assertSearchNotRunning() {
        if (this.inFlight > 0) {
            throw new IllegalStateException("Attempted to update occlusion graph during occlusion!");
        }
    }

    public void attachRenderSection(RenderSection section) {
        this.assertSearchNotRunning();
        this.lattice.attach(section);
    }

    public void detachRenderSection(RenderSection section) {
        this.assertSearchNotRunning();
        this.lattice.detach(section);
    }

    /**
     * Mirror a section's packed metadata into the lattice, immediately if no search is active and otherwise once
     * every in-flight search has been joined. {@code onGraphInputChanged} runs (at the same time as the update) when
     * the change can alter a search's output, so the owning managers can request a re-search.
     */
    public void updateSectionMetadata(int x, int y, int z, long packedMetadata, Runnable onGraphInputChanged) {
        this.submitUpdateTask(() -> {
            if (this.lattice.updateSectionMetadata(x, y, z, packedMetadata)) {
                onGraphInputChanged.run();
            }
        });
    }

    // Runs the task immediately if no search is active, otherwise defers it to
    // runDeferredTasks() to prevent concurrent writes to the lattice arrays.
    private void submitUpdateTask(Runnable runnable) {
        if (this.inFlight == 0) {
            runnable.run();
        } else {
            this.updateTasks.enqueue(runnable);
        }
    }

    public void destroy() {
        if (this.executor != null) {
            this.executor.shutdown();

            try {
                if (!this.executor.awaitTermination(10, TimeUnit.SECONDS)) {
                    throw new InterruptedException();
                }
            } catch (InterruptedException e) {
                throw new IllegalStateException("Async graph executor has somehow not shut down");
            }
        }
    }
}
