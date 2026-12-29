package net.coderbot.iris.pipeline;

import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.hooks.DrawCallObserver;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.rendertarget.RenderTarget;
import org.joml.Matrix4f;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShadowRenderCallbackGLTest extends GLStateManagerIntegrationFixture.WithDisplay {
    private static final int SIZE = 16;
    private static final String VERTEX = """
        #version 330 core
        void main() {
            const vec2 corners[3] = vec2[3](vec2(-1,-1), vec2(3,-1), vec2(-1,3));
            gl_Position = vec4(corners[gl_VertexID], 0, 1);
        }
        """;

    @BeforeEach
    void setup() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("ShadowRenderCallbackGLTest");
        GLStateManager.bindDisplayContext(this, context);
        GLStateManager.recreateDefaultVertexArray();
    }

    @Test
    void registrationsDuringDrawingStartWithTheNextShadowPass() {
        var callbacks = new ShadowRenderCallbacks();
        var pipeline = new FixedFunctionWorldRenderingPipeline();
        var transform = new Matrix4f();
        var calls = new ArrayList<String>();
        callbacks.register((view, proj, x, y, z, ticks) -> {
            if (calls.isEmpty()) {
                callbacks.register((v, p, cx, cy, cz, dt) -> calls.add("late"));
            }
            calls.add("first");
        });
        callbacks.register((view, proj, x, y, z, ticks) -> calls.add("second"));
        callbacks.render(pipeline, 0, SIZE, transform, transform, 0, 0, 0, 0);
        assertEquals(List.of("first", "second"), calls);
        callbacks.render(pipeline, 0, SIZE, transform, transform, 0, 0, 0, 0);
        assertEquals(List.of("first", "second", "first", "second", "late"), calls);
    }

    @Test
    void followsShadowProgramChangesAndIsolatesFailedCallbacks() {
        var callbacks = new ShadowRenderCallbacks();
        var targets = RenderTarget.builder().setDimensions(SIZE, SIZE).build();
        var terrain = new GlFramebuffer();
        var assigned = new GlFramebuffer();
        var red = program("terrain", "1,0,0,1");
        var green = program("assigned", "0,1,0,1");
        var pipeline = new ShadowPipeline(terrain, red);
        var modelView = new Matrix4f().translation(1, 2, 3);
        var projection = new Matrix4f().scaling(2, 3, 4);
        var calls = new ArrayList<Invocation>();
        var previousOverride = GbufferPrograms.getOverridePhase();
        var previousObserver = GLSMHooks.drawCallObserver;
        var draws = new AtomicInteger();
        DrawCallObserver observer = flags -> draws.incrementAndGet();
        int depth = GLSMAttribStack.getAttribDepth();
        try {
            attach(terrain, targets.getMainTexture());
            attach(assigned, targets.getAltTexture());
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMRasterizer.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
            GLSMRasterizer.enableCull();
            GLSMDepthStencilAlpha.glDepthMask(true);
            GLSMMatrices.setModelViewMatrix(modelView);
            GLSMMatrices.setProjectionMatrix(projection);
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            int projectionDepth = GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getProjectionMatrix());
            green.use();
            GbufferPrograms.setOverridePhase(WorldRenderingPhase.ENTITIES);
            GLSMHooks.drawCallObserver = observer;
            callbacks.register((view, proj, x, y, z, ticks) -> {
                calls.add(Invocation.capture(pipeline, view, proj, x, y, z, ticks));
                drawWithForeignTarget();
                pipeline.target = assigned;
                green.use();
                drawWithForeignTarget();
                view.zero();
                proj.zero();
                GLSMDepthStencilAlpha.glDepthMask(false);
                GLSMRasterizer.enableCull();
                GLSMMatrices.setModelViewMatrix(view);
                GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
                GLSMMatrices.glPushMatrix();
                GLSMMatrices.setProjectionMatrix(proj);
                GbufferPrograms.setOverridePhase(WorldRenderingPhase.SKY);
                throw new IllegalStateException("test renderer failed after drawing");
            });
            callbacks.register((view, proj, x, y, z, ticks) ->
                calls.add(Invocation.capture(pipeline, view, proj, x, y, z, ticks)));

            callbacks.render(pipeline, 0, SIZE, modelView, projection, 11.5, -3.25, 7.75, 0.375f);

            var expected = new Invocation(new Matrix4f().translation(1, 2, 3), new Matrix4f().scaling(2, 3, 4),
                11.5, -3.25, 7.75, 0.375f, WorldRenderingPhase.TERRAIN_CUTOUT, null, false, true,
                terrain.getId(), red.getProgramId());
            assertEquals(List.of(expected, expected), calls);
            assertSame(WorldRenderingPhase.TERRAIN_SOLID, pipeline.getPhase());
            assertSame(WorldRenderingPhase.ENTITIES, GbufferPrograms.getOverridePhase());
            assertSame(observer, GLSMHooks.drawCallObserver);
            assertEquals(2, draws.get());
            assertEquals(depth, GLSMAttribStack.getAttribDepth());
            assertEquals(projectionDepth, GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getProjectionMatrix()));
            assertEquals(GL11.GL_MODELVIEW, GLSMMatrices.getMatrixMode().getMode());
            assertEquals(modelView, new Matrix4f(GLSMMatrices.getModelViewMatrix()));
            assertEquals(projection, new Matrix4f(GLSMMatrices.getProjectionMatrix()));
            assertTrue(GL11.glIsEnabled(GL11.GL_CULL_FACE));
            assertTrue(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
            assertEquals(green.getProgramId(), GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
            assertEquals(0, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(0, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(WINDOW_WIDTH, GLSMRasterizer.getViewportState().width);
            assertEquals(WINDOW_HEIGHT, GLSMRasterizer.getViewportState().height);
            assertPixel(terrain, 255, 0);
            assertPixel(assigned, 0, 255);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMHooks.drawCallObserver = previousObserver;
            GbufferPrograms.setOverridePhase(previousOverride);
            Program.unbind();
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            red.destroy();
            green.destroy();
            terrain.destroy();
            assigned.destroy();
            targets.destroy();
        }
    }

    private static Program program(String name, String color) {
        String fragment = "#version 330 core\nout vec4 color; void main() { color = vec4(" + color + "); }";
        return ProgramBuilder.begin(name, VERTEX, null, fragment, IntSets.EMPTY_SET).build();
    }

    private static void attach(GlFramebuffer framebuffer, int texture) {
        framebuffer.addColorAttachment(0, texture);
        framebuffer.drawBuffers(new int[]{0});
        assertTrue(framebuffer.isComplete());
        GL11.glClearColor(0, 0, 0, 1);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
    }

    private static void drawWithForeignTarget() {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GLSMRasterizer.glViewport(0, 0, 1, 1);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
    }

    private static void assertPixel(GlFramebuffer framebuffer, int red, int green) {
        framebuffer.bindAsReadBuffer();
        var pixel = BufferUtils.createByteBuffer(4);
        GL11.glReadPixels(SIZE / 2, SIZE / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        assertEquals(red, Byte.toUnsignedInt(pixel.get(0)));
        assertEquals(green, Byte.toUnsignedInt(pixel.get(1)));
    }

    private record Invocation(Matrix4f view, Matrix4f projection, double x, double y, double z, float ticks,
                              WorldRenderingPhase phase, WorldRenderingPhase override, boolean cull, boolean depthWrite,
                              int target, int program) {
        static Invocation capture(ShadowPipeline pipeline, Matrix4f view, Matrix4f projection,
                                  double x, double y, double z, float ticks) {
            return new Invocation(new Matrix4f(view), new Matrix4f(projection), x, y, z, ticks, pipeline.getPhase(),
                GbufferPrograms.getOverridePhase(), GL11.glIsEnabled(GL11.GL_CULL_FACE),
                GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK), GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING),
                GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
        }
    }

    private static final class ShadowPipeline extends FixedFunctionWorldRenderingPipeline {
        private final GlFramebuffer terrain;
        private final Program program;
        private GlFramebuffer target;
        private WorldRenderingPhase phase = WorldRenderingPhase.TERRAIN_SOLID;

        private ShadowPipeline(GlFramebuffer terrain, Program program) {
            this.terrain = terrain;
            this.program = program;
        }

        @Override
        public WorldRenderingPhase getPhase() {
            return phase;
        }

        @Override
        public void setPhase(WorldRenderingPhase phase) {
            this.phase = phase;
        }

        @Override
        public void restoreActivePass() {
            target = terrain;
            terrain.bind();
            program.use();
        }

        @Override
        public int getShadowDrawFramebuffer(int depthTarget) {
            return target.getId();
        }
    }
}
