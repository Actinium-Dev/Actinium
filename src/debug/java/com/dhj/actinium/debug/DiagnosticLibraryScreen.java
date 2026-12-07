package com.dhj.actinium.debug;

import com.dhj.actinium.runtime.ActiniumRuntime;
import java.io.IOException;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.resources.I18n;
import org.lwjgl.input.Keyboard;

/** Edits a native library path that takes effect on the next client launch. */
public final class DiagnosticLibraryScreen extends GuiScreen {
    private final GuiScreen parent;
    private final String title;
    private final Consumer<String> save;
    private String draft;
    private GuiTextField field;

    public DiagnosticLibraryScreen(GuiScreen parent, String title, String initial, Consumer<String> save) {
        this.parent = parent;
        this.title = title;
        this.draft = initial;
        this.save = save;
    }

    @Override public void initGui() {
        Keyboard.enableRepeatEvents(true);
        buttonList.clear();
        int fieldWidth = Math.min(500, width - 40);
        field = new GuiTextField(0, fontRenderer, (width - fieldWidth) / 2, height / 2 - 10, fieldWidth, 20);
        field.setMaxStringLength(32767);
        field.setText(draft);
        field.setFocused(true);
        buttonList.add(new GuiButton(0, width / 2 - 125, height / 2 + 30, 120, 20, I18n.format("gui.done")));
        buttonList.add(new GuiButton(1, width / 2 + 5, height / 2 + 30, 120, 20, I18n.format("gui.cancel")));
    }

    @Override public void drawScreen(int x, int y, float partialTicks) {
        drawDefaultBackground();
        drawCenteredString(fontRenderer, I18n.format(title), width / 2, height / 2 - 50, 0xFFFFFF);
        field.drawTextBox();
        super.drawScreen(x, y, partialTicks);
    }

    @Override public void updateScreen() { field.updateCursorCounter(); }
    @Override protected void keyTyped(char character, int key) throws IOException {
        if (key == Keyboard.KEY_ESCAPE) { mc.displayGuiScreen(parent); return; }
        if (field.textboxKeyTyped(character, key)) draft = field.getText();
        else super.keyTyped(character, key);
    }
    @Override protected void mouseClicked(int x, int y, int button) throws IOException {
        super.mouseClicked(x, y, button);
        field.mouseClicked(x, y, button);
    }
    @Override protected void actionPerformed(GuiButton button) {
        if (button.id == 0) {
            save.accept(field.getText().trim());
            ActiniumRuntime.options().save();
        }
        mc.displayGuiScreen(parent);
    }
    @Override public void onGuiClosed() { Keyboard.enableRepeatEvents(false); }
}
