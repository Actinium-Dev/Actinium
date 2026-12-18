package com.dhj.actinium.compat.lumenized;

import net.coderbot.iris.rendertarget.IRenderTargetExt;
import net.minecraft.client.shader.Framebuffer;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ObjIntConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BloomDepthAttachmentTest {
    private static class TestFramebuffer extends Framebuffer {
        TestFramebuffer() {
            super(1, 1, false);
        }

        @Override
        public void createBindFramebuffer(int width, int height) {
            // The superclass constructor calls this hook. The attachment policy needs no GL resources.
        }
    }

    private static final class TextureTarget extends TestFramebuffer implements IRenderTargetExt {
        int texture;

        @Override
        public int iris$getDepthTextureId() {
            return texture;
        }

        @Override
        public int iris$getDepthBufferVersion() {
            return 0;
        }

        @Override
        public int iris$getColorBufferVersion() {
            return 0;
        }
    }

    private final TextureTarget main = new TextureTarget();
    private final Framebuffer bloom = new TestFramebuffer();
    private final List<Integer> textures = new ArrayList<>();
    private final ObjIntConsumer<Framebuffer> hook = (target, texture) -> {
        assertSame(bloom, target);
        textures.add(texture);
    };

    @Test
    void readsTheCurrentDepthTextureAgainAfterResize() {
        main.texture = 11;
        assertTrue(BloomDepthAttachment.attachTexture(main, bloom, -1, hook));
        main.texture = 23;
        assertTrue(BloomDepthAttachment.attachTexture(main, bloom, -1, hook));
        assertEquals(List.of(11, 23), textures);
    }

    @Test
    void preservesRenderbuffersAndDoesNotAttachMissingTextures() {
        main.texture = 0;
        assertFalse(BloomDepthAttachment.attachTexture(main, bloom, -1, hook));
        main.texture = -1;
        assertFalse(BloomDepthAttachment.attachTexture(main, bloom, -1, hook));
        main.texture = 11;
        assertFalse(BloomDepthAttachment.attachTexture(main, bloom, 21, hook));
        assertFalse(BloomDepthAttachment.attachTexture(bloom, bloom, -1, hook));
        assertTrue(textures.isEmpty());
    }
}
