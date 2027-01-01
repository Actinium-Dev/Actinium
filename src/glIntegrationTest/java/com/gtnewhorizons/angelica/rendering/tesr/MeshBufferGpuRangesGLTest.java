package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.streaming.ExtendedVertexFormats;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.DefaultVertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormatElement;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import com.gtnewhorizons.angelica.iris.ImmediateExtendedAttribs;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MeshBufferGpuRangesGLTest extends GLStateManagerIntegrationFixture {
    private static final VertexFormat CANONICAL = ExtendedVertexFormats.BATCH;
    private static final int PREFIX_BYTES = 64;
    private static boolean routeFormats;
    private final MeshBuffer mesh = new MeshBuffer();
    private final MeshBuffer oracle = new MeshBuffer();
    private int source;
    private int previousRead;
    private int previousWrite;

    @BeforeAll
    static void installFormatRouting() {
        routeVertexFormats(false);
        VertexFormat.registerSetupBufferStateOverride((format, offset) -> {
            if (!routeFormats) return false;
            long pointer = offset;
            for (VertexFormatElement element : format.getElements()) {
                if (element.getUsage() == VertexFormatElement.Usage.GENERIC) {
                    element.setupBufferState(pointer, format.getVertexSize());
                    pointer += element.getByteSize();
                    continue;
                }
                final VertexFormatElement.Usage usage = element.getUsage();
                final int location = usage.getAttributeLocation(element.getIndex());
                GLSMVertexInput.glEnableVertexAttribArray(location);
                GLSMVertexInput.glVertexAttribPointer(location, element.getCount(), element.getType().getGlType(),
                    usage.isNormalized(), format.getVertexSize(), pointer);
                pointer += element.getByteSize();
            }
            GLStateManager.getVaoManager().setVertexFlags(format.getVertexFlags());
            return true;
        });
        VertexFormat.registerClearBufferStateOverride(format -> {
            if (!routeFormats) return false;
            for (VertexFormatElement element : format.getElements()) {
                GLSMVertexInput.glDisableVertexAttribArray(element.getUsage().getAttributeLocation(element.getIndex()));
            }
            GLStateManager.getVaoManager().setVertexFlags(0);
            return true;
        });
    }

    @BeforeEach
    void initializeState() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("MeshBufferGpuRangesGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        routeFormats = true;
        ShaderManager.enable();
        ShaderManager.getInstance().activate();
        GLSMRasterizer.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glTranslatef(0.125F, 0.0625F, 0F);
        GLSMMatrices.glScalef(0.875F, 0.75F, 1F);
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        GLSMEnable.glDisable(GL11.GL_TEXTURE_2D);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMEnable.glDisable(GL11.GL_TEXTURE_2D);
        GLSMEnable.glDisable(GL11.GL_LIGHTING);
        GLSMEnable.glDisable(GL11.GL_FOG);
        GLSMEnable.glDisable(GL11.GL_CULL_FACE);
        GLSMEnable.glDisable(GL11.GL_DEPTH_TEST);
        GLSMEnable.glDisable(GL11.GL_BLEND);
        GLSMDepthStencilAlpha.disableAlphaTest();
        GLSMCurrentAttribs.glColor4f(1F, 1F, 1F, 1F);
        GLSMBlend.glColorMask(true, true, true, true);
        GLSMBlend.glClearColor(0F, 0F, 0F, 1F);
        source = GLSMBuffers.glGenBuffers();
    }

    @AfterEach
    void releaseState() {
        mesh.delete();
        oracle.delete();
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
        GLSMBuffers.glDeleteBuffers(source);
        if (previousRead != 0) GLSMBuffers.glDeleteBuffers(previousRead);
        if (previousWrite != 0) GLSMBuffers.glDeleteBuffers(previousWrite);
        routeFormats = false;
        if (ShaderManager.getInstance().isActive()) ShaderManager.getInstance().deactivate();
        ShaderManager.disable();
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void borrowedOffsetAndSubrangeMatchCpuUploadsAcrossFormatChanges() {
        final ByteBuffer vertices = BufferUtils.createByteBuffer(8 * CANONICAL.getVertexSize());
        putQuad(vertices, -0.875F, -0.125F, 0xFF2020FF, true);
        putQuad(vertices, 0.125F, 0.875F, 0xFFFF2020, true);
        vertices.flip();
        uploadSource(vertices);
        oracle.upload(CANONICAL, GL11.GL_QUADS, vertices, 8);
        clear();
        oracle.bind();
        oracle.draw(4, 4);
        oracle.unbind();
        final ByteBuffer expected = read();
        assertColor(expected, 48, 32, 32, 32, 255);
        mesh.upload(CANONICAL, GL11.GL_QUADS, vertices, 8);
        mesh.borrowGpu(CANONICAL, GL11.GL_QUADS, source, PREFIX_BYTES, 8);
        final Matrix4f projection = new Matrix4f(GLSMMatrices.getProjectionMatrix());
        clear();
        mesh.bind();
        assertEquals(source, GLSMBuffers.getBoundVBO(), "borrowed output is the actual vertex source");
        assertEquals(source, GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING));
        mesh.draw(4, 4);
        mesh.unbind();
        assertPixels(expected, read());
        assertEquals(projection, GLSMMatrices.getProjectionMatrix());

        final ByteBuffer compact = BufferUtils.createByteBuffer(4 * DefaultVertexFormat.POSITION_COLOR.getVertexSize());
        putQuad(compact, -0.75F, 0.75F, 0xFF20FF20, false);
        compact.flip();
        oracle.delete();
        oracle.upload(DefaultVertexFormat.POSITION_COLOR, GL11.GL_QUADS, compact, 4);
        clear();
        oracle.render();
        final ByteBuffer compactExpected = read();
        assertColor(compactExpected, 32, 32, 32, 255, 32);
        mesh.upload(DefaultVertexFormat.POSITION_COLOR, GL11.GL_QUADS, compact, 4);
        clear();
        mesh.render();
        assertPixels(compactExpected, read());
        mesh.borrowGpu(CANONICAL, GL11.GL_QUADS, source, PREFIX_BYTES, 8);
        mesh.delete();
        assertFalse(mesh.isUploaded());
        assertTrue(GLSMBuffers.glIsBuffer(source), "deleting a borrowed mesh keeps its source alive");
    }

    @Test
    void retainedGpuCopySurvivesSourceRewriteAndRestoresCopyBindings() {
        final ByteBuffer red = BufferUtils.createByteBuffer(4 * CANONICAL.getVertexSize());
        putQuad(red, -0.75F, 0.75F, 0xFF2020FF, true);
        red.flip();
        uploadSource(red);
        previousRead = GLSMBuffers.glGenBuffers();
        previousWrite = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, previousRead);
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, previousWrite);
        mesh.copyFromGpu(CANONICAL, GL11.GL_QUADS, source, PREFIX_BYTES, 4);
        assertEquals(previousRead, GLSMBuffers.getBoundCopyReadBuffer());
        assertEquals(previousWrite, GLSMBuffers.getBoundCopyWriteBuffer());
        assertEquals(previousRead, GL11.glGetInteger(GL42.GL_COPY_READ_BUFFER_BINDING));
        assertEquals(previousWrite, GL11.glGetInteger(GL42.GL_COPY_WRITE_BUFFER_BINDING));
        oracle.upload(CANONICAL, GL11.GL_QUADS, red, 4);
        clear();
        oracle.render();
        final ByteBuffer expected = read();
        assertColor(expected, 32, 32, 255, 32, 32);
        final ByteBuffer blue = BufferUtils.createByteBuffer(red.remaining());
        putQuad(blue, -0.75F, 0.75F, 0xFFFF2020, true);
        blue.flip();
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, source);
        GLSMBuffers.glBufferSubData(GL31.GL_COPY_WRITE_BUFFER, PREFIX_BYTES, blue);
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, previousWrite);
        clear();
        mesh.render();
        assertPixels(expected, read());
        mesh.copyFromGpu(CANONICAL, GL11.GL_QUADS, source, PREFIX_BYTES, 4);
        oracle.upload(CANONICAL, GL11.GL_QUADS, blue, 4);
        clear();
        oracle.render();
        final ByteBuffer rewrittenExpected = read();
        assertColor(rewrittenExpected, 32, 32, 32, 32, 255);
        clear();
        mesh.render();
        assertPixels(rewrittenExpected, read());
        mesh.delete();
        assertTrue(GLSMBuffers.glIsBuffer(source), "retained storage owns its copy only");
    }

    @Test
    void repeatedUploadsKeepMirroredTangentsInTheSameBufferAsPositions() {
        final ImmediateExtendedAttribHandler previous = GLSMHooks.immediateExtendedHandler;
        final VertexFormat format = ExtendedVertexFormats.of(CANONICAL);
        final int stride = format.getVertexSize();
        final ByteBuffer vertices = BufferUtils.createByteBuffer(4 * stride);
        final ByteBuffer uploaded = BufferUtils.createByteBuffer(vertices.capacity());
        GLSMHooks.immediateExtendedHandler = new ImmediateExtendedAttribs();
        try {
            for (int frame = 0; frame < 12; frame++) {
                final boolean mirrored = (frame & 1) != 0;
                vertices.clear();
                for (int corner = 0; corner < 4; corner++) {
                    final boolean right = corner == 1 || corner == 2;
                    final boolean top = corner >= 2;
                    vertices.putFloat(right ? 1 : -1).putFloat(top ? 1 : -1).putFloat(0).putInt(-1);
                    vertices.putFloat(right != mirrored ? 0.125F : 0F).putFloat(top ? 0.125F : 0F);
                    vertices.putFloat(240).putFloat(240).putInt(0x007F0000);
                    vertices.position((corner + 1) * stride);
                }
                vertices.flip();
                mesh.upload(format, GL11.GL_QUADS, vertices, 4);
                mesh.bind();
                try {
                    final int slot = ImmediateExtendedAttribHandler.LOC_TANGENT;
                    assertEquals(GLSMBuffers.getBoundVBO(), GL20.glGetVertexAttribi(slot, GL20.GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING));
                    assertEquals(GL11.GL_TRUE, GL20.glGetVertexAttribi(slot, GL20.GL_VERTEX_ATTRIB_ARRAY_NORMALIZED));
                    GL15.glGetBufferSubData(GL15.GL_ARRAY_BUFFER, 0L, uploaded);
                    for (int vertex = 1; vertex <= 4; vertex++) {
                        final int extras = vertex * stride - ImmediateExtendedAttribHandler.EXT_STRIDE;
                        assertEquals(0.0625F, uploaded.getFloat(extras));
                        assertEquals(0.0625F, uploaded.getFloat(extras + 4));
                        assertEquals(mirrored ? -127 : 127, uploaded.get(extras + 8));
                    }
                    mesh.draw(0, 4);
                } finally {
                    mesh.unbind();
                }
            }
        } finally {
            GLSMHooks.immediateExtendedHandler = previous;
        }
    }

    private void uploadSource(ByteBuffer vertices) {
        final ByteBuffer padded = BufferUtils.createByteBuffer(PREFIX_BYTES + vertices.remaining());
        padded.position(PREFIX_BYTES).put(vertices.duplicate()).flip();
        final int previous = GLSMBuffers.getBoundCopyWriteBuffer();
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, source);
        GLSMBuffers.glBufferData(GL31.GL_COPY_WRITE_BUFFER, padded, GL15.GL_DYNAMIC_COPY);
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, previous);
    }

    private static void putQuad(ByteBuffer vertices, float minX, float maxX, int color, boolean canonical) {
        for (int corner = 0; corner < 4; corner++) {
            vertices.putFloat(corner == 0 || corner == 3 ? minX : maxX);
            vertices.putFloat(corner < 2 ? -0.75F : 0.75F).putFloat(0F).putInt(color);
            if (canonical) vertices.putFloat(0F).putFloat(0F).putFloat(240F).putFloat(240F).putInt(0x007F0000);
        }
    }

    private static void clear() {
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
    }

    private static ByteBuffer read() {
        final ByteBuffer pixels = BufferUtils.createByteBuffer(WINDOW_WIDTH * WINDOW_HEIGHT * 4);
        GLSMFramebuffer.glReadPixels(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        return pixels;
    }

    private static void assertPixels(ByteBuffer expected, ByteBuffer actual) {
        int painted = 0;
        for (int offset = 0; offset < expected.capacity(); offset++) {
            assertEquals(expected.get(offset) & 255, actual.get(offset) & 255, 1, "pixel byte " + offset);
            if ((offset & 3) == 0 && (actual.get(offset) & 255) > 8) painted++;
        }
        assertTrue(painted > 100, "the comparison includes visible mesh pixels");
    }

    private static void assertColor(ByteBuffer pixels, int x, int y, int red, int green, int blue) {
        final int pixel = (y * WINDOW_WIDTH + x) * 4;
        assertEquals(red, pixels.get(pixel) & 255, 1);
        assertEquals(green, pixels.get(pixel + 1) & 255, 1);
        assertEquals(blue, pixels.get(pixel + 2) & 255, 1);
    }
}
