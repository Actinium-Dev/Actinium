package com.dhj.actinium.debug;

import com.gtnewhorizons.angelica.debugger.tools.ToolStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.LogManager;
import org.lwjgl.input.Keyboard;
import com.gtnewhorizons.angelica.debugger.scene.CaptureSession;
import com.gtnewhorizons.angelica.debugger.scene.CaptureStatus;
import net.minecraftforge.event.world.WorldEvent;
import java.util.Objects;

/** Exposes manual diagnostic actions while the player controls the world. */
public final class DiagnosticKeyBindings {
    private final KeyBinding capture = new KeyBinding(
        "key.actinium.render_doc_capture", Keyboard.KEY_NONE, "key.categories.actinium.debug");
    private final KeyBinding export = new KeyBinding(
        "key.actinium.jfr_export", Keyboard.KEY_NONE, "key.categories.actinium.debug");
    private final KeyBinding sceneFrame = new KeyBinding(
        "key.actinium.scene_frame", Keyboard.KEY_NONE, "key.categories.actinium.debug");
    private final KeyBinding sceneContinuous = new KeyBinding(
        "key.actinium.scene_continuous", Keyboard.KEY_NONE, "key.categories.actinium.debug");
    private CaptureStatus lastSceneStatus;

    private DiagnosticKeyBindings() {}

    /** Registers during client initialization so saved bindings load with game settings. */
    public static void register() {
        DiagnosticKeyBindings bindings = new DiagnosticKeyBindings();
        ClientRegistry.registerKeyBinding(bindings.capture);
        ClientRegistry.registerKeyBinding(bindings.export);
        ClientRegistry.registerKeyBinding(bindings.sceneFrame);
        ClientRegistry.registerKeyBinding(bindings.sceneContinuous);
        MinecraftForge.EVENT_BUS.register(bindings);
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        boolean captureRequested = consume(capture);
        boolean exportRequested = consume(export);
        boolean sceneFrameRequested = consume(sceneFrame);
        boolean sceneContinuousRequested = consume(sceneContinuous);
        Minecraft minecraft = Minecraft.getMinecraft();
        reportSceneStatus(minecraft);
        if (minecraft.world == null || minecraft.player == null || minecraft.currentScreen != null
            || !minecraft.inGameHasFocus) return;
        if (sceneContinuousRequested && DebuggerExtensionImpl.scene().needsFrame()) {
            DebuggerExtensionImpl.scene().stop("manual");
        } else if (sceneFrameRequested || sceneContinuousRequested) {
            boolean accepted = DebuggerExtensionImpl.requestScene(sceneContinuousRequested
                ? CaptureSession.Mode.CONTINUOUS : CaptureSession.Mode.NEXT_FRAME);
            if (!accepted) LogManager.getLogger("Actinium diagnostics").warn("Render capture request rejected: status={}",
                DebuggerExtensionImpl.scene().status());
            minecraft.player.sendStatusMessage(new TextComponentTranslation(accepted
                ? "actinium.debug.scene_requested" : "actinium.debug.scene_unavailable"), true);
        }
        if (captureRequested) {
            boolean accepted = DebuggerExtensionImpl.capture().request();
            if (!accepted) {
                LogManager.getLogger("Actinium diagnostics").warn("RenderDoc request rejected: status={}",
                    DebuggerExtensionImpl.capture().status());
            }
            minecraft.player.sendStatusMessage(new TextComponentTranslation(accepted
                ? "actinium.debug.capture_requested" : "actinium.debug.capture_unavailable"), true);
        }
        if (exportRequested) {
            boolean active = DebuggerExtensionImpl.recordings().status().state() == ToolStatus.State.ACTIVE;
            if (active) {
                DebuggerExtensionImpl.recordings().export();
            } else {
                LogManager.getLogger("Actinium diagnostics").warn("JFR export rejected: status={}",
                    DebuggerExtensionImpl.recordings().status());
            }
            minecraft.player.sendStatusMessage(new TextComponentTranslation(active
                ? "actinium.debug.export_requested" : "actinium.debug.export_unavailable"), true);
        }
    }

    /** Stops before objects from an unloaded client world can enter another frame. */
    @SubscribeEvent
    public void onWorldUnload(WorldEvent.Unload event) {
        if (event.getWorld().isRemote) DebuggerExtensionImpl.scene().stop("world_exit");
    }

    private void reportSceneStatus(Minecraft minecraft) {
        CaptureStatus status = DebuggerExtensionImpl.scene().status();
        if (lastSceneStatus != null && lastSceneStatus.state() == status.state()
            && Objects.equals(lastSceneStatus.file(), status.file())) return;
        lastSceneStatus = status;
        if (minecraft.player == null) return;
        if (status.state() == CaptureStatus.State.FAILED) {
            minecraft.player.sendMessage(new TextComponentTranslation("actinium.debug.scene_failed", status.detail()));
        } else if (status.state() == CaptureStatus.State.COMPLETE) {
            minecraft.player.sendMessage(new TextComponentTranslation("actinium.debug.scene_complete", status.file(), status.records()));
        }
    }

    private static boolean consume(KeyBinding binding) {
        boolean pressed = false;
        while (binding.isPressed()) pressed = true;
        return pressed;
    }
}
