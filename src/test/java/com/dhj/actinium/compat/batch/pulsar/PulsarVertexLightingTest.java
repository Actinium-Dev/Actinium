package com.dhj.actinium.compat.batch.pulsar;

import com.sumirelabs.pulsar.rgb.RgbDrawContext;
import com.sumirelabs.pulsar.rgb.RgbDrawState;
import com.sumirelabs.pulsar.rgb.RgbDynamicVertices;
import com.sumirelabs.pulsar.rgb.RgbVertexTint;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.BitSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PulsarVertexLightingTest {
    private static int tintedColor(RgbDrawState state) {
        TrackedBuffer buffer = new TrackedBuffer();
        buffer.begin(7, DefaultVertexFormats.POSITION_COLOR);
        buffer.pos(0, 0, 0).color(200, 160, 120, 255).endVertex();
        PulsarVertexLighting.apply(buffer, buffer, state);
        return buffer.getByteBuffer().getInt(buffer.getVertexFormat().getColorOffset());
    }

    @Test
    void aNewDrawUsesTheCurrentRgbContextInsteadOfCachedColors() {
        RgbDrawState state = RgbDrawContext.state();
        int firstToken = state.push(new Object(), 0x4080c0, false, false);
        try {
            RgbDrawContext.lightmap(true);
            int first = tintedColor(state);
            int secondToken = state.push(new Object(), 0xc08040, false, false);
            try {
                int second = tintedColor(state);
                assertNotEquals(first, second);
            } finally {
                state.pop(secondToken);
            }
            assertEquals(first, tintedColor(state));
        } finally {
            state.pop(firstToken);
        }
    }

    @Test
    void rawGeometryDeclinesOnlyForLiveColoredLighting() {
        RgbDrawState state = RgbDrawContext.state();
        int token = state.push(this, 0x4080c0, false, false);
        try {
            RgbDrawContext.lightmap(false);
            assertFalse(PulsarVertexLighting.requiresVertexTint(state));
            RgbDrawContext.lightmap(true);
            assertTrue(PulsarVertexLighting.requiresVertexTint(state));
            int suppression = state.suppressVertices();
            try {
                assertFalse(PulsarVertexLighting.requiresVertexTint(state));
            } finally {
                state.restoreVertices(suppression);
            }
        } finally {
            state.pop(token);
        }
        assertFalse(PulsarVertexLighting.requiresVertexTint(state));
    }

    @Test
    void streamTintKeepsFastTesrProcessedRangesAndDoesNotApplyTwice() {
        TrackedBuffer buffer = new TrackedBuffer();
        buffer.begin(7, DefaultVertexFormats.POSITION_COLOR);
        buffer.pos(0, 0, 0).color(200, 160, 120, 255).endVertex();
        buffer.pos(1, 0, 0).color(200, 160, 120, 255).endVertex();
        buffer.pulsar$markRgb(0, 1);
        RgbDrawState state = RgbDrawContext.state();
        int token = state.push(this, 0x4080c0, false, false);
        RgbDrawContext.lightmap(true);
        try {
            ByteBuffer data = buffer.getByteBuffer();
            int colorOffset = buffer.getVertexFormat().getColorOffset();
            int secondOffset = buffer.getVertexFormat().getSize() + colorOffset;
            int first = data.getInt(colorOffset), second = data.getInt(secondOffset);
            PulsarVertexLighting.apply(buffer, buffer, state);
            assertEquals(first, data.getInt(colorOffset));
            int tinted = data.getInt(secondOffset);
            assertNotEquals(second, tinted);
            PulsarVertexLighting.apply(buffer, buffer, state);
            assertEquals(tinted, data.getInt(secondOffset));
        } finally {
            state.pop(token);
        }
    }

    private static final class TrackedBuffer extends BufferBuilder implements RgbDynamicVertices {
        private final BitSet processed = new BitSet();

        TrackedBuffer() {
            super(64);
        }

        @Override
        public long pulsar$rgbGeneration() {
            return 1;
        }

        @Override
        public long pulsar$rgbLayout(VertexFormat format) {
            return RgbVertexTint.layout(format);
        }

        @Override
        public boolean pulsar$rgbProcessed(int vertex) {
            return processed.get(vertex);
        }

        @Override
        public void pulsar$markRgb(int from, int to) {
            processed.set(from, to);
        }
    }
}
