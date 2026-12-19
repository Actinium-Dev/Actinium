package com.dhj.actinium.resourcepack.hd;

import net.minecraft.util.ResourceLocation;

import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.mojang.authlib.properties.PropertyMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.main.GameConfiguration;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.util.Session;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;

import java.awt.image.BufferedImage;
import java.net.Proxy;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HdAnimationGLTest extends GLStateManagerIntegrationFixture {
    private static final ResourceLocation RULE = new ResourceLocation("optifine/anim/test.properties");
    @TempDir static Path directory;

    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        var folder = directory.toFile();
        var client = new Minecraft(new GameConfiguration(
                new GameConfiguration.UserInformation(new Session("AnimationTest", "0", "", "legacy"),
                        new PropertyMap(), new PropertyMap(), Proxy.NO_PROXY),
                new GameConfiguration.DisplayInformation(64, 64, false, false),
                new GameConfiguration.FolderInformation(folder, folder, folder, null),
                new GameConfiguration.GameInformation(false, "1.12.2", "release"),
                new GameConfiguration.ServerInformation(null, 0)));
        client.gameSettings = new GameSettings();
        TextureUtil.MISSING_TEXTURE.getGlTextureId();
    }

    @ParameterizedTest
    @CsvSource({"false,true,false", "true,false,true"})
    void uploadsPartialTilesAtEachMipLevel(boolean anaglyph, boolean blur, boolean clamp) {
        var image = new BufferedImage(520, 520, BufferedImage.TYPE_4BYTE_ABGR) {
            @Override
            public int[] getRGB(int x, int y, int w, int h, int[] pixels, int offset, int stride) {
                assertTrue(w < getWidth() || h < getHeight(), "Static mipmaps must avoid full-image reads");
                return super.getRGB(x, y, w, h, pixels, offset, stride);
            }
        };
        int color = 0xff3284df;
        image.setRGB(512, 512, color);
        int texture = GLSMTextures.glGenTextures();
        Minecraft.getMinecraft().gameSettings.anaglyph = anaglyph;
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            // The test JVM runs vanilla TextureUtil without the game's GL redirects.
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            HdMipmapTextures.uploadImage(texture, image, blur, clamp, 3, false);
            assertEquals(blur ? GL11.GL_LINEAR_MIPMAP_LINEAR : GL11.GL_NEAREST_MIPMAP_LINEAR,
                    GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER));
            assertEquals(clamp ? GL12.GL_CLAMP_TO_EDGE : GL11.GL_REPEAT,
                    GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S));
            for (int level = 0; level <= 3; level++) {
                int size = image.getWidth() >> level;
                var pixels = BufferUtils.createIntBuffer(size * size);
                GL11.glGetTexImage(GL11.GL_TEXTURE_2D, level, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, pixels);
                int offset = (512 >> level) * (size + 1);
                assertEquals(anaglyph ? TextureUtil.anaglyphColor(color) : color, pixels.get(offset));
                assertEquals(0, pixels.get(offset - 1));
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glDeleteTextures(texture);
            Minecraft.getMinecraft().gameSettings.anaglyph = false;
        }
    }

    @ParameterizedTest
    @CsvSource({"false,0", "true,0", "false,2", "true,2"})
    void uploadsAnimationFramesAndAnaglyphColorsAtEveryResolution(boolean anaglyph, int levels) {
        Minecraft.getMinecraft().gameSettings.anaglyph = anaglyph;
        var strip = new BufferedImage(2, 4, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 2; x++) strip.setRGB(x, y, y < 2 ? 0xffe02040 : 0xff2060c0);
        }
        var properties = new Properties();
        properties.putAll(Map.of("x", "1", "y", "1", "w", "2", "h", "2", "duration", "2", "interpolate", "true", "skip", "1"));
        var animation = HdAnimation.parse(RULE, properties, strip, new BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB));
        var cursor = animation.cursor();
        int[] base = new int[16];
        Arrays.fill(base, 0xff204060);
        int[][] chain = HdMipmapTextures.generateMipmaps(base, 4, levels);
        var image = levels == 0 ? null : new HdMipmapTextures.AnimatedImage(4, chain);
        int texture = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            for (int level = 0; level <= levels; level++) {
                int size = 4 >> level;
                var initial = BufferUtils.createIntBuffer(size * size);
                for (int pixel : chain[level]) initial.put(anaglyph ? TextureUtil.anaglyphColor(pixel) : pixel);
                initial.flip();
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, level, GL11.GL_RGBA8, size, size, 0, GL12.GL_BGRA,
                        GL12.GL_UNSIGNED_INT_8_8_8_8_REV, initial);
            }
            int coarseBefore = pixel(levels, 0);
            var upload = BufferUtils.createIntBuffer(4);
            for (int expected : new int[]{0xff804080, 0xff2060c0, 0xff804080, 0xffe02040}) {
                HdMipmapTextures.uploadAnimation(animation, cursor.tick(), upload, image);
                assertEquals(anaglyph ? TextureUtil.anaglyphColor(expected) : expected, pixel(0, 5));
                assertEquals(anaglyph ? TextureUtil.anaglyphColor(0xff204060) : 0xff204060, pixel(0, 0));
                if (levels > 0) assertNotEquals(coarseBefore, pixel(levels, 0));
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glDeleteTextures(texture);
            Minecraft.getMinecraft().gameSettings.anaglyph = false;
        }
    }

    private static int pixel(int level, int index) {
        int size = 4 >> level;
        var pixels = BufferUtils.createIntBuffer(size * size);
        GL11.glGetTexImage(GL11.GL_TEXTURE_2D, level, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, pixels);
        return pixels.get(index);
    }
}
