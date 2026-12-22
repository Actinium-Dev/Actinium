package dhj.embeddedt.embeddium.impl.render.frame;

import com.mitchej123.lwjgl.GL32;
import com.mitchej123.lwjgl.LWJGLService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.MockMakers;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class RenderAheadManagerTest {
    private final LWJGLService gl = mock(LWJGLService.class, withSettings().mockMaker(MockMakers.PROXY));
    private final RenderAheadManager queue = new RenderAheadManager(gl);
    private final List<Long> waited = new ArrayList<>();
    private final List<Long> deleted = new ArrayList<>();
    private long issued;
    private int waitsThisFrame;
    private int status = GL32.GL_ALREADY_SIGNALED;

    @BeforeEach
    void recordDriverCalls() {
        when(gl.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)).thenAnswer(call -> ++issued);
        when(gl.glClientWaitSync(anyLong(), anyInt(), anyLong())).thenAnswer(call -> {
            long timeout = call.getArgument(2);
            assertTrue(timeout > 0 && timeout < 1_000_000_000L, "A slow GPU must not block a frame for seconds");
            waited.add(call.getArgument(0));
            assertEquals(1, ++waitsThisFrame, "Repeated wait without another frame");
            return status;
        });
        doAnswer(call -> {
            deleted.add(call.getArgument(0));
            return null;
        }).when(gl).glDeleteSync(anyLong());
    }

    private void frame(int limit, boolean shaderWorld) {
        waitsThisFrame = 0;
        queue.endFrame(limit, shaderWorld);
        assertEquals(0, waitsThisFrame, "Fence submission must not block the rendering work");
        Runnable wait = queue.pendingWait();
        if (wait != null) wait.run();
    }

    @Test
    void defaultWithoutShadersDoesNotTouchTheDriver() {
        for (int i = 0; i < 10; i++) frame(0, false);
        queue.clear();
        verifyNoInteractions(gl);
    }

    @ParameterizedTest
    @CsvSource({"0,true,2", "1,true,1", "4,true,4", "1,false,1", "4,false,4"})
    void waitsForTheOldestFrameOnlyAfterTheAllowedOverlap(int limit, boolean shaderWorld, int initialFrames) {
        for (int i = 0; i < initialFrames; i++) frame(limit, shaderWorld);
        assertEquals(initialFrames, issued);
        assertTrue(waited.isEmpty());
        queue.endFrame(limit, shaderWorld);
        assertEquals(initialFrames + 1, issued);
        assertTrue(waited.isEmpty());
        Runnable wait = queue.pendingWait();
        assertNotNull(wait);
        wait.run();
        assertEquals(List.of(1L), waited);
        assertEquals(List.of(1L), deleted);
        frame(limit, shaderWorld);
        assertEquals(List.of(1L, 2L), waited);
        assertEquals(List.of(1L, 2L), deleted);
    }

    @Test
    void timeoutKeepsTheOldestFenceAndDoesNotGrowTheQueue() {
        for (int i = 0; i < 2; i++) frame(0, true);
        status = GL32.GL_TIMEOUT_EXPIRED;
        frame(0, true);
        assertEquals(List.of(1L), waited);
        assertTrue(deleted.isEmpty());
        assertEquals(3, issued);
        status = GL32.GL_CONDITION_SATISFIED;
        frame(0, true);
        assertEquals(List.of(1L, 1L), waited);
        assertEquals(List.of(1L), deleted);
        assertEquals(3, issued);
        frame(0, true);
        assertEquals(4, issued);
        queue.clear();
        assertEquals(List.of(1L, 2L, 3L, 4L), deleted);
    }

    @Test
    void loweringTheLimitWaitsOnceForTheNewestExcessFrame() {
        for (int i = 0; i < 4; i++) frame(4, true);
        frame(1, true);
        assertEquals(List.of(4L), waited);
        assertEquals(List.of(1L, 2L, 3L, 4L), deleted);
        frame(1, true);
        assertEquals(List.of(4L, 5L), waited);
        queue.clear();
        assertEquals(List.of(1L, 2L, 3L, 4L, 5L, 6L), deleted);
    }

    @Test
    void failedWaitReleasesTheQueueAndSuspendsFurtherCallsUntilReset() {
        for (int i = 0; i < 2; i++) frame(0, true);
        status = GL32.GL_WAIT_FAILED;
        frame(0, true);
        frame(0, true);
        assertEquals(List.of(1L), waited);
        assertEquals(List.of(1L, 2L, 3L), deleted);
        assertEquals(3, issued);
        queue.clear();
        frame(0, true);
        assertEquals(4, issued);
    }

    @Test
    void turningShadersOffAndClosingAfterReentryReleaseEachFenceOnceWithoutWaiting() {
        for (int i = 0; i < 2; i++) frame(0, true);
        queue.endFrame(0, true);
        Runnable interrupted = queue.pendingWait();
        assertNotNull(interrupted, "An interrupted swap can leave a pending fence");
        frame(0, false);
        interrupted.run();
        assertNull(queue.pendingWait());
        assertEquals(List.of(1L, 2L, 3L), deleted);
        assertEquals(3, issued);
        frame(0, true);
        queue.clear();
        queue.clear();
        assertEquals(4, issued);
        assertEquals(List.of(1L, 2L, 3L, 4L), deleted);
        assertTrue(waited.isEmpty());
    }

    @Test
    void failedCreationNeverEnqueuesAnInvalidHandle() {
        frame(0, true);
        doReturn(0L, 2L).when(gl).glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        frame(0, true);
        frame(0, true);
        queue.clear();
        assertEquals(List.of(1L), deleted);
        frame(0, true);
        queue.clear();
        assertEquals(List.of(1L, 2L), deleted);
        assertTrue(waited.isEmpty());
    }
}
