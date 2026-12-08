package com.dhj.actinium.debug;

import com.gtnewhorizons.angelica.debugger.benchmark.BenchmarkSession;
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

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

final class AutoEnterWorldBenchmark {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final DateTimeFormatter SCREENSHOT_TIMESTAMP =
        DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS", Locale.ROOT);

    private final WorldSummary world;
    private final int warmupSeconds;
    private final int durationSeconds;
    private final BenchmarkSession session;
    private final GuardianBenchmarkScene scene;

    private Minecraft client;
    private boolean previousPauseOnLostFocus;
    private boolean restorePauseOnLostFocus;
    private boolean registered;
    private boolean warmupLogged;
    private ThreadMXBean allocationBean;
    private long allocationBytesAtStart;

    AutoEnterWorldBenchmark(WorldSummary world, int warmupSeconds, int durationSeconds) {
        this.world = world;
        this.warmupSeconds = warmupSeconds;
        this.durationSeconds = durationSeconds;
        this.session = BenchmarkSession.create(warmupSeconds, durationSeconds);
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

        BenchmarkSession.Step step = session.onRenderEnd(now, worldReady);
        switch (step) {
            case WAITING_FOR_WORLD:
            case WARMING_UP:
            case WAITING_FOR_SAMPLE_FRAME:
            case SAMPLE_RUNNING:
                return;
            case SAVE_SCREENSHOT:
                saveStartScreenshot();
                session.markScreenshotComplete();
                return;
            case SAMPLE_STARTED:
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
            client.displayWidth, client.displayHeight, session.sampleCount(),
            String.format(Locale.ROOT, "%.3f", session.elapsedSeconds(System.nanoTime())));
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
                allocatedBytes, (double) allocatedBytes / session.sampleCount(),
                allocatedBytes / session.elapsedSeconds(System.nanoTime()), session.sampleCount());
        }
        try {
            Path csvPath = session.writeCsv(client.gameDir.toPath().resolve("logs").resolve("actinium-benchmarks"));
            LOGGER.info("benchmark-frame-csv path={} frames={}", csvPath, session.sampleCount());
        } catch (IOException | RuntimeException exception) {
            Path outputDirectory = client.gameDir.toPath().resolve("logs").resolve("actinium-benchmarks");
            LOGGER.error("Failed to write benchmark frame CSV in {}", outputDirectory.toAbsolutePath(), exception);
        } finally {
            cleanup();
            client.shutdown();
        }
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

}
