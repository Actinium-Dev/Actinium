package dhj.embeddedt.embeddium.impl.render.chunk.compile.executor;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainOrder;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import dhj.embeddedt.embeddium.impl.render.chunk.TerrainTask;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ReferenceLinkedOpenHashSet;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Native order with a tournament over the leading run of interchangeable jobs. Writers edit the tree
 * in place unless a ranker has borrowed its root outside the executor lock. While a reader is active,
 * rotations and updates copy only the affected paths.
 */
final class TerrainClaimIndex {
    private final TerrainPipeline pipeline;
    private final ConcurrentLinkedQueue<ChunkJobTyped<?, ?>> pendingCancellations = new ConcurrentLinkedQueue<>();
    private int readers;
    private long checkedPosition, checkedSequence;
    private boolean checked;
    private ReferenceLinkedOpenHashSet<ChunkJobTyped<?, ?>> cancelled;
    private Node root;
    private Object recentKey, otherKey;
    private Token recent, other;

    TerrainClaimIndex(TerrainPipeline pipeline) {
        this.pipeline = pipeline;
    }

    void add(ChunkJobTyped<?, ?> job, long position) {
        this.root = insert(this.root, entry(job, position));
        job.indexed = true;
    }

    void cancelled(ChunkJobTyped<?, ?> job) {
        pendingCancellations.add(job);
    }

    void acceptCancellations() {
        ChunkJobTyped<?, ?> job;
        while ((job = pendingCancellations.peek()) != null) {
            // A cancellation may arrive before its submission has been absorbed into the tree.
            if (job.queuedIn == this && !job.indexed) break;
            pendingCancellations.poll();
            if (job.queuedIn != this) continue;
            markCancelled(job);
            if (job.submittedTo != null) job.submittedTo.markCancelled(job);
        }
    }

    private void markCancelled(ChunkJobTyped<?, ?> job) {
        if (cancelled == null) cancelled = new ReferenceLinkedOpenHashSet<>();
        cancelled.add(job);
    }

    @Nullable ChunkJobTyped<?, ?> firstCancelled() {
        return cancelled == null || cancelled.isEmpty() ? null : cancelled.first();
    }

    Node borrow() {
        readers++;
        return root;
    }

    void release() {
        readers--;
    }

    /**
     * Work can become stale without a cancellation callback. Advance one independent cursor per
     * claim so low-ranked snapshots cannot be retained indefinitely by an unchanged rank key.
     */
    ChunkJobTyped<?, ?> nextValidation() {
        Entry next = null;
        if (checked) {
            for (Node node = root; node != null;) {
                Entry item = node.entry;
                if (item.position > checkedPosition || item.position == checkedPosition && item.job.sequence > checkedSequence) {
                    next = item;
                    node = node.left;
                } else {
                    node = node.right;
                }
            }
        }
        if (next == null) next = root.first;
        checked = true;
        checkedPosition = next.position;
        checkedSequence = next.job.sequence;
        return next.job;
    }

    static @Nullable Score obsolete(ChunkJobTyped<?, ?> job) {
        try {
            var task = job.terrainTask();
            if (!job.claimed && (job.isCancelled() || task != null && !task.valid())) {
                return new Score(job, 0, null, null, true);
            }
            return null;
        } catch (RuntimeException | Error failure) {
            return new Score(job, 0, null, failure, true);
        }
    }

    private Entry entry(ChunkJobTyped<?, ?> job, long position) {
        TerrainTask task = job.terrainTask();
        return new Entry(job, position, task != null && task.pipeline() == pipeline ? task : null);
    }

    /** Build the collector tree in registration order without copying the list or replaying insertions. */
    void register(ObjectArrayList<ChunkJob> jobs, int start, TerrainClaimIndex owner) {
        int size = 0;
        for (int i = start; i < jobs.size(); i++) {
            if (jobs.get(i) instanceof ChunkJobTyped<?, ?> job && job.queuedIn == owner && job.indexed) {
                if (job.submittedTo != null) throw new IllegalStateException("A terrain job has two waiting collectors");
                size++;
            }
        }
        class Registrations {
            int cursor = start;

            @Nullable Node build(int count) {
                if (count == 0) return null;
                Node left = build(count / 2);
                while (cursor < jobs.size()) {
                    int position = cursor++;
                    if (!(jobs.get(position) instanceof ChunkJobTyped<?, ?> job) || job.queuedIn != owner || !job.indexed) continue;
                    job.submittedTo = TerrainClaimIndex.this;
                    job.submittedPosition = position;
                    if (job.isCancelled()) markCancelled(job);
                    return new Node(entry(job, position), left, build(count - count / 2 - 1));
                }
                throw new IllegalStateException("Missing terrain job registration");
            }
        }
        root = new Registrations().build(size);
    }

