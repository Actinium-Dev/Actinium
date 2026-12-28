package dhj.embeddedt.embeddium.api.render.chunk;

import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import org.jetbrains.annotations.Nullable;

/** Render-thread operations scoped to a single renderer. Section arguments are matched by identity. */
public interface TerrainAccess {
    /** Find a currently attached section by signed section coordinates. */
    @Nullable RenderSection section(int x, int y, int z);

    /** Resume a waiting request only if the same section remains attached. */
    void wake(RenderSection section);

    /** Offer existing build demand for scheduling without marking the section visible. */
    void offer(RenderSection section);

    /** Invalidate the snapshot and schedule new geometry regardless of {@link TerrainPipeline#needsRebuild}. */
    void rebuild(RenderSection section, boolean important);

    /** Invalidate a cached input, including a neighbor outside the active render window. */
    void invalidate(int x, int y, int z);

    /** First section height of the active window. */
    int minSection();

    /** Exclusive upper section height of the active window. */
    int maxSectionExclusive();

    /** Snapshot the current pass allocation, or null if the section has no such live mesh. */
    @Nullable TerrainRange range(RenderSection section, TerrainRenderPass pass);
}
