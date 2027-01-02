package dhj.embeddedt.embeddium.impl.gl.device;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainRange;
import dhj.embeddedt.embeddium.impl.render.chunk.data.SectionRenderDataStorage;
import dhj.embeddedt.embeddium.impl.render.chunk.multidraw.TerrainCommands;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlMutableBuffer;
import dhj.embeddedt.embeddium.impl.gl.tessellation.GlPrimitiveType;
import dhj.embeddedt.embeddium.impl.gl.tessellation.GlTessellation;
import dhj.embeddedt.embeddium.impl.model.quad.properties.ModelQuadFacing;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import org.jetbrains.annotations.Nullable;
import com.gtnewhorizons.angelica.glsm.debug.DebugCapabilities;
import java.util.ArrayList;
import java.util.List;

/**
 * A fixed-size queue for building a draw-command list, usable with either direct or indirect multidraw.
 * Concrete subclasses own the storage format the underlying GL call expects, and how to execute it.
 */
public abstract class MultiDrawBatch {
    public static final int MAX_COMMAND_COUNT = (ModelQuadFacing.COUNT * RenderRegion.REGION_SIZE) + 1;

    private final int capacity;

    protected int size;

    protected int maxElementCount;
    private List<SectionCommands> sectionCommands;
    private @Nullable TerrainCommands terrain;

    /** Bind identity checks to nonempty commands before an indirect upload releases its CPU memory. */
    public final void recordSection(SectionRenderDataStorage storage, int sectionIndex, int firstCommand) {
        if (size == firstCommand) return;
        if (storage.tracksTerrain()) {
            if (terrain == null) terrain = new TerrainCommands(storage, 0);
            var range = terrain.record(sectionIndex, firstCommand, size - firstCommand, -1);
            if (range != null) {
                for (int i = firstCommand; i < size; i++) checkTerrainCommand(terrain, range, i);
            }
        }
        recordSection(sectionIndex, firstCommand);
    }

    /** GPU-generated commands are validated during the compute walk. */
    protected void checkTerrainCommand(TerrainCommands commands, TerrainRange range, int index) {
        throw new UnsupportedOperationException("No CPU terrain command layout");
    }

    public final @Nullable TerrainCommands terrainCommands() {
        return terrain;
    }

    /** Identifies commands that the assembler actually emitted for one section. */
    public record SectionCommands(int sectionIndex, int firstCommand, int commandCount) {}

    /** Retains assembled membership in DEBUG artifacts, including batches cached before recording begins. */
    public final void recordSection(int sectionIndex, int firstCommand) {
        if (!DebugCapabilities.isAvailable() || size == firstCommand) return;
        if (sectionCommands == null) sectionCommands = new ArrayList<>();
        sectionCommands.add(new SectionCommands(sectionIndex, firstCommand, size - firstCommand));
    }

    /** Returns actual command membership without exposing mutable diagnostic storage. */
    public final List<SectionCommands> sectionCommands() {
        return sectionCommands == null ? List.of() : List.copyOf(sectionCommands);
    }

    /** Copies a GPU-generated batch's section-to-command-slot mapping. */
    protected final void replaceSectionCommands(List<SectionCommands> commands) {
        sectionCommands = commands.isEmpty() ? null : new ArrayList<>(commands);
    }

    protected MultiDrawBatch(int capacity) {
        // Always allow room for one extra command, to allow branchless tricks
        this.capacity = capacity + 1;
    }

    public final int size() {
        return this.size;
    }

    public final int capacity() {
        return this.capacity;
    }

    public void clear() {
        invalidateTerrainCommands();
        this.terrain = null;
        this.size = 0;
        this.maxElementCount = 0;
        if (sectionCommands != null) sectionCommands.clear();
    }

    protected final void invalidateTerrainCommands() {
        if (terrain != null) terrain.invalidate();
    }

    public abstract void delete(CommandList commandList);

    public final boolean isEmpty() {
        return this.size <= 0;
    }

    public final int getIndexBufferSize() {
        return this.maxElementCount;
    }

    /**
     * Appends one draw command to the batch. If {@code elementCount} is 0, the command is discarded
     * and {@link #size()} does not advance.
     */
    public abstract void appendDrawCommand(int baseVertex, int elementCount, long elementPointer);

    /**
     * Adds {@code additionalElementCount} elements onto the most recently appended command, for
     * coalescing adjacent runs. Only valid when {@code size() > 0}.
     */
    public abstract void mergeIntoLastCommand(int additionalElementCount);

    /**
     * Must be called once assembly of the batch is complete, before the batch is {@link #execute}d for the
     * first time (possibly repeatedly, across frames, if cached).
     */
    public abstract void upload(CommandList commandList);

    /**
     * Whether {@link #upload} puts the commands into a GL buffer owned by this batch, and can therefore take over
     * a buffer that a discarded batch no longer needs.
     */
    public boolean usesGpuBuffer() {
        return false;
    }

    /**
     * Hands this batch an existing GL buffer to upload into, instead of letting it create one. Only valid before
     * {@link #upload} and only for a batch that {@link #usesGpuBuffer()}.
     */
    public void adoptBuffer(GlMutableBuffer buffer) {
        throw new UnsupportedOperationException("This batch keeps no GL buffer");
    }

    /**
     * Takes the GL buffer away from this batch so that {@link #delete(CommandList)} leaves it alive for another batch. The
     * batch cannot be uploaded or executed afterwards.
     *
     * @return the buffer this batch uploaded into, or {@code null} when it has none
     */
    public @Nullable GlMutableBuffer detachBuffer() {
        return null;
    }

    /**
     * Issues the multidraw call for this batch against the currently bound {@code tessellation}.
     */
    public abstract void execute(CommandList commandList, GlTessellation tessellation, GlPrimitiveType primitiveType);
}
