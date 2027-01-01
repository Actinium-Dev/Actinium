package net.coderbot.iris.vertices;

import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.api.v0.IrisApi;
import org.junit.jupiter.api.Test;

import java.nio.BufferOverflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IrisTextVertexSinkTest {
    @Test
    void appendsQuadsInWindingOrderAndCapturesEachDraw() {
        ByteBuffer bytes = ByteBuffer.allocateDirect(1024).order(ByteOrder.nativeOrder());
        bytes.position(8);
        var sink = IrisApi.getInstance().createTextVertexSink(2, size -> bytes);
        assertSame(bytes, sink.getUnderlyingByteBuffer());
        var format = sink.getUnderlyingVertexFormat();
        int stride = format.getSize();
        var state = CapturedRenderingState.INSTANCE;
        state.pushCurrentEntityAndItem();
        state.pushCurrentBlockEntity();
        try {
            state.setCurrentEntityAndItem(123, 22);
            state.setCurrentBlockEntity(17);
            sink.quad(1, 2, 7, 6, 3, 0xCC996633, 0.25f, 0, 0.75f, 0.5f, 0xA00080);
            state.setCurrentEntityAndItem(45, 9);
            sink.quad(8, 1, 10, 5, 3, -1, 0.75f, 0, 0.25f, 1, 0);
        } finally {
            state.popCurrentBlockEntity();
            state.popCurrentEntityAndItem();
        }
        assertEquals(8 + 8 * stride, bytes.position());
        for (int vertex = 0; vertex < 4; vertex++) {
            int base = 8 + vertex * stride;
            assertEquals(vertex < 2 ? 1 : 7, bytes.getFloat(base));
            assertEquals(vertex == 0 || vertex == 3 ? 2 : 6, bytes.getFloat(base + 4));
            assertEquals(3, bytes.getFloat(base + 8));
            assertEquals(vertex < 2 ? 0.25f : 0.75f, bytes.getFloat(base + format.getUvOffsetById(0)));
            assertEquals(0xA00080, bytes.getInt(base + format.getUvOffsetById(1)));
            assertEquals(0xCC996633, bytes.getInt(base + format.getColorOffset()));
            assertEquals(-1, NormI8.unpackZ(bytes.getInt(base + format.getNormalOffset())));
            int ids = base + format.getOffset(6);
            assertEquals(123, bytes.getShort(ids));
            assertEquals(17, bytes.getShort(ids + 2));
            assertEquals(22, bytes.getShort(ids + 4));
            assertEquals(45, bytes.getShort(ids + 4 * stride));
            assertEquals(0.5f, bytes.getFloat(base + format.getOffset(7)));
            assertEquals(0.25f, bytes.getFloat(base + format.getOffset(7) + 4));
            int tangent = base + format.getOffset(8);
            assertTrue(NormI8.unpackX(bytes.getInt(tangent)) > 0);
            assertTrue(NormI8.unpackX(bytes.getInt(tangent + 4 * stride)) < 0);
        }
        assertThrows(BufferOverflowException.class, () -> sink.quad(0, 0, 1, 1, 0, -1, 0, 0, 1, 1, 0));
        assertEquals(8 + 8 * stride, bytes.position());
    }

    @Test
    void rejectsInvalidSizesBeforeWriting() {
        var api = IrisApi.getInstance();
        assertThrows(IllegalArgumentException.class, () -> api.createTextVertexSink(-1, ByteBuffer::allocate));
        assertThrows(ArithmeticException.class, () -> api.createTextVertexSink(Integer.MAX_VALUE, ByteBuffer::allocate));
        assertThrows(IllegalArgumentException.class, () -> api.createTextVertexSink(1, n -> ByteBuffer.allocate(n - 1)));
    }
}
