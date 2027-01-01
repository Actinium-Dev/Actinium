package com.dhj.actinium.render.terrain.deferred;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainOrder;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.NavigableSet;
import java.util.TreeSet;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Render-thread ownership starts when a batch leaves the worker inbox. No extension runs inside its lock. */
final class NormalCaptures {
    private static final Comparator<Row> NATIVE = Comparator.comparingLong((Row row) -> row.mesh.priority)
        .thenComparingLong(row -> row.arrival);
    private final NavigableSet<Row> queue = new TreeSet<>(NATIVE);
    private final ObjectArrayList<DeferredSectionMesh> incoming = new ObjectArrayList<>();
    private long nextArrival;
    private Scores current, previous;
    private int important, unmanaged;
    private Row oldest;
    private Row inspection;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final ArrayList<Row> boundary = new ArrayList<>();
    private static final Comparator<Row> TEMPORARY = Comparator.comparingLong((Row row) -> row.temporary)
        .thenComparingLong(row -> row.mesh.terrainTask.serial()).thenComparingLong(row -> row.arrival);

    /** Drain only newly published captures. Equal-distance arrivals retain their native poll order. */
    void receive(PriorityBlockingQueue<DeferredSectionMesh> inbox) {
        if (inbox.isEmpty()) return;
        inbox.drainTo(incoming);
        int count = incoming.size();
        Object[] meshes = incoming.elements();
        for (int i = 0; i < count; i++) {
            var row = new Row((DeferredSectionMesh) meshes[i], nextArrival++);
            queue.add(row);
            if (row.mesh.terrainTask == null) unmanaged++;
            else {
                row.mesh.terrainTask.watchCaptureCancellation(cancelled);
                if (row.mesh.terrainTask.type().isImportant()) important++;
            }
            if (oldest == null) {
                oldest = inspection = row.next = row.previous = row;
            } else {
                row.next = oldest;
                row.previous = oldest.previous;
                row.previous.next = oldest.previous = row;
            }
            if (current != null) current.offer(row);
            if (previous != null) previous.offer(row);
        }
        incoming.clear();
    }

    int size() {
        return queue.size();
    }

    long arrivalBoundary() {
        return nextArrival;
    }

    boolean hasBefore(long boundary) {
        return oldest != null && oldest.arrival < boundary;
    }

    /** Rotate through retained captures even when none of them can be selected by rank. */
    void discardObsolete(boolean inspectAll, DeferredMeshScheduler scheduler) {
        if (inspection == null) return;
        boolean cancellation = cancelled.get() && cancelled.getAndSet(false);
        if (!cancellation && !inspectAll) {
            Row row = inspection;
            inspection = row.next;
            if (row.obsolete()) {
                queue.remove(row);
                forget(row);
                scheduler.discardInvalid(row.mesh, row.failure);
            }
            return;
        }

        // Stale captures must not evict live ones. Detach before any release can re-enter.
        Row first = null, last = null;
        var iterator = queue.iterator();
        while (iterator.hasNext()) {
            Row row = iterator.next();
            if (!row.obsolete()) continue;
            iterator.remove();
            forget(row);
            if (last == null) first = row;
            else last.next = row;
            last = row;
        }
        while (first != null) {
            scheduler.discardInvalid(first.mesh, first.failure);
            first = first.next;
        }
    }

    @Nullable DeferredSectionMesh poll(@Nullable TerrainOrder order) {
        Row chosen = next(order, false);
        return chosen == null ? null : take(chosen);
    }

    /** Peek without detaching the ranked or oldest row so it can wait for the next frame intact. */
    @Nullable Row next(@Nullable TerrainOrder order, boolean preferOldest) {
        if (queue.isEmpty()) return null;
        if (preferOldest) return oldest;
        Row chosen = queue.first();
        if (order != null && chosen.mesh.terrainTask != null) {
            try {
                if (!chosen.mesh.isObsolete()) chosen = select(chosen, order);
            } catch (Throwable failure) {
                DeferredMeshScheduler.LOGGER.error("Could not rank deferred meshes for capture", failure);
            }
        }
        return chosen;
    }

    DeferredSectionMesh take(Row chosen) {
        queue.remove(chosen);
        forget(chosen);
        return chosen.mesh;
    }

    /** Detach only the admissions needed by an immediate view. */
    void takeMatching(Predicate<DeferredSectionMesh> selected, ObjectArrayList<DeferredSectionMesh> batch) {
        var iterator = queue.iterator();
        while (iterator.hasNext()) {
            Row row = iterator.next();
            if (!selected.test(row.mesh)) continue;
            iterator.remove();
            forget(row);
            batch.add(row.mesh);
        }
    }

    private Row select(Row first, TerrainOrder order) {
        Object key = order.rankKey();
        if (key != null) {
            var scores = scores(key);
            scores.fill(order);
            return scores.ranked.isEmpty() ? first : scores.ranked.first();
        }
        Row chosen = first;
        long best = first.score(order);
        for (Row row : queue) {
            if (row == first || row.mesh.terrainTask == null || row.mesh.isObsolete()) continue;
            long rank = row.score(order);
            if (rank < best || rank == best && row.mesh.terrainTask.serial() < chosen.mesh.terrainTask.serial()) {
                chosen = row;
                best = rank;
            }
        }
        return chosen;
    }

