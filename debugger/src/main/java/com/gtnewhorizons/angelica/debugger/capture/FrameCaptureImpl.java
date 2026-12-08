package com.gtnewhorizons.angelica.debugger.capture;

import com.gtnewhorizons.angelica.debugger.tools.ToolStatus;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.LongSupplier;
import net.morphismmc.jgdt.renderdoc.RenderDoc;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Uses JGDT for RenderDoc loading, capture triggering and result discovery. */
public final class FrameCaptureImpl implements FrameCapture {
    private static final Logger LOGGER = LogManager.getLogger("Actinium RenderDoc");
    private final Path directory;
    private final Function<String, RenderDoc> loader;
    private final BooleanSupplier enableLayer;
    private final LongSupplier clock;
    private RenderDoc tool;
    private ToolStatus status = new ToolStatus(ToolStatus.State.DISABLED, "");
    private boolean initialized, closed, requested, waiting;
    private int seen;
    private long issued;
    private Path latest;

    public FrameCaptureImpl(Path directory) {
        this(directory, path -> path.isBlank() ? RenderDoc.load() : RenderDoc.load(Path.of(path)),
            RenderDoc::enableVulkanImplicitLayer, System::nanoTime);
    }

    public FrameCaptureImpl(Path directory, Function<String, RenderDoc> loader,
                            BooleanSupplier enableLayer, LongSupplier clock) {
        this.directory = directory;
        this.loader = loader;
        this.enableLayer = enableLayer;
        this.clock = clock;
    }

    @Override
    public synchronized void initialize(boolean enabled, String libraryPath, boolean vulkanLayer) {
        if (initialized) return;
        initialized = true;
        if (!enabled) return;
        try {
            tool = loader.apply(libraryPath);
            if (!tool.isAvailable()) {
                status = new ToolStatus(ToolStatus.State.UNAVAILABLE, "RenderDoc runtime unavailable");
                LOGGER.warn("RenderDoc unavailable: os={} java={} path={}",
                    System.getProperty("os.name"), System.getProperty("java.version"), libraryPath);
                return;
            }
            if (vulkanLayer && !enableLayer.getAsBoolean()) {
                throw new IllegalStateException("RenderDoc Vulkan layer activation failed");
            }
            Files.createDirectories(directory);
            tool.setCaptureFilePathTemplate(directory.resolve("actinium").toAbsolutePath().toString());
            seen = tool.getNumCaptures();
            status = new ToolStatus(ToolStatus.State.ACTIVE, tool.getApiVersion().toString());
            LOGGER.info("RenderDoc active: api={} vulkanLayer={}", tool.getApiVersion(), vulkanLayer);
        } catch (IOException | RuntimeException | LinkageError failure) {
            fail(failure);
        }
    }

    @Override
    public synchronized boolean request() {
        if (closed || status.state() != ToolStatus.State.ACTIVE || requested || waiting) return false;
        requested = true;
        return true;
    }

    @Override
    public synchronized void beginFrame(long frameId) {
        if (closed || status.state() != ToolStatus.State.ACTIVE) return;
        try {
            int count = tool.getNumCaptures();
            while (seen < count) {
                var capture = tool.getCapture(seen).orElseThrow(() ->
                    new IllegalStateException("RenderDoc capture metadata unavailable"));
                latest = Path.of(capture.getPath());
                status = new ToolStatus(ToolStatus.State.ACTIVE, latest.toString());
                LOGGER.info("RenderDoc capture: path={} timestamp={}", latest, capture.getTimestampSeconds());
                seen++;
                waiting = false;
            }
            if (waiting && clock.getAsLong() - issued >= 30_000_000_000L) {
                throw new IllegalStateException("RenderDoc capture timed out");
            }
            if (requested && !tool.isFrameCapturing()) {
                tool.setCaptureTitle("Actinium frame " + frameId);
                tool.triggerCapture();
                requested = false;
                waiting = true;
                issued = clock.getAsLong();
            }
        } catch (RuntimeException | LinkageError failure) {
            fail(failure);
        }
    }

    private void fail(Throwable failure) {
        requested = waiting = false;
        status = new ToolStatus(ToolStatus.State.FAILED, failure.toString());
        LOGGER.error("RenderDoc failure", failure);
    }

    @Override public synchronized ToolStatus status() { return status; }
    @Override public synchronized Path latest() { return latest; }
    @Override public synchronized void close() {
        if (requested || waiting) LOGGER.warn("RenderDoc capture interrupted by shutdown");
        closed = true;
        requested = waiting = false;
        status = new ToolStatus(ToolStatus.State.DISABLED, "");
    }
}
