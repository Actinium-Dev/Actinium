package dhj.embeddedt.embeddium.impl.render.chunk.region;

import dhj.embeddedt.embeddium.impl.render.chunk.PackedSectionMetadata;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.data.BuiltRenderSectionData;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.SectionLattice;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.VisibilityEncoding;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.impl.CompactChunkVertex;
import dhj.embeddedt.embeddium.impl.render.viewport.Viewport;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import org.joml.Vector3d;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OcclusionCullerProvisionalVisibilityTest {
    /**
     * Element size of a region's geometry arena for the compact quad format. These sections never upload geometry, so
     * the region never allocates the arena; the value only states which layout the region was configured for.
     */
    private static final int ARENA_STRIDE =
            CompactChunkVertex.VERTEX_FORMAT.getStride() * QuadPrimitiveType.TRIANGULATED.getVerticesPerPrimitive();

    private static TraversalResult findVisibleSections(TestGraph graph, int frame) {
        Int2ObjectMap<RenderSection> sectionsByIndex = new Int2ObjectOpenHashMap<>();
        sectionsByIndex.put(graph.origin.getSectionIndex(), graph.origin);
        sectionsByIndex.put(graph.provisional.getSectionIndex(), graph.provisional);
        sectionsByIndex.put(graph.destination.getSectionIndex(), graph.destination);
        IntSet visitedSections = new IntOpenHashSet();
        IntSet visibleSections = new IntOpenHashSet();
        Viewport viewport = new Viewport(
            (minX, minY, minZ, maxX, maxY, maxZ) -> true,
            new Vector3d(8.0, 8.0, 8.0)
        );

        graph.lattice.findVisible((latticeIndex, regionId, sectionIndex, chunkX, chunkY, chunkZ, compactMeta, visible) -> {
            RenderSection section = graph.lattice.sectionAt(latticeIndex);
            assertNotNull(section);
            assertSame(sectionsByIndex.get(sectionIndex), section);
            assertEquals(section.getRegion().getId(), regionId);
            assertEquals(PackedSectionMetadata.toCompactMeta(section.getPackedMetadata()), compactMeta);
            assertTrue(visitedSections.add(sectionIndex));
            assertTrue(visible);
            visibleSections.add(sectionIndex);
        }, viewport, 64.0F, 1, true, true, frame);

        return new TraversalResult(new IntOpenHashSet(visitedSections.toIntArray()), new IntOpenHashSet(visibleSections.toIntArray()));
    }

    @Test
    void provisionalSectionVisibilityAllowsTraversalToAdjacentSection() {
        TestGraph graph = createLinearLattice(false);

        TraversalResult result = findVisibleSections(graph, 1);

        IntSet expectedSections = new IntOpenHashSet(new int[]{
                graph.origin.getSectionIndex(),
                graph.provisional.getSectionIndex(),
                graph.destination.getSectionIndex()
        });
        assertEquals(expectedSections, result.visitedSections());
        assertEquals(expectedSections, result.visibleSections());
    }

    private static TestGraph createLinearLattice(boolean nullProvisionalVisibility) {
        RenderRegion region = new RenderRegion(0, 0, 0, 0, null, ARENA_STRIDE);
        RenderSection origin = createSection(region, 0, 0, 0, VisibilityEncoding.EVERYTHING);
        RenderSection provisional = createSection(region, 1, 0, 0, VisibilityEncoding.EVERYTHING);
        RenderSection destination = createSection(region, 2, 0, 0, VisibilityEncoding.EVERYTHING);

        if (nullProvisionalVisibility) {
            setVisibility(provisional, VisibilityEncoding.NULL);
        }

        SectionLattice lattice = new SectionLattice(0, 1, false, false);
        lattice.attach(origin);
        lattice.attach(provisional);
        lattice.attach(destination);
        lattice.ensureWindowCovers(new Vector3i(0, 0, 0), 64.0F);

        return new TestGraph(lattice, origin, provisional, destination);
    }

    private static RenderSection createSection(RenderRegion region, int x, int y, int z, long visibilityData) {
        RenderSection section = new RenderSection(region, x, y, z);
        setVisibility(section, visibilityData);
        return section;
    }

    private static void setVisibility(RenderSection section, long visibilityData) {
        BuiltRenderSectionData data = new BuiltRenderSectionData();
        data.visibilityData = visibilityData;
        section.setInfo(data);
    }

    @Test
    void nullVisibilityStopsTraversalToAdjacentSection() {
        TestGraph graph = createLinearLattice(true);

        TraversalResult result = findVisibleSections(graph, 2);

        IntSet expectedSections = new IntOpenHashSet(new int[]{
                graph.origin.getSectionIndex(),
                graph.provisional.getSectionIndex()
        });
        assertEquals(expectedSections, result.visitedSections());
        assertEquals(expectedSections, result.visibleSections());
        assertFalse(result.visitedSections().contains(graph.destination.getSectionIndex()));
    }

    private record TestGraph(SectionLattice lattice,
                             RenderSection origin,
                             RenderSection provisional,
                             RenderSection destination) {
    }

    private record TraversalResult(IntSet visitedSections, IntSet visibleSections) {
    }
}
