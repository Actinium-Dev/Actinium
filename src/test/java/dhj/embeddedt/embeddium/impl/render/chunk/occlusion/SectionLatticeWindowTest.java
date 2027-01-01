package dhj.embeddedt.embeddium.impl.render.chunk.occlusion;

import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.data.BuiltRenderSectionData;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.RenderListPool;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.SortedRenderLists;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.VisibleChunkCollector;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.chunk.region.TestRegions;
import dhj.embeddedt.embeddium.impl.render.viewport.Viewport;
import dhj.embeddedt.embeddium.impl.render.viewport.frustum.SimpleFrustum;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SectionLatticeWindowTest {
    private static final float SEARCH_DISTANCE = 32.0F;
    private static final int TALL_MIN = -1024;
    private static final int TALL_MAX = 1024;

    // Vertical span attached for the two-camera case: the two camera sections, the section below the lower camera and
    // the section above the upper camera.
    private static final int SPAN_BOTTOM_Y = 6;
    private static final int LOWER_CAMERA_Y = 8;
    private static final int UPPER_CAMERA_Y = 18;
    private static final int SPAN_TOP_Y = 20;

    private static final int[][] ROOTS = {
            {2, 8, 7}, {3, 9, 7},
            {8, 8, 7}, {9, 8, 6}, {10, 10, 8}, {13, 5, 9}, {14, 8, 7},
    };

    // Every row moves the window away from the initial camera section (8, 8, 7). The first three are the upstream
    // single-axis moves, the next two move two axes in the positive direction, and the last three move at least one
    // axis in the negative direction, where the slide has to read the retained range from the other end.
    @ParameterizedTest
    @CsvSource({
            "14, 8, 7, 5",
            "8, 14, 7, 6",
            "40, 8, 7, 0",
            "14, 14, 7, 4",
            "8, 14, 14, 1",
            "2, 2, 7, 2",
            "8, 14, 0, 1",
            "8, 2, 7, 5",
    })
    void windowMoveKeepsVisibleCellsOnTheirSections(int cameraX, int cameraY, int cameraZ, int retained) {
        SectionLattice lattice = new SectionLattice(TALL_MIN, TALL_MAX, true, false);
        Long2ObjectMap<RenderRegion> regions = new Long2ObjectOpenHashMap<>();

        for (int x = 0; x <= 30; x++) {
            for (int y = 0; y <= 15; y++) {
                for (int z = 0; z <= 14; z++) {
                    int rx = x >> RenderRegion.REGION_WIDTH_SH;
                    int ry = y >> RenderRegion.REGION_HEIGHT_SH;
                    int rz = z >> RenderRegion.REGION_LENGTH_SH;
                    RenderRegion region = regions.computeIfAbsent(RenderRegion.key(rx, ry, rz),
                            key -> TestRegions.create(rx, ry, rz, regions.size()));
                    lattice.attach(createSection(region, x, y, z));
                }
            }
        }

        lattice.ensureWindowCovers(new Vector3i(8, 8, 7), SEARCH_DISTANCE);

        long[] cells = lattice.ensureVisibleCellsCapacity(ROOTS.length);
        for (int i = 0; i < ROOTS.length; i++) {
            int[] root = ROOTS[i];
            int idx = lattice.indexOf(root[0], root[1], root[2]);
            cells[i] = ((long) lattice.packXyz(root[0], root[1], root[2]) << 32) | (idx & 0xFFFFFFFFL);
        }
        lattice.visibleCount = ROOTS.length;

        lattice.ensureWindowCovers(new Vector3i(cameraX, cameraY, cameraZ), SEARCH_DISTANCE);

        Set<RenderSection> expected = new HashSet<>();
        for (int[] root : ROOTS) {
            int idx = lattice.indexOf(root[0], root[1], root[2]);
            if (idx >= 0) {
                expected.add(lattice.sectionAt(idx));
            }
        }
        assertEquals(retained, expected.size());
        assertEquals(retained, lattice.visibleCount);

        Set<RenderSection> seen = new HashSet<>();
        for (int i = 0; i < lattice.visibleCount; i++) {
            long entry = lattice.visibleCells[i];
            RenderSection section = lattice.sectionAt((int) entry);
            assertTrue(expected.contains(section));
            assertTrue(seen.add(section));
            assertEquals(lattice.packXyz(section.getChunkX(), section.getChunkY(), section.getChunkZ()),
                    (int) (entry >>> 32));
        }
    }

    @Test
    void twoCamerasKeepTheirWholeVerticalSpanSearchable() {
        SectionLattice lattice = new SectionLattice(TALL_MIN, TALL_MAX, false, false);
        RenderRegion region = TestRegions.create(0, 0, 0, 0);

        // The traversal steps only into installed cells, so a section further away from the camera is reachable only
        // through the sections between them. The span the two cameras must hold is therefore attached as one connected
        // column, which extends past both camera sections.
        Int2ObjectMap<RenderSection> column = new Int2ObjectOpenHashMap<>();

        for (int y = SPAN_BOTTOM_Y; y <= SPAN_TOP_Y; y++) {
            RenderSection section = createSection(region, 8, y, 7);
            lattice.attach(section);
            column.put(y, section);
        }

        Viewport lowerViewport = viewportAt(column.get(LOWER_CAMERA_Y));
        Viewport upperViewport = viewportAt(column.get(UPPER_CAMERA_Y));

        lattice.ensureWindowCovers(SEARCH_DISTANCE, lowerViewport.getChunkCoord(), upperViewport.getChunkCoord());

        Set<RenderSection> span = new HashSet<>(column.values());

        assertEquals(span, visitedSections(lattice, lowerViewport, 1));
        assertEquals(span, visitedSections(lattice, upperViewport, 2));
    }

    @ParameterizedTest
    @CsvSource({"0, 16", "-4, 20", "-16, 32"})
    void shortHorizontalDistanceKeepsTheWholeColumnVisible(int minY, int maxY) {
        SectionLattice lattice = new SectionLattice(minY, maxY, false, false);
        RenderRegion region = TestRegions.create(0, 0, 0, 0);
        Set<RenderSection> column = new HashSet<>();
        for (int y = minY; y < maxY; y++) {
            RenderSection section = createSection(region, 0, y, 0);
            lattice.attach(section);
            column.add(section);
        }

        Viewport viewport = viewportAt(0, minY, 0);
        lattice.ensureWindowCovers(viewport.getChunkCoord(), SEARCH_DISTANCE);
        assertEquals(column, visitedSections(lattice, viewport, 1));
    }

    @ParameterizedTest
    @CsvSource({"-1024, -2048", "1023, 2048"})
    void outsideCamerasShareTheBoundarySearchPlane(int boundary, int cameraY) {
        SectionLattice lattice = new SectionLattice(TALL_MIN, TALL_MAX, false, false);
        RenderRegion region = TestRegions.create(0, boundary >> RenderRegion.REGION_HEIGHT_SH, 0, 0);
        RenderSection root = createSection(region, 0, boundary, 0);
        lattice.attach(root);
        Viewport near = viewportAt(0, boundary, 0);
        Viewport far = viewportAt(0, cameraY, 0);

        lattice.ensureWindowCovers(SEARCH_DISTANCE, far.getChunkCoord(), near.getChunkCoord());
        assertEquals(Set.of(root), visitedSections(lattice, far, 1));
        assertEquals(Set.of(root), visitedSections(lattice, near, 2));
    }

    @Test
    void jumpingBetweenDistantSectionsCannotReuseTheOldPosition() {
        int distant = 1 << 20;
        SectionLattice lattice = new SectionLattice(-distant, distant + 1, false, false);
        RenderSection origin = createSection(TestRegions.create(0, 0, 0, 0), 0, 0, 0);
        lattice.attach(origin);
        lattice.ensureWindowCovers(new Vector3i(0, 0, 0), SEARCH_DISTANCE);
        Viewport viewport = viewportAt(0, distant, 0);
        lattice.ensureWindowCovers(viewport.getChunkCoord(), SEARCH_DISTANCE);
        assertNull(lattice.getRenderSection(0, distant, 0));
        lattice.detach(origin);
        RenderSection destination = createSection(
                TestRegions.create(0, distant >> RenderRegion.REGION_HEIGHT_SH, 0, 0), 0, distant, 0);
        lattice.attach(destination);
        assertNull(lattice.getRenderSection(0, 0, 0));
        assertEquals(Set.of(destination), visitedSections(lattice, viewport, 1));
    }

    @Test
    void disablingFrustumKeepsOffscreenDrawsAndPreservesReceiverDrivenShadows() {
        SectionLattice lattice = new SectionLattice(0, 4, true, false);
        RenderRegion region = TestRegions.create(0, 0, 0, 0);
        RenderSection receiver = createSection(region, 0, 0, 0);
        RenderSection offscreen = createSection(region, 1, 0, 0);
        RenderSection withinDistance = createSection(region, 2, 0, 0);
        RenderSection beyondDistance = createSection(region, 3, 0, 0);
        RenderSection caster = createSection(region, 0, 1, 0);
        RenderSection outsideShadowProjection = createSection(region, 0, 2, 0);
        for (RenderSection section : Set.of(receiver, offscreen, withinDistance, beyondDistance, caster, outsideShadowProjection)) {
            region.addSection(section);
            lattice.attach(section);
        }

        int[] cameraFrustumTests = {0};
        Vector3d position = new Vector3d(8, 8, 8);
        Viewport camera = new Viewport((minX, minY, minZ, maxX, maxY, maxZ) -> {
            cameraFrustumTests[0]++;
            return minX < 4.0F && minY < 4.0F;
        }, position);
        Viewport unculled = camera.withTerrainFrustumCullingDisabled();
        SimpleFrustum shadowFrustum = new SimpleFrustum(new FrustumIntersection(
                new Matrix4f().ortho(-10, 48, -10, 20, -32, 32)));
        Viewport shadow = new Viewport(shadowFrustum, position);
        Vector3f light = new Vector3f(-1, 2, 0).normalize();
        lattice.ensureWindowCovers(SEARCH_DISTANCE, camera.getChunkCoord(), shadow.getChunkCoord());

        RenderListPool mainLists = new RenderListPool();
        RenderListPool shadowLists = new RenderListPool();
        VisibleChunkCollector main = new VisibleChunkCollector(lattice, mainLists.beginSearch(1), 1, 0, camera.getBlockCoord());
        lattice.findVisible(main, unculled, SEARCH_DISTANCE, 1, true, true, 1);
        assertEquals(Set.of(receiver, offscreen, withinDistance, caster, outsideShadowProjection),
                drawnSections(main.createRenderLists()));
        assertEquals(0, cameraFrustumTests[0]);

        VisibleChunkCollector distanceOnly = new VisibleChunkCollector(lattice, shadowLists.beginSearch(1), 2, 0, shadow.getBlockCoord());
        lattice.findShadowVisible(distanceOnly, unculled, shadow, SEARCH_DISTANCE, 1, null, 2);
        assertEquals(Set.of(receiver, offscreen, withinDistance, caster), drawnSections(distanceOnly.createRenderLists()));
        assertEquals(0, cameraFrustumTests[0]);

        VisibleChunkCollector advanced = new VisibleChunkCollector(lattice, shadowLists.beginSearch(1), 3, 0, shadow.getBlockCoord());
        lattice.findShadowVisible(advanced, unculled, shadow, SEARCH_DISTANCE, 1, light, 3);
        assertEquals(Set.of(receiver, caster), drawnSections(advanced.createRenderLists()));
        assertTrue(cameraFrustumTests[0] > 0);

        VisibleChunkCollector restored = new VisibleChunkCollector(lattice, mainLists.beginSearch(1), 4, 0, camera.getBlockCoord());
        lattice.findVisible(restored, camera, SEARCH_DISTANCE, 1, true, true, 4);
        assertEquals(Set.of(receiver), drawnSections(restored.createRenderLists()));
        VisibleChunkCollector restoredShadow = new VisibleChunkCollector(lattice, shadowLists.beginSearch(1), 5, 0, shadow.getBlockCoord());
        lattice.findShadowVisible(restoredShadow, camera, shadow, SEARCH_DISTANCE, 1, light, 5);
        assertEquals(Set.of(receiver, caster), drawnSections(restoredShadow.createRenderLists()));
    }

    @Test
    void shadowSearchExpandsASectionAgainWhenALaterFaceOpensAnotherExit() {
        SectionLattice lattice = new SectionLattice(0, 4, true, false);
        RenderRegion region = TestRegions.create(0, 0, 0, 0);
        RenderSection westReceiver = createSection(region, 0, 2, 0);
        RenderSection lowerReceiver = createSection(region, 1, 0, 0);
        RenderSection approach = createSection(region, 1, 1, 0);
        RenderSection junction = createSection(region, 1, 2, 0);
        RenderSection caster = createSection(region, 2, 2, 0);

        BuiltRenderSectionData junctionData = new BuiltRenderSectionData();
        junctionData.hasBlockGeometry = true;
        junctionData.visibilityData = VisibilityEncoding.encode((from, to) ->
                from == GraphDirection.WEST && to == GraphDirection.WEST
                        || (from == GraphDirection.DOWN || from == GraphDirection.EAST)
                        && (to == GraphDirection.DOWN || to == GraphDirection.EAST));
        junction.setInfo(junctionData);
        for (RenderSection section : List.of(westReceiver, lowerReceiver, approach, junction, caster)) {
            region.addSection(section);
            lattice.attach(section);
        }

        Viewport viewport = viewportAt(westReceiver);
        lattice.ensureWindowCovers(viewport.getChunkCoord(), SEARCH_DISTANCE);
        long[] roots = lattice.ensureVisibleCellsCapacity(2);
        for (int i = 0; i < 2; i++) {
            RenderSection receiver = i == 0 ? westReceiver : lowerReceiver;
            int idx = lattice.indexOf(receiver.getChunkX(), receiver.getChunkY(), receiver.getChunkZ());
            int xyz = lattice.packXyz(receiver.getChunkX(), receiver.getChunkY(), receiver.getChunkZ());
            roots[i] = ((long) xyz << 32) | (idx & 0xFFFFFFFFL);
        }
        lattice.visibleCount = 2;

        List<RenderSection> visited = new ArrayList<>();
        lattice.findShadowVisible((idx, regionId, sectionIndex, x, y, z, meta, visible) -> {
            assertTrue(visible);
            visited.add(lattice.sectionAt(idx));
        }, viewport, SEARCH_DISTANCE, 1, new Vector3f(1, 1, 0).normalize(), 1);
        assertEquals(List.of(westReceiver, lowerReceiver, junction, approach, caster), visited);
    }

    private static Set<RenderSection> drawnSections(SortedRenderLists lists) {
        Set<RenderSection> drawn = new HashSet<>();
        for (var iterator = lists.iterator(false); iterator.hasNext(); ) {
            var list = iterator.next();
            var sections = list.sectionsWithGeometryIterator();
            if (sections != null) {
                while (sections.hasNext()) {
                    drawn.add(list.getRegion().getSection(sections.nextByteAsInt()));
                }
            }
        }
        return drawn;
    }

    @Test
    void tallWorldSearchesNearTheCameraWithoutAllocatingItsWholeHeight() {
        SectionLattice lattice = assertDoesNotThrow(() -> new SectionLattice(TALL_MIN, TALL_MAX, true, false));
        RenderRegion region = TestRegions.create(0, 0, 0, 0);
        RenderSection root = createSection(region, 0, 0, 0);
        lattice.attach(root);

        Viewport viewport = viewportAt(root);
        lattice.ensureWindowCovers(viewport.getChunkCoord(), SEARCH_DISTANCE);

        assertEquals(Set.of(root), visitedSections(lattice, viewport, 1));
    }

    private static Set<RenderSection> visitedSections(SectionLattice lattice, Viewport viewport, int frame) {
        Set<RenderSection> visited = new HashSet<>();

        lattice.findVisible((latticeIndex, regionId, sectionIndex, chunkX, chunkY, chunkZ, compactMeta, visible) -> {
            RenderSection section = lattice.sectionAt(latticeIndex);
            assertNotNull(section);
            if (visible) visited.add(section);
        }, viewport, SEARCH_DISTANCE, 1, true, true, frame);

        return visited;
    }

    private static Viewport viewportAt(RenderSection section) {
        return viewportAt(section.getChunkX(), section.getChunkY(), section.getChunkZ());
    }

    private static Viewport viewportAt(int x, int y, int z) {
        return new Viewport((minX, minY, minZ, maxX, maxY, maxZ) -> true,
                new Vector3d(x * 16 + 8, y * 16 + 8, z * 16 + 8));
    }

    private static RenderSection createSection(RenderRegion region, int x, int y, int z) {
        RenderSection section = new RenderSection(region, x, y, z);
        BuiltRenderSectionData data = new BuiltRenderSectionData();
        data.visibilityData = VisibilityEncoding.EVERYTHING;
        data.hasBlockGeometry = true;
        section.setInfo(data);
        return section;
    }
}
