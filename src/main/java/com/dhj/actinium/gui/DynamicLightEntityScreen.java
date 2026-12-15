package com.dhj.actinium.gui;

import com.dhj.actinium.gui.EntityLightSelection.Entry;
import com.dhj.actinium.render.dynamiclights.DynamicLightsSettings;
import dhj.embeddedt.embeddium.api.options.structure.OptionStorage;
import net.coderbot.iris.gui.GuiUtil;
import net.coderbot.iris.gui.element.IrisGuiSlot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.resources.I18n;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraftforge.registries.GameData;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Edits the registered entity types allowed to contribute dynamic light. */
final class DynamicLightEntityScreen extends GuiScreen {
    private static final String TITLE = "actinium.dynamic_lights.entity_types";
    private static final int ENABLE = 0;
    private static final int DISABLE = 1;
    private static final int DONE = 2;
    private static final int CANCEL = 3;

    private final GuiScreen parent;
    private final OptionStorage<DynamicLightsSettings> storage;
    private final EntityLightSelection selection;
    private List<Entry> shown;
    private EntityRows rows;
    private GuiTextField search;
    private GuiButton enable;
    private GuiButton disable;
    private boolean saveFailed;

    static void open(GuiScreen parent, OptionStorage<DynamicLightsSettings> storage) {
        Minecraft.getMinecraft().displayGuiScreen(new DynamicLightEntityScreen(parent, storage));
    }

    private DynamicLightEntityScreen(GuiScreen parent, OptionStorage<DynamicLightsSettings> storage) {
        this.parent = parent;
        this.storage = storage;
        List<Entry> entries = new ArrayList<>();
        for (var entity : GameData.getEntityClassMap().values()) {
            if (EntityPlayer.class.isAssignableFrom(entity.getEntityClass())) continue;
            String key = "entity." + entity.getName() + ".name";
            String name = I18n.hasKey(key) ? I18n.format(key) : entity.getName();
            entries.add(new Entry(entity.getRegistryName(), name, entity.getEntityClass().getSimpleName()));
        }
        entries.sort(Comparator.comparing(Entry::id));
        selection = new EntityLightSelection(entries, storage.getData().disabledEntityTypes());
    }

    @Override
    public void initGui() {
        Keyboard.enableRepeatEvents(true);
        String query = search == null ? "" : search.getText();
        rows = new EntityRows();
        int listWidth = rows.getListWidth();
        search = new GuiTextField(0, fontRenderer, (width - listWidth) / 2, 31, listWidth, 18) {
            @Override
            public void setResponderEntryValue(int id, String text) {
                super.setResponderEntryValue(id, text);
                // Outlands also notifies the responder while restoring the query on resize.
                if (isFocused()) {
                    rows.scrollBy(-rows.getAmountScrolled());
                    refresh();
                }
            }
        };
        search.setMaxStringLength(128);
        search.setText(query);
        search.setFocused(true);
        search.setCanLoseFocus(false);

        int buttonWidth = (listWidth - 4) / 2;
        int left = width / 2 - buttonWidth - 2;
        int right = width / 2 + 2;
        enable = addButton(new GuiButton(ENABLE, left, height - 47, buttonWidth, 20, ""));
        disable = addButton(new GuiButton(DISABLE, right, height - 47, buttonWidth, 20, ""));
        addButton(new GuiButton(DONE, left, height - 24, buttonWidth, 20, I18n.format("gui.done")));
        addButton(new GuiButton(CANCEL, right, height - 24, buttonWidth, 20, I18n.format("gui.cancel")));
        refresh();
    }

