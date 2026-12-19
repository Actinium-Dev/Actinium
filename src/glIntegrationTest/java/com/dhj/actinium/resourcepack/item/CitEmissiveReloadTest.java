package com.dhj.actinium.resourcepack.item;

import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.mojang.authlib.properties.PropertyMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.main.GameConfiguration;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.Session;
import net.minecraftforge.fml.common.asm.FMLSanityChecker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.net.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class CitEmissiveReloadTest extends GLStateManagerIntegrationFixture {
    @Test
    void pairsTheDrawnCitSpriteUntilTheCompanionPackIsRemoved(@TempDir Path root) throws Exception {
        Bootstrap.register();
        var folder = root.toFile();
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        var client = new Minecraft(new GameConfiguration(
                new GameConfiguration.UserInformation(new Session("CitTest", "0", "", "legacy"),
                        new PropertyMap(), new PropertyMap(), Proxy.NO_PROXY),
                new GameConfiguration.DisplayInformation(64, 64, false, false),
                new GameConfiguration.FolderInformation(folder, folder, folder, null),
                new GameConfiguration.GameInformation(false, "1.12.2", "release"),
                new GameConfiguration.ServerInformation(null, 0))) {
            @Override public IResourceManager getResourceManager() { return manager; }
        };
        client.gameSettings = new GameSettings();
        FMLSanityChecker.fmlLocation = Path.of(FMLSanityChecker.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toFile();
        Path base = root.resolve("base"), overlay = root.resolve("overlay");
        Path rules = Files.createDirectories(base.resolve("assets/minecraft/optifine/cit"));
        Files.writeString(rules.resolveSibling("emissive.properties"), "suffix.emissive=_glow");
        Files.writeString(rules.resolve("blade.properties"), "items=iron_sword\ntexture=blade");
        var pixels = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
        ImageIO.write(pixels, "png", rules.resolve("blade.png").toFile());
        Path items = Files.createDirectories(base.resolve("assets/minecraft/textures/items"));
        ImageIO.write(pixels, "png", items.resolve("iron_sword.png").toFile());
        ImageIO.write(pixels, "png", items.resolve("bucket_empty.png").toFile());
        int glowColor = 0xff88cc22;
        pixels.setRGB(0, 0, glowColor);
        Path glowDir = Files.createDirectories(overlay.resolve("assets/minecraft/optifine/cit"));
        ImageIO.write(pixels, "png", glowDir.resolve("blade_glow.png").toFile());

        IResourcePack lower = new FolderResourcePack(base.toFile()), upper = new FolderResourcePack(overlay.toFile());
        var atlas = new TextureMap("textures");
        String blade = "minecraft:actinium_cit/optifine/cit/blade";
        var sword = new ResourceLocation("items/iron_sword");
        try {
            for (var packs : List.of(List.of(lower, upper), List.of(lower))) {
                manager.reloadResources(packs);
                var index = ResourcePackTestSupport.index(manager, packs);
                var cit = new CitModule();
                var emissive = new AtlasEmissiveModule();
                var prepared = cit.prepare(index);
                var emissiveRules = emissive.prepare(index);
                atlas.loadSprites(manager, map -> {
                    cit.registerSprites(prepared, map);
                    emissive.registerSprites(emissiveRules, map);
                    AtlasEmissiveStitch.register(map, manager, Map.of(blade, map.getTextureExtry(blade),
                            sword.toString(), map.registerSprite(sword)));
                });
                var baseSprite = atlas.getTextureExtry(blade);
                var glow = atlas.getTextureExtry(blade + "_glow");
                var snapshot = cit.finish(prepared, index, atlas);
                var rule = snapshot.first(CitRule.Type.ITEM, new ItemStack(Items.IRON_SWORD), CitConditions.Hand.MAIN);
                var original = atlas.getAtlasSprite(sword.toString());
                var format = DefaultVertexFormats.ITEM;
                var quad = new BakedQuad(new int[format.getIntegerSize() * 4], -1, EnumFacing.NORTH, original, true, format);
                var model = new SimpleBakedModel(List.of(quad), Map.of(), false, false, original, null, ItemOverrideList.NONE);
                var drawn = ItemPackRendering.drawModel(rule, model, snapshot.sprites()).getQuads(null, null, 0).getFirst();
                assertSame(baseSprite, drawn.getSprite());
                var pairs = emissive.finish(emissiveRules, index, atlas);
                if (packs.contains(upper)) {
                    assertNotNull(glow);
                    assertEquals(glowColor, glow.getFrameTextureData(0)[0][0]);
                    assertNotNull(pairs);
                    assertNull(pairs.copy(quad));
                    assertSame(glow, pairs.copy(drawn).getSprite());
                } else {
                    assertNull(glow);
                    assertNull(pairs);
                }
            }
        } finally {
            atlas.deleteGlTexture();
        }
    }
}
