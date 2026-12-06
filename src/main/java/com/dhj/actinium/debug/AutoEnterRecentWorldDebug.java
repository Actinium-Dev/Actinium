package com.dhj.actinium.debug;

import com.dhj.actinium.runtime.ActiniumRuntime;
import net.minecraft.client.AnvilConverterException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.world.storage.WorldSummary;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.function.ToLongFunction;
import java.util.function.Function;

public final class AutoEnterRecentWorldDebug {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final AutoEnterRecentWorldDebug INSTANCE = new AutoEnterRecentWorldDebug();

    private static boolean listenerRegistered;

    private AutoEnterRecentWorldDebug() {
    }

    public static void registerIfEnabled() {
        if (listenerRegistered) {
            return;
        }

        if (!ActiniumRuntime.options().debug.autoEnterRecentWorld()) {
            return;
        }

        MinecraftForge.EVENT_BUS.register(INSTANCE);
        listenerRegistered = true;
        LOGGER.info("Auto-enter recent local world is enabled for this startup");
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !listenerRegistered) {
            return;
        }

        MinecraftForge.EVENT_BUS.unregister(INSTANCE);
        listenerRegistered = false;
        enterRecentWorld();
    }

    private static void enterRecentWorld() {
        Minecraft client = Minecraft.getMinecraft();
        var debugOptions = ActiniumRuntime.options().debug;
        int warmupSeconds = debugOptions.benchmarkWarmupSeconds;
        int durationSeconds = debugOptions.benchmarkDurationSeconds;

        if (durationSeconds < 0 || (durationSeconds > 0 && warmupSeconds < 0)) {
            LOGGER.error("Invalid benchmark timing settings: warmupSeconds={}, durationSeconds={}",
                warmupSeconds, durationSeconds);
            return;
        }

        WorldSummary recentWorld;
        try {
            String selectedFolder = System.getProperty("actinium.benchmark.world", "");
            var worlds = client.getSaveLoader().getSaveList();
            recentWorld = selectedFolder.isEmpty()
                ? mostRecentlyPlayed(worlds, WorldSummary::getLastTimePlayed)
                : namedWorld(worlds, WorldSummary::getFileName, selectedFolder);
        } catch (AnvilConverterException | RuntimeException exception) {
            LOGGER.error("Failed to select a local world for the auto-enter debug action", exception);
            return;
        }

        if (recentWorld == null) {
            LOGGER.error("Auto-enter recent local world is enabled, but no local saves are available");
            return;
        }

        AutoEnterWorldBenchmark benchmark = null;
        if (durationSeconds > 0) {
            try {
                benchmark = new AutoEnterWorldBenchmark(recentWorld, warmupSeconds, durationSeconds);
                benchmark.prepare(client);
            } catch (RuntimeException exception) {
                LOGGER.error("Failed to prepare benchmark for local world folder={}", recentWorld.getFileName(), exception);
                return;
            }
        }

        LOGGER.info("Entering most recently played local world: folder={}, world={}, lastPlayed={}",
            recentWorld.getFileName(), recentWorld.getDisplayName(), recentWorld.getLastTimePlayed());

        try {
            client.launchIntegratedServer(recentWorld.getFileName(), recentWorld.getDisplayName(), null);
        } catch (RuntimeException exception) {
            if (benchmark != null) {
                benchmark.launchFailed();
            }
            LOGGER.error("Failed to enter local world folder={} world={}",
                recentWorld.getFileName(), recentWorld.getDisplayName(), exception);
            return;
        }

        if (client.world == null && client.currentScreen instanceof GuiMainMenu) {
            if (benchmark != null) {
                benchmark.launchFailed();
            }
            LOGGER.error("Integrated server returned to the title screen before loading world folder={} world={}",
                recentWorld.getFileName(), recentWorld.getDisplayName());
            return;
        }

        if (benchmark != null) {
            try {
                benchmark.start();
            } catch (RuntimeException exception) {
                benchmark.failed(exception);
            }
        }
    }

    static <T> T mostRecentlyPlayed(Iterable<T> worlds, ToLongFunction<? super T> lastPlayed) {
        T recent = null;
        long latestTime = Long.MIN_VALUE;

        for (T world : worlds) {
            long lastPlayedTime = lastPlayed.applyAsLong(world);
            if (recent == null || lastPlayedTime > latestTime) {
                recent = world;
                latestTime = lastPlayedTime;
            }
        }

        return recent;
    }

    static <T> T namedWorld(Iterable<T> worlds, Function<? super T, String> folderName, String requestedFolder) {
        for (T world : worlds) {
            if (requestedFolder.equals(folderName.apply(world))) return world;
        }
        throw new IllegalArgumentException("Requested benchmark world does not exist: " + requestedFolder);
    }
}
