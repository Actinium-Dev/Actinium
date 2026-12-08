package actinium.probe;

import com.dhj.actinium.debug.DebugEntrypoint;
import com.gtnewhorizons.angelica.debugger.gpu.GpuTimeline;
import com.gtnewhorizons.angelica.debugger.gpu.TracyGpuTimelineImpl;
import com.gtnewhorizons.angelica.glsm.profiling.GpuStage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import net.morphismmc.jgdt.tracy.Tracy;

/** Connects the official capture tool to the packaged GPU timeline across capture sessions. */
public final class TracyCaptureProbe implements Runnable {
    private final GpuTimeline timeline = new TracyGpuTimelineImpl(() -> true);
    private final Map<GpuTimeline.Zone, Long> starts = new IdentityHashMap<>();
    private GpuTimeline.Zone awaitingResult;
    private GpuTimeline.Zone awaitingEnd;
    private long previousConnection;

    @Override
    public void run() {
        DebugEntrypoint.initializeEarly();
        if (!Tracy.isAvailable()) throw new AssertionError("Tracy native unavailable");
        if (Tracy.connectionId() != 0) throw new AssertionError("Capture already connected");
        if (begin() != null) throw new AssertionError("GPU zone created before a capture connected");
        try {
            capture(1);
            capture(2);
            timeline.retire(1);
            System.out.println("Tracy capture probe passed: java=" + Runtime.version().feature()
                + " ffm=" + Tracy.isFfmActive());
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Tracy capture interrupted", failure);
        }
    }

    private void capture(int index) throws IOException, InterruptedException {
        Path output = Path.of("capture-" + index + ".tracy").toAbsolutePath();
        Process process = new ProcessBuilder(System.getProperty("actinium.probe.tracyCapture"),
            "-a", "127.0.0.1", "-p", System.getenv("TRACY_PORT"), "-s", "2", "-f", "-o", output.toString())
            .redirectErrorStream(true).redirectOutput(Path.of("capture-" + index + ".log").toFile()).start();
        try {
            await(() -> Tracy.connectionId() != 0, process);
            long connection = Tracy.connectionId();
            if (connection == previousConnection) throw new AssertionError("Capture identity reused");
            previousConnection = connection;

            GpuTimeline.Zone current = begin();
            if (current == null) throw new AssertionError("Connected GPU zone missing");
            if (awaitingEnd != null) {
                awaitingEnd.end();
                awaitingEnd.complete(System.nanoTime(), System.nanoTime());
                awaitingResult.complete(System.nanoTime(), System.nanoTime());
            }
            finish(begin());
            finish(current);

            long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(350);
            while (System.nanoTime() < until) {
                try (var scope = Tracy.zone("capture.frame")) {
                    GpuTimeline.Zone outer = begin();
                    GpuTimeline.Zone inner = begin();
                    finish(inner);
                    finish(outer);
                    Tracy.plot("capture.index", index);
                }
                Tracy.frameMark();
                Thread.sleep(5);
            }
            awaitingResult = begin();
            awaitingResult.end();
            awaitingEnd = begin();
            if (!process.waitFor(15, TimeUnit.SECONDS)) throw new AssertionError("Capture timed out");
            if (process.exitValue() != 0) {
                throw new AssertionError("Capture exited with " + Integer.toHexString(process.exitValue())
                    + ": " + Files.readString(Path.of("capture-" + index + ".log")));
            }
            await(() -> Tracy.connectionId() == 0, null);
            if (Files.size(output) == 0) throw new AssertionError("Capture file empty");
            verifyGpuEvents(output, index);
            if (begin() != null) throw new AssertionError("GPU zone created while disconnected");
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
        }
    }

    private GpuTimeline.Zone begin() {
        GpuTimeline.Zone zone = timeline.begin(1, GpuStage.FRAME_RENDER, System::nanoTime);
        if (zone != null) starts.put(zone, System.nanoTime());
        return zone;
    }

    private void finish(GpuTimeline.Zone zone) {
        if (zone == null) throw new AssertionError("GPU zone missing");
        long start = starts.remove(zone);
        zone.end();
        zone.complete(start, System.nanoTime());
    }

    private static void verifyGpuEvents(Path capture, int index) throws IOException, InterruptedException {
        Path csv = Path.of("gpu-" + index + ".csv");
        Process exporter = new ProcessBuilder(System.getProperty("actinium.probe.tracyCsvExport"),
            "-g", capture.toString()).redirectOutput(csv.toFile())
            .redirectError(Path.of("gpu-" + index + ".log").toFile()).start();
        try {
            if (!exporter.waitFor(10, TimeUnit.SECONDS) || exporter.exitValue() != 0) {
                throw new AssertionError("GPU trace export failed");
            }
            boolean timedZone = Files.readAllLines(csv).stream().skip(1).map(line -> line.split(","))
                .anyMatch(fields -> fields.length == 4 && fields[0].equals("FRAME_RENDER")
                    && Long.parseLong(fields[3]) > 0);
            if (!timedZone) throw new AssertionError("Capture contains no completed GPU zones");
        } finally {
            if (exporter.isAlive()) {
                exporter.destroyForcibly();
                exporter.waitFor(5, TimeUnit.SECONDS);
            }
        }
    }

    private static void await(BooleanSupplier ready, Process process) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!ready.getAsBoolean()) {
            if (System.nanoTime() >= deadline || (process != null && !process.isAlive())) {
                throw new AssertionError("Capture connection did not reach expected state");
            }
            Thread.sleep(5);
        }
    }
}
