package net.coderbot.iris.postprocess;

import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.StateSet;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.program.Program;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.FloatBuffer;
import java.util.function.Consumer;

/**
 * Renders a full-screen textured quad to the screen. Used in composite / deferred rendering.
 */
public class FullScreenQuadRenderer {
	private int vao;

	public static final FullScreenQuadRenderer INSTANCE = new FullScreenQuadRenderer();

	private FullScreenQuadRenderer() {}

    // Pipeline teardown can initialize this class on the splash drawable, which owns a different VAO namespace.
    private void createVertexArray() {
		this.vao = GLSMVertexInput.glGenVertexArrays();
		GLSMVertexInput.glBindVertexArray(vao);
		final int quadBuffer = createQuad();
		GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, quadBuffer);
		GLSMVertexInput.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 20, 0L);
		GLSMVertexInput.glEnableVertexAttribArray(0);
		GLSMVertexInput.glVertexAttribPointer(1, 2, GL11.GL_FLOAT, false, 20, 12L);
		GLSMVertexInput.glEnableVertexAttribArray(1);
		GLSMVertexInput.glVertexAttribPointer(2, 2, GL11.GL_FLOAT, false, 20, 12L);
		GLSMVertexInput.glEnableVertexAttribArray(2);
		GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
		GLSMVertexInput.glBindVertexArray(0);
	}

    /** Compiles the graphics pipeline with the actual output formats and per-attachment blend modes. */
    public void prepare(GlFramebuffer framebuffer, Program program, @Nullable FullscreenBlend blend) {
        if (!GLSMDraws.preparesDraws() || GLStateManager.ctx() != GLStateManager.primaryContext()) return;
        int draw = GLSMFramebuffer.getDrawFramebuffer();
        int read = GLSMFramebuffer.getReadFramebuffer();
        int activeProgram = GLSMPrograms.getActiveProgram();
        int activeVao = GLSMQueries.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int arrayBuffer = GLSMQueries.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        int depth = GLSMAttribStack.pushState(StateSet.forMask(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_POLYGON_BIT | GL11.GL_DEPTH_BUFFER_BIT));
        try (blend) {
            GLSMRasterizer.enableCull();
            GLStateManager.disableDepthTest();
            GLSMBlend.disableBlend();
            GLSMBlend.glColorMask(true, true, true, true);
            if (vao == 0) createVertexArray();
            GLSMVertexInput.glBindVertexArray(vao);
            framebuffer.bind();
            GLSMPrograms.glUseProgram(program.getProgramId());
            if (blend != null) blend.apply();
            GLSMDraws.prepareDraw(GL11.GL_TRIANGLE_STRIP);
        } finally {
            GLSMVertexInput.glBindVertexArray(activeVao);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, arrayBuffer);
            GLSMPrograms.glUseProgram(activeProgram);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GLSMAttribStack.popStateTo(depth);
        }
    }

    public void render() {
        renderPass(FullScreenQuadRenderer::renderQuad);
    }

    /** Only a completed pass may flush queued draws while restoring the projection. */
    public void renderPass(Consumer<FullScreenQuadRenderer> draw) {
        boolean leftOut = GLSMDraws.leaveOutUnbuiltDraws(false);
        try {
            begin();
            try {
                draw.accept(this);
            } catch (Throwable failure) {
                abort(failure, true, true);
                throw failure;
            }
            end();
        } finally {
            GLSMDraws.leaveOutUnbuiltDraws(leftOut);
        }
    }

    public void begin() {
        if (vao == 0) createVertexArray();
        boolean projection = false;
        boolean modelView = false;
        try {
            GLStateManager.disableDepthTest();
            GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
            GLSMMatrices.glPushMatrix();
            projection = true;
            GLSMMatrices.glLoadIdentity();
            // Scale the quad from [0, 1] to [-1, 1].
            GLSMMatrices.glTranslatef(-1.0F, -1.0F, 0.0F);
            GLSMMatrices.glScalef(2.0F, 2.0F, 1.0F);

            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            GLSMMatrices.glPushMatrix();
            modelView = true;
            GLSMMatrices.glLoadIdentity();
            GLSMCurrentAttribs.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
            GLSMVertexInput.glBindVertexArray(vao);
        } catch (Throwable failure) {
            abort(failure, projection, modelView);
            throw failure;
        }
    }

    private static void abort(Throwable failure, boolean projection, boolean modelView) {
        BatchStateGuard.suspend();
        try {
            release(projection, modelView);
        } catch (Throwable cleanup) {
            if (cleanup != failure) failure.addSuppressed(cleanup);
        } finally {
            BatchStateGuard.resume();
        }
    }

    public void renderQuad() {
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
    }

    public static void end() {
        release(true, true);
    }

    private static void release(boolean projection, boolean modelView) {
        try {
            GLSMVertexInput.glBindVertexArray(0);
        } finally {
            try {
                GLStateManager.enableDepthTest();
            } finally {
                try {
                    if (projection) {
                        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
                        // Preserve the normal flush before changing projection. Even a failed
                        // flush must release the stack slot, without invoking the callback again.
                        try {
                            GLStateManager.beforeUncapturedStateChange();
                        } finally {
                            BatchStateGuard.suspend();
                            try {
                                GLSMMatrices.glPopMatrix();
                            } finally {
                                BatchStateGuard.resume();
                            }
                        }
                    }
                } finally {
                    GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
                    if (modelView) GLSMMatrices.glPopMatrix();
                }
            }
        }
    }

	private static final FloatBuffer matBuf = BufferUtils.createFloatBuffer(16);

	/** Per-program cached uniform locations: [mvLoc, projLoc]. Populated on first miss. */
	private static final Int2ObjectOpenHashMap<int[]> compositeLocCache = new Int2ObjectOpenHashMap<>();

	/** Clear cached uniform locations. Must be called when composite programs are destroyed (e.g. shader reload). */
	public static void clearLocCache() {
		compositeLocCache.clear();
	}

	public static void uploadCompositeMatrices() {
		final int program = GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM);
		if (program == 0) return;

		int[] locs = compositeLocCache.get(program);
		if (locs == null) {
			locs = new int[] {
				GLSMPrograms.glGetUniformLocation(program, "iris_ModelViewMatrix"),
				GLSMPrograms.glGetUniformLocation(program, "iris_ProjectionMatrix")
			};
			compositeLocCache.put(program, locs);
		}

		if (locs[0] != -1) {
			GLStateManager.getModelViewMatrix().get(matBuf);
			matBuf.rewind();
			GLSMPrograms.glUniformMatrix4(locs[0], false, matBuf);
		}

		if (locs[1] != -1) {
			GLStateManager.getProjectionMatrix().get(matBuf);
			matBuf.rewind();
			GLSMPrograms.glUniformMatrix4(locs[1], false, matBuf);
		}
	}

	/**
	 * Creates and uploads a vertex buffer containing a single full-screen quad
	 */
	private static int createQuad() {
        final FloatBuffer vertices = BufferUtils.createFloatBuffer(20);
        vertices.put(new float[] {

                1.0F, 1.0F, 0.0F, 1.0F, 1.0F,

                0.0F, 1.0F, 0.0F, 0.0F, 1.0F,

                1.0F, 0.0F, 0.0F, 1.0F, 0.0F,

                0.0F, 0.0F, 0.0F, 0.0F, 0.0F }).rewind();

		return RenderSystem.bufferStorage(GL15.GL_ARRAY_BUFFER, vertices, GL15.GL_STATIC_DRAW);
	}
}
