package dhj.embeddedt.embeddium.impl.render.chunk.multidraw;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainBatch;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainRange;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainView;
import dhj.embeddedt.embeddium.impl.gl.arena.GlBufferArena;
import dhj.embeddedt.embeddium.impl.gl.arena.GlBufferSegment;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlMutableBuffer;
import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import dhj.embeddedt.embeddium.impl.gl.tessellation.GlTessellation;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.data.SectionRenderDataStorage;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderList;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.SortedRenderLists;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.impl.CompactChunkVertex;
import dhj.embeddedt.embeddium.impl.render.culling.SectionMetaBuffer;
import dhj.embeddedt.embeddium.impl.render.viewport.Viewport;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockMakers;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TerrainCommandsTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void sharedSelectionReusesNativeChecksButEachViewRunsItsDrawPolicy(boolean acceptsSelection) {
        var fixture = new Fixture(-1);
        var pipeline = new RecordingPolicy(acceptsSelection);
        var primary = fixture.lists(pipeline, 1, true, false);
        var portal = fixture.lists(pipeline, 2, false, true);

        fixture.submit(primary);
        fixture.submit(portal);

        assertEquals(1, pipeline.batchPolicies);
        assertEquals(acceptsSelection ? 1 : 2, pipeline.memberPolicies);
        assertEquals(2, pipeline.opened);
        assertEquals(2, pipeline.closed);
        assertEquals(2, pipeline.submitted);
        verify(fixture.storage).matchesTerrainRange(fixture.section, fixture.range, fixture.arena,
                fixture.range.vertexBuffer(), null, 0, false);
        when(primary.terrainCurrent()).thenReturn(false);
        assertFalse(fixture.allow(primary));
        assertEquals(2, pipeline.opened);
    }

    @Test
    void observerMutationStillRevokesAPreviouslyAcceptedBatch() {
        var fixture = new Fixture(-1);
        var pipeline = new RecordingPolicy(true);
        var lists = fixture.lists(pipeline, 1, true, false);
        pipeline.open = () -> {
            when(fixture.storage.drawRevision()).thenReturn(1L);
            when(fixture.storage.matchesTerrainRange(fixture.section, fixture.range, fixture.arena,
                    fixture.range.vertexBuffer(), null, 0, false)).thenReturn(false);
        };

        assertTrue(fixture.allow(lists));
        try (var draw = fixture.commands.beginDraw(lists, fixture.pass)) {
            assertNotNull(draw);
            try (var scope = draw.openObserver()) {
                assertFalse(draw.readyToSubmit());
            }
        }
        assertEquals(1, pipeline.closed);
        assertEquals(0, pipeline.submitted);
        verify(fixture.storage, times(2)).matchesTerrainRange(fixture.section, fixture.range, fixture.arena,
                fixture.range.vertexBuffer(), null, 0, false);
    }

    @Test
    void replacingAnEqualPassDuringObservationRevokesTheBorrowedTessellation() {
        var fixture = new Fixture(-1);
        var pipeline = new RecordingPolicy(true);
        var lists = fixture.lists(pipeline, 1, true, false);
        var commands = mock(CommandList.class, withSettings().mockMaker(MockMakers.PROXY));
        var buffer = mock(GlMutableBuffer.class);
        when(buffer.handle()).thenReturn(fixture.range.vertexBuffer());
        when(commands.createMutableBuffer()).thenReturn(buffer);
        var resources = new RenderRegion.DeviceResources(commands, null, 16);
        var page = resources.getGeometryPage(0);
        when(fixture.region.getResources()).thenReturn(resources);
        when(fixture.storage.matchesTerrainRange(fixture.section, fixture.range, page.getArena(),
                fixture.range.vertexBuffer(), null, 0, false)).thenReturn(true);
        var builder = TerrainRenderPass.builder().vertexType(new CompactChunkVertex())
                .primitiveType(QuadPrimitiveType.TRIANGULATED);
        var key = builder.name("solid").build().tessellationKey();
        var alias = builder.name("cutout").build().tessellationKey();
        when(fixture.pass.tessellationKey()).thenReturn(key);
        resources.updateTessellation(commands, key, fixture.tessellation);
        var replacement = mock(GlTessellation.class, withSettings().mockMaker(MockMakers.PROXY));
        pipeline.open = () -> resources.updateTessellation(commands, alias, replacement);

        assertTrue(fixture.commands.allow(lists, fixture.list, fixture.pass, page, fixture.tessellation, 1));
        try (var draw = fixture.commands.beginDraw(lists, fixture.pass);
             var scope = draw.openObserver()) {
            assertFalse(draw.readyToSubmit());
        }
        assertSame(replacement, page.getTessellation(key));
        verify(fixture.tessellation).delete(commands);
        assertEquals(1, pipeline.closed);
        assertEquals(0, pipeline.submitted);
    }

    @Test
    void computeLayoutReplayRequiresTheSameValidatedRangeAfterAnotherRowChanges() {
        var fixture = new Fixture(7);
        var old = fixture.commands.batch().member(0);
        fixture.commands.remember(fixture.index, 1, 6);
        assertTrue(fixture.commands.finishRecording(1));

        when(fixture.storage.drawRevision()).thenReturn(1L);
        assertTrue(fixture.commands.restart(fixture.storage, 10));
        assertSame(old, fixture.commands.replay(fixture.index, 0, 7, 1));
        assertTrue(fixture.commands.finishRecording(1));

        var relocated = new TerrainRange(fixture.range.geometryId(), 0, fixture.range.vertexBuffer(), 0,
                32, fixture.range.vertexCount(), 0, 0);
        when(fixture.storage.drawRevision()).thenReturn(2L);
        when(fixture.storage.terrainRange(fixture.section)).thenReturn(relocated);
        assertTrue(fixture.commands.restart(fixture.storage, 10));
        assertNull(fixture.commands.replay(fixture.index, 0, 7, 1));
        assertSame(relocated, fixture.commands.record(fixture.index, 0, 1, 7));
        assertTrue(fixture.commands.finishRecording(1));
    }

    @Test
    void computeOwnershipProofIsRetiredWhenTheRecordedSlotChanges() {
        var fixture = new Fixture(7);
        var mirror = mock(SectionMetaBuffer.class);
        int[] slots = new int[RenderRegion.REGION_SIZE];
        int[] published = new int[RenderRegion.REGION_SIZE];
        slots[fixture.index] = published[fixture.index] = 7;
        assertTrue(fixture.commands.finishRecording(1));
        assertTrue(fixture.commands.matchesComputeSlots(mirror, slots, published, 1));

        assertTrue(fixture.commands.restart(fixture.storage, 24));
        fixture.commands.record(fixture.index, 0, 1, 8);
        assertTrue(fixture.commands.finishRecording(1));
        assertFalse(fixture.commands.matchesComputeSlots(mirror, slots, published, 1));
        slots[fixture.index] = published[fixture.index] = 8;
        assertTrue(fixture.commands.matchesComputeSlots(mirror, slots, published, 2));

        slots[fixture.index] = published[fixture.index] = 9;
        assertFalse(fixture.commands.matchesComputeSlots(mirror, slots, published, 3));
    }

    private static final class Fixture {
        final RenderRegion region = mock(RenderRegion.class);
        final RenderSection section = new RenderSection(region, 0, 0, 0);
        final int index = section.getSectionIndex();
        final TerrainRange range = new TerrainRange(5, 0, 41, 0, 8, 4, 0, 0);
        final SectionRenderDataStorage storage = mock(SectionRenderDataStorage.class);
        final TerrainRenderPass pass = mock(TerrainRenderPass.class);
        final GlBufferArena arena = mock(GlBufferArena.class);
        final GlTessellation tessellation = mock(GlTessellation.class, withSettings().mockMaker(MockMakers.PROXY));
        final RenderRegion.GeometryPage page = mock(RenderRegion.GeometryPage.class);
        final ChunkRenderList list = mock(ChunkRenderList.class);
        final TerrainCommands commands = new TerrainCommands(storage, 0);

        Fixture(int computeSlot) {
            var buffer = mock(GlMutableBuffer.class);
            var resources = mock(RenderRegion.DeviceResources.class);
            var vertices = mock(GlBufferSegment.class);
            when(buffer.handle()).thenReturn(range.vertexBuffer());
            when(arena.getBufferObject()).thenReturn(buffer);
            when(page.getArena()).thenReturn(arena);
            when(page.getTessellation(pass.tessellationKey())).thenReturn(tessellation);
            when(region.getResources()).thenReturn(resources);
            when(region.getStorage(pass)).thenReturn(storage);
            when(storage.getRegion()).thenReturn(region);
            when(storage.terrainDrawRow(index)).thenReturn(new SectionRenderDataStorage.TerrainRow(
                    section, range.geometryId(), 0, vertices, null, range.vertexCount(), Map.of(), null));
            when(storage.terrainRange(section)).thenReturn(range);
            when(storage.matchesTerrainRange(section, range, arena, range.vertexBuffer(), null, 0, false)).thenReturn(true);
            when(list.getRegion()).thenReturn(region);
            when(list.selects(index, section, range.geometryId())).thenReturn(true);
            when(list.selectionIdentity()).thenReturn(new Object());
            assertSame(range, commands.record(index, 0, 1, computeSlot));
        }

        SortedRenderLists lists(TerrainPipeline pipeline, int frame, boolean primary, boolean portal) {
            var lists = mock(SortedRenderLists.class);
            var viewport = new Viewport((x0, y0, z0, x1, y1, z1) -> true, new Vector3d(8, 8, 8));
            when(lists.terrainView()).thenReturn(new TerrainView(frame, viewport, frame, primary, false, portal));
            when(lists.terrainPipeline()).thenReturn(pipeline);
            when(lists.terrainCurrent()).thenReturn(true);
            return lists;
        }

        boolean allow(SortedRenderLists lists) {
            return commands.allow(lists, list, pass, page, tessellation, 1);
        }

        void submit(SortedRenderLists lists) {
            assertTrue(allow(lists));
            try (var draw = commands.beginDraw(lists, pass)) {
                assertNotNull(draw);
                try (var scope = draw.openObserver()) {
                    assertTrue(draw.readyToSubmit());
                    draw.complete();
                }
            }
        }
    }

    private static final class RecordingPolicy implements TerrainPipeline {
        final boolean acceptsSelection;
        int batchPolicies, memberPolicies, opened, closed, submitted;
        Runnable open;

        RecordingPolicy(boolean acceptsSelection) {
            this.acceptsSelection = acceptsSelection;
        }

        @Override
        public boolean acceptsVisibleGeometry(TerrainView view, TerrainRenderPass pass) {
            batchPolicies++;
            return acceptsSelection;
        }

        @Override
        public boolean allowDraw(TerrainView view, RenderSection section, TerrainRenderPass pass, TerrainRange range) {
            memberPolicies++;
            return true;
        }

        @Override
        public TerrainScope beginDraw(TerrainView view, TerrainRenderPass pass, TerrainBatch batch) {
            opened++;
            if (open != null) open.run();
            return () -> closed++;
        }

        @Override
        public void submitted(TerrainView view, TerrainRenderPass pass, TerrainBatch batch) {
            assertEquals(opened, closed);
            submitted++;
        }
    }
}
