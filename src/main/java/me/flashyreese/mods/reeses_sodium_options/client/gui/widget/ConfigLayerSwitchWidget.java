package me.flashyreese.mods.reeses_sodium_options.client.gui.widget;

import cc.sirrus.modernconfig.api.ConfigLayer;
import com.dhj.actinium.gui.rso.compat.Component;
import com.dhj.actinium.gui.rso.compat.GuiGraphicsExtractor;
import com.dhj.actinium.gui.rso.compat.MouseButtonEvent;
import com.dhj.actinium.gui.rso.compat.NarrationElementOutput;
import me.flashyreese.mods.reeses_sodium_options.client.gui.layout.LayoutBounds;
import me.flashyreese.mods.reeses_sodium_options.client.gui.theme.GuiThemes;
import org.jetbrains.annotations.NotNull;

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Native RSO-styled 3-segment slider pill for switching the active configuration layer:
 * {@link ConfigLayer#SYSTEM} | {@link ConfigLayer#PACK} | {@link ConfigLayer#USER}.
 */
public final class ConfigLayerSwitchWidget extends BaseWidget {
    private static final ConfigLayer[] LAYERS = {
        ConfigLayer.SYSTEM,
        ConfigLayer.PACK,
        ConfigLayer.USER
    };
    private static final int TRACK_BG = 0xD00D1520;
    private static final int BORDER_COLOR = 0x905B6F86;
    private static final int THUMB_SYSTEM = 0xDDD97706;
    private static final int THUMB_PACK = 0xDD7C3AED;
    private static final int THUMB_USER = 0xDD0099A8;
    private static final int TEXT_ACTIVE = 0xFFFFFFFF;
    private static final int TEXT_INACTIVE = 0xFFA6B4C4;

    private final Supplier<ConfigLayer> getter;
    private final Consumer<ConfigLayer> setter;
    private float animatedIndex;

    public ConfigLayerSwitchWidget(LayoutBounds dim, Supplier<ConfigLayer> getter, Consumer<ConfigLayer> setter) {
        super(dim);
        this.getter = getter;
        this.setter = setter;
        this.animatedIndex = indexOf(getter.get());
    }

    @Override
    public void extractRenderState(@NotNull GuiGraphicsExtractor guiGraphics, int mouseX, int mouseY, float delta) {
        this.hovered = this.isMouseOver(mouseX, mouseY);
        int x = this.getX();
        int y = this.getY();
        int w = this.getWidth();
        int h = this.getHeight();
        if (w <= 4 || h <= 4) return;

        ConfigLayer active = this.getter.get();
        int targetIdx = indexOf(active);
        this.animatedIndex += (targetIdx - this.animatedIndex) * 0.35f;
        if (Math.abs(targetIdx - this.animatedIndex) < 0.01f) {
            this.animatedIndex = targetIdx;
        }

        this.drawRect(guiGraphics, x, y, x + w, y + h, TRACK_BG);
        this.drawBorder(guiGraphics, x, y, x + w, y + h,
                this.shouldRenderFocusBorder() ? GuiThemes.FLAT_BUTTON_FOCUS_BORDER : BORDER_COLOR);

        float segW = (w - 4) / (float) LAYERS.length;
        int thumbX = x + 2 + Math.round(this.animatedIndex * segW);
        int thumbW = Math.max(4, Math.round(segW));
        this.drawRect(guiGraphics, thumbX, y + 2, thumbX + thumbW, y + h - 2, thumbColor(active));

        int textY = y + Math.max(0, (h - this.font.lineHeight) / 2);
        for (int i = 0; i < LAYERS.length; i++) {
            Component label = Component.literal(labelFor(LAYERS[i]));
            int segLeft = x + 2 + Math.round(i * segW);
            int textX = segLeft + Math.max(0, (Math.round(segW) - this.font.width(label)) / 2);
            this.drawString(guiGraphics, label, textX, textY, i == targetIdx ? TEXT_ACTIVE : TEXT_INACTIVE);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if ((event.button() != 0 && event.button() != 1) || !this.isMouseOver(event.x(), event.y())) {
            return false;
        }
        int cur = indexOf(this.getter.get());
        int next;
        if (event.button() == 1) {
            next = (cur + 1) % LAYERS.length;
        } else {
            double relX = event.x() - this.getX();
            next = Math.max(0, Math.min(LAYERS.length - 1, (int) ((relX * LAYERS.length) / Math.max(1, this.getWidth()))));
        }
        ConfigLayer target = LAYERS[next];
        if (target != this.getter.get()) {
            this.setter.accept(target);
            playClickSound();
        }
        return true;
    }

    @Override
    public void updateNarration(NarrationElementOutput output) {
        // No-op in 1.12.2 compat layer.
    }

    private static int thumbColor(ConfigLayer layer) {
        if (layer == ConfigLayer.SYSTEM) return THUMB_SYSTEM;
        if (layer == ConfigLayer.PACK) return THUMB_PACK;
        return THUMB_USER;
    }

    private static int indexOf(ConfigLayer layer) {
        if (layer == ConfigLayer.SYSTEM) return 0;
        if (layer == ConfigLayer.PACK) return 1;
        return 2;
    }

    private static String labelFor(ConfigLayer layer) {
        if (layer == ConfigLayer.SYSTEM) return "Sys";
        if (layer == ConfigLayer.PACK) return "Pack";
        return "User";
    }
}
