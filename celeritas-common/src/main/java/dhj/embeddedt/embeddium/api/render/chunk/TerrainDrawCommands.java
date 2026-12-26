package dhj.embeddedt.embeddium.api.render.chunk;

/** Read-only access to the submitted command interval during {@link TerrainDrawObserver#complete}. */
public interface TerrainDrawCommands {
    /** Bytes per packed DrawElementsIndirectCommand, in native byte order. */
    int STRIDE = 5 * Integer.BYTES;

    /** Submission path. Only INDIRECT and COMPUTE read commands from a GPU buffer. */
    enum Kind {
        DIRECT, INDIVIDUAL, ANIMATED, INDIRECT, COMPUTE
    }

    /** Fields in indirect buffer order. Only baseVertex is signed. firstIndex counts indices, not bytes. */
    record Command(int count, int instanceCount, int firstIndex, int baseVertex, int baseInstance) {}

    /** Identifies the path used for the entire batch. */
    Kind kind();

    /** Includes zero-count commands written by compute culling. */
    int commandCount();

    /** Read one batch-relative DIRECT, INDIVIDUAL or ANIMATED command from the submitted arrays. */
    Command directCommand(int index);

    /**
     * Copy this INDIRECT or COMPUTE interval into caller-owned OpenGL storage at a byte offset.
     * Reserve commandCount() * STRIDE bytes. The source already includes the batch's command base.
     * The caller owns synchronization before CPU access and the lifetime of the destination.
     */
    void copyIndirectTo(int destinationBuffer, long destinationOffset);
}
