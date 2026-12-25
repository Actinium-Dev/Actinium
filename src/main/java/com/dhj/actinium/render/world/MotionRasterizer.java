package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.upscaling.ProjectionJitter;
import com.dhj.actinium.api.render.world.CameraMatrices;
import com.dhj.actinium.api.render.world.MotionVectorFrame;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

import java.nio.FloatBuffer;

import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.VERTEX_SIZE;

/** Draws matched model triangles into the camera vector texture, using the final scene depth for visibility. */
final class MotionRasterizer implements AutoCloseable {
    private static final int FLOATS_PER_VERTEX = 10;
    private static final int TRIANGLES_PER_UPLOAD = 2048;

    private final FloatBuffer vertices = BufferUtils.createFloatBuffer(TRIANGLES_PER_UPLOAD * 3 * FLOATS_PER_VERTEX);
    private final Matrix4f actual = new Matrix4f();
    private final Matrix4f stable = new Matrix4f();
    private final Matrix4f previous = new Matrix4f();
    private final Matrix4f actualClip = new Matrix4f();
    private final Matrix4f stableClip = new Matrix4f();
    private final Matrix4f previousClip = new Matrix4f();
    private final Vector4f position = new Vector4f();

    private WorldRenderProgram program;
    private boolean worldShifted;
    private int jitter;
    private int framebuffer;
    private int vao;
    private int vbo;

    void render(MotionFrame frame, MotionVectorFrame target, int depth, CameraMatrices camera, ProjectionJitter extraJitter) {
        actual.set(camera.current().actualProjection());
        stable.set(camera.current().stableProjection());
        worldShifted = !stable.equals(actual, 0.0f);
        previous.set(camera.previous().stableProjection());
        draw(frame, target, depth, extraJitter);
    }

    void renderHands(MotionFrame frame, MotionVectorFrame target, int depth) {
        draw(frame, target, depth, ProjectionJitter.ZERO);
    }

    private void draw(MotionFrame frame, MotionVectorFrame target, int depth, ProjectionJitter extraJitter) {
        if (depth <= 0) throw new IllegalArgumentException("Dynamic motion requires the scene depth texture");
        try (WorldFramebufferState ignored = new WorldFramebufferState()) {
            if (program == null) initialize();
            try (WorldFullscreenState draw = new WorldFullscreenState(vao, target.size(), 1)) {
                GLSMEnable.glDisable(GL11.GL_POLYGON_OFFSET_FILL);
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
                WorldFramebufferAttachments.attach(GL30.GL_COLOR_ATTACHMENT0, target.texture());
                WorldFramebufferAttachments.checkComplete();
                draw.bindTexture(0, depth);
                program.bind();
                GLSMPrograms.glUniform2f(jitter, 2 * extraJitter.x() / target.size().width(),
                    2 * extraJitter.y() / target.size().height());
                GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
                vertices.clear();
                var viewport = GLSMRasterizer.getViewportState();
                for (int i = 0; i < frame.size(); i++) {
                    var sample = frame.get(i);
                    if (sample.previous == null) continue;
                    if (sample.near != viewport.depthRangeNear || sample.far != viewport.depthRangeFar) {
                        flush();
                        GLSMDepthStencilAlpha.glDepthRange(sample.near, sample.far);
                    }
                    append(sample);
                }
                flush();
            }
        }
    }

    private void initialize() {
        program = WorldRenderProgram.link("actinium:dynamic_motion.vert", "actinium:dynamic_motion.frag", "motion");
        framebuffer = GLSMFramebuffer.glGenFramebuffers();
        vao = GLSMVertexInput.glGenVertexArrays();
        vbo = GLSMBuffers.glGenBuffers();
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        attribute("rasterClip", 4, 0);
        attribute("stableClip", 3, 4);
        attribute("previousClip", 3, 7);
        program.bind();
        GLSMPrograms.glUniform1i(program.uniform("sceneDepth"), 0);
        jitter = program.uniform("extraJitter");
    }

    private void attribute(String name, int components, int offset) {
        int location = GLSMPrograms.glGetAttribLocation(program.handle(), name);
        if (location < 0) throw new IllegalStateException("Missing motion attribute " + name);
        GLSMVertexInput.glEnableVertexAttribArray(location);
        GLSMVertexInput.glVertexAttribPointer(location, components, GL11.GL_FLOAT, false,
            FLOATS_PER_VERTEX * Float.BYTES, (long) offset * Float.BYTES);
    }

    private void append(MotionFrame.Surface surface) {
        var old = surface.previous;
        boolean shifted = surface.hand == null ? worldShifted : surface.hand.shifted();
        (surface.hand == null ? actual : surface.hand.actual()).mul(surface.pose, actualClip);
        if (shifted) (surface.hand == null ? stable : surface.hand.stable()).mul(surface.pose, stableClip);
        (old.hand == null ? previous : old.hand.stable()).mul(old.pose, previousClip);
        for (int i = 0; i < surface.count; i += surface.corners * 3) {
            if (vertices.remaining() < FLOATS_PER_VERTEX * 6) flush();
            vertex(surface, old, i, shifted);
            vertex(surface, old, i + 3, shifted);
            vertex(surface, old, i + 6, shifted);
            if (surface.corners == 4) {
                vertex(surface, old, i, shifted);
                vertex(surface, old, i + 6, shifted);
                vertex(surface, old, i + 9, shifted);
            }
        }
    }

    private void vertex(MotionFrame.Surface surface, MotionFrame.Surface old, int i, boolean shifted) {
        float x, y, z;
        if (surface.packed == null) {
            x = surface.positions[i];
            y = surface.positions[i + 1];
            z = surface.positions[i + 2];
            previousClip.transform(old.positions[i], old.positions[i + 1], old.positions[i + 2], 1, position);
        } else {
            // Template identity is the part key. Rebuilt meshes cannot match a retired template.
            int offset = i / 3 * VERTEX_SIZE;
            x = Float.intBitsToFloat(surface.packed[offset]);
            y = Float.intBitsToFloat(surface.packed[offset + 1]);
            z = Float.intBitsToFloat(surface.packed[offset + 2]);
            previousClip.transform(x, y, z, 1, position);
        }
        float prevX = position.x, prevY = position.y, prevW = position.w;
        actualClip.transform(x, y, z, 1, position);
        vertices.put(position.x).put(position.y).put(position.z).put(position.w);
        if (shifted) stableClip.transform(x, y, z, 1, position);
        vertices.put(position.x).put(position.y).put(position.w);
        vertices.put(prevX).put(prevY).put(prevW);
    }

    private void flush() {
        if (vertices.position() == 0) return;
        vertices.flip();
        GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, vertices, GL15.GL_STREAM_DRAW);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, vertices.limit() / FLOATS_PER_VERTEX);
        vertices.clear();
    }

    void abandon() {
        if (program != null) program.abandon();
    }

    @Override
    public void close() {
        if (program != null) program.close();
        if (vao != 0) GLSMVertexInput.glDeleteVertexArrays(vao);
        if (vbo != 0) GLSMBuffers.glDeleteBuffers(vbo);
        if (framebuffer != 0) GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
    }
}
