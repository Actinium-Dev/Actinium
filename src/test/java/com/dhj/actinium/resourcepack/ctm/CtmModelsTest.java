package com.dhj.actinium.resourcepack.ctm;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import com.dhj.actinium.resourcepack.ctm.client.ctm.CtmCustomLogic;
import com.dhj.actinium.resourcepack.ctm.client.ctm.CtmMcmetaParser;
import com.dhj.actinium.resourcepack.ctm.client.ctm.CtmSubmap;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonParser;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.BlockPart;
import net.minecraft.client.renderer.block.model.FaceBakery;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.block.model.ModelBlock;
import net.minecraft.client.renderer.block.model.ModelRotation;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.client.model.IModel;
import net.minecraftforge.common.model.IModelState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CtmModelsTest {
    private static final ResourceLocation MODEL = new ResourceLocation("test:models/block/ctm");
    private static final ResourceLocation SOURCE = new ResourceLocation("test:blocks/source");
    private static final ResourceLocation REPLACEMENT = new ResourceLocation("test:blocks/replacement");

    @TempDir
    Path directory;

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void textureStringUsesItsMetadataAndOnlyReplacesTheMatchingTintIndex() throws Exception {
        write("models/block/ctm.json", """
                {"ctm_version":1,"ctm_overrides":{"3":"test:blocks/replacement"}}
                """);
        write("textures/blocks/replacement.png.mcmeta", """
                {"ctm":{"ctm_version":1,"layer":"TRANSLUCENT","extra":{"light":{"block":12,"sky":4}}}}
                """);
        var resources = new CtmModels(index(), Map.of(), false);
        var original = new TestModel(sourceModel());
        IModel model = resources.wrap(MODEL, original);
        assertInstanceOf(CtmModel.class, model);
        assertTrue(resources.hasOverrides());
        assertTrue(model.getTextures().containsAll(List.of(SOURCE, REPLACEMENT)));
        var sprites = sprites();
        IBakedModel baked = model.bake(ModelRotation.X0_Y0, DefaultVertexFormats.BLOCK, sprites::get);
        IBakedModel plain = original.bake(ModelRotation.X0_Y0, DefaultVertexFormats.BLOCK, sprites::get);
        var quads = baked.getQuads(Blocks.STONE.getDefaultState(), null, 0);
        assertSame(sprites.get(REPLACEMENT), quads.getFirst().getSprite());
        assertSame(sprites.get(SOURCE), quads.getLast().getSprite());
        assertFalse(quads.getLast() instanceof CtmModelQuad);
        assertSame(quads.getFirst(), baked.getQuads(Blocks.STONE.getDefaultState(), null, 0).getFirst());
        assertSame(sprites.get(SOURCE), plain.getQuads(null, null, 0).getFirst().getSprite());
        assertEquals(3, quads.getFirst().getTintIndex());

        var snapshot = new TerrainPackRules.Snapshot(List.of(), List.of(), null, null, true);
        var output = TerrainPackRules.transform(snapshot, Blocks.STONE.getDefaultState(), null, BlockPos.ORIGIN,
                BlockRenderLayer.SOLID, BlockRenderLayer.SOLID, null, 0, quads);
        assertEquals(BlockRenderLayer.TRANSLUCENT, output.getFirst().layer());
        assertEquals(new TerrainPackRules.Light(12, 4), output.getFirst().light());
        assertEquals(BlockRenderLayer.SOLID, output.getLast().layer());
        assertNull(output.getLast().light());
        var item = baked.getQuads(null, null, 0).getFirst();
        int light = item.getFormat().getUvOffsetById(1) / Integer.BYTES;
        for (int vertex = 0; vertex < 4; vertex++) {
            assertEquals(0x004000c0, item.getVertexData()[vertex * item.getFormat().getIntegerSize() + light]);
        }
        assertTrue(item.shouldApplyDiffuseLighting());
        assertSame(baked, baked.handlePerspective(ItemCameraTransforms.TransformType.GUI).getLeft());
        int uv = DefaultVertexFormats.BLOCK.getUvOffsetById(0) / 4;
        for (int vertex = 0; vertex < 4; vertex++) {
            int offset = vertex * DefaultVertexFormats.BLOCK.getIntegerSize();
            for (int axis = 0; axis < 3; axis++) {
                assertEquals(plain.getQuads(null, null, 0).getFirst().getVertexData()[offset + axis],
                        quads.getFirst().getVertexData()[offset + axis]);
            }
            float sourceU = Float.intBitsToFloat(plain.getQuads(null, null, 0).getFirst().getVertexData()[offset + uv]);
            float targetU = Float.intBitsToFloat(quads.getFirst().getVertexData()[offset + uv]);
            assertEquals(sprites.get(SOURCE).getUnInterpolatedU(sourceU),
                    sprites.get(REPLACEMENT).getUnInterpolatedU(targetU), 0.0001);
        }
    }

    @Test
    void inlineMetadataReplacesTextureMetadataAndRegistersTextureVariablesAfterRetexture() throws Exception {
        write("models/block/ctm.json", """
                {"ctm_version":1,"ctm_overrides":{"3":{
                  "texture":"#replacement","type":"ctm","textures":["#sheet"],"extra":{"light":9}
                }}}
                """);
        write("textures/blocks/replacement.png.mcmeta", """
                {"ctm":{"ctm_version":1,"layer":"TRANSLUCENT","extra":{"light":2}}}
                """);
        var resources = new CtmModels(index(), Map.of(), true);
        IModel model = resources.wrap(MODEL, new TestModel(sourceModel()));
        var newTexture = new ResourceLocation("test:blocks/variant");
        var newSheet = new ResourceLocation("test:blocks/variant_sheet");
        IModel variant = model.retexture(ImmutableMap.of("replacement", newTexture.toString(), "sheet", newSheet.toString()));
        assertNotSame(model, variant);
        assertTrue(variant.getTextures().containsAll(List.of(newTexture, newSheet)));
        assertTrue(model.getTextures().contains(REPLACEMENT));
        assertFalse(model.getTextures().contains(newTexture));
        var sprites = sprites();
        sprites.put(newTexture, sprite(newTexture, 32));
        sprites.put(newSheet, sprite(newSheet, 48));
        var baked = variant.bake(ModelRotation.X0_Y90, DefaultVertexFormats.BLOCK, sprites::get);
        var quad = assertInstanceOf(CtmModelQuad.class, baked.getQuads(Blocks.STONE.getDefaultState(), null, 0).getFirst());
        assertSame(sprites.get(newTexture), quad.getSprite());
        assertEquals(new TerrainPackRules.Light(9, 9), quad.rule.light());
        assertNull(quad.rule.layer());
        assertEquals(EnumFacing.EAST, quad.getFace());
    }

    @Test
    void inlineMetadataWithoutTextureAppliesToEverySourceTextureOnThatTintIndex() throws Exception {
        write("models/block/ctm.json", """
                {"ctm_version":1,"ctm_overrides":{"3":{"extra":{"light":11}}}}
                """);
        var resources = new CtmModels(index(), Map.of(), false);
        ModelBlock parent = ModelBlock.deserialize("""
                {"textures":{"source":"test:blocks/source","other":"test:blocks/other"},
                 "elements":[{"from":[0,0,0],"to":[16,16,16],"faces":{
                   "north":{"texture":"#source","tintindex":3},
                   "south":{"texture":"#other","tintindex":3}}}]}
                """);
        ModelBlock child = ModelBlock.deserialize("{\"parent\":\"test:block/parent\"}");
        child.parent = parent;
        IModel model = resources.wrap(MODEL, new TestModel(child));
        var sprites = sprites();
        var other = new ResourceLocation("test:blocks/other");
        sprites.put(other, sprite(other, 32));
        assertTrue(model.getTextures().containsAll(List.of(SOURCE, other)));
        var quads = model.bake(ModelRotation.X0_Y0, DefaultVertexFormats.BLOCK, sprites::get)
                .getQuads(Blocks.STONE.getDefaultState(), null, 0);
        assertEquals(2, quads.size());
        assertSame(sprites.get(SOURCE), quads.getFirst().getSprite());
        assertSame(sprites.get(other), quads.getLast().getSprite());
        var metadata = CtmMcmetaParser.parse(SOURCE, JsonParser.parseString("""
                {"ctm_version":1,"extra":{"light":1},"layer":"TRANSLUCENT"}
                """).getAsJsonObject(), "test", 0, Map.of());
        var global = TerrainCtmModule.bakeMetadata(metadata, sprites::get, false);
        var snapshot = new TerrainPackRules.Snapshot(List.of(global), List.of(), null, null, true);
        var output = TerrainPackRules.transform(snapshot, Blocks.STONE.getDefaultState(), null, BlockPos.ORIGIN,
                BlockRenderLayer.SOLID, BlockRenderLayer.SOLID, null, 0, quads);
        for (var quad : output) {
            assertEquals(new TerrainPackRules.Light(11, 11), quad.light());
            assertEquals(BlockRenderLayer.SOLID, quad.layer());
        }
    }

    @Test
    void customLogicKeepsTheOverrideLayerAndLightAfterReplacingTheSprite() throws Exception {
        write("models/block/ctm.json", """
                {"ctm_version":1,"ctm_overrides":{"3":{"type":"test:split",
                  "textures":["test:blocks/replacement"],"layer":"TRANSLUCENT","extra":{"light":13}}}}
                """);
        var logic = new CtmCustomLogic(List.of(), new int[][] { { 1 } }, new CtmCustomLogic.OutputFace[] {
                new CtmCustomLogic.OutputFace(0, CtmSubmap.X1, CtmSubmap.X1),
                new CtmCustomLogic.OutputFace(1, CtmSubmap.x2Grid()[0][0], CtmSubmap.X1)
        });
        var sprites = sprites();
        IModel model = new CtmModels(index(), Map.of("test:split", logic), false).wrap(MODEL, new TestModel(sourceModel()));
        var baked = model.bake(ModelRotation.X0_Y0, DefaultVertexFormats.BLOCK, sprites::get);
        var quads = baked.getQuads(Blocks.STONE.getDefaultState(), null, 0);
        var snapshot = new TerrainPackRules.Snapshot(List.of(), List.of(), null, null, true);
        var output = TerrainPackRules.transform(snapshot, Blocks.STONE.getDefaultState(), null, BlockPos.ORIGIN,
                BlockRenderLayer.SOLID, BlockRenderLayer.SOLID, null, 0, quads);
        assertEquals(2, output.size());
        assertSame(sprites.get(REPLACEMENT), output.getFirst().quad().getSprite());
        assertEquals(new TerrainPackRules.Light(13, 13), output.getFirst().light());
        assertEquals(BlockRenderLayer.TRANSLUCENT, output.getFirst().layer());
        assertUvBounds(output.getFirst().quad(), 0, 8, 0, 8);
        assertSame(sprites.get(SOURCE), baked.getQuads(null, null, 0).getFirst().getSprite());

        var metadata = CtmMcmetaParser.parse(SOURCE, JsonParser.parseString("""
                {"ctm_version":1,"type":"test:split","textures":["test:blocks/replacement"],
                 "layer":"TRANSLUCENT","extra":{"light":13}}
                """).getAsJsonObject(), "test", 0, Map.of("test:split", logic));
        var global = TerrainCtmModule.bakeMetadata(metadata, sprites::get, false);
        snapshot = new TerrainPackRules.Snapshot(List.of(global), List.of());
        var plain = new TestModel(sourceModel()).bake(ModelRotation.X0_Y0, DefaultVertexFormats.BLOCK, sprites::get);
        var globalOutput = TerrainPackRules.transform(snapshot, Blocks.STONE.getDefaultState(), null, BlockPos.ORIGIN,
                BlockRenderLayer.SOLID, BlockRenderLayer.SOLID, null, 0, plain.getQuads(null, null, 0));
        assertEquals(2, globalOutput.size());
        for (var quad : globalOutput) {
            assertSame(sprites.get(REPLACEMENT), quad.quad().getSprite());
            assertEquals(new TerrainPackRules.Light(13, 13), quad.light());
            assertEquals(BlockRenderLayer.TRANSLUCENT, quad.layer());
        }
    }

    @Test
    void itemPreviewUsesTheFormatTileAndAddsLightWithoutChangingTheSourceGeometry() throws Exception {
        var sprites = sprites();
        var original = new TestModel(sourceModel());
        var plain = original.bake(ModelRotation.X0_Y0, DefaultVertexFormats.BLOCK, sprites::get).getQuads(null, null, 0);
        for (String type : List.of("sctm", "ctmh", "ctm_vertical", "pillar", "random", "pattern")) {
            String additional = type.equals("pillar") ? ",\"textures\":[\"test:blocks/replacement\"]" : "";
            write("models/block/ctm.json", """
                    {"ctm_version":1,"ctm_overrides":{"3":{"type":"%s"%s,"extra":{"light":15}}}}
                    """.formatted(type, additional));
            IModel model = new CtmModels(index(), Map.of(), false).wrap(MODEL, original);
            var baked = model.bake(ModelRotation.X0_Y0, DefaultVertexFormats.BLOCK, sprites::get);
            var item = baked.getQuads(null, null, 0).getFirst();
            assertSame(sprites.get(type.equals("pillar") ? REPLACEMENT : SOURCE), item.getSprite(), type);
            assertUvBounds(item, 0, 8, 0, 8);
            assertFalse(item.shouldApplyDiffuseLighting(), type);
            assertFalse(item instanceof CtmModelQuad, type);
            assertSame(item, baked.getQuads(null, null, 0).getFirst());
            int stride = item.getFormat().getIntegerSize();
            int sourceStride = plain.getFirst().getFormat().getIntegerSize();
            int light = item.getFormat().getUvOffsetById(1) / Integer.BYTES;
            for (int vertex = 0; vertex < 4; vertex++) {
                assertEquals(0x00f000f0, item.getVertexData()[vertex * stride + light], type);
                for (int axis = 0; axis < 3; axis++) {
                    assertEquals(plain.getFirst().getVertexData()[vertex * sourceStride + axis],
                            item.getVertexData()[vertex * stride + axis], type);
                }
            }
            assertArrayEquals(plain.getLast().getVertexData(), baked.getQuads(null, null, 0).getLast().getVertexData());
        }
    }

    @Test
    void proxyTextureVariablesAndReloadsResolveAgainstTheirOwnResourceGeneration() throws Exception {
        write("models/block/ctm.json", """
                {"ctm_version":1,"ctm_overrides":{"3":{"proxy":"#replacement"}}}
                """);
        write("textures/blocks/replacement.png", "texture");
        write("textures/blocks/replacement.png.mcmeta", """
                {"ctm":{"ctm_version":1,"extra":{"light":6}}}
                """);
        var sprites = sprites();
        IModel first = new CtmModels(index(), Map.of(), false).wrap(MODEL, new TestModel(sourceModel()));
        first.getTextures();
        write("textures/blocks/replacement.png.mcmeta", """
                {"ctm":{"ctm_version":1,"extra":{"light":10}}}
                """);
        IModel second = new CtmModels(index(), Map.of(), false).wrap(MODEL, new TestModel(sourceModel()));
        var before = assertInstanceOf(CtmModelQuad.class, first.bake(ModelRotation.X0_Y0, DefaultVertexFormats.BLOCK, sprites::get)
                .getQuads(Blocks.STONE.getDefaultState(), null, 0).getFirst());
        var after = assertInstanceOf(CtmModelQuad.class, second.bake(ModelRotation.X0_Y0, DefaultVertexFormats.BLOCK, sprites::get)
                .getQuads(Blocks.STONE.getDefaultState(), null, 0).getFirst());
        assertSame(sprites.get(REPLACEMENT), before.getSprite());
        assertSame(sprites.get(REPLACEMENT), after.getSprite());
        assertEquals(new TerrainPackRules.Light(6, 6), before.rule.light());
        assertEquals(new TerrainPackRules.Light(10, 10), after.rule.light());
        Files.delete(directory.resolve("assets/test/models/block/ctm.json"));
        var original = new TestModel(sourceModel());
        var removed = new CtmModels(index(), Map.of(), false);
        assertSame(original, removed.wrap(MODEL, original));
        assertFalse(removed.hasOverrides());
    }

    @Test
    void resourceModulePublishesModelOnlyRulesAndHonorsTheMetadataOption() throws Exception {
        write("models/block/ctm.json", """
                {"ctm_version":1,"ctm_overrides":{"3":{"extra":{"light":8}}}}
                """);
        var settings = ActiniumRuntime.options().resourcePacks;
        boolean connected = settings.connectedTextures;
        boolean metadata = settings.ctmModTextures;
        boolean natural = settings.naturalTextures;
        settings.connectedTextures = false;
        settings.ctmModTextures = true;
        settings.naturalTextures = false;
        try {
            var index = index();
            assertEquals(List.of(new ResourceLocation("test:models/block/ctm.json")),
                    index.find(id -> id.getPath().startsWith("models/")));
            var module = new TerrainCtmModule();
            // FML initializes the installed-mod registry outside the unit-test runtime.
            var prepared = new TerrainCtmModule.Prepared(List.of(), Set.of(), List.of(), List.of(),
                    false, null, Map.of(), new CtmModels(index, Map.of(), false));
            var original = new TestModel(sourceModel());
            IModel model = module.modelLoad(prepared, MODEL, original);
            var sprites = sprites();
            var baked = model.bake(ModelRotation.X0_Y0, DefaultVertexFormats.BLOCK, sprites::get);
            var atlas = new TextureMap("textures");
            var snapshot = module.finish(prepared, index, atlas);
            assertNotNull(snapshot);
            var output = TerrainPackRules.transform(snapshot, Blocks.STONE.getDefaultState(), null, BlockPos.ORIGIN,
                    BlockRenderLayer.SOLID, BlockRenderLayer.SOLID, null, 0,
                    baked.getQuads(Blocks.STONE.getDefaultState(), null, 0));
            assertEquals(new TerrainPackRules.Light(8, 8), output.getFirst().light());
            settings.ctmModTextures = false;
            var disabled = module.prepare(index);
            assertSame(original, module.modelLoad(disabled, MODEL, original));
            assertNull(module.finish(disabled, index, atlas));
        } finally {
            settings.connectedTextures = connected;
            settings.ctmModTextures = metadata;
            settings.naturalTextures = natural;
        }
    }

    @Test
    void invalidModelVersionsAndOverrideTypesFailDuringModelLoading() throws Exception {
        var original = new TestModel(sourceModel());
        for (String invalid : List.of("{\"ctm_version\":2}", "{\"ctm_version\":1,\"ctm_overrides\":{\"0\":false}}")) {
            write("models/block/ctm.json", invalid);
            var resources = new CtmModels(index(), Map.of(), false);
            assertThrows(RuntimeException.class, () -> resources.wrap(MODEL, original));
        }
        write("models/block/ctm.json", "{\"parent\":\"block/cube_all\"}");
        assertSame(original, new CtmModels(index(), Map.of(), false).wrap(MODEL, original));
    }

    private ResourcePackIndex index() {
        List<IResourcePack> packs = List.of(new FolderResourcePack(directory.toFile()));
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(packs);
        return ResourcePackTestSupport.index(manager, packs);
    }

    private static void assertUvBounds(BakedQuad quad, float minU, float maxU, float minV, float maxV) {
        int stride = quad.getFormat().getIntegerSize();
        int uv = quad.getFormat().getUvOffsetById(0) / Integer.BYTES;
        float actualMinU = Float.POSITIVE_INFINITY;
        float actualMaxU = Float.NEGATIVE_INFINITY;
        float actualMinV = Float.POSITIVE_INFINITY;
        float actualMaxV = Float.NEGATIVE_INFINITY;
        for (int vertex = 0; vertex < 4; vertex++) {
            float u = (float) quad.getSprite().getUnInterpolatedU(Float.intBitsToFloat(quad.getVertexData()[vertex * stride + uv]));
            float v = (float) quad.getSprite().getUnInterpolatedV(Float.intBitsToFloat(quad.getVertexData()[vertex * stride + uv + 1]));
            actualMinU = Math.min(actualMinU, u);
            actualMaxU = Math.max(actualMaxU, u);
            actualMinV = Math.min(actualMinV, v);
            actualMaxV = Math.max(actualMaxV, v);
        }
        assertEquals(minU, actualMinU, 0.01);
        assertEquals(maxU, actualMaxU, 0.01);
        assertEquals(minV, actualMinV, 0.01);
        assertEquals(maxV, actualMaxV, 0.01);
    }

    private void write(String resource, String content) throws Exception {
        Path path = directory.resolve("assets/test/" + resource);
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
    }

    private static ModelBlock sourceModel() {
        return ModelBlock.deserialize("""
                {"textures":{"source":"test:blocks/source","replacement":"test:blocks/replacement",
                    "sheet":"test:blocks/sheet"},
                 "elements":[{"from":[0,0,0],"to":[16,16,16],"faces":{
                    "north":{"texture":"#source","tintindex":3},
                    "south":{"texture":"#source","tintindex":4}}}]}
                """);
    }

    private static Map<ResourceLocation, TextureAtlasSprite> sprites() {
        Map<ResourceLocation, TextureAtlasSprite> sprites = new HashMap<>();
        sprites.put(SOURCE, sprite(SOURCE, 0));
        sprites.put(REPLACEMENT, sprite(REPLACEMENT, 16));
        return sprites;
    }

    private static TextureAtlasSprite sprite(ResourceLocation id, int x) {
        TextureAtlasSprite sprite = new TextureAtlasSprite(id.toString()) {};
        sprite.setIconWidth(16);
        sprite.setIconHeight(16);
        sprite.initSprite(128, 128, x, 0, false);
        return sprite;
    }

    private record TestModel(ModelBlock model) implements IModel {
        @Override
        public Collection<ResourceLocation> getTextures() {
            return List.of(new ResourceLocation(model.resolveTextureName("source")));
        }

        @Override
        public Optional<ModelBlock> asVanillaModel() {
            return Optional.of(model);
        }

        @Override
        public IModel retexture(ImmutableMap<String, String> textures) {
            Map<String, String> resolved = new HashMap<>();
            for (String key : List.of("source", "replacement", "sheet")) {
                resolved.put(key, textures.getOrDefault(key, model.resolveTextureName(key)));
            }
            return new TestModel(new ModelBlock(null, model.getElements(), resolved, model.isAmbientOcclusion(),
                    model.isGui3d(), model.getAllTransforms(), model.getOverrides()));
        }

        @Override
        public IBakedModel bake(IModelState state, VertexFormat format, Function<ResourceLocation, TextureAtlasSprite> sprites) {
            var builder = new SimpleBakedModel.Builder(model, ItemOverrideList.NONE)
                    .setTexture(sprites.apply(SOURCE));
            var bakery = new FaceBakery();
            for (BlockPart part : model.getElements()) {
                for (var face : part.mapFaces.entrySet()) {
                    TextureAtlasSprite sprite = sprites.apply(new ResourceLocation(model.resolveTextureName(face.getValue().texture)));
                    builder.addGeneralQuad(bakery.makeBakedQuad(part.positionFrom, part.positionTo, face.getValue(), sprite,
                            face.getKey(), (ModelRotation) state, part.partRotation, false, part.shade));
                }
            }
            return builder.makeBakedModel();
        }
    }
}
