package net.coderbot.iris.gui;

import com.google.common.collect.ImmutableList;
import net.coderbot.iris.gl.shader.ShaderCompileException;
import net.coderbot.iris.gui.screen.ShaderLoadFailedScreen;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.include.IncludeGraph;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.util.text.event.ClickEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShaderLoadFailureTest {
    @AfterEach
    void clearFailure() {
        ShaderLoadFailure.clear();
    }

    @Test
    void unresolvedIncludeShowsTheReferringStageAndOriginalDiagnostic(@TempDir Path shaders) throws IOException {
        Files.writeString(shaders.resolve("final.fsh"), "#version 120\n#include \"missing.glsl\"\n");
        var graph = new IncludeGraph(shaders, ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/final.fsh")));
        var diagnostic = graph.getFailures().get(AbsolutePackPath.fromAbsolutePath("/missing.glsl"));

        IOException error = assertThrows(IOException.class, () -> new ShaderPack(shaders, List.of()));
        var failure = ShaderLoadFailure.of("broken.zip", error);
        assertEquals("/final.fsh", failure.file());
        assertEquals(diagnostic.toString(), failure.reason().getUnformattedText());
    }

    @Test
    void terrainStageAndVerbatimDriverLogSurviveTheProgramWrapper() {
        String log = "  0:7: undeclared identifier\r\n\t0:8: unknown type\n";
        var compile = new ShaderCompileException("gbuffers_terrain.fsh", log);
        var error = new ShaderCompileException("gbuffers_terrain", compile);
        var failure = ShaderLoadFailure.of("测试 pack.zip", new RuntimeException("Could not build terrain", error));

        assertEquals("测试 pack.zip", failure.pack());
        assertEquals("gbuffers_terrain.fsh", failure.file());
        assertEquals(log, failure.reason().getUnformattedText());
    }

    @Test
    void asynchronousTransformIdentifiesTheProgramAndShowsTheOriginalParserError() {
        var cause = new IllegalArgumentException("line 4:2: unexpected token");
        var error = new CompletionException(new ShaderCompileException("composite1", cause));
        var failure = ShaderLoadFailure.of("test", error);

        assertEquals("composite1", failure.file());
        assertEquals(cause.getMessage(), failure.reason().getUnformattedText());
    }

    @Test
    void selectionRollbackKeepsTheAttemptedPackAndOriginalLinkError() {
        var failed = new ShaderCompileException("gbuffers_water", "varying v_Foo not written");
        ShaderLoadFailure.report(ShaderLoadFailure.of("water.zip", failed));
        var pending = new HashMap<>(Map.of("WATER", "2"));
        var selection = new ShaderLoadFailure.Selection("water.zip", true, pending, false);
        var captured = ShaderLoadFailure.forSelection(selection, new IOException("Failed to load"));
        pending.clear();
        ShaderLoadFailure.clear();
        ShaderLoadFailure.report(captured);

        assertEquals("water.zip", captured.pack());
        assertEquals("gbuffers_water", captured.file());
        assertEquals(failed.getLog(), captured.reason().getUnformattedText());
        assertEquals(Map.of("WATER", "2"), captured.selection().options());
        assertTrue(ShaderLoadFailure.requestScreen());
    }

    @Test
    void aDifferentPackCannotInheritThePreviousDiagnostic() {
        ShaderLoadFailure.report("old.zip", "iris.shaders.loadFailed.missing");
        var selection = new ShaderLoadFailure.Selection("new.zip", true, Map.of(), false);
        var failure = ShaderLoadFailure.forSelection(selection, new IOException("Access denied"));
        assertEquals("new.zip", failure.pack());
        assertEquals("Access denied", failure.reason().getUnformattedText());
    }

    @Test
    void openingAnErrorConsumesOneNotificationAndRecoveryCancelsPendingDetails() {
        GuiScreen parent = new GuiScreen() {};
        ShaderLoadFailure.report("pack.zip", "iris.shaders.loadFailed.missing");
        assertInstanceOf(ShaderLoadFailedScreen.class, ShaderLoadFailure.screenOver(parent));
        assertSame(parent, ShaderLoadFailure.screenOver(parent));
        assertTrue(ShaderLoadFailure.requestScreen());
        assertInstanceOf(ShaderLoadFailedScreen.class, ShaderLoadFailure.screenOver(null));
        assertTrue(ShaderLoadFailure.requestScreen());
        ShaderLoadFailure.resolved();
        assertFalse(ShaderLoadFailure.requestScreen());
        assertSame(parent, ShaderLoadFailure.screenOver(parent));
    }

    @Test
    void startupMessagesKeepPackNamesAndOfferDetailsOnceThePlayerJoins() {
        var messages = new ArrayList<ITextComponent>();
        ShaderLoadFailure.reportMissingFeatures("测试.zip", List.of("Custom_Fog", "Colored Lights"));
        ShaderLoadFailure.report(ShaderLoadFailure.of("测试.zip", new ShaderCompileException("final.fsh", "error")));
        ShaderLoadFailure.sendPendingMessages(messages::add);
        ShaderLoadFailure.sendPendingMessages(messages::add);

        assertEquals(2, messages.size());
        var line = assertInstanceOf(TextComponentTranslation.class, messages.getFirst());
        assertEquals("测试.zip", line.getFormatArgs()[0]);
        var file = assertInstanceOf(TextComponentTranslation.class, line.getFormatArgs()[1]);
        assertArrayEquals(new Object[]{"final.fsh"}, file.getFormatArgs());
        var click = line.getSiblings().getLast().getStyle().getClickEvent();
        assertEquals(ClickEvent.Action.RUN_COMMAND, click.getAction());
        assertEquals("/actinium shaders error", click.getValue());
        var warning = assertInstanceOf(TextComponentTranslation.class, messages.getLast());
        assertArrayEquals(new Object[]{"测试.zip", "Custom_Fog, Colored Lights"}, warning.getFormatArgs());
        assertTrue(ShaderLoadFailure.requestScreen());
    }

    @Test
    void switchingPacksBeforeJoiningCancelsPendingWarningsAndErrors() {
        ShaderLoadFailure.reportMissingFeatures("old.zip", List.of("Custom_Fog"));
        ShaderLoadFailure.report("old.zip", "iris.shaders.loadFailed.corrupt");
        ShaderLoadFailure.clear();
        var messages = new ArrayList<ITextComponent>();
        ShaderLoadFailure.sendPendingMessages(messages::add);
        assertTrue(messages.isEmpty());
        assertFalse(ShaderLoadFailure.requestScreen());
    }

    @Test
    void unnamedErrorsUseTheCauseTypeWhenTheMessageIsBlank() {
        var cause = new IOException("   ");
        var failure = ShaderLoadFailure.of("pack.zip", new RuntimeException("wrapper", cause));
        assertNull(failure.file());
        assertEquals(IOException.class.getName(), failure.reason().getUnformattedText());
    }
}
