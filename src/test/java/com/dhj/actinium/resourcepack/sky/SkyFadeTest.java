package com.dhj.actinium.resourcepack.sky;

import org.junit.jupiter.api.Test;

import java.util.Properties;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkyFadeTest {
    @Test
    void fadesAcrossMidnightAndRepeatsOnTheFollowingDay() {
        Properties p = new Properties();
        p.setProperty("startFadeIn", "23:00");
        p.setProperty("endFadeIn", "01:00");
        p.setProperty("endFadeOut", "05:00");
        SkyFade fade = SkyFade.parse(p);
        assertEquals(0.5F, fade.brightness(18000, 0));
        assertEquals(1F, fade.brightness(20000, 0));
        assertEquals(0.5F, fade.brightness(22000 + SkyFade.DAY, 0));
        assertEquals(0F, fade.brightness(0, 0));
    }

    @Test
    void rejectsOverlappingIntervals() {
        Properties p = new Properties();
        p.setProperty("startFadeIn", "06:00");
        p.setProperty("endFadeIn", "08:00");
        p.setProperty("startFadeOut", "07:00");
        p.setProperty("endFadeOut", "09:00");
        assertThrows(IllegalArgumentException.class, () -> SkyFade.parse(p));
    }

    @Test
    void omittedStartFadeOutShortensTheFadeOutToAvoidOverlappingTheFadeIn() {
        var properties = new Properties();
        properties.putAll(Map.of("startFadeIn", "06:00", "endFadeIn", "10:00", "endFadeOut", "11:00"));
        var fade = SkyFade.parse(properties);
        assertEquals(0.5F, fade.brightness(2000, 0));
        assertEquals(1, fade.brightness(4000, 0));
        assertEquals(0.5F, fade.brightness(4500, 0));
        assertEquals(0, fade.brightness(5000, 0));
    }

    @Test
    void supportsInstantFadeInAndFadeOutAndSingleDigitMinutes() {
        var properties = new Properties();
        properties.putAll(Map.of("startFadeIn", " 6:0 ", "endFadeIn", "6:0", "startFadeOut", "18:0", "endFadeOut", "18:0"));
        var fade = SkyFade.parse(properties);
        assertEquals(1, fade.brightness(1, 0));
        assertEquals(1, fade.brightness(11999, 0));
        assertEquals(0, fade.brightness(12000, 0));
        assertEquals(0, fade.brightness(23000, 0));
    }

    @Test
    void disabledFadingAcceptsMissingOrUnusedTimersAtEveryTimeOfDay() {
        var properties = new Properties();
        properties.setProperty("fade", " FALSE ");
        properties.setProperty("startFadeIn", "unused");
        var fade = SkyFade.parse(properties);
        for (long time : new long[]{-24000, -1, 0, 6000, 12000, 23999, 24000}) {
            assertTrue(fade.active(time, 0.5F));
            assertEquals(1, fade.brightness(time, 0.5F));
        }
    }

    @Test
    void explicitLegacyFadingUsesTheCosineCurveBeforeWeatherClamping() {
        var properties = new Properties();
        properties.putAll(Map.of("fade", "true", "startFadeIn", "06:00", "endFadeIn", "08:00", "endFadeOut", "18:00"));
        var fade = SkyFade.parse(properties);
        assertEquals(0, fade.brightness(0, 0), 0.000001);
        assertEquals(0.5176381F, fade.brightness(1000, 0), 0.000001);
        assertEquals(1, fade.brightness(2000, 0), 0.000001);
        assertEquals(2, fade.brightness(6000, 0), 0.000001);
        assertEquals(1, fade.brightness(10000, 0), 0.000001);
        assertEquals(0, fade.brightness(12000, 0), 0.000001);
        assertFalse(fade.active(18000, 0));
        assertTrue(fade.active(0, 0.5F));
        assertEquals(fade.brightness(1000, 0.5F), fade.brightness(24000001000L, 0.5F));
    }

    @Test
    void legacyCurveKeepsSecondPrecisionAndUsesPartialTicks() {
        var properties = new Properties();
        properties.putAll(Map.of("fade", "true", "startFadeIn", "06:00:01", "endFadeIn", "08:00:01", "endFadeOut", "18:00:01"));
        var fade = SkyFade.parse(properties);
        assertFalse(fade.active(0, 0));
        assertTrue(fade.active(0, 0.5F));
        assertEquals(2 * Math.sin((0.5 - 5.0 / 18) * Math.PI / 12000), fade.brightness(0, 0.5F), 0.00000001);
        properties.remove("fade");
        var linear = SkyFade.parse(properties);
        assertEquals(linear.brightness(1000, 0), linear.brightness(1000, 0.5F));
    }

    @Test
    void legacyCurveWrapsMidnightAndDerivesItsOwnFadeOut() {
        var properties = new Properties();
        properties.putAll(Map.of("fade", "true", "startFadeIn", "18:00", "endFadeIn", "20:00", "endFadeOut", "06:00",
                "startFadeOut", "unused"));
        var fade = SkyFade.parse(properties);
        assertEquals(0.5176381F, fade.brightness(13000, 0), 0.000001);
        assertEquals(2, fade.brightness(18000, 0), 0.000001);
        assertEquals(0.5176381F, fade.brightness(23000, 0), 0.000001);
        assertFalse(fade.active(6000, 0));
        assertTrue(fade.active(-1000, 0));
    }

    @Test
    void legacyCurveRejectsCoincidentAndOutOfOrderTimes() {
        var properties = new Properties();
        properties.setProperty("fade", "true");
        properties.setProperty("startFadeIn", "06:00");
        for (String[] times : new String[][]{{"06:00", "18:00"}, {"08:00", "08:00"}, {"18:00", "08:00"}, {"08:00", "06:00"}}) {
            properties.setProperty("endFadeIn", times[0]);
            properties.setProperty("endFadeOut", times[1]);
            assertThrows(IllegalArgumentException.class, () -> SkyFade.parse(properties));
        }
    }

    @Test
    void legacyClockTimesWrapAfterTwentyFourHours() {
        var properties = new Properties();
        properties.putAll(Map.of("fade", "true", "startFadeIn", "18:00", "endFadeIn", "24 : 00 : 00", "endFadeOut", "30:00"));
        var fade = SkyFade.parse(properties);
        assertEquals(1, fade.brightness(18000, 0), 0.000001);
        assertEquals(0.5F, fade.brightness(14000, 0), 0.000001);
        assertEquals(0.5F, fade.brightness(22000, 0), 0.000001);
        assertFalse(fade.active(6000, 0));
        properties.remove("fade");
        assertThrows(IllegalArgumentException.class, () -> SkyFade.parse(properties));
    }
}
