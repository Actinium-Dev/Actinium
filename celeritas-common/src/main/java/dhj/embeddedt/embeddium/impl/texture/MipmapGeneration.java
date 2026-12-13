package dhj.embeddedt.embeddium.impl.texture;

import dhj.embeddedt.embeddium.impl.gui.framework.TextComponent;
import dhj.embeddedt.embeddium.impl.gui.options.TextProvider;

public enum MipmapGeneration implements TextProvider {
    VANILLA("sodium.options.mipmap_generation.vanilla"),
    CELERITAS("sodium.options.mipmap_generation.celeritas"),
    MODERN("sodium.options.mipmap_generation.modern");

    private final TextComponent name;

    MipmapGeneration(String translationKey) {
        this.name = TextComponent.translatable(translationKey);
    }

    @Override
    public TextComponent getLocalizedName() {
        return this.name;
    }
}
