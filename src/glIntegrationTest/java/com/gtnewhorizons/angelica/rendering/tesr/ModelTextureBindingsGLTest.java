package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizons.angelica.glsm.DeferredTextureBinding;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.LoadedSimpleTextureFixture;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ResourceLocation;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelTextureBindingsGLTest extends GLStateManagerIntegrationFixture {
    private boolean batching;
    private boolean atlas;
    private int selected;

    @BeforeAll
    static void initializeDisplay() {
        initializeDisplaySupport();
    }

    @BeforeEach
    void beginModelPass() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("ModelTextureBindingsGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        ShaderManager.enable();
        batching = ActiniumRuntime.options().performance.enableEntityBatching;
        atlas = ActiniumRuntime.options().performance.enableEntityTextureAtlas;
        ActiniumRuntime.options().performance.enableEntityBatching = true;
        ActiniumRuntime.options().performance.enableEntityTextureAtlas = true;
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        TesrBatchRenderer.INSTANCE.beginPass(TesrBatchRenderer.PASS_MAIN_0, new Matrix4f(), 0, 0, 0);
        ModelPartBatcher.INSTANCE.begin(ModelPartBatcher.Mode.ENTITIES);
        BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls);
    }

    @AfterEach
    void endModelPass() {
        DeferredTextureBinding.consumeNow();
        BatchEligibility.reset();
        ModelPartBatcher.INSTANCE.clear();
        TesrBatchRenderer.INSTANCE.clearRetained();
        if (selected != 0) GLSMTextures.glDeleteTextures(selected);
        ActiniumRuntime.options().performance.enableEntityBatching = batching;
        ActiniumRuntime.options().performance.enableEntityTextureAtlas = atlas;
        ShaderManager.disable();
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void alternatingAtlasTexturesRefreshAfterUploadsAndRejectChangedFilters() {
        final int other = GLSMTextures.glGenTextures();
        selected = GLSMTextures.glGenTextures();
        final TextureManager textures = new TextureManager(null);
        final EntityTextureAtlas atlas = new EntityTextureAtlas(() -> textures);
        try {
            for (int texture : new int[]{selected, other}) {
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
                GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
                GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 2, 2, 0,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            }
            final EntityTextureAtlas.Slot first = atlas.slotFor(selected, false);
            assertNotNull(first);
            assertNotNull(atlas.slotFor(other, false));
            assertSame(first, atlas.slotFor(selected, false));
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, selected);
            GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            atlas.slotFor(other, false);
            assertNull(atlas.slotFor(selected, false));
            atlas.slotFor(other, false);
            assertNull(atlas.slotFor(selected, false));
            GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 4, 2, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            atlas.slotFor(other, false);
            assertEquals(4, atlas.slotFor(selected, false).width);
        } finally {
            atlas.clear();
            GLSMTextures.glDeleteTextures(other);
        }
    }

    @Test
    void loadedTextureLookupIsPreservedWhileItsPhysicalBindIsDeferred() {
        final ResourceLocation location = new ResourceLocation("actinium", "loaded_entity.png");
        final int previous = GLSMTextures.getBoundTextureForServerState();
        selected = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, selected);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0,
            GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previous);
        final SimpleTexture texture = LoadedSimpleTextureFixture.create(location, selected);
        final LoadedTextures textures = new LoadedTextures(texture);
        assertTrue(ModelTextureBindings.begin());
        try {
            assertTrue(ModelTextureBindings.bindLoaded(textures, location));
        } finally {
            ModelTextureBindings.end();
        }
        assertEquals(1, textures.lookups);
        assertEquals(previous, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
        assertEquals(selected, DeferredTextureBinding.modelTexture(GLStateManager.ctx()));
        DeferredTextureBinding.consumeNow();
        assertEquals(selected, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
    }

    @Test
    void absentAndSpecializedTexturesContinueThroughTheOriginalResourcePath() {
        final int previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        final ResourceLocation location = new ResourceLocation("actinium", "special_entity.png");
        final LoadedTextures absent = new LoadedTextures(null);
        final LoadedTextures specialized = new LoadedTextures(new SimpleTexture(location) {});
        assertTrue(ModelTextureBindings.begin());
        try {
            assertFalse(ModelTextureBindings.bindLoaded(absent, location));
            assertFalse(ModelTextureBindings.bindLoaded(specialized, location));
        } finally {
            ModelTextureBindings.end();
        }
        assertEquals(1, absent.lookups);
        assertEquals(1, specialized.lookups);
        assertEquals(previous, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
    }

    @Test
    void disablingAtlasLeavesTheOriginalBindingPathSelected() {
        ActiniumRuntime.options().performance.enableEntityTextureAtlas = false;
        assertFalse(ModelTextureBindings.begin());
    }

    private static final class LoadedTextures extends TextureManager {
        private final ITextureObject texture;
        private int lookups;

        private LoadedTextures(ITextureObject texture) {
            super(null);
            this.texture = texture;
        }

        @Override
        public ITextureObject getTexture(ResourceLocation location) {
            lookups++;
            return texture;
        }
    }
}
