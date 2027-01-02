package com.dhj.actinium.resourcepack.ctm;

import com.dhj.actinium.world.EmptyBlockAccess;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import javax.vecmath.Matrix4f;

import com.dhj.actinium.render.FastLitItemDisplayListCache;
import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import com.dhj.actinium.resourcepack.ctm.client.ctm.CtmCustomLogic;
import com.dhj.actinium.resourcepack.ctm.client.ctm.CtmMcmetaParser;
import com.dhj.actinium.resourcepack.ctm.client.ctm.CtmSubmap;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonParser;
import net.minecraft.block.properties.PropertyBool;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.client.renderer.BufferBuilder;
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
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.client.model.BakedModelWrapper;
import net.minecraftforge.client.model.IModel;
import net.minecraftforge.client.model.pipeline.LightUtil;
import net.minecraftforge.client.model.pipeline.VertexBufferConsumer;
import net.minecraftforge.common.model.IModelState;
import net.minecraftforge.common.property.IExtendedBlockState;
import net.minecraftforge.common.property.Properties;
import org.apache.commons.lang3.tuple.Pair;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockMakers;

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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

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
                new CtmCustomLogic.OutputFace(1, CtmSubmap.x2Grid()[1][1], CtmSubmap.X1),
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
        var preview = baked.getQuads(null, null, 0).getFirst();
        assertSame(sprites.get(REPLACEMENT), preview.getSprite());
        assertUvBounds(preview, 8, 16, 8, 16);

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
    void stackedManifestsMergeNamesAndResolveDefinitionsFromTheHighestPack() throws Exception {
        String logic = """
                {"positions":[],"submaps":{"tile":{"width":%d,"height":1}},
                 "rules":[{"output":"tile0,0"}]}
                """;
        write("ctm.json", "{\"logics\":[\"lower\",\"shared\"]}");
        write("ctm_logic/lower.json", logic.formatted(1));
        write("ctm_logic/shared.json", logic.formatted(1));
        Path broken = directory.resolve("broken");
        Path upper = directory.resolve("upper");
        Files.createDirectories(broken.resolve("assets/test"));
        Files.createDirectories(upper.resolve("assets/test/ctm_logic"));
        Files.writeString(broken.resolve("assets/test/ctm.json"), "[");
        Files.writeString(upper.resolve("assets/test/ctm.json"), "{\"logics\":[\"upper\"]}");
        Files.writeString(upper.resolve("assets/test/ctm_logic/upper.json"), logic.formatted(2));
        Files.writeString(upper.resolve("assets/test/ctm_logic/shared.json"), logic.formatted(4));
        List<IResourcePack> packs = List.of(new FolderResourcePack(directory.toFile()),
                new FolderResourcePack(broken.toFile()), new FolderResourcePack(upper.toFile()));
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(packs);
        var logics = TerrainCtmModule.loadLogics(ResourcePackTestSupport.index(manager, packs));
        assertEquals(16f, logics.get("test:lower").getOutput(0).uvs().width);
        assertEquals(8f, logics.get("test:upper").getOutput(0).uvs().width);
        assertEquals(4f, logics.get("test:shared").getOutput(0).uvs().width);
    }

    @Test
    void skipsOnlyMetadataWithTheWrongTextureCountIncludingProxyTargets() throws Exception {
        var rules = Map.of(
                "pillar", "{\"type\":\"pillar\",\"textures\":[\"test:blocks/one\"]}",
                "short", "{\"type\":\"pillar\"}",
                "long", "{\"type\":\"pillar\",\"textures\":[\"test:blocks/one\",\"test:blocks/two\"]}",
                "custom", "{\"type\":\"ctm:optifine_full\"}",
                "custom_long", "{\"type\":\"ctm:optifine_full\",\"textures\":[\"test:blocks/one\"]}",
                "good_proxy", "{\"proxy\":\"test:blocks/pillar\"}",
                "bad_proxy", "{\"proxy\":\"test:blocks/short\"}");
        for (var entry : rules.entrySet()) {
            String path = "textures/blocks/" + entry.getKey() + ".png";
            write(path, "texture");
            var section = JsonParser.parseString(entry.getValue()).getAsJsonObject();
            section.addProperty("ctm_version", 1);
            write(path + ".mcmeta", "{\"ctm\":" + section + "}");
        }
        write("textures/blocks/one.png", "texture");
        write("textures/blocks/two.png", "texture");
        var index = index();
        var accepted = TerrainCtmModule.loadMetadata(index, TerrainCtmModule.loadLogics(index));
        assertEquals(Set.of("blocks/pillar", "blocks/custom", "blocks/good_proxy"),
                Set.copyOf(accepted.stream().map(rule -> rule.getResourceId().getPath()).toList()));
    }

    @Test
    void bundledTypesResolveFromTextureMetadataAndAcceptPackOverrides() throws Exception {
        for (String name : List.of("ctm", "optifine_full", "optifine_full_3tile")) {
            String extra = switch (name) {
                case "ctm" -> "\"test:blocks/one\"";
                case "optifine_full" -> "";
                default -> "\"test:blocks/one\",\"test:blocks/two\"";
            };
            write("textures/blocks/source.png.mcmeta", """
                    {"ctm":{"ctm_version":1,"type":"ctm:%s","textures":[%s]}}
                    """.formatted(name, extra));
            var index = index();
            var definition = TerrainCtmModule.resolveMetadata(index, SOURCE,
                    new ResourceLocation("test:textures/blocks/source.png.mcmeta"), TerrainCtmModule.loadLogics(index));
            assertNotNull(definition, name);
            var logic = definition.getLogic();
            for (int state = 0; state < 256; state++) {
                assertEquals(name.equals("ctm") ? 4 : 1, logic.getOutputsForState(state).length, name);
            }
            for (int id : logic.getOutputsForState(0)) {
                assertEquals(0, logic.getOutput(id).tex());
            }
        }
        Path override = directory.resolve("assets/ctm/ctm_logic/optifine_full.json");
        Files.createDirectories(override.getParent());
        Files.writeString(override, """
                {"positions":[],"submaps":{"one":{"width":2,"height":1}},
                 "rules":[{"output":"one1,0"}]}
                """);
        var logic = TerrainCtmModule.loadLogics(index()).get("ctm:optifine_full");
        assertEquals(CtmSubmap.fromPixelScale(8, 16, 8, 0), logic.getOutput(logic.getOutputsForState(0)[0]).uvs());
    }

    @Test
    void worldFaceListSharesSubdivisionWithPatternButItemAndIsolatedPatternKeepOneFace() throws Exception {
        write("models/block/ctm.json", """
                {"ctm_version":1,"ctm_overrides":{"3":{"type":"ctm","textures":["test:blocks/replacement"]}}}
                """);
        var model = ModelBlock.deserialize("""
                {"textures":{"source":"test:blocks/source"},"elements":[
                  {"from":[0,0,0],"to":[16,16,8],"faces":{"south":{"texture":"#source","rotation":90,"tintindex":4}}},
                  {"from":[0,0,0],"to":[16,16,16],"faces":{"south":{"texture":"#source","tintindex":3}}}]}
                """);
        var sprites = sprites();
        var snapshot = globalMetadata("""
                {"ctm_version":1,"type":"pattern","extra":{"size":2}}
                """, sprites);
        var wrapped = new CtmModels(index(), Map.of(), false).wrap(MODEL, new TestModel(model));
        var baked = wrapped.bake(ModelRotation.X0_Y0, DefaultVertexFormats.BLOCK, sprites::get);
        var state = Blocks.STONE.getDefaultState();
        var faces = baked.getQuads(state, null, 0);
        var mixed = TerrainPackRules.transformQuads(snapshot, state, EmptyBlockAccess.INSTANCE, BlockPos.ORIGIN,
                BlockRenderLayer.SOLID, 0, faces);
        assertEquals(8, mixed.size());
        var pattern = mixed.stream().map(TerrainPackRules.OutputQuad::quad).filter(q -> q.getTintIndex() == 4).toList();
        assertEquals(4, pattern.size());
        var single = TerrainPackRules.transformQuads(snapshot, state, EmptyBlockAccess.INSTANCE, BlockPos.ORIGIN,
                BlockRenderLayer.SOLID, 0, List.of(faces.getFirst()));
        assertEquals(1, single.size());
        assertUvBounds(single.getFirst().quad(), 0, 8, 0, 8);
        for (var piece : pattern) {
            int centers = 0;
            var format = piece.getFormat();
            for (int i = 0; i < 4; i++) {
                int p = i * format.getIntegerSize();
                float x = Float.intBitsToFloat(piece.getVertexData()[p]);
                float y = Float.intBitsToFloat(piece.getVertexData()[p + 1]);
                if (x == 0.5f && y == 0.5f) {
                    int uv = p + format.getUvOffsetById(0) / Integer.BYTES;
                    assertEquals(4, piece.getSprite().getUnInterpolatedU(Float.intBitsToFloat(piece.getVertexData()[uv])), 0.02);
                    assertEquals(4, piece.getSprite().getUnInterpolatedV(Float.intBitsToFloat(piece.getVertexData()[uv + 1])), 0.02);
                    centers++;
                }
            }
            assertEquals(1, centers);
        }
        var preview = snapshot.itemModel(baked).getQuads(null, null, 0);
        assertEquals(2, preview.size());
        assertUvBounds(preview.getFirst(), 0, 8, 0, 8);
    }

    @Test
    void unannotatedPartialFaceInheritsSubdivisionOnlyFromItsWorldFaceList() throws Exception {
        var model = ModelBlock.deserialize("""
                {"textures":{"source":"test:blocks/source","plain":"test:blocks/replacement"},"elements":[
                  {"from":[4,2,0],"to":[12,6,8],"faces":{"south":{"texture":"#plain","uv":[2,4,14,12],"tintindex":5}}},
                  {"from":[0,0,0],"to":[16,16,16],"faces":{"south":{"texture":"#source"}}}]}
                """);
        var sprites = sprites();
        var snapshot = globalMetadata("""
                {"ctm_version":1,"type":"ctm","textures":["test:blocks/replacement"]}
                """, sprites);
        var baked = new TestModel(model).bake(ModelRotation.X0_Y0, DefaultVertexFormats.BLOCK, sprites::get);
        var state = Blocks.STONE.getDefaultState();
        var faces = baked.getQuads(state, null, 0);
        var plain = faces.getFirst();
        var mixed = TerrainPackRules.transformQuads(snapshot, state, EmptyBlockAccess.INSTANCE, BlockPos.ORIGIN,
                BlockRenderLayer.SOLID, 0, faces);
        assertEquals(6, mixed.size());
        var halves = mixed.stream().map(TerrainPackRules.OutputQuad::quad).filter(q -> q.getTintIndex() == 5).toList();
        assertEquals(2, halves.size());
        assertSame(plain.getSprite(), halves.getFirst().getSprite());
        assertSame(plain.getSprite(), halves.getLast().getSprite());
        assertUvBounds(halves.getFirst(), 2, 8, 4, 12);
        assertUvBounds(halves.getLast(), 8, 14, 4, 12);
        assertNull(TerrainPackRules.transformQuads(snapshot, state, EmptyBlockAccess.INSTANCE, BlockPos.ORIGIN,
                BlockRenderLayer.SOLID, 0, List.of(plain)));
        var preview = snapshot.itemModel(baked).getQuads(null, null, 0);
        assertEquals(2, preview.size());
        assertSame(plain, preview.getFirst());
    }

    @Test
    void customFacesClipInBlockCoordinatesAcrossAllSixDirections() {
        var model = ModelBlock.deserialize("""
                {"textures":{"source":"test:blocks/source"},
                 "elements":[{"from":[4,4,4],"to":[12,12,12],"faces":{
                 "down":{"texture":"#source"},"up":{"texture":"#source"},
                 "north":{"texture":"#source","rotation":90},"south":{"texture":"#source"},
                 "west":{"texture":"#source"},"east":{"texture":"#source"}}}]}
                """);
        var sprites = sprites();
        sprites.put(SOURCE, sprite(SOURCE, 64));
        var logic = new CtmCustomLogic(List.of(), new int[][] {{0, 1}}, new CtmCustomLogic.OutputFace[] {
                new CtmCustomLogic.OutputFace(1, CtmSubmap.x2Grid()[1][1], CtmSubmap.x2Grid()[0][0]),
                new CtmCustomLogic.OutputFace(1, CtmSubmap.X1, CtmSubmap.fromPixelScale(2, 2, 0, 0))
        });
        var definition = CtmMcmetaParser.parse(SOURCE, JsonParser.parseString("""
                {"ctm_version":1,"type":"test:crop","textures":["test:blocks/replacement"]}
                """).getAsJsonObject(), "test", 0, Map.of("test:crop", logic));
        var rule = TerrainCtmModule.bakeMetadata(definition, sprites::get, false);
        var snapshot = new TerrainPackRules.Snapshot(List.of(rule), List.of());
        var plain = new TestModel(model).bake(ModelRotation.X0_Y0, DefaultVertexFormats.BLOCK, sprites::get);
        var output = TerrainPackRules.transform(snapshot, Blocks.STONE.getDefaultState(), EmptyBlockAccess.INSTANCE,
                BlockPos.ORIGIN, BlockRenderLayer.SOLID, BlockRenderLayer.SOLID, null, 0, plain.getQuads(null, null, 0));
        assertEquals(6, output.size());
        for (var result : output) {
            var quad = result.quad();
            int[] bounds = switch (quad.getFace()) {
                case DOWN -> new int[] {4, 8, 4, 4, 4, 8};
                case UP -> new int[] {4, 8, 12, 12, 4, 8};
                case NORTH -> new int[] {8, 12, 8, 12, 4, 4};
                case SOUTH -> new int[] {4, 8, 8, 12, 12, 12};
                case WEST -> new int[] {4, 4, 8, 12, 4, 8};
                case EAST -> new int[] {12, 12, 8, 12, 8, 12};
            };
            for (int axis = 0; axis < 3; axis++) {
                float min = Float.POSITIVE_INFINITY, max = Float.NEGATIVE_INFINITY;
                for (int vertex = 0; vertex < 4; vertex++) {
                    int index = vertex * quad.getFormat().getIntegerSize() + axis;
                    float pixel = 16 * Float.intBitsToFloat(quad.getVertexData()[index]);
                    min = Math.min(min, pixel);
                    max = Math.max(max, pixel);
                }
                assertEquals(bounds[axis * 2], min, 1e-5, quad.getFace().toString());
                assertEquals(bounds[axis * 2 + 1], max, 1e-5, quad.getFace().toString());
            }
            assertSame(sprites.get(REPLACEMENT), quad.getSprite());
            assertUvBounds(quad, 8, 16, 8, 16);
        }
    }

    @Test
    void eldritchSplitsPartialItemFacesOnlyWhereTheyCrossTheSpriteCenter() throws Exception {
        var model = ModelBlock.deserialize("""
                {"textures":{"source":"test:blocks/source"},
                 "elements":[{"from":[0,0,0],"to":[16,16,16],"faces":{
                    "north":{"texture":"#source","uv":[2,1,6,7]},
                    "south":{"texture":"#source","uv":[6,2,14,6]}}}]}
                """);
        var sprites = sprites();
        var plain = new TestModel(model).bake(ModelRotation.X0_Y0, DefaultVertexFormats.ITEM, sprites::get);
        var snapshot = globalMetadata("{\"ctm_version\":1,\"type\":\"eldritch\"}", sprites);
        var quads = snapshot.itemModel(plain).getQuads(null, null, 0);
        assertEquals(3, quads.size());
        assertUvBounds(quads.get(0), 2, 6, 1, 7);
        assertUvBounds(quads.get(1), 6, 8, 2, 6);
        assertUvBounds(quads.get(2), 8, 14, 2, 6);
    }

    @Test
    void glassConnectsByWorldVariantDespiteUnlistedRenderSides() throws Exception {
        var variant = PropertyBool.create("rift");
        var sides = Properties.toUnlisted(PropertyBool.create("render_side"));
        var states = new BlockStateContainer.Builder(Blocks.GLASS).add(variant).add(sides).build();
        var source = (IExtendedBlockState) states.getBaseState().withProperty(variant, true);
        var modelState = source.withProperty(sides, true);
        var world = mock(IBlockAccess.class, withSettings().mockMaker(MockMakers.PROXY));
        when(world.getBlockState(any())).thenReturn(source);

        var sprites = sprites();
        var quad = new TestModel(sourceModel()).bake(ModelRotation.X0_Y0, DefaultVertexFormats.BLOCK, sprites::get)
                .getQuads(null, null, 0).getFirst();
        var snapshot = globalMetadata("""
                {"ctm_version":1,"type":"CTM","textures":["test:blocks/replacement"],
                 "extra":{"ignore_states":false,"connect_inside":true}}
                """, sprites);
        var connected = TerrainPackRules.transform(snapshot, modelState, world, BlockPos.ORIGIN,
                BlockRenderLayer.SOLID, BlockRenderLayer.SOLID, null, 0, List.of(quad));
        assertFalse(connected.isEmpty());
        connected.forEach(face -> assertSame(sprites.get(REPLACEMENT), face.quad().getSprite()));

        var other = source.withProperty(variant, false);
        when(world.getBlockState(any())).thenReturn(other);
        when(world.getBlockState(BlockPos.ORIGIN)).thenReturn(source);
        var isolated = TerrainPackRules.transform(snapshot, modelState, world, BlockPos.ORIGIN,
                BlockRenderLayer.SOLID, BlockRenderLayer.SOLID, null, 0, List.of(quad));
        assertFalse(isolated.isEmpty());
        isolated.forEach(face -> assertSame(sprites.get(SOURCE), face.quad().getSprite()));
    }

    @Test
    void disconnectedCtmPreservesTheUvRectangleInsideOneQuadrant() throws Exception {
        var model = ModelBlock.deserialize("""
                {"textures":{"source":"test:blocks/source"},
                 "elements":[{"from":[0,0,0],"to":[16,16,16],"faces":{
                    "north":{"texture":"#source","uv":[10,1,15,6]}}}]}
                """);
        var sprites = sprites();
        var plain = new TestModel(model).bake(ModelRotation.X0_Y0, DefaultVertexFormats.BLOCK, sprites::get);
        var snapshot = globalMetadata("""
                {"ctm_version":1,"type":"ctm","textures":["test:blocks/replacement"]}
                """, sprites);
        var output = TerrainPackRules.transform(snapshot, Blocks.STONE.getDefaultState(), EmptyBlockAccess.INSTANCE, BlockPos.ORIGIN,
                BlockRenderLayer.SOLID, BlockRenderLayer.SOLID, null, 0, plain.getQuads(null, null, 0));
        assertEquals(1, output.size());
        assertSame(sprites.get(SOURCE), output.getFirst().quad().getSprite());
        assertUvBounds(output.getFirst().quad(), 10, 15, 1, 6);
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
                    false, null, Map.of(), new CtmModels(index, Map.of(), false), BetterGlass.Settings.DEFAULT);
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

    @Test
    void globalTextureMetadataAppliesToItemsAndPreservesTerrainQuads() throws Exception {
        var sprites = sprites();
        var plain = new TestModel(sourceModel()).bake(ModelRotation.X0_Y0, DefaultVertexFormats.ITEM, sprites::get);
        var snapshot = globalMetadata("""
                {"ctm_version":1,"type":"sctm","extra":{"light":{"block":12,"sky":4}}}
                """, sprites);
        IBakedModel wrapped = snapshot.itemModel(plain);
        assertSame(wrapped, snapshot.itemModel(plain));
        assertSame(wrapped, snapshot.itemModel(wrapped));
        assertSame(wrapped, wrapped.handlePerspective(ItemCameraTransforms.TransformType.GUI).getLeft());
        var source = plain.getQuads(Blocks.STONE.getDefaultState(), null, 0);
        assertSame(source, wrapped.getQuads(Blocks.STONE.getDefaultState(), null, 0));
        var items = wrapped.getQuads(null, null, 0);
        assertEquals(source.size(), items.size());
        for (int i = 0; i < items.size(); i++) {
            BakedQuad item = items.get(i);
            assertUvBounds(item, 0, 8, 0, 8);
            assertSame(sprites.get(SOURCE), item.getSprite());
            assertEquals(source.get(i).getTintIndex(), item.getTintIndex());
            assertTrue(item.shouldApplyDiffuseLighting());
            assertFalse(FastLitItemDisplayListCache.isItemFormat(item));
            assertItemLight(item, 12, 4);
        }
        assertUvBounds(source.getFirst(), 0, 16, 0, 16);
        assertSame(items.getFirst(), wrapped.getQuads(null, null, 0).getFirst());

        var buffer = new BufferBuilder(256);
        buffer.begin(7, DefaultVertexFormats.ITEM);
        for (BakedQuad item : items) {
            LightUtil.renderQuadColor(buffer, item, -1);
        }
        buffer.finishDrawing();
        assertEquals(8, buffer.getVertexCount());
        assertEquals(items.getFirst().getVertexData()[0], buffer.getByteBuffer().getInt(0));
    }

    @Test
    void modelOverridesTakePrecedenceOverGlobalTextureMetadataForItems() throws Exception {
        write("models/block/ctm.json", """
                {"ctm_version":1,"ctm_overrides":{"3":{"texture":"test:blocks/replacement","extra":{"light":15}}}}
                """);
        var sprites = sprites();
        var snapshot = globalMetadata("""
                {"ctm_version":1,"type":"sctm","extra":{"light":5}}
                """, sprites);
        var local = new CtmModels(index(), Map.of(), false).wrap(MODEL, new TestModel(sourceModel()))
                .bake(ModelRotation.X0_Y0, DefaultVertexFormats.ITEM, sprites::get);
        var items = snapshot.itemModel(local).getQuads(null, null, 0);
        assertSame(sprites.get(REPLACEMENT), items.getFirst().getSprite());
        assertUvBounds(items.getFirst(), 0, 16, 0, 16);
        assertItemLight(items.getFirst(), 15, 15);
        assertFalse(items.getFirst().shouldApplyDiffuseLighting());
        assertSame(sprites.get(SOURCE), items.getLast().getSprite());
        assertUvBounds(items.getLast(), 0, 8, 0, 8);
        assertItemLight(items.getLast(), 5, 5);
    }

    @Test
    void delegatingModelsAndRepeatedWrappingDoNotCropItemUvsAgain() throws Exception {
        var sprites = sprites();
        var snapshot = globalMetadata("{\"ctm_version\":1,\"type\":\"sctm\"}", sprites);
        var plain = new TestModel(sourceModel()).bake(ModelRotation.X0_Y0, DefaultVertexFormats.ITEM, sprites::get);
        IBakedModel first = snapshot.itemModel(plain);
        var item = first.getQuads(null, null, 0).getFirst();
        var delegating = new BakedModelWrapper<>(first) {};
        IBakedModel second = snapshot.itemModel(delegating);
        assertSame(item, second.getQuads(null, null, 0).getFirst());
        assertUvBounds(item, 0, 8, 0, 8);
        assertTrue(FastLitItemDisplayListCache.isItemFormat(item));
        assertArrayEquals(item.getVertexData(), second.getQuads(null, null, 0).getFirst().getVertexData());
    }

    @Test
    void perspectiveReplacementReceivesGlobalMetadataAndKeepsItsTransform() throws Exception {
        var sprites = sprites();
        var snapshot = globalMetadata("{\"ctm_version\":1,\"type\":\"sctm\"}", sprites);
        var plain = new TestModel(sourceModel()).bake(ModelRotation.X0_Y0, DefaultVertexFormats.ITEM, sprites::get);
        var replacement = new TestModel(sourceModel()).bake(ModelRotation.X0_Y90, DefaultVertexFormats.ITEM, sprites::get);
        var matrix = new Matrix4f();
        matrix.setIdentity();
        matrix.m03 = 0.75f;
        var perspectiveModel = new BakedModelWrapper<>(plain) {
            @Override
            public Pair<? extends IBakedModel, Matrix4f> handlePerspective(ItemCameraTransforms.TransformType type) {
                return Pair.of(replacement, matrix);
            }
        };
        var perspective = snapshot.itemModel(perspectiveModel).handlePerspective(ItemCameraTransforms.TransformType.GUI);
        assertSame(snapshot.itemModel(replacement), perspective.getLeft());
        assertSame(matrix, perspective.getRight());
        BakedQuad item = perspective.getLeft().getQuads(null, null, 0).getFirst();
        assertEquals(replacement.getQuads(null, null, 0).getFirst().getFace(), item.getFace());
        assertUvBounds(item, 0, 8, 0, 8);
    }

    @Test
    void missingQuadSpriteKeepsUnmatchedFacesInTheOriginalList() throws Exception {
        var sprites = sprites();
        var snapshot = globalMetadata("{\"ctm_version\":1,\"type\":\"sctm\"}", sprites);
        var missing = new BakedQuad(new int[4 * DefaultVertexFormats.BLOCK.getIntegerSize()], 3, EnumFacing.NORTH,
                null, true, DefaultVertexFormats.BLOCK);
        var plain = new SimpleBakedModel.Builder(sourceModel(), ItemOverrideList.NONE)
                .setTexture(sprites.get(SOURCE)).addGeneralQuad(missing).makeBakedModel();
        var local = new CtmBakedModel(plain, Map.of(3, snapshot.itemRules));
        var state = Blocks.STONE.getDefaultState();
        assertSame(plain.getQuads(state, null, 0), local.getQuads(state, null, 0));
        assertSame(plain.getQuads(null, null, 0), snapshot.itemModel(local).getQuads(null, null, 0));
    }

    @Test
    void missingQuadSpriteDoesNotInterruptItemOverridesOrChangeFaceOrder() throws Exception {
        var sprites = sprites();
        var snapshot = globalMetadata("{\"ctm_version\":1,\"type\":\"sctm\"}", sprites);
        var faces = new TestModel(sourceModel()).bake(ModelRotation.X0_Y0, DefaultVertexFormats.ITEM, sprites::get)
                .getQuads(null, null, 0);
        var missing = new BakedQuad(new int[4 * DefaultVertexFormats.ITEM.getIntegerSize()], 3, EnumFacing.UP,
                null, true, DefaultVertexFormats.ITEM);
        var plain = new SimpleBakedModel.Builder(sourceModel(), ItemOverrideList.NONE).setTexture(sprites.get(SOURCE))
                .addGeneralQuad(faces.getFirst()).addGeneralQuad(missing).addGeneralQuad(faces.getLast()).makeBakedModel();
        var item = snapshot.itemModel(plain);
        var result = item.getQuads(null, null, 0);
        assertEquals(3, result.size());
        assertEquals(faces.getFirst().getFace(), result.getFirst().getFace());
        assertEquals(faces.getFirst().getTintIndex(), result.getFirst().getTintIndex());
        assertUvBounds(result.getFirst(), 0, 8, 0, 8);
        assertSame(missing, result.get(1));
        assertEquals(faces.getLast().getFace(), result.getLast().getFace());
        assertEquals(faces.getLast().getTintIndex(), result.getLast().getTintIndex());
        assertUvBounds(result.getLast(), 0, 8, 0, 8);
        assertSame(result.getLast(), item.getQuads(null, null, 0).getLast());
    }

    @Test
    void missingParticleSpriteKeepsVanillaFallbackWithCtmRulesLoaded() throws Exception {
        var sprites = sprites();
        var snapshot = globalMetadata("{\"ctm_version\":1,\"type\":\"ctm:optifine_full\"}", sprites,
                TerrainCtmModule.loadLogics(index()));

        assertNull(snapshot.particleSprite(null));
        assertNotSame(sprites.get(SOURCE), snapshot.particleSprite(sprites.get(SOURCE)));
        assertSame(sprites.get(REPLACEMENT), snapshot.particleSprite(sprites.get(REPLACEMENT)));
    }

    @Test
    void particleJitterSamplesOnlyTheCustomFallbackTileAfterReload() throws Exception {
        var sprites = sprites();
        var snapshot = globalMetadata("{\"ctm_version\":1,\"type\":\"ctm:optifine_full\"}", sprites,
                TerrainCtmModule.loadLogics(index()));
        var source = sprites.get(SOURCE);
        var tile = snapshot.particleSprite(source);
        assertSame(tile, snapshot.particleSprite(source));
        assertSame(sprites.get(REPLACEMENT), snapshot.particleSprite(sprites.get(REPLACEMENT)));
        for (int jitter = 0; jitter <= 16; jitter += 4) {
            assertEquals(source.getInterpolatedU(jitter / 12.0), tile.getInterpolatedU(jitter), 1e-6f);
            assertEquals(source.getInterpolatedV(jitter / 12.0), tile.getInterpolatedV(jitter), 1e-6f);
        }
        var alternate = new CtmCustomLogic(List.of(), new int[][] {{0}}, new CtmCustomLogic.OutputFace[] {
                new CtmCustomLogic.OutputFace(1, CtmSubmap.x2Grid()[1][1], CtmSubmap.X1)
        });
        var reloaded = globalMetadata("""
                {"ctm_version":1,"type":"test:alt","textures":["test:blocks/replacement"]}
                """, sprites, Map.of("test:alt", alternate));
        var next = reloaded.particleSprite(source);
        var replacement = sprites.get(REPLACEMENT);
        assertEquals(replacement.getInterpolatedU(8), next.getMinU());
        assertEquals(replacement.getInterpolatedV(8), next.getMinV());
        assertEquals(replacement.getMaxU(), next.getMaxU());
        assertEquals(replacement.getMaxV(), next.getMaxV());
        assertSame(tile, snapshot.particleSprite(source));
    }

    @Test
    void globalProxyMetadataAndReloadsUseTheirOwnSpritesAndRules() throws Exception {
        write("textures/blocks/replacement.png", "texture");
        write("textures/blocks/replacement.png.mcmeta", """
                {"ctm":{"ctm_version":1,"type":"sctm","extra":{"light":6}}}
                """);
        var sprites = sprites();
        var plain = new TestModel(sourceModel()).bake(ModelRotation.X0_Y0, DefaultVertexFormats.ITEM, sprites::get);
        var before = globalMetadata("{\"proxy\":\"test:blocks/replacement\"}", sprites);
        IBakedModel first = before.itemModel(plain);
        var oldItem = first.getQuads(null, null, 0).getFirst();
        assertSame(sprites.get(REPLACEMENT), oldItem.getSprite());
        assertUvBounds(oldItem, 0, 8, 0, 8);
        assertItemLight(oldItem, 6, 6);
        write("textures/blocks/replacement.png.mcmeta", """
                {"ctm":{"ctm_version":1,"extra":{"light":10}}}
                """);
        var newSprites = sprites();
        var after = globalMetadata("{\"proxy\":\"test:blocks/replacement\"}", newSprites);
        var newItem = after.itemModel(first).getQuads(null, null, 0).getFirst();
        assertSame(newSprites.get(REPLACEMENT), newItem.getSprite());
        assertUvBounds(newItem, 0, 16, 0, 16);
        assertItemLight(newItem, 10, 10);
        assertSame(oldItem, first.getQuads(null, null, 0).getFirst());
        assertItemLight(oldItem, 6, 6);

        Files.delete(directory.resolve("assets/test/textures/blocks/source.png.mcmeta"));
        var index = index();
        assertNull(TerrainCtmModule.resolveMetadata(index, SOURCE,
                new ResourceLocation("test:textures/blocks/source.png.mcmeta"), Map.of()));
        var empty = new TerrainPackRules.Snapshot(List.of(), List.of());
        assertSame(plain, empty.itemModel(plain));
    }

    @Test
    void builtInItemRenderersKeepTheirOwnModels() throws Exception {
        var sprites = sprites();
        var snapshot = globalMetadata("{\"ctm_version\":1,\"type\":\"sctm\"}", sprites);
        var plain = new TestModel(sourceModel()).bake(ModelRotation.X0_Y0, DefaultVertexFormats.ITEM, sprites::get);
        var builtIn = new BakedModelWrapper<>(plain) {
            @Override
            public boolean isBuiltInRenderer() {
                return true;
            }
        };
        assertSame(builtIn, snapshot.itemModel(builtIn));
    }

    private TerrainPackRules.Snapshot globalMetadata(String metadata, Map<ResourceLocation, TextureAtlasSprite> sprites)
            throws Exception {
        return globalMetadata(metadata, sprites, Map.of());
    }

    private TerrainPackRules.Snapshot globalMetadata(String metadata, Map<ResourceLocation, TextureAtlasSprite> sprites,
            Map<String, CtmCustomLogic> logics) throws Exception {
        write("textures/blocks/source.png.mcmeta", "{\"ctm\":" + metadata + "}");
        var index = index();
        var definition = TerrainCtmModule.resolveMetadata(index, SOURCE,
                new ResourceLocation("test:textures/blocks/source.png.mcmeta"), logics);
        assertNotNull(definition);
        var prepared = new TerrainCtmModule.Prepared(List.of(), Set.of(), List.of(definition), List.of(),
                false, null, Map.of(), null, BetterGlass.Settings.DEFAULT);
        var atlas = new TextureMap("textures") {
            @Override
            public TextureAtlasSprite getAtlasSprite(String name) {
                return sprites.get(new ResourceLocation(name));
            }
        };
        var snapshot = new TerrainCtmModule().finish(prepared, index, atlas);
        assertNotNull(snapshot);
        return snapshot;
    }

    private static void assertItemLight(BakedQuad quad, int block, int sky) {
        var format = new VertexFormat().addElement(DefaultVertexFormats.TEX_2F).addElement(DefaultVertexFormats.TEX_2S);
        var buffer = new BufferBuilder(128);
        buffer.begin(7, format);
        quad.pipe(new VertexBufferConsumer(buffer));
        buffer.finishDrawing();
        assertEquals(4, buffer.getVertexCount());
        for (int vertex = 0; vertex < 4; vertex++) {
            int offset = vertex * format.getSize() + format.getUvOffsetById(1);
            assertEquals(block * 16, Short.toUnsignedInt(buffer.getByteBuffer().getShort(offset)));
            assertEquals(sky * 16, Short.toUnsignedInt(buffer.getByteBuffer().getShort(offset + Short.BYTES)));
        }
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
        // FaceBakery insets full-tile UVs by 0.016 texture units.
        assertEquals(minU, actualMinU, 0.02);
        assertEquals(maxU, actualMaxU, 0.02);
        assertEquals(minV, actualMinV, 0.02);
        assertEquals(maxV, actualMaxV, 0.02);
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
