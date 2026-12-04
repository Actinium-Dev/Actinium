package com.dhj.actinium.debug;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.numeric.NumericKernels;
import com.sun.management.ThreadMXBean;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiDisconnected;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.Entity;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.world.storage.WorldSummary;
import net.minecraftforge.client.event.GuiOpenEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

final class AutoEnterWorldBenchmark {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final DateTimeFormatter SCREENSHOT_TIMESTAMP =
        DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS", Locale.ROOT);

    private final WorldSummary world;
    private final int warmupSeconds;
    private final int durationSeconds;
    private final Timeline timeline;
    private final GuardianBenchmarkScene scene;
    private final FrameSamples frameSamples = new FrameSamples();

    private Minecraft client;
    private boolean previousPauseOnLostFocus;
    private boolean restorePauseOnLostFocus;
    private boolean registered;
    private boolean warmupLogged;
    private long previousFrameEndNanos;
    private long sampledFrames;
    private ThreadMXBean allocationBean;
    private long allocationBytesAtStart;

    AutoEnterWorldBenchmark(WorldSummary world, int warmupSeconds, int durationSeconds) {
        if (warmupSeconds < 0 || durationSeconds <= 0) {
            throw new IllegalArgumentException("Benchmark requires non-negative warmup and positive duration");
        }

        this.world = world;
        this.warmupSeconds = warmupSeconds;
        this.durationSeconds = durationSeconds;
        this.timeline = new Timeline(warmupSeconds, durationSeconds);
        this.scene = GuardianBenchmarkScene.requested(world.getFileName());
    }

    void prepare(Minecraft client) {
        this.client = client;
        this.previousPauseOnLostFocus = client.gameSettings.pauseOnLostFocus;
        client.gameSettings.pauseOnLostFocus = false;
        this.restorePauseOnLostFocus = true;
    }

    void start() {
        if (client == null) {
            throw new IllegalStateException("Benchmark must be prepared before it starts");
        }

        var threadBean = ManagementFactory.getThreadMXBean();
        if (threadBean instanceof ThreadMXBean supportedBean && supportedBean.isThreadAllocatedMemorySupported()) {
            if (supportedBean.isThreadAllocatedMemoryEnabled()) {
                allocationBean = supportedBean;
            } else {
                LOGGER.info("benchmark-allocation unavailable reason=counter-disabled");
            }
        } else {
            LOGGER.info("benchmark-allocation unavailable reason=unsupported-jvm");
        }

        MinecraftForge.EVENT_BUS.register(this);
        registered = true;
    }

    void launchFailed() {
        cleanup();
    }

    void failed(RuntimeException exception) {
        cleanup();
        LOGGER.error("Benchmark failed for local world folder={} world={}",
            world.getFileName(), world.getDisplayName(), exception);
        client.shutdown();
    }

    @SubscribeEvent
    public void onRenderTick(TickEvent.RenderTickEvent event) {
        if (!registered) {
            return;
        }

        if (event.phase == TickEvent.Phase.START) {
            try {
                keepMouseUngrabbed();
            } catch (RuntimeException exception) {
                failed(exception);
            }
            return;
        }
        if (event.phase != TickEvent.Phase.END) {
            return;
        }

        try {
            advanceBenchmarkFrame();
        } catch (RuntimeException exception) {
            failed(exception);
        }
    }

    private void keepMouseUngrabbed() {
        if (client.world != null && client.player != null && client.inGameHasFocus) {
            client.setIngameNotInFocus();
        }
    }

    @SubscribeEvent
    public void onGuiOpen(GuiOpenEvent event) {
        boolean disconnectedScreen = event.getGui() instanceof GuiDisconnected;
        boolean titleScreen = event.getGui() instanceof GuiMainMenu;
        boolean worldReady = client.world != null && client.player != null;
        if (shouldAbortForGuiOpen(event.isCanceled(), disconnectedScreen, titleScreen, worldReady)) {
            String reason = disconnectedScreen
                ? "Auto-enter disconnected before the benchmark completed"
                : "Auto-enter returned to the title screen before loading the local world";
            failed(new IllegalStateException(reason));
        }
    }

    static boolean shouldAbortForGuiOpen(boolean canceled, boolean disconnectedScreen,
                                         boolean titleScreen, boolean worldReady) {
        return !canceled && (disconnectedScreen || (titleScreen && !worldReady));
    }

