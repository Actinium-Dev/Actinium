package dhj.embeddedt.embeddium.impl.render.chunk.multidraw;

import dhj.embeddedt.embeddium.impl.gl.buffer.GlMutableBuffer;
import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import dhj.embeddedt.embeddium.impl.gl.device.MultiDrawBatch;
import dhj.embeddedt.embeddium.impl.gl.tessellation.GlTessellation;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderList;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

public class CachedBatch {
    private final @Nullable MultiDrawBatch batch;

    private final @Nullable GlTessellation tessellation;
    private final List<PageBatch> pageBatches;

    private final byte[] sections;

    private final int cameraMinX, cameraMaxX;
    private final int cameraMinY, cameraMaxY;
    private final int cameraMinZ, cameraMaxZ;

    public CachedBatch(@Nullable MultiDrawBatch batch,
                       @Nullable GlTessellation tessellation,
                       byte[] sections, int sectionCount,
                       int cameraMinX, int cameraMaxX,
                       int cameraMinY, int cameraMaxY,
                       int cameraMinZ, int cameraMaxZ) {
        this(batch, tessellation, List.of(), Arrays.copyOf(sections, sectionCount),
                cameraMinX, cameraMaxX, cameraMinY, cameraMaxY, cameraMinZ, cameraMaxZ);
    }

    CachedBatch(@Nullable MultiDrawBatch batch, @Nullable GlTessellation tessellation,
                List<PageBatch> pageBatches, byte[] sectionSnapshot,
                int cameraMinX, int cameraMaxX, int cameraMinY, int cameraMaxY, int cameraMinZ, int cameraMaxZ) {
        this.batch = batch;
        this.tessellation = tessellation;
        this.pageBatches = pageBatches;
        this.sections = sectionSnapshot;
        this.cameraMinX = cameraMinX;
        this.cameraMaxX = cameraMaxX;
        this.cameraMinY = cameraMinY;
        this.cameraMaxY = cameraMaxY;
        this.cameraMinZ = cameraMinZ;
        this.cameraMaxZ = cameraMaxZ;
    }

    public boolean isValidFor(byte[] sections, int sectionCount, int cameraX, int cameraY, int cameraZ) {
        return containsCamera(cameraX, cameraY, cameraZ) && sectionCount == this.sections.length
                && Arrays.equals(this.sections, 0, sectionCount, sections, 0, sectionCount);
    }

    /** Compare a captured list without copying its geometry on every cache hit. */
    public boolean isValidFor(ChunkRenderList list, int cameraX, int cameraY, int cameraZ) {
        return containsCamera(cameraX, cameraY, cameraZ) && list.matchesGeometry(this.sections);
    }

    private boolean containsCamera(int cameraX, int cameraY, int cameraZ) {
        return cameraX >= this.cameraMinX && cameraX < this.cameraMaxX
                && cameraY >= this.cameraMinY && cameraY < this.cameraMaxY
                && cameraZ >= this.cameraMinZ && cameraZ < this.cameraMaxZ;
    }

    public @Nullable MultiDrawBatch getBatch() {
        return this.batch;
    }

    /**
     * {@return the tessellation this batch draws through, prepared for the pass it was assembled for}
     */
    public @Nullable GlTessellation getTessellation() {
        return this.tessellation;
    }

    /**
     * Takes the GL buffer this batch uploaded into away from it, so a rebuilt batch can take it over and
     * {@link #delete(CommandList)} leaves it alive.
     *
     * @return the buffer, or {@code null} when this cached batch has no GL buffer of its own
     */
    public @Nullable GlMutableBuffer detachBuffer() {
        return this.batch != null ? this.batch.detachBuffer() : null;
    }

    /** Returns the ordered draws for a region that uses multiple vertex buffers. */
    public List<PageBatch> getPageBatches() {
        return this.pageBatches;
    }

    public void detachBuffers(Consumer<GlMutableBuffer> consumer) {
        var buffer = this.detachBuffer();
        if (buffer != null) consumer.accept(buffer);
        for (var draw : this.pageBatches) {
            buffer = draw.batch().detachBuffer();
            if (buffer != null) consumer.accept(buffer);
        }
    }

    public void delete(CommandList commands) {
        if (this.batch != null) {
            this.batch.delete(commands);
        }
        for (var draw : this.pageBatches) {
            draw.batch().delete(commands);
        }
    }

    /** Draws a consecutive set of sections using the same geometry page. */
    public record PageBatch(MultiDrawBatch batch, GlTessellation tessellation, RenderRegion.GeometryPage page) {}
}
