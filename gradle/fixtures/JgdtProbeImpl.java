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
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Set;
import jdk.jfr.consumer.RecordingFile;
import net.morphismmc.jgdt.profiler.Profiler;
import net.morphismmc.jgdt.tracy.Tracy;

/** Exercises selected JGDT native output and actual JFR events from the installed artifact. */
public final class JgdtProbeImpl implements Runnable {
    @Override
    public void run() {
        DebugEntrypoint.initializeEarly();
        JgdtBootstrap.initialize();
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
}
