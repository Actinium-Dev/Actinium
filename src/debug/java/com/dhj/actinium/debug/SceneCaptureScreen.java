package com.dhj.actinium.debug;

import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizons.angelica.debugger.scene.CaptureSession;
import com.gtnewhorizons.angelica.debugger.scene.CaptureStatus;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureFilter;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import java.io.IOException;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.resources.I18n;
import org.lwjgl.input.Keyboard;

/** Edits manual capture scope and evidence costs from the video settings DEBUG page. */
public final class SceneCaptureScreen extends GuiScreen {
    private final GuiScreen parent;
    private final Set<CaptureEvidence> evidence = EnumSet.noneOf(CaptureEvidence.class);
    private RenderSubject.Kind kind;
    private boolean enabled;
    private String expression;
    private String error = "";
    private GuiTextField filter;
    private int left;
    private int top;
    private int panelWidth;

    public SceneCaptureScreen(GuiScreen parent) {
        this.parent = parent;
        var settings = ActiniumRuntime.options().debug;
        enabled = settings.sceneCapture;
        expression = settings.sceneCaptureFilter;
        try { kind = RenderSubject.Kind.valueOf(settings.sceneCaptureKind); }
        catch (IllegalArgumentException | NullPointerException failure) {
            kind = RenderSubject.Kind.ANY;
            error = I18n.format("actinium.debug.scene.invalid", settings.sceneCaptureKind);
        }
        if (settings.sceneCaptureState) evidence.add(CaptureEvidence.STATE);
        if (settings.sceneCaptureChanges) evidence.add(CaptureEvidence.STATE_CHANGES);
        if (settings.sceneCaptureStacks) evidence.add(CaptureEvidence.STACKS);
        if (settings.sceneCaptureResources) evidence.add(CaptureEvidence.RESOURCES);
        if (settings.sceneCapturePixels) evidence.add(CaptureEvidence.PIXELS);
    }

    @Override
    public void initGui() {
        Keyboard.enableRepeatEvents(true);
        buttonList.clear();
        panelWidth = Math.min(500, width - 30);
        left = (width - panelWidth) / 2;
        top = Math.max(0, (height - 240) / 2);
        int half = (panelWidth - 6) / 2;
        buttonList.add(new GuiButton(2, left, top + 30, half, 20, ""));
        buttonList.add(new GuiButton(3, left + half + 6, top + 30, half, 20, ""));
        filter = new GuiTextField(0, fontRenderer, left, top + 54, panelWidth, 20);
        filter.setMaxStringLength(32767);
        filter.setText(expression == null ? "" : expression);
        for (CaptureEvidence value : CaptureEvidence.values()) {
            int index = value.ordinal();
            buttonList.add(new GuiButton(10 + index, left + (index % 2) * (half + 6), top + 90 + (index / 2) * 22, half, 20, ""));
        }
        buttonList.add(new GuiButton(4, left, top + 188, half, 20, I18n.format("actinium.debug.scene.next_frame")));
        buttonList.add(new GuiButton(5, left + half + 6, top + 188, half, 20, ""));
        buttonList.add(new GuiButton(0, left, top + 212, half, 20, I18n.format("gui.done")));
        buttonList.add(new GuiButton(1, left + half + 6, top + 212, half, 20, I18n.format("gui.cancel")));
        updateLabels();
    }

    private void updateLabels() {
        for (GuiButton button : buttonList) {
            if (button.id == 2) button.displayString = I18n.format("actinium.debug.scene.enabled") + ": "
                + I18n.format(enabled ? "options.on" : "options.off");
            else if (button.id == 3) button.displayString = I18n.format("actinium.debug.scene.kind." + name(kind));
            else if (button.id >= 10) {
                CaptureEvidence value = CaptureEvidence.values()[button.id - 10];
                button.displayString = I18n.format("actinium.debug.scene.evidence." + name(value)) + ": "
                    + I18n.format(evidence.contains(value) ? "options.on" : "options.off");
            } else if (button.id == 5) button.displayString = I18n.format(DebuggerExtensionImpl.scene().needsFrame()
                ? "actinium.debug.scene.stop" : "actinium.debug.scene.continuous");
        }
    }

