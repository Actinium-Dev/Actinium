package dhj.embeddedt.embeddium.api.render.chunk;

import org.jetbrains.annotations.Nullable;

/**
 * Return from {@link TerrainPipeline#beginDraw} only when individual draw boundaries or the actual
 * commands are needed. Actinium owns submission. Callbacks must not draw, re-enter rendering or
 * change the draw state. The inherited close releases the batch scope on every exit.
 */
public interface TerrainDrawObserver extends TerrainScope {
    /** Select a member by its zero-based batch index. Adjacent unselected members share one draw range. */
    boolean observe(int index, TerrainBatch.Member member);

    /** Open immediately before the selected member. The scope closes even if issuing the member fails. */
    @Nullable TerrainScope beginMember(int index, TerrainBatch.Member member);

    /**
     * All ranges and member scopes finished successfully. Commands are borrowed only during this call.
     * Discard partial observations if the batch closes without reaching this callback.
     */
    void complete(TerrainDrawCommands commands);

    /** The backend cannot observe these commands. The batch draws normally without member callbacks or complete. */
    void unsupported();
}
