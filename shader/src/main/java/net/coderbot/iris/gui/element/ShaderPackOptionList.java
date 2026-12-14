package net.coderbot.iris.gui.element;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import lombok.Getter;
import net.coderbot.iris.gui.NavigationController;
import net.coderbot.iris.gui.element.shaderoptions.BaseEntry;
import net.coderbot.iris.gui.element.shaderoptions.ElementRowEntry;
import net.coderbot.iris.gui.element.shaderoptions.HeaderEntry;
import net.coderbot.iris.gui.element.widget.AbstractElementWidget;
import net.coderbot.iris.gui.element.widget.BaseOptionElementWidget;
import net.coderbot.iris.gui.element.widget.OptionMenuConstructor;
import net.coderbot.iris.gui.screen.ShaderPackScreen;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.option.menu.OptionMenuOptionElement;
import net.coderbot.iris.shaderpack.option.menu.ShaderOptionSearch;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Tessellator;

import java.util.List;

public class ShaderPackOptionList extends IrisGuiSlot {
    private final ObjectArrayList<AbstractElementWidget<?>> elementWidgets = new ObjectArrayList<>();
	private final ShaderPackScreen screen;
	@Getter
    private final NavigationController navigation;
    private ShaderPack pack;
    private ShaderOptionSearch search;
    private final ObjectArrayList<BaseEntry> entries = new ObjectArrayList<>();

	public ShaderPackOptionList(ShaderPackScreen screen, NavigationController navigation, ShaderPack pack, Minecraft client, int width, int height, int top, int bottom, int left, int right) {
		super(client, width, height, top, bottom, 20);
		this.navigation = navigation;
		this.screen = screen;

		applyShaderPack(pack);
	}

	public void applyShaderPack(ShaderPack pack) {
        this.pack = pack;
        this.search = null;
	}

	public void rebuild() {
        this.entries.clear();
        this.elementWidgets.clear();
        this.screen.clearHoveredElement();
        this.amountScrolled = 0;
        String query = screen.getOptionSearchQuery();
        if (query.isEmpty()) {
            OptionMenuConstructor.constructAndApplyToScreen(pack.getMenuContainer(), screen, this, navigation);
            return;
        }

        if (search == null) {
            search = new ShaderOptionSearch(pack);
        }
        List<AbstractElementWidget<?>> results = new ObjectArrayList<>();
        for (OptionMenuOptionElement option : search.find(query)) {
            AbstractElementWidget<?> widget = OptionMenuConstructor.createWidget(option);
            widget.init(screen, navigation);
            if (widget instanceof BaseOptionElementWidget<?> result) {
                result.setSearchPath(search.path(option.optionId));
            }
            results.add(widget);
        }
        addWidgets(2, results);
	}

    public boolean hasNoResults() {
        return entries.isEmpty();
    }

	public void refresh() {
        final var elementWidgetsSize = this.elementWidgets.size();
        final Object[] elementWidgetsArray = this.elementWidgets.elements();
        for (int widgetIndex = 0; widgetIndex < elementWidgetsSize; widgetIndex++) {
            AbstractElementWidget<?> widget = (AbstractElementWidget<?>) elementWidgetsArray[widgetIndex];
            widget.init(this.screen, this.navigation);
        }
	}

	@Override
    public int getListWidth() {
		return Math.min(400, width - 12);
	}

    protected void addEntry(BaseEntry entry) {
        this.entries.add(entry);
    }

	public void addHeader(String text, boolean backButton) {
		this.addEntry(new HeaderEntry(this.screen, this.navigation, text, backButton));
	}

	public void addWidgets(int columns, List<AbstractElementWidget<?>> elements) {
		this.elementWidgets.addAll(elements);

        List<AbstractElementWidget<?>> row = new ObjectArrayList<>();
		for (AbstractElementWidget<?> element : elements) {
			row.add(element);

			if (row.size() >= columns) {
				this.addEntry(new ElementRowEntry(this.navigation, row));
                row = new ObjectArrayList<>(); // Clearing the list would affect the row entry created above
			}
		}

		if (row.size() > 0) {
			while (row.size() < columns) {
				row.add(AbstractElementWidget.EMPTY);
			}

			this.addEntry(new ElementRowEntry(this.navigation, row));
		}
	}

    @Override
    protected int getSize() {
        return entries.size();
    }

    @Override
    protected boolean elementClicked(int index, boolean doubleClick, int mouseX, int mouseY, int mouseButton) {
        final BaseEntry entry = this.entries.get(index);
        return entry.mouseClicked(mouseX, mouseY, mouseButton);
    }
    @Override
    public boolean mouseReleased( int mouseX, int mouseY, int button) {
        boolean handled = super.mouseReleased(mouseX, mouseY, button);
        final var entriesSize = this.entries.size();
        final Object[] entriesArray = this.entries.elements();
        for (int entryIndex = 0; entryIndex < entriesSize; entryIndex++) {
            BaseEntry entry = (BaseEntry) entriesArray[entryIndex];
            handled |= entry.mouseReleased(mouseX, mouseY, button);
        }

        return handled;
    }

    @Override
    protected boolean isSelected(int idx) {
        return false;
    }

    @Override
    protected void drawSlot(int index, int x, int y, int height, int mouseX, int mouseY, float partialTicks) {
        final BaseEntry entry = this.entries.get(index);
        final boolean isMouseOver = this.getSlotIndexFromScreenCoords(mouseX, mouseY) == index;
        entry.drawEntry(screen, index, x - 2, y + 4, this.getListWidth(), this.slotHeight, Tessellator.getInstance(), mouseX, mouseY, isMouseOver);
    }



}
