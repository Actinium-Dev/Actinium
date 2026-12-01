package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeInstances;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;

/** Keeps registered geometry ranges with the model part that owns their lifetime. */
final class GpuCubeGeometry {
    private final CubeParams[] cubes;
    private final Reference2IntOpenHashMap<EntityTextureAtlas.Slot> regions = new Reference2IntOpenHashMap<>();
    private GpuCubeInstances backend;
    private EntityTextureAtlas.Slot lastRegion;
    private int lastIndex = -1;

    GpuCubeGeometry(CubeParams[] cubes) {
        this.cubes = cubes;
        regions.defaultReturnValue(-1);
    }

    int descriptor(GpuCubeInstances current, EntityTextureAtlas.Slot region) {
        if (backend != current) {
            retire();
            backend = current;
        }
        if (lastIndex >= 0 && lastRegion == region) return lastIndex;
        int index = regions.getInt(region);
        if (index < 0) {
            final EntityTextureAtlas.Slot uv = region != null ? region : EntityTextureAtlas.Slot.WHOLE_TEXTURE;
            index = current.register(cubes, region, uv.u, uv.v, uv.w, uv.h);
            regions.put(region, index);
        }
        lastRegion = region;
        lastIndex = index;
        return index;
    }

    void retireRegion(EntityTextureAtlas.Slot region) {
        if (backend != null && regions.removeInt(region) >= 0) backend.retire(cubes, region);
        if (lastRegion == region) lastIndex = -1;
    }

    void forget() {
        regions.clear();
        backend = null;
        lastRegion = null;
        lastIndex = -1;
    }

    void retire() {
        if (backend != null) {
            for (EntityTextureAtlas.Slot region : regions.keySet()) backend.retire(cubes, region);
        }
        forget();
    }
}
