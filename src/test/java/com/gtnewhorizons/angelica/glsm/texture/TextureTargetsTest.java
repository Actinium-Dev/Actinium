package com.gtnewhorizons.angelica.glsm.texture;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies binding target resolution and proxy classification used by texture uploads. */
class TextureTargetsTest {

    @Test
    void bindingQueryMapsEachTargetToItsBindingPname() {
        assertEquals(GL11.GL_TEXTURE_BINDING_2D, TextureTargets.bindingQuery(GL11.GL_TEXTURE_2D));
        assertEquals(GL12.GL_TEXTURE_BINDING_3D, TextureTargets.bindingQuery(GL12.GL_TEXTURE_3D));
        assertEquals(GL13.GL_TEXTURE_BINDING_CUBE_MAP, TextureTargets.bindingQuery(GL13.GL_TEXTURE_CUBE_MAP));
        assertEquals(GL30.GL_TEXTURE_BINDING_2D_ARRAY, TextureTargets.bindingQuery(GL30.GL_TEXTURE_2D_ARRAY));
    }

    @Test
    void cubeFacesResolveToTheirSharedCubeBinding() {
        for (int face = GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X; face <= GL13.GL_TEXTURE_CUBE_MAP_NEGATIVE_Z; face++) {
            assertEquals(GL13.GL_TEXTURE_BINDING_CUBE_MAP, TextureTargets.bindingQuery(face));
            assertEquals(GL13.GL_TEXTURE_CUBE_MAP, TextureTargets.bindingTarget(face));
        }
    }

    @Test
    void proxyTargetIsDetected() {
        assertTrue(TextureTargets.isProxyTarget(GL11.GL_PROXY_TEXTURE_2D));
    }

    @Test
    void realTextureTargetIsNotAProxyTarget() {
        assertFalse(TextureTargets.isProxyTarget(GL11.GL_TEXTURE_2D));
    }
}
