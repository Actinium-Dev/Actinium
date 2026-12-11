package dhj.embeddedt.embeddium.impl.render.chunk;

import dhj.embeddedt.embeddium.impl.gui.framework.TextComponent;
import dhj.embeddedt.embeddium.impl.gui.options.TextProvider;

public enum MultiDrawMode implements TextProvider {
    AUTO("auto", "sodium.options.multidraw_mode.auto"),
    DIRECT("direct", "sodium.options.multidraw_mode.direct"),
    INDIRECT("indirect", "sodium.options.multidraw_mode.indirect"),
    INDIVIDUAL("individual", "sodium.options.multidraw_mode.individual");

    /**
     * Shared declaration-order values; callers must not modify this array.
     */
    public static final MultiDrawMode[] VALUES = values();

    private final String id;
    private final TextComponent name;

    MultiDrawMode(String id, String translationKey) {
        this.id = id;
        this.name = TextComponent.translatable(translationKey);
    }

    public String id() {
        return this.id;
    }

    @Override
    public TextComponent getLocalizedName() {
        return this.name;
    }

    public static MultiDrawMode fromProperty(String value) {
        for (MultiDrawMode mode : VALUES) {
            if (mode.id.equalsIgnoreCase(value)) {
                return mode;
            }
        }

        return DIRECT;
    }
}
