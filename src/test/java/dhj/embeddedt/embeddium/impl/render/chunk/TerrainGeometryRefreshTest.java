package dhj.embeddedt.embeddium.impl.render.chunk;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainView;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.data.BuiltRenderSectionData;
import dhj.embeddedt.embeddium.impl.render.chunk.data.MinecraftBuiltRenderSectionData;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.RenderListManager;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.SectionGraph;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.AsyncOcclusionMode;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.VisibilityEncoding;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.chunk.region.TestRegions;
import dhj.embeddedt.embeddium.impl.render.chunk.sorting.SortState;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import dhj.embeddedt.embeddium.impl.render.viewport.Viewport;
import dhj.embeddedt.embeddium.impl.util.iterator.ByteIterator;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class TerrainGeometryRefreshTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void previousFrameVisibilityUsesNewlyPublishedGeometryBeforeTheNextSearchJoins(boolean shadow) {
        try (var fixture = new Fixture(shadow)) {
            var near = fixture.add(0, 10, geometry());
            var emptyFirst = fixture.add(1, 0, RenderSection.EMPTY_DATA);
            var emptySecond = fixture.add(2, 0, RenderSection.EMPTY_DATA);
            var far = fixture.add(3, 11, geometry());
            fixture.passes.add(fixture.solid);
            fixture.search(1);
            fixture.lists.finishPreviousGraphUpdate();

            var first = fixture.lists.getRenderLists();
            var firstRegion = first.getRegion(0);
            assertOrder(firstRegion.sectionsWithGeometryIterator(), near, far);
            assertNull(firstRegion.terrainSection(emptyFirst.getSectionIndex()));
            assertTrue(first.hasPass(fixture.solid));

            fixture.publish(near, 20, geometry());
            fixture.publish(emptyFirst, 21, details(emptyFirst));
            fixture.publish(emptySecond, 22, details(emptySecond));
            fixture.sort(emptyFirst);
            fixture.sort(emptySecond);
            fixture.passes.clear();
            fixture.passes.add(fixture.translucent);
            fixture.lists.invalidateTerrainLists(true);
            fixture.search(2);

            assertEquals(1, fixture.lists.getLastUpdatedFrame());
            assertFalse(first.terrainCurrent());
            assertNull(firstRegion.terrainSection(near.getSectionIndex()));
            assertSame(far, firstRegion.terrainSection(far.getSectionIndex()));

            var current = fixture.lists.getRenderLists();
            var currentRegion = current.getRegion(0);
            assertTrue(current.terrainCurrent());
            assertFalse(current.hasPass(fixture.solid));
            assertTrue(current.hasPass(fixture.translucent));
            assertOrder(currentRegion.sectionsWithGeometryIterator(), near, emptyFirst, emptySecond, far);
            assertOrder(currentRegion.sectionsWithSpritesIterator(), emptyFirst, emptySecond);
            assertOrder(currentRegion.sectionsWithEntitiesIterator(), emptyFirst, emptySecond);
            assertOrder(currentRegion.sectionsNeedingDynamicSortIterator(), emptyFirst, emptySecond);
            assertSame(near, currentRegion.terrainSection(near.getSectionIndex()));
            assertSame(emptyFirst, currentRegion.terrainSection(emptyFirst.getSectionIndex()));
            assertSame(emptySecond, currentRegion.blockEntitySection(emptySecond.getSectionIndex()));
            assertSame(far, currentRegion.terrainSection(far.getSectionIndex()));
            assertOrder(firstRegion.sectionsWithGeometryIterator(), near, far);

            fixture.lists.finishPreviousGraphUpdate();
            assertEquals(2, fixture.lists.getLastUpdatedFrame());
            assertFalse(current.terrainCurrent());
            var nextRegion = fixture.lists.getRenderLists().getRegion(0);
            assertOrder(nextRegion.sectionsWithGeometryIterator(), near, emptyFirst, emptySecond, far);
            assertSame(emptyFirst, nextRegion.terrainSection(emptyFirst.getSectionIndex()));
        }
    }

    @Test
    void nestedPublicationRollbackAndSlotReplacementUseTheOriginalSectionLifetime() {
        try (var fixture = new Fixture(false)) {
            var oldInfo = geometry();
            var near = fixture.add(0, 10, oldInfo);
            var far = fixture.add(1, 11, geometry());
            fixture.search(1);
            fixture.lists.finishPreviousGraphUpdate();
            var parent = fixture.lists.getRenderLists();

            try (var ignored = fixture.lists.saveTerrainView()) {
                fixture.lists.setTerrainView(new TerrainView(2, fixture.viewport, 2, false, false, true));
                fixture.publish(near, 20, details(near));
                fixture.lists.invalidateTerrainLists(true);
                var nested = fixture.lists.getRenderLists().getRegion(0);
                assertSame(near, nested.terrainSpriteSection(0));

                fixture.publish(near, 10, oldInfo);
                fixture.lists.invalidateTerrainLists(true);
                assertNull(nested.terrainSection(near.getSectionIndex()));
                assertNull(fixture.lists.getRenderLists().getRegion(0).sectionsWithSpritesIterator());
            }
            var restored = fixture.lists.getRenderLists();
            assertFalse(parent.terrainCurrent());
            assertSame(near, restored.getRegion(0).terrainSection(near.getSectionIndex()));
            assertOrder(restored.getRegion(0).sectionsWithGeometryIterator(), near, far);

            fixture.graph.detachRenderSection(near);
            fixture.region.removeSection(near);
            near.terrain().retired = true;
            var replacement = fixture.add(0, 10, geometry());
            fixture.lists.invalidateTerrainLists(true);
            var afterRemoval = fixture.lists.getRenderLists().getRegion(0);
            assertTrue(replacement.ownsTerrainSlot());
            assertNull(restored.getRegion(0).terrainSection(near.getSectionIndex()));
            assertNull(afterRemoval.terrainSection(replacement.getSectionIndex()));
            assertOrder(afterRemoval.sectionsWithGeometryIterator(), far);

            fixture.search(3);
            fixture.lists.finishPreviousGraphUpdate();
            var next = fixture.lists.getRenderLists().getRegion(0);
            assertSame(replacement, next.terrainSection(replacement.getSectionIndex()));
            assertOrder(next.sectionsWithGeometryIterator(), replacement, far);
        }
    }

    private static BuiltRenderSectionData geometry() {
        var data = new BuiltRenderSectionData();
        data.hasBlockGeometry = true;
        data.visibilityData = VisibilityEncoding.EVERYTHING;
        return data;
    }

    private static BuiltRenderSectionData details(RenderSection section) {
        var data = new MinecraftBuiltRenderSectionData<RenderSection, RenderSection>();
        data.hasBlockGeometry = true;
        data.visibilityData = VisibilityEncoding.EVERYTHING;
        data.animatedSprites.add(section);
        data.culledBlockEntities.add(section);
        data.bake();
        return data;
    }

    private static void assertOrder(ByteIterator iterator, RenderSection... sections) {
        assertNotNull(iterator);
        for (var section : sections) {
            assertTrue(iterator.hasNext());
            assertEquals(section.getSectionIndex(), iterator.nextByteAsInt());
        }
        assertFalse(iterator.hasNext());
    }

    private static final class Fixture implements AutoCloseable {
        private final boolean shadow;
        private final SectionGraph graph;
        private final RenderListManager lists;
        private final Viewport viewport = new Viewport((x0, y0, z0, x1, y1, z1) -> true, new Vector3d(8, 8, 8));
        private final Set<TerrainRenderPass> passes = new HashSet<>();
        private final RenderRegion region = TestRegions.create(0, passes);
        private final TerrainRenderPass solid = TerrainRenderPass.builder().name("solid")
                .vertexType(ChunkMeshFormats.COMPACT).primitiveType(QuadPrimitiveType.TRIANGULATED).build();
        private final TerrainRenderPass translucent = TerrainRenderPass.builder().name("translucent")
                .vertexType(ChunkMeshFormats.COMPACT).primitiveType(QuadPrimitiveType.TRIANGULATED)
                .useReverseOrder(true).useTranslucencySorting(true).build();

        private Fixture(boolean shadow) {
            this.shadow = shadow;
            this.graph = new SectionGraph(0, 1, AsyncOcclusionMode.EVERYTHING, shadow, false);
            this.lists = new RenderListManager(graph, shadow, AsyncOcclusionMode.EVERYTHING, null);
            this.lists.setTerrainPipeline(new TerrainPipeline() {});
        }

        private RenderSection add(int x, long geometryId, BuiltRenderSectionData data) {
            var section = TestTerrainSections.add(region, x, 0, 0);
            this.publish(section, geometryId, data);
            section.setMetadataSink(changed -> graph.updateSectionMetadata(changed.getChunkX(), changed.getChunkY(),
                    changed.getChunkZ(), changed.getPackedMetadata(), () -> lists.setNeedsUpdate(true)));
            this.graph.attachRenderSection(section);
            return section;
        }

        private void publish(RenderSection section, long geometryId, BuiltRenderSectionData data) {
            section.terrain().geometryId = geometryId;
            section.setInfo(data);
        }

        private void sort(RenderSection section) {
            var state = new SortState.Dynamic(new float[] {0, 0, 0});
            section.setTranslucencySortStates(Map.of(translucent, state), state.debugIndex());
        }

        private void search(int frame) {
            this.lists.setTerrainView(new TerrainView(frame, viewport, frame, !shadow, shadow, false));
            this.lists.prepareSearchWindow(64, viewport);
            if (shadow) {
                this.lists.startShadowGraphUpdate(viewport, viewport, frame, 1, 64, null, 1);
            } else {
                this.lists.startGraphUpdate(viewport, frame, 1, 64, false, 1);
            }
        }

        @Override
        public void close() {
            this.lists.destroy();
            this.graph.destroy();
        }
    }
}
