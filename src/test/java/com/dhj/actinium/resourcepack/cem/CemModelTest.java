package com.dhj.actinium.resourcepack.cem;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.ModelWolf;
import net.minecraft.client.resources.FileResourcePack;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CemModelTest {
    private static final ResourceLocation SOURCE = new ResourceLocation("optifine/cem/wolf.jem");
    @TempDir Path directory;


    @Test
    void jpmAndOrderedInheritanceRespectPackPriorityAndExplicitValues() throws Exception {
        write("base", "optifine/cem/wolf.jem", """
                {"texture":"wolf", "textureSize":[128,64], "models":[
                  {"id":"first", "part":"head", "model":"shared", "translate":[1,2,3]},
                  {"id":"second", "baseId":"first", "part":"body", "translate":[4,5,6]}
                ]}
                """);
        write("base", "optifine/cem/shared.jpm", "{\"rotate\":[0,90,0]}");
        Path archive = directory.resolve("override.zip");
        try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            zip.putNextEntry(new ZipEntry("assets/minecraft/optifine/cem/shared.jpm"));
            zip.write("{\"rotate\":[0,45,0],\"texture\":\"~/cem/second\"}".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        CemDefinition definition;
        var archivePack = new FileResourcePack(archive.toFile());
        try {
            definition = CemDefinition.load(index(List.of(new FolderResourcePack(directory.resolve("base").toFile()),
                    archivePack)), SOURCE);
        } finally {
            archivePack.close();
        }
        var model = new ModelWolf();
        var custom = new CemModel(definition, model, CemModelParts.of(model), key -> null, () -> 0);
        var first = custom.parts().get(model.wolfHeadMain.childModels.getLast());
        var second = custom.parts().get(model.wolfBody.childModels.getLast());
        assertEquals("first", first.id);
        assertEquals("second", second.id);
        assertEquals(1, first.model.rotationPointX);
        assertEquals(4, second.model.rotationPointX);
        assertEquals(Math.PI / 4, second.model.rotateAngleY, 0.0001);
        assertEquals(128, first.model.textureWidth);
        assertEquals(new ResourceLocation("optifine/cem/second.png"), first.texture);
    }

    @Test
    void animationsBindThisParentAndNestedIdsAndExecuteInOrder() throws Exception {
        var definition = definition("""
                {"models":[{"part":"head", "id":"custom", "submodels":[{"id":"ear"}], "animations":[
                  {"this.rx":"sin(age)", "this:ear.ry":"this.rx * 2"},
                  {"part.tx":"this:ear.ry + 3", "body.sz":"part.tx"}
                ]}]}
                """);
        ModelWolf model = new ModelWolf();
        var custom = new CemModel(definition, model, CemModelParts.of(model),
                key -> key.equals("age") ? CemExpressionCompiler.value(CemExpression.Type.FLOAT, () -> Math.PI / 2) : null, () -> 0);
        var part = custom.parts().get(model.wolfHeadMain.childModels.getLast());
        part.animation.run();
        assertEquals(1, part.model.rotateAngleX, 0.0001);
        assertEquals(2, part.model.childModels.getFirst().rotateAngleY, 0.0001);
        assertEquals(5, model.wolfHeadMain.rotationPointX, 0.0001);
        assertEquals(5, custom.parts().get(model.wolfBody).scaleZ, 0.0001);
    }

    @Test
    void attachRetainsGeometryAndReplacementKeepsNamedVanillaChildren() throws Exception {
        var model = new ModelWolf();
        int cubes = model.wolfHeadMain.cubeList.size();
        var headChild = new ModelRenderer(model);
        model.wolfHeadMain.addChild(headChild);
        model.wolfHeadMain.addChild(model.wolfBody);
        new CemModel(definition("{\"models\":[{\"part\":\"head\",\"attach\":true}]}"), model,
                CemModelParts.of(model), key -> null, () -> 0);
        assertEquals(cubes, model.wolfHeadMain.cubeList.size());
        new CemModel(definition("{\"models\":[{\"part\":\"head\"}]}"), model,
                CemModelParts.of(model), key -> null, () -> 0);
        assertTrue(model.wolfHeadMain.cubeList.isEmpty());
        assertFalse(model.wolfHeadMain.childModels.contains(headChild));
        assertTrue(model.wolfHeadMain.childModels.contains(model.wolfBody));
    }

    @Test
    void geometryUsesFloatBoundsAndOnlySpecifiedFaces() throws Exception {
        var definition = definition("""
                {"models":[{"part":"head", "invertAxis":"xy", "translate":[1,2,3], "rotate":[90,0,0],
                  "textureSize":[32,16], "boxes":[{"coordinates":[1,2,3,2.5,3.5,4.5], "uvNorth":[1,2,5,7]}],
                  "submodel":{"id":"child","sprites":[{"coordinates":[0,0,0,2,3,1],"textureOffset":[0,0]}]}
                }]}
                """);
        var model = new ModelWolf();
        var custom = new CemModel(definition, model, CemModelParts.of(model), key -> null, () -> 0);
        ModelRenderer part = model.wolfHeadMain.childModels.getLast();
        ModelBox box = part.cubeList.getFirst();
        assertEquals(-3.5, box.posX1);
        assertEquals(-1, box.posX2);
        assertEquals(-5.5, box.posY1);
        assertEquals(7.5, box.posZ2);
        assertEquals(1, box.quadList.length);
        assertEquals(3, box.quadList[0].vertexPositions[0].vector3D.z);
        assertEquals(5F / 32, box.quadList[0].vertexPositions[0].texturePositionX);
        assertEquals(-1, part.rotationPointX);
        assertEquals(-Math.PI / 2, part.rotateAngleX, 0.0001);
        assertEquals(12, part.childModels.getFirst().cubeList.getFirst().quadList.length);
        assertEquals(32, part.childModels.getFirst().textureWidth);
        assertSame(part, custom.parts().get(part).model);
    }

    @Test
    void textureOffsetBoxesMatchVanillaVerticesAndUvs() {
        var owner = new ModelRenderer(new ModelBase() {});
        for (boolean mirror : new boolean[]{false, true}) {
            owner.mirror = mirror;
            ModelBox vanilla = new ModelBox(owner, 3, 5, -2, 4, 7, 3, 4, 5, 0.25F);
            ModelBox custom = CemBox.box(owner, new float[]{-2,4,7,3,4,5}, 0.25F, new int[]{3,5}, null);
            for (int i = 0; i < vanilla.quadList.length; i++) {
                for (int j = 0; j < 4; j++) {
                    var expected = vanilla.quadList[i].vertexPositions[j];
                    var actual = custom.quadList[i].vertexPositions[j];
                    assertEquals(expected.vector3D, actual.vector3D);
                    assertEquals(expected.texturePositionX, actual.texturePositionX);
                    assertEquals(expected.texturePositionY, actual.texturePositionY);
                }
            }
        }
    }

    @Test
    void spritesKeepPixelDimensionsAndMirrorUvsAtDifferentRenderScales() {
        var owner = new ModelRenderer(new ModelBase() {});
        owner.mirror = true;
        var sprite = (CemBox) CemBox.sprite(owner, new float[]{2,4,6,8,4,0}, new int[]{8,4}, true);
        for (float scale : new float[]{1F / 16, 1F / 8, 0}) {
            var quads = sprite.spriteQuads(scale);
            var front = quads[0].vertexPositions;
            var back = quads[1].vertexPositions;
            assertEquals(8F / 16, front[1].vector3D.x - front[0].vector3D.x, 0.00001);
            assertEquals(4F / 16, front[0].vector3D.y - front[3].vector3D.y, 0.00001);
            assertEquals(2 * scale, front[0].vector3D.x, 0.00001);
            assertEquals(0.000625, back[0].vector3D.z - front[0].vector3D.z, 0.00001);
            assertEquals(16F / owner.textureWidth, front[0].texturePositionX);
            assertEquals(4F / owner.textureHeight, front[0].texturePositionY);
            assertSame(quads, sprite.spriteQuads(scale));
        }
    }

    @Test
    void removingModelsRestoresInheritedRendererCacheAndPreservesLaterRegistrations() {
        Object original = new Object();
        Object custom = new Object();
        Object later = new Object();
        Map<Class<?>, Object> renderers = new HashMap<>(Map.of(Number.class, original, String.class, later,
                Integer.class, original, Double.class, later));
        Map<Class<?>, Object> saved = new HashMap<>();
        Map<Class<?>, Object> replacements = Map.of(Number.class, custom);
        ResourcePackModels.install(renderers, replacements, saved);
        assertSame(custom, renderers.get(Integer.class));
        assertSame(later, renderers.get(Double.class));
        renderers.put(Float.class, custom);
        renderers.put(Number.class, later);
        ResourcePackModels.restore(renderers, replacements, saved);
        assertSame(later, renderers.get(Number.class));
        assertSame(original, renderers.get(Integer.class));
        assertSame(original, renderers.get(Float.class));
        assertSame(later, renderers.get(Double.class));
        assertSame(later, renderers.get(String.class));
        assertTrue(saved.isEmpty());
    }

    @Test
    void externalModelReadFailuresPreserveInlinePartsUntilTheFileIsRepaired() throws Exception {
        String jem = """
                {"models":[{"part":"head","model":"ear","translate":[2,0,0]},
                           {"part":"body","translate":[5,0,0]}]}
                """;
        assertWolfPose(jem, 0);
        for (String invalid : List.of("{", "[]")) {
            write("pack", "optifine/cem/ear.jpm", invalid);
            assertWolfPose(jem, 0);
        }
        write("pack", "optifine/cem/ear.jpm", "{\"translate\":[9,0,0],\"rotate\":[0,90,0]}");
        assertWolfPose(jem, Math.PI / 2);
        assertThrows(IllegalArgumentException.class, () -> definition("{\"models\":[{\"model\":\"absent\"}]}"));
    }

    private void assertWolfPose(String jem, double headYaw) throws Exception {
        var model = new ModelWolf();
        new CemModel(definition(jem), model, CemModelParts.of(model), key -> null, () -> 0);
        var head = model.wolfHeadMain.childModels.getLast();
        assertEquals(2, head.rotationPointX);
        assertEquals(headYaw, head.rotateAngleY, 0.0001);
        assertEquals(5, model.wolfBody.childModels.getLast().rotationPointX);
    }

    @Test
    void firstIdSuppliesInheritanceWhileEveryExplicitPartStillBinds() throws Exception {
        var definition = definition("""
                {"models":[
                  {"part":"head", "id":"ear", "translate":[1,0,0], "attach":true},
                  {"part":"head", "id":"ear", "translate":[2,0,0], "attach":true},
                  {"part":"body", "baseId":"ear"},
                  {"part":"body", "id":"", "baseId":"unknown", "translate":[3,0,0], "attach":true},
                  {"part":"body", "baseId":"", "attach":true}
                ]}
                """);
        var model = new ModelWolf();
        new CemModel(definition, model, CemModelParts.of(model), key -> null, () -> 0);
        assertEquals(List.of(1F, 2F), model.wolfHeadMain.childModels.stream().map(p -> p.rotationPointX).toList());
        assertEquals(List.of(1F, 3F, 0F), model.wolfBody.childModels.stream().map(p -> p.rotationPointX).toList());
    }

    @Test
    void missingPartAndInvalidAnimationPropertiesRejectTheModel() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> definition("{\"models\":[{\"baseId\":\"later\"}]}"));
        var definition = definition("{\"models\":[{\"part\":\"head\",\"animations\":[{\"this.nope\":\"1\"}]}]}");
        var model = new ModelWolf();
        assertThrows(IllegalArgumentException.class, () -> new CemModel(definition, model, CemModelParts.of(model), key -> null, () -> 0));
    }

    private CemDefinition definition(String json) throws Exception {
        write("pack", SOURCE.getPath(), json);
        return CemDefinition.load(index(List.of(new FolderResourcePack(directory.resolve("pack").toFile()))), SOURCE);
    }

    private void write(String pack, String name, String json) throws Exception {
        Path file = directory.resolve(pack).resolve("assets/minecraft").resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, json, StandardCharsets.UTF_8);
    }

    private static ResourcePackIndex index(List<IResourcePack> packs) {
        var resources = new SimpleReloadableResourceManager(new MetadataSerializer());
        packs.forEach(resources::reloadResourcePack);
        return ResourcePackTestSupport.index(resources, packs);
    }
}
