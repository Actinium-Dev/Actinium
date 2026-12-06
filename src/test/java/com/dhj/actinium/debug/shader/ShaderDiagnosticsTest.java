package com.dhj.actinium.debug.shader;

import com.gtnewhorizons.angelica.debugger.shader.DiagnosticOutput;
import com.gtnewhorizons.angelica.debugger.shader.PbrDiagnosticsImpl;
import com.gtnewhorizons.angelica.debugger.shader.ShaderDiagnosticsImpl;
import com.gtnewhorizons.angelica.glsm.debug.PbrDiagnostics;
import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics;
import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics.BlockIds;
import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics.Color;
import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics.MetadataSample;
import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics.Position;
import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics.RenderState;
import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics.ResolvedIds;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import net.coderbot.iris.debug.PBRDebug;
import net.coderbot.iris.debug.ShaderRegressionDebug;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.message.ParameterizedMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class ShaderDiagnosticsTest {
    private final AtomicBoolean enabled = new AtomicBoolean(true);
    private final Output output = new Output();
    private final ShaderDiagnostics shader = new ShaderDiagnosticsImpl(enabled::get, output);
    private final PbrDiagnostics pbr = new PbrDiagnosticsImpl(enabled::get, output);
    private final Color color = new Color(0, 0, 0, 0);
    private final RenderState state = new RenderState("ENTITIES", 12, -1);

    @Test
    void repeatedEventsAreAllEmittedAndDisabledEventsDoNotAdvanceCounters() {
        for (int i = 0; i < 1200; i++) shader.entityColor("draw", "entity", color, 0, 0, state);
        assertEquals(1200, output.events.size());
        for (int i = 0; i < output.events.size(); i++) assertEquals((long) i + 1, output.events.get(i).arguments()[2]);
        enabled.set(false);
        shader.entityColor("draw", "entity", color, 0, 0, state);
        assertEquals(1200, output.events.size());
        enabled.set(true);
        shader.entityColor("draw", "entity", color, 0, 0, state);
        assertEquals(1201L, output.events.getLast().arguments()[2]);
    }

    @Test
    void countKeysPreserveFieldBoundaries() {
        shader.entityColor("before:render", "entity", color, 0, 0, state);
        shader.entityColor("before", "render:entity", color, 0, 0, state);
        assertEquals(1L, output.events.getFirst().arguments()[2]);
        assertEquals(1L, output.events.getLast().arguments()[2]);
    }

    @Test
    void workerEventsKeepDistinctCountsUnderConcurrentRendering() throws InterruptedException {
        Thread first = new Thread(() -> {
            for (int i = 0; i < 100; i++) shader.entityColor("draw", "entity", color, 0, 0, state);
        });
        Thread second = new Thread(() -> {
            for (int i = 0; i < 100; i++) shader.entityColor("draw", "entity", color, 0, 0, state);
        });
        first.start();
        second.start();
        first.join();
        second.join();
        var counts = output.events.stream().map(event -> (Long) event.arguments()[2]).sorted().toList();
        assertEquals(200, counts.size());
        for (int i = 0; i < counts.size(); i++) assertEquals(i + 1L, counts.get(i));
    }

    @Test
    void itemCountersSeparateTintedAndUntintedStates() {
        shader.itemState("held", "one", color, state);
        shader.itemState("held", "two", new Color(1, 0, 0, 1), state);
        shader.itemState("held", "three", color, state);
        assertEquals(List.of(1L, 1L, 2L), output.events.stream().map(event -> event.arguments()[2]).toList());
        assertTrue(output.events.getLast().formatted().contains("renderedEntity=12 renderedItem=-1"));
    }

    @Test
    void phaseTerrainAndMetadataRetainAllDiagnosticFields() {
        shader.entityPhase("after", "mob", "<none>", "NONE", false, state);
        assertTrue(output.events.getLast().formatted().contains("previousPhase=NONE beganEntityPhase=false currentPhase=ENTITIES"));
        Position position = new Position(4, 5, 6);
        shader.terrainState("quad", "stone", position, "SOLID", new BlockIds(2, 3, 7, 8), (short) 9, (byte) 10);
        assertTrue(output.events.getLast().formatted().contains("pos=[4,5,6] layer=SOLID metadata=2 shaderMetadata=3 vanillaBlockId=7 shaderBlockId=8 renderType=9 lightValue=10"));
        shader.terrainIdResolution("stone", position, 2, 3, new ResolvedIds(11, 12, 13, 14));
        assertTrue(output.events.getLast().formatted().contains("providerId=11 actualStateId=12 nbtId=13 resolvedId=14"));
        shader.blockMetaMap("mapping", "stone", true, List.of(new MetadataSample(3, 8, 9), new MetadataSample(1, 4, 5)));
        assertTrue(output.events.getLast().formatted().contains("samples=[3->8/9, 1->4/5]"));
    }

    @Test
    void pbrLifecyclePreservesSeverityDetailsAndOriginalFailure() {
        pbr.spriteLoaded("NORMAL", "test:normal", 16, 32, 2, -1);
        assertTrue(output.events.getLast().formatted().contains("size=16x32 frames=2 metadata=none"));
        pbr.spriteLoaded("NORMAL", "test:animated", 16, 16, 3, 7);
        assertTrue(output.events.getLast().formatted().contains("metadata=7"));
        pbr.textureLoaded("SPECULAR", "test:specular");
        pbr.textureLoaded("SPECULAR", "test:specular");
        assertEquals(output.events.get(2).formatted(), output.events.get(3).formatted());
        pbr.spriteMissing("NORMAL", "test:missing", "FileNotFoundException");
        assertEquals(Level.DEBUG, output.events.getLast().level());
        RuntimeException failure = new IllegalStateException("decode failed");
        pbr.spriteFailed("NORMAL", "test:broken", failure);
        assertEquals(Level.WARN, output.events.getLast().level());
        assertSame(failure, output.events.getLast().failure());
        pbr.atlasUploaded("NORMAL", "test:atlas", 1024, 512, 4, 25, 3);
        assertTrue(output.events.getLast().formatted().contains("size=1024x512 mipLevel=4 sprites=25 animatedSprites=3"));
        pbr.atlasClosed("NORMAL", "test:atlas");
        assertTrue(output.events.getLast().formatted().contains("pbr-atlas-closed"));
        enabled.set(false);
        pbr.textureLoaded("NORMAL", "test:off");
        assertEquals(8, output.events.size());
    }

    @Test
    void disabledBridgesSkipAllGameStateExtraction() {
        enabled.set(false);
        PBRDebug.install(pbr);
        ShaderRegressionDebug.install(shader);
        PBRDebug.spriteLoaded(null, null, null);
        PBRDebug.textureLoaded(null, null);
        PBRDebug.spriteMissing(null, null, null);
        PBRDebug.spriteFailed(null, null, null);
        PBRDebug.atlasUploaded(null, 0, 0, 0, 0, 0);
        PBRDebug.atlasClosed(null);
        ShaderRegressionDebug.logEntityColor(null, null, 0, 0, 0, 0);
        ShaderRegressionDebug.logEntityPhase(null, null, null, null, false);
        ShaderRegressionDebug.logItemState(null, null);
        ShaderRegressionDebug.logTerrainState(null, null, null, null, 0, 0, 0, 0, (short) 0, (byte) 0);
        ShaderRegressionDebug.logTerrainIdResolution(null, null, 0, 0, 0, 0, 0, 0);
        ShaderRegressionDebug.logBlockMetaMap(null, null);
        assertTrue(output.events.isEmpty());
        assertFalse(ShaderRegressionDebug.isEnabled());
    }

    private record Event(Level level, String message, Throwable failure, Object[] arguments) {
        String formatted() { return new ParameterizedMessage(message, arguments).getFormattedMessage(); }
    }

    private static final class Output implements DiagnosticOutput {
        final List<Event> events = new ArrayList<>();
        @Override
        public synchronized void log(Level level, String message, Throwable failure, Object... arguments) {
            events.add(new Event(level, message, failure, arguments.clone()));
        }
    }
}
