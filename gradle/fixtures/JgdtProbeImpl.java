package actinium.probe;

import com.dhj.actinium.debug.DebugEntrypoint;
import com.gtnewhorizons.angelica.debugger.jfr.JvmRecording;
import com.gtnewhorizons.angelica.debugger.tools.JgdtBootstrap;
import com.gtnewhorizons.angelica.debugger.tools.ProfilerTool;
import com.gtnewhorizons.angelica.debugger.tools.ProfilerTools;
import com.gtnewhorizons.angelica.debugger.tools.ProfilerToolsImpl;
import com.gtnewhorizons.angelica.debugger.tools.ToolStatus;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.JarURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.time.Duration;
import java.util.Set;
import jdk.jfr.consumer.RecordingFile;
import net.morphismmc.jgdt.profiler.Profiler;
import net.morphismmc.jgdt.tracy.Tracy;
import net.morphismmc.jgdt.aftermath.Aftermath;
import net.morphismmc.jgdt.itt.Itt;
import net.morphismmc.jgdt.jfr.Jfr;
import net.morphismmc.jgdt.nvtx.Nvtx;
import net.morphismmc.jgdt.pix.Pix;
import net.morphismmc.jgdt.renderdoc.RenderDoc;
import net.morphismmc.jgdt.signpost.Signpost;
import net.coderbot.iris.debug.flight.GlFlightRecordingImpl;
import net.coderbot.iris.debug.flight.GlFlightRecordingReader;
import net.coderbot.iris.debug.flight.GlFlightEventKind;

/** Exercises selected JGDT native output and actual JFR events from the installed artifact. */
public final class JgdtProbeImpl implements Runnable {
    @Override
    public void run() {
        DebugEntrypoint.initializeEarly();
        JgdtBootstrap.initialize();
        var artifact = artifactLocation(DebugEntrypoint.class);
        verifyFlightRecording();
        for (Class<?> module : List.of(Profiler.class, Tracy.class, Itt.class, Jfr.class,
            Nvtx.class, Pix.class, RenderDoc.class, Signpost.class, Aftermath.class)) {
            if (!artifact.equals(artifactLocation(module))) {
                throw new AssertionError("JGDT module loaded outside the DEBUG artifact: " + module.getName()
                    + " expected=" + artifact + " actual=" + module.getProtectionDomain().getCodeSource().getLocation());
            }
        }
        try (ProfilerTools tools = new ProfilerToolsImpl(); JvmRecording recording = JvmRecording.create()) {
            if (tools.status().values().stream().anyMatch(status -> status.state() != ToolStatus.State.DISABLED)) {
                throw new AssertionError("Diagnostic output enabled by default");
            }
            tools.configure(Set.of(ProfilerTool.TRACY, ProfilerTool.JFR), false);
            if (tools.status().get(ProfilerTool.TRACY).state() != ToolStatus.State.ACTIVE) {
                throw new AssertionError("Packaged Tracy native failed: " + tools.status());
            }
            if (tools.status().get(ProfilerTool.JFR).state() != ToolStatus.State.ACTIVE) {
                throw new AssertionError("Packaged JFR provider failed: " + tools.status());
            }
            recording.start(16 * 1024 * 1024, Duration.ofSeconds(30));
            try (var scope = Profiler.zone("artifact.frame")) {
                Profiler.plot("artifact.bytes", 2048L);
            }
            Path output = Files.createTempFile("actinium-probe-", ".jfr");
            try {
                recording.stop(output);
                var events = RecordingFile.readAllEvents(output);
                if (events.stream().noneMatch(event -> event.getEventType().getName().equals("jgdt.Zone")
                    && event.getString("name").equals("artifact.frame"))) {
                    throw new AssertionError("Packaged JGDT JFR zone missing");
                }
                if (events.stream().noneMatch(event -> event.getEventType().getName().equals("jgdt.PlotLong")
                    && event.getLong("value") == 2048L)) {
                    throw new AssertionError("Packaged JGDT JFR metric missing");
                }
            } finally {
                Files.deleteIfExists(output);
            }
            System.out.println("JGDT artifact probe passed: java=" + Runtime.version().feature()
                + " tracyFfm=" + Tracy.isFfmActive());
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static void verifyFlightRecording() {
        try {
            Path directory = Files.createTempDirectory("actinium-flight-probe-");
            var recording = new GlFlightRecordingImpl(() -> true, directory);
            try {
                recording.beginFrame(73);
                recording.endFrame();
            } finally {
                recording.closeNormally();
            }
            try (var files = Files.list(directory)) {
                var captures = files.toList();
                if (captures.size() != 1) throw new AssertionError("Expected one flight recording");
                var timeline = GlFlightRecordingReader.read(captures.getFirst());
                long pid = ProcessHandle.current().pid();
                if (!timeline.cleanClose() || timeline.processId() != pid) {
                    throw new AssertionError("Invalid flight recording header");
                }
                var lifecycle = timeline.events().stream()
                    .filter(event -> event.kind() == GlFlightEventKind.LIFECYCLE).toList();
                if (lifecycle.size() != 2 || lifecycle.stream().anyMatch(event -> event.argument0() != pid)) {
                    throw new AssertionError("Invalid flight recording lifecycle process IDs");
                }
                Files.delete(captures.getFirst());
            }
            Files.delete(directory);
            System.out.println("Flight recording artifact probe passed");
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static URL artifactLocation(Class<?> type) {
        URL source = type.getProtectionDomain().getCodeSource().getLocation();
        try {
            return source.getProtocol().equals("jar")
                ? ((JarURLConnection) source.openConnection()).getJarFileURL() : source;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