    @Override
    public void drawScreen(int x, int y, float partialTicks) {
        drawDefaultBackground();
        drawCenteredString(fontRenderer, I18n.format("sodium.options.actinium.scene_capture.name"), width / 2, top + 12, 0xFFFFFF);
        filter.drawTextBox();
        String hint = I18n.format("actinium.debug.scene.filter." + name(kind));
        fontRenderer.drawStringWithShadow(fontRenderer.trimStringToWidth(hint, panelWidth), left, top + 77, 0xBBBBBB);
        CaptureStatus status = DebuggerExtensionImpl.scene().status();
        String state = error.isEmpty() ? I18n.format("actinium.debug.scene.status." + name(status.state()))
            + " | " + status.records() : error;
        fontRenderer.drawStringWithShadow(fontRenderer.trimStringToWidth(state, panelWidth), left, top + 158, error.isEmpty() ? 0xFFFFFF : 0xFF7777);
        String detail = status.state() == CaptureStatus.State.FAILED ? status.detail()
            : status.file() == null ? "" : status.file().toString();
        fontRenderer.drawStringWithShadow(fontRenderer.trimStringToWidth(detail, panelWidth), left, top + 171, 0xBBBBBB);
        super.drawScreen(x, y, partialTicks);
    }

    @Override public void updateScreen() { filter.updateCursorCounter(); updateLabels(); }

    @Override
    protected void keyTyped(char character, int key) throws IOException {
        if (key == Keyboard.KEY_ESCAPE) { mc.displayGuiScreen(parent); return; }
        if (filter.textboxKeyTyped(character, key)) { expression = filter.getText(); error = ""; }
        else super.keyTyped(character, key);
    }

    @Override
    protected void mouseClicked(int x, int y, int button) throws IOException {
        super.mouseClicked(x, y, button);
        filter.mouseClicked(x, y, button);
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        if (button.id == 1) mc.displayGuiScreen(parent);
        else if (button.id == 2) enabled = !enabled;
        else if (button.id == 3) {
            kind = RenderSubject.Kind.values()[(kind.ordinal() + 1) % RenderSubject.Kind.values().length];
            error = "";
        } else if (button.id >= 10) {
            CaptureEvidence value = CaptureEvidence.values()[button.id - 10];
            if (!evidence.remove(value)) evidence.add(value);
        } else if (button.id == 5 && DebuggerExtensionImpl.scene().needsFrame()) {
            DebuggerExtensionImpl.scene().stop("manual");
        } else if (save()) {
            if (button.id == 0) mc.displayGuiScreen(parent);
            else if (DebuggerExtensionImpl.requestScene(button.id == 4 ? CaptureSession.Mode.NEXT_FRAME : CaptureSession.Mode.CONTINUOUS)) {
                mc.displayGuiScreen(null);
            } else error = I18n.format("actinium.debug.scene_unavailable");
        }
        updateLabels();
    }

    private boolean save() {
        expression = filter.getText().trim();
        try { CaptureFilter.parse(kind, expression); }
        catch (IllegalArgumentException failure) {
            error = I18n.format("actinium.debug.scene.invalid", failure.getMessage());
            return false;
        }
        var settings = ActiniumRuntime.options().debug;
        settings.sceneCapture = enabled;
        settings.sceneCaptureKind = kind.name();
        settings.sceneCaptureFilter = expression;
        settings.sceneCaptureState = evidence.contains(CaptureEvidence.STATE);
        settings.sceneCaptureChanges = evidence.contains(CaptureEvidence.STATE_CHANGES);
        settings.sceneCaptureStacks = evidence.contains(CaptureEvidence.STACKS);
        settings.sceneCaptureResources = evidence.contains(CaptureEvidence.RESOURCES);
        settings.sceneCapturePixels = evidence.contains(CaptureEvidence.PIXELS);
        ActiniumRuntime.options().save();
        error = "";
        return DebuggerExtensionImpl.configureScene();
    }

    private static String name(Enum<?> value) { return value.name().toLowerCase(Locale.ROOT); }
    @Override public void onGuiClosed() { Keyboard.enableRepeatEvents(false); }
}
