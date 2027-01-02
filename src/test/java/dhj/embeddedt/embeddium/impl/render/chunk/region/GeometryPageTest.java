package dhj.embeddedt.embeddium.impl.render.chunk.region;

import dhj.embeddedt.embeddium.impl.gl.attribute.GlVertexFormat;
import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import dhj.embeddedt.embeddium.impl.gl.tessellation.GlTessellation;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass.TessellationKey;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import it.unimi.dsi.fastutil.objects.Object2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceLinkedOpenHashMap;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.withSettings;

class GeometryPageTest {
    private final CommandList commands = mock(CommandList.class, withSettings().mockMaker(MockMakers.PROXY));
    private final RenderRegion region = new RenderRegion(0, 0, 0, 0, null, 16);
    private final RenderRegion.DeviceResources resources = region.createResources(commands);
    private final RenderRegion.GeometryPage page = resources.getGeometryPage(0);
    private final CountingFormat format = new CountingFormat();
    private final TessellationKey key = key(false);
    private final GlTessellation original = mock(GlTessellation.class, withSettings().mockMaker(MockMakers.PROXY));

    private TessellationKey key(boolean sorted) {
        return new TessellationKey(format, QuadPrimitiveType.TRIANGULATED, sorted, VertexFetchMode.ATTRIBUTES);
    }

    @Test
    void repeatedChecksSkipOnlyPositiveIdentityHits() {
        var baseline = new Object2ReferenceOpenHashMap<TessellationKey, GlTessellation>();
        baseline.put(key, original);
        page.updateTessellation(commands, key, original);
        var equal = key(false);
        var missing = key(true);
        compareLookups(baseline, new TessellationKey[]{key}, 4096, 1);
        compareLookups(baseline, new TessellationKey[]{equal, key}, 4096, 4096);
        compareLookups(baseline, new TessellationKey[]{missing, missing, key}, 3072, 2048);
    }

    private void compareLookups(Object2ReferenceOpenHashMap<TessellationKey, GlTessellation> baseline,
                                TessellationKey[] pattern, int queries, int expectedReads) {
        var expected = new GlTessellation[queries];
        format.hashes = 0;
        for (int i = 0; i < queries; i++) expected[i] = baseline.get(pattern[i % pattern.length]);
        int baselineReads = format.hashes;
        format.hashes = 0;
        for (int i = 0; i < queries; i++) assertSame(expected[i], page.getTessellation(pattern[i % pattern.length]));
        assertEquals(queries, baselineReads);
        assertEquals(expectedReads, format.hashes);
    }

    @Test
    void replacementByEqualKeyIsVisibleDuringDeletionAndIsLocalToThePage() {
        var other = new RenderRegion.DeviceResources(commands, null, 16);
        var independent = mock(GlTessellation.class, withSettings().mockMaker(MockMakers.PROXY));
        var replacement = mock(GlTessellation.class, withSettings().mockMaker(MockMakers.PROXY));
        other.updateTessellation(commands, key, independent);
        resources.updateTessellation(commands, key, original);
        assertSame(original, page.getTessellation(key));
        assertSame(independent, other.getTessellation(key));
        doAnswer(call -> {
            assertSame(replacement, page.getTessellation(key));
            throw new IllegalStateException("backend deletion failed");
        }).when(original).delete(commands);
        assertThrows(IllegalStateException.class, () -> page.updateTessellation(commands, key(false), replacement));
        verify(original).delete(commands);
        format.hashes = 0;
        assertSame(replacement, page.getTessellation(key));
        assertEquals(1, format.hashes);
        assertSame(independent, other.getTessellation(key));
    }

    @Test
    void failedBulkDeletionLeavesTheMapIntactButDropsReentrantHits() {
        resources.updateTessellation(commands, key, original);
        assertSame(original, page.getTessellation(key));
        doAnswer(call -> {
            assertSame(original, page.getTessellation(key));
            throw new IllegalStateException("backend deletion failed");
        }).when(original).delete(commands);
        assertThrows(IllegalStateException.class, () -> resources.deleteTessellations(commands));
        format.hashes = 0;
        assertSame(original, page.getTessellation(key));
        assertEquals(1, format.hashes);
    }

    @Test
    void refreshAndIndexRetirementDiscardReentrantLookupsBeforeRebuildAndPageDisposal() {
        resources.updateTessellation(commands, key, original);
        assertSame(original, resources.getTessellation(key));
        doAnswer(call -> {
            assertSame(original, page.getTessellation(key));
            return null;
        }).when(original).delete(commands);
        region.refresh(commands);
        verify(original).delete(commands);
        assertNull(page.getTessellation(key));

        var sorted = key(true);
        var indexed = mock(GlTessellation.class, withSettings().mockMaker(MockMakers.PROXY));
        resources.getOrCreateIndexArena(commands);
        page.updateTessellation(commands, sorted, indexed);
        assertSame(indexed, page.getTessellation(sorted));
        assertTrue(resources.deleteIndexArenaIfPossible(commands));
        verify(indexed).delete(commands);
        assertNull(page.getTessellation(sorted));

        var rebuilt = mock(GlTessellation.class, withSettings().mockMaker(MockMakers.PROXY));
        page.updateTessellation(commands, key, rebuilt);
        assertSame(rebuilt, page.getTessellation(key));
        region.update(commands);
        verify(rebuilt).delete(commands);
        assertNull(page.getTessellation(key));
        assertTrue(page.getArena().isDeleted());
    }

    // Each non-null key read in the unmodified fastutil map hashes the vertex format once.
    private static final class CountingFormat extends GlVertexFormat {
        int hashes;

        CountingFormat() {
            super(new Reference2ReferenceLinkedOpenHashMap<>(), 16);
        }

        @Override
        public int hashCode() {
            hashes++;
            return super.hashCode();
        }
    }
}
