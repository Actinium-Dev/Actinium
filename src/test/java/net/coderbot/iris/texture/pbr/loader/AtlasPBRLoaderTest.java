package net.coderbot.iris.texture.pbr.loader;

import net.coderbot.iris.texture.SpriteAnimationTicker;
import net.coderbot.iris.texture.pbr.PBRType;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.client.resources.data.AnimationMetadataSectionSerializer;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AtlasPBRLoaderTest {
    @TempDir Path root;
    private TextureAtlasSprite base = new TextureAtlasSprite("minecraft:blocks/lamp") {};

    @Test
    void inheritsFrameOrderAndTimingAcrossResolutions() throws IOException {
        var sprite = load(2, """
            {"animation":{"width":4,"height":4,"frametime":3,"interpolate":true,
                          "frames":[{"index":1,"time":9},0,1]}}
            """, null);
        var animation = sprite.animationMetadata;
        assertEquals(3, animation.getFrameCount());
        assertEquals(1, animation.getFrameIndex(0));
        assertEquals(0, animation.getFrameIndex(1));
        assertEquals(1, animation.getFrameIndex(2));
        assertEquals(9, animation.getFrameTimeSingle(0));
        assertEquals(3, animation.getFrameTimeSingle(1));
        assertTrue(animation.isInterpolate());
        assertEquals(0xff00ff00, sprite.getFrameTextureData(1)[0][0]);
    }

    @Test
    void shorterStripPlaysInImageOrderAtTheBaseSpeed() throws IOException {
        base.tickCounter = 7;
        var sprite = load(2, """
            {"animation":{"frames":[{"index":1,"time":9},2,0],"frametime":5}}
            """, null);
        var animation = sprite.animationMetadata;
        assertEquals(2, animation.getFrameCount());
        assertEquals(0, animation.getFrameIndex(0));
        assertEquals(1, animation.getFrameIndex(1));
        assertEquals(5, animation.getFrameTimeSingle(1));
        assertEquals(1, sprite.frameCounter);
        assertEquals(2, sprite.tickCounter);
    }

    @Test
    void loadsCompanionAtTheCurrentPositionOfAHiddenBase() throws IOException {
        base = new HiddenSprite();
        var sprite = load(2, """
            {"animation":{"frames":[{"index":0,"time":5},1],"frametime":4}}
            """, """
            {"animation":{"frametime":2}}
            """);

        assertEquals(1, base.frameCounter);
        assertEquals(2, base.tickCounter);
        assertEquals(1, sprite.frameCounter);
        assertEquals(1, sprite.tickCounter);
    }

    private static final class HiddenSprite extends TextureAtlasSprite implements SpriteAnimationTicker {
        HiddenSprite() {
            super("minecraft:blocks/lamp");
        }

        @Override
        public boolean angelica$tickAnimation(boolean onlyVisible) {
            throw new AssertionError("Loading a companion must not run an extra animation tick");
        }

        @Override
        public void angelica$flushDryRunTicks() {
            for (int i = 0; i < 7; i++) {
                updateAnimation();
            }
        }
    }

    @Test
    void generatedBaseWithoutPngKeepsAllPbrFrames() throws IOException {
        var sprite = load(2, null, null);
        assertEquals(2, sprite.animationMetadata.getFrameCount());
        assertEquals(0xff00ff00, sprite.getFrameTextureData(1)[0][0]);
    }

    @Test
    void singleFrameMapStaysStaticOnAnAnimatedBase() throws IOException {
        var sprite = load(1, "{\"animation\":{\"frames\":[1,0]}}", null);
        assertFalse(sprite.hasAnimationMetadata());
        assertEquals(0xffff0000, sprite.getFrameTextureData(0)[0][0]);
    }

    @Test
    void companionMetadataTakesPrecedence() throws IOException {
        var sprite = load(2, "{\"animation\":{\"frames\":[1,0]}}", "{\"animation\":{\"frametime\":6}}");
        assertEquals(0, sprite.animationMetadata.getFrameIndex(0));
        assertEquals(6, sprite.animationMetadata.getFrameTimeSingle(0));
    }

    private TextureAtlasSprite load(int frames, String baseMetadata, String normalMetadata) throws IOException {
        var path = Files.createDirectories(root.resolve("assets/minecraft/textures/blocks"));
        if (baseMetadata != null) {
            ImageIO.write(new BufferedImage(4, 12, BufferedImage.TYPE_INT_ARGB), "png", path.resolve("lamp.png").toFile());
            Files.writeString(path.resolve("lamp.png.mcmeta"), baseMetadata);
        }
        var strip = new BufferedImage(2, frames * 2, BufferedImage.TYPE_INT_ARGB);
        strip.setRGB(0, 0, 0xffff0000);
        if (frames > 1) strip.setRGB(0, 2, 0xff00ff00);
        ImageIO.write(strip, "png", path.resolve("lamp_n.png").toFile());
        if (normalMetadata != null) Files.writeString(path.resolve("lamp_n.png.mcmeta"), normalMetadata);

        var metadata = new MetadataSerializer();
        metadata.registerMetadataSectionType(new AnimationMetadataSectionSerializer(), AnimationMetadataSection.class);
        var manager = new SimpleReloadableResourceManager(metadata);
        manager.reloadResourcePack(new FolderResourcePack(root.toFile()));
        if (baseMetadata != null) {
            try (var resource = manager.getResource(new ResourceLocation("textures/blocks/lamp.png"))) {
                base.animationMetadata = resource.getMetadata("animation");
            }
        }
        base.setIconWidth(4);
        base.setIconHeight(4);
        return new AtlasPBRLoader().createPBRSprite(base, manager, new TextureMap("textures"), 16, 16, 0, PBRType.NORMAL);
    }
}