    void drain(Collection<ChunkJob> jobs) {
        if (root != null) root.drain(jobs);
        root = null;
        pendingCancellations.clear();
        cancelled = null;
        recentKey = otherKey = null;
    }

    void remove(ChunkJobTyped<?, ?> job, long position) {
        this.root = remove(this.root, job, position);
        if (cancelled != null) cancelled.remove(job);
        if (root == null) {
            checked = false;
            recentKey = otherKey = null;
            recent = other = null;
        }
    }

    @Nullable Node root() {
        return root;
    }

    @Nullable ChunkJobTyped<?, ?> first() {
        return root == null ? null : root.first.job;
    }

    /** Keep alternating policies hot without retaining earlier client snapshots on individual jobs. */
    @Nullable Token token(@Nullable Object key) {
        if (key == null) return null;
        if (key != recentKey) {
            Token next = key == otherKey ? other : new Token(recent == null || !recent.second);
            otherKey = recentKey;
            other = recent;
            recentKey = key;
            recent = next;
        }
        return recent;
    }

    record Token(boolean second) {}

    private static final class Entry {
        final ChunkJobTyped<?, ?> job;
        final long position;
        final TerrainTask task;
        volatile Score primary, secondary;

        Entry(ChunkJobTyped<?, ?> job, long position, @Nullable TerrainTask task) {
            this.job = job;
            this.position = position;
            this.task = task;
        }

        boolean groupsWith(Entry other) {
            if (task == null || other.task == null || job.deferredFinish != other.job.deferredFinish) return false;
            if (job.priority != other.job.priority && (job.priority < 0 || other.job.priority < 0)) return false;
            return task.type().isImportant() == other.task.type().isImportant() && task.type().isSort() == other.task.type().isSort();
        }

        Score score(TerrainOrder order, Token token) {
            Score known = token.second ? secondary : primary;
            if (known != null && known.token == token) return known;
            Selection selection = new Selection();
            selection.consider(this, order);
            Score scored = selection.result(token);
            if (!scored.invalid) {
                if (token.second) secondary = scored;
                else primary = scored;
            }
            return scored;
        }
    }

    /** A policy without a reusable key needs only one running minimum for its entire selection. */
    private static final class Selection {
        ChunkJobTyped<?, ?> best;
        long bestRank;
        Throwable failure;
        boolean invalid;

        void consider(Entry entry, TerrainOrder order) {
            var job = entry.job;
            var task = entry.task;
            if (task == null) {
                best = job;
                return;
            }
            try {
                if (job.claimed || job.isCancelled() || !task.valid()) {
                    best = job;
                    invalid = true;
                    return;
                }
                long rank = order.rank(task.section(), task.type(), task.work(), job.priority, job.sequence);
                if (best == null || rank < bestRank || rank == bestRank && job.sequence < best.sequence) {
                    best = job;
                    bestRank = rank;
                }
            } catch (RuntimeException | Error cause) {
                best = job;
                invalid = true;
                failure = cause;
            }
        }

        Score result(@Nullable Token token) {
            return new Score(best, bestRank, token, failure, invalid);
        }
    }

    record Score(ChunkJobTyped<?, ?> job, long rank, @Nullable Token token, @Nullable Throwable failure, boolean invalid) {
        Score better(Score other) {
            if (other.invalid || other.rank < rank || other.rank == rank && other.job.sequence < job.sequence) return other;
            return this;
        }
    }

    static final class Node {
        private Entry entry, first;
        private Node left, right;
        private int height;
        private boolean joinsLeft, joinsRight, uniform;
        private volatile Score primary, secondary;

        Node(Entry entry, @Nullable Node left, @Nullable Node right) {
            reset(entry, left, right);
        }

        private void reset(Entry entry, @Nullable Node left, @Nullable Node right) {
            this.entry = entry;
            this.left = left;
            this.right = right;
            this.height = 1 + Math.max(height(left), height(right));
            this.first = left == null ? entry : left.first;
            this.joinsLeft = left == null || left.uniform && entry.groupsWith(first);
            this.joinsRight = joinsLeft && (right == null || entry.groupsWith(right.first));
            this.uniform = joinsRight && (right == null || right.uniform);
            primary = secondary = null;
        }

