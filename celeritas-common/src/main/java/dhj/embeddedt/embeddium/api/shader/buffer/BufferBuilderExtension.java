package dhj.embeddedt.embeddium.api.shader.buffer;

import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import net.minecraft.block.state.IBlockState;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/** Exposes the per-quad shader metadata that vanilla BufferBuilder does not retain. */
public interface BufferBuilderExtension {
    void actinium$setActiveQuadContext(@Nullable VanillaQuadContext context);

    /** Latches the block's metadata without creating a context until a raw quad is recorded. */
    void actinium$setPendingQuadContext(int localX, int localY, int localZ, int blockStateId, short renderType,
                                       byte lightValue, @Nullable IBlockState deferredState,
                                       boolean allowRenderPassOptimization, @Nullable Material material);

    List<VanillaQuadContext> actinium$consumeQuadContexts();

    /** Copies the pending contexts for storage beside a reusable vertex cache. */
    List<VanillaQuadContext> actinium$copyQuadContexts();

    /** Appends contexts in the same order as raw vertex quads appended to this builder. */
    void actinium$appendQuadContexts(List<VanillaQuadContext> contexts);

    boolean actinium$isDrawing();

    void actinium$discard();
}
