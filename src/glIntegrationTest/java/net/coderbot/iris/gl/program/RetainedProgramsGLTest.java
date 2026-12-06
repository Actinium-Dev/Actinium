package net.coderbot.iris.gl.program;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises retained native program ownership across generation rotation and failed deletion hooks.
 */
class RetainedProgramsGLTest extends GLStateManagerIntegrationFixture {
    private static final IntList deletionAttempts = new IntArrayList();
    private static final RuntimeException DELETE_FAILURE = new IllegalStateException("Retained program deletion hook failed");
    private static boolean observeDeletion;
    private static boolean failSecondDeletion;
    private final IntArrayList created = new IntArrayList();

    @BeforeAll
    static void installDeletionHook() {
        GLSMHooks.PROGRAM_DELETE.addListener(event -> {
            if (!observeDeletion) return;
            deletionAttempts.add(event.program);
            if (failSecondDeletion && deletionAttempts.size() == 2) throw DELETE_FAILURE;
        });
    }

    private static RetainedPrograms.Sources sources(String vertex) {
        return new RetainedPrograms.Sources(vertex, null, null, null, "fragment", null);
    }

    @BeforeEach
    void initializePrograms() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        observeDeletion = false;
        failSecondDeletion = false;
        deletionAttempts.clear();
        RetainedPrograms.useConfiguration(null);
    }

    @AfterEach
    void releasePrograms() {
        observeDeletion = false;
        failSecondDeletion = false;
        try {
            RetainedPrograms.useConfiguration(null);
        } finally {
            final var size = created.size();
            final var array = created.elements();
            for (int index = 0; index < size; index++) {
                int program = array[index];
                if (GL20.glIsProgram(program)) GLSMPrograms.glDeleteProgram(program);
            }
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void takesProgramsInFifoOrderWithinEachGenerationAndPrefersRecent() {
        RetainedPrograms.Sources source = sources("fifo");
        int oldFirst = program();
        int oldSecond = program();
        int recentFirst = program();
        int recentSecond = program();
        RetainedPrograms.retain(source, oldFirst);
        RetainedPrograms.retain(source, oldSecond);
        RetainedPrograms.afterPipelineBuilt();
        RetainedPrograms.retain(source, recentFirst);
        RetainedPrograms.retain(source, recentSecond);
        assertEquals(recentFirst, RetainedPrograms.take(source));
        assertEquals(recentSecond, RetainedPrograms.take(source));
        assertEquals(oldFirst, RetainedPrograms.take(source));
        assertEquals(oldSecond, RetainedPrograms.take(source));
        assertEquals(0, RetainedPrograms.take(source));
        final var size = created.size();
        final var array = created.elements();
        for (int index = 0; index < size; index++) assertTrue(GL20.glIsProgram(array[index]));
    }

    @Test
    void deletesOnlyTheExpiredGenerationAndKeepsRecentProgramsForTheNextBuild() {
        RetainedPrograms.Sources expired = sources("expired");
        RetainedPrograms.Sources retained = sources("retained");
        int expiredProgram = program();
        int retainedProgram = program();
        RetainedPrograms.retain(expired, expiredProgram);
        RetainedPrograms.afterPipelineBuilt();
        assertTrue(GL20.glIsProgram(expiredProgram));
        RetainedPrograms.retain(retained, retainedProgram);
        RetainedPrograms.afterPipelineBuilt();
        assertFalse(GL20.glIsProgram(expiredProgram));
        assertEquals(0, RetainedPrograms.take(expired));
        assertTrue(GL20.glIsProgram(retainedProgram));
        RetainedPrograms.afterPipelineBuilt();
        assertFalse(GL20.glIsProgram(retainedProgram));
        assertEquals(0, RetainedPrograms.take(retained));
    }

    @Test
    void failedDeletionKeepsFailedAndUnvisitedSourcesOwnedWithoutReturningAnAlreadyDeletedProgram() {
        Int2ObjectMap<RetainedPrograms.Sources> sourcesByProgram = new Int2ObjectOpenHashMap<>();
        for (int index = 0; index < 3; index++) {
            int program = program();
            RetainedPrograms.Sources source = sources("independent-" + index);
            sourcesByProgram.put(program, source);
            RetainedPrograms.retain(source, program);
        }
        RetainedPrograms.afterPipelineBuilt();
        failSecondDeletion = true;
        observeDeletion = true;
        assertSame(DELETE_FAILURE, assertThrows(RuntimeException.class, RetainedPrograms::afterPipelineBuilt));
        assertEquals(2, deletionAttempts.size());
        int deleted = deletionAttempts.getInt(0);
        int failed = deletionAttempts.getInt(1);
        assertFalse(GL20.glIsProgram(deleted));
        assertEquals(0, RetainedPrograms.take(sourcesByProgram.get(deleted)));
        assertTrue(GL20.glIsProgram(failed));
        assertEquals(failed, RetainedPrograms.take(sourcesByProgram.get(failed)));
        assertEquals(0, RetainedPrograms.take(sourcesByProgram.get(failed)));
        int unvisited = created.stream().mapToInt(Integer::intValue).filter(program -> program != deleted && program != failed).findFirst().orElseThrow();
        assertTrue(GL20.glIsProgram(unvisited));
        failSecondDeletion = false;
        RetainedPrograms.afterPipelineBuilt();
        assertFalse(GL20.glIsProgram(unvisited));
        assertEquals(0, RetainedPrograms.take(sourcesByProgram.get(unvisited)));
        assertTrue(GL20.glIsProgram(failed));
        assertEquals(3, deletionAttempts.size());
        assertEquals(unvisited, deletionAttempts.getInt(2));
    }

    @Test
    void failedDeletionLeavesTheFifoHeadAndFollowingProgramsAvailable() {
        RetainedPrograms.Sources source = sources("partial-fifo");
        int deleted = program();
        int failed = program();
        int following = program();
        RetainedPrograms.retain(source, deleted);
        RetainedPrograms.retain(source, failed);
        RetainedPrograms.retain(source, following);
        RetainedPrograms.afterPipelineBuilt();
        failSecondDeletion = true;
        observeDeletion = true;
        assertSame(DELETE_FAILURE, assertThrows(RuntimeException.class, RetainedPrograms::afterPipelineBuilt));
        assertFalse(GL20.glIsProgram(deleted));
        assertEquals(deleted, deletionAttempts.getInt(0));
        assertEquals(failed, deletionAttempts.getInt(1));
        assertEquals(failed, RetainedPrograms.take(source));
        assertEquals(following, RetainedPrograms.take(source));
        assertEquals(0, RetainedPrograms.take(source));
        assertTrue(GL20.glIsProgram(failed));
        assertTrue(GL20.glIsProgram(following));
        failSecondDeletion = false;
        RetainedPrograms.afterPipelineBuilt();
        assertEquals(0, RetainedPrograms.take(source));
    }

    private int program() {
        int program = GLSMPrograms.glCreateProgram();
        assertNotEquals(0, program);
        created.add(program);
        assertTrue(GL20.glIsProgram(program));
        return program;
    }
}
