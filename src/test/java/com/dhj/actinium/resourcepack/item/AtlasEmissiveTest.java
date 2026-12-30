package com.dhj.actinium.resourcepack.item;

import com.dhj.actinium.render.terrain.compile.pipeline.TerrainPackGeometry;
import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import com.dhj.actinium.resourcepack.ctm.TerrainPackRules.Light;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AtlasEmissiveTest {
    @Test
    void skipsMissingCompanionsBeforeOpeningResources(@TempDir Path root) throws IOException {
        var assets = Files.createDirectories(root.resolve("assets/minecraft/optifine/ctm"));
        Files.writeString(assets.resolveSibling("emissive.properties"), "suffix.emissive=_glow");
        Files.createFile(assets.resolve("stone_glow.png"));
        Files.createFile(Files.createDirectories(root.resolve("assets/minecraft/textures/blocks")).resolve("dirt_glow.png"));
        Files.createFile(Files.createDirectories(root.resolve("assets/test/textures/blocks")).resolve("lamp_glow.png"));
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer()) {
            int misses;

            @Override
            public IResource getResource(ResourceLocation id) throws IOException {
                if (id.getPath().endsWith("dirt_glow.png")) misses++;
                return super.getResource(id);
            }
        };
        var pack = new FolderResourcePack(root.toFile());
        manager.reloadResourcePack(pack);
        var module = new AtlasEmissiveModule();
        var atlas = new TextureMap("textures");
        module.registerSprites(module.prepare(ResourcePackTestSupport.index(manager, List.of(pack))), atlas);
        AtlasEmissiveStitch.register(atlas, manager, Map.of(
                "test:blocks/lamp", sprite("lamp", 0),
                "test:blocks/dirt", sprite("dirt", 0),
                "minecraft:actinium_ctm/ctm/stone", sprite("stone", 0)));
        assertNotNull(atlas.getTextureExtry("test:blocks/lamp_glow"));
        assertNotNull(atlas.getTextureExtry("minecraft:actinium_ctm/ctm/stone_glow"));
        assertNull(atlas.getTextureExtry("test:blocks/dirt_glow"));
        assertEquals(0, manager.misses);
    }

    @Test
    void remapsUvsAndAddsFullLightWithoutChangingSourceQuad() {
        TextureAtlasSprite base = sprite("base", 0);
        TextureAtlasSprite glow = sprite("glow", 32);
        VertexFormat item = DefaultVertexFormats.ITEM;
        int uv = item.getUvOffsetById(0) / Integer.BYTES;
        int[] data = new int[item.getIntegerSize() * 4];
        for (int i = 0; i < 4; i++) {
            int offset = i * item.getIntegerSize() + uv;
            data[offset] = Float.floatToRawIntBits(base.getInterpolatedU(4));
            data[offset + 1] = Float.floatToRawIntBits(base.getInterpolatedV(12));
        }
        BakedQuad source = new BakedQuad(data, 2, EnumFacing.NORTH, base, true, item);
        BakedQuad result = new AtlasEmissive(Map.of(base, glow)).copy(source);
        assertSame(glow, result.getSprite());
        assertEquals(source.getTintIndex(), result.getTintIndex());
        assertFalse(result.shouldApplyDiffuseLighting());
        assertFalse(source.getFormat().hasUvOffset(1));
        assertEquals(base.getInterpolatedU(4), Float.intBitsToFloat(source.getVertexData()[uv]));
        for (int i = 0; i < 4; i++) {
            int offset = i * result.getFormat().getIntegerSize();
            assertEquals(glow.getInterpolatedU(4), Float.intBitsToFloat(result.getVertexData()[offset + uv]), 1e-6);
            assertEquals(glow.getInterpolatedV(12), Float.intBitsToFloat(result.getVertexData()[offset + uv + 1]), 1e-6);
            assertEquals(0x00F000F0, result.getVertexData()[offset + result.getFormat().getUvOffsetById(1) / Integer.BYTES]);
        }
        assertNull(new AtlasEmissive(Map.of()).copy(source));
    }

    @ParameterizedTest
    @CsvSource({"SOLID,CUTOUT_MIPPED", "CUTOUT,CUTOUT", "CUTOUT_MIPPED,CUTOUT_MIPPED", "TRANSLUCENT,TRANSLUCENT"})
    void terrainEmissiveCopiesRespectSpriteAlpha(BlockRenderLayer layer, BlockRenderLayer expected) {
        var base = sprite("base", 0);
        var glow = sprite("glow", 32);
        var geometry = new TerrainPackGeometry(null, new AtlasEmissive(Map.of(base, glow)));
        var format = DefaultVertexFormats.BLOCK;
        var plain = new BakedQuad(new int[format.getIntegerSize() * 4], -1, EnumFacing.NORTH,
                sprite("plain", 16), true, format);
        var source = new BakedQuad(new int[format.getIntegerSize() * 4], 2, EnumFacing.NORTH, base, true, format);
        for (boolean override : new boolean[]{false, true}) {
            var original = layer == BlockRenderLayer.SOLID ? BlockRenderLayer.TRANSLUCENT : BlockRenderLayer.SOLID;
            var output = geometry.transform(null, null, BlockPos.ORIGIN, override ? original : layer, layer, override,
                    EnumFacing.NORTH, 0, List.of(plain, source, plain), null);
            assertNotNull(output);
            assertEquals(4, output.size());
            assertSame(plain, output.getFirst().quad());
            assertSame(source, output.get(1).quad());
            assertEquals(layer, output.get(1).layer());
            var copy = output.get(2);
            assertSame(glow, copy.quad().getSprite());
            assertEquals(expected, copy.layer());
            assertNull(copy.renderPass());
            assertTrue(copy.appended());
            assertEquals(2, copy.tintIndex());
            assertEquals(new Light(15, 15), copy.light());
            assertSame(plain, output.getLast().quad());
        }
    }

    private static TextureAtlasSprite sprite(String name, int x) {
        TextureAtlasSprite sprite = new TextureAtlasSprite(name) {};
        sprite.setIconWidth(16);
        sprite.setIconHeight(16);
        sprite.initSprite(64, 64, x, 0, false);
        return sprite;
    }
}
