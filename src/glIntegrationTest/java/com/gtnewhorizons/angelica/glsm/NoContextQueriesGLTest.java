package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NoContextQueriesGLTest {
    @Test
    void crashReportCanReadDriverDetailsBeforeWindowCreation() {
        assertEquals("no valid GL/render context", GLSMQueries.glGetString(GL11.GL_RENDERER));
        assertEquals("no valid GL/render context", GLSMQueries.glGetStringi(GL11.GL_EXTENSIONS, 0));
        assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
    }
}
