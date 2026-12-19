package com.dhj.actinium.resourcepack.item;

import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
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
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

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

    private static TextureAtlasSprite sprite(String name, int x) {
        TextureAtlasSprite sprite = new TextureAtlasSprite(name) {};
        sprite.setIconWidth(16);
        sprite.setIconHeight(16);
        sprite.initSprite(64, 64, x, 0, false);
        return sprite;
    }
}