        Score select(TerrainOrder order, @Nullable Token token) {
            if (token == null) {
                Selection selection = new Selection();
                selectFresh(order, selection);
                return selection.result(null);
            }
            Score known = token.second ? secondary : primary;
            if (known != null && known.token == token) return known;
            Score best = left == null ? null : left.select(order, token);
            if (joinsLeft && (best == null || !best.invalid)) {
                Score here = entry.score(order, token);
                best = best == null ? here : best.better(here);
                if (joinsRight && right != null && !best.invalid) best = best.better(right.select(order, token));
            }
            if (!best.invalid) {
                if (token.second) secondary = best;
                else primary = best;
            }
            return best;
        }

        private void selectFresh(TerrainOrder order, Selection selection) {
            if (left != null) left.selectFresh(order, selection);
            if (!joinsLeft || selection.invalid) return;
            selection.consider(entry, order);
            if (joinsRight && right != null && !selection.invalid) right.selectFresh(order, selection);
        }

        /** An arrival in another lane may split the previous prefix without becoming the new head. */
        boolean admits(ChunkJobTyped<?, ?> job) {
            if (first.job == job) return true;
            if (!joinsLeft) return left.admits(job);
            if (compare(job.priority, job, entry) <= 0) return true;
            return joinsRight && right != null && right.admits(job);
        }

        void drain(Collection<ChunkJob> jobs) {
            if (left != null) left.drain(jobs);
            entry.job.indexed = false;
            entry.job.queuedIn = null;
            if (entry.job.submittedTo != null) {
                entry.job.submittedTo.root = null;
                entry.job.submittedTo.cancelled = null;
                entry.job.submittedTo = null;
            }
            entry.job.claimed = true;
            jobs.add(entry.job);
            if (right != null) right.drain(jobs);
        }

        void unregister() {
            if (left != null) left.unregister();
            entry.job.submittedTo = null;
            if (right != null) right.unregister();
        }
    }

    private static int compare(long position, ChunkJobTyped<?, ?> job, Entry entry) {
        int result = Long.compare(position, entry.position);
        return result != 0 ? result : Long.compare(job.sequence, entry.job.sequence);
    }

    private static int height(@Nullable Node node) {
        return node == null ? 0 : node.height;
    }

    private Node insert(@Nullable Node node, Entry entry) {
        if (node == null) return new Node(entry, null, null);
        int cmp = compare(entry.position, entry.job, node.entry);
        if (cmp < 0) return balance(node, node.entry, insert(node.left, entry), node.right);
        if (cmp > 0) return balance(node, node.entry, node.left, insert(node.right, entry));
        throw new IllegalStateException("Duplicate terrain job");
    }

    private @Nullable Node remove(Node node, ChunkJobTyped<?, ?> job, long position) {
        int cmp = compare(position, job, node.entry);
        if (cmp < 0) return balance(node, node.entry, remove(node.left, job, position), node.right);
        if (cmp > 0) return balance(node, node.entry, node.left, remove(node.right, job, position));
        if (node.entry.job != job) throw new IllegalStateException("Terrain queue owner changed");
        if (node.left == null) return node.right;
        if (node.right == null) return node.left;
        Entry successor = node.right.first;
        return balance(node, successor, node.left, remove(node.right, successor.job, successor.position));
    }

    private Node rewrite(Node node, Entry entry, @Nullable Node left, @Nullable Node right) {
        if (readers != 0) return new Node(entry, left, right);
        node.reset(entry, left, right);
        return node;
    }

    private Node balance(Node node, Entry entry, @Nullable Node left, @Nullable Node right) {
        int delta = height(left) - height(right);
        if (delta > 1) {
            if (height(left.left) >= height(left.right)) {
                return rewrite(left, left.entry, left.left, rewrite(node, entry, left.right, right));
            }
            Node middle = left.right;
            return rewrite(middle, middle.entry, rewrite(left, left.entry, left.left, middle.left),
                rewrite(node, entry, middle.right, right));
        }
        if (delta < -1) {
            if (height(right.right) >= height(right.left)) {
                return rewrite(right, right.entry, rewrite(node, entry, left, right.left), right.right);
            }
            Node middle = right.left;
            return rewrite(middle, middle.entry, rewrite(node, entry, left, middle.left),
                rewrite(right, right.entry, middle.right, right.right));
        }
        return rewrite(node, entry, left, right);
    }
}
