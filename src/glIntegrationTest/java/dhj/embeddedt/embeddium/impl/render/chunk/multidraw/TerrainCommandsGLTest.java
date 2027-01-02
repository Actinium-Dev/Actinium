package dhj.embeddedt.embeddium.impl.render.chunk.multidraw;

import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainRange;
import dhj.embeddedt.embeddium.impl.gl.device.RenderDevice;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.data.SectionRenderDataStorage;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderList;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.RenderVisualsService;
import dhj.embeddedt.embeddium.impl.render.chunk.region.TestRegions;
import dhj.embeddedt.embeddium.impl.render.viewport.CameraTransform;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TerrainCommandsGLTest extends GLStateManagerIntegrationFixture {
    private final RenderSection section = new RenderSection(TestRegions.create(0), 1, 2, 3);
    private final int index = section.getSectionIndex();
    private final TerrainRange range = new TerrainRange(7, 0, 1, 0, 4, 12, 0, 0);
    private final SectionRenderDataStorage storage =
        new SectionRenderDataStorage(QuadPrimitiveType.TRIANGULATED, false, 4) {
            @Override public TerrainRow terrainDrawRow(int slot) {
                return slot != index ? null : new TerrainRow(section, range.geometryId(), range.indexId(),
                    null, null, range.vertexCount(), Map.of(), null);
            }

            @Override public TerrainRange terrainRange(RenderSection owner) {
                return owner == section ? range : null;
            }
        };
    private final TerrainCommands commands = new TerrainCommands(storage, 0);

    @AfterEach
    void release() {
        RenderDevice.INSTANCE.makeActive();
        try (var commands = RenderDevice.INSTANCE.createCommandList()) {
            storage.delete(commands);
        } finally {
            RenderDevice.INSTANCE.makeInactive();
        }
    }

    private void record() {
        assertSame(range, commands.record(index, 0, 2, 6));
        commands.check(range, 4, 12, 0);
        commands.check(range, 12, 6, 0);
        commands.remember(index, 5, 12);
    }

    @Test
    void aNewCommandBaseCanReuseOnlyTheSameSectionSlotAndVisibleFaces() {
        record();
        assertTrue(commands.finishRecording(2));
        var member = commands.batch().member(0);
        assertTrue(commands.restart(storage, 23));
        assertNull(commands.replay(index, 0, 6, 1));
        assertNull(commands.replay(index, 0, 7, 5));
        assertNull(commands.replay(index, 1, 6, 5));
        assertNull(commands.replay(index ^ 1, 0, 6, 5));
        assertSame(member, commands.replay(index, 0, 6, 5));
        assertEquals(12, commands.maximumElements(index));
        assertTrue(commands.finishRecording(2));
        assertEquals(23, commands.batch().commandBase());
        assertEquals(2, commands.batch().commandCount());
    }

    @Test
    void aStagedRegionRequiresThePreviousWalkAndTheExactEntryAndCommandOffsets() {
        var list = new ChunkRenderList(section.getRegion());
        int geometry = 1 << RenderVisualsService.HAS_BLOCK_GEOMETRY;
        list.add(index, geometry);
        list.add(index ^ 1, geometry);
        record();
        assertTrue(commands.finishRecording(2));
        var member = commands.batch().member(0);
        commands.staged(5, 8, list, 5, null, 12);
        assertTrue(commands.restart(storage, 0));
        assertFalse(commands.reuseStaging(7, 8, list, 5, null));
        assertFalse(commands.reuseStaging(6, 7, list, 5, null));
        assertFalse(commands.reuseStaging(6, 8, list, 1, null));
        list.reset();
        list.add(index ^ 1, geometry);
        list.add(index, geometry);
        assertFalse(commands.reuseStaging(6, 8, list, 5, null));
        list.reset();
        list.add(index, geometry);
        list.add(index ^ 1, geometry);
        assertTrue(commands.reuseStaging(6, 8, list, 5, null));
        assertTrue(commands.finishRecording(2));
        assertSame(member, commands.batch().member(0));
        assertEquals(12, commands.stagedMaximum());
        assertTrue(commands.restart(storage, 1));
        assertFalse(commands.reuseStaging(7, 8, list, 5, null));
    }

    @Test
    void aNonUniformRegionChecksCameraCellsAndRejectsStorageChanges() {
        var list = new ChunkRenderList(section.getRegion());
        list.add(index, 1 << RenderVisualsService.HAS_BLOCK_GEOMETRY);
        record();
        assertTrue(commands.finishRecording(2));
        var camera = new CameraTransform(-12.5, 20, 3);
        int mask = BatchAssembler.MASK_NOT_UNIFORM;
        commands.staged(1, 0, list, mask, camera, 12);
        assertTrue(commands.restart(storage, 0));
        assertFalse(commands.reuseStaging(2, 0, list, mask, new CameraTransform(-13, 20, 3)));
        assertTrue(commands.reuseStaging(2, 0, list, mask, new CameraTransform(-12.1, 20, 3)));
        assertTrue(commands.finishRecording(2));
        storage.invalidateCachedBatches();
        assertTrue(commands.restart(storage, 0));
        assertFalse(commands.reuseStaging(3, 0, list, mask, camera));
    }

    @Test
    void aRebaseOrAnIncompleteWalkCannotReuseThePreviousRanges() {
        record();
        assertTrue(commands.finishRecording(2));
        storage.onBufferResized();
        assertTrue(commands.restart(storage, 0));
        assertNull(commands.replay(index, 0, 6, 5));
        record();
        assertTrue(commands.restart(storage, 0));
        assertNull(commands.replay(index, 0, 6, 5));
        record();
        storage.invalidateCachedBatches();
        assertFalse(commands.finishRecording(2));
        assertTrue(commands.restart(storage, 0));
        assertNull(commands.replay(index, 0, 6, 5));
    }
}
