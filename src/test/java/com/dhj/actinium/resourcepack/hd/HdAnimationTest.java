package com.dhj.actinium.resourcepack.hd;

import net.minecraft.util.ResourceLocation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.awt.image.BufferedImage;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HdAnimationTest {
    private static final ResourceLocation RULE = new ResourceLocation("optifine/anim/test.properties");
    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void interpolatesEveryTickForZeroOrOneSkipAndResetsTheSequence(int skip) {
        var properties = properties(1, 1);
        properties.putAll(Map.of("duration", "4", "interpolate", "true", "skip", Integer.toString(skip)));
        var cursor = HdAnimation.parse(RULE, properties, strip(1, 1, 0x00102030, 0xff90a0b0), image(1, 1)).cursor();
        assertEquals(0x00102030, cursor.tick()[0]);
        assertEquals(0x3f304050, cursor.tick()[0]);
        assertEquals(0x7f506070, cursor.tick()[0]);
        assertEquals(0xbf708090, cursor.tick()[0]);
        assertEquals(0xff90a0b0, cursor.tick()[0]);
        cursor.reset();
        assertEquals(0x00102030, cursor.tick()[0]);
    }

    @Test
    void samplesAtSkipMultiplesAndAlwaysUploadsFrameBoundaries() {
        var properties = properties(1, 1);
        properties.putAll(Map.of("duration", "5", "interpolate", "true", "skip", "3", "duration.1", "1"));
        var cursor = HdAnimation.parse(RULE, properties, strip(1, 1, 0xff000000, 0xff646464), image(1, 1)).cursor();
        assertEquals(0xff000000, cursor.tick()[0]);
        assertNull(cursor.tick());
        assertNull(cursor.tick());
        assertEquals(0xff3c3c3c, cursor.tick()[0]);
        assertNull(cursor.tick());
        assertEquals(0xff646464, cursor.tick()[0]);
        assertEquals(0xff000000, cursor.tick()[0]);
    }

    @Test
    void scalesTheWholeStripAndAppliesFrameOrderAndDurationOverrides() {
        var properties = properties(1, 1);
        properties.putAll(Map.of("tile.0", "1", "tile.1", "0", "tile.2", "1", "duration", "2", "duration.1", "1"));
        BufferedImage source = strip(2, 2, 0xffff0000, 0xff0000ff);
        var animation = HdAnimation.parse(RULE, properties, source, image(1, 1));
        assertArrayEquals(new int[]{0xffff0000}, animation.tiles()[0]);
        assertArrayEquals(new int[]{0xff0000ff}, animation.tiles()[1]);
        var cursor = animation.cursor();
        assertEquals(0xff0000ff, cursor.tick()[0]);
        assertNull(cursor.tick());
        assertEquals(0xffff0000, cursor.tick()[0]);
        assertEquals(0xff0000ff, cursor.tick()[0]);
        assertNull(cursor.tick());
        assertEquals(0xff0000ff, cursor.tick()[0]);
    }

    @Test
    void nonSquareStripsUseFormatSpecificHeightAndBilinearSampling() {
        BufferedImage source = image(4, 6);
        for (int y = 0; y < 6; y++) {
            source.setRGB(0, y, 0xff000000);
            source.setRGB(1, y, 0xff808080);
            source.setRGB(2, y, 0xff808080);
            source.setRGB(3, y, 0xffffffff);
        }
        source.setRGB(0, 2, 4, 2, new int[8], 0, 4);
        var properties = properties(2, 1);
        var target = image(2, 1);
        var modern = HdAnimation.parse(RULE, properties, source, target);
        var legacy = HdAnimation.parse(new ResourceLocation("mcpatcher/anim/test.properties"), properties, source, target);
        int[] shaded = {0xff404040, 0xffc0c0c0};
        assertEquals(2, modern.frames().size());
        assertArrayEquals(shaded, modern.tiles()[0]);
        assertArrayEquals(shaded, modern.tiles()[1]);
        assertEquals(3, legacy.frames().size());
        assertArrayEquals(shaded, legacy.tiles()[0]);
        assertArrayEquals(new int[]{0, 0}, legacy.tiles()[1]);
        assertArrayEquals(shaded, legacy.tiles()[2]);
    }

    @Test
    void outOfRangeFramesWrapForLegacyAndSkipUploadsForModernAnimations() {
        var properties = properties(1, 1);
        properties.putAll(Map.of("tile.0", "0", "tile.1", "2", "tile.2", "1", "duration", "2", "interpolate", "true"));
        int red = 0xffff0000, blue = 0xff0000ff;
        var source = strip(1, 1, red, blue);
        var target = image(1, 1);
        var modern = HdAnimation.parse(RULE, properties, source, target).cursor();
        for (int cycle = 0; cycle < 2; cycle++) {
            assertEquals(red, modern.tick()[0]);
            assertNull(modern.tick());
            assertNull(modern.tick());
            assertNull(modern.tick());
            assertEquals(blue, modern.tick()[0]);
            assertEquals(0xff7f007f, modern.tick()[0]);
        }
        properties.remove("x");
        properties.remove("y");
        assertThrows(IllegalArgumentException.class, () -> HdAnimation.parse(RULE, properties, source, target));
        var legacy = HdAnimation.parse(new ResourceLocation("mcpatcher/anim/test.properties"), properties, source, target);
        assertEquals(0, legacy.x());
        assertEquals(0, legacy.y());
        var cursor = legacy.cursor();
        assertEquals(red, cursor.tick()[0]);
        assertEquals(red, cursor.tick()[0]);
        assertEquals(red, cursor.tick()[0]);
        assertEquals(0xff7f007f, cursor.tick()[0]);
        assertEquals(blue, cursor.tick()[0]);
    }

    @Test
    void sparseFrameOverridesOnlyApplyToModernImplicitSequences() {
        var properties = properties(1, 1);
        properties.setProperty("tile.1", "0");
        int red = 0xffff0000, blue = 0xff0000ff;
        var source = strip(1, 1, red, blue);
        var modern = HdAnimation.parse(RULE, properties, source, image(1, 1)).cursor();
        var legacy = HdAnimation.parse(new ResourceLocation("mcpatcher/anim/test.properties"), properties, source, image(1, 1)).cursor();
        assertEquals(red, modern.tick()[0]);
        assertEquals(red, modern.tick()[0]);
        assertEquals(red, legacy.tick()[0]);
        assertEquals(blue, legacy.tick()[0]);
    }

    @Test
    void rejectsIncompleteFramesAndOutOfBoundsRectangles() {
        assertThrows(IllegalArgumentException.class, () -> HdAnimation.parse(RULE, properties(2, 3), image(4, 8), image(2, 3)));
        assertThrows(IllegalArgumentException.class, () -> HdAnimation.parse(RULE, properties(1, 2), image(4, 1), image(1, 2)));
        var properties = properties(2, 2);
        properties.setProperty("x", "1");
        assertThrows(IllegalArgumentException.class, () -> HdAnimation.parse(RULE, properties, image(2, 4), image(2, 2)));
    }

    private static Properties properties(int width, int height) {
        var result = new Properties();
        result.putAll(Map.of("x", "0", "y", "0", "w", Integer.toString(width), "h", Integer.toString(height)));
        return result;
    }

    private static BufferedImage image(int width, int height) {
        return new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
    }

    private static BufferedImage strip(int width, int height, int... colors) {
        BufferedImage image = image(width, height * colors.length);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < width; x++) image.setRGB(x, y, colors[y / height]);
        }
        return image;
    }
}
