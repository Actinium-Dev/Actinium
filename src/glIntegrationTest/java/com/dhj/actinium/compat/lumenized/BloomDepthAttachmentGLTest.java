package com.dhj.actinium.compat.lumenized;

import com.dhj.actinium.compat.lumenized.BloomPassGLTest.Target;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

import static com.dhj.actinium.compat.lumenized.BloomPassGLTest.red;
import static com.dhj.actinium.compat.lumenized.BloomPassGLTest.submitTarget;
import static org.junit.jupiter.api.Assertions.assertEquals;

class BloomDepthAttachmentGLTest extends GLStateManagerIntegrationFixture.WithDisplay {
    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @ParameterizedTest
    @CsvSource({"false, true", "true, false"})
    void replacesStalePackedAttachmentsBeforeClearingAndDropsStencilOnTheNextScene(
            boolean packedRenderbuffer, boolean nextHasDepth) {
        try (Target packedScene = new Target(); Target nextScene = new Target(); Target bloom = new Target();
                Target savedRead = new Target(); Attachment stale = packedTexture();
                Attachment packed = packedRenderbuffer ? renderbuffer(GL30.GL_DEPTH24_STENCIL8, 0) : packedTexture();
                Attachment depthOnly = texture(GL14.GL_DEPTH_COMPONENT24, GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_INT)) {
            packed.attachTo(packedScene, GL30.GL_DEPTH_STENCIL_ATTACHMENT);
            assertComplete();
            clearPacked(0.375f, 0x53);
            paintRed(bloom);
            stale.attachTo(bloom, GL30.GL_DEPTH_STENCIL_ATTACHMENT);
            assertComplete();
            assertAttachment(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, stale);
            assertAttachment(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_STENCIL_ATTACHMENT, stale);
            if (!packedRenderbuffer) {
                // Invalidate the stale image so clearing before replacement raises GL_INVALID_FRAMEBUFFER_OPERATION.
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, stale.name());
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_DEPTH24_STENCIL8, 0, 0, 0,
                    GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8, (ByteBuffer) null);
                assertEquals(GL30.GL_FRAMEBUFFER_INCOMPLETE_ATTACHMENT, GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER));
            }
            bindSeparately(packedScene, savedRead);
            assertNoGlError();

            BloomStateGuard.push();
            try {
                var pass = BloomStateGuard.current();
                pass.bind(packedScene, true, null, null);
                submitTarget(pass, bloom);
                assertBloomCleared(packed, packed);
                assertPackedPixels(0.375f, 0x53);
            } finally {
                BloomStateGuard.pop();
            }
            assertReleased(bloom, packedScene, savedRead);

            if (nextHasDepth) {
                depthOnly.attachTo(nextScene, GL30.GL_DEPTH_ATTACHMENT);
                assertComplete();
                GL30.glClearBufferfv(GL11.GL_DEPTH, 0, new float[] { 0.625f });
            }
            paintRed(bloom);
            packed.attachTo(bloom, GL30.GL_DEPTH_STENCIL_ATTACHMENT);
            bindSeparately(nextScene, savedRead);

            BloomStateGuard.push();
            try {
                var pass = BloomStateGuard.current();
                pass.bind(nextScene, true, null, null);
                submitTarget(pass, bloom);
                assertBloomCleared(nextHasDepth ? depthOnly : null, null);
                if (nextHasDepth) assertDepthPixel(0.625f);
            } finally {
                BloomStateGuard.pop();
            }
            assertReleased(bloom, nextScene, savedRead);
        }
    }

    @Test
    void doesNotBorrowStencilFromADifferentSceneObject() {
        try (Target scene = new Target(); Target bloom = new Target(); Target savedRead = new Target();
                Attachment depth = renderbuffer(GL14.GL_DEPTH_COMPONENT24, 0);
                Attachment stencil = renderbuffer(GL30.GL_STENCIL_INDEX8, 0)) {
            depth.attachTo(scene, GL30.GL_DEPTH_ATTACHMENT);
            assertComplete();
            GL30.glClearBufferfv(GL11.GL_DEPTH, 0, new float[] { 0.25f });
            stencil.attachTo(scene, GL30.GL_STENCIL_ATTACHMENT);
            assertAttachment(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, depth);
            assertAttachment(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_STENCIL_ATTACHMENT, stencil);
            paintRed(bloom);
            bindSeparately(scene, savedRead);
            assertNoGlError();

            BloomStateGuard.push();
            try {
                var pass = BloomStateGuard.current();
                pass.bind(scene, true, null, null);
                submitTarget(pass, bloom);
                assertBloomCleared(depth, null);
                assertDepthPixel(0.25f);
            } finally {
                BloomStateGuard.pop();
            }
            assertReleased(bloom, scene, savedRead);
        }
    }

    @Test
    void sharesMultisampledDepthOnlyWhenTheDriverAcceptsMixedSamples() {
        try (Target scene = new Target(); Target bloom = new Target(); Target savedRead = new Target();
                Attachment depth = renderbuffer(GL30.GL_DEPTH24_STENCIL8, 2);
                Attachment color = renderbuffer(GL11.GL_RGBA8, depth.samples())) {
            depth.attachTo(scene, GL30.GL_DEPTH_STENCIL_ATTACHMENT);
            color.attachTo(scene, GL30.GL_COLOR_ATTACHMENT0);
            assertComplete();
            paintRed(bloom);
            depth.attachTo(bloom, GL30.GL_DEPTH_STENCIL_ATTACHMENT);
            boolean supported = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE;
            bindSeparately(scene, savedRead);
            assertNoGlError();

            BloomStateGuard.push();
            try {
                var pass = BloomStateGuard.current();
                pass.bind(scene, true, null, null);
                submitTarget(pass, bloom);
                Attachment expected = supported ? depth : null;
                assertBloomCleared(expected, expected);
            } finally {
                BloomStateGuard.pop();
            }
            assertReleased(bloom, scene, savedRead);
        }
    }

    @Test
    void rejectsAnInvalidatedBorrowBeforeClearingColor() {
        try (Target scene = new Target(); Target bloom = new Target(); Target savedRead = new Target();
                Attachment depth = packedTexture()) {
            depth.attachTo(scene, GL30.GL_DEPTH_STENCIL_ATTACHMENT);
            assertComplete();
            paintRed(bloom);
            bindSeparately(scene, savedRead);
            BloomStateGuard.push();
            try {
                var pass = BloomStateGuard.current();
                pass.bind(scene, true, null, null);
                // Resize the borrowed storage after capture to force an incomplete attachment on every driver.
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, depth.name());
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_DEPTH24_STENCIL8, 0, 0, 0,
                    GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8, (ByteBuffer) null);
                assertEquals(GL30.GL_FRAMEBUFFER_INCOMPLETE_ATTACHMENT, GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER));
                submitTarget(pass, bloom);
                assertBloomCleared(null, null);
            } finally {
                BloomStateGuard.pop();
            }
            assertReleased(bloom, scene, savedRead);
        }
    }

    @Test
    void restoresOuterDepthAndStencilWhenNestedPassUsesTheSameBloomTarget() {
        try (Target outerScene = new Target(); Target innerScene = new Target(); Target bloom = new Target();
                Target savedRead = new Target(); Attachment outer = packedTexture();
                Attachment inner = renderbuffer(GL30.GL_DEPTH24_STENCIL8, 0)) {
            outer.attachTo(outerScene, GL30.GL_DEPTH_STENCIL_ATTACHMENT);
            assertComplete();
            clearPacked(0.25f, 0x31);
            inner.attachTo(innerScene, GL30.GL_DEPTH_STENCIL_ATTACHMENT);
            assertComplete();
            clearPacked(0.75f, 0x62);
            paintRed(bloom);
            bindSeparately(outerScene, savedRead);
            assertNoGlError();

            BloomStateGuard.push();
            try {
                var outerPass = BloomStateGuard.current();
                outerPass.bind(outerScene, true, null, null);
                submitTarget(outerPass, bloom);
                assertBloomCleared(outer, outer);
                assertPackedPixels(0.25f, 0x31);

                BloomStateGuard.push();
                try {
                    var innerPass = BloomStateGuard.current();
                    innerPass.bind(innerScene, true, null, null);
                    submitTarget(innerPass, bloom);
                    assertBloomCleared(inner, inner);
                    assertPackedPixels(0.75f, 0x62);
                } finally {
                    BloomStateGuard.pop();
                }

                assertBindings(bloom, bloom);
                assertBloomCleared(outer, outer);
                assertPackedPixels(0.25f, 0x31);
            } finally {
                BloomStateGuard.pop();
            }
            assertReleased(bloom, outerScene, savedRead);
        }
    }

    private static void paintRed(Target target) {
        target.bindFramebuffer(true);
        assertComplete();
        GLSMBlend.glClearColor(1, 0, 0, 1);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
        assertEquals(255, red());
    }

    private static void clearPacked(float depth, int stencil) {
        GL30.glClearBufferfi(GL30.GL_DEPTH_STENCIL, 0, depth, stencil);
    }

    private static void assertDepthPixel(float expectedDepth) {
        var pixel = new float[1];
        GL11.glReadPixels(0, 0, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, pixel);
        assertEquals(expectedDepth, pixel[0], 0.000001f);
        assertNoGlError();
    }

    private static void assertPackedPixels(float expectedDepth, int expectedStencil) {
        assertDepthPixel(expectedDepth);
        var pixel = BufferUtils.createByteBuffer(4);
        GL11.glReadPixels(0, 0, 1, 1, GL11.GL_STENCIL_INDEX, GL11.GL_UNSIGNED_BYTE, pixel);
        assertEquals(expectedStencil, Byte.toUnsignedInt(pixel.get(0)));
        assertNoGlError();
    }

    private static void assertBloomCleared(Attachment depth, Attachment stencil) {
        assertNoGlError();
        assertComplete();
        assertAttachment(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, depth);
        assertAttachment(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_STENCIL_ATTACHMENT, stencil);
        assertEquals(0, red(), "Bloom color must be cleared");
        assertNoGlError();
    }

    private static void assertReleased(Target bloom, Target draw, Target read) {
        assertBindings(draw, read);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, bloom.framebufferObject);
        try {
            assertComplete();
            assertAttachment(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, null);
            assertAttachment(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_STENCIL_ATTACHMENT, null);
            assertNoGlError();
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw.framebufferObject);
        }
        assertBindings(draw, read);
    }

    private static void bindSeparately(Target draw, Target read) {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw.framebufferObject);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read.framebufferObject);
    }

    private static void assertBindings(Target draw, Target read) {
        assertEquals(draw.framebufferObject, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
        assertEquals(read.framebufferObject, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
    }

    private static void assertComplete() {
        assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER));
    }

    private static void assertNoGlError() {
        int error = GL11.glGetError();
        assertEquals(GL11.GL_NO_ERROR, error, () -> "OpenGL error 0x" + Integer.toHexString(error));
    }

    private static void assertAttachment(int target, int point, Attachment expected) {
        assertEquals(expected == null ? GL11.GL_NONE : expected.type(),
            GL30.glGetFramebufferAttachmentParameteri(target, point, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE));
        if (expected != null) {
            assertEquals(expected.name(),
                GL30.glGetFramebufferAttachmentParameteri(target, point, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME));
        }
    }

    private static Attachment packedTexture() {
        return texture(GL30.GL_DEPTH24_STENCIL8, GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8);
    }

    private static Attachment texture(int internalFormat, int format, int pixelType) {
        int name = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, name);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internalFormat, Target.SIZE, Target.SIZE, 0,
            format, pixelType, (ByteBuffer) null);
        return new Attachment(GL11.GL_TEXTURE, name);
    }

    private static Attachment renderbuffer(int format, int samples) {
        int name = GLSMFramebuffer.glGenRenderbuffers();
        GLSMFramebuffer.glBindRenderbuffer(GL30.GL_RENDERBUFFER, name);
        if (samples == 0) {
            GLSMFramebuffer.glRenderbufferStorage(GL30.GL_RENDERBUFFER, format, Target.SIZE, Target.SIZE);
        } else {
            GLSMFramebuffer.glRenderbufferStorageMultisample(GL30.GL_RENDERBUFFER, samples, format, Target.SIZE, Target.SIZE);
        }
        return new Attachment(GL30.GL_RENDERBUFFER, name);
    }

    private record Attachment(int type, int name) implements AutoCloseable {
        void attachTo(Target target, int point) {
            target.bindFramebuffer(true);
            if (type == GL11.GL_TEXTURE) {
                GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, point, GL11.GL_TEXTURE_2D, name, 0);
            } else {
                GLSMFramebuffer.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, point, GL30.GL_RENDERBUFFER, name);
            }
        }

        int samples() {
            GLSMFramebuffer.glBindRenderbuffer(GL30.GL_RENDERBUFFER, name);
            return GL30.glGetRenderbufferParameteri(GL30.GL_RENDERBUFFER, GL30.GL_RENDERBUFFER_SAMPLES);
        }

        @Override
        public void close() {
            if (type == GL11.GL_TEXTURE) {
                GLSMTextures.glDeleteTextures(name);
            } else {
                GLSMFramebuffer.glDeleteRenderbuffers(name);
            }
        }
    }
}
