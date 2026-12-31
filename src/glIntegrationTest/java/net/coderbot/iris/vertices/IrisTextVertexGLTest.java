package net.coderbot.iris.vertices;

import com.dhj.actinium.render.VanillaVertexBufferRenderer;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.api.v0.IrisApi;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

import static org.junit.jupiter.api.Assertions.assertEquals;

class IrisTextVertexGLTest extends GLStateManagerIntegrationFixture.WithDisplay {
    @Test
    void glyphFormatFeedsIdsMidTextureAndSignedTangentToTheGpu() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("IrisTextVertexGLTest");
        GLStateManager.bindDisplayContext(this, context);
        GLStateManager.recreateDefaultVertexArray();
        var sink = IrisApi.getInstance().createTextVertexSink(1, BufferUtils::createByteBuffer);
        var state = CapturedRenderingState.INSTANCE;
        state.pushCurrentEntityAndItem();
        try {
            state.setCurrentEntityAndItem(27, 42);
            sink.quad(-1, -1, 1, 1, 0, -1, 0.25f, 0, 0.75f, 0.5f, 0);
        } finally {
            state.popCurrentEntityAndItem();
        }
        var program = ProgramBuilder.begin("glyph", """
            #version 330 core
            layout(location = 0) in vec3 position;
            layout(location = 12) in vec2 midUV;
            layout(location = 13) in vec4 tangent;
            layout(location = 15) in vec4 ids;
            out vec4 data;
            void main() {
                gl_Position = vec4(position, 1.0);
                data = vec4(ids.xz * 65535.0 / 255.0, midUV.x * tangent.x, 1.0);
            }
            """, null, """
            #version 330 core
            in vec4 data;
            out vec4 color;
            void main() { color = data; }
            """, IntSets.EMPTY_SET).build();
        int vbo = GLSMBuffers.glGenBuffers();
        int vao = 0;
        int previous = GLStateManager.getBoundVAO();
        try {
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
            GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, sink.getUnderlyingByteBuffer().flip(), GL15.GL_STATIC_DRAW);
            vao = VanillaVertexBufferRenderer.createStreamingVertexArray(sink.getUnderlyingVertexFormat(), vbo);
            GLSMVertexInput.glBindVertexArray(vao);
            program.use();
            GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
            GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4);
            var pixel = BufferUtils.createByteBuffer(4);
            GL11.glReadPixels(WINDOW_WIDTH / 2, WINDOW_HEIGHT / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            assertEquals(27, Byte.toUnsignedInt(pixel.get(0)));
            assertEquals(42, Byte.toUnsignedInt(pixel.get(1)));
            assertEquals(128, Byte.toUnsignedInt(pixel.get(2)), 1);
            assertEquals(255, Byte.toUnsignedInt(pixel.get(3)));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            Program.unbind();
            GLSMVertexInput.glBindVertexArray(previous);
            if (vao != 0) GLSMVertexInput.glDeleteVertexArrays(vao);
            GLSMBuffers.glDeleteBuffers(vbo);
            program.destroy();
        }
    }
}
