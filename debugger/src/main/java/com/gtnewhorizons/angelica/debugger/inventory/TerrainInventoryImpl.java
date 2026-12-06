package com.gtnewhorizons.angelica.debugger.inventory;

import com.gtnewhorizons.angelica.glsm.debug.TerrainInventory;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

public final class TerrainInventoryImpl implements TerrainInventory {
    private final History meshes = new History();
    private final History candidates = new History();
    private long revision;

    @Override
    public void recordInstalled(long section, Map<String, BitSet> blocks) {
        if (meshes.record(section, blocks)) revision++;
    }

    @Override
    public void recordDrawCandidate(long section, Map<String, BitSet> blocks) {
        if (candidates.record(section, blocks)) revision++;
    }

    @Override
    public long revision() {
        return revision;
    }

    @Override
    public String export() {
        StringBuilder output = new StringBuilder("installedSections=").append(meshes.sections.size())
            .append(" drawCandidateSections=").append(candidates.sections.size());
        meshes.appendCounts(output, "TERRAIN_MESH");
        candidates.appendCounts(output, "TERRAIN_DRAW_CANDIDATE");
        return output.toString();
    }

    private static final class History {
        private final Long2ObjectOpenHashMap<Map<String, BitSet>> sections = new Long2ObjectOpenHashMap<>();
        private final Map<String, Long> totals = new TreeMap<>();

        private boolean record(long section, Map<String, BitSet> blocks) {
            boolean changed = false;
            for (var block : blocks.entrySet()) {
                if (block.getValue().isEmpty()) continue;
                var known = sections.computeIfAbsent(section, ignored -> new HashMap<>());
                BitSet previous = known.get(block.getKey());
                if (previous != null && previous.equals(block.getValue())) continue;
                BitSet union = (BitSet) block.getValue().clone();
                if (previous != null) union.or(previous);
                int added = union.cardinality() - (previous == null ? 0 : previous.cardinality());
                if (added == 0) continue;
                known.put(block.getKey(), union);
                totals.merge(block.getKey(), (long) added, Long::sum);
                changed = true;
            }
            return changed;
        }

        private void appendCounts(StringBuilder output, String label) {
            totals.forEach((id, count) -> output.append('\n').append(label).append('\t').append(count).append('\t').append(id));
        }
    }
}
