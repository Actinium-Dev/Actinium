package com.dhj.actinium.debug.gl;

import com.gtnewhorizons.angelica.debugger.gl.GlStateAccess;
import com.gtnewhorizons.angelica.debugger.gl.RenderStateDiagnosticsImpl;
import com.gtnewhorizons.angelica.debugger.shader.DiagnosticOutput;
import com.gtnewhorizons.angelica.glsm.debug.RenderStateDiagnostics;
import com.gtnewhorizons.angelica.glsm.debug.RenderStateDiagnostics.MainFramebuffer;
import com.gtnewhorizons.angelica.glsm.debug.RenderStateDiagnostics.TargetPair;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.message.ParameterizedMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class RenderStateDiagnosticsTest {
    private final AtomicBoolean enabled = new AtomicBoolean(true);
    private final Access gl = new Access();
    private final Output output = new Output();
    private int framebufferReads;
    private final RenderStateDiagnostics diagnostics = new RenderStateDiagnosticsImpl(gl, enabled::get, () -> {
        framebufferReads++;
        return new MainFramebuffer(41, 42, 800, 600, 1600, 1200);
    }, output);

    @Test
    void disabledDiagnosticsSkipQueriesSnapshotsAndInputDecoding() {
        enabled.set(false);
        diagnostics.check("disabled");
        diagnostics.logMinecraftGlError("disabled", GL11.GL_INVALID_OPERATION);
        diagnostics.logTerrainMidTexSample(1, 0, 0, 0, 0, 0, null, null);
        diagnostics.logCeleritasProgram("disabled", 1, null);
        diagnostics.logSamplerIntercept(1, "disabled", 0, false, (String[]) null);
        diagnostics.logCeleritasTerrainState("disabled", 1, false, 0);
        diagnostics.logFullscreenPassState("disabled", "source", 1, null, null, null, false, false);
        diagnostics.logWorldPassState("disabled", "phase", "subject");
        assertEquals(0, gl.calls);
        assertEquals(0, framebufferReads);
        assertTrue(output.events.isEmpty());
    }

    @Test
    void repeatedSamplerAndMaterialEventsRemainVisibleAcrossOptionChanges() {
        for (int i = 0; i < 1200; i++) {
            diagnostics.logSamplerInitialization(7, "mode", "tex", 3, 2);
            diagnostics.logTerrainMaterialSample("block", 8, 1, 15, 2, 3, 4, .25f, .75f);
        }
        assertEquals(2400, output.events.size());
        for (int i = 0; i < 1200; i++) {
            assertEquals(i + 1L, output.events.get(i * 2).arguments()[3]);
            assertEquals(i + 1L, output.events.get(i * 2 + 1).arguments()[1]);
        }
        enabled.set(false);
        diagnostics.logSamplerInitialization(7, "mode", "tex", 3, 2);
        enabled.set(true);
        diagnostics.logSamplerInitialization(7, "mode", "tex", 3, 2);
        assertEquals(1201L, output.events.getLast().arguments()[3]);
        assertEquals(0, gl.calls);
    }

    @Test
    void countKeysPreserveStringAndSamplerNameBoundaries() {
        diagnostics.logPipelineInputs("world:opaque", "terrain", "all", false, true, false, false);
        diagnostics.logPipelineInputs("world", "opaque:terrain", "all", false, true, false, false);
        assertEquals(1L, output.events.get(0).arguments()[3]);
        assertEquals(1L, output.events.get(1).arguments()[3]);
        String[] names = {"a", "b"};
        diagnostics.logSamplerIntercept(1, "mode", 0, true, names);
        names[0] = "changed";
        diagnostics.logSamplerIntercept(1, "mode", 0, true, "a,b");
        diagnostics.logSamplerIntercept(1, "mode", 0, true, "a", "b");
        assertEquals(1L, output.events.get(2).arguments()[4]);
        assertEquals(1L, output.events.get(3).arguments()[4]);
        assertEquals(2L, output.events.get(4).arguments()[4]);
    }

    @Test
    void suppliedErrorsRetainStageAndFramebufferWithoutConsumingDriverErrors() {
        diagnostics.logMinecraftGlError("clean", 0);
        assertEquals(0, gl.calls);
        assertEquals(0, framebufferReads);
        diagnostics.markStage("terrain:end");
        for (int i = 0; i < 100; i++) diagnostics.logMinecraftGlError("draw", GL11.GL_INVALID_OPERATION);
        assertEquals(100, output.events.size());
        assertEquals(100, framebufferReads);
        assertEquals(0, gl.errorReads);
        Event event = output.events.getLast();
        assertEquals(Level.ERROR, event.level());
        assertTrue(event.formatted().contains("lastStage=terrain:end"));
        assertTrue(event.formatted().contains("viewport=[3,5,800,600] mainFbo=41 mainTex=42 mainSize=800x600 display=1600x1200"));
    }

    @Test
    void checkpointsConsumeErrorsAndUpdateTheStageForLaterGameErrors() {
        gl.nextError = GL11.GL_INVALID_ENUM;
        diagnostics.check("composite");
        assertEquals(1, gl.errorReads);
        assertTrue(output.events.getFirst().formatted().contains("checkpoint=composite error=" + GL11.GL_INVALID_ENUM));
        diagnostics.check("present");
        assertEquals(2, gl.errorReads);
        assertEquals(1, output.events.size());
        diagnostics.logMinecraftGlError("later", GL11.GL_INVALID_VALUE);
        assertTrue(output.events.getLast().formatted().contains("lastStage=present"));
    }

    @Test
    void repeatedShadowPassAndEntityEventsAreNotTimeFiltered() {
        for (int i = 0; i < 100; i++) {
            diagnostics.logShadowPassState("shadow", true, false, true, true, true, 20, 30, 4);
            diagnostics.logShadowEntityState("shadow", 1, 2, 3, 4, 5, 6, 7, 8, 9, 30);
        }
        assertEquals(200, output.events.size());
        assertTrue(output.events.get(0).formatted().contains("visibleChunks=20 renderedEntities=30 renderedBlockEntities=4"));
        assertTrue(output.events.getLast().formatted().contains("camera=[1.0,2.0,3.0] renderPos=[4.0,5.0,6.0] viewerPos=[7.0,8.0,9.0]"));
    }

    @Test
    void textureUnitIsRestoredWhenBindingQueryFails() {
        int original = gl.activeUnit;
        gl.bindingFailure = new IllegalStateException("binding unavailable");
        assertSame(gl.bindingFailure, assertThrows(IllegalStateException.class,
            () -> diagnostics.logCeleritasTerrainState("terrain", 7, true, .5f)));
        assertEquals(original, gl.activeUnit);
        assertTrue(output.events.isEmpty());
    }

    @Test
    void uniformsAndMatrixValuesAreCopiedAndMissingLocationsAreNotRead() {
        gl.uniformsPresent = true;
        int original = gl.activeUnit;
        diagnostics.logCeleritasTerrainState("terrain", 7, true, .5f);
        assertEquals(original, gl.activeUnit);
        assertTrue(output.events.getLast().formatted().contains("textures[0=100, 1=101, 2=102, 3=103]"));
        assertTrue(output.events.getLast().formatted().contains("[0.250000,1.250000,2.250000,3.250000|"));
        assertTrue(gl.uniformReads > 0);
        gl.uniformsPresent = false;
        gl.uniformReads = 0;
        diagnostics.logCeleritasTerrainState("terrain", 7, false, 0);
        assertEquals(0, gl.uniformReads);
        assertTrue(output.events.getLast().formatted().contains("matrices[tex=missing, lightmap=missing]"));
    }

    @Test
    void fullscreenHistoryDirectionUsesTheCopiedTexturePair() {
        TargetPair history = new TargetPair(91, 92);
        diagnostics.logFullscreenPassState("composite", "source", 7, new int[]{3}, Set.of(3), history, true, false);
        assertTrue(output.events.getLast().formatted().contains("colortex3[main=91, alt=92, sampled=92, written=91]"));
        diagnostics.logFullscreenPassState("composite", "source", 7, new int[]{3}, Set.of(), history, true, false);
        assertTrue(output.events.getLast().formatted().contains("colortex3[main=91, alt=92, sampled=91, written=92]"));
        diagnostics.logFullscreenPassState("composite", "source", 7, new int[]{3}, Set.of(), null, false, false);
        assertTrue(output.events.getLast().formatted().contains("colortex3[main=-1, alt=-1, sampled=-1, written=-1]"));
    }

    private record Event(Level level, String message, Object[] arguments) {
        String formatted() { return new ParameterizedMessage(message, arguments).getFormattedMessage(); }
    }

    private static final class Output implements DiagnosticOutput {
        final List<Event> events = new ArrayList<>();
        @Override
        public void log(Level level, String message, Throwable failure, Object... arguments) {
            events.add(new Event(level, message, arguments.clone()));
        }
    }

    private static final class Access implements GlStateAccess {
        int calls;
        int errorReads;
        int nextError;
        int activeUnit = GL13.GL_TEXTURE0 + 5;
        int uniformReads;
        boolean uniformsPresent;
        RuntimeException bindingFailure;

        @Override
        public int error() {
            calls++;
            errorReads++;
            int result = nextError;
            nextError = 0;
            return result;
        }

        @Override
        public int integer(int parameter) {
            calls++;
            if (parameter == GL13.GL_ACTIVE_TEXTURE) return activeUnit;
            if (parameter == GL11.GL_TEXTURE_BINDING_2D) {
                if (bindingFailure != null) throw bindingFailure;
                return 100 + activeUnit - GL13.GL_TEXTURE0;
            }
            return 17;
        }

        @Override
        public void integers(int parameter, IntBuffer values) {
            calls++;
            assertEquals(GL11.GL_VIEWPORT, parameter);
            values.put(0, 3).put(1, 5).put(2, 800).put(3, 600);
        }

        @Override
        public boolean bool(int parameter) { calls++; return true; }
        @Override
        public void booleans(int parameter, ByteBuffer values) { calls++; }
        @Override
        public boolean enabled(int capability) { calls++; return true; }
        @Override
        public int uniformLocation(int program, String name) { calls++; return uniformsPresent ? 2 : -1; }
        @Override
        public int uniformInt(int program, int location) { calls++; uniformReads++; return 6; }
        @Override
        public float uniformFloat(int program, int location) { calls++; uniformReads++; return .5f; }
        @Override
        public void uniformFloats(int program, int location, FloatBuffer values) {
            calls++;
            uniformReads++;
            for (int i = 0; i < 16; i++) values.put(i, i + .25f);
        }
        @Override
        public void floats(int parameter, FloatBuffer values) {
            calls++;
            for (int i = 0; i < 16; i++) values.put(i, i + .5f);
        }
        @Override
        public int attributeLocation(int program, String name) { calls++; return 2; }
        @Override
        public int framebufferAttachment(int target, int attachment, int parameter) { calls++; return 0; }
        @Override
        public void activeTexture(int texture) { calls++; activeUnit = texture; }
    }
}
