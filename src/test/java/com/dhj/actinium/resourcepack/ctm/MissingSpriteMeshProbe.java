package com.dhj.actinium.resourcepack.ctm;

import com.dhj.actinium.compat.farmersfuturedelight.FarmersFutureDelightProbe;
import com.dhj.actinium.render.terrain.compile.VintageChunkBuildContext;
import com.dhj.actinium.render.terrain.compile.light.LightDataCache;
import com.dhj.actinium.render.terrain.compile.pipeline.VintageBlockRenderer;
import com.dhj.actinium.resourcepack.ResourcePackReload;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.dhj.actinium.world.cloned.ActiniumBlockAccess;
import dhj.embeddedt.embeddium.impl.model.quad.properties.ModelQuadFacing;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildBuffers;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.data.MinecraftBuiltRenderSectionData;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexEncoder;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.impl.VanillaLikeChunkVertex;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockRendererDispatcher;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.FaceBakery;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.block.model.ModelBlock;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.client.renderer.block.model.ModelRotation;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.color.BlockColors;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.client.event.TextureStitchEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Loader;
import org.mockito.MockMakers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

public final class MissingSpriteMeshProbe {
    private static final TextureAtlasSprite SOURCE = new Sprite("test:blocks/source", 0);
    private static final TextureAtlasSprite REPLACEMENT = new Sprite("test:blocks/replacement", 16);
    private static final TextureAtlasSprite STONE = new Sprite("minecraft:blocks/stone", 32);

    private static TextureMap atlas() {
        return new TextureMap("textures") {
            @Override public TextureAtlasSprite getAtlasSprite(String name) {
                if (name.equals(SOURCE.getIconName())) return SOURCE;
                if (name.equals(REPLACEMENT.getIconName())) return REPLACEMENT;
                if (name.equals(STONE.getIconName())) return STONE;
                return super.getAtlasSprite(name);
            }
        };
    }

    public static void main(String[] args) throws Exception {
        Bootstrap.register();
        var loader = Loader.instance();
        loader.setupTestHarness(loader.getMinecraftModContainer());
        loader.setActiveModContainer(loader.getMinecraftModContainer());
        var resources = new SimpleReloadableResourceManager(new MetadataSerializer());
        var folder = Path.of(".").toAbsolutePath().toFile();
        var atlas = atlas();
        var colors = new BlockColors();
        var client = new Minecraft(ResourceReloadProbe.configuration(folder)) {
            private final BlockRendererDispatcher dispatcher =
                    new BlockRendererDispatcher(new ModelManager(atlas).getBlockModelShapes(), colors);

            @Override public IResourceManager getResourceManager() { return resources; }
            @Override public TextureMap getTextureMapBlocks() { return atlas; }
            @Override public BlockColors getBlockColors() { return colors; }
            @Override public BlockRendererDispatcher getBlockRendererDispatcher() { return dispatcher; }
        };
        client.gameSettings = new GameSettings();
        loadCtm(resources, atlas);
        FarmersFutureDelightProbe.checkWaterloggedProperty();
        checkMesh();
        Files.writeString(Path.of("mesh.ok"), "passed");
    }

    private static void loadCtm(SimpleReloadableResourceManager resources, TextureMap atlas) throws Exception {
        var textures = Files.createDirectories(Path.of("assets/test/textures/blocks"));
        Files.createFile(textures.resolve("source.png"));
        Files.createFile(textures.resolve("replacement.png"));
        Files.writeString(textures.resolve("source.png.mcmeta"), """
                {"ctm":{"proxy":"test:blocks/replacement"}}
                """);
        var optifine = Files.createDirectories(Path.of("assets/minecraft/optifine"));
        Files.writeString(optifine.resolve("natural.properties"), "stone=F");
        ActiniumRuntime.options().resourcePacks.naturalTextures = true;
        ActiniumRuntime.options().resourcePacks.ctmModTextures = true;
        TerrainPackRules.register();
        ResourcePackReload.install();
        resources.reloadResources(List.of(new FolderResourcePack(Path.of(".").toFile())));
        ResourcePackReload.bakeModels(resources, () -> {
            MinecraftForge.EVENT_BUS.post(new TextureStitchEvent.Pre(atlas));
            MinecraftForge.EVENT_BUS.post(new TextureStitchEvent.Post(atlas));
        });
        assertNotNull(TerrainPackRules.snapshot());
    }

