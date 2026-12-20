package dhj.embeddedt.embeddium.impl.render.frame;

import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RenderAheadManagerGLTest extends GLStateManagerIntegrationFixture {
    @Test
    void olderDrawsRetireBeforeReadbackAcrossRepeatedShaderToggles() {
        RenderAheadManager queue = new RenderAheadManager();
        ByteBuffer pixel = BufferUtils.createByteBuffer(4);
        try {
            for (int cycle = 0; cycle < 4; ++cycle) {
                queue.startFrame(0, true);
                GL11.glClearColor(1, 0, 0, 1);
                GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                long prior = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
                assertNotEquals(0L, prior);
                try {
                    queue.endFrame();
                    for (int i = 0; i < 3; ++i) {
                        queue.startFrame(0, true);
                        GL11.glClearColor(0, 1, 0, 1);
                        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                        queue.endFrame();
                    }
                    // Poll before the synchronous pixel read, which would itself drain all earlier draws.
                    int status = GL32.glClientWaitSync(prior, 0, 0L);
                    assertTrue(status == GL32.GL_ALREADY_SIGNALED || status == GL32.GL_CONDITION_SATISFIED);
                } finally {
                    GL32.glDeleteSync(prior);
                }
                queue.startFrame(0, false);
                queue.endFrame();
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
