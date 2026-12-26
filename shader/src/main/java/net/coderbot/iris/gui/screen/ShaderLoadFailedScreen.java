package net.coderbot.iris.gui.screen;

import net.coderbot.iris.Iris;
import net.coderbot.iris.gui.ShaderLoadFailure;
import net.coderbot.iris.gui.element.IrisGuiSlot;
import net.coderbot.iris.gui.element.widget.IrisButton;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.resources.I18n;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public final class ShaderLoadFailedScreen extends GuiScreen {
    private final GuiScreen parent;
    private final ShaderLoadFailure failure;
    private MessageList messages;

    public ShaderLoadFailedScreen(@Nullable GuiScreen parent, ShaderLoadFailure failure) {
        this.parent = parent;
        this.failure = failure;
    }

    @Override
    public void initGui() {
        String heading = failure.file() == null ? failure.pack() : failure.pack() + ": " + failure.file();
        String message = failure.reason().getUnformattedText();
        messages = new MessageList(heading, message);
        int y = height - 27;
        buttonList.add(new IrisButton(width / 2 - 154, y, 100, 20, I18n.format("options.iris.back"),
            button -> mc.displayGuiScreen(parent)));
        buttonList.add(new IrisButton(width / 2 - 50, y, 100, 20, I18n.format("options.iris.loadFailed.reload"),
            button -> reload()));
        buttonList.add(new IrisButton(width / 2 + 54, y, 100, 20, I18n.format("options.iris.loadFailed.copy"),
            button -> setClipboardString(heading + "\n" + message)));
    }

    private void reload() {
        try {
            failure.retry();
        } catch (IOException | RuntimeException e) {
            Iris.logger.error("Failed to retry shader pack '{}'", failure.pack(), e);
        }
        GuiScreen next = ShaderLoadFailure.screenOver(parent);
        if (next instanceof ShaderPackScreen packs) packs.refreshForChangedPack();
        mc.displayGuiScreen(next);
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        messages.drawScreen(mouseX, mouseY, partialTicks);
        drawCenteredString(fontRenderer, I18n.format("options.iris.loadFailed.title"), width / 2, 9, 0xFFFFFF);
        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        if (button instanceof IrisButton irisButton) irisButton.onPress();
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) {
        if (keyCode == Keyboard.KEY_ESCAPE) mc.displayGuiScreen(parent);
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) throws IOException {
        if (!messages.mouseClicked(mouseX, mouseY, mouseButton)) super.mouseClicked(mouseX, mouseY, mouseButton);
    }

    @Override
    protected void mouseReleased(int mouseX, int mouseY, int state) {
        messages.mouseReleased(mouseX, mouseY, state);
        super.mouseReleased(mouseX, mouseY, state);
    }

    @Override
    public void handleMouseInput() throws IOException {
        super.handleMouseInput();
        int delta = Mouse.getEventDWheel();
        if (delta != 0) {
            messages.mouseScrolled(Mouse.getEventX() * width / mc.displayWidth,
                height - Mouse.getEventY() * height / mc.displayHeight - 1, delta);
        }
    }

    private final class MessageList extends IrisGuiSlot {
        private final List<String> rows = new ArrayList<>();
        private final int headingLines;

        MessageList(String heading, String message) {
            super(ShaderLoadFailedScreen.this.mc, ShaderLoadFailedScreen.this.width, ShaderLoadFailedScreen.this.height,
                26, ShaderLoadFailedScreen.this.height - 35, ShaderLoadFailedScreen.this.fontRenderer.FONT_HEIGHT + 2);
            setRenderBackground(false);
            addLine(heading);
            headingLines = rows.size();
            for (String line : message.replace("\t", "    ").split("\\R", -1)) {
                addLine(line);
            }
        }

        // FontRenderer's recursive word wrapping can exhaust the stack on a single long driver message.
        private void addLine(String line) {
            int start = 0;
            int pixels = 0;
            for (int i = 0; i < line.length(); i++) {
                int advance = fontRenderer.getCharWidth(line.charAt(i));
                if (i > start && pixels + advance > getListWidth()) {
                    rows.add(line.substring(start, i));
                    start = i;
                    pixels = 0;
                }
                pixels += advance;
            }
            rows.add(line.substring(start));
        }

        @Override
        protected int getSize() {
            return rows.size();
        }

        @Override
        protected boolean isSelected(int index) {
            return false;
        }

        @Override
        public int getListWidth() {
            return width - 40;
        }

        @Override
        protected void drawSlot(int index, int x, int y, int height, int mouseX, int mouseY, float partialTicks) {
            if (y > bottom || y + fontRenderer.FONT_HEIGHT < top) return;
            drawString(fontRenderer, rows.get(index), x, y, index < headingLines ? 0xFF5555 : 0xE0E0E0);
        }
    }
}
