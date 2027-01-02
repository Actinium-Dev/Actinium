package dhj.embeddedt.embeddium.impl.render.chunk;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainView;
import dhj.embeddedt.embeddium.impl.model.quad.properties.ModelQuadFacing;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.data.BuiltRenderSectionData;
import dhj.embeddedt.embeddium.impl.render.chunk.data.MinecraftBuiltRenderSectionData;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.RenderListManager;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.SectionGraph;
import dhj.embeddedt.embeddium.impl.render.chunk.multidraw.BatchAssembler;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.AsyncOcclusionMode;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.VisibilityEncoding;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.chunk.region.TestRegions;
import dhj.embeddedt.embeddium.impl.render.chunk.sorting.SortState;
import dhj.embeddedt.embeddium.impl.render.chunk.sprite.GenericSectionSpriteTicker;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import dhj.embeddedt.embeddium.impl.render.viewport.Viewport;
import dhj.embeddedt.embeddium.impl.util.iterator.ByteIterator;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class TerrainGeometryRefreshTest {
    @Test
    void everyFacingMaskReconstructsFromItsMaximalRuns() {
        for (int mask = 0; mask <= ModelQuadFacing.ALL; mask++) {
            long packed = BatchAssembler.packRuns(mask);
            int previous = -2;
            int result = 0;
            for (int i = 0; i < BatchAssembler.runCount(packed); i++) {
                int first = BatchAssembler.runFirst(packed, i);
                int last = BatchAssembler.runLast(packed, i);
                assertTrue(first > previous + 1 && first <= last && last < ModelQuadFacing.COUNT);
                for (int bit = first; bit <= last; bit++) result |= 1 << bit;
                previous = last;
            }
            assertEquals(mask, result);
        }
    }

    @Test
    void visibleSpriteCacheFollowsTheSelectedSlotsAndTheRegionRevision() {
        try (var fixture = new Fixture(false)) {
            var near = fixture.add(0, 10, geometry());
            var far = fixture.add(1, 11, geometry());
            fixture.publish(near, 12, details(near));
            fixture.publish(far, 13, details(far));
            fixture.lists.setTerrainPipeline(new TerrainPipeline() {
                @Override
                public boolean visible(TerrainView view, RenderSection section) {
                    return section == (view.primary() ? near : far);
                }
            });
            fixture.search(1);
            fixture.lists.finishPreviousGraphUpdate();
            var marked = new ObjectArrayList<RenderSection>();
            var ticker = new GenericSectionSpriteTicker<RenderSection>(marked::add);
            var outer = List.of(fixture.lists.getRenderLists().getRegion(0));
            ticker.onTerrainListUpdated(outer);
            ticker.tickVisibleRenders();
            ticker.onTerrainListUpdated(outer);
            ticker.tickVisibleRenders();
            try (var ignored = fixture.lists.saveTerrainView()) {
                fixture.lists.setTerrainView(new TerrainView(2, fixture.viewport, 2, false, false, true));
                fixture.lists.invalidateTerrainLists(true);
                ticker.onTerrainListUpdated(List.of(fixture.lists.getRenderLists().getRegion(0)));
                ticker.tickVisibleRenders();
            }
            ticker.onTerrainListUpdated(outer);
            ticker.tickVisibleRenders();
            fixture.publish(near, 14, details(far));
            fixture.lists.invalidateTerrainLists(true);
            ticker.onTerrainListUpdated(List.of(fixture.lists.getRenderLists().getRegion(0)));
            ticker.tickVisibleRenders();
            assertEquals(List.of(near, near, far, near, far), marked);
        }
    }

    @Test
    void anEmptyRegionBecomesVisibleAfterPublicationAndRetiresItsLastSlot() {
        try (var fixture = new Fixture(false)) {
            var section = fixture.add(0, 0, RenderSection.EMPTY_DATA);
            fixture.search(1);
            fixture.lists.finishPreviousGraphUpdate();
            assertFalse(fixture.region.hasVisualSections());
            assertEquals(0, fixture.lists.getRenderLists().getNumRegions());
            fixture.publish(section, 10, geometry());
            fixture.lists.invalidateTerrainLists(true);
            assertTrue(fixture.region.hasVisualSections());
            var view = fixture.lists.getRenderLists().getRegion(0);
            assertTrue(view.selects(section.getSectionIndex(), section, 10));
            assertFalse(view.selects(section.getSectionIndex(), section, 0));
            fixture.publish(section, 11, RenderSection.EMPTY_DATA);
            fixture.lists.invalidateTerrainLists(true);
            assertFalse(fixture.region.hasVisualSections());
            assertEquals(0, fixture.lists.getRenderLists().getNumRegions());
            fixture.graph.detachRenderSection(section);
            fixture.region.removeSection(section);
            fixture.publish(section, 12, geometry());
            assertFalse(fixture.region.hasVisualSections());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void sortOnlyChecksLiveDynamicCandidatesAndReusesAnExistingSelection(boolean shadow) {
        try (var fixture = new Fixture(shadow)) {
            fixture.add(0, 10, geometry());
            var first = fixture.add(1, 0, RenderSection.EMPTY_DATA);
            var hidden = fixture.add(2, 20, geometry());
            var last = fixture.add(3, 30, geometry());
            var checks = new ObjectArrayList<RenderSection>();
            fixture.lists.setTerrainPipeline(new TerrainPipeline() {
                @Override
                public boolean visible(TerrainView view, RenderSection section) {
                    checks.add(section);
                    return section != hidden;
                }
            });
            fixture.search(1);
            fixture.lists.finishPreviousGraphUpdate();
            fixture.publish(first, 11, geometry());
            fixture.sort(first);
            fixture.sort(hidden);
            fixture.sort(last);
            fixture.passes.add(fixture.translucent);
            fixture.lists.invalidateTerrainLists(true);
            checks.clear();
            var scheduled = new ObjectArrayList<RenderSection>();
            fixture.lists.visitDynamicSort(fixture.translucent, scheduled::add);
            assertEquals(List.of(first, hidden, last), checks);
            assertEquals(List.of(first, last), scheduled);
            var selected = fixture.lists.getRenderLists();
            assertOrder(selected.getRegion(0).sectionsNeedingDynamicSortIterator(), first, last);
            checks.clear();
            scheduled.clear();
            fixture.lists.visitDynamicSort(fixture.translucent, scheduled::add);
            assertEquals(List.of(first, last), scheduled);
            assertTrue(checks.isEmpty());
            assertTrue(selected.terrainCurrent());
        }
    }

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
