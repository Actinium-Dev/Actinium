package com.dhj.actinium.render.terrain.compile;

import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.sprite.SpriteTransparencyLevel;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.sampling.TerrainSampling;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.BlockRenderLayer;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertSame;

class CutoutGlassTest {
    private final TerrainRenderPass pass = TerrainRenderPass.builder().name("cutout")
            .vertexType(ChunkMeshFormats.COMPACT).primitiveType(QuadPrimitiveType.TRIANGULATED)
            .fragmentDiscard(true).build();
    private final Material cutout = new Material(pass, AlphaCutoffParameter.HALF, false);
    private final Material mipped = new Material(pass, AlphaCutoffParameter.HALF, true);
    private final Material coverage = Material.coverageCutout(pass);

    private RenderPassConfiguration<BlockRenderLayer> config(Map<String, Material> named) {
        return new RenderPassConfiguration<>(Map.of(BlockRenderLayer.CUTOUT, cutout), Map.of(),
                mipped, mipped, mipped, mipped, named, TerrainSampling.NATIVE);
    }

    @Test
    void onlyAlignedBinarySpritesInTheOriginalPassReceiveCoverage() {
        var config = config(Map.of(CutoutGlass.KEY, coverage));
        var single = new Sprite(16, 16, SpriteTransparencyLevel.TRANSPARENT);
        assertSame(coverage, CutoutGlass.select(config, cutout, single));
        assertSame(coverage, CutoutGlass.select(config, cutout, new Sprite(32, 0, SpriteTransparencyLevel.TRANSPARENT)));
        assertSame(mipped, CutoutGlass.select(config, mipped, single));
        assertSame(cutout, CutoutGlass.select(config(Map.of()), cutout, single));
        assertSame(cutout, CutoutGlass.select(config, cutout, new Sprite(16, 8, SpriteTransparencyLevel.TRANSPARENT)));
        assertSame(cutout, CutoutGlass.select(config, cutout, new Sprite(8, 0, SpriteTransparencyLevel.TRANSPARENT)));
        assertSame(cutout, CutoutGlass.select(config, cutout, new Sprite(16, 0, SpriteTransparencyLevel.TRANSLUCENT)));
        assertSame(cutout, CutoutGlass.select(config, cutout, new Sprite(16, 0, SpriteTransparencyLevel.OPAQUE)));
        assertSame(cutout, CutoutGlass.select(config, cutout, null));
    }

    @Test
    void bloomOnlyMarksBinaryMasksOfTheExpectedSizeInTheSameMippedPass() {
        var bloom = Material.coverageBloom(pass);
        var config = config(Map.of(CutoutGlass.BLOOM_KEY, bloom));
        var lamp = new Sprite(16, 16, SpriteTransparencyLevel.TRANSPARENT);
        assertSame(bloom, CutoutGlass.selectBloom(config, mipped, lamp));
        assertSame(mipped, CutoutGlass.selectBloom(config(Map.of()), mipped, lamp));
        assertSame(cutout, CutoutGlass.selectBloom(config, cutout, lamp));
        assertSame(mipped, CutoutGlass.selectBloom(config, mipped, null));
        assertSame(mipped, CutoutGlass.selectBloom(config, mipped, new Sprite(16, 8, SpriteTransparencyLevel.TRANSPARENT)));
        assertSame(mipped, CutoutGlass.selectBloom(config, mipped, new Sprite(32, 0, SpriteTransparencyLevel.TRANSPARENT)));
        assertSame(mipped, CutoutGlass.selectBloom(config, mipped, new Sprite(16, 0, SpriteTransparencyLevel.TRANSLUCENT)));
        assertSame(mipped, CutoutGlass.selectBloom(config, mipped, new Sprite(16, 0, SpriteTransparencyLevel.OPAQUE)));
    }

    @Test
    void bloomRespectsCutoutMasksWithoutChangingOtherLampsOrMovingGeometry() {
        var bloom = Material.coverageBloom(pass);
        var config = config(Map.of(CutoutGlass.BLOOM_KEY, bloom, CutoutGlass.BLOOM_CUTOUT_KEY, cutout));
        var mask = new Sprite(16, 16, SpriteTransparencyLevel.TRANSPARENT);
        var shellLight = CutoutGlass.bloomMask(config, mipped, mask);
        assertSame(cutout, CutoutGlass.selectBloom(config, shellLight, mask));
        assertSame(bloom, CutoutGlass.selectBloom(config, mipped, mask));
        assertSame(mipped, CutoutGlass.bloomMask(config, mipped, null));
        for (var level : new SpriteTransparencyLevel[] {SpriteTransparencyLevel.OPAQUE, SpriteTransparencyLevel.TRANSLUCENT}) {
            assertSame(mipped, CutoutGlass.bloomMask(config, mipped, new Sprite(16, 0, level)));
        }
        var otherPass = TerrainRenderPass.builder().name("other").vertexType(ChunkMeshFormats.COMPACT)
                .primitiveType(QuadPrimitiveType.TRIANGULATED).fragmentDiscard(true).build();
        var custom = new Material(otherPass, AlphaCutoffParameter.HALF, true);
        assertSame(custom, CutoutGlass.bloomMask(config, custom, mask));
        assertSame(mipped, CutoutGlass.bloomMask(config(Map.of()), mipped, mask));
    }

    private static final class Sprite extends TextureAtlasSprite implements SpriteTransparencyLevel.Holder {
        private final SpriteTransparencyLevel transparency;

        Sprite(int width, int x, SpriteTransparencyLevel transparency) {
            super("test:glass");
            this.transparency = transparency;
            setIconWidth(width);
            setIconHeight(width);
            initSprite(64, 64, x, 0, false);
        }

        @Override
        public SpriteTransparencyLevel embeddium$getTransparencyLevel() {
            return transparency;
        }
    }
}