    private static void checkMesh() {
        var model = ModelBlock.deserialize("""
                {"elements":[{"from":[0,0,0],"to":[16,16,16],"faces":{
                 "north":{"texture":"#source"},"south":{"texture":"#source"}}}]}
                """);
        var part = model.getElements().getFirst();
        var bakery = new FaceBakery();
        var north = bakery.makeBakedQuad(part.positionFrom, part.positionTo, part.mapFaces.get(EnumFacing.NORTH),
                SOURCE, EnumFacing.NORTH, ModelRotation.X0_Y0, null, false, true);
        var south = bakery.makeBakedQuad(part.positionFrom, part.positionTo, part.mapFaces.get(EnumFacing.SOUTH),
                SOURCE, EnumFacing.SOUTH, ModelRotation.X0_Y0, null, false, true);
        var expected = bakery.makeBakedQuad(part.positionFrom, part.positionTo, part.mapFaces.get(EnumFacing.SOUTH),
                REPLACEMENT, EnumFacing.SOUTH, ModelRotation.X0_Y0, null, false, true);
        // Check that the loaded rule actually flips a stone face before exercising the mixed model.
        var stone = bakery.makeBakedQuad(part.positionFrom, part.positionTo, part.mapFaces.get(EnumFacing.NORTH),
                STONE, EnumFacing.NORTH, ModelRotation.X0_Y0, null, false, true);
        var flipped = TerrainPackRules.transformQuads(TerrainPackRules.snapshot(), Blocks.STONE.getDefaultState(),
                null, BlockPos.ORIGIN, BlockRenderLayer.SOLID, 0, List.of(stone));
        assertNotNull(flipped);
        assertEquals(Vertex.from(stone, 3).u, Vertex.from(flipped.getFirst().quad(), 0).u);

        var missing = new BakedQuad(north.getVertexData().clone(), -1, north.getFace(), null, true, north.getFormat());
        var baked = new SimpleBakedModel.Builder(model, ItemOverrideList.NONE).setTexture(SOURCE)
                .addGeneralQuad(missing).addGeneralQuad(south).makeBakedModel();
        var preview = TerrainPackRules.itemModel(baked).getQuads(null, null, 0);
        assertEquals(2, preview.size());
        assertSame(missing, preview.getFirst());
        assertSame(REPLACEMENT, preview.getLast().getSprite());

        // Capture the vertices handed to the mesh encoder without initializing an OpenGL context.
        var vertices = new ArrayList<Vertex>();
        var format = new VanillaLikeChunkVertex() {
            @Override public ChunkVertexEncoder createEncoder() {
                return (ptr, material, vertex, section) -> {
                    vertices.add(new Vertex(vertex.x, vertex.y, vertex.z, vertex.u, vertex.v));
                    return ptr + STRIDE;
                };
            }
        };
        var pass = TerrainRenderPass.builder().name("solid").vertexType(format)
                .primitiveType(QuadPrimitiveType.TRIANGULATED).build();
        var solid = new Material(pass, AlphaCutoffParameter.ZERO, true);
        var buffers = new ChunkBuildBuffers(new RenderPassConfiguration<>(Map.of(BlockRenderLayer.SOLID, solid),
                Map.of(), solid, solid, solid));
        var data = new MinecraftBuiltRenderSectionData<TextureAtlasSprite, Object>();
        buffers.init(data, 0);
        try {
            var context = mock(VintageChunkBuildContext.class, withSettings().mockMaker(MockMakers.SUBCLASS));
            when(context.getRenderBuffers()).thenReturn(buffers);
            var access = mock(ActiniumBlockAccess.class, withSettings().mockMaker(MockMakers.PROXY));
            when(access.getBlockState(any())).thenReturn(Blocks.AIR.getDefaultState());
            when(access.getBlockState(BlockPos.ORIGIN)).thenReturn(Blocks.STONE.getDefaultState());
            var light = new LightDataCache(access);
            light.reset(0, 0, 0);
            var renderer = new VintageBlockRenderer(context, light);
            assertTrue(renderer.renderModel(baked, Blocks.STONE.getDefaultState(), BlockPos.ORIGIN, access,
                    BlockRenderLayer.SOLID));
            assertEquals(4, buffers.get(solid).getVertexBuffer(ModelQuadFacing.NEG_Z).count());
            assertEquals(4, buffers.get(solid).getVertexBuffer(ModelQuadFacing.POS_Z).count());
            assertEquals(8, vertices.size());
            for (int i = 0; i < 4; i++) {
                assertEquals(Vertex.from(north, i), vertices.get(i));
                var back = vertices.get(4 + i);
                var mapped = Vertex.from(expected, i);
                assertEquals(mapped.u, back.u, 1e-6f);
                assertEquals(mapped.v, back.v, 1e-6f);
            }
            assertEquals(List.of(REPLACEMENT), List.copyOf(data.animatedSprites));
        } finally {
            buffers.destroy();
        }
    }

    private record Vertex(float x, float y, float z, float u, float v) {
        static Vertex from(BakedQuad quad, int index) {
            int offset = index * quad.getFormat().getIntegerSize();
            int uv = offset + quad.getFormat().getUvOffsetById(0) / Integer.BYTES;
            int[] data = quad.getVertexData();
            return new Vertex(Float.intBitsToFloat(data[offset]), Float.intBitsToFloat(data[offset + 1]),
                    Float.intBitsToFloat(data[offset + 2]), Float.intBitsToFloat(data[uv]), Float.intBitsToFloat(data[uv + 1]));
        }
    }

    private static final class Sprite extends TextureAtlasSprite {
        Sprite(String name, int x) {
            super(name);
            setIconWidth(16);
            setIconHeight(16);
            initSprite(64, 64, x, 0, false);
        }

        @Override public boolean hasAnimationMetadata() { return this == REPLACEMENT; }
    }
}
