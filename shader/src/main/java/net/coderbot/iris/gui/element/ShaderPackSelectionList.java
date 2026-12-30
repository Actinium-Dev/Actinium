package net.coderbot.iris.gui.element;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import lombok.Getter;
import lombok.Setter;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gui.element.shaderselection.BaseEntry;
import net.coderbot.iris.gui.element.shaderselection.LabelEntry;
import net.coderbot.iris.gui.element.shaderselection.ShaderPackEntry;
import net.coderbot.iris.gui.element.shaderselection.TopButtonRowEntry;
import net.coderbot.iris.gui.screen.ShaderPackScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.text.TextFormatting;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;

public class ShaderPackSelectionList extends IrisGuiSlot {
    @Getter
    private final ShaderPackScreen screen;
    @Getter
    private final TopButtonRowEntry topButtonRow;

    @Setter
    @Getter
    private ShaderPackEntry applied = null;

    @Setter
    @Getter
    private ShaderPackEntry selected = null;

    private final ObjectArrayList<BaseEntry> entries = new ObjectArrayList<>();

    public ShaderPackSelectionList(ShaderPackScreen screen, Minecraft client, int width, int height, int top, int bottom, int left, int right) {
        super(client, width, height, top, bottom, 20);

        this.screen = screen;
        this.topButtonRow = new TopButtonRowEntry(this, Iris.getIrisConfig().areShadersEnabled());

        refresh();
        if (selected != null) {
            int rowCenter = entries.indexOf(selected) * slotHeight + slotHeight / 2;
            scrollBy(rowCenter - (bottom - top) / 2);
        }
    }

    public void refresh() {
        final String pendingName = selected == null ? null : selected.getPackName();
        scrolling = false;
        this.entries.clear();
        this.selected = null;
        this.applied = null;

        final Collection<String> names;

        try {
            names = Iris.getShaderpacksDirectoryManager().enumerate();
        } catch (Exception e) {
            Iris.logger.error("Error reading files while constructing selection UI", e);

            this.addLabelEntries(
                "",
                "There was an error reading your shaderpacks directory",
                "",
                "Check your logs for more information.",
                "Please file an issue report including a log file.",
                "If you are able to identify the file causing this, please include it in your report as well.",
                "Note that this might be an issue with folder permissions; ensure those are correct first."
            );

            return;
        }

        this.entries.add(topButtonRow);

        topButtonRow.setShaderPacksAvailable(!names.isEmpty());

        final String configuredName = Iris.getIrisConfig().getShaderPackName().orElse(null);
        final String selectedName = selectionAfterRefresh(names, pendingName, configuredName);
        for (String name : names) {
            final ShaderPackEntry entry = new ShaderPackEntry(this, name);
            entries.add(entry);
            if (name.equals(configuredName)) applied = entry;
            if (name.equals(selectedName)) selected = entry;
        }

        addLabelEntries(TextFormatting.GRAY.toString() + TextFormatting.ITALIC + I18n.format("pack.iris.list.label"));
        bindAmountScrolled();
    }

    @Nullable
    static String selectionAfterRefresh(Collection<String> names, @Nullable String pending, @Nullable String configured) {
        if (pending != null && names.contains(pending)) return pending;
        return configured != null && names.contains(configured) ? configured : null;
    }

    public void addLabelEntries(String ... lines) {
        for (String text : lines) {
            this.entries.add(new LabelEntry(this, text));
        }
    }

    public void select(String name) {
        final var entriesSize = this.entries.size();
        final Object[] entriesArray = this.entries.elements();
        for (int entryIndex = 0; entryIndex < entriesSize; entryIndex++) {
            BaseEntry entry = (BaseEntry) entriesArray[entryIndex];
            if (entry instanceof ShaderPackEntry shaderPackEntry && name.equals(shaderPackEntry.getPackName())) {
                setSelected(shaderPackEntry);
                return;
            }
        }
    }

    @Override
    protected int getSize() {
        return this.entries.size();
    }

    @Override
    protected boolean elementClicked(int index, boolean doubleClick, int mouseX, int mouseY, int mouseButton) {
        if (mouseButton != 0) {
            return false;
        }
        final BaseEntry entry = this.entries.get(index);
        if(entry instanceof ShaderPackEntry shaderPackEntry) {
            this.setSelected(shaderPackEntry);
            if (!topButtonRow.shadersEnabled) {
                topButtonRow.setShadersEnabled(true);
            }
            return true;
        } else if( entry instanceof TopButtonRowEntry topButtonRowEntry) {
            return topButtonRowEntry.mouseClicked(mouseX, mouseY, 0);
        }
        return false;
   }

    @Override
    protected boolean isSelected(int idx) {
        return this.entries.get(idx).equals(this.selected);
    }

    @Override
    public int getListWidth() {
        return Math.min(308, width - 50);
    }

    @Override
    protected void drawSlot(int index, int x, int y, int height, int mouseX, int mouseY, float partialTicks) {
        final BaseEntry entry = this.entries.get(index);
        final boolean isMouseOver = this.getSlotIndexFromScreenCoords(mouseX, mouseY) == index;
        entry.drawEntry(screen, index, x - 2, y + 4, this.getListWidth(), Tessellator.getInstance(), mouseX, mouseY, isMouseOver);
    }

}
