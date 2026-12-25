package net.coderbot.iris.gui;

import com.google.common.base.Throwables;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gl.shader.ShaderCompileException;
import net.coderbot.iris.gui.screen.ShaderLoadFailedScreen;
import net.coderbot.iris.gui.screen.ShaderPackScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.util.text.event.ClickEvent;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Language resources and the player may both be unavailable when the pack first loads. */
public record ShaderLoadFailure(String pack, @Nullable String file, ITextComponent reason, @Nullable Selection selection) {
    private static ShaderLoadFailure last;
    private static boolean unannounced;
    private static boolean screenRequested;
    private static ITextComponent missingFeatures;

    /** Applying a selection restores the previous pack and clears the option queue on failure. */
    public record Selection(@Nullable String name, boolean enabled, Map<String, String> options, boolean reset) {
        public Selection {
            options = Map.copyOf(options);
        }
    }

    public static ShaderLoadFailure of(String pack, Throwable error) {
        String file = null;
        Throwable root = error;
        for (Throwable cause : Throwables.getCausalChain(error)) {
            if (cause instanceof ShaderCompileException shader) file = shader.getFile();
            root = cause;
        }
        String message = root instanceof ShaderCompileException shader ? shader.getLog() : root.getMessage();
        if (message == null || message.isBlank()) message = root.getClass().getName();
        return new ShaderLoadFailure(pack, file, new TextComponentString(message), null);
    }

    public static ShaderLoadFailure forSelection(Selection selection, Throwable error) {
        String pack = selection.name != null ? selection.name : "(off)";
        ShaderLoadFailure failure = unannounced && pack.equals(last.pack) ? last : of(pack, error);
        return new ShaderLoadFailure(pack, failure.file, failure.reason, selection);
    }

    public static void report(String pack, String key) {
        report(new ShaderLoadFailure(pack, null, new TextComponentTranslation(key), null));
    }

    public static void report(ShaderLoadFailure failure) {
        last = failure;
        unannounced = true;
        screenRequested = false;
    }

    public static void reportMissingFeatures(String pack, List<String> features) {
        missingFeatures = new TextComponentTranslation("iris.shaders.missingFeatures", pack, String.join(", ", features));
        missingFeatures.getStyle().setColor(TextFormatting.YELLOW);
    }

    public static void clear() {
        resolved();
        missingFeatures = null;
    }

    public static void resolved() {
        last = null;
        unannounced = false;
        screenRequested = false;
    }

    public void retry() throws IOException {
        if (selection != null) {
            Iris.clearShaderPackOptionQueue();
            Iris.getShaderPackOptionQueue().putAll(selection.options);
            if (selection.reset) Iris.resetShaderPackOptionsOnNextReload();
            if (Iris.applySelection(selection.name, selection.enabled)) return;
        }
        Iris.reload();
    }

    /** GuiChat closes itself after executing a command, so open the screen on the next tick. */
    public static boolean requestScreen() {
        screenRequested = last != null;
        return screenRequested;
    }

    @Nullable
    public static GuiScreen screenOver(@Nullable GuiScreen parent) {
        if (!unannounced && !screenRequested) return parent;
        unannounced = false;
        screenRequested = false;
        return new ShaderLoadFailedScreen(parent, last);
    }

    public static void onClientTick(Minecraft mc) {
        if (screenRequested || unannounced && mc.currentScreen instanceof ShaderPackScreen) {
            mc.displayGuiScreen(screenOver(mc.currentScreen));
        }
        if (mc.player != null && (unannounced || missingFeatures != null)) {
            sendPendingMessages(mc.player::sendMessage);
        }
    }

    static void sendPendingMessages(Consumer<ITextComponent> send) {
        if (unannounced) {
            unannounced = false;
            send.accept(last.chatLine());
        }
        if (missingFeatures != null) {
            send.accept(missingFeatures);
            missingFeatures = null;
        }
    }

    private ITextComponent chatLine() {
        ITextComponent summary = file == null ? reason.createCopy() : new TextComponentTranslation("iris.shaders.loadFailed.file", file);
        ITextComponent line = new TextComponentTranslation("iris.shaders.loadFailed", pack, summary);
        line.getStyle().setColor(TextFormatting.RED);
        ITextComponent details = new TextComponentTranslation("iris.shaders.loadFailed.details");
        details.getStyle().setColor(TextFormatting.WHITE).setUnderlined(true)
            .setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/actinium shaders error"));
        return line.appendText(" ").appendSibling(details);
    }
}
