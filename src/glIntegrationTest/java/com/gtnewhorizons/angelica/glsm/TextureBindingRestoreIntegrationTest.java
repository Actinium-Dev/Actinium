package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.dsa.DSAARB;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class TextureBindingRestoreIntegrationTest extends GLStateManagerIntegrationFixture {
    @Test
    void negativeTextureNameBindPreservesCacheAndDriver() {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        try {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, -1);

            assertEquals(-1, GLStateManager.getTextures().getTextureUnitBindings(0).getBinding());
            assertEquals(-1, driverTextureBinding(0));
        } finally {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        }
    }

    @Test
    void glBindTextureUnitRestoresCacheAndDriver() {
        assumeTextureUnitDsa();
        int textureA = createInitializedTexture();
        int textureB = createInitializedTexture();
        int entryDepth = GLStateManager.getAttribDepth();
        try {
            GLSMTextures.glBindTextureUnit(1, textureA);
            GLSMAttribStack.glPushAttrib(GL11.GL_TEXTURE_BIT);
            GLSMTextures.glBindTextureUnit(1, textureB);
            assertEquals(textureB, driverTextureBinding(1));

            GLSMAttribStack.glPopAttrib();
            assertEquals(textureA, GLStateManager.getTextures().getTextureUnitBindings(1).getBinding());
            assertEquals(textureA, driverTextureBinding(1));
        } finally {
            while (GLStateManager.getAttribDepth() > entryDepth) {
                GLSMAttribStack.glPopAttrib();
            }
            GLSMTextures.glBindTextureUnit(1, 0);
            GLSMTextures.glDeleteTextures(textureA);
            GLSMTextures.glDeleteTextures(textureB);
        }
    }

    @Test
    void dsaArbBindTextureToUnitRestoresCacheAndDriver() {
        assumeTextureUnitDsa();
        DSAARB dsa = new DSAARB();
        int textureA = createInitializedTexture();
        int textureB = createInitializedTexture();
        int entryDepth = GLStateManager.getAttribDepth();
        try {
            dsa.bindTextureToUnit(1, textureA);
            GLSMAttribStack.glPushAttrib(GL11.GL_TEXTURE_BIT);
            dsa.bindTextureToUnit(1, textureB);
            assertEquals(textureB, driverTextureBinding(1));

            GLSMAttribStack.glPopAttrib();
            assertEquals(textureA, GLStateManager.getTextures().getTextureUnitBindings(1).getBinding());
            assertEquals(textureA, driverTextureBinding(1));
        } finally {
            while (GLStateManager.getAttribDepth() > entryDepth) {
                GLSMAttribStack.glPopAttrib();
            }
            dsa.bindTextureToUnit(1, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(textureA);
            GLSMTextures.glDeleteTextures(textureB);
        }
    }

    @Test
    void differentTargetsCoexistAndDeletingTheOlderBindingKeepsTheOtherTargets() {
        final int texture2D = GLSMTextures.glGenTextures();
        final int texture3D = GLSMTextures.glGenTextures();
        final int cube = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture2D);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, texture3D);
            GLSMTextures.glBindTexture(GL13.GL_TEXTURE_CUBE_MAP, cube);

            assertEquals(texture2D, GLSMTextures.getBoundTextureForServerState());
            assertBinding(GL11.GL_TEXTURE_BINDING_2D, texture2D);
            assertBinding(GL12.GL_TEXTURE_BINDING_3D, texture3D);
            assertBinding(GL13.GL_TEXTURE_BINDING_CUBE_MAP, cube);
            assertTrue(GLSMQueries.glGetBoolean(GL12.GL_TEXTURE_BINDING_3D));
            assertEquals((double) cube, GLSMQueries.glGetDouble(GL13.GL_TEXTURE_BINDING_CUBE_MAP));

            GLSMTextures.glDeleteTextures(texture3D);
            assertBinding(GL11.GL_TEXTURE_BINDING_2D, texture2D);
            assertBinding(GL12.GL_TEXTURE_BINDING_3D, 0);
            assertBinding(GL13.GL_TEXTURE_BINDING_CUBE_MAP, cube);

            GLSMTextures.glBindTextures(1, 1, null);
            assertBinding(GL11.GL_TEXTURE_BINDING_2D, 0);
            assertBinding(GL12.GL_TEXTURE_BINDING_3D, 0);
            assertBinding(GL13.GL_TEXTURE_BINDING_CUBE_MAP, 0);
        } finally {
            GLSMTextures.glBindTextureUnit(1, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(texture2D);
            GLSMTextures.glDeleteTextures(cube);
        }
    }

    @Test
    void explicitDsaZeroOnlyClearsTheRequestedTarget() {
        assumeTextureUnitDsa();
        final DSAARB dsa = new DSAARB();
        final int texture2D = GLSMTextures.glGenTextures();
        final int texture3D = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture2D);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, texture3D);
            dsa.bindTextureToUnit(GL12.GL_TEXTURE_3D, 1, 0);

            assertBinding(GL11.GL_TEXTURE_BINDING_2D, texture2D);
            assertBinding(GL12.GL_TEXTURE_BINDING_3D, 0);
        } finally {
            GLSMTextures.glBindTextureUnit(1, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(new int[] { texture2D, texture3D });
        }
    }

    @Test
    void textureAttribRestoresEachChangedTargetAndTheActiveUnit() {
        final int texture2D = GLSMTextures.glGenTextures();
        final int texture3D = GLSMTextures.glGenTextures();
        final int cube = GLSMTextures.glGenTextures();
        final int entryDepth = GLStateManager.getAttribDepth();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture2D);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, texture3D);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMAttribStack.glPushAttrib(GL11.GL_TEXTURE_BIT);
            GLSMTextures.glBindTextureUnit(1, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            GLSMTextures.glBindTexture(GL13.GL_TEXTURE_CUBE_MAP, cube);
            GLSMAttribStack.glPopAttrib();

            assertEquals(GL13.GL_TEXTURE0, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            assertBinding(GL11.GL_TEXTURE_BINDING_2D, texture2D);
            assertBinding(GL12.GL_TEXTURE_BINDING_3D, texture3D);
            assertBinding(GL13.GL_TEXTURE_BINDING_CUBE_MAP, 0);
        } finally {
            while (GLStateManager.getAttribDepth() > entryDepth) GLSMAttribStack.glPopAttrib();
            GLSMTextures.glBindTextureUnit(1, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(new int[] { texture2D, texture3D, cube });
        }
    }

    @Test
    void textureAttribRestoresUnitsAboveTheFragmentStageLimit() {
        final int unit = Math.max(Long.SIZE, GLStateManager.MAX_TEXTURE_UNITS);
        assumeTrue(unit < GLStateManager.MAX_ACTIVE_TEXTURE_UNITS);
        final int texture = GLSMTextures.glGenTextures();
        final int entryDepth = GLStateManager.getAttribDepth();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, texture);
            GLSMAttribStack.glPushAttrib(GL11.GL_TEXTURE_BIT);
            GLSMTextures.glBindTextureUnit(unit, 0);
            assertBinding(GL12.GL_TEXTURE_BINDING_3D, 0);
            GLSMAttribStack.glPopAttrib();
            assertBinding(GL12.GL_TEXTURE_BINDING_3D, texture);
        } finally {
            while (GLStateManager.getAttribDepth() > entryDepth) GLSMAttribStack.glPopAttrib();
            GLSMTextures.glBindTextureUnit(unit, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    private static void assertBinding(int pname, int expected) {
        assertEquals(expected, GLSMQueries.glGetInteger(pname), "GLSM");
        assertEquals(expected, GL11.glGetInteger(pname), "driver");
    }

    private static int createInitializedTexture() {
        int texture = GLSMTextures.glGenTextures();
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        return texture;
    }

    private static void assumeTextureUnitDsa() {
        assumeTrue(GLStateManager.MAX_TEXTURE_UNITS > 1);
        assumeTrue(GL.getCapabilities().OpenGL45);
    }

    private static int driverTextureBinding(int unit) {
        int previousUnit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        int binding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GL13.glActiveTexture(previousUnit);
        return binding;
    }
}