    private void advanceBenchmarkFrame() {
        long now = System.nanoTime();
        boolean worldReady = client.world != null && client.player != null;
        if (worldReady && scene != null && !scene.prepare(client)) return;
        if (worldReady && !warmupLogged) {
            warmupLogged = true;
            LOGGER.info("benchmark-numeric java={} vector={} vectorBits={}",
                System.getProperty("java.version"), NumericKernels.isVectorized(), NumericKernels.vectorBits());
            LOGGER.info("benchmark-warmup worldFolder={} worldName={} cameraPos={} cameraYaw={} cameraPitch={} "
                    + "display={}x{} warmupSeconds={} durationSeconds={}",
                world.getFileName(), world.getDisplayName(), cameraPosition(), cameraYaw(), cameraPitch(),
                client.displayWidth, client.displayHeight, warmupSeconds, durationSeconds);
            Thread mainThread = GLStateManager.getMainThread();
            Thread currentThread = Thread.currentThread();
            LOGGER.info("benchmark-context mainThread={} currentThread={} isMainThread={} splashComplete={} cachingEnabled={} "
                    + "mainThreadId={} currentThreadId={} pid={}",
                mainThread.getName(), currentThread.getName(), GLStateManager.isMainThread(),
                GLStateManager.isSplashComplete(), GLStateManager.isCachingEnabled(),
                mainThread.threadId(), currentThread.threadId(), ProcessHandle.current().pid());
        }

        boolean sampleWasRunning = timeline.isSampleStarted();
        if (sampleWasRunning) {
            long frameTimeNanos = now - previousFrameEndNanos;
            if (frameTimeNanos < 0L) {
                throw new IllegalStateException("Render tick clock moved backwards during benchmark sampling");
            }
            frameSamples.add(frameTimeNanos);
            sampledFrames++;
            previousFrameEndNanos = now;
        }

        Timeline.Step step = timeline.onRenderEnd(now, worldReady);
        switch (step) {
            case WAITING_FOR_WORLD:
            case WARMING_UP:
            case WAITING_FOR_SAMPLE_FRAME:
            case SAMPLE_RUNNING:
                return;
            case SAVE_SCREENSHOT:
                saveStartScreenshot();
                timeline.markScreenshotComplete();
                return;
            case SAMPLE_STARTED:
                previousFrameEndNanos = now;
                LOGGER.info("benchmark-sample-begin worldFolder={} worldName={} cameraPos={} cameraYaw={} "
                        + "cameraPitch={} display={}x{} durationSeconds={}",
                    world.getFileName(), world.getDisplayName(), cameraPosition(), cameraYaw(), cameraPitch(),
                    client.displayWidth, client.displayHeight, durationSeconds);
                logWorkload("begin");
                if (allocationBean != null) {
                    allocationBytesAtStart = allocationBean.getCurrentThreadAllocatedBytes();
                }
                return;
            case SAMPLE_FINISHED:
                finishSample();
        }
    }

    private void saveStartScreenshot() {
        String screenshotName = "actinium-benchmark-" + SCREENSHOT_TIMESTAMP.format(LocalDateTime.now()) + ".png";
        File screenshotFile = new File(new File(client.gameDir, "screenshots"), screenshotName);
        var screenshotResult = ScreenShotHelper.saveScreenshot(
            client.gameDir, screenshotName, client.displayWidth, client.displayHeight, client.getFramebuffer());

        LOGGER.info("benchmark-warmup-end worldFolder={} worldName={} screenshot={} result={}",
            world.getFileName(), world.getDisplayName(), screenshotFile.getAbsolutePath(),
            screenshotResult.getUnformattedText());
    }

    private void logSampleEnd() {
        LOGGER.info("benchmark-sample-end worldFolder={} worldName={} cameraPos={} cameraYaw={} cameraPitch={} "
                + "display={}x{} frames={} elapsedSeconds={}",
            world.getFileName(), world.getDisplayName(), cameraPosition(), cameraYaw(), cameraPitch(),
            client.displayWidth, client.displayHeight, sampledFrames,
            String.format(Locale.ROOT, "%.3f", timeline.elapsedSeconds(System.nanoTime())));
        logWorkload("end");
    }

    private void logWorkload(String boundary) {
        LOGGER.info("benchmark-workload boundary={} loadedEntities={} renderCounters={}",
            boundary, client.world.loadedEntityList.size(), client.renderGlobal.getDebugInfoEntities());
    }

    private void finishSample() {
        long allocatedBytes = allocationBean == null ? 0L
            : allocationBean.getCurrentThreadAllocatedBytes() - allocationBytesAtStart;
        logSampleEnd();
        if (allocationBean != null) {
            LOGGER.info("benchmark-allocation bytes={} bytesPerFrame={} bytesPerSecond={} frames={}",
                allocatedBytes, (double) allocatedBytes / sampledFrames,
                allocatedBytes / timeline.elapsedSeconds(previousFrameEndNanos), sampledFrames);
        }
        try {
            Path csvPath = writeFrameSamples();
            LOGGER.info("benchmark-frame-csv path={} frames={}", csvPath, sampledFrames);
        } catch (IOException | RuntimeException exception) {
            Path outputDirectory = client.gameDir.toPath().resolve("logs").resolve("actinium-benchmarks");
            LOGGER.error("Failed to write benchmark frame CSV in {}", outputDirectory.toAbsolutePath(), exception);
        } finally {
            cleanup();
            client.shutdown();
        }
    }

