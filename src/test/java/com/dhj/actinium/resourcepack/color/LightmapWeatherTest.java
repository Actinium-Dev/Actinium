package com.dhj.actinium.resourcepack.color;

import net.minecraft.world.DimensionType;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LightmapWeatherTest {
    @Test
    void netherAndEndUseTheirBaseImageEvenWhenTheWorldReportsAStorm() {
        var weather = new LightmapPalette.Weather(palette(0xff0000), palette(0x00ff00), palette(0x0000ff));
        var pixels = new int[256];
        for (var dimension : new DimensionType[]{DimensionType.NETHER, DimensionType.THE_END}) {
            weather.render(DimensionType.OVERWORLD, pixels, 1, 0, 0, 0, 1, 1);
            assertEquals(0xff0000ff, pixels[0]);
            weather.render(dimension, pixels, 1, 0, 0, 0, 1, 1);
            assertEquals(0xffff0000, pixels[0]);
        }
    }

    @Test
    void weatherBlendUndoesTheWorldRainScalingOfThunder() {
        var weather = new LightmapPalette.Weather(palette(0xff0000), palette(0x00ff00), palette(0x0000ff));
        var pixels = new int[256];

        weather.render(DimensionType.OVERWORLD, pixels, 1, 0, 0, 0, 0.5f, 0.125f);
        for (int color : pixels) assertEquals(0xff7f3f3f, color);

        weather.render(DimensionType.OVERWORLD, pixels, 1, 0, 0, 0, 0.5f, 0.25f);
        for (int color : pixels) assertEquals(0xff7f007f, color);
    }

    @Test
    void thunderAboveRainWeightOmitsRainAndKeepsChannelsSeparate() {
        var weather = new LightmapPalette.Weather(palette(0x0000ff), palette(0x00ff00), palette(0xff00ff));
        var pixels = new int[256];

        weather.render(DimensionType.OVERWORLD, pixels, 1, 0, 0, 0, 0.5f, 0.375f);
        for (int color : pixels) assertEquals(0xffbf00ff, color);
    }

    @Test
    void missingWeatherImagesUseThePrecedingRampAndSingleRampsKeepTheirColor() {
        var clear = palette(0xff0000);
        var rain = palette(0x00ff00);
        var thunder = palette(0x0000ff);
        var pixels = new int[256];
        new LightmapPalette.Weather(clear, null, thunder).render(DimensionType.OVERWORLD, pixels, 1, 0, 0, 0, 1, 0);
        for (int color : pixels) assertEquals(0xffff0000, color);
        new LightmapPalette.Weather(clear, rain, null).render(DimensionType.OVERWORLD, pixels, 1, 0, 0, 0, 1, 1);
        for (int color : pixels) assertEquals(0xff00ff00, color);
        new LightmapPalette.Weather(clear, rain, thunder).render(DimensionType.OVERWORLD, pixels, 1, 0, 0, 0, 0.99999f, 0);
        for (int color : pixels) assertEquals(0xff00ff00, color);
    }

    private static LightmapPalette palette(int rgb) {
        var image = new BufferedImage(2, 32, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 2; x++) {
            for (int sky = 0; sky < 16; sky++) image.setRGB(x, sky, rgb);
        }
        return new LightmapPalette(image, false);
    }
}
