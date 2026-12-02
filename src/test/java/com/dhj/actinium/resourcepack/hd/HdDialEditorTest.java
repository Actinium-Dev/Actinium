package com.dhj.actinium.resourcepack.hd;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.input.Keyboard;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class HdDialEditorTest {
    @TempDir Path directory;

    @Test
    void controlsAdjustOnlyDebugLayersOncePerPressAndResetTheImage() throws Exception {
        var dial = dial(true, 0);
        var editor = new HdDialEditor("clock", dial);
        assertTrue(editor.update(key -> key == Keyboard.KEY_RIGHT));
        assertFalse(editor.update(key -> key == Keyboard.KEY_RIGHT));
        assertSame(dial.layers().getFirst(), editor.current().layers().getFirst());
        int[] pixels = editor.current().render(256, 256, 0);
        assertEquals(0, pixels[0]);
        assertEquals(0xffff0000, pixels[2]);
        assertEquals(0xffff0000, dial.render(256, 256, 0)[0]);

        for (int key : new int[]{Keyboard.KEY_UP, Keyboard.KEY_NUMPAD4, Keyboard.KEY_NUMPAD2}) {
            editor.update(candidate -> false);
            assertTrue(editor.update(candidate -> candidate == key));
        }
        var layer = editor.current().layers().get(1);
        assertEquals(0.99, layer.scaleX(), 0.000001);
        assertEquals(0.99, layer.scaleY(), 0.000001);
        assertEquals(0.01, layer.offsetX(), 0.000001);
        assertEquals(-0.01, layer.offsetY(), 0.000001);
        for (int key : new int[]{Keyboard.KEY_DOWN, Keyboard.KEY_LEFT, Keyboard.KEY_NUMPAD6, Keyboard.KEY_NUMPAD8}) {
            editor.update(candidate -> false);
            assertTrue(editor.update(candidate -> candidate == key));
        }
        assertArrayEquals(dial.render(256, 256, 0), editor.current().render(256, 256, 0));
        editor.update(key -> false);
        assertTrue(editor.update(key -> key == Keyboard.KEY_RIGHT));
        assertFalse(editor.update(key -> false));
        assertTrue(editor.update(key -> key == Keyboard.KEY_RIGHT));
        assertTrue(editor.update(key -> key == Keyboard.KEY_MULTIPLY));
        assertArrayEquals(dial.render(256, 256, 0), editor.current().render(256, 256, 0));
    }

    @Test
    void simultaneousKeysFollowTheLegacyPriorityAndRetainPendingPresses() throws Exception {
        var editor = new HdDialEditor("clock", dial(true, 0));
        assertTrue(editor.update(key -> key == Keyboard.KEY_NUMPAD8 || key == Keyboard.KEY_RIGHT));
        assertEquals(0, editor.current().layers().get(1).offsetX());
        assertTrue(editor.update(key -> key == Keyboard.KEY_NUMPAD8 || key == Keyboard.KEY_RIGHT));
        assertEquals(0.01, editor.current().layers().get(1).offsetX(), 0.000001);
        assertFalse(editor.update(key -> key == Keyboard.KEY_NUMPAD8 || key == Keyboard.KEY_RIGHT));
    }

    @Test
    void exportsOneFullTurnAtTheStitchedSizeOncePerResourceGeneration() throws Exception {
        var dial = dial(false, 4);
        var sprite = new DialSprite("minecraft:items/clock_00", dial, 0);
        sprite.setIconWidth(4);
        sprite.setIconHeight(4);
        var atlas = new TextureMap("textures") {
            @Override public TextureAtlasSprite getAtlasSprite(String name) {
                return name.equals(sprite.getIconName()) ? sprite : null;
            }
        };
        var editor = new HdDialEditor("clock", dial);
        editor.tick(atlas, directory, key -> fail("Export must not poll debug keys"));
        Path output = directory.resolve("custom_clock.png");
        var image = ImageIO.read(output.toFile());
        assertEquals(4, image.getWidth());
        assertEquals(16, image.getHeight());
        assertEquals(0xffff0000, image.getRGB(0, 0));
        assertEquals(0xffff0000, image.getRGB(3, 4));
        assertEquals(0xffff0000, image.getRGB(3, 11));
        assertEquals(0xffff0000, image.getRGB(0, 15));
        assertEquals(0, image.getRGB(3, 0));
        assertFalse(editor.active());
        Files.writeString(output, "sentinel");
        editor.tick(atlas, directory, key -> fail("Finished export must not poll input"));
        assertEquals("sentinel", Files.readString(output));
        new HdDialEditor("clock", dial).tick(atlas, directory, key -> false);
        assertEquals(16, ImageIO.read(output.toFile()).getHeight());
    }

    @Test
    void waitsForMatchingStitchedFramesBeforeExporting() throws Exception {
        var dial = dial(false, 4);
        var editor = new HdDialEditor("compass", dial);
        editor.tick(new TextureMap("textures"), directory, key -> false);
        assertTrue(editor.active());
        assertFalse(Files.exists(directory.resolve("custom_compass.png")));
        assertFalse(new HdDialEditor("clock", dial(false, 0)).active());
    }

    private static HdDial dial(boolean debug, int frames) throws Exception {
        var base = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
        var needle = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
        needle.setRGB(0, 0, 0xffff0000);
        var properties = new Properties();
        properties.putAll(Map.of("source.0", "base", "source.1", "needle", "rotationSpeed.1", "1",
                "debug.1", Boolean.toString(debug), "outputFrames", Integer.toString(frames)));
        return HdDial.parse(properties, name -> name.equals("base") ? base : needle);
    }
}
