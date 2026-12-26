package dhj.embeddedt.embeddium.impl.render.chunk;

import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.SectionLattice;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.SectionLattice.SectionRange;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SectionColumnsTest {
    private final Set<Vector3i> active = new HashSet<>();
    private final Set<Vector3i> removed = new HashSet<>();

    private void add(int x, int y, int z) {
        assertTrue(active.add(new Vector3i(x, y, z)));
    }

    private void remove(int x, int y, int z) {
        var position = new Vector3i(x, y, z);
        assertTrue(active.remove(position));
        removed.add(position);
    }

    @Test
    void nestedCamerasRetainParentsAndApplyColumnEventsToEveryBand() {
        var columns = new SectionColumns(-2_000_000, 2_000_000, 2, this::add, this::remove);
        columns.load(2, 3);
        var parent = new SectionRange(0, 2);
        columns.move(parent, List.of());
        try (var outer = columns.saveRange()) {
            columns.move(new SectionRange(100, 102), List.of());
            assertTrue(removed.isEmpty());
            try (var inner = columns.saveRange()) {
                columns.move(new SectionRange(101, 103), List.of());
                columns.load(5, 6);
                columns.unload(2, 3);
                assertEquals(Set.of(new Vector3i(5, 0, 6), new Vector3i(5, 1, 6),
                    new Vector3i(5, 100, 6), new Vector3i(5, 101, 6), new Vector3i(5, 102, 6)), active);
            }
            assertEquals(4, active.size());
        }
        assertEquals(parent, columns.range());
        assertEquals(Set.of(new Vector3i(5, 0, 6), new Vector3i(5, 1, 6)), active);
    }

    @Test
    void aVerticalTeleportCannotReuseAnOuterSectionsPackedCoordinate() {
        var columns = new SectionColumns(-2_000_000, 2_000_000, 2, this::add, this::remove);
        columns.load(0, 0);
        columns.move(new SectionRange(-1, 0), List.of());
        try (var ignored = columns.saveRange()) {
            int top = 1 << 20;
            columns.move(new SectionRange(top - 1, top), List.of());
            assertEquals(Set.of(new Vector3i(0, top - 1, 0)), active);
        }
        assertEquals(Set.of(new Vector3i(0, -1, 0)), active);
    }

    @Test
    void ordinaryColumnIsReadyBeforeTheFirstSearch() {
        var columns = new SectionColumns(0, 16, 2, this::add, this::remove);
        columns.load(-1, 2);
        assertTrue(active.contains(new Vector3i(-1, 0, 2)));
        assertTrue(active.contains(new Vector3i(-1, 15, 2)));
        columns.unload(-1, 2);
        assertTrue(active.isEmpty());
    }

    @Test
    void tallColumnsKeepOverlapsAndSkipTheGapOnTeleport() {
        int min = -2_000_000;
        int max = 2_000_000;
        var lattice = new SectionLattice(min, max, true, false);
        var columns = new SectionColumns(min, max, 2, this::add, this::remove);
        columns.load(-1, 2);
        columns.load(3, -4);
        assertTrue(active.isEmpty());

        lattice.ensureWindowCovers(new Vector3i(-1, -1, 2), 32);
        columns.move(lattice.sectionRange(), List.of());
        var previous = new HashSet<>(active);
        assertTrue(previous.contains(new Vector3i(-1, -1, 2)));

        lattice.ensureWindowCovers(new Vector3i(-1, 4, 2), 32);
        columns.move(lattice.sectionRange(), List.of());
        previous.removeAll(active);
        assertEquals(previous, removed);
        assertTrue(active.contains(new Vector3i(-1, -1, 2)));

        columns.unload(3, -4);
        lattice.ensureWindowCovers(new Vector3i(-1, max + 10, 2), 32);
        columns.move(lattice.sectionRange(), List.of());
        assertTrue(active.contains(new Vector3i(-1, max - 1, 2)));
        assertTrue(active.stream().allMatch(p -> p.x == -1 && p.z == 2
                && p.y >= lattice.sectionRange().min() && p.y < max));
        columns.unload(-1, 2);
        assertTrue(active.isEmpty());
    }
}
