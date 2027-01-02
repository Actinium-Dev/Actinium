package dhj.embeddedt.embeddium.api.render.chunk;

import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;

/** Read-only view borrowed during the draw scope and again during the successful submission callback. */
public interface TerrainBatch {
    /** Number of sections with command intervals, including intervals later zeroed by compute culling. */
    int memberCount();

    /** Return the member in submission order, using a zero-based index. */
    Member member(int index);

    /** First command in the compute output buffer, or zero for CPU-assembled batches. */
    int commandBase();

    /** Number of commands reserved for this draw, including GPU-culled commands with zero element count. */
    int commandCount();

    /**
     * One contiguous interval of commands in a terrain batch.
     *
     * @param section section instance that owns the geometry
     * @param range bindings checked immediately before this draw
     * @param firstCommand zero-based offset relative to the batch's command base
     * @param commandCount number of commands contributed by this section
     * @param computeSlot section metadata slot used by the compute walk, or -1 on the CPU path
     */
    record Member(RenderSection section, TerrainRange range, int firstCommand, int commandCount, int computeSlot) {}
}