    private Path writeFrameSamples() throws IOException {
        if (frameSamples.size() != sampledFrames) {
            throw new IllegalStateException("Benchmark frame sample count does not match the sampled frame count");
        }

        Path outputDirectory = client.gameDir.toPath().resolve("logs").resolve("actinium-benchmarks");
        Files.createDirectories(outputDirectory);
        String suffix = SCREENSHOT_TIMESTAMP.format(LocalDateTime.now()) + "-"
            + Long.toUnsignedString(System.nanoTime(), 16);
        Path csvPath = outputDirectory.resolve("actinium-benchmark-" + suffix + ".csv");

        try (BufferedWriter writer = Files.newBufferedWriter(csvPath, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            writer.write("frameIndex,frameTimeNanos");
            writer.newLine();
            for (long frameIndex = 0L; frameIndex < sampledFrames; frameIndex++) {
                writer.write(Long.toString(frameIndex + 1L));
                writer.write(',');
                writer.write(Long.toString(frameSamples.get(frameIndex)));
                writer.newLine();
            }
        }

        return csvPath.toAbsolutePath().normalize();
    }

    private String cameraPosition() {
        Entity viewEntity = client.getRenderViewEntity();
        return String.format(Locale.ROOT, "%.3f,%.3f,%.3f", viewEntity.posX, viewEntity.posY, viewEntity.posZ);
    }

    private float cameraYaw() {
        return client.getRenderViewEntity().rotationYaw;
    }

    private float cameraPitch() {
        return client.getRenderViewEntity().rotationPitch;
    }

    private void cleanup() {
        if (registered) {
            MinecraftForge.EVENT_BUS.unregister(this);
            registered = false;
        }

        if (restorePauseOnLostFocus) {
            client.gameSettings.pauseOnLostFocus = previousPauseOnLostFocus;
            restorePauseOnLostFocus = false;
        }
    }

    static final class Timeline {
        enum Step {
            WAITING_FOR_WORLD,
            WARMING_UP,
            SAVE_SCREENSHOT,
            WAITING_FOR_SAMPLE_FRAME,
            SAMPLE_STARTED,
            SAMPLE_RUNNING,
            SAMPLE_FINISHED
        }

        private final long warmupNanos;
        private final long durationNanos;

        private long readyAtNanos;
        private long sampleStartedAtNanos;
        private long sampleFinishedAtNanos;
        private boolean worldReadyObserved;
        private boolean screenshotRequested;
        private boolean screenshotCompleted;
        private boolean sampleStarted;
        private boolean sampleFinished;

        Timeline(int warmupSeconds, int durationSeconds) {
            if (warmupSeconds < 0 || durationSeconds <= 0) {
                throw new IllegalArgumentException("Benchmark requires non-negative warmup and positive duration");
            }

            this.warmupNanos = TimeUnit.SECONDS.toNanos(warmupSeconds);
            this.durationNanos = TimeUnit.SECONDS.toNanos(durationSeconds);
        }

        Step onRenderEnd(long nowNanos, boolean worldReady) {
            if (sampleFinished) {
                return Step.SAMPLE_FINISHED;
            }
            if (!worldReady) {
                return Step.WAITING_FOR_WORLD;
            }
            if (!worldReadyObserved) {
                worldReadyObserved = true;
                readyAtNanos = nowNanos;
            }
            if (sampleStarted) {
                if (nowNanos - sampleStartedAtNanos >= durationNanos) {
                    sampleFinishedAtNanos = nowNanos;
                    sampleFinished = true;
                    return Step.SAMPLE_FINISHED;
                }
                return Step.SAMPLE_RUNNING;
            }
            if (!screenshotRequested) {
                if (nowNanos - readyAtNanos < warmupNanos) {
                    return Step.WARMING_UP;
                }
                screenshotRequested = true;
                return Step.SAVE_SCREENSHOT;
            }
            if (!screenshotCompleted) {
                return Step.WAITING_FOR_SAMPLE_FRAME;
            }

            sampleStarted = true;
            sampleStartedAtNanos = nowNanos;
            return Step.SAMPLE_STARTED;
        }

        void markScreenshotComplete() {
            if (!screenshotRequested || screenshotCompleted) {
                throw new IllegalStateException("Screenshot completion was reported outside the warmup transition");
            }
            screenshotCompleted = true;
        }

        boolean isSampleStarted() {
            return sampleStarted;
        }

        double elapsedSeconds(long nowNanos) {
            if (!sampleStarted) {
                throw new IllegalStateException("Sample elapsed time is unavailable before sampling starts");
            }
            long endNanos = sampleFinished ? sampleFinishedAtNanos : nowNanos;
            long elapsedNanos = endNanos - sampleStartedAtNanos;
            return (double) elapsedNanos / TimeUnit.SECONDS.toNanos(1);
        }
    }
}
