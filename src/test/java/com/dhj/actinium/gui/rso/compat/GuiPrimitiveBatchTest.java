package com.dhj.actinium.gui.rso.compat;

import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GuiPrimitiveBatchTest {
    private static final ResourceLocation FIRST = new ResourceLocation("test", "first");
    private static final ResourceLocation SECOND = new ResourceLocation("test", "second");
    private final List<Draw> draws = new ArrayList<>();
    private final List<String> order = new ArrayList<>();
    private final GuiPrimitiveBatch batch = new GuiPrimitiveBatch((pipeline, texture, target, scissor, x, y, width, height,
        quads, colors, count) -> {
        draws.add(new Draw(pipeline, texture, target, scissor, x, y, width, height,
            Arrays.copyOf(quads, count * 8), Arrays.copyOf(colors, count)));
        order.add("draw:" + count);
    });

    @Test
    void adjacentMaterialsShareOneDrawAndKeepColorsAndCoordinatesInOrder() {
        quad(FIRST, 1, 0x80FF0000);
        quad(new ResourceLocation("test", "first"), 2, 0x4000FF00);
        batch.flush();

        assertEquals(1, draws.size());
        assertEquals(FIRST, draws.getFirst().texture);
        assertArrayEquals(new int[] {0x80FF0000, 0x4000FF00}, draws.getFirst().colors);
        assertArrayEquals(new float[] {1, 2, 4, 6, 0, 0, 1, 1, 2, 3, 5, 7, 0, 0, 1, 1}, draws.getFirst().quads);
        batch.flush();
        assertEquals(1, draws.size());
    }

    @Test
    void separatedMaterialsKeepTheirOriginalSubmissionOrder() {
        quad(FIRST, 1, -1);
        quad(SECOND, 2, -1);
        quad(FIRST, 3, -1);
        batch.flush();

        assertEquals(List.of(FIRST, SECOND, FIRST), draws.stream().map(Draw::texture).toList());
        assertEquals(List.of("draw:1", "draw:1", "draw:1"), order);
    }

    @Test
    void pipelineAndTargetChangesSplitRuns() {
        batch.add(1, null, 4, false, 0, 0, 0, 0, 1, 2, 3, 4, 0, 0, 0, 0, -1);
        batch.add(2, null, 4, false, 0, 0, 0, 0, 1, 2, 3, 4, 0, 0, 0, 0, -1);
        batch.add(2, null, 5, false, 0, 0, 0, 0, 1, 2, 3, 4, 0, 0, 0, 0, -1);
        batch.flush();

        assertEquals(List.of(1, 2, 2), draws.stream().map(Draw::pipeline).toList());
        assertEquals(List.of(4, 4, 5), draws.stream().map(Draw::target).toList());
    }

    @Test
    void scissorEnableAndRectangleChangesSplitRuns() {
        clippedQuad(false, 1, 2, 3, 4);
        clippedQuad(false, 5, 6, 7, 8);
        clippedQuad(true, 5, 6, 7, 8);
        clippedQuad(true, 6, 6, 7, 8);
        clippedQuad(true, 6, 7, 7, 8);
        clippedQuad(true, 6, 7, 8, 8);
        clippedQuad(true, 6, 7, 8, 9);
        batch.flush();

        assertEquals(6, draws.size());
        assertEquals(2, draws.getFirst().colors.length);
        assertEquals(false, draws.getFirst().scissor);
        final Draw last = draws.getLast();
        assertEquals(true, last.scissor);
        assertEquals(List.of(6, 7, 8, 9), List.of(last.x, last.y, last.width, last.height));
    }

    @Test
    void callbacksConsumeBothSurroundingPrimitiveRanges() {
        quad(null, 1, -1);
        batch.callback(() -> {
            order.add("immediate:text");
            quad(null, 2, -1);
        });
        order.add("immediate:item");
        quad(null, 3, -1);
        batch.callback(() -> order.add("immediate:tooltip"));

        assertEquals(List.of("draw:1", "immediate:text", "draw:1", "immediate:item", "draw:1", "immediate:tooltip"), order);
    }

    @Test
    void callbackFailuresStillConsumeGeometrySubmittedInsideTheCallback() {
        quad(null, 1, -1);
        final IllegalStateException failure = new IllegalStateException("custom draw failed");

        assertEquals(failure, assertThrows(IllegalStateException.class, () -> batch.callback(() -> {
            order.add("callback");
            quad(FIRST, 2, -1);
            throw failure;
        })));
        assertEquals(List.of("draw:1", "callback", "draw:1"), order);
    }

    @Test
    void fixedStorageFlushesWithoutLosingLongRuns() {
        final int total = 2000;
        for (int i = 0; i < total; i++) quad(FIRST, i, i);
        batch.flush();

        assertEquals(total, draws.stream().mapToInt(draw -> draw.colors.length).sum());
        int next = 0;
        for (Draw draw : draws) {
            for (int i = 0; i < draw.colors.length; i++) {
                assertEquals(next, draw.colors[i]);
                assertEquals(next, draw.quads[i * 8]);
                next++;
            }
        }
    }

    private void quad(ResourceLocation texture, int coordinate, int color) {
        batch.add(0, texture, 0, false, 0, 0, 0, 0,
            coordinate, coordinate + 1, coordinate + 3, coordinate + 5, 0, 0, 1, 1, color);
    }

    private void clippedQuad(boolean enabled, int x, int y, int width, int height) {
        batch.add(0, null, 0, enabled, x, y, width, height, 0, 0, 2, 2, 0, 0, 0, 0, -1);
    }

    private record Draw(int pipeline, ResourceLocation texture, int target, boolean scissor,
        int x, int y, int width, int height, float[] quads, int[] colors) {}
}
