package dhj.embeddedt.embeddium.impl.render.chunk.lists;

import java.util.List;

public interface SectionTicker {
    void tickVisibleRenders();
    void onRenderListUpdated(List<ChunkRenderList> renderLists);

    /** Called on the render thread with the current view's filtered sections. */
    default void onTerrainListUpdated(List<ChunkRenderList> renderLists) {
        onRenderListUpdated(renderLists);
    }

    default String getDebugString() {
        return "";
    }
}
