package dhj.embeddedt.embeddium.impl.gl.arena;

import dhj.embeddedt.embeddium.impl.gl.buffer.GlBuffer;
import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import dhj.embeddedt.embeddium.impl.gl.sync.GlFence;

import java.util.ArrayDeque;

/**
 * Holds detached terrain resources until the GPU has finished using them. The renderer owns and uses this queue
 * on the render thread.
 */
public final class TerrainRetirement {
    private final ArrayDeque<FencedResources> fenced = new ArrayDeque<>();
    private Resources pending = new Resources();

    public void retire(GlBufferSegment segment) {
        this.pending.segments.addLast(segment);
    }

    public void retire(GlBuffer buffer) {
        this.pending.buffers.addLast(buffer);
    }

    public void collect(CommandList commands) {
        while (!this.fenced.isEmpty() && this.fenced.getFirst().fence().isCompleted()) {
            this.releaseFirst(commands);
        }
        this.fencePending(commands);
    }

    public void close(CommandList commands) {
        this.fencePending(commands);
        if (!this.fenced.isEmpty()) {
            this.fenced.getLast().fence().awaitCompletion();
        }
        while (!this.fenced.isEmpty()) {
            this.releaseFirst(commands);
        }
    }

    private void fencePending(CommandList commands) {
        if (!this.pending.segments.isEmpty() || !this.pending.buffers.isEmpty()) {
            Resources next = new Resources();
            this.fenced.addLast(new FencedResources(commands.createFence(), this.pending));
            this.pending = next;
        }
    }

    private void releaseFirst(CommandList commands) {
        FencedResources batch = this.fenced.getFirst();
        var resources = batch.resources();
        while (!resources.segments.isEmpty()) {
            GlBufferSegment segment = resources.segments.getFirst();
            if (!segment.getArena().isDeleted()) {
                segment.delete();
            }
            resources.segments.removeFirst();
        }
        while (!resources.buffers.isEmpty()) {
            commands.deleteBuffer(resources.buffers.getFirst());
            resources.buffers.removeFirst();
        }
        batch.fence().delete();
        this.fenced.removeFirst();
    }

    private static final class Resources {
        private final ArrayDeque<GlBufferSegment> segments = new ArrayDeque<>();
        private final ArrayDeque<GlBuffer> buffers = new ArrayDeque<>();
    }

    private record FencedResources(GlFence fence, Resources resources) {
    }
}
