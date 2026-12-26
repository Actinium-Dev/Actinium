package net.coderbot.iris.gl.shader;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import net.coderbot.iris.gl.program.ProgramBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL20;

import java.util.ArrayList;

import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ShaderCompileErrorGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @Test
    void compileErrorIdentifiesTheFailingStage() {
        ShaderCompileException failure = assertThrows(ShaderCompileException.class,
            () -> new GlShader(ShaderType.FRAGMENT, "final.fsh",
                "#version 330 core\nout vec4 color;\nvoid main() { color = vec2(1.0); }"));
        assertEquals("final.fsh", failure.getFile());
        assertFalse(failure.getLog().isBlank());
    }

    @Test
    void terrainFragmentFailureReleasesTheCompiledVertexStage() {
        var stages = new ArrayList<Integer>();
        ShaderCompileException failure = assertThrows(ShaderCompileException.class,
            () -> ProgramBuilder.compileGraphics("gbuffers_terrain", null,
                "#version 330 core\nin vec4 position;\nvoid main() { gl_Position = position; }", null, null, null,
                "#version 330 core\nout vec4 color;\nvoid main() { color = vec2(1.0); }",
                (shader, source) -> {
                    stages.add(shader);
                    LWJGL.glShaderSourceSafe(shader, source);
                }, program -> GLSMPrograms.glBindAttribLocation(program, 0, "position")));
        assertEquals("gbuffers_terrain.fsh", failure.getFile());
        assertFalse(failure.getLog().isBlank());
        assertEquals(2, stages.size());
        for (int shader : stages) assertFalse(GL20.glIsShader(shader));
    }

    @Test
    void linkErrorIdentifiesTheProgramAndReleasesIt() {
        var programs = new ArrayList<Integer>();
        ShaderCompileException failure = assertThrows(ShaderCompileException.class,
            () -> ProgramBuilder.compileGraphics("final", null,
                "#version 330 core\nuniform vec2 offset;\nvoid main() { gl_Position = vec4(offset, 0.0, 1.0); }", null, null, null,
                "#version 330 core\nuniform vec4 offset;\nout vec4 color;\nvoid main() { color = offset; }",
                GLSMPrograms::glShaderSource, program -> {
                    programs.add(program);
                    ProgramCreator.bindDefaultAttributes(program);
                }));
        assertEquals("final", failure.getFile());
        assertFalse(failure.getLog().isBlank());
        assertFalse(GL20.glIsProgram(programs.getFirst()));
    }
}
