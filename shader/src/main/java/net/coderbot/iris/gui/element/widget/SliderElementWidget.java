package net.coderbot.iris.gui.element.widget;

import net.coderbot.iris.gui.GuiUtil;
import net.coderbot.iris.shaderpack.option.menu.OptionMenuStringOptionElement;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;
import org.jetbrains.annotations.Nullable;

public class SliderElementWidget extends StringElementWidget {
	private static final int PREVIEW_SLIDER_WIDTH = 4;

	private @Nullable ShaderOptionEdit drag;
	private int x, y, width, height;

	public SliderElementWidget(OptionMenuStringOptionElement element) {
		super(element);
	}

	@Override
	public void drawScreen(int x, int y, int width, int height, int mouseX, int mouseY, float tickDelta, boolean hovered) {
		this.x = x;
		this.y = y;
		this.width = width;
		this.height = height;
		if (drag != null) {
			drawDragged(mouseX);
			return;
		}
		this.updateRenderParams(width, 35);

		if (!hovered) {
			this.renderOptionWithValue(x, y, width, height, false, (float)valueIndex / (valueCount - 1), PREVIEW_SLIDER_WIDTH);
		} else {
			this.renderSlider();
		}

		if (GuiScreen.isShiftKeyDown()) {
			renderTooltip(SET_TO_DEFAULT, mouseX, mouseY, hovered);
		} else if (!this.screen.isDisplayingComment()) {
			renderTooltip(this.unmodifiedLabel, mouseX, mouseY, hovered);
		}
	}

	public boolean isRealtimeDrag() {
		return drag != null && drag.canPreview();
	}

	public void drawDragged(int mouseX) {
		int index = indexAt(mouseX);
		if (index != valueIndex) {
			preview(index);
		}
		renderSlider();
	}

	private void renderSlider() {
		GuiUtil.bindIrisWidgetsTexture();

		GuiUtil.drawButton(x, y, width, height, false, false);
		GuiUtil.drawButton(x + 2, y + 2, width - 4, height - 4, false, true);

		final int sliderPos = SliderGeometry.sliderXForIndex(x, width, valueIndex, valueCount);
		GuiUtil.drawButton(sliderPos, y + 4, SliderGeometry.ACTIVE_SLIDER_WIDTH, height - 8, drag != null, false);

		final FontRenderer font = Minecraft.getMinecraft().fontRenderer;
		font.drawStringWithShadow(this.valueLabel, (int)(x + (width * 0.5)) - (int)(font.getStringWidth(this.valueLabel) * 0.5), y + 7, 0xFFFFFF);
	}

	private int indexAt(int mouseX) {
		return SliderGeometry.valueIndexForMouseX(mouseX, x, width, valueCount);
	}

	private void preview(int index) {
		valueIndex = index;
		drag.preview(getValue());
		updateLabels();
	}

	public void finishDrag(boolean closing) {
		ShaderOptionEdit edit = drag;
		drag = null;
		commit(edit, closing);
		if (!closing) {
			navigation.refresh();
		}
	}

	public void cancelDrag() {
		drag.cancel();
		drag = null;
	}

	@Override
	public boolean mouseClicked(int mouseX, int mouseY, int button) {
		if (button == 0) {
			if (GuiScreen.isShiftKeyDown()) {
				if (this.applyOriginalValue()) {
					this.navigation.refresh();
				}
				GuiUtil.playButtonClickSound();

				return true;
			}

			drag = beginEdit();
			screen.startDrag(this);
			preview(indexAt(mouseX));
			GuiUtil.playButtonClickSound();

			return true;
		}

		return false;
	}

	@Override
	public boolean mouseReleased(double mx, double my, int button) {
		if (button == 0 && drag != null) {
			valueIndex = indexAt((int) mx);
			finishDrag(false);
			GuiUtil.playButtonClickSound();

			return true;
		}
		return super.mouseReleased(mx, my, button);
	}
}
