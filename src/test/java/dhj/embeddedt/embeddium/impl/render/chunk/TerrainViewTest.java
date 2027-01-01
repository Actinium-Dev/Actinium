package dhj.embeddedt.embeddium.impl.render.chunk;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainOrder;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainView;
import dhj.embeddedt.embeddium.impl.render.chunk.data.MinecraftBuiltRenderSectionData;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.RenderListManager;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.SectionGraph;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.AsyncOcclusionMode;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.VisibilityEncoding;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.chunk.region.TestRegions;
import dhj.embeddedt.embeddium.impl.render.chunk.sprite.GenericSectionSpriteTicker;
import dhj.embeddedt.embeddium.impl.render.viewport.Viewport;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerrainViewTest {
    private final SectionGraph graph = new SectionGraph(0, 1, AsyncOcclusionMode.NONE, false, false);
    private final List<RenderSection> spriteSources = new ArrayList<>();
    private final RenderListManager lists = new RenderListManager(graph, false, AsyncOcclusionMode.NONE,
        new GenericSectionSpriteTicker<RenderSection>(spriteSources::add));
    private final Viewport viewport = new Viewport((x0, y0, z0, x1, y1, z1) -> true, new Vector3d(8, 8, 8));
    private final RenderRegion region = TestRegions.create(0);
    private final RenderSection near = add(0);
    private final RenderSection far = add(1);
    private final TerrainView primary = new TerrainView(1, viewport, 1, true, false, false);
    private long epoch;
    private RenderRegion hiddenRegion;
    private boolean reuseVisibility;
    private int visibilityChecks;
    private Runnable duringEpoch;
    private int epochReads;

    TerrainViewTest() {
        lists.setTerrainPipeline(new TerrainPipeline() {
            @Override
            public TerrainOrder order(TerrainOrder.Stage stage, boolean blocking) {
                return (section, type, work, priority, sequence) -> -section.getChunkX();
            }

            @Override public long viewEpoch() {
                epochReads++;
                if (duringEpoch != null) {
                    var action = duringEpoch;
                    duringEpoch = null;
                    action.run();
                }
                return epoch;
            }

            @Override
            public boolean visible(TerrainView view, RenderSection section) {
                visibilityChecks++;
                return section.getRegion() != hiddenRegion && (epoch != 0 || (view.primary() ? section == near : section == far));
            }

            @Override
            public boolean canReuseVisibility(TerrainView previous, TerrainView current) {
                return reuseVisibility && previous.primary() && current.primary();
            }
        });
        lists.prepareSearchWindow(64, viewport);
        lists.setTerrainView(primary);
    }

    @AfterEach
    void release() {
        lists.destroy();
        graph.destroy();
    }

    @Test
    void rankingPrecedesTheInitialBuildLimitAndWaitingDoesNotOccupyASlot() {
        search(1);
        var rebuilds = lists.getRebuildLists();
        assertTrue(rebuilds.hasAdditionalUpdates());
        assertSame(far, rebuilds.byUpdateType().get(ChunkUpdateType.INITIAL_BUILD).dequeue());
        far.terrain().waiting = true;
        search(2);
        rebuilds = lists.getRebuildLists();
        assertFalse(rebuilds.hasAdditionalUpdates());
        assertSame(near, rebuilds.byUpdateType().get(ChunkUpdateType.INITIAL_BUILD).dequeue());
    }

    @Test
    void unchangedSelectionRetainsTheCameraLifetimeAndRefreshesAfterAnyInputChange() {
        reuseVisibility = true;
        search(1);
        var original = lists.getRenderLists();
        int checks = visibilityChecks;
        assertTrue(checks > 0);
        var next = new TerrainView(2, viewport, 2, true, false, false);
        lists.setTerrainView(next);
        assertFalse(original.terrainCurrent());
        var current = lists.getRenderLists();
        assertNotSame(original, current);
        assertSame(next, current.terrainView());
        assertTrue(current.terrainCurrent());
        assertSame(original.getRegion(0), current.getRegion(0));
        assertEquals(checks, visibilityChecks);

        lists.setTerrainView(new TerrainView(3, viewport, 3, false, false, true));
        assertSame(far, lists.getRenderLists().getRegion(0).terrainSection(far.getSectionIndex()));
        assertTrue(visibilityChecks > checks);
        lists.setTerrainView(next);
        lists.getRenderLists();
        checks = visibilityChecks;
        epoch++;
        lists.setTerrainView(primary);
        assertSame(far, lists.getRenderLists().getRegion(0).terrainSection(far.getSectionIndex()));
        assertTrue(visibilityChecks > checks);

        checks = visibilityChecks;
        lists.setTerrainView(next);
        lists.invalidateTerrainLists(true);
        lists.getRenderLists();
        assertTrue(visibilityChecks > checks);
    }

    @Test
    void anEpochChangeDerivesFromTheOriginalSearchAndInvalidatesPreparedCommands() {
        search(1);
        var first = lists.getRenderLists();
        assertSame(first, lists.getRenderLists());
        assertTrue(first.terrainCurrent());
        assertEquals(1, first.getRegion(0).getSectionsWithGeometryCount());
        assertNull(first.getRegion(0).terrainSection(far.getSectionIndex()));
        epoch++;
        assertFalse(first.terrainCurrent());
        var second = lists.getRenderLists();
        assertNotSame(first, second);
        assertSame(far, second.getRegion(0).terrainSection(far.getSectionIndex()));
        assertEquals(2, second.getRegion(0).getSectionsWithGeometryCount());
        far.terrain().geometryId++;
        assertNull(second.getRegion(0).terrainSection(far.getSectionIndex()));
        assertSame(near, second.getRegion(0).terrainSection(near.getSectionIndex()));
    }

    @Test
    void epochCallbackCannotCertifyAnUnpublishedViewAtTheSameEpoch() {
        search(1);
        var original = lists.getRenderLists();
        int reads = epochReads;
        assertTrue(original.terrainCurrent());
        assertEquals(reads + 1, epochReads);

        duringEpoch = () -> lists.setTerrainView(new TerrainView(2, viewport, 2, false, false, true));
        assertFalse(original.terrainCurrent());
        var next = lists.getRenderLists();
        assertNotSame(original, next);
        assertTrue(next.terrainCurrent());

        duringEpoch = () -> lists.setTerrainPipeline(new TerrainPipeline() {});
        assertFalse(next.terrainCurrent());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void neitherFilteredNorSharedListsExposeMutableDrawOrder(boolean includeAll) {
        epoch = includeAll ? 1 : 0;
        search(1);
        var prepared = lists.getRenderLists();
        var list = prepared.getRegion(0);
        int first = list.geometrySectionIndex(0);
        int count = list.getSectionsWithGeometryCount();
        assertEquals(includeAll ? 2 : 1, count);
        var copy = list.getSectionsWithGeometry();
        assertTrue(list.matchesGeometry(copy));
        copy[0] = (byte) (first + 1);
        assertFalse(list.matchesGeometry(copy));
        assertThrows(IllegalStateException.class, () -> list.add(far));
        assertThrows(IllegalStateException.class, () -> list.add(near.getSectionIndex(), 0));
        assertThrows(IllegalStateException.class, list::reset);
        assertThrows(UnsupportedOperationException.class, () -> prepared.getPasses().clear());
        var draw = lists.getRenderLists();
        assertSame(prepared, draw);
        assertEquals(first, draw.getRegion(0).geometrySectionIndex(0));
        assertEquals(count, draw.getRegion(0).getSectionsWithGeometryCount());
        assertSame(near, draw.getRegion(0).terrainSection(near.getSectionIndex()));
    }

    @Test
    void filteringALaterRegionPreservesThePrefixAndCanRestoreTheCompleteSearch() {
        add(TestRegions.create(-1, 0, 0, 1), -1);
        epoch++;
        lists.startGraphUpdate(viewport, 1, 2, 64, false, 1);
        var full = lists.getRenderLists();
        assertEquals(2, full.getNumRegions());
        hiddenRegion = full.getRegion(1).getRegion();
        epoch++;
        var filtered = lists.getRenderLists();
        assertEquals(1, filtered.getNumRegions());
        assertSame(full.getRegion(0), filtered.getRegion(0));
        assertFalse(full.terrainCurrent());
        hiddenRegion = null;
        epoch++;
        var restored = lists.getRenderLists();
        assertEquals(2, restored.getNumRegions());
        assertSame(full.getRegion(1), restored.getRegion(1));
        assertFalse(filtered.terrainCurrent());
    }

    @Test
    void nestedSearchesPreserveParentVisibilityAndOnlyReplayTheSelectedSprites() {
        search(1);
        assertTrue(lists.isSectionVisible(0, 0, 0));
        lists.tickVisibleRenders();
        assertEquals(List.of(near), spriteSources);
        spriteSources.clear();
        try (var parent = lists.saveTerrainView()) {
            lists.setTerrainView(new TerrainView(2, viewport, 2, false, false, true));
            search(2);
            lists.tickVisibleRenders();
            assertEquals(List.of(far), spriteSources);
            spriteSources.clear();
            var other = new Viewport((x0, y0, z0, x1, y1, z1) -> true, new Vector3d(2048, 8, 8));
            try (var child = lists.saveTerrainView()) {
                lists.setTerrainView(new TerrainView(3, other, 3, false, false, true));
                lists.prepareSearchWindow(64, other);
                for (int frame = 3; frame < 7; frame++) {
                    lists.startGraphUpdate(other, frame, 1, 64, false, 1);
                    assertFalse(lists.isSectionVisible(0, 0, 0));
                }
                lists.tickVisibleRenders();
                assertTrue(spriteSources.isEmpty());
            }
            assertTrue(lists.isSectionVisible(0, 0, 0));
        }
        assertTrue(lists.isSectionVisible(0, 0, 0));
        lists.tickVisibleRenders();
        assertEquals(List.of(near), spriteSources);
    }

    @Test
    void repeatedNestedSearchesDoNotReuseTheEnclosingListsOrTheirRebuildQueue() {
        search(1);
        var parent = lists.getRenderLists();
        var parentDemand = lists.getRebuildLists();
        try (var ignored = lists.saveTerrainView()) {
            lists.setTerrainView(new TerrainView(2, viewport, 2, false, false, true));
            assertFalse(parent.terrainCurrent());
            assertTrue(lists.getRebuildLists().isEmpty());
            for (int frame = 2; frame <= 5; frame++) {
                search(frame);
                var nested = lists.getRenderLists();
                assertSame(far, nested.getRegion(0).terrainSection(far.getSectionIndex()));
                assertNull(nested.getRegion(0).terrainSection(near.getSectionIndex()));
            }
        }
        assertSame(parent, lists.getRenderLists());
        assertTrue(parent.terrainCurrent());
        assertSame(near, parent.getRegion(0).terrainSection(near.getSectionIndex()));
        assertSame(parentDemand, lists.getRebuildLists());
        assertSame(far, parentDemand.byUpdateType().get(ChunkUpdateType.INITIAL_BUILD).dequeue());
    }

    private void search(int frame) {
        lists.startGraphUpdate(viewport, frame, 1, 64, false, 1);
    }

    private RenderSection add(int x) {
        return add(region, x);
    }

    private RenderSection add(RenderRegion region, int x) {
        var section = new RenderSection(region, x, 0, 0);
        section.attachTerrain(new TerrainSection());
        region.addSection(section);
        var info = new MinecraftBuiltRenderSectionData<RenderSection, Object>();
        info.animatedSprites.add(section);
        info.bake();
        info.hasBlockGeometry = true;
        info.visibilityData = VisibilityEncoding.EVERYTHING;
        section.setInfo(info);
        section.setPendingUpdate(ChunkUpdateType.INITIAL_BUILD);
        graph.attachRenderSection(section);
        return section;
    }
}
