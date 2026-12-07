package com.dhj.actinium.debug.gl;

import com.gtnewhorizons.angelica.debugger.gl.PixelReader;
import com.gtnewhorizons.angelica.debugger.gl.PixelReaderImpl;
import com.gtnewhorizons.angelica.debugger.gl.PixelReadSession;
import com.gtnewhorizons.angelica.debugger.gl.PixelReadSession.Texture;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class PixelReaderTest {
    private final PixelTestAccess gl = new PixelTestAccess();
    private final PixelTestAccess.Output output = new PixelTestAccess.Output();
    private final PixelReader reader = new PixelReaderImpl(gl, output);
    private final Map<Integer, Integer> originalPack = new HashMap<>(gl.pack);

    @Test
    void alternatingColorAndDepthReuseOnlyTheSessionsFramebuffer() {
        try (PixelReadSession sample = reader.open()) {
            Texture color = sample.texture(21);
            Texture depth = sample.texture(22);
            assertArrayEquals(new double[]{.25f, 1.25f, 2.25f, 3.25f}, sample.color(color, 50, -8));
            assertEquals(.25f, sample.depth(depth, 100, 100));
            assertArrayEquals(new double[]{.25f, .25f, .25f, 1}, sample.color(depth, 2, 3));
            sample.color(color, 1, 2);
            assertEquals(1, gl.created);
            assertEquals(31, gl.reads.get(0).x());
            assertEquals(0, gl.reads.get(0).y());
            assertEquals(63, gl.reads.get(1).x());
            assertEquals(31, gl.reads.get(1).y());
        }
        assertRestored();
        try (PixelReadSession sample = reader.open()) { sample.color(sample.texture(21), 0, 0); }
        assertEquals(2, gl.created);
        assertRestored();
    }

    @Test
    void currentReadsReturnToOriginalReadFramebufferAfterTextureSampling() {
        try (PixelReadSession sample = reader.open()) {
            sample.color(sample.texture(21), 1, 2);
            sample.selectAttachment(1);
            assertArrayEquals(new double[]{.25, 1.25, 2.25, 3.25}, sample.currentColor(40, 50));
            assertEquals(4, gl.reads.getLast().framebuffer());
            assertEquals(GL30.GL_COLOR_ATTACHMENT0 + 1, gl.reads.getLast().buffer());
            assertEquals(.25f, sample.currentDepth(40, 50));
        }
        assertRestored();
    }

    @Test
    void defaultFramebufferKeepsItsOriginalReadBufferAndDepthAttachmentKind() {
        gl.readFramebuffer = 0;
        try (PixelReadSession sample = reader.open()) {
            sample.selectAttachment(0);
            sample.currentColor(4, 5);
            sample.currentDepth(4, 5);
        }
        assertEquals(0, gl.readFramebuffer);
        assertEquals(GL11.GL_FRONT, gl.readBuffers.get(0));
        assertEquals(GL11.GL_FRONT, gl.reads.getFirst().buffer());
        assertEquals(originalPack, gl.pack);
        assertEquals(0, gl.created);
    }

    @Test
    void incompleteFramebufferReportsUnavailableDepthEveryTime() {
        gl.status = GL30.GL_FRAMEBUFFER_INCOMPLETE_ATTACHMENT;
        try (PixelReadSession sample = reader.open()) {
            Texture depth = sample.texture(22);
            assertNull(sample.depth(depth, 0, 0));
            assertNull(sample.depth(depth, 0, 0));
            assertNull(sample.color(depth, 0, 0));
        }
        assertEquals(3, output.events.size());
        assertTrue(output.events.getFirst().formatted().contains("texture=22"));
        assertTrue(gl.reads.isEmpty());
        assertRestored();
    }

    @Test
    void readFailureRestoresBindingsPackStateAndDeletesTheFramebuffer() {
        gl.readFailure = new IllegalStateException("read failed");
        RuntimeException failure = assertThrows(RuntimeException.class, () -> {
            try (PixelReadSession sample = reader.open()) { sample.color(sample.texture(21), 0, 0); }
        });
        assertSame(gl.readFailure, failure);
        assertRestored();
    }

    @Test
    void metadataFailureRestoresTextureAndCreatesNoFramebuffer() {
        gl.textureFailure = new IllegalStateException("query failed");
        try (PixelReadSession sample = reader.open()) {
            assertSame(gl.textureFailure, assertThrows(RuntimeException.class, () -> sample.texture(21)));
            assertEquals(6, gl.texture);
        }
        assertEquals(0, gl.created);
        assertRestored();
    }

    @Test
    void metadataIsReusedWithinAProbeAndRefreshedInTheNextProbe() {
        try (PixelReadSession sample = reader.open()) {
            Texture first = sample.texture(21);
            int calls = gl.calls;
            assertSame(first, sample.texture(21));
            assertEquals(calls, gl.calls);
        }
        gl.textures.put(21, new PixelTestAccess.Storage(128, 64, false));
        try (PixelReadSession sample = reader.open()) {
            assertEquals(128, sample.texture(21).width());
            assertEquals(64, sample.texture(21).height());
        }
        assertRestored();
    }

    @Test
    void cleanupFailurePreservesTheReadFailureAndAttemptsRemainingRestoration() {
        gl.readFailure = new IllegalStateException("read failed");
        gl.packRestoreFailure = new IllegalStateException("alignment restore failed");
        RuntimeException failure = assertThrows(RuntimeException.class, () -> {
            try (PixelReadSession sample = reader.open()) { sample.color(sample.texture(21), 0, 0); }
        });
        assertSame(gl.readFailure, failure);
        assertArrayEquals(new Throwable[]{gl.packRestoreFailure}, failure.getSuppressed());
        assertEquals(12, gl.packBuffer);
        assertEquals(4, gl.readFramebuffer);
        assertEquals(9, gl.drawFramebuffer);
        assertEquals(6, gl.texture);
        Map<Integer, Integer> remainingPack = new HashMap<>(originalPack);
        remainingPack.put(GL11.GL_PACK_ALIGNMENT, 1);
        assertEquals(remainingPack, gl.pack);
        assertEquals(gl.created, gl.deleted);
    }

    @Test
    void missingStorageAndAbsentDepthStayExplicitAndClosedSessionsRejectReads() {
        PixelReadSession sample = reader.open();
        assertNull(sample.texture(0));
        assertNull(sample.texture(23));
        assertNull(sample.depth(null, 0, 0));
        gl.depthType = GL11.GL_NONE;
        assertNull(sample.currentDepth(0, 0));
        assertTrue(gl.reads.isEmpty());
        sample.close();
        sample.close();
        assertThrows(IllegalStateException.class, () -> sample.texture(21));
        assertRestored();
    }

    private void assertRestored() {
        assertEquals(4, gl.readFramebuffer);
        assertEquals(9, gl.drawFramebuffer);
        assertEquals(GL30.GL_COLOR_ATTACHMENT0 + 2, gl.readBuffers.get(4));
        assertEquals(GL30.GL_COLOR_ATTACHMENT0 + 3, gl.drawBuffers.get(9));
        assertEquals(6, gl.texture);
        assertEquals(GL13.GL_TEXTURE0 + 5, gl.activeUnit);
        assertEquals(12, gl.packBuffer);
        assertEquals(originalPack, gl.pack);
        assertEquals(gl.created, gl.deleted);
        assertTrue(gl.liveFramebuffers.isEmpty());
    }

    @Test
    void integerComponentsPreserveUnsignedRangeAndSignedValues() {
        try (PixelReadSession sample = reader.open()) {
            gl.componentType = GL11.GL_UNSIGNED_INT;
            assertArrayEquals(new double[]{4294967295L, Integer.MAX_VALUE, 2147483648L, 1},
                sample.color(sample.texture(21), 0, 0));
            gl.componentType = GL11.GL_INT;
            assertArrayEquals(new double[]{-1, Integer.MAX_VALUE, Integer.MIN_VALUE, 1}, sample.currentColor(0, 0));
        }
        assertRestored();
    }
}
