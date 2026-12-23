package dhj.embeddedt.embeddium.impl.render.frame;

import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;

import java.nio.ByteBuffer;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RenderAheadManagerGLTest extends GLStateManagerIntegrationFixture {
    @Test
    void olderDrawsRetireBeforeReadbackAcrossRepeatedShaderToggles() {
        RenderAheadManager queue = new RenderAheadManager();
        ByteBuffer pixel = BufferUtils.createByteBuffer(4);
        try {
            for (int cycle = 0; cycle < 4; ++cycle) {
                GL11.glClearColor(1, 0, 0, 1);
                GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                long prior = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
                assertNotEquals(0L, prior);
                try {
                    queue.endFrame(0, true);
                    assertNull(queue.pendingWait());
                    GL11.glClearColor(0, 1, 0, 1);
                    GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                    queue.endFrame(0, true);
                    assertNull(queue.pendingWait());

                    final long start = System.nanoTime();
                    int status;
                    do {
                        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                        queue.endFrame(0, true);
                        Runnable wait = queue.pendingWait();
                        assertNotNull(wait);
                        wait.run();
                        // Check before a synchronous readback can drain the GPU. Retry a timeout on the next frame.
                        status = GL32.glClientWaitSync(prior, 0, 0L);
                    } while (status == GL32.GL_TIMEOUT_EXPIRED && System.nanoTime() - start < TimeUnit.SECONDS.toNanos(5));
                    assertTrue(status == GL32.GL_ALREADY_SIGNALED || status == GL32.GL_CONDITION_SATISFIED,
                            "Unexpected fence status 0x" + Integer.toHexString(status));
                } finally {
                    GL32.glDeleteSync(prior);
                }
                queue.endFrame(0, false);
                assertNull(queue.pendingWait());
                GL11.glReadPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
                assertEquals(0, pixel.get(0));
                assertEquals(255, pixel.get(1) & 255);
                assertEquals(0, pixel.get(2));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            }
        } finally {
            queue.clear();
        }
    }
}
