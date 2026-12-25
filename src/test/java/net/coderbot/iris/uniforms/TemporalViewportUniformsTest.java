package net.coderbot.iris.uniforms;

import kroppeb.stareval.function.FunctionReturn;
import net.coderbot.iris.rendertarget.WorldView;
import net.coderbot.iris.rendertarget.WorldViewBridge;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import net.minecraft.client.shader.Framebuffer;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.util.concurrent.atomic.AtomicInteger;

import static net.coderbot.iris.gl.uniform.UniformUpdateFrequency.PER_FRAME;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TemporalViewportUniformsTest {
    @Test
    void nativeFinalRecomputesOnlyViewportExpressionsAndPreservesInputSize() {
        Framebuffer target = mock(Framebuffer.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        WorldView view = mock(WorldView.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(view.framebuffer()).thenReturn(target);
        WorldView previous = WorldViewBridge.setView(view);
        try {
            AtomicInteger ticks = new AtomicInteger();
            var builder = new CustomUniforms.Builder();
            builder.addVariable("float", "widthScale", "viewWidth / actiniumInputWidth", false);
            builder.addVariable("float", "areaScale", "widthScale * viewHeight / actiniumInputHeight", true);
            builder.addVariable("vec2", "offset", "vec2(1.0 / viewWidth, 1.0 / viewHeight)", true);
            CustomUniforms uniforms = builder.build(ViewportUniforms::addViewportUniforms,
                ViewportUniforms::addSceneSizeUniforms, holder -> holder.uniform1i(PER_FRAME, "ticks", ticks::incrementAndGet));
            var jitter = uniforms.retainTemporalJitter("offset");
            target.framebufferWidth = 6;
            target.framebufferHeight = 4;
            uniforms.update();
            assertEquals(1f, read(uniforms, "areaScale"));

            target.framebufferWidth = 12;
            target.framebufferHeight = 9;
            uniforms.refreshViewport();
            assertEquals(6f, read(uniforms, "actiniumInputWidth"));
            assertEquals(4f, read(uniforms, "actiniumInputHeight"));
            assertEquals(12f / 9f, read(uniforms, "aspectRatio"));
            assertEquals(4.5f, read(uniforms, "areaScale"));
            assertEquals(1f / 6f, jitter.x());
            assertEquals(1f / 4f, jitter.y());
            assertEquals(1, ticks.get());

            uniforms.update();
            assertEquals(1f, read(uniforms, "areaScale"));
            assertEquals(1f / 12f, jitter.x());
            assertEquals(2, ticks.get());
        } finally {
            WorldViewBridge.setView(previous);
        }
    }

    private static float read(CustomUniforms uniforms, String name) {
        FunctionReturn result = new FunctionReturn();
        uniforms.getVariable(name).evaluateTo(uniforms, result);
        return result.floatReturn;
    }
}
