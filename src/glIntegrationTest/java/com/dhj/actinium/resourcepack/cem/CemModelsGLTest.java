package com.dhj.actinium.resourcepack.cem;

import com.dhj.actinium.mixinterface.features.iris.ModelRenderState;
import com.dhj.actinium.resourcepack.entity.ResourcePackEntities;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import com.mojang.authlib.properties.PropertyMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.main.GameConfiguration;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelEnderCrystal;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.ModelSheep1;
import net.minecraft.client.renderer.entity.RenderEnderCrystal;
import net.minecraft.client.renderer.entity.RenderSheep;
import net.minecraft.client.renderer.entity.layers.LayerSheepWool;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.tileentity.TileEntitySkullRenderer;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.entity.item.EntityEnderCrystal;
import net.minecraft.entity.passive.EntitySheep;
import net.minecraft.tileentity.TileEntitySkull;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.Session;
import org.joml.Matrix4f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.net.Proxy;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CemModelsGLTest extends GLStateManagerIntegrationFixture {
    private static final ResourceLocation SOURCE = new ResourceLocation("optifine/cem/wolf.jem");
    @TempDir static Path directory;

    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        var folder = directory.toFile();
        var client = new Minecraft(new GameConfiguration(
                new GameConfiguration.UserInformation(new Session("CemTest", "0", "", "legacy"),
                        new PropertyMap(), new PropertyMap(), Proxy.NO_PROXY),
                new GameConfiguration.DisplayInformation(64, 64, false, false),
                new GameConfiguration.FolderInformation(folder, folder, folder, null),
                new GameConfiguration.GameInformation(false, "1.12.2", "release"),
                new GameConfiguration.ServerInformation(null, 0)));
        client.gameSettings = new GameSettings();
    }

    @Test
    void localTexturesRestoreBindingsAcrossNestedDrawsAndExceptions() {
        var client = Minecraft.getMinecraft();
        var textures = new TextureManager(new SimpleReloadableResourceManager(new MetadataSerializer())) {
            @Override public void bindTexture(ResourceLocation location) {
                int id = getTexture(location).getGlTextureId();
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, id);
                ModelPartBatcher.onTextureBind(location, id);
                ResourcePackEntities.bound(this, location);
            }
        };
        client.renderEngine = textures;
        var first = new ResourceLocation("optifine/cem/first.png");
        var second = new ResourceLocation("optifine/cem/second.png");
        var firstTexture = new DynamicTexture(1, 1);
        var secondTexture = new DynamicTexture(1, 1);
        textures.loadTexture(first, firstTexture);
        textures.loadTexture(second, secondTexture);
        int original = GL11.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, original);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            ResourcePackEntities.withTexture(first, () -> {
                assertEquals(firstTexture.getGlTextureId(), GLSMTextures.getBoundTextureForServerState(0));
                assertThrows(IllegalStateException.class, () -> ResourcePackEntities.withTexture(second, () -> {
                    assertEquals(secondTexture.getGlTextureId(), GLSMTextures.getBoundTextureForServerState(0));
                    GLSMTextures.glActiveTexture(GL13.GL_TEXTURE2);
                    throw new IllegalStateException("nested draw failed");
                }));
                assertEquals(0, GLSMTextures.getActiveTextureUnit());
                assertEquals(firstTexture.getGlTextureId(), GLSMTextures.getBoundTextureForServerState(0));
            });
            assertEquals(1, GLSMTextures.getActiveTextureUnit());
            assertEquals(original, GLSMTextures.getBoundTextureForServerState(0));
        } finally {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(original);
            GLSMTextures.glDeleteTextures(firstTexture.getGlTextureId());
            GLSMTextures.glDeleteTextures(secondTexture.getGlTextureId());
        }
    }

    @Test
    void packBuildsAllRendererFactoriesAndKeepsSharedModels() {
        Map<String, CemDefinition> definitions = new LinkedHashMap<>();
        for (String name : CemPack.names()) {
            definitions.put(name, new CemDefinition(new ResourceLocation("optifine/cem/" + name + ".jem"),
                    new ResourceLocation("optifine/cem/" + name + ".png"), -1, null, List.of()));
        }
        var originalSkull = TileEntitySkullRenderer.instance;
        var pack = new CemPack(definitions);
        pack.build(null);
        for (var type : CemEntityTypes.all().values()) {
            assertNotNull(pack.entities.get(type.entity()), type.entity().getName());
        }
        for (var type : CemTileTypes.all().values()) {
            assertNotNull(pack.tiles.get(type.tile()), type.tile().getName());
        }
        var sheep = (RenderSheep) pack.entities.get(EntitySheep.class);
        var wool = sheep.layerRenderers.stream().filter(LayerSheepWool.class::isInstance)
                .map(LayerSheepWool.class::cast).findFirst().orElseThrow();
        assertTrue(sheep.mainModel.boxList.stream().allMatch(pack.parts::containsKey));
        assertTrue(wool.sheepModel.boxList.stream().allMatch(pack.parts::containsKey));
        assertEquals(definitions.get("sheep_wool").texture(), pack.textures.get(sheep));
        var crystal = (RenderEnderCrystal) pack.entities.get(EntityEnderCrystal.class);
        assertTrue(crystal.modelEnderCrystal.boxList.stream().allMatch(pack.parts::containsKey));
        assertTrue(crystal.modelEnderCrystalNoBase.boxList.stream().allMatch(pack.parts::containsKey));
        assertEquals(definitions.get("end_crystal_no_base").texture(), pack.textures.get(crystal));
        var skull = (TileEntitySkullRenderer) pack.tiles.get(TileEntitySkull.class);
        assertTrue(skull.dragonHead.boxList.stream().allMatch(pack.parts::containsKey));
        assertTrue(skull.humanoidHead.boxList.stream().allMatch(pack.parts::containsKey));
        assertTrue(skull.skeletonHead.boxList.stream().allMatch(pack.parts::containsKey));
        assertSame(originalSkull, TileEntitySkullRenderer.instance);
    }

    @Test
    void drawingAppliesAnimationBeforeTransformsAndRestoresMatricesAfterChildrenFail() {
        var owner = new ModelBase() {};
        var parent = new TestPart(owner);
        var part = new CemPart(parent, "parent");
        parent.offsetX = 2;
        parent.rotationPointY = 4;
        parent.rotateAngleZ = (float) Math.PI / 2;
        part.scaleX = 2;
        part.animation = () -> parent.rotationPointX = 8;
        var captured = new Matrix4f();
        parent.addChild(new ModelRenderer(owner) {
            @Override public void render(float scale) {
                captured.set(GLSMMatrices.getModelViewMatrix());
                throw new IllegalStateException("child draw failed");
            }
        });
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glTranslatef(3, 5, 7);
        var initial = new Matrix4f(GLSMMatrices.getModelViewMatrix());
        assertThrows(IllegalStateException.class, () -> CemDraw.render(part, 0.25F, false));
        var expected = new Matrix4f(initial).translate(2, 0, 0).translate(2, 1, 0)
                .rotateZ(parent.rotateAngleZ).scale(2, 1, 1);
        assertTrue(expected.equals(captured, 0.00001F));
        assertTrue(initial.equals(GLSMMatrices.getModelViewMatrix(), 0.00001F));
        assertTrue(parent.rendered);

        parent.rotateAngleX = 0.3F;
        parent.rotateAngleY = 0.7F;
        assertThrows(IllegalStateException.class, () -> CemDraw.render(part, 0.25F, true));
        expected.set(initial).translate(2, 1, 0).rotateY(parent.rotateAngleY)
                .rotateX(parent.rotateAngleX).rotateZ(parent.rotateAngleZ).scale(2, 1, 1);
        assertTrue(expected.equals(captured, 0.00001F));
        assertTrue(initial.equals(GLSMMatrices.getModelViewMatrix(), 0.00001F));
    }

    @Test
    void hiddenAndEyeOverlayPartsSkipAnimationsAndRestoreNestedEyeState() {
        var model = new TestPart(new ModelBase() {});
        var part = new CemPart(model, "eyes");
        int[] animations = {0};
        part.animation = () -> animations[0]++;
        model.isHidden = true;
        CemDraw.render(part, 0.0625F, false);
        assertEquals(0, animations[0]);
        model.isHidden = false;
        part.texture = new ResourceLocation("optifine/cem/eyes.png");
        try (var scope = new CemRenderContext(null, 0)) {
            CemRenderContext.eyes(() -> {
                assertTrue(CemRenderContext.eyes());
                CemDraw.render(part, 0.0625F, false);
            });
            assertFalse(CemRenderContext.eyes());
        }
        assertFalse(CemRenderContext.eyes());
        assertEquals(0, animations[0]);
        assertFalse(model.rendered);
    }

    private static final class TestPart extends ModelRenderer implements ModelRenderState {
        private boolean rendered;

        private TestPart(ModelBase owner) {
            super(owner);
        }

        @Override public boolean actinium$hasRenderedModel() { return rendered; }
        @Override public void actinium$markRenderedModel() { rendered = true; }
    }

    @Test
    void allRegisteredModelsExposePartsThatBelongToTheirVanillaModel() {
        for (var entry : CemEntityTypes.all().entrySet()) {
            verifyParts(entry.getKey(), entry.getValue().model().get());
        }
        for (var entry : CemTileTypes.all().entrySet()) {
            verifyParts(entry.getKey(), entry.getValue().model().get());
        }
        verifyParts("end_crystal_no_base", new ModelEnderCrystal(0, false));
        verifyParts("sheep_wool", new ModelSheep1());
    }

    private static void verifyParts(String name, ModelBase model) {
        CemPack.releaseUnusedLists(model);
        Map<String, ModelRenderer> parts = CemModelParts.of(model);
        assertFalse(parts.isEmpty(), name);
        for (var entry : parts.entrySet()) {
            assertNotNull(entry.getValue(), name + ":" + entry.getKey());
            assertTrue(model.boxList.contains(entry.getValue()), name + ":" + entry.getKey());
        }
        var json = JsonParser.parseString("{\"models\":[]}").getAsJsonObject();
        var elements = json.getAsJsonArray("models");
        for (String part : parts.keySet()) {
            JsonObject object = new JsonObject();
            object.addProperty("part", part);
            elements.add(object);
        }
        List<JsonObject> definitions = elements.asList().stream().map(element -> element.getAsJsonObject()).toList();
        var custom = new CemModel(new CemDefinition(SOURCE, null, -1, null, definitions), model, parts, key -> null, () -> 0);
        for (ModelRenderer part : parts.values()) {
            assertTrue(part.cubeList.isEmpty(), name);
            assertTrue(part.childModels.stream().anyMatch(child -> custom.parts().containsKey(child)), name);
        }
    }

}
