package dhj.embeddedt.embeddium.impl.texture;

import dhj.embeddedt.embeddium.impl.gui.framework.TextComponent;
import dhj.embeddedt.embeddium.impl.gui.options.TextProvider;

public enum TexelSampling implements TextProvider {
    NEAREST("celeritas.options.texel_sampling.nearest"),
    LINEAR("celeritas.options.texel_sampling.linear");

    private final TextComponent name;

    TexelSampling(String translationKey) {
        this.name = TextComponent.translatable(translationKey);
    }

    @Override
    public TextComponent getLocalizedName() {
        return this.name;
    }
}
