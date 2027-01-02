package dhj.embeddedt.embeddium.api.render.chunk;

import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkTaskOutput;
import org.jetbrains.annotations.Nullable;

/** State owned by one executor job. A deferred build and its finish are separate jobs. */
@FunctionalInterface
public interface TerrainJob {
    /**
     * Called once on the completing thread immediately before delivery. A cancelled, failed or handed-off
     * job delivers null. The returned scope follows the output until its native data is deleted, or closes
     * immediately when no output was produced.
     */
    @Nullable TerrainScope delivered(@Nullable ChunkTaskOutput output);
}
