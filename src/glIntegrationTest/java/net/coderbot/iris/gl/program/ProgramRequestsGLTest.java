package net.coderbot.iris.gl.program;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.iris.gl.shader.ShaderCompileException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProgramRequestsGLTest extends GLStateManagerIntegrationFixture {
    private static final String VERTEX = """
        #version 330 core
        uniform vec2 offset;
        out vec2 uv;
        void main() { uv = vec2(0.5); gl_Position = vec4(offset, 0.0, 1.0); }
        """;
    private static final String FRAGMENT = """
        #version 330 core
        in vec2 uv;
        out vec4 color;
        void main() { color = vec4(uv, 0.0, 1.0); }
        """;
    private final ProgramRequests requests = new ProgramRequests();

    @BeforeEach
    void initialize() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @AfterEach
    void release() {
        requests.close();
        RetainedPrograms.useConfiguration(null);
    }

    private int request(String fragment) {
        return requests.request("pass", VERTEX, null, null, null, fragment);
    }

    private ProgramBuilder begin(String fragment) {
        return ProgramBuilder.begin("pass", VERTEX, null, null, null, fragment, IntSets.EMPTY_SET, null, requests);
    }

    @Test
    void identicalRequestsHaveIndependentProgramsAndOnlyUnusedLinksAreDiscarded() {
        int first = request(FRAGMENT);
        int second = request(FRAGMENT);
        int unused = request(FRAGMENT);
        assertNotEquals(first, second);
        try (var a = begin(FRAGMENT); var b = begin(FRAGMENT)) {
            assertEquals(first, a.getProgramId());
            assertEquals(second, b.getProgramId());
            requests.close();
            assertFalse(GL20.glIsProgram(unused));
            for (int id : new int[]{first, second}) {
                try {
                    GLSMPrograms.glUseProgram(id);
                    assertEquals(id, GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
                } finally {
                    GLSMPrograms.glUseProgram(0);
                }
            }
        }
        assertFalse(GL20.glIsProgram(first));
        assertFalse(GL20.glIsProgram(second));
    }

    @Test
    void failedDeleteHookDoesNotStrandSubsequentLinks() {
        int first = request(FRAGMENT);
        int second = request(FRAGMENT);
        int[] rejected = {first};
        GLSMHooks.PROGRAM_DELETE.addListener(event -> {
            if (event.program == rejected[0]) throw new IllegalStateException("delete rejected");
        });
        try {
            assertThrows(IllegalStateException.class, requests::close);
            assertFalse(GL20.glIsProgram(second));
            requests.close();
        } finally {
            rejected[0] = 0;
            GLSMPrograms.glDeleteProgram(first);
        }
    }

    @Test
    void failedLinkReleasesItsProgramAndLeavesOtherRequestsUsable() {
        String mismatch = """
            #version 330 core
            uniform vec4 offset;
            out vec4 color;
            void main() { color = offset; }
            """;
        int bad = request(mismatch);
        int valid = request(FRAGMENT);
        var error = assertThrows(ShaderCompileException.class, () -> begin(mismatch));
        assertEquals("pass", error.getFile());
        assertFalse(error.getLog().isBlank());
        assertFalse(GL20.glIsProgram(bad));
        try (var next = begin(FRAGMENT)) {
            assertEquals(valid, next.getProgramId());
        }
    }

    @Test
    void stageCompilationFailureKeepsTheSourceFileAndDoesNotConsumePendingPrograms() {
        int valid = request(FRAGMENT);
        var error = assertThrows(ShaderCompileException.class, () -> request(FRAGMENT.replace("vec4(uv, 0.0, 1.0)", "uv")));
        assertEquals("pass.fsh", error.getFile());
        assertFalse(error.getLog().isBlank());
        try (var builder = begin(FRAGMENT)) {
            assertEquals(valid, builder.getProgramId());
            builder.build().destroy();
        }
        RetainedPrograms.afterPipelineBuilt();
        assertEquals(valid, request(FRAGMENT));
        assertTrue(GL20.glIsProgram(valid));
        requests.close();
        assertFalse(GL20.glIsProgram(valid));
    }
}