    private void refresh() {
        shown = selection.matching(search.getText());
        boolean all = shown.size() == selection.size();
        enable.displayString = I18n.format(TITLE + (all ? ".enable_all" : ".enable_shown"));
        disable.displayString = I18n.format(TITLE + (all ? ".disable_all" : ".disable_shown"));
        enable.enabled = shown.stream().anyMatch(entry -> !selection.enabled(entry));
        disable.enabled = shown.stream().anyMatch(selection::enabled);
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        switch (button.id) {
            case ENABLE, DISABLE -> {
                selection.setEnabled(shown, button.id == ENABLE);
                refresh();
            }
            case DONE -> {
                var settings = storage.getData();
                var disabled = selection.disabledIds();
                if (!disabled.equals(settings.disabledEntityTypes())) {
                    if (!settings.canSave()) {
                        saveFailed = true;
                        return;
                    }
                    settings.setDisabledEntityTypes(disabled);
                    storage.save();
                }
                mc.displayGuiScreen(parent);
            }
            case CANCEL -> mc.displayGuiScreen(parent);
        }
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        rows.drawScreen(mouseX, mouseY, partialTicks);
        String title = I18n.format(TITLE) + "  (" + shown.size() + " / " + selection.size() + ")";
        drawCenteredString(fontRenderer, title, width / 2, 6, 0xFFFFFF);
        String hint = I18n.format(TITLE + (saveFailed ? ".save_failed" : ".search"));
        drawCenteredString(fontRenderer, hint, width / 2, 18, saveFailed ? 0xFF5555 : 0xAAAAAA);
        search.drawTextBox();
        if (shown.isEmpty()) {
            drawCenteredString(fontRenderer, I18n.format(TITLE + ".empty"), width / 2, height / 2, 0xAAAAAA);
        }
        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    @Override
    public void updateScreen() {
        search.updateCursorCounter();
    }

    @Override
    public void onGuiClosed() {
        Keyboard.enableRepeatEvents(false);
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) {
        if (keyCode == Keyboard.KEY_ESCAPE) {
            mc.displayGuiScreen(parent);
        } else {
            search.textboxKeyTyped(typedChar, keyCode);
        }
    }

    @Override
    protected void mouseClicked(int x, int y, int button) throws IOException {
        if (!search.mouseClicked(x, y, button) && !rows.mouseClicked(x, y, button)) {
            super.mouseClicked(x, y, button);
        }
    }

    @Override
    protected void mouseReleased(int x, int y, int button) {
        rows.mouseReleased(x, y, button);
        super.mouseReleased(x, y, button);
    }

    @Override
    public void handleMouseInput() throws IOException {
        super.handleMouseInput();
        rows.mouseScrolled(Mouse.getEventX() * width / mc.displayWidth,
                height - Mouse.getEventY() * height / mc.displayHeight - 1, Mouse.getEventDWheel());
    }

    private final class EntityRows extends IrisGuiSlot {
        EntityRows() {
            super(DynamicLightEntityScreen.this.mc, DynamicLightEntityScreen.this.width,
                    DynamicLightEntityScreen.this.height, 54, DynamicLightEntityScreen.this.height - 51, 20);
        }

        @Override
        public int getListWidth() {
            return Math.min(420, width - 24);
        }

        @Override
        protected int getSize() {
            return shown.size();
        }

        @Override
        protected boolean isSelected(int index) {
            return false;
        }

        @Override
        protected boolean elementClicked(int index, boolean doubleClick, int mouseX, int mouseY, int button) {
            if (button != 0) return false;
            Entry entry = shown.get(index);
            selection.setEnabled(List.of(entry), !selection.enabled(entry));
            refresh();
            GuiUtil.playButtonClickSound();
            return true;
        }

        @Override
        protected void drawSlot(int index, int x, int y, int height, int mouseX, int mouseY, float partialTicks) {
            if (y >= bottom || y + slotHeight <= top) return;
            Entry entry = shown.get(index);
            boolean enabled = selection.enabled(entry);
            int available = getListWidth() - 8;
            String id = fontRenderer.trimStringToWidth(entry.id(), available / 2);
            int idX = x + available - fontRenderer.getStringWidth(id);
            String name = fontRenderer.trimStringToWidth(entry.name(), idX - x - 26);
            if (mouseY >= top && mouseY < bottom && getSlotIndexFromScreenCoords(mouseX, mouseY) == index) {
                drawRect(x - 2, y - 2, x + getListWidth() - 2, y + slotHeight - 2, 0x30FFFFFF);
            }
            drawString(fontRenderer, enabled ? "[x]" : "[ ]", x, y + 4, enabled ? 0x55FF55 : 0xAAAAAA);
            drawString(fontRenderer, name, x + 20, y + 4, enabled ? 0xFFFFFF : 0xAAAAAA);
            drawString(fontRenderer, id, idX, y + 4, 0xAAAAAA);
        }
    }
}
