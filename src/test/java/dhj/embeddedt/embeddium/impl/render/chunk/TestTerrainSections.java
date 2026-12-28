package dhj.embeddedt.embeddium.impl.render.chunk;

import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;

public final class TestTerrainSections {
    private TestTerrainSections() {
    }

    public static RenderSection add(RenderRegion region, int x, int y, int z) {
        var section = new RenderSection(region, x, y, z);
        section.attachTerrain(new TerrainSection());
        region.addSection(section);
        return section;
    }
}
