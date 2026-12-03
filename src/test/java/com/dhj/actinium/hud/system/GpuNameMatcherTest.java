package com.dhj.actinium.hud.system;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GpuNameMatcherTest {
    @Test
    void aSingleCardIsChosenWithoutLookingAtTheName() {
        int index = GpuNameMatcher.match("Mesa Intel(R) UHD Graphics 630 (CFL GT2)",
            List.of("NVIDIA GeForce RTX 4090"));

        assertEquals(0, index);
    }

    @Test
    void aCardNameInsideTheDriverRendererStringSelectsTheCard() {
        String renderer = "ANGLE (NVIDIA, NVIDIA GeForce RTX 4070 Ti Direct3D11 vs_5_0 ps_5_0, D3D11)";
        List<String> cards = List.of("Intel(R) UHD Graphics 770", "NVIDIA GeForce RTX 4070 Ti");

        assertEquals(1, GpuNameMatcher.match(renderer, cards));
    }

    @Test
    void aRendererStringInsideTheCardNameSelectsTheCard() {
        String renderer = "amd radeon rx 7900 xtx";
        List<String> cards = List.of("Intel(R) UHD Graphics 770", "AMD Radeon RX 7900 XTX (RADV NAVI31)");

        assertEquals(1, GpuNameMatcher.match(renderer, cards));
    }

    @Test
    void aRendererWithoutAMatchingCardLeavesTheChoiceOpen() {
        List<String> cards = List.of("NVIDIA GeForce RTX 4090", "AMD Radeon RX 7900 XTX");

        assertEquals(-1, GpuNameMatcher.match("Mesa Intel(R) UHD Graphics 630 (CFL GT2)", cards));
    }

    @Test
    void twoMatchingCardsAreAmbiguous() {
        List<String> cards = List.of("NVIDIA GeForce RTX 4070", "NVIDIA GeForce RTX 4070 Ti");

        assertEquals(-1, GpuNameMatcher.match("NVIDIA GeForce RTX 4070", cards));
    }

    @Test
    void namesWithoutLettersOrDigitsNeverMatch() {
        List<String> cards = List.of("  ", "---", "NVIDIA GeForce RTX 4070");

        assertEquals(2, GpuNameMatcher.match("NVIDIA GeForce RTX 4070", cards));
        assertEquals(-1, GpuNameMatcher.match("---", cards));
        assertEquals(-1, GpuNameMatcher.match("--- (0x0000744C)", cards));
    }

    @Test
    void noEnumeratedCardYieldsNoIndex() {
        assertEquals(-1, GpuNameMatcher.match("NVIDIA GeForce RTX 4070", List.of()));
    }
}