    /** Capacity trimming preserves native slots between different kinds of capture, unlike ordinary polling. */
    void trim(int limit, @Nullable TerrainOrder order, Consumer<DeferredSectionMesh> retry) {
        if (queue.size() <= limit) return;
        NavigableSet<Row> ordered = queue;
        int keepInRun = 0;
        if (order != null && limit > 0) {
            try {
                Object key = order.rankKey();
                Scores scores = key == null ? null : scores(key);
                if (scores != null && unmanaged == 0 && (important == 0 || important == queue.size())) {
                    scores.fill(order);
                    if (scores.ranked.size() == queue.size()) ordered = scores.ranked;
                    else keepInRun = rankBoundary(limit, order, scores);
                } else {
                    keepInRun = rankBoundary(limit, order, scores);
                }
            } catch (Throwable failure) {
                boundary.clear();
                DeferredMeshScheduler.LOGGER.error("Could not rank deferred meshes for retention", failure);
            }
        }
        // Detach in reverse order so retries can re-enter and still run in their original order.
        Row retries = null;
        int tail = queue.size() - limit - (boundary.size() - keepInRun);
        var rejected = ordered.descendingIterator();
        while (tail-- > 0) {
            Row row = rejected.next();
            rejected.remove();
            if (ordered != queue) queue.remove(row);
            forget(row);
            row.next = retries;
            retries = row;
        }
        for (int i = boundary.size() - 1; i >= keepInRun; i--) {
            Row row = boundary.get(i);
            queue.remove(row);
            forget(row);
            row.next = retries;
            retries = row;
        }
        boundary.clear();
        while (retries != null) {
            retry.accept(retries.mesh);
            retries = retries.next;
        }
    }

    private int rankBoundary(int limit, TerrainOrder order, @Nullable Scores scores) {
        var iterator = queue.iterator();
        Row start = null;
        int kept = 0;
        for (int i = 0; i < limit; i++) {
            Row row = iterator.next();
            if (!sameGroup(start, row)) {
                start = row;
                kept = 0;
            }
            kept++;
        }
        if (!sameGroup(start, iterator.next())) return 0;
        for (Row row : queue.tailSet(start, true)) {
            if (!sameGroup(start, row)) break;
            row.temporary = scores == null ? row.score(order) : scores.rank(row, order);
            boundary.add(row);
        }
        boundary.sort(TEMPORARY);
        return kept;
    }

    private static boolean sameGroup(@Nullable Row first, Row row) {
        return first != null && first.mesh.terrainTask != null && row.mesh.terrainTask != null
            && first.mesh.terrainTask.type().isImportant() == row.mesh.terrainTask.type().isImportant();
    }

    private Scores scores(Object key) {
        if (current == null || current.key != key) {
            var next = previous != null && previous.key == key ? previous
                : new Scores(key, current == null ? 0 : 1 - current.slot);
            previous = current;
            current = next;
        }
        return current;
    }

    private void forget(Row row) {
        if (row.mesh.terrainTask == null) unmanaged--;
        else {
            row.mesh.terrainTask.watchCaptureCancellation(null);
            if (row.mesh.terrainTask.type().isImportant()) important--;
        }
        if (oldest == row) oldest = row.next == row ? null : row.next;
        if (inspection == row) inspection = row.next == row ? null : row.next;
        row.next.previous = row.previous;
        row.previous.next = row.next;
        row.next = row.previous = null;
        if (current != null) current.remove(row);
        if (previous != null) previous.remove(row);
        if (queue.isEmpty()) previous = current = null;
    }

    static final class Row {
        final DeferredSectionMesh mesh;
        final long arrival;
        long primary, secondary, temporary;
        Row previous, next;
        Throwable failure;

        boolean obsolete() {
            try {
                return mesh.isObsolete();
            } catch (Throwable cause) {
                failure = cause;
                return true;
            }
        }

        Row(DeferredSectionMesh mesh, long arrival) {
            this.mesh = mesh;
            this.arrival = arrival;
        }

        long rank(int slot) {
            return slot == 0 ? primary : secondary;
        }

        long score(TerrainOrder order) {
            var task = mesh.terrainTask;
            return order.rank(task.section(), task.type(), task.work(), mesh.priority, task.serial());
        }
    }

    private final class Scores {
        final Object key;
        final int slot;
        final NavigableSet<Row> ranked;
        final LinkedHashSet<Row> pending = new LinkedHashSet<>();
        boolean initialized;

        Scores(Object key, int slot) {
            this.key = key;
            this.slot = slot;
            ranked = new TreeSet<>(Comparator.comparingLong((Row row) -> row.rank(slot))
                .thenComparingLong(row -> row.mesh.terrainTask.serial()).thenComparingLong(row -> row.arrival));
        }

        void offer(Row row) {
            if (initialized && row.mesh.terrainTask != null) pending.add(row);
        }

        long rank(Row row, TerrainOrder order) {
            if (!ranked.contains(row)) {
                assign(row, order);
                pending.remove(row);
            }
            return row.rank(slot);
        }

        private void assign(Row row, TerrainOrder order) {
            long rank = row.score(order);
            if (slot == 0) row.primary = rank;
            else row.secondary = rank;
            ranked.add(row);
        }

        void fill(TerrainOrder order) {
            if (!initialized) {
                // A mixed trim may already have scored the boundary. Index the rest only on first selection.
                boolean partial = !ranked.isEmpty();
                for (Row row : queue) {
                    if (row.mesh.terrainTask == null || partial && ranked.contains(row) || row.mesh.isObsolete()) continue;
                    assign(row, order);
                }
                initialized = true;
                return;
            }
            if (pending.isEmpty()) return;
            var iterator = pending.iterator();
            while (iterator.hasNext()) {
                Row row = iterator.next();
                if (row.mesh.isObsolete()) {
                    iterator.remove();
                    continue;
                }
                assign(row, order);
                iterator.remove();
            }
        }

        void remove(Row row) {
            if (row.mesh.terrainTask != null && !pending.remove(row)) ranked.remove(row);
        }
    }
}
