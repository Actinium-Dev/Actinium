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

/** Exposes manual diagnostic actions while the player controls the world. */
public final class DiagnosticKeyBindings {
    private final KeyBinding capture = new KeyBinding(
        "key.actinium.render_doc_capture", Keyboard.KEY_NONE, "key.categories.actinium.debug");
    private final KeyBinding export = new KeyBinding(
        "key.actinium.jfr_export", Keyboard.KEY_NONE, "key.categories.actinium.debug");

    private DiagnosticKeyBindings() {}

    /** Registers during client initialization so saved bindings load with game settings. */
    public static void register() {
        DiagnosticKeyBindings bindings = new DiagnosticKeyBindings();
        ClientRegistry.registerKeyBinding(bindings.capture);
        ClientRegistry.registerKeyBinding(bindings.export);
        MinecraftForge.EVENT_BUS.register(bindings);
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        boolean captureRequested = consume(capture);
        boolean exportRequested = consume(export);
        Minecraft minecraft = Minecraft.getMinecraft();
        if (minecraft.world == null || minecraft.player == null || minecraft.currentScreen != null
            || !minecraft.inGameHasFocus) return;
        if (captureRequested) {
            boolean accepted = DebugEntrypoint.capture().request();
            if (!accepted) {
                LogManager.getLogger("Actinium diagnostics").warn("RenderDoc request rejected: status={}",
                    DebugEntrypoint.capture().status());
            }
            minecraft.player.sendStatusMessage(new TextComponentTranslation(accepted
                ? "actinium.debug.capture_requested" : "actinium.debug.capture_unavailable"), true);
        }
        if (exportRequested) {
            boolean active = DebugEntrypoint.recordings().status().state() == ToolStatus.State.ACTIVE;
            if (active) {
                DebugEntrypoint.recordings().export();
            } else {
                LogManager.getLogger("Actinium diagnostics").warn("JFR export rejected: status={}",
                    DebugEntrypoint.recordings().status());
            }
            minecraft.player.sendStatusMessage(new TextComponentTranslation(active
                ? "actinium.debug.export_requested" : "actinium.debug.export_unavailable"), true);
        }
    }

    private static boolean consume(KeyBinding binding) {
        boolean pressed = false;
        while (binding.isPressed()) pressed = true;
        return pressed;
    }
}
